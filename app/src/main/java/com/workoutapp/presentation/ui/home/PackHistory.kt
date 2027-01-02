package com.workoutapp.presentation.ui.home

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.workoutapp.domain.model.Workout
import com.workoutapp.domain.model.WorkoutFormat
import com.workoutapp.domain.usecase.FullBody
import com.workoutapp.domain.usecase.formatLoad
import com.workoutapp.presentation.ui.components.Rule
import com.workoutapp.presentation.ui.theme.TextMuted
import com.workoutapp.presentation.ui.theme.display
import java.text.SimpleDateFormat
import java.util.Locale

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HistoryRow(workout: Workout, totalWeight: Float, onDelete: () -> Unit) {
    var expanded by rememberSaveable(workout.id) { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete workout?") },
            text = { Text("This can't be undone.") },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; onDelete() }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Keep") } }
        )
    }
    val conditioning = workout.format != WorkoutFormat.STRENGTH
    val rounds = workout.completedRounds
    Column(
        Modifier.fillMaxWidth()
            .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }
            .combinedClickable(
                onClickLabel = if (expanded) "Hide details" else "Show details",
                onClick = { expanded = !expanded },
                onLongClickLabel = "Delete workout",
                onLongClick = { confirmDelete = true }
            )
            .animateContentSize()
    ) {
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(workoutTitle(workout), style = MaterialTheme.typography.titleMedium)
                Text(
                    SimpleDateFormat("EEE, MMM d, yyyy", Locale.getDefault()).format(workout.date),
                    style = MaterialTheme.typography.bodySmall, color = TextMuted
                )
            }
            val (value, unit) = when {
                conditioning && rounds != null -> "$rounds" to if (rounds == 1) "round" else "rounds"
                totalWeight > 0f -> String.format(Locale.getDefault(), "%,.0f", totalWeight) to "lb"
                else -> "" to ""
            }
            Text(value, style = display(28.sp))
            Text(unit, Modifier.padding(start = 5.dp), style = MaterialTheme.typography.bodySmall, color = TextMuted)
        }
        if (expanded) Column(Modifier.padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (conditioning) {
                val stations = workout.exercises.size
                val summary = listOfNotNull(
                    (if (stations == 1) "1 station" else "$stations stations").takeIf { workout.format == WorkoutFormat.EMOM },
                    String.format(Locale.getDefault(), "%,.0f lb total", totalWeight).takeIf { totalWeight > 0f }
                ).joinToString(", ")
                if (summary.isNotEmpty()) Text(summary, style = MaterialTheme.typography.bodySmall, color = TextMuted)
            }
            (if (conditioning) workout.exercises else FullBody.doneRows(workout)).forEach { ExerciseDetailRow(it) }
        }
        Rule()
    }
}

@Composable
fun ExerciseDetailRow(workoutExercise: com.workoutapp.domain.model.WorkoutExercise) {
    val exerciseTotal = workoutExercise.sets
        .filter { it.completed }
        .sumOf { (it.weight * it.reps).toDouble() }
        .toFloat()

    Column(
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = workoutExercise.exercise.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            if (workoutExercise.prescription != null) {
                // Conditioning branch — unchanged. RIR is never captured here.
                Text(
                    text = workoutExercise.prescription,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium
                )
            } else {
                // Strength branch — append RIR badge when logged.
                val volumeText = if (exerciseTotal > 0) {
                    "${String.format("%,.0f", exerciseTotal)} lb"
                } else {
                    ""
                }
                val rirText = workoutExercise.rir?.let { "RIR $it" } ?: ""
                val trailing = listOf(volumeText, rirText)
                    .filter { it.isNotEmpty() }
                    .joinToString(" \u00b7 ")
                if (trailing.isNotEmpty()) {
                    Text(
                        text = trailing,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        if (workoutExercise.prescription != null) {
            Text(
                text = workoutExercise.exercise.equipment,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp)
            )
        } else {
            workoutExercise.sets.forEachIndexed { index, set ->
                if (set.completed) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Text(
                            text = "Set ${index + 1}:",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "${formatLoad(set.weight)} lb \u00d7 ${set.reps} reps",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }
    }
}
