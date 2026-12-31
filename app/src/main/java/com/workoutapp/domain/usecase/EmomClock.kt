package com.workoutapp.domain.usecase

data class EmomPosition(val station: Int, val round: Int, val totalRounds: Int, val secondsLeft: Int)

fun emomPosition(elapsedSeconds: Int, durationMinutes: Int, stations: Int): EmomPosition {
    if (stations <= 0) return EmomPosition(0, 1, 1, 0)
    val total = durationMinutes * 60
    val minute = elapsedSeconds.coerceIn(0, (total - 1).coerceAtLeast(0)) / 60
    return EmomPosition(
        station = minute % stations,
        round = minute / stations + 1,
        totalRounds = (durationMinutes / stations).coerceAtLeast(1),
        secondsLeft = if (elapsedSeconds >= total) 0 else 60 - elapsedSeconds % 60
    )
}

fun clockText(seconds: Int): String = "%02d:%02d".format(seconds / 60, seconds % 60)

/** The other stations in the order they come up, without any that would start after the last minute. */
fun stationsAfter(elapsedSeconds: Int, durationMinutes: Int, stations: Int): List<Int> {
    val minute = elapsedSeconds / 60
    return (minute + 1 until minOf(minute + stations, durationMinutes)).map { it % stations }
}
