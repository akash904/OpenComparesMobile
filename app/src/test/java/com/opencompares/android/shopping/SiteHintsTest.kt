package com.opencompares.android.shopping

import com.opencompares.android.prices.Offer
import com.opencompares.android.prices.PageOffers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SiteHintsTest {

    private val card = "a[data-testid=\"product-card\"]"

    private fun page(products: Int, learned: String? = null, viaHint: Int = 0, login: Boolean = false) = PageOffers(
        "zepto", "https://www.zepto.com/search?query=milk", "Zepto",
        (1..products).map { Offer("Milk number $it", 30.0 + it, null, null, null, null, null, true, true, null) },
        products, login, 0L, learnedCard = learned, viaHint = viaHint
    )

    private val broken = ReadIssue("prices_no_products", "showed prices")

    @Test
    fun aGoodReadTeachesTheSitesCardAndItIsKept() {
        val hints = SiteHints()
        assertEquals("learned $card", hints.afterRead("zepto", page(20, learned = card), null))
        assertEquals(card, hints.cardFor("zepto"))
        // Reads through it keep it, and say nothing.
        assertNull(hints.afterRead("zepto", page(20, learned = card, viaHint = 20), null))
        assertEquals(card, SiteHints(hints.toJson()).cardFor("zepto"))
    }

    @Test
    fun nothingIsLearnedFromAPageThatFailedItsChecksOrSaysTooLittle() {
        val hints = SiteHints()
        assertNull(hints.afterRead("zepto", page(0, learned = card), broken))
        assertNull(hints.afterRead("zepto", page(2, learned = card), null))
        assertNull(hints.afterRead("zepto", page(0, learned = card, login = true), null))
        assertNull(hints.cardFor("zepto"))
    }

    @Test
    fun aHintThatMisledIsDroppedAtOnce() {
        val hints = SiteHints()
        hints.afterRead("zepto", page(20, learned = card), null)
        hints.afterRead("zepto", page(0, viaHint = 3), broken)
        assertNull(hints.cardFor("zepto"))
    }

    @Test
    fun aFailedReadThatDidntUseTheHintKeepsIt() {
        val hints = SiteHints()
        hints.afterRead("zepto", page(20, learned = card), null)
        hints.afterRead("zepto", page(0, viaHint = 0), broken)
        assertEquals(card, hints.cardFor("zepto"))
    }

    @Test
    fun aHintTheSiteNoLongerMatchesIsReplacedOrDropped() {
        val hints = SiteHints()
        hints.afterRead("zepto", page(20, learned = card), null)
        // The site marks its cards another way now, and this read learned it.
        val other = "div[role=\"button\"]"
        assertEquals("relearned $other (was $card)", hints.afterRead("zepto", page(20, learned = other, viaHint = 1), null))
        assertEquals(other, hints.cardFor("zepto"))
        // Nothing new learned, and the hint hardly used: dropped after a few reads in a row.
        repeat(SiteHints.MAX_MISSES - 1) { hints.afterRead("zepto", page(20, viaHint = 2), null) }
        assertEquals(other, hints.cardFor("zepto"))
        hints.afterRead("zepto", page(20, viaHint = 2), null)
        assertNull(hints.cardFor("zepto"))
    }

    @Test
    fun aWorkingReadClearsEarlierMisses() {
        val hints = SiteHints()
        hints.afterRead("zepto", page(20, learned = card), null)
        repeat(SiteHints.MAX_MISSES - 1) { hints.afterRead("zepto", page(20, viaHint = 1), null) }
        hints.afterRead("zepto", page(20, viaHint = 20), null)
        repeat(SiteHints.MAX_MISSES - 1) { hints.afterRead("zepto", page(20, viaHint = 1), null) }
        assertEquals(card, hints.cardFor("zepto"))
    }
}
