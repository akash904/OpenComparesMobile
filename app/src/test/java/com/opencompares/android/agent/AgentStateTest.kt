package com.opencompares.android.agent

import com.opencompares.android.prices.Offer
import com.opencompares.android.prices.Quantity
import com.opencompares.android.shopping.AddedItem
import com.opencompares.android.shopping.BasketResult
import com.opencompares.android.shopping.Bill
import com.opencompares.android.shopping.BillLine
import com.opencompares.android.shopping.CartComparison
import com.opencompares.android.shopping.ItemOption
import com.opencompares.android.shopping.ItemPlan
import com.opencompares.android.shopping.SiteCart
import com.opencompares.android.shopping.WantedItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The gulab jamun and baby socks chat: the bills the agent couldn't see before. */
class AgentStateTest {

    private val jamun = WantedItem("Gulab jamun", "gulab jamun", "1 kg", 1, id = 1)
    private val socks = WantedItem("Anti-slip baby socks", "anti slip baby socks", null, 1, id = 2)
    private val names = mapOf("blinkit" to "Blinkit", "zepto" to "Zepto")
    private val siteName = { key: String -> names.getValue(key) }

    private fun offer(name: String, price: Double, qty: String? = null) = Offer(
        name = name, price = price, mrp = null, discountText = null, quantity = Quantity.parse(qty),
        quantityText = qty, etaText = null, inStock = true, canAdd = true, link = null
    )

    private val bJamun = offer("Gulab Jamun by Chheda's", 189.0, "1 kg")
    private val bSocks = offer("Supersox Anti-Skid Baby Socks", 249.0)
    private val zJamun = offer("Bikano Royal Gulab Jamun", 188.0, "1 kg")
    private val zSocks = offer("B BEYOND Kids Socks", 234.0)

    private val prices = BasketResult(
        listOf(
            ItemPlan(jamun, listOf(ItemOption("zepto", zJamun, 1), ItemOption("blinkit", bJamun, 1)), null),
            ItemPlan(socks, listOf(ItemOption("zepto", zSocks, 1), ItemOption("blinkit", bSocks, 1)), null)
        ),
        listOf("blinkit", "zepto")
    )

    private val blinkit = SiteCart(
        "blinkit",
        listOf(
            AddedItem(jamun, bJamun, 1, before = 0, inCart = 1, problem = null),
            AddedItem(socks, bSocks, 1, before = 0, inCart = 1, problem = null)
        ),
        Bill(listOf(BillLine("Items total", 438.0), BillLine("Delivery charge", 15.0), BillLine("Handling charge", 7.0)), 460.0, null),
        itemsBefore = 0, problem = null
    )

    // The socks didn't go in, and an item the shopper had was already there.
    private val zepto = SiteCart(
        "zepto",
        listOf(
            AddedItem(jamun, zJamun, 1, before = 0, inCart = 1, problem = null),
            AddedItem(socks, zSocks, 1, before = 0, inCart = 0, problem = "The site didn't add it. It may want you to log in.")
        ),
        Bill(listOf(BillLine("Item Total", 420.0), BillLine("Handling Fee", 15.0)), 435.0, null),
        itemsBefore = 1, problem = null
    )

    private val comparison = CartComparison(listOf(zepto, blinkit), prices)

    private fun snapshot(list: List<WantedItem> = listOf(jamun, socks)) =
        AgentState.snapshot(list, prices, comparison, emptyList(), siteName)

    private fun site(name: String) = snapshot().getJSONObject("carts").getJSONArray("sites").let { sites ->
        (0 until sites.length()).map { sites.getJSONObject(it) }.first { it.getString("site") == name }
    }

    @Test
    fun theOnlyCompleteBillIsTheCheapestComparableOne() {
        val cheapest = snapshot().getJSONObject("carts").getJSONObject("cheapest_comparable")
        assertEquals("Blinkit", cheapest.getString("site"))
        assertEquals(460L, (cheapest.get("to_pay") as Number).toLong())
        assertTrue(site("Blinkit").getBoolean("comparable"))
    }

    @Test
    fun aCheaperLookingBillSaysEveryReasonItDoesntCompare() {
        val z = site("Zepto")
        assertFalse(z.getBoolean("comparable"))
        assertEquals(435L, (z.get("to_pay") as Number).toLong())
        val why = z.getString("why_not_comparable")
        assertTrue(why, "Anti-slip baby socks" in why)
        assertTrue(why, "1 item the shopper had" in why)
        val socksLine = z.getJSONArray("lines").getJSONObject(1)
        assertEquals(0, socksLine.getInt("in_cart"))
        assertTrue("log in" in socksLine.getString("problem"))
    }

    @Test
    fun billsAndPricesSayWhetherTheyAreForTheListAsItIsNow() {
        assertTrue(snapshot().getJSONObject("carts").getBoolean("for_current_list"))
        // The shopper added an item since: the bills are for the old list.
        val more = listOf(jamun, socks, WantedItem("Milk", "milk", "1 l", 1, id = 3))
        assertFalse(snapshot(more).getJSONObject("carts").getBoolean("for_current_list"))
        assertFalse(snapshot(more).getJSONObject("prices").getBoolean("for_current_list"))
    }

    @Test
    fun itemPricesAreTotalledPerSiteBeforeCharges() {
        val totals = snapshot().getJSONObject("prices").getJSONArray("site_totals")
        val zeptoTotal = (0 until totals.length()).map { totals.getJSONObject(it) }.first { it.getString("site") == "Zepto" }
        assertEquals(422L, (zeptoTotal.get("items_cost") as Number).toLong())
    }

    @Test
    fun noPricesOrCartsYetAreNull() {
        val empty = AgentState.snapshot(listOf(jamun), null, null, emptyList(), siteName)
        assertTrue(empty.isNull("prices"))
        assertTrue(empty.isNull("carts"))
        assertEquals("1 kg", empty.getJSONArray("list").getJSONObject(0).getString("amount"))
    }
}
