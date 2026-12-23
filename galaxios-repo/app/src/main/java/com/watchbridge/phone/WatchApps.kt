package com.watchbridge.phone

import android.app.AlarmManager
import android.app.usage.StorageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.os.UserHandle
import android.provider.AlarmClock
import android.os.storage.StorageManager
import android.util.Base64
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/** The watch's apps, for the iPhone: what's there, how big, and removing them. */
object WatchApps {
    private const val TAG = "WatchApps"
    private const val ICON = 64

    private fun launchable(context: Context) = context.packageManager.queryIntentActivities(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
    ).map { it.activityInfo.applicationInfo }.distinctBy { it.packageName }

    /** Bytes of the app, its data and cache; null without usage access. */
    private fun size(context: Context, info: ApplicationInfo): Long? = runCatching {
        val stats = context.getSystemService(StorageStatsManager::class.java)
            .queryStatsForPackage(StorageManager.UUID_DEFAULT, info.packageName, UserHandle.getUserHandleForUid(info.uid))
        stats.appBytes + stats.dataBytes + stats.cacheBytes
    }.getOrNull()

    fun list(context: Context): JSONObject {
        val pm = context.packageManager
        val apps = JSONArray()
        launchable(context).forEach { info ->
            val system = info.flags and ApplicationInfo.FLAG_SYSTEM != 0 && info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP == 0
            apps.put(JSONObject().apply {
                put("p", info.packageName)
                put("n", pm.getApplicationLabel(info).toString())
                runCatching { pm.getPackageInfo(info.packageName, 0).versionName }.getOrNull()?.let { put("v", it) }
                size(context, info)?.let { put("b", it) }
                put("sys", system)
            })
        }
        val disk = StatFs(Environment.getDataDirectory().path)
        return JSONObject().put("apps", apps).put("total", disk.totalBytes).put("free", disk.availableBytes)
    }

    /** Small icons, a few at a time, after the list. */
    fun icons(context: Context, packages: List<String>): List<JSONObject> {
        val pm = context.packageManager
        return packages.chunked(8).map { chunk ->
            val icons = JSONObject()
            chunk.forEach { name ->
                runCatching {
                    val drawable = pm.getApplicationIcon(name)
                    val bitmap = Bitmap.createBitmap(ICON, ICON, Bitmap.Config.ARGB_8888)
                    drawable.setBounds(0, 0, ICON, ICON)
                    drawable.draw(Canvas(bitmap))
                    val png = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
                    icons.put(name, Base64.encodeToString(png, Base64.NO_WRAP))
                }
            }
            JSONObject().put("icons", icons)
        }
    }

    fun open(context: Context, name: String): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(name) ?: return false
        val label = runCatching { context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(name, 0)) }
            .getOrDefault(name)
        return WatchLauncher.open(context, intent, label.toString(), "Your iPhone opened it. Tap to see it.")
    }

    /** Android asks on the watch before it removes anything. */
    fun uninstall(context: Context, name: String): Boolean {
        val info = runCatching { context.packageManager.getApplicationInfo(name, 0) }.getOrNull() ?: return false
        if (info.flags and ApplicationInfo.FLAG_SYSTEM != 0 || name == context.packageName) return false
        val label = context.packageManager.getApplicationLabel(info)
        return WatchLauncher.open(
            context, Intent(Intent.ACTION_DELETE, Uri.parse("package:$name")),
            "Uninstall $label?", "Your iPhone asked to remove it. Tap to choose."
        )
    }

    /** Apps coming and going, while the iPhone is looking. */
    fun watch(context: Context, changed: () -> Unit) {
        context.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = changed()
        }, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
        }, Context.RECEIVER_NOT_EXPORTED)
    }
}

/**
 * Alarms in the watch's own Alarm app. Samsung keeps the list to itself, so the iPhone sees the
 * next one, as Android tells any app, and can add alarms the standard way.
 */
object WatchAlarms {
    private const val SAMSUNG = "com.samsung.android.watch.alarm"

    fun fill(context: Context, json: JSONObject) {
        context.getSystemService(AlarmManager::class.java).nextAlarmClock?.let { next ->
            json.put("alarm", next.triggerTime / 1000)
        }
    }

    private fun intent(context: Context, action: String): Intent = Intent(action).apply {
        if (context.packageManager.resolveActivity(Intent(action).setPackage(SAMSUNG), 0) != null) setPackage(SAMSUNG)
    }

    /** [days]: Calendar's 1 (Sunday) to 7. */
    fun set(context: Context, json: JSONObject): Boolean {
        val intent = intent(context, AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, json.getInt("h"))
            .putExtra(AlarmClock.EXTRA_MINUTES, json.getInt("m"))
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        json.optString("label").takeIf { it.isNotBlank() }?.let { intent.putExtra(AlarmClock.EXTRA_MESSAGE, it) }
        json.optJSONArray("days")?.let { days ->
            intent.putExtra(AlarmClock.EXTRA_DAYS, ArrayList((0 until days.length()).map { days.getInt(it) }))
        }
        val time = "%d:%02d".format(json.getInt("h"), json.getInt("m"))
        Log.i("WatchAlarms", "Alarm at $time from the iPhone")
        return WatchLauncher.open(context, intent, "Alarm at $time", "Your iPhone set an alarm. Tap to add it.")
    }

    fun show(context: Context): Boolean =
        WatchLauncher.open(context, intent(context, AlarmClock.ACTION_SHOW_ALARMS), "Alarms", "Your iPhone opened your alarms.")

    fun watch(context: Context, changed: () -> Unit) {
        context.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = changed()
        }, IntentFilter(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED), Context.RECEIVER_EXPORTED)
    }
}
