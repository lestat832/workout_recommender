package com.workoutapp.domain.usecase

import com.workoutapp.domain.model.Exercise
import com.workoutapp.domain.model.ExerciseCategory
import com.workoutapp.domain.model.MuscleGroup
import com.workoutapp.domain.model.WorkoutType
import org.junit.Assert.assertEquals
import org.junit.Test

class StrengthSlotTest {

    private fun exercise(id: String, category: ExerciseCategory, vararg muscles: MuscleGroup) = Exercise(
        id = id,
        name = id,
        muscleGroups = muscles.toList(),
        equipment = "Machine",
        category = WorkoutType.PULL,
        exerciseCategory = category
    )

    private val hamstringCurl =
        exercise("custom_lmu_lying_hamstring_curl", ExerciseCategory.STRENGTH_LEGS, MuscleGroup.LEGS)
    private val legPress = exercise("leg_press", ExerciseCategory.STRENGTH_LEGS, MuscleGroup.LEGS)
    private val goodMorning =
        exercise("v2_79", ExerciseCategory.STRENGTH_LEGS, MuscleGroup.BACK, MuscleGroup.LEGS)
    private val curl = exercise("curl", ExerciseCategory.STRENGTH_PULL, MuscleGroup.BICEP)

    @Test
    fun `anchor keeps to the curated list when only one curated leg is available`() {
        assertEquals(listOf(hamstringCurl), eligibleForSlot("LEGS", listOf(legPress, hamstringCurl)))
    }

    @Test
    fun `anchor falls back to any leg when no curated leg is available`() {
        assertEquals(listOf(legPress), eligibleForSlot("LEGS", listOf(legPress)))
    }

    @Test
    fun `finisher drops uncurated legs even when legs are not the first muscle`() {
        assertEquals(
            listOf(hamstringCurl, curl),
            eligibleForSlot("PULL_FINISHER", listOf(goodMorning, legPress, hamstringCurl, curl))
        )
    }

    @Test
    fun `back slot still offers deadlift variants`() {
        assertEquals(listOf(goodMorning), eligibleForSlot("BACK", listOf(goodMorning)))
    }
}
