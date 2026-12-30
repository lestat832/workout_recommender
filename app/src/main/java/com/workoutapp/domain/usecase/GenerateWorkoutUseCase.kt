package com.workoutapp.domain.usecase

import com.workoutapp.data.database.LmuLegCatalog
import com.workoutapp.domain.model.EquipmentType
import com.workoutapp.domain.model.ExerciseCategory
import com.workoutapp.domain.model.GeneratedWorkout
import com.workoutapp.domain.model.MuscleGroup
import com.workoutapp.domain.model.WorkoutType
import com.workoutapp.domain.model.Exercise
import com.workoutapp.domain.repository.ExerciseRepository
import com.workoutapp.domain.repository.GymRepository
import com.workoutapp.domain.repository.TrainingProfileRepository
import com.workoutapp.domain.repository.WorkoutRepository
import android.util.Log
import java.util.Calendar
import java.util.Date
import javax.inject.Inject

private const val TAG = "FortisLupus"

class GenerateWorkoutUseCase @Inject constructor(
    private val exerciseRepository: ExerciseRepository,
    private val workoutRepository: WorkoutRepository,
    private val gymRepository: GymRepository,
    private val profileRepository: TrainingProfileRepository,
    private val blockStateRepository: com.workoutapp.domain.repository.BlockStateRepository
) {
    suspend operator fun invoke(
        gymId: Long? = null,
        typeOverride: WorkoutType? = null
    ): GeneratedWorkout {
        // Load the target gym for equipment filtering. If a gymId is provided
        // use it directly; otherwise fall back to the default gym to preserve
        // pre-Phase-1 callers.
        val gym = gymId?.let { gymRepository.getGymById(it) } ?: gymRepository.getDefaultGym()

        // Skip-button flow: when the caller forces a type (user tapped skip on
        // the NextWorkoutCard), bypass the week-reset + alternation resolver.
        // Override applies to this session only; next completion recomputes.
        val workoutType = typeOverride ?: resolveType(gymId)

        // Freshness-weighted selection: track when each exercise was last performed
        // instead of hard 7-day exclusion.
        val lastPerformedDates = workoutRepository.getExerciseLastPerformedDates()
        Log.d(TAG, "Freshness: tracking ${lastPerformedDates.size} exercise last-performed dates")

        // Filter by ExerciseCategory (Phase 0 taxonomy) instead of the legacy
        // Exercise.category: WorkoutType field. PULL pulls from STRENGTH_PULL
        // union STRENGTH_LEGS so quads/calves/glutes finally surface on pull
        // day; they were miscategorized as PUSH in the legacy field.
        val categories = categoriesFor(workoutType)
        val availableExercises = exerciseRepository.getUserActiveExercisesByCategories(categories)
            .filter { exercise ->
                gym?.let { g ->
                    EquipmentType.canPerformExercise(exercise.equipment, g.equipmentList)
                } ?: true
            }

        val exercisesByMuscle = availableExercises
            .groupBy { it.muscleGroups.firstOrNull() ?: MuscleGroup.CHEST }

        data class SlotSpec(
            val label: String,
            val candidates: List<Exercise>
        )

        val isRegularStrengthGym =
            gym != null &&
                gym.workoutStyle == com.workoutapp.domain.model.GymWorkoutStyle.STRENGTH &&
                !gym.name.equals("Home Gym", ignoreCase = true)

        val slotSpecs = when {
            workoutType == WorkoutType.PUSH && isRegularStrengthGym -> listOf(
                SlotSpec(
                    "PUSH_ANCHOR",
                    (exercisesByMuscle[MuscleGroup.CHEST].orEmpty() +
                        exercisesByMuscle[MuscleGroup.SHOULDER].orEmpty())
                        .distinctBy { it.id }
                ),
                SlotSpec(
                    "SHOULDER_TRICEP",
                    (exercisesByMuscle[MuscleGroup.SHOULDER].orEmpty() +
                        exercisesByMuscle[MuscleGroup.TRICEP].orEmpty())
                        .distinctBy { it.id }
                ),
                SlotSpec("PUSH_FINISHER", availableExercises)
            )

            workoutType == WorkoutType.PUSH -> listOf(
                SlotSpec("CHEST", exercisesByMuscle[MuscleGroup.CHEST].orEmpty()),
                SlotSpec("SHOULDER", exercisesByMuscle[MuscleGroup.SHOULDER].orEmpty()),
                SlotSpec("TRICEP", exercisesByMuscle[MuscleGroup.TRICEP].orEmpty())
            )

            isRegularStrengthGym -> listOf(
                SlotSpec(
                    "PULL_ANCHOR",
                    (exercisesByMuscle[MuscleGroup.LEGS].orEmpty() +
                        exercisesByMuscle[MuscleGroup.BACK].orEmpty())
                        .distinctBy { it.id }
                ),
                SlotSpec("BACK", exercisesByMuscle[MuscleGroup.BACK].orEmpty()),
                SlotSpec(
                    "PULL_FINISHER",
                    availableExercises
                )
            )

            else -> listOf(
                SlotSpec("LEGS", exercisesByMuscle[MuscleGroup.LEGS].orEmpty()),
                SlotSpec("BACK", exercisesByMuscle[MuscleGroup.BACK].orEmpty()),
                SlotSpec("BICEP", exercisesByMuscle[MuscleGroup.BICEP].orEmpty())
            )
        }

        // Load exercise profiles for plateau detection
        val allCandidateIds = availableExercises.map { it.id }
        val exerciseProfiles = profileRepository.getExerciseProfiles(allCandidateIds)
            .associateBy { it.exerciseId }

        // Bench press priority: resolve by name at runtime (ID varies between data sources)
        val benchPress = availableExercises.find {
            it.name.contains("Bench Press", ignoreCase = true) && it.equipment.contains("Barbell", ignoreCase = true)
        }
        val benchPressDaysSince = benchPress?.let {
            ExerciseFreshness.daysSinceLastPerformed(it.id, lastPerformedDates)
        }
        val benchPressOverdue = benchPress != null && (
            (benchPressDaysSince != null && benchPressDaysSince >= 14) ||
            (benchPressDaysSince == null && lastPerformedDates.isNotEmpty())
        )

        var newExerciseUsed = false
        val selectedIds = mutableSetOf<String>()

        val selected = slotSpecs.mapIndexedNotNull { position, slot ->
            val candidates = slot.candidates
            if (candidates.isEmpty()) return@mapIndexedNotNull null

            val filtered = when (slot.label) {
                "LEGS", "PULL_ANCHOR" -> {
                    val preferred = candidates.filter { it.id in LmuLegCatalog.allowedIds }
                    when {
                        preferred.size >= 3 -> preferred
                        preferred.isNotEmpty() -> (preferred + candidates).distinctBy { it.id }
                        else -> candidates
                    }
                }
                else -> candidates
            }
                .filterNot { it.id in selectedIds }
                .ifEmpty {
                    when (slot.label) {
                        "LEGS", "PULL_ANCHOR" -> candidates.filter { it.id !in selectedIds }
                        else -> candidates.filterNot { it.id in selectedIds }
                    }
                }

            // Bench press priority: force into chest slot if overdue
            if ((slot.label == "CHEST" || slot.label == "PUSH_ANCHOR") &&
                workoutType == WorkoutType.PUSH &&
                benchPressOverdue &&
                benchPress != null
            ) {
                val bench = filtered.find { it.id == benchPress.id }
                if (bench != null) {
                    Log.d(TAG, "Force-selected bench press for ${slot.label} (${benchPressDaysSince ?: "never"}d since last)")
                    selectedIds += bench.id
                    return@mapIndexedNotNull bench
                }
            }

            // Deprioritize plateau'd exercises: prefer non-plateau'd, fall back to all
            val nonPlateau = filtered.filter { exercise ->
                val profile = exerciseProfiles[exercise.id]
                profile == null || !profile.plateauFlag
            }
            val pool = nonPlateau.ifEmpty { filtered }

            // Cap new exercises: max 1 per workout, only in non-anchor position
            val poolForSelection = if (position == 0 || newExerciseUsed) {
                pool.filter { it.id in lastPerformedDates }.ifEmpty { pool }
            } else {
                pool
            }

            // Weighted random selection based on freshness
            val picked = ExerciseFreshness.weightedRandom(
                candidates = poolForSelection,
                weightFn = { exercise -> ExerciseFreshness.weight(exercise.id, lastPerformedDates) }
            )

            // Fallback: if weighted selection returned null, try full pool
            val result = picked ?: run {
                Log.w(TAG, "Freshness fallback for ${slot.label} — weighted pool exhausted")
                pool.randomOrNull()
            }

            result?.also {
                if (it.id !in lastPerformedDates) newExerciseUsed = true
                selectedIds += it.id
                val days = ExerciseFreshness.daysSinceLastPerformed(it.id, lastPerformedDates)
                val profile = exerciseProfiles[it.id]
                Log.d(TAG, "Selected ${it.name} for ${slot.label} (pool=${poolForSelection.size}, days=${days ?: "new"}, plateau=${profile?.plateauFlag ?: false})")
            }
        }.take(3)

        // Block periodization (LMU strength only — gymId required)
        // Null state = no workouts completed yet; use synthetic (today, 1) without persisting
        val blockState = if (gymId != null) {
            val persisted = blockStateRepository.getState(gymId)
            val (blockStart, blockNumber) = persisted ?: (Date() to 1)
            val lastWorkout = workoutRepository.getLastCompletedWorkoutByGym(gymId)
            val plateauedCount = selected.count { ex ->
                exerciseProfiles[ex.id]?.plateauFlag == true
            }
            BlockPeriodization.computeState(
                blockStartDate = blockStart,
                blockNumber = blockNumber,
                lastWorkoutDate = lastWorkout?.date,
                plateauedExerciseCount = plateauedCount
            ).also { state ->
                Log.d(TAG, "Block ${state.blockNumber} ${state.phaseLabel} (plateauCount=$plateauedCount)")
            }
        } else null

        return GeneratedWorkout(type = workoutType, exercises = selected, blockState = blockState)
    }

    /**
     * Lightweight type prediction for HomeScreen's NextWorkoutCard. Performs a
     * single DB read plus date math, no exercise filtering. Safe to call on
     * every gym change.
     */
    suspend fun predictNextType(gymId: Long): WorkoutType = resolveType(gymId)

    /**
     * Resolves the next workout type for a given gym.
     *
     * Rules:
     *  - No gymId (legacy/defensive path): plain global alternation, no week reset
     *  - No completed workout at this gym: PULL (first-ever workout)
     *  - Last completed workout at this gym is before this week's Monday midnight:
     *    PULL (week reset — first workout of a new week is always PULL)
     *  - Otherwise: alternate from the last completed workout's type
     */
    private suspend fun resolveType(gymId: Long?): WorkoutType {
        if (gymId == null) {
            val last = workoutRepository.getLastWorkout()
            return if (last?.type == WorkoutType.PUSH) WorkoutType.PULL else WorkoutType.PUSH
        }
        val last = workoutRepository.getLastCompletedWorkoutByGym(gymId)
        val weekStart = currentWeekStartMonday()
        val baseType = when {
            last == null -> WorkoutType.PULL
            last.date.before(weekStart) -> WorkoutType.PULL
            last.type == WorkoutType.PUSH -> WorkoutType.PULL
            else -> WorkoutType.PUSH
        }

        // Push/pull ratio nudge: if push-heavy (>1.8 ratio) and alternation
        // says PUSH, override to PULL to rebalance. Only applies when the
        // profile has enough data to be meaningful.
        if (baseType == WorkoutType.PUSH) {
            val globalProfile = profileRepository.getGlobalProfile()
            if (globalProfile != null && globalProfile.totalStrengthSessions >= 10 && globalProfile.pushPullRatio > 1.8f) {
                return WorkoutType.PULL
            }
        }

        return baseType
    }

    private fun categoriesFor(type: WorkoutType): List<ExerciseCategory> = when (type) {
        WorkoutType.PUSH -> listOf(ExerciseCategory.STRENGTH_PUSH)
        WorkoutType.PULL -> listOf(ExerciseCategory.STRENGTH_PULL, ExerciseCategory.STRENGTH_LEGS)
    }

    /**
     * Returns Monday 00:00 local time of the current calendar week. Used to
     * detect whether the last completed workout belongs to a previous week.
     */
    private fun currentWeekStartMonday(): Date {
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        val daysFromMonday = (cal.get(Calendar.DAY_OF_WEEK) - Calendar.MONDAY + 7) % 7
        cal.add(Calendar.DAY_OF_YEAR, -daysFromMonday)
        return cal.time
    }
}
