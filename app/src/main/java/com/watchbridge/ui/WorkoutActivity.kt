package com.watchbridge.ui

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.watchbridge.ui.screens.LiveWorkoutScreen
import com.watchbridge.ui.screens.ReadyScreen
import com.watchbridge.ui.screens.WorkoutListScreen
import com.watchbridge.ui.screens.WorkoutSummaryScreen
import com.watchbridge.ui.theme.WatchBridgeTheme
import com.watchbridge.workout.Sport
import com.watchbridge.workout.WorkoutRecorder
import com.watchbridge.workout.WorkoutRecorder.Phase
import com.watchbridge.workout.WorkoutService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** The "Workout" launcher icon: choose, record, and look back. */
class WorkoutActivity : ComponentActivity() {

    private companion object {
        /** Warming up has to be switched off even when this screen is already gone. */
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { WatchBridgeTheme { Workouts(::keepScreenOn) } }
    }

    override fun onStop() {
        super.onStop()
        val app = applicationContext
        scope.launch { WorkoutRecorder.cancel(app) }
    }

    private fun keepScreenOn(on: Boolean) {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}

@Composable
private fun Workouts(keepScreenOn: (Boolean) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val live by WorkoutRecorder.live.collectAsState()
    val finished by WorkoutRecorder.finished.collectAsState()
    var chosen by remember { mutableStateOf<Sport?>(null) }
    var shown by remember { mutableStateOf<Long?>(null) }
    val permissions = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { }

    LaunchedEffect(finished) {
        finished?.let {
            shown = it
            chosen = null
        }
    }
    // Waiting for GPS takes a while; a running workout is on the watch face instead
    LaunchedEffect(live.phase) { keepScreenOn(live.phase == Phase.PREPARING) }
    LaunchedEffect(live.problem) { if (live.problem != null) chosen = null }

    val sport = chosen
    val workout = shown
    when {
        live.isRunning || live.phase == Phase.ENDING -> LiveWorkoutScreen(
            live,
            onPause = { scope.launch { WorkoutRecorder.pause() } },
            onResume = { scope.launch { WorkoutRecorder.resume() } },
            onEnd = { WorkoutService.finish(context) }
        )
        sport != null -> {
            fun leave() {
                chosen = null
                scope.launch { WorkoutRecorder.cancel(context) }
            }
            // Also runs when coming back from the permission questions
            LifecycleResumeEffect(sport) {
                scope.launch { WorkoutRecorder.prepare(context, sport) }
                onPauseOrDispose { }
            }
            BackHandler { leave() }
            ReadyScreen(
                live, sport,
                needsPermission = WorkoutRecorder.missingPermissions(context).isNotEmpty(),
                onStart = { WorkoutService.start(context, sport) },
                onBack = ::leave
            )
        }
        workout != null -> {
            BackHandler { shown = null }
            WorkoutSummaryScreen(workout) { shown = null }
        }
        else -> WorkoutListScreen(
            problem = live.problem,
            onStart = { picked ->
                val missing = WorkoutRecorder.missingPermissions(context)
                if (missing.isNotEmpty()) permissions.launch(missing.toTypedArray())
                chosen = picked
            },
            onOpen = { shown = it }
        )
    }
}
