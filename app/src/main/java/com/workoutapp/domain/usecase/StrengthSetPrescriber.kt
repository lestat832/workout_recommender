package com.workoutapp.domain.usecase

import android.util.Log
import com.workoutapp.domain.model.Exercise
import com.workoutapp.domain.model.ExerciseProfile
import com.workoutapp.domain.model.LoadingPattern
import com.workoutapp.domain.model.SetPrescription
import com.workoutapp.domain.model.SetType
import com.workoutapp.domain.model.WorkoutPrescription
import kotlin.math.ceil

private const val TAG = "FortisLupus"

/**
 * The sets for one exercise of a strength workout. The weight and the coach line come from [Progression], which
 * looks at the workouts themselves. The profile only says how this person likes to get there: how many sets, the
 * lowest reps, and whether they climb, warm up or stay at one weight.
 *
 * It is a suggestion: every row can still be changed in the workout. No repository access, so the caller loads
 * the history and the profile.
 */
object StrengthSetPrescriber {
    /** The profile's set count says something from this many normal workouts on. */
    private const val KNOWN_AFTER = 3
    /** A lead-in set is lighter than this share of the target, and the last two sets of a climb are not. */
    private const val HEAVY = 0.9f

    /** Back raises and sit ups are the same every time. [position] is the one from [FullBody.positions]. */
    fun plan(
        exercise: Exercise,
        position: Int,
        profile: ExerciseProfile?,
        history: LiftHistory,
        weekInBlock: Int,
        isDeloadWeek: Boolean
    ): WorkoutPrescription {
        FullBody.corePlan(exercise.id)?.let { return it }
        val template = templateForPosition(position)
        val next = Progression.next(exercise, history, template.repsMax)
        Log.d(TAG, "Plan ${exercise.id} pos=$position: usual=${next?.usual}, next=${next?.weight}, earned=${next?.earned}, pattern=${profile?.loadingPattern}")
        // The training block is only about the three main lifts. Anything added by hand keeps its plan.
        val isMain = position < FullBody.MAIN_LIFTS
        val plan = when {
            next != null -> weighted(exercise, template, profile, history, next, if (isMain && isDeloadWeek) next.usual else next.weight)
            history.normal.isEmpty() && history.recovery.isEmpty() ->
                flat(template.sets, template.repsMin, template.repsMax, null, "first time — find your working weight")
            // Only 0 lb or a single heavy set so far, and no bodyweight lift.
            isLoadedLift(exercise.equipment) ->
                flat(setCount(template, profile, history), template.repsMin, template.repsMax, null, "find a weight you can do for ${template.repsMax}")
            else -> bodyweight(template, profile)
        }
        return when {
            !isMain -> plan
            isDeloadWeek -> recovery(plan, exercise)
            weekInBlock == 2 && plan.bodyweightOnly -> oneMoreRep(plan)
            else -> plan
        }
    }

    private fun flat(sets: Int, repsMin: Int, repsMax: Int, weight: Float?, rationale: String) =
        WorkoutPrescription(List(sets) { SetPrescription(SetType.WORKING, repsMin, repsMax, weight) }, rationale, LoadingPattern.FLAT)

    private fun setCount(template: Template, profile: ExerciseProfile?, history: LiftHistory): Int =
        profile?.preferredWorkingSets?.takeIf { history.normal.size >= KNOWN_AFTER } ?: template.sets

    private fun bodyweight(template: Template, profile: ExerciseProfile?): WorkoutPrescription {
        val known = profile?.takeIf { it.strengthSessionCount >= KNOWN_AFTER }
        return flat(
            known?.preferredWorkingSets ?: template.sets, known?.preferredRepsMin ?: template.repsMin, known?.preferredRepsMax ?: template.repsMax,
            null, "bodyweight — progress by adding reps"
        ).copy(bodyweightOnly = true)
    }

    /** [target] is the weight the sets end on. */
    private fun weighted(
        exercise: Exercise, template: Template, profile: ExerciseProfile?, history: LiftHistory, next: NextWeight, target: Float
    ): WorkoutPrescription {
        val sets = setCount(template, profile, history)
        val repsMax = next.repsGoal
        val repsMin = (profile?.preferredRepsMin ?: template.repsMin).coerceAtMost(repsMax)
        // A climb on an assisted machine would start with the least help.
        val pattern = profile?.loadingPattern?.takeUnless { Progression.isAssisted(exercise) } ?: LoadingPattern.FLAT
        fun set(type: SetType, weight: Float, lowest: Int = repsMin) = SetPrescription(type, lowest, repsMax, weight)
        fun isLeadIn(weight: Float) = weight < target * HEAVY

        return when (pattern) {
            LoadingPattern.RAMP_AND_HOLD -> {
                val warmup = profile?.warmupWeight?.let(::roundToNearest5)?.takeIf(::isLeadIn)
                val steps = if (warmup == null || profile.rampSteps <= 0) emptyList() else {
                    val increment = (target - warmup) / (profile.rampSteps + 1)
                    (1..profile.rampSteps.coerceAtMost(2)).map { roundToNearest5(warmup + increment * it) }.filter(::isLeadIn)
                }
                WorkoutPrescription(
                    listOfNotNull(warmup?.let { SetPrescription(SetType.WARMUP, 10, 12, it) }) +
                        steps.map { set(SetType.RAMP, it) } + List(sets.coerceAtLeast(3)) { set(SetType.WORKING, target) },
                    next.text, pattern
                )
            }

            LoadingPattern.ASCENDING_RAMP -> {
                val start = target * 0.75f
                val increment = (target - roundToNearest5(start)) / sets.coerceAtLeast(2)
                val last = sets.coerceAtLeast(3) - 1
                val climb = List(last + 1) { i ->
                    val step = roundToNearest5(start + increment * (i + 1))
                    when (i) {
                        // The weight the coach line names, not a rounded step towards it.
                        last -> target
                        // Two heavy sets earn the next step, so the set before the last has to be one too.
                        last - 1 -> maxOf(step, ceil(target * HEAVY / 5f) * 5f)
                        else -> step
                    }.coerceAtMost(target)
                }
                WorkoutPrescription(
                    listOf(roundToNearest5(start)).filter(::isLeadIn).map { set(SetType.RAMP, it, lowest = repsMax) } + climb.map { set(SetType.WORKING, it) },
                    next.text, pattern
                )
            }

            LoadingPattern.FLAT, LoadingPattern.UNKNOWN -> flat(sets, repsMin, repsMax, target, next.text)
        }
    }

    /**
     * A working set less, though never under two, and 80% of every weight. Without a weight or a set to take off,
     * the reps go down by 20% instead. So do they on an assisted machine, where less weight is harder.
     */
    private fun recovery(plan: WorkoutPrescription, exercise: Exercise): WorkoutPrescription {
        val workingCount = plan.workingSets.size
        val keep = (workingCount - 1).coerceAtLeast(2)
        val noWeight = plan.sets.all { it.recommendedWeight == null }
        val assisted = Progression.isAssisted(exercise)
        val lessReps = assisted || keep == workingCount && noWeight
        fun reps(target: Int) = if (lessReps) (target * BlockPeriodization.DELOAD_WEIGHT_PCT).toInt().coerceAtLeast(1) else target
        val sets = plan.sets.filter { it.setType != SetType.WORKING } + plan.workingSets.take(keep)
        return plan.copy(
            sets = sets.map { set ->
                set.copy(
                    targetRepsMin = reps(set.targetRepsMin),
                    targetRepsMax = reps(set.targetRepsMax),
                    recommendedWeight = set.recommendedWeight?.let { if (assisted) it else roundToNearest5(it * BlockPeriodization.DELOAD_WEIGHT_PCT) }
                )
            },
            rationale = when {
                lessReps -> "Deload · fewer reps, $keep working sets — recovery week"
                noWeight -> deloadNote(exercise.equipment, keep)
                else -> "Deload · 80% weight, $keep working sets — recovery week"
            }
        )
    }

    /** For a recovery week when no weight is known. */
    internal fun deloadNote(equipment: String, sets: Int): String = when {
        equipment.equals("Bodyweight", ignoreCase = true) -> "Deload · bodyweight, $sets sets — recovery week"
        isLoadedLift(equipment) -> "Deload · light weight, $sets sets — recovery week"
        else -> "Deload · $sets sets — recovery week"
    }

    /** Week 2, for lifts without weight. With weight, [Progression] decides what comes next. */
    private fun oneMoreRep(plan: WorkoutPrescription): WorkoutPrescription {
        if (plan.sets.all { it.targetRepsMax <= 5 }) return plan
        return plan.copy(
            sets = plan.sets.map { if (it.targetRepsMax > 5) it.copy(targetRepsMax = it.targetRepsMax + 1) else it },
            rationale = "Week 2 · aim for one more rep on every set"
        )
    }

    /** For weights worked out as a share of another. Under 20 lb a 5 lb step could round them to 0. */
    private fun roundToNearest5(weight: Float): Float =
        if (weight < 20f) roundLoad(weight, "") else kotlin.math.round(weight / 5f) * 5f

    private data class Template(val sets: Int, val repsMin: Int, val repsMax: Int)

    private fun templateForPosition(position: Int): Template = when (position) {
        0 -> Template(sets = 4, repsMin = 6, repsMax = 8)   // the press
        1, 2 -> Template(sets = 4, repsMin = 8, repsMax = 10)  // pull and legs
        else -> Template(sets = 3, repsMin = 10, repsMax = 12) // anything added by hand
    }
}
