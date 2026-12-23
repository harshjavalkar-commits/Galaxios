package com.watchbridge.service

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import com.watchbridge.tile.ReconnectActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Which phone the watch works with. On Android the iPhone stays connected but quiet: no
 * notifications, call screens or music from it. So switching back is instant, and health and
 * battery keep reaching the iPhone. (Closing the link instead made reconnects fail for up to a
 * minute.) The Android phone itself is connected by Wear OS, not here.
 */
object PhoneSwitch {

    enum class Phone { IPHONE, ANDROID }

    private const val PREFS_NAME = "watchbridge_settings"
    private const val KEY_ANDROID = "use_android_phone"

    private var flow: MutableStateFlow<Phone>? = null

    @Synchronized
    private fun mutable(context: Context): MutableStateFlow<Phone> = flow ?: MutableStateFlow(
        if (prefs(context).getBoolean(KEY_ANDROID, false)) Phone.ANDROID else Phone.IPHONE
    ).also { flow = it }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun current(context: Context): StateFlow<Phone> = mutable(context).asStateFlow()

    fun isAndroid(context: Context): Boolean = mutable(context).value == Phone.ANDROID

    /** The running service follows this; see WatchBridgeService. */
    fun use(context: Context, phone: Phone) {
        prefs(context).edit().putBoolean(KEY_ANDROID, phone == Phone.ANDROID).apply()
        mutable(context).value = phone
    }
}

/** Invisible activity behind the tile's button (tiles can only start activities). */
class UseAndroidActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PhoneSwitch.use(this, PhoneSwitch.Phone.ANDROID)
        Toast.makeText(this, "Using Android", Toast.LENGTH_SHORT).show()
        finish()
    }
}

/** The way back; also reconnects to the paired iPhone if it isn't connected. */
fun switchToIphone(context: Context) {
    PhoneSwitch.use(context, PhoneSwitch.Phone.IPHONE)
    context.startActivity(
        Intent(context, ReconnectActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )
}
