package com.workoutapp.domain.usecase

import com.workoutapp.domain.model.Exercise
import com.workoutapp.domain.model.ExerciseCategory
import com.workoutapp.domain.model.ExerciseProfile
import com.workoutapp.domain.model.MuscleGroup
import com.workoutapp.domain.model.Workout
import com.workoutapp.domain.model.WorkoutExercise
import com.workoutapp.domain.model.WorkoutStatus
import com.workoutapp.domain.model.WorkoutType
import com.workoutapp.scenario.FIRST_MONDAY
import com.workoutapp.scenario.FakeBlocks
import com.workoutapp.scenario.FakeProfiles
import com.workoutapp.scenario.FakeWorkouts
import com.workoutapp.scenario.GYM
import com.workoutapp.scenario.plusDays
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.workoutapp.domain.model.Set as WorkoutSet

/** What ends up in the stored profile after a full rebuild. */
class ProfileLearningTest {
    private val bench = Exercise("1", "Barbell Bench Press", listOf(MuscleGroup.CHEST), "Barbell", WorkoutType.PUSH, ExerciseCategory.STRENGTH_PUSH)
    private val pullUps = Exercise("7", "Pull-ups", listOf(MuscleGroup.BACK), "Bodyweight", WorkoutType.PULL, ExerciseCategory.STRENGTH_PULL)
    private fun flat(weight: Int, reps: Int, sets: Int) = List(sets) { WorkoutSet(reps, weight.toFloat(), true) }

    /** [workouts] newest first, and which of them, counted from 0, were recovery ones. */
    private fun learned(exercise: Exercise, workouts: List<List<WorkoutSet>>, recovery: List<Int> = emptyList()): ExerciseProfile = runBlocking {
        val stored = FakeWorkouts()
        val profiles = FakeProfiles()
        val blocks = FakeBlocks()
        workouts.forEachIndexed { i, sets ->
            stored.done += Workout("w$i", FIRST_MONDAY.plusDays(-i * 3), WorkoutType.PULL, WorkoutStatus.COMPLETED, GYM, exercises = listOf(
                WorkoutExercise("e$i", "w$i", exercise, sets)
            ))
        }
        recovery.forEach { blocks.markRecovery("w$it") }
        ProfileComputerUseCase(stored, profiles, blocks).recomputeFullProfile()
        profiles.getExerciseProfiles(listOf(exercise.id)).single()
    }

    @Test fun `heavy triples have a working weight and can be stuck`() {
        val profile = learned(bench, List(4) { flat(225, 3, 3) })
        assertTrue(profile.plateauFlag)
        assertEquals(225f, profile.currentWorkingWeight)
    }

    @Test fun `bodyweight that was logged as weight is not learned`() {
        val profile = learned(pullUps, listOf(0, 190, 190).map { flat(it, 8, 4) })
        assertNull(profile.currentWorkingWeight)
        assertTrue(profile.bodyweightOnly)
    }

    @Test fun `the number of sets comes from the normal workouts`() {
        val profile = learned(bench, listOf(flat(80, 8, 2), flat(100, 8, 5), flat(100, 8, 5)), recovery = listOf(0))
        assertEquals(5, profile.preferredWorkingSets)
    }
}
