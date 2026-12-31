package com.workoutapp.presentation.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.workoutapp.domain.model.Set
import com.workoutapp.domain.model.Workout
import com.workoutapp.domain.model.WorkoutExercise
import com.workoutapp.domain.model.WorkoutFormat
import com.workoutapp.domain.model.WorkoutStatus
import com.workoutapp.domain.model.WorkoutType
import com.workoutapp.domain.repository.WorkoutRepository
import com.workoutapp.domain.usecase.GenerateConditioningWorkoutUseCase
import com.workoutapp.domain.usecase.GenerateConditioningWorkoutUseCase.Companion.AMRAP_DURATION_MINUTES
import com.workoutapp.domain.usecase.GenerateConditioningWorkoutUseCase.Companion.EMOM_DURATION_MINUTES
import com.workoutapp.domain.usecase.ProfileComputerUseCase
import com.workoutapp.data.database.HomeGymMovementCatalog
import com.workoutapp.data.sync.StravaSyncManager
import com.workoutapp.domain.repository.ExerciseRepository
import com.workoutapp.domain.usecase.RepPrescriber
import com.workoutapp.domain.usecase.StationSwap
import com.workoutapp.domain.usecase.WorkoutClock
import android.os.SystemClock
import android.util.Log
import com.workoutapp.domain.model.CompletedWorkoutSummary
import com.workoutapp.domain.usecase.FatigueAwareness
import java.util.Date
import java.util.concurrent.TimeUnit
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.UUID
import javax.inject.Inject

@HiltViewModel
class ConditioningWorkoutViewModel @Inject constructor(
    application: Application,
    savedStateHandle: SavedStateHandle,
    private val workoutRepository: WorkoutRepository,
    private val exerciseRepository: ExerciseRepository,
    private val generateConditioningWorkoutUseCase: GenerateConditioningWorkoutUseCase,
    private val profileComputerUseCase: ProfileComputerUseCase,
    private val stravaSyncManager: StravaSyncManager
) : AndroidViewModel(application) {

    private val gymId: Long? = savedStateHandle["gymId"]

    // Optional skip-button override. Null for the normal flow; populated when
    // the user taps "Skip" on the NextWorkoutCard and nav passes ?format=EMOM/AMRAP.
    private val formatOverride: WorkoutFormat? =
        savedStateHandle.get<String>("format")
            ?.takeIf { it.isNotBlank() }
            ?.let { runCatching { WorkoutFormat.valueOf(it) }.getOrNull() }

    private val _uiState = MutableStateFlow(ConditioningUiState())
    val uiState: StateFlow<ConditioningUiState> = _uiState.asStateFlow()

    private var currentWorkout: Workout? = null

    // Serialises every write of this workout. `closed` flips once it is completed or discarded,
    // and nothing is written after that.
    private val saveMutex = Mutex()
    private var closed = false

    private var clock = WorkoutClock()

    // Set the moment Begin is tapped. From then on the stations stay as they are.
    private var begun = false

    // Per-slot history of recent shuffle picks (keyed by WorkoutExercise.id) so
    // repeated taps on the same ↻ icon don't cycle the same few options.
    private val shuffleMemory: MutableMap<String, ArrayDeque<String>> = mutableMapOf()

    // One station change at a time, from picking the movement to saving it. A tap
    // that waits then judges the session limits against the updated stations. Taken before
    // saveMutex, never after: leaving must not wait for a slow shuffle.
    private val stationMutex = Mutex()

    init {
        generateWorkout()
    }

    private fun generateWorkout() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true)
            try {
                val id = gymId ?: error("gymId missing from SavedStateHandle")

                val generated = generateConditioningWorkoutUseCase(id, formatOverride)

                val workoutId = UUID.randomUUID().toString()
                val calendar = Calendar.getInstance().apply { time = effectiveNow() }

                val workout = Workout(
                    id = workoutId,
                    date = calendar.time,
                    type = WorkoutType.PULL,
                    status = WorkoutStatus.IN_PROGRESS,
                    gymId = id,
                    format = generated.format,
                    durationMinutes = generated.durationMinutes,
                    completedRounds = null,
                    exercises = run {
                        val sessionIds = generated.exercises.map { it.id }
                        generated.exercises.map { exercise ->
                            WorkoutExercise(
                                id = UUID.randomUUID().toString(),
                                workoutId = workoutId,
                                exercise = exercise,
                                sets = listOf(Set(reps = 0, weight = 0f, completed = true)),
                                prescription = RepPrescriber.prescribe(
                                    exerciseId = exercise.id,
                                    format = generated.format,
                                    sessionIds = sessionIds
                                )
                            )
                        }
                    }
                )

                // Under the lock, leaving either comes first and nothing is created, or comes later
                // and finds a finished row to delete. NonCancellable so that closing the screen
                // mid-write can't leave a row this view model doesn't know about.
                saveMutex.withLock {
                    if (closed) return@launch
                    withContext(NonCancellable) {
                        // An abandoned earlier draft goes only now, when there is a new one to replace it.
                        workoutRepository.getInProgressConditioningWorkout(id)?.let { workoutRepository.deleteWorkout(it.id) }
                        workoutRepository.createWorkoutWithExercises(workout)
                        currentWorkout = workout
                    }
                }

                val fatigueWarning = runCatching { computeFatigueWarning(workout.exercises) }.getOrNull()
                // runCatching swallows cancellation; if the screen is gone, clean up below instead.
                ensureActive()

                // A copy, so that leaving in the meantime is not undone.
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    format = generated.format,
                    durationMinutes = generated.durationMinutes,
                    exercises = workout.exercises,
                    coachNote = buildCoachNote(generated.format, workout.exercises),
                    fatigueWarning = fatigueWarning
                )
            } catch (e: Exception) {
                // A draft that never reached the screen must not stay behind.
                withContext(NonCancellable) { saveMutex.withLock { deleteDraft() } }
                if (e is CancellationException) throw e
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    error = e.message ?: "Failed to generate workout"
                )
            }
        }
    }

    private fun runTimer() {
        viewModelScope.launch {
            while (!_uiState.value.isCompleted && !_uiState.value.timeIsUp) {
                // Paused, the clock stands still and this only looks out for Resume.
                delay(if (_uiState.value.isPaused) 200 else clock.msToNextSecond(SystemClock.elapsedRealtime()))
                readClock()
            }
        }
    }

    /** Before anything that depends on the time: the last tick can be old when the app was away. */
    private fun readClock() {
        val planned = (_uiState.value.durationMinutes ?: 20) * 60
        _uiState.value = _uiState.value.copy(elapsedSeconds = clock.seconds(SystemClock.elapsedRealtime()).coerceAtMost(planned))
    }

    /** Only the first tap counts: a second clock would run at double speed. */
    fun beginWorkout() {
        if (begun || _uiState.value.isLoading || currentWorkout == null) return
        begun = true
        viewModelScope.launch {
            // A swap that is being stored right now is shown first, so the workout starts with what is stored.
            saveMutex.withLock {
                if (closed) return@launch
                clock = clock.resume(SystemClock.elapsedRealtime())
                _uiState.value = _uiState.value.copy(isPreview = false)
            }
            runTimer()
        }
    }

    /**
     * Stores changed stations and then shows them. False when they stay as they were: the workout
     * has begun or is closed, which can happen while the new ones are being picked, or storing failed.
     */
    private suspend fun changeStations(stations: List<WorkoutExercise>, store: suspend () -> Unit): Boolean =
        saveMutex.withLock {
            if (begun || closed) return false
            try {
                store()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("FortisLupus", "Could not store the changed stations", e)
                _uiState.value = _uiState.value.copy(message = CHANGE_FAILED_MESSAGE)
                return false
            }
            currentWorkout = currentWorkout?.copy(exercises = stations)
            _uiState.value = _uiState.value.copy(
                exercises = stations,
                coachNote = buildCoachNote(_uiState.value.format, stations)
            )
            true
        }

    fun shuffleExercise(exerciseId: String) {
        viewModelScope.launch {
            stationMutex.withLock {
                if (begun || closed) return@launch
                val index = _uiState.value.exercises.indexOfFirst { it.id == exerciseId }
                if (index < 0) return@launch
                val current = _uiState.value.exercises[index]
                val stations = _uiState.value.exercises.map {
                    HomeGymMovementCatalog.byId(it.exercise.id) ?: return@launch
                }
                val movement = stations[index]

                val byBucket = HomeGymMovementCatalog.byBucket()
                val pool = when {
                    movement.bucket == HomeGymMovementCatalog.Bucket.CORE ||
                        movement.bucket == HomeGymMovementCatalog.Bucket.CONDITIONING_BODYWEIGHT ->
                        (byBucket[HomeGymMovementCatalog.Bucket.CORE].orEmpty() +
                            byBucket[HomeGymMovementCatalog.Bucket.CONDITIONING_BODYWEIGHT].orEmpty())
                    else -> byBucket[movement.bucket].orEmpty()
                }

                val candidates = StationSwap.candidates(stations, index, pool, _uiState.value.format)

                if (com.workoutapp.BuildConfig.DEBUG) {
                    android.util.Log.d("FortisLupus",
                        "shuffle-conditioning pool=${pool.size} " +
                            "afterLimits=${candidates.size}")
                }

                if (candidates.isEmpty()) return@launch

                // Shuffle memory: bias away from recent picks for this slot so repeated
                // taps produce variety. Fall back to full candidate pool if memory
                // would empty it.
                val memory = shuffleMemory.getOrPut(exerciseId) { ArrayDeque() }
                val candidatesAfterMemory = candidates.filterNot { it.id in memory }
                val finalCandidates = if (candidatesAfterMemory.isNotEmpty()) candidatesAfterMemory else candidates

                val newMovement = finalCandidates.random()
                memory.addLast(newMovement.id)
                while (memory.size > SHUFFLE_MEMORY_WINDOW) memory.removeFirst()
                val newExercise = exerciseRepository.getExerciseById(newMovement.id) ?: return@launch

                val updatedSessionIds = _uiState.value.exercises.map {
                    if (it.id == exerciseId) newExercise.id else it.exercise.id
                }
                val prescription = RepPrescriber.prescribe(
                    exerciseId = newExercise.id,
                    format = _uiState.value.format,
                    sessionIds = updatedSessionIds
                )

                val replacement = current.copy(
                    exercise = newExercise,
                    sets = listOf(Set(reps = 0, weight = 0f, completed = true)),
                    prescription = prescription
                )

                val updatedExercises = _uiState.value.exercises.map {
                    if (it.id == exerciseId) replacement else it
                }
                // Update the existing row in-place (same ID, different exercise)
                changeStations(updatedExercises) { workoutRepository.updateWorkoutExercise(replacement) }
            }
        }
    }

    /**
     * Regenerate every station in the current workout. Reuses
     * [GenerateConditioningWorkoutUseCase] so every constraint (bucket
     * ordering, TRX cap, TRX adjacency, monthly dedup) matches
     * what the initial generator would produce. Preserves the workout id/date
     * so in-progress status, Strava sync queue keys, and history all stay
     * intact. Clears per-slot shuffle memory — stale memory from replaced
     * slots doesn't apply to fresh picks.
     */
    fun shuffleAllStations() {
        viewModelScope.launch {
            stationMutex.withLock {
                if (begun || closed) return@launch
                val workout = currentWorkout ?: return@launch
                val id = gymId ?: return@launch
                // Treat the current preview's movements as also cooldowned so the
                // generator can't hand back an identical station list after the
                // user confirms "Regenerate every station with fresh picks."
                // Falls back naturally (via cooled(...).ifEmpty { ... }) when the
                // combined exclusion would empty a bucket.
                val currentIds = workout.exercises.map { it.exercise.id }.toSet()
                val generated = runCatching {
                    generateConditioningWorkoutUseCase(id, workout.format, excludedIds = currentIds)
                }.getOrNull() ?: return@launch
                if (generated.exercises.isEmpty()) return@launch

                val sessionIds = generated.exercises.map { it.id }
                val newWorkoutExercises = generated.exercises.map { exercise ->
                    WorkoutExercise(
                        id = UUID.randomUUID().toString(),
                        workoutId = workout.id,
                        exercise = exercise,
                        sets = listOf(Set(reps = 0, weight = 0f, completed = true)),
                        prescription = RepPrescriber.prescribe(
                            exerciseId = exercise.id,
                            format = generated.format,
                            sessionIds = sessionIds
                        )
                    )
                }

                // Replace the exercises on the existing in-progress row so the
                // workout keeps the same UUID/date (Strava queue, history scan,
                // and in-progress restore all key on workout id).
                val changed = changeStations(newWorkoutExercises) {
                    workoutRepository.replaceExercisesForWorkout(workout.id, newWorkoutExercises)
                }
                if (changed) shuffleMemory.clear()
            }
        }
    }

    /** Nothing to pause once time is up, and pausing then would block logging the last round. */
    fun togglePause() {
        readClock()
        if (_uiState.value.timeIsUp) return
        val pause = !_uiState.value.isPaused
        val now = SystemClock.elapsedRealtime()
        clock = if (pause) clock.pause(now) else clock.resume(now)
        _uiState.value = _uiState.value.copy(isPaused = pause)
    }

    fun incrementRound() {
        if (_uiState.value.isPaused || _uiState.value.isSaving) return
        _uiState.value = _uiState.value.copy(rounds = _uiState.value.rounds + 1)
    }

    private fun buildCoachNote(format: WorkoutFormat, exercises: List<WorkoutExercise>): String {
        val exerciseNames = exercises.map { it.exercise.name }
        return when (format) {
            WorkoutFormat.EMOM -> {
                val duration = EMOM_DURATION_MINUTES
                val stations = exercises.size
                val rounds = duration / stations
                "Every minute on the minute for $duration minutes. " +
                    "$stations stations, $rounds rounds each. " +
                    "Work for 40-45 seconds, rest the remainder. " +
                    "Each station shifts the focus " +
                    "to spread the load across muscle groups and keep transitions smooth."
            }
            WorkoutFormat.AMRAP -> {
                val duration = AMRAP_DURATION_MINUTES
                "As many rounds as possible in $duration minutes. " +
                    "Cycle through all ${exercises.size} stations continuously. " +
                    "Start with ${exerciseNames.firstOrNull() ?: "cardio"} to elevate heart rate, " +
                    "then move through lower body, upper body, and a closer station. " +
                    "Pace yourself early — the goal is consistent output, not a fast start that fades."
            }
            else -> ""
        }
    }

    private fun effectiveNow(): Date {
        val prefs = getApplication<Application>().getSharedPreferences("debug_prefs", android.content.Context.MODE_PRIVATE)
        val dateOffset = prefs.getInt("date_offset", 0)
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, dateOffset)
        return cal.time
    }

    private suspend fun computeFatigueWarning(exercises: List<WorkoutExercise>): String? {
        if (exercises.isEmpty()) return null
        val now = effectiveNow()
        val since = Date(now.time - TimeUnit.HOURS.toMillis(FatigueAwareness.OVERLAP_WINDOW_HOURS))
        val recent = workoutRepository.getCompletedWorkoutSummariesSince(since)
        val plannedMuscles = exercises.flatMap { it.exercise.muscleGroups }.toSet()
        val warning = FatigueAwareness.checkMuscleOverlap(
            plannedMuscleGroups = plannedMuscles,
            recentWorkouts = recent,
            now = now
        )
        if (warning != null) {
            Log.d("FortisLupus", "Fatigue overlap (conditioning): $warning")
        }
        return warning
    }

    /** Call once [ConditioningUiState.message] has been shown. */
    fun messageShown() {
        _uiState.value = _uiState.value.copy(message = null)
    }

    /** Discards the workout and leaves. Does nothing once it is completed. */
    fun cancelWorkout() {
        messageShown()
        viewModelScope.launch {
            saveMutex.withLock {
                if (closed) return@withLock
                val state = _uiState.value
                val onScreen = !state.isLoading && state.error == null
                // A workout that never reached the screen can't be tried again there, so leaving wins.
                // The next start clears what is left of it.
                if (!deleteDraft() && onScreen) {
                    _uiState.value = _uiState.value.copy(message = DISCARD_FAILED_MESSAGE)
                    return@withLock
                }
                closed = true
                _uiState.value = _uiState.value.copy(isCompleted = true)
            }
        }
    }

    /**
     * Deletes the unfinished workout. False when it is still stored. Call with [saveMutex] held and
     * never once [closed]. Skips the delete use case: an unfinished workout is in neither the
     * training profile nor the Strava queue.
     */
    private suspend fun deleteDraft(): Boolean {
        val workout = currentWorkout ?: return true
        return try {
            workoutRepository.deleteWorkout(workout.id)
            currentWorkout = null
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("FortisLupus", "Could not delete the unfinished workout", e)
            false
        }
    }

    /** Saves the workout as it was when Finish was tapped. The clock keeps running, for when saving fails. */
    fun completeWorkout() {
        val workout = currentWorkout ?: return
        if (_uiState.value.isPreview || _uiState.value.isSaving) return
        readClock()
        val state = _uiState.value
        // An old message goes first, so the same failure again is shown for its full time.
        _uiState.value = state.copy(isSaving = true, message = null)
        val completed = workout.copy(
            status = WorkoutStatus.COMPLETED, completedRounds = state.finishedRounds, durationMinutes = state.minutesDone
        )

        viewModelScope.launch {
            saveMutex.withLock {
                if (closed) return@withLock
                try {
                    workoutRepository.saveWorkout(completed)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Not closed: the workout is still in progress and Finish can be tapped again.
                    Log.e("FortisLupus", "Could not complete the workout", e)
                    _uiState.value = _uiState.value.copy(isSaving = false, message = SAVE_FAILED_MESSAGE)
                    return@withLock
                }
                closed = true

                followUp("Training profile") { profileComputerUseCase.updateAfterWorkout(completed.id) }
                followUp("Strava queue") { stravaSyncManager.queueWorkout(completed.id) }
                _uiState.value = _uiState.value.copy(isCompleted = true)
            }
        }
    }

    /** The workout itself is saved by now, so a step that fails is logged and the rest still run. */
    private suspend fun followUp(step: String, action: suspend () -> Unit) {
        try {
            action()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("FortisLupus", "$step update failed after completing the workout", e)
        }
    }
}

data class ConditioningUiState(
    val isLoading: Boolean = false,
    val isPreview: Boolean = true,
    val isPaused: Boolean = false,
    val format: WorkoutFormat = WorkoutFormat.EMOM,
    val durationMinutes: Int? = null,
    val exercises: List<WorkoutExercise> = emptyList(),
    val coachNote: String = "",
    val elapsedSeconds: Int = 0,
    val rounds: Int = 0,
    val error: String? = null,
    /** From the tap on Finish until it is saved. Goes back to false only when saving failed. */
    val isSaving: Boolean = false,
    /** Completed or discarded: time to leave the screen. */
    val isCompleted: Boolean = false,
    val fatigueWarning: String? = null,
    /** Shown once, then cleared with messageShown(). */
    val message: String? = null
) {
    val timeIsUp: Boolean get() = elapsedSeconds >= (durationMinutes ?: 20) * 60

    /** The minutes that go to history and Strava: the time that really passed, to the nearest minute. */
    val minutesDone: Int get() = ((elapsedSeconds + 30) / 60).coerceAtLeast(1)

    /** The rounds that go to history. An EMOM counts the time that really passed, not the planned duration. */
    val finishedRounds: Int?
        get() = when (format) {
            WorkoutFormat.AMRAP -> rounds
            WorkoutFormat.EMOM -> if (exercises.isEmpty()) null else elapsedSeconds / 60 / exercises.size
            WorkoutFormat.STRENGTH -> null
        }
}

private const val SAVE_FAILED_MESSAGE = "Couldn't save your workout. Try again."
private const val DISCARD_FAILED_MESSAGE = "Couldn't discard your workout. Try again."
private const val CHANGE_FAILED_MESSAGE = "Couldn't change the stations. Try again."

// Matches strength side (dropped from 3 → 2 on 2026-04-20). Conditioning
// bucket pools are small by catalog design, so a smaller memory window
// leaves more effective picks after current-in-workout + TRX-cap +
// N=1-cooldown + memory filters stack up.
private const val SHUFFLE_MEMORY_WINDOW = 2
