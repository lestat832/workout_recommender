package com.workoutapp.domain.usecase

import com.workoutapp.domain.model.Exercise
import com.workoutapp.domain.model.Set
import com.workoutapp.domain.model.Workout
import com.workoutapp.domain.model.WorkoutExercise
import com.workoutapp.domain.model.WorkoutFormat
import com.workoutapp.domain.model.WorkoutStatus
import com.workoutapp.domain.model.WorkoutType
import com.workoutapp.domain.repository.WorkoutRepository
import java.util.Date
import java.util.UUID

/** A real AMRAP session kept in code. [stations] pairs each exercise id with its prescription. */
internal data class AmrapSeed(
    val workoutId: String,
    val date: Date,
    val rounds: Int,
    val stations: List<Pair<String, String>>
)

/**
 * Inserts [seed] unless that day's AMRAP is already there, then rebuilds the
 * training profile. Throws when an exercise is missing or the rebuild fails, so
 * the caller tries again next launch. The rebuild also runs when the workout
 * already exists, because an earlier launch may have failed after inserting it.
 */
internal suspend fun seedAmrap(
    seed: AmrapSeed,
    gymId: Long,
    workoutRepository: WorkoutRepository,
    findExercise: suspend (String) -> Exercise?,
    rebuildProfile: suspend () -> Unit
) {
    if (!workoutRepository.hasConditioningWorkoutOn(gymId, WorkoutFormat.AMRAP, seed.date)) {
        val exercises = seed.stations.map { (exerciseId, prescription) ->
            WorkoutExercise(
                id = UUID.randomUUID().toString(),
                workoutId = seed.workoutId,
                exercise = findExercise(exerciseId) ?: error("Exercise $exerciseId is missing"),
                sets = listOf(Set(reps = 0, weight = 0f, completed = true)),
                prescription = prescription
            )
        }
        workoutRepository.createWorkoutWithExercises(
            Workout(
                id = seed.workoutId,
                date = seed.date,
                type = WorkoutType.PULL,
                status = WorkoutStatus.COMPLETED,
                gymId = gymId,
                format = WorkoutFormat.AMRAP,
                durationMinutes = 15,
                completedRounds = seed.rounds,
                exercises = exercises
            )
        )
    }
    rebuildProfile()
}
