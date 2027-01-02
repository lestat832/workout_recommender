package com.workoutapp.scenario

import com.workoutapp.data.utils.HevyCsvParser
import com.workoutapp.domain.model.Exercise
import com.workoutapp.domain.usecase.FullBody
import com.workoutapp.domain.usecase.HevyImportPlanner
import com.workoutapp.domain.usecase.LiftHistory
import com.workoutapp.domain.usecase.Progression
import com.workoutapp.domain.usecase.StrengthSetPrescriber
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import com.workoutapp.domain.model.Set as WorkoutSet

/**
 * What the app would have suggested before each real workout, against what was lifted. Runs only where the export and
 * the exercise table exist, both kept out of git.
 */
class RealHistoryTest {
    private class Replayed(val exercise: Exercise, val suggested: Float, val lifted: Float, val goal: Int, val reps: Int, val bestForTwo: Float?, val step: Float) {
        /** In lb, above 0 when the app asked for more than was lifted. */
        val over = gain(exercise, lifted, suggested)
        val slack = lifted * 0.1f + 5f
    }

    @Test fun `suggestions are close to what was really lifted`() {
        val file = listOf(File("../private/hevy/hevy-export.csv"), File("private/hevy/hevy-export.csv")).firstOrNull { it.exists() }
        assumeTrue("no local export", file != null && Tables.real != null)
        val plan = HevyImportPlanner.plan(HevyCsvParser.parseCsvContent(file!!.readText()), emptyList(), Tables.real!!.all, GYM)
        val workouts = (plan.fresh + plan.similar.map { it.incoming }).sortedByDescending { it.date }
        val lifts = workouts.flatMap { w -> w.exercises.map { it.exercise to (w.id to it.sets) } }.groupBy({ it.first.id }, { it })
            .values.map { rows -> rows[0].first to rows.map { it.second } }.filter { (exercise, _) -> FullBody.slotOf(exercise) != null }

        val replayed = mutableListOf<Replayed>()
        val next = mutableListOf<String>()
        for ((exercise, rows) in lifts) {
            val template = StrengthSetPrescriber.plan(exercise, FullBody.positions(listOf(exercise))[0], null, LiftHistory(), 1, false).sets.maxOf { it.targetRepsMax }
            fun suggestion(before: List<Pair<String, List<WorkoutSet>>>) = Progression.next(exercise, LiftHistory.of(exercise, before, emptySet()), template)
            if (exercise.equipment.equals("Bodyweight", ignoreCase = true)) {
                rows.indices.forEach { assertEquals("${exercise.name} has a weight", null, suggestion(rows.drop(it))) }
                continue
            }
            rows.take(15).forEachIndexed { i, (_, sets) ->
                val said = suggestion(rows.drop(i + 1)) ?: return@forEachIndexed
                val lifted = Progression.workingWeight(exercise, sets) ?: return@forEachIndexed
                replayed += Replayed(
                    exercise, said.weight, lifted, said.repsGoal, sets.filter { it.completed && gain(exercise, lifted * 0.9f, it.weight) >= 0f }.maxOfOrNull { it.reps } ?: 0,
                    LiftHistory.of(exercise, rows.drop(i + 1), emptySet()).normal.take(3).mapNotNull { w -> w.map { it.weight }.sortedBy { -gain(exercise, 0f, it) }.getOrNull(1) }
                        .maxByOrNull { gain(exercise, 0f, it) },
                    if (said.earned) Progression.step(exercise, said.usual) else 0f
                )
            }
            suggestion(rows)?.let { next += "${exercise.id}\t${exercise.name}\t${it.weight} x ${it.repsGoal}\t${it.text}" }
        }

        fun share(n: Int) = "$n (${n * 100 / replayed.size}%)"
        val within = replayed.count { kotlin.math.abs(it.over) <= it.slack }
        println("== REPLAY: ${replayed.size} suggestions for ${replayed.distinctBy { it.exercise.id }.size} lifts out of ${workouts.size} workouts")
        println("within 10% plus 5 lb: ${share(within)} | heavier than that: ${share(replayed.count { it.over > it.slack })} | lighter: ${share(replayed.count { it.over < -it.slack })}")
        println("rep goal more than 2 above what was done: ${share(replayed.count { it.goal > it.reps + 2 })}")
        val above = replayed.filter { it.bestForTwo != null && gain(it.exercise, it.bestForTwo, it.suggested) > 0f }
        println("above anything done for two sets in the last three workouts: ${share(above.size)}, by more than the step that was earned: ${share(above.count { gain(it.exercise, it.bestForTwo!!, it.suggested) > it.step + 2.5f })}")
        println("no workout with two sets to compare: ${replayed.count { it.bestForTwo == null }}")
        next.sorted().forEach { println("NEXT\t$it") }
        assertTrue("within: $within of ${replayed.size}", within * 100 >= replayed.size * 60)
    }
}
