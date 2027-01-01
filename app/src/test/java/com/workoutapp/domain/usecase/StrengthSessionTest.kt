package com.workoutapp.domain.usecase

import com.workoutapp.domain.model.*
import com.workoutapp.domain.model.Set as WorkoutSet
import org.junit.Assert.*
import org.junit.Test

class StrengthSessionTest {
    private fun rx(type: SetType, reps: Int, weight: Float?) = SetPrescription(type, reps - 2, reps, weight)
    private val plan = WorkoutPrescription(
        listOf(rx(SetType.WARMUP, 12, 95f), rx(SetType.WORKING, 8, 153.7f), rx(SetType.WORKING, 8, 153.7f)),
        "", LoadingPattern.RAMP_AND_HOLD
    )
    private fun ex(id: String, sets: List<WorkoutSet>, rir: Int? = null) = WorkoutExercise(
        id, "w", Exercise(id, id, listOf(MuscleGroup.CHEST), "Barbell", WorkoutType.PUSH), sets, rir = rir
    )
    private fun WorkoutExercise.inSlot(slot: String) = copy(id = slot)
    private fun done(reps: Int, weight: Float) = WorkoutSet(reps, weight, true)
    private fun open(reps: Int, weight: Float) = WorkoutSet(reps, weight, false)

    @Test fun `every prescribed set is prefilled at the top of its range`() =
        assertEquals(listOf(open(12, 95f), open(8, 155f), open(8, 155f)), SetPrefiller.fromPrescription(plan))

    @Test fun `weights on a 2_5 step are kept exactly`() {
        val p = plan.copy(sets = listOf(rx(SetType.WORKING, 10, 52.5f)))
        assertEquals(52.5f, SetPrefiller.fromPrescription(p).single().weight)
    }

    @Test fun `kettlebell sizes are kept`() {
        val p = plan.copy(sets = listOf(rx(SetType.WORKING, 10, 53f)))
        assertEquals(53f, SetPrefiller.fromPrescription(p, "Kettlebell").single().weight)
        assertEquals(55f, SetPrefiller.fromPrescription(p, "Barbell").single().weight)
    }

    @Test fun `light weights keep whole pounds and never become zero`() {
        fun filled(weight: Float, equipment: String = "Dumbbell") =
            SetPrefiller.fromPrescription(plan.copy(sets = listOf(rx(SetType.WORKING, 10, weight))), equipment).single().weight
        assertEquals(12f, filled(12.3f))
        assertEquals(8f, filled(8f))
        assertEquals(12.5f, filled(12.5f))
        assertEquals(2f, filled(2f))
        assertEquals(1f, filled(0.4f))
        assertEquals(1f, filled(0.4f, "Kettlebell"))
        assertEquals(0f, filled(0f))
        assertEquals(20f, filled(19.8f))
        assertEquals(20f, filled(22f))
    }

    @Test fun `an untouched empty row gets its full set list`() =
        assertEquals(3, SetPrefiller.prefill(listOf(open(0, 0f)), plan).size)

    @Test fun `logged sets are never replaced`() {
        val logged = listOf(done(8, 135f))
        assertEquals(logged, SetPrefiller.prefill(logged, plan))
        val typed = listOf(open(8, 135f))
        assertEquals(typed, SetPrefiller.prefill(typed, plan))
        val repsOnly = listOf(open(17, 0f))
        assertEquals(repsOnly, SetPrefiller.prefill(repsOnly, plan))
    }

    // A swap keeps the slot's id, so only the exercise in it tells a current plan from an old one.
    @Test fun `a swap fills its slot while the slot still holds the picked exercise`() {
        val slots = listOf(ex("a", listOf(open(0, 0f))).inSlot("s1"), ex("b", listOf(done(8, 50f))).inSlot("s2"))
        val filled = SetPrefiller.fillSwapped(slots, "s1", "a", plan)!!
        assertEquals(listOf(open(12, 95f), open(8, 155f), open(8, 155f)), filled[0].sets)
        assertEquals(slots[1], filled[1])
    }

    @Test fun `a swap that finishes after a newer one is ignored`() {
        val slots = listOf(ex("newer", listOf(open(0, 0f))).inSlot("s1"))
        assertNull(SetPrefiller.fillSwapped(slots, "s1", "older", plan))
    }

    @Test fun `a swap that finishes after its slot is gone is ignored`() {
        val slots = listOf(ex("a", listOf(open(0, 0f))).inSlot("s2"))
        assertNull(SetPrefiller.fillSwapped(slots, "s1", "a", plan))
        assertNull(SetPrefiller.fillSwapped(emptyList(), "s1", "a", plan))
    }

    @Test fun `a swap without a plan leaves a usable empty row`() {
        val slots = listOf(ex("a", listOf(open(0, 0f))).inSlot("s1"), ex("b", listOf(done(8, 50f))).inSlot("s2"))
        assertEquals(slots, SetPrefiller.fillSwapped(slots, "s1", "a", null))
        assertNull(SetPrefiller.fillSwapped(slots, "s1", "older", null))
    }

    @Test fun `a set finished after the tap on swap is noticed`() {
        val before = listOf(done(8, 100f), open(8, 100f))
        assertFalse(SetFlow.gainedFinishedSet(before, before))
        assertFalse("another open set", SetFlow.gainedFinishedSet(before, before + open(8, 100f)))
        assertTrue(SetFlow.gainedFinishedSet(before, listOf(done(8, 100f), done(8, 100f))))
        assertTrue(SetFlow.gainedFinishedSet(listOf(open(8, 100f)), listOf(done(8, 100f))))
    }

    @Test fun `a set undone and finished again counts as newly finished`() {
        val before = listOf(done(8, 100f), open(8, 100f))
        assertTrue(SetFlow.gainedFinishedSet(before, listOf(open(8, 100f), done(6, 90f))))
        assertTrue("saved with other numbers", SetFlow.gainedFinishedSet(before, listOf(done(8, 105f), open(8, 100f))))
        assertFalse("only undone", SetFlow.gainedFinishedSet(before, listOf(open(8, 100f), open(8, 100f))))
        assertFalse("an open row removed above it", SetFlow.gainedFinishedSet(listOf(open(12, 45f), done(8, 100f)), listOf(done(8, 100f))))
    }

    @Test fun `a shuffle is dropped when the workout changed after it was confirmed`() {
        val before = listOf(ex("a", listOf(done(8, 100f), open(8, 100f))), ex("b", listOf(open(8, 50f))))
        assertFalse(SetFlow.changedSince(before, before))
        assertFalse("typing is not a finished set", SetFlow.changedSince(before, listOf(before[0], ex("b", listOf(open(8, 55f))))))
        assertTrue("finished", SetFlow.changedSince(before, listOf(before[0], ex("b", listOf(done(8, 50f))))))
        assertTrue("swapped", SetFlow.changedSince(before, listOf(before[0], ex("c", before[1].sets).inSlot("b"))))
        assertTrue("added", SetFlow.changedSince(before, before + ex("c", listOf(open(0, 0f)))))
        assertTrue("removed", SetFlow.changedSince(before, before.take(1)))
    }

    @Test fun `a finished set cannot lose its reps or its weight`() {
        fun can(set: WorkoutSet, reps: Int, weight: Float, equipment: String = "Barbell") = SetFlow.canChange(set, equipment, reps, weight)
        assertFalse(can(done(8, 155f), 0, 155f))
        assertFalse(can(done(8, 155f), 8, 0f))
        assertFalse(can(done(8, 45f), 8, 0f, "EZ Bar"))
        assertTrue(can(done(8, 155f), 6, 150f))
        assertTrue("no weight needed", can(done(8, 10f), 8, 0f, "Bodyweight"))
        assertTrue("not finished yet", can(open(8, 155f), 0, 0f))
        assertTrue("stored without a weight, reps can still be fixed", can(done(8, 0f), 6, 0f))
    }

    @Test fun `an added set repeats the last finished working set`() {
        val types = listOf(SetType.WARMUP, SetType.RAMP, SetType.WORKING, SetType.WORKING)
        fun next(vararg sets: WorkoutSet) = SetFlow.nextSet(sets.toList()) { types.getOrElse(it) { SetType.WORKING } }
        assertEquals(open(9, 150f), next(done(12, 45f), done(8, 95f), done(9, 150f), open(8, 155f)))
        assertEquals("only a warm-up is finished", open(8, 155f), next(done(12, 45f), open(8, 95f), open(8, 155f), open(8, 155f)))
        assertEquals("a warm-up is all there is", open(12, 45f), next(done(12, 45f)))
        assertEquals(open(0, 0f), next())
    }

    @Test fun `a first working weight carries to later empty sets`() {
        val sets = listOf(open(8, 135f), open(8, 0f), open(8, 0f))
        assertEquals(listOf(done(8, 135f), open(8, 135f), open(8, 135f)), SetFlow.finish(sets, 0, SetType.WORKING))
    }

    @Test fun `a warm-up weight does not carry`() =
        assertEquals(0f, SetFlow.finish(listOf(open(12, 45f), open(8, 0f)), 0, SetType.WARMUP)[1].weight)

    @Test fun `rest depends on set type and stops after the last set`() {
        val sets = listOf(done(12, 95f), open(8, 155f))
        assertEquals(60, SetFlow.restSeconds(sets, 0, SetType.WARMUP))
        assertEquals(60, SetFlow.restSeconds(sets, 0, SetType.RAMP))
        assertEquals(90, SetFlow.restSeconds(sets, 0, SetType.WORKING))
        assertNull(SetFlow.restSeconds(sets.map { it.copy(completed = true) }, 1, SetType.WORKING))
    }

    @Test fun `fixing an earlier set does not start a rest`() =
        assertNull(SetFlow.restSeconds(listOf(done(8, 1f), done(8, 1f), open(8, 1f)), 0, SetType.WORKING))

    @Test fun `history keeps only finished sets and touched exercises`() {
        val kept = SetFlow.forHistory(listOf(ex("a", listOf(done(8, 155f), open(8, 155f)), rir = 2), ex("b", listOf(open(8, 50f)))))
        assertEquals(listOf("a"), kept.map { it.id })
        assertEquals(listOf(done(8, 155f)), kept.single().sets)
        assertEquals(2, kept.single().rir)
    }

    @Test fun `a reserve answer survives an unfinished set that was added later`() {
        val answered = ex("a", listOf(done(8, 155f), open(8, 155f)), rir = 2)
        assertEquals(2, SetFlow.keepReserve(listOf(answered)).single().rir)
        assertNull("nothing finished", SetFlow.keepReserve(listOf(ex("a", listOf(open(8, 155f)), rir = 2))).single().rir)
    }

    @Test fun `finishing another set clears the reserve answer`() {
        val answered = ex("a", listOf(done(8, 155f), open(8, 155f)), rir = 2)
        val finished = SetFlow.finish(answered, 1, SetType.WORKING)
        assertEquals(listOf(done(8, 155f), done(8, 155f)), finished.sets)
        assertNull(finished.rir)
    }

    @Test fun `rest never goes negative`() {
        val rest = RestTimer.start(90, now = 1_000)
        assertEquals(90_000, rest.remainingMs(1_000))
        assertEquals(0, rest.remainingMs(500_000))
    }

    @Test fun `adjusting rest moves the end and never into the past`() {
        val rest = RestTimer.start(60, now = 0)
        assertEquals(75_000, rest.adjust(15_000, now = 0).remainingMs(0))
        assertEquals(75_000, rest.adjust(15_000, now = 0).totalMs)
        assertEquals(0, rest.adjust(-15_000, now = 50_000).remainingMs(50_000))
        assertEquals(15_000, rest.adjust(15_000, now = 500_000).remainingMs(500_000))
    }

    @Test fun `loads read and write without losing halves`() {
        assertEquals("155", formatLoad(155f))
        assertEquals("52.5", formatLoad(52.5f))
        assertEquals(52.5f, parseLoad("52,5"))
        assertEquals(52f, parseLoad("52."))
        assertNull(parseLoad(""))
        assertNull(parseLoad("1.2.3"))
    }
}
