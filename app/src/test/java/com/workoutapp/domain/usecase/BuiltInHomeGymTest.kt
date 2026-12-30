package com.workoutapp.domain.usecase

import com.workoutapp.domain.model.Gym
import com.workoutapp.domain.model.GymWorkoutStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BuiltInHomeGymTest {

    private val custom = Gym(1, "Home Gym", listOf("Barbell"), workoutStyle = GymWorkoutStyle.STRENGTH)
    private val builtIn = Gym(2, "Home Gym", listOf("Dumbbell"), workoutStyle = GymWorkoutStyle.CONDITIONING)
    private val other = Gym(3, "Garage", listOf("Dumbbell"), workoutStyle = GymWorkoutStyle.CONDITIONING)

    @Test
    fun `skips a strength gym that shares the name`() {
        assertEquals(builtIn, listOf(custom, builtIn, other).builtInHomeGym())
    }

    @Test
    fun `finds nothing when only a customized gym has the name`() {
        assertNull(listOf(custom, other).builtInHomeGym())
    }
}
