package com.opencompares.android.shopping

import com.opencompares.android.agent.Listing
import com.opencompares.android.agent.ListingBook
import com.opencompares.android.prices.Offer
import com.opencompares.android.prices.Quantity
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ChatJsonTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val atta = Offer(
        name = "Aashirvaad Atta", price = 266.0, mrp = 310.0, discountText = "14% off", quantity = Quantity.parse("5 kg"),
        quantityText = "5 kg", etaText = "10 mins", inStock = true, canAdd = true, link = "https://example.com/atta",
        imageUrl = "https://example.com/atta.jpg", info = "4.3 ★"
    )
    private val cheaper = atta.copy(name = "Pillsbury Atta", price = 250.0, mrp = null, discountText = null, imageUrl = null, info = null)
    private val item = WantedItem("Atta", "atta", "5 kg", 1, id = 3, needs = listOf("whole wheat"), avoid = listOf("multigrain"), open = listOf("brand"))

    private val plan = ItemPlan(
        item,
        listOf(ItemOption("zepto", cheaper, 1, reason = "cheapest", checked = ItemOption.Checked.Page), ItemOption("blinkit", atta, 1)),
        note = "Same atta on both",
        loginNeeded = listOf("instamart"),
        similar = listOf(ItemOption("amazon", atta.copy(price = 299.0), 1, moreThanWanted = true)),
        alternatives = listOf(ItemOption("zepto", atta, 1, unconfirmed = "whole wheat")),
        changes = listOf(PickChange(null, ItemOption("zepto", cheaper, 1)))
    )
    private val result = BasketResult(listOf(plan), listOf("blinkit", "zepto"), Recommendation("zepto", "cheapest with delivery"))
    private val bill = Bill(listOf(BillLine("Item total", 250.0), BillLine("Delivery fee", 30.0)), 280.0, 199.0)

    private fun roundTrip(e: ChatEntry): ChatEntry? = ChatJson.entry(JSONObject(ChatJson.entry(e).toString()))

    @Test
    fun messagesAndListCardsComeBackTheSame() {
        val entries = listOf(
            ChatEntry.FromUser(1, "palak paneer for 6"),
            ChatEntry.FromUser(12, "Find what's in this photo", photo = true),
            ChatEntry.FromAssistant(2, "Here's a list", suggestions = listOf("Search now"), isError = false),
            ChatEntry.FromAssistant(3, "Limit", isError = true, usageLimit = true),
            ChatEntry.ListCard(
                4, listOf(item), ListDiff(mapOf(3 to ItemChange.Replaced), mapOf(3 to item.copy(name = "Maida")), listOf(item.copy(id = 9))), full = true
            ),
            ChatEntry.ListCard(5, listOf(item)),
            ChatEntry.CartChanged(6, "blinkit", 1, 3, read = true, toPay = 412.5, units = 3),
            ChatEntry.CartChanged(7, "zepto", 0, 1),
            ChatEntry.SiteNeedsYou(8, "instamart")
        )
        entries.forEach { assertEquals(it, roundTrip(it)) }
    }

    @Test
    fun pricesAndCartsComeBackWithEveryPick() {
        val card = roundTrip(
            ChatEntry.ResultCard(9, result, listOf("instamart"), listOf("amazon"), listOf("flipkart"), listOf("Zepto delivers elsewhere"), "Atta reused", draft = true)
        ) as ChatEntry.ResultCard
        assertEquals(listOf(plan), card.result.items)
        assertEquals(result.sites.map { it.providerKey }, card.result.sites.map { it.providerKey })
        assertEquals(result.recommended, card.result.recommended)
        assertEquals(listOf("instamart"), card.needLogin)
        assertEquals("Atta reused", card.reusedNote)
        assertTrue(card.draft)

        val cart = SiteCart("zepto", listOf(AddedItem(item, cheaper, 1, 0, 1, null), AddedItem(item, atta, 2, 1, 1, "Only 1 left", yours = true)), bill, 1, null)
        val both = listOf(cart, cart.copy(providerKey = "blinkit", bill = null, itemsBefore = null, problem = "Login"))
        val carts = roundTrip(ChatEntry.CartCard(10, CartComparison(both, result))) as ChatEntry.CartCard
        assertEquals(both, carts.comparison.carts)

        val contents = CartContents("blinkit", listOf(CartLine("Atta", 2, 266.0, null, "5 kg", null, "Atta 5 kg ₹266", appUnits = 1)), bill, 12345L)
        assertEquals(contents, (roundTrip(ChatEntry.CartContentsCard(11, contents)) as ChatEntry.CartContentsCard).contents)
    }

    @Test
    fun theAppsOwnUnitsAndListingsComeBack() {
        val owned = OwnedUnits("zepto", 3, cheaper, 2)
        assertEquals(owned, ChatJson.owned(JSONObject(ChatJson.owned(owned).toString())))
        val listing = Listing("L4", "zepto", cheaper, "atta 5 kg")
        assertEquals(listing, ChatJson.listing(JSONObject(ChatJson.listing(listing).toString())))
    }

    @Test
    fun aRestoredBookNeverGivesAnOldIdToANewListing() {
        val book = ListingBook()
        repeat(5) { book.idFor("zepto", cheaper.copy(name = "Paneer $it"), "paneer") }
        // Only L2 and L5 were kept; L1, L3 and L4 were cut from the conversation.
        val kept = book.all.filter { it.id == "L2" || it.id == "L5" }
        val restored = ListingBook().apply { restore(kept, book.nextNumber) }
        assertEquals("L2", restored.idFor("zepto", cheaper.copy(name = "Paneer 1"), "paneer"))
        assertEquals("L6", restored.idFor("zepto", cheaper.copy(name = "Paneer 0"), "paneer"))
        assertNull(restored["L1"])
        // A chat kept before the next number was saved still starts after its highest id.
        assertEquals("L6", ListingBook().apply { restore(kept, 1) }.idFor("blinkit", atta, "atta"))
    }

    @Test
    fun anOfferWithoutPriceOrSizeIsLeftOutNotFatal() {
        val o = ChatJson.offer(atta.copy(quantity = null, mrp = Double.NaN))
        assertNull(ChatJson.offer(o).quantity)
        assertNull(ChatJson.offer(o).mrp)
        assertNull(ChatJson.entry(JSONObject().put("type", "fromTheFuture").put("id", 1)))
    }

    @Test
    fun theStoreKeepsTheNewestChatsAndTheOpenOne() {
        val store = ChatStore(folder.newFolder("chats"))
        store.save(ChatSummary("a", "First", listOf("Atta"), 1_000), """{"n":1}""")
        store.save(ChatSummary("b", "Second", emptyList(), 2_000), """{"n":2}""")
        assertEquals(listOf("b", "a"), store.list().map { it.id })
        assertEquals("b", store.currentId())
        assertEquals(1, store.load("a")!!.getInt("n"))

        store.setCurrent(null)
        assertNull(store.currentId())
        store.save(ChatSummary("a", "First", listOf("Atta", "Milk"), 3_000), """{"n":3}""")
        assertEquals(listOf("a", "b"), store.list().map { it.id })
        assertEquals(listOf("Atta", "Milk"), store.list().first().items)

        store.delete("a")
        assertEquals(listOf("b"), store.list().map { it.id })
        assertNull(store.currentId())
        assertNull(store.load("a"))

        repeat(ChatStore.MAX_CHATS + 3) { store.save(ChatSummary("c$it", "Chat $it", emptyList(), 10_000L + it), "{}") }
        assertEquals(ChatStore.MAX_CHATS, store.list().size)
        assertNull(store.load("b"))
    }
}
