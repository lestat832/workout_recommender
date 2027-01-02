package com.workoutapp.scenario

import com.workoutapp.domain.model.Exercise
import com.workoutapp.domain.model.ExerciseCategory
import com.workoutapp.domain.model.ExerciseCategory.*
import com.workoutapp.domain.model.ExerciseProfile
import com.workoutapp.domain.model.GlobalProfile
import com.workoutapp.domain.model.MuscleGroup
import com.workoutapp.domain.model.MuscleGroup.*
import com.workoutapp.domain.model.MuscleGroupProfile
import com.workoutapp.domain.model.Set as WorkoutSet
import com.workoutapp.domain.model.SetType
import com.workoutapp.domain.model.Workout
import com.workoutapp.domain.model.WorkoutExercise
import com.workoutapp.domain.model.WorkoutFormat
import com.workoutapp.domain.model.WorkoutPrescription
import com.workoutapp.domain.model.WorkoutStatus
import com.workoutapp.domain.model.WorkoutType
import com.workoutapp.domain.repository.BlockStateRepository
import com.workoutapp.domain.repository.TrainingProfileRepository
import com.workoutapp.domain.repository.WorkoutRepository
import com.workoutapp.domain.usecase.BlockPeriodization
import com.workoutapp.domain.usecase.FullBody
import com.workoutapp.domain.usecase.LiftHistory
import com.workoutapp.domain.usecase.LiftSlot
import com.workoutapp.domain.usecase.ProfileComputerUseCase
import com.workoutapp.domain.usecase.Progression
import com.workoutapp.domain.usecase.SetPrefiller
import com.workoutapp.domain.usecase.StrengthSetPrescriber
import com.workoutapp.domain.usecase.isLoadedLift
import kotlinx.coroutines.runBlocking
import java.io.File
import java.lang.reflect.Proxy
import java.util.Date
import java.util.concurrent.TimeUnit
import kotlin.random.Random

internal const val GYM = 1L
internal val FULL_GYM = listOf("Barbell", "Dumbbell", "Cable", "Machine", "Bench", "Smith Machine", "Kettlebell", "Resistance Band", "Other")
/** A Monday, 18:00 UTC. Tests set the time zone to UTC, because blocks start on a local Monday. */
internal val FIRST_MONDAY = Date(1_800_295_200_000)
internal fun Date.plusDays(days: Int) = Date(time + TimeUnit.DAYS.toMillis(days.toLong()))
internal fun daysBetween(from: Date, to: Date) = TimeUnit.MILLISECONDS.toDays(to.time - from.time).toInt()

/** An exercise table, and for each exercise that was done before, how many days before the first session. */
internal class Table(val name: String, val all: List<Exercise>, val active: List<String>, val doneDaysAgo: Map<String, Int>) {
    fun pool(equipment: List<String> = FULL_GYM) = FullBody.available(all, active, equipment)
}

internal object Tables {
    private fun ex(id: String, name: String, equipment: String, category: ExerciseCategory, vararg muscles: MuscleGroup) =
        Exercise(id, name, muscles.toList(), equipment, WorkoutType.PULL, category)

    /** Made up, with the ids that [FullBody] knows by name. */
    val synthetic: Table = listOf(
        ex("1", "Barbell Bench Press", "Barbell", STRENGTH_PUSH, CHEST), ex("2", "Dumbbell Bench Press", "Dumbbell", STRENGTH_PUSH, CHEST),
        ex("3", "Incline Dumbbell Press", "Dumbbell", STRENGTH_PUSH, CHEST), ex("s_chest_machine", "Chest Press", "Machine", STRENGTH_PUSH, CHEST),
        ex("s_incline_machine", "Incline Chest Press", "Machine", STRENGTH_PUSH, CHEST), ex("27", "Dips", "Bodyweight", STRENGTH_PUSH, TRICEP),
        ex("s_pushup", "Push-Up", "Bodyweight", STRENGTH_PUSH, CHEST),
        ex("6", "Barbell Row", "Barbell", STRENGTH_PULL, BACK), ex("7", "Pull-ups", "Bodyweight", STRENGTH_PULL, BACK),
        ex("8", "Lat Pulldown", "Cable", STRENGTH_PULL, BACK), ex("9", "Seated Cable Row", "Cable", STRENGTH_PULL, BACK),
        ex("s_row_machine", "Row", "Machine", STRENGTH_PULL, BACK), ex("s_db_row", "Dumbbell Row", "Dumbbell", STRENGTH_PULL, BACK, BICEP),
        ex("hevy_squat__dumbbell_", "Squat (Dumbbell)", "Dumbbell", STRENGTH_LEGS, LEGS), ex("hevy_goblet_squat", "Goblet Squat", "Dumbbell", STRENGTH_LEGS, LEGS),
        ex("16", "Barbell Squat", "Barbell", STRENGTH_LEGS, LEGS), ex("custom_lmu_hex_squat", "Hex Squat", "Hex Bar", STRENGTH_LEGS, LEGS),
        ex("custom_lmu_bulgarian_split_squat", "Bulgarian Split Squat", "Dumbbell", STRENGTH_LEGS, LEGS),
        ex("20", "Leg Curls", "Machine", STRENGTH_LEGS, LEGS), ex("10", "Deadlifts", "Barbell", STRENGTH_PULL, BACK),
        ex("v2_66", "Back Raises", "Bodyweight", STRENGTH_PULL, BACK), ex("hevy_sit_up", "Sit Up", "Bodyweight", ExerciseCategory.CORE, MuscleGroup.CORE)
    ).let { all -> Table("synthetic", all, all.map { it.id }, all.mapIndexed { i, e -> e.id to 3 + i * 2 }.toMap()) }

    /** Only on the machine that has the export. Nothing but names and dates comes from it, never a weight. */
    val real: Table? = listOf(File("../private/strength-pool.tsv"), File("private/strength-pool.tsv")).firstOrNull { it.exists() }?.let { file ->
        val active = mutableListOf<String>()
        val last = mutableMapOf<String, Long>()
        val all = file.readLines().map { it.split("\t") }.map { f ->
            if (f[5] == "1") active += f[0]
            if (f[6] != "0") last[f[0]] = f[6].toLong()
            Exercise(
                f[0], f[1], f[2].split(",").filter { it.isNotBlank() }.map { MuscleGroup.valueOf(it.trim()) }, f[3],
                WorkoutType.PULL, ExerciseCategory.valueOf(f[4])
            )
        }
        val newest = last.values.maxOrNull() ?: 0L
        Table("real", all, active, last.mapValues { (_, at) -> 3 + TimeUnit.MILLISECONDS.toDays(newest - at).toInt() })
    }

    val every = listOfNotNull(synthetic, real)
}

/** What the client can lift for a few sets of 8: round numbers for a made-up, fairly strong person. */
internal fun ownWeight(exercise: Exercise, offset: Int): Float {
    if (!isLoadedLift(exercise.equipment)) return 0f
    val legs = FullBody.slotOf(exercise) == LiftSlot.LEGS
    val base = when {
        exercise.id == "v2_90" || "Clean" in exercise.name -> 95f
        exercise.equipment == "Dumbbell" -> 50f
        exercise.equipment == "Hex Bar" || legs && exercise.equipment == "Barbell" -> 205f
        exercise.equipment == "Barbell" -> 155f
        exercise.equipment == "Kettlebell" -> 53f
        else -> 120f
    }
    return base + if (exercise.equipment == "Dumbbell") offset * 2.5f else offset * 5f
}

/** How much harder [to] is than [from]. On an assisted exercise more weight is more help. */
internal fun gain(exercise: Exercise, from: Float, to: Float): Float = (to - from) * harder(exercise)
private fun harder(exercise: Exercise) = if (Progression.isAssisted(exercise)) -1 else 1

/** What a client does with the rows the app filled in. [own] is the weight from [ownWeight], [harder] is -1 where more weight is easier. */
internal class Client(
    val name: String,
    /** Days after the first Monday. */
    val days: List<Int>,
    /** Weights, as a share of the working weight, of the sessions before the app took over. */
    val before: List<Float> = List(4) { 1f },
    val isNew: Boolean = false,
    val lift: (rows: List<WorkoutSet>, own: Float, harder: Int) -> List<WorkoutSet> = { rows, _, _ -> rows }
)

internal object Clients {
    fun week(perWeek: Int, weeks: Int) = (0 until weeks).flatMap { w -> listOf(0, 2, 4).take(perWeek).map { w * 7 + it } }
    private val threeTimes = week(3, 12)

    private fun reps(max: List<Int>): (List<WorkoutSet>, Float, Int) -> List<WorkoutSet> = { rows, own, harder ->
        // Lighter than the own weight gives about one rep for every 3%.
        rows.mapIndexed { i, set ->
            val extra = if (own > 0f) (((own - set.weight) * harder / own).coerceAtLeast(0f) * 33).toInt() else 0
            set.copy(reps = minOf(set.reps, max.getOrElse(i) { max.last() } + extra))
        }
    }

    val asPlanned = Client("does as planned", threeTimes)
    val onePlus = Client("one rep over the top", threeTimes) { rows, _, _ -> rows.map { it.copy(reps = it.reps + 1) } }
    val addsFive = Client("adds 5 lb on his own", threeTimes) { rows, _, harder -> rows.map { if (it.weight > 0f) it.copy(weight = it.weight + 5f * harder) else it } }
    val misses = Client("misses: 7, 6, 5, 5", threeTimes, lift = reps(listOf(7, 6, 5, 5)))
    val missesBadly = Client("misses: 4, 4, 3, 3", threeTimes, lift = reps(listOf(4, 4, 3, 3)))
    val onceAWeek = Client("once a week", week(1, 12))
    val holiday = Client("holiday in weeks 6 and 7", threeTimes.filter { it / 7 !in 5..6 })
    val newcomer = Client("new to the app", threeTimes, isNew = true)
    val rampsUp = Client("ramps to one top set", threeTimes, before = listOf(0.7f, 0.8f, 0.9f, 1f))
    val rampsAndHolds = Client("ramps, then holds", threeTimes, before = listOf(0.6f, 0.8f, 1f, 1f, 1f))
    /** Everyone whose lifts are finished as the app fills them in. */
    val obedient = listOf(asPlanned, onceAWeek, holiday, newcomer, rampsUp, rampsAndHolds)
    val all = obedient + listOf(onePlus, addsFive, misses, missesBadly)
}

internal class Lift(val exercise: Exercise, val position: Int, val plan: WorkoutPrescription, val rows: List<WorkoutSet>, val done: List<WorkoutSet>) {
    /** Null when the app names no weight and the client has to know it. */
    val suggested: Float? get() = rows.maxOf { it.weight }.takeIf { it > 0f }
    val targetReps: Int get() = plan.workingSets.maxOf { it.targetRepsMax }
}
internal class Session(val date: Date, val state: BlockPeriodization.State, val lifts: List<Lift>) {
    val main get() = lifts.filter { it.position < FullBody.MAIN_LIFTS }
}

/**
 * Runs the app's own code session after session. The steps between are those of GenerateWorkoutUseCase, and of
 * buildPrescriptions, updateAfterCompletion and updateBlock in WorkoutViewModel. Those read the real clock
 * (`Date()`), so the steps are repeated here with the day of the simulation. ProfileComputerUseCase reads the
 * clock only for weekly volume and streaks, which no plan uses.
 */
internal fun simulate(table: Table, client: Client, seed: Int, equipment: List<String> = FULL_GYM): List<Session> = runBlocking {
    val random = Random(seed)
    val offset = seed % 5
    val pool = table.pool(equipment)
    val workouts = FakeWorkouts()
    val profiles = FakeProfiles()
    val blocks = FakeBlocks()
    val computer = ProfileComputerUseCase(workouts, profiles, blocks)
    if (!client.isNew) {
        pool.filter { it.id in table.doneDaysAgo }.forEach { exercise ->
            val own = ownWeight(exercise, offset)
            // Five earlier sessions, the last two at the weight of today: a pattern, and no plateau yet.
            listOf(0f, 0f, 5f, 5f, 10f).forEachIndexed { i, less ->
                val sets = client.before.map { share ->
                    // Easier was less weight, or more help.
                    val w = if (own == 0f) 0f else if (harder(exercise) > 0) (own - less) * share else (own + less) * (2 - share)
                    WorkoutSet(8, kotlin.math.round(w / 2.5f) * 2.5f, true)
                }
                val at = FIRST_MONDAY.plusDays(-table.doneDaysAgo.getValue(exercise.id) - i * 9)
                workouts.done += Workout("old_${exercise.id}_$i", at, WorkoutType.PULL, WorkoutStatus.COMPLETED, GYM, exercises = listOf(
                    WorkoutExercise("old_${exercise.id}_$i", "old", exercise, sets)
                ))
            }
        }
        computer.recomputeFullProfile()
    }
    client.days.mapIndexed { n, day ->
        val now = FIRST_MONDAY.plusDays(day)
        blocks.now = now
        // GenerateWorkoutUseCase
        val known = profiles.getExerciseProfiles(pool.map { it.id }).associateBy { it.exerciseId }
        val plateaued = known.filterValues { it.plateauFlag }.keys
        val picked = FullBody.pick(pool, workouts.lastPerformed(), plateaued, emptySet(), now, random)
        val (start, number) = blocks.getState(GYM) ?: (now to 1)
        val state = BlockPeriodization.computeState(start, number, workouts.newestFirst().firstOrNull()?.date, now)
        // WorkoutViewModel.buildPrescriptions
        val histories = workouts.getLiftHistory(picked, blocks.recoveryWorkoutIds())
        val positions = FullBody.positions(picked)
        val lifts = picked.mapIndexed { i, exercise ->
            val plan = StrengthSetPrescriber.plan(
                exercise, positions[i], known[exercise.id], histories.getValue(exercise.id), state.weekInBlock, state.isDeloadWeek
            )
            val rows = SetPrefiller.fromPrescription(plan, exercise.equipment)
            val own = ownWeight(exercise, offset)
            // No weight from the app: the client enters the own one.
            val filled = if (rows.all { it.weight == 0f }) rows.map { it.copy(weight = own) } else rows
            val done = if (positions[i] < FullBody.MAIN_LIFTS) client.lift(filled, own, harder(exercise)) else filled
            Lift(exercise, positions[i], plan, rows, done.map { it.copy(completed = true) })
        }
        // WorkoutViewModel.updateAfterCompletion
        val id = "w$n"
        workouts.done += Workout(id, now, WorkoutType.PULL, WorkoutStatus.COMPLETED, GYM, exercises = lifts.mapIndexed { i, l ->
            WorkoutExercise("$id-$i", id, l.exercise, l.done)
        })
        if (state.isDeloadWeek) blocks.markRecovery(id)
        computer.updateAfterWorkout(id)
        // WorkoutViewModel.updateBlock
        val existing = blocks.getState(GYM)
        when {
            existing == null -> blocks.setState(GYM, now, 1)
            state.deloadReason == BlockPeriodization.DeloadReason.EXTENDED_ABSENCE -> blocks.setState(GYM, now, existing.second + 1)
            state.weekInBlock == 4 -> blocks.advanceBlock(GYM)
        }
        Session(now, state, lifts)
    }
}

/** Fails on every call the simulation does not expect, so nothing gets a made-up answer. */
private inline fun <reified T> unexpected(): T = Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
    error("${T::class.java.simpleName}.${method.name} is not part of the simulation")
} as T

private class FakeWorkouts : WorkoutRepository by unexpected() {
    val done = mutableListOf<Workout>()
    fun newestFirst() = done.sortedByDescending { it.date }
    fun lastPerformed(): Map<String, Date> =
        newestFirst().asReversed().flatMap { w -> w.exercises.filter { e -> e.sets.any { it.completed } }.map { it.exercise.id to w.date } }.toMap()
    override suspend fun getAllCompletedWorkoutsWithExercises() = newestFirst()
    override suspend fun getLiftHistory(exercises: List<Exercise>, recoveryIds: Collection<String>): Map<String, LiftHistory> {
        val strength = newestFirst().filter { it.status == WorkoutStatus.COMPLETED && it.format == WorkoutFormat.STRENGTH }
        return exercises.associate { exercise ->
            exercise.id to LiftHistory.of(exercise, strength.flatMap { w -> w.exercises.filter { it.exercise.id == exercise.id }.map { w.id to it.sets } }, recoveryIds)
        }
    }
    override suspend fun getWorkoutById(id: String) = done.firstOrNull { it.id == id }
}

private class FakeProfiles : TrainingProfileRepository by unexpected() {
    private val profiles = mutableMapOf<String, ExerciseProfile>()
    override suspend fun getExerciseProfiles(exerciseIds: List<String>) = exerciseIds.mapNotNull { profiles[it] }
    override suspend fun saveExerciseProfiles(profiles: List<ExerciseProfile>) = profiles.forEach { this.profiles[it.exerciseId] = it }
    override suspend fun saveMuscleGroupProfiles(profiles: List<MuscleGroupProfile>) = Unit
    override suspend fun saveGlobalProfile(profile: GlobalProfile) = Unit
    override suspend fun deleteAndRebuildProfiles(
        exerciseProfiles: List<ExerciseProfile>, muscleGroupProfiles: List<MuscleGroupProfile>, globalProfile: GlobalProfile
    ) {
        profiles.clear()
        saveExerciseProfiles(exerciseProfiles)
    }
}

/** BlockStateRepositoryImpl without SharedPreferences. */
private class FakeBlocks : BlockStateRepository {
    var now = FIRST_MONDAY
    private var state: Pair<Date, Int>? = null
    private val recovery = mutableSetOf<String>()
    override suspend fun getState(gymId: Long) = state
    override suspend fun setState(gymId: Long, blockStartDate: Date, blockNumber: Int) { state = blockStartDate to blockNumber }
    override suspend fun advanceBlock(gymId: Long) { state = BlockPeriodization.nextMondayAfter(now) to (state?.second ?: 1) + 1 }
    override suspend fun markRecovery(workoutId: String) { recovery += workoutId }
    override suspend fun recoveryWorkoutIds(): Set<String> = recovery.toSet()
}
