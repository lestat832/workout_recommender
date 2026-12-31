package com.workoutapp.domain.usecase

/**
 * How long a workout has been running, without its pauses. Times come from
 * SystemClock.elapsedRealtime(), so it stays right while the app is away or a tick comes late.
 */
data class WorkoutClock(private val before: Long = 0, private val runningSince: Long? = null) {
    private fun elapsedMs(now: Long): Long = before + (runningSince?.let { now - it } ?: 0)

    fun seconds(now: Long): Int = (elapsedMs(now) / 1000).toInt()

    fun msToNextSecond(now: Long): Long = 1000 - elapsedMs(now) % 1000

    fun pause(now: Long) = WorkoutClock(elapsedMs(now))

    fun resume(now: Long) = if (runningSince != null) this else copy(runningSince = now)
}
