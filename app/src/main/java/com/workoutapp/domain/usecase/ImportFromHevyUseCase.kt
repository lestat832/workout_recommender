package com.workoutapp.domain.usecase

import android.content.Context
import android.util.Log
import com.workoutapp.data.utils.HevyCsvParser
import com.workoutapp.data.utils.HevyFormatException
import com.workoutapp.domain.model.GymWorkoutStyle
import com.workoutapp.domain.model.WorkoutFormat
import com.workoutapp.domain.repository.ExerciseRepository
import com.workoutapp.domain.repository.GymRepository
import com.workoutapp.domain.repository.WorkoutRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class HevyImportResult(val added: Int, val weightsUpdated: Boolean)

/** Adds workouts from a Hevy export. Never touches Strava: imported history is not a new activity. */
class ImportFromHevyUseCase @Inject constructor(
    @ApplicationContext private val context: Context,
    private val workoutRepository: WorkoutRepository,
    private val exerciseRepository: ExerciseRepository,
    private val gymRepository: GymRepository,
    private val profileComputer: ProfileComputerUseCase,
    private val rebuildGuard: ProfileRebuildGuard
) {
    private val prefs get() = context.getSharedPreferences("workout_app_prefs", Context.MODE_PRIVATE)

    suspend fun preview(csv: String): HevyImportPlan {
        val incoming = HevyCsvParser.parseCsvContent(csv)
        if (incoming.isEmpty()) throw HevyFormatException("There are no workouts in this file.")
        // The first launch adds earlier history. Importing before its last step would add some of it twice.
        val ready = listOf(
            "hevy_history_seeded", "lmu_bench_20260412_seeded", "lmu_pull_20260414_seeded",
            InitializeExercisesUseCase.KEY_INNER_OUTER_THIGH_MERGED
        ).all { prefs.getBoolean(it, false) }
        if (!ready) throw HevyFormatException("The app is still setting up. Try again in a minute.")
        val strengthGyms = gymRepository.getAllGyms().filter { it.workoutStyle == GymWorkoutStyle.STRENGTH }
        val gym = strengthGyms.firstOrNull { it.name == "Gym" } ?: strengthGyms.firstOrNull()
            ?: throw HevyFormatException("Add a strength gym first.")
        val existing = workoutRepository.getAllWorkouts().first()
            .filter { it.format == WorkoutFormat.STRENGTH }
            .mapNotNull { workoutRepository.getWorkoutById(it.id) }
        return HevyImportPlanner.plan(incoming, existing, exerciseRepository.getAllExercises().first(), gym.id)
    }

    /** Saves the new workouts plus the similar ones the user chose, by incoming id. */
    suspend fun save(plan: HevyImportPlan, alsoAdd: Collection<String>): HevyImportResult = withContext(NonCancellable) {
        val workouts = plan.fresh + plan.similar.map { it.incoming }.filter { it.id in alsoAdd }
        val used = workouts.flatMap { it.exercises }.map { it.exercise.id }
        val updated = rebuildGuard.withLock {
            // Written first and cleared last, so the next launch finishes the job if the app dies in between.
            prefs.edit().putBoolean(InitializeExercisesUseCase.KEY_PROFILE_REBUILD_NEEDED, true).commit()
            workoutRepository.importWorkouts(workouts, plan.newExercises.filter { it.id in used })
            try {
                // The generator uses these, so Add exercise should list them too.
                exerciseRepository.setUserExercises(FullBody.EXTRA_IDS.filter { it in used })
            } catch (e: Exception) {
                Log.e("FortisLupus", "Workouts were added, but their exercises were not switched on", e)
            }
            try {
                profileComputer.recomputeFullProfile()
                prefs.edit().putBoolean(InitializeExercisesUseCase.KEY_PROFILE_REBUILD_NEEDED, false).apply()
                true
            } catch (e: Exception) {
                Log.e("FortisLupus", "Workouts were added, but the training profile was not rebuilt", e)
                false
            }
        }
        HevyImportResult(workouts.size, updated)
    }
}
