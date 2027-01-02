package com.workoutapp.domain.repository

import com.workoutapp.domain.model.CompletedWorkoutSummary
import com.workoutapp.domain.model.Exercise
import com.workoutapp.domain.model.Workout
import com.workoutapp.domain.model.WorkoutExercise
import com.workoutapp.domain.model.WorkoutFormat
import com.workoutapp.domain.usecase.LiftHistory
import kotlinx.coroutines.flow.Flow
import java.util.Date

interface WorkoutRepository {
    suspend fun createWorkout(workout: Workout): String
    suspend fun createWorkoutWithExercises(workout: Workout)
    suspend fun updateWorkout(workout: Workout)
    /** Replaces the stored exercises and updates the workout row in one transaction. */
    suspend fun saveWorkout(workout: Workout)
    /** Adds finished workouts and any new exercises in one transaction: all or nothing. */
    suspend fun importWorkouts(workouts: List<Workout>, newExercises: List<Exercise>)
    /** Moves single stored exercise rows to [toId]. False when that exercise is missing. */
    suspend fun moveRowsToExercise(rowIds: List<String>, toId: String): Boolean
    /** Moves history from [fromId] to [toId] and removes [fromId]. False when either is missing. */
    suspend fun mergeExercise(fromId: String, toId: String): Boolean
    suspend fun deleteWorkout(workoutId: String)
    suspend fun getWorkoutById(id: String): Workout?
    suspend fun getLastWorkout(): Workout?
    suspend fun getLastCompletedWorkoutByGym(gymId: Long): Workout?
    suspend fun getConditioningWorkoutsInMonth(gymId: Long): List<Workout>
    /** True when a completed conditioning workout of this [format] exists on [day]. */
    suspend fun hasConditioningWorkoutOn(gymId: Long, format: WorkoutFormat, day: Date): Boolean
    suspend fun addExerciseToWorkout(workoutId: String, exercise: WorkoutExercise)
    suspend fun replaceExercisesForWorkout(workoutId: String, exercises: List<WorkoutExercise>)
    suspend fun updateWorkoutExercise(exercise: WorkoutExercise)
    suspend fun getExerciseIdsFromLastWeek(): List<String>
    suspend fun getLastCompletedConditioningWorkoutByGym(gymId: Long): Workout?
    suspend fun getExerciseIdsFromLastConditioningWorkoutAtGym(gymId: Long): Set<String>
    fun getAllWorkouts(): Flow<List<Workout>>
    suspend fun getAllCompletedWorkoutsWithExercises(): List<Workout>
    suspend fun reassignWorkouts(oldGymId: Long, newGymId: Long)
    fun getCompletedWorkoutsByGym(gymId: Long): Flow<List<Workout>>
    /** Only the id, so a stored workout that can't be read can still be discarded. */
    suspend fun getInProgressStrengthWorkoutId(gymId: Long): String?
    suspend fun getInProgressConditioningWorkout(gymId: Long): Workout?
    suspend fun getExerciseLastPerformedDates(): Map<String, Date>
    /** What was lifted in completed strength workouts, for each of [exercises]. Empty for one that was never done. */
    suspend fun getLiftHistory(exercises: List<Exercise>, recoveryIds: Collection<String>): Map<String, LiftHistory>
    suspend fun getCompletedWorkoutSummariesSince(since: Date): List<CompletedWorkoutSummary>
}