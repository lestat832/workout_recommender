package com.workoutapp.data.database.dao

import androidx.room.*
import com.workoutapp.data.database.entities.ExerciseEntity
import com.workoutapp.data.database.entities.WorkoutEntity
import com.workoutapp.data.database.entities.WorkoutExerciseEntity
import kotlinx.coroutines.flow.Flow
import java.util.Date

data class ExerciseLastPerformed(
    val exerciseId: String,
    val lastDate: Date
)

data class CompletedWorkoutSummaryRow(
    val id: String,
    val date: Date,
    val format: String,
    val durationMinutes: Int?,
    // Nested separators: '|' between workouts' exercises, ',' within a single exercise's
    // muscleGroups (Converters.kt convention). Repository splits on both.
    val muscleGroupsRaw: String
)

@Dao
interface WorkoutDao {
    @Insert
    suspend fun insertWorkout(workout: WorkoutEntity)
    
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertWorkoutExercises(exercises: List<WorkoutExerciseEntity>)

    @Transaction
    suspend fun insertWorkoutWithExercises(workout: WorkoutEntity, exercises: List<WorkoutExerciseEntity>) {
        insertWorkout(workout)
        insertWorkoutExercises(exercises)
    }

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMissingExercises(exercises: List<ExerciseEntity>)

    /** All or nothing. A workout id that already exists aborts the whole import. */
    @Transaction
    suspend fun importWorkouts(
        newExercises: List<ExerciseEntity>,
        workouts: List<WorkoutEntity>,
        entries: List<WorkoutExerciseEntity>
    ) {
        insertMissingExercises(newExercises)
        workouts.forEach { insertWorkout(it) }
        insertWorkoutExercises(entries)
    }

    @Query("SELECT COUNT(*) FROM exercises WHERE id IN (:ids)")
    suspend fun countExercisesIn(ids: List<String>): Int

    @Query("UPDATE workout_exercises SET exerciseId = :toId WHERE exerciseId = :fromId")
    suspend fun moveExerciseHistory(fromId: String, toId: String)

    @Query("UPDATE workout_exercises SET exerciseId = :toId WHERE id IN (:rowIds)")
    suspend fun setExerciseOfRows(rowIds: List<String>, toId: String)

    /** Moves single rows to [toId]. False when that exercise is missing, and then nothing changes. */
    @Transaction
    suspend fun moveRowsToExercise(rowIds: List<String>, toId: String): Boolean {
        if (countExercisesIn(listOf(toId)) != 1) return false
        setExerciseOfRows(rowIds, toId)
        return true
    }

    @Query("DELETE FROM exercises WHERE id = :id AND isUserCreated = 1")
    suspend fun deleteUserExercise(id: String)

    /** Moves history to [toId] and removes [fromId]. False when either is missing, and then nothing changes. */
    @Transaction
    suspend fun mergeExercise(fromId: String, toId: String): Boolean {
        if (countExercisesIn(listOf(fromId, toId)) != 2) return false
        moveExerciseHistory(fromId, toId)
        deleteUserExercise(fromId)
        return true
    }

    /**
     * Replace the full set of exercises for a workout atomically. Needed because
     * shuffling/removing exercises re-mints WorkoutExercise ids, so plain
     * insertWorkoutExercises (REPLACE by PK) leaves stale rows for replaced
     * exercises. Delete-then-insert inside a transaction guarantees the DB
     * reflects exactly the current in-memory set.
     */
    @Transaction
    suspend fun replaceWorkoutExercises(
        workoutId: String,
        entities: List<WorkoutExerciseEntity>
    ) {
        deleteWorkoutExercises(workoutId)
        if (entities.isNotEmpty()) insertWorkoutExercises(entities)
    }

    /**
     * Exercises and status together, so an interrupted save can't leave half a workout. Throws when
     * the workout is gone, so that nobody is told it was saved.
     */
    @Transaction
    suspend fun saveWorkout(workout: WorkoutEntity, exercises: List<WorkoutExerciseEntity>) {
        replaceWorkoutExercises(workout.id, exercises)
        check(updateWorkout(workout) == 1) { "The workout to save is not stored any more" }
    }
    
    /** The number of workouts that were changed. */
    @Update
    suspend fun updateWorkout(workout: WorkoutEntity): Int
    
    @Update
    suspend fun updateWorkoutExercise(exercise: WorkoutExerciseEntity)
    
    @Query("DELETE FROM workouts WHERE id = :workoutId")
    suspend fun deleteWorkout(workoutId: String)
    
    @Query("DELETE FROM workout_exercises WHERE workoutId = :workoutId")
    suspend fun deleteWorkoutExercises(workoutId: String)
    
    @Query("SELECT * FROM workouts WHERE id = :id")
    suspend fun getWorkoutById(id: String): WorkoutEntity?
    
    @Query("SELECT * FROM workouts ORDER BY date DESC LIMIT 1")
    suspend fun getLastWorkout(): WorkoutEntity?

    @Query("SELECT * FROM workouts WHERE gymId = :gymId AND status = 'COMPLETED' ORDER BY date DESC LIMIT 1")
    suspend fun getLastCompletedWorkoutByGym(gymId: Long): WorkoutEntity?

    @Query("SELECT * FROM workouts WHERE gymId = :gymId AND status = 'COMPLETED' AND format IN ('EMOM', 'AMRAP') ORDER BY date DESC LIMIT 1")
    suspend fun getLastCompletedConditioningWorkoutByGym(gymId: Long): WorkoutEntity?

    @Query("""
        SELECT * FROM workouts
        WHERE gymId = :gymId
          AND format IN ('EMOM','AMRAP')
          AND date >= :startDate
          AND date < :endDate
        ORDER BY date DESC
    """)
    suspend fun getConditioningWorkoutsInRange(
        gymId: Long,
        startDate: Date,
        endDate: Date
    ): List<WorkoutEntity>

    /** In the order they were saved, which is the order of the workout. */
    @Query("SELECT * FROM workout_exercises WHERE workoutId = :workoutId ORDER BY rowid")
    suspend fun getWorkoutExercises(workoutId: String): List<WorkoutExerciseEntity>

    /** Only exercises with a finished set. Sets are stored as `reps,weight,completed`. */
    @Query("""
        SELECT DISTINCT we.exerciseId
        FROM workout_exercises we
        INNER JOIN workouts w ON we.workoutId = w.id
        WHERE w.date >= :startDate AND w.status = 'COMPLETED' AND we.sets LIKE '%true%'
    """)
    suspend fun getExerciseIdsFromDate(startDate: Date): List<String>
    
    @Query("SELECT * FROM workouts ORDER BY date DESC")
    fun getAllWorkouts(): Flow<List<WorkoutEntity>>

    @Query("SELECT * FROM workouts WHERE status = 'COMPLETED' ORDER BY date DESC")
    suspend fun getAllCompletedWorkouts(): List<WorkoutEntity>

    @Query("SELECT * FROM workouts WHERE gymId = :gymId AND status = 'COMPLETED' ORDER BY date DESC")
    fun getCompletedWorkoutsByGym(gymId: Long): Flow<List<WorkoutEntity>>

    @Query("UPDATE workouts SET gymId = :newGymId WHERE gymId = :oldGymId")
    suspend fun reassignWorkouts(oldGymId: Long, newGymId: Long)

    @Query("SELECT * FROM workouts WHERE gymId = :gymId AND status IN ('IN_PROGRESS', 'INCOMPLETE') AND format = 'STRENGTH' ORDER BY date DESC LIMIT 1")
    suspend fun getInProgressStrengthWorkout(gymId: Long): WorkoutEntity?

    @Query("SELECT * FROM workouts WHERE gymId = :gymId AND status = 'IN_PROGRESS' AND format IN ('EMOM', 'AMRAP') ORDER BY date DESC LIMIT 1")
    suspend fun getInProgressConditioningWorkout(gymId: Long): WorkoutEntity?

    /** Only exercises with a finished set. Sets are stored as `reps,weight,completed`. */
    @Query("""
        SELECT we.exerciseId, MAX(w.date) as lastDate
        FROM workout_exercises we
        INNER JOIN workouts w ON we.workoutId = w.id
        WHERE w.status = 'COMPLETED' AND we.sets LIKE '%true%'
        GROUP BY we.exerciseId
    """)
    suspend fun getExerciseLastPerformedDates(): List<ExerciseLastPerformed>

    /** Rows with a finished set from completed strength workouts, newest workout first and in the order of the workout. */
    @Query("""
        SELECT we.* FROM workout_exercises we
        INNER JOIN workouts w ON we.workoutId = w.id
        WHERE w.status = 'COMPLETED' AND w.format = 'STRENGTH' AND we.exerciseId IN (:exerciseIds) AND we.sets LIKE '%true%'
        ORDER BY w.date DESC, w.id, we.rowid
    """)
    suspend fun getStrengthRows(exerciseIds: List<String>): List<WorkoutExerciseEntity>

    /**
     * Returns completed workouts on or after `sinceMillis` with exercise muscle groups
     * concatenated with '|'. Used by FatigueAwareness via the repository.
     */
    @Query("""
        SELECT
            w.id AS id,
            w.date AS date,
            w.format AS format,
            w.durationMinutes AS durationMinutes,
            GROUP_CONCAT(e.muscleGroups, '|') AS muscleGroupsRaw
        FROM workouts w
        INNER JOIN workout_exercises we ON we.workoutId = w.id
        INNER JOIN exercises e ON e.id = we.exerciseId
        WHERE w.status = 'COMPLETED' AND w.date >= :sinceMillis
        GROUP BY w.id
        ORDER BY w.date DESC
    """)
    suspend fun getCompletedWorkoutSummariesSince(sinceMillis: Long): List<CompletedWorkoutSummaryRow>
}