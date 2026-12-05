package com.opencompares.android.shopping

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** What kind of thing a remembered fact is about. */
enum class MemoryKind(val label: String, val code: String) {
    Household("Household", "household"),
    Prefers("Likes", "prefers"),
    Avoids("Avoids", "avoids"),
    AtHome("Has at home", "at_home"),
    Sites("Sites", "sites"),
    /** How they pay ("Amazon Pay Balance", "HDFC card"), which decides whose cashback they get. */
    Pays("Pays with", "pays"),
    Other("Other", "other");

    companion object {
        fun of(code: String?): MemoryKind = entries.firstOrNull { it.code == code?.trim()?.lowercase(Locale.ROOT) } ?: Other
    }
}

/** One lasting fact about the shopper, as they said it: "4 people at home", "always Amul butter". */
data class MemoryFact(val id: String, val kind: MemoryKind, val text: String, val createdAt: Long, val updatedAt: Long = createdAt)

/**
 * What the app remembers about the shopper across chats, kept on the phone only. The shopping
 * agent adds to it when the shopper says something that will matter next time, and gets it with
 * every message; the shopper sees each change in the chat, and can view, edit and delete it all
 * on the Memory screen, or turn it off.
 */
class ShopperMemory(json: String? = null) {
    /** Off: nothing is remembered, and nothing remembered is sent to ChatGPT. */
    var enabled by mutableStateOf(true)

    val facts = mutableStateListOf<MemoryFact>()

    private var nextNumber = 1

    init {
        runCatching {
            val o = JSONObject(json ?: return@runCatching)
            enabled = o.optBoolean("enabled", true)
            nextNumber = o.optInt("next", 1)
            val a = o.optJSONArray("facts") ?: JSONArray()
            for (i in 0 until a.length()) {
                val f = a.optJSONObject(i) ?: continue
                val text = f.optString("text").trim()
                if (text.isEmpty()) continue
                facts += MemoryFact(f.getString("id"), MemoryKind.of(f.optString("kind")), text, f.optLong("created"), f.optLong("updated"))
            }
            nextNumber = maxOf(nextNumber, (facts.mapNotNull { it.id.removePrefix("M").toIntOrNull() }.maxOrNull() ?: 0) + 1)
        }
    }

    fun byId(id: String): MemoryFact? = facts.firstOrNull { it.id.equals(id.trim(), ignoreCase = true) }

    /**
     * Remembers [text] as a fact of [kind], in place of [replaces] when that is a fact's id. The
     * same fact again isn't kept twice. Returns the fact kept, and the one it replaced, if any.
     */
    fun remember(kind: MemoryKind, text: String, replaces: String? = null, now: Long = System.currentTimeMillis()): Pair<MemoryFact, MemoryFact?>? {
        val clean = text.trim().replace(Regex("\\s+"), " ").take(MAX_CHARS).ifEmpty { return null }
        val old = replaces?.let(::byId)
        if (old != null) {
            val updated = old.copy(kind = kind, text = clean, updatedAt = now)
            facts[facts.indexOf(old)] = updated
            return updated to old
        }
        facts.firstOrNull { it.text.equals(clean, ignoreCase = true) }?.let { same ->
            val updated = same.copy(kind = kind, updatedAt = now)
            facts[facts.indexOf(same)] = updated
            return updated to null
        }
        val fact = MemoryFact("M${nextNumber++}", kind, clean, now)
        facts += fact
        // Only the newest are kept: a memory that keeps growing would crowd every message.
        while (facts.size > MAX_FACTS) facts.removeAt(facts.indices.minByOrNull { facts[it].updatedAt } ?: 0)
        return fact to null
    }

    /** Puts back a fact as it was (Undo of a forget or an edit). */
    fun restore(fact: MemoryFact) {
        val i = facts.indexOfFirst { it.id == fact.id }
        if (i >= 0) facts[i] = fact else facts += fact
    }

    fun forget(id: String): MemoryFact? = byId(id)?.also { facts.remove(it) }

    fun edit(id: String, kind: MemoryKind, text: String, now: Long = System.currentTimeMillis()) {
        val i = facts.indexOfFirst { it.id == id }
        val clean = text.trim().replace(Regex("\\s+"), " ").take(MAX_CHARS)
        if (i < 0) return
        if (clean.isEmpty()) facts.removeAt(i) else facts[i] = facts[i].copy(kind = kind, text = clean, updatedAt = now)
    }

    fun forgetAll() {
        facts.clear()
    }

    /** What the agent is told it remembers; null when memory is off. */
    fun forAgent(): JSONArray? = if (!enabled) null else JSONArray().apply {
        facts.forEach { put(JSONObject().put("id", it.id).put("kind", it.kind.code).put("fact", it.text)) }
    }

    fun toJson(): String = JSONObject()
        .put("enabled", enabled)
        .put("next", nextNumber)
        .put("facts", JSONArray().apply {
            facts.forEach {
                put(JSONObject().put("id", it.id).put("kind", it.kind.code).put("text", it.text).put("created", it.createdAt).put("updated", it.updatedAt))
            }
        }).toString()

    companion object {
        const val MAX_FACTS = 40
        const val MAX_CHARS = 160
    }
}
