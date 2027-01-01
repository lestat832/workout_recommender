package com.workoutapp.domain.usecase

import android.util.Log
import com.workoutapp.domain.model.Exercise
import com.workoutapp.domain.model.GeneratedWorkout
import com.workoutapp.domain.model.Gym
import com.workoutapp.domain.repository.BlockStateRepository
import com.workoutapp.domain.repository.ExerciseRepository
import com.workoutapp.domain.repository.GymRepository
import com.workoutapp.domain.repository.TrainingProfileRepository
import com.workoutapp.domain.repository.WorkoutRepository
import kotlinx.coroutines.flow.first
import java.util.Date
import javax.inject.Inject

private const val TAG = "FortisLupus"

class GenerateWorkoutUseCase @Inject constructor(
    private val exerciseRepository: ExerciseRepository,
    private val workoutRepository: WorkoutRepository,
    private val gymRepository: GymRepository,
    private val profileRepository: TrainingProfileRepository,
    private val blockStateRepository: BlockStateRepository
) {
    /** A full body workout. [avoid] holds the exercises a shuffle should get away from. */
    suspend operator fun invoke(gymId: Long? = null, avoid: kotlin.collections.Set<String> = emptySet()): GeneratedWorkout {
        val gym = gymId?.let { gymRepository.getGymById(it) } ?: gymRepository.getDefaultGym()
        val pool = pool(gym)
        val profiles = profileRepository.getExerciseProfiles(pool.map { it.id }).associateBy { it.exerciseId }
        val plateaued = profiles.filterValues { it.plateauFlag }.keys
        val selected = FullBody.pick(pool, workoutRepository.getExerciseLastPerformedDates(), plateaued, avoid)
        Log.d(TAG, "Full body: ${selected.joinToString { it.name }} (pool=${pool.size})")

        val blockState = gymId?.let { id ->
            // No state yet means no workout was completed. Nothing is stored until one is.
            val (start, number) = blockStateRepository.getState(id) ?: (Date() to 1)
            BlockPeriodization.computeState(
                blockStartDate = start,
                blockNumber = number,
                lastWorkoutDate = workoutRepository.getLastCompletedWorkoutByGym(id)?.date,
                // Core is in every workout and never gets heavier, so it must not count as stuck.
                plateauedExerciseCount = selected.count { it.id in plateaued && FullBody.slotOf(it) != LiftSlot.CORE }
            )
        }
        return GeneratedWorkout(selected, blockState)
    }

    /** Everything that can be done at [gym], for picking and for swapping. */
    suspend fun pool(gym: Gym?): List<Exercise> = FullBody.available(
        exerciseRepository.getAllExercises().first(), exerciseRepository.getActiveUserExercises().first(), gym?.equipmentList
    )
}
