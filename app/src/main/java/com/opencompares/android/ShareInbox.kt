package com.opencompares.android

import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * What another app's Share button sent: the text (name and link) and the title some apps send
 * apart, or a photo (a screenshot, a gallery photo) with any text that came with it.
 */
data class SharedText(val text: String?, val subject: String?, val image: Uri? = null)

/**
 * Shares that came in and wait for the chat: the activity puts each one here, the screen takes
 * it once the app is ready and the assistant isn't busy.
 */
object ShareInbox {
    private val waiting = MutableStateFlow<SharedText?>(null)
    val pending: StateFlow<SharedText?> = waiting

    /** Keeps a text or photo shared with [intent], if it is one. A newer share replaces one not yet taken. */
    fun offer(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val type = intent.type ?: return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
        when {
            type.startsWith("image/") -> {
                val image = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) ?: return
                waiting.value = SharedText(text, subject, image)
            }
            type.startsWith("text/") -> {
                if (text.isNullOrBlank() && subject.isNullOrBlank()) return
                waiting.value = SharedText(text, subject)
            }
        }
    }

    fun take(): SharedText? = waiting.value.also { waiting.value = null }
}
