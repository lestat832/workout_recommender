package com.workoutapp.presentation.ui.workout

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.workoutapp.R
import com.workoutapp.domain.model.WorkoutExercise
import com.workoutapp.domain.model.WorkoutFormat
import com.workoutapp.domain.usecase.RepPrescriber
import com.workoutapp.domain.usecase.clockText
import com.workoutapp.domain.usecase.emomPosition
import com.workoutapp.domain.usecase.stationsAfter
import com.workoutapp.presentation.ui.components.*
import com.workoutapp.presentation.ui.theme.*
import com.workoutapp.presentation.viewmodel.ConditioningUiState
import com.workoutapp.presentation.viewmodel.ConditioningWorkoutViewModel
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** Height of a capital or digit in Barlow Condensed, as a part of the text size. */
private const val CAP_HEIGHT = 0.7f

@Composable
fun ConditioningWorkoutScreen(
    viewModel: ConditioningWorkoutViewModel = hiltViewModel(),
    onWorkoutComplete: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsState()
    var showCancelDialog by remember { mutableStateOf(false) }
    var showShuffleAllDialog by remember { mutableStateOf(false) }

    LaunchedEffect(uiState.isCompleted) {
        if (uiState.isCompleted) onWorkoutComplete()
    }

    LaunchedEffect(uiState.message) {
        if (uiState.message != null) {
            delay(MESSAGE_MS)
            viewModel.messageShown()
        }
    }

    if (showCancelDialog) {
        AlertDialog(
            onDismissRequest = { showCancelDialog = false },
            title = { Text("Cancel workout?") },
            text = { Text("This will discard the current workout.") },
            confirmButton = {
                TextButton(onClick = {
                    showCancelDialog = false
                    viewModel.cancelWorkout()
                }) { Text("Cancel workout") }
            },
            dismissButton = {
                TextButton(onClick = { showCancelDialog = false }) { Text("Keep going") }
            }
        )
    }

    if (showShuffleAllDialog) {
        AlertDialog(
            onDismissRequest = { showShuffleAllDialog = false },
            title = { Text("Shuffle all stations?") },
            text = { Text("Regenerate every station with fresh picks.") },
            confirmButton = {
                TextButton(onClick = {
                    showShuffleAllDialog = false
                    viewModel.shuffleAllStations()
                }) { Text("Shuffle all") }
            },
            dismissButton = {
                TextButton(onClick = { showShuffleAllDialog = false }) { Text("Keep current") }
            }
        )
    }

    // Loading and error count as preview, so those can always be left without a question.
    val leave: () -> Unit = { if (uiState.isPreview) viewModel.cancelWorkout() else showCancelDialog = true }
    BackHandler(onBack = leave)
    val minutes = uiState.durationMinutes ?: 20
    val emom = uiState.format == WorkoutFormat.EMOM

    WolfScreen(
        title = if (uiState.isPreview) "Pack Run" else uiState.format.name,
        onBack = leave,
        actions = {
            when {
                !uiState.isPreview && emom -> Row(Modifier.padding(end = 12.dp), Arrangement.spacedBy(6.dp)) {
                    Text(clockText((minutes * 60 - uiState.elapsedSeconds).coerceAtLeast(0)), Modifier.alignByBaseline(), style = display(26.sp))
                    Text("left", Modifier.alignByBaseline(), color = TextMuted, style = MaterialTheme.typography.bodyMedium)
                }
                !uiState.isPreview ->
                    Text("$minutes min", Modifier.padding(end = 12.dp), color = TextMuted, style = MaterialTheme.typography.labelLarge)
                !uiState.isLoading && uiState.error == null ->
                    WolfIconButton(R.drawable.ic_shuffle, "Shuffle all stations", { showShuffleAllDialog = true })
            }
        }
    ) {
        val waiting = uiState.isLoading || uiState.error != null
        when {
            waiting -> Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), Alignment.Center) {
                if (uiState.isLoading) CircularProgressIndicator() else Text(uiState.error.orEmpty(), textAlign = TextAlign.Center)
            }
            uiState.isPreview -> Preview(uiState, minutes, viewModel::shuffleExercise)
            emom -> Emom(uiState, minutes)
            else -> Amrap(uiState, minutes, viewModel::incrementRound)
        }
        MessageStrip(uiState.message)
        when {
            waiting -> Unit
            uiState.isPreview -> WolfButton("Begin the hunt", viewModel::beginWorkout, Modifier.fillMaxWidth().padding(20.dp), height = 64.dp)
            else -> {
                KeepScreenOn()
                Row(Modifier.padding(20.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    PauseButton(uiState.isPaused, !uiState.timeIsUp, viewModel::togglePause, Modifier.weight(1f))
                    QuietButton("Finish", viewModel::completeWorkout, Modifier.height(64.dp).widthIn(min = 110.dp), enabled = !uiState.isSaving)
                }
            }
        }
    }
}

private fun target(state: ConditioningUiState, ex: WorkoutExercise): String =
    RepPrescriber.prescribe(ex.exercise.id, state.format, state.exercises.map { it.exercise.id })

@Composable
private fun PauseButton(paused: Boolean, enabled: Boolean, onClick: () -> Unit, modifier: Modifier) {
    Row(
        modifier.height(64.dp).alpha(if (enabled) 1f else 0.4f).background(NightRaised)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), Alignment.CenterVertically
    ) {
        Icon(painterResource(if (paused) R.drawable.ic_play else R.drawable.ic_pause), null, Modifier.size(24.dp))
        Text(if (paused) "RESUME" else "PAUSE", style = display(26.sp))
    }
}

@Composable
private fun MoveRow(
    name: String, target: String, height: Dp, nameSize: Int = 19, targetSize: Int = 28,
    color: Color = TextPrimary, lead: String? = null, detail: String? = null, onSwap: (() -> Unit)? = null
) {
    Column {
        Row(Modifier.fillMaxWidth().heightIn(min = height).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            lead?.let { Text(it, Modifier.width(58.dp), color = TextMuted, style = MaterialTheme.typography.titleSmall) }
            Column(Modifier.weight(1f)) {
                Text(name, color = color, style = MaterialTheme.typography.titleMedium.copy(fontSize = nameSize.sp))
                detail?.let { Text(it, color = TextMuted, style = MaterialTheme.typography.bodySmall) }
            }
            Text(
                target, Modifier.padding(start = 8.dp).semantics { contentDescription = RepPrescriber.inWords(target) },
                color = color, style = display(targetSize.sp)
            )
            onSwap?.let { WolfIconButton(R.drawable.ic_shuffle, "Swap $name", it, TextMuted) }
        }
        Rule()
    }
}

/**
 * One line that fills the width up to [max]. These digits are huge already, so they follow the space
 * and not the system text size. Measured up front: FitDisplayText shrinks step by step, which would
 * flicker on a text that changes every second. [widest] keeps the size the same while the text changes.
 */
@Composable
private fun BigText(text: String, max: Dp, modifier: Modifier = Modifier, color: Color = TextPrimary, widest: String = text) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints {
        val room = constraints.maxWidth
        val size = remember(widest, max, room, density) {
            val full = with(density) { max.toSp() }
            val width = measurer.measure(widest, display(full), maxLines = 1, softWrap = false).size.width
            if (width <= room) full else full * (room * 0.98f / width)
        }
        // The font leaves a lot of air above and below. At this size that would push the moves off screen,
        // so only the letters themselves take up room.
        val lettersOnly = Modifier.layout { measurable, limits ->
            val placed = measurable.measure(limits)
            val letters = (size.toPx() * CAP_HEIGHT).roundToInt()
            layout(placed.width, letters) { placed.place(0, letters - placed[FirstBaseline]) }
        }
        Text(text, modifier.then(lettersOnly), style = display(size), color = color, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun ColumnScope.Preview(state: ConditioningUiState, minutes: Int, onSwap: (String) -> Unit) {
    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(20.dp, 8.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            FitDisplayText("$minutes min ${state.format.name}", 60.sp, maxLines = 1)
            Text(
                if (state.format == WorkoutFormat.EMOM) "A new move every minute, for $minutes minutes" else "As many rounds as you can in $minutes minutes",
                Modifier.padding(top = 6.dp), color = TextMuted
            )
        }
        if (!state.fatigueWarning.isNullOrBlank()) item { FatigueWarningCaption(state.fatigueWarning) }
        item {
            Column {
                state.exercises.forEach { ex ->
                    MoveRow(ex.exercise.name, target(state, ex), 72.dp, detail = ex.exercise.equipment) { onSwap(ex.id) }
                }
            }
        }
        if (state.coachNote.isNotBlank()) item {
            Text("Coach's note", style = MaterialTheme.typography.titleMedium)
            Text(state.coachNote, Modifier.padding(top = 4.dp), color = TextMuted, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun ColumnScope.Emom(state: ConditioningUiState, minutes: Int) {
    val at = emomPosition(state.elapsedSeconds, minutes, state.exercises.size)
    val now = state.exercises.getOrNull(at.station) ?: return
    val over = state.timeIsUp
    val target = RepPrescriber.inWords(target(state, now))
    // On a short phone the panel only takes what it needs, so the next move stays in view.
    val tall = LocalConfiguration.current.screenHeightDp >= 800
    val digits = if (tall) 210.dp else 130.dp
    Column(
        Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(20.dp, 8.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Column(
            Modifier.fillMaxWidth().heightIn(min = if (tall) 424.dp else 0.dp).clip(CutCornerShape(bottomEnd = 36.dp)).background(WolfBlue).padding(20.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(Modifier.fillMaxWidth().padding(bottom = 20.dp), Arrangement.SpaceBetween) {
                val style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text("Round ${at.round} of ${at.totalRounds}", color = Ink, style = style)
                Text("Station ${at.station + 1} of ${state.exercises.size}", color = Ink, style = style)
            }
            // TalkBack speaks up when the station changes and when time is up, and not every second.
            val spoken = Modifier.semantics {
                contentDescription = if (over) "Time is up" else "${at.secondsLeft} seconds left"
                if (over) liveRegion = LiveRegionMode.Polite
            }
            // One call for both: TalkBack announces a change to this text, not a new one appearing.
            BigText(if (over) "TIME" else ":%02d".format(at.secondsLeft), digits, spoken, Ink, widest = if (over) "TIME" else ":00")
            Column(
                Modifier.padding(top = 16.dp).clearAndSetSemantics {
                    contentDescription = "Station ${at.station + 1}: $target, ${now.exercise.name}"
                    liveRegion = LiveRegionMode.Polite
                },
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                FitDisplayText(target, if (tall) 40.sp else 32.sp, maxLines = 1, color = Ink)
                FitDisplayText(now.exercise.name, if (tall) 56.sp else 40.sp, color = Ink)
            }
        }
        if (!over) Column {
            stationsAfter(state.elapsedSeconds, minutes, state.exercises.size).forEachIndexed { i, station ->
                val ex = state.exercises[station]
                if (i == 0) MoveRow(ex.exercise.name, target(state, ex), 64.dp, 21, 32, lead = "Next")
                else MoveRow(ex.exercise.name, target(state, ex), 50.dp, 17, 25, TextMuted, lead = "Then")
            }
        }
    }
}

@Composable
private fun ColumnScope.Amrap(state: ConditioningUiState, minutes: Int, onRound: () -> Unit) {
    val total = minutes * 60
    val over = state.timeIsUp
    Column(
        Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(20.dp, 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        val spoken = Modifier.padding(top = 16.dp, bottom = 8.dp).semantics {
            contentDescription = if (over) "Time is up" else "${clockText(state.elapsedSeconds)} gone"
            if (over) liveRegion = LiveRegionMode.Polite
        }
        BigText(if (over) "TIME" else clockText(state.elapsedSeconds), 132.dp, spoken, widest = if (over) "TIME" else "00:00")
        Box(Modifier.fillMaxWidth().height(6.dp).background(NightRaised)) {
            Box(Modifier.fillMaxWidth((state.elapsedSeconds / total.toFloat()).coerceIn(0f, 1f)).fillMaxHeight().background(Moon))
        }
        RoundButton(state, onRound)
        Column { state.exercises.forEach { MoveRow(it.exercise.name, target(state, it), 54.dp) } }
    }
}

/** Off while paused. Still on after time, so the last round can be counted, until the workout is being saved. */
@Composable
private fun RoundButton(state: ConditioningUiState, onRound: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    val color = if (state.isPaused) TextPrimary else Ink
    val rounds = if (state.rounds == 1) "1 round" else "${state.rounds} rounds"
    Column(
        Modifier.fillMaxWidth().heightIn(min = 184.dp).clip(CutCornerShape(bottomEnd = 28.dp))
            .background(if (state.isPaused) NightRaised else WolfBlue)
            .clickable(enabled = !state.isPaused && !state.isSaving, role = Role.Button) {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onRound()
            }
            .semantics {
                contentDescription = if (state.isPaused) "Paused" else "Log a round"
                stateDescription = rounds
            }
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)
    ) {
        BigText(rounds.uppercase(), 84.dp, Modifier.clearAndSetSemantics {}, color)
        Text(
            if (state.isPaused) "Paused" else "Tap to log a round", Modifier.clearAndSetSemantics {},
            color = color, style = MaterialTheme.typography.titleLarge
        )
    }
}
