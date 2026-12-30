package com.workoutapp.data.utils

import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class HevyWorkoutData(
    val title: String,
    val startTime: Date,
    val endTime: Date,
    val durationMinutes: Int,
    val exercises: List<HevyExerciseData>
)

data class HevyExerciseData(
    val name: String,
    val sets: List<HevySetData>
)

data class HevySetData(
    val setIndex: Int,
    val setType: String,
    val weightLbs: Float,
    val reps: Int,
    val distanceMiles: Float?,
    val durationSeconds: Int?,
    val rpe: Float?
)

/** The file is not a Hevy export, or part of it cannot be read. The message is shown to the user. */
class HevyFormatException(message: String) : Exception(message)

object HevyCsvParser {
    private const val LB_PER_KG = 2.2046226f
    private val REQUIRED = listOf("title", "start_time", "end_time", "exercise_title", "set_index", "reps")

    /** Refuses the whole file rather than dropping a row, so no set goes missing unnoticed. */
    fun parseCsvContent(csvContent: String): List<HevyWorkoutData> {
        val records = splitRecords(csvContent.removePrefix("\uFEFF"))
        val columns = records.firstOrNull().orEmpty().mapIndexed { index, name -> name.trim() to index }.toMap()
        val weightColumn = columns["weight_lbs"] ?: columns["weight_kg"]
        if (weightColumn == null || REQUIRED.any { it !in columns }) {
            throw HevyFormatException("This doesn't look like a Hevy export.")
        }
        val toPounds = if ("weight_lbs" in columns) 1f else LB_PER_KG
        val rows = records.drop(1).mapIndexed { index, fields ->
            if (fields.size != records.first().size) unreadable(index)
            Row(index, fields, columns)
        }
        // SimpleDateFormat is not thread safe, so each call gets its own. It stays lenient because a
        // workout abroad can carry a time that the clock change skips in this phone's zone.
        val dates = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.US)
        return rows.groupBy { it.text("start_time") }
            .map { (_, session) -> parseSession(session, dates, weightColumn, toPounds) }
            .sortedByDescending { it.startTime }
    }

    private class Row(val index: Int, val fields: List<String>, val columns: Map<String, Int>) {
        fun text(column: String) = columns[column]?.let { fields[it].trim() }.orEmpty()
        fun <T> number(value: String, parse: (String) -> T?): T? =
            if (value.isEmpty()) null else parse(value) ?: unreadable(index)
    }

    private fun parseSession(rows: List<Row>, dates: SimpleDateFormat, weightColumn: Int, toPounds: Float): HevyWorkoutData {
        fun date(row: Row, column: String): Date {
            val text = row.text(column)
            // The strict check runs in UTC, which has no clock changes, so it only judges the text itself.
            val strict = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.US).apply {
                isLenient = false
                timeZone = TimeZone.getTimeZone("UTC")
            }
            val position = ParsePosition(0)
            if (strict.parse(text, position) == null || position.index != text.length) unreadable(row.index)
            return runCatching { dates.parse(text) }.getOrNull() ?: unreadable(row.index)
        }

        val start = date(rows.first(), "start_time")
        val end = date(rows.first(), "end_time")
        val exercises = linkedMapOf<String, MutableList<HevySetData>>()
        for (row in rows) {
            val name = row.text("exercise_title").ifEmpty { unreadable(row.index) }
            exercises.getOrPut(name) { mutableListOf() } += HevySetData(
                setIndex = row.number(row.text("set_index"), String::toIntOrNull) ?: 0,
                setType = row.text("set_type"),
                weightLbs = (row.number(row.fields[weightColumn].trim(), { it.toFiniteFloat() }) ?: 0f) * toPounds,
                reps = row.number(row.text("reps"), String::toIntOrNull) ?: 0,
                distanceMiles = row.text("distance_miles").toFloatOrNull(),
                durationSeconds = row.text("duration_seconds").toIntOrNull(),
                rpe = row.text("rpe").toFloatOrNull()
            )
        }
        return HevyWorkoutData(
            title = rows.first().text("title"),
            startTime = start,
            endTime = end,
            // Capped at 5 hours: a session left running overnight is not a 14 hour workout.
            durationMinutes = ((end.time - start.time) / 60000).toInt().coerceIn(0, 300),
            exercises = exercises.map { (name, sets) -> HevyExerciseData(name, sets.sortedBy { it.setIndex }) }
        )
    }

    private fun String.toFiniteFloat() = toFloatOrNull()?.takeIf { it.isFinite() && it >= 0f }

    /** Splits on commas and line breaks outside quotes; a doubled quote is a literal one. */
    private fun splitRecords(csv: String): List<List<String>> {
        val records = mutableListOf<List<String>>()
        var fields = mutableListOf<String>()
        val field = StringBuilder()
        var quoted = false
        var i = 0
        fun endRecord() {
            fields += field.toString()
            field.clear()
            if (fields.any { it.isNotBlank() }) records += fields
            fields = mutableListOf()
        }
        while (i < csv.length) {
            val c = csv[i]
            when {
                c == '"' && quoted && csv.getOrNull(i + 1) == '"' -> { field.append('"'); i++ }
                c == '"' -> quoted = !quoted
                quoted -> field.append(c)
                c == ',' -> { fields += field.toString(); field.clear() }
                c == '\n' -> endRecord()
                c != '\r' -> field.append(c)
            }
            i++
        }
        if (quoted) throw HevyFormatException("The file is cut off. Export it from Hevy again.")
        endRecord()
        return records
    }

    private fun unreadable(index: Int): Nothing =
        throw HevyFormatException("Row ${index + 2} of the file can't be read, so nothing was added.")
}
