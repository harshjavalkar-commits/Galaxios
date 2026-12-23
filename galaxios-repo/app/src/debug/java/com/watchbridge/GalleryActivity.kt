package com.watchbridge

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowInsets
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.wear.tiles.manager.TileUiClient
import com.watchbridge.ams.AmsMediaManager
import com.watchbridge.ble.BleConnectionManager
import com.watchbridge.ble.BondManager
import com.watchbridge.ble.ConnectionStateMachine
import com.watchbridge.phone.PhoneBattery
import com.watchbridge.service.WatchBridgeService
import com.watchbridge.settings.SettingsManager
import com.watchbridge.ui.screens.HealthScreen
import com.watchbridge.ui.screens.HomeScreen
import com.watchbridge.ui.screens.LiveWorkoutScreen
import com.watchbridge.ui.screens.NowPlayingScreen
import com.watchbridge.ui.screens.OnboardingScreen
import com.watchbridge.ui.screens.PairingScreen
import com.watchbridge.ui.screens.ReadyScreen
import com.watchbridge.ui.screens.SettingsScreen
import com.watchbridge.ui.screens.WeatherScreen
import com.watchbridge.ui.screens.WorkoutSummaryScreen
import com.watchbridge.ui.theme.WatchBridgeTheme
import com.watchbridge.workout.Sport
import com.watchbridge.workout.Units
import com.watchbridge.workout.WorkoutRecorder
import com.watchbridge.workout.WorkoutStore
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Debug builds only: any screen or tile, as it looks with an iPhone connected.
 * `adb shell am start -n com.watchbridge.debug/com.watchbridge.GalleryActivity --es show home`
 * Add `--ei battery 15 --ez charging true` for another iPhone battery.
 */
class GalleryActivity : ComponentActivity() {
    private var tile: TileUiClient? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val show = intent.getStringExtra("show") ?: "home"
        if (intent.getBooleanExtra("connected", true)) pretendConnected()
        if (show.endsWith("TileService")) return showTile(show)
        setContent { WatchBridgeTheme { Shown(show) } }
    }

    private fun showTile(name: String) {
        val frame = FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()) }
        setContentView(frame)
        val service = ComponentName(this, "com.watchbridge.tile.$name")
        // Its receiver doesn't say who may reach it, which newer versions of Android insist on
        val context = object : ContextWrapper(this) {
            override fun getApplicationContext(): Context = this
            override fun registerReceiver(receiver: BroadcastReceiver?, filter: IntentFilter): Intent? =
                registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        }
        tile = TileUiClient(context, service, frame).also { it.connect() }
    }

    /** A phone-sized emulator has bars that a watch doesn't. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        window.setDecorFitsSystemWindows(false)
        window.insetsController?.hide(WindowInsets.Type.systemBars())
    }

    override fun onDestroy() {
        super.onDestroy()
        tile?.close()
    }

    @Composable
    private fun Shown(name: String) {
        val store = WorkoutStore.get(this)
        val workout = store.ids().firstNotNullOfOrNull { id -> store.load(id)?.takeIf { it.distance > 100 } }
        val live = WorkoutRecorder.Live(
            WorkoutRecorder.Phase.ACTIVE, Sport.RUN, Units.KILOMETRES, 0, 1_573_000, SystemClock.elapsedRealtime(),
            4870.0, 148, 312.0, 24.0, 3.1, WorkoutRecorder.Gps.READY, route = workout?.points.orEmpty()
        )
        when (name) {
            "home" -> HomeScreen({}, {}, {}, {}, {}, {}, {}, {})
            "share" -> com.watchbridge.ui.screens.ShareScreen()
            "phone" -> com.watchbridge.ui.screens.PhoneScreen()
            "voice" -> com.watchbridge.ui.screens.VoiceScreen()
            "shortcuts" -> com.watchbridge.ui.screens.ShortcutsScreen()
            "verse" -> com.watchbridge.ui.screens.VerseScreen()
            "welcome" -> OnboardingScreen { }
            "weather" -> WeatherScreen()
            "pair" -> PairingScreen({}, {}, {})
            "settings" -> SettingsScreen(SettingsManager(this))
            "health" -> HealthScreen()
            "music" -> NowPlayingScreen(WatchBridgeService.mediaManager)
            "ready" -> ReadyScreen(live, Sport.RUN, false, {}, {})
            "live" -> LiveWorkoutScreen(live, {}, {}, {})
            "paused" -> LiveWorkoutScreen(live.copy(phase = WorkoutRecorder.Phase.PAUSED), {}, {}, {})
            "summary" -> workout?.let { WorkoutSummaryScreen(it.start) {} }
        }
    }

    private fun pretendConnected() {
        val connection = BleConnectionManager(this)
        connection.flow<PhoneBattery?>("_phoneBattery").value =
            PhoneBattery(intent.getIntExtra("battery", 82), intent.getBooleanExtra("charging", false))
        val media = AmsMediaManager(connection)
        media.flow<AmsMediaManager.MediaState>("_state").value = AmsMediaManager.MediaState(
            available = true, playerName = "Music", isPlaying = true, playbackRate = 1f, elapsedSeconds = 74f,
            elapsedReportedAt = SystemClock.elapsedRealtime(), volume = 0.6f, title = "Morning Light",
            artist = "The Examples", durationSeconds = 214f
        )
        val machine = ConnectionStateMachine(connection, BondManager(this))
        machine.flow<ConnectionStateMachine.State>("_state").value = ConnectionStateMachine.State.READY
        val service = WatchBridgeService::class.java
        service.getDeclaredField("connectionManager").apply { isAccessible = true }.set(null, connection)
        for ((name, value) in mapOf("stateMachine" to machine, "mediaManager" to media)) {
            @Suppress("UNCHECKED_CAST")
            val state = service.getDeclaredField("$name\$delegate").apply { isAccessible = true }.get(null)
                as MutableState<Any?>
            state.value = value
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> Any.flow(name: String): MutableStateFlow<T> =
        javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this) as MutableStateFlow<T>
}
