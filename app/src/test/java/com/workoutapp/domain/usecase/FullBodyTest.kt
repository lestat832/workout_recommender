package com.workoutapp.domain.usecase

import com.workoutapp.data.utils.HevyExerciseData
import com.workoutapp.data.utils.HevySetData
import com.workoutapp.data.utils.HevyWorkoutData
import com.workoutapp.domain.model.Exercise
import com.workoutapp.domain.model.ExerciseCategory
import com.workoutapp.domain.model.ExerciseCategory.*
import com.workoutapp.domain.model.MuscleGroup
import com.workoutapp.domain.model.MuscleGroup.*
import com.workoutapp.domain.model.Set as WorkoutSet
import com.workoutapp.domain.model.SetType
import com.workoutapp.domain.model.Workout
import com.workoutapp.domain.model.WorkoutExercise
import com.workoutapp.domain.model.WorkoutFormat
import com.workoutapp.domain.model.WorkoutStatus
import com.workoutapp.domain.model.WorkoutType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Date
import java.util.concurrent.TimeUnit
import kotlin.random.Random

class FullBodyTest {
    private val now = Date(1_800_000_000_000)
    private fun daysAgo(days: Long) = Date(now.time - TimeUnit.DAYS.toMillis(days))
    private fun ex(id: String, category: ExerciseCategory, vararg muscles: MuscleGroup, equipment: String = "Machine", name: String = id) =
        Exercise(id, name, muscles.toList(), equipment, WorkoutType.PULL, category)

    private val bench = ex("1", STRENGTH_PUSH, CHEST, equipment = "Barbell")
    private val incline = ex("3", STRENGTH_PUSH, CHEST)
    private val dips = ex("27", STRENGTH_PUSH, TRICEP, equipment = "Bodyweight")
    private val pushdown = ex("29", STRENGTH_PUSH, TRICEP)
    private val pushPress = ex("custom_heavy_db_push_press", STRENGTH_PUSH, CHEST, SHOULDER, TRICEP, name = "Heavy DB Push Press")
    private val row = ex("9", STRENGTH_PULL, BACK)
    private val pulldown = ex("8", STRENGTH_PULL, BACK)
    private val curl = ex("22", STRENGTH_PULL, BICEP)
    private val deadlift = ex("10", STRENGTH_PULL, BACK, equipment = "Barbell")
    private val squat = ex("hevy_squat__dumbbell_", STRENGTH_LEGS, LEGS)
    private val otherLeg = ex("39", STRENGTH_LEGS, LEGS)
    private val backRaises = ex("v2_66", STRENGTH_PULL, BACK, equipment = "Bodyweight")
    private val sitUps = ex("hevy_sit_up", ExerciseCategory.CORE, MuscleGroup.CORE, equipment = "Bodyweight")
    private val pool = listOf(bench, incline, dips, pushdown, pushPress, row, pulldown, curl, deadlift, squat, otherLeg, backRaises, sitUps)
    private val done = pool.associate { it.id to daysAgo(6) }

    private fun pick(
        from: List<Exercise> = pool, last: Map<String, Date> = done, plateaued: List<String> = emptyList(), avoid: List<String> = emptyList(), seed: Int = 1
    ) = FullBody.pick(from, last, plateaued.toHashSet(), avoid.toHashSet(), now, Random(seed))

    @Test fun `every workout is a press, a pull, legs and the two core exercises, in that order`() = repeat(200) { seed ->
        val picked = pick(seed = seed)
        assertEquals(listOf(LiftSlot.PUSH, LiftSlot.PULL, LiftSlot.LEGS, LiftSlot.CORE, LiftSlot.CORE), picked.map(FullBody::slotOf))
        assertTrue(picked[0].id, picked[0] in listOf(bench, incline, dips))
        assertTrue(picked[1].id, picked[1] in listOf(row, pulldown))
        assertTrue(picked[2].id, picked[2] in listOf(squat, deadlift))
        assertEquals(listOf(backRaises, sitUps), picked.drop(3))
    }

    @Test fun `an empty slot is left out and the rest still comes`() {
        assertEquals(listOf(LiftSlot.PUSH, LiftSlot.LEGS), pick(listOf(bench, squat)).map(FullBody::slotOf))
        assertEquals(emptyList<Exercise>(), pick(emptyList()))
    }

    @Test fun `any leg exercise will do when none on the list is available`() =
        assertEquals(listOf(otherLeg), pick(listOf(otherLeg)))

    @Test fun `bench comes up after two weeks, unless it is being shuffled away`() {
        val overdue = done + (bench.id to daysAgo(14))
        repeat(50) { assertEquals(bench, pick(last = overdue, seed = it)[0]) }
        repeat(50) { assertFalse(pick(last = overdue, avoid = listOf(bench.id), seed = it)[0] == bench) }
    }

    @Test fun `a new exercise is never the press, and there is at most one`() = repeat(200) { seed ->
        val picked = pick(last = mapOf(bench.id to daysAgo(6), pulldown.id to daysAgo(6), squat.id to daysAgo(6)), seed = seed)
        assertEquals(bench, picked[0])
        assertTrue(picked.take(3).count { it !in listOf(bench, pulldown, squat) } <= 1)
    }

    @Test fun `bench is not forced on someone who never did it`() = repeat(50) { seed ->
        val picked = pick(last = mapOf(incline.id to daysAgo(6), squat.id to daysAgo(6)), seed = seed)
        assertEquals(incline, picked[0])
        assertEquals("the new pull was the one new exercise", squat, picked[2])
    }

    @Test fun `avoiding and plateaus never bring in a new press`() = repeat(50) { seed ->
        val last = mapOf(incline.id to daysAgo(6), row.id to daysAgo(6), squat.id to daysAgo(6))
        assertEquals(incline, pick(last = last, avoid = listOf(incline.id), plateaued = listOf(incline.id), seed = seed)[0])
    }

    @Test fun `with no history at all it still picks`() = assertEquals(5, pick(last = emptyMap()).size)

    @Test fun `a recent exercise is rare but possible`() {
        val last = done + (row.id to daysAgo(1))
        val rows = (0 until 1000).count { pick(last = last, seed = it)[1] == row }
        assertTrue("$rows", rows in 15..90)   // 0.05 against 1.0 is about 48
    }

    @Test fun `complete means all three main lifts`() {
        assertTrue(FullBody.isComplete(listOf(bench, row, squat)))
        assertTrue(FullBody.hasCore(listOf(bench, backRaises, sitUps)))
        assertFalse(FullBody.hasCore(listOf(bench, backRaises)))
        assertFalse(FullBody.isComplete(listOf(bench, row, backRaises, sitUps)))
        assertFalse(FullBody.isComplete(emptyList()))
    }

    @Test fun `flies and combos are no press`() = repeat(50) { seed ->
        val others = listOf("Incline Chest Fly (Dumbbell)", "Bench / Shrug", "Pushup Row", "Cable Crossover").map { ex(it, STRENGTH_PUSH, CHEST) }
        assertEquals(incline, pick(listOf(incline) + others, last = emptyMap(), seed = seed)[0])
    }

    @Test fun `a press with a longer word in its name is still a press`() {
        val narrow = ex("Narrow Bench Press", STRENGTH_PUSH, CHEST)
        assertEquals(narrow, pick(listOf(narrow), last = emptyMap())[0])
    }

    @Test fun `the one new exercise goes to the lift that has nothing else`() = repeat(100) { seed ->
        val last = mapOf(bench.id to daysAgo(6), row.id to daysAgo(6))
        assertEquals("no leg exercise was ever done, so the pull stays familiar", row, pick(last = last, seed = seed)[1])
    }

    @Test fun `a main lift is never swapped for an accessory`() =
        assertEquals(emptyList<Exercise>(), FullBody.swapOptions(dips, listOf(dips, pushdown)))

    @Test fun `what is available`() {
        val fly = ex("custom_trx_y_fly", STRENGTH_PULL, BACK, BICEP, name = "TRX Y Fly")
        val run = ex("run", CARDIO_CONDITIONING, LEGS)
        val all = pool + fly + run
        val gym = listOf("Barbell", "Machine")
        assertEquals("extras need no switch, others do", listOf(dips, deadlift, squat, backRaises, sitUps), FullBody.available(all, emptyList(), gym))
        assertFalse(run in FullBody.available(all, all.map { it.id }, gym))
        assertEquals("a fly is no row", listOf(LiftSlot.CORE, LiftSlot.CORE), pick(listOf(fly, backRaises, sitUps)).map(FullBody::slotOf))
    }

    @Test fun `stuck and avoided exercises give way when there is another`() = repeat(50) { seed ->
        assertEquals(row, pick(plateaued = listOf(pulldown.id), seed = seed)[1])
        assertEquals(row, pick(avoid = listOf(pulldown.id), seed = seed)[1])
        assertEquals(pulldown, pick(listOf(pulldown), avoid = listOf(pulldown.id), seed = seed)[0])
    }

    @Test fun `a stuck lift rests three weeks and then comes back`() {
        fun rows(days: Long) = (0 until 200).count { pick(last = done + (pulldown.id to daysAgo(days)), plateaued = listOf(pulldown.id), seed = it)[1] == pulldown }
        assertEquals(0, rows(20))
        assertTrue(rows(21) > 50)
    }

    @Test fun `bench keeps its two weeks even when stuck`() {
        fun benches(days: Long) = (0 until 200).count { pick(last = done + (bench.id to daysAgo(days)), plateaued = listOf(bench.id), seed = it)[0] == bench }
        assertEquals(0, benches(13))
        assertEquals(200, benches(14))
    }

    @Test fun `when every lift of a kind is resting, one of them still comes`() =
        assertTrue(pick(from = listOf(bench, row, squat), plateaued = listOf(row.id))[1] == row)

    @Test fun `four bodyweight exercises need no equipment entry`() {
        val gym = listOf("Barbell", "Machine")
        listOf(dips, ex("7", STRENGTH_PULL, BACK, equipment = "Bodyweight"), backRaises, sitUps).forEach { assertTrue(it.id, FullBody.canDo(it, gym)) }
        assertFalse(FullBody.canDo(ex("5", STRENGTH_PUSH, CHEST, equipment = "Bodyweight"), gym))
        assertTrue("no gym known", FullBody.canDo(ex("5", STRENGTH_PUSH, CHEST, equipment = "Bodyweight"), null))
    }

    @Test fun `a swap stays in its group`() {
        assertEquals("a press for a press", listOf(incline, dips), FullBody.swapOptions(bench, pool))
        assertEquals(listOf(bench, incline), FullBody.swapOptions(dips, pool))
        assertEquals("triceps for triceps", listOf(dips, pushPress), FullBody.swapOptions(pushdown, pool))
        assertEquals(listOf(pulldown), FullBody.swapOptions(row, pool))
        assertEquals(listOf(squat), FullBody.swapOptions(deadlift, pool))
        assertEquals(listOf(sitUps), FullBody.swapOptions(backRaises, pool))
    }

    @Test fun `the title says what was trained`() {
        assertEquals("Full body", FullBody.title(listOf(squat, bench, row, sitUps)))
        assertEquals("Push and legs", FullBody.title(listOf(bench, squat, backRaises)))
        assertEquals("Push and pull", FullBody.title(listOf(curl, bench)))
        assertEquals("Pull and legs", FullBody.title(listOf(row, deadlift)))
        assertEquals("Push", FullBody.title(listOf(bench)))
        assertEquals("Core", FullBody.title(listOf(sitUps, backRaises)))
        assertEquals("Strength", FullBody.title(emptyList()))
        assertNull(FullBody.slotOf(ex("run", CARDIO_CONDITIONING, LEGS)))
    }

    @Test fun `the sit up this app creates is the one a Hevy import adds to`() {
        val sitUp = FullBody.sitUp()
        val hevy = HevyWorkoutData("Test", now, now, 25, listOf(
            HevyExerciseData("Sit Up", listOf(HevySetData(0, "normal", 0f, 25, null, null, null)))
        ))
        val plan = HevyImportPlanner.plan(listOf(hevy), emptyList(), listOf(sitUp), 1L)
        assertEquals(emptyList<Exercise>(), plan.newExercises)
        assertEquals(FullBody.SIT_UPS, plan.fresh.single().exercises.single().exercise.id)
        assertEquals(LiftSlot.CORE, FullBody.slotOf(sitUp))
    }

    private fun workout(vararg rows: Pair<Exercise, Boolean>) = Workout(
        "w", now, WorkoutType.PULL, WorkoutStatus.COMPLETED, 1L, WorkoutFormat.STRENGTH,
        exercises = rows.mapIndexed { i, (exercise, finished) -> WorkoutExercise("$i", "w", exercise, listOf(WorkoutSet(8, 100f, finished))) }
    )

    @Test fun `an exercise without a finished set was not done`() {
        assertEquals(listOf(squat), FullBody.done(workout(squat to true, row to false)))
        assertEquals("nothing marked: all of it", listOf(squat, row), FullBody.done(workout(squat to false, row to false)))
    }

    @Test fun `the ratio comes from what was trained and not from the stored type`() {
        val press = workout(bench to true)
        val all = workout(bench to true, row to true, squat to true)
        assertEquals(1f, FullBody.pushPullRatio(listOf(all, all)))
        assertEquals(2f, FullBody.pushPullRatio(listOf(all, press)))
        assertEquals(1f, FullBody.pushPullRatio(emptyList()))
    }

    @Test fun `back raises and sit ups are always two sets of 25`() {
        FullBody.CORE_IDS.forEach { id ->
            val plan = FullBody.corePlan(id)!!
            assertEquals(listOf(25 to 25, 25 to 25), plan.sets.map { it.targetRepsMin to it.targetRepsMax })
            assertTrue(plan.sets.all { it.setType == SetType.WORKING && it.recommendedWeight == null })
        }
        assertNull(FullBody.corePlan("custom_plank"))
    }

    @Test fun `only the first press, pull and leg exercise are main lifts`() {
        assertEquals(listOf(0, 1, 2, 3, 3), FullBody.positions(listOf(bench, row, squat, backRaises, sitUps)))
        assertEquals("press removed", listOf(1, 2, 3, 3), FullBody.positions(listOf(row, squat, backRaises, sitUps)))
        assertEquals("curls added", listOf(1, 2, 3, 3), FullBody.positions(listOf(row, squat, backRaises, curl)))
        assertEquals("a second press", listOf(0, 1, 2, 3), FullBody.positions(listOf(bench, row, squat, incline)))
    }
}
