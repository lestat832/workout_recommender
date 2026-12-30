package com.workoutapp.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar
import java.util.Date
import java.util.TimeZone

class WeekStripTest {
    private fun at(y: Int, m: Int, d: Int, h: Int = 12): Date =
        Calendar.getInstance().apply { clear(); set(y, m - 1, d, h, 0) }.time

    @Test fun `week runs Monday to Sunday across a year end`() {
        val days = WeekStrip.build(at(2026, 12, 29), emptyList())
        assertEquals(listOf(28, 29, 30, 31, 1, 2, 3), days.map { it.dayOfMonth })
        assertEquals("MTWTFSS", days.joinToString("") { it.letter })
        assertEquals(1, days.indexOfFirst { it.isToday })
    }

    @Test fun `Sunday belongs to the week that started Monday`() {
        val days = WeekStrip.build(at(2027, 1, 3, 23), emptyList())
        assertEquals(28, days.first().dayOfMonth)
        assertEquals(6, days.indexOfFirst { it.isToday })
    }

    @Test fun `only days with a workout this week are marked`() {
        val days = WeekStrip.build(at(2026, 12, 29), listOf(at(2026, 12, 28, 6), at(2026, 12, 28, 18), at(2026, 12, 21)))
        assertEquals(listOf(0), days.indices.filter { days[it].trained })
    }

    @Test fun `week starts at Monday midnight when Sunday has no midnight`() {
        val original = TimeZone.getDefault()
        try {
            // Clocks in Santiago skip from 00:00 to 01:00 on Sunday 2026-09-06.
            TimeZone.setDefault(TimeZone.getTimeZone("America/Santiago"))
            assertEquals(at(2026, 8, 31, 0), WeekStrip.monday(at(2026, 9, 6)))
        } finally {
            TimeZone.setDefault(original)
        }
    }
}
