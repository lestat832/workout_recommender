package com.workoutapp.domain.usecase

import com.workoutapp.data.utils.HevyExerciseData
import com.workoutapp.data.utils.HevySetData
import com.workoutapp.data.utils.HevyWorkoutData
import com.workoutapp.domain.model.Exercise
import com.workoutapp.domain.model.MuscleGroup
import com.workoutapp.domain.model.Workout
import com.workoutapp.domain.model.WorkoutExercise
import com.workoutapp.domain.model.WorkoutFormat
import com.workoutapp.domain.model.WorkoutStatus
import com.workoutapp.domain.model.WorkoutType
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar
import java.util.Date
import com.workoutapp.domain.model.Set as WorkoutSet

class SplitSquatHistoryTest {
    private fun at(day: Int, hour: Int): Date = Calendar.getInstance().apply { clear(); set(2026, 0, day, hour, 0) }.time
    private fun squat(id: String, equipment: String) =
        Exercise(id, "Bulgarian Split Squat", listOf(MuscleGroup.LEGS), equipment, WorkoutType.PULL)

    private val bodyweight = squat("36", "Bodyweight")
    private val plyoBox = squat("custom_bulgarian_split_squat", "Plyo Box")
    private val dumbbell = squat(SplitSquatHistory.DUMBBELL_ID, "Dumbbell")

    private fun hevy(start: Date, name: String = "Bulgarian Split Squat", vararg sets: Pair<Float, Int> = arrayOf(40f to 8, 40f to 8)) =
        HevyWorkoutData("Test", start, start, 25, listOf(
            HevyExerciseData(name, sets.mapIndexed { i, (w, r) -> HevySetData(i, "normal", w, r, null, null, null) })
        ))

    private fun saved(
        row: String, start: Date, exercise: Exercise = bodyweight, format: WorkoutFormat = WorkoutFormat.STRENGTH,
        vararg sets: Pair<Float, Int> = arrayOf(40f to 8, 40f to 8)
    ) = Workout(
        "w-$row", start, WorkoutType.PULL, WorkoutStatus.COMPLETED, 1L, format,
        exercises = listOf(WorkoutExercise(row, "w-$row", exercise, sets.map { (w, r) -> WorkoutSet(r, w, true) }))
    )

    @Test fun `a Hevy session moves, whichever version it was stored under`() {
        assertEquals(listOf("a"), SplitSquatHistory.rowsToMove(listOf(hevy(at(5, 9))), listOf(saved("a", at(5, 9)))))
        assertEquals(listOf("a"), SplitSquatHistory.rowsToMove(listOf(hevy(at(5, 9))), listOf(saved("a", at(5, 9), plyoBox))))
    }

    @Test fun `the name matches however it was written`() =
        assertEquals(listOf("a"), SplitSquatHistory.rowsToMove(
            listOf(hevy(at(5, 9))), listOf(saved("a", at(5, 9), bodyweight.copy(name = "bulgarian split squat ")))
        ))

    @Test fun `a session stored in another time zone still moves`() =
        assertEquals(listOf("a"), SplitSquatHistory.rowsToMove(listOf(hevy(at(5, 9))), listOf(saved("a", at(6, 1)))))

    @Test fun `sessions logged in the app stay`() {
        val stored = listOf(
            saved("other day", at(12, 9)),
            saved("other sets", at(5, 9), sets = arrayOf(0f to 12)),
            saved("conditioning", at(5, 9), format = WorkoutFormat.EMOM)
        )
        assertEquals(emptyList<String>(), SplitSquatHistory.rowsToMove(listOf(hevy(at(5, 9))), stored))
    }

    @Test fun `each Hevy session moves only its closest match`() =
        assertEquals(listOf("near"), SplitSquatHistory.rowsToMove(listOf(hevy(at(5, 9))), listOf(saved("far", at(6, 9)), saved("near", at(5, 9)))))

    @Test fun `nothing moves twice, and other lifts are ignored`() {
        assertEquals(emptyList<String>(), SplitSquatHistory.rowsToMove(listOf(hevy(at(5, 9))), listOf(saved("a", at(5, 9), dumbbell))))
        assertEquals(emptyList<String>(), SplitSquatHistory.rowsToMove(listOf(hevy(at(5, 9), "Walking Lunge")), listOf(saved("a", at(5, 9)))))
    }

    // The rows move first and the step is marked as done after, so it can run again on rows that already moved.
    @Test fun `running again leaves an identical session of the next day alone`() {
        val bundled = listOf(hevy(at(5, 9)))
        val stored = listOf(saved("hevy", at(5, 9)), saved("next day", at(6, 9)))
        assertEquals(listOf("hevy"), SplitSquatHistory.rowsToMove(bundled, stored))
        val moved = listOf(saved("hevy", at(5, 9), dumbbell), saved("next day", at(6, 9)))
        assertEquals(emptyList<String>(), SplitSquatHistory.rowsToMove(bundled, moved))
    }

    @Test fun `running again moves what the first run left behind`() {
        val bundled = listOf(hevy(at(5, 9)), hevy(at(20, 9)))
        val stored = listOf(saved("moved", at(5, 9), dumbbell), saved("left", at(20, 9)))
        assertEquals(listOf("left"), SplitSquatHistory.rowsToMove(bundled, stored))
    }

    @Test fun `the whole workout decides between two equal squat sessions`() {
        val row = HevyExerciseData("Bench Press", listOf(HevySetData(0, "normal", 135f, 5, null, null, null)))
        val bundled = hevy(at(5, 9)).let { it.copy(exercises = it.exercises + row) }
        val bench = WorkoutExercise("b", "w", Exercise("b", "Bench", listOf(MuscleGroup.CHEST), "Barbell", WorkoutType.PUSH), listOf(WorkoutSet(5, 135f, true)))
        // Stored in another time zone, so the workout logged in the app is closer in time.
        val hevyCopy = saved("hevy", at(6, 1)).let { it.copy(exercises = listOf(bench) + it.exercises) }
        val logged = saved("logged", at(5, 10))
        assertEquals(listOf("hevy"), SplitSquatHistory.rowsToMove(listOf(bundled), listOf(logged, hevyCopy)))
        // The Hevy copy may have been deleted. Equal squats alone don't make a logged workout that copy.
        assertEquals(emptyList<String>(), SplitSquatHistory.rowsToMove(listOf(bundled), listOf(logged)))
    }
}
