package com.workoutapp.presentation.ui.home

import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.workoutapp.domain.model.GymWorkoutStyle
import com.workoutapp.domain.model.WorkoutFormat
import com.workoutapp.domain.model.WorkoutType
import com.workoutapp.presentation.ui.theme.NightBg
import com.workoutapp.presentation.ui.theme.TextMuted
import com.workoutapp.presentation.ui.theme.display
import com.workoutapp.presentation.viewmodel.HomeViewModel
import com.workoutapp.presentation.viewmodel.ImportState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: HomeViewModel = hiltViewModel(),
    stravaAuthViewModel: com.workoutapp.presentation.settings.StravaAuthViewModel = androidx.hilt.navigation.compose.hiltViewModel(),
    hevyImportViewModel: com.workoutapp.presentation.viewmodel.HevyImportViewModel = hiltViewModel(),
    onStartWorkout: (Long, GymWorkoutStyle, WorkoutType?, WorkoutFormat?) -> Unit,
    onNavigateToSettings: () -> Unit = {}
) {
    val recentWorkouts by viewModel.recentWorkouts.collectAsState()
    val importState by viewModel.importState.collectAsState()
    val stravaAuthState by stravaAuthViewModel.authState.collectAsState()
    val hevyState by hevyImportViewModel.state.collectAsState()
    // Hevy shares its export as text/csv, but file apps often report it as something else.
    val hevyFilePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let(hevyImportViewModel::open)
    }
    val gyms by viewModel.gyms.collectAsState()
    val selectedGymId by viewModel.selectedGymId.collectAsState()
    val nextWorkoutType by viewModel.nextWorkoutType.collectAsState()
    val selectedGymStyle by viewModel.selectedGymStyle.collectAsState()
    val nextWorkoutFormat by viewModel.nextWorkoutFormat.collectAsState()
    val blockIndicator by viewModel.blockIndicator.collectAsState()
    val intensityHint by viewModel.intensityHint.collectAsState()

    var showDebugMenu by remember { mutableStateOf(false) }
    var showSettingsMenu by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val prefs = context.getSharedPreferences("debug_prefs", Context.MODE_PRIVATE)
    var testDateOffset by remember { mutableStateOf(prefs.getInt("date_offset", 0)) }
    var showImportDialog by remember { mutableStateOf(false) }
    
    // Multi-tap counter for debug menu
    var tapCount by remember { mutableStateOf(0) }
    val coroutineScope = rememberCoroutineScope()
    
    // File picker for CSV import
    val csvFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
        onResult = { uri ->
            uri?.let {
                try {
                    val inputStream = context.contentResolver.openInputStream(uri)
                    val reader = BufferedReader(InputStreamReader(inputStream))
                    val csvContent = reader.use { it.readText() }
                    viewModel.importWorkouts(csvContent)
                } catch (e: Exception) {
                    // Handle error
                }
            }
        }
    )
    
    // Handle export
    val exportCsv by viewModel.exportCsv.collectAsState()
    LaunchedEffect(exportCsv) {
        exportCsv?.let { csv ->
            val file = java.io.File(context.cacheDir, "fortis_lupus_workouts.csv")
            file.writeText(csv)
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/csv"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(shareIntent, "Export Workouts"))
            viewModel.clearExport()
        }
    }

    // Handle import state changes
    LaunchedEffect(importState) {
        when (importState) {
            is ImportState.Success -> {
                showImportDialog = true
            }
            is ImportState.Error -> {
                showImportDialog = true
            }
            else -> {}
        }
    }
    val week by viewModel.week.collectAsState()

    // Bumped on every resume so the header date and the moon strip refresh together.
    var resumeTick by remember { mutableStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                resumeTick++
                viewModel.refreshForToday()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val conditioning = selectedGymStyle == GymWorkoutStyle.CONDITIONING
    val connected = stravaAuthState?.isAuthenticated() == true
    val today = remember(resumeTick, testDateOffset) {
        Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, testDateOffset) }.time
    }

    val listState = rememberLazyListState()
    Box(Modifier.fillMaxSize().background(NightBg)) {
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = WindowInsets.navigationBars.asPaddingValues()) {
            item {
                HomeHero(
                    date = SimpleDateFormat("EEEE, MMMM d", Locale.getDefault()).format(today),
                    title = if (conditioning) "Pack Run" else workoutTitle(nextWorkoutType, null),
                    detail = when {
                        conditioning && nextWorkoutFormat == WorkoutFormat.EMOM -> "EMOM, 20 minutes"
                        conditioning && nextWorkoutFormat == WorkoutFormat.AMRAP -> "AMRAP, 15 minutes"
                        conditioning -> "EMOM or AMRAP"
                        nextWorkoutType == WorkoutType.PUSH -> "Chest, shoulders and triceps"
                        else -> "Legs, back and biceps"
                    },
                    phase = blockIndicator, hint = intensityHint,
                    canStart = selectedGymId != null && selectedGymStyle != null,
                    stravaConnected = connected,
                    onStart = {
                        val id = selectedGymId; val style = selectedGymStyle
                        if (id != null && style != null) onStartWorkout(id, style, nextWorkoutType, nextWorkoutFormat)
                    },
                    onSkip = viewModel::skip,
                    onTitleTap = {
                        tapCount++
                        if (tapCount >= 5) { showDebugMenu = !showDebugMenu; tapCount = 0 }
                        coroutineScope.launch { delay(2000); tapCount = 0 }
                    },
                    onSettings = { showSettingsMenu = true },
                    settingsMenu = {
                        DropdownMenu(showSettingsMenu, { showSettingsMenu = false }) {
                            DropdownMenuItem(
                                text = { Text(if (connected) "Disconnect Strava" else "Connect to Strava") },
                                onClick = { showSettingsMenu = false; if (connected) stravaAuthViewModel.disconnect() else onNavigateToSettings() }
                            )
                            DropdownMenuItem(text = { Text("Export workouts") }, onClick = { showSettingsMenu = false; viewModel.exportWorkouts() })
                            DropdownMenuItem(text = { Text("Import from Hevy") }, onClick = { showSettingsMenu = false; hevyFilePicker.launch("*/*") })
                        }
                    }
                )
            }
            item {
                Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    if (showDebugMenu) HomeDebugMenu(
                        viewModel, importState, testDateOffset,
                        onDateOffset = {
                            testDateOffset = it
                            prefs.edit().putInt("date_offset", it).apply()
                            viewModel.refreshForToday()
                        },
                        onPickCsv = { csvFilePicker.launch("*/*") }
                    )
                    if (gyms.isNotEmpty()) GymSwitch(gyms, selectedGymId, viewModel::selectGym)
                    WeekMoons(week)
                    Text("PACK HISTORY", style = display(26.sp))
                    if (recentWorkouts.isEmpty()) Text("No hunts here yet. Your first one will show up after you finish it.", color = TextMuted)
                }
            }
            items(recentWorkouts, key = { it.id }) { workout ->
                Box(Modifier.padding(horizontal = 20.dp)) {
                    HistoryRow(workout, viewModel.calculateTotalWeight(workout)) { viewModel.deleteWorkout(workout.id) }
                }
            }
        }
        // Status bar scrim: fades in over the first 48 dp of scrolling so the hero still draws
        // behind the bar at rest. Alpha is read in the draw phase, so scrolling never recomposes
        // or shifts layout.
        val scrimRampPx = with(LocalDensity.current) { 48.dp.toPx() }
        Box(
            Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).drawBehind {
                val alpha = if (listState.firstVisibleItemIndex > 0) 1f
                else (listState.firstVisibleItemScrollOffset / scrimRampPx).coerceIn(0f, 1f)
                drawRect(NightBg.copy(alpha = alpha))
            }
        )
    }
    HevyImportDialog(hevyState, hevyImportViewModel::toggle, hevyImportViewModel::confirm, hevyImportViewModel::dismiss)
    if (showImportDialog) ImportResultDialog(importState) { showImportDialog = false; viewModel.resetImportState() }
}
