package com.opencompares.android.shopping

import com.opencompares.android.prices.PageOffers
import org.json.JSONObject

/**
 * What the app has learned about each site's pages from reads that passed their checks: for now,
 * a selector for its product cards (Zepto's `a[data-testid="product-card"]`). The reader tries it
 * first and falls back to its usual way for each price, so a hint can only add cards: it holds
 * a card together where a redesign (a second, smaller price on each card) breaks the usual way.
 *
 * A hint is kept only while it keeps working: a read through it that fails its checks drops
 * it at once, and so do [MAX_MISSES] good reads in a row that hardly used it.
 */
class SiteHints(json: String? = null) {
    private data class Hint(val card: String, val learnedAt: Long, val misses: Int = 0)

    private val bySite = HashMap<String, Hint>()

    init {
        runCatching {
            val o = JSONObject(json ?: return@runCatching)
            for (site in o.keys()) {
                val h = o.getJSONObject(site)
                bySite[site] = Hint(h.getString("card"), h.optLong("learnedAt"), h.optInt("misses"))
            }
        }
    }

    fun cardFor(site: String): String? = bySite[site]?.card

    /** Keeps [card] for [site], as learned from ChatGPT's reading of a page and proven by a usual read. */
    fun learn(site: String, card: String, now: Long = System.currentTimeMillis()) {
        bySite[site] = Hint(card, now)
    }

    fun forget(site: String) {
        bySite.remove(site)
    }

    /**
     * Learns from a search page of [site] that was read, [issue] being what its checks found.
     * Returns what changed, in words for the log, or null if nothing did.
     */
    fun afterRead(site: String, page: PageOffers, issue: ReadIssue?, now: Long = System.currentTimeMillis()): String? {
        val hint = bySite[site]
        if (page.needsLogin || page.needsLocation) return null
        if (issue != null) {
            // A read through the hint that doesn't hold together: never use it again.
            if (hint != null && page.viaHint > 0) {
                bySite.remove(site)
                return "dropped ${hint.card}: ${issue.code}"
            }
            return null
        }
        if (page.offers.size < MIN_CARDS) return null
        val learned = page.learnedCard
        if (hint == null) {
            if (learned == null) return null
            bySite[site] = Hint(learned, now)
            return "learned $learned"
        }
        if (page.viaHint * 2 >= page.offers.size) {
            if (hint.misses != 0) bySite[site] = hint.copy(misses = 0)
            return null
        }
        // Good reads that hardly used the hint: the site's cards are marked another way now.
        if (learned != null && learned != hint.card) {
            bySite[site] = Hint(learned, now)
            return "relearned $learned (was ${hint.card})"
        }
        val misses = hint.misses + 1
        if (misses >= MAX_MISSES) {
            bySite.remove(site)
            return "dropped ${hint.card}: unused $misses times"
        }
        bySite[site] = hint.copy(misses = misses)
        return null
    }

    fun toJson(): String = JSONObject().apply {
        bySite.forEach { (site, h) -> put(site, JSONObject().put("card", h.card).put("learnedAt", h.learnedAt).put("misses", h.misses)) }
    }.toString()

    companion object {
        /** A page with fewer products says too little to learn from or judge a hint by. */
        const val MIN_CARDS = 4
        const val MAX_MISSES = 3
    }
}
