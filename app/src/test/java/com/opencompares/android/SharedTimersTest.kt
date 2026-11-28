package com.opencompares.android

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedTimersTest {

    @Test
    fun theOnlyScreenGoingIdlePausesTimers() {
        val timers = SharedTimers()
        val screen = Any()
        timers.live(screen)
        assertTrue(timers.idle(screen))
    }

    @Test
    fun aScreenBehindTheVisibleOneDoesNotPauseTimers() {
        // A second copy of the screen opens on top; the first one then goes out of sight.
        val timers = SharedTimers()
        val first = Any()
        val second = Any()
        timers.live(first)
        timers.live(second)
        assertFalse(timers.idle(first))
    }

    @Test
    fun timersPauseOnceEveryScreenIsIdle() {
        val timers = SharedTimers()
        val first = Any()
        val second = Any()
        timers.live(first)
        timers.live(second)
        timers.idle(first)
        assertTrue(timers.idle(second))
    }

    @Test
    fun goingIdleTwiceIsHarmless() {
        val timers = SharedTimers()
        val first = Any()
        val second = Any()
        timers.live(first)
        timers.live(second)
        timers.idle(first)
        assertFalse(timers.idle(first))
    }
}
