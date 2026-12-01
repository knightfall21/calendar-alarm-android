package com.example.calendaralarm.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.os.UserManagerCompat
import com.example.calendaralarm.MainActivity
import com.example.calendaralarm.R
import com.example.calendaralarm.data.CalendarRepository
import com.example.calendaralarm.data.Prefs

/**
 * Keeps exactly one system alarm armed: the next event in the chosen calendar, or a pending
 * snooze if that comes sooner. Every sync recomputes it from scratch and replaces whatever was
 * armed, so moved and deleted events need no special handling.
 *
 * Each calendar read also saves the alarms that follow. After a restart the calendar cannot be
 * read until the phone is unlocked for the first time; until then the alarm is armed from that
 * saved plan, so alarms still ring on a phone that restarted overnight and was never unlocked.
 */
object AlarmScheduler {

    private const val TAG = "AlarmScheduler"

    const val LOOKAHEAD_MS = 14L * 24 * 60 * 60 * 1000
    const val SNOOZE_MS = 10L * 60 * 1000
    const val TEST_DELAY_MS = 10_000L

    /** How many upcoming alarms the saved plan holds. */
    private const val MAX_PLANNED = 50

    private const val REQUEST_FIRE = 1001
    private const val REQUEST_SHOW = 1002

    /** Reads the calendar and (re)arms the next alarm. Safe to call from any thread, any time. */
    @Synchronized
    fun syncNow(context: Context): PlannedAlarm? {
        val app = context.applicationContext
        val prefs = Prefs(app)
        val now = System.currentTimeMillis()

        val storedSnooze = prefs.snooze
        val snooze = storedSnooze?.takeIf { it.triggerAtMillis > now }
        if (storedSnooze != null && snooze == null) prefs.snooze = null

        // The calendar is out of reach between a restart and the first unlock. Until then, work
        // from the plan saved at the last read.
        val calendarReadable = UserManagerCompat.isUserUnlocked(app)
        val eventAlarm = if (!calendarReadable) {
            Log.i(TAG, "Phone not unlocked since restart; arming from the saved plan")
            NextAlarmPicker.nextPlanned(prefs.upcoming, now)
        } else {
            try {
                val planned = NextAlarmPicker.plannedAlarms(
                    loadInstances(app, prefs, now),
                    now,
                    app.getString(R.string.untitled_event),
                    MAX_PLANNED,
                )
                prefs.upcoming = planned
                planned.firstOrNull()
            } catch (e: Exception) {
                // A failed read must never silently drop alarms that are already planned.
                Log.w(TAG, "Calendar read failed; keeping the previously saved plan", e)
                NextAlarmPicker.nextPlanned(prefs.upcoming, now)
            }
        }

        val next = NextAlarmPicker.earliest(eventAlarm, snooze, now)
        arm(app, next)
        prefs.armed = next
        if (calendarReadable) prefs.lastSyncAt = now
        return next
    }

    /** Rings again in 10 minutes, with the same label and the same playlist ([sound]). */
    fun snooze(context: Context, label: String, sound: String?): PlannedAlarm? {
        Prefs(context).snooze = PlannedAlarm(
            System.currentTimeMillis() + SNOOZE_MS, label, isSnooze = true, sound = sound,
        )
        return syncNow(context)
    }

    /**
     * Rings in a few seconds, through the same path a real alarm takes. It names no playlist, so
     * it plays the default one, or the alarm tone if none is chosen.
     */
    fun scheduleTest(context: Context): PlannedAlarm? {
        Prefs(context).snooze = PlannedAlarm(
            System.currentTimeMillis() + TEST_DELAY_MS,
            context.getString(R.string.test_alarm_label),
            isSnooze = true,
        )
        return syncNow(context)
    }

    fun canScheduleExact(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true
    }

    private fun loadInstances(app: Context, prefs: Prefs, now: Long): List<EventInstance> {
        val repo = CalendarRepository(app)
        val calendarId = prefs.calendarId
        if (calendarId == Prefs.NO_CALENDAR || !repo.hasPermission()) return emptyList()
        return repo.instances(calendarId, now, now + LOOKAHEAD_MS)
    }

    private fun arm(app: Context, next: PlannedAlarm?) {
        val alarmManager = app.getSystemService(AlarmManager::class.java) ?: return
        if (next == null) {
            alarmManager.cancel(firePendingIntent(app, null))
            return
        }
        if (!canScheduleExact(app)) {
            Log.w(TAG, "Exact alarms are not permitted; alarm not armed")
            return
        }
        try {
            // setAlarmClock is exact, exempt from Doze, and shows the alarm icon in the status bar.
            alarmManager.setAlarmClock(
                AlarmManager.AlarmClockInfo(next.triggerAtMillis, showPendingIntent(app)),
                firePendingIntent(app, next),
            )
        } catch (e: SecurityException) {
            Log.w(TAG, "Could not arm alarm", e)
        }
    }

    /** Always the same PendingIntent identity, so arming replaces the previous alarm. */
    private fun firePendingIntent(app: Context, alarm: PlannedAlarm?): PendingIntent {
        val intent = Intent(app, AlarmReceiver::class.java)
            .setAction(AlarmReceiver.ACTION_FIRE)
            .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        if (alarm != null) {
            intent.putExtra(AlarmReceiver.EXTRA_LABEL, alarm.label)
                .putExtra(AlarmReceiver.EXTRA_SOUND, alarm.sound)
        }
        return PendingIntent.getBroadcast(
            app, REQUEST_FIRE, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /** Opened when the user taps the upcoming-alarm entry in the system UI. */
    private fun showPendingIntent(app: Context): PendingIntent =
        PendingIntent.getActivity(
            app, REQUEST_SHOW, Intent(app, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
}
