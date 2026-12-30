package com.workoutapp.domain.usecase

import com.workoutapp.data.utils.ExerciseMapper
import com.workoutapp.data.utils.HevyWorkoutData
import com.workoutapp.domain.model.Exercise
import com.workoutapp.domain.model.ExerciseCategory
import com.workoutapp.domain.model.Workout
import com.workoutapp.domain.model.WorkoutExercise
import com.workoutapp.domain.model.WorkoutFormat
import com.workoutapp.domain.model.WorkoutStatus
import java.util.Calendar
import java.util.Date
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToInt
import com.workoutapp.domain.model.Set as WorkoutSet

data class SimilarWorkout(val incoming: Workout, val existing: Workout)

data class HevyImportPlan(
    val fresh: List<Workout>,
    val similar: List<SimilarWorkout>,
    val alreadyHere: Int,
    val newExercises: List<Exercise>
)

/** Decides what a Hevy file adds. Pure, so every rule about duplicates has a test. */
object HevyImportPlanner {
    /** Wide enough for a time zone change between the two copies, short of a routine repeated two days later. */
    private val SAME_SETS_WINDOW_MS = TimeUnit.HOURS.toMillis(26)

    fun plan(incoming: List<HevyWorkoutData>, existing: List<Workout>, exercises: List<Exercise>, gymId: Long): HevyImportPlan {
        val resolver = Resolver(exercises)
        val stored = existing.filter { it.format == WorkoutFormat.STRENGTH }
        val unclaimed = stored.toMutableList()
        val fresh = mutableListOf<Workout>()
        val similar = mutableListOf<SimilarWorkout>()
        var alreadyHere = 0

        fun claim(match: (Workout) -> Boolean): Boolean {
            val twin = unclaimed.firstOrNull { it.status == WorkoutStatus.COMPLETED && match(it) } ?: return false
            unclaimed.remove(twin)
            alreadyHere++
            return true
        }
        // Two workouts that start in the same minute still need different ids.
        val seen = mutableMapOf<Long, Int>()
        val built = incoming.map { hevy ->
            val n = seen.merge(hevy.startTime.time / 60000, 1, Int::plus)!!
            hevy.toWorkout(resolver, gymId, if (n == 1) "" else "_$n")
        }
        // Exact start times claim their stored copy first, so a look-alike can't take it.
        val afterMinutes = built.sortedBy { it.date }.filterNot { workout -> claim { it.minute == workout.minute } }
        // Identical sets claim the closest pair first, so a shifted copy can't take another day's twin.
        val pairs = afterMinutes.flatMap { w ->
            unclaimed.filter { it.status == WorkoutStatus.COMPLETED && near(it, w) && provesIdentity(w) && it.setsByExercise() == w.setsByExercise() }
                .map { Triple(w, it, abs(it.date.time - w.date.time)) }
        }.sortedBy { it.third }
        val matched = mutableSetOf<Workout>()
        val used = mutableSetOf<Workout>()
        for ((w, s, _) in pairs) {
            if (w in matched || s in used) continue
            matched += w; used += s
            unclaimed.remove(s)
            alreadyHere++
        }
        for (workout in afterMinutes.filterNot { it in matched }) {
            val ids = workout.exercises.map { it.exercise.id }
            val lookAlike = stored.firstOrNull { other ->
                (sameDay(other.date, workout.date) && other.exercises.any { it.exercise.id in ids }) ||
                    // Same numbers under other exercises: probably one lift stored under two names, so ask.
                    (near(other, workout) && provesIdentity(workout) && other.allSets().isNotEmpty() && other.allSets() == workout.allSets())
            }
            if (lookAlike != null) similar += SimilarWorkout(workout, lookAlike) else fresh += workout
        }
        return HevyImportPlan(fresh, similar, alreadyHere, resolver.created)
    }

    private val Workout.minute get() = date.time / 60000

    /** Timed work is logged as 0 lb x 0 reps, so identical sets say nothing about which day it was. */
    private fun provesIdentity(workout: Workout) = workout.allSets().let { sets -> sets.isNotEmpty() && sets.any { it != (0 to 0) } }

    private fun near(a: Workout, b: Workout) = abs(a.date.time - b.date.time) <= SAME_SETS_WINDOW_MS

    /** Finished sets in half pounds, so rounding can't hide a match. */
    private fun WorkoutExercise.finished() = sets.filter { it.completed }.map { (it.weight * 2).roundToInt() to it.reps }

    private fun Workout.setsByExercise() =
        exercises.groupBy({ it.exercise.id }, { it.finished() }).mapValues { it.value.flatten() }.filterValues { it.isNotEmpty() }

    private fun Workout.allSets() = exercises.flatMap { it.finished() }.sortedWith(compareBy({ it.first }, { it.second }))

    private fun sameDay(a: Date, b: Date): Boolean {
        fun key(date: Date) = Calendar.getInstance().run { time = date; get(Calendar.YEAR) * 1000 + get(Calendar.DAY_OF_YEAR) }
        return key(a) == key(b)
    }

    private fun HevyWorkoutData.toWorkout(resolver: Resolver, gymId: Long, suffix: String): Workout {
        val id = "hevy_w_${startTime.time / 60000}$suffix"
        val entries = exercises.map { resolver.resolve(it.name) to it.sets }
            .groupBy({ it.first.id }, { it })
            .values.mapIndexed { index, group ->
                WorkoutExercise(
                    id = "${id}_$index",
                    workoutId = id,
                    exercise = group.first().first,
                    sets = group.flatMap { it.second }.map { WorkoutSet(it.reps, it.weightLbs, true) }
                )
            }
        return Workout(
            id = id, date = startTime, type = ExerciseMapper.determineWorkoutType(exercises.map { it.name }),
            status = WorkoutStatus.COMPLETED, gymId = gymId, format = WorkoutFormat.STRENGTH,
            durationMinutes = durationMinutes, exercises = entries
        )
    }

    private class Resolver(private val exercises: List<Exercise>) {
        private val resolved = mutableMapOf<String, Exercise>()
        val created = mutableListOf<Exercise>()

        fun resolve(hevyName: String): Exercise = resolved.getOrPut(hevyName) {
            val mapping = ExerciseMapper.getMappingForExercise(hevyName)
            val wanted = (mapping.ourName ?: hevyName).trim()
            val id = "hevy_${hevyName.lowercase().replace(Regex("[^a-z0-9]"), "_")}"
            // The earlier import stored some exercises under their Hevy name, a few with a trailing space
            // that became a trailing underscore. History must stay in one place.
            exercises.firstOrNull { it.id == id || it.id == "${id}_" }
                ?: exercises.filter { it.name.trim().equals(wanted, ignoreCase = true) }
                    .minWithOrNull(compareBy({ !it.equipment.equals(mapping.equipment, ignoreCase = true) }, { it.isUserCreated }))
                ?: created.firstOrNull { it.id == id }
                ?: Exercise(
                    id = id, name = hevyName, muscleGroups = mapping.muscleGroups, equipment = mapping.equipment,
                    category = mapping.category,
                    exerciseCategory = ExerciseCategory.deriveFrom(mapping.muscleGroups, mapping.category, hevyName),
                    isUserCreated = true
                ).also { created += it }
        }
    }
}
