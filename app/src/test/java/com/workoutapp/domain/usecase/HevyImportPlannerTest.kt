package com.workoutapp.domain.usecase

import com.workoutapp.data.utils.HevyExerciseData
import com.workoutapp.data.utils.HevySetData
import com.workoutapp.data.utils.HevyWorkoutData
import com.workoutapp.domain.model.Exercise
import com.workoutapp.domain.model.ExerciseCategory
import com.workoutapp.domain.model.MuscleGroup
import com.workoutapp.domain.model.Workout
import com.workoutapp.domain.model.WorkoutExercise
import com.workoutapp.domain.model.WorkoutFormat
import com.workoutapp.domain.model.WorkoutStatus
import com.workoutapp.domain.model.WorkoutType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.Date
import com.workoutapp.domain.model.Set as WorkoutSet

class HevyImportPlannerTest {
    private fun at(day: Int, hour: Int, minute: Int = 0): Date =
        Calendar.getInstance().apply { clear(); set(2026, 0, day, hour, minute) }.time

    private fun exercise(id: String, name: String, equipment: String = "Barbell", userCreated: Boolean = false) =
        Exercise(id, name, listOf(MuscleGroup.CHEST), equipment, WorkoutType.PUSH, isUserCreated = userCreated)

    private val bench = exercise("1", "Barbell Bench Press")
    private val row = exercise("9", "Seated Cable Row", "Cable")
    private val catalog = listOf(bench, row)

    private fun hevy(start: Date, name: String = "Bench Press (Barbell)", vararg sets: Pair<Float, Int> = arrayOf(135f to 8, 185f to 6)) =
        HevyWorkoutData("Test", start, Date(start.time + 25 * 60000L), 25, listOf(
            HevyExerciseData(name, sets.mapIndexed { i, (w, r) -> HevySetData(i, "normal", w, r, null, null, null) })
        ))

    private fun saved(
        start: Date, exercise: Exercise = bench, status: WorkoutStatus = WorkoutStatus.COMPLETED,
        format: WorkoutFormat = WorkoutFormat.STRENGTH, vararg sets: Pair<Float, Int> = arrayOf(135f to 8, 185f to 6)
    ) = Workout("saved", start, WorkoutType.PUSH, status, 1L, format, exercises = listOf(
        WorkoutExercise("we", "saved", exercise, sets.map { (w, r) -> WorkoutSet(r, w, true) })
    ))

    private fun plan(incoming: HevyWorkoutData, vararg existing: Workout, exercises: List<Exercise> = catalog) =
        HevyImportPlanner.plan(listOf(incoming), existing.toList(), exercises, gymId = 7L)

    @Test fun `a new workout keeps its date, sets, length and gym`() {
        val fresh = plan(hevy(at(5, 17))).fresh.single()
        assertEquals(at(5, 17), fresh.date)
        assertEquals(WorkoutStatus.COMPLETED, fresh.status)
        assertEquals(25, fresh.durationMinutes)
        assertEquals(7L, fresh.gymId)
        assertEquals("1", fresh.exercises.single().exercise.id)
        assertEquals(listOf(WorkoutSet(8, 135f, true), WorkoutSet(6, 185f, true)), fresh.exercises.single().sets)
        assertTrue(fresh.exercises.all { it.workoutId == fresh.id })
    }

    @Test fun `the same start minute is already here even if edited later`() {
        val result = plan(hevy(at(5, 17), "Bench Press (Barbell)", 200f to 1), saved(at(5, 17)))
        assertEquals(1, result.alreadyHere)
        assertTrue(result.fresh.isEmpty() && result.similar.isEmpty())
    }

    @Test fun `identical sets at another hour or across midnight are already here`() {
        assertEquals(1, plan(hevy(at(5, 10, 20)), saved(at(5, 7))).alreadyHere)
        assertEquals(1, plan(hevy(at(5, 23)), saved(at(6, 7))).alreadyHere)
    }

    @Test fun `the same routine two days later is new`() {
        assertEquals(1, plan(hevy(at(7, 7)), saved(at(5, 7))).fresh.size)
    }

    @Test fun `one stored workout can only account for one incoming workout`() {
        val result = HevyImportPlanner.plan(listOf(hevy(at(5, 9)), hevy(at(5, 18))), listOf(saved(at(5, 7))), catalog, 7L)
        assertEquals(1, result.alreadyHere)
        assertEquals(1, result.similar.size)
    }

    @Test fun `same day with a shared exercise but other sets asks`() {
        val result = plan(hevy(at(5, 17), "Bench Press (Barbell)", 200f to 1), saved(at(5, 7)))
        assertEquals("saved", result.similar.single().existing.id)
        assertTrue(result.fresh.isEmpty())
    }

    @Test fun `an unfinished workout with the same sets asks instead of being skipped`() {
        assertEquals(1, plan(hevy(at(5, 17)), saved(at(5, 16), status = WorkoutStatus.IN_PROGRESS)).similar.size)
    }

    @Test fun `same day with nothing shared, or a conditioning session, is new`() {
        assertEquals(1, plan(hevy(at(5, 17)), saved(at(5, 7), row, sets = arrayOf(90f to 12))).fresh.size)
        assertEquals(1, plan(hevy(at(5, 17)), saved(at(5, 17), format = WorkoutFormat.EMOM)).fresh.size)
    }

    @Test fun `the exercise an earlier import used wins over a name match`() {
        val earlier = exercise("hevy_bench_press__barbell_", "Bench Press (Barbell)", userCreated = true)
        assertEquals(earlier.id, plan(hevy(at(5, 17)), exercises = catalog + earlier).fresh.single().exercises.single().exercise.id)
    }

    @Test fun `an earlier import's trailing space still finds its exercise`() {
        val earlier = exercise("hevy_test_combo_", "Test Combo ", "Other", userCreated = true)
        val result = plan(hevy(at(5, 17), "Test Combo", 60f to 10), exercises = catalog + earlier + exercise("c", "Test Combo"))
        assertEquals(earlier.id, result.fresh.single().exercises.single().exercise.id)
    }

    @Test fun `the same numbers under another exercise ask`() {
        assertEquals(1, plan(hevy(at(5, 17)), saved(at(6, 7), row)).similar.size)
    }

    @Test fun `same names prefer matching equipment, then the app's own`() {
        val options = listOf(
            exercise("a", "Bulgarian Split Squat", "Bodyweight"),
            exercise("mine", "Bulgarian Split Squat ", "Dumbbell", userCreated = true),
            exercise("b", "Bulgarian Split Squat", "Dumbbell")
        )
        val result = plan(hevy(at(5, 17), "Bulgarian Split Squat (Dumbbell)", 60f to 8), exercises = options)
        assertEquals("b", result.fresh.single().exercises.single().exercise.id)
    }

    @Test fun `an unknown exercise is created once with the right muscles`() {
        val result = HevyImportPlanner.plan(
            listOf(hevy(at(5, 9), "Sit Up", 0f to 25), hevy(at(8, 9), "Sit Up", 0f to 25)), emptyList(), catalog, 7L
        )
        val created = result.newExercises.single()
        assertEquals("hevy_sit_up", created.id)
        assertEquals(listOf(MuscleGroup.CORE), created.muscleGroups)
        assertEquals(ExerciseCategory.CORE, created.exerciseCategory)
        assertTrue(created.isUserCreated)
    }

    @Test fun `two names for one exercise become one entry with all sets`() {
        val both = hevy(at(5, 17)).copy(exercises = listOf("Bent Over Row (Dumbbell)", "Dumbbell Row").map {
            HevyExerciseData(it, listOf(HevySetData(0, "normal", 60f, 8, null, null, null)))
        })
        val result = plan(both, exercises = listOf(exercise("r", "Heavy DB Row", "Dumbbell")))
        assertEquals(2, result.fresh.single().exercises.single().sets.size)
    }

    @Test fun `timed work across midnight asks instead of doubling`() {
        val result = plan(hevy(at(5, 23), "Bench Press (Barbell)", 0f to 0), saved(at(6, 7), sets = arrayOf(0f to 0)))
        assertEquals(1, result.similar.size)
        assertTrue(result.fresh.isEmpty())
    }

    @Test fun `ids are stable, so saving twice cannot double a workout`() {
        assertEquals(plan(hevy(at(5, 17))).fresh.single().id, plan(hevy(at(5, 17))).fresh.single().id)
        assertTrue(plan(hevy(at(5, 17))).fresh.single().id.startsWith("hevy_w_"))
    }

    @Test fun `a shifted copy claims its closest day, not another day's twin`() {
        val result = HevyImportPlanner.plan(listOf(hevy(at(5, 9)), hevy(at(6, 9))), listOf(saved(at(6, 7))), catalog, 7L)
        assertEquals(1, result.alreadyHere)
        assertEquals(at(5, 9), result.similar.single().incoming.date)
    }

    @Test fun `two identical days shifted by hours are both already here, whatever the stored order`() {
        val stored = listOf(saved(at(6, 7)), saved(at(5, 7)))
        val result = HevyImportPlanner.plan(listOf(hevy(at(5, 10)), hevy(at(6, 10))), stored, catalog, 7L)
        assertEquals(2, result.alreadyHere)
        assertTrue(result.fresh.isEmpty() && result.similar.isEmpty())
    }

    @Test fun `the same sets 25 hours apart are already here and 27 hours apart are new`() {
        assertEquals(1, plan(hevy(at(6, 8)), saved(at(5, 7))).alreadyHere)
        assertEquals(1, plan(hevy(at(6, 10)), saved(at(5, 7))).fresh.size)
    }

    @Test fun `a look-alike listed first cannot take the exact match`() {
        val lookAlike = saved(at(5, 7), sets = arrayOf(50f to 3))
        val exact = saved(at(5, 17))
        val result = plan(hevy(at(5, 17)), lookAlike, exact)
        assertEquals(1, result.alreadyHere)
        assertTrue(result.similar.isEmpty())
    }

    @Test fun `timed work with identical zero sets is not proof, so it asks`() {
        val timed = arrayOf(0f to 0)
        val result = plan(hevy(at(5, 17), "Bench Press (Barbell)", *timed), saved(at(5, 7), sets = timed))
        assertEquals(0, result.alreadyHere)
        assertEquals(1, result.similar.size)
    }

    @Test fun `two workouts starting in the same minute get different stable ids`() {
        val both = listOf(hevy(at(5, 9)), hevy(at(5, 9)))
        val ids = HevyImportPlanner.plan(both, emptyList(), catalog, 7L).fresh.map { it.id }
        assertEquals(2, ids.distinct().size)
        assertTrue(ids.any { it.endsWith("_2") })
        assertEquals(ids, HevyImportPlanner.plan(both, emptyList(), catalog, 7L).fresh.map { it.id })
    }
}
