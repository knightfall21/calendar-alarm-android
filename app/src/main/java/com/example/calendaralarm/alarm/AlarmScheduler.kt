package com.example.calendaralarm.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.example.calendaralarm.MainActivity
import com.example.calendaralarm.R
import com.example.calendaralarm.data.CalendarRepository
import com.example.calendaralarm.data.Prefs

/**
 * Keeps exactly one system alarm armed: the next event in the chosen calendar, or a pending
 * snooze if that comes sooner. Every sync recomputes it from scratch and replaces whatever was
 * armed, so moved and deleted events need no special handling.
 */
object AlarmScheduler {

    private const val TAG = "AlarmScheduler"

    const val LOOKAHEAD_MS = 14L * 24 * 60 * 60 * 1000
    const val SNOOZE_MS = 10L * 60 * 1000
    const val TEST_DELAY_MS = 10_000L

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

        val eventAlarm = try {
            NextAlarmPicker.nextEventAlarm(
                loadInstances(app, prefs, now), now, app.getString(R.string.untitled_event)
            )
        } catch (e: Exception) {
            // A failed read must never silently drop an alarm that is already armed.
            Log.w(TAG, "Calendar read failed; keeping the previously armed event alarm", e)
            prefs.armed?.takeIf { !it.isSnooze }
        }

        val next = NextAlarmPicker.earliest(eventAlarm, snooze, now)
        arm(app, next)
        prefs.armed = next
        prefs.lastSyncAt = now
        return next
    }

    fun snooze(context: Context, label: String): PlannedAlarm? {
        Prefs(context).snooze =
            PlannedAlarm(System.currentTimeMillis() + SNOOZE_MS, label, isSnooze = true)
        return syncNow(context)
    }

    /** Rings in a few seconds, through the same path a real alarm takes. */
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
        if (alarm != null) intent.putExtra(AlarmReceiver.EXTRA_LABEL, alarm.label)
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
