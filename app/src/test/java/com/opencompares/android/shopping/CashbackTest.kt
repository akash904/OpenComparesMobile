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
