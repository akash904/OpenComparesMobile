package com.opencompares.android.shopping

import com.opencompares.android.prices.Offer
import com.opencompares.android.prices.Quantity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BasketWithoutTest {

    private fun offer(name: String, price: Double) = Offer(
        name = name, price = price, mrp = null, discountText = null, quantity = Quantity.parse("200 g"),
        quantityText = "200 g", etaText = null, inStock = true, canAdd = true, link = null
    )

    private val paneer = WantedItem("Paneer", "paneer", "200 g", 1, id = 1)
    private val cream = WantedItem("Fresh cream", "fresh cream", "200 g", 1, id = 2)

    private val result = BasketResult(
        listOf(
            // Options are kept cheapest first, as the app builds them.
            ItemPlan(paneer, listOf(ItemOption("zepto", offer("Paneer", 85.0), 1), ItemOption("blinkit", offer("Paneer", 90.0), 1)), null),
            // Only Blinkit has cream, so Zepto is missing an item until cream is taken off.
            ItemPlan(cream, listOf(ItemOption("blinkit", offer("Amul cream", 60.0), 1)), null)
        ),
        listOf("blinkit", "zepto")
    )

    @Test
    fun anItemTakenOffTheListLeavesThePricesAndTheTotals() {
        val after = result.without(cream)
        assertEquals(listOf(paneer), after.items.map { it.item })
        // Zepto now has everything, and is cheapest.
        assertEquals("zepto", after.bestSingleSite?.providerKey)
        assertEquals(85.0, after.bestSingleSite!!.subtotal, 0.001)
        assertEquals(85.0, after.cheapestSplitTotal, 0.001)
    }

    @Test
    fun takingOffTheLastItemLeavesNoSite() {
        assertNull(result.without(cream).without(paneer).bestSingleSite)
    }

    @Test
    fun puttingAnItemBackRestoresItsPricesInListOrder() {
        val creamPlan = result.items[1]
        val back = result.without(paneer).without(cream).with(creamPlan, listOf(paneer, cream))
        assertEquals(listOf(cream), back.items.map { it.item })
        val both = result.without(paneer).with(result.items[0], listOf(paneer, cream))
        assertEquals(listOf(paneer, cream), both.items.map { it.item })
        assertEquals("blinkit", both.bestSingleSite?.providerKey)
    }

    @Test
    fun anItemNotOnTheCardChangesNothing() {
        val other = WantedItem("Spinach", "palak", "250 g", 1, id = 3)
        assertEquals(result.items, result.without(other).items)
    }
}
