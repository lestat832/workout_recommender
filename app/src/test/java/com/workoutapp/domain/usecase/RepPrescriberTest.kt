package com.workoutapp.domain.usecase

import com.workoutapp.data.database.HomeGymMovementCatalog
import com.workoutapp.domain.model.WorkoutFormat
import org.junit.Assert.assertEquals
import org.junit.Test

class RepPrescriberTest {
    @Test
    fun `every home gym movement has a target in both formats`() {
        val ids = HomeGymMovementCatalog.byBucket().values.flatten().map { it.id }
        val missing = ids.filter { id ->
            listOf(WorkoutFormat.EMOM, WorkoutFormat.AMRAP).any { RepPrescriber.prescribe(id, it, listOf(id)) == "—" }
        }
        assertEquals(emptyList<String>(), missing)
    }
}
