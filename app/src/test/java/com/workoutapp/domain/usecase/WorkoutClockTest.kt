package com.workoutapp.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Test

class WorkoutClockTest {
    private val started = WorkoutClock().resume(now = 10_000)

    @Test fun `follows real time, however late it is asked`() {
        assertEquals(0, started.seconds(10_000))
        assertEquals(0, started.seconds(10_999))
        assertEquals(1, started.seconds(11_000))
        assertEquals("the app was away for five minutes", 301, started.seconds(311_500))
    }

    @Test fun `a pause does not count, and parts of a second are kept`() {
        val paused = started.pause(now = 12_600)
        assertEquals(2, paused.seconds(99_000))
        val again = paused.resume(now = 100_000)
        assertEquals(2, again.seconds(100_399))
        assertEquals(3, again.seconds(100_400))
    }

    @Test fun `pausing or resuming twice changes nothing`() {
        val paused = started.pause(12_600)
        assertEquals(paused, paused.pause(50_000))
        assertEquals(started, started.resume(50_000))
    }

    @Test fun `says how long until the next second`() {
        assertEquals(1000L, started.msToNextSecond(10_000))
        assertEquals(1L, started.msToNextSecond(10_999))
        assertEquals(500L, started.msToNextSecond(311_500))
    }
}
