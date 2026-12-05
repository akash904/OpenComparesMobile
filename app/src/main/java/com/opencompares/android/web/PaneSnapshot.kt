package com.opencompares.android.web

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.webkit.WebView
import kotlin.math.roundToInt

/**
 * A small picture of what a site's pane shows now, for the chat's board of sites while a run
 * works in them. Drawn from the pane itself, as photos are (a few milliseconds a picture); it
 * stays in memory and on screen.
 */
object PaneSnapshot {

    /**
     * [view]'s page as it shows now, [width] pixels wide and as tall as the pane in proportion;
     * null when the pane isn't laid out. Must run on the main thread.
     */
    fun take(view: WebView, width: Int): Bitmap? {
        if (view.width <= 0 || view.height <= 0 || width <= 0) return null
        val scale = width.toFloat() / view.width
        val height = (view.height * scale).roundToInt().coerceAtLeast(1)
        // Half the memory of full colour, and plenty for a thumbnail.
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        canvas.scale(scale, scale)
        // A WebView draws its page at its scroll position; bring that to the corner.
        canvas.translate(-view.scrollX.toFloat(), -view.scrollY.toFloat())
        return runCatching { view.draw(canvas); bitmap }.getOrElse {
            bitmap.recycle()
            null
        }
    }
}
