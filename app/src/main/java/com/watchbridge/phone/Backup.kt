package com.watchbridge.phone

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * The watch's settings, kept on the iPhone, so a reset or a new watch gets them back. Health
 * data and workouts are on the iPhone already (in Health and in Galaxios), so only the choices
 * made on the watch travel: alerts, muted apps, notifications. Sent only when they changed.
 */
object Backup {
    private const val PREFS = "backup"
    private const val KEY_ASKED = "asked"
    private const val KEY_SENT = "sent"

    /** Settings files that are backed up, and keys in them that belong to this watch only. */
    private val FILES = mapOf(
        "watchbridge_settings" to setOf("onboarding_complete", "call_permissions_asked"),
        "morning" to setOf("shown_day")
    )

    /** Each value as [type, value], so it comes back as what it was. */
    fun snapshot(context: Context): JSONObject = JSONObject().apply {
        for ((file, skipped) in FILES) {
            val values = JSONObject()
            for ((key, value) in context.getSharedPreferences(file, Context.MODE_PRIVATE).all) {
                if (key in skipped || value == null) continue
                values.put(key, when (value) {
                    is Boolean -> JSONArray().put("b").put(value)
                    is Int -> JSONArray().put("i").put(value)
                    is Long -> JSONArray().put("l").put(value)
                    is Float -> JSONArray().put("f").put(value.toDouble())
                    is String -> JSONArray().put("s").put(value)
                    is Set<*> -> JSONArray().put("set").put(JSONArray(value.map { it.toString() }))
                    else -> continue
                })
            }
            put(file, values)
        }
    }

    /** Puts saved settings back. Returns how many there were. */
    fun restore(context: Context, saved: JSONObject): Int {
        var count = 0
        for (file in FILES.keys) {
            val values = saved.optJSONObject(file) ?: continue
            val editor = context.getSharedPreferences(file, Context.MODE_PRIVATE).edit()
            for (key in values.keys()) {
                val entry = values.optJSONArray(key) ?: continue
                if (put(editor, key, entry)) count++
            }
            editor.apply()
        }
        return count
    }

    private fun put(editor: SharedPreferences.Editor, key: String, entry: JSONArray): Boolean {
        when (entry.optString(0)) {
            "b" -> editor.putBoolean(key, entry.getBoolean(1))
            "i" -> editor.putInt(key, entry.getInt(1))
            "l" -> editor.putLong(key, entry.getLong(1))
            "f" -> editor.putFloat(key, entry.getDouble(1).toFloat())
            "s" -> editor.putString(key, entry.getString(1))
            "set" -> {
                val items = entry.getJSONArray(1)
                editor.putStringSet(key, List(items.length()) { items.getString(it) }.toSet())
            }
            else -> return false
        }
        return true
    }

    /** Asked the iPhone for a backup once, the first time this install met it. */
    fun hasAsked(context: Context) = prefs(context).getBoolean(KEY_ASKED, false)

    fun markAsked(context: Context) = prefs(context).edit().putBoolean(KEY_ASKED, true).apply()

    /** The snapshot when it differs from what the iPhone has, else null. */
    fun changed(context: Context): JSONObject? {
        val snapshot = snapshot(context)
        val text = snapshot.toString()
        return if (prefs(context).getString(KEY_SENT, null) == text) null else snapshot
    }

    fun markSent(context: Context, snapshot: JSONObject) =
        prefs(context).edit().putString(KEY_SENT, snapshot.toString()).apply()

    /** A new iPhone app has none: send it again. */
    fun forgetSent(context: Context) = prefs(context).edit().remove(KEY_SENT).apply()

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
