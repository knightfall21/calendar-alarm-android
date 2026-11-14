package com.example.calendaralarm.data

import android.content.Context
import android.content.SharedPreferences
import com.example.calendaralarm.alarm.PlannedAlarm

/** Small persistent state: which calendar drives the alarms, what is armed, and any snooze. */
class Prefs(context: Context) {

    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    var calendarId: Long
        get() = sp.getLong(KEY_CALENDAR_ID, NO_CALENDAR)
        set(value) {
            sp.edit().putLong(KEY_CALENDAR_ID, value).apply()
        }

    var calendarName: String?
        get() = sp.getString(KEY_CALENDAR_NAME, null)
        set(value) {
            sp.edit().putString(KEY_CALENDAR_NAME, value).apply()
        }

    /** The alarm most recently handed to the system (shown in the UI). */
    var armed: PlannedAlarm?
        get() = readAlarm(PREFIX_ARMED)
        set(value) {
            writeAlarm(PREFIX_ARMED, value)
        }

    /** A snooze (or the test alarm) waiting to ring. Survives reboots. */
    var snooze: PlannedAlarm?
        get() = readAlarm(PREFIX_SNOOZE)
        set(value) {
            writeAlarm(PREFIX_SNOOZE, value)
        }

    var lastSyncAt: Long
        get() = sp.getLong(KEY_LAST_SYNC, 0L)
        set(value) {
            sp.edit().putLong(KEY_LAST_SYNC, value).apply()
        }

    private fun readAlarm(prefix: String): PlannedAlarm? {
        val at = sp.getLong(prefix + SUFFIX_AT, 0L)
        if (at <= 0L) return null
        return PlannedAlarm(
            triggerAtMillis = at,
            label = sp.getString(prefix + SUFFIX_LABEL, null).orEmpty(),
            isSnooze = sp.getBoolean(prefix + SUFFIX_SNOOZE, false),
        )
    }

    private fun writeAlarm(prefix: String, alarm: PlannedAlarm?) {
        val editor = sp.edit()
        if (alarm == null) {
            editor.remove(prefix + SUFFIX_AT)
                .remove(prefix + SUFFIX_LABEL)
                .remove(prefix + SUFFIX_SNOOZE)
        } else {
            editor.putLong(prefix + SUFFIX_AT, alarm.triggerAtMillis)
                .putString(prefix + SUFFIX_LABEL, alarm.label)
                .putBoolean(prefix + SUFFIX_SNOOZE, alarm.isSnooze)
        }
        editor.apply()
    }

    companion object {
        const val NO_CALENDAR = -1L

        private const val FILE = "calendar_alarm"
        private const val KEY_CALENDAR_ID = "calendar_id"
        private const val KEY_CALENDAR_NAME = "calendar_name"
        private const val KEY_LAST_SYNC = "last_sync_at"
        private const val PREFIX_ARMED = "armed_"
        private const val PREFIX_SNOOZE = "snooze_"
        private const val SUFFIX_AT = "at"
        private const val SUFFIX_LABEL = "label"
        private const val SUFFIX_SNOOZE = "is_snooze"
    }
}
