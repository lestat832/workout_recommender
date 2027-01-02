package com.workoutapp.domain.formatter

import com.workoutapp.domain.model.Exercise
import com.workoutapp.domain.model.MuscleGroup
import com.workoutapp.domain.model.Workout
import com.workoutapp.domain.model.WorkoutExercise
import com.workoutapp.domain.model.WorkoutFormat
import com.workoutapp.domain.model.WorkoutStatus
import com.workoutapp.domain.model.WorkoutType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date
import com.workoutapp.domain.model.Set as WorkoutSet

class StravaStrengthTextTest {
    private fun row(name: String, vararg sets: WorkoutSet) =
        WorkoutExercise(name, "w", Exercise(name, name, listOf(MuscleGroup.CORE), "Bodyweight", WorkoutType.PULL), sets.toList())

    private fun lines(vararg rows: WorkoutExercise) = StravaDescriptionFormatter.format(
        Workout("w", Date(0), WorkoutType.PULL, WorkoutStatus.COMPLETED, 1L, WorkoutFormat.STRENGTH, exercises = rows.toList())
    ).lines()

    private fun exercises(vararg rows: WorkoutExercise) = lines(*rows).filter { it.startsWith("•") }

    @Test fun `a set without weight is only its reps`() {
        assertEquals(listOf("• Sit Up: 2×25"), exercises(row("Sit Up", WorkoutSet(25, 0f, true), WorkoutSet(25, 0f, true))))
        assertEquals(
            listOf("• Dips: 12, 10, 8 @ 25 lbs"),
            exercises(row("Dips", WorkoutSet(12, 0f, true), WorkoutSet(10, 0f, true), WorkoutSet(8, 25f, true)))
        )
    }

    @Test fun `only what was done is listed and counted`() {
        val done = row("Row", WorkoutSet(10, 50f, true), WorkoutSet(10, 50f, false))
        val skipped = row("Curl", WorkoutSet(10, 20f, false))
        assertEquals(listOf("• Row: 1×10 @ 50 lbs"), exercises(done, skipped))
        assertTrue("Total Volume: 500 lbs" in lines(done, skipped))
    }

    @Test fun `with nothing marked everything is listed, as in the title`() =
        assertEquals(listOf("• Row: 0 sets", "• Curl: 0 sets"), exercises(row("Row", WorkoutSet(10, 50f)), row("Curl", WorkoutSet(10, 20f))))
}
