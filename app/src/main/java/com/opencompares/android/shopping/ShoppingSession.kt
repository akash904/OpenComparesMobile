package com.opencompares.android.shopping

import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.webkit.WebView
import androidx.compose.runtime.getValue
import kotlin.math.abs
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.opencompares.android.chatgpt.ChatGptAccount
import com.opencompares.android.web.PaneCapture
import android.graphics.BitmapFactory
import com.opencompares.android.agent.AgentLoop
import com.opencompares.android.agent.AgentEval
import com.opencompares.android.agent.AgentState
import kotlinx.coroutines.CompletableDeferred
import com.opencompares.android.agent.AgentTool
import com.opencompares.android.agent.AgentStep
import com.opencompares.android.agent.ListingBook
import com.opencompares.android.agent.ShoppingAgent
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.opencompares.android.chatgpt.SiwcApiException
import org.json.JSONArray
import com.opencompares.android.prices.Offer
import com.opencompares.android.prices.formatRupees
import com.opencompares.android.web.PageScripts
import com.opencompares.android.web.runPageScript
import org.json.JSONObject
import com.opencompares.android.prices.PageOffers
import com.opencompares.android.prices.PaneReadResult
import com.opencompares.android.prices.PriceReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** One message or card in the shopping chat. */
sealed interface ChatEntry {
    val id: Long

    data class FromUser(
        override val id: Long,
        val text: String,
        /** The shopper sent a photo with it, to search from; the photo itself isn't kept. */
        val photo: Boolean = false
    ) : ChatEntry
    data class FromAssistant(
        override val id: Long,
        val text: String,
        val isError: Boolean = false,
        /** Quick replies for the shopper's next message. */
        val suggestions: List<String> = emptyList(),
        /** The ChatGPT plan's usage limit stopped the request: shown as OpenAI's usage-limit message. */
        val usageLimit: Boolean = false
    ) : ChatEntry
    /**
     * The list after a message, with what that message changed (null for no earlier list).
     * [full] shows every item, as when the shopper asked to see the list; otherwise it is a
     * short note of the change, since the whole list is always in the bar above the message box.
     */
    data class ListCard(
        override val id: Long,
        val items: List<WantedItem>,
        val diff: ListDiff? = null,
        val full: Boolean = false
    ) : ChatEntry
    data class ResultCard(
        override val id: Long,
        val result: BasketResult,
        /** Sites that showed a login page instead of results. */
        val needLogin: List<String>,
        /** Sites that showed nothing usable for any item. */
        val noResults: List<String>,
        /** Sites that asked for a delivery address instead of showing results. */
        val needLocation: List<String> = emptyList(),
        /** Sites whose delivery address may not be the shopper's, in words. */
        val warnings: List<String> = emptyList(),
        /** Says which items reused earlier results instead of being searched again. */
        val reusedNote: String? = null,
        /** A first look by name and size while the agent checks: no buttons, replaced by its card. */
        val draft: Boolean = false
    ) : ChatEntry

    /** Carts the app filled, with each site's real bill. */
    data class CartCard(override val id: Long, val comparison: CartComparison) : ChatEntry

    /** The shopper changed a site's cart on the site itself while away from the chat: [before] and [now] are its badge counts. */
    data class CartChanged(
        override val id: Long,
        val providerKey: String,
        val before: Int,
        val now: Int,
        /** The app has read the changed cart since: its lines are in the carts bar. */
        val read: Boolean = false,
        /** What the changed cart comes to, once read and its bill could be read. */
        val toPay: Double? = null,
        /** Items in the changed cart, once read. */
        val units: Int? = null
    ) : ChatEntry

    /** What a site's cart holds, line by line, as its cart page showed it. */
    data class CartContentsCard(override val id: Long, val contents: CartContents) : ChatEntry

    /** A site wants the shopper to log in or set the address: a button to open it, for when they choose. */
    data class SiteNeedsYou(override val id: Long, val providerKey: String) : ChatEntry

    /**
     * The agent remembered [fact] (in place of [was], if it changed one), or [forgot] it, shown as
     * one line with Undo; [undone] once the shopper took it back.
     */
    data class MemoryNote(
        override val id: Long,
        val fact: MemoryFact,
        val forgot: Boolean,
        val was: MemoryFact? = null,
        val undone: Boolean = false
    ) : ChatEntry
}

/**
 * A product's name cut to about [max] characters at a word, for progress lines: "Pansari
 * 2-Years Aged Premium Quality…" rather than "…Quality Tas".
 */
fun shortName(name: String, max: Int = 40): String {
    if (name.length <= max) return name
    val cut = name.take(max)
    val space = cut.lastIndexOf(' ')
    return (if (space > max / 2) cut.take(space) else cut).trimEnd(' ', '|', '&', ',', '-', '(', '/', ':') + "…"
}

/** What the app is busy with, in words; [withSteps] adds each site's step on its own line. */
fun ShoppingWork.describe(withSteps: Boolean = true): String = when (this) {
    ShoppingWork.Thinking -> "Reading your list…"
    is ShoppingWork.Searching -> "Searching every site for $itemName ($number of $total)…"
    ShoppingWork.Matching -> "ChatGPT is matching products across sites…"
    is ShoppingWork.Acting -> text
    is ShoppingWork.Carting -> if (siteName.isEmpty()) {
        "$title ($number of $total done)" + if (withSteps) "\n$step" else ""
    } else {
        "$siteName: $step" + if (number > 0) " ($number of $total)…" else "…"
    }
    ShoppingWork.Idle -> ""
}

/** What the app is doing in one site's pane, shown on the pane while a run works there. */
data class SiteActivity(val text: String, val state: State) {
    enum class State { Working, Done, NeedsYou }
}

/** What the assistant is busy with. */
sealed interface ShoppingWork {
    data object Idle : ShoppingWork
    data object Thinking : ShoppingWork
    data class Searching(val itemName: String, val number: Int, val total: Int) : ShoppingWork
    data object Matching : ShoppingWork
    /** The shopping agent is using a tool: searching a site, reading a product page. */
    data class Acting(val text: String) : ShoppingWork
    /** Putting items in a site's cart, or reading its bill. */
    data class Carting(
        val siteName: String,
        val step: String,
        val number: Int,
        val total: Int,
        /** What every site is doing, for the line above the per-site steps. */
        val title: String = "Filling carts"
    ) : ShoppingWork
}

/**
 * Auto mode: after a message changes the list (or asks to search or fill the carts), search,
 * fill every site's cart and read the bills in one go. [emptyFirst] empties those carts first.
 */
class AutoRun(val emptyFirst: Boolean)

/** What filling does with what a cart holds already. */
enum class FillMode {
    /** Add what's missing and take out what isn't on the list or is more than wanted, asking first. */
    Match,
    /** Add what's missing; everything else stays. */
    Add,
    /** Take everything out first. */
    Empty;

    companion object {
        fun of(name: String?): FillMode? = entries.firstOrNull { it.name == name }
    }
}

/** Lets a shopping run search in the marketplace panes. */
interface PaneDriver {
    /** Sites to search, in pane order. */
    val siteKeys: List<String>
    /** Sites that are on but whose page stopped (its page process died), left out of [siteKeys]. */
    val stoppedSites: List<String> get() = emptyList()
    /** Every site the app knows, on or off. */
    val allSites: List<String>
    /** Turns these sites on and every other one off, as the Sites settings do. */
    fun useSites(keys: Set<String>)
    fun siteName(key: String): String
    fun searchUrl(key: String, query: String): String?
    fun navigate(key: String, url: String)
    /** Finished page loads so far; see PaneState.loads. */
    fun loads(key: String): Int
    fun view(key: String): WebView?
    /** Why this site's prices may not suit the shopper, such as another delivery address. */
    fun warning(key: String): String?
    /** True when this site's pane shows desktop pages. */
    fun desktopView(key: String): Boolean
    /** The site's cart page, if known. */
    fun cartUrl(key: String): String?
    /** Items already in the site's cart, read fresh from its page; null if unknown. */
    suspend fun cartCount(key: String): Int?
    /** Puts every pane on screen (under the chat): pages only load and draw there. */
    fun showAllPanes()
}

/**
 * The shopping chat: ChatGPT answers the shopper's messages in the context of the chat, keeps
 * the list, and says what to do next; the app searches every site for each item in its pane,
 * has ChatGPT say which listing is the item on each site, and fills the carts. Pack counts and
 * totals are worked out here from the prices read off the pages.
 */
class ShoppingSession(
    private val scope: CoroutineScope,
    private val chatGpt: ChatGptAccount,
    private val reader: PriceReader,
    private val scripts: PageScripts,
    private val debugLog: Boolean,
    /** Debug builds: where tests may leave a file to check by hand. Null in release builds. */
    private val debugDir: java.io.File? = null,
    /** Where the charges seen on sites' bills are kept between runs, on the phone only; null keeps them in memory. */
    private val feeFile: java.io.File? = null,
    /** Where chats are kept on the phone, to open again after the app was closed; null keeps none. */
    private val chatStore: ChatStore? = null,
    /** Where how reading each site has gone is kept on the phone; null keeps it in memory. */
    private val healthFile: java.io.File? = null,
    /** Where what the app learned about each site's pages is kept; null keeps it in memory. */
    private val hintsFile: java.io.File? = null,
    /** Where what the app remembers about the shopper is kept, on the phone only; null keeps it in memory. */
    private val memoryFile: java.io.File? = null
) {
    /** The charges each site showed on bills read lately, to tell what an order would cost there before filling. */
    private val fees: FeeBook = runCatching { feeFile?.takeIf { it.exists() }?.readText()?.let { FeeBook.parse(JSONArray(it)) } }
        .getOrNull() ?: FeeBook()

    /** Goes up with every bill noted, so what shows charges draws again. */
    private var feesVersion by mutableIntStateOf(0)

    /** Notes a bill's charges in [fees], and keeps them on the phone. */
    private fun noteFees(site: String, bill: Bill) {
        val obs = FeeObservation.of(site, bill, System.currentTimeMillis()) ?: return
        fees.record(obs)
        feesVersion++
        val file = feeFile ?: return
        keepFile(file, fees.toJson().toString())
    }

    /** What [site] would likely charge on top of items costing [goods], from its recent bills; null if none is known. */
    fun chargesFor(site: String, goods: Double): FeeEstimate? {
        // Read so a card showing this draws again when a new bill comes in.
        @Suppress("UNUSED_VARIABLE") val version = feesVersion
        return fees.estimate(site, goods, System.currentTimeMillis())
    }

    /**
     * Reads [site]'s bill again for today's fees: its cart page, adding and removing nothing.
     * The prices card updates; the chat says what changed. A site's fees show only in a cart
     * with something in it, so an empty one can't be read.
     */
    fun recheckFees(driver: PaneDriver, site: String) {
        if (work != ShoppingWork.Idle) return
        job = scope.launch {
            try {
                refreshFees(driver, site, quiet = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e)
            } finally {
                work = ShoppingWork.Idle
            }
        }
    }

    /**
     * Reads [site]'s cart and bill again, and says in the chat how its fees compare with before.
     * [quiet]: say nothing unless they changed (the app's own refresh after a search).
     */
    private suspend fun refreshFees(driver: PaneDriver, site: String, quiet: Boolean) {
        val name = driver.siteName(site)
        val goods = lastResult?.sites?.firstOrNull { it.providerKey == site }?.subtotal ?: 0.0
        val before = chargesFor(site, goods)
        work = ShoppingWork.Carting(name, "checking today's fees", 0, 0)
        driver.showAllPanes()
        val read = lockOf(site).withLock { readContents(driver, site) }
        val now = chargesFor(site, goods)
        val text = when {
            read == null -> "Couldn't open $name's cart to read its fees.".takeUnless { quiet }
            read.lines.isEmpty() -> "$name's cart is empty, so its fees can't be read: a site shows them only on a cart with something in it. Add to $name cart shows the real bill.".takeUnless { quiet }
            read.bill == null -> "Couldn't read $name's bill.".takeUnless { quiet }
            now == null -> null
            before == null || abs(now.charges - before.charges) >= 0.5 || now.freeDeliveryAbove != before.freeDeliveryAbove ->
                "$name's fees now: ${formatRupees(now.charges)} in charges on this order" +
                    (before?.let { " (was ${formatRupees(it.charges)} going by the bill at ${timeOf(it.fromMillis)})" } ?: "") + "."
            quiet -> null
            else -> "$name's fees are the same as before: ${formatRupees(now.charges)} in charges on this order."
        }
        text?.let { t -> add { ChatEntry.FromAssistant(it, t) } }
    }

    private fun timeOf(millis: Long): String =
        java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(millis))
    val entries = mutableStateListOf<ChatEntry>()

    /** Carts whose added items were taken out again, so they aren't taken out twice. */
    val takenOut = mutableStateListOf<SiteCart>()

    /**
     * True when the app took its adds back out of this very cart (a bills card's): by identity,
     * since a later fill can leave a cart that looks just the same and is still in.
     */
    fun wasTakenOut(cart: SiteCart): Boolean = takenOut.any { it === cart }

    private var currentWork by mutableStateOf<ShoppingWork>(ShoppingWork.Idle)

    var work: ShoppingWork
        get() = currentWork
        private set(value) {
            if (currentWork == ShoppingWork.Idle && value != ShoppingWork.Idle) busySince = SystemClock.elapsedRealtime()
            currentWork = value
            // The panes' captions and the half-written reply belong to the run that just ended.
            if (value == ShoppingWork.Idle) {
                siteActivity.clear()
                liveReply = null
                liveThought = null
            }
            busyNow.value = value != ShoppingWork.Idle
            ShoppingRunService.status.value = value.describe()
        }

    private val busyNow = MutableStateFlow(false)

    /** When the current run started, as [SystemClock.elapsedRealtime], for the time shown beside its progress. */
    var busySince by mutableLongStateOf(0L)
        private set

    /** The agent's reply as it is being written, shown as it streams in; null when none is coming. */
    var liveReply by mutableStateOf<String?>(null)
        private set

    /** What the agent is thinking about in its current turn, in a few words; null when unknown. */
    var liveThought by mutableStateOf<String?>(null)
        private set

    /**
     * True while a run works in the sites, as a plain flow: it is followed while the app is out
     * of sight, when the screen itself doesn't update.
     */
    val busy: StateFlow<Boolean> = busyNow.asStateFlow()

    /** Each site's step in the current run, by site key, for its pane. */
    val siteActivity = mutableStateMapOf<String, SiteActivity>()

    /** The current shopping list, as last agreed in the chat. */
    var list by mutableStateOf<List<WantedItem>>(emptyList())
        private set

    /** True once any item has prices, so the next run only redoes what changed. */
    var hasResults by mutableStateOf(false)
        private set

    /**
     * Prices the assistant was asked to put in the carts. The chat asks the shopper which
     * sites, as the fill button does, and calls [fillRequestShown].
     */
    var fillRequest by mutableStateOf<BasketResult?>(null)
        private set

    fun fillRequestShown() {
        fillRequest = null
    }

    /** A site whose cart the assistant was asked to open; the chat opens it and calls [openCartRequestShown]. */
    var openCartRequest by mutableStateOf<String?>(null)
        private set

    fun openCartRequestShown() {
        openCartRequest = null
    }

    /**
     * A site the agent asked the shopper to log in to or set the address on; the screen opens it
     * full screen, as Set up does, and calls [setupRequestShown].
     */
    var setupRequest by mutableStateOf<String?>(null)
        private set

    fun setupRequestShown() {
        setupRequest = null
    }

    /**
     * True: messages go to the shopping agent, which searches, reads and chooses with tools.
     * False: the earlier one-reply chat, then a search and a match.
     */
    var agentMode = true

    /** What the agent has done so far in the current run, for the list under the progress line. */
    val runSteps = mutableStateListOf<String>()

    /** Listings the agent has seen in this chat, by id. */
    private val book = ListingBook()

    /** Product pages read in this chat, by the agent or for the product view, by product link. */
    val productPages = mutableStateMapOf<String, ProductDetails>()

    /** The product link being read for the product view, if any. */
    var readingPage by mutableStateOf<String?>(null)
        private set

    /** The agent's whole conversation, tool calls and results included (nothing is stored at OpenAI). */
    private var agentInput = JSONArray()

    /** The prices card the agent showed in the current run, if any. */
    private var shownCard: Long? = null

    /**
     * The last chat entry the agent has heard of. What the app added after it (bills from a
     * button, emptied carts) goes to the agent with the next message.
     */
    private var agentSeen = -1L

    /** The shopper's answer in the fill dialog while the agent waits in fill_carts; null if they closed it. */
    private var pendingFill: CompletableDeferred<FillChoice?>? = null

    /** The sites whose carts to fill, and what to do with what they hold already. */
    private class FillChoice(val sites: List<String>, val mode: FillMode)

    /** One pane, one thing at a time: the agent may search two sites at once, never one site twice. */
    private val paneLocks = HashMap<String, Mutex>()

    /** The latest real totals, so "order it" can open the cheapest cart. */
    private var lastComparison: CartComparison? = null

    /** The latest search's prices, which ChatGPT sees with each message. */
    private var lastResult: BasketResult? = null

    private var nextId = 0L
    private var nextItemId = 1
    private var job: Job? = null

    /** A site's results for one search phrase, so unchanged items aren't searched again. */
    private class CachedPage(val page: PageOffers, val atMillis: Long)

    /** ChatGPT's picks for one item, for the exact pages it was matched on. */
    private class ItemMatch(val picks: Map<String, Offer>, val similar: Map<String, Offer>, val note: String?)

    private val pageCache = HashMap<String, CachedPage>()
    private val matchCache = HashMap<String, ItemMatch>()

    /** What the app itself has put in site carts during this chat, so auto mode can undo it. */
    private var owned = listOf<OwnedUnits>()

    /**
     * What each site's cart held when the app last read its cart page, by site key: the carts as
     * they really are, whoever filled them, which the agent sees with each message.
     */
    val cartContents = mutableStateMapOf<String, CartContents>()

    /** Each site's cart badge when the shopper left the chat, to tell on return whether they changed a cart. */
    private val badgesWhenAway = HashMap<String, Int>()

    /** Sites whose cart the shopper changed on the site since it was last read, by site key. */
    val changedCarts = mutableStateListOf<String>()

    /** A site whose cart was just read, for the carts bar to open at; the bar calls [cartFocusShown]. */
    var cartFocus by mutableStateOf<String?>(null)
        private set

    fun cartFocusShown() {
        cartFocus = null
    }

    /** Opens the carts bar at a site's cart as last read, reading nothing. */
    fun focusCart(site: String) {
        cartFocus = site
    }

    /** Forget a site's saved results, e.g. after its login or address changed. */
    fun forgetSite(key: String) {
        pageCache.keys.removeAll { it.startsWith("$key|") }
    }

    /**
     * Has ChatGPT answer [message] in the context of the chat and update the list, then does
     * what it asked for: search, show the list, or fill the carts (after the shopper confirms
     * the sites). With [auto], a changed list, a search or a fill goes on to filled carts.
     */
    fun send(message: String, driver: PaneDriver, auto: AutoRun? = null) {
        val text = message.trim()
        if (text.isEmpty() || work != ShoppingWork.Idle) return
        lastAskedAt = System.currentTimeMillis()
        takenOff = emptyList()
        add { ChatEntry.FromUser(it, text) }
        work = ShoppingWork.Thinking
        job = scope.launch {
            try {
                if (debugLog && text == TOOL_TEST) {
                    toolTest()
                    return@launch
                }
                if (debugLog && text == IMAGE_TEST) {
                    imageTest(driver)
                    return@launch
                }
                if (debugLog && text == EVAL_TEST) {
                    work = ShoppingWork.Acting("Replaying the socks chat…")
                    val report = AgentEval.runAll(chatGpt)
                    if (debugLog) Log.d(TAG, report)
                    add { ChatEntry.FromAssistant(it, report) }
                    return@launch
                }
                if (debugLog && text.startsWith(RESCUE_TEST)) {
                    rescueTest(driver, text.removePrefix(RESCUE_TEST).trim())
                    return@launch
                }
                if (debugLog && text == READ_CARTS_TEST) {
                    // Reads every site's cart, changing nothing, to check the line reading by hand.
                    driver.showAllPanes()
                    coroutineScope {
                        driver.siteKeys.filter { driver.cartUrl(it) != null }.map { site ->
                            async {
                                work = ShoppingWork.Acting("Reading the carts…")
                                val read = lockOf(site).withLock { readContents(driver, site) }
                                // What was read shows in the carts bar.
                                if (read == null) add { e -> ChatEntry.FromAssistant(e, "Couldn't read ${driver.siteName(site)}'s cart.", isError = true) }
                            }
                        }.awaitAll()
                    }
                    return@launch
                }
                answer(text, driver, auto)
            } catch (e: CancellationException) {
                sayStopped(coroutineContext[Job])
                throw e
            } catch (e: Exception) {
                fail(e)
            } finally {
                work = ShoppingWork.Idle
            }
        }
    }

    /**
     * The shopper's message was stopped partway: say so, unless a step already did ("Stopped.
     * Items already added…"), so the chat doesn't end on a card as if the run had finished.
     * Only for the [run] still going: a new chat (or a new message) cancels it too, and the
     * line doesn't belong there.
     */
    private fun sayStopped(run: Job?) {
        if (run == null || run !== job) return
        val last = entries.lastOrNull()
        if (last is ChatEntry.FromAssistant && last.text.startsWith("Stopped")) return
        add { ChatEntry.FromAssistant(it, "Stopped.") }
    }

    /** Has the assistant answer [text] and does what it asked for. */
    private suspend fun answer(text: String, driver: PaneDriver, auto: AutoRun?) {
        if (agentMode) {
            runAgent(text, driver, auto)
            return
        }
        val (changed, turn) = converse(text, driver)
        val sitesChanged = useSites(driver, turn)
        act(driver, turn, changed, sitesChanged, auto)
    }

    /**
     * A product shared from a shopping app's Share button: reads its own page in that site's
     * pane, when the site is on (its exact name, size and price there), then has the assistant
     * find the same product on the other sites. The chat shows a short "Compare this" line.
     */
    fun sendShared(shared: SharedProduct, siteName: String?, driver: PaneDriver, auto: AutoRun? = null) {
        if (work != ShoppingWork.Idle) return
        // A share is its own question: it starts a new chat (the old one stays in Past chats),
        // unless the shopper is in the middle of one, when it joins that list.
        if (list.isNotEmpty() && System.currentTimeMillis() - lastAskedAt > SHARE_JOINS_MS) reset()
        lastAskedAt = System.currentTimeMillis()
        takenOff = emptyList()
        val what = shared.name ?: "the product you shared"
        add { ChatEntry.FromUser(it, "Compare this" + (siteName?.let { s -> " from $s" } ?: "") + ": " + shortName(what, 80)) }
        work = ShoppingWork.Acting("Reading the product you shared…")
        job = scope.launch {
            try {
                val site = shared.site?.takeIf { it in driver.siteKeys }
                val page = if (site != null && shared.url != null) {
                    driver.showAllPanes()
                    readLinkPage(driver, site, shared.url, what)
                } else null
                work = ShoppingWork.Thinking
                answer(sharedMessage(shared, siteName, site != null, page), driver, auto)
            } catch (e: CancellationException) {
                sayStopped(coroutineContext[Job])
                throw e
            } catch (e: Exception) {
                fail(e)
            } finally {
                work = ShoppingWork.Idle
            }
        }
    }

    /** What the assistant is told about a shared product: the shared text, and its page as read. */
    private fun sharedMessage(shared: SharedProduct, siteName: String?, siteOn: Boolean, page: ProductDetails?): String = buildString {
        append("I shared this product")
        siteName?.let { append(" from the $it app") }
        append(". Find the same product (same brand, variant and size) on my other sites and tell me where it costs least.\n")
        append("Shared text: \"").append(shared.text.replace("\n", " ")).append("\"\n")
        when {
            page != null -> {
                append("Its page on $siteName: title \"").append(page.title).append("\"")
                append("; the page opens with: \"").append(page.text.take(SHARED_PAGE_CHARS).replace("\n", " ")).append("\"\n")
            }
            siteName != null && !siteOn -> append("$siteName is not one of my sites that are on, so its page wasn't read.\n")
            shared.url != null -> append("Its page couldn't be read.\n")
        }
    }

    /**
     * A photo the shopper sent to search from ([jpeg]), with their [note] if they wrote one:
     * ChatGPT looks at it first and the chat says what it saw (products, or a list's items),
     * then the assistant finds those on the sites as if the shopper had typed them. [fresh] is
     * for a photo shared from another app, which starts a new chat as a shared product does.
     */
    fun sendPhoto(jpeg: ByteArray, note: String, driver: PaneDriver, auto: AutoRun? = null, fresh: Boolean = false) {
        if (work != ShoppingWork.Idle) return
        val said = note.trim()
        if (fresh && list.isNotEmpty() && System.currentTimeMillis() - lastAskedAt > SHARE_JOINS_MS) reset()
        lastAskedAt = System.currentTimeMillis()
        takenOff = emptyList()
        add { ChatEntry.FromUser(it, said.ifEmpty { "Find what's in this photo" }, photo = true) }
        work = ShoppingWork.Acting("Looking at your photo…")
        job = scope.launch {
            try {
                val (_, answer) = chatGpt.askAboutPhotos(
                    ShopperPhoto.LOOK_INSTRUCTIONS, ShopperPhoto.question(said), listOf(jpeg), detail = "high"
                )
                if (debugLog) Log.d(TAG, "photo: ${answer.take(600)}")
                val seen = ShopperPhoto.parse(answer)
                if (seen.items.isEmpty()) {
                    add {
                        ChatEntry.FromAssistant(
                            it,
                            "I couldn't find anything to buy in your photo" + (seen.otherwise?.let { w -> " (it looks like ${w.trimEnd('.')})" } ?: "") +
                                ". Try a closer photo of the pack or label, or type what you want."
                        )
                    }
                    return@launch
                }
                add { ChatEntry.FromAssistant(it, "In your photo: " + seen.items.joinToString("; ") { item -> shortName(item, 80) }) }
                work = ShoppingWork.Thinking
                answer(photoMessage(seen.items, said), driver, auto)
            } catch (e: CancellationException) {
                sayStopped(coroutineContext[Job])
                throw e
            } catch (e: Exception) {
                fail(e)
            } finally {
                work = ShoppingWork.Idle
            }
        }
    }

    /** What the assistant is told about the shopper's photo: what was seen in it, and their note. */
    private fun photoMessage(items: List<String>, note: String): String = buildString {
        append("I sent a photo. Looking at it, it shows:\n")
        items.forEach { append("- ").append(it).append("\n") }
        if (note.isNotEmpty()) {
            append("My note with the photo: \"").append(note).append("\"")
        } else {
            append(
                if (items.size == 1) "Find this product (same brand, variant and size when the photo shows them) on my sites and tell me where it costs least."
                else "Put these on my list (same brands and sizes when the photo shows them) and find where they cost least."
            )
        }
    }

    /**
     * Debug builds: checks that ChatGPT plan usage takes tool calls, with one made-up tool, and
     * says in the chat what happened at each step.
     */
    private suspend fun toolTest() {
        val log = StringBuilder("Tool test:")
        val tool = AgentTool(
            name = "get_price",
            description = "Looks up the price of a grocery item on one site.",
            parameters = JSONObject(
                """{"type":"object","properties":{"item":{"type":"string","description":"The item"},"site":{"type":"string","description":"The site"}},"required":["item","site"],"additionalProperties":false}"""
            )
        ) { args -> JSONObject().put("item", args.optString("item")).put("site", args.optString("site")).put("price", 129).toString() }
        var turns = 0
        val loop = AgentLoop(listOf(tool), turn = { input, tools ->
            turns++
            chatGpt.turn("You are testing tools. Use get_price, then answer in one short sentence.", input, tools).also { t ->
                log.append("\nTurn ").append(turns).append(": ").append(t.items.joinToString { it.optString("type") }.ifEmpty { "no items" })
                if (debugLog) Log.d(TAG, "tool test turn $turns: ${t.items.joinToString { it.toString().take(300) }}")
            }
        }, maxTurns = 4)
        try {
            val input = JSONArray().put(JSONObject().put("role", "user").put("content", "What does basmati rice cost on Blinkit?"))
            val result = loop.run(input)
            result.steps.forEach { log.append("\nCalled ").append(it.tool).append(" ").append(it.args) }
            log.append(if (result.finished) "\nAnswer: ${result.text}" else "\nStopped after $turns turns.")
            add { ChatEntry.FromAssistant(it, log.toString()) }
        } catch (e: SiwcApiException) {
            add { ChatEntry.FromAssistant(it, "$log\nFailed: ${e.code ?: e.httpStatus} ${e.message}", isError = true) }
        }
    }

    /**
     * Debug builds: checks that the ChatGPT plan reads photos cropped from the panes. Crops the
     * photo of a listing a pane shows, out of the pane's own picture, then asks the model about
     * it twice: as a plain question, and the way the agent would get it, after a tool call. The
     * questions don't name the product, so a right answer means the model saw the photo. Says in
     * the chat what happened at each step.
     */
    private suspend fun imageTest(driver: PaneDriver) {
        val log = StringBuilder("Image test:")
        work = ShoppingWork.Acting("Testing photos…")
        driver.showAllPanes()
        var jpeg: ByteArray? = null
        var listing: Offer? = null
        for (key in driver.siteKeys) {
            val view = driver.view(key) ?: continue
            val offers = (reader.read(key, view) as? PaneReadResult.Read)?.page?.offers.orEmpty()
                .filter { it.imageUrl != null }.take(3)
            if (offers.isEmpty()) {
                log.append("\n").append(driver.siteName(key)).append(": no listings with photos on screen")
                continue
            }
            for (offer in offers) {
                jpeg = PaneCapture.photo(view, scripts, offer.imageUrl!!) ?: continue
                listing = offer
                break
            }
            val bytes = jpeg
            if (bytes == null) {
                log.append("\n").append(driver.siteName(key)).append(": the photos weren't found on the page")
                continue
            }
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                .also { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, it) }
            log.append("\n").append(driver.siteName(key)).append(": cropped the photo of ")
                .append(shortName(listing!!.name)).append(", ").append(size.outWidth).append("×").append(size.outHeight)
                .append(", ").append(bytes.size / 1024).append(" KB")
            // Debug builds only, to check the crop by eye; overwritten by the next test.
            debugDir?.let { dir -> runCatching { java.io.File(dir, "imagetest.jpg").writeBytes(bytes) } }
            break
        }
        val photo = jpeg
        if (photo == null) {
            add { ChatEntry.FromAssistant(it, "$log\nNo photo to send. Search for something first.", isError = true) }
            return
        }
        try {
            val (model, answer) = chatGpt.askAboutPhotos(
                "You look at product photos from shopping sites and answer plainly.",
                "What product is in this photo? Name the brand and pack size if you can read them. One sentence.",
                listOf(photo)
            )
            log.append("\nPlain question (").append(model).append("): ").append(answer.trim())
        } catch (e: SiwcApiException) {
            log.append("\nPlain question failed: ").append(e.code ?: e.httpStatus).append(" ").append(e.message)
        }
        // The agent's way: a tool crops the photo, which follows the tool's result as a message.
        var pending = emptyList<JSONObject>()
        val tool = AgentTool("look_at", "Shows you the product photo to look at.", ShoppingAgent.noParams) { _ ->
            pending = listOf(ChatGptAccount.photosMessage("The photo from look_at:", listOf(photo)))
            "The photo follows in the next message."
        }
        val loop = AgentLoop(
            listOf(tool),
            turn = { input, tools -> chatGpt.turn("You are testing photos. Use look_at, then answer in one short sentence.", input, tools) },
            maxTurns = 4,
            afterTools = { pending.also { pending = emptyList() } }
        )
        try {
            val input = JSONArray().put(
                JSONObject().put("role", "user").put("content", "Is the product in the photo in a bag, a box, a bottle, a jar or a tin? And what colour is its pack?")
            )
            val result = loop.run(input)
            log.append("\nThrough a tool: ").append(
                when {
                    result.steps.none { it.tool == "look_at" } -> "didn't call look_at. " + result.text.trim()
                    result.finished -> result.text.trim()
                    else -> "no answer in 4 turns"
                }
            )
        } catch (e: SiwcApiException) {
            log.append("\nThrough a tool failed: ").append(e.code ?: e.httpStatus).append(" ").append(e.message)
        }
        add { ChatEntry.FromAssistant(it, log.toString()) }
    }

    /**
     * The shopping agent answers [text]: it searches the sites, reads every listing and, when it
     * matters, product pages, then shows its picks as the usual prices card and says why. Its
     * conversation, tool calls and results included, carries on to the next message.
     */
    private suspend fun runAgent(text: String, driver: PaneDriver, auto: AutoRun?) {
        val on = driver.siteKeys
        val sites = AssistantPrompts.sites(on.map(driver::siteName), (driver.allSites - on.toSet()).map(driver::siteName))
        compactAgentInput()
        val events = appEvents(driver::siteName)
        val state = AgentState.snapshot(list, lastResult, lastComparison, takenOut, driver::siteName, cartContents.values.toList(), memory = memory.forAgent())
        // The app's state goes with every message, so the agent answers from what the shopper
        // sees now (bills included), not from what it remembers of earlier tool results.
        val content = sites + "\n\n" +
            (if (events.isEmpty()) "" else "Happened in the app since your last reply:\n$events\n\n") +
            "${AgentState.MARKER} $state$SHOPPER_SAYS$text"
        agentInput.put(JSONObject().put("role", "user").put("content", content))
        shownCard = null
        val run = AgentRun()
        val tools = listOf(
            AgentTool(
                "update_list",
                "Sets the shopping list as it is now, with what the shopper said about each item. Shown to them as their list. " +
                    "With from_cart, the list becomes that site's cart instead, and items is ignored.",
                ShoppingAgent.updateListParams
            ) { args ->
                val fromCart = args.optString("from_cart").trim()
                if (fromCart.isNotEmpty()) agentListFromCart(driver, fromCart) else agentUpdateList(args)
            },
            AgentTool(
                "ask_shopper",
                "Asks the shopper one short question, with likely answers as buttons. Ends your turn; their answer is the next message.",
                ShoppingAgent.askShopperParams
            ) { args ->
                val question = args.optString("question").trim().take(300)
                if (question.isEmpty()) return@AgentTool JSONObject().put("error", "Give the question.").toString()
                run.question = question to stringsOf(args.optJSONArray("options")).map { it.take(MAX_SUGGESTION_CHARS) }.take(QuickReplies.MAX)
                "Shown to the shopper with the answers as buttons."
            },
            AgentTool(
                "search_site", "Searches one site that is on and returns its listings, each with an id.",
                ShoppingAgent.searchSiteParams
            ) { args -> agentSearch(driver, args, run) },
            AgentTool(
                "product_details",
                "Opens a listing's product page and reads its title, rating, number of ratings, highlights, description and specifications.",
                ShoppingAgent.productDetailsParams
            ) { args -> agentDetails(driver, args) },
            AgentTool(
                "look_at",
                "Shows you the product photos of listings, cropped from what the site shows, to answer a question that the text " +
                    "doesn't settle. The photos come in the next message.",
                ShoppingAgent.lookAtParams
            ) { args -> agentLookAt(driver, args, run) },
            AgentTool(
                "show_results",
                "Shows the shopper the chosen listings for the whole list as the app's prices card, with your recommendation. " +
                    "Call it once the choice is made.",
                ShoppingAgent.showResultsParams
            ) { args -> agentShow(driver, args, run) },
            AgentTool(
                "apply_plan",
                "Makes the carts match the prices card in use. The app asks the shopper which sites' carts to fill and waits " +
                    "for them, reads each cart as it is, adds only what's missing (never twice), keeps any product the shopper " +
                    "already put in that is a list item, takes out the take_out lines once the shopper says yes to each, then " +
                    "reads each site's real bill with all charges and returns the bills. The shopper may say no instead.",
                ShoppingAgent.applyPlanParams
            ) { args -> agentApplyPlan(driver, auto, args) { run.filled = true } },
            AgentTool(
                "compare_plans",
                "Works out every way to buy the prices card's items (all on one site, or split) with each site's delivery, " +
                    "handling and other charges as its recent bills showed them, cheapest first. Instant; touches no site.",
                ShoppingAgent.noParams
            ) { agentComparePlans(driver) },
            AgentTool(
                "suggest_top_up",
                "For one site: how far its order (its real cart when read, else its part of the cheapest plan) is from free " +
                    "delivery, and list items bought elsewhere that it also sells. Instant; touches no site.",
                ShoppingAgent.siteParams
            ) { args -> agentTopUp(driver, args) },
            AgentTool(
                "read_cart",
                "Reads a site's cart as it is now, whoever filled it: every line (product, count, price, pack size, " +
                    "how many the app added in this chat and how many the shopper did) and its bill with all charges. " +
                    "Shows the cart to the shopper too. Adds and removes nothing.",
                ShoppingAgent.siteParams
            ) { args -> agentReadCart(driver, args) },
            AgentTool(
                "open_site_for_login",
                "Puts a button in the chat for the shopper to open a site full screen and log in or set the delivery address " +
                    "there, when they want. Nothing opens by itself, so carry on with the other sites.",
                ShoppingAgent.siteParams
            ) { args ->
                val key = siteKey(driver, driver.siteKeys, args.optString("site"))
                    ?: return@AgentTool JSONObject().put("error", "No site that is on is called ${args.optString("site")}.").toString()
                // A run never takes the screen away from the shopper: they open the site with the button.
                entries.removeAll { it is ChatEntry.SiteNeedsYou && it.providerKey == key }
                add { ChatEntry.SiteNeedsYou(it, key) }
                forgetSite(key)
                "Put a \"Log in on ${driver.siteName(key)}\" button in the chat; the shopper may tap it later. Carry on without that " +
                    "site for now. Its saved results are forgotten, so search it again after they say they logged in."
            },
            AgentTool("open_cart", "Opens a site's cart, where the shopper orders themselves.", ShoppingAgent.openCartParams) { args ->
                openCart(driver, args.optString("site").ifEmpty { null })
                "Opened."
            },
            AgentTool("set_sites", "Turns sites on or off. At least one stays on.", ShoppingAgent.setSitesParams) { args ->
                val turn = AssistantTurn(null, null, AssistantAction.None, sitesOn = stringsOf(args.optJSONArray("on")), sitesOff = stringsOf(args.optJSONArray("off")))
                useSites(driver, turn)
                "Sites on now: " + driver.siteKeys.joinToString { driver.siteName(it) }
            }
        ) + memoryTools()
        runSteps.clear()
        // What the agent did since its last turn, to say what it is thinking about now.
        val lastBatch = mutableSetOf<String>()
        var turns = 0
        var listings = 0
        var pages = 0
        val loop = AgentLoop(
            tools,
            turn = { input, definitions ->
                work = ShoppingWork.Acting(
                    when {
                        turns++ == 0 -> "Working out what you want…"
                        "show_results" in lastBatch -> "Writing a reply…"
                        "look_at" in lastBatch -> "Looking at the photos…"
                        "product_details" in lastBatch -> "Comparing what $pages product page${if (pages == 1) "" else "s"} say…"
                        "search_site" in lastBatch -> "Going through $listings listings…"
                        else -> "Deciding the next step…"
                    }
                )
                // Under the sites, only the progress line shows: it carries the first look too.
                run.firstLook?.takeIf { run.shown == null }?.let { look ->
                    (work as? ShoppingWork.Acting)?.let { work = ShoppingWork.Acting(it.text + "\n" + look) }
                }
                lastBatch.clear()
                // What the agent writes shows as it comes, rather than all at once at the end, and
                // while it thinks, what it is thinking about.
                liveThought = null
                chatGpt.turn(
                    ShoppingAgent.INSTRUCTIONS, input, definitions,
                    onDelta = { so -> liveReply = ShoppingAgent.plainText(so).ifEmpty { null } },
                    effort = ShoppingAgent.EFFORT,
                    onThinking = { so -> ThoughtHeadline.of(so)?.let { liveThought = it } }
                ).also {
                    if (debugLog) Log.d(TAG, "agent turn: ${it.items.joinToString { i -> i.optString("type") + ":" + i.optString("name") + i.optString("arguments").take(2000) }}")
                }
            },
            afterTools = { run.photos.also { run.photos = emptyList() } },
            stopNow = { run.question != null }
        )
        // The tool calls under way: a turn's searches run side by side, so the line says all of them.
        val running = mutableListOf<AgentStep>()
        val result = loop.run(agentInput) { step ->
            if (step.output.isEmpty()) {
                running += step
                work = ShoppingWork.Acting(runningText(driver, running))
            } else {
                // The finished call carries the same arguments object as when it started.
                running.removeAll { it.args === step.args }
                if (running.isNotEmpty()) work = ShoppingWork.Acting(runningText(driver, running))
                lastBatch += step.tool
                val found = runCatching { JSONObject(step.output).optJSONArray("listings")?.length() }.getOrNull()
                if (step.tool == "search_site") listings += found ?: 0
                if (step.tool == "product_details") pages++
                doneText(driver, step, found)?.let { runSteps += it }
            }
        }
        val reply = ShoppingAgent.plainText(result.text)
        // The reply is a message now, not a half-written one.
        liveReply = null
        val asked = run.question
        when {
            // The question is the reply, with its answers as buttons.
            asked != null -> {
                if (reply.isNotEmpty()) add { ChatEntry.FromAssistant(it, reply) }
                add { ChatEntry.FromAssistant(it, asked.first, suggestions = asked.second) }
            }
            reply.isNotEmpty() -> add { ChatEntry.FromAssistant(it, reply) }
            !result.finished -> add { ChatEntry.FromAssistant(it, "I stopped after many steps without an answer. Try asking more simply.", isError = true) }
        }
        // The agent saw everything up to here; auto mode's bills below reach it with the next message.
        agentSeen = entries.last().id
        val picked = run.shown
        if (auto != null && picked != null && !run.filled) autoFill(driver, auto, picked)
        // Filling read the bills afresh already.
        else if (picked != null && !run.filled) refreshStaleFees(driver, picked)
    }

    /**
     * Fees change by the hour: when the prices card leads with a site whose fees come from an
     * older bill, or from none, and its cart has something in it to show a bill, its bill is read
     * again now. The card updates, and the chat says so only if the fees changed.
     */
    private suspend fun refreshStaleFees(driver: PaneDriver, result: BasketResult) {
        val headline = result.recommended?.providerKey ?: result.bestSingleSite?.providerKey ?: return
        // With the headline site's fees unknown, the card shows the best total that is known instead:
        // that site's fees should be today's too.
        val stand = if (chargesFor(headline, result.sites.firstOrNull { it.providerKey == headline }?.subtotal ?: 0.0) != null) null
        else result.sites.filter { it.complete && it.found.isNotEmpty() && it.providerKey != headline }
            .mapNotNull { s -> chargesFor(s.providerKey, s.subtotal)?.let { s.providerKey to it.total } }
            .minByOrNull { it.second }?.first
        for (site in listOfNotNull(headline, stand)) {
            val goods = result.sites.firstOrNull { it.providerKey == site }?.subtotal ?: continue
            if (chargesFor(site, goods)?.fresh == true) continue
            val inCart = cartContents[site]?.units ?: runCatching { driver.cartCount(site) }.getOrNull() ?: 0
            if (inCart <= 0) continue
            refreshFees(driver, site, quiet = true)
        }
    }

    /** What one agent run has done so far, for its tools. */
    private class AgentRun {
        /** The prices card it showed, if any. */
        var shown: BasketResult? = null
        /** True once it filled carts itself. */
        var filled = false
        /** Sites whose last search showed a login page or asked for an address. */
        val walls = HashSet<String>()
        /** Those of [walls] that asked for an address. */
        val addressWalls = HashSet<String>()
        /** The words each site was searched with in this run. */
        val queries = HashMap<String, MutableSet<String>>()
        /** True once it was told which sites it searched only once. */
        var nudged = false
        /** Photos to send after the current round of tool results. */
        var photos = emptyList<JSONObject>()
        /** Photos cropped in this run, against [MAX_PHOTOS_PER_RUN]. */
        var photoCount = 0
        /** The question it asked the shopper, and the answers to offer; ends the run. */
        var question: Pair<String, List<String>>? = null
        /** Every page its searches read, by site key, for the first look. */
        val pages = mutableListOf<Pair<String, PageOffers>>()
        /** The first look in a few words, for the progress line while the agent checks. */
        var firstLook: String? = null

        /** Names of the sites that showed a login page. */
        fun loginWalls(driver: PaneDriver): List<String> = (walls - addressWalls).map(driver::siteName)
    }

    /**
     * As each search comes back and before the agent's card: each item's cheapest listing by name
     * and size on each site searched so far, as a card marked "first look". It grows in place as
     * more sites come back, so the shopper sees prices from the first site on; the agent's card
     * replaces it.
     */
    private fun updateFirstLook(driver: PaneDriver, run: AgentRun) {
        if (run.shown != null) return
        val result = FirstLook.result(list, run.pages, driver.siteKeys, lastResult) ?: return
        run.firstLook = result.bestSingleSite?.let { "First look: ${driver.siteName(it.providerKey)} ${formatRupees(it.subtotal)}, not checked yet" }
        val card = ChatEntry.ResultCard(0, result, run.loginWalls(driver), emptyList(), run.addressWalls.map(driver::siteName), draft = true)
        val at = shownCard?.let { id -> entries.indexOfFirst { it.id == id } } ?: -1
        val old = entries.getOrNull(at) as? ChatEntry.ResultCard
        if (old?.draft == true) {
            // The same card, so the chat doesn't jump.
            entries[at] = card.copy(id = old.id)
        } else {
            shownCard?.let { id -> entries.removeAll { it.id == id } }
            shownCard = nextId
            add { card.copy(id = it) }
        }
    }

    /** update_list: the list as the agent now has it, shown as the list card with what changed. */
    /**
     * update_list with from_cart: the list becomes what that site's cart holds, read now if not
     * read already, and each line becomes a listing of that site with an id, to be its pick: the
     * very product in the cart, so filling that site later adds nothing.
     */
    private suspend fun agentListFromCart(driver: PaneDriver, siteName: String): String {
        val site = siteKey(driver, driver.siteKeys, siteName)
            ?: return JSONObject().put("error", "No site that is on is called $siteName.").toString()
        val contents = cartContents[site] ?: run {
            driver.showAllPanes()
            lockOf(site).withLock { readContents(driver, site) }
        } ?: return JSONObject().put("error", "${driver.siteName(site)}'s cart couldn't be read.").toString()
        if (contents.lines.isEmpty()) return JSONObject().put("error", "${driver.siteName(site)}'s cart is empty.").toString()
        // An item already on the list keeps its id, so the list card shows it as kept, not swapped.
        val items = CartPlanner.itemsFrom(contents.lines, nextItemId).map { item ->
            list.firstOrNull { it.name.equals(item.name, ignoreCase = true) }?.let { item.copy(id = it.id) } ?: item
        }
        nextItemId += contents.lines.size
        val diff = ListDiff.between(list, items)
        add { ChatEntry.ListCard(it, items, diff.takeIf { list.isNotEmpty() }, full = true) }
        list = items
        val out = JSONArray()
        contents.lines.forEach { line ->
            val item = items.firstOrNull { it.name == CartPlanner.itemsFrom(listOf(line), 0).single().name } ?: return@forEach
            val price = contents.unitPrice(line) ?: line.shownPrice ?: 0.0
            val offer = CartPlanner.offerOf(line).copy(price = price)
            out.put(
                JSONObject()
                    .put("item", item.name)
                    .put("pack", item.want ?: JSONObject.NULL)
                    .put("count", line.count)
                    .put("cart_listing_id", book.idFor(site, offer, "${driver.siteName(site)} cart"))
                    .put("product_in_cart", line.name)
                    .put("price_each", AgentState.rupees(price))
            )
        }
        return JSONObject()
            .put("list_from_cart", driver.siteName(site))
            .put("items", out)
            .put(
                "note",
                "The list is now ${driver.siteName(site)}'s cart. In show_results use each cart_listing_id as the " +
                    "${driver.siteName(site)} pick, so its cart stays as it is. Search the other sites for each item (the same " +
                    "product and pack, else the closest equal one) before showing results, and recommend by the totals with charges."
            ).toString()
    }

    private fun agentUpdateList(args: JSONObject): String {
        val (items, next) = ShoppingAgent.parseList(args, list, nextItemId)
        nextItemId = next
        val diff = ListDiff.between(list, items)
        if (!diff.isEmpty || list.isEmpty()) add { ChatEntry.ListCard(it, items, diff.takeIf { list.isNotEmpty() }) }
        list = items
        return "The list now: " + items.joinToString { it.name + (it.amountText.takeIf { a -> a.isNotEmpty() }?.let { a -> " ($a)" } ?: "") } +
            ". Prices shown earlier are for the old list until you call show_results."
    }

    /**
     * look_at: crops each listing's photo out of its site's pane, from the page the pane shows,
     * else the search the listing came from, else its product page. The photos follow the tool
     * results as one message; they are dropped from the conversation before the next message.
     */
    private suspend fun agentLookAt(driver: PaneDriver, args: JSONObject, run: AgentRun): String {
        val ids = stringsOf(args.optJSONArray("ids")).distinct()
        if (ids.isEmpty()) return JSONObject().put("error", "Give the listing ids to look at.").toString()
        driver.showAllPanes()
        val shown = JSONArray()
        val missing = JSONArray()
        val jpegs = mutableListOf<ByteArray>()
        val labels = mutableListOf<String>()
        for (id in ids.take(MAX_PHOTOS_PER_LOOK)) {
            val listing = book[id]
            when {
                listing == null -> missing.put("$id: no listing has that id")
                run.photoCount >= MAX_PHOTOS_PER_RUN -> missing.put("$id: no more photos in this message")
                listing.offer.imageUrl == null -> missing.put("$id: its listing has no photo")
                else -> {
                    val photo = lockOf(listing.site).withLock {
                        siteActivity[listing.site] = SiteActivity("Looking at ${shortName(listing.offer.name, 30)}", SiteActivity.State.Working)
                        photoOf(driver, listing).also { siteActivity[listing.site] = SiteActivity("Looked", SiteActivity.State.Done) }
                    }
                    if (photo == null) {
                        missing.put("${listing.id}: the photo couldn't be found on ${driver.siteName(listing.site)}")
                    } else {
                        run.photoCount++
                        jpegs += photo
                        labels += "Photo ${jpegs.size}: ${listing.id}, ${driver.siteName(listing.site)}, ${shortName(listing.offer.name, 60)}"
                        shown.put(listing.id)
                    }
                }
            }
        }
        if (jpegs.isNotEmpty()) {
            val question = args.optString("question").trim()
            run.photos = run.photos + ChatGptAccount.photosMessage(
                "Photos for look_at" + (if (question.isEmpty()) "" else " ($question)") + ":\n" + labels.joinToString("\n"),
                jpegs
            )
        }
        return JSONObject()
            .put("shown", shown)
            .put("not_shown", missing)
            .put("note", if (jpegs.isEmpty()) "No photos to show." else "The photos follow in the next message, in the order of shown.")
            .toString()
    }

    /** A listing's photo, cropped from its site's pane: from the page shown, its search, or its product page. */
    private suspend fun photoOf(driver: PaneDriver, listing: com.opencompares.android.agent.Listing): ByteArray? {
        val src = listing.offer.imageUrl ?: return null
        driver.view(listing.site)?.let { view -> PaneCapture.photo(view, scripts, src)?.let { return it } }
        val pages = listOfNotNull(driver.searchUrl(listing.site, listing.query), listing.offer.link)
        for (url in pages) {
            openAndWait(driver, listing.site, url)
            delay(READ_INTERVAL_MS)
            val view = driver.view(listing.site) ?: return null
            PaneCapture.photo(view, scripts, src)?.let { return it }
        }
        return null
    }

    /** Opens [url] in [site]'s pane and waits for the page to load, up to the usual time. */
    private suspend fun openAndWait(driver: PaneDriver, site: String, url: String) {
        val loadsBefore = driver.loads(site)
        driver.navigate(site, url)
        withTimeoutOrNull(PAGE_LOAD_TIMEOUT_MS) { snapshotFlow { driver.loads(site) }.first { it > loadsBefore } }
    }

    /** read_cart: a site's cart as it is now, with its bill. Adds nothing. */
    private suspend fun agentReadCart(driver: PaneDriver, args: JSONObject): String {
        val name = args.optString("site")
        val key = siteKey(driver, driver.siteKeys, name)
            ?: return JSONObject().put("error", "No site that is on is called $name.").toString()
        if (driver.cartUrl(key) == null) return JSONObject().put("error", "The app doesn't know ${driver.siteName(key)}'s cart page.").toString()
        driver.showAllPanes()
        val read = lockOf(key).withLock {
            siteActivity[key] = SiteActivity("Reading the cart", SiteActivity.State.Working)
            readContents(driver, key).also { siteActivity[key] = SiteActivity("Read the cart", SiteActivity.State.Done) }
        }
        val out = JSONObject().put("site", driver.siteName(key))
        if (read == null) return out.put("error", "The cart page didn't load or its lines couldn't be read.").toString()
        cartFocus = key
        return out.put("cart", AgentState.contents(read)).put("note", "The shopper sees this cart in the Your carts bar now.").toString()
    }

    /** The ways to buy [result], cheapest first, with each site's charges as its recent bills showed them. */
    private fun plansFor(result: BasketResult): List<BuyPlan> = PlanCalculator.plans(result, ::chargesFor)

    /** compare_plans: every way to buy the prices card's items, charges included as far as known. */
    private fun agentComparePlans(driver: PaneDriver): String {
        val result = lastResult ?: return JSONObject().put("error", "Nothing is shown yet: call show_results first.").toString()
        val plans = plansFor(result)
        if (plans.isEmpty()) return JSONObject().put("error", "No site has any of the items.").toString()
        val unknown = plans.flatMap { it.parts }.filter { it.fees == null }.map { driver.siteName(it.providerKey) }.distinct()
        return AgentState.plans(plans, driver::siteName, System.currentTimeMillis())
            .put(
                "unknown_charges",
                if (unknown.isEmpty()) JSONObject.NULL
                else "No recent bill from ${unknown.joinToString()}: their charges are unknown. Filling a cart there (apply_plan) shows them."
            ).toString()
    }

    /**
     * suggest_top_up: how far [site]'s order is from free delivery, and the list's items bought
     * elsewhere that it also sells, to move there. The order is its real cart when read, else
     * its part of the cheapest plan.
     */
    private fun agentTopUp(driver: PaneDriver, args: JSONObject): String {
        val name = args.optString("site")
        val site = siteKey(driver, driver.siteKeys, name)
            ?: return JSONObject().put("error", "No site that is on is called $name.").toString()
        val result = lastResult
        val best = result?.let { plansFor(it).firstOrNull { p -> p.missing.isEmpty() } ?: plansFor(it).firstOrNull() }
        val cart = cartContents[site]
        val goods = cart?.bill?.goods ?: best?.parts?.firstOrNull { it.providerKey == site }?.goods ?: 0.0
        val estimate = chargesFor(site, goods)
        val out = JSONObject().put("site", driver.siteName(site))
            .put("order_is", if (cart?.bill != null) "the real cart as last read" else "its part of the cheapest plan")
            .put("items_cost", AgentState.rupees(goods))
        if (estimate == null) {
            return out.put("note", "No recent bill from ${driver.siteName(site)}, so its free-delivery amount is unknown. Read its cart (read_cart) or fill it to see.").toString()
        }
        out.put("delivery_now", AgentState.rupees(estimate.delivery))
            .put("free_delivery_above", estimate.freeDeliveryAbove?.let { AgentState.rupees(it) } ?: JSONObject.NULL)
            .put("short_by", estimate.shortOfFreeDelivery?.let { AgentState.rupees(it) } ?: JSONObject.NULL)
        if (estimate.shortOfFreeDelivery == null) {
            return out.put(
                "note",
                if (estimate.delivery <= 0.5) "Delivery is free for this order already." else "Where free delivery starts isn't known for this site."
            ).toString()
        }
        val moves = if (result != null && best != null) PlanCalculator.topUpMoves(site, best, result) else emptyList()
        return out.put("moves", JSONArray().apply {
            moves.forEach { (item, o) ->
                put(
                    JSONObject().put("item", item.name).put("product_here", o.offer.name).put("cost_here", AgentState.rupees(o.cost))
                        .put("now_bought_on", best?.parts?.firstOrNull { p -> p.lines.any { it.first.id == item.id } }?.let { driver.siteName(it.providerKey) } ?: JSONObject.NULL)
                )
            }
        }).put(
            "note",
            "Moving items here may end delivery fees here, but check compare_plans: the other site's order shrinks too. If moves " +
                "don't close the gap, ask the shopper what else they need that this site sells, and search it here; never add " +
                "things they didn't ask for."
        ).toString()
    }

    /** Reads a site's cart, line by line, and opens the carts bar at it. Adds and removes nothing. */
    fun showCart(driver: PaneDriver, site: String) {
        if (work != ShoppingWork.Idle) return
        val name = driver.siteName(site)
        job = scope.launch {
            try {
                work = ShoppingWork.Carting(name, "reading the cart", 0, 0)
                driver.showAllPanes()
                val read = lockOf(site).withLock { readContents(driver, site) }
                if (read != null) cartFocus = site
                else add { ChatEntry.FromAssistant(it, "Couldn't read $name's cart. Open its cart to see it.", isError = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e)
            } finally {
                work = ShoppingWork.Idle
            }
        }
    }

    /**
     * The shopper is leaving the chat, perhaps to shop on a site's page themselves: notes each
     * site's cart badge as its pane last showed it ([known], by site key), so [cartsBack] can
     * tell whether a cart changed meanwhile.
     */
    fun cartsAway(known: Map<String, Int>) {
        badgesWhenAway.clear()
        if (work == ShoppingWork.Idle) badgesWhenAway.putAll(known)
    }

    /**
     * The shopper is back in the chat: a site whose cart badge changed since [cartsAway] gets a
     * note in the chat, and the app reads that cart at once ([readChangedCarts]), so the bar and
     * the bills card show it as it is now. Finding the change reads only the badge on the page
     * each pane shows ([known] when it can't be read now).
     */
    fun cartsBack(driver: PaneDriver, known: () -> Map<String, Int>) {
        if (work != ShoppingWork.Idle || badgesWhenAway.isEmpty()) return
        val before = HashMap(badgesWhenAway)
        badgesWhenAway.clear()
        scope.launch {
            val changed = mutableListOf<String>()
            for ((site, was) in before) {
                if (site !in driver.siteKeys) continue
                val now = runCatching { driver.cartCount(site) }.getOrNull() ?: known()[site] ?: continue
                if (now == was) continue
                if (debugLog) Log.d(TAG, "$site cart badge went from $was to $now while the shopper was away")
                // One note per site: a newer change replaces the older, unanswered one.
                entries.removeAll { it is ChatEntry.CartChanged && it.providerKey == site && it.id > agentSeen }
                add { ChatEntry.CartChanged(it, site, was, now) }
                if (site !in changedCarts) changedCarts += site
                changed += site
            }
            readChangedCarts(driver, changed)
        }
    }

    /**
     * What the app added to the chat since the agent's last reply, other than the message just
     * sent: bills from a button, emptied carts, a prices card from Find prices. One line each.
     */
    private fun appEvents(siteName: (String) -> String): String = entries.dropLast(1).filter { it.id > agentSeen }.mapNotNull { entry ->
        when (entry) {
            is ChatEntry.FromAssistant -> if (entry.usageLimit) null else "App: " + entry.text.take(EVENT_CHARS)
            is ChatEntry.ResultCard -> if (entry.draft) null else "App: showed a new prices card (it is the prices in the state)."
            is ChatEntry.CartCard -> "App: filled carts and read their bills (they are the carts in the state)."
            is ChatEntry.FromUser -> "Shopper: " + entry.text.take(EVENT_CHARS)
            is ChatEntry.ListCard -> null
            is ChatEntry.CartChanged -> "App: while away from the chat, the shopper changed ${siteName(entry.providerKey)}'s cart on the " +
                "site itself: its cart icon went from ${entry.before} to ${entry.now}. Read it with read_cart before planning around it."
            is ChatEntry.CartContentsCard -> "App: read ${siteName(entry.contents.providerKey)}'s cart and showed it (it is in cart_contents in the state)."
            is ChatEntry.SiteNeedsYou -> null
            // What is remembered now is in the state.
            is ChatEntry.MemoryNote -> null
        }
    }.joinToString("\n")

    /** A tool call the agent finished, for the list of steps under the progress line. */
    private fun doneText(driver: PaneDriver, step: AgentStep, listings: Int?): String? = when (step.tool) {
        "search_site" -> "Searched ${step.args.optString("site")} for “${step.args.optString("query")}”: " +
            (listings?.let { "$it listings" } ?: runCatching { JSONObject(step.output).optString("status") }.getOrNull().orEmpty().ifEmpty { "nothing found" })
        "product_details" -> book[step.args.optString("id")]?.let { "Read ${shortName(it.offer.name)} on ${driver.siteName(it.site)}" }
        "show_results" -> "Showed the choices"
        "update_list" -> "Updated your list"
        "remember" -> "Remembered “${shortName(step.args.optString("fact"))}”"
        "forget" -> "Forgot something remembered"
        "ask_shopper" -> "Asked you"
        "look_at" -> runCatching { JSONObject(step.output).optJSONArray("shown")?.length() }.getOrNull()
            ?.let { n -> if (n == 0) "No photos found" else "Looked at $n photo${if (n == 1) "" else "s"}" }
        "read_cart" -> "Read ${step.args.optString("site")}'s cart"
        "open_site_for_login" -> "Offered a login button for ${step.args.optString("site")}"
        "apply_plan" -> when (runCatching { JSONObject(step.output).optString("status") }.getOrNull()) {
            "filled" -> "Filled the carts and read the bills"
            "done" -> "Changed the carts"
            else -> "Left the carts as they were"
        }
        "open_cart" -> "Opened a cart"
        "set_sites" -> "Changed the sites"
        else -> null
    }

    /**
     * "Use this" on a prices card: [option] becomes its site's pick for [plan]'s item on that card,
     * at once, with no message and no new run. The agent hears of it with the next message.
     */
    fun usePick(entryId: Long, plan: ItemPlan, option: ItemOption, siteName: String) {
        if (work != ShoppingWork.Idle) return
        val at = entries.indexOfFirst { it.id == entryId }
        val entry = entries.getOrNull(at) as? ChatEntry.ResultCard ?: return
        val index = entry.result.items.indexOfFirst { it.item.id == plan.item.id && it.item.name == plan.item.name }
        if (index < 0) return
        val updated = entry.result.withPick(index, option)
        entries[at] = entry.copy(result = updated)
        if (lastResult === entry.result) lastResult = updated
        agentInput.put(
            JSONObject().put("role", "user").put(
                "content",
                "(The shopper tapped Use this: \"${option.offer.name}\" on $siteName, ${formatRupees(option.cost)}, is now the pick there for ${plan.item.name}.)"
            )
        )
    }

    /**
     * The shopper took [item] off the list in the list bar, as when they already have it: at once,
     * with no message and no new run. The latest prices card drops it too, so its totals and the
     * carts it fills leave it out. The agent hears of it with the next message.
     */
    fun removeFromList(item: WantedItem) {
        if (work != ShoppingWork.Idle) return
        val index = list.indexOfFirst { it.id == item.id && it.name == item.name }
        if (index < 0) return
        val items = list.filterIndexed { i, _ -> i != index }
        if (takenOff.isEmpty()) editBase = list
        noteHandEdit(items)
        list = items
        val at = entries.indexOfLast { it is ChatEntry.ResultCard && !it.draft }
        val card = entries.getOrNull(at) as? ChatEntry.ResultCard
        val plan = card?.result?.items?.firstOrNull { it.item.id == item.id && it.item.name == item.name }
        card?.let { entry ->
            val updated = entry.result.without(item)
            entries[at] = entry.copy(result = updated)
            if (lastResult === entry.result) lastResult = updated
        }
        takenOff = takenOff + TakenOff(item, plan, card?.id)
        agentInput.put(
            JSONObject().put("role", "user").put(
                "content",
                "(The shopper took ${item.name} off the list by hand, so the prices card leaves it out. " +
                    "Don't put it back or search for it unless they ask.)"
            )
        )
    }

    /**
     * Put back on the list bar: [item] returns where it was, and to the prices card it left with its
     * prices, if that card is still there. Only until the next message or search.
     */
    fun putBack(item: WantedItem) {
        if (work != ShoppingWork.Idle) return
        val gone = takenOff.firstOrNull { it.item == item } ?: return
        takenOff = takenOff - gone
        if (list.any { it.id == item.id && it.name == item.name }) return
        // Back where it was: after every item now on the list that came before it.
        fun place(of: WantedItem) = editBase.indexOfFirst { it.id == of.id && it.name == of.name }
        val at = list.count { place(it) < place(item) }
        val items = list.toMutableList().apply { add(at, item) }
        noteHandEdit(items)
        list = items
        if (gone.plan != null) {
            val at = entries.indexOfFirst { it.id == gone.cardId }
            (entries.getOrNull(at) as? ChatEntry.ResultCard)?.let { entry ->
                val updated = entry.result.with(gone.plan, items)
                entries[at] = entry.copy(result = updated)
                if (lastResult === entry.result) lastResult = updated
            }
        }
        agentInput.put(
            JSONObject().put("role", "user").put(
                "content",
                "(The shopper put ${item.name} back on the list" + (if (gone.plan != null) ", and on the prices card." else ".") + ")"
            )
        )
    }

    /**
     * One "List updated" note for a row of taps in the list bar: while the newest chat entry is
     * that note, it is replaced with the change since the first tap. Nothing changed, no note.
     */
    private fun noteHandEdit(items: List<WantedItem>) {
        val last = entries.lastOrNull() as? ChatEntry.ListCard
        val base = handEditBase.takeIf { last != null && last.id == handEditCardId } ?: list
        handEditBase = base
        val diff = ListDiff.between(base, items)
        if (last != null && last.id == handEditCardId) entries.removeAt(entries.lastIndex)
        handEditCardId = null
        if (diff.isEmpty) return
        add { id -> handEditCardId = id; ChatEntry.ListCard(id, items, diff) }
    }

    private var handEditBase: List<WantedItem> = emptyList()
    private var handEditCardId: Long? = null

    /** Items taken off in the list bar since the last message, shown struck through with Put back. */
    var takenOff by mutableStateOf<List<TakenOff>>(emptyList())
        private set

    /**
     * The list before the first item was taken off since the last message: the list bar shows
     * its rows in this order, taken-off ones struck through, and Put back returns them to it.
     */
    var editBase by mutableStateOf<List<WantedItem>>(emptyList())
        private set

    data class TakenOff(val item: WantedItem, val plan: ItemPlan?, val cardId: Long?)

    /** What the agent is doing, for the chat's progress line and the run's notification. */
    private fun stepText(driver: PaneDriver, step: AgentStep): String = when (step.tool) {
        "search_site" -> "Searching ${step.args.optString("site")} for “${step.args.optString("query")}”…"
        "product_details" -> book[step.args.optString("id")]?.let { "Reading ${shortName(it.offer.name)} on ${driver.siteName(it.site)}…" } ?: "Reading a product page…"
        "show_results" -> "Showing the choices…"
        "apply_plan" -> if (step.args.optBoolean("add_items", true)) "Waiting for you to choose the carts…" else "Checking the carts…"
        "look_at" -> "Looking at product photos…"
        "read_cart" -> "Reading ${step.args.optString("site")}'s cart…"
        "update_list" -> "Updating your list…"
        else -> "Working…"
    }

    /**
     * What the agent's tool calls under way are doing, for the progress line: searches side by side
     * as one line ("Searching Blinkit, Zepto and Instamart for “atta”…"), else the latest call.
     */
    private fun runningText(driver: PaneDriver, running: List<AgentStep>): String {
        val searches = running.filter { it.tool == "search_site" }
        if (searches.size < 2) return stepText(driver, running.last())
        val sites = searches.map { it.args.optString("site") }.distinct()
        val queries = searches.map { it.args.optString("query") }.distinct()
        val where = if (sites.size <= MAX_SITES_NAMED) joinNames(sites) else "${sites.size} sites"
        return "Searching $where" + (queries.singleOrNull()?.let { " for “$it”" } ?: "") + "…"
    }

    private fun joinNames(names: List<String>): String =
        if (names.size <= 1) names.joinToString() else names.dropLast(1).joinToString() + " and " + names.last()

    private fun stringsOf(array: JSONArray?): List<String> =
        (0 until (array?.length() ?: 0)).mapNotNull { array!!.optString(it).trim().ifEmpty { null } }

    private fun lockOf(site: String): Mutex = paneLocks.getOrPut(site) { Mutex() }

    /**
     * Why the site called [name] can't be searched. A site whose page stopped is on, and its page
     * comes back by itself, so it isn't called off.
     */
    private fun notSearchable(driver: PaneDriver, name: String): String {
        val stopped = siteKey(driver, driver.stoppedSites, name)
            ?: return "$name isn't on. Sites on: ${driver.siteKeys.joinToString { driver.siteName(it) }}"
        return "${driver.siteName(stopped)}'s page stopped working (the phone ran short of memory), so it can't be " +
            "searched now. It loads again once the app is open on screen. Tell the shopper its prices weren't checked."
    }

    /** search_site: the site's listings for the query, from the cache when fresh. */
    private suspend fun agentSearch(driver: PaneDriver, args: JSONObject, run: AgentRun): String {
        val walls = run.walls
        val name = args.optString("site")
        val query = args.optString("query").trim()
        val key = siteKey(driver, driver.siteKeys, name)
            ?: return JSONObject().put("error", notSearchable(driver, name)).toString()
        if (query.isEmpty()) return JSONObject().put("error", "Give the words to search for.").toString()
        run.queries.getOrPut(key) { mutableSetOf() } += query.lowercase()
        val cached = pageCache[cacheKey(key, query)]?.takeIf { System.currentTimeMillis() - it.atMillis < CACHE_MS }?.page
        val page = cached ?: lockOf(key).withLock {
            siteActivity[key] = SiteActivity("Searching for $query", SiteActivity.State.Working)
            searchSite(driver, key, query).also { found ->
                if (found != null) pageCache[cacheKey(key, query)] = CachedPage(found, System.currentTimeMillis())
                siteActivity[key] = searched(found)
            }
        }
        if (page?.needsLogin == true || page?.needsLocation == true) {
            walls += key
            if (page?.needsLocation == true) run.addressWalls += key else run.addressWalls -= key
        } else if (page != null && page.offers.isNotEmpty()) {
            // Instamart shows its login wall for some searches and results for the next: it wasn't left out.
            walls -= key
            run.addressWalls -= key
        }
        page?.let {
            run.pages += key to it
            updateFirstLook(driver, run)
        }
        return ShoppingAgent.listings(driver.siteName(key), query, page, key, book)
    }

    /** product_details: the listing's product page, read once per product in a chat. */
    private suspend fun agentDetails(driver: PaneDriver, args: JSONObject): String {
        val listing = book[args.optString("id")] ?: return JSONObject().put("error", "No listing has that id.").toString()
        if (listing.offer.link == null) return JSONObject().put("error", "This listing has no product page.").toString()
        val read = readProductPage(driver, listing.site, listing.offer)
        val out = JSONObject()
            .put("id", listing.id)
            .put("site", driver.siteName(listing.site))
            .put("listing", ShoppingAgent.line(listing.id, listing.offer))
        if (read == null) {
            out.put("error", "The product page didn't load.")
        } else {
            out.put("title", read.title)
                .put("rating", read.rating ?: JSONObject.NULL)
                .put("ratings", read.ratings ?: JSONObject.NULL)
                .put("page", read.text)
        }
        return out.toString()
    }

    /**
     * Opens [offer]'s product page in [site]'s pane and reads it, giving the page a few seconds
     * to draw. Each product is read once in a chat, by the agent or for the product view.
     */
    private suspend fun readProductPage(driver: PaneDriver, site: String, offer: Offer): ProductDetails? =
        offer.link?.let { readLinkPage(driver, site, it, offer.name) }

    /** Opens [link] in [site]'s pane and reads the product page there, once per link in a chat. */
    private suspend fun readLinkPage(driver: PaneDriver, site: String, link: String, label: String): ProductDetails? {
        productPages[link]?.let { return it }
        val read = lockOf(site).withLock {
            siteActivity[site] = SiteActivity("Reading ${shortName(label, 30)}", SiteActivity.State.Working)
            val loadsBefore = driver.loads(site)
            driver.navigate(site, link)
            withTimeoutOrNull(PAGE_LOAD_TIMEOUT_MS) { snapshotFlow { driver.loads(site) }.first { it > loadsBefore } }
            var found: ProductDetails? = null
            for (attempt in 0 until DETAILS_READS) {
                delay(READ_INTERVAL_MS)
                val view = driver.view(site) ?: break
                val raw = runPageScript(view, scripts.load(DETAILS_SCRIPT)) ?: continue
                val json = runCatching { JSONObject(raw) }.getOrNull() ?: continue
                found = ProductDetails.parse(json) ?: continue
                if (found.text.length > MIN_DETAILS_TEXT) break
            }
            siteActivity[site] = SiteActivity("Read", SiteActivity.State.Done)
            found
        }
        if (read != null) productPages[link] = read
        return read
    }

    /**
     * The product view's "Read the product page": reads [offer]'s page in [site]'s pane, when
     * nothing else is running there, and keeps it in [productPages].
     */
    fun readPage(driver: PaneDriver, site: String, offer: Offer) {
        val link = offer.link ?: return
        if (work != ShoppingWork.Idle || link in productPages) return
        job = scope.launch {
            readingPage = link
            work = ShoppingWork.Acting("Reading ${shortName(offer.name)} on ${driver.siteName(site)}…")
            try {
                if (readProductPage(driver, site, offer) == null) {
                    add { ChatEntry.FromAssistant(it, "${driver.siteName(site)}'s product page didn't load. Open it on the site instead.", isError = true) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e)
            } finally {
                readingPage = null
                work = ShoppingWork.Idle
            }
        }
    }

    /**
     * The product view's "Open on site" for a listing with no page of its own: Amazon Now shows
     * a product over its search, with all its pictures and details. Searches [site] in its pane
     * as the listing was found ([search] if that isn't known) and taps the product's card, as the
     * shopper would. If the card doesn't turn up, the search stays on screen. Adds nothing.
     */
    fun showOnSite(driver: PaneDriver, site: String, offer: Offer, search: String) {
        if (work != ShoppingWork.Idle) return
        val url = driver.searchUrl(site, book.queryOf(site, offer) ?: search) ?: return
        scope.launch {
            lockOf(site).withLock {
                val loadsBefore = driver.loads(site)
                driver.navigate(site, url)
                withTimeoutOrNull(PAGE_LOAD_TIMEOUT_MS) { snapshotFlow { driver.loads(site) }.first { it > loadsBefore } }
                for (attempt in 0 until OPEN_CARD_READS) {
                    delay(OPEN_CARD_INTERVAL_MS)
                    // The price tells sizes apart; a price changed since, only the name. The last
                    // tries tap a card whose buttons never looked ready.
                    val tapped = cardAction(
                        driver, site, offer, "open",
                        matchPrice = attempt < OPEN_CARD_READS / 2,
                        force = attempt >= OPEN_CARD_READS - 2
                    )
                    if (tapped?.found == true && tapped.live) break
                }
            }
        }
    }

    /**
     * show_results: the agent's picks and recommendation as the prices card; returns a summary for
     * the agent. When an item has no pick on a site it searched with one phrasing only, the agent
     * is told once, so "not found" isn't said after a single search.
     */
    private fun agentShow(driver: PaneDriver, args: JSONObject, run: AgentRun): String {
        val (chosen, next) = ShoppingAgent.parseResults(args, book, list, nextItemId)
        nextItemId = next
        val recommended = ShoppingAgent.parseRecommendation(args, chosen) { siteKey(driver, driver.siteKeys, it) }
        val asked = ShoppingAgent.result(chosen, driver.siteKeys, recommended)
        // The agent recommends by item prices; charges from recent bills can make another site
        // cheaper. The card then leads with that site, as the reply will, unless the shopper
        // chose the site.
        val shopperChose = args.optJSONObject("recommend")?.optBoolean("shopper_chose") == true
        val switched = if (shopperChose) null else PlanCalculator.cheaperThanRecommended(asked, plansFor(asked), avoid = run.walls.toSet())
        val result = switched?.let { (better, was) ->
            ShoppingAgent.result(
                chosen, driver.siteKeys,
                Recommendation(
                    better.parts.single().providerKey,
                    "Cheapest with charges: about ${formatRupees(better.total)}, against about ${formatRupees(was.total)} on ${driver.siteName(was.parts.single().providerKey)}."
                )
            )
        } ?: asked
        val switchNote = switched?.let { (better, was) ->
            val to = driver.siteName(better.parts.single().providerKey)
            val from = driver.siteName(was.parts.single().providerKey)
            " Counting charges from recent bills, $to comes to about ${formatRupees(better.total)} and $from to about ${formatRupees(was.total)}, " +
                "so the card recommends $to instead of $from. Recommend $to in your reply. Only if the shopper asked to buy from $from, " +
                "call show_results again with shopper_chose true."
        } ?: ""
        list = chosen.map { it.item }
        lastResult = result
        run.shown = result
        hasResults = true
        // A second call in the same run changes the card it showed, rather than adding another.
        shownCard?.let { old -> entries.removeAll { it.id == old } }
        shownCard = nextId
        add { ChatEntry.ResultCard(it, result, run.loginWalls(driver), emptyList(), run.addressWalls.map(driver::siteName)) }
        val missing = chosen.filter { it.picks.isEmpty() }.map { it.item.name }
        val searchedOnce = driver.siteKeys.filter { key ->
            key !in run.walls && (run.queries[key]?.size ?: 0) == 1 && chosen.any { c -> c.picks.none { it.listing.site == key } }
        }
        val nudge = if (searchedOnce.isNotEmpty() && !run.nudged) {
            run.nudged = true
            " Some items have no pick on ${searchedOnce.joinToString { driver.siteName(it) }}, which you searched with one phrasing only. " +
                "Search there again with other words before saying they don't have it, and call show_results again if you find it."
        } else ""
        return "Shown to the shopper as a prices card: ${chosen.size} item${if (chosen.size == 1) "" else "s"}" +
            (if (missing.isEmpty()) "" else ", nothing picked for ${missing.joinToString()}") +
            (if (recommended == null) ", with no recommendation" else "") +
            "." + switchNote + nudge + withCharges(driver, result) + " Otherwise reply to the shopper. Call show_results again only if the choice changes."
    }

    /**
     * For show_results: the cheapest ways to buy with each site's charges counted, from bills it
     * showed lately, and whether the recommendation is still the cheapest once they are. Empty
     * when no site's charges are known.
     */
    private fun withCharges(driver: PaneDriver, result: BasketResult): String {
        val plans = plansFor(result).filter { it.missing.isEmpty() }
        if (plans.none { it.feesKnown }) return ""
        val top = plans.take(3).joinToString("; ") { p ->
            (if (p.split) "split " + PlanCalculator.describe(p, driver::siteName) else "all on " + driver.siteName(p.parts.single().providerKey)) +
                " about ${formatRupees(p.total)}" + if (p.feesKnown) "" else " (some charges unknown)"
        }
        val pick = result.recommended?.providerKey
        val pickPlan = plans.firstOrNull { !it.split && it.parts.single().providerKey == pick }
        val cheaper = plans.firstOrNull()?.takeIf { pickPlan != null && it !== pickPlan && it.feesKnown && it.total < pickPlan.total - 0.5 }
        val stale = plans.take(3).flatMap { it.parts }.mapNotNull { p -> p.fees?.takeIf { !it.fresh }?.let { p.providerKey to it.fromMillis } }.distinct()
        val ageNote = if (stale.isEmpty()) "" else " Fees change by the hour, and these are from older bills: " +
            stale.joinToString { (site, at) -> "${driver.siteName(site)} at ${timeOf(at)}" } + "; the app reads the headline site's bill again after your reply if its cart has something in it."
        return " With charges from recent bills: $top." + ageNote +
            if (cheaper != null && pickPlan != null) {
                " Counting charges, your recommended ${driver.siteName(pick!!)} (about ${formatRupees(pickPlan.total)}) isn't the cheapest. " +
                    "The card shows the cheaper total under its headline; say so in your reply rather than showing the results again."
            } else ""
    }

    /**
     * apply_plan: makes the carts match the prices card. Unless only lines are to come out, the
     * app asks the shopper which sites' carts to fill, as its own button does, and waits for
     * the answer; then the reconcile in [fill] adds what's missing, asks before taking out any
     * line, and reads and returns the bills. In auto mode the shopper already said yes to
     * filling: every site with any of the items is filled without asking.
     */
    private suspend fun agentApplyPlan(driver: PaneDriver, auto: AutoRun?, args: JSONObject, onFilled: () -> Unit): String {
        val siteNames = stringsOf(args.optJSONArray("sites"))
        val addItems = args.optBoolean("add_items", true)
        // Lines to take out, by site key.
        val asked = args.optJSONArray("take_out")
        val takeOutAsked = HashMap<String, MutableList<Pair<String, Int>>>()
        for (i in 0 until (asked?.length() ?: 0)) {
            val o = asked!!.optJSONObject(i) ?: continue
            val key = siteKey(driver, driver.siteKeys, o.optString("site"))
                ?: return JSONObject().put("error", "No site that is on is called ${o.optString("site")}.").toString()
            takeOutAsked.getOrPut(key) { mutableListOf() } += o.optString("product") to o.optInt("count", 1)
        }
        if (!addItems) {
            if (takeOutAsked.isEmpty()) return JSONObject().put("error", "Nothing to do: add_items is false and take_out is empty.").toString()
            driver.showAllPanes()
            val outcome = fill(driver, null, emptyList(), takeOutAsked)
            onFilled()
            return outcomeJson(outcome, JSONObject().put("status", if (outcome.cancelled) "declined" else "done"), driver).toString()
        }
        val result = lastResult ?: return JSONObject().put("error", "Nothing is shown yet: call show_results first.").toString()
        // Only the sites asked for, as when trying one again after the shopper logged in there.
        val only = siteNames.mapNotNull { siteKey(driver, driver.siteKeys, it) }.toSet()
        if (siteNames.isNotEmpty() && only.isEmpty()) {
            return JSONObject().put("error", "None of ${siteNames.joinToString()} is on.").toString()
        }
        val before = lastComparison
        var outcome = FillOutcome()
        if (auto != null && only.isEmpty() && takeOutAsked.isEmpty()) {
            autoFill(driver, auto, result)
        } else {
            val waiting = CompletableDeferred<FillChoice?>()
            pendingFill = waiting
            fillRequest = if (only.isEmpty()) result else result.onlySites(only)
            val choice = try {
                withTimeoutOrNull(FILL_WAIT_MS) { waiting.await() }
            } finally {
                pendingFill = null
                fillRequest = null
            }
            if (choice == null || choice.sites.isEmpty()) {
                return JSONObject().put("status", "closed")
                    .put(
                        "note",
                        "The shopper closed the dialog without filling any cart, and it is gone now. If they still want " +
                            "the bills, they can tap a button on the prices card or ask you again."
                    ).toString()
            }
            driver.showAllPanes()
            if (choice.mode == FillMode.Empty) clearCarts(driver, choice.sites, "Emptied the carts first:") { planned(result, it) }
            outcome = fill(driver, result, choice.sites, takeOutAsked, match = choice.mode == FillMode.Match)
            if (outcome.cancelled) {
                return outcomeJson(outcome, JSONObject().put("status", "declined"), driver)
                    .put("note", "The shopper said no to the changes, so every cart is as it was.").toString()
            }
            // Filling some sites again keeps the other sites' bills for the same prices.
            val now = lastComparison
            if (before != null && now != null && now !== before && before.result === result) {
                val refilled = now.carts.map { it.providerKey }.toSet()
                lastComparison = CartComparison(before.carts.filter { it.providerKey !in refilled } + now.carts, result)
            }
        }
        onFilled()
        val carts = lastComparison ?: return outcomeJson(outcome, JSONObject().put("status", "failed").put("note", "No bill could be read."), driver).toString()
        return outcomeJson(outcome, JSONObject().put("status", "filled"), driver)
            .put("carts", AgentState.carts(carts, list, takenOut, driver::siteName)).toString()
    }

    /** What apply_plan did besides the bills: lines taken out, the shopper's own lines kept for items, lines not found. */
    private fun outcomeJson(outcome: FillOutcome, out: JSONObject, driver: PaneDriver): JSONObject {
        if (outcome.takenOut.isNotEmpty()) out.put("taken_out", JSONArray(outcome.takenOut))
        if (outcome.yours.isNotEmpty()) {
            out.put("kept_shoppers_own", JSONArray(outcome.yours))
                .put("kept_note", "The shopper already had these items in that cart as another product, so the app added nothing for them; their own product counts in the bill.")
        }
        if (outcome.notFound.isNotEmpty()) out.put("take_out_not_in_cart", JSONArray(outcome.notFound))
        return out
    }

    /**
     * The fill dialog was closed without filling: the agent waiting in fill_carts hears so.
     * Nothing happens when no agent is waiting.
     */
    fun declineFill() {
        pendingFill?.complete(null)
    }

    /**
     * The agent's conversation before a new message: earlier listings and product pages are cut
     * short (their ids still work), earlier reasoning is dropped and earlier app states are
     * replaced by a note (each message carries the current one), so each message doesn't resend
     * everything read so far. Tool calls a stopped run left without an answer are dropped too:
     * the conversation can't be sent with them.
     */
    private fun compactAgentInput() {
        agentInput = compacted(agentInput)
    }

    /**
     * [input] as [compactAgentInput] leaves it, without changing [input]: what it changes is
     * copied, so a chat can be kept while a run still uses the full conversation.
     */
    private fun compacted(input: JSONArray): JSONArray {
        val items = (0 until input.length()).mapNotNull { input.optJSONObject(it) }
        val answered = items.filter { it.optString("type") == "function_call_output" }.map { it.optString("call_id") }.toSet()
        val called = items.filter { it.optString("type") == "function_call" }.map { it.optString("call_id") }.toSet()
        val kept = JSONArray()
        for (item in items) {
            val out = when (item.optString("type")) {
                "reasoning" -> continue
                "function_call" -> if (item.optString("call_id") !in answered) continue else item
                "function_call_output" -> {
                    if (item.optString("call_id") !in called) continue
                    val output = item.optString("output")
                    if (output.length > OLD_OUTPUT_CHARS) {
                        copyOf(item).put("output", output.take(OLD_OUTPUT_CHARS) + " … (cut short; its ids still work)")
                    } else item
                }
                else -> if (item.optString("role") == "user") {
                    when (val content = item.opt("content")) {
                        is String -> copyOf(item).put("content", withoutOldState(content))
                        // Photos from look_at: only their labels stay; what the agent saw is in its replies.
                        is JSONArray -> copyOf(item).put("content", photoLabels(content))
                        else -> item
                    }
                } else item
            }
            kept.put(out)
        }
        return kept
    }

    /** A copy of [item] with the same values, to change without changing [item]. */
    private fun copyOf(item: JSONObject): JSONObject =
        JSONObject().also { c -> item.keys().forEach { k -> c.put(k, item.get(k)) } }

    /** A message's text parts, with a note where its photos were. */
    private fun photoLabels(content: JSONArray): String {
        val texts = (0 until content.length()).mapNotNull { content.optJSONObject(it) }
            .filter { it.optString("type") == "input_text" }.map { it.optString("text") }
        return texts.joinToString("\n") + "\n(The photos were shown here and aren't kept; look again with look_at if needed.)"
    }

    /** A shopper's message with its app state replaced by a short note. */
    private fun withoutOldState(content: String): String {
        val at = content.indexOf(AgentState.MARKER)
        val end = content.indexOf(SHOPPER_SAYS, at + 1)
        if (at < 0 || end < 0) return content
        return content.take(at) + "(App state at that time; the newest message has the current one.)" + content.substring(end)
    }

    /** Has ChatGPT answer [text] and applies its list. Returns whether the list changed, and the answer. */
    private suspend fun converse(text: String, driver: PaneDriver): Pair<Boolean, AssistantTurn> {
        // Skips the greeting, and the message itself, which goes last on its own.
        val history = AssistantPrompts.history(entries.drop(1).dropLast(1), driver::siteName)
        val prices = lastResult?.let { result ->
            AssistantPrompts.prices(result, driver::siteName) { item, site ->
                pageCache[cacheKey(site, item.search)]?.page?.offers.orEmpty()
            }
        }
        val on = driver.siteKeys
        val sites = AssistantPrompts.sites(on.map(driver::siteName), (driver.allSites - on.toSet()).map(driver::siteName))
        val reply = chatGpt.ask(AssistantPrompts.INSTRUCTIONS, AssistantPrompts.input(text, list, history, prices, sites))
        if (debugLog) Log.d(TAG, "assistant reply: $reply")
        val turn = AssistantPrompts.parse(reply)
        turn.reply?.let { r -> add { ChatEntry.FromAssistant(it, r, suggestions = turn.suggestions) } }
        val updated = turn.items ?: return false to turn
        val (items, next) = ListDiff.assignIds(list, updated, nextItemId)
        nextItemId = next
        val diff = ListDiff.between(list, items)
        val changed = !diff.isEmpty && items.isNotEmpty()
        if (changed) add { ChatEntry.ListCard(it, items, diff.takeIf { list.isNotEmpty() }) }
        list = items
        return changed to turn
    }

    /** Does what ChatGPT asked for after a message. */
    private suspend fun act(driver: PaneDriver, turn: AssistantTurn, changed: Boolean, sitesChanged: Boolean, auto: AutoRun?) {
        val action = turn.action
        if (action == AssistantAction.OpenCart) {
            openCart(driver, turn.site)
            return
        }
        if (list.isEmpty()) return
        // A question or a reply that leaves the list as it was needs no new carts.
        if (auto != null && (changed || sitesChanged || action == AssistantAction.Search || action == AssistantAction.FillCarts)) {
            runAuto(driver, auto)
            return
        }
        when (action) {
            // Prices were shown for the old list or sites: show them for the new ones. Saved
            // results are reused, so only added or changed items, and new sites, are searched.
            AssistantAction.None -> if ((changed || sitesChanged) && lastResult != null) searchAll(driver)
            // A changed list was just shown.
            AssistantAction.ShowList -> if (!changed) add { ChatEntry.ListCard(it, list, full = true) }
            AssistantAction.Search -> searchAll(driver)
            AssistantAction.FillCarts -> {
                // Prices for the list as it is now, searched afresh if it changed since.
                val result = lastResult?.takeIf { r -> r.items.map { it.item } == list } ?: searchAll(driver)
                if (result != null) fillRequest = result
            }
            AssistantAction.OpenCart -> Unit
        }
    }

    /**
     * Turns sites on and off as the chat asked, keeping at least one on. Returns whether the
     * sites to search changed; a site just turned on has its pane by then.
     */
    private suspend fun useSites(driver: PaneDriver, turn: AssistantTurn): Boolean {
        if (turn.sitesOn.isEmpty() && turn.sitesOff.isEmpty()) return false
        val before = driver.siteKeys.toSet()
        val on = turn.sitesOn.mapNotNull { siteKey(driver, driver.allSites, it) }
        val off = turn.sitesOff.mapNotNull { siteKey(driver, driver.allSites, it) }
        val after = before - off.toSet() + on
        if (after.isEmpty()) {
            add { ChatEntry.FromAssistant(it, "At least one site has to stay on, so I left them as they were.", isError = true) }
            return false
        }
        if (after == before) return false
        driver.useSites(after)
        // A site turned on gets its pane a moment later, and can't be searched before.
        withTimeoutOrNull(PANE_WAIT_MS) {
            while ((after - before).any { driver.view(it) == null }) delay(PANE_POLL_MS)
        }
        return true
    }

    /** The site among [keys] called [name]: by its whole name, or else the one name that holds it. */
    private fun siteKey(driver: PaneDriver, keys: List<String>, name: String): String? =
        keys.firstOrNull { driver.siteName(it).equals(name, ignoreCase = true) }
            ?: keys.singleOrNull { driver.siteName(it).contains(name, ignoreCase = true) || name.contains(driver.siteName(it), ignoreCase = true) }

    /** Asks the chat to show the cart of the site called [siteName], or else the cheapest filled cart. */
    private fun openCart(driver: PaneDriver, siteName: String?) {
        val named = siteName?.let { siteKey(driver, driver.siteKeys, it) }
        val key = named ?: lastComparison?.best?.providerKey
        if (key != null) {
            openCartRequest = key
        } else {
            add { ChatEntry.FromAssistant(it, "Fill the carts first, so I know which one is cheapest, or tell me which site's cart to open.") }
        }
    }

    /**
     * Auto mode: searches every site, then fills each site that has any of the items and
     * reads its bill, without asking in between. Nothing is ordered.
     */
    private suspend fun runAuto(driver: PaneDriver, auto: AutoRun) {
        val result = searchAll(driver) ?: return
        autoFill(driver, auto, result)
    }

    /** Auto mode's second half: fills every site that has any of [result]'s items, and reads its bill. */
    private suspend fun autoFill(driver: PaneDriver, auto: AutoRun, result: BasketResult) {
        val sites = result.sites.filter { it.found.isNotEmpty() }.map { it.providerKey }
        if (sites.isEmpty()) {
            add { ChatEntry.FromAssistant(it, "No site had any of your items, so no carts were filled.", isError = true) }
            return
        }
        if (auto.emptyFirst) {
            clearCarts(driver, sites, "Emptied the carts first:") { planned(result, it) }
        } else {
            // Take back what the app put in earlier for items that are off the list or changed.
            val removals = CartSync.removals(owned, result)
            if (removals.isNotEmpty()) takeOutAll(driver, removals)
        }
        fill(driver, result, sites, auto = true)
    }

    fun findBestPrices(driver: PaneDriver) {
        if (work != ShoppingWork.Idle || list.isEmpty()) return
        takenOff = emptyList()
        job = scope.launch {
            try {
                searchAll(driver)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e)
            } finally {
                work = ShoppingWork.Idle
            }
        }
    }

    /** Searches every site for the list and adds the prices card; null if it couldn't search. */
    private suspend fun searchAll(driver: PaneDriver): BasketResult? {
        val items = list
        val sites = driver.siteKeys
        if (sites.isEmpty()) {
            add { ChatEntry.FromAssistant(it, "No marketplaces are turned on. Pick some in the sites view first.", isError = true) }
            return null
        }
        driver.showAllPanes()
        try {
            val now = System.currentTimeMillis()
            pageCache.values.removeAll { now - it.atMillis > if (it.page.needsLogin || it.page.needsLocation) WALL_CACHE_MS else CACHE_MS }
            // Only items with a site lacking fresh results are searched; the rest reuse them.
            val toSearch = items.filter { item -> sites.any { pageCache[cacheKey(it, item.search)] == null } }
            val searches = items.map { item ->
                val missing = sites.filter { pageCache[cacheKey(it, item.search)] == null }
                if (missing.isNotEmpty()) {
                    work = ShoppingWork.Searching(item.name, toSearch.indexOf(item) + 1, toSearch.size)
                    val fetched = coroutineScope {
                        missing.map { key ->
                            siteActivity[key] = SiteActivity("Searching for ${item.name}", SiteActivity.State.Working)
                            async { key to searchSite(driver, key, item.search).also { siteActivity[key] = searched(it) } }
                        }.awaitAll()
                    }
                    // A login or address wall is kept too, though not for long, so a change to the list
                    // doesn't search that site again for every unchanged item. Logging in or setting
                    // the address clears it (forgetSite).
                    fetched.forEach { (key, page) ->
                        if (page != null) pageCache[cacheKey(key, item.search)] = CachedPage(page, System.currentTimeMillis())
                    }
                    val fresh = fetched.toMap()
                    ItemSearch(item, sites.mapNotNull { key -> fresh[key] ?: pageCache[cacheKey(key, item.search)]?.page })
                } else {
                    ItemSearch(item, sites.mapNotNull { key -> pageCache[cacheKey(key, item.search)]?.page })
                }
            }
            val pagesBySite = searches.flatMap { it.pages }.groupBy { it.providerKey }
            val needLogin = sites.filter { key -> pagesBySite[key]?.all { it.needsLogin } == true }
            val needLocation = sites.filter { key -> pagesBySite[key]?.all { it.needsLocation } == true }
            // A page that couldn't be read is no sign the site has nothing: it is said apart.
            val unreadable = sites.filter { key ->
                key !in needLogin && key !in needLocation && pagesBySite[key].orEmpty().let { pages ->
                    pages.isNotEmpty() && pages.all { it.offers.isEmpty() } && pages.any { ReadChecks.search(it) != null }
                }
            }
            val noResults = sites.filter { key ->
                key !in needLogin && key !in needLocation && key !in unreadable && pagesBySite[key].orEmpty().all { it.offers.isEmpty() }
            }

            val matches = matchAll(searches, driver)
            val used = sites.filter { it !in needLogin && it !in needLocation && it !in noResults && it !in unreadable }
            val result = BasketResult.from(searches, matches, used)
            val warnings = unreadable.map { "${driver.siteName(it)}'s page couldn't be read (it may have changed), so it was left out." } +
                used.mapNotNull(driver::warning)
            val reused = items.size - toSearch.size
            val reusedNote = when {
                reused == 0 -> null
                toSearch.isEmpty() -> "No new search was needed: these are the prices read earlier, for your list as it is now."
                else -> "Searched again only for ${toSearch.joinToString { it.name }}; the other $reused reused earlier results."
            }
            add {
                ChatEntry.ResultCard(
                    it, result, needLogin.map(driver::siteName), noResults.map(driver::siteName),
                    needLocation.map(driver::siteName), warnings, reusedNote
                )
            }
            hasResults = true
            lastResult = result
            return result
        } catch (e: CancellationException) {
            add { ChatEntry.FromAssistant(it, "Stopped.") }
            throw e
        }
    }

    fun stop() {
        job?.cancel()
    }

    /** When the shopper last asked something in this run of the app; 0 for a chat reopened from before. */
    private var lastAskedAt = 0L

    /** True once the chat has more than the greeting, so there is something to reset. */
    val canReset: Boolean get() = entries.size > 1 || work != ShoppingWork.Idle

    /** True if the app has put items in any site's cart during this chat. */
    val filledCarts: Boolean get() = entries.any { it is ChatEntry.CartCard }

    /**
     * Starts a new chat: stops whatever is running and clears the list and results.
     * Recent search results are kept, so searching the same items again is quick.
     * Items already put in site carts stay there.
     */
    fun reset() {
        // The chat so far stays in Past chats.
        saveNow()
        clearState()
        startChat()
        chatId = null
        val store = chatStore ?: return
        scope.launch { saveLock.withLock { withContext(Dispatchers.IO) { runCatching { store.setCurrent(null) } } } }
    }

    /** Stops whatever is running and forgets the chat, ready for a new one or a kept one. */
    private fun clearState() {
        job?.cancel()
        job = null
        entries.clear()
        takenOut.clear()
        list = emptyList()
        takenOff = emptyList()
        editBase = emptyList()
        handEditBase = emptyList()
        handEditCardId = null
        hasResults = false
        lastResult = null
        lastComparison = null
        cartContents.clear()
        changedCarts.clear()
        cartFocus = null
        badgesWhenAway.clear()
        fillRequest = null
        openCartRequest = null
        setupRequest = null
        nextItemId = 1
        owned = emptyList()
        book.clear()
        productPages.clear()
        agentInput = JSONArray()
        shownCard = null
        work = ShoppingWork.Idle
    }

    /** A new chat's greeting. */
    private fun startChat() {
        add { ChatEntry.FromAssistant(it, GREETING) }
        agentSeen = entries.last().id
        chatStarted = System.currentTimeMillis()
    }

    // Keeping chats on the phone

    /** The kept chat this one is, or null until it is first kept. */
    private var chatId: String? = null

    /** When this chat began. */
    private var chatStarted = System.currentTimeMillis()

    /** Kept chats, newest first, for Past chats. */
    var pastChats by mutableStateOf<List<ChatSummary>>(emptyList())
        private set

    /** The kept chat on screen, if it has been kept yet. */
    val openChatId: String? get() = chatId

    /** One write to the chat files at a time, in the order they were asked for. */
    private val saveLock = Mutex()

    /**
     * Keeps the chat as it is now, if the shopper has said anything in it. The chat is read
     * here, at once; the file is written in the background.
     */
    fun saveNow() {
        val store = chatStore ?: return
        val first = entries.firstOrNull { it is ChatEntry.FromUser } as ChatEntry.FromUser? ?: return
        val now = System.currentTimeMillis()
        val text = runCatching { chatJson(now).toString() }
            .onFailure { Log.w(TAG, "couldn't keep the chat", it) }
            .getOrNull() ?: return
        val id = chatId ?: newChatId().also { chatId = it }
        val summary = ChatSummary(id, shortName(first.text.replace('\n', ' '), TITLE_CHARS), list.map { it.name }, now)
        scope.launch {
            val kept = saveLock.withLock { withContext(Dispatchers.IO) { runCatching { store.save(summary, text) }.getOrNull() } }
            if (kept != null) pastChats = kept
        }
    }

    private fun newChatId(): String =
        java.lang.Long.toString(System.currentTimeMillis(), 36) + "-" + java.lang.Long.toString((Math.random() * 1e9).toLong(), 36)

    /**
     * Opens a kept chat in place of this one, which is kept first. Not while a run is working:
     * the shopper stops it first.
     */
    fun openChat(id: String) {
        val store = chatStore ?: return
        if (work != ShoppingWork.Idle || id == chatId) return
        saveNow()
        scope.launch {
            val chat = saveLock.withLock { withContext(Dispatchers.IO) { store.load(id) } }
            if (chat == null || work != ShoppingWork.Idle) return@launch
            clearState()
            if (!restoreChat(id, chat)) {
                startChat()
                chatId = null
                return@launch
            }
            saveLock.withLock { withContext(Dispatchers.IO) { runCatching { store.setCurrent(id) } } }
        }
    }

    /** Deletes a kept chat; deleting the open one starts a new chat. */
    fun deleteChat(id: String) {
        val store = chatStore ?: return
        if (id == chatId) {
            if (work != ShoppingWork.Idle) return
            clearState()
            startChat()
            chatId = null
        }
        scope.launch {
            val kept = saveLock.withLock { withContext(Dispatchers.IO) { runCatching { store.delete(id) }.getOrNull() } }
            if (kept != null) pastChats = kept
        }
    }

    /** The chat as JSON: what's on screen, the list, the carts and the agent's conversation, photos left out. */
    private fun chatJson(now: Long): JSONObject {
        val shown = entries.toList()
        val resultCard = shown.firstOrNull { it is ChatEntry.ResultCard && it.result === lastResult }?.id
        val cartCard = shown.firstOrNull { it is ChatEntry.CartCard && it.comparison === lastComparison }?.id
        val conversation = compacted(agentInput)
        // Only listings the kept conversation still names: the rest of what was read is cut
        // from it, so the agent can't ask for them by id anyway.
        val named = LISTING_ID.findAll(conversation.toString()).map { it.value }.toSet()
        return JSONObject()
            .put("v", CHAT_VERSION)
            .put("started", chatStarted)
            .put("updated", now)
            // Still true when the chat is opened again: the app was closed mid-run.
            .put("working", work != ShoppingWork.Idle)
            .put("entries", ChatJson.arr(shown, ChatJson::entry))
            .put("list", ChatJson.arr(list, ChatJson::item))
            .put("nextItemId", nextItemId)
            .put("hasResults", hasResults)
            .put("agentSeen", agentSeen)
            .putOpt("lastResult", resultCard?.let { JSONObject().put("card", it) } ?: lastResult?.let { JSONObject().put("prices", ChatJson.basket(it)) })
            .putOpt("lastComparison", cartCard?.let { JSONObject().put("card", it) } ?: lastComparison?.let { JSONObject().put("carts", ChatJson.comparison(it)) })
            .put("owned", ChatJson.arr(owned, ChatJson::owned))
            .put("cartContents", ChatJson.arr(cartContents.values.toList(), ChatJson::contents))
            .put("changedCarts", JSONArray(changedCarts.toList()))
            .put("takenOut", ChatJson.arr(takenOut.toList(), ChatJson::cart))
            .put("takenOff", ChatJson.arr(takenOff) { t ->
                JSONObject().put("item", ChatJson.item(t.item)).putOpt("plan", t.plan?.let(ChatJson::plan)).putOpt("cardId", t.cardId)
            })
            .put("editBase", ChatJson.arr(editBase, ChatJson::item))
            .put("handEditBase", ChatJson.arr(handEditBase, ChatJson::item))
            .putOpt("handEditCardId", handEditCardId)
            .put("listings", ChatJson.arr(book.all.filter { it.id in named }, ChatJson::listing))
            .put("nextListing", book.nextNumber)
            .put("agentInput", conversation)
    }

    /**
     * Puts the kept chat [chat] on screen as [id], after [clearState]. Returns false if it can't
     * be read. Carts change by the hour, so an old chat's cart readings and what the app put in
     * them are forgotten, and the chat says so.
     */
    private fun restoreChat(id: String, chat: JSONObject): Boolean = runCatching {
        val shown = ChatJson.list(chat.optJSONArray("entries"), ChatJson::entry)
        if (shown.isEmpty()) return false
        val updated = chat.optLong("updated")
        val age = System.currentTimeMillis() - updated
        entries.addAll(shown)
        nextId = shown.maxOf { it.id } + 1
        list = ChatJson.list(chat.optJSONArray("list"), ChatJson::item)
        nextItemId = maxOf(chat.optInt("nextItemId", 1), (list.maxOfOrNull { it.id } ?: 0) + 1)
        hasResults = chat.optBoolean("hasResults")
        agentSeen = chat.optLong("agentSeen", -1L)
        fun card(o: JSONObject?) = o?.takeIf { it.has("card") }?.optLong("card")?.let { c -> shown.firstOrNull { it.id == c } }
        val last = chat.optJSONObject("lastResult")
        lastResult = (card(last) as? ChatEntry.ResultCard)?.result ?: last?.optJSONObject("prices")?.let(ChatJson::basket)
        val carts = chat.optJSONObject("lastComparison")
        lastComparison = (card(carts) as? ChatEntry.CartCard)?.comparison ?: carts?.optJSONObject("carts")?.let(ChatJson::comparison)
        if (age < CARTS_KEPT_MS) {
            owned = ChatJson.list(chat.optJSONArray("owned"), ChatJson::owned)
            ChatJson.list(chat.optJSONArray("cartContents"), ChatJson::contents).forEach { cartContents[it.providerKey] = it }
            changedCarts.addAll(ChatJson.strings(chat.optJSONArray("changedCarts")))
        }
        // Taken-out carts are known by identity: each kept one is the card's cart it equals, the
        // earliest not used yet (a later card can hold an equal cart that is still in).
        val cardCarts = shown.filterIsInstance<ChatEntry.CartCard>().flatMap { it.comparison.carts }
        val used = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<SiteCart, Boolean>())
        ChatJson.list(chat.optJSONArray("takenOut"), ChatJson::cart).forEach { saved ->
            cardCarts.firstOrNull { it == saved && it !in used }?.let { used += it; takenOut += it }
        }
        takenOff = ChatJson.list(chat.optJSONArray("takenOff")) { t ->
            TakenOff(ChatJson.item(t.getJSONObject("item")), t.optJSONObject("plan")?.let(ChatJson::plan), if (t.isNull("cardId")) null else t.optLong("cardId"))
        }
        editBase = ChatJson.list(chat.optJSONArray("editBase"), ChatJson::item)
        handEditBase = ChatJson.list(chat.optJSONArray("handEditBase"), ChatJson::item)
        handEditCardId = if (chat.isNull("handEditCardId")) null else chat.optLong("handEditCardId")
        book.restore(ChatJson.list(chat.optJSONArray("listings"), ChatJson::listing), chat.optInt("nextListing", 1))
        agentInput = chat.optJSONArray("agentInput") ?: JSONArray()
        chatStarted = chat.optLong("started", updated)
        chatId = id
        // The app was closed (swiped away, or Android needed the memory) while it worked on the
        // shopper's last message, so it never finished: say so, and offer to send it again.
        val lastUser = entries.lastOrNull { it is ChatEntry.FromUser } as ChatEntry.FromUser?
        if (lastUser != null && (chat.optBoolean("working") || entries.last() === lastUser)) {
            val again = lastUser.text.trim().takeIf { it.length <= RESEND_CHARS && '\n' !in it } ?: "Try again"
            add { ChatEntry.FromAssistant(it, UNANSWERED_NOTE, isError = true, suggestions = listOf(again)) }
        }
        if (age > OLD_CHAT_MS) {
            val note = "$OLD_CHAT_NOTE${whenText(updated)}. Prices and carts may have changed since: ask me to search again, or read a cart again, before you buy."
            val lastEntry = entries.last()
            if (lastEntry is ChatEntry.FromAssistant && lastEntry.text.startsWith(OLD_CHAT_NOTE)) entries.removeAt(entries.lastIndex)
            add { ChatEntry.FromAssistant(it, note) }
        }
        true
    }.onFailure {
        Log.w(TAG, "couldn't open a kept chat", it)
        clearState()
    }.getOrDefault(false)

    /** "yesterday at 6:40 pm", "12 Nov at 9:05 am". */
    private fun whenText(millis: Long): String {
        val day = android.text.format.DateUtils.getRelativeTimeSpanString(
            millis, System.currentTimeMillis(), android.text.format.DateUtils.DAY_IN_MILLIS
        ).toString()
        return "$day at ${timeOf(millis)}"
    }

    /**
     * Puts each chosen site's items in its cart, then reads the site's real bill. Only the
     * sites the shopper confirmed are touched; nothing is ever ordered. [mode] says what happens
     * to what the carts hold already: matched to the list (asking before anything comes out),
     * kept, or emptied first, so the bills show only the list.
     */
    fun fillCarts(driver: PaneDriver, result: BasketResult, siteKeys: List<String>, mode: FillMode = FillMode.Add) {
        // The agent asked, and fills them in its own run, so it gets the bills back.
        pendingFill?.let {
            it.complete(FillChoice(siteKeys, mode))
            return
        }
        if (work != ShoppingWork.Idle || siteKeys.isEmpty()) return
        job = scope.launch {
            try {
                if (mode == FillMode.Empty) clearCarts(driver, siteKeys, "Emptied the carts first:") { planned(result, it) }
                fill(driver, result, siteKeys, match = mode == FillMode.Match)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e)
            } finally {
                work = ShoppingWork.Idle
            }
        }
    }

    /** What making the carts match the plan did, beyond the bills, for the agent and the chat. */
    private class FillOutcome(
        /** The shopper said no to the changes, or didn't answer: nothing was changed. */
        val cancelled: Boolean = false,
        /** Lines taken out, as "Site: product × units". */
        val takenOut: List<String> = emptyList(),
        /** Items not added because the shopper's own line in that cart is that item already, as "Site: item (their product)". */
        val yours: List<String> = emptyList(),
        /** Lines asked to be taken out that the cart didn't hold. */
        val notFound: List<String> = emptyList()
    )

    /**
     * Makes the sites' carts match [result]'s picks, all at the same time, then adds the card
     * with their bills. First each cart is read as it is; adding then stops at the packs wanted,
     * counting what is there, so nothing goes in twice. A line the shopper put in that ChatGPT
     * says already is a list item stands in for it, unless the shopper wants that item added too.
     * [takeOutAsked] lines (by site key: product name and units) come out only once the shopper
     * says yes to each; that question is asked even in [auto] mode, which otherwise asks nothing.
     */
    private suspend fun fill(
        driver: PaneDriver,
        result: BasketResult?,
        siteKeys: List<String>,
        takeOutAsked: Map<String, List<Pair<String, Int>>> = emptyMap(),
        auto: Boolean = false,
        /** Make each filled cart hold just the list: what isn't on it comes out, once the shopper says yes. */
        match: Boolean = false
    ): FillOutcome = coroutineScope {
        // Each site works in its own pane, so all of them fill at the same time.
        val show = progressShower(driver, if (siteKeys.isEmpty()) "Changing carts" else "Filling carts")
        val carts = java.util.Collections.synchronizedList(mutableListOf<SiteCart>())
        val takenOut = java.util.Collections.synchronizedList(mutableListOf<String>())
        try {
            // 1. Each cart as it is, before anything is pressed.
            val plans = (siteKeys + takeOutAsked.keys).distinct().mapNotNull { site ->
                val options = if (result == null || site !in siteKeys) emptyList() else result.items.mapNotNull { plan ->
                    plan.options.firstOrNull { it.providerKey == site }?.let { plan.item to it }
                }
                val asked = takeOutAsked[site].orEmpty()
                if (options.isEmpty() && asked.isEmpty()) return@mapNotNull null
                show(site, "checking the cart")
                async {
                    val contents = readContents(driver, site, options.map { it.second.offer }.ifEmpty { lastAdded(site) })
                    CartPlanner.plan(site, options, contents, asked, match = match && site in siteKeys)
                }
            }.awaitAll()
            // 2. What the shopper already has, and their say on it.
            val (checked, decision) = decide(plans, auto) ?: run {
                plans.forEach { show(it.providerKey, DONE_STEP) }
                add { ChatEntry.FromAssistant(it, "Left the carts as they were.") }
                return@coroutineScope FillOutcome(cancelled = true)
            }
            // A move: units of an item taken out of one cart in this plan go into another on top of
            // what that cart has, where filling otherwise stops at the packs wanted, so moving into
            // a cart that holds the product already adds rather than losing one.
            val moved = if (result == null) emptyMap() else CartPlanner.moves(result, checked, decision)
            // 3. Each cart changed, all at the same time.
            checked.map { plan ->
                async {
                    val site = plan.providerKey
                    val name = driver.siteName(site)
                    val outs = plan.takeOut.filter { (line, _) -> (site to line.name) in decision.takeOut }
                    if (outs.isNotEmpty()) {
                        val got = HashMap<String, Int>()
                        val removed = takeOut(driver, site, outs.map { (line, units) -> CartPlanner.offerOf(line) to units }, got) { step -> show(site, step) }
                        if (removed == null) {
                            takenOut += "$name: couldn't open the cart to take anything out"
                        } else {
                            outs.forEach { (line, units) ->
                                // What really came out, as the cart page counts it after.
                                val out = got[line.name] ?: 0
                                takenOut += when {
                                    out >= units -> "$name: ${line.name} × $units"
                                    out == 0 -> "$name: ${line.name} couldn't be taken out; it's still in the cart"
                                    else -> "$name: ${line.name}, only $out of $units taken out"
                                }
                                // Units the app had put in come out last: the shopper's own go first.
                                val apps = (out - line.shopperUnits).coerceAtLeast(0)
                                if (apps > 0) owned = CartSync.afterRemoval(owned, site, line.name, apps)
                            }
                        }
                    }
                    if (plan.options.isEmpty()) {
                        // Only taken out: the latest bills card with this site shows it as it is now.
                        if (outs.isNotEmpty()) {
                            val at = entries.indexOfLast { it is ChatEntry.CartCard && it.comparison.carts.any { c -> c.providerKey == site } }
                            (entries.getOrNull(at) as? ChatEntry.CartCard)?.let { card ->
                                show(site, "reading the bill")
                                card.comparison.carts.firstOrNull { it.providerKey == site }?.let { recheckCard(driver, card.id, it) }
                            }
                        }
                        show(site, DONE_STEP)
                        return@async
                    }
                    // The shopper's own line stands in for an item, unless they want it added too.
                    val standIns = plan.lookalikes.filter { (site to it.item.id) !in decision.addAnyway }.distinctBy { it.item.id }
                    val options = plan.options.filter { (item, _) -> standIns.none { it.item.id == item.id } }
                    val cart = fillOne(
                        driver, site, options, { step -> show(site, step) },
                        // Taking lines out changed the cart: look at it again.
                        known = if (outs.isEmpty()) plan.present else null,
                        yours = standIns.map { AddedItem.yours(it.item, it.line) },
                        extra = moved.mapValues { (_, from) -> from.filterKeys { it != site }.values.sum() }.filterValues { it > 0 }
                    )
                    carts += cart
                    siteActivity[site] = filled(cart)
                }
            }.awaitAll()
            owned = CartSync.afterFill(owned, carts)
            carts.forEach { cart -> cart.bill?.let { noteCartPage(driver, cart.providerKey, it) } }
            // Same order as the sites were listed, whichever finished first.
            val ordered = siteKeys.mapNotNull { k -> carts.firstOrNull { it.providerKey == k } }
            if (takenOut.isNotEmpty()) add { ChatEntry.FromAssistant(it, "Took out:\n" + takenOut.joinToString("\n")) }
            if (result != null && ordered.isNotEmpty()) {
                val comparison = CartComparison(ordered, result)
                lastComparison = comparison
                add { ChatEntry.CartCard(it, comparison) }
            }
            FillOutcome(
                takenOut = takenOut.toList(),
                yours = ordered.flatMap { c -> c.items.filter { it.yours }.map { "${driver.siteName(c.providerKey)}: ${it.item.name} (${it.offer.name})" } },
                notFound = checked.flatMap { p -> p.notFound.map { "${driver.siteName(p.providerKey)}: $it" } }
            )
        } catch (e: CancellationException) {
            val done = carts.toList()
            owned = CartSync.afterFill(owned, done)
            if (done.isNotEmpty() && result != null) add { ChatEntry.CartCard(it, CartComparison(done, result)) }
            add { ChatEntry.FromAssistant(it, "Stopped. Items already added stay in those carts.") }
            throw e
        }
    }

    /**
     * Has ChatGPT say which of the shopper's own cart lines already are list items, then asks the
     * shopper about those and about every line to take out. Returns the plans with only the
     * confirmed lookalikes, and the shopper's answer; null if they said no or didn't answer.
     * Auto mode adds no lookalike, without asking; taking out lines always asks.
     */
    private suspend fun decide(plans: List<SitePlan>, auto: Boolean): Pair<List<SitePlan>, CartDecision>? {
        val candidates = plans.flatMap { it.lookalikes }
        val confirmed = if (candidates.isEmpty()) emptyList() else try {
            val reply = chatGpt.ask(LookalikePrompts.INSTRUCTIONS.trimIndent(), LookalikePrompts.input(candidates))
            if (debugLog) Log.d(TAG, "lookalikes: ${LookalikePrompts.input(candidates)} -> $reply")
            LookalikePrompts.parse(reply, candidates)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Without ChatGPT's word nothing is taken for the same item: the fill adds as before.
            if (debugLog) Log.d(TAG, "lookalike check failed: $e")
            emptyList()
        }
        val checked = plans.map { p -> p.copy(lookalikes = p.lookalikes.filter { it in confirmed }) }
        val nothingToAsk = checked.none { it.lookalikes.isNotEmpty() || it.takeOut.isNotEmpty() }
        if (nothingToAsk || (auto && checked.none { it.takeOut.isNotEmpty() })) return checked to CartDecision(emptySet(), emptySet())
        val waiting = CompletableDeferred<CartDecision?>()
        cartQuestion = CartQuestion(checked, waiting)
        // The run's notification and the chat say it waits for the shopper, not "Changing carts":
        // with the app out of sight, that is the only sign the dialog is up.
        val was = work
        work = ShoppingWork.Acting(CART_QUESTION_WAIT)
        val answer = try {
            withTimeoutOrNull(FILL_WAIT_MS) { waiting.await() }
        } finally {
            cartQuestion = null
            if (work == ShoppingWork.Acting(CART_QUESTION_WAIT)) work = was
        }
        return answer?.let { checked to it }
    }

    /**
     * Before the carts change: shopper lines that already are list items, and lines asked to be
     * taken out. The chat shows it as a dialog and answers with [answerCartQuestion].
     */
    class CartQuestion(val plans: List<SitePlan>, internal val answer: CompletableDeferred<CartDecision?>)

    /** The question before the carts change, while it waits for the shopper; null otherwise. */
    var cartQuestion by mutableStateOf<CartQuestion?>(null)
        private set

    /** The shopper's answer to [cartQuestion]; null leaves every cart as it is. */
    fun answerCartQuestion(decision: CartDecision?) {
        cartQuestion?.answer?.complete(decision)
    }

    /** What a site's pane says after a search there. */
    private fun searched(page: PageOffers?): SiteActivity = when {
        page == null -> SiteActivity("The page didn't load", SiteActivity.State.NeedsYou)
        page.needsLogin -> SiteActivity("Asks you to log in", SiteActivity.State.NeedsYou)
        page.needsLocation -> SiteActivity("Needs a delivery address", SiteActivity.State.NeedsYou)
        ReadChecks.search(page) != null -> SiteActivity("Couldn't read this page", SiteActivity.State.NeedsYou)
        page.offers.isEmpty() -> SiteActivity("Nothing found", SiteActivity.State.Done)
        else -> SiteActivity("Found ${page.offers.size} products", SiteActivity.State.Done)
    }

    /** What a site's pane says once its cart is filled: what to pay, or that it needs a look. */
    private fun filled(cart: SiteCart): SiteActivity {
        val pay = cart.bill?.let { "To pay ${formatRupees(it.toPay)}" }
        return when {
            cart.problem == null && cart.complete && pay != null -> SiteActivity(pay, SiteActivity.State.Done)
            pay != null -> SiteActivity("$pay, not everything added", SiteActivity.State.NeedsYou)
            else -> SiteActivity("Needs a look", SiteActivity.State.NeedsYou)
        }
    }

    /**
     * Shows each site's step, one line per site, while sites work in their panes at once,
     * and on each site's pane.
     */
    private fun progressShower(driver: PaneDriver, title: String): (String, String) -> Unit {
        val progress = LinkedHashMap<String, String>()
        return { site, step ->
            progress[driver.siteName(site)] = step
            siteActivity[site] = if (step == DONE_STEP) SiteActivity("Done", SiteActivity.State.Done)
            else SiteActivity(step.replaceFirstChar { it.uppercase() }, SiteActivity.State.Working)
            work = ShoppingWork.Carting(
                siteName = "",
                step = progress.entries.joinToString("\n") { (n, st) -> "$n: $st" },
                number = progress.values.count { it == DONE_STEP },
                total = progress.size,
                title = title
            )
        }
    }

    /**
     * Empties each chosen site's cart completely, the shopper's own items too, by pressing −
     * on its cart page until nothing is left. All sites work at the same time.
     */
    fun emptyCarts(driver: PaneDriver, siteKeys: List<String>) {
        if (work != ShoppingWork.Idle || siteKeys.isEmpty()) return
        job = scope.launch {
            try {
                clearCarts(driver, siteKeys, "Carts:", ::lastAdded)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e)
            } finally {
                work = ShoppingWork.Idle
            }
        }
    }

    /**
     * Empties the sites' carts at the same time, then says how each went under [title]. On a site
     * with several cart tabs (Flipkart), the tab emptied is the one [products] go to.
     */
    private suspend fun clearCarts(
        driver: PaneDriver,
        siteKeys: List<String>,
        title: String,
        products: (String) -> List<Offer>
    ) = coroutineScope {
        val show = progressShower(driver, "Emptying carts")
        val done = java.util.Collections.synchronizedList(mutableListOf<EmptiedCart>())
        fun report(heading: String) {
            // The app's own units are gone with everything else.
            owned = owned.filter { o -> done.none { it.providerKey == o.providerKey } }
            val lines = siteKeys.mapNotNull { k -> done.firstOrNull { it.providerKey == k } }
                .joinToString("\n") { it.describe(driver.siteName(it.providerKey)) }
            add { ChatEntry.FromAssistant(it, if (lines.isEmpty()) heading else "$heading\n$lines") }
        }
        try {
            siteKeys.map { site ->
                show(site, "waiting")
                async {
                    clearCart(driver, site, products(site)) { step -> show(site, step) }.also {
                        done += it
                        siteActivity[site] = if (it.problem == null && it.left == 0) SiteActivity("Emptied", SiteActivity.State.Done)
                        else SiteActivity("${it.left} items left", SiteActivity.State.NeedsYou)
                    }
                }
            }.awaitAll()
            report(title)
        } catch (e: CancellationException) {
            report("Stopped emptying carts.")
            throw e
        }
    }

    /** Takes the given units out of each site's cart, all sites at once; see [CartSync.removals]. */
    private suspend fun takeOutAll(driver: PaneDriver, removals: Map<String, List<Pair<Offer, Int>>>) = coroutineScope {
        val show = progressShower(driver, "Taking out what's no longer on the list")
        removals.map { (site, list) ->
            show(site, "waiting")
            async {
                val removed = takeOut(driver, site, list) { step -> show(site, step) }
                show(site, DONE_STEP)
                if (removed == null) {
                    add { ChatEntry.FromAssistant(it, "Couldn't open ${driver.siteName(site)}'s cart to take out what's no longer on the list.", isError = true) }
                }
            }
        }.awaitAll()
    }

    /**
     * Presses − on the cart page for each listing, as many times as given, and keeps the
     * ledger of the app's own units up to date. Returns how many came out, or null without a cart page.
     */
    private suspend fun takeOut(
        driver: PaneDriver,
        site: String,
        list: List<Pair<Offer, Int>>,
        /**
         * Filled with how many units of each listing really came out, by its name. Given, the
         * caller keeps the ledger of the app's own units, knowing whose units they were.
         */
        outs: MutableMap<String, Int>? = null,
        show: (String) -> Unit
    ): Int? {
        val track = outs == null
        show("opening the cart")
        if (debugLog) Log.d(TAG, "$site cart: taking out ${list.joinToString { "${it.second}× ${it.first.name}" }}")
        if (!openCart(driver, site, list.map { it.first })) return null
        if (debugLog) Log.d(TAG, "$site cart: page open for taking out")
        var removed = 0
        for ((offer, units) in list) {
            show("removing ${shortName(offer.name, 30)}")
            // Cart pages draw their items a moment after loading: wait for this one. A press
            // while the page is still loading can be lost (Amazon's).
            for (attempt in 0 until MAX_READS) {
                delay(READ_INTERVAL_MS)
                if (cardAction(driver, site, offer, "find", matchPrice = false)?.found == true) break
            }
            var out = 0
            // A line at a seller's minimum quantity has no −, only Delete: taking all of it out
            // is one press of that.
            val now = cardAction(driver, site, offer, "find", matchPrice = false)
            if (now != null && now.found && now.count > 0 && !now.canMinus && now.canDelete && units >= now.count) {
                pressCard(driver, site, offer, "delete", force = true, matchPrice = false)
                var checks = 0
                while (checks++ < LATE_COUNT_CHECKS) {
                    delay(STEP_DELAY_MS)
                    val after = cardAction(driver, site, offer, "find", matchPrice = false)
                    if (after?.found != true || after.count == 0) {
                        out = now.count
                        break
                    }
                }
                if (debugLog) Log.d(TAG, "$site cart: deleted ${offer.name}, $out of ${now.count} gone")
                outs?.put(offer.name, out)
                if (track) owned = CartSync.afterRemoval(owned, site, offer.name, out)
                removed += out
                continue
            }
            val unitsBefore = cartUnits(driver, site)
            repeat(units) {
                val state = pressCard(driver, site, offer, "minus", force = false, matchPrice = false)
                delay(STEP_DELAY_MS)
                if (state?.found != true || state.count == 0) return@repeat
                // A "Remove this item?" prompt (Flipkart's) hides the line without taking it out:
                // say yes to it first.
                if (cardAction(driver, site, offer, "confirmRemove", matchPrice = false)?.found == true) delay(STEP_DELAY_MS)
                // Count only what the page shows gone: one fewer, or the line taken away. Some
                // carts (Flipkart's) take a few seconds to show it.
                var checks = 0
                while (true) {
                    val after = cardAction(driver, site, offer, "find", matchPrice = false)
                    if (after?.found != true || after.count < state.count) { out++; break }
                    if (checks++ >= LATE_COUNT_CHECKS) break
                    delay(STEP_DELAY_MS)
                }
            }
            // A line out of sight for a moment looks gone: what counts is the cart's own total.
            val unitsAfter = cartUnits(driver, site)
            if (unitsBefore != null && unitsAfter != null) out = out.coerceAtMost((unitsBefore - unitsAfter).coerceAtLeast(0))
            if (debugLog) Log.d(TAG, "$site cart: took out $out of $units ${offer.name} (cart held $unitsBefore, now $unitsAfter)")
            outs?.put(offer.name, out)
            if (track) owned = CartSync.afterRemoval(owned, site, offer.name, out)
            removed += out
        }
        forgetSite(site)
        return removed
    }

    /** Units on the open cart page once two reads agree, 0 for an empty cart; null if it can't be read. */
    private suspend fun cartUnits(driver: PaneDriver, site: String): Int? {
        var last: Int? = null
        repeat(UNIT_READS) {
            val now = cartLines(driver, site, "lines")?.units
            if (now != null && now == last) return now
            last = now
            delay(READ_INTERVAL_MS)
        }
        return last
    }

    /** Takes every item out of one site's cart, reporting each step through [show]. */
    private suspend fun clearCart(driver: PaneDriver, site: String, products: List<Offer>, show: (String) -> Unit): EmptiedCart {
        show("opening the cart")
        if (!openCart(driver, site, products)) return EmptiedCart(site, 0, 0, problem = "the app doesn't know its cart page.")
        // Cart pages draw their lines a moment after loading; an empty cart says so instead.
        var lines: CartLines? = null
        var emptyReads = 0
        for (attempt in 0 until MAX_READS) {
            delay(READ_INTERVAL_MS)
            val previous = lines
            lines = cartLines(driver, site, "lines")
            // Lines can draw one by one: wait until two reads in a row agree.
            if ((lines?.lines ?: 0) > 0 && lines == previous) break
            if ((lines?.lines ?: 0) == 0 && pageSaysEmpty(driver, site) && ++emptyReads >= 2) break
        }
        val start = lines?.units ?: 0
        if (start == 0) {
            show(DONE_STEP)
            return if (emptyReads >= 2) EmptiedCart(site, 0, 0, wasEmpty = true)
            else EmptiedCart(site, 0, 0, problem = "couldn't find any items on its cart page. If it has some, remove them in its pane.")
        }
        var left = start
        // A page can redraw a line just after the last − was pressed: look once more at the end.
        for (round in 0 until 2) {
            var stuck = 0
            var presses = 0
            while (left > 0 && stuck < MAX_STUCK_PRESSES && presses++ < MAX_EMPTY_PRESSES) {
                show("removing (${(start - left).coerceAtLeast(0)} of $start out)")
                if (cartLines(driver, site, "removeOne")?.pressed != true) break
                delay(STEP_DELAY_MS)
                val now = cartLines(driver, site, "lines")?.units ?: break
                if (now < left) stuck = 0 else stuck++
                left = now
            }
            if (left > 0) break
            delay(READ_INTERVAL_MS)
            left = cartLines(driver, site, "lines")?.units ?: 0
            if (left == 0) break
        }
        // Refresh what the app knows about this site's cart.
        driver.cartCount(site)
        show(DONE_STEP)
        return EmptiedCart(site, removed = (start - left).coerceAtLeast(0), left = left)
    }

    /**
     * How many of each listing [site]'s cart holds now, read on its cart page (the tab these
     * listings go to). Null when the app can't tell: no cart page, or no lines and no "empty".
     */
    private suspend fun inCartNow(driver: PaneDriver, site: String, offers: List<Offer>): Map<Offer, Int>? {
        if (!openCart(driver, site, offers)) return null
        var lines: CartLines? = null
        var emptyReads = 0
        for (attempt in 0 until MAX_READS) {
            delay(READ_INTERVAL_MS)
            val previous = lines
            lines = cartLines(driver, site, "lines")
            // Lines can draw one by one: wait until two reads in a row agree.
            if ((lines?.lines ?: 0) > 0 && lines == previous) break
            if ((lines?.lines ?: 0) == 0 && pageSaysEmpty(driver, site) && ++emptyReads >= 2) return offers.associateWith { 0 }
        }
        if ((lines?.lines ?: 0) == 0) return null
        return offers.associateWith { offer ->
            cardAction(driver, site, offer, "find", matchPrice = false)?.takeIf { it.found }?.count ?: 0
        }
    }

    /** Units on the open cart page, once two reads agree (lines can draw one by one); null if none show. */
    private suspend fun unitsOnPage(driver: PaneDriver, site: String): Int? {
        var last: Int? = null
        repeat(UNIT_READS) {
            val now = cartLines(driver, site, "lines")?.units?.takeIf { it > 0 }
            if (now != null && now == last) return now
            last = now
            delay(READ_INTERVAL_MS)
        }
        return last
    }

    private suspend fun cartLines(driver: PaneDriver, site: String, mode: String): CartLines? {
        val view = driver.view(site) ?: return null
        val args = JSONObject().put("mode", mode).put("name", "").put("price", "")
        val raw = runPageScript(view, scripts.load(CART_SCRIPT).replace("__OC_ARGS__", args.toString())) ?: return null
        return runCatching { CartLines.parse(JSONObject(raw)) }.getOrNull()
    }

    /** True if the open cart page says the cart is empty. */
    private suspend fun pageSaysEmpty(driver: PaneDriver, site: String): Boolean {
        val view = driver.view(site) ?: return false
        val raw = runPageScript(view, scripts.load(BILL_SCRIPT)) ?: return false
        return runCatching { JSONObject(raw).optBoolean("empty") }.getOrDefault(false)
    }

    /** Fills one site's cart and reads its bill, reporting each step through [show]. */
    private suspend fun fillOne(
        driver: PaneDriver,
        site: String,
        options: List<Pair<WantedItem, ItemOption>>,
        show: (String) -> Unit,
        /** Units of each listing the cart page showed just before, if it was read; otherwise it is read here. */
        known: Map<Offer, Int>? = null,
        /** Items the shopper's own lines in the cart are already; nothing is added for them. */
        yours: List<AddedItem> = emptyList(),
        /** Units moved in from other carts, by item id: added on top of what this cart holds. */
        extra: Map<Int, Int> = emptyMap()
    ): SiteCart {
        val name = driver.siteName(site)
        show("checking the cart")
        val itemsBefore = driver.cartCount(site)
        // What the cart already holds: a product page or search card may not show it, and
        // adding again would put in a second one (or, on Amazon, one in the Amazon Now cart).
        val present = known ?: inCartNow(driver, site, options.map { it.second.offer })
        if (debugLog) Log.d(TAG, "$site cart before the fill: ${present?.values}")
        val added = yours.toMutableList()
        for ((i, pair) in options.withIndex()) {
            val (item, picked) = pair
            val have = present?.get(picked.offer) ?: 0
            val option = CartPlanner.target(picked, have, extra[item.id] ?: 0)
            if (have >= option.packs) {
                added += AddedItem.alreadyThere(item, option.offer, option.packs, have)
                continue
            }
            show("adding ${item.name} (${i + 1} of ${options.size})")
            val one = addToCart(driver, site, item, option).withCartBefore(have)
            added += one
            // A site that wants a login or an address won't take the rest either.
            if (one.problem == LOGIN_PROBLEM || one.problem == LOCATION_PROBLEM) {
                options.drop(i + 1).forEach { (it2, o2) -> added += AddedItem(it2, o2.offer, o2.packs, 0, 0, one.problem) }
                break
            }
        }
        val anyAdded = added.any { it.inCart > 0 }
        val read = if (anyAdded || (itemsBefore ?: 0) > 0) {
            show("reading the bill")
            readBill(driver, site, added.filter { it.inCart > 0 }.map { it.offer })
        } else null
        val bill = read?.bill
        val emptied = read?.empty == true
        // The cart badge can miss items in the tab whose bill was read (Flipkart counts only its
        // main cart, not Minutes): count what the cart page itself holds, less what the app added.
        val onPage = if (bill != null) unitsOnPage(driver, site) else null
        val before = onPage?.let { (it - added.sumOf { a -> a.addedByApp }).coerceAtLeast(0) } ?: itemsBefore
        if (debugLog) Log.d(TAG, "$site cart: badge said $itemsBefore before, page holds $onPage")
        // A new cart can change which address or fees apply; search afresh next time.
        forgetSite(site)
        show(DONE_STEP)
        return SiteCart(
            providerKey = site,
            // In the list's order, the shopper's own lines among the rest.
            items = added.sortedBy { a -> list.indexOfFirst { it.id == a.item.id }.let { if (it < 0) Int.MAX_VALUE else it } },
            bill = bill,
            itemsBefore = before,
            problem = cartProblem(name, added, bill, emptied)
        )
    }

    /**
     * What's wrong with a site's cart after a fill or a fresh look at it, in words, or null.
     * [tookOut]: the app took its adds back out of this cart, so an item missing is no problem.
     */
    private fun cartProblem(name: String, added: List<AddedItem>, bill: Bill?, emptied: Boolean, tookOut: Boolean = false): String? = when {
        added.all { it.problem == LOGIN_PROBLEM } -> "$name wants you to log in before it lets you add to its cart."
        added.all { it.problem == LOCATION_PROBLEM } -> "$name wants a delivery address first. Set it with Set up in Your sites."
        tookOut && added.none { it.inCart > 0 } -> null
        added.none { it.inCart > 0 } -> "Nothing could be added to $name's cart."
        emptied -> "$name's cart came up empty: without your login it can drop items when it asks you to log in. Log in on $name to use its cart."
        bill == null -> "Couldn't read the bill on $name's cart page."
        else -> null
    }

    /**
     * Looks at a site's cart again after a fill that couldn't read its bill or tell what went
     * in, which happens when the app was out of sight: counts what the cart page holds of each
     * item and reads the bill. The card in [entryId] then shows the cart as it is now. Adds and
     * removes nothing.
     */
    fun checkCartAgain(driver: PaneDriver, entryId: Long, cart: SiteCart) {
        if (work != ShoppingWork.Idle) return
        val site = cart.providerKey
        val name = driver.siteName(site)
        job = scope.launch {
            try {
                work = ShoppingWork.Carting(name, "checking the cart", 0, 0)
                driver.showAllPanes()
                val tookOut = wasTakenOut(cart)
                val (fresh, read) = recheckCard(driver, entryId, cart)
                val units = fresh.items.sumOf { it.inCart }
                add {
                    ChatEntry.FromAssistant(
                        it,
                        when {
                            tookOut && fresh.bill != null && units == 0 ->
                                "Checked $name's cart again: what the app added is out, ${formatRupees(fresh.bill.toPay)} to pay for what's left."
                            fresh.bill != null -> "Checked $name's cart again: ${fresh.items.count { a -> a.inCart > 0 }} of ${fresh.items.size} " +
                                "items in it, ${formatRupees(fresh.bill.toPay)} to pay."
                            read?.empty == true -> "Checked $name's cart again: it's empty."
                            units > 0 -> "Checked $name's cart again: $units item${if (units == 1) "" else "s"} from your list in it, but its bill still couldn't be read. Open its cart to see it."
                            else -> "Checked $name's cart again, but couldn't read it. Open its cart to see it."
                        },
                        isError = fresh.bill == null && read?.empty != true
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e)
            } finally {
                work = ShoppingWork.Idle
            }
        }
    }

    /**
     * Looks at one site's cart on the bills card [entryId] again and updates that card, the
     * ledger of the app's own units and the carts bar. Adds and removes nothing.
     */
    private suspend fun recheckCard(driver: PaneDriver, entryId: Long, cart: SiteCart): Pair<SiteCart, BillRead?> {
        val site = cart.providerKey
        val name = driver.siteName(site)
        // The app took its own adds back out of this cart (Remove what was added): what isn't
        // there now was taken out on purpose, not left out by the site.
        val tookOut = wasTakenOut(cart)
        val (fresh, read) = lockOf(site).withLock {
                    siteActivity[site] = SiteActivity("Checking the cart", SiteActivity.State.Working)
                    val present = inCartNow(driver, site, cart.items.map { it.offer })
                    // Each item as the page shows it now; one the page doesn't show stays as it was.
                    val items = cart.items.map { a ->
                        val have = present?.get(a.offer) ?: return@map a
                        a.copy(
                            inCart = have,
                            problem = when {
                                have >= a.wanted -> null
                                tookOut && have < a.wanted -> if (have == 0) TAKEN_OUT_PROBLEM else "Taken out: $have of ${a.wanted} left in the cart."
                                a.problem != null -> a.problem
                                have == 0 -> "Not in the cart."
                                else -> "Only $have of ${a.wanted} in the cart."
                            }
                        )
                    }
                    work = ShoppingWork.Carting(name, "reading the bill", 0, 0)
                    val read = readBill(driver, site, items.filter { it.inCart > 0 }.map { it.offer })
                    val bill = read?.bill
                    val onPage = if (bill != null) unitsOnPage(driver, site) else null
                    val before = onPage?.let { (it - items.sumOf { a -> a.addedByApp }).coerceAtLeast(0) } ?: cart.itemsBefore
                    SiteCart(site, items, bill, before, cartProblem(name, items, bill, read?.empty == true, tookOut)) to read
                }
                // The card's cart, read again, is still the one the app emptied of its adds; the
                // old one is on no card any more, so it can't be mistaken for another card's.
                if (tookOut) {
                    takenOut.removeAll { it === cart }
                    takenOut += fresh
                }
                siteActivity[site] = filled(fresh)
                // Units the first look missed were the app's own adds, so they count as its.
                owned = CartSync.afterFill(owned, listOf(fresh.copy(items = fresh.items.zip(cart.items) { now, was -> now.copy(before = was.inCart) })))
                cart.items.zip(fresh.items).filter { (was, now) -> now.inCart < was.inCart }.forEach { (was, now) ->
                    owned = CartSync.afterRemoval(owned, site, was.offer.name, was.inCart - now.inCart)
                }
                fresh.bill?.let { noteCartPage(driver, site, it) }
                forgetSite(site)
                val index = entries.indexOfFirst { it.id == entryId }
                val card = entries.getOrNull(index) as? ChatEntry.CartCard
                if (card != null) {
                    val updated = CartComparison(card.comparison.carts.map { if (it.providerKey == site) fresh else it }, card.comparison.result)
                    entries[index] = card.copy(comparison = updated)
                    if (lastComparison === card.comparison) lastComparison = updated
                }
        return fresh to read
    }

    /**
     * Reads carts the shopper changed on their sites, as soon as they are back: each one's lines
     * and bill for the carts bar, and its part of the latest bills card, so neither shows an old
     * bill. The change note then says what it costs now, and the bar opens at the first one.
     */
    private fun readChangedCarts(driver: PaneDriver, sites: List<String>) {
        if (work != ShoppingWork.Idle || sites.isEmpty()) return
        job = scope.launch {
            try {
                driver.showAllPanes()
                for (site in sites) {
                    val name = driver.siteName(site)
                    work = ShoppingWork.Carting(name, "reading the cart you changed", 0, 0)
                    val contents = lockOf(site).withLock { readContents(driver, site) }
                    // The latest bills card with this site on it shows its bill as it is now too.
                    val at = entries.indexOfLast { it is ChatEntry.CartCard && it.comparison.carts.any { c -> c.providerKey == site } }
                    val card = entries.getOrNull(at) as? ChatEntry.CartCard
                    card?.comparison?.carts?.firstOrNull { it.providerKey == site }?.let { recheckCard(driver, card.id, it) }
                    val note = entries.indexOfLast { it is ChatEntry.CartChanged && it.providerKey == site }
                    (entries.getOrNull(note) as? ChatEntry.CartChanged)?.let { n ->
                        entries[note] = n.copy(read = contents != null, toPay = contents?.bill?.toPay, units = contents?.units)
                    }
                }
                cartFocus = sites.first()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e)
            } finally {
                work = ShoppingWork.Idle
            }
        }
    }

    /** Takes out only what the app put in a site's cart; anything the shopper had stays. */
    fun emptyAdded(driver: PaneDriver, cart: SiteCart) {
        if (work != ShoppingWork.Idle) return
        val name = driver.siteName(cart.providerKey)
        job = scope.launch {
            try {
                val list = cart.items.filter { it.addedByApp > 0 }.map { it.offer to it.addedByApp }
                val removed = takeOut(driver, cart.providerKey, list) { step -> work = ShoppingWork.Carting(name, step, 0, 0) }
                if (removed == null) {
                    add { ChatEntry.FromAssistant(it, "Couldn't open $name's cart. Remove the items in its pane.", isError = true) }
                    return@launch
                }
                if (removed > 0) takenOut += cart
                add { ChatEntry.FromAssistant(it, "Took $removed item${if (removed == 1) "" else "s"} the app added out of $name's cart.") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e)
            } finally {
                work = ShoppingWork.Idle
            }
        }
    }

    /**
     * Leaves each cart with only its part of [comparison]'s plan: takes out the units the app
     * added of items bought on another site, then reads the bills of the carts in the plan
     * again, since a smaller order can pay different charges. Says what each now costs.
     */
    fun keepPlan(driver: PaneDriver, comparison: CartComparison) {
        if (work != ShoppingWork.Idle) return
        val plan = comparison.plan ?: return
        val removals = comparison.removalsForPlan()
        val sites = comparison.carts.map { it.providerKey }.filter { it in removals || plan.parts.any { p -> p.providerKey == it } }
        job = scope.launch {
            val show = progressShower(driver, "Keeping each cart's part")
            val lines = java.util.Collections.synchronizedMap(mutableMapOf<String, String>())
            val paid = java.util.Collections.synchronizedMap(mutableMapOf<String, Double>())
            try {
                coroutineScope {
                    sites.map { site ->
                        show(site, "waiting")
                        async {
                            val name = driver.siteName(site)
                            val list = removals[site].orEmpty()
                            val removed = if (list.isEmpty()) 0 else takeOut(driver, site, list) { step -> show(site, step) }
                            val short = removed == null || removed < list.sumOf { it.second }
                            val part = plan.parts.firstOrNull { it.providerKey == site }
                            if (part == null) {
                                comparison.carts.firstOrNull { it.providerKey == site }?.takeIf { !short }?.let { takenOut += it }
                                lines[site] = if (short) "$name: couldn't take everything out; check its cart." else "$name: took out what the app added."
                            } else {
                                show(site, "reading the bill")
                                val bill = readBill(driver, site, part.lines.map { it.option.offer })?.bill
                                bill?.let { paid[site] = it.toPay }
                                lines[site] = "$name: " + part.lines.joinToString { it.item.name } +
                                    (bill?.let { ", pay ${formatRupees(it.toPay)}" } ?: ", bill not read") +
                                    (if (short) ". Some items for other sites are still in it; check before ordering." else "")
                            }
                            show(site, DONE_STEP)
                        }
                    }.awaitAll()
                }
                val text = buildString {
                    append(if (plan.split) "Each cart now holds only its part of the order:" else "Only ${driver.siteName(plan.parts[0].providerKey)}'s cart holds the list now:")
                    sites.forEach { s -> lines[s]?.let { append('\n').append(it) } }
                    if (plan.split && paid.size == plan.parts.size) {
                        val total = paid.values.sum()
                        append("\nTogether ${formatRupees(total)}")
                        val more = total - plan.total
                        append(
                            when {
                                more >= 1 -> ", ${formatRupees(more)} more than estimated: the smaller orders pay more charges."
                                more <= -1 -> ", ${formatRupees(-more)} less than estimated."
                                else -> ", as estimated."
                            }
                        )
                    }
                }
                add { ChatEntry.FromAssistant(it, text) }
            } catch (e: CancellationException) {
                add { ChatEntry.FromAssistant(it, "Stopped. Check each cart before ordering.") }
                throw e
            } catch (e: Exception) {
                fail(e)
            } finally {
                work = ShoppingWork.Idle
            }
        }
    }

    /** Finds the product on the site's search page and sets its quantity to the packs needed. */
    private suspend fun addToCart(driver: PaneDriver, site: String, item: WantedItem, option: ItemOption): AddedItem {
        val began = android.os.SystemClock.elapsedRealtime()
        fun mark(step: String) {
            if (debugLog) Log.d(TAG, "$site add ${shortName(item.name, 24)}: $step at +${android.os.SystemClock.elapsedRealtime() - began} ms")
        }
        val page = searchSite(driver, site, item.search)
        mark("searched")
        if (page?.needsLogin == true) return AddedItem(item, option.offer, option.packs, 0, 0, LOGIN_PROBLEM)
        if (page?.needsLocation == true) return AddedItem(item, option.offer, option.packs, 0, 0, LOCATION_PROBLEM)
        // Results can still be rendering; look once more before giving up.
        val first = cardAction(driver, site, option.offer, "find")?.takeIf { it.found }
            ?: run {
                delay(STEP_DELAY_MS)
                cardAction(driver, site, option.offer, "find")
            }
        mark("card ${if (first?.found == true) "found" else "not found"}")
        if (first == null || !first.found) {
            if (option.offer.link != null) return addOnProductPage(driver, site, item, option)
            if (debugLog) Log.d(TAG, "$site cart: ${option.offer.name} not found on the page")
            return AddedItem(item, option.offer, option.packs, 0, 0, "Couldn't find it on the page any more.")
        }
        var state: CardState = first
        // Some sites draw their cards before the buttons work, or before they show what's already
        // in the cart (Flipkart): wait until they do.
        var waits = 0
        while (!state.live && waits++ < LIVE_WAIT_READS) {
            delay(READ_INTERVAL_MS)
            state = cardAction(driver, site, option.offer, "find") ?: state
        }
        // A page that never looks ready gets its presses anyway.
        val force = !state.live
        mark(if (force) "card never looked ready" else "card ready")
        val before = state.count
        if (state.count == 0) {
            if (!state.canAdd) {
                if (!state.outOfStock && option.offer.link != null) return addOnProductPage(driver, site, item, option)
                val why = if (state.outOfStock) "Out of stock now." else "No ADD button on its card."
                return AddedItem(item, option.offer, option.packs, 0, 0, why)
            }
            // A page can redraw its list just as ADD is pressed (Flipkart), losing the press: after
            // a long enough look at a count still at 0 with ADD still there, press once more.
            val badgeBefore = state.badge
            for (attempt in 0 until ADD_ATTEMPTS) {
                pressCard(driver, site, option.offer, "add", force)
                delay(STEP_DELAY_MS)
                choosePack(driver, site, option.offer)
                // The site's cart icon counting more shows the add at once, even where the card is
                // redrawn or hidden after ADD (Amazon's search page) and can't show its count.
                val quick = cardAction(driver, site, option.offer, "find", force = force)
                val badgeNow = quick?.badge
                if (badgeBefore != null && badgeNow != null && badgeNow > badgeBefore && (quick.found != true || quick.count == 0)) {
                    state = state.copy(count = badgeNow - badgeBefore, canPlus = false)
                    mark("added, as the cart icon shows ($badgeBefore → $badgeNow)")
                    break
                }
                state = readCard(driver, site, option.offer, force) ?: state
                // Some sites (Flipkart Minutes) show the new count a few seconds late, especially while
                // other panes are busy too: look again before calling it a failure.
                var checks = 0
                while (state.count == 0 && checks++ < LATE_COUNT_CHECKS) {
                    delay(STEP_DELAY_MS)
                    state = readCard(driver, site, option.offer, force) ?: state
                }
                if (state.count > 0 || !state.canAdd) break
            }
            mark("ADD pressed, count ${state.count}")
            if (state.count == 0) {
                if (debugLog) Log.d(TAG, "$site cart: ${option.offer.name} ADD pressed but count stayed 0")
                return AddedItem(item, option.offer, option.packs, 0, 0, "The site didn't add it. It may want you to log in.")
            }
        }
        // Raise the quantity one step at a time; stop if the site stops accepting more.
        var stuck = 0
        while (state.count < option.packs && state.canPlus && stuck < 2) {
            val was = state.count
            pressCard(driver, site, option.offer, "plus", force)
            delay(STEP_DELAY_MS)
            choosePack(driver, site, option.offer)
            state = readCard(driver, site, option.offer, force) ?: state
            if (state.count <= was) stuck++ else stuck = 0
        }
        mark("count ${state.count} of ${option.packs}")
        // A seller can put in more than asked ("Minimum quantity required: 6" on Amazon): bring
        // it down to what's wanted. If − can't, the line comes out, but only if it was all the
        // app's: a count the shopper had stays, and they are told.
        if (state.count > maxOf(option.packs, before)) {
            mark("over: ${state.count} in, ${option.packs} wanted")
            stuck = 0
            while (state.count > option.packs && state.canMinus && stuck < 2) {
                val was = state.count
                pressCard(driver, site, option.offer, "minus", force)
                delay(STEP_DELAY_MS)
                state = readCard(driver, site, option.offer, force) ?: state
                if (state.count >= was) stuck++ else stuck = 0
            }
            if (state.count > option.packs) {
                val least = state.minQty ?: state.count
                if (debugLog) Log.d(TAG, "$site cart: ${option.offer.name} came in as ${state.count}, ${option.packs} wanted")
                if (before == 0 && state.canDelete) {
                    pressCard(driver, site, option.offer, "delete", force = true)
                    delay(STEP_DELAY_MS)
                    var checks = 0
                    while (checks++ < LATE_COUNT_CHECKS) {
                        state = readCard(driver, site, option.offer, force) ?: state
                        if (state.count == 0) break
                        delay(STEP_DELAY_MS)
                    }
                }
                // A search card without Delete (Amazon's): its cart page has one.
                if (before == 0 && state.count > 0) {
                    val out = takeOut(driver, site, listOf(option.offer to state.count)) {}
                    if (out != null && out >= state.count) state = state.copy(count = 0)
                }
                val problem = if (state.count == 0) {
                    "The seller sells at least $least, more than the ${option.packs} wanted, so it was taken out again."
                } else {
                    "The seller sells at least $least, so ${state.count} are in the cart, not ${option.packs}. Lower it in ${driver.siteName(site)}'s cart."
                }
                return AddedItem(item, option.offer, option.packs, before, state.count, problem)
            }
        }
        val problem = if (state.count < option.packs) "Only ${state.count} of ${option.packs} could be added; the site may limit how many." else null
        if (debugLog) Log.d(TAG, "$site cart: ${option.offer.name} ${state.count}/${option.packs}")
        return AddedItem(item, option.offer, option.packs, before, state.count, problem)
    }

    /**
     * Adds one from the product's own page, for sites whose search cards have no ADD (Flipkart)
     * or only an Amazon Now one (Amazon.in, where the page offers normal delivery too).
     * The page has no count to raise, so a wanted count above one is left to the cart page.
     */
    private suspend fun addOnProductPage(driver: PaneDriver, site: String, item: WantedItem, option: ItemOption): AddedItem {
        val offer = option.offer
        val link = offer.link ?: return AddedItem(item, offer, option.packs, 0, 0, "No ADD button on its card.")
        val loadsBefore = driver.loads(site)
        driver.navigate(site, link)
        withTimeoutOrNull(PAGE_LOAD_TIMEOUT_MS) { snapshotFlow { driver.loads(site) }.first { it > loadsBefore } }
        var state: CardState? = null
        for (read in 0 until MAX_READS) {
            delay(READ_INTERVAL_MS)
            state = cardAction(driver, site, offer, "page", force = read == MAX_READS - 1)
            if (state != null && state.found && state.live) break
            if (state?.nowOnly == true) break
        }
        val before = state?.count ?: 0
        if (state?.nowOnly == true) {
            if (debugLog) Log.d(TAG, "$site cart: ${offer.name}: Amazon Now only")
            return AddedItem(item, offer, option.packs, 0, 0, NOW_ONLY_PROBLEM)
        }
        if (state == null || !state.found) {
            val why = if (state?.outOfStock == true) "Out of stock now." else "No Add to cart button on its page."
            if (debugLog) Log.d(TAG, "$site cart: ${offer.name}: $why")
            return AddedItem(item, offer, option.packs, 0, 0, why)
        }
        // Some pages never say "Go to cart": the count on the site's cart icon going up shows the
        // add, or Flipkart's cart icon button getting its tick.
        val badgeBefore = state.badge
        val markBefore = state.mark
        fun added(s: CardState) = s.count > 0 || badgeBefore != null && s.badge != null && s.badge > badgeBefore ||
            markBefore != null && s.mark != null && s.mark != markBefore
        var now: CardState = state
        // The reads above waited for the page to be ready, or long enough: press now. A press
        // that lands while the page is still wiring its buttons does nothing (Flipkart's desktop
        // page), so press once more if the page still offers Add to cart and shows no add. Once
        // added, that button becomes "Go to cart", so a second press can't add a second one.
        var presses = 0
        while (now.canAdd && !added(now) && presses++ < PAGE_ADD_PRESSES) {
            val pressed = cardAction(driver, site, offer, "pageAdd", force = true)
            val view = driver.view(site)
            if (pressed?.tap != null && view != null) tap(view, pressed.tap)
            var checks = 0
            do {
                delay(STEP_DELAY_MS)
                now = cardAction(driver, site, offer, "page") ?: now
            } while (!added(now) && checks++ < LATE_COUNT_CHECKS)
            if (debugLog && !added(now)) Log.d(TAG, "$site cart: ${offer.name}: press $presses showed no add")
        }
        val inCart = if (added(now)) maxOf(now.count, 1) else 0
        if (debugLog) Log.d(TAG, "$site cart: ${offer.name} from its page, in cart: $inCart")
        val problem = when {
            inCart == 0 -> "The site didn't add it. It may want you to log in."
            inCart < option.packs -> "Added one; set the quantity to ${option.packs} in ${driver.siteName(site)}'s cart."
            else -> null
        }
        return AddedItem(item, offer, option.packs, before, inCart, problem)
    }

    /**
     * Presses ADD or + on a card. While the card isn't live yet the script presses nothing, so
     * it is safe to try again; after a while it presses anyway.
     */
    private suspend fun pressCard(
        driver: PaneDriver,
        site: String,
        offer: Offer,
        mode: String,
        force: Boolean,
        matchPrice: Boolean = true
    ): CardState? {
        var result = cardAction(driver, site, offer, mode, matchPrice = matchPrice, force = force)
        var tries = 0
        while (result != null && result.found && !result.live && tries++ < MAX_READS) {
            delay(READ_INTERVAL_MS)
            result = cardAction(driver, site, offer, mode, matchPrice = matchPrice, force = tries == MAX_READS)
        }
        return result
    }

    /**
     * Reads a card's count after a press. A site can redraw its list just then (Flipkart), so the
     * card can be missing or freshly drawn with a stale count for a moment: look again until it
     * has settled.
     */
    private suspend fun readCard(driver: PaneDriver, site: String, offer: Offer, force: Boolean): CardState? {
        var state = cardAction(driver, site, offer, "find", force = force)
        var reads = 0
        while ((state == null || !state.found || !state.live) && reads++ < MAX_READS) {
            delay(READ_INTERVAL_MS)
            state = cardAction(driver, site, offer, "find", force = force)
        }
        return state
    }

    /**
     * Some sites (Instamart) open a pack-size picker after ADD or +. If one is open, add the
     * pack with this price in it and confirm, so the picker closes with exactly one more.
     */
    private suspend fun choosePack(driver: PaneDriver, site: String, offer: Offer) {
        val pick = cardAction(driver, site, offer, "variant") ?: return
        if (!pick.picker) return
        if (pick.found) delay(STEP_DELAY_MS)
        cardAction(driver, site, offer, "confirm")
        delay(STEP_DELAY_MS)
        if (debugLog) Log.d(TAG, "$site cart: picked the ${formatRupees(offer.price)} pack of ${offer.name} (${pick.found})")
    }

    private suspend fun cardAction(
        driver: PaneDriver,
        site: String,
        offer: Offer,
        mode: String,
        matchPrice: Boolean = true,
        force: Boolean = false
    ): CardState? {
        val view = driver.view(site) ?: return null
        val args = JSONObject()
            .put("mode", mode)
            .put("name", offer.name)
            .put("price", if (matchPrice) formatRupees(offer.price) else "")
            .put("force", force)
        val js = scripts.load(CART_SCRIPT).replace("__OC_ARGS__", args.toString())
        val raw = runPageScript(view, js) ?: return null
        return runCatching { CardState.parse(JSONObject(raw)) }.getOrNull()
    }

    /** Opens the site's cart page, the tab that holds [products] (see [cartTab]), and waits for it to load. */
    private suspend fun openCart(driver: PaneDriver, site: String, products: List<Offer>): Boolean {
        val url = driver.cartUrl(site)?.let { cartTab(it, products.map { p -> p.link }) } ?: return false
        // Whatever comes next may change the cart: what was read of it no longer holds.
        cartContents.remove(site)
        val loadsBefore = driver.loads(site)
        val started = android.os.SystemClock.elapsedRealtime()
        driver.navigate(site, url)
        val loaded = withTimeoutOrNull(PAGE_LOAD_TIMEOUT_MS) { snapshotFlow { driver.loads(site) }.first { it > loadsBefore } }
        if (debugLog) Log.d(TAG, "$site cart page ${if (loaded == null) "not loaded after" else "loaded in"} ${android.os.SystemClock.elapsedRealtime() - started} ms")
        return true
    }

    /** The cart page to show for [site]: the tab holding what the app last put in its cart. */
    fun cartPage(site: String, url: String): String = cartTab(url, lastAdded(site).map { it.link })

    /** What the app put in [site]'s cart in the last fill. */
    private fun lastAdded(site: String): List<Offer> =
        lastComparison?.carts?.firstOrNull { it.providerKey == site }?.items?.filter { it.inCart > 0 }?.map { it.offer }.orEmpty()

    /** The listings a fill will put in [site]'s cart. */
    private fun planned(result: BasketResult, site: String): List<Offer> =
        result.items.mapNotNull { plan -> plan.options.firstOrNull { it.providerKey == site }?.offer }

    /** A cart page's bill, or that the page said the cart is empty. */
    private class BillRead(val bill: Bill?, val empty: Boolean)

    /** Opens the cart and reads its bill, giving the page a few seconds to fill it in. */
    private suspend fun readBill(driver: PaneDriver, site: String, products: List<Offer>): BillRead? {
        if (!openCart(driver, site, products)) return null
        return billOnPage(driver, site)
    }

    /**
     * Opens [site]'s cart and reads every line on it, whoever put it there, and its bill, once
     * the lines stop changing. Adds and removes nothing. Keeps what it read in [cartContents].
     * Null if the page didn't load or showed neither lines nor that the cart is empty.
     */
    private suspend fun readContents(driver: PaneDriver, site: String, products: List<Offer> = lastAdded(site)): CartContents? {
        // The products say which tab of the cart to read (Flipkart Minutes has its own).
        if (!openCart(driver, site, products)) return null
        var last: List<CartLine>? = null
        var settled: List<CartLine>? = null
        var emptyReads = 0
        for (attempt in 0 until CONTENT_READS) {
            delay(READ_INTERVAL_MS)
            val now = cartItems(driver, site)
            if (debugLog) Log.d(TAG, "$site cart lines: ${now?.joinToString { "${it.count}× ${it.name} @${it.shownPrice}" }}")
            // Lines can draw one by one: wait until two reads in a row agree.
            if (!now.isNullOrEmpty() && now == last) {
                settled = now
                break
            }
            if (now.isNullOrEmpty() && pageSaysEmpty(driver, site) && ++emptyReads >= 2) {
                settled = emptyList()
                break
            }
            last = now
        }
        val lines = settled ?: last?.takeIf { it.isNotEmpty() }
        if (lines == null) {
            noteRead(ReadOutcome(site, ReadKind.Cart, System.currentTimeMillis(), ReadIssue("cart_unread", "showed a cart whose lines couldn't be read")))
            return null
        }
        val bill = if (lines.isEmpty()) null else billOnPage(driver, site)?.bill
        val contents = CartContents(site, CartContents.withOwners(lines, owned, site), bill, System.currentTimeMillis())
        val issue = ReadChecks.cart(contents)
        noteRead(ReadOutcome(site, ReadKind.Cart, System.currentTimeMillis(), issue,
            "${lines.size} lines, ${contents.units} units, ${lines.count { it.shownPrice != null }} with a price, bill ${if (bill == null) "not read" else "read"}"))
        if (issue != null) {
            val note = "${driver.siteName(site)}'s cart may not have been read right: its lines don't add up to the bill's item total. Check the cart on the site before you rely on it."
            if ((entries.lastOrNull() as? ChatEntry.FromAssistant)?.text != note) add { ChatEntry.FromAssistant(it, note) }
        }
        cartContents[site] = contents
        changedCarts.remove(site)
        return contents
    }

    /**
     * After a fill or a check, with [site]'s cart page still open and its [bill] just read: keeps
     * its lines in [cartContents], for the carts bar, with the app's own units marked.
     */
    private suspend fun noteCartPage(driver: PaneDriver, site: String, bill: Bill) {
        val lines = cartItems(driver, site)?.takeIf { it.isNotEmpty() } ?: return
        cartContents[site] = CartContents(site, CartContents.withOwners(lines, owned, site), bill, System.currentTimeMillis())
        changedCarts.remove(site)
    }

    /** The open cart page's lines, as the cart script reads them; null if it couldn't run. */
    private suspend fun cartItems(driver: PaneDriver, site: String): List<CartLine>? {
        val view = driver.view(site) ?: return null
        val args = JSONObject().put("mode", "items").put("name", "").put("price", "")
        val raw = runPageScript(view, scripts.load(CART_SCRIPT).replace("__OC_ARGS__", args.toString())) ?: return null
        if (debugLog) Log.d(TAG, "$site cart items: $raw")
        return runCatching { CartContents.parse(site, JSONObject(raw), null, 0L)?.lines }.getOrNull()
    }

    /** The bill on the open cart page, giving the page a few seconds to fill it in. */
    private suspend fun billOnPage(driver: PaneDriver, site: String): BillRead? {
        var emptyReads = 0
        repeat(MAX_READS) {
            delay(READ_INTERVAL_MS)
            val view = driver.view(site) ?: return null
            val raw = runPageScript(view, scripts.load(BILL_SCRIPT)) ?: return@repeat
            val json = runCatching { JSONObject(raw) }.getOrNull() ?: return@repeat
            // Some cart pages show "empty" for a moment while loading; twice in a row is real.
            if (json.optBoolean("empty")) {
                if (++emptyReads >= 2) return BillRead(null, empty = true)
                return@repeat
            }
            emptyReads = 0
            val bill = runCatching { BillParser.parse(json) }.getOrNull()
            if (bill != null) {
                if (debugLog) Log.d(TAG, "$site bill: $raw")
                val issue = ReadChecks.bill(bill)
                // A bill that doesn't hold together would make wrong fee estimates.
                if (issue == null) noteFees(site, bill) else Log.w(TAG, "$site bill: ${issue.code}")
                val off = bill.lines.sumOf { it.amount } - bill.toPay
                noteRead(ReadOutcome(site, ReadKind.Bill, System.currentTimeMillis(), issue,
                    "rows: ${bill.lines.joinToString { it.label }}" + if (issue != null) "; lines minus total ${formatRupees(off)}" else ""))
                return BillRead(bill, empty = false)
            }
        }
        noteRead(ReadOutcome(site, ReadKind.Bill, System.currentTimeMillis(), ReadIssue("bill_unread", "showed a cart without a bill that could be read")))
        return null
    }

    /**
     * Has ChatGPT match only the items it hasn't matched on these exact pages before; a
     * changed amount or a fresh search counts as new. Returns matches for every item.
     */
    private suspend fun matchAll(searches: List<ItemSearch>, driver: PaneDriver): Matches {
        val keys = searches.map { matchKey(it) }
        val needed = searches.indices.filter { keys[it] !in matchCache }
        if (needed.isNotEmpty()) {
            work = ShoppingWork.Matching
            val sub = needed.map { searches[it] }
            val prompt = MatchPrompts.build(sub, driver::siteName)
            val m = if (prompt.candidates.isEmpty()) {
                Matches(emptyMap(), emptyMap())
            } else {
                val reply = chatGpt.ask(prompt.instructions, prompt.input)
                if (debugLog) Log.d(TAG, "match reply: $reply")
                MatchParser.parse(reply, prompt)
            }
            needed.forEachIndexed { j, i ->
                matchCache[keys[i]] = ItemMatch(
                    picks = m.picks[j].orEmpty().mapValues { it.value.offer },
                    similar = m.similar[j].orEmpty().mapValues { it.value.offer },
                    note = m.notes[j]
                )
            }
        }
        val cached = keys.map { matchCache.getValue(it) }
        return Matches(
            picks = cached.withIndex().associate { (i, c) -> i to c.picks.mapValues { (site, offer) -> Candidate("", i, site, offer) } },
            notes = cached.withIndex().mapNotNull { (i, c) -> c.note?.let { i to it } }.toMap(),
            similar = cached.withIndex().associate { (i, c) -> i to c.similar.mapValues { (site, offer) -> Candidate("", i, site, offer) } }
        )
    }

    private fun cacheKey(site: String, search: String) = "$site|${search.trim().lowercase()}"

    /** Same item wording and the very same pages: ChatGPT's earlier answer still holds. */
    private fun matchKey(s: ItemSearch): String =
        listOf(s.item.name, s.item.search, s.item.want.orEmpty()).joinToString("|") { it.trim().lowercase() } +
            "#" + s.pages.joinToString(",") { "${it.providerKey}@${it.readAtMillis}" }

    /** Searches one site, trying once more if it shows a login page instead of results. */
    private suspend fun searchSite(driver: PaneDriver, key: String, query: String): PageOffers? {
        val first = searchOnce(driver, key, query)
        val page = if (first?.needsLogin != true) first else {
            // Instamart, for one, shows its login wall for some searches and not for the next.
            delay(LOGIN_RETRY_DELAY_MS)
            searchOnce(driver, key, query) ?: first
        }
        noteSearch(key, query, page)
        val issue = page?.let(ReadChecks::search)
        if (page != null && issue != null) rescueSearch(driver, key, query, issue)?.let { return it }
        return page
    }

    /** When each site's page was last given to ChatGPT to read, by site key. */
    private val lastRescue = HashMap<String, Long>()

    /**
     * A search page the usual read couldn't make out ([issue]) is read with ChatGPT's help: it is
     * shown the results' text lines (no address or account lines) and says which lines are each
     * product; the app reads the products from those lines and checks them like any read. From
     * where those products sit, it learns how the site marks its cards now, and keeps that only
     * if a usual read through it finds the same products. Returns the products read, or null.
     * At most once per site every [PageRescue.EVERY_MS], unless [force]d.
     */
    private suspend fun rescueSearch(driver: PaneDriver, site: String, query: String, issue: ReadIssue, force: Boolean = false): PageOffers? {
        val now = System.currentTimeMillis()
        if (!force && (issue.code !in PageRescue.RESCUABLE || now - (lastRescue[site] ?: 0L) < PageRescue.EVERY_MS)) return null
        lastRescue[site] = now
        val name = driver.siteName(site)
        val view = driver.view(site)
        siteActivity[site] = SiteActivity("Reading with ChatGPT's help", SiteActivity.State.Working)
        val lines = reader.outline(view)?.takeIf { it.size >= MIN_OUTLINE_LINES } ?: return null
        val labels = try {
            PageRescue.parse(chatGpt.ask(PageRescue.INSTRUCTIONS.trimIndent(), PageRescue.input(name, query, lines)), lines.size)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "$site rescue: ${e.message}")
            return null
        }
        fun failed(why: String): PageOffers? {
            Log.w(TAG, "$site rescue: $why")
            noteRead(ReadOutcome(site, ReadKind.Search, now, issue, "query \"$query\" · ChatGPT couldn't help: $why"))
            return null
        }
        if (labels.length() == 0) return failed("no products named in ${lines.size} lines")
        val read = (reader.readLabelled(site, view, labels) as? PaneReadResult.Read)?.page?.let(::withoutOtherStore)
            ?: return failed("its products couldn't be read from the page")
        ReadChecks.search(read)?.let { return failed("what it named didn't hold together: ${it.code}") }
        if (read.offers.isEmpty()) return failed("none of what it named was a product")
        // How the site marks its cards now: kept only if a usual read through it finds the same products.
        val rule = read.learnedCard?.let { card ->
            val proof = (reader.read(site, view, card) as? PaneReadResult.Read)?.page
            if (proof != null && ReadChecks.search(proof) == null && proof.viaHint * 10 >= read.offers.size * 8) {
                hints.learn(site, card)
                hintsFile?.let { keepFile(it, hints.toJson()) }
                "learned $card"
            } else "found $card, but a usual read through it didn't hold up"
        } ?: "no lasting card markers to learn"
        Log.i(TAG, "$site rescue: ${read.offers.size} products; $rule")
        noteRead(ReadOutcome(site, ReadKind.Search, now, ReadIssue("rescued", "couldn't be read the usual way, and ChatGPT read it"),
            "query \"$query\" · ChatGPT read ${read.offers.size} products from ${lines.size} lines · $rule"))
        siteActivity[site] = SiteActivity("Read with ChatGPT's help", SiteActivity.State.Done)
        return read
    }

    /**
     * Debug builds: breaks [site]'s search page as a redesign might (a smaller second price on each
     * card) and forgets its learned cards, then reads it as usual and with ChatGPT's help, and says
     * how each went. Search the site first so its pane shows results.
     */
    private suspend fun rescueTest(driver: PaneDriver, site: String) {
        driver.showAllPanes()
        val view = driver.view(site) ?: run {
            add { ChatEntry.FromAssistant(it, "No pane for \"$site\".", isError = true) }
            return
        }
        work = ShoppingWork.Acting("Breaking ${driver.siteName(site)}'s page and reading it…")
        hints.forget(site)
        val broke = runPageScript(view, BREAK_PAGE_JS)
        val usual = (reader.read(site, view) as? PaneReadResult.Read)?.page
        val issue = usual?.let(ReadChecks::search)
        val report = StringBuilder("Broke the page: $broke.\nUsual read: ${usual?.offers?.size ?: "none"} products, ${issue?.code ?: "no issue"}.\n")
        val rescued = rescueSearch(driver, site, "rescue test", issue ?: ReadIssue("forced", "forced"), force = true)
        if (rescued == null) {
            report.append("ChatGPT's reading failed; see the sites card.")
        } else {
            report.append("ChatGPT's reading: ${rescued.offers.size} products, e.g.\n")
            rescued.offers.take(4).forEach { report.append("• ${shortName(it.name)} · ${formatRupees(it.price)} · ${it.quantityText ?: "?"}\n") }
            report.append("Card hint now: ${hints.cardFor(site) ?: "none"}.")
            val again = (reader.read(site, view, hints.cardFor(site)) as? PaneReadResult.Read)?.page
            report.append("\nA usual read now: ${again?.offers?.size ?: "none"} products, ${again?.viaHint ?: 0} through the hint.")
        }
        add { ChatEntry.FromAssistant(it, report.toString()) }
    }

    // How reading each site goes

    /** How reading each site has gone lately; the sites card shows trouble and offers a report. */
    val health = SiteHealth(healthFile)

    /** Notes how a search page read, unless it was a login or address wall: those aren't the reader's doing. */
    private fun noteSearch(site: String, query: String, page: PageOffers?) {
        if (page != null && (page.needsLogin || page.needsLocation)) return
        val issue = if (page == null) ReadIssue("not_loaded", "didn't load its search page") else ReadChecks.search(page)
        val hint = hints.cardFor(site)
        val detail = page?.let { SiteHealth.searchDetail(query, it) + (hint?.let { h -> "\n    hint: $h, ${page.viaHint} cards through it" } ?: "") }
        noteRead(ReadOutcome(site, ReadKind.Search, System.currentTimeMillis(), issue, detail ?: "query \"$query\""))
        if (issue != null) Log.w(TAG, "$site search '$query': ${issue.code}")
        // Learns the site's card markers from a read that held together, or drops a hint that misled.
        page?.let { hints.afterRead(site, it, issue) }?.let { change ->
            Log.i(TAG, "$site card hint: $change")
            hintsFile?.let { keepFile(it, hints.toJson()) }
        }
    }

    // What the app remembers about the shopper

    /** Lasting facts about the shopper, across chats: the agent adds to them, the Memory screen edits them. */
    val memory = ShopperMemory(runCatching { memoryFile?.takeIf { it.exists() }?.readText() }.getOrNull())

    private fun saveMemory() {
        memoryFile?.let { keepFile(it, memory.toJson()) }
    }

    /** The agent's tools for memory, while memory is on. */
    private fun memoryTools(): List<AgentTool> = if (!memory.enabled) emptyList() else listOf(
        AgentTool(
            "remember",
            "Remembers a lasting fact about the shopper for later chats. The shopper sees it in the chat with an Undo.",
            ShoppingAgent.rememberParams
        ) { args ->
            val (fact, was) = memory.remember(
                MemoryKind.of(args.optString("kind")), args.optString("fact"), args.optString("replaces").ifBlank { null }
            ) ?: return@AgentTool JSONObject().put("error", "Give the fact.").toString()
            saveMemory()
            add { ChatEntry.MemoryNote(it, fact, forgot = false, was = was) }
            "Remembered as ${fact.id}" + (was?.let { " in place of \"${it.text}\"" } ?: "") + "."
        },
        AgentTool("forget", "Forgets a remembered fact that no longer holds. The shopper sees it with an Undo.", ShoppingAgent.forgetParams) { args ->
            val fact = memory.forget(args.optString("id"))
                ?: return@AgentTool JSONObject().put("error", "Nothing remembered has the id ${args.optString("id")}.").toString()
            saveMemory()
            add { ChatEntry.MemoryNote(it, fact, forgot = true) }
            "Forgot \"${fact.text}\"."
        }
    )

    /** Takes back a memory change shown in the chat: puts back what was forgotten or replaced, or forgets what was added. */
    fun undoMemoryNote(entryId: Long) {
        val i = entries.indexOfFirst { it.id == entryId }
        val note = entries.getOrNull(i) as? ChatEntry.MemoryNote ?: return
        if (note.undone) return
        when {
            note.forgot -> memory.restore(note.fact)
            note.was != null -> memory.restore(note.was)
            else -> memory.forget(note.fact.id)
        }
        entries[i] = note.copy(undone = true)
        saveMemory()
    }

    fun setMemoryEnabled(on: Boolean) {
        memory.enabled = on
        saveMemory()
    }

    fun addMemory(kind: MemoryKind, text: String) {
        memory.remember(kind, text)
        saveMemory()
    }

    fun editMemory(id: String, kind: MemoryKind, text: String) {
        memory.edit(id, kind, text)
        saveMemory()
    }

    fun forgetMemory(id: String) {
        memory.forget(id)
        saveMemory()
    }

    fun forgetAllMemory() {
        memory.forgetAll()
        saveMemory()
    }

    /** What the app has learned about each site's pages, tried first when reading them. */
    private val hints = SiteHints(runCatching { hintsFile?.takeIf { it.exists() }?.readText() }.getOrNull())

    private fun noteRead(outcome: ReadOutcome) {
        health.note(outcome)
        val file = health.keepFile ?: return
        keepFile(file, health.toJson())
    }

    /** One write to the app's small files at a time: two at once leave a file garbled. */
    private val fileLock = Mutex()

    /** The newest text waiting to be written, by file: a write always takes the newest. */
    private val pendingFiles = HashMap<java.io.File, String>()

    /** Writes [text] to [file] off the main thread, as a new copy swapped in whole. */
    private fun keepFile(file: java.io.File, text: String) {
        synchronized(pendingFiles) { pendingFiles[file] = text }
        scope.launch(Dispatchers.IO) {
            fileLock.withLock {
                val text = synchronized(pendingFiles) { pendingFiles.remove(file) } ?: return@withLock
                runCatching {
                    val tmp = java.io.File(file.parentFile, file.name + ".tmp")
                    tmp.writeText(text)
                    if (!tmp.renameTo(file)) {
                        file.delete()
                        tmp.renameTo(file)
                    }
                }
            }
        }
    }

    /**
     * Searches one site in its pane and waits for the results to settle: the page must
     * finish loading, then two reads in a row must agree, since sites fill in results late.
     */
    private suspend fun searchOnce(driver: PaneDriver, key: String, query: String): PageOffers? {
        val url = driver.searchUrl(key, query) ?: return null
        // A page that stays blank (Zepto now and then draws nothing) is loaded once more, sooner
        // than waiting out every read and handing the agent an empty page to search again for.
        var reloadedBlank = false
        for (attempt in 0..OTHER_STORE_RELOADS) {
            val loadsBefore = driver.loads(key)
            driver.navigate(key, url)
            withTimeoutOrNull(PAGE_LOAD_TIMEOUT_MS) { snapshotFlow { driver.loads(key) }.first { it > loadsBefore } }
            var raw: PageOffers? = null
            var last: PageOffers? = null
            var blankReads = 0
            var reloadBlank = false
            for (read in 0 until MAX_READS) {
                delay(READ_INTERVAL_MS)
                val now = (reader.read(key, driver.view(key), hints.cardFor(key)) as? PaneReadResult.Read)?.page
                val previous = last
                last = now
                if (now != null && previous != null && settled(previous, now)) {
                    raw = now
                    break
                }
                blankReads = if (now != null && ReadChecks.search(now)?.code == "blank") blankReads + 1 else 0
                if (blankReads >= BLANK_READS && !reloadedBlank && attempt < OTHER_STORE_RELOADS) {
                    reloadBlank = true
                    break
                }
            }
            if (reloadBlank) {
                reloadedBlank = true
                Log.i(TAG, "$key '$query': blank page, loading again")
                continue
            }
            if (raw == null) {
                if (debugLog) Log.d(TAG, "$key '$query': unsettled, ${last?.offers?.size} offers")
                return last?.let(::withoutOtherStore)
            }
            // Listings from the site's other store (Flipkart Minutes) are left out.
            val page = withoutOtherStore(raw)
            if (debugLog) Log.d(TAG, "$key '$query': ${page.offers.size} offers (${raw.offers.size - page.offers.size} from its other store), login=${page.needsLogin}")
            val linked = page.offers.count { it.link != null }
            val anyLinked = raw.offers.any { it.link != null }
            // Now and then Flipkart answers desktop view with its phone page, which for many
            // searches lists only Flipkart Minutes products, and for fashion a brand's adverts
            // under one name: load the search again.
            val phonePage = driver.desktopView(key) && isPhonePage(raw)
            if ((phonePage || linked == 0 && anyLinked) && attempt < OTHER_STORE_RELOADS) {
                if (debugLog) Log.d(TAG, "$key '$query': ${if (phonePage) "phone page" else "only its other store"}, loading again")
                continue
            }
            // When the other store's listings were most of what showed, swipe for the site's own.
            return if (anyLinked && linked < FEW_OFFERS) more(driver, key, page) else page
        }
        return null
    }

    /**
     * Some sites (Flipkart) draw only the first two or three results and draw more only as a
     * finger scrolls the list; scrolling from a script doesn't do it. Swipe the pane a few times.
     * Only a page with a few results that link to product pages is swiped: Flipkart's adverts
     * have no links, and on sites whose cards have no links at all (Blinkit) it would only cost time.
     */
    private suspend fun more(driver: PaneDriver, key: String, page: PageOffers): PageOffers {
        if (page.needsLogin || page.needsLocation) return page
        val view = driver.view(key) ?: return page
        if (view.height == 0) return page
        // Flipkart can list a dozen Flipkart Minutes products before its own: swipe in rounds
        // until enough of the site's own show, or the list stops changing.
        var found = page
        var seen: List<String>? = null
        for (round in 0 until MAX_SWIPE_ROUNDS) {
            repeat(MORE_SWIPES) {
                swipeUp(view)
                delay(SWIPE_SETTLE_MS)
            }
            val raw = (reader.read(key, driver.view(key), hints.cardFor(key)) as? PaneReadResult.Read)?.page ?: break
            found = mergedPages(found, withoutOtherStore(raw))
            if (found.offers.count { it.link != null } >= FEW_OFFERS) break
            val names = raw.offers.map { it.name }
            if (names == seen) break
            seen = names
        }
        if (debugLog) Log.d(TAG, "$key after swiping: ${found.offers.size} offers")
        return found
    }

    /**
     * A finger dragged up the top half of the pane. Flipkart's list can fill only the top half
     * of the pane, under its search bar, and a swipe that starts below it scrolls nothing.
     */
    private suspend fun swipeUp(view: WebView) =
        touch(view, view.width / 2f, view.height * 0.45f, view.height * 0.12f, SWIPE_MOVES)

    /** A finger's tap on a point of the page. */
    private suspend fun tap(view: WebView, at: PageTap) {
        if (at.pageWidth <= 0f || at.pageHeight <= 0f) return
        val y = at.y * view.height / at.pageHeight
        touch(view, at.x * view.width / at.pageWidth, y, y, 0)
    }

    /** A finger put down at [from], moved to [to] in [moves] steps, and lifted. */
    private suspend fun touch(view: WebView, x: Float, from: Float, to: Float, moves: Int) {
        val down = SystemClock.uptimeMillis()
        val finger = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER })
        fun send(action: Int, y: Float) {
            val at = arrayOf(MotionEvent.PointerCoords().apply { this.x = x; this.y = y; pressure = 1f; size = 1f })
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 1, finger, at, 0, 0, 1f, 1f, 0, 0,
                InputDevice.SOURCE_TOUCHSCREEN, 0)
            view.dispatchTouchEvent(event)
            event.recycle()
        }
        send(MotionEvent.ACTION_DOWN, from)
        for (i in 1..moves) {
            delay(SWIPE_MOVE_MS)
            send(MotionEvent.ACTION_MOVE, from + (to - from) * i / moves)
        }
        if (moves == 0) delay(TAP_MS)
        send(MotionEvent.ACTION_UP, to)
    }

    private fun settled(a: PageOffers, b: PageOffers): Boolean =
        a.needsLogin && b.needsLogin || a.needsLocation && b.needsLocation ||
            a.offers.isNotEmpty() && a.offers.take(3).map { it.name } == b.offers.take(3).map { it.name } &&
            // A list that keeps growing at the bottom as it draws is ready once its top stays put
            // and there are plenty of results.
            (a.offers.size == b.offers.size || minOf(a.offers.size, b.offers.size) >= SETTLED_ENOUGH)

    private fun fail(e: Exception) {
        val message = when (e) {
            is SiwcApiException -> e.userMessage
            is ShoppingFormatException -> "ChatGPT's answer couldn't be read. Try again."
            // A minute of tries already failed: no raw "Software caused connection abort".
            is java.io.IOException -> "Lost the connection to ChatGPT. Check the phone's internet and send your message again."
            else -> e.message ?: "Something went wrong. Try again."
        }
        val usageLimit = e is SiwcApiException && e.code == SiwcApiException.USAGE_LIMIT_CODE
        add { ChatEntry.FromAssistant(it, message, isError = true, usageLimit = usageLimit) }
    }

    private fun add(make: (Long) -> ChatEntry) {
        entries += make(nextId++)
    }

    // Last in the class: every property it uses is set up by now.
    init {
        // The chat open last comes back if it's from the last day; older ones wait in Past chats.
        val store = chatStore
        val restored = store != null && runCatching {
            pastChats = store.list()
            val id = store.currentId()
            val recent = pastChats.firstOrNull { it.id == id && System.currentTimeMillis() - it.updatedMillis < REOPEN_MS }
            recent != null && store.load(recent.id)?.let { restoreChat(recent.id, it) } == true
        }.getOrDefault(false)
        if (!restored) startChat()
        if (store != null) {
            // Keeps the chat a moment after each change, so closing the app (or Android closing
            // it to free memory) loses nothing.
            scope.launch {
                snapshotFlow { SaveKey(entries.toList(), list, takenOff, cartContents.toMap(), changedCarts.toList(), work == ShoppingWork.Idle) }
                    .drop(1)
                    .collectLatest {
                        delay(SAVE_DELAY_MS)
                        saveNow()
                    }
            }
        }
    }

    /** What, when it changes, means the chat should be kept again. */
    private data class SaveKey(
        val entries: List<ChatEntry>,
        val list: List<WantedItem>,
        val takenOff: List<TakenOff>,
        val carts: Map<String, CartContents>,
        val changed: List<String>,
        val idle: Boolean
    )

    companion object {
        const val GREETING = "What do you want to buy? Tell me your list, like \"2 litres milk, a dozen eggs, 1 kg atta and Maggi\"."
        private const val TAG = "OCShop"
        /** Kept chats' file format. */
        private const val CHAT_VERSION = 1
        /** A kept chat's title in Past chats, from its first message, at most. */
        private const val TITLE_CHARS = 60
        /** How long after a change the chat is kept, so a burst of changes is one write. */
        private const val SAVE_DELAY_MS = 800L
        /** The chat open when the app closed comes back on its own if it changed this recently. */
        private const val REOPEN_MS = 24 * 60 * 60_000L
        /** A kept chat this old is opened with a note that prices and carts may have changed. */
        private const val OLD_CHAT_MS = 3 * 60 * 60_000L
        private const val OLD_CHAT_NOTE = "This chat is from "
        private const val UNANSWERED_NOTE = "The app was closed before I finished your last message. Send it again to carry on, and check any cart I was filling."
        /** The longest message offered as a quick reply to send again; longer ones get "Try again". */
        private const val RESEND_CHARS = 60
        /** A listing's id as the agent sees it: "L12". */
        private val LISTING_ID = Regex("""\bL\d+\b""")
        /** A kept chat's cart readings, and what the app put in carts, count for this long. */
        private const val CARTS_KEPT_MS = 12 * 60 * 60_000L
        /** Ends the shopper's words in a message to the agent, after the app's state. */
        private const val SHOPPER_SAYS = "\n\nShopper: "
        /** How long fill_carts waits for the shopper to choose the carts before taking it as no. */
        private const val FILL_WAIT_MS = 10 * 60_000L
        /** What the run says while the dialog before the carts change waits for the shopper. */
        private const val CART_QUESTION_WAIT = "Waiting for you to choose what changes in your carts…"
        /** An app message the agent hears of is cut to this. */
        private const val EVENT_CHARS = 400
        /** Photos one look_at shows at most, and one message's run in all: each costs plan usage. */
        private const val MAX_PHOTOS_PER_LOOK = 6
        private const val MAX_PHOTOS_PER_RUN = 12
        /** A quick-reply button's label at most. */
        private const val MAX_SUGGESTION_CHARS = 40
        private const val PAGE_LOAD_TIMEOUT_MS = 15_000L
        /** Time for a site turned on from the chat to get its pane. */
        private const val PANE_WAIT_MS = 5_000L
        private const val PANE_POLL_MS = 200L
        private const val READ_INTERVAL_MS = 1_500L
        /** Reads in a row of a blank page before it is loaded again (about 6 s after it loaded). */
        private const val BLANK_READS = 4
        private const val MAX_READS = 8
        /** Results enough for a search page whose top stays put to count as ready while more still draw. */
        private const val SETTLED_ENOUGH = 12
        /** The agent's product-page script, and how often it reads a page that is still drawing. */
        private const val DETAILS_SCRIPT = "product_details.js"
        /** How much of a shared product's page the assistant reads: its price, size and offers come first. */
        private const val SHARED_PAGE_CHARS = 600
        /** A share within this long of the shopper's last message adds to that chat's list. */
        private const val SHARE_JOINS_MS = 30 * 60_000L
        private const val DETAILS_READS = 6
        private const val MIN_DETAILS_TEXT = 300
        /** Earlier tool results kept in the agent's conversation are cut to this many characters. */
        private const val OLD_OUTPUT_CHARS = 600
        /** A debug-build chat message that checks tool calls through ChatGPT plan usage. */
        private const val TOOL_TEST = "/tooltest"
        private const val IMAGE_TEST = "/imagetest"
        private const val EVAL_TEST = "/evaltest"
        private const val READ_CARTS_TEST = "/readcarts"
        /** "/rescuetest zepto": see [rescueTest]. */
        private const val RESCUE_TEST = "/rescuetest"
        /** An outline this short has too little for ChatGPT to read products from. */
        private const val MIN_OUTLINE_LINES = 8
        /**
         * Debug: a redesign that shows a unit price, in smaller type, under each selling price.
         * The usual read then sees two prices a card and reads none; reload the page to undo.
         */
        private const val BREAK_PAGE_JS = """(function () {
  var n = 0;
  var all = document.body.getElementsByTagName("*"), prices = [];
  for (var i = 0; i < all.length; i++) {
    var e = all[i], t = (e.textContent || "").trim();
    if (e.firstElementChild || !/^₹\s?\d[\d,]*(\.\d+)?$/.test(t) || e.closest("del, s, strike")) continue;
    var struck = false;
    for (var a = e, d = 0; a && d < 3; a = a.parentElement, d++) {
      if (/line-through/.test(getComputedStyle(a).textDecorationLine || "")) struck = true;
    }
    // Savings ("₹4 OFF") and list prices stay as they are: only selling prices get a unit price.
    var next = e.nextElementSibling ? e.nextElementSibling.textContent : "";
    if (struck || /^\s*off/i.test(next) || /off/i.test(e.parentElement.textContent || "")) continue;
    if (e.getBoundingClientRect().width === 0) continue;
    prices.push(e);
  }
  prices.forEach(function (e) {
    var v = parseFloat(e.textContent.replace(/[^\d.]/g, ""));
    var size = parseFloat(getComputedStyle(e).fontSize) || 14;
    var box = document.createElement("div");
    var unit = document.createElement("span");
    unit.textContent = "₹" + (v / 10).toFixed(1);
    unit.style.fontSize = Math.round(size * 0.6) + "px";
    var per = document.createElement("span");
    per.textContent = "/100 g";
    per.style.fontSize = Math.round(size * 0.6) + "px";
    box.appendChild(unit);
    box.appendChild(per);
    e.parentElement.insertBefore(box, e.nextSibling);
    n++;
  });
  return "added a unit price under " + n + " prices";
})()"""
        /** Reads of a cart page's lines, looking for two that agree. */
        private const val CONTENT_READS = 8
        const val NOW_ONLY_PROBLEM = "Only Amazon Now delivers it here, into its own cart, so it wasn't added. Turn on the Amazon Now site to compare it there."
        /** Reads of a cart page's units after its bill, looking for two that agree. */
        private const val UNIT_READS = 4
        /** Fewer linked results than this on a page, and the pane is swiped for more. */
        private const val FEW_OFFERS = 6
        private const val MORE_SWIPES = 3
        /** Presses of a product page's Add to cart, while the page shows no add. */
        private const val PAGE_ADD_PRESSES = 2

        /** Searches side by side are named on the progress line up to this many sites, then counted. */
        private const val MAX_SITES_NAMED = 3
        /** Loads of a search again when it showed only the site's other store (Flipkart Minutes). */
        private const val OTHER_STORE_RELOADS = 2
        /** Rounds of [MORE_SWIPES] at most, while too few of a site's own results show. */
        private const val MAX_SWIPE_ROUNDS = 4
        private const val SWIPE_MOVES = 12
        private const val SWIPE_MOVE_MS = 16L
        private const val SWIPE_SETTLE_MS = 1_200L
        private const val TAP_MS = 80L
        /** Reads while a card isn't live yet; Flipkart's list can take 15 s after loading to settle. */
        private const val LIVE_WAIT_READS = 12
        /** Looks for a product's card to open it, about 8 s in all; a card is tapped once seen twice. */
        private const val OPEN_CARD_READS = 10
        private const val OPEN_CARD_INTERVAL_MS = 800L
        private const val LOGIN_RETRY_DELAY_MS = 2_500L
        /** Time for a site to update after a tap on ADD, + or -. */
        private const val STEP_DELAY_MS = 1_500L
        private const val DONE_STEP = "done"
        private const val LATE_COUNT_CHECKS = 3
        /** Presses of ADD on one card, when an earlier press left no sign at all. */
        private const val ADD_ATTEMPTS = 2
        /** Presses of − in a row that take nothing out before a site is given up on. */
        private const val MAX_STUCK_PRESSES = 3
        /** At most this many presses per site, so a page that never empties can't hold things up. */
        private const val MAX_EMPTY_PRESSES = 60
        private const val CART_SCRIPT = "cart_actions.js"
        private const val LOGIN_PROBLEM = "The site asked you to log in."
        /** An item the app put in a cart and took back out, as the shopper asked. */
        private const val TAKEN_OUT_PROBLEM = "Taken out, as you asked."
        private const val LOCATION_PROBLEM = "The site asked for a delivery address."
        private const val BILL_SCRIPT = "bill_reader.js"
        /** Prices on quick-commerce sites change often; older results are searched again. */
        private const val CACHE_MS = 20 * 60 * 1000L
        /** A login or address wall may be gone by then, e.g. Instamart's, which comes and goes. */
        private const val WALL_CACHE_MS = 10 * 60 * 1000L
    }
}
