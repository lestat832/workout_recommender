package com.workoutapp.domain.usecase

import com.workoutapp.domain.model.Exercise
import com.workoutapp.domain.model.ExerciseCategory
import com.workoutapp.domain.model.MuscleGroup
import com.workoutapp.domain.model.WorkoutType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.Date
import kotlin.random.Random

/** Runs only where private/strength-pool.tsv exists: an export of a real exercise table, kept out of git. */
class RealPoolTest {
    private val gym = listOf("Barbell", "Dumbbell", "Cable", "Machine", "Bench", "Smith Machine", "Kettlebell", "Resistance Band", "Other")

    @Test fun `500 workouts from a real exercise table are all full body`() {
        val file = listOf(File("../private/strength-pool.tsv"), File("private/strength-pool.tsv")).firstOrNull { it.exists() }
        assumeTrue("no local export", file != null)
        val last = mutableMapOf<String, Date>()
        val on = mutableListOf<String>()
        val pool = file!!.readLines().map { it.split("\t") }.map { (id, name, muscles, equipment, category, active, date) ->
            if (date != "0") last[id] = Date(date.toLong())
            Exercise(
                id, name, muscles.split(",").filter { it.isNotBlank() }.map { MuscleGroup.valueOf(it.trim()) }, equipment,
                WorkoutType.PULL, ExerciseCategory.valueOf(category)
            ).also { if (active == "1") on += id }
        }.let { FullBody.available(it, on, gym) }
        val missing = FullBody.EXTRA_IDS.filter { id -> pool.none { it.id == id } }
        assertEquals("ids that are not in the real table", emptyList<String>(), missing)
        val now = Date(last.values.maxOf { it.time } + 3L * 24 * 60 * 60 * 1000)
        val counts = sortedMapOf<String, Int>()
        repeat(500) { seed ->
            val picked = FullBody.pick(pool, last, emptySet(), emptySet(), now, Random(seed))
            assertEquals(listOf(LiftSlot.PUSH, LiftSlot.PULL, LiftSlot.LEGS, LiftSlot.CORE, LiftSlot.CORE), picked.map(FullBody::slotOf))
            assertEquals("Full body", FullBody.title(picked))
            assertTrue(picked.take(3).count { it.id !in last } <= 1)
            picked.take(3).forEach { counts.merge("${FullBody.slotOf(it)} ${it.name}", 1, Int::plus) }
        }
        println("500 workouts from ${pool.size} exercises")
        counts.forEach { (name, n) -> println("$n\t$name") }
        // Everything that can come up, also what 500 picks never showed.
        FullBody.pick(pool, last, emptySet(), emptySet(), now, Random(0)).take(3).forEach { lift ->
            (FullBody.swapOptions(lift, pool) + lift).sortedBy { it.name }.forEach {
                println("CANDIDATE ${FullBody.slotOf(it)}\t${it.name}\t${if (it.id in last) "done" else "never done"}")
            }
        }
    }

    private operator fun <T> List<T>.component6() = this[5]
    private operator fun <T> List<T>.component7() = this[6]
}
