package com.watchbridge.phone

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.watchbridge.complication.Complications
import com.watchbridge.health.ActivityGoals
import com.watchbridge.health.HealthGattServer
import com.watchbridge.health.MissedActivity
import com.watchbridge.service.WatchBridgeService
import com.watchbridge.tile.ActivityTileService
import com.watchbridge.tile.TodayTileService
import com.watchbridge.workout.WorkoutFormat
import com.watchbridge.workout.Units
import com.watchbridge.workout.WorkoutStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import kotlin.concurrent.thread
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Talks with the Galaxios app on the iPhone, over [HealthGattServer]'s message channel.
 * A message is JSON with its kind in "t", or starts with a letter for something larger:
 * W for a workout, M for a workout's map, P for a camera picture. Must match Messages.swift.
 */
object PhoneLink {
    private const val TAG = "PhoneLink"
    private const val PREFS_NAME = "phone_link"
    private const val KEY_WEATHER = "weather"
    private const val KEY_AGENDA = "agenda"
    private const val KEY_VERSE = "verse"
    private const val KEY_SHORTCUTS = "shortcuts"
    private const val KEY_PROFILE = "profile"
    private const val KEY_READINGS = "pending_readings"
    private const val KEY_MAX_HEART_RATE = "max_heart_rate"
    private const val DEFAULT_MAX_HEART_RATE = 190
    private const val KEY_UNITS = "units"
    private const val KEY_STEP_GOAL = "step_goal"
    private const val DEFAULT_STEP_GOAL = 8000
    private const val KEY_MISSED = "missed"
    private const val KEY_MOVE_GOAL = "move_goal"
    private const val KEY_EXERCISE_GOAL = "exercise_goal"
    private const val KEY_STAND_GOAL = "stand_goal"
    private const val LARGEST_MESSAGE = Sharing.LARGEST_FILE + 64 * 1024
    private const val LARGE_MESSAGE_PIECES = 40

    enum class Camera {
        OFF, WAITING,
        /** The app isn't on the iPhone's screen: there's a notification to tap. */
        TAP_PHONE,
        /** The iPhone app may not use the camera. */
        NOT_ALLOWED, ON
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val joiner = Framing.Joiner(LARGEST_MESSAGE)
    private val sendingWorkouts = Mutex()
    private lateinit var app: Context
    private val prefs get() = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _connected = MutableStateFlow(false)
    /** The iPhone app is listening. */
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    private val _weather = MutableStateFlow<Weather?>(null)
    val weather: StateFlow<Weather?> = _weather.asStateFlow()

    private val _agenda = MutableStateFlow<Agenda?>(null)
    val agenda: StateFlow<Agenda?> = _agenda.asStateFlow()

    private val _verse = MutableStateFlow<Verse?>(null)
    /** Today's verse from the Quran, or the last one the iPhone sent. */
    val verse: StateFlow<Verse?> = _verse.asStateFlow()

    private val _maxHeartRate = MutableStateFlow(DEFAULT_MAX_HEART_RATE)
    val maxHeartRate: StateFlow<Int> = _maxHeartRate.asStateFlow()

    private val _units = MutableStateFlow(Units.KILOMETRES)
    /** As on the iPhone, or as the watch's region has it until that's known. */
    val units: StateFlow<Units> = _units.asStateFlow()

    private val _stepGoal = MutableStateFlow(DEFAULT_STEP_GOAL)
    /** Steps a day, as set on the iPhone. */
    val stepGoal: StateFlow<Int> = _stepGoal.asStateFlow()

    private val _activityGoals = MutableStateFlow(ActivityGoals())
    /** Of the three rings, as set on the iPhone. */
    val activityGoals: StateFlow<ActivityGoals> = _activityGoals.asStateFlow()

    private val _missed = MutableStateFlow(MissedActivity())
    /** Walks without the watch, as the iPhone counted them. */
    val missed: StateFlow<MissedActivity> = _missed.asStateFlow()

    private val _phoneRinging = MutableStateFlow(false)
    val phoneRinging: StateFlow<Boolean> = _phoneRinging.asStateFlow()

    private val _camera = MutableStateFlow(Camera.OFF)
    val camera: StateFlow<Camera> = _camera.asStateFlow()

    private val _transferring = MutableStateFlow(false)
    /** A file or another large message is on its way, either way: worth the fast pace. */
    val transferring: StateFlow<Boolean> = _transferring.asStateFlow()
    private var piecesInMessage = 0

    private val _reminderAnswer = MutableStateFlow<String?>(null)
    /** What the iPhone said about the last reminder sent to it. */
    val reminderAnswer: StateFlow<String?> = _reminderAnswer.asStateFlow()

    private val _shortcuts = MutableStateFlow<List<String>>(emptyList())
    /** The iPhone's shortcuts chosen in its app, to run from the watch. */
    val shortcuts: StateFlow<List<String>> = _shortcuts.asStateFlow()

    /** Height, weight, sex and age from the iPhone's Health, for body composition. */
    data class Profile(val height: Float, val weight: Float, val male: Boolean, val age: Int) {
        companion object {
            fun parse(json: JSONObject) = Profile(
                json.getDouble("h").toFloat(), json.getDouble("w").toFloat(), json.optBoolean("male", true),
                json.optInt("age", 30)
            ).takeIf { it.height in 50f..260f && it.weight in 20f..400f }
        }
    }
    private val _profile = MutableStateFlow<Profile?>(null)
    val profile: StateFlow<Profile?> = _profile.asStateFlow()

    private val _shortcutAnswer = MutableStateFlow<String?>(null)
    /** What the iPhone said about the last shortcut asked for. */
    val shortcutAnswer: StateFlow<String?> = _shortcutAnswer.asStateFlow()

    private val _preview = MutableStateFlow<Bitmap?>(null)
    val preview: StateFlow<Bitmap?> = _preview.asStateFlow()

    /** Called once, when the app's process starts. */
    fun init(context: Context) {
        app = context.applicationContext
        _maxHeartRate.value = prefs.getInt(KEY_MAX_HEART_RATE, DEFAULT_MAX_HEART_RATE)
        _stepGoal.value = prefs.getInt(KEY_STEP_GOAL, DEFAULT_STEP_GOAL)
        _activityGoals.value = ActivityGoals().let {
            ActivityGoals(
                prefs.getInt(KEY_MOVE_GOAL, it.move), prefs.getInt(KEY_EXERCISE_GOAL, it.exercise),
                prefs.getInt(KEY_STAND_GOAL, it.stand)
            )
        }
        _units.value = Units.of(prefs.getString(KEY_UNITS, null)) ?: Units.default(app)
        _weather.value = saved(KEY_WEATHER, Weather::parse)
        _agenda.value = saved(KEY_AGENDA, Agenda::parse)
        _verse.value = saved(KEY_VERSE, Verse::parse)
        _shortcuts.value = saved(KEY_SHORTCUTS, ::shortcutNames).orEmpty()
        _profile.value = saved(KEY_PROFILE, Profile::parse)
        _missed.value = saved(KEY_MISSED, MissedActivity::parse) ?: MissedActivity()
        val quiet = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = sendState()
        }
        app.registerReceiver(
            quiet,
            IntentFilter(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED).apply {
                addAction(NotificationManager.ACTION_NOTIFICATION_POLICY_ACCESS_GRANTED_CHANGED)
                addAction(android.media.AudioManager.RINGER_MODE_CHANGED_ACTION)
            },
            Context.RECEIVER_NOT_EXPORTED
        )
        // Display settings changed on the watch, or from the iPhone: tell the iPhone what they are now
        WatchSettings.watch(app) { sendState() }
        WatchAlarms.watch(app) { sendState() }
        WatchApps.watch(app) { if (appsWanted) sendApps(icons = false) }
    }

    /** The iPhone has the apps page open, or did this session. */
    @Volatile private var appsWanted = false

    private fun sendApps(icons: Boolean) {
        if (!connected.value) return
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val list = WatchApps.list(app)
            send("apps") { list.keys().forEach { put(it, list.get(it)) } }
            if (icons) {
                val names = (0 until list.getJSONArray("apps").length()).map { list.getJSONArray("apps").getJSONObject(it).getString("p") }
                WatchApps.icons(app, names).forEach { batch -> send("appIcons") { put("icons", batch.getJSONObject("icons")) } }
            }
        }
    }

    private fun <T> saved(key: String, parse: (JSONObject) -> T): T? = prefs.getString(key, null)?.let {
        runCatching { parse(JSONObject(it)) }.getOrNull()
    }

    // --- Sending -------------------------------------------------------------------------------

    private fun send(kind: String, fill: JSONObject.() -> Unit = {}) {
        val message = JSONObject().put("t", kind).apply(fill).toString().toByteArray()
        scope.launch {
            if (HealthGattServer.instance?.sendMessage(message) != true) Log.i(TAG, "'$kind' not sent")
        }
    }

    fun findPhone(on: Boolean) {
        _phoneRinging.value = on && connected.value
        send("find") { put("on", on) }
    }

    /** Text for the iPhone's clipboard. */
    fun sendText(text: String): Boolean {
        if (!connected.value) return false
        send("clip") { put("text", text) }
        return true
    }

    /** A file for the iPhone: photos go to its Photos, the rest to Files. Returns once sent. */
    suspend fun sendFile(name: String, type: String, bytes: ByteArray): Boolean {
        if (!connected.value) return false
        _transferring.value = true
        return try {
            HealthGattServer.instance?.sendMessage(Sharing.fileMessage(name, type, bytes)) == true
        } finally {
            _transferring.value = false
        }
    }

    /** Words for the iPhone's Reminders; it finds the date and time in them. */
    fun addReminder(text: String): Boolean {
        if (!connected.value) return false
        _reminderAnswer.value = null
        send("remind") { put("text", text) }
        return true
    }

    fun clearReminderAnswer() {
        _reminderAnswer.value = null
    }

    /** Runs one of the iPhone's shortcuts, by its name in the Shortcuts app. */
    fun runShortcut(name: String): Boolean {
        if (!connected.value) return false
        _shortcutAnswer.value = null
        send("run") { put("name", name) }
        return true
    }

    fun clearShortcutAnswer() {
        _shortcutAnswer.value = null
    }

    private fun shortcutNames(json: JSONObject): List<String> {
        val names = json.optJSONArray("names") ?: return emptyList()
        return (0 until names.length()).map { names.getString(it) }
    }

    fun refreshWeather() = send("weather")

    /** The iPhone sends its calendar again, also when nothing changed. */
    fun refreshAgenda() = send("agenda?")

    /** Is the iPhone charging? Answered at once, also when its app is closed. */
    fun askBattery() {
        if (connected.value) send("battery")
    }

    fun completeReminder(id: String) {
        _agenda.value = _agenda.value?.let { it.copy(reminders = it.reminders.filterNot { todo -> todo.id == id }) }
        send("done") { put("id", id) }
    }

    fun openCamera() {
        _preview.value = null
        _camera.value = Camera.WAITING
        send("cam") { put("do", "open") }
    }

    fun takePhoto() = send("cam") { put("do", "shot") }

    private val _recording = MutableStateFlow(false)
    /** The iPhone is recording a video for the watch. */
    val recording: StateFlow<Boolean> = _recording.asStateFlow()

    fun recordVideo(on: Boolean) = send("cam") { put("do", if (on) "rec" else "stop") }
    fun flipCamera() = send("cam") { put("do", "flip") }

    fun closeCamera() {
        if (_camera.value == Camera.OFF) return
        _camera.value = Camera.OFF
        _recording.value = false
        _preview.value = null
        send("cam") { put("do", "close") }
    }

    private fun pendingReadings(): List<JSONObject> = runCatching {
        val saved = org.json.JSONArray(prefs.getString(KEY_READINGS, "[]"))
        List(saved.length()) { saved.getJSONObject(it) }
    }.getOrDefault(emptyList())

    /** From Galaxios Health. Kept until the iPhone says it has it, so none is lost while apart. */
    fun sendReading(reading: JSONObject) {
        synchronized(this) {
            val all = (pendingReadings().filter { it.optString("id") != reading.optString("id") } + reading)
                // Automatic ones mustn't push out an ECG while the iPhone is away
                .groupBy { it.has("auto") }.values.flatMap { it.takeLast(200) }
            prefs.edit().putString(KEY_READINGS, org.json.JSONArray(all).toString()).apply()
        }
        sendReadings()
    }

    private fun sendReadings() {
        if (!connected.value) return
        pendingReadings().forEach { reading ->
            send("reading") { reading.keys().forEach { key -> put(key, reading.get(key)) } }
        }
    }

    /** What the iPhone's switches show. */
    fun sendState() {
        if (!connected.value) return
        val quiet = DoNotDisturb.isOn(app)
        val allowed = DoNotDisturb.isAllowed(app)
        send("state") {
            put("dnd", quiet)
            put("dndAllowed", allowed)
            WatchSettings.fill(app, this)
            HealthSensors.fill(app, this)
            WatchAlarms.fill(app, this)
        }
    }

    /** The watch's settings, when they changed since the iPhone last got them. */
    fun sendBackup() {
        if (!connected.value || !Backup.hasAsked(app)) return
        val snapshot = Backup.changed(app) ?: return
        scope.launch {
            val message = JSONObject().put("t", "backup").put("prefs", snapshot).toString().toByteArray()
            if (HealthGattServer.instance?.sendMessage(message) == true) Backup.markSent(app, snapshot)
        }
    }

    /** Sends finished workouts the iPhone doesn't have yet. It confirms each one. */
    fun sendWorkouts() {
        scope.launch {
            if (!connected.value || !sendingWorkouts.tryLock()) return@launch
            try {
                val store = WorkoutStore.get(app)
                for (id in store.waiting()) {
                    val bytes = store.bytes(id) ?: continue
                    if (HealthGattServer.instance?.sendMessage(bytes) != true) break
                    Log.i(TAG, "Sent the workout $id, ${bytes.size} bytes")
                }
            } finally {
                sendingWorkouts.unlock()
            }
        }
    }

    // --- Receiving -----------------------------------------------------------------------------

    /** From the GATT server: the iPhone app started or stopped listening. */
    fun onConnected(on: Boolean) {
        if (_connected.value == on) return
        _connected.value = on
        Log.i(TAG, "iPhone app ${if (on) "listening" else "gone"}")
        if (!on) {
            joiner.reset()
            _transferring.value = false
            _phoneRinging.value = false
            if (_camera.value != Camera.OFF) _camera.value = Camera.WAITING
        } else if (_camera.value != Camera.OFF) {
            openCamera()
        }
    }

    /** One piece of a message; called on one thread, in order. */
    fun receive(piece: ByteArray) {
        // Many pieces in: a large message, so the link speeds up until it's complete
        val flags = piece.firstOrNull()?.toInt() ?: 0
        if (flags and 1 != 0) piecesInMessage = 0
        if (++piecesInMessage == LARGE_MESSAGE_PIECES) _transferring.value = true
        if (flags and 2 != 0) _transferring.value = false
        val message = joiner.add(piece) ?: return
        runCatching {
            when (message.firstOrNull()) {
                '{'.code.toByte() -> handle(JSONObject(String(message)))
                'M'.code.toByte() -> {
                    val id = ByteBuffer.wrap(message, 1, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                    WorkoutStore.get(app).saveMap(id, message.copyOfRange(5, message.size))
                }
                'F'.code.toByte() -> Sharing.receiveFile(app, message)
                'P'.code.toByte() -> if (_camera.value != Camera.OFF) {
                    _camera.value = Camera.ON
                    BitmapFactory.decodeByteArray(message, 1, message.size - 1)?.let { _preview.value = it }
                }
                else -> Log.w(TAG, "Unknown message")
            }
        }.onFailure { Log.w(TAG, "Couldn't read a message", it) }
    }

    private fun handle(json: JSONObject) {
        val kind = json.getString("t")
        if (kind != "cam") Log.i(TAG, "Received '$kind'")
        when (kind) {
            "hello" -> {
                HealthSensors.askNight(app)
                json.optInt("maxHR").takeIf { it in 100..230 }?.let {
                    _maxHeartRate.value = it
                    prefs.edit().putInt(KEY_MAX_HEART_RATE, it).apply()
                }
                Units.of(json.optString("units"))?.let {
                    _units.value = it
                    prefs.edit().putString(KEY_UNITS, it.code).apply()
                }
                json.optInt("goal").takeIf { it in 500..100_000 }?.let {
                    _stepGoal.value = it
                    prefs.edit().putInt(KEY_STEP_GOAL, it).apply()
                    Complications.updateHealth(app)
                }
                // An older iPhone app doesn't say: keep what there is
                val old = _activityGoals.value
                _activityGoals.value = ActivityGoals(
                    json.optInt("move").takeIf { it in 10..5000 } ?: old.move,
                    json.optInt("exercise").takeIf { it in 1..600 } ?: old.exercise,
                    json.optInt("stand").takeIf { it in 1..24 } ?: old.stand
                ).also {
                    prefs.edit().putInt(KEY_MOVE_GOAL, it.move).putInt(KEY_EXERCISE_GOAL, it.exercise)
                        .putInt(KEY_STAND_GOAL, it.stand).apply()
                }
                // A newly installed iPhone app has none of them: send them all again
                if (json.optBoolean("fresh")) {
                    WorkoutStore.get(app).forgetSynced()
                    Backup.forgetSent(app)
                }
                // The first time: the iPhone may have this watch's settings from before a reset
                if (!Backup.hasAsked(app)) send("restore?") else sendBackup()
                json.optJSONObject("profile")?.let { p ->
                    _profile.value = Profile.parse(p)
                    prefs.edit().putString(KEY_PROFILE, p.toString()).apply()
                }
                ActivityTileService.requestUpdate(app)
                sendState()
                sendWorkouts()
                sendReadings()
            }
            "ack" -> WorkoutStore.get(app).markSynced(json.getLong("id"))
            // Saved in the iPhone's Health: no need to send it again
            "gotReading" -> synchronized(this) {
                val id = json.getString("id")
                val left = pendingReadings().filter { it.optString("id") != id }
                prefs.edit().putString(KEY_READINGS, org.json.JSONArray(left).toString()).apply()
            }
            "measure" -> send("measuring") {
                put("kind", json.getString("kind"))
                put("ok", HealthSensors.startFromPhone(app, json.getString("kind"), json.optInt("minutes")))
            }
            "night" -> HealthSensors.setNight(app, json)
            "apps?" -> {
                appsWanted = true
                sendApps(icons = json.optBoolean("icons", true))
            }
            "openApp" -> send("done") { put("what", "openApp"); put("ok", WatchApps.open(app, json.getString("p"))) }
            "uninstall" -> send("done") { put("what", "uninstall"); put("ok", WatchApps.uninstall(app, json.getString("p"))) }
            "alarm" -> send("done") { put("what", "alarm"); put("ok", WatchAlarms.set(app, json)) }
            "alarms" -> send("done") { put("what", "alarms"); put("ok", WatchAlarms.show(app)) }
            "music" -> {
                val list = json.optJSONArray("files") ?: return
                val files = (0 until list.length()).map { list.getJSONObject(it) }
                    .map { WatchMusic.File(it.getString("url"), it.getString("name"), it.optLong("size")) }
                scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    val result = runCatching {
                        WatchMusic.fetch(app, files) { i, n, name, fraction ->
                            send("musicProgress") { put("i", i); put("n", n); put("name", name); put("f", fraction) }
                        }
                    }
                    send("musicDone") {
                        put("ok", result.isSuccess)
                        result.getOrNull()?.let { put("count", it) }
                        result.exceptionOrNull()?.let { put("error", it.message ?: "The watch couldn't get the songs.") }
                    }
                }
            }
            "restore" -> {
                Backup.markAsked(app)
                json.optJSONObject("prefs")?.let { saved ->
                    val count = Backup.restore(app, saved)
                    Log.i(TAG, "Restored $count settings from the iPhone")
                    if (count > 0) Sharing.notifyRestored(app)
                }
                sendBackup()
            }
            "reminded" -> _reminderAnswer.value = json.optString("say").ifBlank { null }
            "ran" -> _shortcutAnswer.value = json.optString("say").ifBlank { null }
            "shortcuts" -> {
                _shortcuts.value = shortcutNames(json)
                prefs.edit().putString(KEY_SHORTCUTS, json.toString()).apply()
            }
            "clip" -> Sharing.receiveText(app, json.getString("text"))
            "find" -> if (json.getBoolean("on")) WatchRinger.start(app) else WatchRinger.stop(app)
            "ringing" -> _phoneRinging.value = json.getBoolean("on")
            "battery" -> WatchBridgeService.connectionManager?.setPhoneCharging(json.getBoolean("charging"))
            "dnd" -> {
                DoNotDisturb.set(app, json.getBoolean("on"))
                sendState()
            }
            // A display or sound setting changed on the iPhone
            "set" -> if (!WatchSettings.apply(app, json.getString("k"), json)) sendState()
            "weather" -> {
                _weather.value = Weather.parse(json)
                prefs.edit().putString(KEY_WEATHER, json.toString()).apply()
                updateGlances()
            }
            "missed" -> {
                _missed.value = MissedActivity.parse(json)
                prefs.edit().putString(KEY_MISSED, json.toString()).apply()
                ActivityTileService.requestUpdate(app)
                Complications.updateHealth(app)
            }
            "verse" -> {
                _verse.value = Verse.parse(json)
                prefs.edit().putString(KEY_VERSE, json.toString()).apply()
            }
            "agenda" -> {
                _agenda.value = Agenda.parse(json)
                prefs.edit().putString(KEY_AGENDA, json.toString()).apply()
                updateGlances()
                // The next two weeks, for the watch's own Calendar (older iPhone apps don't send them)
                WatchCalendar.parse(json.optJSONArray("week"))?.let { week ->
                    thread(name = "WatchCalendar") { WatchCalendar.mirror(app, week) }
                }
            }
            // Turned off on the iPhone: don't keep showing what it was
            "forget" -> {
                val what = json.getString("what")
                prefs.edit().remove(what).apply()
                if (what == KEY_WEATHER) _weather.value = null
                if (what == KEY_AGENDA) {
                    _agenda.value = null
                    thread(name = "WatchCalendar") { WatchCalendar.mirror(app, emptyList()) }
                }
                if (what == KEY_VERSE) _verse.value = null
                updateGlances()
            }
            "cam" -> if (_camera.value != Camera.OFF) {
                _recording.value = json.optBoolean("rec")
                _camera.value = when (json.getString("s")) {
                    "on" -> Camera.ON
                    "tap" -> Camera.TAP_PHONE
                    "denied" -> Camera.NOT_ALLOWED
                    else -> Camera.WAITING
                }
            }
        }
    }

    /** The tile and the watch face. */
    private fun updateGlances() {
        TodayTileService.requestUpdate(app)
        Complications.update(app)
    }
}
