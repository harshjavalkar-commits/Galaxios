package com.watchbridge.phone

import android.os.Build

/**
 * Which watch Galaxios runs on. The bridge itself only uses standard Bluetooth and Wear OS, so
 * any watch on Wear OS 4 or newer works; this is for the few settings and words that differ.
 */
object WatchModel {
    /** Samsung's own settings (touch sensitivity, its Alarm app) exist only on its watches. */
    val isSamsung: Boolean get() = Build.MANUFACTURER.equals("samsung", ignoreCase = true)

    /** Google's Pixel Watch, such as the Pixel Watch 5. */
    val isPixel: Boolean
        get() = Build.MANUFACTURER.equals("google", ignoreCase = true) && Build.MODEL.contains("Pixel", ignoreCase = true)

    /** What to call the watch in a sentence: "Galaxy Watch", "Pixel Watch" or "watch". */
    val family: String
        get() = when {
            isSamsung -> "Galaxy Watch"
            isPixel -> "Pixel Watch"
            else -> "watch"
        }
}
