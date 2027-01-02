package com.workoutapp.presentation.viewmodel

import com.workoutapp.domain.model.*
import com.workoutapp.domain.model.Set as WorkoutSet
import com.workoutapp.domain.usecase.FullBody
import com.workoutapp.domain.usecase.RestTimer
import org.junit.Assert.*
import org.junit.Test

class WorkoutUiStateTest {
    private fun ex(id: String, vararg completed: Boolean) = WorkoutExercise(
        id, "w", Exercise(id, id, listOf(MuscleGroup.CHEST), "Barbell", WorkoutType.PUSH),
        completed.map { WorkoutSet(8, 100f, it) }
    )

    @Test fun `prefilled sets are not progress`() {
        val state = WorkoutUiState(exercises = listOf(ex("a", false, false)))
        assertFalse(state.hasLoggedSets)
        assertTrue(state.copy(edited = true).hasLoggedSets)
        assertTrue(state.copy(restored = true).hasLoggedSets)
        assertTrue(state.copy(exercises = listOf(ex("a", true, false))).hasLoggedSets)
    }

    @Test fun `the first unfinished exercise and set are current`() {
        val state = WorkoutUiState(exercises = listOf(ex("a", true, true), ex("b", true, false)))
        assertEquals("b", state.activeExercise?.id)
        assertEquals(1, state.currentSetIndex)
        assertEquals(-1, state.copy(activeExerciseId = "a").currentSetIndex)
        assertEquals("b", state.copy(activeExerciseId = "removed").activeExercise?.id)
    }

    @Test fun `only a finished set can be fixed`() {
        val state = WorkoutUiState(exercises = listOf(ex("a", true, false, false)))
        assertEquals(0, state.fix("a", 0).currentSetIndex)
        assertEquals(1, state.fix("a", 2).currentSetIndex)
        assertEquals(1, state.fix("a", 9).currentSetIndex)
        assertEquals("another exercise", 1, state.fix("b", 0).currentSetIndex)
    }

    private val fixing = WorkoutUiState(exercises = listOf(ex("a", true, false), ex("b", true, false))).fix("a", 0)
    private fun WorkoutUiState.set(id: String, index: Int) = exercises.first { it.id == id }.sets[index]

    @Test fun `typing in a finished set changes it only once it is saved`() {
        val typed = fixing.type("a", 0, 8, 1f)
        assertEquals("shown", WorkoutSet(8, 1f, true), typed.shownSet)
        assertEquals("kept", WorkoutSet(8, 100f, true), typed.set("a", 0))
        val saved = typed.type("a", 0, 6, 175f).saveFix()
        assertEquals(WorkoutSet(6, 175f, true), saved.set("a", 0))
        assertNull(saved.fixing)
        assertEquals("the others stay", fixing.exercises[1], saved.exercises[1])
    }

    @Test fun `leaving a fix keeps the finished numbers`() {
        val typed = fixing.type("a", 0, 8, 1f)
        listOf(typed.fix("b", 0), typed.fix("a", 0), typed.open("b"), typed.open("a")).forEach {
            assertEquals(WorkoutSet(8, 100f, true), it.set("a", 0))
            assertEquals(100f, it.shownSet?.weight)
        }
    }

    @Test fun `a fix without reps or weight is not saved`() {
        listOf(fixing.type("a", 0, 0, 100f), fixing.type("a", 0, 8, 0f)).forEach {
            assertFalse(it.canSaveFix)
            assertEquals(it, it.saveFix())
        }
        assertTrue(fixing.canSaveFix)
    }

    @Test fun `typing in an open set changes it at once`() {
        val state = WorkoutUiState(exercises = listOf(ex("a", true, false)))
        val typed = state.type("a", 1, 0, 0f)
        assertEquals(WorkoutSet(0, 0f), typed.set("a", 1))
        assertEquals(WorkoutSet(0, 0f), typed.shownSet)
        assertTrue(typed.edited)
        assertEquals("a finished set needs a fix first", state, state.type("a", 0, 1, 1f))
    }

    @Test fun `undoing a set opens it again with its numbers`() {
        val rest = RestTimer.start(90, 0L)
        val answered = fixing.copy(exercises = fixing.exercises.map { it.copy(rir = 2) }, rest = rest)
        val undone = answered.type("a", 0, 8, 1f).undoSet("a", 0)
        assertEquals(WorkoutSet(8, 100f, false), undone.set("a", 0))
        assertEquals(0, undone.currentSetIndex)
        assertNull(undone.exercises[0].rir)
        assertEquals(2, undone.exercises[1].rir)
        assertNull(undone.rest)
        assertNull(undone.fixing)
        assertTrue("leaving asks first", undone.edited)
        assertEquals("an open set stays", undone, undone.undoSet("a", 0))
    }

    @Test fun `a rest ends with its own exercise only`() {
        val rest = RestTimer.start(90, 0L)
        val state = WorkoutUiState(exercises = listOf(ex("a", true, false), ex("b", false)), activeExerciseId = "a", rest = rest)
        assertNull(state.restWithout("a"))
        assertEquals(rest, state.restWithout("b"))
    }

    private val warmUpFirst = WorkoutPrescription(
        listOf(SetPrescription(SetType.WARMUP, 10, 12, 45f), SetPrescription(SetType.WORKING, 6, 8, 95f)), "Repeat 95 lb", LoadingPattern.FLAT
    )
    private val picked = ex("picked").exercise

    @Test fun `a swap drops the old plan at once`() {
        val before = WorkoutUiState(
            exercises = listOf(ex("a", true, false).copy(rir = 2), ex("b", false)), activeExerciseId = "a",
            prescriptions = mapOf("a" to warmUpFirst, "b" to warmUpFirst), rest = RestTimer.start(90, 0L)
        )
        val swapped = before.swapped("a", picked)
        assertEquals("picked", swapped.exercises[0].exercise.id)
        assertEquals(listOf(WorkoutSet(0, 0f)), swapped.exercises[0].sets)
        assertEquals(setOf("b"), swapped.prescriptions.keys)
        assertEquals("a plain set until the plan is there", SetType.WORKING, swapped.typeOf("a", 0))
        assertNull(swapped.exercises[0].rir)
        assertNull(swapped.rest)
        assertEquals("a fix elsewhere stays open", "b", before.copy(fixing = SetFix("b", 0, WorkoutSet(1, 1f, true))).swapped("a", picked).fixing?.exerciseId)
    }

    private val waiting = WorkoutUiState(exercises = listOf(ex("a", true))).swapped("a", picked)

    @Test fun `a plan fills the row that waited for it`() {
        val planned = waiting.withPlan("a", "picked", warmUpFirst)!!
        assertEquals(listOf(WorkoutSet(12, 45f), WorkoutSet(8, 95f)), planned.exercises[0].sets)
        assertEquals(SetType.WARMUP, planned.typeOf("a", 0))
        assertEquals("no plan", waiting, waiting.withPlan("a", "picked", null))
    }

    @Test fun `what was typed or finished before the plan came wins over it`() {
        val typed = waiting.type("a", 0, 8, 60f)
        assertEquals(typed, typed.withPlan("a", "picked", warmUpFirst))
        val finished = typed.copy(exercises = typed.exercises.map { it.copy(sets = listOf(WorkoutSet(8, 60f, true))) })
        assertEquals(finished, finished.withPlan("a", "picked", warmUpFirst))
    }

    @Test fun `a plan for a slot that changed is ignored`() {
        assertNull(waiting.withPlan("a", "older", warmUpFirst))
        assertNull(waiting.withPlan("gone", "picked", warmUpFirst))
    }

    @Test fun `sets beyond the plan are working sets`() {
        val plan = WorkoutPrescription(listOf(SetPrescription(SetType.WARMUP, 10, 12)), "", LoadingPattern.FLAT)
        val state = WorkoutUiState(exercises = listOf(ex("a", false, false)), prescriptions = mapOf("a" to plan))
        assertEquals(SetType.WARMUP, state.typeOf("a", 0))
        assertEquals(SetType.WORKING, state.typeOf("a", 1))
    }

    @Test fun `a restored exercise with fewer sets than planned loses the labels but keeps the coach line`() {
        val restored = listOf(ex("fewer", false), ex("same", false, false), ex("more", false, false, false))
        val plans = labelsFor(restored, restored.associate { it.id to warmUpFirst })
        val state = WorkoutUiState(exercises = restored, prescriptions = plans)
        assertEquals(SetType.WORKING, state.typeOf("fewer", 0))
        assertEquals("Repeat 95 lb", plans["fewer"]?.rationale)
        assertEquals(SetType.WARMUP, state.typeOf("same", 0))
        assertEquals(SetType.WARMUP, state.typeOf("more", 0))
        assertEquals(SetType.WORKING, state.typeOf("more", 2))
    }

    @Test fun `a restored exercise with other weights than planned loses the coach line`() {
        fun plan(vararg weights: Float?) = WorkoutPrescription(weights.map { SetPrescription(SetType.WORKING, 6, 8, it) }, "up 10 lb", LoadingPattern.FLAT)
        // The rows are at 100 lb.
        val restored = listOf("older", "same", "rounded", "climb", "none").map { ex(it, true, false) }
        val plans = coachLinesFor(restored, mapOf(
            "older" to plan(110f, 110f), "same" to plan(100f, 100f), "rounded" to plan(101f, 101f), "climb" to plan(90f, 100f), "none" to plan(null, null)
        ))
        assertEquals(mapOf("older" to "", "same" to "up 10 lb", "rounded" to "up 10 lb", "climb" to "up 10 lb", "none" to ""), plans.mapValues { it.value.rationale })
        assertEquals("the sets stay", 2, plans.getValue("older").sets.size)
    }

    private fun core(vararg completed: Boolean) = ex("core", *completed).let { it.copy(exercise = it.exercise.copy(id = FullBody.BACK_RAISES)) }
    private val fresh = listOf(ex("new press", false), ex("new pull", false), ex("new legs", false),
        ex("generated core", false).let { it.copy(exercise = it.exercise.copy(id = FullBody.SIT_UPS)) })

    @Test fun `shuffle all keeps the core rows as they are now`() {
        val before = WorkoutUiState(exercises = listOf(ex("old press", false), core(false, false)))
        // Typed while the new exercises were being picked.
        val typed = before.type("core", 0, 20, 0f)
        val shuffled = typed.shuffledWith(fresh, emptyMap())
        assertEquals(fresh.take(3) + typed.exercises[1], shuffled.exercises)
        assertTrue("Back must still ask", shuffled.hasLoggedSets)
    }

    @Test fun `core that was removed stays removed, and then nothing is left to lose`() {
        val shuffled = WorkoutUiState(exercises = listOf(ex("old press", false)), edited = true).shuffledWith(fresh, emptyMap())
        assertEquals(fresh.take(3), shuffled.exercises)
        assertFalse(shuffled.hasLoggedSets)
    }

    @Test fun `shuffle all keeps a finished core set and its plan, and replaces the plans of the main lifts`() {
        val done = core(true, false)
        val plan = warmUpFirst.copy(rationale = "core")
        val newPlan = warmUpFirst.copy(rationale = "new press")
        val before = WorkoutUiState(
            exercises = listOf(ex("old press", false), done),
            prescriptions = mapOf("old press" to warmUpFirst.copy(rationale = "old press"), "core" to plan)
        )
        val shuffled = before.shuffledWith(fresh, mapOf("new press" to newPlan))
        assertEquals(done, shuffled.exercises.last())
        assertEquals(mapOf("new press" to newPlan, "core" to plan), shuffled.prescriptions)
        assertEquals("the new press comes first", "new press", shuffled.activeExercise?.id)
    }

    @Test fun `shuffle all replaces one exercise per main lift and keeps what was added`() {
        val raise = ex("raise", true).let { it.copy(exercise = it.exercise.copy(muscleGroups = listOf(MuscleGroup.SHOULDER))) }
        val secondPress = ex("second press", true)
        val before = WorkoutUiState(exercises = listOf(ex("old press", false), core(false), raise, secondPress))
        assertEquals(fresh.take(3) + before.exercises.drop(1), before.shuffledWith(fresh, emptyMap()).exercises)
    }

    @Test fun `a shuffle does not bring an exercise twice`() {
        val added = ex("added", true).let { it.copy(exercise = it.exercise.copy(id = "new pull")) }
        val before = WorkoutUiState(exercises = listOf(ex("old press", false), added))
        assertEquals(listOf("new press", "new legs", "new pull"), before.shuffledWith(fresh, emptyMap()).exercises.map { it.exercise.id })
    }

    @Test fun `a correction on a core row stays open through a shuffle`() {
        val typed = WorkoutUiState(exercises = listOf(ex("old press", false), core(true, false))).fix("core", 0).type("core", 0, 20, 100f)
        val shuffled = typed.shuffledWith(fresh, emptyMap())
        assertEquals("still on screen", WorkoutSet(20, 100f, true), shuffled.shownSet)
        assertEquals(WorkoutSet(20, 100f, true), shuffled.saveFix().set("core", 0))
    }

    @Test fun `a correction on a main lift goes with it`() {
        val typed = WorkoutUiState(exercises = listOf(ex("old press", true), core(false))).fix("old press", 0)
        val shuffled = typed.shuffledWith(fresh, emptyMap())
        assertNull(shuffled.fixing)
        assertEquals("new press", shuffled.activeExercise?.id)
    }
}
