package com.opencompares.android.ui

import com.opencompares.android.shopping.SiteActivity
import com.opencompares.android.shopping.SiteActivity.State
import org.junit.Assert.assertEquals
import org.junit.Test

class MiniPlayerTest {

    private fun site(key: String, state: State) = BoardSite(key, key, SiteActivity("step", state))

    @Test
    fun staysOnASiteWhileItWorksThenMovesOn() {
        val working = listOf(site("blinkit", State.Working), site("zepto", State.Working))
        assertEquals("blinkit", followSite(working, null).key)
        assertEquals("zepto", followSite(working, "zepto").key)
        // Zepto done: on to the next site still working.
        val zeptoDone = listOf(site("blinkit", State.Working), site("zepto", State.Done))
        assertEquals("blinkit", followSite(zeptoDone, "zepto").key)
    }

    @Test
    fun aSiteThatNeedsTheShopperComesFirst() {
        val sites = listOf(site("blinkit", State.Working), site("amazon", State.NeedsYou))
        assertEquals("amazon", followSite(sites, null).key)
    }

    @Test
    fun allDoneKeepsTheLastSiteShown() {
        val sites = listOf(site("blinkit", State.Done), site("zepto", State.Done))
        assertEquals("zepto", followSite(sites, "zepto").key)
        assertEquals("blinkit", followSite(sites, null).key)
    }
}
