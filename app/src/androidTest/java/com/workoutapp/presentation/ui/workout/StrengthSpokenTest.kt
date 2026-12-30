package com.workoutapp.presentation.ui.workout

import android.os.SystemClock
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.workoutapp.domain.model.*
import com.workoutapp.domain.model.Set as WorkoutSet
import com.workoutapp.domain.usecase.RestTimer
import com.workoutapp.presentation.ui.theme.WorkoutAppTheme
import com.workoutapp.presentation.viewmodel.WorkoutUiState
import org.junit.Rule
import org.junit.Test

/** What TalkBack is told on the strength and rest screens. */
class StrengthSpokenTest {
    @get:Rule val compose = createComposeRule()

    private val button = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)
    private val announces = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
    private fun says(state: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, state)
    private fun ex(id: String, vararg sets: WorkoutSet, rir: Int? = null) = WorkoutExercise(
        id, "w", Exercise(id, id, listOf(MuscleGroup.CHEST), "Barbell", WorkoutType.PUSH), sets.toList(), rir = rir
    )

    private fun showSession(vararg exercises: WorkoutExercise) = compose.setContent {
        WorkoutAppTheme {
            Column {
                StrengthSessionContent(
                    WorkoutUiState(exercises = exercises.toList()),
                    SessionActions({ _, _, _, _ -> }, { _, _ -> }, { _, _ -> }, {}, { _, _ -> }, {}, {}, {}, {}, { _, _ -> }, {}, {})
                )
            }
        }
    }

    @Test fun steppersSayTheirValueAndRowsAreButtons() {
        showSession(ex("Bench", WorkoutSet(9, 95f, true), WorkoutSet(1, 52.5f)), ex("Dip", WorkoutSet(8, 45f)))
        listOf("Less weight", "More weight").forEach { compose.onNodeWithContentDescription(it).assert(says("52.5 lb")) }
        listOf("Less reps", "More reps").forEach { compose.onNodeWithContentDescription(it).assert(says("1 rep")) }
        compose.onNodeWithText("95 lb × 9").assert(button)
        compose.onNodeWithText("Dip").assert(button)
    }

    @Test fun reserveChoicesHaveNames() {
        showSession(ex("Bench", WorkoutSet(9, 95f, true), rir = 2))
        compose.onNodeWithContentDescription("2 more reps").assertIsSelected()
        compose.onNodeWithContentDescription("1 more rep").assertIsNotSelected()
    }

    @Test fun theEndOfARestIsAnnounced() {
        var rest by mutableStateOf(RestTimer.start(90, SystemClock.elapsedRealtime()))
        compose.setContent { WorkoutAppTheme { RestScreen(rest, "Next", "95 lb × 8", "Start set 2", null, {}, {}) } }
        compose.onNode(announces).assertDoesNotExist()
        compose.onNodeWithText("− 15 sec").assertIsEnabled()

        rest = RestTimer.start(0, SystemClock.elapsedRealtime())
        compose.waitUntil(3_000) { compose.onAllNodesWithContentDescription("Rest is over").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Rest is over").assert(announces)
        compose.onNodeWithText("− 15 sec").assertIsNotEnabled()
        compose.onNodeWithText("+ 15 sec").assertIsEnabled()
    }
}
