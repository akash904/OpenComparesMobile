package com.opencompares.android.shopping

import com.opencompares.android.prices.Offer
import com.opencompares.android.prices.PageOffers
import com.opencompares.android.prices.Quantity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickRepliesTest {

    private fun offer(name: String, price: Double) = Offer(
        name = name, price = price, mrp = null, discountText = null, quantity = Quantity.parse("1 l"),
        quantityText = "1 l", etaText = null, inStock = true, canAdd = true, link = null
    )

    private val milk = WantedItem("Milk", "milk", "1 l", 1, id = 1)
    private val bMilk = offer("Milk", 60.0)

    private fun result(): BasketResult {
        val searches = listOf(ItemSearch(milk, listOf(PageOffers("blinkit", "", "", listOf(bMilk), 1, false, 0))))
        val p = MatchPrompts.build(searches) { it }
        return BasketResult.from(searches, MatchParser.parse("""{"items":[{"item":1,"ids":["1a1"]}]}""", p), listOf("blinkit"))
    }

    private fun labels(replies: List<QuickReply>) = replies.map { it.label }

    @Test
    fun beforeTheFirstMessageTheExamplesSuitTheSites() {
        val greeting = listOf(ChatEntry.FromAssistant(0, "Hi"))
        assertEquals(QuickReplies.starters(listOf("blinkit")), labels(QuickReplies.next(greeting, listOf("blinkit", "zepto"), null) { it }))
        assertTrue(QuickReplies.starters(listOf("amazon", "flipkart")).contains("Earbuds under ₹2000"))
        // Both kinds of site on: some of each.
        val both = QuickReplies.starters(listOf("blinkit", "amazon"))
        assertTrue(both.contains("Milk, bread and eggs") && both.contains("Earbuds under ₹2000"))
    }

    @Test
    fun withoutACardTheAssistantsSuggestionsShow() {
        val entries = listOf(
            ChatEntry.FromAssistant(0, "Hi"),
            ChatEntry.FromUser(1, "milk"),
            ChatEntry.FromAssistant(2, "Added milk.", suggestions = listOf("Search prices", "Add bread"))
        )
        assertEquals(listOf("Search prices", "Add bread"), labels(QuickReplies.next(entries, listOf("blinkit"), null) { it }))
    }

    @Test
    fun afterPricesTheNextStepsComeFirstAndSearchingAgainIsDropped() {
        val r = result()
        val entries = listOf(
            ChatEntry.FromUser(1, "milk"),
            ChatEntry.FromAssistant(2, "Searching.", suggestions = listOf("Compare prices on all sites", "Add bread")),
            ChatEntry.ResultCard(3, r, emptyList(), emptyList())
        )
        assertEquals(
            listOf(QuickReply.CheckCharges.label, QuickReplies.CHEAPER, "Add bread"),
            labels(QuickReplies.next(entries, listOf("blinkit"), r) { it })
        )
        // Prices for a list that has changed since can't go in the carts.
        assertEquals(listOf(QuickReplies.CHEAPER, "Add bread"), labels(QuickReplies.next(entries, listOf("blinkit"), null) { it }))
    }

    @Test
    fun afterBillsTheCheapestCartOpensAndFreeDeliveryIsOffered() {
        val r = result()
        val cart = SiteCart(
            "blinkit", listOf(AddedItem(milk, bMilk, 1, before = 0, inCart = 1, problem = null)),
            Bill(listOf(BillLine("Item Total", 60.0), BillLine("Delivery Fee", 30.0)), 90.0, 99.0), 0, null
        )
        val entries = listOf(
            ChatEntry.FromUser(1, "fill the carts"),
            ChatEntry.FromAssistant(2, "Filling.", suggestions = listOf("Add it to the cart")),
            ChatEntry.CartCard(3, CartComparison(listOf(cart), r))
        )
        val replies = QuickReplies.next(entries, listOf("blinkit"), r) { "Blinkit" }
        assertEquals(listOf("Open Blinkit cart", QuickReplies.FREE_DELIVERY, QuickReplies.CHEAPER), labels(replies))
        assertEquals(QuickReply.OpenCart("blinkit", "Open Blinkit cart"), replies[0])
    }
}
