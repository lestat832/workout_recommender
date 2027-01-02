package com.workoutapp.data.repository

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.workoutapp.data.database.WorkoutDatabase
import com.workoutapp.domain.model.*
import com.workoutapp.domain.model.Set as WorkoutSet
import com.workoutapp.domain.usecase.LiftHistory
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Calendar
import java.util.Date

@RunWith(AndroidJUnit4::class)
class WorkoutSaveTest {
    private lateinit var db: WorkoutDatabase
    private lateinit var repo: WorkoutRepositoryImpl
    private val bench = Exercise("bench", "Bench Press", listOf(MuscleGroup.CHEST), "Barbell", WorkoutType.PUSH)

    @Before fun open() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(context, WorkoutDatabase::class.java).build()
        repo = WorkoutRepositoryImpl(db.workoutDao(), db.exerciseDao())
        ExerciseRepositoryImpl(db.exerciseDao(), context).createCustomExercise(bench)
    }

    @After fun close() = db.close()

    private fun workout(status: WorkoutStatus, date: Date = Date(), format: WorkoutFormat = WorkoutFormat.STRENGTH) = Workout(
        "w", date, WorkoutType.PUSH, status, gymId = 1, format = format,
        exercises = listOf(WorkoutExercise("e", "w", bench, listOf(WorkoutSet(8, 52.5f, true)), rir = 2))
    )

    @Test fun savingKeepsReserveWeightAndStatus() = runBlocking {
        repo.createWorkoutWithExercises(workout(WorkoutStatus.IN_PROGRESS))
        repo.saveWorkout(workout(WorkoutStatus.COMPLETED))
        val saved = repo.getWorkoutById("w")!!
        assertEquals(WorkoutStatus.COMPLETED, saved.status)
        assertEquals(2, saved.exercises.single().rir)
        assertEquals(52.5f, saved.exercises.single().sets.single().weight)
    }

    @Test fun savingWithoutAnExerciseRemovesItsRow() = runBlocking {
        val both = workout(WorkoutStatus.IN_PROGRESS).let { it.copy(exercises = it.exercises + it.exercises.single().copy(id = "e2")) }
        repo.createWorkoutWithExercises(both)
        assertEquals(setOf("e", "e2"), db.workoutDao().getWorkoutExercises("w").map { it.id }.toSet())
        repo.saveWorkout(both.copy(exercises = both.exercises.filter { it.id == "e2" }))
        assertEquals(listOf("e2"), db.workoutDao().getWorkoutExercises("w").map { it.id })
    }

    @Test fun savingAWorkoutThatIsGoneFailsAndLeavesNothing() = runBlocking {
        assertTrue(runCatching { repo.saveWorkout(workout(WorkoutStatus.COMPLETED)) }.isFailure)
        assertEquals(emptyList<String>(), db.workoutDao().getWorkoutExercises("w").map { it.id })
    }

    @Test fun anOldConditioningWorkoutIsFoundByItsOwnDate() = runBlocking {
        val april = Calendar.getInstance().apply { clear(); set(2026, Calendar.APRIL, 27, 5, 0) }.time
        repo.createWorkoutWithExercises(workout(WorkoutStatus.COMPLETED, april, WorkoutFormat.AMRAP))
        assertTrue(repo.hasConditioningWorkoutOn(1, WorkoutFormat.AMRAP, april))
        assertFalse(repo.hasConditioningWorkoutOn(1, WorkoutFormat.EMOM, april))
        assertFalse(repo.hasConditioningWorkoutOn(1, WorkoutFormat.AMRAP, Date()))
    }

    @Test fun onlyFinishedExercisesCountAsDoneAndOrderIsKept() = runBlocking {
        val base = workout(WorkoutStatus.COMPLETED)
        val rows = listOf("z", "a", "m").map { base.exercises.single().copy(id = it) }
        repo.createWorkoutWithExercises(base.copy(exercises = rows))
        repo.saveWorkout(base.copy(exercises = rows.reversed()))
        assertEquals(listOf("m", "a", "z"), repo.getWorkoutById("w")!!.exercises.map { it.id })
        assertEquals(setOf("bench"), repo.getExerciseLastPerformedDates().keys)
        repo.saveWorkout(base.copy(exercises = rows.map { it.copy(sets = listOf(WorkoutSet(8, 50f, false))) }))
        assertEquals(emptySet<String>(), repo.getExerciseLastPerformedDates().keys)
        assertEquals(emptyList<String>(), repo.getExerciseIdsFromLastWeek())
    }

    @Test fun liftHistoryHoldsFinishedStrengthWorkoutsNewestFirst() = runBlocking {
        val row = bench.copy(id = "row", name = "Row")
        fun day(n: Int) = Calendar.getInstance().apply { clear(); set(2026, Calendar.MAY, n, 18, 0) }.time
        suspend fun store(id: String, day: Int, vararg rows: WorkoutSet, format: WorkoutFormat = WorkoutFormat.STRENGTH) = repo.createWorkoutWithExercises(
            workout(WorkoutStatus.COMPLETED, day(day), format).copy(
                id = id, exercises = rows.mapIndexed { i, set -> WorkoutExercise("$id-$i", id, bench, listOf(set)) }
            )
        )
        // Not stored in the order of their dates.
        store("b", 2, WorkoutSet(8, 105f, true))
        store("a", 1, WorkoutSet(8, 100f, true))
        store("c", 3, WorkoutSet(8, 110f, true))
        store("twice", 4, WorkoutSet(8, 115f, true), WorkoutSet(5, 115f, true))
        store("amrap", 5, WorkoutSet(20, 45f, true), format = WorkoutFormat.AMRAP)
        store("unfinished", 6, WorkoutSet(8, 200f, false))

        val history = repo.getLiftHistory(listOf(bench), setOf("b")).getValue(bench.id)
        assertEquals(
            listOf(
                listOf(WorkoutSet(8, 115f, true), WorkoutSet(5, 115f, true)),
                listOf(WorkoutSet(8, 110f, true)),
                listOf(WorkoutSet(8, 100f, true))
            ),
            history.normal
        )
        assertEquals(listOf(listOf(WorkoutSet(8, 105f, true))), history.recovery)
        assertEquals(mapOf(row.id to LiftHistory()), repo.getLiftHistory(listOf(row), emptySet()))
    }
}
