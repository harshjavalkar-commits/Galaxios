package com.watchbridge.phone

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import org.json.JSONObject

/**
 * The watch's display and sound settings, changed from the iPhone as Galaxy Wearable does on
 * Android. The names are those Wear OS's own Settings app uses; touch sensitivity is Samsung's
 * alone, so only its watches offer it. Display needs "modify system
 * settings" and the wake and Always On Display switches need secure settings: both are granted
 * once from a computer by install-watch.ps1. What isn't allowed is sent as missing, and the
 * iPhone leaves it out.
 */
object WatchSettings {
    private const val TAG = "WatchSettings"

    private const val BRIGHTNESS = Settings.System.SCREEN_BRIGHTNESS
    private const val AUTO_BRIGHTNESS = Settings.System.SCREEN_BRIGHTNESS_MODE
    private const val TIMEOUT = Settings.System.SCREEN_OFF_TIMEOUT
    private const val TOUCH_SENSITIVITY = "setting_touch_sensitivity_on"
    private const val ALWAYS_ON = "ambient_enabled"
    private const val RAISE_TO_WAKE = "ambient_tilt_to_wake"
    private const val TOUCH_TO_WAKE = "ambient_touch_to_wake"

    /**
     * What phone the watch thinks it has: 1 Android, 2 iPhone (Google's own iOS support). For
     * anything else, the watch face leaves out its "phone disconnected" icon, which the
     * missing Wear OS link would otherwise show all the time.
     */
    private const val PHONE_TYPE = "paired_device_os_type"
    private const val PREFS = "watch_settings"
    private const val KEY_HIDE_ICON = "hide_disconnected_icon"
    private const val KEY_PHONE_TYPE_WAS = "phone_type_was"

    fun hidesDisconnectedIcon(context: Context) =
        canWriteSecure(context) && prefs(context).getBoolean(KEY_HIDE_ICON, true)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun setHidesDisconnectedIcon(context: Context, hide: Boolean) {
        prefs(context).edit().putBoolean(KEY_HIDE_ICON, hide).apply()
        if (hide) keepIconHidden(context) else restorePhoneType(context)
    }

    /** At start, and whenever something sets the phone type back. */
    fun keepIconHidden(context: Context) {
        if (!hidesDisconnectedIcon(context)) return
        runCatching {
            val resolver = context.contentResolver
            val now = Settings.Global.getInt(resolver, PHONE_TYPE, 0)
            if (now == 1 || now == 2) {
                prefs(context).edit().putInt(KEY_PHONE_TYPE_WAS, now).apply()
                Settings.Global.putInt(resolver, PHONE_TYPE, 0)
                Log.i(TAG, "Phone type $now -> 0: no phone-disconnected icon")
            }
        }.onFailure { Log.w(TAG, "Couldn't change the phone type", it) }
    }

    private fun restorePhoneType(context: Context) = runCatching {
        val was = prefs(context).getInt(KEY_PHONE_TYPE_WAS, 1)
        Settings.Global.putInt(context.contentResolver, PHONE_TYPE, was)
    }

    /** The screen timeouts the watch's own Settings offers, in seconds. */
    val timeouts = listOf(15, 30, 60, 120, 300, 600)

    fun canWriteSystem(context: Context) = Settings.System.canWrite(context)

    fun canWriteSecure(context: Context) =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    /** Into the "state" message: "disp" holds only what Galaxios may change. */
    fun fill(context: Context, json: JSONObject) {
        val resolver = context.contentResolver
        val values = JSONObject()
        runCatching {
            if (canWriteSystem(context)) {
                values.put("bright", Settings.System.getInt(resolver, BRIGHTNESS, 128))
                values.put("auto", Settings.System.getInt(resolver, AUTO_BRIGHTNESS, 0) == 1)
                values.put("timeout", Settings.System.getInt(resolver, TIMEOUT, 15_000) / 1000)
                if (WatchModel.isSamsung) values.put("touch", Settings.System.getInt(resolver, TOUCH_SENSITIVITY, 0) == 1)
            }
            if (canWriteSecure(context)) {
                values.put("aod", Settings.Global.getInt(resolver, ALWAYS_ON, 0) == 1)
                values.put("raise", Settings.Global.getInt(resolver, RAISE_TO_WAKE, 1) == 1)
                values.put("tap", Settings.Global.getInt(resolver, TOUCH_TO_WAKE, 1) == 1)
                values.put("noIcon", hidesDisconnectedIcon(context))
            }
            val audio = context.getSystemService(AudioManager::class.java)
            values.put("ring", when (audio.ringerMode) {
                AudioManager.RINGER_MODE_SILENT -> "mute"
                AudioManager.RINGER_MODE_VIBRATE -> "vibrate"
                else -> "sound"
            })
        }.onFailure { Log.w(TAG, "Couldn't read the watch's settings", it) }
        json.put("disp", values)
    }

    /** From the iPhone's "set" message. Returns whether anything changed. */
    fun apply(context: Context, key: String, json: JSONObject): Boolean = runCatching {
        val resolver = context.contentResolver
        fun system(name: String, value: Int) = canWriteSystem(context) && Settings.System.putInt(resolver, name, value)
        fun global(name: String, value: Boolean) =
            canWriteSecure(context) && Settings.Global.putInt(resolver, name, if (value) 1 else 0)
        when (key) {
            "bright" -> system(BRIGHTNESS, json.getInt("v").coerceIn(1, 255)) && system(AUTO_BRIGHTNESS, 0)
            "auto" -> system(AUTO_BRIGHTNESS, if (json.getBoolean("v")) 1 else 0)
            "timeout" -> json.getInt("v").takeIf { it in timeouts }?.let { system(TIMEOUT, it * 1000) } ?: false
            "touch" -> WatchModel.isSamsung && system(TOUCH_SENSITIVITY, if (json.getBoolean("v")) 1 else 0)
            "aod" -> global(ALWAYS_ON, json.getBoolean("v"))
            "raise" -> global(RAISE_TO_WAKE, json.getBoolean("v"))
            "tap" -> global(TOUCH_TO_WAKE, json.getBoolean("v"))
            "noIcon" -> canWriteSecure(context).also { if (it) setHidesDisconnectedIcon(context, json.getBoolean("v")) }
            "ring" -> {
                val audio = context.getSystemService(AudioManager::class.java)
                audio.ringerMode = when (json.getString("v")) {
                    "mute" -> AudioManager.RINGER_MODE_SILENT
                    "vibrate" -> AudioManager.RINGER_MODE_VIBRATE
                    else -> AudioManager.RINGER_MODE_NORMAL
                }
                true
            }
            else -> false
        }
    }.onFailure { Log.w(TAG, "Couldn't change $key", it) }.getOrDefault(false)

    /** Calls [changed] when any of them changes on the watch itself. */
    fun watch(context: Context, changed: () -> Unit) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = changed()
        }
        val resolver = context.contentResolver
        (listOf(BRIGHTNESS, AUTO_BRIGHTNESS, TIMEOUT) + listOfNotNull(TOUCH_SENSITIVITY.takeIf { WatchModel.isSamsung })).forEach {
            resolver.registerContentObserver(Settings.System.getUriFor(it), false, observer)
        }
        listOf(ALWAYS_ON, RAISE_TO_WAKE, TOUCH_TO_WAKE).forEach {
            resolver.registerContentObserver(Settings.Global.getUriFor(it), false, observer)
        }
        resolver.registerContentObserver(
            Settings.Global.getUriFor(PHONE_TYPE), false,
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) = keepIconHidden(context)
            }
        )
        keepIconHidden(context)
    }
}
