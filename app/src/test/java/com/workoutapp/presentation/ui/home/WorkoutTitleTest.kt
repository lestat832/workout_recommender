package com.workoutapp.presentation.ui.home

import com.workoutapp.domain.formatter.StravaDescriptionFormatter
import com.workoutapp.domain.mapper.WorkoutToStravaMapper
import com.workoutapp.domain.model.Exercise
import com.workoutapp.domain.model.ExerciseCategory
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

class WorkoutTitleTest {
    private fun workout(format: WorkoutFormat, vararg categories: ExerciseCategory) = Workout(
        "w", Date(0), WorkoutType.PULL, WorkoutStatus.COMPLETED, 1L, format,
        exercises = categories.mapIndexed { i, category ->
            WorkoutExercise("$i", "w", Exercise("x$i", "x$i", listOf(MuscleGroup.CHEST), "Barbell", WorkoutType.PUSH, category), listOf(WorkoutSet(8, 100f, true)))
        }
    )
    private val fullBody = workout(WorkoutFormat.STRENGTH, ExerciseCategory.STRENGTH_PUSH, ExerciseCategory.STRENGTH_PULL, ExerciseCategory.STRENGTH_LEGS)

    @Test fun `strength is named after its exercises, conditioning after its format`() {
        assertEquals("Full body", workoutTitle(fullBody))
        assertEquals("Push and legs", workoutTitle(workout(WorkoutFormat.STRENGTH, ExerciseCategory.STRENGTH_LEGS, ExerciseCategory.STRENGTH_PUSH)))
        assertEquals("Pack Run, EMOM", workoutTitle(workout(WorkoutFormat.EMOM, ExerciseCategory.STRENGTH_PUSH)))
    }

    @Test fun `an old workout is not named after what nobody did`() {
        val old = fullBody.copy(exercises = fullBody.exercises.mapIndexed { i, ex -> if (i == 1) ex.copy(sets = listOf(WorkoutSet(0, 0f, false))) else ex })
        assertEquals("Push and legs", workoutTitle(old))
        assertEquals("💪 Push and legs workout", WorkoutToStravaMapper.mapToActivityRequest(old).name)
    }

    @Test fun `Strava gets the same name`() {
        assertEquals("💪 Full body workout", WorkoutToStravaMapper.mapToActivityRequest(fullBody).name)
        assertTrue(StravaDescriptionFormatter.format(fullBody).startsWith("💪 Full body workout"))
    }
}
