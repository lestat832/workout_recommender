package com.workoutapp.data.sync

import android.content.Context
import android.util.Log
import com.workoutapp.data.database.dao.StravaAuthDao
import com.workoutapp.data.database.dao.StravaSyncDao
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.IOException
import javax.inject.Inject

private const val TAG = "StravaRestoreGuard"

/**
 * Drops the Strava login and unsent uploads when the app's data came from a
 * backup, so a restored install can't post to Strava until it is connected
 * again.
 *
 * The flag is a shared preference, which is backed up. The marker is a file in
 * noBackupFilesDir, which is not. A flag without a marker means a restore.
 */
class StravaRestoreGuard @Inject constructor(
    @ApplicationContext private val context: Context,
    private val stravaAuthDao: StravaAuthDao,
    private val stravaSyncDao: StravaSyncDao
) {
    enum class Action { NONE, RECORD_INSTALL, CLEAR_STRAVA }

    // Its own file, because InitializeExercisesUseCase clears workout_app_prefs.
    private val prefs by lazy { context.getSharedPreferences("restore_guard_prefs", Context.MODE_PRIVATE) }
    private val marker by lazy { File(context.noBackupFilesDir, "restore_guard_marker") }

    /**
     * Blocks until done, and has to return before any Strava sync can start.
     * A failed clear is thrown on purpose: carrying on would leave the restored
     * login usable. The marker is still missing then, so the next launch retries.
     */
    fun run() {
        when (actionFor(hasFlag = prefs.getBoolean(KEY_INSTALLED, false), hasMarker = marker.exists())) {
            Action.NONE -> Unit
            Action.RECORD_INSTALL -> recordInstall()
            Action.CLEAR_STRAVA -> {
                Log.w(TAG, "Data was restored from a backup, clearing the Strava login and unsent uploads")
                runBlocking {
                    stravaSyncDao.deleteUnfinished()
                    stravaAuthDao.deleteAuth()
                }
                recordInstall()
            }
        }
    }

    // The marker goes first. A flag on its own would look like a restore on the next launch.
    private fun recordInstall() {
        try {
            marker.createNewFile()
            prefs.edit().putBoolean(KEY_INSTALLED, true).commit()
        } catch (e: IOException) {
            Log.e(TAG, "Could not record this install, will retry next launch", e)
        }
    }

    companion object {
        private const val KEY_INSTALLED = "installed"

        /** An install that updates to this version has neither, so it keeps its login. */
        internal fun actionFor(hasFlag: Boolean, hasMarker: Boolean): Action = when {
            hasFlag && hasMarker -> Action.NONE
            hasFlag -> Action.CLEAR_STRAVA
            else -> Action.RECORD_INSTALL
        }
    }
}
