package com.workoutapp.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the profile learns from the last three sessions, newest first. */
class UsualWeightTest {
    @Test fun `one lighter week does not lower the weight`() {
        assertEquals(100f, usualWeight(listOf(80f, 100f, 100f)))
        assertEquals(100f, usualWeight(listOf(100f, 80f, 100f)))
        assertEquals(100f, usualWeight(listOf(100f, 100f, 80f)))
    }

    @Test fun `a new weight counts once it was lifted twice`() {
        assertEquals(105f, usualWeight(listOf(105f, 105f, 100f)))
        assertEquals(100f, usualWeight(listOf(105f, 100f, 100f)))
    }

    @Test fun `with one or two sessions the newest counts most`() {
        assertNull(usualWeight(emptyList()))
        assertEquals(95f, usualWeight(listOf(95f)))
        assertEquals(96f, usualWeight(listOf(100f, 90f))!!, 0.001f)
    }

    @Test fun `one week with a set fewer does not lower the set count`() {
        assertEquals(4, usualSetCount(listOf(3, 4, 4)))
        assertEquals(4, usualSetCount(listOf(4, 3, 4)))
        assertEquals("of two, the larger", 4, usualSetCount(listOf(3, 4)))
        assertEquals(3, usualSetCount(listOf(3)))
    }

    @Test fun `the set count stays between 2 and 6`() {
        assertEquals(2, usualSetCount(listOf(1)))
        assertEquals(2, usualSetCount(listOf(0, 1, 1)))
        assertEquals(6, usualSetCount(listOf(9, 8, 8)))
    }

    @Test fun `recovery workouts teach nothing, however many there were`() {
        val recovery = listOf("r1", "r2")
        val sessions = listOf("r2" to 80f, "a" to 100f, "r1" to 80f, "b" to 100f, "c" to 95f)
        val learned = withoutRecovery(sessions) { it.first in recovery }
        assertEquals(listOf("a", "b", "c"), learned.map { it.first })
        assertEquals(100f, usualWeight(learned.map { it.second }))
    }

    @Test fun `with nothing but recovery workouts those have to do`() =
        assertEquals(listOf("r1"), withoutRecovery(listOf("r1")) { true })
}
