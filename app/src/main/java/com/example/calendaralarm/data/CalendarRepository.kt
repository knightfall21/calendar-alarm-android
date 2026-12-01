package com.example.calendaralarm.data

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import com.example.calendaralarm.alarm.AlarmSound
import com.example.calendaralarm.alarm.EventInstance

data class CalendarInfo(val id: Long, val name: String, val account: String)

/**
 * Reads the phone's own synced copy of the calendar (the Calendar Provider). No network and no
 * Google sign-in: Google Calendar's sync keeps this copy up to date.
 */
class CalendarRepository(context: Context) {

    private val app = context.applicationContext

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(app, Manifest.permission.READ_CALENDAR) ==
            PackageManager.PERMISSION_GRANTED

    fun listCalendars(): List<CalendarInfo> {
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.ACCOUNT_NAME,
        )
        val sort = "${CalendarContract.Calendars.ACCOUNT_NAME}, " +
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME
        val cursor = app.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI, projection, null, null, sort
        ) ?: throw IllegalStateException("Calendar provider unavailable")

        val result = mutableListOf<CalendarInfo>()
        cursor.use { c ->
            while (c.moveToNext()) {
                result += CalendarInfo(
                    id = c.getLong(0),
                    name = c.getString(1).orEmpty(),
                    account = c.getString(2).orEmpty(),
                )
            }
        }
        return result
    }

    /**
     * Event occurrences in one calendar that overlap [fromMillis]..[toMillis], recurring events
     * expanded, each with the `Playlist:` value from its description. Throws if the provider
     * cannot be read, so callers can tell "no events" from "could not check".
     */
    fun instances(calendarId: Long, fromMillis: Long, toMillis: Long): List<EventInstance> {
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, fromMillis)
            ContentUris.appendId(it, toMillis)
        }.build()
        val projection = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.STATUS,
            CalendarContract.Instances.SELF_ATTENDEE_STATUS,
            CalendarContract.Instances.RRULE,
            CalendarContract.Instances.DESCRIPTION,
        )
        val cursor = app.contentResolver.query(
            uri,
            projection,
            "${CalendarContract.Instances.CALENDAR_ID} = ?",
            arrayOf(calendarId.toString()),
            "${CalendarContract.Instances.BEGIN} ASC",
        ) ?: throw IllegalStateException("Calendar provider unavailable")

        val result = mutableListOf<EventInstance>()
        cursor.use { c ->
            while (c.moveToNext()) {
                result += EventInstance(
                    eventId = c.getLong(0),
                    beginMillis = c.getLong(1),
                    title = c.getString(2).orEmpty(),
                    allDay = c.getInt(3) != 0,
                    cancelled = c.getInt(4) == CalendarContract.Events.STATUS_CANCELED,
                    declined = c.getInt(5) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED,
                    rrule = c.getString(6)?.takeIf { it.isNotBlank() },
                    sound = AlarmSound.playlistValue(c.getString(7)),
                )
            }
        }
        return result
    }
}
