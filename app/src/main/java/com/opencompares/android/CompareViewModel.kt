package com.opencompares.android

import android.app.Application
import android.content.pm.ApplicationInfo
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.webkit.WebViewClient
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.opencompares.android.data.AppSettings
import com.opencompares.android.data.DeliveryPlace
import com.opencompares.android.data.SettingsRepository
import com.opencompares.android.chatgpt.ChatGptAccount
import com.opencompares.android.chatgpt.SiwcApiException
import com.opencompares.android.prices.Offer
import com.opencompares.android.prices.PaneReadResult
import com.opencompares.android.prices.PriceReader
import com.opencompares.android.shopping.AutoRun
import com.opencompares.android.shopping.FillMode
import com.opencompares.android.shopping.PaneDriver
import com.opencompares.android.shopping.BasketResult
import com.opencompares.android.shopping.ShoppingRunService
import com.opencompares.android.shopping.ShoppingSession
import com.opencompares.android.shopping.CartComparison
import com.opencompares.android.shopping.SiteCart
import com.opencompares.android.web.PageScripts
import com.opencompares.android.sites.FAR_AWAY_KM
import com.opencompares.android.sites.LocationState
import com.opencompares.android.sites.LoginState
import com.opencompares.android.sites.SiteStatus
import com.opencompares.android.sites.SiteStatusMemory
import com.opencompares.android.sites.SiteStatusReader
import com.opencompares.android.sites.over
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.coroutines.resume

/** Why a pane is showing an error instead of its page. */
data class PaneError(val kind: Kind, val failedUrl: String?) {
    enum class Kind { Offline, LoadFailed, Crashed }
}

/**
 * Everything the app knows about one marketplace pane.
 *
 * Navigation, reload and back are requests: bumping the id asks the WebView to
 * act once, even when the URL is the same as before.
 */
data class PaneState(
    /** The last URL the page reported. A recreated WebView starts here. */
    val currentUrl: String,
    val navUrl: String = currentUrl,
    val navId: Int = 0,
    val reloadId: Int = 0,
    val backId: Int = 0,
    val desktopMode: Boolean = false,
    val zoom: Int,
    val canGoBack: Boolean = false,
    val loading: Boolean = false,
    val progress: Int = 0,
    val error: PaneError? = null,
    /** Bumped to build a fresh WebView after the old one's renderer died. */
    val instanceId: Int = 0,
    /** Counts finished page loads, so code driving the pane can wait for the next one. */
    val loads: Int = 0
) {
    /**
     * A crashed pane's new WebView opens [currentUrl] and counts every navigation so far as
     * done, so a page asked for while it was down is made its starting page instead of lost.
     */
    fun navigate(url: String) = copy(
        navUrl = url,
        navId = navId + 1,
        error = null,
        currentUrl = if (error?.kind == PaneError.Kind.Crashed) url else currentUrl
    )

    fun reload() = copy(reloadId = reloadId + 1, error = null)

    fun back() = copy(backId = backId + 1)

    fun toggleDesktop() = copy(desktopMode = !desktopMode, reloadId = reloadId + 1)

    fun started() = copy(loading = true, progress = 0, error = null)

    fun finished(url: String, canGoBack: Boolean) =
        copy(currentUrl = url, canGoBack = canGoBack, loading = false, progress = 100, loads = loads + 1)

    fun failed(url: String, errorCode: Int) =
        copy(error = PaneError(errorKindFor(errorCode), url), loading = false)

    fun crashed() = copy(
        error = PaneError(PaneError.Kind.Crashed, currentUrl),
        loading = false,
        canGoBack = false
    )

    /** Retry after an error: rebuild a crashed WebView, or load the failed URL again. */
    fun retry(): PaneState = when (error?.kind) {
        PaneError.Kind.Crashed -> copy(error = null, instanceId = instanceId + 1)
        null -> reload()
        else -> navigate(error?.failedUrl ?: currentUrl)
    }

    companion object {
        fun initial(provider: Provider) =
            PaneState(currentUrl = provider.home(), zoom = provider.defaultZoom, desktopMode = provider.desktop)

        /** Connection problems get an "offline" message; anything else is a failed load. */
        fun errorKindFor(errorCode: Int): PaneError.Kind = when (errorCode) {
            WebViewClient.ERROR_HOST_LOOKUP,
            WebViewClient.ERROR_CONNECT,
            WebViewClient.ERROR_TIMEOUT -> PaneError.Kind.Offline
            else -> PaneError.Kind.LoadFailed
        }
    }
}

/** Looking up a place the shopper typed in. */
sealed interface PlaceLookup {
    data object Idle : PlaceLookup
    data object Searching : PlaceLookup
    data class Failed(val message: String) : PlaceLookup
}

class CompareViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = SettingsRepository(application)

    /** Null until the saved settings have loaded, so no default panes flash up first. */
    var settings by mutableStateOf<AppSettings?>(null)
        private set

    val providers: List<Provider> by derivedStateOf {
        MVP_PROVIDERS + (settings?.customProviders ?: emptyList())
    }

    val visibleProviders: List<Provider> by derivedStateOf {
        val selected = settings?.selectedProviders ?: emptySet()
        providers.filter { it.key in selected }
    }

    /** The zoom shown in the top bar. Zoom buttons apply it to every pane, or the fullscreen one. */
    var globalZoom by mutableIntStateOf(50)
        private set

    /** Key of the pane shown fullscreen, or null for the grid. */
    var fullScreenPane by mutableStateOf<String?>(null)
        private set

    var addressText by mutableStateOf<String?>(null)
        private set

    private val panes = mutableStateMapOf<String, PaneState>()

    private val priceReader = PriceReader(application)

    private val chatGpt = ChatGptAccount.get(application)

    /** The shopping chat on the landing screen. */
    val shopping = ShoppingSession(
        viewModelScope,
        chatGpt,
        priceReader,
        PageScripts(application),
        debugLog = application.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0,
        debugDir = application.takeIf { it.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0 }?.getExternalFilesDir(null),
        feeFile = java.io.File(application.filesDir, "site_fees.json"),
        chatStore = com.opencompares.android.shopping.ChatStore(java.io.File(application.filesDir, "chats")),
        healthFile = java.io.File(application.filesDir, "site_health.json"),
        hintsFile = java.io.File(application.filesDir, "site_hints.json"),
        memoryFile = java.io.File(application.filesDir, "memory.json")
    )

    // Site setup: login and delivery location on each marketplace

    private val statusReader = SiteStatusReader(application)
    private val statusMemory = SiteStatusMemory(application)

    /** What each pane last said about login and delivery location. */
    val siteStatus = mutableStateMapOf<String, SiteStatus>()

    /** The phone's own location, as latitude and longitude. */
    var phonePoint by mutableStateOf<Pair<Double, Double>?>(null)
        private set

    var placeLookup by mutableStateOf<PlaceLookup>(PlaceLookup.Idle)
        private set

    /** A typed-in delivery place, or null for the phone's location. */
    val deliveryPlace: DeliveryPlace? get() = settings?.deliveryPlace

    /** Where the shopper wants delivery: the typed-in place, else the phone's location. */
    val deliveryPoint: Pair<Double, Double>?
        get() = deliveryPlace?.let { it.lat to it.lon } ?: phonePoint

    /** Sites used without logging in, by the shopper's choice. */
    val skippedLogin: Set<String> get() = settings?.skippedLogin ?: emptySet()

    /** Sites used with their own idea of the shopper's area, by the shopper's choice. */
    val skippedLocation: Set<String> get() = settings?.skippedLocation ?: emptySet()

    fun refreshStatus(key: String, store: PaneWebViewStore) {
        val view = store.view(key) ?: return
        viewModelScope.launch {
            val before = siteStatus[key] ?: statusMemory.load(key)
            val now = statusReader.read(view)?.over(before) ?: return@launch
            siteStatus[key] = now
            statusMemory.save(key, now)
            // New login or address: prices may differ, so don't reuse this site's saved results.
            if (before != null && (before.login != now.login || before.location != now.location || before.label != now.label)) {
                shopping.forgetSite(key)
            }
        }
    }

    fun refreshStatuses(store: PaneWebViewStore) = visibleProviders.forEach { refreshStatus(it.key, store) }

    /** Use a site without logging in (or undo that). The site stays in searches. */
    fun skipLogin(key: String, skip: Boolean) {
        val current = settings ?: return
        saveSettings(current.copy(skippedLogin = if (skip) current.skippedLogin + key else current.skippedLogin - key))
    }

    /** Use a site with whatever area it picked (or undo that). The site stays in searches. */
    fun skipLocation(key: String, skip: Boolean) {
        val current = settings ?: return
        saveSettings(current.copy(skippedLocation = if (skip) current.skippedLocation + key else current.skippedLocation - key))
    }

    fun usePhoneLocation() {
        val current = settings ?: return
        placeLookup = PlaceLookup.Idle
        saveSettings(current.copy(deliveryPlace = null))
    }

    /** Finds a typed area or pincode and uses it as the delivery location for every site. */
    fun useTypedPlace(query: String) {
        val q = query.trim()
        if (q.isEmpty() || placeLookup == PlaceLookup.Searching) return
        placeLookup = PlaceLookup.Searching
        viewModelScope.launch {
            val place = findPlace(q)
            val current = settings
            if (place == null || current == null) {
                placeLookup = PlaceLookup.Failed("Couldn't find \"$q\". Try an area and city, or a pincode.")
            } else {
                placeLookup = PlaceLookup.Idle
                saveSettings(current.copy(deliveryPlace = place))
            }
        }
    }

    /**
     * Why a site's prices may not suit the shopper, or null when all looks right.
     * Login walls are reported by the shopping run itself.
     */
    fun siteWarning(key: String): String? {
        val status = siteStatus[key] ?: return null
        val name = providers.firstOrNull { it.key == key }?.displayName ?: key
        val point = deliveryPoint
        val far = point?.let { status.distanceKmFrom(it.first, it.second) }?.takeIf { it > FAR_AWAY_KM }
        return when {
            status.location == LocationState.Missing -> "$name has no delivery address set, so its prices may be for another area."
            status.location == LocationState.Guessed ->
                "$name is guessing your area" + (status.label?.let { " ($it)" } ?: "") + ", so its prices may not be for your address."
            far != null -> "$name is delivering to ${status.label ?: "another address"}, ${Math.round(far)} km from your location."
            else -> null
        }
    }

    /** True when login and address are each either done or skipped by the shopper. */
    fun siteReady(key: String): Boolean {
        val status = siteStatus[key] ?: return false
        val loginOk = status.login == LoginState.In || key in skippedLogin
        val placeOk = (status.location == LocationState.Set && siteWarning(key) == null) || key in skippedLocation
        return loginOk && placeOk
    }

    private suspend fun findPlace(query: String): DeliveryPlace? {
        if (!Geocoder.isPresent()) return null
        val geocoder = Geocoder(getApplication(), Locale.getDefault())
        // The marketplaces are Indian, so look there first.
        val q = if (query.contains("india", ignoreCase = true)) query else "$query, India"
        val address: Address? = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                suspendCancellableCoroutine { cont ->
                    geocoder.getFromLocationName(q, 1, object : Geocoder.GeocodeListener {
                        override fun onGeocode(results: MutableList<Address>) = cont.resume(results.firstOrNull())
                        override fun onError(errorMessage: String?) = cont.resume(null)
                    })
                }
            } else {
                withContext(Dispatchers.IO) {
                    @Suppress("DEPRECATION")
                    geocoder.getFromLocationName(q, 1)?.firstOrNull()
                }
            }
        } catch (_: Exception) {
            null
        }
        return address?.let {
            val label = listOfNotNull(it.subLocality, it.locality, it.postalCode).distinct().joinToString(", ").ifEmpty { query }
            DeliveryPlace(label, it.latitude, it.longitude)
        }
    }

    val autoMode: Boolean get() = settings?.autoMode ?: false
    val autoEmptyFirst: Boolean get() = settings?.autoEmptyFirst ?: false

    /** What the fill dialog starts with for what a cart holds already: the last choice, else Match my list. */
    val fillMode: FillMode get() = FillMode.of(settings?.fillMode) ?: FillMode.Match

    /** The shopper finished or skipped the first-run setup: it doesn't open by itself again. */
    fun finishSetup() {
        val current = settings ?: return
        if (!current.setupDone) saveSettings(current.copy(setupDone = true))
    }

    /** Turns a site on or off from the setup; at least one stays on. */
    fun setSiteOn(key: String, on: Boolean) {
        val current = settings ?: return
        val next = if (on) current.selectedProviders + key else current.selectedProviders - key
        if (next.isNotEmpty()) saveSettings(current.copy(selectedProviders = next))
    }

    fun setAutoMode(on: Boolean, emptyFirst: Boolean) {
        val current = settings ?: return
        saveSettings(current.copy(autoMode = on, autoEmptyFirst = emptyFirst))
    }

    /**
     * Sends a chat message. The assistant may go on to search or fill the carts; in auto mode
     * a changed list goes on to filled carts and real totals.
     */
    fun sendShopping(store: PaneWebViewStore, text: String) {
        // The assistant may search or read pages, which needs every pane on screen (under the
        // chat); a site left full screen would also keep the shopper from watching the run.
        fullScreenPane = null
        shopping.send(text, paneDriver(store), if (autoMode) AutoRun(autoEmptyFirst) else null)
    }

    /**
     * A product shared from a shopping app: the assistant reads it on its site and finds it on
     * the others. False when nothing in [text] is a product or a link.
     */
    fun compareShared(store: PaneWebViewStore, text: String?, subject: String?): Boolean {
        val shared = com.opencompares.android.shopping.SharedProduct.parse(text, subject) ?: return false
        fullScreenPane = null
        val name = shared.site?.let { key -> providers.firstOrNull { it.key == key }?.displayName }
        shopping.sendShared(shared, name, paneDriver(store), if (autoMode) AutoRun(autoEmptyFirst) else null)
        return true
    }

    /**
     * Searches from a photo: the assistant looks at it, says what it shows and finds that on
     * the sites. [fresh] for a photo shared from another app. [onUnreadable] when the photo
     * can't be opened.
     */
    fun sendPhoto(store: PaneWebViewStore, uri: android.net.Uri, note: String, fresh: Boolean = false, onUnreadable: () -> Unit = {}) {
        viewModelScope.launch {
            val jpeg = withContext(Dispatchers.IO) { com.opencompares.android.shopping.ShopperPhoto.read(getApplication(), uri) }
            if (jpeg == null) {
                onUnreadable()
                return@launch
            }
            fullScreenPane = null
            shopping.sendPhoto(jpeg, note, paneDriver(store), if (autoMode) AutoRun(autoEmptyFirst) else null, fresh)
        }
    }

    /** Searches every visible pane for each item on the shopping list. */
    fun findBestPrices(store: PaneWebViewStore) {
        // Every pane must be on screen (under the chat) to load and render its results.
        fullScreenPane = null
        shopping.findBestPrices(paneDriver(store))
    }

    /** Puts each confirmed site's items in its cart and reads the real bills; [mode] says what happens to what's there. */
    fun fillCarts(store: PaneWebViewStore, result: BasketResult, siteKeys: List<String>, mode: FillMode) {
        settings?.takeIf { it.fillMode != mode.name }?.let { saveSettings(it.copy(fillMode = mode.name)) }
        fullScreenPane = null
        shopping.fillCarts(paneDriver(store), result, siteKeys, mode)
    }

    /** Takes back out what the app put in one site's cart. */
    fun emptyAdded(store: PaneWebViewStore, cart: SiteCart) {
        fullScreenPane = null
        shopping.emptyAdded(paneDriver(store), cart)
    }

    /** Reads one site's cart again for a bills card, without adding anything. */
    fun checkCartAgain(store: PaneWebViewStore, cardId: Long, cart: SiteCart) {
        shopping.checkCartAgain(paneDriver(store), cardId, cart)
    }

    /** Reads a site's cart line by line for the chat, without changing it. */
    fun showCart(store: PaneWebViewStore, key: String) {
        shopping.showCart(paneDriver(store), key)
    }

    /** Reads a site's bill again for today's fees, without changing its cart. */
    fun recheckFees(store: PaneWebViewStore, key: String) {
        shopping.recheckFees(paneDriver(store), key)
    }

    /** The chat is going out of sight, to the sites: note the carts' badges. */
    fun chatHidden() {
        shopping.cartsAway(knownBadges())
    }

    /** The chat is back: say in it which carts the shopper changed on the sites meanwhile. */
    fun chatShown(store: PaneWebViewStore) {
        shopping.cartsBack(paneDriver(store), ::knownBadges)
    }

    /** Each site's cart badge as its pane's last page load showed it. */
    private fun knownBadges(): Map<String, Int> =
        siteStatus.mapNotNull { (key, status) -> status.cartCount?.let { key to it } }.toMap()

    fun keepPlan(store: PaneWebViewStore, comparison: CartComparison) {
        fullScreenPane = null
        shopping.keepPlan(paneDriver(store), comparison)
    }

    /** Visible sites whose cart page the app knows, so it can empty them. */
    val cartSites: List<Provider> get() = visibleProviders.filter { it.cartUrl != null }

    /** Takes everything out of the chosen sites' carts. */
    fun emptyCarts(store: PaneWebViewStore, siteKeys: List<String>) {
        fullScreenPane = null
        shopping.emptyCarts(paneDriver(store), siteKeys)
    }

    /** Shows a site's cart full screen, to check out there; without a known cart page, the site itself. */
    fun openCart(key: String) {
        val provider = providers.firstOrNull { it.key == key } ?: return
        provider.cartUrl?.let { url -> updatePane(key) { it.navigate(shopping.cartPage(key, url)) } }
        fullScreenPane = key
    }

    private fun paneDriver(store: PaneWebViewStore): PaneDriver = object : PaneDriver {
        // Read each time: the chat can turn sites on and off during a run.
        override val siteKeys: List<String>
            get() = visibleProviders
                .filter { pane(it).error?.kind != PaneError.Kind.Crashed }
                .map { it.key }

        override val stoppedSites: List<String> get() = crashedSites

        override val allSites: List<String> get() = providers.map { it.key }

        override fun useSites(keys: Set<String>) {
            settings?.let { saveSettings(it.copy(selectedProviders = keys)) }
        }

        override fun warning(key: String) = siteWarning(key)

        override fun desktopView(key: String): Boolean = panes[key]?.desktopMode ?: providers.firstOrNull { it.key == key }?.desktop ?: false

        override fun cartUrl(key: String) = providers.firstOrNull { it.key == key }?.cartUrl

        override suspend fun cartCount(key: String): Int? =
            statusReader.read(store.view(key))?.over(siteStatus[key])?.also { siteStatus[key] = it }?.cartCount

        override fun siteName(key: String) = providers.firstOrNull { it.key == key }?.displayName ?: key

        override fun searchUrl(key: String, query: String) =
            providers.firstOrNull { it.key == key }?.buildUrl(query)

        override fun navigate(key: String, url: String) = updatePane(key) { it.navigate(url) }

        override fun loads(key: String) = panes[key]?.loads ?: 0

        override fun view(key: String) = store.view(key)

        override fun showAllPanes() {
            fullScreenPane = null
        }
    }

    /** Shows [url] in [key]'s pane; [fullScreen] shows that pane over the whole screen. */
    fun openOffer(key: String, url: String, fullScreen: Boolean = false) {
        if (!url.startsWith("https://") && !url.startsWith("http://")) return
        updatePane(key) { it.navigate(url) }
        if (fullScreen || fullScreenPane != null) fullScreenPane = key
    }

    /**
     * Shows a product with no page of its own on its site, full screen: searched for there, and
     * its card tapped (Amazon Now shows it over the search).
     */
    fun showOnSite(store: PaneWebViewStore, key: String, offer: Offer, search: String) {
        shopping.showOnSite(paneDriver(store), key, offer, search)
        fullScreenPane = key
    }

    /** Reads a product's page for the chat's product view. */
    fun readProductPage(store: PaneWebViewStore, key: String, offer: Offer) {
        shopping.readPage(paneDriver(store), key, offer)
    }

    init {
        // The run notification's Stop button.
        viewModelScope.launch {
            ShoppingRunService.stops.collect {
                Log.i("OCShop", "stopping the run from its notification")
                shopping.stop()
            }
        }
        viewModelScope.launch {
            repository.settings.collect { loaded ->
                settings = loaded
                AppLocation.manualPlace = loaded.deliveryPlace
                if (fullScreenPane != null && fullScreenPane !in loaded.selectedProviders) fullScreenPane = null
            }
        }
        viewModelScope.launch {
            var lastGeocoded: Location? = null
            AppLocation.lastLocation.collect { loc ->
                phonePoint = loc?.let { it.latitude to it.longitude }
                if (loc == null) {
                    addressText = null
                    return@collect
                }
                // GPS updates arrive often; only look the address up again after a real move.
                val previous = lastGeocoded
                if (previous != null && addressText != null && previous.distanceTo(loc) < 100f) return@collect
                lastGeocoded = loc
                addressText = lookUpAddress(loc)
            }
        }
    }

    fun pane(provider: Provider): PaneState = panes[provider.key] ?: PaneState.initial(provider)

    private fun updatePane(key: String, change: (PaneState) -> PaneState) {
        val provider = providers.firstOrNull { it.key == key } ?: return
        panes[key] = change(panes[key] ?: PaneState.initial(provider))
    }

    // Navigation

    fun goHome(key: String) {
        val provider = providers.firstOrNull { it.key == key } ?: return
        updatePane(key) { it.navigate(provider.home()) }
    }

    fun goBack(key: String) = updatePane(key) { it.back() }

    fun reload(key: String) = updatePane(key) { it.reload() }

    fun toggleDesktop(key: String) = updatePane(key) { it.toggleDesktop() }

    fun retry(key: String) = updatePane(key) { it.retry() }

    /** Sites that are on whose page crashed, waiting to be built again. */
    val crashedSites: List<String>
        get() = visibleProviders.filter { pane(it).error?.kind == PaneError.Kind.Crashed }.map { it.key }

    /** When each pane was last rebuilt by itself after its page crashed, as elapsed realtime. */
    private val rebuiltAt = mutableMapOf<String, Long>()

    /**
     * Rebuilds a crashed pane without waiting for a tap on Reload, while a run needs it; at most
     * once a minute per pane, so a page that keeps running the phone out of memory stays down.
     */
    fun rebuildCrashed(key: String) {
        val now = SystemClock.elapsedRealtime()
        val last = rebuiltAt[key]
        if (last != null && now - last < 60_000L) return
        rebuiltAt[key] = now
        updatePane(key) { if (it.error?.kind == PaneError.Kind.Crashed) it.retry() else it }
    }

    // Layout

    fun openFullscreen(key: String) {
        fullScreenPane = key
    }

    fun exitFullscreen() {
        fullScreenPane = null
    }

    fun zoomIn() = changeZoom(+5)

    fun zoomOut() = changeZoom(-5)

    private fun changeZoom(step: Int) {
        globalZoom = (globalZoom + step).coerceIn(5, 100)
        val targets = fullScreenPane?.let { listOf(it) } ?: visibleProviders.map { it.key }
        targets.forEach { key -> updatePane(key) { it.copy(zoom = globalZoom) } }
    }

    fun saveSettings(newSettings: AppSettings) {
        settings = newSettings
        AppLocation.manualPlace = newSettings.deliveryPlace
        if (fullScreenPane != null && fullScreenPane !in newSettings.selectedProviders) fullScreenPane = null
        viewModelScope.launch { repository.save(newSettings) }
    }

    // Events from the WebViews

    fun onPageStarted(key: String) = updatePane(key) { it.started() }

    fun onProgress(key: String, percent: Int) = updatePane(key) { it.copy(progress = percent) }

    fun onPageFinished(key: String, url: String, canGoBack: Boolean) =
        updatePane(key) { it.finished(url, canGoBack) }

    fun onMainFrameError(key: String, url: String, errorCode: Int) =
        updatePane(key) { it.failed(url, errorCode) }

    fun onRenderProcessGone(key: String) = updatePane(key) { it.crashed() }

    // Location

    private suspend fun lookUpAddress(loc: Location): String? {
        val geocoder = Geocoder(getApplication(), Locale.getDefault())
        val address: Address? = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                suspendCancellableCoroutine { cont ->
                    geocoder.getFromLocation(loc.latitude, loc.longitude, 1, object : Geocoder.GeocodeListener {
                        override fun onGeocode(results: MutableList<Address>) = cont.resume(results.firstOrNull())
                        override fun onError(errorMessage: String?) = cont.resume(null)
                    })
                }
            } else {
                withContext(Dispatchers.IO) {
                    @Suppress("DEPRECATION")
                    geocoder.getFromLocation(loc.latitude, loc.longitude, 1)?.firstOrNull()
                }
            }
        } catch (_: Exception) {
            null
        }
        return address?.let {
            listOfNotNull(it.subLocality, it.locality, it.adminArea, it.postalCode)
                .joinToString(", ")
                .ifEmpty { null }
        }
    }
}
