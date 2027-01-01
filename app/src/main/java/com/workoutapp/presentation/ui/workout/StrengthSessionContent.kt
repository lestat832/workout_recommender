package com.workoutapp.presentation.ui.workout

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.workoutapp.R
import com.workoutapp.domain.model.SetType
import com.workoutapp.domain.model.WorkoutExercise
import com.workoutapp.domain.model.Set as WorkoutSet
import com.workoutapp.domain.usecase.SetFlow
import com.workoutapp.domain.usecase.formatLoad
import com.workoutapp.domain.usecase.isLoadedLift
import com.workoutapp.presentation.ui.components.*
import com.workoutapp.presentation.ui.theme.*
import com.workoutapp.presentation.viewmodel.WorkoutUiState

class SessionActions(
    val update: (String, Int, Int, Float) -> Unit,
    val finish: (String, Int) -> Unit,
    val fix: (String, Int) -> Unit,
    val saveFix: () -> Unit,
    val undo: (String, Int) -> Unit,
    val removeSet: (String, Int) -> Unit,
    val addSet: (String) -> Unit,
    val swap: (String) -> Unit,
    val removeExercise: (WorkoutExercise) -> Unit,
    val open: (String) -> Unit,
    val rir: (String, Int?) -> Unit,
    val addExercise: () -> Unit,
    val complete: () -> Unit
)

fun setLabel(state: WorkoutUiState, exercise: WorkoutExercise, index: Int): String =
    when (state.typeOf(exercise.id, index)) {
        SetType.WARMUP -> "Warm-up"
        SetType.RAMP -> "Ramp"
        SetType.WORKING -> "Set " + (0..index).count { state.typeOf(exercise.id, it) == SetType.WORKING }
    }

/** "Set 2 of 3". Warm-up and ramp sets are not counted, so they keep their plain name. */
fun setLabelOfTotal(state: WorkoutUiState, exercise: WorkoutExercise, index: Int): String {
    val label = setLabel(state, exercise, index)
    if (state.typeOf(exercise.id, index) != SetType.WORKING) return label
    return "$label of ${exercise.sets.indices.count { state.typeOf(exercise.id, it) == SetType.WORKING }}"
}

/** "155 lb × 8". Without a weight it never claims 0 lb: "Body × 12" for bodyweight moves, "10 reps" for the rest. */
fun setText(exercise: WorkoutExercise, set: WorkoutSet): String = when {
    set.weight > 0f -> "${formatLoad(set.weight)} lb × ${set.reps}"
    exercise.exercise.equipment.equals("Bodyweight", ignoreCase = true) -> "Body × ${set.reps}"
    else -> if (set.reps == 1) "1 rep" else "${set.reps} reps"
}

/** Parts of the screen that are scrolled to. On a small phone the whole current set does not fit above the keyboard. */
@OptIn(ExperimentalFoundationApi::class)
private class ScrollTargets {
    /** The current set, or the reps-in-reserve question after the last one. */
    val card = BringIntoViewRequester()
    val numbersAndButton = BringIntoViewRequester()
    val numbers = BringIntoViewRequester()

    suspend fun show(typing: Boolean) {
        if (typing) { numbersAndButton.bringIntoView(); numbers.bringIntoView() } else card.bringIntoView()
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ColumnScope.StrengthSessionContent(state: WorkoutUiState, actions: SessionActions) {
    val active = state.activeExercise ?: return
    val current = state.currentSetIndex
    val next = state.exercises.firstOrNull { it.id != active.id && SetFlow.currentIndex(it.sets) >= 0 }

    // Keeps what needs an answer on screen.
    val list = rememberLazyListState()
    val targets = remember { ScrollTargets() }
    var shownExercise by remember { mutableStateOf(active.id) }
    val keyboard = WindowInsets.ime.getBottom(LocalDensity.current)
    LaunchedEffect(active.id, current, keyboard) {
        if (shownExercise != active.id) {
            shownExercise = active.id
            list.scrollToItem(0)
        }
        targets.show(typing = keyboard > 0)
    }

    LazyColumn(
        Modifier.weight(1f), list,
        contentPadding = PaddingValues(20.dp, 4.dp, 20.dp, 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                state.exercises.forEach { ex ->
                    val lit = ex.id == active.id || ex.sets.all { it.completed }
                    Box(Modifier.weight(1f).height(5.dp).background(if (lit) WolfBlue else NightRaised))
                }
            }
        }
        if (!state.fatigueWarning.isNullOrBlank()) item { FatigueWarningCaption(state.fatigueWarning) }
        item(key = "heading-${active.id}") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FitDisplayText(if (current < 0) "${active.exercise.name} done" else active.exercise.name, 50.sp, Modifier.weight(1f), min = 20.sp)
                if (current >= 0) {
                    WolfIconButton(R.drawable.ic_shuffle, "Swap exercise", { actions.swap(active.id) }, TextMuted)
                    WolfIconButton(R.drawable.ic_trash, "Remove exercise", { actions.removeExercise(active) }, TextMuted)
                }
            }
            if (current >= 0) state.prescriptions[active.id]?.rationale?.takeIf { it.isNotBlank() }?.let {
                Text(it.replaceFirstChar(Char::uppercase), Modifier.padding(top = 6.dp), color = TextMuted, style = MaterialTheme.typography.bodyMedium)
            }
        }
        // One item, so that the current set is always composed and can be scrolled to.
        item(key = "sets-${active.id}") {
            Column {
                active.sets.forEachIndexed { index, set ->
                    if (index == current) {
                        // A swap keeps the row's id, so the exercise itself is part of the key.
                        key(active.exercise.id, index) {
                            CurrentSet(state, active, index, state.shownSet ?: set, actions, targets)
                        }
                    } else {
                        SetRow(setLabel(state, active, index), setText(active, set), set.completed, dim = set.completed && current >= 0) {
                            actions.fix(active.id, index)
                        }
                    }
                }
                if (current < 0) ReservePicker(active.rir, Modifier.padding(top = 16.dp).bringIntoViewRequester(targets.card)) { actions.rir(active.id, it) }
            }
        }
        item {
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PanelButton("Add set", { actions.addSet(active.id) }, Modifier.weight(1f).fillMaxHeight(), container = NightSurface, icon = Icons.Default.Add)
                PanelButton("Add exercise", actions.addExercise, Modifier.weight(1f).fillMaxHeight(), container = NightSurface, icon = Icons.Default.Add)
            }
        }
        items(state.exercises.filter { it.id != active.id }, key = { it.id }) { ex -> OtherExercise(ex) { actions.open(ex.id) } }
    }
    MessageStrip(state.message)
    if (current < 0) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Sideways the question above needs this room.
            if (next != null && LocalConfiguration.current.screenHeightDp >= 480) {
                Text("Next", color = TextMuted, style = MaterialTheme.typography.labelMedium)
                FitDisplayText(next.exercise.name, 36.sp, maxLines = 1, min = 16.sp)
            }
            WolfButton(
                if (next != null) "Next exercise" else "Complete hunt",
                { if (next != null) actions.open(next.id) else actions.complete() },
                Modifier.fillMaxWidth(), height = 64.dp
            )
        }
    }
}

/** A one-off note such as a failed save. Every state of the strength screen has one. */
@Composable
fun MessageStrip(message: String?) {
    if (message == null) return
    Text(
        message,
        Modifier.fillMaxWidth().background(NightRaised).padding(horizontal = 20.dp, vertical = 14.dp).semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodyMedium
    )
}

@Composable
private fun SetRow(label: String, text: String, completed: Boolean, dim: Boolean, onReopen: () -> Unit) {
    val tap = if (completed) Modifier.clickable(onClickLabel = "Fix this set", role = Role.Button, onClick = onReopen) else Modifier
    Column(tap) {
        Row(Modifier.fillMaxWidth().heightIn(min = 50.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.width(112.dp), color = TextMuted, style = MaterialTheme.typography.labelLarge)
            Text(text, Modifier.weight(1f), style = display(27.sp), color = if (dim) TextMuted else TextPrimary)
            if (completed) Icon(Icons.Default.Check, "Finished", tint = WolfBlue)
        }
        Rule()
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CurrentSet(
    state: WorkoutUiState, exercise: WorkoutExercise, index: Int, set: WorkoutSet, actions: SessionActions, targets: ScrollTargets
) {
    val focus = LocalFocusManager.current
    // 0 lb on a loaded lift is usually a weight nobody entered, and would teach the app that it is
    // a bodyweight move. So it takes a button of its own.
    val equipment = exercise.exercise.equipment
    val needsWeight = set.weight == 0f && isLoadedLift(equipment)
    val ready = if (set.completed) state.canSaveFix else set.reps > 0 && !needsWeight
    Column(
        Modifier.bringIntoViewRequester(targets.card).fillMaxWidth().padding(vertical = 12.dp).background(NightSurface).padding(16.dp, 6.dp, 16.dp, 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Room for the button beside it. The numbers bring their own space above them.
        Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(setLabelOfTotal(state, exercise, index), Modifier.weight(1f), color = WolfBlue, style = MaterialTheme.typography.titleMedium)
            // The next set takes this one's place, so a half-typed number must not stay on screen.
            if (set.completed) QuietButton("Undo set", { focus.clearFocus(); actions.undo(exercise.id, index) })
            else if (exercise.sets.size > 1) QuietButton("Remove", { focus.clearFocus(); actions.removeSet(exercise.id, index) })
        }
        Column(Modifier.bringIntoViewRequester(targets.numbersAndButton), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.bringIntoViewRequester(targets.numbers), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Stepper("Weight", "lb", set.weight, 5f, true, Modifier.weight(1f)) {
                    actions.update(exercise.id, index, set.reps, it)
                }
                Stepper("Reps", "reps", set.reps.toFloat(), 1f, false, Modifier.weight(1f)) {
                    actions.update(exercise.id, index, it.toInt(), set.weight)
                }
            }
            WolfButton(
                if (set.completed) "Save set" else "Finish set",
                { focus.clearFocus(); if (set.completed) actions.saveFix() else actions.finish(exercise.id, index) },
                Modifier.fillMaxWidth(), enabled = ready
            )
        }
        if (needsWeight && !ready) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Enter the weight you used", Modifier.weight(1f), color = TextMuted, style = MaterialTheme.typography.bodySmall)
            if (!set.completed && set.reps > 0) QuietButton("No weight used", { focus.clearFocus(); actions.finish(exercise.id, index) })
        }
    }
}

@Composable
private fun Stepper(
    name: String, unit: String, value: Float, step: Float, decimals: Boolean, modifier: Modifier, onChange: (Float) -> Unit
) {
    val focus = LocalFocusManager.current
    // Null unless the number is being typed.
    var entry by remember { mutableStateOf<NumberEntry?>(null) }
    // The plan can fill the set while its field is open and still empty. Emptying it again must bring back that number.
    LaunchedEffect(value) { entry = entry?.let { if (it.text.isEmpty()) NumberEntry.open(value) else it } }
    val spoken = if (value == 1f) "1 ${unit.removeSuffix("s")}" else "${formatLoad(value)} $unit"
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        BigNumberField(
            // While the field is empty the saved number stays visible in grey.
            name, unit, entry?.text ?: formatLoad(value), formatLoad(value), decimals,
            onFocus = { focused -> entry = if (focused) entry ?: NumberEntry.open(value) else null },
            onType = { typed ->
                entry?.let { before ->
                    val after = before.type(typed, decimals)
                    entry = after
                    if (after.saved != before.saved) onChange(after.saved)
                }
            }
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            StepButton(false, "Less ${name.lowercase()}", spoken) { focus.clearFocus(); onChange((value - step).coerceAtLeast(0f)) }
            StepButton(true, "More ${name.lowercase()}", spoken) { focus.clearFocus(); onChange(value + step) }
        }
    }
}

/** A number with its unit on the same baseline. It shrinks to fit, but its height stays, so both steppers line up. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun BigNumberField(
    name: String, unit: String, text: String, saved: String, decimals: Boolean, onFocus: (Boolean) -> Unit, onType: (String) -> Unit
) {
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val requester = remember { FocusRequester() }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val unitStyle = MaterialTheme.typography.bodyMedium
    val shown = text.ifEmpty { saved }
    // The digits are already huge, so they follow the space available and not the system text size.
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(76.dp).pointerInput(Unit) { detectTapGestures { requester.requestFocus(); keyboard?.show() } },
        contentAlignment = Alignment.BottomCenter
    ) {
        val room = constraints.maxWidth - measurer.measure(unit, unitStyle).size.width - with(density) { 10.dp.roundToPx() }
        val (style, width) = remember(shown, room, density) {
            with(density) {
                val sizes = (80 downTo 32 step 4).map { display(it.dp.toSp()) }
                val fitted = sizes.map { it to measurer.measure(shown, it).size.width }
                fitted.firstOrNull { it.second <= room } ?: fitted.last()
            }
        }
        // The text is taller than its digits. The empty part above them may stick out; cutting it would clip the digits.
        Row(Modifier.wrapContentHeight(Alignment.Bottom, unbounded = true), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            BasicTextField(
                value = text, onValueChange = onType,
                // The extra room is for the cursor.
                modifier = Modifier.width(with(density) { width.toDp() } + 4.dp).alignByBaseline()
                    .focusRequester(requester).onFocusChanged { onFocus(it.isFocused) }
                    .semantics { contentDescription = name },
                singleLine = true,
                textStyle = style.copy(color = TextPrimary),
                cursorBrush = SolidColor(WolfBlue),
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (decimals) KeyboardType.Decimal else KeyboardType.Number, imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                decorationBox = { field -> Box { if (text.isEmpty()) Text(saved, color = TextMuted, style = style, maxLines = 1); field() } }
            )
            Text(unit, Modifier.alignByBaseline(), color = TextMuted, style = unitStyle)
        }
    }
}

@Composable
private fun RowScope.StepButton(plus: Boolean, description: String, value: String, onClick: () -> Unit) {
    Box(
        Modifier.weight(1f).height(48.dp).background(NightRaised).clickable(role = Role.Button, onClick = onClick)
            .semantics { stateDescription = value },
        contentAlignment = Alignment.Center
    ) {
        if (plus) Icon(Icons.Default.Add, description) else Icon(painterResource(R.drawable.ic_minus), description, Modifier.size(24.dp))
    }
}

@Composable
private fun ReservePicker(selected: Int?, modifier: Modifier, onSelect: (Int?) -> Unit) {
    Column(modifier.fillMaxWidth().background(NightSurface).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("How many more reps could you have done?", style = MaterialTheme.typography.titleLarge)
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // Six in a row would drop below 48 dp on a narrow phone.
            (0..5).chunked(if (LocalConfiguration.current.screenWidthDp < 390) 3 else 6).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { n ->
                        val on = n == selected
                        Box(
                            Modifier.weight(1f).height(64.dp).background(if (on) WolfBlue else NightRaised)
                                .selectable(selected = on, role = Role.RadioButton) { onSelect(if (on) null else n) },
                            contentAlignment = Alignment.Center
                        ) { Text("$n", Modifier.clearAndSetSemantics { contentDescription = if (n == 1) "1 more rep" else "$n more reps" }, style = display(34.sp), color = if (on) Ink else TextPrimary) }
                    }
                }
            }
        }
        Text(if (selected == null) "Optional" else "Tap again to clear", color = TextMuted, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun OtherExercise(exercise: WorkoutExercise, onOpen: () -> Unit) {
    val done = exercise.sets.count { it.completed }
    Column(Modifier.clickable(role = Role.Button, onClick = onOpen)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(exercise.exercise.name, style = MaterialTheme.typography.titleMedium)
                val total = if (exercise.sets.size == 1) "1 set" else "${exercise.sets.size} sets"
                val progress = if (done == 0) total else "$done of $total done"
                Text("$progress, ${exercise.exercise.equipment.lowercase()}", color = TextMuted, style = MaterialTheme.typography.bodySmall)
            }
            Icon(Icons.Default.KeyboardArrowDown, "Open", tint = TextMuted)
        }
        Rule()
    }
}
