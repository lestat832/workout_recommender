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

    /**
     * Ids of the workout_exercises rows to move. Each bundled session has one stored copy: the closest
     * one with the same sets in the whole workout, or in the split squat alone when no workout matches
     * completely. A copy that already moved still counts, so running this again can't pick another
     * session in its place. Other sessions logged in the app stay.
     */
    fun rowsToMove(bundled: List<HevyWorkoutData>, stored: List<Workout>): List<String> {
        val candidates = stored.filter { it.format == WorkoutFormat.STRENGTH }.flatMap { workout ->
            val rows = workout.exercises.associateWith { row -> row.sets.map { halfPounds(it.weight) to it.reps } }
            rows.filterKeys { it.exercise.name.isSplitSquat() }
                .map { (row, sets) -> Candidate(row.id, row.exercise.id == DUMBBELL_ID, workout.date.time, sets, rows.values.counted()) }
        }
        return bundled.flatMap { workout ->
            val rows = workout.exercises.map { row -> row to row.sets.map { halfPounds(it.weightLbs) to it.reps } }
            val wholeWorkout = rows.map { it.second }.counted()
            fun distance(candidate: Candidate) = abs(candidate.date - workout.startTime.time)
            rows.filter { (row, _) -> row.name.isSplitSquat() }.mapNotNull { (_, sets) ->
                val sameSquats = candidates.filter { it.sets == sets && distance(it) <= WINDOW_MS }
                sameSquats.filter { it.wholeWorkout == wholeWorkout }.ifEmpty { sameSquats }
                    .minWithOrNull(compareBy({ distance(it) }, { !it.moved }))
                    ?.takeIf { !it.moved }?.rowId
            }
        }.distinct()
    }

    private class Candidate(
        val rowId: String, val moved: Boolean, val date: Long, val sets: List<Pair<Int, Int>>, val wholeWorkout: Map<List<Pair<Int, Int>>, Int>
    )

    /** The database returns a workout's exercises in no fixed order. */
    private fun <T> Collection<T>.counted(): Map<T, Int> = groupingBy { it }.eachCount()

    // As loose as the step that first stored this history, which ignored case.
    private fun String.isSplitSquat() = trim().equals(NAME, ignoreCase = true)

    private fun halfPounds(weight: Float) = (weight * 2).roundToInt()
}
