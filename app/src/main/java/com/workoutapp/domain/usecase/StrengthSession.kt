package com.workoutapp.domain.usecase

import com.workoutapp.domain.model.EquipmentType
import com.workoutapp.domain.model.SetType
import com.workoutapp.domain.model.WorkoutExercise
import com.workoutapp.domain.model.WorkoutPrescription
import com.workoutapp.domain.model.Set as WorkoutSet
import kotlin.math.max
import kotlin.math.round

/** Turns a prescription into editable set rows. */
object SetPrefiller {
    // Top of the range: that is the goal the coach line names, and progression requires it.
    fun fromPrescription(p: WorkoutPrescription, equipment: String = ""): List<WorkoutSet> =
        p.sets.map { WorkoutSet(reps = it.targetRepsMax, weight = roundLoad(it.recommendedWeight ?: 0f, equipment)) }

    /** The single empty row a workout starts with. */
    fun isUntouched(sets: List<WorkoutSet>): Boolean = sets.size <= 1 && sets.none { it.completed || it.weight > 0f || it.reps > 0 }

    /** Fills only an untouched row. Anything logged or typed is left alone. */
    fun prefill(sets: List<WorkoutSet>, p: WorkoutPrescription, equipment: String = ""): List<WorkoutSet> =
        if (isUntouched(sets) && p.sets.isNotEmpty()) fromPrescription(p, equipment) else sets

    /**
     * Fills a swapped or added slot from the plan for the exercise picked for it. A slot keeps its id across
     * swaps, so this is null when the plan came too late: the slot was swapped again or is gone.
     * Without a plan the slot keeps its empty row, which can still be filled in by hand.
     */
    fun fillSwapped(
        exercises: List<WorkoutExercise>, slotId: String, pickedId: String, p: WorkoutPrescription?
    ): List<WorkoutExercise>? {
        if (exercises.none { it.id == slotId && it.exercise.id == pickedId }) return null
        if (p == null) return exercises
        return exercises.map { if (it.id == slotId) it.copy(sets = prefill(it.sets, p, it.exercise.equipment)) else it }
    }
}

object SetFlow {
    const val WARMUP_REST_SECONDS = 60
    const val WORKING_REST_SECONDS = 90

    fun currentIndex(sets: List<WorkoutSet>): Int = sets.indexOfFirst { !it.completed }

    fun finish(sets: List<WorkoutSet>, index: Int, type: SetType): List<WorkoutSet> {
        val finished = sets[index]
        return sets.mapIndexed { i, set ->
            when {
                i == index -> set.copy(completed = true)
                i > index && !set.completed && set.weight == 0f && type == SetType.WORKING -> set.copy(weight = finished.weight)
                else -> set
            }
        }
    }

    /** The reserve answer is about the last finished set, so it ends when another one is finished. */
    fun finish(exercise: WorkoutExercise, index: Int, type: SetType): WorkoutExercise =
        exercise.copy(sets = finish(exercise.sets, index, type), rir = null)

    /** For every save. Without a finished set there is nothing to have reps in reserve for. */
    fun keepReserve(exercises: List<WorkoutExercise>): List<WorkoutExercise> =
        exercises.map { ex -> if (ex.sets.any { it.completed }) ex else ex.copy(rir = null) }

    /**
     * The set that "Add set" adds: the last finished working set again, or the last planned one.
     * A warm-up or ramp set is repeated only when there is no working set.
     */
    fun nextSet(sets: List<WorkoutSet>, typeOf: (Int) -> SetType): WorkoutSet {
        val working = sets.filterIndexed { i, _ -> typeOf(i) == SetType.WORKING }
        val template = working.lastOrNull { it.completed } ?: working.lastOrNull() ?: sets.lastOrNull()
        return template?.copy(completed = false) ?: WorkoutSet(reps = 0, weight = 0f)
    }

    /** A finished set goes to history as it is, so it can't lose its reps, or its weight on a loaded lift. */
    fun canChange(set: WorkoutSet, equipment: String, reps: Int, weight: Float): Boolean = when {
        !set.completed -> true
        reps < 1 -> false
        else -> weight > 0f || set.weight == 0f || !isLoadedLift(equipment)
    }

    /**
     * True when a set was finished since [before], or a finished one corrected. Nobody has agreed to
     * clear that one. It compares the sets and not their number, because a finished set can be undone.
     */
    fun gainedFinishedSet(before: List<WorkoutSet>, now: List<WorkoutSet>): Boolean {
        val known = before.filter { it.completed }.toMutableList()
        return now.any { it.completed && !known.remove(it) }
    }

    /**
     * True when a replacement for the whole workout came too late: since [before] a set was finished,
     * or an exercise swapped, added or removed. The user agreed to replace what they saw, not that.
     */
    fun changedSince(before: List<WorkoutExercise>, now: List<WorkoutExercise>): Boolean =
        before.map { it.id to it.exercise.id } != now.map { it.id to it.exercise.id } ||
            before.zip(now).any { (old, new) -> gainedFinishedSet(old.sets, new.sets) }

    /** Null when no rest is due: the exercise is done, or an earlier set was only being corrected. */
    fun restSeconds(sets: List<WorkoutSet>, index: Int, type: SetType): Int? = when {
        sets.all { it.completed } -> null
        sets.drop(index + 1).any { it.completed } -> null
        type == SetType.WORKING -> WORKING_REST_SECONDS
        else -> WARMUP_REST_SECONDS
    }

    /** Unfinished rows are suggestions, not training, so they must not reach history or volume counts. */
    fun forHistory(exercises: List<WorkoutExercise>): List<WorkoutExercise> = exercises
        .map { ex -> ex.copy(sets = ex.sets.filter { it.completed }) }
        .filter { it.sets.isNotEmpty() }
}

/** Times come from SystemClock.elapsedRealtime(), so rest keeps counting while the app is away. */
data class RestTimer(val endsAt: Long, val totalMs: Long) {
    fun remainingMs(now: Long): Long = max(0L, endsAt - now)

    fun adjust(deltaMs: Long, now: Long): RestTimer {
        val remaining = max(0L, remainingMs(now) + deltaMs)
        return RestTimer(now + remaining, max(totalMs, remaining))
    }

    companion object {
        fun start(seconds: Int, now: Long) = RestTimer(now + seconds * 1000L, seconds * 1000L)
    }
}

private val LOADED = with(EquipmentType) { BARBELL_VARIANTS + DUMBBELL_VARIANTS + KETTLEBELL_VARIANTS + CABLE_VARIANTS + MACHINE_VARIANTS }

/** Lifts that always have a weight, so 0 lb means it was never entered. */
fun isLoadedLift(equipment: String): Boolean = LOADED.any { equipment.contains(it, ignoreCase = true) }

/**
 * The weight a set is prefilled with. Text that names a planned weight uses it too, so both agree.
 * Profile weights can be averages like 153.7, so they go to a loadable 5 lb step, or to a whole pound
 * under 20 lb, where 5 lb is too coarse. Kettlebells come in odd sizes such as 53 and 44, so those
 * only lose their fraction. A real weight never becomes 0.
 */
fun roundLoad(weight: Float, equipment: String): Float = when {
    weight % 2.5f == 0f -> weight
    weight < 20f -> max(1f, round(weight))
    equipment.contains("Kettlebell", ignoreCase = true) -> round(weight)
    else -> round(weight / 5f) * 5f
}

fun formatLoad(value: Float): String = if (value % 1f == 0f) value.toInt().toString() else value.toString()

fun parseLoad(text: String): Float? = text.replace(',', '.').toFloatOrNull()?.takeIf { it.isFinite() && it >= 0f }
