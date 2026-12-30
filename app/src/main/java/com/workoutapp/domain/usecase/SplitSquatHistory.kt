package com.workoutapp.domain.usecase

import com.workoutapp.data.utils.HevyWorkoutData
import com.workoutapp.domain.model.Workout
import com.workoutapp.domain.model.WorkoutFormat
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The bundled Hevy history stored its weighted split squats under the first exercise of that name,
 * the bodyweight one. This finds those rows so they can join the dumbbell version.
 */
object SplitSquatHistory {
    const val DUMBBELL_ID = "custom_lmu_bulgarian_split_squat"
    private const val NAME = "Bulgarian Split Squat"
    /** The history may have been stored while the phone was in another time zone. */
    private val WINDOW_MS = TimeUnit.HOURS.toMillis(26)

    /** Ids of the workout_exercises rows to move. Sessions logged in the app have no match in [bundled] and stay. */
    fun rowsToMove(bundled: List<HevyWorkoutData>, stored: List<Workout>): List<String> {
        val candidates = stored.filter { it.format == WorkoutFormat.STRENGTH }.flatMap { workout ->
            workout.exercises
                .filter { it.exercise.name.isSplitSquat() && it.exercise.id != DUMBBELL_ID }
                .map { row -> Triple(row.id, workout.date.time, row.sets.map { halfPounds(it.weight) to it.reps }) }
        }
        return bundled.flatMap { workout ->
            workout.exercises.filter { it.name.isSplitSquat() }.mapNotNull { session ->
                val sets = session.sets.map { halfPounds(it.weightLbs) to it.reps }
                candidates
                    .filter { (_, date, storedSets) -> storedSets == sets && abs(date - workout.startTime.time) <= WINDOW_MS }
                    .minByOrNull { (_, date, _) -> abs(date - workout.startTime.time) }?.first
            }
        }.distinct()
    }

    // As loose as the step that first stored this history, which ignored case.
    private fun String.isSplitSquat() = trim().equals(NAME, ignoreCase = true)

    private fun halfPounds(weight: Float) = (weight * 2).roundToInt()
}
