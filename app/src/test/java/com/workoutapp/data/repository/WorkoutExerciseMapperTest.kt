package com.workoutapp.data.repository

import com.workoutapp.domain.model.Exercise
import com.workoutapp.domain.model.MuscleGroup
import com.workoutapp.domain.model.WorkoutExercise
import com.workoutapp.domain.model.WorkoutType
import org.junit.Assert.assertEquals
import org.junit.Test
import com.workoutapp.domain.model.Set as WorkoutSet

class WorkoutExerciseMapperTest {
    @Test fun `every field survives the mapping`() {
        val sets = listOf(WorkoutSet(reps = 8, weight = 52.5f, completed = true))
        val exercise = WorkoutExercise(
            id = "slot",
            workoutId = "old",
            exercise = Exercise("row", "Row", listOf(MuscleGroup.BACK), "Dumbbell", WorkoutType.PULL),
            sets = sets,
            prescription = "note",
            rir = 2
        )

        val entity = exercise.toEntity("workout")

        assertEquals("slot", entity.id)
        assertEquals("note", entity.prescription)
        assertEquals(2, entity.rir)
        assertEquals(sets, entity.sets)
        assertEquals("workout", entity.workoutId)
        assertEquals("row", entity.exerciseId)
    }
}
