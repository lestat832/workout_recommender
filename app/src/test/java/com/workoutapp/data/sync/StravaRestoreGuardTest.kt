package com.workoutapp.data.sync

import com.workoutapp.data.sync.StravaRestoreGuard.Action
import org.junit.Assert.assertEquals
import org.junit.Test

class StravaRestoreGuardTest {

    @Test
    fun `flag without marker means the data came from a restore`() {
        assertEquals(Action.CLEAR_STRAVA, StravaRestoreGuard.actionFor(hasFlag = true, hasMarker = false))
    }

    @Test
    fun `neither means a new install or an update and keeps the login`() {
        assertEquals(Action.RECORD_INSTALL, StravaRestoreGuard.actionFor(hasFlag = false, hasMarker = false))
    }

    @Test
    fun `marker without flag only records the install again`() {
        assertEquals(Action.RECORD_INSTALL, StravaRestoreGuard.actionFor(hasFlag = false, hasMarker = true))
    }

    @Test
    fun `both present needs nothing`() {
        assertEquals(Action.NONE, StravaRestoreGuard.actionFor(hasFlag = true, hasMarker = true))
    }
}
