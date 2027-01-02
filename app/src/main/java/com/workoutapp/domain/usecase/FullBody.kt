package com.workoutapp.domain.usecase

import com.workoutapp.data.utils.ExerciseMapper
import com.workoutapp.domain.model.EquipmentType
import com.workoutapp.domain.model.Exercise
import com.workoutapp.domain.model.ExerciseCategory
import com.workoutapp.domain.model.LoadingPattern
import com.workoutapp.domain.model.MuscleGroup
import com.workoutapp.domain.model.SetPrescription
import com.workoutapp.domain.model.SetType
import com.workoutapp.domain.model.Workout
import com.workoutapp.domain.model.WorkoutExercise
import com.workoutapp.domain.model.WorkoutPrescription
import java.util.Date
import kotlin.random.Random

enum class LiftSlot { PUSH, PULL, LEGS, CORE }

/** What a strength workout is made of: a press, a pull, a leg exercise and two core exercises. */
object FullBody {
    const val BACK_RAISES = "v2_66"
    /** The id the Hevy import uses, so both add to the same history. */
    const val SIT_UPS = "hevy_sit_up"
    val CORE_IDS = listOf(BACK_RAISES, SIT_UPS)
    /** How many main lifts a workout has, and the position of everything that is none. */
    const val MAIN_LIFTS = 3

    private const val BARBELL_BENCH = "1"
    private const val DIPS = "27"
    private const val PULL_UPS = "7"
    private const val BENCH_OVERDUE_DAYS = 14
    /** How long a lift that stopped getting heavier is left alone. */
    private const val STUCK_REST_DAYS = 21
    /** Chest exercises that are no chest press. They can still be added by hand. */
    private val NO_PRESS = Regex("""\b(push press|fly|flye|flyes|crossover|pullover|shrug|row|chest pass)\b""", RegexOption.IGNORE_CASE)
    private val MAIN_SLOTS = listOf(LiftSlot.PUSH, LiftSlot.PULL, LiftSlot.LEGS)

    /**
     * Several exercises exist twice. These are the versions that hold the history. Deadlifts are here
     * and not under pull, so that they never come with a squat.
     */
    private val LEG_IDS = listOf(
        "hevy_squat__dumbbell_", "hevy_goblet_squat", "16", "custom_lmu_barbell_front_squat", "custom_lmu_hex_squat",
        "custom_lmu_bulgarian_split_squat", "custom_lmu_walking_lunges_db", "custom_lmu_squat_curl_db",
        "20", "hevy_seated_leg_curl__machine_", "10", "v2_90", "custom_lmu_dl_clean_uprow_superset"
    )

    /** Offered even when the user never switched them on. Exercises that came with an import are not switched on. */
    val EXTRA_IDS = LEG_IDS + CORE_IDS + DIPS + PULL_UPS

    // The gym's equipment list has no "Bodyweight", which keeps push-up variants out of gym workouts.
    private val NEEDS_NO_ENTRY = CORE_IDS + DIPS + PULL_UPS

    /** The same exercise a Hevy import would create, for phones that never had one. */
    fun sitUp(): Exercise {
        val mapping = ExerciseMapper.getMappingForExercise("Sit Up")
        return Exercise(
            id = SIT_UPS, name = "Sit Up", muscleGroups = mapping.muscleGroups, equipment = mapping.equipment, category = mapping.category,
            exerciseCategory = ExerciseCategory.deriveFrom(mapping.muscleGroups, mapping.category, "Sit Up"), isUserCreated = true
        )
    }

    fun canDo(exercise: Exercise, equipment: List<String>?): Boolean =
        equipment == null || exercise.id in NEEDS_NO_ENTRY || EquipmentType.canPerformExercise(exercise.equipment, equipment)

    /** Null for cardio, which is no strength exercise. */
    fun slotOf(exercise: Exercise): LiftSlot? = when {
        exercise.id in CORE_IDS -> LiftSlot.CORE
        exercise.id in LEG_IDS -> LiftSlot.LEGS
        else -> when (exercise.exerciseCategory) {
            ExerciseCategory.STRENGTH_PUSH -> LiftSlot.PUSH
            ExerciseCategory.STRENGTH_PULL -> LiftSlot.PULL
            ExerciseCategory.STRENGTH_LEGS -> LiftSlot.LEGS
            ExerciseCategory.CORE -> LiftSlot.CORE
            ExerciseCategory.CARDIO_CONDITIONING -> null
        }
    }

    /** Narrower than [slotOf]: the main lifts are chest and back, not triceps, shoulders or biceps. */
    private fun mainLifts(slot: LiftSlot, pool: List<Exercise>): List<Exercise> {
        val inSlot = pool.filter { slotOf(it) == slot }
        return when (slot) {
            LiftSlot.PUSH -> inSlot.filter {
                it.id == DIPS || it.muscleGroups.firstOrNull() == MuscleGroup.CHEST && !NO_PRESS.containsMatchIn(it.name)
            }
            LiftSlot.PULL -> inSlot.filter { it.muscleGroups.firstOrNull() == MuscleGroup.BACK && !it.name.contains("Fly", ignoreCase = true) }
            LiftSlot.LEGS -> inSlot.filter { it.id in LEG_IDS }.ifEmpty { inSlot }
            LiftSlot.CORE -> CORE_IDS.mapNotNull { id -> pool.firstOrNull { it.id == id } }
        }
    }

    /**
     * One workout from [pool], in training order. A slot without candidates is left out.
     * [avoid] is what a shuffle should get away from, and [plateaued] are lifts that rest for [STUCK_REST_DAYS] after
     * they were last done. Both give way when nothing else is left.
     */
    fun pick(
        pool: List<Exercise>, lastPerformed: Map<String, Date>,
        plateaued: kotlin.collections.Set<String>, avoid: kotlin.collections.Set<String>,
        now: Date = Date(), random: Random = Random.Default
    ): List<Exercise> {
        // A lift that was never trained needs the one new exercise, so the others stay with what is known.
        var usedNew = MAIN_SLOTS.any { slot -> mainLifts(slot, pool).let { all -> all.isNotEmpty() && all.none { it.id in lastPerformed } } }
        val main = MAIN_SLOTS.mapNotNull { slot ->
            val all = mainLifts(slot, pool)
            // Whether a new exercise is allowed comes first. The wishes below only choose among what is left.
            val allowed = if (slot == LiftSlot.PUSH || usedNew) all.filter { it.id in lastPerformed }.ifEmpty { all } else all
            val wanted = allowed.filterNot { it.id in avoid }.ifEmpty { allowed }
            val bench = wanted.firstOrNull { it.id == BARBELL_BENCH && benchIsOverdue(lastPerformed, now) }
            val candidates = wanted.filterNot { it.id in plateaued && isResting(it.id, lastPerformed, now) }.ifEmpty { wanted }
            val picked = bench ?: ExerciseFreshness.weightedRandom(candidates, { ExerciseFreshness.weight(it.id, lastPerformed, now) }, random)
            picked?.also { if (it.id !in lastPerformed) usedNew = true }
        }
        return main + mainLifts(LiftSlot.CORE, pool)
    }

    /** What can be done with [equipment]: the exercises that are switched on, and the ones every workout may use. */
    fun available(all: List<Exercise>, active: Collection<String>, equipment: List<String>?): List<Exercise> {
        val on = active.toHashSet()
        return all.filter { (it.id in on || it.id in EXTRA_IDS) && slotOf(it) != null && canDo(it, equipment) }
    }

    fun isComplete(exercises: List<Exercise>): Boolean = exercises.map(::slotOf).containsAll(MAIN_SLOTS)

    fun hasCore(exercises: List<Exercise>): Boolean = exercises.map { it.id }.containsAll(CORE_IDS)

    private fun benchIsOverdue(lastPerformed: Map<String, Date>, now: Date): Boolean {
        val days = ExerciseFreshness.daysSinceLastPerformed(BARBELL_BENCH, lastPerformed, now) ?: return false
        return days >= BENCH_OVERDUE_DAYS
    }

    private fun isResting(id: String, lastPerformed: Map<String, Date>, now: Date): Boolean {
        val days = ExerciseFreshness.daysSinceLastPerformed(id, lastPerformed, now) ?: return false
        return days < STUCK_REST_DAYS
    }

    /** The same every time, recovery weeks included. Null for other core exercises, which follow their history. */
    fun corePlan(exerciseId: String): WorkoutPrescription? =
        if (exerciseId !in CORE_IDS) null
        else WorkoutPrescription(List(2) { SetPrescription(SetType.WORKING, 25, 25) }, "2 sets of 25", LoadingPattern.FLAT, bodyweightOnly = true)

    /**
     * 0 for the press, 1 for the pull, 2 for legs, which decides sets and training block. The place belongs to
     * the kind of lift, so removing one does not move the others. Core and anything extra get [MAIN_LIFTS].
     */
    fun positions(exercises: List<Exercise>): List<Int> {
        val taken = mutableSetOf<LiftSlot>()
        return exercises.map { exercise ->
            val slot = slotOf(exercise)?.takeIf { it != LiftSlot.CORE && exercise in mainLifts(it, listOf(exercise)) }
            if (slot != null && taken.add(slot)) slot.ordinal else MAIN_LIFTS
        }
    }

    /** A main lift is swapped for another main lift. An accessory keeps to a shared muscle, so triceps do not become a row. */
    fun swapOptions(current: Exercise, pool: List<Exercise>): List<Exercise> {
        val slot = slotOf(current) ?: return emptyList()
        val others = pool.filter { it.id != current.id && slotOf(it) == slot }
        if (slot == LiftSlot.CORE) return others
        if (current in mainLifts(slot, listOf(current))) return mainLifts(slot, others)
        return others.filter { other -> other.muscleGroups.any { it in current.muscleGroups } }
    }

    /** "Full body", or the parts that were trained. Core only counts when there is nothing else. */
    fun title(exercises: List<Exercise>): String {
        val slots = exercises.mapNotNull(::slotOf).distinct().sorted()
        val main = slots - LiftSlot.CORE
        return when {
            main.size == 3 -> "Full body"
            main.isNotEmpty() -> main.joinToString(" and ") { it.name.lowercase() }.replaceFirstChar(Char::uppercase)
            slots.isNotEmpty() -> "Core"
            else -> "Strength"
        }
    }

    /**
     * Older builds also stored exercises nobody did. When no set is marked at all, a name still has to come from
     * somewhere, so everything counts. The "last done" dates have no such exception.
     */
    fun doneRows(workout: Workout): List<WorkoutExercise> =
        workout.exercises.filter { row -> row.sets.any { it.completed } }.ifEmpty { workout.exercises }

    fun done(workout: Workout): List<Exercise> = doneRows(workout).map { it.exercise }

    /** Workouts with a press for each one with a pull or legs. Only builds from before full body workouts read it. */
    fun pushPullRatio(workouts: List<Workout>): Float {
        val slots = workouts.map { done(it).map(::slotOf) }
        val pull = slots.count { LiftSlot.PULL in it || LiftSlot.LEGS in it }
        return if (pull == 0) 1f else slots.count { LiftSlot.PUSH in it }.toFloat() / pull
    }
}
