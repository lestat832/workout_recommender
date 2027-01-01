package com.workoutapp.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Test

class EmomClockTest {
    @Test fun `starts on the first station with a full minute`() =
        assertEquals(EmomPosition(0, 1, 5, 60), emomPosition(0, 20, 4))

    @Test fun `counts down inside the minute`() =
        assertEquals(EmomPosition(2, 2, 5, 38), emomPosition(6 * 60 + 22, 20, 4))

    @Test fun `moves on exactly at the minute`() {
        assertEquals(EmomPosition(0, 1, 5, 1), emomPosition(59, 20, 4))
        assertEquals(EmomPosition(1, 1, 5, 60), emomPosition(60, 20, 4))
    }

    @Test fun `stays on the last station when time is up`() =
        assertEquals(EmomPosition(3, 5, 5, 0), emomPosition(20 * 60, 20, 4))

    @Test fun `no stations does not crash`() =
        assertEquals(EmomPosition(0, 1, 1, 0), emomPosition(10, 20, 0))

    @Test fun `what comes next stops at the last minute`() {
        assertEquals(listOf(1, 2, 3), stationsAfter(0, 20, 4))
        assertEquals(listOf(3, 0, 1), stationsAfter(2 * 60, 20, 4))
        assertEquals(listOf(3), stationsAfter(18 * 60, 20, 4))
        assertEquals(emptyList<Int>(), stationsAfter(19 * 60, 20, 4))
        assertEquals(emptyList<Int>(), stationsAfter(20 * 60, 20, 4))
        assertEquals(emptyList<Int>(), stationsAfter(0, 20, 0))
    }

    @Test fun `clock text pads`() = assertEquals("08:05", clockText(485))
}
