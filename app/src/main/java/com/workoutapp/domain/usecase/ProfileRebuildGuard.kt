package com.workoutapp.domain.usecase

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * One lock around "set the rebuild flag, change history, rebuild, clear the flag", so the startup
 * rebuild can't clear a flag the Hevy import just set or overwrite its newer results.
 */
@Singleton
class ProfileRebuildGuard @Inject constructor() {
    private val mutex = Mutex()
    suspend fun <T> withLock(block: suspend () -> T): T = mutex.withLock { block() }
}
