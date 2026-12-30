package com.workoutapp.presentation.ui.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.workoutapp.domain.model.Workout
import com.workoutapp.domain.usecase.HevyImportPlan
import com.workoutapp.presentation.ui.theme.TextMuted
import com.workoutapp.presentation.viewmodel.HevyImportState
import java.text.SimpleDateFormat
import java.util.Locale

private fun workouts(count: Int) = if (count == 1) "1 workout" else "$count workouts"
private fun day(workout: Workout, pattern: String = "MMM d, yyyy") = SimpleDateFormat(pattern, Locale.getDefault()).format(workout.date)

@Composable
fun HevyImportDialog(state: HevyImportState, onToggle: (String) -> Unit, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    if (state is HevyImportState.Idle) return
    val total = (state as? HevyImportState.Preview)?.let { it.plan.fresh.size + it.chosen.size } ?: 0
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Import from Hevy") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (state) {
                    is HevyImportState.Working -> {
                        Text(state.message)
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    is HevyImportState.Preview -> Preview(state.plan, state.chosen, onToggle)
                    is HevyImportState.Done -> {
                        Text("Added ${workouts(state.result.added)}.")
                        if (!state.result.weightsUpdated) Text("Your suggested weights will update the next time you open the app.")
                    }
                    is HevyImportState.Failed -> Text(state.message)
                    HevyImportState.Idle -> Unit
                }
            }
        },
        confirmButton = {
            when (state) {
                is HevyImportState.Preview ->
                    if (total > 0) TextButton(onClick = onConfirm) { Text("Add ${workouts(total)}") }
                    else TextButton(onClick = onDismiss) { Text("Close") }
                is HevyImportState.Working -> Unit
                else -> TextButton(onClick = onDismiss) { Text("Close") }
            }
        },
        dismissButton = {
            if (state is HevyImportState.Preview && total > 0) TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun Preview(plan: HevyImportPlan, chosen: List<String>, onToggle: (String) -> Unit) {
    if (plan.fresh.isEmpty()) Text("No new workouts in this file.")
    else {
        val first = plan.fresh.first()
        val last = plan.fresh.last()
        Text(
            "${plan.fresh.size} new, " +
                if (plan.fresh.size == 1) "from ${day(first)}." else "from ${day(first)} to ${day(last)}."
        )
    }
    if (plan.alreadyHere > 0) Text("${plan.alreadyHere} already in the app.", color = TextMuted)
    val adding = plan.fresh + plan.similar.map { it.incoming }.filter { it.id in chosen }
    val addingIds = adding.flatMap { it.exercises }.map { it.exercise.id }
    val newExercises = plan.newExercises.filter { it.id in addingIds }
    if (newExercises.isNotEmpty()) {
        Text("New exercises: ${newExercises.joinToString(", ") { it.name }}.", color = TextMuted)
    }
    if (plan.similar.isNotEmpty()) {
        Text("These look like workouts you already have. Tick any you still want to add.")
        plan.similar.forEach { (incoming, existing) ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .toggleable(incoming.id in chosen, role = Role.Checkbox) { onToggle(incoming.id) },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(incoming.id in chosen, onCheckedChange = null)
                Column(Modifier.padding(start = 12.dp)) {
                    Text("${day(incoming, "MMM d, yyyy, h:mm a")}: ${incoming.exercises.joinToString(", ") { it.exercise.name }}")
                    Text("In the app: ${day(existing, "MMM d, yyyy, h:mm a")}", color = TextMuted, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
