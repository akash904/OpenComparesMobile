package com.opencompares.android.shopping

import com.opencompares.android.prices.Offer
import com.opencompares.android.prices.PageOffers
import com.opencompares.android.prices.Quantity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FirstLookTest {

    private fun offer(name: String, price: Double, qty: String?, inStock: Boolean = true) = Offer(
        name = name, price = price, mrp = null, discountText = null, quantity = Quantity.parse(qty),
        quantityText = qty, etaText = null, inStock = inStock, canAdd = true, link = null
    )

    private fun page(site: String, vararg offers: Offer) = site to PageOffers(site, "", "", offers.toList(), offers.size, false, 0)

    private val sugar = WantedItem("Sugar", "sugar 1 kg", "1 kg", 1, id = 1)
    private val oil = WantedItem("Sunflower oil", "sunflower oil 1 litre", "1 l", 2, id = 2)

    @Test
    fun theCheapestListingOfTheRightNameAndSizeOnEachSite() {
        val result = FirstLook.result(
            listOf(sugar, oil),
            listOf(
                page(
                    "blinkit",
                    offer("Madhur Pure Sugar", 62.0, "1 kg"),
                    offer("Uttam Sugar", 55.0, "500 g"), // the wrong size
                    offer("Sugar Free Gold Pellets", 50.0, "1 kg") // a word match, a pack of 1 kg too: kept, cheapest
                ),
                page("zepto", offer("Dhampure Sugar", 58.0, "1 kg"), offer("Fortune Sunlite Refined Sunflower Oil", 160.0, "1 l")),
                page("zepto", offer("Saffola Sunflower Oil", 150.0, "1 l", inStock = false))
            ),
            listOf("blinkit", "zepto")
        )!!
        val sugarPicks = result.items[0].options
        assertEquals(listOf("blinkit", "zepto"), sugarPicks.map { it.providerKey })
        assertEquals("Sugar Free Gold Pellets", sugarPicks[0].offer.name)
        // Out of stock is left out; two litres wanted is two packs.
        val oilPick = result.items[1].options.single()
        assertEquals("Fortune Sunlite Refined Sunflower Oil", oilPick.offer.name)
        assertEquals(2, oilPick.packs)
        assertTrue(result.sites.first { it.providerKey == "blinkit" }.missing.contains(oil))
    }

    @Test
    fun anItemNotSearchedThisTimeKeepsItsCheckedPicks() {
        // Sugar was checked before; this run searched only the oil just added to the list.
        val checkedSugar = ItemOption("blinkit", offer("Madhur Pure Sugar", 62.0, "1 kg"), 1)
        val earlier = BasketResult(listOf(ItemPlan(sugar, listOf(checkedSugar), null)), listOf("blinkit", "zepto"))
        val pages = listOf(page("blinkit", offer("Fortune Sunflower Oil", 160.0, "1 l")))
        val result = FirstLook.result(listOf(sugar, oil), pages, listOf("blinkit", "zepto"), earlier)!!
        assertEquals(listOf(checkedSugar), result.items[0].options)
        assertEquals("blinkit", result.bestSingleSite?.providerKey)
        // A changed item (another size) doesn't take the old picks.
        val moreSugar = sugar.copy(want = "5 kg", search = "sugar 5 kg")
        val changed = FirstLook.result(listOf(moreSugar, oil), pages, listOf("blinkit", "zepto"), earlier)!!
        assertTrue(changed.items[0].options.isEmpty())
    }

    @Test
    fun aPickManyTimesDearerThanAnotherSitesIsLeftOut() {
        val maggi = WantedItem("Maggi masala noodles", "maggi masala 70 g", "70 g", 1, id = 3)
        val result = FirstLook.result(
            listOf(maggi),
            listOf(
                page("amazon", offer("Maggi Masala Noodles", 15.0, "70 g")),
                page("flipkart", offer("Maggi Pack of 1 Masala Noodles", 328.0, "70 g"))
            ),
            listOf("amazon", "flipkart")
        )!!
        assertEquals(listOf("amazon"), result.items[0].options.map { it.providerKey })
    }

    @Test
    fun onlyTheTopOfEachSearchCounts() {
        // As on Flipkart: real paneer at the top, cheap paneer-flower seeds further down.
        val paneer = WantedItem("paneer", "paneer 500 g", "500 g", 1, id = 3)
        val top = (1..FirstLook.TOP_RESULTS).map { offer("Amul Malai Paneer $it", 280.0 + it, "500 g") }
        val seeds = offer("sarvadhya PANEER PHOL / PANER DODA SEED", 283.0 - 100, "500 g")
        val result = FirstLook.result(listOf(paneer), listOf(page("flipkart", *(top + seeds).toTypedArray())), listOf("flipkart"))!!
        assertEquals("Amul Malai Paneer 1", result.items.single().options.single().offer.name)
    }

    @Test
    fun nothingMatchingMeansNoFirstLook() {
        assertNull(FirstLook.result(listOf(sugar), listOf(page("blinkit", offer("Rock Salt", 40.0, "1 kg"))), listOf("blinkit")))
        assertNull(FirstLook.result(emptyList(), emptyList(), listOf("blinkit")))
    }
}
