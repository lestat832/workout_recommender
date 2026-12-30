package com.workoutapp.domain.usecase

import java.util.Calendar
import java.util.Date

data class WeekDay(val letter: String, val dayOfMonth: Int, val trained: Boolean, val isToday: Boolean)

/** The current Monday-to-Sunday week, for the home screen's moon strip. */
object WeekStrip {
    private val LETTERS = listOf("M", "T", "W", "T", "F", "S", "S")

    fun monday(now: Date): Date = Calendar.getInstance().apply {
        time = now
        // Day first, clock second: midnight may not exist today (daylight saving) but does on Monday.
        add(Calendar.DAY_OF_YEAR, -((get(Calendar.DAY_OF_WEEK) + 5) % 7))
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.time

    fun build(now: Date, workoutDates: List<Date>): List<WeekDay> {
        val trained = workoutDates.map(::dayKey).toSet()
        val today = dayKey(now)
        val day = Calendar.getInstance().apply { time = monday(now) }
        return LETTERS.map { letter ->
            val key = dayKey(day.time)
            WeekDay(letter, day.get(Calendar.DAY_OF_MONTH), key in trained, key == today)
                .also { day.add(Calendar.DAY_OF_YEAR, 1) }
        }
    }

    private fun dayKey(date: Date): Int = Calendar.getInstance().run {
        time = date
        get(Calendar.YEAR) * 1000 + get(Calendar.DAY_OF_YEAR)
    }
}
