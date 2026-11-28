package com.opencompares.android.web

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.webkit.WebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Crops a product photo out of what a site's pane already shows: the page finds the photo and
 * scrolls it into view, then the pane's own picture is drawn and cut to that rectangle. The
 * photo is never fetched again from the site, and nothing else on the page (the shopper's
 * address, name or cart) is in the crop. Crops stay in memory.
 */
object PaneCapture {

    /** A crop's longest side at most: enough to see a grip sole or a pack's label. */
    const val MAX_SIDE = 512

    private const val JPEG_QUALITY = 80

    /** Time for the pane to draw the page after it scrolled to the photo. */
    private const val SETTLE_MS = 400L

    /** Where the page shows a photo, in CSS pixels of a viewport [vw] wide; [complete] once it has loaded. */
    data class Spot(val x: Double, val y: Double, val w: Double, val h: Double, val vw: Double, val complete: Boolean = true)

    /** Finds the photo at [src] on [view]'s page and brings it into view; null if it isn't there. */
    suspend fun locate(view: WebView, scripts: PageScripts, src: String): Spot? {
        val js = scripts.load(SCRIPT).replace("__OC_ARGS__", JSONObject().put("src", src).toString())
        val raw = runPageScript(view, js) ?: return null
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        if (!json.optBoolean("found")) return null
        return Spot(
            json.optDouble("x"), json.optDouble("y"), json.optDouble("w"), json.optDouble("h"), json.optDouble("vw"),
            json.optBoolean("complete", true)
        )
    }

    /**
     * The photo at [src] on [view]'s page as a JPEG of at most [MAX_SIDE] pixels; null if it isn't
     * there. A photo that loads only once scrolled into view gets a moment to arrive.
     */
    suspend fun photo(view: WebView, scripts: PageScripts, src: String): ByteArray? {
        var spot = locate(view, scripts, src) ?: return null
        repeat(LOAD_WAITS) {
            if (spot.complete) return@repeat
            delay(LOAD_WAIT_MS)
            spot = locate(view, scripts, src) ?: return null
        }
        delay(SETTLE_MS)
        return crop(view, spot)
    }

    private const val LOAD_WAITS = 4
    private const val LOAD_WAIT_MS = 700L

    /** Draws [view] and cuts out [spot]. */
    suspend fun crop(view: WebView, spot: Spot): ByteArray? = withContext(Dispatchers.Main) {
        if (view.width <= 0 || view.height <= 0 || spot.vw.isNaN() || spot.vw <= 0) return@withContext null
        // View pixels per CSS pixel, whatever the pane's zoom.
        val scale = view.width / spot.vw
        val left = (spot.x * scale).roundToInt().coerceIn(0, view.width)
        val top = (spot.y * scale).roundToInt().coerceIn(0, view.height)
        val right = ((spot.x + spot.w) * scale).roundToInt().coerceIn(0, view.width)
        val bottom = ((spot.y + spot.h) * scale).roundToInt().coerceIn(0, view.height)
        val width = right - left
        val height = bottom - top
        if (width < MIN_SIDE || height < MIN_SIDE) return@withContext null

        val full = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(full)
            canvas.drawColor(Color.WHITE)
            // A WebView draws its page at its scroll position; move that spot to the corner.
            canvas.translate(-(left + view.scrollX).toFloat(), -(top + view.scrollY).toFloat())
            view.draw(canvas)
            val shrink = MAX_SIDE.toFloat() / max(width, height)
            val out = if (shrink < 1f) {
                Bitmap.createScaledBitmap(full, (width * shrink).roundToInt().coerceAtLeast(1), (height * shrink).roundToInt().coerceAtLeast(1), true)
            } else full
            try {
                ByteArrayOutputStream().use { bytes ->
                    out.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, bytes)
                    bytes.toByteArray()
                }
            } finally {
                if (out !== full) out.recycle()
            }
        } finally {
            full.recycle()
        }
    }

    private const val SCRIPT = "locate_image.js"
    private const val MIN_SIDE = 24
}
