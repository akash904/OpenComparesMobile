package com.opencompares.android.shopping

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SharedProductTest {

    @Test
    fun aNameAndALinkFromBlinkit() {
        val s = SharedProduct.parse("Hey! Check out Amul Salted Butter (500 g) on Blinkit https://blinkit.com/prn/amul-salted-butter/prid/160")!!
        assertEquals("blinkit", s.site)
        assertEquals("https://blinkit.com/prn/amul-salted-butter/prid/160", s.url)
        assertEquals("Amul Salted Butter (500 g)", s.name)
    }

    @Test
    fun onlyALinkGivesTheLinksWords() {
        val z = SharedProduct.parse("https://www.zepto.com/pn/amul-salted-butter/pvid/7f3c2b1a")!!
        assertEquals("zepto", z.site)
        assertEquals("Amul salted butter", z.name)
        val a = SharedProduct.parse("https://www.amazon.in/Amul-Pasteurised-Butter-500g/dp/B07H5FSY2J?ref=x")!!
        assertEquals("amazon", a.site)
        assertEquals("Amul Pasteurised Butter 500g", a.name)
        val f = SharedProduct.parse("https://www.flipkart.com/amul-butter-500-g/p/itm123abc?pid=X&marketplace=HYPERLOCAL")!!
        assertEquals("flipkart_minutes", f.site)
        assertEquals("Amul butter 500 g", f.name)
    }

    @Test
    fun shortLinksKnowTheSiteButNotTheName() {
        val a = SharedProduct.parse("https://amzn.in/d/5xYz8Qw")!!
        assertEquals("amazon", a.site)
        assertNull(a.name)
        assertEquals("flipkart", SharedProduct.parse("Look at this https://dl.flipkart.com/s/abcd12")!!.site)
    }

    @Test
    fun amazonsTitleComesFirstAndThePriceIsDropped() {
        val s = SharedProduct.parse("Amul Pasteurised Butter, 500g at ₹285 https://amzn.in/d/5xYz8Qw", subject = null)!!
        assertEquals("Amul Pasteurised Butter, 500g", s.name)
        assertEquals("amazon_now", SharedProduct.parse("https://www.amazon.in/tez/browse/product/B0ABC?x=1")!!.site)
    }

    @Test
    fun instamartAndUnknownSites() {
        assertEquals("instamart", SharedProduct.parse("https://www.swiggy.com/instamart/item/ABC123")!!.site)
        val other = SharedProduct.parse("Fresh Paneer 200 g https://example.com/x")!!
        assertNull(other.site)
        assertEquals("Fresh Paneer 200 g", other.name)
        assertNull(SharedProduct.parse("   "))
    }

    @Test
    fun namesThatStartLikeGreetingsStayWhole() {
        assertEquals("Himalaya Neem Face Wash", SharedProduct.parse("Himalaya Neem Face Wash https://blinkit.com/prn/x/prid/1")!!.name)
        assertEquals("Getz Pro Toothbrush", SharedProduct.parse("Getz Pro Toothbrush https://blinkit.com/prn/x/prid/2")!!.name)
    }
}
