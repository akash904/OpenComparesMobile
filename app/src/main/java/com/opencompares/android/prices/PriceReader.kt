package com.opencompares.android.prices

import android.content.Context
import android.content.pm.ApplicationInfo
import android.util.Log
import android.webkit.WebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume

/** The outcome of reading one pane. */
sealed interface PaneReadResult {
    val providerKey: String

    data class Read(val page: PageOffers) : PaneReadResult {
        override val providerKey: String get() = page.providerKey
    }

    /** The pane has no live page (not loaded yet, or crashed). */
    data class NotLoaded(override val providerKey: String) : PaneReadResult

    data class Failed(override val providerKey: String, val reason: String) : PaneReadResult
}

/**
 * Reads product cards from marketplace panes by running the bundled extractor script
 * inside each page. Everything stays on the device; no network calls are made.
 */
class PriceReader(context: Context) {

    private val appContext = context.applicationContext
    private val script: String by lazy {
        appContext.assets.open(SCRIPT_ASSET).bufferedReader(Charsets.UTF_8).use { it.readText() }
    }
    private val logResults = appContext.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0

    /** Reads all the given panes in parallel. [views] maps provider keys to their WebViews. */
    suspend fun readAll(views: Map<String, WebView?>): List<PaneReadResult> = coroutineScope {
        val js = withContext(Dispatchers.IO) { script }
        views.map { (key, view) -> async { readOne(key, view, js) } }.awaitAll()
    }

    /**
     * Reads one pane. [cardHint] is a selector for the site's product cards learned from earlier
     * reads: tried first for each price, the usual way otherwise.
     */
    suspend fun read(key: String, view: WebView?, cardHint: String? = null): PaneReadResult {
        val js = withContext(Dispatchers.IO) { script }
        return readOne(key, view, if (cardHint == null) js else js.replace(HINT_SLOT, JSONObject().put("card", cardHint).toString()))
    }

    /**
     * The page's results as numbered text lines, for ChatGPT to say which are which when the
     * usual read fails: only the part holding most of its prices, with no address or account
     * lines. Null if the page couldn't be read.
     */
    suspend fun outline(view: WebView?): List<String>? {
        view ?: return null
        val js = withContext(Dispatchers.IO) { script }.replace(MODE_SLOT, "\"outline\"")
        val raw = withTimeoutOrNull(READ_TIMEOUT_MS) { evaluate(view, js) } ?: return null
        return runCatching {
            val lines = JSONObject(JSONTokener(raw).nextValue() as String).getJSONArray("lines")
            (0 until lines.length()).map { lines.getString(it) }
        }.getOrNull()
    }

    /**
     * Reads the page's products from ChatGPT's [labels] for its [outline] lines: each product's
     * name, price, list price and size line numbers. Run straight after [outline].
     */
    suspend fun readLabelled(key: String, view: WebView?, labels: org.json.JSONArray): PaneReadResult {
        val js = withContext(Dispatchers.IO) { script }.replace(MODE_SLOT, JSONObject().put("labels", labels).toString())
        return readOne(key, view, js)
    }

    private suspend fun readOne(key: String, view: WebView?, js: String): PaneReadResult {
        if (view == null) return PaneReadResult.NotLoaded(key)
        val raw = withTimeoutOrNull(READ_TIMEOUT_MS) { evaluate(view, js) }
            ?: return PaneReadResult.Failed(key, "The page took too long to respond.")
        return try {
            // evaluateJavascript returns the script's string result JSON-encoded.
            val decoded = JSONTokener(raw).nextValue() as? String
                ?: return PaneReadResult.Failed(key, "The page didn't return any data.")
            val page = OfferParser.parse(key, JSONObject(decoded))
            if (logResults) logSummary(page)
            PaneReadResult.Read(page)
        } catch (e: Exception) {
            PaneReadResult.Failed(key, "Couldn't read this page.")
        }
    }

    private suspend fun evaluate(view: WebView, js: String): String =
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                view.evaluateJavascript(js) { result -> if (cont.isActive) cont.resume(result ?: "null") }
            }
        }

    /** Debug builds only: a short summary for checking extraction quality with adb logcat. */
    private fun logSummary(page: PageOffers) {
        Log.d(TAG, "${page.providerKey}: ${page.offers.size} offers from ${page.scannedPrices} prices")
        page.offers.take(5).forEach { o ->
            Log.d(TAG, "  ${o.name.take(60)} | ${formatRupees(o.price)} | mrp=${o.mrp} | qty=${o.quantity} | unit=${o.unitPrice} | stock=${o.inStock} add=${o.canAdd}")
        }
    }

    private companion object {
        const val SCRIPT_ASSET = "price_extractor.js"
        /** Where the script takes a card hint; left as it is, the hint is null. */
        const val HINT_SLOT = "/*OC_HINT*/null"
        /** Where the script takes what to do: left as it is, the usual read. */
        const val MODE_SLOT = "/*OC_MODE*/null"
        const val READ_TIMEOUT_MS = 8_000L
        const val TAG = "OCPrices"
    }
}
