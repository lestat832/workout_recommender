package com.workoutapp.data.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File

class HevyCsvParserTest {
    private val header = "\"title\",\"start_time\",\"end_time\",\"description\",\"exercise_title\",\"superset_id\"," +
        "\"exercise_notes\",\"set_index\",\"set_type\",\"weight_lbs\",\"reps\",\"distance_miles\",\"duration_seconds\",\"rpe\""

    private fun row(name: String, index: Int, weight: String, reps: String, notes: String = "", description: String = "") =
        "\"Test\",\"2 Jan 2026, 09:00\",\"2 Jan 2026, 09:30\",\"$description\",\"$name\",,\"$notes\",$index,\"normal\",$weight,$reps,,,"

    @Test fun `notes with commas, quotes and line breaks keep every set`() {
        val csv = listOf(
            header,
            row("Test Press", 0, "100", "8", notes = "wide, slow", description = "line one\nline two"),
            row("Test Press", 1, "102.5", "6", notes = "said \"\"easy\"\"")
        ).joinToString("\n")
        val sets = HevyCsvParser.parseCsvContent(csv).single().exercises.single().sets
        assertEquals(listOf(100f to 8, 102.5f to 6), sets.map { it.weightLbs to it.reps })
    }

    @Test fun `trailing spaces in a name are dropped`() {
        val csv = "$header\n${row("Test Thigh ", 0, "70", "24")}"
        assertEquals("Test Thigh", HevyCsvParser.parseCsvContent(csv).single().exercises.single().name)
    }

    @Test fun `kilograms become pounds`() {
        val csv = "${header.replace("weight_lbs", "weight_kg")}\n${row("Test Press", 0, "61.235042773811365", "8")}"
        assertEquals(135f, HevyCsvParser.parseCsvContent(csv).single().exercises.single().sets.single().weightLbs, 0.01f)
    }

    @Test fun `windows line endings and a byte order mark are accepted`() {
        val csv = "\uFEFF$header\r\n${row("Test Press", 0, "100", "8")}\r\n"
        assertEquals(1, HevyCsvParser.parseCsvContent(csv).size)
    }

    @Test fun `a file that is not a Hevy export is refused`() {
        listOf("", "hello", "Workout #;Date;Exercise Name\n1;2026-01-02;Bench").forEach {
            assertThrows(HevyFormatException::class.java) { HevyCsvParser.parseCsvContent(it) }
        }
    }

    @Test fun `a broken row or date refuses the whole file`() {
        val good = row("Test Press", 0, "100", "8")
        assertThrows(HevyFormatException::class.java) { HevyCsvParser.parseCsvContent("$header\n$good\n\"Test\",\"2 Jan") }
        assertThrows(HevyFormatException::class.java) {
            HevyCsvParser.parseCsvContent("$header\n${good.replace("2 Jan 2026, 09:00", "someday")}")
        }
        assertThrows(HevyFormatException::class.java) { HevyCsvParser.parseCsvContent("$header\n${row("Test Press", 0, "heavy", "8")}") }
    }

    @Test fun `a date that does not exist or has trailing text is refused`() {
        listOf("32 Jan 2026, 09:00", "30 Feb 2026, 09:00", "2 Jan 2026, 09:00 PM", "2 Jan 2026, 25:00").forEach { bad ->
            val csv = "$header\n${row("Test Press", 0, "100", "8").replace("2 Jan 2026, 09:00", bad)}"
            assertThrows(bad, HevyFormatException::class.java) { HevyCsvParser.parseCsvContent(csv) }
        }
    }

    @Test fun `a time inside a clock change gap is still accepted`() {
        val saved = java.util.TimeZone.getDefault()
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("America/New_York"))
            val csv = "$header\n${row("Test Press", 0, "100", "8").replace("2 Jan 2026, 09:00", "8 Mar 2026, 02:30")}"
            assertEquals(1, HevyCsvParser.parseCsvContent(csv).size)
        } finally {
            java.util.TimeZone.setDefault(saved)
        }
    }

    @Test fun `the export bundled with the app still parses in full`() {
        val workouts = HevyCsvParser.parseCsvContent(File("src/main/res/raw/hevy_export.csv").readText())
        assertEquals(201, workouts.size)
        assertEquals(2573, workouts.sumOf { w -> w.exercises.sumOf { it.sets.size } })
    }
}
