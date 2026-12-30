package com.workoutapp.presentation

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.workoutapp.domain.model.GymWorkoutStyle
import com.workoutapp.domain.model.WorkoutFormat
import com.workoutapp.domain.model.WorkoutType
import com.workoutapp.presentation.ui.home.HomeScreen
import com.workoutapp.presentation.ui.onboarding.OnboardingScreen
import com.workoutapp.presentation.ui.theme.WorkoutAppTheme
import com.workoutapp.presentation.ui.workout.ConditioningWorkoutScreen
import com.workoutapp.presentation.ui.workout.WorkoutScreen
import com.workoutapp.presentation.ui.workout.AddExerciseScreen
import com.workoutapp.presentation.ui.workout.CreateExerciseScreen
import com.workoutapp.presentation.settings.StravaAuthViewModel
import com.workoutapp.presentation.viewmodel.MainViewModel
import com.workoutapp.presentation.viewmodel.WorkoutViewModel
import dagger.hilt.android.AndroidEntryPoint
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf

private const val WORKOUT_ROUTE = "workout/{gymId}?type={type}"

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val intentData = mutableStateOf<Intent?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Handle initial intent
        intentData.value = intent

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        setContent {
            WorkoutAppTheme {
                Surface(
                    modifier = Modifier.fillMaxSize().imePadding(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    WorkoutNavigation(intentState = intentData)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // Update the state to trigger recomposition
        intentData.value = intent
    }
}

@Composable
fun WorkoutNavigation(
    intentState: MutableState<Intent?>,
    mainViewModel: MainViewModel = hiltViewModel(),
    stravaAuthViewModel: StravaAuthViewModel = hiltViewModel()
) {
    val navController = rememberNavController()
    val isOnboardingComplete by mainViewModel.isOnboardingComplete.collectAsState(initial = false)
    val currentIntent by intentState

    // Handle Strava OAuth callback
    LaunchedEffect(currentIntent) {
        currentIntent?.data?.let { uri ->
            if (uri.scheme == "http" && uri.host == "localhost" && uri.path == "/strava-oauth") {
                val code = uri.getQueryParameter("code")
                if (code != null) {
                    stravaAuthViewModel.handleAuthCallback(code)
                    // Navigate back to home after successful auth
                    navController.navigate("home") {
                        popUpTo("home") { inclusive = false }
                    }
                }
            }
        }
    }
    
    NavHost(
        navController = navController,
        startDestination = "home"
    ) {
        composable("onboarding") {
            OnboardingScreen(
                onComplete = {
                    navController.navigate("home") {
                        popUpTo("onboarding") { inclusive = true }
                    }
                }
            )
        }
        
        composable("home") {
            HomeScreen(
                onStartWorkout = { gymId, style, typeOverride, formatOverride ->
                    // Skip-button overrides ride in as query args. The workout
                    // VMs parse them off SavedStateHandle and forward to the
                    // use case. Omitting them yields the default resolver path.
                    val route = when (style) {
                        GymWorkoutStyle.CONDITIONING -> {
                            val q = formatOverride?.let { "?format=${it.name}" } ?: ""
                            "conditioning_workout/$gymId$q"
                        }
                        GymWorkoutStyle.STRENGTH -> {
                            val q = typeOverride?.let { "?type=${it.name}" } ?: ""
                            "workout/$gymId$q"
                        }
                    }
                    navController.navigate(route)
                },
                onNavigateToSettings = {
                    navController.navigate("settings")
                }
            )
        }

        composable("settings") {
            com.workoutapp.presentation.settings.StravaAuthScreen(
                viewModel = stravaAuthViewModel,
                onNavigateBack = {
                    navController.popBackStack()
                }
            )
        }

        composable(
            route = WORKOUT_ROUTE,
            arguments = listOf(
                navArgument("gymId") { type = NavType.LongType },
                navArgument("type") {
                    type = NavType.StringType
                    defaultValue = ""
                    nullable = false
                }
            )
        ) {
            WorkoutScreen(
                onWorkoutComplete = { navController.popBackStack("home", inclusive = false) },
                onNavigateToAddExercise = { workoutType, exerciseIds ->
                    val exerciseIdsParam = if (exerciseIds.isEmpty()) "none" else exerciseIds.joinToString(",")
                    navController.navigate("addExercise/${workoutType}/${exerciseIdsParam}")
                }
            )
        }

        composable(
            route = "conditioning_workout/{gymId}?format={format}",
            arguments = listOf(
                navArgument("gymId") { type = NavType.LongType },
                navArgument("format") {
                    type = NavType.StringType
                    defaultValue = ""
                    nullable = false
                }
            )
        ) {
            ConditioningWorkoutScreen(
                onWorkoutComplete = {
                    navController.navigate("home") {
                        popUpTo("conditioning_workout/{gymId}?format={format}") { inclusive = true }
                    }
                },
                onNavigateBack = {
                    navController.navigate("home") {
                        popUpTo("conditioning_workout/{gymId}?format={format}") { inclusive = true }
                    }
                }
            )
        }
        
        composable("addExercise/{workoutType}/{currentExerciseIds}") { backStackEntry ->
            val workoutType = backStackEntry.arguments?.getString("workoutType") ?: ""
            val exerciseIdsString = backStackEntry.arguments?.getString("currentExerciseIds") ?: ""
            val currentExerciseIds = if (exerciseIdsString.isNotBlank() && exerciseIdsString != "none") {
                exerciseIdsString.split(",").filter { it.isNotBlank() }
            } else {
                emptyList()
            }

            // The workout below this screen. Handing it over as a saved callback crashed the app
            // as soon as Android saved the screen's state, for example on pressing Home.
            // Only the workout's own entry will do: anywhere else a second view model would start,
            // and store, a workout nobody asked for.
            val workoutEntry = remember(backStackEntry) {
                navController.previousBackStackEntry?.takeIf { it.destination.route == WORKOUT_ROUTE }
            }
            // This screen still takes taps while it fades out. Only the first one may leave it, or
            // the workout below would be closed too.
            val leave = {
                navController.currentBackStackEntry?.id == backStackEntry.id && navController.popBackStack()
            }
            if (workoutEntry == null) {
                LaunchedEffect(Unit) { leave() }
                return@composable
            }
            val workoutViewModel: WorkoutViewModel = hiltViewModel(workoutEntry)

            AddExerciseScreen(
                workoutType = workoutType,
                currentExerciseIds = currentExerciseIds,
                onExerciseSelected = { exercise ->
                    if (leave()) workoutViewModel.addExerciseToWorkout(exercise)
                },
                onNavigateBack = { leave() },
                onNavigateToCreateExercise = {
                    navController.navigate("createExercise")
                }
            )
        }
        
        composable("createExercise") {
            CreateExerciseScreen(
                onNavigateBack = {
                    navController.popBackStack()
                },
                onExerciseCreated = { _ ->
                    navController.popBackStack()
                }
            )
        }
    }
}