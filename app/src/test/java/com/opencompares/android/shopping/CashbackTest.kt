package com.opencompares.android.shopping

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CashbackTest {

    // Read from the Amazon.in and Zepto cart pages on 2026-11-30.
    @Test
    fun amazonsUnlockedCashbackAndHowToPay() {
        val c = Cashback.parse("₹10 cashback unlocked! Pay with Amazon Pay Balance")
        assertEquals(10.0, c.amount!!, 0.0)
        assertTrue(c.unlocked)
        assertFalse(c.upTo)
        assertEquals("Amazon Pay Balance", c.payWith)
    }

    @Test
    fun anOfferForMoreItemsIsNoAmountOnThisOrder() {
        val c = Cashback.parse("₹30 back for every additional item.")
        assertNull(c.amount)
        assertNull(c.payWith)
    }

    @Test
    fun zeptosUpToOfferWithAnApp() {
        val c = Cashback.parse("Get upto ₹75 instant cashback with BHIM App")
        assertEquals(75.0, c.amount!!, 0.0)
        assertTrue(c.upTo)
        assertFalse(c.unlocked)
        assertEquals("BHIM App", c.payWith)
    }

    // Read from the Amazon Now cart page on 2026-11-30, with ₹515.70 of butter in it: the amount
    // stands beside the text, and the bill reader joins them.
    @Test
    fun amazonNowsWalletCashbackIsSure() {
        val c = Cashback.parse("Cashback on orders above ₹498 will be credited to your Amazon Pay Wallet: ₹50")
        assertEquals(50.0, c.amount!!, 0.0)
        assertEquals(498.0, c.above!!, 0.0)
        assertTrue(c.unlocked)
        assertNull(c.payWith)
        assertTrue(c.certain)
    }

    @Test
    fun theBannerNamesWhoGetsItNotHowToPay() {
        val c = Cashback.parse("Get ₹50 back on ₹500 with Prime")
        assertEquals(50.0, c.amount!!, 0.0)
        assertEquals(500.0, c.above!!, 0.0)
        assertNull(c.payWith)
        // Not on a cart yet: nothing is sure.
        assertFalse(c.certain)
    }

    @Test
    fun offersThatNeedAWayToPayAreNotSure() {
        assertFalse(Cashback.parse("₹10 cashback unlocked! Pay with Amazon Pay Balance").certain)
        assertFalse(Cashback.parse("Get upto ₹75 instant cashback with BHIM App").certain)
    }

    @Test
    fun sureCashbackComesOffWhatTheOrderCosts() {
        val bill = BillParser.parse(JSONObject("""{"found":true,"rows":[{"label":"Items total","amount":515.7},
            {"label":"Handling fee","amount":0},{"label":"Delivery fee","amount":0}],"toPay":515.7,"freeDeliveryAbove":99,
            "cashback":["Cashback on orders above ₹498 will be credited to your Amazon Pay Wallet: ₹50"]}"""))!!
        assertEquals(515.7, bill.toPay, 0.0)
        assertEquals(50.0, bill.certainCashback, 0.0)
        assertEquals(465.7, bill.afterCashback, 0.001)
        // Cashback isn't a charge.
        assertEquals(0.0, bill.extra!!, 0.001)
        assertEquals(0.0, Bill(bill.lines, 365.0, null, listOf(Cashback.parse("₹10 cashback unlocked! Pay with Amazon Pay Balance"))).certainCashback, 0.0)
    }

    @Test
    fun theFeeBookCountsCashbackOnBigEnoughOrders() {
        val bill = BillParser.parse(JSONObject("""{"found":true,"rows":[{"label":"Items total","amount":515.7},
            {"label":"Handling fee","amount":0}],"toPay":515.7,
            "cashback":["Cashback on orders above ₹498 will be credited to your Amazon Pay Wallet: ₹50"]}"""))!!
        val now = 1_000_000_000L
        val book = FeeBook()
        book.record(FeeObservation.of("amazon_now", bill, now)!!)
        // It survives being kept.
        val kept = FeeBook.parse(book.toJson())
        val big = kept.estimate("amazon_now", 600.0, now)!!
        assertEquals(50.0, big.cashback, 0.0)
        assertEquals(550.0, big.total, 0.001)
        assertNull(big.shortOfCashback)
        val small = kept.estimate("amazon_now", 460.0, now)!!
        assertEquals(0.0, small.cashback, 0.0)
        assertEquals(38.0, small.shortOfCashback!!, 0.001)
        assertEquals(460.0, small.total, 0.001)
    }

    @Test
    fun theBillReaderSendsOffersApartFromTheBill() {
        val bill = BillParser.parse(JSONObject("""{"found":true,"rows":[{"label":"Items","amount":360},
            {"label":"Marketplace Fee","amount":5}],"toPay":365,"freeDeliveryAbove":null,
            "cashback":["₹10 cashback unlocked! Pay with Amazon Pay Balance","₹30 back for every additional item."]}"""))!!
        assertEquals(365.0, bill.toPay, 0.0)
        assertEquals(2, bill.cashback.size)
        // Cashback doesn't change the charges or what the bill comes to.
        assertEquals(5.0, bill.extra!!, 0.0)
        assertNull(ReadChecks.bill(bill))
        // A bill read before offers were read has none.
        assertTrue(BillParser.parse(JSONObject("""{"found":true,"rows":[{"label":"Items","amount":10}],"toPay":10}"""))!!.cashback.isEmpty())
    }
}
