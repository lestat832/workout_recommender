package com.workoutapp.domain.formatter

import com.workoutapp.domain.model.*
import com.workoutapp.domain.model.Set as WorkoutSet
import com.workoutapp.domain.repository.WorkoutRepository
import com.workoutapp.domain.usecase.ExportWorkoutsUseCase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import java.util.Date

/** The CSV file and the Strava text show a weight as it was logged. */
class ExactWeightTest {
    private fun workout(vararg weights: Float) = Workout(
        "w", Date(0), WorkoutType.PUSH, WorkoutStatus.COMPLETED,
        exercises = listOf(
            WorkoutExercise(
                "e", "w", Exercise("bench", "Bench Press", listOf(MuscleGroup.CHEST), "Barbell", WorkoutType.PUSH),
                weights.map { WorkoutSet(8, it, true) }
            )
        )
    )

    private fun csv(workout: Workout): String {
        val repository = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(WorkoutRepository::class.java)) { _, method, _ ->
            check(method.name == "getAllCompletedWorkoutsWithExercises") { method.name }
            listOf(workout)
        } as WorkoutRepository
        return runBlocking { ExportWorkoutsUseCase(repository)() }
    }

    private fun assertHas(part: String, text: String) = assertTrue("no '$part' in:\n$text", part in text)

    @Test fun `the export keeps half pounds and writes whole ones plainly`() {
        val text = csv(workout(52.5f, 135f))
        assertHas("Bench Press,1,8,52.5,STRENGTH", text)
        assertHas("Bench Press,2,8,135,STRENGTH", text)
    }

    @Test fun `Strava gets half pounds, for equal and for different sets`() {
        assertHas("2×8 @ 52.5 lbs", StravaDescriptionFormatter.format(workout(52.5f, 52.5f)))
        assertHas("8 @ 52.5 lbs, 8 @ 135 lbs", StravaDescriptionFormatter.format(workout(52.5f, 135f)))
    }
}
