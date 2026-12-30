package com.workoutapp.domain.usecase

import com.workoutapp.domain.model.Exercise
import com.workoutapp.domain.model.Workout
import com.workoutapp.domain.model.WorkoutExercise
import com.workoutapp.domain.model.WorkoutFormat
import com.workoutapp.domain.model.WorkoutStatus
import com.workoutapp.domain.model.WorkoutType
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Date

class MonthlyDedupTest {

    private fun workout(status: WorkoutStatus, vararg ids: String) = Workout(
        id = ids.joinToString(),
        date = Date(0),
        type = WorkoutType.PULL,
        status = status,
        format = WorkoutFormat.EMOM,
        exercises = ids.map {
            WorkoutExercise(
                id = it,
                workoutId = "w",
                exercise = Exercise(it, it, emptyList(), "Bodyweight", WorkoutType.PULL),
                sets = emptyList()
            )
        }
    )

    @Test
    fun `every completed workout of the month counts and unfinished ones do not`() {
        val month = listOf(
            workout(WorkoutStatus.IN_PROGRESS, "x", "y"),
            workout(WorkoutStatus.INCOMPLETE, "x", "z"),
            workout(WorkoutStatus.COMPLETED, "b", "a"),
            workout(WorkoutStatus.COMPLETED, "c", "d"),
            workout(WorkoutStatus.COMPLETED, "e", "f")
        )
        assertEquals(setOf("a,b", "c,d", "e,f"), completedFingerprints(month))
    }
}
