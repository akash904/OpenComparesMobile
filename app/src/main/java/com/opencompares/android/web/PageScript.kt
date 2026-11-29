package com.opencompares.android.web

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.content.pm.ApplicationInfo
import android.webkit.WebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONTokener
import kotlin.coroutines.resume

/** Loads the bundled page scripts once. */
class PageScripts(context: Context) {
    private val appContext = context.applicationContext
    private val cache = HashMap<String, String>()

    @Synchronized
    fun load(name: String): String = cache.getOrPut(name) {
        appContext.assets.open(name).bufferedReader(Charsets.UTF_8).use { it.readText() }
    }
}

/**
 * Runs [js] in [view]'s page and returns the string the script returned, or null if the page
 * didn't answer in time or returned something else. Scripts here return JSON strings.
 */
suspend fun runPageScript(view: WebView, js: String, timeoutMs: Long = 8_000L): String? {
    val started = SystemClock.elapsedRealtime()
    val raw = withTimeoutOrNull(timeoutMs) {
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine<String> { cont ->
                view.evaluateJavascript(js) { result -> if (cont.isActive) cont.resume(result ?: "null") }
            }
        }
    }
    // A page that is slow to answer stalls every step of a run without a word: say so in debug builds.
    val took = SystemClock.elapsedRealtime() - started
    val debuggable = view.context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    if (debuggable && (raw == null || took > SLOW_SCRIPT_MS)) {
        val where = withContext(Dispatchers.Main) { Uri.parse(view.url ?: "").host }
        Log.d("OCScript", if (raw == null) "no answer in ${took} ms from $where" else "answered in ${took} ms from $where")
    }
    if (raw == null) return null
    // evaluateJavascript hands back the result JSON-encoded.
    return decoded(raw)
}

/** A page script answering slower than this is worth a line in a debug build's log. */
private const val SLOW_SCRIPT_MS = 2_000L

private fun decoded(raw: String): String? {
    return runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull()
}
