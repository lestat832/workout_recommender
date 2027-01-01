package com.workoutapp.domain.usecase

import com.workoutapp.domain.model.CompletedWorkoutSummary
import com.workoutapp.domain.model.MuscleGroup
import com.workoutapp.domain.model.WorkoutFormat
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Date
import java.util.concurrent.TimeUnit

class FatigueAwarenessTest {
    private fun warningAfter(minutes: Long): String? {
        val now = Date(1_000_000_000_000)
        val trained = Date(now.time - TimeUnit.MINUTES.toMillis(minutes))
        val chest = setOf(MuscleGroup.CHEST)
        return FatigueAwareness.checkMuscleOverlap(
            chest, listOf(CompletedWorkoutSummary("w", trained, WorkoutFormat.STRENGTH, 45, chest)), now
        )
    }

    @Test fun `a workout from the last hour is not zero hours ago`() {
        assertEquals("Chest trained less than an hour ago — recovery may be incomplete", warningAfter(20))
        assertEquals("Chest trained 1h ago — recovery may be incomplete", warningAfter(60))
        assertEquals("Chest trained 26h ago — recovery may be incomplete", warningAfter(26 * 60))
    }
}
