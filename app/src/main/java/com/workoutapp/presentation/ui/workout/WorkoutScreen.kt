package com.workoutapp.presentation.ui.workout

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.workoutapp.R
import com.workoutapp.domain.usecase.FullBody
import com.workoutapp.domain.usecase.SetFlow
import com.workoutapp.presentation.ui.components.WolfIconButton
import com.workoutapp.presentation.ui.components.WolfScreen
import com.workoutapp.presentation.viewmodel.WorkoutViewModel
import kotlinx.coroutines.delay

internal const val MESSAGE_MS = 6_000L

@Composable
fun WorkoutScreen(
    viewModel: WorkoutViewModel = hiltViewModel(),
    onWorkoutComplete: () -> Unit,
    onNavigateToAddExercise: (String, List<String>) -> Unit
) {
    val uiState by viewModel.uiState.collectAsState()
    
    // Dialog states
    var showCancelDialog by remember { mutableStateOf(false) }
    var showRemoveExerciseDialog by remember { mutableStateOf(false) }
    var exerciseToRemove by remember { mutableStateOf<String?>(null) }
    var exerciseNameToRemove by remember { mutableStateOf("") }
    var exerciseToSwap by remember { mutableStateOf<String?>(null) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showShuffleAllDialog by remember { mutableStateOf(false) }
    
    LaunchedEffect(uiState.isCompleted) {
        if (uiState.isCompleted) {
            onWorkoutComplete()
        }
    }

    // Autosave on pause so backgrounding/app-switch doesn't lose the workout.
    // Writes are idempotent (Room REPLACE) and preserve IN_PROGRESS status for
    // the restore path at WorkoutViewModel.startWorkout().
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                viewModel.autosaveProgress()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    
    LaunchedEffect(uiState.message) {
        if (uiState.message != null) {
            delay(MESSAGE_MS)
            viewModel.messageShown()
        }
    }

    // Leaving an untouched workout needs no question. The system back gesture does the same as the arrow.
    val leave: () -> Unit = {
        when {
            uiState.loadFailed -> showCancelDialog = true
            uiState.error != null || uiState.exercises.isEmpty() -> viewModel.cancelWorkout()
            uiState.hasLoggedSets -> showCancelDialog = true
            else -> viewModel.cancelWorkout()
        }
    }
    val rest = uiState.rest
    val resting = uiState.activeExercise
    val nextIndex = resting?.let { SetFlow.currentIndex(it.sets) } ?: -1
    if (rest != null && resting != null && nextIndex >= 0) {
        RestScreen(
            rest,
            nextTitle = "Next: ${resting.exercise.name}, ${setLabelOfTotal(uiState, resting, nextIndex).lowercase()}",
            nextTarget = setText(resting, resting.sets[nextIndex]),
            startLabel = "Start ${setLabel(uiState, resting, nextIndex).lowercase()}",
            message = uiState.message, onAdjust = viewModel::adjustRest, onDone = viewModel::endRest
        )
    } else {
        BackHandler(onBack = leave)

        WolfScreen(
            title = if (uiState.exercises.isEmpty()) "Full body" else FullBody.title(uiState.exercises.map { it.exercise }),
            onBack = leave,
            actions = {
                if (uiState.exercises.isNotEmpty()) WolfIconButton(R.drawable.ic_shuffle, "Shuffle all exercises", { showShuffleAllDialog = true })
                Box {
                    IconButton({ showOverflowMenu = true }) { Icon(Icons.Default.MoreVert, "More options") }
                    DropdownMenu(showOverflowMenu, { showOverflowMenu = false }) {
                        DropdownMenuItem(
                            text = { Text("Complete hunt") },
                            enabled = uiState.exercises.any { ex -> ex.sets.any { it.completed } },
                            onClick = { showOverflowMenu = false; viewModel.completeWorkout() }
                        )
                        DropdownMenuItem(
                            text = { Text("Leave workout") },
                            onClick = { showOverflowMenu = false; if (uiState.exercises.isEmpty()) leave() else showCancelDialog = true }
                        )
                    }
                }
            }
        ) {
            if (uiState.isLoading || uiState.error != null || resting == null) {
                Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), Alignment.Center) {
                    if (uiState.isLoading) CircularProgressIndicator()
                    else uiState.error?.let { Text(it, textAlign = TextAlign.Center) }
                }
                MessageStrip(uiState.message)
            } else {
                StrengthSessionContent(uiState, SessionActions(
                    update = viewModel::updateSet, finish = viewModel::finishSet, fix = viewModel::fixSet, saveFix = viewModel::saveFix, undo = viewModel::undoSet,
                    removeSet = viewModel::removeSet, addSet = viewModel::addSet,
                    swap = { id ->
                        val logged = uiState.exercises.firstOrNull { it.id == id }?.sets?.any { it.completed } == true
                        if (logged) exerciseToSwap = id else viewModel.shuffleExercise(id)
                    },
                    removeExercise = { exerciseToRemove = it.id; exerciseNameToRemove = it.exercise.name; showRemoveExerciseDialog = true },
                    open = viewModel::openExercise, rir = viewModel::setRir,
                    addExercise = {
                        onNavigateToAddExercise(viewModel.getCurrentWorkoutType()?.name ?: "PUSH", viewModel.getCurrentExerciseIds())
                    },
                    complete = viewModel::completeWorkout
                ))
            }
        }
    }

    exerciseToSwap?.let { id ->
        AlertDialog(
            onDismissRequest = { exerciseToSwap = null },
            title = { Text("Swap this exercise?") },
            text = { Text("The sets you've finished for it will be cleared.") },
            confirmButton = { TextButton({ exerciseToSwap = null; viewModel.shuffleExercise(id) }) { Text("Swap") } },
            dismissButton = { TextButton({ exerciseToSwap = null }) { Text("Keep") } }
        )
    }

    // Leave Dialog
    if (showCancelDialog) {
        AlertDialog(
            onDismissRequest = { showCancelDialog = false },
            title = { Text("Leave this workout?") },
            text = {
                Text(
                    if (uiState.loadFailed) "It couldn't be opened. Keep it to try again later, or discard it for good."
                    else "What would you like to do with your progress?"
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showCancelDialog = false
                        // A workout that never opened has nothing new to save, so leaving keeps it as it is.
                        if (uiState.loadFailed) viewModel.cancelWorkout() else viewModel.saveWorkoutProgress()
                    }
                ) {
                    Text(if (uiState.loadFailed) "Keep it" else "Save progress")
                }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = {
                            showCancelDialog = false
                            viewModel.cancelWorkout(discard = true)
                        }
                    ) {
                        Text("Discard")
                    }
                    TextButton(
                        onClick = { showCancelDialog = false }
                    ) {
                        Text("Continue")
                    }
                }
            }
        )
    }
    
    // Shuffle All Dialog
    if (showShuffleAllDialog) {
        AlertDialog(
            onDismissRequest = { showShuffleAllDialog = false },
            title = { Text("Shuffle all exercises?") },
            text = { Text("Pick a new press, pull and leg exercise. Sets logged on those will be cleared. Everything else stays.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showShuffleAllDialog = false
                        viewModel.shuffleAllExercises()
                    }
                ) {
                    Text("Shuffle all")
                }
            },
            dismissButton = {
                TextButton(onClick = { showShuffleAllDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Remove Exercise Dialog
    if (showRemoveExerciseDialog) {
        AlertDialog(
            onDismissRequest = { showRemoveExerciseDialog = false },
            title = { Text("Remove exercise?") },
            text = { Text("Remove $exerciseNameToRemove from your workout?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showRemoveExerciseDialog = false
                        exerciseToRemove?.let { exerciseId ->
                            // Check if this is the last exercise
                            if (uiState.exercises.size <= 1) {
                                showCancelDialog = true
                            } else {
                                viewModel.removeExercise(exerciseId)
                            }
                        }
                        exerciseToRemove = null
                        exerciseNameToRemove = ""
                    }
                ) {
                    Text("Remove")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { 
                        showRemoveExerciseDialog = false
                        exerciseToRemove = null
                        exerciseNameToRemove = ""
                    }
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}
