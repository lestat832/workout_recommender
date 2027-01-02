package com.workoutapp.domain.usecase

import com.workoutapp.domain.model.Exercise
import com.workoutapp.domain.model.ExerciseCategory
import com.workoutapp.domain.model.ExerciseProfile
import com.workoutapp.domain.model.LoadingPattern
import com.workoutapp.domain.model.MuscleGroup
import com.workoutapp.domain.model.SetType
import com.workoutapp.domain.model.WorkoutPrescription
import com.workoutapp.domain.model.WorkoutType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.workoutapp.domain.model.Set as WorkoutSet

/** The coach line and the sets below it are read together, so they must name the same weight. */
class StrengthSetPrescriberTest {
    private fun lift(
        id: String, equipment: String = "Barbell", category: ExerciseCategory = ExerciseCategory.STRENGTH_PUSH,
        muscle: MuscleGroup = MuscleGroup.CHEST, name: String = id
    ) = Exercise(id, name, listOf(muscle), equipment, WorkoutType.PULL, category)

    private val incline = lift("3", "Dumbbell")
    private val bench = lift("1")
    private val pulldown = lift("8", "Cable", ExerciseCategory.STRENGTH_PULL, MuscleGroup.BACK)
    private val pullUps = lift("7", "Bodyweight", ExerciseCategory.STRENGTH_PULL, MuscleGroup.BACK)
    private val assisted = lift("v2_74", "Machine", ExerciseCategory.STRENGTH_PULL, MuscleGroup.BACK, "Pull Up (Assisted)")

    private fun flat(weight: Number, reps: Int) = List(4) { WorkoutSet(reps, weight.toFloat(), true) }
    private fun history(vararg workouts: List<WorkoutSet>) = LiftHistory(workouts.toList())
    private fun steady(weight: Number) = LiftHistory(List(5) { flat(weight, 8) })
    /** A rep short every time, so the weight stays. */
    private fun held(weight: Number) = LiftHistory(List(5) { flat(weight, 7) })

    private fun profile(
        exercise: Exercise, pattern: LoadingPattern = LoadingPattern.FLAT, sets: Int = 4, workingWeight: Float? = null, warmupWeight: Float? = null,
        sessions: Int = 5
    ): ExerciseProfile {
        val bodyweight = exercise.equipment == "Bodyweight"
        return ExerciseProfile(
            exercise.id, pattern, currentWorkingWeight = workingWeight, warmupWeight = warmupWeight, bodyweightOnly = bodyweight,
            preferredWorkingSets = sets, preferredRepsMin = 8, preferredRepsMax = if (bodyweight) 10 else 8, strengthSessionCount = sessions
        )
    }

    private fun plan(exercise: Exercise, history: LiftHistory, profile: ExerciseProfile? = profile(exercise), position: Int = 0, week: Int = 1, deload: Boolean = false) =
        StrengthSetPrescriber.plan(exercise, position, profile, history, week, deload)
    private fun WorkoutPrescription.weights() = workingSets.map { it.recommendedWeight }
    private fun topSet(plan: WorkoutPrescription, equipment: String) = SetPrefiller.fromPrescription(plan, equipment).maxOf { it.weight }

    @Test fun `an earned step is in the sets and in the text`() {
        val plan = plan(incline, steady(120))
        assertEquals(List(4) { 130f }, plan.weights())
        assertEquals("up 10 lb, you hit all 8s last time", plan.rationale)
        assertEquals(List(4) { 8 }, plan.workingSets.map { it.targetRepsMax })
    }

    @Test fun `a miss holds weight and goal, in every week`() = listOf(1, 2, 3).forEach { week ->
        val plan = plan(incline, LiftHistory(listOf(flat(120, 7)) + steady(120).normal), week = week)
        assertEquals(List(4) { 120f }, plan.weights())
        assertEquals(List(4) { 8 }, plan.workingSets.map { it.targetRepsMax })
        assertEquals("stay at 120 lb, hit 8 on every set to go up 10 lb", plan.rationale)
    }

    @Test fun `a recovery week starts from the usual weight, and the step comes after it`() {
        assertEquals(setOf(95f), plan(incline, steady(120), week = 4, deload = true).weights().toSet())
        val after = LiftHistory(steady(120).normal, listOf(flat(95, 8)))
        assertEquals(setOf(130f), plan(incline, after).weights().toSet())
    }

    @Test fun `an exercise added by hand earns its step in a recovery week too`() {
        val plan = plan(incline, steady(120), position = FullBody.MAIN_LIFTS, week = 4, deload = true)
        assertEquals(setOf(130f), plan.weights().toSet())
        assertEquals("up 10 lb, you hit all 8s last time", plan.rationale)
    }

    @Test fun `recovery on an assisted machine keeps the help and takes reps off`() {
        val plan = plan(assisted, LiftHistory(List(5) { flat(60, 10) }), position = 1, week = 4, deload = true)
        assertEquals(setOf(60f), plan.weights().toSet())
        assertTrue(plan.workingSets.all { it.targetRepsMax == 8 })
        assertTrue(plan.rationale, "fewer reps" in plan.rationale)
    }

    @Test fun `an assisted exercise is always flat, whatever its pattern was`() {
        val done = LiftHistory(List(5) { flat(60, 10) })
        LoadingPattern.entries.forEach { pattern ->
            assertEquals("$pattern", List(4) { 50f }, plan(assisted, done, profile(assisted, pattern, warmupWeight = 20f), position = 1).sets.map { it.recommendedWeight })
        }
    }

    @Test fun `old bodyweight entries never become added weight, whatever the profile says`() {
        val old = LiftHistory(listOf(flat(0, 8), flat(190, 8), flat(190, 8)).map { Progression.realSets(pullUps, it) })
        listOf(null, profile(pullUps, workingWeight = 190f, warmupWeight = 95f)).forEach { stale ->
            val plan = plan(pullUps, old, stale, position = 1)
            assertTrue(plan.sets.all { it.recommendedWeight == null })
            assertEquals("bodyweight — progress by adding reps", plan.rationale)
        }
    }

    @Test fun `climbing sets end on the earned weight`() {
        val climb = listOf(140, 150, 160, 170).map { WorkoutSet(8, it.toFloat(), true) }
        val plan = plan(pulldown, LiftHistory(List(5) { climb }), profile(pulldown, pattern = LoadingPattern.ASCENDING_RAMP), position = 1)
        assertEquals(180f, plan.weights().last())
        assertEquals(plan.weights().filterNotNull().sorted(), plan.weights())
    }

    @Test fun `doing exactly what the app asks earns the next step, in every pattern`() {
        val patterns = listOf(LoadingPattern.FLAT, LoadingPattern.ASCENDING_RAMP, LoadingPattern.RAMP_AND_HOLD)
        for (pattern in patterns) for (sets in 2..6) for (weight in listOf(60, 90, 145, 162, 170, 182, 192, 205, 222, 242, 265))
            earnsEveryTime(bench, weight, profile(bench, sets = sets, pattern = pattern, warmupWeight = weight * 0.6f))
        earnsEveryTime(assisted, 69, profile(assisted))
    }

    /** Three times: ask, do what the rows say, ask again. */
    private fun earnsEveryTime(exercise: Exercise, weight: Int, profile: ExerciseProfile) {
        var history = held(weight).normal
        repeat(3) { time ->
            val asked = plan(exercise, LiftHistory(history), profile)
            history = listOf(SetPrefiller.fromPrescription(asked, exercise.equipment).map { it.copy(completed = true) }) + history
            val next = Progression.next(exercise, LiftHistory(history), 8)!!
            assertTrue("${profile.loadingPattern}, ${profile.preferredWorkingSets} sets, $weight lb, time ${time + 1}: ${asked.weights()}", next.earned)
        }
    }

    @Test fun `warm-ups go to the nearest 5 lb like ramps`() {
        val plan = plan(pulldown, held(170), profile(pulldown, pattern = LoadingPattern.RAMP_AND_HOLD, warmupWeight = 132.5f), position = 1)
        assertEquals(130f, plan.sets.first { it.setType == SetType.WARMUP }.recommendedWeight)
    }

    @Test fun `workouts without a usable weight ask for one on a lift that takes weight`() {
        listOf(listOf(WorkoutSet(1, 225f, true)), flat(0, 10)).forEach { done ->
            val press = plan(bench, LiftHistory(List(3) { done }), week = 2)
            assertEquals("find a weight you can do for 8", press.rationale)
            assertEquals(List(4) { 8 to null }, press.workingSets.map { it.targetRepsMax to it.recommendedWeight })
            assertEquals("find a weight you can do for 10", plan(pulldown, LiftHistory(List(3) { done }), position = 1).rationale)
        }
        assertEquals("bodyweight — progress by adding reps", plan(pullUps, history(listOf(WorkoutSet(2, 45f, true))), position = 1).rationale)
    }

    @Test fun `a warm-up is always lighter than the working weight`() {
        val plan = plan(bench, steady(135), profile(bench, warmupWeight = 135f, pattern = LoadingPattern.RAMP_AND_HOLD))
        assertTrue(plan.sets.filter { it.setType != SetType.WORKING }.all { it.recommendedWeight!! < 140f })
    }

    @Test fun `one workout is enough to know a weight, also without a profile`() {
        val plan = plan(incline, history(flat(120, 8)), profile = null)
        assertEquals(List(4) { 130f }, plan.weights())
    }

    @Test fun `the template decides the number of sets until there are three workouts`() {
        fun sets(workouts: Int) = plan(bench, LiftHistory(List(workouts) { flat(100, 8) }), profile(bench, sets = 6, sessions = workouts)).workingSets.size
        assertEquals(listOf(4, 4, 6), (1..3).map(::sets))
    }

    @Test fun `never done means no weight`() {
        val plan = plan(incline, LiftHistory(), profile = null)
        assertEquals(List(4) { null }, plan.weights())
        assertEquals("first time — find your working weight", plan.rationale)
    }

    @Test fun `bodyweight lifts keep going up by reps`() {
        val done = LiftHistory(List(3) { flat(0, 10) })
        assertEquals(10, plan(pullUps, done, position = 1).workingSets[0].targetRepsMax)
        val second = plan(pullUps, done, position = 1, week = 2)
        assertEquals(11, second.workingSets[0].targetRepsMax)
        assertEquals("Week 2 · aim for one more rep on every set", second.rationale)
    }

    @Test fun `a repeated weight is the prefilled weight`() {
        for ((weight, equipment, shown) in listOf(
            Triple(191f, "Barbell", "190"), Triple(153.7f, "Barbell", "155"), Triple(52.5f, "Dumbbell", "52.5"),
            Triple(53f, "Kettlebell", "53"), Triple(12.3f, "Dumbbell", "12")
        )) for (pattern in LoadingPattern.entries) {
            val exercise = lift("x", equipment)
            val p = plan(exercise, held(weight), profile(exercise, pattern), position = 2)
            assertEquals("$weight $equipment $pattern", shown, formatLoad(topSet(p, equipment)))
            assertTrue(p.rationale, " $shown lb" in p.rationale)
        }
    }

    @Test fun `the next weight builds on the prefilled weight`() {
        fun next(weight: Float, equipment: String) = lift("x", equipment).let { topSet(plan(it, steady(weight), position = 2), equipment) }
        assertEquals(195f, next(191f, "Barbell"))
        assertEquals(62.5f, next(52.5f, "Dumbbell"))
    }

    @Test fun `the step in the coach line is the step in the sets`() {
        fun next(weight: Float) = plan(bench, steady(weight), position = 2)
        assertTrue(next(155f).rationale.startsWith("up 5 lb"))
        assertEquals(160f, topSet(next(155f), "Barbell"))
        // 17 + 5 is not a weight that gets prefilled: from 20 lb up they go in steps of 5.
        assertTrue(next(17f).rationale, next(17f).rationale.startsWith("up 3 lb"))
        assertEquals(20f, topSet(next(17f), "Barbell"))
    }

    @Test fun `a deload never empties a light set`() = LoadingPattern.entries.forEach { pattern ->
        val p = plan(incline, held(2f), profile(incline, pattern, warmupWeight = 1f), deload = true)
        assertTrue("$pattern", SetPrefiller.fromPrescription(p, "Dumbbell").all { it.weight > 0f })
    }

    @Test fun `a recovery week lightens the third lift too, and nothing after it`() {
        fun sets(position: Int, deload: Boolean) = plan(bench, LiftHistory(), null, position, deload = deload).workingSets.size
        assertEquals(listOf(4, 4, 4, 3), (0..3).map { sets(it, false) })
        assertEquals(listOf(3, 3, 3, 3), (0..3).map { sets(it, true) })
    }

    @Test fun `a recovery week is lighter for bodyweight lifts too`() {
        fun plan(sets: Int, deload: Boolean) =
            plan(pullUps, LiftHistory(List(5) { flat(0, 10) }), profile(pullUps, sets = sets), position = 2, deload = deload)
        fun reps(sets: Int, deload: Boolean) = plan(sets, deload).workingSets.map { it.targetRepsMin to it.targetRepsMax }
        assertEquals("a set less", List(3) { 8 to 10 }, reps(4, true))
        assertEquals("already at two sets, so fewer reps", List(2) { 6 to 8 }, reps(2, true))
        assertEquals(List(2) { 8 to 10 }, reps(2, false))
        assertEquals("Deload · bodyweight, 3 sets — recovery week", plan(4, true).rationale)
        assertEquals("Deload · fewer reps, 2 working sets — recovery week", plan(2, true).rationale)
    }

    @Test fun `a recovery week asks for a light weight when none is known`() {
        fun rationale(equipment: String, weight: Int, sets: Int) =
            lift("x", equipment).let { plan(it, steady(weight), profile(it, sets = sets), position = 1, deload = true).rationale }
        assertEquals("Deload · light weight, 3 sets — recovery week", rationale("Dumbbell", 0, 4))
        assertEquals("Deload · 3 sets — recovery week", rationale("Resistance Band", 0, 4))
        assertEquals("Deload · 80% weight, 2 working sets — recovery week", rationale("Dumbbell", 100, 3))
    }

    private val press = bench
    private val row = lift("9", "Barbell", ExerciseCategory.STRENGTH_PULL, MuscleGroup.BACK)
    private val squat = lift("16", "Barbell", ExerciseCategory.STRENGTH_LEGS, MuscleGroup.LEGS)
    private val backRaises = lift(FullBody.BACK_RAISES, "Bodyweight", ExerciseCategory.STRENGTH_PULL, MuscleGroup.BACK)
    private val sitUps = lift(FullBody.SIT_UPS, "Bodyweight", ExerciseCategory.CORE, MuscleGroup.CORE)

    /** Sets, top reps and weight per exercise, all with the same past: 4 sets at [weight], a rep short of 8, or 10 without weight. */
    private fun plans(vararg exercises: Exercise, week: Int = 1, deload: Boolean = false, known: Boolean = true, weight: Int = 100) =
        FullBody.positions(exercises.toList()).mapIndexed { i, position ->
            val history = if (weight > 0) held(weight) else LiftHistory(List(5) { flat(0, 10) })
            val profile = profile(exercises[i]).copy(preferredRepsMax = 10)
            val plan = plan(exercises[i], if (known) history else LiftHistory(), profile.takeIf { known }, position, week, deload)
            Triple(plan.workingSets.size, plan.workingSets.last().targetRepsMax, plan.workingSets.last().recommendedWeight)
        }

    private val core = Triple(2, 25, null)

    @Test fun `core is two sets of 25 in a recovery week too`() {
        val light = Triple(3, 8, 80f)
        assertEquals(listOf(light, light, light, core, core), plans(press, row, squat, backRaises, sitUps, deload = true))
    }

    @Test fun `the third lift gets the extra rep of week 2 when it has no weight, core does not`() {
        val more = Triple(4, 11, null)
        val (dips, chins, pistols) = listOf(press, row, squat).map { it.copy(equipment = "Bodyweight") }
        assertEquals(listOf(more, more, more, core, core), plans(dips, chins, pistols, backRaises, sitUps, week = 2, weight = 0))
        val same = Triple(4, 8, 100f)
        assertEquals(listOf(same, same, same, core, core), plans(press, row, squat, backRaises, sitUps, week = 2))
    }

    @Test fun `without the press, pull and legs keep their plans`() {
        for (known in listOf(true, false)) for (week in 1..2) for (deload in listOf(true, false)) for (weight in listOf(100, 0)) assertEquals(
            plans(press, row, squat, backRaises, sitUps, week = week, deload = deload, known = known, weight = weight).drop(1),
            plans(row, squat, backRaises, sitUps, week = week, deload = deload, known = known, weight = weight)
        )
    }

    @Test fun `the weight comes from the workouts and never from the profile`() {
        val stale = profile(row, workingWeight = 200f, sessions = 1)
        assertEquals(List(4) { 100f }, plan(row, held(100), stale, position = 1).weights())
    }
}
