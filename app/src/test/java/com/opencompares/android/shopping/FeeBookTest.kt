package com.opencompares.android.shopping

import com.opencompares.android.prices.Offer
import com.opencompares.android.prices.Quantity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FeeBookTest {

    private val now = 10_000_000_000L

    private fun bill(items: Double, vararg charges: Pair<String, Double>, freeAbove: Double? = null) =
        Bill(listOf(BillLine("Item total", items)) + charges.map { BillLine(it.first, it.second) }, items + charges.sumOf { it.second }, freeAbove)

    private fun book(vararg bills: Pair<String, Bill>) = FeeBook().apply {
        bills.forEachIndexed { i, (site, b) -> record(FeeObservation.of(site, b, now - 1000L * (bills.size - i))!!) }
    }

    @Test
    fun aSaidThresholdDecidesDelivery() {
        // Blinkit's bill: ₹244 of items, ₹12 delivery below ₹199? No: free above ₹299 here.
        val fees = book("blinkit" to bill(244.0, "Delivery charge" to 12.0, "Handling charge" to 10.0, freeAbove = 299.0))
        val small = fees.estimate("blinkit", 250.0, now)!!
        assertEquals(22.0, small.charges, 0.001)
        assertEquals(49.0, small.shortOfFreeDelivery!!, 0.001)
        assertTrue(small.sure)
        val big = fees.estimate("blinkit", 320.0, now)!!
        assertEquals(10.0, big.charges, 0.001)
        assertNull(big.shortOfFreeDelivery)
    }

    @Test
    fun withoutAThresholdBillsBracketIt() {
        // Zepto: free delivery on a ₹249 order, ₹30 on a ₹120 one.
        val fees = book(
            "zepto" to bill(120.0, "Delivery Fee" to 30.0, "Handling Fee" to 13.0),
            "zepto" to bill(249.0, "Delivery Fee" to 0.0, "Handling Fee" to 13.0)
        )
        assertEquals(13.0, fees.estimate("zepto", 300.0, now)!!.charges, 0.001)
        assertEquals(43.0, fees.estimate("zepto", 100.0, now)!!.charges, 0.001)
        // Between the two: delivery is charged, as a guess.
        val between = fees.estimate("zepto", 180.0, now)!!
        assertEquals(43.0, between.charges, 0.001)
        assertFalse(between.sure)
    }

    @Test
    fun aSmallCartFeeAppliesOnlyToSmallOrders() {
        val fees = book(
            "instamart" to bill(90.0, "Small Cart Fee" to 25.0, "Handling" to 5.0),
            "instamart" to bill(300.0, "Handling" to 5.0)
        )
        assertEquals(30.0, fees.estimate("instamart", 80.0, now)!!.charges, 0.001)
        assertEquals(5.0, fees.estimate("instamart", 400.0, now)!!.charges, 0.001)
    }

    @Test
    fun oldBillsAndUnknownSitesGiveNoEstimate() {
        val fees = FeeBook().apply { record(FeeObservation.of("zepto", bill(200.0, "Delivery Fee" to 30.0), now - FeeBook.MAX_AGE_MS - 1)!!) }
        assertNull(fees.estimate("zepto", 200.0, now))
        assertNull(fees.estimate("blinkit", 200.0, now))
    }

    @Test
    fun aBillOverAnHourOldIsNotFresh() {
        val fees = FeeBook().apply { record(FeeObservation.of("zepto", bill(249.0, "Handling Fee" to 13.0), now - FeeBook.FRESH_MS - 1)!!) }
        val est = fees.estimate("zepto", 249.0, now)!!
        assertFalse(est.fresh)
        assertFalse(est.sure)
        assertEquals(13.0, est.charges, 0.001)
        assertEquals(now - FeeBook.FRESH_MS - 1, fees.lastReadAt("zepto", now))
    }

    @Test
    fun anOlderBillFromThisTimeOfDayBeatsANewerOneFromAnother() {
        val hour = 60L * 60 * 1000
        val day = 24 * hour
        val fees = FeeBook().apply {
            // Yesterday at this hour: a ₹35 late-night surge. Six hours ago: none.
            record(FeeObservation.of("blinkit", bill(244.0, "Handling charge" to 10.0, "Late night fee" to 35.0), now - day)!!)
            record(FeeObservation.of("blinkit", bill(244.0, "Handling charge" to 10.0), now - 6 * hour)!!)
        }
        val est = fees.estimate("blinkit", 244.0, now)!!
        assertEquals(now - day, est.fromMillis)
        assertEquals(45.0, est.charges, 0.001)
        assertFalse(est.fresh)
    }

    @Test
    fun theBookSurvivesItsFile() {
        val fees = book("blinkit" to bill(244.0, "Delivery charge" to 12.0, freeAbove = 299.0))
        val again = FeeBook.parse(fees.toJson())
        assertEquals(fees.all, again.all)
    }

    private fun offer(name: String, price: Double) = Offer(
        name = name, price = price, mrp = null, discountText = null, quantity = Quantity.parse("1 kg"),
        quantityText = "1 kg", etaText = null, inStock = true, canAdd = true, link = null
    )

    private val atta = WantedItem("Atta", "atta", "5 kg", 1, id = 1)
    private val dal = WantedItem("Toor dal", "toor dal", "1 kg", 1, id = 2)

    private fun result() = BasketResult(
        listOf(
            ItemPlan(atta, listOf(ItemOption("zepto", offer("Z atta", 240.0), 1), ItemOption("blinkit", offer("B atta", 244.0), 1)), null),
            ItemPlan(dal, listOf(ItemOption("blinkit", offer("B dal", 150.0), 1), ItemOption("zepto", offer("Z dal", 160.0), 1)), null)
        ),
        listOf("zepto", "blinkit")
    )

    @Test
    fun chargesDecideBetweenOneSiteAndASplit() {
        // Item by item the split is cheapest (240 + 150 = 390), but each site charges ₹30 below ₹299.
        val fees = book(
            "zepto" to bill(249.0, "Delivery Fee" to 30.0, freeAbove = 299.0),
            "blinkit" to bill(244.0, "Delivery charge" to 30.0, freeAbove = 299.0)
        )
        val plans = PlanCalculator.plans(result()) { site, goods -> fees.estimate(site, goods, now) }
        val best = plans.first()
        assertFalse(best.split)
        // All on Blinkit: 244 + 150 = 394, free delivery; all on Zepto: 400; split: 390 + 60.
        assertEquals("blinkit", best.parts.single().providerKey)
        assertEquals(394.0, best.total, 0.001)
        val split = plans.first { it.split }
        assertEquals(450.0, split.total, 0.001)
    }

    @Test
    fun unknownChargesAreMarked() {
        val plans = PlanCalculator.plans(result()) { _, _ -> null }
        assertTrue(plans.none { it.feesKnown })
        // With nothing known the split is cheapest by item price, as before.
        assertTrue(plans.first().split)
    }

    // Tata salt at ₹31 on three sites: the same shelf price, different charges.
    private val salt = WantedItem("Tata salt", "tata salt", "1 kg", 1, id = 3)

    private fun saltResult(recommend: String, zeptoUnsure: String? = null) = BasketResult(
        listOf(
            ItemPlan(
                salt,
                listOf(
                    ItemOption("amazon_now", offer("Tata Salt", 31.0), 1),
                    ItemOption("blinkit", offer("Tata Salt", 31.0), 1),
                    ItemOption("zepto", offer("Tata Salt", 31.0), 1, unconfirmed = zeptoUnsure)
                ),
                null
            )
        ),
        listOf("amazon_now", "blinkit", "zepto"),
        Recommendation(recommend, "Same shelf price")
    )

    private val saltFees = book(
        "amazon_now" to bill(31.0, "Delivery fee" to 30.0),
        "blinkit" to bill(31.0, "Delivery charge" to 25.0, "Handling charge" to 11.0),
        "zepto" to bill(31.0, "Handling Fee" to 13.0)
    )

    private fun saltSwitch(result: BasketResult) =
        PlanCalculator.cheaperThanRecommended(result, PlanCalculator.plans(result) { site, goods -> saltFees.estimate(site, goods, now) })

    @Test
    fun aSiteCheaperWithChargesTakesTheRecommendation() {
        val (better, was) = saltSwitch(saltResult("amazon_now"))!!
        assertEquals("zepto", better.parts.single().providerKey)
        assertEquals(44.0, better.total, 0.001)
        assertEquals("amazon_now", was.parts.single().providerKey)
        assertEquals(61.0, was.total, 0.001)
    }

    @Test
    fun theRecommendationStandsWhenItIsCheapestOrTheCheaperPicksAreUnconfirmed() {
        assertNull(saltSwitch(saltResult("zepto")))
        // Zepto's salt isn't confirmed iodised: Blinkit (₹67) isn't cheaper than Amazon Now (₹61).
        assertNull(saltSwitch(saltResult("amazon_now", zeptoUnsure = "iodised")))
        // Zepto asked to log in this time: Blinkit isn't cheaper than Amazon Now either.
        val asked = saltResult("amazon_now")
        assertNull(PlanCalculator.cheaperThanRecommended(asked, PlanCalculator.plans(asked) { site, goods -> saltFees.estimate(site, goods, now) }, avoid = setOf("zepto")))
        // Charges unknown: nothing to go by.
        val result = saltResult("amazon_now")
        assertNull(PlanCalculator.cheaperThanRecommended(result, PlanCalculator.plans(result) { _, _ -> null }))
    }

    @Test
    fun ofSitesThatComeToTheSameTheNewestBillWins() {
        // Blinkit and Zepto both come to ₹44; Zepto's bill is the newer one.
        val fees = book(
            "amazon_now" to bill(31.0, "Delivery fee" to 30.0),
            "blinkit" to bill(31.0, "Handling charge" to 13.0),
            "zepto" to bill(31.0, "Handling Fee" to 13.0)
        )
        val result = saltResult("amazon_now")
        val (better, _) = PlanCalculator.cheaperThanRecommended(result, PlanCalculator.plans(result) { site, goods -> fees.estimate(site, goods, now) })!!
        assertEquals("zepto", better.parts.single().providerKey)
    }

    @Test
    fun topUpMovesAreItemsBoughtElsewhereThatTheSiteSells() {
        val split = PlanCalculator.plans(result()) { _, _ -> null }.first { it.split }
        val moves = PlanCalculator.topUpMoves("zepto", split, result())
        assertEquals(listOf("Toor dal"), moves.map { it.first.name })
        assertEquals(160.0, moves.single().second.cost, 0.001)
    }
}
