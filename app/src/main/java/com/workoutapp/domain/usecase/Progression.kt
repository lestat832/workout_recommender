package com.workoutapp.domain.usecase

import com.workoutapp.domain.model.EquipmentType
import com.workoutapp.domain.model.Exercise
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import com.workoutapp.domain.model.Set as WorkoutSet

/** The finished sets of one exercise in completed strength workouts, one list per workout, newest first. */
data class LiftHistory(val normal: List<List<WorkoutSet>> = emptyList(), val recovery: List<List<WorkoutSet>> = emptyList()) {
    companion object {
        /** Five workouts for the rep goal, and two more to know what the goal was before. */
        private const val KEPT = 7

        /** From rows of workout id and sets, newest first. An exercise that was in a workout twice counts as once. */
        fun of(exercise: Exercise, rows: List<Pair<String, List<WorkoutSet>>>, recoveryIds: Collection<String>): LiftHistory {
            val workouts = rows.groupBy({ it.first }, { it.second }).mapValues { (_, sets) -> Progression.realSets(exercise, sets.flatten()).filter { it.completed } }
                .filterValues { it.isNotEmpty() }
            val (recovery, normal) = workouts.entries.partition { it.key in recoveryIds }
            return LiftHistory(normal.map { it.value }.take(KEPT), recovery.map { it.value }.take(KEPT))
        }
    }
}

/** [usual] is the level before any step, which a recovery week starts from. */
data class NextWeight(val usual: Float, val weight: Float, val repsGoal: Int, val earned: Boolean, val text: String)

/** When a lift gets heavier: every set at the working weight reached the top of the rep range, in one normal workout. */
object Progression {
    /** Sets within this share of the working weight count as heavy. */
    private const val HEAVY = 0.9f
    private const val HEAVY_SETS_NEEDED = 2
    /** Misses never lower the goal below this, and fewer reps never earn weight. */
    private const val LOWEST_GOAL = 8
    private const val LIGHT_LB = 50f
    /** Nobody adds this much to a pull-up or a dip here: older Hevy workouts logged the bodyweight itself. */
    private const val BODYWEIGHT_LB = 150f

    /** One implement, so 5 lb is one size up. A pair goes up by 10: weights are logged for both hands together. */
    private val ONE_DUMBBELL = setOf(
        "custom_heavy_db_row", "custom_heavy_db_goblet_squat", "hevy_goblet_squat", "custom_heavy_db_deadlift",
        "custom_heavy_db_lunge", "custom_heavy_db_forward_lunge", "custom_heavy_db_push_press"
    )
    private val LEG_CURLS = setOf("20", "custom_lmu_lying_hamstring_curl", "hevy_seated_leg_curl__machine_")
    /** Barbell lifts for legs that end at the chest or combine several, where 10 lb is a lot. */
    private val FAST_BARBELL = setOf("v2_88", "v2_90", "custom_lmu_power_clean", "custom_lmu_dl_clean_uprow_superset", "v2_93")

    /** More weight on these means more help. */
    fun isAssisted(exercise: Exercise): Boolean = exercise.name.contains("assisted", ignoreCase = true)

    /** The sets as they count for planning. History keeps what was logged. */
    fun realSets(exercise: Exercise, sets: List<WorkoutSet>): List<WorkoutSet> =
        if (!exercise.equipment.equals("Bodyweight", ignoreCase = true)) sets
        else sets.map { if (it.weight >= BODYWEIGHT_LB) it.copy(weight = 0f) else it }

    /**
     * The hardest weight done for 5 reps or more. Sets with fewer reps count only when there are two of them and they
     * are much heavier, as triples after a warm-up are. So 205 x 8 stays the working weight when singles follow it.
     * Null when one set of a few reps is all there is: that says nothing about sets of 8.
     */
    fun workingWeight(exercise: Exercise, sets: List<WorkoutSet>): Float? {
        val done = loaded(exercise, sets)
        if (done.isEmpty()) return null
        if (isAssisted(exercise)) return done.filter { it.reps >= 5 }.ifEmpty { done.takeIf { it.size > 1 }.orEmpty() }.minOfOrNull { it.weight }
        val solid = done.filter { it.reps >= 5 }.maxOfOrNull { it.weight }
        // The weight that two sets reached.
        val low = done.filter { it.reps < 5 && it.weight * 0.8f > (solid ?: 0f) }.map { it.weight }.sortedDescending()
        return low.getOrNull(1) ?: solid
    }

    /** Finished sets with a weight. On an assisted machine 0 lb is the hardest there is, unless other sets have help. */
    private fun loaded(exercise: Exercise, sets: List<WorkoutSet>): List<WorkoutSet> {
        val done = sets.filter { it.completed && it.reps > 0 }
        return done.filter { it.weight > 0f }.ifEmpty { if (isAssisted(exercise)) done else emptyList() }
    }

    private fun heavySets(exercise: Exercise, sets: List<WorkoutSet>, weight: Float) =
        loaded(exercise, sets).filter { if (isAssisted(exercise)) it.weight <= weight / HEAVY else it.weight >= weight * HEAVY }

    /** One set at [weight] and lighter heavy ones after it. A climb ends on its top set. */
    private fun backedOff(exercise: Exercise, sets: List<WorkoutSet>, weight: Float): Boolean {
        val heavy = heavySets(exercise, sets, weight)
        return heavy.count { it.weight == weight } == 1 &&
            heavy.dropWhile { it.weight != weight }.any { if (isAssisted(exercise)) it.weight > weight else it.weight < weight }
    }

    /**
     * The best set of each of the last five workouts, and the middle one of those: a miss or two changes nothing.
     * Workouts much lighter than [weight] don't count, or sets of 15 at 110 would ask for 15 at 150. Null when that
     * leaves none.
     */
    private fun repsGoal(exercise: Exercise, normal: List<List<WorkoutSet>>, weight: Float, template: Int): Int? {
        if (normal.size < 3) return template
        val best = normal.take(5).mapNotNull { sets ->
            val near = workingWeight(exercise, sets)?.takeIf { if (isAssisted(exercise)) it <= weight / HEAVY else it >= weight * HEAVY }
            near?.let { heavySets(exercise, sets, it).maxOf { set -> set.reps } }
        }.sorted()
        if (best.isEmpty()) return null
        return best[(best.size - 1) / 2].coerceIn(LOWEST_GOAL, 20)
    }

    /**
     * What the next workout is asked for after [normal]. Also looks one workout back, so it falls late. When all were
     * much lighter than [weight], the hardest of them show the goal.
     */
    private fun shownGoal(exercise: Exercise, normal: List<List<WorkoutSet>>, weight: Float, template: Int): Int {
        fun goal(at: Float) = listOfNotNull(repsGoal(exercise, normal, at, template), repsGoal(exercise, normal.drop(1), at, template)).maxOrNull()
        val done = normal.take(5).mapNotNull { workingWeight(exercise, it) }
        val nearest = if (isAssisted(exercise)) done.minOrNull() else done.maxOrNull()
        return goal(weight) ?: nearest?.let(::goal) ?: template
    }

    fun step(exercise: Exercise, weight: Float): Float {
        fun uses(variants: Collection<String>) = variants.any { exercise.equipment.contains(it, ignoreCase = true) }
        val big = when {
            exercise.id in ONE_DUMBBELL || exercise.id in LEG_CURLS || exercise.id in FAST_BARBELL -> false
            uses(EquipmentType.BARBELL_VARIANTS) -> FullBody.slotOf(exercise) == LiftSlot.LEGS
            else -> with(EquipmentType) { uses(DUMBBELL_VARIANTS + CABLE_VARIANTS + MACHINE_VARIANTS + KETTLEBELL_VARIANTS) }
        }
        return if (big && weight >= LIGHT_LB) 10f else 5f
    }

    /**
     * Null when there is no weight to go by. Heavier than usual counts as the new level when two sets were done with
     * it, even when reps were missed. One top set or a light day changes nothing. Recovery workouts only tell the weight when there is nothing else, and never earn a step.
     * [templateGoal] is the top of the rep range until three normal workouts show the real one.
     */
    fun next(exercise: Exercise, history: LiftHistory, templateGoal: Int): NextWeight? {
        fun levels(workouts: List<List<WorkoutSet>>) = workouts.take(3).mapNotNull { workingWeight(exercise, it) }
        val usual = usualWeight(levels(history.normal).ifEmpty { levels(history.recovery) }) ?: return null
        val last = history.normal.firstOrNull().orEmpty()
        val lastWeight = workingWeight(exercise, last)
        val assisted = isAssisted(exercise)
        // The last workout is judged by what it was asked for, so that missing it again and again can't earn a step.
        val asked = shownGoal(exercise, history.normal.drop(1), usual, templateGoal)
        val cleared = lastWeight != null && heavySets(exercise, last, lastWeight).size >= HEAVY_SETS_NEEDED && !backedOff(exercise, last, lastWeight) &&
            loaded(exercise, last).filter { it.weight == lastWeight }.all { it.reps >= asked }
        val twice = lastWeight != null && loaded(exercise, last).count { if (assisted) it.weight <= lastWeight else it.weight >= lastWeight && it.reps >= 5 } >= 2
        val level = if (lastWeight == null || !cleared && !twice) usual else if (assisted) min(lastWeight, usual) else max(lastWeight, usual)
        val from = roundLoad(level, exercise.equipment)
        // Compared as shown: a usual 242 is asked for as 240, and doing that is enough.
        val lastShown = lastWeight?.let { roundLoad(it, exercise.equipment) }
        val earned = cleared && lastShown != null && if (assisted) lastShown <= from else lastShown >= from
        val goal = shownGoal(exercise, history.normal, level, templateGoal)
        val to = stepped(exercise, from)
        val change = "${formatLoad(abs(to - from))} lb"
        val here = "${formatLoad(from)} lb"
        return when {
            assisted && from <= 0f -> NextWeight(from, from, goal, false, "you need no help any more, try the real one")
            assisted && to <= 0f -> NextWeight(from, from, goal, false, if (earned) "try it without help, you hit all ${asked}s last time" else "hit $goal on every set, then try it without help")
            assisted && earned -> NextWeight(from, to, goal, true, "$change less help, you hit all ${asked}s last time")
            assisted -> NextWeight(from, from, goal, false, "stay at $here of help, hit $goal on every set to take $change off")
            earned -> NextWeight(from, to, goal, true, "up $change, you hit all ${asked}s last time")
            else -> NextWeight(from, from, goal, false, "stay at $here, hit $goal on every set to go up $change")
        }
    }

    /** One step on, as the sets will show it: light weights are rounded again when they are filled in. */
    private fun stepped(exercise: Exercise, from: Float): Float {
        val step = step(exercise, from)
        if (isAssisted(exercise)) return if (from <= step) 0f else from - step
        return generateSequence(from + step) { it + step }.map { roundLoad(it, exercise.equipment) }.first { it > from }
    }
}
