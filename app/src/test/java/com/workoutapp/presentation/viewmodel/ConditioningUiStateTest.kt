package com.workoutapp.presentation.viewmodel

import com.workoutapp.domain.model.Exercise
import com.workoutapp.domain.model.MuscleGroup
import com.workoutapp.domain.model.WorkoutExercise
import com.workoutapp.domain.model.WorkoutFormat
import com.workoutapp.domain.model.WorkoutType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConditioningUiStateTest {
    private val stations = List(4) {
        WorkoutExercise("$it", "w", Exercise("$it", "$it", listOf(MuscleGroup.CHEST), "Bodyweight", WorkoutType.PULL), emptyList())
    }

    @Test fun `an AMRAP saves the rounds that were logged`() {
        val state = ConditioningUiState(format = WorkoutFormat.AMRAP, exercises = stations, elapsedSeconds = 900)
        assertEquals(0, state.finishedRounds)
        assertEquals(3, state.copy(rounds = 3).finishedRounds)
    }

    @Test fun `an EMOM saves the rounds the clock got through, not the planned ones`() {
        val state = ConditioningUiState(format = WorkoutFormat.EMOM, exercises = stations)
        assertEquals(0, state.copy(elapsedSeconds = 4 * 60 - 1).finishedRounds)
        assertEquals(1, state.copy(elapsedSeconds = 4 * 60).finishedRounds)
        assertEquals(5, state.copy(elapsedSeconds = 20 * 60).finishedRounds)
    }

    @Test fun `an EMOM without stations has no rounds`() =
        assertNull(ConditioningUiState(format = WorkoutFormat.EMOM, elapsedSeconds = 600).finishedRounds)

    @Test fun `time is up exactly at the planned duration`() {
        val state = ConditioningUiState(format = WorkoutFormat.AMRAP, durationMinutes = 15)
        assertFalse(state.copy(elapsedSeconds = 15 * 60 - 1).timeIsUp)
        assertTrue(state.copy(elapsedSeconds = 15 * 60).timeIsUp)
    }

    @Test fun `history gets the minutes that were done, not the planned ones`() {
        val state = ConditioningUiState(format = WorkoutFormat.EMOM, exercises = stations, durationMinutes = 20)
        assertEquals(4, state.copy(elapsedSeconds = 4 * 60 + 10).minutesDone)
        assertEquals("nearest minute", 20, state.copy(elapsedSeconds = 19 * 60 + 40).minutesDone)
        assertEquals(20, state.copy(elapsedSeconds = 20 * 60).minutesDone)
        assertEquals("never zero", 1, state.copy(elapsedSeconds = 5).minutesDone)
    }
}
