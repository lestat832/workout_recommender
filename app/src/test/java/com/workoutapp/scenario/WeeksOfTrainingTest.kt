package com.workoutapp.scenario

import com.workoutapp.domain.usecase.BlockPeriodization.DeloadReason
import com.workoutapp.domain.usecase.FullBody
import com.workoutapp.domain.usecase.LiftSlot
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.TimeZone

/** What must hold for every client, whoever they are. Each check runs [SEEDS] times per client and exercise table. */
class WeeksOfTrainingTest {
    private val zone = TimeZone.getDefault()
    @Before fun utc() = TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    @After fun restore() = TimeZone.setDefault(zone)

    private fun forEveryRun(clients: List<Client> = Clients.all, check: (where: String, run: List<Session>) -> Unit) {
        for (table in Tables.every) for (gym in listOf(FULL_GYM, DUMBBELLS)) for (client in clients) repeat(SEEDS) { seed ->
            val where = "${table.name} table, ${gym.size} kinds of equipment, ${client.name}, seed $seed"
            check(where, runs.getOrPut(where) { simulate(table, client, seed, gym) })
        }
    }

    private class Shown(val session: Int, val lift: Lift)
    /** For each exercise, the sessions outside recovery in which the app named a weight. */
    private fun suggestions(run: List<Session>): Map<String, List<Shown>> = run
        .flatMapIndexed { i, s -> if (s.state.isDeloadWeek) emptyList() else s.main.filter { it.suggested != null }.map { Shown(i, it) } }
        .groupBy { it.lift.exercise.id }

    @Test fun `every session has a press, a pull, legs and core`() = forEveryRun { where, run ->
        run.forEachIndexed { i, s ->
            assertEquals("$where, session $i", LiftSlot.entries + LiftSlot.CORE, s.lifts.map { FullBody.slotOf(it.exercise) })
            assertEquals("$where, session $i", listOf(0, 1, 2, 3, 3), s.lifts.map { it.position })
            assertEquals("$where, session $i", "Full body", FullBody.title(s.lifts.map { it.exercise }))
        }
    }

    @Test fun `weights never drift down when everything is done as suggested`() = forEveryRun(Clients.obedient + Clients.onePlus + Clients.addsFive) { where, run ->
        suggestions(run).forEach { (_, shown) ->
            shown.zipWithNext { a, b ->
                assertTrue("$where, ${b.lift.exercise.name}, session ${b.session}: ${a.lift.suggested} became ${b.lift.suggested}", b.lift.suggested!! >= a.lift.suggested!!)
            }
        }
    }

    @Test fun `every suggested weight can be loaded`() = forEveryRun { where, run ->
        run.forEachIndexed { i, s ->
            s.lifts.forEach { lift ->
                lift.rows.filter { it.weight > 0f }.forEach {
                    val step = if (it.weight < 20f) 1f else if (lift.exercise.equipment == "Dumbbell") 2.5f else 5f
                    assertEquals("$where, session $i, ${lift.exercise.name}: ${it.weight}", 0f, it.weight % step)
                }
            }
        }
    }

    @Test fun `no step is bigger than 10 lb for a press or a pull, or 20 lb for legs`() = forEveryRun { where, run ->
        suggestions(run).values.forEach { shown ->
            shown.zipWithNext { a, b ->
                val most = if (b.lift.position == LiftSlot.LEGS.ordinal) 20f else 10f
                val step = b.lift.suggested!! - a.lift.suggested!!
                assertTrue("$where, ${b.lift.exercise.name}, session ${b.session}: $step", kotlin.math.abs(step) <= most)
            }
        }
    }

    @Test fun `a recovery week ends`() = forEveryRun { where, run ->
        run.zipWithNext { a, b -> assertFalse("$where: two recovery sessions in a row, ${b.date}", a.state.isDeloadWeek && b.state.isDeloadWeek) }
    }

    @Test fun `weights come back after a recovery week`() = forEveryRun(Clients.obedient) { where, run ->
        run.forEachIndexed { i, s ->
            if (!s.state.isDeloadWeek) return@forEachIndexed
            s.main.filter { it.suggested != null }.forEach { light ->
                fun normal(of: List<Session>) = of.filter { !it.state.isDeloadWeek }.flatMap { it.main }.filter { it.exercise.id == light.exercise.id }.mapNotNull { it.suggested }
                val before = normal(run.take(i)).lastOrNull()
                val after = normal(run.drop(i + 1)).firstOrNull()
                if (before != null) assertTrue("$where, ${light.exercise.name}: lighter in recovery", light.suggested!! < before)
                if (before != null && after != null) assertTrue("$where, ${light.exercise.name}: $before, then $after", after >= before)
            }
        }
    }

    @Test fun `a holiday of two weeks gives one light session`() = forEveryRun(listOf(Clients.holiday)) { where, run ->
        val first = run.indexOfFirst { daysBetween(FIRST_MONDAY, it.date) >= 49 }
        assertEquals(where, DeloadReason.EXTENDED_ABSENCE, run[first].state.deloadReason)
        assertFalse(where, run[first + 1].state.isDeloadWeek)
        assertEquals(where, 1, run.count { it.state.deloadReason == DeloadReason.EXTENDED_ABSENCE })
    }

    @Test fun `missed reps never raise the weight`() = forEveryRun(listOf(Clients.misses, Clients.missesBadly)) { where, run ->
        suggestions(run).values.forEach { shown ->
            shown.zipWithNext { a, b -> assertTrue("$where, ${b.lift.exercise.name}", b.lift.suggested!! <= a.lift.suggested!!) }
        }
    }

    private companion object {
        const val SEEDS = 25
        /** A hotel gym: few exercises, so each comes up often. */
        val DUMBBELLS = listOf("Dumbbell")
        /** The same seed gives the same weeks, so the checks can share them. */
        val runs = mutableMapOf<String, List<Session>>()
    }
}
