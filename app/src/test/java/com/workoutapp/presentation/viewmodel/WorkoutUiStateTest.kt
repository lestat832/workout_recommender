package com.workoutapp.presentation.viewmodel

import com.workoutapp.domain.model.*
import com.workoutapp.domain.model.Set as WorkoutSet
import com.workoutapp.domain.usecase.RestTimer
import org.junit.Assert.*
import org.junit.Test

class WorkoutUiStateTest {
    private fun ex(id: String, vararg completed: Boolean) = WorkoutExercise(
        id, "w", Exercise(id, id, listOf(MuscleGroup.CHEST), "Barbell", WorkoutType.PUSH),
        completed.map { WorkoutSet(8, 100f, it) }
    )

    @Test fun `prefilled sets are not progress`() {
        val state = WorkoutUiState(exercises = listOf(ex("a", false, false)))
        assertFalse(state.hasLoggedSets)
        assertTrue(state.copy(edited = true).hasLoggedSets)
        assertTrue(state.copy(restored = true).hasLoggedSets)
        assertTrue(state.copy(exercises = listOf(ex("a", true, false))).hasLoggedSets)
    }

    @Test fun `the first unfinished exercise and set are current`() {
        val state = WorkoutUiState(exercises = listOf(ex("a", true, true), ex("b", true, false)))
        assertEquals("b", state.activeExercise?.id)
        assertEquals(1, state.currentSetIndex)
        assertEquals(-1, state.copy(activeExerciseId = "a").currentSetIndex)
        assertEquals("b", state.copy(activeExerciseId = "removed").activeExercise?.id)
    }

    @Test fun `only a finished set can be fixed`() {
        val state = WorkoutUiState(exercises = listOf(ex("a", true, false, false)))
        assertEquals(0, state.copy(fixingIndex = 0).currentSetIndex)
        assertEquals(1, state.copy(fixingIndex = 2).currentSetIndex)
        assertEquals(1, state.copy(fixingIndex = 9).currentSetIndex)
    }

    @Test fun `a rest ends with its own exercise only`() {
        val rest = RestTimer.start(90, 0L)
        val state = WorkoutUiState(exercises = listOf(ex("a", true, false), ex("b", false)), activeExerciseId = "a", rest = rest)
        assertNull(state.restWithout("a"))
        assertEquals(rest, state.restWithout("b"))
    }

    @Test fun `sets beyond the plan are working sets`() {
        val plan = WorkoutPrescription(listOf(SetPrescription(SetType.WARMUP, 10, 12)), "", LoadingPattern.FLAT)
        val state = WorkoutUiState(exercises = listOf(ex("a", false, false)), prescriptions = mapOf("a" to plan))
        assertEquals(SetType.WARMUP, state.typeOf("a", 0))
        assertEquals(SetType.WORKING, state.typeOf("a", 1))
    }
}
