package com.workoutapp.domain.usecase

import com.workoutapp.data.database.HomeGymMovementCatalog
import com.workoutapp.domain.model.WorkoutFormat
import org.junit.Assert.assertEquals
import org.junit.Test

class StationSwapTest {

    private fun movement(id: String) = requireNotNull(HomeGymMovementCatalog.byId(id)) { "No movement $id" }

    private val row = movement("custom_row_200_400m")
    private val gobletSquat = movement("custom_heavy_db_goblet_squat")
    private val stepUp = movement("custom_step_up")
    private val trxSquat = movement("custom_trx_squat")
    private val pullUp = movement("custom_pull_up")
    private val heavyRow = movement("custom_heavy_db_row")
    private val trxRow = movement("custom_trx_row")
    private val pushUp = movement("custom_pushup")
    private val trxChestPress = movement("custom_trx_chest_press")
    private val plank = movement("custom_plank")
    private val hollowHold = movement("custom_hollow_hold")
    private val trxPike = movement("custom_trx_pike")

    @Test
    fun `rejects TRX when the next station is TRX`() {
        val result = StationSwap.candidates(
            stations = listOf(stepUp, pullUp, trxChestPress, plank),
            index = 1,
            pool = listOf(trxRow, heavyRow),
            format = WorkoutFormat.EMOM
        )
        assertEquals(listOf(heavyRow), result)
    }

    @Test
    fun `rejects TRX when the previous station is TRX`() {
        val result = StationSwap.candidates(
            stations = listOf(trxSquat, pullUp, pushUp, plank),
            index = 1,
            pool = listOf(trxRow, heavyRow),
            format = WorkoutFormat.EMOM
        )
        assertEquals(listOf(heavyRow), result)
    }

    @Test
    fun `rejects TRX at the last station when the first is TRX`() {
        val result = StationSwap.candidates(
            stations = listOf(trxSquat, pullUp, pushUp, plank),
            index = 3,
            pool = listOf(trxPike, hollowHold),
            format = WorkoutFormat.EMOM
        )
        assertEquals(listOf(hollowHold), result)
    }

    @Test
    fun `rejects TRX at the first station when the last is TRX`() {
        val result = StationSwap.candidates(
            stations = listOf(stepUp, pullUp, pushUp, trxPike),
            index = 0,
            pool = listOf(trxSquat, gobletSquat),
            format = WorkoutFormat.EMOM
        )
        assertEquals(listOf(gobletSquat), result)
    }

    @Test
    fun `allows a second TRX that is not adjacent`() {
        val result = StationSwap.candidates(
            stations = listOf(trxSquat, pullUp, pushUp, plank),
            index = 2,
            pool = listOf(trxChestPress),
            format = WorkoutFormat.EMOM
        )
        assertEquals(listOf(trxChestPress), result)
    }

    @Test
    fun `allows TRX to replace TRX when it is one of two`() {
        val result = StationSwap.candidates(
            stations = listOf(trxSquat, pullUp, trxChestPress, plank),
            index = 2,
            pool = listOf(movement("custom_trx_t_pushup")),
            format = WorkoutFormat.EMOM
        )
        assertEquals(listOf(movement("custom_trx_t_pushup")), result)
    }

    @Test
    fun `rejects a third TRX even without TRX neighbours`() {
        // Six stations, because with four a third TRX is always adjacent.
        val result = StationSwap.candidates(
            stations = listOf(trxSquat, row, trxChestPress, plank, pushUp, stepUp),
            index = 4,
            pool = listOf(trxRow, pullUp),
            format = WorkoutFormat.AMRAP
        )
        assertEquals(listOf(pullUp), result)
    }

    @Test
    fun `rejects a second heavy lift in EMOM`() {
        val result = StationSwap.candidates(
            stations = listOf(gobletSquat, pullUp, pushUp, plank),
            index = 1,
            pool = listOf(heavyRow, trxRow),
            format = WorkoutFormat.EMOM
        )
        assertEquals(listOf(trxRow), result)
    }

    @Test
    fun `allows a second heavy lift in AMRAP`() {
        val result = StationSwap.candidates(
            stations = listOf(row, gobletSquat, pullUp, plank),
            index = 2,
            pool = listOf(heavyRow),
            format = WorkoutFormat.AMRAP
        )
        assertEquals(listOf(heavyRow), result)
    }

    @Test
    fun `allows heavy to replace the only heavy in EMOM`() {
        val lunge = movement("custom_heavy_db_lunge")
        val result = StationSwap.candidates(
            stations = listOf(gobletSquat, pullUp, pushUp, plank),
            index = 0,
            pool = listOf(lunge),
            format = WorkoutFormat.EMOM
        )
        assertEquals(listOf(lunge), result)
    }

    @Test
    fun `rejects every current station including the one being swapped`() {
        val result = StationSwap.candidates(
            stations = listOf(stepUp, pullUp, pushUp, plank),
            index = 3,
            pool = listOf(plank, pushUp, hollowHold),
            format = WorkoutFormat.EMOM
        )
        assertEquals(listOf(hollowHold), result)
    }

    @Test
    fun `returns nothing when no movement qualifies`() {
        val result = StationSwap.candidates(
            stations = listOf(trxSquat, pullUp, pushUp, plank),
            index = 1,
            pool = listOf(trxRow, pullUp),
            format = WorkoutFormat.EMOM
        )
        assertEquals(emptyList<HomeGymMovementCatalog.Movement>(), result)
    }

    @Test
    fun `keeps cardio in EMOM to rowing and jump rope`() {
        val result = StationSwap.candidates(
            stations = listOf(row, stepUp, pullUp, plank),
            index = 0,
            pool = HomeGymMovementCatalog.byBucket().getValue(HomeGymMovementCatalog.Bucket.CARDIO),
            format = WorkoutFormat.EMOM
        )
        assertEquals(listOf(movement("custom_jump_rope_40_60s")), result)
    }

    @Test
    fun `allows any cardio in AMRAP`() {
        val cardio = HomeGymMovementCatalog.byBucket().getValue(HomeGymMovementCatalog.Bucket.CARDIO)
        val result = StationSwap.candidates(
            stations = listOf(row, stepUp, pullUp, plank),
            index = 0,
            pool = cardio,
            format = WorkoutFormat.AMRAP
        )
        assertEquals(cardio - row, result)
    }
}
