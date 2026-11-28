package com.opencompares.android.shopping

import com.opencompares.android.prices.Offer
import com.opencompares.android.prices.Quantity
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CartContentsTest {

    private fun line(name: String, count: Int, price: Double?, mrp: Double? = null) =
        CartLine(name, count, price, mrp, size = null, link = null, text = name)

    private fun bill(itemTotal: Double, toPay: Double, discount: Double = 0.0) = Bill(
        listOfNotNull(BillLine("Item total", itemTotal), if (discount != 0.0) BillLine("Discount", discount) else null),
        toPay,
        freeDeliveryAbove = null
    )

    private fun offer(name: String) = Offer(
        name = name, price = 50.0, mrp = null, discountText = null, quantity = Quantity.parse("1 pc"),
        quantityText = "1 pc", etaText = null, inStock = true, canAdd = true, link = null
    )

    @Test
    fun pricesThatAddUpPerUnitAreUnitPrices() {
        // 2 × ₹27 milk and 1 × ₹180 eggs: ₹234 only if ₹27 is one packet's price.
        val lines = listOf(line("Amul Taaza Milk", 2, 27.0), line("Eggs 30 pcs", 1, 180.0))
        val cart = CartContents("zepto", lines, bill(234.0, 264.0), 0)
        assertEquals(false, cart.pricesAreLineTotals)
        assertEquals(27.0, cart.unitPrice(lines[0])!!, 0.001)
        assertEquals(54.0, cart.lineTotal(lines[0])!!, 0.001)
    }

    @Test
    fun pricesThatAddUpPerLineAreLineTotals() {
        val lines = listOf(line("Amul Taaza Milk", 2, 54.0), line("Eggs 30 pcs", 1, 180.0))
        val cart = CartContents("blinkit", lines, bill(234.0, 234.0), 0)
        assertEquals(true, cart.pricesAreLineTotals)
        assertEquals(27.0, cart.unitPrice(lines[0])!!, 0.001)
        assertEquals(54.0, cart.lineTotal(lines[0])!!, 0.001)
    }

    @Test
    fun anItemTotalAtListPricesStillTells() {
        // The bill's item total is at MRP with a discount line; the lines show MRP struck through.
        val lines = listOf(line("Toor Dal 1 kg", 2, 150.0, mrp = 170.0), line("Green Chilli", 1, 12.0, mrp = 15.0))
        val cart = CartContents("zepto", lines, bill(355.0, 312.0, discount = -43.0), 0)
        assertEquals(false, cart.pricesAreLineTotals)
    }

    @Test
    fun withoutABillOrAMatchItCannotTell() {
        val lines = listOf(line("Milk", 2, 27.0), line("Eggs", 1, 180.0))
        assertNull(CartContents("zepto", lines, null, 0).pricesAreLineTotals)
        assertNull(CartContents("zepto", lines, bill(999.0, 999.0), 0).pricesAreLineTotals)
        // One unit a line: either way is the same.
        assertEquals(false, CartContents("zepto", listOf(line("Eggs", 1, 180.0)), null, 0).pricesAreLineTotals)
    }

    @Test
    fun theAppsOwnUnitsAreMarkedAndTheRestAreTheShoppers() {
        val lines = listOf(line("Farm Fresh Eggs (30 pcs)", 2, 180.0), line("Green Chilli", 1, 12.0))
        val owned = listOf(
            OwnedUnits("zepto", 1, offer("Farm Fresh Eggs"), 1),
            OwnedUnits("blinkit", 2, offer("Green Chilli"), 1)
        )
        val marked = CartContents.withOwners(lines, owned, "zepto")
        assertEquals(1, marked[0].appUnits)
        assertEquals(1, marked[0].shopperUnits)
        // Blinkit's chilli is another cart.
        assertEquals(0, marked[1].appUnits)
        assertEquals(1, marked[1].shopperUnits)
    }

    @Test
    fun namesMatchLooselyButNotOnAShortWord() {
        assertTrue(CartContents.sameProduct("Potato (Aloo)", "potato"))
        assertTrue(CartContents.sameProduct("Amul Taaza Toned Milk", "Taaza Toned Milk"))
        assertFalse(CartContents.sameProduct("Milk", "Milk Bikis Biscuits"))
        assertFalse(CartContents.sameProduct("Toor Dal", "Moong Dal"))
    }

    @Test
    fun theScriptsLinesAreRead() {
        val json = JSONObject(
            """{"lines":[{"name":"Amul Taaza Milk","count":2,"price":27,"mrp":null,"size":"500 ml","link":null,"text":"Amul Taaza Milk 500 ml ₹27"},
               {"name":"","count":1,"price":null,"mrp":null,"size":null,"link":null,"text":"Coriander Leaves 100 g"},
               {"name":"Ghost","count":0,"price":5,"text":"Ghost"}],"units":3}"""
        )
        val cart = CartContents.parse("zepto", json, null, 7)!!
        assertEquals(2, cart.lines.size)
        assertEquals("500 ml", cart.lines[0].size)
        assertNull(cart.lines[0].link)
        // No name read: the line's text stands in.
        assertEquals("Coriander Leaves 100 g", cart.lines[1].name)
        assertNull(cart.lines[1].shownPrice)
        assertEquals(3, cart.units)
    }
}
