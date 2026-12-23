package com.watchbridge.phone

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import androidx.core.app.NotificationCompat
import com.watchbridge.R
import com.watchbridge.WatchBridgeApp
import com.watchbridge.ui.FindWatchActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Find my watch: rings at full volume until it's found, at most a minute. */
object WatchRinger {
    private const val TAG = "WatchRinger"
    private const val NOTIFICATION_ID = 41
    private const val LONGEST_MS = 60_000L

    private val handler = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var volumeBefore: Int? = null
    private val _ringing = MutableStateFlow(false)
    val ringing: StateFlow<Boolean> = _ringing.asStateFlow()

    fun start(context: Context) {
        val app = context.applicationContext
        handler.post {
            if (_ringing.value) return@post
            _ringing.value = true
            play(app)
            val vibrator = app.getSystemService(Vibrator::class.java)
            val effect = VibrationEffect.createWaveform(longArrayOf(0, 600, 400), 0)
            if (Build.VERSION.SDK_INT >= 33) {
                // Also during Do Not Disturb
                vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
            } else {
                vibrator.vibrate(effect)
            }
            show(app)
            handler.postDelayed({ stop(app) }, LONGEST_MS)
        }
    }

    fun stop(context: Context) {
        val app = context.applicationContext
        handler.post {
            if (!_ringing.value) return@post
            _ringing.value = false
            handler.removeCallbacksAndMessages(null)
            player?.release()
            player = null
            volumeBefore?.let {
                app.getSystemService(AudioManager::class.java).setStreamVolume(AudioManager.STREAM_ALARM, it, 0)
            }
            volumeBefore = null
            app.getSystemService(Vibrator::class.java).cancel()
            app.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        }
    }

    private fun play(context: Context) {
        val audio = context.getSystemService(AudioManager::class.java)
        // Not every watch has a sound of its own for alarms
        val sound = RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_RINGTONE)
            ?: return
        runCatching {
            volumeBefore = audio.getStreamVolume(AudioManager.STREAM_ALARM)
            audio.setStreamVolume(
                AudioManager.STREAM_ALARM, audio.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0
            )
            player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
                )
                setDataSource(context, sound)
                isLooping = true
                prepare()
                start()
            }
        }.onFailure { Log.w(TAG, "No sound, only vibration", it) }
    }

    private fun show(context: Context) {
        val open = PendingIntent.getActivity(
            context, NOTIFICATION_ID,
            Intent(context, FindWatchActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        context.getSystemService(NotificationManager::class.java).notify(
            NOTIFICATION_ID,
            NotificationCompat.Builder(context, WatchBridgeApp.FIND_WATCH_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_phone)
                .setContentTitle("Here I am")
                .setContentText("Your iPhone is looking for this watch")
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setContentIntent(open)
                .setFullScreenIntent(open, true)
                .setAutoCancel(true)
                .build()
        )
    }
}
