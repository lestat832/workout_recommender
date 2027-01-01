package com.workoutapp.presentation.ui.workout

import com.workoutapp.domain.model.*
import com.workoutapp.domain.model.Set as WorkoutSet
import com.workoutapp.domain.usecase.StrengthSetPrescriber
import com.workoutapp.domain.usecase.isLoadedLift
import com.workoutapp.presentation.viewmodel.WorkoutUiState
import org.junit.Assert.*
import org.junit.Test

class StrengthSessionTextTest {
    private fun ex(equipment: String, sets: Int = 5) = WorkoutExercise(
        "a", "w", Exercise("a", "a", listOf(MuscleGroup.CHEST), equipment, WorkoutType.PUSH), List(sets) { WorkoutSet(8, 100f) }
    )

    @Test fun `working sets are counted without the warm-up and ramp`() {
        val types = listOf(SetType.WARMUP, SetType.RAMP, SetType.WORKING, SetType.WORKING)
        val plan = WorkoutPrescription(types.map { SetPrescription(it, 8, 8) }, "", LoadingPattern.RAMP_AND_HOLD)
        val exercise = ex("Barbell") // One set more than the plan, as after Add set.
        val state = WorkoutUiState(exercises = listOf(exercise), prescriptions = mapOf("a" to plan))
        assertEquals(listOf("Warm-up", "Ramp", "Set 1", "Set 2", "Set 3"), (0..4).map { setLabel(state, exercise, it) })
        assertEquals(
            listOf("Warm-up", "Ramp", "Set 1 of 3", "Set 2 of 3", "Set 3 of 3"), (0..4).map { setLabelOfTotal(state, exercise, it) }
        )
    }

    @Test fun `a set without a weight never claims 0 lb`() {
        assertEquals("52.5 lb × 8", setText(ex("Barbell"), WorkoutSet(8, 52.5f)))
        assertEquals("Body × 8", setText(ex("Bodyweight"), WorkoutSet(8, 0f)))
        assertEquals("8 reps", setText(ex("Barbell"), WorkoutSet(8, 0f)))
        assertEquals("1 rep", setText(ex("Suspension Trainer"), WorkoutSet(1, 0f)))
    }

    @Test fun `only loaded lifts need a weight`() {
        listOf(
            "Barbell", "Hex Bar", "EZ Bar", "Trap Bar", "Squat Bar", "ez bar", "Dumbbell", "Kettlebell", "Cable", "Pulley",
            "Machine", "Smith Machine", "Leg Press", "Leg Extension", "Leg Curl", "Lat Pulldown"
        ).forEach { assertTrue(it, isLoadedLift(it)) }
        listOf(
            "Bodyweight", "Suspension Trainer", "Pull-Up Bar", "Chin-Up Bar", "Ab Wheel", "Resistance Band", "Plyo Box", "Other"
        ).forEach { assertFalse(it, isLoadedLift(it)) }
    }

    @Test fun `the deload note says bodyweight only for bodyweight moves`() {
        assertTrue("120 lb, 3 sets" in StrengthSetPrescriber.deloadNote(120f, "Barbell", 3))
        assertTrue("bodyweight, 3 sets" in StrengthSetPrescriber.deloadNote(null, "Bodyweight", 3))
        val barbell = StrengthSetPrescriber.deloadNote(null, "Barbell", 3)
        assertTrue("light weight, 3 sets" in barbell)
        assertFalse("bodyweight" in barbell)
    }
}
