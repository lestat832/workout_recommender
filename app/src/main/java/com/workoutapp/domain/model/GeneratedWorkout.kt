package com.workoutapp.domain.model

data class GeneratedWorkout(
    val exercises: List<Exercise>,
    val blockState: com.workoutapp.domain.usecase.BlockPeriodization.State? = null
)
