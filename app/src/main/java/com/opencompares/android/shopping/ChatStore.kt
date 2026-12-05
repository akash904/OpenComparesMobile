package com.opencompares.android.shopping

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A kept chat, as the Past chats list shows it. */
data class ChatSummary(
    val id: String,
    /** The shopper's first message, cut short. */
    val title: String,
    /** The list's item names when it was last kept. */
    val items: List<String>,
    val updatedMillis: Long
)

/**
 * Chats kept on the phone, in the app's own files: one file a chat, and an index of them for
 * Past chats. Nothing leaves the phone. Only the newest [MAX_CHATS] are kept.
 *
 * Its calls read and write files, so they belong off the main thread.
 */
class ChatStore(private val dir: File) {
    private val indexFile = File(dir, "index.json")

    /** Every kept chat, newest first. */
    @Synchronized
    fun list(): List<ChatSummary> = readIndex().second

    /** The chat that was open last, if it is still kept. */
    @Synchronized
    fun currentId(): String? = readIndex().first

    @Synchronized
    fun load(id: String): JSONObject? = runCatching { JSONObject(fileOf(id).readText()) }.getOrNull()

    /** Keeps [chat] (its JSON) as [summary]'s chat and makes it the current one; returns every kept chat. */
    @Synchronized
    fun save(summary: ChatSummary, chat: String): List<ChatSummary> {
        dir.mkdirs()
        writeSafely(fileOf(summary.id), chat)
        val chats = (listOf(summary) + readIndex().second.filter { it.id != summary.id }).sortedByDescending { it.updatedMillis }
        val kept = chats.take(MAX_CHATS)
        chats.drop(MAX_CHATS).forEach { fileOf(it.id).delete() }
        writeIndex(summary.id, kept)
        return kept
    }

    /** Makes [id] the chat to open next time, or none (a new chat) for null. */
    @Synchronized
    fun setCurrent(id: String?) {
        writeIndex(id, readIndex().second)
    }

    /** Deletes a kept chat; returns every chat still kept. */
    @Synchronized
    fun delete(id: String): List<ChatSummary> {
        fileOf(id).delete()
        val (current, chats) = readIndex()
        val kept = chats.filter { it.id != id }
        writeIndex(current.takeIf { it != id }, kept)
        return kept
    }

    private fun fileOf(id: String) = File(dir, "${id.filter { it.isLetterOrDigit() || it == '-' }}.json")

    private fun readIndex(): Pair<String?, List<ChatSummary>> = runCatching {
        val o = JSONObject(indexFile.readText())
        val chats = ChatJson.list(o.optJSONArray("chats")) { c ->
            ChatSummary(c.getString("id"), c.optString("title"), ChatJson.strings(c.optJSONArray("items")), c.optLong("updated"))
        }
        (if (o.isNull("current")) null else o.optString("current")) to chats
    }.getOrDefault(null to emptyList())

    private fun writeIndex(current: String?, chats: List<ChatSummary>) {
        dir.mkdirs()
        val o = JSONObject().putOpt("current", current).put("chats", ChatJson.arr(chats) { c ->
            JSONObject().put("id", c.id).put("title", c.title).put("items", JSONArray(c.items)).put("updated", c.updatedMillis)
        })
        writeSafely(indexFile, o.toString())
    }

    /** Writes a new copy and swaps it in, so a write cut short leaves the old file whole. */
    private fun writeSafely(file: File, text: String) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    companion object {
        const val MAX_CHATS = 50
    }
}
