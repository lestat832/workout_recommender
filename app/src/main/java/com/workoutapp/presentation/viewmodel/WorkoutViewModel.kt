package com.workoutapp.presentation.viewmodel

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.workoutapp.domain.model.*
import com.workoutapp.domain.model.Set as WorkoutSet
import com.workoutapp.domain.repository.GymRepository
import com.workoutapp.domain.repository.WorkoutRepository
import android.util.Log
import com.workoutapp.domain.usecase.BlockPeriodization
import com.workoutapp.domain.usecase.DeleteWorkoutUseCase
import com.workoutapp.domain.usecase.FatigueAwareness
import com.workoutapp.domain.usecase.FullBody
import com.workoutapp.domain.usecase.GenerateWorkoutUseCase
import com.workoutapp.domain.usecase.LiftSlot
import com.workoutapp.domain.usecase.ProfileComputerUseCase
import com.workoutapp.domain.usecase.RestTimer
import com.workoutapp.domain.usecase.SetFlow
import com.workoutapp.domain.usecase.SetPrefiller
import com.workoutapp.data.sync.StravaSyncManager
import com.workoutapp.domain.usecase.StrengthSetPrescriber
import com.workoutapp.domain.usecase.toWorkoutPrescription
import java.util.concurrent.TimeUnit
import com.workoutapp.domain.repository.TrainingProfileRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.*
import javax.inject.Inject
import kotlin.random.Random

@HiltViewModel
class WorkoutViewModel @Inject constructor(
    application: Application,
    savedStateHandle: SavedStateHandle,
    private val workoutRepository: WorkoutRepository,
    private val generateWorkoutUseCase: GenerateWorkoutUseCase,
    private val profileComputerUseCase: ProfileComputerUseCase,
    private val profileRepository: TrainingProfileRepository,
    private val stravaSyncManager: StravaSyncManager,
    private val deleteWorkoutUseCase: DeleteWorkoutUseCase,
    private val blockStateRepository: com.workoutapp.domain.repository.BlockStateRepository,
    private val gymRepository: GymRepository
) : AndroidViewModel(application) {

    private val gymId: Long? = savedStateHandle["gymId"]

    private val _uiState = MutableStateFlow(WorkoutUiState())
    val uiState: StateFlow<WorkoutUiState> = _uiState.asStateFlow()

    private var currentWorkout: Workout? = null

    // Known before the stored workout is read, so Discard works even when reading it fails.
    private var storedWorkoutId: String? = null
    private var blockState: BlockPeriodization.State? = null
    private var workoutStartTime: Long = System.currentTimeMillis()

    // Serialises every write of this workout. `closed` flips once the workout is completed,
    // saved or discarded, so a late autosave (the screen's ON_PAUSE fires as it leaves) can
    // not write the stale IN_PROGRESS copy back over the final state.
    private val saveMutex = Mutex()
    private var closed = false

    // True only once this workout's exercises have reached the UI state (restored or newly
    // generated). Until then the stored copy is the only complete one, so nothing may overwrite
    // it, and a restored one may not be deleted either: a Back press mid-restore, or a restore
    // that threw, must leave it alone.
    private var exercisesShown = false

    // True once this view model has stored a new workout, as opposed to restoring one. If it
    // never reaches the screen it is deleted, or the next start would resume it.
    private var createdHere = false

    // Per-slot history of recent shuffle picks. Keyed by WorkoutExercise.id (stable across
    // swaps after replaceExercise preserves the slot UUID). Used to bias the candidate pool
    // away from exercises that just cycled through so repeated taps actually vary.
    private val shuffleMemory: MutableMap<String, ArrayDeque<String>> = mutableMapOf()

    private val starting: Job = startWorkout()

    private fun startWorkout(): Job {
        return viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true)

            try {
                // Check for an existing IN_PROGRESS strength workout at this gym
                storedWorkoutId = gymId?.let { workoutRepository.getInProgressStrengthWorkoutId(it) }
                val existingWorkout = storedWorkoutId?.let { workoutRepository.getWorkoutById(it) }
                if (existingWorkout != null && existingWorkout.exercises.isNotEmpty()) {
                    currentWorkout = existingWorkout
                    workoutStartTime = existingWorkout.date.time
                    // The stored sets matter more than the plan around them, so they are shown without it.
                    val prescriptions = try {
                        blockState = blockStateOf(existingWorkout)
                        buildPrescriptions(existingWorkout.exercises)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e("FortisLupus", "Could not plan the restored workout", e)
                        blockState = null
                        emptyMap()
                    }
                    val restored = prefill(existingWorkout.exercises, prescriptions)
                    // Use "now" not existingWorkout.date: warning reflects current-moment
                    // recovery state, matching when the user is actually training.
                    val fatigueWarning = runCatching { computeFatigueWarning(existingWorkout.exercises) }.getOrNull()
                    currentWorkout = existingWorkout.copy(exercises = restored)
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        exercises = restored,
                        prescriptions = labelsFor(restored, prescriptions),
                        fatigueWarning = fatigueWarning,
                        restored = true
                    )
                    exercisesShown = true
                    return@launch
                }

                storedWorkoutId = null
                val generated = generateWorkoutUseCase(gymId)
                blockState = generated.blockState
                if (!FullBody.isComplete(generated.exercises) || !FullBody.hasCore(generated.exercises)) {
                    _uiState.value = _uiState.value.copy(isLoading = false, error = INCOMPLETE_MESSAGE)
                    return@launch
                }

                val workoutId = UUID.randomUUID().toString()

                val calendar = Calendar.getInstance().apply { time = effectiveNow() }

                val workout = Workout(
                    id = workoutId,
                    date = calendar.time,
                    // Nothing reads this for strength any more: titles come from the exercises. The column can't be empty.
                    type = WorkoutType.PULL,
                    status = WorkoutStatus.IN_PROGRESS,
                    gymId = gymId,
                    exercises = generated.exercises.map { exercise ->
                        WorkoutExercise(
                            id = UUID.randomUUID().toString(),
                            workoutId = workoutId,
                            exercise = exercise,
                            sets = emptyRow
                        )
                    }
                )

                // Persist the workout with its exercises in one transaction so the restore path
                // above can recover it even if the process is killed before the user interacts.
                // Under the lock, leaving either comes first and nothing is created, or comes
                // later and finds a finished row to delete. NonCancellable so that closing the
                // screen mid-write can't leave a row this view model doesn't know about.
                val created = saveMutex.withLock {
                    if (closed) return@withLock false
                    withContext(NonCancellable) {
                        workoutRepository.createWorkoutWithExercises(workout)
                        currentWorkout = workout
                        createdHere = true
                    }
                    true
                }
                if (!created) return@launch

                val prescriptions = buildPrescriptions(workout.exercises)
                val exercises = prefill(workout.exercises, prescriptions)
                val fatigueWarning = runCatching { computeFatigueWarning(workout.exercises) }.getOrNull()
                // runCatching swallows cancellation; if the screen is gone, clean up below instead.
                ensureActive()

                currentWorkout = workout.copy(exercises = exercises)
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    exercises = exercises,
                    prescriptions = prescriptions,
                    fatigueWarning = fatigueWarning
                )
                exercisesShown = true
            } catch (e: Exception) {
                withContext(NonCancellable) { saveMutex.withLock { deleteNewWorkout() } }
                if (e is CancellationException) throw e
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    error = e.message ?: "Failed to generate workout",
                    loadFailed = storedWorkoutId != null
                )
            }
        }
    }
    
    /**
     * Deletes the workout this view model created, for when it never reached the screen. Does
     * nothing for a restored one. Call with [saveMutex] held. Skips the delete use case: a
     * workout nobody saw is in neither the training profile nor the Strava queue.
     */
    private suspend fun deleteNewWorkout() {
        val workout = currentWorkout ?: return
        if (!createdHere) return
        withContext(NonCancellable) {
            try {
                workoutRepository.deleteWorkout(workout.id)
                currentWorkout = null
            } catch (e: Exception) {
                Log.w("FortisLupus", "Could not delete a workout that was never shown", e)
            }
        }
    }

    /**
     * The training block for a restored workout, worked out as GenerateWorkoutUseCase did on the day
     * it was made: its stored weights belong to that week, and it goes to history under that day.
     * With today's date, an old one would end an absence that the next workout still sees.
     */
    private suspend fun blockStateOf(workout: Workout): BlockPeriodization.State? {
        val id = gymId ?: return null
        val (start, number) = blockStateRepository.getState(id) ?: (workout.date to 1)
        val profiles = profileRepository.getExerciseProfiles(workout.exercises.map { it.exercise.id })
        return BlockPeriodization.computeState(
            blockStartDate = start,
            blockNumber = number,
            lastWorkoutDate = workoutRepository.getLastCompletedWorkoutByGym(id)?.date,
            plateauedExerciseCount = profiles.count { it.plateauFlag && it.exerciseId !in FullBody.CORE_IDS },
            now = workout.date
        )
    }

    private fun prefill(exercises: List<WorkoutExercise>, prescriptions: Map<String, WorkoutPrescription>) =
        exercises.map { ex ->
            prescriptions[ex.id]?.let { ex.copy(sets = SetPrefiller.prefill(ex.sets, it, ex.exercise.equipment)) } ?: ex
        }

    fun addSet(exerciseId: String) {
        val state = _uiState.value
        val exercises = state.exercises.map { exercise ->
            if (exercise.id == exerciseId) {
                exercise.copy(sets = exercise.sets + SetFlow.nextSet(exercise.sets) { state.typeOf(exerciseId, it) })
            } else {
                exercise
            }
        }
        _uiState.value = state.copy(exercises = exercises)
        autosaveProgress()
    }

    fun removeSet(exerciseId: String, setIndex: Int) {
        var mutated = false
        val exercises = _uiState.value.exercises.map { exercise ->
            if (exercise.id == exerciseId && exercise.sets.size > 1) {
                mutated = true
                exercise.copy(
                    sets = exercise.sets.filterIndexed { index, _ -> index != setIndex }
                )
            } else {
                exercise
            }
        }
        if (!mutated) return
        // Drop the matching plan row too, so the set labels stay aligned.
        val state = _uiState.value
        val prescriptions = state.prescriptions[exerciseId]?.let { p ->
            state.prescriptions + (exerciseId to p.copy(sets = p.sets.filterIndexed { i, _ -> i != setIndex }))
        } ?: state.prescriptions
        _uiState.value = state.copy(exercises = exercises, prescriptions = prescriptions, fixing = null)
        autosaveProgress()
    }

    /**
     * Runs on every key press, so it does not save. The next set action or ON_PAUSE does. Numbers
     * typed while fixing a finished set stay out of the set until [saveFix].
     */
    fun updateSet(exerciseId: String, setIndex: Int, reps: Int, weight: Float) {
        _uiState.value = _uiState.value.type(exerciseId, setIndex, reps, weight)
    }

    fun finishSet(exerciseId: String, index: Int) {
        val state = _uiState.value
        val exercise = state.exercises.firstOrNull { it.id == exerciseId } ?: return
        val set = exercise.sets.getOrNull(index) ?: return
        if (set.completed || set.reps < 1) return
        val type = state.typeOf(exerciseId, index)
        val finished = SetFlow.finish(exercise, index, type)
        _uiState.value = state.copy(
            exercises = state.exercises.map { if (it.id == exerciseId) finished else it },
            activeExerciseId = exerciseId,
            fixing = null,
            rest = SetFlow.restSeconds(finished.sets, index, type)?.let { RestTimer.start(it, SystemClock.elapsedRealtime()) }
        )
        autosaveProgress()
    }

    /** Opens a finished set for correction. It stays as it is until [saveFix], so leaving it half-fixed never loses it. */
    fun fixSet(exerciseId: String, index: Int) {
        _uiState.value = _uiState.value.fix(exerciseId, index)
    }

    fun saveFix() {
        _uiState.value = _uiState.value.saveFix()
        autosaveProgress()
    }

    fun undoSet(exerciseId: String, index: Int) {
        _uiState.value = _uiState.value.undoSet(exerciseId, index)
        autosaveProgress()
    }

    fun openExercise(exerciseId: String) {
        _uiState.value = _uiState.value.open(exerciseId)
    }

    fun adjustRest(deltaMs: Long) {
        _uiState.value = _uiState.value.copy(rest = _uiState.value.rest?.adjust(deltaMs, SystemClock.elapsedRealtime()))
    }

    fun endRest() {
        _uiState.value = _uiState.value.copy(rest = null)
    }

    /** Call once [WorkoutUiState.message] has been shown. */
    fun messageShown() {
        _uiState.value = _uiState.value.copy(message = null)
    }

    /**
     * Phase 4a: record user-reported reps-in-reserve for a strength exercise.
     * Pass null to clear a previously-selected value.
     */
    fun setRir(exerciseId: String, rir: Int?) {
        require(rir == null || rir in 0..5) { "RIR must be null or 0..5" }
        val exercises = _uiState.value.exercises.map { exercise ->
            if (exercise.id == exerciseId) exercise.copy(rir = rir) else exercise
        }
        _uiState.value = _uiState.value.copy(exercises = exercises)
        autosaveProgress()
    }

    fun shuffleExercise(exerciseId: String) {
        viewModelScope.launch {
            val workout = currentWorkout ?: return@launch
            val currentExercise = _uiState.value.exercises.find { it.id == exerciseId } ?: return@launch
            val (options, recentExerciseIds) = try {
                val gym = workout.gymId?.let { gymRepository.getGymById(it) } ?: gymRepository.getDefaultGym()
                FullBody.swapOptions(currentExercise.exercise, generateWorkoutUseCase.pool(gym)) to workoutRepository.getExerciseIdsFromLastWeek()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("FortisLupus", "Could not swap the exercise", e)
                _uiState.value = _uiState.value.copy(message = SWAP_FAILED_MESSAGE)
                return@launch
            }
            // Read only now: another swap may have picked one of these while the candidates were loading.
            val taken = getCurrentExerciseIds()
            val similar = options.filter { it.id !in taken }

            // Softened cooldown: prefer non-recent, fall back to full similar pool when
            // too few candidates. Keeps variety without forcing a hard 7-day wall.
            val preferred = similar.filter { it.id !in recentExerciseIds }
            val poolBeforeMemory = if (preferred.size >= 5) preferred else similar

            // Shuffle memory: avoid repeating recent picks for this slot so variety
            // emerges across consecutive taps on the same ↻ icon. Fall back to the
            // full pool when memory would empty it — better to repeat than return nothing.
            val memory = shuffleMemory.getOrPut(exerciseId) { ArrayDeque() }
            val poolAfterMemory = poolBeforeMemory.filterNot { it.id in memory }
            val pool = poolAfterMemory.ifEmpty { poolBeforeMemory }

            if (com.workoutapp.BuildConfig.DEBUG) {
                android.util.Log.d("FortisLupus",
                    "shuffle-strength gym=${workout.gymId} similar=${similar.size} " +
                        "afterCooldown=${preferred.size} poolBeforeMemory=${poolBeforeMemory.size} " +
                        "poolAfterMemory=${poolAfterMemory.size}")
            }

            // The slot may have been removed or replaced while the candidates were loading, or the
            // user may have finished a set in it, which a swap would clear without asking.
            val slot = _uiState.value.exercises.firstOrNull { it.id == exerciseId } ?: return@launch
            // A second tap that lands after another swap is dropped: it was meant for the old exercise.
            if (slot.exercise.id != currentExercise.exercise.id) return@launch
            if (SetFlow.gainedFinishedSet(before = currentExercise.sets, now = slot.sets)) return@launch
            if (pool.isEmpty()) {
                _uiState.value = _uiState.value.copy(message = NOTHING_TO_SWAP_MESSAGE)
                return@launch
            }
            val picked = pool.random()
            memory.addLast(picked.id)
            while (memory.size > SHUFFLE_MEMORY_WINDOW) memory.removeFirst()
            _uiState.value = _uiState.value.swapped(exerciseId, picked)
            // Only this slot gets a new plan. The others keep theirs, whose rows may have been
            // removed along with a set.
            fillFromPlan(exerciseId, picked.id)
        }
    }

    /**
     * Replaces the press, the pull and the leg exercise, and anything added by hand, with new main
     * lifts. The core rows stay as they are. Reuses GenerateWorkoutUseCase, so the new ones are picked
     * the way a new workout picks them. Keeps the same workout id/type/date so in-progress restore,
     * history, and block-periodization state are unaffected.
     * Building it takes a moment, and what the user finishes in that time wins over the shuffle.
     */
    fun shuffleAllExercises() {
        val confirmed = _uiState.value.exercises
        viewModelScope.launch {
            val workout = currentWorkout ?: return@launch
            val generated = try {
                generateWorkoutUseCase(gymId = workout.gymId, avoid = confirmed.map { it.exercise.id }.toSet())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("FortisLupus", "Could not shuffle the workout", e)
                _uiState.value = _uiState.value.copy(message = SHUFFLE_FAILED_MESSAGE)
                return@launch
            }
            if (!FullBody.isComplete(generated.exercises)) {
                _uiState.value = _uiState.value.copy(message = SHUFFLE_FAILED_MESSAGE)
                return@launch
            }

            val newWorkoutExercises = generated.exercises.filter { FullBody.slotOf(it) != LiftSlot.CORE }.map { exercise ->
                WorkoutExercise(
                    id = UUID.randomUUID().toString(),
                    workoutId = workout.id,
                    exercise = exercise,
                    sets = emptyRow
                )
            }
            val prescriptions = planOrNothing(newWorkoutExercises)
            val exercises = prefill(newWorkoutExercises, prescriptions)
            if (SetFlow.changedSince(confirmed, _uiState.value.exercises)) {
                _uiState.value = _uiState.value.copy(message = SHUFFLE_CANCELLED_MESSAGE)
                return@launch
            }
            // Nothing suspends from the check above to here, so the core rows are the ones on screen.
            val shuffled = _uiState.value.shuffledWith(exercises, prescriptions)
            _uiState.value = shuffled
            currentWorkout = workout.copy(exercises = shuffled.exercises)
            autosaveProgress()
        }
    }

    /** Plans an exercise that is already on screen. Its row can be used, removed or swapped before the plan is there. */
    private suspend fun fillFromPlan(slotId: String, pickedId: String) {
        val plan = planOrNothing(_uiState.value.exercises)[slotId]
        val filled = _uiState.value.withPlan(slotId, pickedId, plan) ?: return
        _uiState.value = filled
        currentWorkout = currentWorkout?.copy(exercises = filled.exercises)
        autosaveProgress()
    }

    fun removeExercise(exerciseId: String) {
        val exercises = _uiState.value.exercises.filter { it.id != exerciseId }
        val state = _uiState.value
        _uiState.value = state.copy(exercises = exercises, fixing = state.fixWithout(exerciseId), rest = state.restWithout(exerciseId))
        autosaveProgress()
    }
    
    fun addExerciseToWorkout(exercise: Exercise) {
        viewModelScope.launch {
            // After Android restarted the app on the Add exercise screen, the workout is still loading.
            starting.join()
            if (!exercisesShown) return@launch
            val workoutId = currentWorkout?.id ?: return@launch

            val newWorkoutExercise = WorkoutExercise(
                id = UUID.randomUUID().toString(),
                workoutId = workoutId,
                exercise = exercise,
                sets = emptyRow
            )
            // Shown and stored before it is planned, so saving right after the pick can't lose it.
            val state = _uiState.value
            _uiState.value = state.copy(exercises = state.exercises + newWorkoutExercise)
            autosaveProgress()
            fillFromPlan(newWorkoutExercise.id, exercise.id)
        }
    }

    /** For changes to a workout that is already open. Without a plan the exercise can still be filled in by hand. */
    private suspend fun planOrNothing(exercises: List<WorkoutExercise>): Map<String, WorkoutPrescription> = try {
        buildPrescriptions(exercises)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e("FortisLupus", "Could not plan the changed workout", e)
        emptyMap()
    }

    /**
     * For each exercise in the freshly generated workout, try the profile-aware
     * prescriber first (per-set weights based on loading pattern). Falls back to
     * the legacy history-based prescriber for exercises without a profile.
     * Back raises and sit ups are the same every time.
     */
    private suspend fun buildPrescriptions(
        exercises: List<WorkoutExercise>
    ): Map<String, WorkoutPrescription> {
        if (exercises.isEmpty()) return emptyMap()

        // Load profiles for all exercises in this workout
        val exerciseIds = exercises.map { it.exercise.id }
        val profiles = profileRepository.getExerciseProfiles(exerciseIds)
            .associateBy { it.exerciseId }

        // Fallback: load history for exercises without profiles
        val needsHistory = exercises.filter { profiles[it.exercise.id]?.strengthSessionCount ?: 0 < 2 }
        val fullCandidates = if (needsHistory.isNotEmpty()) {
            val completed = workoutRepository
                .getWorkoutsByStatus(WorkoutStatus.COMPLETED)
                .firstOrNull()
                .orEmpty()
            completed.take(HISTORY_LOOKBACK_WORKOUTS).mapNotNull {
                workoutRepository.getWorkoutById(it.id)
            }
        } else emptyList()

        val positions = FullBody.positions(exercises.map { it.exercise })
        return exercises.mapIndexed { index, workoutExercise ->
            FullBody.corePlan(workoutExercise.exercise.id)?.let { return@mapIndexed workoutExercise.id to it }
            val profile = profiles[workoutExercise.exercise.id]

            val prescription = if (profile != null && profile.strengthSessionCount >= 2) {
                // Profile-aware: per-set prescriptions with loading pattern
                StrengthSetPrescriber.prescribeFromProfile(
                    positionInWorkout = positions[index],
                    profile = profile,
                    equipment = workoutExercise.exercise.equipment,
                    weekInBlock = blockState?.weekInBlock ?: 1,
                    isDeloadWeek = blockState?.isDeloadWeek ?: false
                )
            } else {
                // Fallback: legacy history-based
                val targetId = workoutExercise.exercise.id
                val history = fullCandidates
                    .mapNotNull { w -> w.exercises.firstOrNull { it.exercise.id == targetId } }
                    .take(2)
                val legacy = StrengthSetPrescriber.prescribe(
                    positionInWorkout = positions[index],
                    history = history,
                    equipment = workoutExercise.exercise.equipment,
                    progressionRate = profiles[workoutExercise.exercise.id]?.progressionRateLbPerMonth,
                    weekInBlock = blockState?.weekInBlock ?: 1,
                    isDeloadWeek = blockState?.isDeloadWeek ?: false
                )
                // Wrap legacy prescription into WorkoutPrescription
                legacy.toWorkoutPrescription()
            }

            workoutExercise.id to prescription
        }.toMap()
    }

    fun getCurrentWorkoutType(): WorkoutType? {
        return currentWorkout?.type
    }
    
    fun getCurrentExerciseIds(): List<String> {
        return _uiState.value.exercises.map { it.exercise.id }
    }
    
    /**
     * Leaves without saving. [discard] is the user's explicit choice in the Leave dialog, and only
     * then is a stored workout that never loaded deleted. A plain Back leaves that one alone.
     */
    fun cancelWorkout(discard: Boolean = false) {
        viewModelScope.launch {
            saveMutex.withLock {
                if (closed) return@withLock
                if (exercisesShown || discard) {
                    val id = currentWorkout?.id ?: storedWorkoutId
                    if (id != null && !deleteStored(id)) {
                        // Not closed: the workout stays open and leaving can be tried again.
                        _uiState.value = _uiState.value.copy(message = DISCARD_FAILED_MESSAGE)
                        return@withLock
                    }
                } else {
                    deleteNewWorkout()
                }
                closed = true
                _uiState.value = _uiState.value.copy(isCompleted = true)
            }
        }
    }
    
    /** False when the workout is still stored. Deleting also updates the training profile, which can fail on its own. */
    private suspend fun deleteStored(id: String): Boolean = try {
        deleteWorkoutUseCase(id)
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e("FortisLupus", "Could not discard the workout cleanly", e)
        isGone(id)
    }

    private suspend fun isGone(id: String): Boolean = try {
        workoutRepository.getWorkoutById(id) == null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // It is there but can't be read, or the database is failing. Neither means it is gone.
        Log.e("FortisLupus", "Could not check for the workout", e)
        false
    }

    fun saveWorkoutProgress() {
        val shownWhenTapped = exercisesShown
        viewModelScope.launch {
            saveMutex.withLock {
                if (closed) return@withLock
                val workout = currentWorkout
                val state = _uiState.value
                if (workout == null || !shownWhenTapped || state.isLoading || state.exercises.isEmpty()) {
                    // Nothing trustworthy to write: leave the screen and keep the stored copy,
                    // unless it is a new workout the user had not seen yet.
                    if (!shownWhenTapped) deleteNewWorkout()
                    closed = true
                    _uiState.value = state.copy(isCompleted = true)
                    return@withLock
                }
                try {
                    workoutRepository.saveWorkout(
                        workout.copy(
                            status = WorkoutStatus.INCOMPLETE,
                            exercises = SetFlow.keepReserve(state.exercises)
                        )
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Not closed: the workout stays open and saving can be tried again.
                    Log.e("FortisLupus", "Could not save the workout", e)
                    _uiState.value = _uiState.value.copy(message = SAVE_FAILED_MESSAGE)
                    return@withLock
                }
                closed = true

                _uiState.value = _uiState.value.copy(isCompleted = true)
            }
        }
    }

    /**
     * Silent persistence for lifecycle pauses (app backgrounded). Writes current
     * exercises + sets to Room but preserves WorkoutStatus.IN_PROGRESS so the
     * restore path at startWorkout() can recover this workout on relaunch.
     *
     * Diverges from saveWorkoutProgress() in two critical ways:
     *   - Does NOT flip status to INCOMPLETE (that would break IN_PROGRESS restore)
     *   - Does NOT set isCompleted = true (that would navigate away from screen)
     * A failure is only logged: the user did not ask for this save.
     */
    fun autosaveProgress() {
        viewModelScope.launch {
            saveMutex.withLock {
                if (closed || !exercisesShown) return@withLock
                val workout = currentWorkout ?: return@withLock
                val state = _uiState.value
                if (state.isLoading || state.exercises.isEmpty()) return@withLock
                try {
                    workoutRepository.saveWorkout(workout.copy(exercises = SetFlow.keepReserve(state.exercises)))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e("FortisLupus", "Autosave failed", e)
                }
            }
        }
    }

    /**
     * "Effective now" Date that respects the debug date-offset preference, matching
     * the offset already applied to workout creation dates in startWorkout().
     */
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
        val since = Date(now.time - TimeUnit.HOURS.toMillis(FatigueAwareness.STRENGTH_OVERLAP_WINDOW_HOURS))
        val recent = workoutRepository.getCompletedWorkoutSummariesSince(since)
        val plannedMuscles = exercises.flatMap { it.exercise.muscleGroups }.toSet()
        val warning = FatigueAwareness.checkMuscleOverlap(
            plannedMuscleGroups = plannedMuscles,
            recentWorkouts = recent,
            now = now,
            windowHours = FatigueAwareness.STRENGTH_OVERLAP_WINDOW_HOURS
        )
        if (warning != null) {
            Log.d("FortisLupus", "Fatigue overlap (strength): $warning")
        }
        return warning
    }

    /**
     * Saves the workout as it was when Complete was tapped. The screen stays editable while this
     * waits for the lock, so later edits must not reach the finished workout.
     */
    fun completeWorkout() {
        if (!exercisesShown) return
        val workout = currentWorkout ?: return
        // Every exercise left here has a finished set, so its reps-in-reserve answer stays.
        val exercisesToPersist = SetFlow.forHistory(_uiState.value.exercises)
        if (exercisesToPersist.isEmpty()) return

        viewModelScope.launch {
            saveMutex.withLock {
                if (closed) return@withLock

                // Compute session duration from start time
                val durationMin = ((System.currentTimeMillis() - workoutStartTime) / 60000).toInt()
                val completedWorkout = workout.copy(
                    status = WorkoutStatus.COMPLETED,
                    exercises = exercisesToPersist,
                    durationMinutes = durationMin
                )
                try {
                    workoutRepository.saveWorkout(completedWorkout)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Not closed: the workout is still in progress and Complete can be tapped again.
                    Log.e("FortisLupus", "Could not complete the workout", e)
                    _uiState.value = _uiState.value.copy(message = SAVE_FAILED_MESSAGE)
                    return@withLock
                }
                closed = true

                updateAfterCompletion(completedWorkout)
                _uiState.value = _uiState.value.copy(isCompleted = true, rest = null)
            }
        }
    }

    /** The workout itself is saved by now, so a step that fails is logged and the rest still run. */
    private suspend fun updateAfterCompletion(completedWorkout: Workout) {
        followUp("Training profile") { profileComputerUseCase.updateAfterWorkout(completedWorkout.id) }
        followUp("Strava queue") { stravaSyncManager.queueWorkout(completedWorkout.id) }
        followUp("Training block") { updateBlock(completedWorkout) }
    }

    private suspend fun followUp(step: String, action: suspend () -> Unit) {
        try {
            action()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("FortisLupus", "$step update failed after completing the workout", e)
        }
    }

    private suspend fun updateBlock(completedWorkout: Workout) {
        gymId?.let { gId ->
            val existing = blockStateRepository.getState(gId)
            val absenceReason = BlockPeriodization.DeloadReason.EXTENDED_ABSENCE
            when {
                // First-ever workout: initialize block 1 starting today
                existing == null -> {
                    blockStateRepository.setState(gId, completedWorkout.date, 1)
                }
                // Returning from extended absence: reset with incremented block number
                blockState?.deloadReason == absenceReason -> {
                    val newNumber = existing.second + 1
                    blockStateRepository.setState(gId, completedWorkout.date, newNumber)
                }
                // Completed scheduled or plateau week-4 deload: advance to next block
                blockState?.weekInBlock == 4 -> {
                    blockStateRepository.advanceBlock(gId)
                }
            }
        }
    }
}

/** A finished set being corrected. [draft] is what the screen shows, and only saving puts it in the set. */
data class SetFix(val exerciseId: String, val index: Int, val draft: WorkoutSet)

data class WorkoutUiState(
    val isLoading: Boolean = false,
    val exercises: List<WorkoutExercise> = emptyList(),
    val prescriptions: Map<String, WorkoutPrescription> = emptyMap(),
    val error: String? = null,
    val isCompleted: Boolean = false,
    val fatigueWarning: String? = null,
    val activeExerciseId: String? = null,
    val rest: RestTimer? = null,
    val edited: Boolean = false,
    val restored: Boolean = false,
    val fixing: SetFix? = null,
    /** A stored workout exists but could not be opened. Discard is the only way past it. */
    val loadFailed: Boolean = false,
    /** Shown once, then cleared with messageShown(). */
    val message: String? = null
) {
    // Prefilled rows are not progress. Only finished sets or the user's own edits are worth a prompt.
    // A workout from storage always counts: earlier edits cannot be told apart from defaults.
    val hasLoggedSets: Boolean get() = edited || restored || exercises.any { we -> we.sets.any { it.completed } }

    val activeExercise: WorkoutExercise?
        get() = exercises.firstOrNull { it.id == activeExerciseId }
            ?: exercises.firstOrNull { we -> we.sets.any { !it.completed } }
            ?: exercises.lastOrNull()

    /** The set being fixed, otherwise the first unfinished one, otherwise -1. */
    val currentSetIndex: Int
        get() {
            val sets = activeExercise?.sets ?: return -1
            return activeFix?.index ?: SetFlow.currentIndex(sets)
        }

    private val activeFix: SetFix?
        get() = fixing?.takeIf { it.exerciseId == activeExercise?.id && activeExercise?.sets?.getOrNull(it.index)?.completed == true }

    /** The current set with its numbers as typed so far. Null when every set is finished. */
    val shownSet: WorkoutSet? get() = activeFix?.draft ?: activeExercise?.sets?.getOrNull(currentSetIndex)

    /** A finished set goes to history as it is, so a fix can't take away its reps or its needed weight. */
    val canSaveFix: Boolean
        get() {
            val fix = activeFix ?: return false
            val exercise = activeExercise ?: return false
            return SetFlow.canChange(exercise.sets[fix.index], exercise.exercise.equipment, fix.draft.reps, fix.draft.weight)
        }

    fun fix(exerciseId: String, index: Int): WorkoutUiState {
        val set = setAt(exerciseId, index)
        return copy(activeExerciseId = exerciseId, fixing = set?.let { SetFix(exerciseId, index, it) })
    }

    /** Opening an exercise also leaves a set that is being fixed, with its old numbers. */
    fun open(exerciseId: String) = copy(activeExerciseId = exerciseId, fixing = null)

    fun type(exerciseId: String, index: Int, reps: Int, weight: Float): WorkoutUiState {
        val set = setAt(exerciseId, index) ?: return this
        if (!set.completed) return withSet(exerciseId, index, set.copy(reps = reps, weight = weight)).copy(edited = true)
        val fix = fixing?.takeIf { it.exerciseId == exerciseId && it.index == index } ?: return this
        return copy(fixing = fix.copy(draft = set.copy(reps = reps, weight = weight)))
    }

    fun saveFix(): WorkoutUiState {
        val fix = fixing?.takeIf { canSaveFix } ?: return this
        return withSet(fix.exerciseId, fix.index, fix.draft).copy(fixing = null)
    }

    /** For a set that was finished by mistake. The reserve answer may have been about it, so that goes too. */
    fun undoSet(exerciseId: String, index: Int): WorkoutUiState {
        val set = setAt(exerciseId, index)?.takeIf { it.completed } ?: return this
        val open = withSet(exerciseId, index, set.copy(completed = false))
        return open.copy(
            exercises = open.exercises.map { if (it.id == exerciseId) it.copy(rir = null) else it },
            activeExerciseId = exerciseId, fixing = null, rest = null, edited = true
        )
    }

    /**
     * Puts another exercise in the slot. The slot keeps its id, so that recent picks stay with it, but
     * the plan and the reserve answer were about the old exercise. They go in the same step, or its
     * weight would be shown for the new one. The row stays empty until [withPlan].
     */
    fun swapped(slotId: String, exercise: Exercise) = copy(
        exercises = exercises.map {
            if (it.id == slotId) it.copy(exercise = exercise, sets = emptyRow, rir = null, prescription = null) else it
        },
        prescriptions = prescriptions - slotId, fixing = fixWithout(slotId), rest = restWithout(slotId)
    )

    /**
     * Fills a new exercise's row once its plan is there. Null when the plan came too late: the slot was
     * swapped again or is gone. A row that was typed in or finished by then stays, and without the plan,
     * whose labels are for other rows.
     */
    fun withPlan(slotId: String, pickedId: String, plan: WorkoutPrescription?): WorkoutUiState? {
        val filled = SetPrefiller.fillSwapped(exercises, slotId, pickedId, plan) ?: return null
        if (plan == null || exercises.none { it.id == slotId && SetPrefiller.isUntouched(it.sets) }) return this
        return copy(exercises = filled, prescriptions = prescriptions + (slotId to plan))
    }

    fun fixWithout(exerciseId: String): SetFix? = fixing?.takeIf { it.exerciseId != exerciseId }

    private fun setAt(exerciseId: String, index: Int): WorkoutSet? = exercises.firstOrNull { it.id == exerciseId }?.sets?.getOrNull(index)

    private fun withSet(exerciseId: String, index: Int, set: WorkoutSet) = copy(
        exercises = exercises.map { ex ->
            if (ex.id == exerciseId) ex.copy(sets = ex.sets.mapIndexed { i, old -> if (i == index) set else old }) else ex
        }
    )

    /** The rest belongs to the active exercise, so it ends when that one is removed or swapped. */
    fun restWithout(exerciseId: String): RestTimer? = rest.takeIf { activeExercise?.id != exerciseId }

    fun typeOf(exerciseId: String, index: Int): SetType =
        prescriptions[exerciseId]?.sets?.getOrNull(index)?.setType ?: SetType.WORKING
}

/**
 * The plans for a workout from storage. Removing a set also removes its label, but only the sets are
 * stored. With fewer sets than planned nobody knows which labels are left, so all count as working sets.
 */
fun labelsFor(stored: List<WorkoutExercise>, plans: Map<String, WorkoutPrescription>): Map<String, WorkoutPrescription> {
    val rows = stored.associate { it.id to it.sets.size }
    return plans.mapValues { (id, plan) -> if ((rows[id] ?: 0) < plan.sets.size) plan.copy(sets = emptyList()) else plan }
}

/**
 * New main lifts, and the core rows as they are now, with their sets and plans. Core that was removed
 * stays removed. While a core row is kept, so is the reason for Back to ask. A correction in a core
 * row stays open, and its exercise with it: opening another one would drop what was typed.
 */
fun WorkoutUiState.shuffledWith(fresh: List<WorkoutExercise>, plans: Map<String, WorkoutPrescription>): WorkoutUiState {
    val kept = exercises.filter { FullBody.slotOf(it.exercise) == LiftSlot.CORE }
    val fix = fixing?.takeIf { f -> kept.any { it.id == f.exerciseId } }
    return copy(
        exercises = fresh.filter { FullBody.slotOf(it.exercise) != LiftSlot.CORE } + kept,
        prescriptions = plans + prescriptions.filterKeys { id -> kept.any { it.id == id } },
        activeExerciseId = fix?.exerciseId, rest = null, fixing = fix,
        edited = edited && kept.isNotEmpty(), restored = restored && kept.isNotEmpty()
    )
}

private val emptyRow = listOf(WorkoutSet(reps = 0, weight = 0f))

private const val INCOMPLETE_MESSAGE =
    "Couldn't put a full body workout together for this gym. If the app was just installed, wait a minute and try again."
private const val SAVE_FAILED_MESSAGE = "Couldn't save your workout. Try again."
private const val SHUFFLE_CANCELLED_MESSAGE = "Shuffle cancelled because the workout changed."
private const val SHUFFLE_FAILED_MESSAGE = "Couldn't shuffle the workout. Try again."
private const val SWAP_FAILED_MESSAGE = "Couldn't swap the exercise. Try again."
private const val NOTHING_TO_SWAP_MESSAGE = "No other exercise to swap to."
private const val DISCARD_FAILED_MESSAGE = "Couldn't discard your workout. Try again."

// Number of most-recent completed workouts to scan when building the
// per-exercise history window. Over-fetch beyond the 2-session minimum so
// sessions that didn't include a given exercise don't starve the lookup.
private const val HISTORY_LOOKBACK_WORKOUTS = 20

// Dropped from 3 → 2 on 2026-04-20. After equipment + muscle-overlap +
// 7-day cooldown filtering, the "similar" pool can be 5-6 exercises; a
// smaller memory window leaves more effective picks so repeated shuffle
// taps feel varied instead of cycling through the same 2-3 exercises.
private const val SHUFFLE_MEMORY_WINDOW = 2
