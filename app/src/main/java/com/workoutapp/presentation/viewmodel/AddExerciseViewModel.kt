package com.workoutapp.presentation.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.workoutapp.domain.model.Exercise
import com.workoutapp.domain.repository.ExerciseRepository
import com.workoutapp.domain.repository.WorkoutRepository
import com.workoutapp.domain.usecase.FullBody
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class AddExerciseViewModel @Inject constructor(
    private val exerciseRepository: ExerciseRepository,
    private val workoutRepository: WorkoutRepository
) : ViewModel() {
    
    private val _exercises = MutableStateFlow<List<Exercise>>(emptyList())
    val exercises: StateFlow<List<Exercise>> = _exercises.asStateFlow()
    
    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()
    
    fun loadAvailableExercises(workoutType: String, currentExerciseIds: List<String>) {
        viewModelScope.launch {
            _isLoading.value = true
            
            try {
                // Get all exercises and user's active exercise IDs
                val allExercises = exerciseRepository.getAllExercises().first()
                val activeExerciseIds = exerciseRepository.getActiveUserExercises().first()
                
                // Get exercises done in the last week
                val recentExerciseIds = workoutRepository.getExerciseIdsFromLastWeek()

                _exercises.value = addableExercises(allExercises, activeExerciseIds, currentExerciseIds, recentExerciseIds)
            } catch (e: Exception) {
                // Handle error - could add error state if needed
                _exercises.value = emptyList()
            } finally {
                _isLoading.value = false
            }
        }
    }
}

/**
 * The exercises that are switched on, without those in the workout or done in the last week. Back raises and
 * sit ups are done in every workout, so the last week does not hide them: one that was removed can come back.
 */
internal fun addableExercises(
    all: List<Exercise>, active: List<String>, current: List<String>, recent: List<String>
): List<Exercise> = all.filter { it.id in active && it.id !in current && (it.id !in recent || it.id in FullBody.CORE_IDS) }
