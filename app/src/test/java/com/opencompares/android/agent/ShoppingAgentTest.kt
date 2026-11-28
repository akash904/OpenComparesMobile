package com.opencompares.android.agent

import com.opencompares.android.prices.Offer
import com.opencompares.android.prices.PageOffers
import com.opencompares.android.prices.Quantity
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShoppingAgentTest {

    private fun offer(name: String, price: Double, qty: String, info: String? = null, inStock: Boolean = true) = Offer(
        name = name, price = price, mrp = null, discountText = null, quantity = Quantity.parse(qty),
        quantityText = qty, etaText = null, inStock = inStock, canAdd = false, link = "https://x/$name", info = info
    )

    private val mogra = offer("India Gate Mogra Basmati Rice", 399.0, "5 kg", "4.2(1,204)")
    private val mini = offer("Kohinoor Mini Mogra II Broken Grain Basmati Rice", 506.0, "10 kg", "3.0 out of 5 stars · (672)")
    private val daawat = offer("Daawat Super Basmati Rice", 242.0, "1 kg", "4.4(764)", inStock = false)

    @Test
    fun listingsGetStableIdsAndOneLineEach() {
        val book = ListingBook()
        val page = PageOffers("flipkart", "", "", listOf(mogra, mini, daawat), 3, false, 0)
        val out = JSONObject(ShoppingAgent.listings("Flipkart", "basmati rice", page, "flipkart", book))
        assertEquals("ok", out.getString("status"))
        val lines = out.getJSONArray("listings")
        assertEquals(3, lines.length())
        assertEquals("L1 | India Gate Mogra Basmati Rice | 5 kg | ₹399 | - | ₹7.98/100 g | 4.2(1,204)", lines.getString(0))
        assertTrue(lines.getString(2).endsWith("4.4(764) · out of stock"))
        // The same listing seen again keeps its id; a new one gets the next.
        assertEquals("L2", book.idFor("flipkart", mini, "mogra rice"))
        assertEquals("L4", book.idFor("amazon", mogra, "basmati rice"))
        assertEquals(mini, book["l2"]!!.offer)
    }

    @Test
    fun aLoginWallIsSaidInWords() {
        val wall = PageOffers("instamart", "", "", emptyList(), 0, true, 0)
        val out = JSONObject(ShoppingAgent.listings("Instamart", "rice", wall, "instamart", ListingBook()))
        assertTrue(out.getString("status").contains("login"))
        assertTrue(!out.has("listings"))
    }

    @Test
    fun resultsKeepOnlyRealIdsAndOnePickPerSite() {
        val book = ListingBook()
        val a = book.idFor("flipkart", mogra, "basmati")
        val b = book.idFor("flipkart", daawat, "basmati")
        val c = book.idFor("amazon", mini, "basmati")
        val args = JSONObject(
            """{"items":[{"name":"Basmati rice","search":"basmati rice","want":"5 kg","count":1,
               "picks":[{"id":"$a","reason":"Mogra, whole grain"},{"id":"$b","reason":"second on Flipkart"},{"id":"L99","reason":"made up"},{"id":"$c","reason":"only one there"}],
               "note":"Mini Mogra left out"}]}"""
        )
        val (chosen, next) = ShoppingAgent.parseResults(args, book, emptyList(), nextId = 7)
        assertEquals(8, next)
        val item = chosen.single()
        assertEquals(7, item.item.id)
        assertEquals("5 kg", item.item.want)
        assertEquals(listOf(a, c), item.picks.map { it.first.id })

        val result = ShoppingAgent.result(chosen, listOf("flipkart", "amazon", "zepto")) { it.replaceFirstChar(Char::uppercase) }
        val plan = result.items.single()
        // Cheapest first: Flipkart's 5 kg at ₹399, then Amazon's 10 kg at ₹506.
        assertEquals(listOf("flipkart", "amazon"), plan.options.map { it.providerKey })
        assertTrue(plan.note!!.startsWith("Mini Mogra left out"))
        assertTrue(plan.note!!.contains("Flipkart: Mogra, whole grain"))
        // A site with no pick isn't part of the result.
        assertEquals(setOf("flipkart", "amazon"), result.sites.map { it.providerKey }.toSet())
    }

    @Test
    fun anItemAlreadyOnTheListKeepsItsId() {
        val current = listOf(com.opencompares.android.shopping.WantedItem("Basmati rice", "basmati", "5 kg", 1, id = 3))
        val (chosen, next) = ShoppingAgent.parseResults(JSONObject("""{"items":[{"name":"basmati rice","search":"basmati","want":null,"count":2,"picks":[],"note":""}]}"""), ListingBook(), current, 4)
        assertEquals(3, chosen.single().item.id)
        assertEquals(4, next)
        assertNull(chosen.single().item.want)
        assertNull(chosen.single().note)
    }
}
