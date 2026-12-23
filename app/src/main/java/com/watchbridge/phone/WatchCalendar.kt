package com.watchbridge.phone

import android.Manifest
import android.content.ContentProviderOperation
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.util.Log
import androidx.core.content.ContextCompat
import org.json.JSONArray
import java.util.TimeZone

/**
 * The iPhone's next two weeks in the watch's own Calendar, as a local calendar named "iPhone":
 * Samsung's Calendar app, its tile and watch-face complications show them. Only that calendar is
 * ever touched; turning it off removes it with everything in it.
 */
object WatchCalendar {
    private const val TAG = "WatchCalendar"
    private const val ACCOUNT = "Galaxios"
    private const val NAME = "iPhone"
    private const val PREFS = "watch_calendar"
    private const val KEY_ON = "on"

    val permissions = arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)

    data class Event(
        val id: String, val title: String, val place: String, val start: Long, val end: Long,
        val allDay: Boolean, val color: Int
    )

    fun isAllowed(context: Context) = permissions.all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

    fun isOn(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ON, true) && isAllowed(context)

    fun setOn(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ON, on).apply()
        if (!on) removeCalendar(context)
    }

    /** From the agenda message's "week": [id, title, place, start, end, allDay, color], times in seconds. */
    fun parse(rows: JSONArray?): List<Event>? = rows?.let {
        List(it.length()) { i ->
            val r = it.getJSONArray(i)
            Event(r.getString(0), r.getString(1), r.optString(2), r.getLong(3) * 1000, r.getLong(4) * 1000,
                r.optInt(5) == 1, r.optInt(6))
        }
    }

    private fun asSyncAdapter(uri: Uri): Uri = uri.buildUpon()
        .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
        .appendQueryParameter(Calendars.ACCOUNT_NAME, ACCOUNT)
        .appendQueryParameter(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
        .build()

    private fun calendarId(context: Context): Long {
        val resolver = context.contentResolver
        resolver.query(
            Calendars.CONTENT_URI, arrayOf(Calendars._ID),
            "${Calendars.ACCOUNT_NAME} = ? AND ${Calendars.ACCOUNT_TYPE} = ?",
            arrayOf(ACCOUNT, CalendarContract.ACCOUNT_TYPE_LOCAL), null
        )?.use { if (it.moveToFirst()) return it.getLong(0) }
        val values = ContentValues().apply {
            put(Calendars.ACCOUNT_NAME, ACCOUNT)
            put(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            put(Calendars.NAME, NAME)
            put(Calendars.CALENDAR_DISPLAY_NAME, NAME)
            put(Calendars.CALENDAR_COLOR, 0xFF0A84FF.toInt())
            put(Calendars.CALENDAR_ACCESS_LEVEL, Calendars.CAL_ACCESS_READ)
            put(Calendars.OWNER_ACCOUNT, ACCOUNT)
            put(Calendars.VISIBLE, 1)
            put(Calendars.SYNC_EVENTS, 1)
            put(Calendars.CALENDAR_TIME_ZONE, TimeZone.getDefault().id)
        }
        return resolver.insert(asSyncAdapter(Calendars.CONTENT_URI), values)!!.lastPathSegment!!.toLong()
    }

    /** Makes the "iPhone" calendar hold exactly [events]. Call off the main thread. */
    @Synchronized
    fun mirror(context: Context, events: List<Event>) {
        if (!isOn(context)) return
        runCatching {
            val resolver = context.contentResolver
            val calendar = calendarId(context)
            val existing = mutableMapOf<String, Pair<Long, String?>>()   // id → row, fingerprint
            resolver.query(
                Events.CONTENT_URI, arrayOf(Events._ID, Events._SYNC_ID, Events.SYNC_DATA1),
                "${Events.CALENDAR_ID} = ? AND ${Events.DELETED} = 0", arrayOf(calendar.toString()), null
            )?.use { c -> while (c.moveToNext()) existing[c.getString(1) ?: continue] = c.getLong(0) to c.getString(2) }

            val wanted = events.associateBy { it.id }
            val ops = ArrayList<ContentProviderOperation>()
            for ((id, row) in existing) {
                val event = wanted[id]
                if (event != null && fingerprint(event) == row.second) continue
                ops += ContentProviderOperation.newDelete(asSyncAdapter(Events.CONTENT_URI))
                    .withSelection("${Events._ID} = ?", arrayOf(row.first.toString())).build()
            }
            for (event in events) {
                val print = fingerprint(event)
                if (existing[event.id]?.second == print) continue
                // All-day events are kept in UTC, as the calendar provider wants
                val zone = if (event.allDay) "UTC" else TimeZone.getDefault().id
                // The iPhone ends all-day events a second before midnight; Android wants whole UTC days
                val day = 86_400_000L
                val start = if (event.allDay) (event.start + TimeZone.getDefault().getOffset(event.start)) / day * day else event.start
                val end = if (event.allDay) maxOf(start + day, (event.end + TimeZone.getDefault().getOffset(event.end) + day - 1) / day * day) else event.end
                ops += ContentProviderOperation.newInsert(asSyncAdapter(Events.CONTENT_URI))
                    .withValue(Events.CALENDAR_ID, calendar)
                    .withValue(Events._SYNC_ID, event.id)
                    .withValue(Events.SYNC_DATA1, print)
                    .withValue(Events.TITLE, event.title)
                    .withValue(Events.EVENT_LOCATION, event.place)
                    .withValue(Events.DTSTART, start)
                    .withValue(Events.DTEND, end)
                    .withValue(Events.ALL_DAY, if (event.allDay) 1 else 0)
                    .withValue(Events.EVENT_TIMEZONE, zone)
                    .withValue(Events.EVENT_COLOR, event.color or 0xFF000000.toInt())
                    .withValue(Events.HAS_ALARM, 0)
                    .build()
            }
            if (ops.isNotEmpty()) {
                resolver.applyBatch(CalendarContract.AUTHORITY, ops)
                Log.i(TAG, "Watch calendar: ${ops.size} changes for ${events.size} events")
            }
        }.onFailure { Log.w(TAG, "Couldn't update the watch's calendar", it) }
    }

    private fun removeCalendar(context: Context) {
        if (!isAllowed(context)) return
        runCatching {
            context.contentResolver.delete(
                asSyncAdapter(Calendars.CONTENT_URI),
                "${Calendars.ACCOUNT_NAME} = ? AND ${Calendars.ACCOUNT_TYPE} = ?",
                arrayOf(ACCOUNT, CalendarContract.ACCOUNT_TYPE_LOCAL)
            )
        }.onFailure { Log.w(TAG, "Couldn't remove the watch's calendar", it) }
    }

    private fun fingerprint(e: Event) = listOf(e.title, e.place, e.start, e.end, e.allDay, e.color)
        .joinToString("|").hashCode().toString()
}
