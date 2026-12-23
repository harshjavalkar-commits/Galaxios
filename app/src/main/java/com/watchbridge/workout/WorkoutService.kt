package com.watchbridge.workout

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.wear.ongoing.OngoingActivity
import androidx.wear.ongoing.Status
import com.watchbridge.WatchBridgeApp
import com.watchbridge.phone.PhoneLink
import com.watchbridge.ui.WorkoutActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Keeps a running workout alive with the screen off, and shows it on the watch face. */
class WorkoutService : Service() {

    companion object {
        private const val TAG = "WorkoutService"
        private const val NOTIFICATION_ID = 40
        private const val ACTION_START = "com.watchbridge.workout.START"
        private const val ACTION_FINISH = "com.watchbridge.workout.FINISH"
        private const val EXTRA_SPORT = "sport"
        private const val STEP_MS = 30_000L

        fun start(context: Context, sport: Sport) {
            context.startForegroundService(
                Intent(context, WorkoutService::class.java).setAction(ACTION_START)
                    .putExtra(EXTRA_SPORT, sport.code)
            )
        }

        fun finish(context: Context) {
            runCatching {
                context.startService(Intent(context, WorkoutService::class.java).setAction(ACTION_FINISH))
            }.onFailure { Log.w(TAG, "Couldn't finish", it) }
        }

        fun buzz(context: Context) {
            context.getSystemService(Vibrator::class.java)
                .vibrate(VibrationEffect.createWaveform(longArrayOf(0, 250, 120, 250), -1))
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> start(Sport.of(intent.getIntExtra(EXTRA_SPORT, Sport.OTHER.code)))
            ACTION_FINISH -> scope.launch {
                stayAwake()
                WorkoutRecorder.end(this@WorkoutService)
                PhoneLink.sendWorkouts()
                stopSelf()
            }
            // Android restarted the service without the workout: there's nothing to go on with
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun start(sport: Sport) {
        try {
            var type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH else 0
            if (WorkoutRecorder.usesGps(this, sport)) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(sport), type)
        } catch (e: RuntimeException) {
            // Android refuses when none of the sensor permissions were given
            Log.e(TAG, "Not allowed to run", e)
            WorkoutRecorder.fail("Allow Physical activity and Sensors for Galaxios in the watch's settings.")
            stopSelf()
            return
        }
        stayAwake()
        scope.launch { if (!WorkoutRecorder.start(this@WorkoutService, sport)) stopSelf() }
    }

    /**
     * Only to start and to save. In between the watch collects the readings by itself and wakes
     * the app when there are enough, at a kilometre, or when the screen is turned on.
     */
    @Synchronized
    private fun stayAwake() {
        val lock = wakeLock ?: getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Galaxios::Workout")
            .apply { setReferenceCounted(false) }
            .also { wakeLock = it }
        lock.acquire(STEP_MS)
    }

    override fun onDestroy() {
        wakeLock?.takeIf { it.isHeld }?.release()
        scope.cancel()
        super.onDestroy()
    }

    private fun notification(sport: Sport): Notification {
        val open = PendingIntent.getActivity(
            this, NOTIFICATION_ID, Intent(this, WorkoutActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(this, WatchBridgeApp.SERVICE_CHANNEL_ID)
            .setSmallIcon(sport.icon)
            .setContentTitle(sport.title)
            .setContentText("Recording your workout")
            .setCategory(NotificationCompat.CATEGORY_WORKOUT)
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
        OngoingActivity.Builder(applicationContext, NOTIFICATION_ID, builder)
            .setStaticIcon(sport.icon)
            .setTouchIntent(open)
            .setStatus(
                Status.Builder().addTemplate("#time#")
                    .addPart("time", Status.StopwatchPart(SystemClock.elapsedRealtime())).build()
            )
            .build().apply(applicationContext)
        return builder.build()
    }
}
