package com.example.calendaralarm.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.core.os.UserManagerCompat
import com.example.calendaralarm.alarm.LibraryPlaylist
import com.example.calendaralarm.alarm.PlannedAlarm
import com.example.calendaralarm.alarm.PlannedAlarmCodec

/**
 * Small persistent state: which calendar drives the alarms, what is armed, the alarms planned
 * after it, any snooze, and the default alarm playlist.
 *
 * Kept in device-protected storage, which is readable straight after a restart, before the phone
 * has been unlocked for the first time. That is when the alarm has to be re-armed, and the
 * calendar itself cannot be read yet. The trade-off: alarm times, labels (event titles) and the
 * playlists events name sit in storage that is not locked behind the screen lock, as the stock
 * Clock's alarms do.
 */
class Prefs(context: Context) {

    private val sp: SharedPreferences = open(context.applicationContext)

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

    /**
     * Every alarm planned at the last calendar read, in ring order. This is what the app works
     * from while the calendar cannot be read: between a restart and the first unlock.
     */
    var upcoming: List<PlannedAlarm>
        get() = PlannedAlarmCodec.decode(sp.getString(KEY_UPCOMING, null))
        set(value) {
            sp.edit().putString(KEY_UPCOMING, PlannedAlarmCodec.encode(value)).apply()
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

    /**
     * The YouTube Music playlist alarms play when their event names none, or null for the alarm
     * tone. The title is only for showing which one is chosen.
     */
    var defaultPlaylist: LibraryPlaylist?
        get() {
            val id = sp.getString(KEY_DEFAULT_PLAYLIST_ID, null)?.takeIf { it.isNotBlank() }
                ?: return null
            return LibraryPlaylist(id, sp.getString(KEY_DEFAULT_PLAYLIST_TITLE, null).orEmpty())
        }
        set(value) {
            val editor = sp.edit()
            if (value == null) {
                editor.remove(KEY_DEFAULT_PLAYLIST_ID).remove(KEY_DEFAULT_PLAYLIST_TITLE)
            } else {
                editor.putString(KEY_DEFAULT_PLAYLIST_ID, value.id)
                    .putString(KEY_DEFAULT_PLAYLIST_TITLE, value.title)
            }
            editor.apply()
        }

    private fun readAlarm(prefix: String): PlannedAlarm? {
        val at = sp.getLong(prefix + SUFFIX_AT, 0L)
        if (at <= 0L) return null
        return PlannedAlarm(
            triggerAtMillis = at,
            label = sp.getString(prefix + SUFFIX_LABEL, null).orEmpty(),
            isSnooze = sp.getBoolean(prefix + SUFFIX_SNOOZE, false),
            sound = sp.getString(prefix + SUFFIX_SOUND, null),
        )
    }

    private fun writeAlarm(prefix: String, alarm: PlannedAlarm?) {
        val editor = sp.edit()
        if (alarm == null) {
            editor.remove(prefix + SUFFIX_AT)
                .remove(prefix + SUFFIX_LABEL)
                .remove(prefix + SUFFIX_SNOOZE)
                .remove(prefix + SUFFIX_SOUND)
        } else {
            editor.putLong(prefix + SUFFIX_AT, alarm.triggerAtMillis)
                .putString(prefix + SUFFIX_LABEL, alarm.label)
                .putBoolean(prefix + SUFFIX_SNOOZE, alarm.isSnooze)
            if (alarm.sound == null) {
                editor.remove(prefix + SUFFIX_SOUND)
            } else {
                editor.putString(prefix + SUFFIX_SOUND, alarm.sound)
            }
        }
        editor.apply()
    }

    companion object {
        const val NO_CALENDAR = -1L

        private const val TAG = "Prefs"
        private const val FILE = "calendar_alarm"
        private const val KEY_CALENDAR_ID = "calendar_id"
        private const val KEY_CALENDAR_NAME = "calendar_name"
        private const val KEY_LAST_SYNC = "last_sync_at"
        private const val KEY_UPCOMING = "upcoming"
        private const val KEY_DEFAULT_PLAYLIST_ID = "default_playlist_id"
        private const val KEY_DEFAULT_PLAYLIST_TITLE = "default_playlist_title"
        private const val PREFIX_ARMED = "armed_"
        private const val PREFIX_SNOOZE = "snooze_"
        private const val SUFFIX_AT = "at"
        private const val SUFFIX_LABEL = "label"
        private const val SUFFIX_SNOOZE = "is_snooze"
        private const val SUFFIX_SOUND = "sound"

        @Volatile
        private var movedFromCredentialStorage = false

        private fun open(app: Context): SharedPreferences {
            val deviceProtected = app.createDeviceProtectedStorageContext()
            // Earlier versions kept this file in credential-protected storage. Move it across
            // once; that storage can only be reached after the first unlock.
            if (!movedFromCredentialStorage && UserManagerCompat.isUserUnlocked(app)) {
                synchronized(this) {
                    if (!movedFromCredentialStorage) {
                        if (!deviceProtected.moveSharedPreferencesFrom(app, FILE)) {
                            Log.w(TAG, "Could not move settings to device-protected storage")
                        }
                        movedFromCredentialStorage = true
                    }
                }
            }
            return deviceProtected.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        }
    }
}
