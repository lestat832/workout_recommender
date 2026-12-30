package com.workoutapp.domain.usecase

import com.workoutapp.domain.model.Exercise
import com.workoutapp.domain.model.Workout
import com.workoutapp.domain.model.WorkoutType
import com.workoutapp.domain.repository.WorkoutRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import java.util.Date

class AmrapSeedTest {

    private val stored = mutableListOf<Workout>()
    private val available = mutableSetOf("a", "b")
    private var rebuilds = 0
    private var rebuildFails = false

    // Only the two calls the seed makes are supported.
    private val repository = Proxy.newProxyInstance(
        javaClass.classLoader, arrayOf(WorkoutRepository::class.java)
    ) { _, method, args ->
        when (method.name) {
            "hasConditioningWorkoutOn" -> stored.isNotEmpty()
            "createWorkoutWithExercises" -> {
                stored += args[0] as Workout
                Unit
            }
            else -> error("Unexpected call ${method.name}")
        }
    } as WorkoutRepository

    private val seed = AmrapSeed("seed", Date(0), rounds = 5, stations = listOf("a" to "× 10", "b" to "× 5"))

    /** One app launch. True when the seed would be marked as done. */
    private fun launch(): Boolean = runBlocking {
        runCatching {
            seedAmrap(
                seed = seed,
                gymId = 1,
                workoutRepository = repository,
                findExercise = { id ->
                    if (id in available) Exercise(id, id, emptyList(), "Bodyweight", WorkoutType.PULL) else null
                },
                rebuildProfile = {
                    if (rebuildFails) error("rebuild failed")
                    rebuilds++
                }
            )
        }.isSuccess
    }

    @Test
    fun `inserts the workout with its prescriptions`() {
        assertTrue(launch())
        assertEquals(listOf("a" to "× 10", "b" to "× 5"), stored.single().exercises.map { it.exercise.id to it.prescription })
        assertEquals(1, rebuilds)
    }

    @Test
    fun `a missing exercise leaves the seed to be retried`() {
        available -= "b"
        assertEquals(false, launch())
        assertEquals(0, stored.size)

        available += "b"
        assertEquals(true, launch())
        assertEquals(1, stored.size)
    }

    @Test
    fun `a failed profile rebuild is retried without a second insert`() {
        rebuildFails = true
        assertEquals(false, launch())
        assertEquals(1, stored.size)

        rebuildFails = false
        assertEquals(true, launch())
        assertEquals(1, stored.size)
        assertEquals(1, rebuilds)
    }
}
