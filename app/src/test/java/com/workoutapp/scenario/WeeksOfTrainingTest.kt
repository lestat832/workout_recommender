package com.workoutapp.scenario

import com.workoutapp.domain.usecase.BlockPeriodization.DeloadReason
import com.workoutapp.domain.usecase.FullBody
import com.workoutapp.domain.usecase.LiftSlot
import com.workoutapp.domain.usecase.Progression
import com.workoutapp.domain.usecase.isLoadedLift
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Ignore
import org.junit.Test
import java.util.TimeZone

/** What must hold for every client, whoever they are. Each check runs [SEEDS] times per client and exercise table. */
class WeeksOfTrainingTest {
    private val zone = TimeZone.getDefault()
    @Before fun utc() = TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    @After fun restore() = TimeZone.setDefault(zone)

    private fun forEveryRun(clients: List<Client> = Clients.all, gyms: List<List<String>> = listOf(FULL_GYM, DUMBBELLS), check: (where: String, run: List<Session>) -> Unit) {
        for (table in Tables.every) for (gym in gyms) for (client in clients) repeat(SEEDS) { seed ->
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
                assertTrue("$where, ${b.lift.exercise.name}, session ${b.session}: ${a.lift.suggested} became ${b.lift.suggested}", gain(b.lift.exercise, a.lift.suggested!!, b.lift.suggested!!) >= 0f)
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
        // Against what the client lifted in the last normal workout. Someone who adds weight himself is built on.
        suggestions(run).values.flatten().forEach { b ->
            val lifted = run.take(b.session).filter { !it.state.isDeloadWeek }.flatMap { it.main }.lastOrNull { it.exercise.id == b.lift.exercise.id }
                ?.let { Progression.workingWeight(it.exercise, it.done) } ?: return@forEach
            val most = if (b.lift.position == LiftSlot.LEGS.ordinal) 20f else 10f
            val step = b.lift.suggested!! - lifted
            assertTrue("$where, ${b.lift.exercise.name}, session ${b.session}: $step", kotlin.math.abs(step) <= most)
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
                val name = "$where, ${light.exercise.name}"
                if (Progression.isAssisted(light.exercise)) {
                    // Less help would be harder, so the help stays and the reps go down.
                    if (before != null) assertTrue("$name: no less help in recovery", gain(light.exercise, before, light.suggested!!) <= 0f)
                    assertTrue("$name: fewer reps in recovery", light.plan.rationale.startsWith("Deload · fewer reps"))
                } else if (before != null) assertTrue("$name: lighter in recovery", light.suggested!! < before)
                if (before != null && after != null) assertTrue("$name: $before, then $after", gain(light.exercise, before, after) >= 0f)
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

    // The pace. Left out: the client who is new to the app. He gets the same press in every workout, because there is no
    // other he knows, so what he shows about pace and variety is that and not when a weight goes up.
    private fun forEveryPace(vararg clients: Client, check: (where: String, run: List<Session>) -> Unit) = forEveryRun(clients.toList(), listOf(FULL_GYM), check)

    @Test fun `at least half of the loaded lifts get heavier when everything is done as planned`() = forEveryPace(Clients.asPlanned) { where, run ->
        val often = suggestions(run).values.filter { it.size >= 3 }
        val heavier = often.count { gain(it[0].lift.exercise, it.first().lift.suggested!!, it.last().lift.suggested!!) > 0f }
        assertTrue("$where: $heavier of ${often.size}", often.isNotEmpty() && heavier * 2 >= often.size)
    }

    @Test fun `no lift gains more than 10 lb for each time it was done`() = forEveryPace(*(Clients.obedient - Clients.newcomer).toTypedArray()) { where, run ->
        suggestions(run).values.forEach { shown ->
            val gained = gain(shown[0].lift.exercise, shown.first().lift.suggested!!, shown.last().lift.suggested!!)
            assertTrue("$where, ${shown[0].lift.exercise.name}: $gained lb in ${shown.size} times", gained <= 10f * (shown.size - 1))
        }
    }

    /** What the plans for one lift asked for, outside recovery, with the workouts of that lift before each. */
    private fun plans(run: List<Session>): Collection<List<Lift>> =
        run.filter { !it.state.isDeloadWeek }.flatMap { it.main }.filter { isLoadedLift(it.exercise.equipment) }.groupBy { it.exercise.id }.values

    @Test fun `one rep short every time holds the weight`() = forEveryPace(Clients.getsSeven) { where, run ->
        plans(run).forEach { lifts ->
            lifts.zipWithNext { a, b ->
                assertTrue("$where, ${b.exercise.name}: the weight is gone", b.suggested != null)
                if (a.suggested != null) assertEquals("$where, ${b.exercise.name}", a.suggested!!, b.suggested!!, 0f)
            }
        }
    }

    @Test fun `4 reps on every set never lose the weight or raise it`() = forEveryPace(Clients.getsFour) { where, run ->
        plans(run).forEach { lifts ->
            val exercise = lifts[0].exercise
            lifts.forEach { lift ->
                // The sessions before the first one were sets of 8 at the own weight, and nothing later has 5 reps.
                // So that is the best he did, and one step above it is the most that was ever earned.
                val above = gain(exercise, lift.own, lift.suggested ?: return@forEach)
                assertTrue("$where, ${exercise.name}: ${lift.suggested} after ${lift.own} for 8", above <= Progression.step(exercise, lift.own))
            }
            lifts.zipWithNext { a, b ->
                assertTrue("$where, ${exercise.name}: the weight is gone", b.suggested != null)
                if (a.suggested != null) assertTrue("$where, ${exercise.name}: ${a.suggested} became ${b.suggested}", gain(exercise, a.suggested!!, b.suggested!!) <= 0f)
            }
        }
    }

    @Ignore("Open: after a step of more than a tenth of the weight, 50 to 60 lb for example, a miss asks for 10 reps instead of 8 once")
    @Test fun `missed reps leave the goal where it is`() = forEveryPace(Clients.getsSeven, Clients.getsFour) { where, run ->
        // Until the app knows four workouts the goal still comes from the template.
        plans(run).forEach { lifts ->
            lifts.filter { it.known >= 4 }.zipWithNext { a, b -> assertEquals("$where, ${b.exercise.name}, ${b.suggested}", a.targetReps, b.targetReps) }
        }
    }

    @Test fun `someone who needs two tries at each weight still gets on`() = forEveryPace(Clients.twoTries) { where, run ->
        val lifts = suggestions(run).values
        lifts.forEach { shown ->
            var same = 1
            shown.zipWithNext { a, b ->
                same = if (a.lift.suggested == b.lift.suggested) same + 1 else 1
                assertTrue("$where, ${b.lift.exercise.name}: ${b.lift.suggested} for the ${same}th time", same <= 4)
            }
        }
        val often = lifts.filter { it.size >= 4 }
        assertTrue("$where: nothing got heavier", often.isEmpty() || often.any { gain(it[0].lift.exercise, it.first().lift.suggested!!, it.last().lift.suggested!!) > 0f })
    }

    private fun everySeed(table: Table, client: Client) = List(SEEDS) { simulate(table, client, it) }

    @Test fun `dips and pull-ups stay a part of the whole`() {
        for (table in Tables.every) {
            val lifts = everySeed(table, Clients.asPlanned).flatten().filter { daysBetween(FIRST_MONDAY, it.date) >= 56 }.flatMap { it.main.take(2) }
            val share = lifts.count { it.exercise.equipment == "Bodyweight" } * 100 / lifts.size
            assertTrue("${table.name}: $share%", share <= 30)
        }
    }

    // Which lift comes is drawn by lot, so now and then one stays away for long whoever the client is. These two
    // checks compare with the client whose lifts are never stuck: being stuck must not add to that.

    @Test fun `someone who starts stuck gets his lifts back like anyone else`() {
        for (table in Tables.every) {
            fun backInEightWeeks(client: Client) = everySeed(table, client).map { run ->
                run.filter { daysBetween(FIRST_MONDAY, it.date) < 56 }.flatMap { it.main }.map { it.exercise.id }.filter { it in table.doneDaysAgo }.distinct().size
            }.average()
            everySeed(table, Clients.stuck).forEach { run -> assertEquals("${table.name}: recovery workouts", 3, run.count { it.state.isDeloadWeek }) }
            val stuck = backInEightWeeks(Clients.stuck)
            val free = backInEightWeeks(Clients.asPlanned)
            assertTrue("${table.name}: $stuck lifts against $free", stuck >= free * 0.95)
        }
    }

    @Test fun `a lift that is stuck stays away no longer than any other`() {
        for (table in Tables.every) {
            /** Of the lifts done twice in the first four weeks, the percentage that was away for more than eight. */
            fun away(client: Client): Double {
                val gaps = everySeed(table, client).flatMap { run ->
                    run.flatMap { s -> s.main.map { it.exercise.id to daysBetween(FIRST_MONDAY, s.date) } }.groupBy({ it.first }, { it.second }).values
                        .filter { days -> days.count { it < 28 } >= 2 }.map { days -> (days + 84).zipWithNext { a, b -> b - a }.max() }
                }
                return gaps.count { it > 56 } * 100.0 / gaps.size
            }
            val free = away(Clients.asPlanned)
            assertTrue("${table.name}: $free%", free <= 15)
            for (client in listOf(Clients.misses, Clients.missesBadly, Clients.getsSeven, Clients.getsFour, Clients.stuck)) {
                val stuck = away(client)
                assertTrue("${table.name}, ${client.name}: $stuck% against $free%", stuck <= free + 5)
            }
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
