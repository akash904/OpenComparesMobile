package com.opencompares.android

import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What a shopping app's Share button sent: the text (name and link) and the title some apps send apart. */
data class SharedText(val text: String?, val subject: String?)

/**
 * Shares that came in and wait for the chat: the activity puts each one here, the screen takes
 * it once the app is ready and the assistant isn't busy.
 */
object ShareInbox {
    private val waiting = MutableStateFlow<SharedText?>(null)
    val pending: StateFlow<SharedText?> = waiting

    /** Keeps a text shared with [intent], if it is one. A newer share replaces one not yet taken. */
    fun offer(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND || intent.type?.startsWith("text/") != true) return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
        if (text.isNullOrBlank() && subject.isNullOrBlank()) return
        waiting.value = SharedText(text, subject)
    }

    fun take(): SharedText? = waiting.value.also { waiting.value = null }
}
