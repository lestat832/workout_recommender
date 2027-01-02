package com.workoutapp.scenario

import com.workoutapp.domain.model.Exercise
import com.workoutapp.domain.model.ExerciseProfile
import com.workoutapp.domain.model.GlobalProfile
import com.workoutapp.domain.model.MuscleGroupProfile
import com.workoutapp.domain.model.Workout
import com.workoutapp.domain.model.WorkoutFormat
import com.workoutapp.domain.model.WorkoutStatus
import com.workoutapp.domain.repository.BlockStateRepository
import com.workoutapp.domain.repository.TrainingProfileRepository
import com.workoutapp.domain.repository.WorkoutRepository
import com.workoutapp.domain.usecase.BlockPeriodization
import com.workoutapp.domain.usecase.LiftHistory
import java.lang.reflect.Proxy
import java.util.Date

/** Fails on every call nobody expects, so nothing gets a made-up answer. */
private inline fun <reified T> unexpected(): T = Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
    error("${T::class.java.simpleName}.${method.name} is not faked")
} as T

internal class FakeWorkouts : WorkoutRepository by unexpected() {
    val done = mutableListOf<Workout>()
    fun newestFirst() = done.sortedByDescending { it.date }
    fun lastPerformed(): Map<String, Date> =
        newestFirst().asReversed().flatMap { w -> w.exercises.filter { e -> e.sets.any { it.completed } }.map { it.exercise.id to w.date } }.toMap()
    override suspend fun getAllCompletedWorkoutsWithExercises() = newestFirst()
    override suspend fun getLiftHistory(exercises: List<Exercise>, recoveryIds: Collection<String>): Map<String, LiftHistory> {
        val strength = newestFirst().filter { it.status == WorkoutStatus.COMPLETED && it.format == WorkoutFormat.STRENGTH }
        return exercises.associate { exercise ->
            exercise.id to LiftHistory.of(exercise, strength.flatMap { w -> w.exercises.filter { it.exercise.id == exercise.id }.map { w.id to it.sets } }, recoveryIds)
        }
    }
    override suspend fun getWorkoutById(id: String) = done.firstOrNull { it.id == id }
}

internal class FakeProfiles : TrainingProfileRepository by unexpected() {
    private val profiles = mutableMapOf<String, ExerciseProfile>()
    override suspend fun getExerciseProfiles(exerciseIds: List<String>) = exerciseIds.mapNotNull { profiles[it] }
    override suspend fun saveExerciseProfiles(profiles: List<ExerciseProfile>) = profiles.forEach { this.profiles[it.exerciseId] = it }
    override suspend fun saveMuscleGroupProfiles(profiles: List<MuscleGroupProfile>) = Unit
    override suspend fun saveGlobalProfile(profile: GlobalProfile) = Unit
    override suspend fun deleteAndRebuildProfiles(
        exerciseProfiles: List<ExerciseProfile>, muscleGroupProfiles: List<MuscleGroupProfile>, globalProfile: GlobalProfile
    ) {
        profiles.clear()
        saveExerciseProfiles(exerciseProfiles)
    }
}

/** BlockStateRepositoryImpl without SharedPreferences. */
internal class FakeBlocks : BlockStateRepository {
    var now = FIRST_MONDAY
    private var state: Pair<Date, Int>? = null
    private val recovery = mutableSetOf<String>()
    override suspend fun getState(gymId: Long) = state
    override suspend fun setState(gymId: Long, blockStartDate: Date, blockNumber: Int) { state = blockStartDate to blockNumber }
    override suspend fun advanceBlock(gymId: Long) { state = BlockPeriodization.nextMondayAfter(now) to (state?.second ?: 1) + 1 }
    override suspend fun markRecovery(workoutId: String) { recovery += workoutId }
    override suspend fun recoveryWorkoutIds(): Set<String> = recovery.toSet()
}
