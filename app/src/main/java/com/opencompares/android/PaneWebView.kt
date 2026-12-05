package com.opencompares.android

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.widget.Toast
import com.opencompares.android.web.AppLinks
import android.content.Context
import android.graphics.Bitmap
import android.os.Message
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

/** What a pane's WebView reports back. Implementations must be safe to call at any time. */
interface PaneWebViewEvents {
    fun onPageStarted(url: String)
    fun onProgress(percent: Int)
    fun onPageFinished(url: String, canGoBack: Boolean)
    fun onMainFrameError(url: String, errorCode: Int, description: String)

    /** The page's renderer died. The view is already destroyed when this is called. */
    fun onRenderProcessGone()
}

/**
 * A pane's WebView plus a record of what it has already applied from [PaneState].
 * Because the record lives on the view, moving the view between the grid and
 * fullscreen never repeats a navigation or a reload.
 */
class PaneWebView(context: Context) : ScrollChainingWebView(context) {
    var events: PaneWebViewEvents? = null
    var appliedNavId = 0
    var appliedReloadId = 0
    var appliedBackId = 0
    var appliedZoom: Int? = null

    /** Zoom the next finished page should get. */
    var targetZoom = 50
    var systemUserAgent: String = ""
    /** When the shopper last touched this pane with a finger, as [SystemClock.uptimeMillis]. */
    var lastShopperTouch = 0L
    /** The WebView's own client hints (a phone's), to put back when desktop view is turned off. */
    var systemHints: UserAgentMetadata? = null
    /** Whether the client hints now say desktop; null before they were first set. */
    var desktopHints: Boolean? = null
    var isDestroyed = false
        private set

    /**
     * Tells the page its window shows even while it doesn't. With the app out of sight a page
     * is hidden and gets no animation frames, and some sites (Zepto, Instamart) then never draw
     * their search results, so a run going on out of sight read them as blank.
     */
    var showAlways = false
        set(value) {
            if (field == value) return
            field = value
            super.onWindowVisibilityChanged(if (value) View.VISIBLE else windowVisibility)
        }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(if (showAlways) View.VISIBLE else visibility)
    }

    fun destroyNow() {
        if (isDestroyed) return
        isDestroyed = true
        (parent as? ViewGroup)?.removeView(this)
        events = null
        chainTarget = null
        stopLoading()
        destroy()
    }
}

/**
 * Owns one WebView per marketplace for as long as the compare screen lives.
 * Composables borrow views from here instead of creating their own, so a page
 * survives being scrolled away, opened fullscreen, or closed from fullscreen.
 */
class PaneWebViewStore {
    private val views = mutableMapOf<String, PaneWebView>()

    /** Returns this pane's view, creating it if needed, detached and ready to attach. */
    fun obtain(key: String, context: Context, create: (Context) -> PaneWebView): PaneWebView {
        val existing = views[key]?.takeUnless { it.isDestroyed }
        val view = existing ?: create(context).also { it.showAlways = showAlways; views[key] = it }
        (view.parent as? ViewGroup)?.removeView(view)
        return view
    }

    /** The live WebView for a pane, if it has one. Callers must not keep the reference. */
    fun view(key: String): PaneWebView? = views[key]?.takeUnless { it.isDestroyed }

    /** Frees panes whose marketplace is no longer selected. */
    fun retainOnly(keys: Set<String>) {
        views.keys.filterNot { it in keys }.forEach { key -> views.remove(key)?.destroyNow() }
    }

    fun forget(key: String) {
        views.remove(key)
    }

    private var paused = false

    private var showAlways = false

    /** While a run needs the sites, their pages stay shown even with the app out of sight. */
    fun showAlways(on: Boolean) {
        showAlways = on
        views.values.forEach { it.showAlways = on }
    }

    /**
     * The app is out of sight and nothing is running in the sites: pause them. A shopping run
     * keeps them going, since every step runs a script in a site's page.
     */
    fun onPause() {
        if (paused) return
        paused = true
        views.values.forEach { it.onPause() }
        // JavaScript timers are shared by every WebView in the app, so they pause only when no
        // screen needs its sites: a second copy of the app's screen going out of sight must not
        // freeze the sites of the one on screen.
        if (sharedTimers.idle(this)) views.values.firstOrNull()?.pauseTimers()
    }

    /**
     * The app is visible again, or a run needs the sites. Timers are always resumed, even
     * without a matching pause: paused timers freeze every site, which then never finishes
     * loading or opening popups.
     */
    fun onResume() {
        paused = false
        sharedTimers.live(this)
        views.values.firstOrNull()?.resumeTimers()
        views.values.forEach { it.onResume() }
    }

    fun destroyAll() {
        sharedTimers.idle(this)
        views.values.forEach { it.destroyNow() }
        views.clear()
    }

    private companion object {
        val sharedTimers = SharedTimers()
    }
}

/**
 * Tracks which owners need the app's JavaScript timers running. WebView's pauseTimers and
 * resumeTimers act on every WebView in the process, so one owner going idle may pause them
 * only once no other owner is live.
 */
internal class SharedTimers {
    private val live = mutableSetOf<Any>()

    /** [owner] needs timers running. */
    fun live(owner: Any) {
        live += owner
    }

    /** [owner] no longer needs timers; returns whether they may pause now. */
    fun idle(owner: Any): Boolean {
        live -= owner
        return live.isEmpty()
    }
}

/** Schemes a pane loads itself. Anything else is an app link and is ignored. */
/** A link to another app opens it if the shopper touched the pane this recently (ms). */
private const val SHOPPER_TOUCH_MS = 10_000L

/** How long a pop-up window may take to say where it goes (ms). */
private const val POPUP_WAIT_MS = 10_000L

/**
 * Opens [url] in the app it is for: a payment app, or the app an "open in app" link names.
 * Without one, an intent:// link's web fallback loads in the pane; otherwise a short note says so.
 */
private fun PaneWebView.openInApp(url: String) {
    val intent = runCatching {
        if (url.startsWith("intent:", ignoreCase = true)) Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
        else Intent(Intent.ACTION_VIEW, Uri.parse(url))
    }.getOrNull() ?: return
    // Only what a browser would open: no named component and no selector.
    intent.addCategory(Intent.CATEGORY_BROWSABLE)
    intent.component = null
    intent.selector = null
    if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        val fallback = AppLinks.fallbackUrl(url)
        if (fallback != null) loadUrl(fallback)
        else Toast.makeText(context, "No app on this phone can open that link.", Toast.LENGTH_SHORT).show()
    } catch (e: SecurityException) {
        Toast.makeText(context, "That link can't be opened from here.", Toast.LENGTH_SHORT).show()
    }
}

/** A modern desktop Chrome UA to request desktop sites reliably. */
private const val DESKTOP_USER_AGENT =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

/**
 * Shows one marketplace pane's WebView and applies [pane] to it.
 *
 * - Navigates when [PaneState.navId] changes, reloads when [PaneState.reloadId]
 *   changes and goes back when [PaneState.backId] changes
 * - Applies the mobile or desktop user agent and the pane zoom
 * - Hands drags the page can't use to [scrollChain] (null keeps every drag)
 */
@Composable
fun PaneWebViewHost(
    provider: Provider,
    pane: PaneState,
    store: PaneWebViewStore,
    events: PaneWebViewEvents,
    scrollChain: ScrollChainTarget?,
    modifier: Modifier = Modifier
) {
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            store.obtain(provider.key, ctx) { createPaneWebView(it, provider, pane, store) }
        },
        update = { wv ->
            if (wv.isDestroyed) return@AndroidView
            wv.events = events
            wv.chainTarget = scrollChain
            applyPaneState(wv, provider, pane)
        },
        // The store owns the view; leaving composition must not destroy it.
        onRelease = { }
    )
}

private fun desiredUserAgent(wv: PaneWebView, provider: Provider, pane: PaneState): String = when {
    pane.desktopMode -> DESKTOP_USER_AGENT
    provider.overrideUserAgent != null -> provider.overrideUserAgent
    else -> wv.systemUserAgent
}

/**
 * Sets the pane's user agent and, in desktop view, its client hints too. A WebView tells sites
 * it is a phone in its hints (Sec-CH-UA-Mobile) whatever its user agent says, and some sites,
 * Flipkart among them, then serve their phone pages.
 */
private fun PaneWebView.useAgent(ua: String, desktop: Boolean) {
    if (settings.userAgentString != ua) settings.userAgentString = ua
    if (desktopHints == desktop || !WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) return
    val own = systemHints ?: WebSettingsCompat.getUserAgentMetadata(settings).also { systemHints = it }
    val hints = if (desktop) {
        UserAgentMetadata.Builder(own).setMobile(false).setPlatform("Linux").setPlatformVersion("").setModel("").build()
    } else own
    WebSettingsCompat.setUserAgentMetadata(settings, hints)
    desktopHints = desktop
}

private fun applyPaneState(wv: PaneWebView, provider: Provider, pane: PaneState) {
    wv.useAgent(desiredUserAgent(wv, provider, pane), pane.desktopMode)

    wv.targetZoom = pane.zoom
    var navigated = false
    if (wv.appliedNavId != pane.navId) {
        wv.appliedNavId = pane.navId
        wv.appliedZoom = pane.zoom
        wv.loadUrl(pane.navUrl)
        navigated = true
    }

    if (wv.appliedZoom != pane.zoom) {
        wv.evaluateJavascript(pageSetupScript(cssViewportWidth(wv, pane.zoom)), null)
        wv.appliedZoom = pane.zoom
    }

    if (wv.appliedReloadId != pane.reloadId) {
        wv.appliedReloadId = pane.reloadId
        // A fresh navigation already loads the page with the new settings.
        if (!navigated) wv.reload()
    }

    if (wv.appliedBackId != pane.backId) {
        wv.appliedBackId = pane.backId
        if (wv.canGoBack()) wv.goBack()
    }
}

// The touch listener only claims the gesture and returns false, so clicks still reach the page.
@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
private fun createPaneWebView(
    ctx: Context,
    provider: Provider,
    pane: PaneState,
    store: PaneWebViewStore
): PaneWebView = PaneWebView(ctx).apply {
    // AndroidView would otherwise use WRAP_CONTENT, and a wrap-content WebView tells pages
    // the screen is 0 px tall: CSS 100vh becomes 0 and full-height sheets such as
    // location pickers and login popups open empty.
    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    settings.setSupportZoom(true)
    settings.builtInZoomControls = false
    settings.displayZoomControls = false
    settings.javaScriptCanOpenWindowsAutomatically = true
    settings.setSupportMultipleWindows(true)
    settings.loadsImagesAutomatically = true
    settings.cacheMode = WebSettings.LOAD_DEFAULT
    settings.useWideViewPort = true
    settings.loadWithOverviewMode = false
    settings.mediaPlaybackRequiresUserGesture = false
    settings.setGeolocationEnabled(true)
    // Off-screen pre-raster is left off: with every pane alive it would keep a
    // full set of rendered tiles in memory per pane, too much for low-end phones.

    // Some providers load http assets.
    settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW

    // Cookies, including third-party ones, keep logins and sessions working.
    CookieManager.getInstance().setAcceptCookie(true)
    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

    isNestedScrollingEnabled = false
    overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
    isVerticalScrollBarEnabled = true
    isHorizontalScrollBarEnabled = true
    scrollBarStyle = View.SCROLLBARS_INSIDE_OVERLAY
    isClickable = true
    isFocusable = true
    isFocusableInTouchMode = true

    systemUserAgent = settings.userAgentString
    useAgent(desiredUserAgent(this, provider, pane), pane.desktopMode)

    // The pane keeps every touch. Drags the page can't use reach the grid via chainTarget.
    setOnTouchListener { v, event ->
        if (event.action == MotionEvent.ACTION_DOWN || event.action == MotionEvent.ACTION_MOVE) {
            v.parent?.requestDisallowInterceptTouchEvent(true)
        }
        // A real finger: the app's own taps and swipes in a run come from device 0.
        if (event.deviceId != 0) lastShopperTouch = SystemClock.uptimeMillis()
        false
    }

    webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
            // Links another app opens (a payment app when the shopper pays on the site, or an
            // "open in app" link) can't load in a WebView. They open that app only when the
            // shopper's own touch led to them; otherwise the pane stays where it is.
            val url = request?.url?.toString() ?: return false
            val kind = AppLinks.kind(url)
            if (kind == AppLinks.Kind.Web) return false
            val touchedJustNow = SystemClock.uptimeMillis() - lastShopperTouch < SHOPPER_TOUCH_MS
            if (AppLinks.mayOpen(kind, request.hasGesture(), touchedJustNow)) openInApp(url)
            return true
        }

        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            super.onPageStarted(view, url, favicon)
            if (url != null) events?.onPageStarted(url)
        }

        override fun onPageCommitVisible(view: WebView?, url: String?) {
            super.onPageCommitVisible(view, url)
            if (isDestroyed) return
            // Before the new page's first frame, so it draws at the pane's zoom instead of at
            // full size until it finishes loading. Done here rather than in a document-start
            // script, which tripped Zepto's bot check and left Instamart's search blank.
            evaluateJavascript(pageSetupScript(cssViewportWidth(this@apply, targetZoom)), null)
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            super.onPageFinished(view, url)
            if (isDestroyed) return
            // Widen the CSS viewport so the page renders at the pane's zoom.
            evaluateJavascript(pageSetupScript(cssViewportWidth(this@apply, targetZoom)), null)
            appliedZoom = targetZoom
            if (url != null) events?.onPageFinished(url, canGoBack())
        }

        override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
            // Failed images or scripts are normal; only a failed page is worth showing.
            if (request?.isForMainFrame != true) return
            events?.onMainFrameError(
                request.url.toString(),
                error?.errorCode ?: WebViewClient.ERROR_UNKNOWN,
                error?.description?.toString() ?: "Load error"
            )
        }

        override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
            // Without this the whole app is killed when a page's renderer crashes or
            // is reclaimed for memory. Destroy just this view and let the pane offer a reload.
            val listener = events
            store.forget(provider.key)
            destroyNow()
            listener?.onRenderProcessGone()
            return true
        }
    }

    webChromeClient = object : WebChromeClient() {
        override fun onProgressChanged(view: WebView?, newProgress: Int) {
            events?.onProgress(newProgress)
        }

        override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: GeolocationPermissions.Callback?) {
            if (origin == null || callback == null) return
            // Auto-allow; the app controls the actual data via the JS interface.
            callback.invoke(origin, true, true)
        }

        // A link that opens a new window (target=_blank, window.open; adverts do this) opens
        // in the pane instead. A WebView can't host its own pop-up, so a throwaway one takes
        // the window, hands its address to the pane, and goes. Pop-ups nobody tapped for are refused.
        override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?): Boolean {
            val pane = view as? PaneWebView ?: return false
            val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
            if (!isUserGesture || pane.isDestroyed) return false
            val popup = WebView(pane.context)
            var handed = false
            fun hand(url: String?) {
                if (handed || url.isNullOrEmpty() || url == "about:blank") return
                handed = true
                if (AppLinks.kind(url) == AppLinks.Kind.Web) pane.loadUrl(url) else pane.openInApp(url)
                popup.post { popup.destroy() }
            }
            popup.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(v: WebView?, request: WebResourceRequest?): Boolean {
                    hand(request?.url?.toString())
                    return true
                }

                override fun onPageStarted(v: WebView?, url: String?, favicon: Bitmap?) {
                    hand(url)
                    v?.stopLoading()
                }
            }
            // One that never goes anywhere is let go too.
            pane.postDelayed({ if (!handed) { handed = true; popup.destroy() } }, POPUP_WAIT_MS)
            transport.webView = popup
            resultMsg.sendToTarget()
            return true
        }
    }

    // Keep the initial scale at 100; zoom works by widening the CSS viewport instead.
    setInitialScale(100)
    addJavascriptInterface(LocationBridge(), LocationBridge.NAME)
    // Before any page script runs, so sites that ask for location while loading get it.
    // Older WebViews fall back to installing it when a page finishes loading.
    if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
        WebViewCompat.addDocumentStartJavaScript(this, GEO_SHIM, setOf("*"))
        WebViewCompat.addDocumentStartJavaScript(this, NO_SERVICE_WORKER, NO_SERVICE_WORKER_SITES)
    }

    // New panes start where the pane last was, e.g. after a crash recovery.
    appliedNavId = pane.navId
    appliedReloadId = pane.reloadId
    appliedBackId = pane.backId
    targetZoom = pane.zoom
    appliedZoom = pane.zoom
    loadUrl(pane.currentUrl)
}

/**
 * Exposes the shopper's delivery location to pages as window.androidGeo: the place they
 * typed in, or else the phone's location. Every site gets the same one.
 */
class LocationBridge {
    @JavascriptInterface
    fun getLastLocation(): String {
        val (lat, lon, acc) = AppLocation.deliveryPoint() ?: return "null"
        return "{\"lat\":$lat,\"lon\":$lon,\"acc\":$acc}"
    }

    companion object {
        const val NAME = "androidGeo"
    }
}

/** CSS viewport width that makes the page render at [zoomPercent] of its normal size. */
private fun cssViewportWidth(wv: WebView, zoomPercent: Int): Int {
    val density = wv.resources.displayMetrics.density
    val widthPx = if (wv.width > 0) wv.width else wv.measuredWidth
    val widthDp = (widthPx / density).takeIf { it > 0 } ?: 360f
    return (widthDp * (100f / zoomPercent.coerceIn(5, 100))).coerceAtLeast(360f).toInt()
}

/**
 * Makes navigator.geolocation answer with the shopper's delivery location from
 * [LocationBridge], so every site's "use my location" gets the same place. With no
 * location available, sites get an error and offer to type an address instead.
 */
private val GEO_SHIM = """
    (function () {
      try {
        if (window.__ocGeoInstalled || !window.${LocationBridge.NAME} || !navigator.geolocation) return;
        var read = function () {
          try { return JSON.parse(window.${LocationBridge.NAME}.getLastLocation()); } catch (e) { return null; }
        };
        var position = function (l) {
          return {
            coords: { latitude: l.lat, longitude: l.lon, accuracy: l.acc || 50, altitude: null,
                      altitudeAccuracy: null, heading: null, speed: null },
            timestamp: Date.now()
          };
        };
        // Answer asynchronously, as the real API does. A microtask, not a timer, so the
        // answer arrives even if the app has paused JavaScript timers.
        var answer = function (success, error) {
          Promise.resolve().then(function () {
            var l = read();
            if (l) { if (typeof success === "function") success(position(l)); }
            else if (typeof error === "function") {
              error({ code: 2, message: "Location unavailable", PERMISSION_DENIED: 1, POSITION_UNAVAILABLE: 2, TIMEOUT: 3 });
            }
          });
        };
        var nextId = 1;
        var geo = navigator.geolocation;
        geo.getCurrentPosition = function (success, error) { answer(success, error); };
        geo.watchPosition = function (success, error) { answer(success, error); return nextId++; };
        geo.clearWatch = function () {};
        window.__ocGeoInstalled = true;
      } catch (e) {}
    })();
""".trimIndent()

/**
 * Sites whose service worker is kept out of the panes. A service worker runs with the WebView's
 * own phone user agent and client hints, not the pane's, so a page it fetches comes back as the
 * site's phone page: Flipkart's desktop pane got one for about one search in four. Every pane
 * gets the rule, since a pane on the site's phone pages (Flipkart Minutes) would register it again.
 */
private val NO_SERVICE_WORKER_SITES = setOf("https://www.flipkart.com")

/** Removes the site's service worker and refuses a new one (see [NO_SERVICE_WORKER_SITES]). */
private val NO_SERVICE_WORKER = """
    (function () {
      try {
        var sw = navigator.serviceWorker;
        if (!sw || window.__ocNoWorker) return;
        window.__ocNoWorker = true;
        sw.getRegistrations().then(function (rs) { rs.forEach(function (r) { r.unregister(); }); }).catch(function () {});
        sw.register = function () { return Promise.reject(new DOMException("Service workers are off here", "SecurityError")); };
      } catch (e) {}
    })();
""".trimIndent()

/** Sets the viewport width for the pane's zoom, and installs [GEO_SHIM] if it isn't yet. */
private fun pageSetupScript(cssWidth: Int): String = """
    (function(){
      var m=document.querySelector('meta[name=\x76\x69\x65\x77\x70\x6f\x72\x74]');
      if(!m){m=document.createElement('meta');m.setAttribute('name','viewport');document.head.appendChild(m);}
      m.setAttribute('content','width=' + $cssWidth + ', initial-scale=1.0');
    })();
""".trimIndent() + "\n" + GEO_SHIM
