package com.opencompares.android.shopping

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * A photo the shopper sends to search from (taken with the camera, picked from the gallery, or
 * shared from another app), made small enough to send to ChatGPT yet sharp enough to read a
 * pack's label or a handwritten list. The photo stays on the phone apart from that request.
 */
object ShopperPhoto {
    /** The longest side sent: enough for small print on a pack. */
    const val MAX_SIDE = 1600

    private const val QUALITY = 85

    /** The photo at [uri] as JPEG bytes, turned upright and at most [MAX_SIDE] on its longer side; null if it can't be read. */
    fun read(context: Context, uri: Uri): ByteArray? = runCatching {
        val bitmap = decode(context, uri) ?: return null
        val scaled = scaleDown(bitmap)
        ByteArrayOutputStream().use { out ->
            scaled.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)
            if (scaled !== bitmap) scaled.recycle()
            bitmap.recycle()
            out.toByteArray()
        }
    }.getOrNull()

    private fun decode(context: Context, uri: Uri): Bitmap? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // Reads the camera's rotation, so a photo taken sideways comes out upright.
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val side = max(info.size.width, info.size.height)
                if (side > MAX_SIDE) {
                    val scale = MAX_SIDE.toFloat() / side
                    decoder.setTargetSize((info.size.width * scale).roundToInt().coerceAtLeast(1), (info.size.height * scale).roundToInt().coerceAtLeast(1))
                }
            }
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            }
        }

    private fun scaleDown(bitmap: Bitmap): Bitmap {
        val side = max(bitmap.width, bitmap.height)
        if (side <= MAX_SIDE) return bitmap
        val scale = MAX_SIDE.toFloat() / side
        return Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).roundToInt().coerceAtLeast(1), (bitmap.height * scale).roundToInt().coerceAtLeast(1), true)
    }

    /**
     * A new, empty file for the camera to save a photo to, in the app's cache. Photos taken
     * before it are deleted: each was only for the one search.
     */
    fun newCameraFile(context: Context): File {
        val dir = File(context.cacheDir, CAMERA_DIR).apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        return File(dir, "photo-${System.currentTimeMillis()}.jpg")
    }

    /** The cache folder the camera's photos go in; file_paths.xml shares it with the camera app. */
    const val CAMERA_DIR = "camera"

    /**
     * What a look at the shopper's photo found: the products or list items it shows, one per
     * line, or nothing and a few words on what it shows instead.
     */
    data class Seen(val items: List<String>, val otherwise: String?)

    /** Instructions for the look at the shopper's photo. */
    const val LOOK_INSTRUCTIONS =
        "You look at a photo a shopper in India took or saved, to find what to buy on grocery and shopping sites. Answer plainly, in English."

    /** The question asked about the shopper's photo; [parse] reads the answer. */
    fun question(note: String?): String = buildString {
        append("What can be bought from this photo? ")
        append("If it shows products or packs, give each product on its own line as brand, name, variant and pack size, as far as you can read them on the pack (don't guess a size you can't read). ")
        append("If it is a shopping list (handwritten or printed), a recipe's ingredients or a bill, give each item on its own line as written, with its quantity. ")
        append("If it shows a thing without a readable brand (a fruit, a shoe, a lamp), describe it on one line the way a shopper would search for it. ")
        append("Lines only, no numbering, no other words. ")
        append("If nothing in it can be bought, answer NONE: then a few words on what the photo shows.")
        if (!note.isNullOrBlank()) append("\nThe shopper's note with the photo: \"").append(note.trim().take(300)).append("\"")
    }

    /** Reads the answer to [question]. */
    fun parse(answer: String): Seen {
        val text = answer.trim()
        if (text.startsWith("NONE", ignoreCase = true)) {
            return Seen(emptyList(), text.drop(4).trimStart(':', '.', '-', ' ', '\n').trim().ifEmpty { null })
        }
        val items = text.lines()
            .map { it.trim().removePrefix("-").removePrefix("•").removePrefix("*").trim().replace(Regex("""^\d+[.)]\s*"""), "").trim() }
            .filter { it.isNotEmpty() && it.any(Char::isLetter) }
            .distinct()
            .take(MAX_ITEMS)
        return if (items.isEmpty()) Seen(emptyList(), null) else Seen(items, null)
    }

    /** The most lines taken from one photo: a long list is still one shop. */
    const val MAX_ITEMS = 30
}
