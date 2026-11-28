package com.opencompares.android.web

import com.opencompares.android.web.AppLinks.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLinksTest {

    @Test
    fun paymentLinksAreKnown() {
        assertEquals(Kind.Payment, AppLinks.kind("upi://pay?pa=merchant@okaxis&am=189.00&cu=INR"))
        assertEquals(Kind.Payment, AppLinks.kind("tez://upi/pay?pa=x"))
        assertEquals(Kind.Payment, AppLinks.kind("phonepe://pay?pa=x"))
        // Google Pay named in an intent link, by package or by the upi scheme it opens.
        assertEquals(Kind.Payment, AppLinks.kind("intent://pay?pa=x#Intent;scheme=upi;package=com.google.android.apps.nbu.paisa.user;end"))
        assertEquals(Kind.Payment, AppLinks.kind("intent://pay?pa=x#Intent;scheme=upi;end"))
    }

    @Test
    fun webPagesAndOtherAppLinks() {
        assertEquals(Kind.Web, AppLinks.kind("https://www.amazon.in/dp/B0CZTWY2SW"))
        assertEquals(Kind.Web, AppLinks.kind("about:blank"))
        assertEquals(Kind.App, AppLinks.kind("intent://www.flipkart.com/#Intent;scheme=https;package=com.flipkart.android;end"))
        assertEquals(Kind.App, AppLinks.kind("market://details?id=in.amazon.mShop.android.shopping"))
    }

    @Test
    fun onlyTheShoppersTouchOpensAnApp() {
        // Payment: a tap, or a touch just before (the site sends the link from a script after Pay).
        assertTrue(AppLinks.mayOpen(Kind.Payment, tapped = false, touchedJustNow = true))
        assertTrue(AppLinks.mayOpen(Kind.Payment, tapped = true, touchedJustNow = false))
        assertFalse(AppLinks.mayOpen(Kind.Payment, tapped = false, touchedJustNow = false))
        // "Open in app" links pushed by a page open nothing unless tapped.
        assertFalse(AppLinks.mayOpen(Kind.App, tapped = false, touchedJustNow = true))
        assertTrue(AppLinks.mayOpen(Kind.App, tapped = true, touchedJustNow = false))
        assertFalse(AppLinks.mayOpen(Kind.Web, tapped = true, touchedJustNow = true))
    }

    @Test
    fun anIntentLinksWebFallback() {
        assertEquals(
            "https://www.flipkart.com/p/itm1",
            AppLinks.fallbackUrl("intent://p/itm1#Intent;scheme=flipkart;package=com.flipkart.android;S.browser_fallback_url=https%3A%2F%2Fwww.flipkart.com%2Fp%2Fitm1;end")
        )
        assertNull(AppLinks.fallbackUrl("intent://x#Intent;S.browser_fallback_url=javascript%3Aalert(1);end"))
        assertNull(AppLinks.fallbackUrl("upi://pay?pa=x"))
    }
}
