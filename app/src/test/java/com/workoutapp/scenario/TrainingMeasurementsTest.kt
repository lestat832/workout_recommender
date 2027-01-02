package com.workoutapp.scenario

import com.workoutapp.domain.model.Exercise
import com.workoutapp.domain.model.SetType
import com.workoutapp.domain.usecase.FullBody
import com.workoutapp.domain.usecase.LiftHistory
import com.workoutapp.domain.usecase.LiftSlot
import com.workoutapp.domain.usecase.SetFlow
import com.workoutapp.domain.usecase.StrengthSetPrescriber
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.TimeZone
import kotlin.random.Random
import com.workoutapp.domain.model.Set as WorkoutSet

/** Numbers for a coach to judge, printed to the log. Nothing here says what is right. */
class TrainingMeasurementsTest {
    private val zone = TimeZone.getDefault()
    @Before fun utc() = TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    @After fun restore() = TimeZone.setDefault(zone)

    private fun runs(table: Table, client: Client, equipment: List<String> = FULL_GYM) = List(SEEDS) { simulate(table, client, it, equipment) }
    private fun each(title: String, clients: List<Client> = Clients.all, show: (List<List<Session>>) -> String) {
        println("\n== $title")
        for (table in Tables.every) for (client in clients) println("${table.name} | ${client.name} | ${show(runs(table, client))}")
    }
    private fun Double.short() = "%.1f".format(this)
    private fun Collection<Number>.mean() = if (isEmpty()) "-" else map { it.toDouble() }.average().short()
    private fun normalMain(run: List<Session>) = run.filter { !it.state.isDeloadWeek }.flatMap { it.main }

    @Test fun `C2 and C3 - how weights and rep targets move in twelve weeks`() = each("C2, C3: first against last suggestion of each lift, outside recovery") { runs ->
        val lifts = runs.flatMap { run -> normalMain(run).groupBy { it.exercise.id }.values }.filter { it.size >= 2 }
        // Steps between suggestions. Less help on an assisted exercise is a step up.
        val weights = lifts.map { l -> l.filter { it.suggested != null }.zipWithNext { a, b -> gain(a.exercise, a.suggested!!, b.suggested!!) } }.filter { it.isNotEmpty() }
        val reps = lifts.map { l -> l.last().targetReps - l.first().targetReps }
        val rises = weights.sumOf { w -> w.count { it > 0f } }
        val falls = weights.sumOf { w -> w.count { it < 0f } }
        "lifts ${weights.size}, steps up $rises, steps down $falls, biggest gain ${weights.maxOfOrNull { it.sum() }} lb, " +
            "mean gain ${weights.map { it.sum() }.mean()} lb | rep target ${reps.minOrNull()}..${reps.maxOrNull()}, mean ${reps.mean()}, " +
            "highest ${lifts.flatten().maxOf { it.targetReps }}, lowest ${lifts.flatten().minOf { it.targetReps }} | " +
            "main lifts without a weight to go by ${runs.flatten().flatMap { it.main }.let { all -> "${all.count { it.suggested == null && it.done.any { s -> s.weight > 0f } }} of ${all.size}" }}"
    }

    /** For each client and lift, over all seeds: what it started and ended with, steps up, and the longest run of plans without one. */
    @Test fun `pace - every lift of every client`() {
        for (table in Tables.every) for (client in Clients.all) {
            val runs = runs(table, client)
            println("\n== PACE ${table.name} | ${client.name} | recovery workouts ${runs.map { r -> r.count { it.state.isDeloadWeek } }.mean()}")
            runs.flatMap { run -> normalMain(run).filter { it.suggested != null }.groupBy { it.exercise.id }.values }.groupBy { it[0].exercise.name }.toSortedMap().forEach { (name, lifts) ->
                val steps = lifts.map { l -> l.zipWithNext { a, b -> gain(a.exercise, a.suggested!!, b.suggested!!) } }
                val waits = steps.map { s -> s.joinToString("") { if (it > 0f) "|" else "." }.split("|").maxOf { it.length } }
                println("$name\t${lifts.map { it.size }.mean()} times\t${lifts.map { it.first().suggested!! }.mean()} -> ${lifts.map { it.last().suggested!! }.mean()} lb" +
                    "\tsteps ${steps.map { s -> s.count { it > 0f } }.mean()}\tmost ${steps.maxOf { it.sum() }} lb\tlongest wait ${waits.max()}")
            }
        }
    }

    @Test fun `C2 - one lift repeated, session by session`() {
        println("\n== C2: the same three lifts every session, seed 0. Weight x rep target, R is recovery")
        val three = Table("three lifts", Tables.synthetic.all, Tables.synthetic.active, Tables.synthetic.doneDaysAgo)
        val ids = listOf("1", "9", "16")
        val narrow = Table(three.name, three.all.filter { it.id in ids + FullBody.CORE_IDS }, three.active, three.doneDaysAgo)
        for (client in Clients.all) println("${client.name}: " + simulate(narrow, client, 0).joinToString(" ") { s ->
            val press = s.main[0]
            "${press.suggested?.toInt() ?: "?"}x${press.targetReps}x${press.plan.workingSets.size}${if (s.state.isDeloadWeek) "R" else ""}"
        })
    }

    @Test fun `C4 - variety`() {
        each("C4: variety", listOf(Clients.asPlanned, Clients.onceAWeek, Clients.newcomer)) { runs ->
            val sessions = runs.sumOf { it.size }
            LiftSlot.entries.take(3).joinToString(" | ") { slot ->
                val picks = runs.map { run -> run.map { s -> s.date to s.main[slot.ordinal].exercise } }
                val again = picks.sumOf { p -> p.zipWithNext().count { (a, b) -> daysBetween(a.first, b.first) <= 2 && a.second.id == b.second.id } }
                "$slot: ${picks.map { p -> p.map { it.second.id }.distinct().size }.mean()} different, most used ${picks.map { p -> p.groupingBy { it.second.id }.eachCount().values.max() }.mean()} times, " +
                    "same again within 2 days $again of $sessions" +
                    if (slot != LiftSlot.LEGS) "" else ", same kind within 2 days ${picks.sumOf { p -> p.zipWithNext().count { (a, b) -> daysBetween(a.first, b.first) <= 2 && kind(a.second) == kind(b.second) } }}"
            } + " | close pairs ${runs.sumOf { r -> r.zipWithNext().count { (a, b) -> daysBetween(a.date, b.date) <= 2 } }}"
        }
        for (table in Tables.every) {
            println("\n== C4: ${table.name}, does as planned: times per client in 12 weeks, longest gap in days")
            val runs = runs(table, Clients.asPlanned)
            runs.flatten().flatMap { it.main }.groupBy { it.exercise.id }.values.sortedWith(compareBy({ it[0].position }, { -it.size })).forEach { lifts ->
                val gap = runs.maxOf { run -> run.filter { s -> s.main.any { it.exercise.id == lifts[0].exercise.id } }.zipWithNext { a, b -> daysBetween(a.date, b.date) }.maxOrNull() ?: 0 }
                println("${LiftSlot.entries[lifts[0].position]}\t${(lifts.size.toDouble() / SEEDS).short()}\t$gap\t${lifts[0].exercise.name}")
            }
            val kinds = runs.flatten().groupingBy { kind(it.main[2].exercise) }.eachCount()
            println("leg work per client: " + kinds.entries.joinToString { "${it.key} ${(it.value.toDouble() / SEEDS).short()}" })
        }
    }

    @Test fun `C4 - what is left once lifts count as stuck`() = each("C4: share of presses and pulls that are dips or pull-ups, weeks 1-4, 5-8 and 9-12", listOf(Clients.asPlanned, Clients.addsFive, Clients.newcomer)) { runs ->
        (0..2).joinToString { month ->
            val lifts = runs.flatten().filter { daysBetween(FIRST_MONDAY, it.date) / 28 == month }.flatMap { it.main.take(2) }
            "${lifts.count { it.exercise.equipment == "Bodyweight" } * 100 / lifts.size}%"
        }
    }

    @Test fun `C3 - what the app says to someone who gets 4 reps`() {
        println("\n== C3: 4, 4, 3, 3 reps. Plans for one press")
        val run = simulate(Tables.synthetic, Clients.missesBadly, 0)
        run.flatMap { it.main }.filter { it.exercise.id == "1" }.forEach { println("${it.suggested} x ${it.targetReps}: ${it.plan.rationale}") }
    }

    @Test fun `C5 and C6 - recovery sessions`() = each("C5, C6: recovery sessions per client") { runs ->
        val all = runs.flatten().filter { it.state.isDeloadWeek }
        val sameWeek = runs.sumOf { run ->
            run.withIndex().count { (i, s) -> s.state.isDeloadWeek && run.getOrNull(i + 1)?.let { daysBetween(s.date, it.date) <= 4 && !it.state.isDeloadWeek } == true }
        }
        "${(all.size.toDouble() / SEEDS).short()} of ${runs[0].size} sessions | " + all.groupingBy { it.state.deloadReason }.eachCount().entries.joinToString { "${it.key} ${(it.value.toDouble() / SEEDS).short()}" } +
            " | followed by a full session within 4 days ${(sameWeek.toDouble() / SEEDS).short()} | in a row ${runs.sumOf { r -> r.zipWithNext().count { (a, b) -> a.state.isDeloadWeek && b.state.isDeloadWeek } }}" +
            " | on days ${runs[0].filter { it.state.isDeloadWeek }.map { daysBetween(FIRST_MONDAY, it.date) }}"
    }

    @Test fun `C6 - every second week`() = each("C6: one session every two weeks", listOf(Client("every 14 days", (0..11).map { it * 14 }), Client("every 13 days", (0..11).map { it * 13 }))) { runs ->
        "recovery sessions ${runs.map { r -> r.count { it.state.isDeloadWeek } }.mean()} of ${runs[0].size}"
    }

    @Test fun `C7 - working sets a week`() = each("C7: working sets a week, by the first muscle of the exercise and the kind of leg work", listOf(Clients.asPlanned, Clients.newcomer, Clients.rampsUp, Clients.onceAWeek)) { runs ->
        val sets = sortedMapOf<String, Int>()
        runs.flatten().flatMap { it.lifts }.forEach { l ->
            val part = if (l.position == 2) "legs ${kind(l.exercise)}" else if (l.exercise.id == "27") "chest (dips)" else l.exercise.muscleGroups.first().name.lowercase() + if (l.position > 2) " extension or core" else ""
            sets.merge(part, l.plan.workingSets.size, Int::plus)
            if (l.position < 2 && l.exercise.muscleGroups.size > 1) l.exercise.muscleGroups.drop(1).forEach { sets.merge("also listed: ${it.name.lowercase()}", l.plan.workingSets.size, Int::plus) }
        }
        sets.entries.joinToString { "${it.key} ${(it.value / 12.0 / SEEDS).short()}" }
    }

    @Test fun `C8 - minutes`() = each("C8: minutes, 45 s a set plus the app's rests; then with 2 min to change exercise") { runs ->
        val minutes = runs.flatten().map { s ->
            s.lifts.sumOf { l ->
                l.rows.indices.sumOf { i ->
                    val type = l.plan.sets[i].setType
                    45 + (SetFlow.restSeconds(l.rows.mapIndexed { j, set -> set.copy(completed = j <= i) }, i, type) ?: 0)
                }
            } / 60.0
        }
        val sets = runs.flatten().map { s -> s.lifts.sumOf { it.rows.size } }
        "${minutes.min().short()} to ${minutes.max().short()}, mean ${minutes.mean()} | with changes ${(minutes.min() + 8).short()} to ${(minutes.max() + 8).short()}, mean ${minutes.map { it + 8 }.mean()} | sets ${sets.min()}..${sets.max()}, warm-up sets ${runs.flatten().flatMap { it.lifts }.sumOf { l -> l.plan.sets.count { it.setType != SetType.WORKING } }.toDouble().div(runs.sumOf { it.size }).short()}"
    }

    @Test fun `C9 - light barbell lifts in recovery`() {
        println("\n== C9: recovery weight of a barbell press, and of loads a beginner uses")
        for (w in listOf(45f, 50f, 55f, 60f, 95f, 52.5f)) {
            val bench = Tables.synthetic.all.first { it.id == "1" }
            val history = LiftHistory(List(5) { List(4) { WorkoutSet(8, w, true) } })
            println("$w -> " + StrengthSetPrescriber.plan(bench, 0, null, history, 4, true).sets.map { it.recommendedWeight })
        }
    }

    @Test fun `B8 to B10 - other gyms`() {
        val gyms = linkedMapOf(
            "B8 dumbbells only" to listOf("Dumbbell"), "B8 dumbbells and bench" to listOf("Dumbbell", "Bench"), "B8 dumbbells and bodyweight" to listOf("Dumbbell", "Bodyweight"),
            "B9 nothing ticked" to emptyList(), "B9 None" to listOf("None"), "B9 Bodyweight" to listOf("Bodyweight"),
            "B10 cable only" to listOf("Cable"), "B10 cable and bodyweight" to listOf("Cable", "Bodyweight")
        )
        for (table in Tables.every) for ((name, equipment) in gyms) {
            val pool = table.pool(equipment)
            val last = table.doneDaysAgo.mapValues { FIRST_MONDAY.plusDays(-it.value) }
            val picks = List(500) { FullBody.pick(pool, last, emptySet(), emptySet(), FIRST_MONDAY, Random(it)) }
            val ok = picks.count { FullBody.isComplete(it) && FullBody.hasCore(it) }
            println("\n== $name, ${table.name}: $ok of 500 workouts come together")
            LiftSlot.entries.take(3).forEach { slot ->
                println("  $slot: " + picks.mapNotNull { p -> p.firstOrNull { FullBody.slotOf(it) == slot } }.groupingBy { "${it.name} (${it.equipment})" }.eachCount().entries.sortedByDescending { it.value }.joinToString { "${it.key} ${it.value}" })
            }
            if (ok == 500) for (client in listOf(Clients.asPlanned, Clients.newcomer)) {
                val runs = runs(table, client, equipment)
                val lifts = runs.flatMap { run -> normalMain(run).groupBy { it.exercise.id }.values }
                assertTrue(runs.flatten().all { it.main.size == 3 })
                println("  12 weeks, ${client.name}: recovery sessions ${runs.map { r -> r.count { it.state.isDeloadWeek } }.mean()}, highest rep target ${lifts.flatten().maxOf { it.targetReps }}, mean last rep target ${lifts.map { it.last().targetReps }.mean()}")
            }
        }
    }

    private fun kind(e: Exercise) = when {
        "Curl" in e.name && "Squat" !in e.name -> "leg curl"
        e.id == "10" || e.id == "v2_90" || "Deadlift" in e.name -> "hinge"
        "Lunge" in e.name || "Split" in e.name -> "one leg"
        "quat" in e.name -> "squat"
        else -> "other"
    }

    private companion object { const val SEEDS = 25 }
}
