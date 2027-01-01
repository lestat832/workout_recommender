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

    @Test fun `a target reads as words on its own`() {
        assertEquals("10-15 reps", RepPrescriber.inWords("× 10-15"))
        assertEquals("6-8 reps/side", RepPrescriber.inWords("× 6-8/side"))
        assertEquals("40-50 total", RepPrescriber.inWords("× 40-50 total"))
        assertEquals("6-8 combos", RepPrescriber.inWords("× 6-8 combos"))
        assertEquals("30-40 sec", RepPrescriber.inWords("30-40 sec"))
        assertEquals("250m row", RepPrescriber.inWords("250m row"))
    }
}
