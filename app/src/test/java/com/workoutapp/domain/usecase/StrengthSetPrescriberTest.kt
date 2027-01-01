package com.workoutapp.domain.usecase

import com.workoutapp.domain.model.*
import com.workoutapp.domain.model.Set as WorkoutSet
import org.junit.Assert.*
import org.junit.Test

/** The coach line and the sets below it are read together, so they must name the same weight. */
class StrengthSetPrescriberTest {
    private fun profile(weight: Float, pattern: LoadingPattern = LoadingPattern.FLAT, plateau: Boolean = false) =
        ExerciseProfile("x", pattern, currentWorkingWeight = weight, plateauFlag = plateau, plateauSessionCount = 4, strengthSessionCount = 5)

    private fun session(weight: Float, reps: Int) = WorkoutExercise(
        "e", "w", Exercise("x", "x", listOf(MuscleGroup.CHEST), "Barbell", WorkoutType.PUSH), List(3) { WorkoutSet(reps, weight, true) }
    )

    private fun topSet(p: WorkoutPrescription, equipment: String) = SetPrefiller.fromPrescription(p, equipment).maxOf { it.weight }

    @Test fun `a repeated weight is the prefilled weight`() {
        for ((weight, equipment, shown) in listOf(
            Triple(191f, "Barbell", "190"), Triple(153.7f, "Barbell", "155"), Triple(52.5f, "Dumbbell", "52.5"),
            Triple(53f, "Kettlebell", "53"), Triple(12.3f, "Dumbbell", "12")
        )) for (pattern in LoadingPattern.values()) for (plateau in listOf(false, true)) {
            val p = StrengthSetPrescriber.prescribeFromProfile(2, profile(weight, pattern, plateau), equipment)
            assertEquals("$weight $equipment $pattern", shown, formatLoad(topSet(p, equipment)))
            assertTrue(p.rationale, " $shown lb " in p.rationale)
        }
    }

    @Test fun `the next weight builds on the prefilled weight`() {
        fun note(weight: Float, equipment: String) =
            StrengthSetPrescriber.prescribeFromProfile(2, profile(weight), equipment).sets.last().note
        assertEquals("clear 10 to unlock 195 lb", note(191f, "Barbell"))
        assertEquals("clear 10 to unlock 57.5 lb", note(52.5f, "Dumbbell"))
    }

    @Test fun `held and deload weights from history are the prefilled weight`() {
        val held = StrengthSetPrescriber.prescribe(2, List(2) { session(52.5f, 12) }, "Dumbbell", progressionRate = 1f)
        assertTrue(held.rationale, held.rationale.startsWith("hold 52.5 lb"))
        assertEquals(52.5f, topSet(held.toWorkoutPrescription(), "Dumbbell"))

        val deload = StrengthSetPrescriber.prescribe(0, List(2) { session(191f, 6) }, "Barbell", isDeloadWeek = true)
        assertTrue(deload.rationale, "155 lb" in deload.rationale)
        assertEquals(155f, topSet(deload.toWorkoutPrescription(), "Barbell"))
    }

    @Test fun `the step in the coach line is the step in the sets`() {
        fun next(weight: Float) = StrengthSetPrescriber.prescribe(2, List(2) { session(weight, 12) }, "Barbell")
        assertTrue(next(155f).rationale.startsWith("+5 lb"))
        assertEquals(160f, topSet(next(155f).toWorkoutPrescription(), "Barbell"))
        // 17 + 5 is not a weight that gets prefilled: from 20 lb up they go in steps of 5.
        assertTrue(next(17f).rationale, next(17f).rationale.startsWith("+3 lb"))
        assertEquals(20f, topSet(next(17f).toWorkoutPrescription(), "Barbell"))
    }

    @Test fun `a deload never empties a light set`() {
        val p = StrengthSetPrescriber.prescribeFromProfile(0, profile(2f), "Dumbbell", isDeloadWeek = true)
        assertTrue(SetPrefiller.fromPrescription(p, "Dumbbell").all { it.weight > 0f })
    }

    @Test fun `a recovery week lightens the third lift too, and nothing after it`() {
        fun sets(position: Int, deload: Boolean) =
            StrengthSetPrescriber.prescribe(positionInWorkout = position, history = emptyList(), isDeloadWeek = deload).targetSets
        assertEquals(listOf(4, 4, 4, 3), (0..3).map { sets(it, false) })
        assertEquals(listOf(3, 3, 3, 3), (0..3).map { sets(it, true) })
    }

    @Test fun `a recovery week is lighter for bodyweight lifts too`() {
        fun bodyweightProfile(sets: Int) = ExerciseProfile(
            "x", bodyweightOnly = true, preferredWorkingSets = sets, preferredRepsMin = 8, preferredRepsMax = 10, strengthSessionCount = 5
        )
        fun plan(sets: Int, deload: Boolean) =
            StrengthSetPrescriber.prescribeFromProfile(2, bodyweightProfile(sets), "Bodyweight", isDeloadWeek = deload)
        fun reps(sets: Int, deload: Boolean) = plan(sets, deload).workingSets.map { it.targetRepsMin to it.targetRepsMax }
        assertEquals("a set less", List(3) { 8 to 10 }, reps(4, true))
        assertEquals("already at two sets, so fewer reps", List(2) { 6 to 8 }, reps(2, true))
        assertEquals(List(2) { 8 to 10 }, reps(2, false))
        assertEquals("Deload · 3 working sets — recovery week", plan(4, true).rationale)
        assertEquals("Deload · fewer reps, 2 working sets — recovery week", plan(2, true).rationale)
    }
}
