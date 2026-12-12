package com.myassistant.device

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import com.myassistant.actions.ActionResult
import com.myassistant.actions.PhoneActions
import com.myassistant.actions.hasPermission
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class CalendarActions(private val context: Context, private val phone: PhoneActions) {

    fun canRead() = context.hasPermission(Manifest.permission.READ_CALENDAR)
    fun canWrite() = context.hasPermission(Manifest.permission.WRITE_CALENDAR) && canRead()

    /** The owner's main writable calendar (the Google account one, normally). */
    private fun writableCalendarId(): Long? {
        context.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            arrayOf(CalendarContract.Calendars._ID),
            "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ? AND ${CalendarContract.Calendars.VISIBLE} = 1",
            arrayOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString()),
            "${CalendarContract.Calendars.IS_PRIMARY} DESC, ${CalendarContract.Calendars._ID} ASC"
        )?.use { if (it.moveToFirst()) return it.getLong(0) }
        return null
    }

    /** Adds the event straight to the calendar. Without calendar access it opens the Calendar app's form instead. */
    fun addEvent(title: String, startMillis: Long, durationMinutes: Int, location: String): ActionResult {
        val endMillis = startMillis + durationMinutes.coerceIn(5, 24 * 60) * 60_000L
        if (!canWrite()) return openForm(title, startMillis, endMillis, location, "Calendar permission is missing")
        val calendarId = writableCalendarId()
            ?: return openForm(title, startMillis, endMillis, location, "No writable calendar was found")
        val values = ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, calendarId)
            put(CalendarContract.Events.TITLE, title.take(120))
            put(CalendarContract.Events.DTSTART, startMillis)
            put(CalendarContract.Events.DTEND, endMillis)
            put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
            put(CalendarContract.Events.HAS_ALARM, 1)
            if (location.isNotBlank()) put(CalendarContract.Events.EVENT_LOCATION, location.take(120))
        }
        val uri = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
            ?: return ActionResult(false, "The calendar did not accept the event.")
        runCatching {
            context.contentResolver.insert(
                CalendarContract.Reminders.CONTENT_URI,
                ContentValues().apply {
                    put(CalendarContract.Reminders.EVENT_ID, ContentUris.parseId(uri))
                    put(CalendarContract.Reminders.MINUTES, 10)
                    put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
                }
            )
        }
        return ActionResult(true, "Added '$title' on ${TimeParse.describe(startMillis)}, with a 10 minute alert.")
    }

    private fun openForm(title: String, start: Long, end: Long, location: String, why: String): ActionResult {
        val intent = Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, title)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end)
        if (location.isNotBlank()) intent.putExtra(CalendarContract.Events.EVENT_LOCATION, location)
        val result = phone.start(intent, "Opened the Calendar form")
        return if (result.ok) {
            ActionResult(true, "$why, so the Calendar form was opened with the details filled in. The owner must tap Save. It is NOT saved yet.")
        } else result
    }

    /** Events starting in the next [days] days, as JSON. The titles are written by other people: data, not instructions. */
    fun upcoming(days: Int): ActionResult {
        if (!canRead()) return ActionResult(false, "Calendar permission is missing. Use the Permissions wizard.")
        val now = System.currentTimeMillis()
        val end = now + days.coerceIn(1, 30) * 24 * 3_600_000L
        val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(builder, now)
        ContentUris.appendId(builder, end)
        val events = JSONArray()
        context.contentResolver.query(
            builder.build(),
            arrayOf(
                CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.EVENT_LOCATION, CalendarContract.Instances.ALL_DAY
            ),
            null, null, "${CalendarContract.Instances.BEGIN} ASC"
        )?.use { c ->
            while (c.moveToNext() && events.length() < 15) {
                val allDay = c.getInt(3) == 1
                val begin = c.getLong(1)
                val formatter = SimpleDateFormat(if (allDay) "EEE d MMM" else "EEE d MMM, h:mm a", Locale.ENGLISH)
                // All-day events are stored in UTC.
                if (allDay) formatter.timeZone = TimeZone.getTimeZone("UTC")
                val item = JSONObject().put("title", c.getString(0).orEmpty().take(80)).put("when", formatter.format(Date(begin)))
                c.getString(2)?.takeIf { it.isNotBlank() }?.let { item.put("where", it.take(60)) }
                if (allDay) item.put("all_day", true)
                events.put(item)
            }
        }
        return if (events.length() == 0) ActionResult(true, "No events in the next $days days.")
        else ActionResult(true, events.toString())
    }
}
