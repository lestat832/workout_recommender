package com.workoutapp.domain.usecase

import com.workoutapp.domain.model.Exercise
import com.workoutapp.domain.model.ExerciseCategory
import com.workoutapp.domain.model.MuscleGroup
import com.workoutapp.domain.model.WorkoutType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.workoutapp.domain.model.Set as WorkoutSet

class ProgressionTest {
    private fun ex(id: String, equipment: String, category: ExerciseCategory = ExerciseCategory.STRENGTH_PUSH, name: String = id) =
        Exercise(id, name, listOf(MuscleGroup.CHEST), equipment, WorkoutType.PUSH, category)
    private fun sets(vararg done: Pair<Int, Int>) = done.map { (weight, reps) -> WorkoutSet(reps, weight.toFloat(), true) }
    private fun flat(weight: Int, reps: Int) = List(4) { WorkoutSet(reps, weight.toFloat(), true) }

    private val incline = ex("3", "Dumbbell")
    private val bench = ex("1", "Barbell")
    private val pulldown = ex("8", "Cable", ExerciseCategory.STRENGTH_PULL)
    private val pullUps = ex("7", "Bodyweight", ExerciseCategory.STRENGTH_PULL)
    private val assisted = ex("v2_74", "Machine", ExerciseCategory.STRENGTH_PULL, "Pull Up (Assisted)")

    /** [last] after four earlier workouts of 8s at the usual weight. */
    private fun next(exercise: Exercise, usual: Int, last: List<WorkoutSet>, reps: Int = 8) =
        Progression.next(exercise, LiftHistory(listOf(last) + List(4) { flat(usual, reps) }), 8)!!

    @Test fun `all reps on every set earns a step`() {
        assertEquals(NextWeight(120f, 130f, 8, true, "up 10 lb, you hit all 8s last time"), next(incline, 120, flat(120, 8)))
        assertEquals(210f, next(bench, 205, sets(135 to 12, 205 to 8, 205 to 9)).weight)
    }

    @Test fun `one missed rep holds the weight and the goal`() {
        assertEquals(NextWeight(130f, 130f, 8, false, "stay at 130 lb, hit 8 on every set to go up 10 lb"), next(incline, 130, sets(130 to 8, 130 to 7, 130 to 6, 130 to 6)))
    }

    @Test fun `heavier than usual is built on, lighter is not`() {
        assertEquals("earned", 150f, next(incline, 120, flat(140, 8)).weight)
        assertEquals("tried", 140f, next(incline, 120, flat(140, 6)).weight)
        assertEquals("a light day", 120f, next(incline, 120, flat(100, 12)).weight)
    }

    @Test fun `it takes two heavy sets`() {
        assertEquals(120f, next(incline, 120, sets(120 to 8)).weight)
        assertEquals("climbing sets count from 90 percent", 180f, next(pulldown, 170, sets(140 to 8, 150 to 8, 160 to 8, 170 to 8)).weight)
    }

    @Test fun `heavy singles are not the working weight, triples after a warm-up are`() {
        assertEquals(205f, Progression.workingWeight(bench, sets(205 to 8, 225 to 2, 225 to 1)))
        assertEquals(210f, next(bench, 205, sets(205 to 8, 205 to 8, 225 to 2)).weight)
        assertEquals(205f, Progression.workingWeight(bench, sets(135 to 10, 205 to 3, 205 to 3)))
        assertFalse(next(bench, 205, sets(135 to 10, 205 to 3, 205 to 3)).earned)
        assertNull(Progression.workingWeight(bench, sets(0 to 12)))
        assertNull(Progression.workingWeight(bench, listOf(WorkoutSet(8, 100f, false))))
    }

    @Test fun `one very heavy single does not become the working weight`() {
        assertEquals(205f, Progression.workingWeight(bench, sets(205 to 8, 205 to 8, 260 to 1)))
        assertEquals("nothing but single heavy sets", 215f, Progression.workingWeight(bench, sets(225 to 2, 215 to 3)))
        assertNull("one set of 2 says nothing about sets of 8", Progression.workingWeight(bench, sets(225 to 2)))
        assertNull("nor on an assisted machine", Progression.workingWeight(assisted, sets(40 to 2)))
        assertNull(Progression.next(bench, LiftHistory(listOf(sets(225 to 1))), 8))
        assertEquals("the workouts before it do", 185f, Progression.next(bench, LiftHistory(listOf(sets(225 to 1)) + List(4) { flat(185, 8) }), 8)!!.weight)
    }

    @Test fun `one top set with lighter ones after it holds the usual weight`() {
        val next = next(incline, 120, sets(130 to 8, 120 to 8, 120 to 8, 120 to 8))
        assertEquals(120f to false, next.weight to next.earned)
        assertFalse("also once 130 is usual", next(incline, 130, sets(130 to 8, 120 to 8, 120 to 8, 120 to 8)).earned)
        assertFalse("less help once, then more", next(assisted, 60, sets(60 to 10, 65 to 10, 65 to 10), 10).earned)
    }

    @Test fun `a climb to one top set earns the step, also with heavier low sets behind it`() {
        assertEquals(180f, next(pulldown, 170, sets(140 to 8, 150 to 8, 160 to 8, 170 to 8)).weight)
        assertEquals(210f, next(bench, 205, sets(185 to 8, 205 to 8, 225 to 2, 225 to 1)).weight)
        assertEquals("a light set to finish with is no back-off set", 180f, next(pulldown, 170, sets(160 to 8, 170 to 8, 100 to 15)).weight)
    }

    @Test fun `steps of more than a tenth keep asking for 8`() {
        var history = List(5) { flat(50, 8) }
        listOf(60, 70, 80).forEach { weight ->
            val asked = Progression.next(pulldown, LiftHistory(history), 10)!!
            assertEquals("$weight", Triple(weight.toFloat(), 8, true), Triple(asked.weight, asked.repsGoal, asked.earned))
            history = listOf(flat(weight, 8)) + history
        }
    }

    @Test fun `a miss after a step of more than a tenth keeps the goal`() {
        val missed = Progression.next(pulldown, LiftHistory(listOf(flat(60, 7)) + List(3) { flat(50, 8) }), 10)!!
        assertEquals(Triple(60f, 8, false), Triple(missed.weight, missed.repsGoal, missed.earned))
        val again = Progression.next(pulldown, LiftHistory(listOf(flat(60, 8), flat(60, 7)) + List(3) { flat(50, 8) }), 10)!!
        assertTrue("8s at the second try are enough", again.earned)
    }

    @Test fun `the top of a pyramid does not raise the weight`() {
        val pyramid = sets(95 to 12, 145 to 5, 155 to 5, 165 to 5, 175 to 5, 185 to 2, 175 to 3, 165 to 5, 145 to 8, 95 to 12)
        val next = Progression.next(bench, LiftHistory(listOf(pyramid) + List(4) { flat(165, 8) }), 8)!!
        assertEquals(165f to false, next.weight to next.earned)
        assertEquals("two sets at it do", 175f, Progression.next(bench, LiftHistory(listOf(sets(175 to 6, 175 to 5)) + List(4) { flat(165, 8) }), 8)!!.weight)
    }

    @Test fun `many reps at a light weight do not set the goal for a heavy one`() {
        val history = LiftHistory(listOf(flat(150, 8), flat(150, 8), flat(150, 7), flat(110, 15), flat(110, 15), flat(110, 15), flat(110, 15)))
        assertEquals(8, Progression.next(incline, history, 8)!!.repsGoal)
    }

    @Test fun `the first heavy workout after light ones asks for 8, not for the many reps before it`() {
        val next = Progression.next(incline, LiftHistory(listOf(flat(150, 8)) + List(4) { flat(110, 15) }), 8)!!
        assertEquals(150f to 8, next.weight to next.repsGoal)
    }

    @Test fun `two workouts at an odd weight earn the step too`() = listOf(111, 116, 222).forEach { weight ->
        assertTrue("$weight", Progression.next(pulldown, LiftHistory(List(2) { flat(weight, 8) }), 8)!!.earned)
    }

    @Test fun `missing again and again never earns a step`() {
        val history = (1..6).fold(List(5) { flat(155, 8) }) { old, _ -> listOf(flat(155, 4)) + old }
        (1..6).forEach { misses -> assertFalse("$misses", Progression.next(bench, LiftHistory(history.drop(6 - misses)), 8)!!.earned) }
        assertEquals("and the goal stays", 8, Progression.next(bench, LiftHistory(history), 8)!!.repsGoal)
    }

    @Test fun `near misses never earn a step either, and the goal stays`() = listOf(6, 7).forEach { reps ->
        var history = List(7) { flat(120, 8) }
        repeat(10) { n ->
            history = (listOf(flat(120, reps)) + history).take(7)
            val next = Progression.next(incline, LiftHistory(history), 8)!!
            assertEquals("$reps reps, time ${n + 1}", Triple(120f, 8, false), Triple(next.weight, next.repsGoal, next.earned))
        }
    }

    @Test fun `a goal above 8 falls late, and is judged as it was asked`() {
        var history = List(7) { flat(60, 12) }
        repeat(10) {
            val asked = Progression.next(incline, LiftHistory(history), 10)!!.repsGoal
            history = (listOf(flat(60, 9)) + history).take(7)
            assertEquals("asked for $asked", 9 >= asked, Progression.next(incline, LiftHistory(history), 10)!!.earned)
        }
    }

    @Test fun `history is grouped by workout, cleaned and split`() {
        val rows = listOf("d" to flat(190, 8), "c" to flat(25, 8), "c" to flat(25, 5), "b" to flat(20, 8), "a" to listOf(WorkoutSet(8, 20f, false)))
        val history = LiftHistory.of(pullUps, rows, listOf("b"))
        assertEquals(listOf(flat(0, 8), flat(25, 8) + flat(25, 5)), history.normal)
        assertEquals(listOf(flat(20, 8)), history.recovery)
        assertEquals("seven are kept", 7, LiftHistory.of(incline, (1..9).map { "$it" to flat(100, 8) }, emptyList()).normal.size)
    }

    @Test fun `a miss or two does not lower the goal, and one good day does not raise it`() {
        fun goal(vararg reps: Int) = Progression.next(incline, LiftHistory(reps.map { flat(120, it) }), 8)!!.repsGoal
        assertEquals(8, goal(6, 7, 8, 8, 8, 8))
        assertEquals(8, goal(9, 8, 8, 8, 8, 8))
        assertEquals("the template until there are three", 8, goal(8, 10))
        assertEquals("one light day with many reps", 8, goal(8, 8, 12))
    }

    @Test fun `a step survives a recovery workout`() {
        val normal = listOf(flat(120, 8), flat(120, 10))
        assertTrue(Progression.next(incline, LiftHistory(normal), 8)!!.earned)
        assertEquals(130f, Progression.next(incline, LiftHistory(normal, listOf(flat(95, 8))), 8)!!.weight)
    }

    @Test fun `with only recovery workouts the weight is known and never goes up`() {
        assertEquals(95f, Progression.next(incline, LiftHistory(recovery = listOf(flat(95, 12))), 8)!!.weight)
        assertNull(Progression.next(incline, LiftHistory(), 8))
    }

    @Test fun `one workout is enough to know a weight`() = assertEquals(130f, Progression.next(incline, LiftHistory(listOf(flat(120, 8))), 8)!!.weight)

    @Test fun `bodyweight logged as weight is no added weight`() {
        fun real(vararg weights: Int) = weights.map { w -> Progression.realSets(pullUps, flat(w, 8)) }
        assertNull(Progression.next(pullUps, LiftHistory(real(0, 190, 190)), 10))
        assertEquals("added weight counts", 30f, Progression.next(pullUps, LiftHistory(real(25, 190, 190)), 8)!!.weight)
        assertEquals("also a lot of it", 105f, Progression.next(pullUps, LiftHistory(real(100, 95, 95)), 8)!!.weight)
        assertEquals("only for bodyweight lifts", flat(190, 8), Progression.realSets(pulldown, flat(190, 8)))
    }

    @Test fun `the text names the step the sets will show`() {
        val raise = ex("13", "Dumbbell")
        val up = Progression.next(raise, LiftHistory(listOf(flat(17, 12))), 12)!!
        assertEquals(20f, up.weight)
        assertEquals(up.weight, roundLoad(up.weight, "Dumbbell"))
        assertEquals("up 3 lb, you hit all 12s last time", up.text)
    }

    @Test fun `steps follow the equipment`() {
        fun step(id: String, equipment: String, weight: Int, category: ExerciseCategory = ExerciseCategory.STRENGTH_LEGS) =
            Progression.step(ex(id, equipment, category), weight.toFloat())
        assertEquals("barbell squat", 10f, step("16", "Barbell", 145))
        assertEquals("deadlift", 10f, step("10", "Barbell", 135, ExerciseCategory.STRENGTH_PULL))
        assertEquals("hex bar", 10f, step("custom_lmu_hex_squat", "Hex Bar", 150))
        assertEquals("clean", 5f, step("v2_90", "Barbell", 115))
        assertEquals("barbell row", 5f, step("6", "Barbell", 135, ExerciseCategory.STRENGTH_PULL))
        assertEquals("dumbbell pair", 10f, step("hevy_squat__dumbbell_", "Dumbbell", 100))
        assertEquals("one dumbbell", 5f, step("custom_heavy_db_row", "Dumbbell", 65, ExerciseCategory.STRENGTH_PULL))
        assertEquals("leg curl", 5f, step("20", "Machine", 80))
        assertEquals("machine", 10f, step("v2_44", "Machine", 264, ExerciseCategory.STRENGTH_PUSH))
        assertEquals("light cable", 5f, step("29", "Cable", 45, ExerciseCategory.STRENGTH_PUSH))
        assertEquals("kettlebell", 10f, step("kb", "Kettlebell", 53))
    }

    @Test fun `an assisted machine goes the other way`() {
        assertEquals(NextWeight(60f, 50f, 10, true, "10 lb less help, you hit all 10s last time"), next(assisted, 60, flat(60, 10), 10))
        assertFalse("the harder set was missed", next(assisted, 60, sets(60 to 10, 55 to 7), 10).earned)
        assertEquals("more help on a bad day", 60f, next(assisted, 60, flat(80, 6), 10).weight)
        assertEquals("try it without help, you hit all 10s last time", next(assisted, 5, flat(5, 10), 10).text)
        val without = next(assisted, 5, flat(0, 9), 10)
        assertEquals(0f to "you need no help any more, try the real one", without.weight to without.text)
        assertEquals("a set nobody entered is not 0 lb of help", 60f, Progression.workingWeight(assisted, sets(0 to 10, 70 to 10, 60 to 10)))
    }
}
