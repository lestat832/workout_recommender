package com.workoutapp.presentation.viewmodel

import com.workoutapp.domain.model.Exercise
import com.workoutapp.domain.model.MuscleGroup
import com.workoutapp.domain.model.WorkoutType
import com.workoutapp.domain.usecase.FullBody
import org.junit.Assert.assertEquals
import org.junit.Test

class AddableExercisesTest {
    private fun ex(id: String) = Exercise(id, id, listOf(MuscleGroup.CORE), "Bodyweight", WorkoutType.PULL)
    private val all = listOf(ex("curl"), ex("raise"), ex("off"), ex(FullBody.BACK_RAISES), ex(FullBody.SIT_UPS))
    private val on = all.map { it.id } - "off"

    private fun addable(current: List<String> = emptyList(), recent: List<String> = emptyList()) =
        addableExercises(all, on, current, recent).map { it.id }

    @Test fun `hides what is switched off, in the workout or done in the last week`() =
        assertEquals(listOf(FullBody.BACK_RAISES, FullBody.SIT_UPS), addable(current = listOf("curl"), recent = listOf("raise")))

    @Test fun `core that was removed can come back although it was done this week`() {
        val recent = listOf("curl", "raise") + FullBody.CORE_IDS
        assertEquals(FullBody.CORE_IDS, addable(recent = recent))
        assertEquals("but not twice", listOf(FullBody.SIT_UPS), addable(current = listOf(FullBody.BACK_RAISES), recent = recent))
    }
}
