package com.workoutapp.domain.formatter

import com.workoutapp.domain.model.MuscleGroup
import com.workoutapp.domain.model.Workout
import com.workoutapp.domain.model.WorkoutExercise
import com.workoutapp.domain.model.WorkoutFormat
import com.workoutapp.domain.usecase.FullBody
import com.workoutapp.domain.usecase.RepPrescriber
import com.workoutapp.domain.usecase.formatLoad
import kotlin.math.roundToInt

/**
 * Formats workout data into Strava activity description.
 * Implements Format A: Detailed with emojis and muscle group grouping.
 *
 * Example output:
 * ```
 * 💪 Push and legs workout
 *
 * Chest:
 * • Barbell Bench Press: 3×10 @ 135 lbs
 * • Incline Dumbbell Press: 3×12 @ 50 lbs
 *
 * Legs:
 * • Squats: 4×8 @ 185 lbs
 *
 * Total Volume: 12,450 lbs
 * Duration: 58 minutes
 * ```
 */
object StravaDescriptionFormatter {

    /**
     * Format workout into detailed Strava description, branching on workout format
     */
    fun format(
        workout: Workout,
        startTime: Long? = null,
        endTime: Long? = null
    ): String {
        return when (workout.format) {
            WorkoutFormat.EMOM, WorkoutFormat.AMRAP -> formatConditioning(workout)
            else -> formatStrength(workout, startTime, endTime)
        }
    }

    private fun formatStrength(
        workout: Workout,
        startTime: Long? = null,
        endTime: Long? = null
    ): String {
        return buildString {
            // Header with emoji
            appendLine(formatHeader(workout))
            appendLine()

            // Group what was done by muscle groups
            val rows = FullBody.doneRows(workout)
            val exercisesByMuscle = groupExercisesByMuscleGroup(rows)

            // Format each muscle group section
            exercisesByMuscle.forEach { (muscleGroup, exercises) ->
                appendLine("${muscleGroup.displayName}:")
                exercises.forEach { workoutExercise ->
                    appendLine(formatExercise(workoutExercise))
                }
                appendLine()
            }

            // Total volume
            val totalVolume = calculateTotalVolume(rows)
            appendLine("Total Volume: ${formatVolume(totalVolume)}")

            // Duration (if available)
            if (startTime != null && endTime != null) {
                val durationMinutes = calculateDuration(startTime, endTime)
                appendLine("Duration: $durationMinutes minutes")
            }
        }.trim()
    }

    private fun formatConditioning(workout: Workout): String {
        val sessionIds = workout.exercises.map { it.exercise.id }

        return buildString {
            appendLine("\uD83D\uDD25 ${workout.format.name} Workout (${workout.durationMinutes} min)")
            appendLine()

            appendLine("Exercises:")
            workout.exercises.forEach { we ->
                val prescription = RepPrescriber.prescribe(
                    exerciseId = we.exercise.id,
                    format = workout.format,
                    sessionIds = sessionIds
                )
                val display = if (prescription.contains("m row") || prescription.contains("m Row")) {
                    "• ${prescription.replaceFirstChar { it.uppercase() }}"
                } else {
                    "• ${we.exercise.name} ($prescription)"
                }
                appendLine(display)
            }
            appendLine()

            if (workout.format == WorkoutFormat.AMRAP && workout.completedRounds != null) {
                appendLine("Completed: ${workout.completedRounds} rounds")
            } else {
                appendLine("Duration: ${workout.durationMinutes} minutes")
            }
            appendLine()
            appendLine("Logged with Fortis Lupus \uD83D\uDC3A")
        }.trim()
    }

    /**
     * Format the workout header with emoji, the same text as the activity's name
     */
    private fun formatHeader(workout: Workout): String =
        "💪 ${FullBody.title(FullBody.done(workout))} workout"

    /**
     * Group exercises by their primary muscle group
     * Exercises can have multiple muscle groups, but we use the first one for grouping
     */
    private fun groupExercisesByMuscleGroup(
        exercises: List<WorkoutExercise>
    ): Map<MuscleGroup, List<WorkoutExercise>> {
        return exercises
            .filter { it.exercise.muscleGroups.isNotEmpty() }
            .groupBy { it.exercise.muscleGroups.first() }
            .toSortedMap(compareBy { it.displayOrder })
    }

    /**
     * Format a single exercise line
     * Example: • Barbell Bench Press: 3×10 @ 135 lbs
     */
    private fun formatExercise(workoutExercise: WorkoutExercise): String {
        val exercise = workoutExercise.exercise
        val completedSets = workoutExercise.sets.filter { it.completed }

        if (completedSets.isEmpty()) {
            return "• ${exercise.name}: 0 sets"
        }

        // Group sets by reps and weight to show consolidated format
        val setGroups = completedSets.groupBy { Pair(it.reps, it.weight) }

        return if (setGroups.size == 1) {
            // All sets are the same: 3×10 @ 135 lbs
            val (reps, weight) = setGroups.keys.first()
            val setCount = completedSets.size
            "• ${exercise.name}: ${setCount}×${withLoad(reps, weight)}"
        } else {
            // Sets vary: show each set
            val setsString = completedSets
                .joinToString(", ") { withLoad(it.reps, it.weight) }
            "• ${exercise.name}: $setsString"
        }
    }

    /** Without a weight only the reps, as for sit ups. */
    private fun withLoad(reps: Int, weight: Float): String = if (weight > 0f) "$reps @ ${formatLoad(weight)} lbs" else "$reps"

    /**
     * Calculate total volume (sets × reps × weight) across all exercises
     */
    private fun calculateTotalVolume(exercises: List<WorkoutExercise>): Float {
        return exercises.sumOf { workoutExercise ->
            workoutExercise.sets
                .filter { it.completed }
                .sumOf { set ->
                    (set.reps * set.weight).toDouble()
                }
        }.toFloat()
    }

    /**
     * Format volume with appropriate units
     * Examples: 450 lbs, 12,450 lbs, 123,450 lbs
     */
    private fun formatVolume(volume: Float): String {
        val volumeInt = volume.roundToInt()
        return when {
            volumeInt >= 1_000_000 -> String.format("%,d lbs", volumeInt)
            volumeInt >= 1_000 -> {
                val thousands = volumeInt / 1_000
                val remainder = volumeInt % 1_000
                if (remainder == 0) {
                    "${thousands}K lbs"
                } else {
                    String.format("%,d lbs", volumeInt)
                }
            }
            else -> "$volumeInt lbs"
        }
    }

    /**
     * Calculate workout duration in minutes
     */
    private fun calculateDuration(startTime: Long, endTime: Long): Int {
        val durationMillis = endTime - startTime
        val durationMinutes = (durationMillis / 1000 / 60).toInt()
        return durationMinutes.coerceAtLeast(1) // At least 1 minute
    }

    /**
     * Display name for muscle groups in formatted output
     */
    private val MuscleGroup.displayName: String
        get() = when (this) {
            MuscleGroup.CHEST -> "Chest"
            MuscleGroup.SHOULDER -> "Shoulders"
            MuscleGroup.TRICEP -> "Triceps"
            MuscleGroup.LEGS -> "Legs"
            MuscleGroup.BACK -> "Back"
            MuscleGroup.BICEP -> "Biceps"
            MuscleGroup.CORE -> "Core"
        }

    /**
     * Display order for muscle groups (used for sorting sections)
     */
    private val MuscleGroup.displayOrder: Int
        get() = when (this) {
            MuscleGroup.CHEST -> 1
            MuscleGroup.SHOULDER -> 2
            MuscleGroup.TRICEP -> 3
            MuscleGroup.BACK -> 4
            MuscleGroup.BICEP -> 5
            MuscleGroup.LEGS -> 6
            MuscleGroup.CORE -> 7
        }
}
