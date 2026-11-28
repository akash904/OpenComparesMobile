package com.opencompares.android.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenHistoryTest {

    private val amazon = SCREEN_FULL + "amazon"
    private val flipkart = SCREEN_FULL + "flipkart"

    /** Moves through [screens] from the chat and returns the steps Back would go through. */
    private fun walk(vararg screens: String): List<String> {
        var stack = emptyList<String>()
        var at = SCREEN_CHAT
        for (s in screens) {
            stack = backStackAfter(stack, at, s)
            at = s
        }
        return stack
    }

    @Test
    fun gridGoesBackToTheChat() {
        assertEquals(listOf(SCREEN_CHAT), walk(SCREEN_GRID))
    }

    @Test
    fun aSiteOpenedFromTheGridGoesBackToTheGridThenTheChat() {
        assertEquals(listOf(SCREEN_CHAT, SCREEN_GRID), walk(SCREEN_GRID, amazon))
    }

    @Test
    fun aSiteOpenedFromTheChatGoesStraightBackToTheChat() {
        // Opening a product or a cart from the chat shows its site full screen.
        assertEquals(listOf(SCREEN_CHAT), walk(amazon))
    }

    @Test
    fun leavingFullScreenForTheGridDoesNotPileUpSteps() {
        assertEquals(listOf(SCREEN_CHAT), walk(SCREEN_GRID, amazon, SCREEN_GRID))
    }

    @Test
    fun reachingTheChatClearsTheHistory() {
        assertEquals(emptyList<String>(), walk(SCREEN_GRID, amazon, SCREEN_CHAT))
    }

    @Test
    fun switchingSitesFullScreenKeepsEachStep() {
        assertEquals(listOf(SCREEN_CHAT, SCREEN_GRID, amazon), walk(SCREEN_GRID, amazon, flipkart))
    }
}
