package com.opencompares.android.shopping

import com.opencompares.android.prices.Offer
import com.opencompares.android.prices.Quantity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CartPlannerTest {

    private fun offer(name: String, price: Double) = Offer(
        name = name, price = price, mrp = null, discountText = null, quantity = Quantity.parse("1 kg"),
        quantityText = "1 kg", etaText = null, inStock = true, canAdd = true, link = null
    )

    private fun line(name: String, count: Int, app: Int = 0) =
        CartLine(name, count, 100.0, null, null, null, name, appUnits = app)

    private val eggs = WantedItem("Eggs", "eggs 30", "30 pcs", 1, id = 1)
    private val dal = WantedItem("Toor dal", "toor dal", "1 kg", 1, id = 2)
    private val milk = WantedItem("Milk", "toned milk", "500 ml", 2, id = 3)

    private val zEggs = offer("Farm Fresh Eggs 30 pcs", 189.0)
    private val zDal = offer("Fortune Toor Dal", 155.0)
    private val zMilk = offer("Amul Taaza Toned Milk", 27.0)

    private val options = listOf(
        eggs to ItemOption("zepto", zEggs, 1),
        dal to ItemOption("zepto", zDal, 1),
        milk to ItemOption("zepto", zMilk, 2)
    )

    private fun contents(vararg lines: CartLine) = CartContents("zepto", lines.toList(), null, 0)

    @Test
    fun whatIsInTheCartAlreadyCountsTowardsEachPick() {
        val plan = CartPlanner.plan("zepto", options, contents(line("Farm Fresh Eggs 30 pcs", 1), line("Amul Taaza Toned Milk", 1)))
        val present = plan.present!!
        assertEquals(1, present[zEggs])
        assertEquals(1, present[zMilk])
        assertEquals(0, present[zDal])
    }

    @Test
    fun anUnreadCartIsLookedAtWhileFilling() {
        assertEquals(null, CartPlanner.plan("zepto", options, null).present)
    }

    @Test
    fun anotherBrandTheShopperAddedIsALookalikeCandidate() {
        val plan = CartPlanner.plan("zepto", options, contents(line("Tata Sampann Unpolished Toor Dal", 1), line("Milk Bikis Biscuits", 1)))
        val pairs = plan.lookalikes.map { it.item.name to it.line.name }
        assertTrue(("Toor dal" to "Tata Sampann Unpolished Toor Dal") in pairs)
        // Only a candidate: ChatGPT is asked whether biscuits are the milk, and says no.
        assertTrue(("Milk" to "Milk Bikis Biscuits") in pairs)
        assertTrue(pairs.none { it.first == "Eggs" })
    }

    @Test
    fun theAppsOwnLinesAndPicksAlreadyThereAreNotLookalikes() {
        val plan = CartPlanner.plan(
            "zepto", options,
            contents(line("Tata Sampann Toor Dal", 1, app = 1), line("Fortune Toor Dal", 1), line("Country Eggs 6 pcs", 1))
        )
        // The dal pick is in the cart: nothing to ask. The app's own Tata dal isn't the shopper's.
        assertTrue(plan.lookalikes.none { it.item == dal })
        assertEquals(listOf("Country Eggs 6 pcs"), plan.lookalikes.filter { it.item == eggs }.map { it.line.name })
    }

    @Test
    fun takeOutFindsTheLineByItsNameAndCapsTheUnits() {
        val plan = CartPlanner.plan(
            "zepto", emptyList(),
            contents(line("Tata Sampann Unpolished Toor Dal 1 kg", 2), line("Amul Taaza Toned Milk", 1)),
            listOf("Tata Sampann Unpolished Toor Dal" to 5, "Basmati rice" to 1)
        )
        assertEquals(listOf("Tata Sampann Unpolished Toor Dal 1 kg" to 2), plan.takeOut.map { it.first.name to it.second })
        assertEquals(listOf("Basmati rice"), plan.notFound)
    }

    @Test
    fun chatGptsAnswerPicksThePairs() {
        val candidates = CartPlanner.candidates(options, listOf(line("Tata Sampann Toor Dal", 1), line("Milk Bikis Biscuits", 1)))
        val dalPair = candidates.indexOfFirst { it.item == dal } + 1
        val same = LookalikePrompts.parse("""Sure: {"same": [$dalPair]}""", candidates)
        assertEquals(listOf("Tata Sampann Toor Dal"), same.map { it.line.name })
        assertTrue(LookalikePrompts.parse("no idea", candidates).isEmpty())
    }

    @Test
    fun theShoppersOwnLineStandsInAsAFullItem() {
        val a = AddedItem.yours(dal, line("Tata Sampann Toor Dal", 2))
        assertTrue(a.yours && a.complete)
        assertEquals(0, a.addedByApp)
        assertEquals(2, a.inCart)
    }

    @Test
    fun wordsDropSizesAndFiller() {
        assertEquals(setOf("farm", "egg"), CartPlanner.words("Farm Fresh Eggs 30 pcs"))
        assertEquals(setOf("toor", "dal"), CartPlanner.words("Toor Dal 1 kg"))
    }
}
