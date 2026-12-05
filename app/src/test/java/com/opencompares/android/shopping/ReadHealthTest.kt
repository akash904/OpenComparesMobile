package com.opencompares.android.shopping

import com.opencompares.android.prices.Offer
import com.opencompares.android.prices.PageOffers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReadHealthTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun offer(name: String, price: Double) = Offer(name, price, null, null, null, null, null, true, true, null)

    private fun page(offers: List<Offer>, prices: Int = offers.size, text: Int = 5000, login: Boolean = false, otherStore: Int = 0) =
        PageOffers("zepto", "https://www.zepto.com/search?query=milk", "Zepto", offers, prices, login, 0L, textLength = text, otherStore = otherStore)

    private val goodOffers = listOf(offer("Amul Taaza Milk 500 ml", 28.0), offer("Mother Dairy Toned Milk 1 l", 56.0), offer("Nandini Milk", 25.0), offer("Akshayakalpa Milk", 60.0))

    @Test
    fun aPageWithProductsIsFine() {
        assertNull(ReadChecks.search(page(goodOffers)))
    }

    @Test
    fun aPageWithNothingAndFewPricesReallyHasNothing() {
        assertNull(ReadChecks.search(page(emptyList(), prices = 1)))
    }

    @Test
    fun manyPricesButNoProductsMeansTheReaderMissedThem() {
        assertEquals("prices_no_products", ReadChecks.search(page(emptyList(), prices = 14))?.code)
    }

    @Test
    fun aBlankPageIsSaidApart() {
        assertEquals("blank", ReadChecks.search(page(emptyList(), prices = 0, text = 40))?.code)
        // An older script that didn't count the page's text says nothing about it.
        assertNull(ReadChecks.search(page(emptyList(), prices = 0, text = -1)))
    }

    @Test
    fun wallsAndTheOtherStoreAreNotTheReadersFault() {
        assertNull(ReadChecks.search(page(emptyList(), prices = 20, login = true)))
        assertNull(ReadChecks.search(page(emptyList(), prices = 20, otherStore = 9)))
    }

    @Test
    fun namesThatArePricesOrSizesAreMisread() {
        val junk = listOf(offer("₹28", 28.0), offer("500 ml", 30.0), offer("12", 12.0), offer("Amul Milk", 28.0))
        assertEquals("junk_names", ReadChecks.search(page(junk))?.code)
        assertEquals(true, ReadChecks.junkName("₹1,299"))
        assertEquals(true, ReadChecks.junkName("2 x 1"))
        assertEquals(false, ReadChecks.junkName("Lay's Classic Salted 52 g"))
    }

    @Test
    fun oneSharedPriceForManyProductsIsMisread() {
        val same = (1..6).map { offer("Product number $it", 99.0) }
        assertEquals("one_price", ReadChecks.search(page(same))?.code)
    }

    @Test
    fun realBillsAddUpAndBrokenOnesDont() {
        // Bills read from the phone (see CartTest): each line adds up to the amount to pay.
        val flipkart = Bill(listOf(BillLine("Selling Price", 1862.0), BillLine("Fees", 41.0), BillLine("Discounts", -219.0)), 1684.0, null)
        val blinkit = Bill(listOf(BillLine("Items total", 37.0), BillLine("Delivery charge", 35.0), BillLine("Handling charge", 10.0), BillLine("Small cart charge", 25.0)), 107.0, null)
        assertNull(ReadChecks.bill(flipkart))
        assertNull(ReadChecks.bill(blinkit))
        // A charge the reader missed.
        val missed = Bill(listOf(BillLine("Items total", 37.0), BillLine("Delivery charge", 35.0)), 107.0, null)
        assertEquals("bill_sum", ReadChecks.bill(missed)?.code)
        assertEquals("no_item_total", ReadChecks.bill(Bill(listOf(BillLine("Delivery", 30.0)), 30.0, null))?.code)
    }

    @Test
    fun cartLinesMustAddUpToTheBill() {
        val bill = Bill(listOf(BillLine("Item total", 120.0), BillLine("Delivery", 30.0)), 150.0, null)
        val right = CartContents("zepto", listOf(CartLine("Milk", 2, 30.0, null, null, null, ""), CartLine("Bread", 1, 60.0, null, null, null, "")), bill, 0L)
        assertNull(ReadChecks.cart(right))
        // A line of the cart was missed.
        val missed = right.copy(lines = right.lines.take(1))
        assertEquals("lines_vs_bill", ReadChecks.cart(missed)?.code)
        // Without the bill nothing can be told.
        assertNull(ReadChecks.cart(missed.copy(bill = null)))
    }

    @Test
    fun aSiteIsInTroubleUntilThatKindOfReadWorksAgain() {
        val health = SiteHealth()
        val now = 1_000_000_000L
        health.note(ReadOutcome("zepto", ReadKind.Search, now, ReadIssue("prices_no_products", "showed prices")))
        health.note(ReadOutcome("zepto", ReadKind.Bill, now + 1, null))
        assertEquals("prices_no_products", health.trouble("zepto", now + 2)?.issue?.code)
        health.note(ReadOutcome("zepto", ReadKind.Search, now + 3, null))
        assertNull(health.trouble("zepto", now + 4))
        // An old failure no longer counts.
        health.note(ReadOutcome("blinkit", ReadKind.Cart, now, ReadIssue("lines_vs_bill", "lines")))
        assertNull(health.trouble("blinkit", now + SiteHealth.TROUBLE_MS + 1))
    }

    @Test
    fun healthIsKeptAndAReportHasNoPersonalDetails() {
        val file = folder.newFile("health.json")
        val health = SiteHealth(file)
        val page = page(emptyList(), prices = 14).copy(probe = listOf("span.price < div.card[testid]"))
        health.note(ReadOutcome("zepto", ReadKind.Search, 5L, ReadChecks.search(page), SiteHealth.searchDetail("milk", page)))
        file.writeText(health.toJson())

        val again = SiteHealth(file)
        assertNotNull(again.trouble("zepto", 10L))
        val report = again.report("zepto", "Zepto", "1.7.2", "13")
        assert("prices_no_products" in report) { report }
        assert("span.price < div.card[testid]" in report) { report }
        assert("www.zepto.com/search" in report) { report }
        // The search address's query string isn't in it, only the words searched.
        assert("?query" !in report) { report }
    }
}
