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
        assertEquals(listOf(a, c), item.picks.map { it.listing.id })

        val result = ShoppingAgent.result(chosen, listOf("flipkart", "amazon", "zepto"))
        val plan = result.items.single()
        // Cheapest first: Flipkart's 5 kg at ₹399, then Amazon's 10 kg at ₹506.
        assertEquals(listOf("flipkart", "amazon"), plan.options.map { it.providerKey })
        assertEquals("Mini Mogra left out", plan.note)
        assertEquals("Mogra, whole grain", plan.options.first { it.providerKey == "flipkart" }.reason)
        // A site with no pick isn't part of the result.
        assertEquals(setOf("flipkart", "amazon"), result.sites.map { it.providerKey }.toSet())
    }

    @Test
    fun alternativesAreAShortlistFromAnySiteButNeverAPickAgain() {
        val book = ListingBook()
        val pick = book.idFor("flipkart", mogra, "basmati")
        val sameSite = book.idFor("flipkart", daawat, "basmati")
        val other = book.idFor("amazon", mini, "basmati")
        val extra1 = book.idFor("amazon", offer("Lal Qilla Basmati", 600.0, "5 kg"), "basmati")
        val extra2 = book.idFor("amazon", offer("Fortune Basmati", 300.0, "1 kg"), "basmati")
        val args = JSONObject(
            """{"items":[{"name":"Basmati rice","search":"basmati rice","want":null,"count":1,
               "picks":[{"id":"$pick","reason":"best"}],
               "alternatives":[{"id":"$pick","reason":"again"},{"id":"$sameSite","reason":"cheaper, same site"},{"id":"L77","reason":"made up"},
                 {"id":"$other","reason":"bigger"},{"id":"$sameSite","reason":"twice"},{"id":"$extra1","reason":"well rated"},{"id":"$extra2","reason":"one too many"}],
               "note":""}]}"""
        )
        val (chosen, _) = ShoppingAgent.parseResults(args, book, emptyList(), 1)
        assertEquals(listOf(sameSite, other, extra1), chosen.single().alternatives.map { it.listing.id })

        val plan = ShoppingAgent.result(chosen, listOf("flipkart", "amazon")).items.single()
        // Only the pick counts: the shortlist stays out of totals and carts until chosen.
        assertEquals(listOf("flipkart"), plan.options.map { it.providerKey })
        assertEquals(listOf("flipkart", "amazon", "amazon"), plan.alternatives.map { it.providerKey })
        assertEquals("cheaper, same site", plan.alternatives[0].reason)
    }

    @Test
    fun useThisSwapsThePickAndKeepsTheOldOneOnTheShortlist() {
        val book = ListingBook()
        val pick = book.idFor("flipkart", mogra, "basmati")
        val cheaper = book.idFor("flipkart", offer("Daawat Delight Basmati", 126.0, "1 kg"), "basmati")
        val other = book.idFor("amazon", mini, "basmati")
        val args = JSONObject(
            """{"items":[{"name":"Basmati rice","search":"basmati","want":null,"count":1,
               "picks":[{"id":"$pick","reason":"best"},{"id":"$other","reason":"Amazon's"}],
               "alternatives":[{"id":"$cheaper","reason":"cheaper"}],"note":""}]}"""
        )
        val (chosen, _) = ShoppingAgent.parseResults(args, book, emptyList(), 1)
        val result = ShoppingAgent.result(chosen, listOf("flipkart", "amazon"))
        val plan = result.items.single()
        assertEquals(399.0, result.sites.first { it.providerKey == "flipkart" }.subtotal, 0.0)

        val used = result.withPick(0, plan.alternatives.single())
        val after = used.items.single()
        // Daawat Delight is now Flipkart's pick, Mogra moved to the shortlist, Amazon's pick stays.
        assertEquals(listOf("Daawat Delight Basmati", "Kohinoor Mini Mogra II Broken Grain Basmati Rice"), after.options.map { it.offer.name })
        assertEquals(listOf("India Gate Mogra Basmati Rice"), after.alternatives.map { it.offer.name })
        assertEquals(126.0, used.sites.first { it.providerKey == "flipkart" }.subtotal, 0.0)
        // Using the pick it already has changes nothing on that site.
        assertEquals(after.options, used.withPick(0, after.options.first()).items.single().options)

        // The card marks the change against what was picked first.
        val change = after.changes.single()
        assertEquals("India Gate Mogra Basmati Rice", change.original!!.offer.name)
        assertEquals("Daawat Delight Basmati", change.now.offer.name)
        assertTrue(after.isYourPick(after.options.first()))
        // Going back to the first pick clears the mark.
        val back = used.withPick(0, after.alternatives.single()).items.single()
        assertTrue(back.changes.isEmpty())
        assertEquals("India Gate Mogra Basmati Rice", back.options.first { it.providerKey == "flipkart" }.offer.name)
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

    @Test
    fun theListKeepsWhatTheShopperSaidAndOnlyThat() {
        val current = listOf(
            com.opencompares.android.shopping.WantedItem("Gulab jamun", "gulab jamun", "1 kg", 1, id = 1),
            com.opencompares.android.shopping.WantedItem("Anti-skid socks", "anti skid socks", null, 1, id = 2)
        )
        // "anti slip baby socks" refines the socks: same item kept by name, a new one by a new name.
        val args = JSONObject(
            """{"items":[
                {"name":"Gulab jamun","search":"gulab jamun","want":"1 kg","count":1,"needs":[],"avoid":[],"open":[]},
                {"name":"Anti-slip baby socks","search":"anti slip baby socks","want":null,"count":1,
                 "needs":["for a baby","anti-slip","anti-slip"],"avoid":[],"open":["baby's age"]}]}"""
        )
        val (list, next) = ShoppingAgent.parseList(args, current, 3)
        assertEquals(listOf(1, 3), list.map { it.id })
        assertEquals(4, next)
        val socks = list[1]
        assertEquals(listOf("for a baby", "anti-slip"), socks.needs)
        assertEquals(listOf("baby's age"), socks.open)

        // show_results keeps what update_list said about an item, so the card is for the list as it is.
        val book = ListingBook()
        val id = book.idFor("blinkit", offer("Supersox Anti-Skid Baby Socks", 249.0, "3 pcs"), "anti slip baby socks")
        val shown = JSONObject(
            """{"items":[{"name":"anti-slip baby socks","search":"anti slip baby socks","want":null,"count":1,
               "picks":[{"id":"$id","reason":"grip dots","checked":"photo","unconfirmed":"age range"}],"note":""}],
               "recommend":{"site":"Blinkit","reason":"grip confirmed in the photo"}}"""
        )
        val (chosen, _) = ShoppingAgent.parseResults(shown, book, list, next)
        assertEquals(socks.copy(name = "anti-slip baby socks"), chosen.single().item)
        val recommended = ShoppingAgent.parseRecommendation(shown, chosen) { if (it.equals("blinkit", true)) "blinkit" else null }
        assertEquals("blinkit", recommended!!.providerKey)
        val option = ShoppingAgent.result(chosen, listOf("blinkit"), recommended).items.single().options.single()
        assertEquals(com.opencompares.android.shopping.ItemOption.Checked.Photo, option.checked)
        assertEquals("age range", option.unconfirmed)
        // A recommendation of a site with no picks is dropped.
        assertNull(ShoppingAgent.parseRecommendation(JSONObject("""{"recommend":{"site":"Zepto","reason":"x"}}"""), chosen) { "zepto" })
    }

    @Test
    fun markdownTheChatCantShowBecomesPlainText() {
        // The reply the agent gave on the phone, table and all.
        val reply = """
            **Zepto is ₹4 cheaper than Blinkit** for one 5 kg pack.

            | Site | Item | Delivery | Handling | Total |
            |---|---:|---:|---:|---:|
            | Zepto | ₹249 | ₹0 | ₹13 | **₹262** |
            | Blinkit | ₹244 | ₹12 | ₹10 | **₹266** |

            ### Free delivery
            Blinkit didn't show a free-delivery threshold.
        """.trimIndent()
        assertEquals(
            """
            Zepto is ₹4 cheaper than Blinkit for one 5 kg pack.

            Site · Item · Delivery · Handling · Total
            Zepto · ₹249 · ₹0 · ₹13 · ₹262
            Blinkit · ₹244 · ₹12 · ₹10 · ₹266

            Free delivery
            Blinkit didn't show a free-delivery threshold.
            """.trimIndent(),
            ShoppingAgent.plainText(reply)
        )
        assertEquals("2 × 500 g, ₹27 each", ShoppingAgent.plainText("2 × 500 g, ₹27 each"))
    }
}
