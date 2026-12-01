package com.example.calendaralarm.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import androidx.core.content.ContextCompat

/** Fired by the system at the alarm time; hands straight off to [AlarmService]. */
class AlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_FIRE) return

        // The system only keeps the phone awake until onReceive returns. Hold a short wake lock
        // to cover the gap until the service has started and taken its own.
        context.getSystemService(PowerManager::class.java)
            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CalendarAlarm:handoff")
            ?.acquire(HANDOFF_WAKE_MS)

        val label = intent.getStringExtra(EXTRA_LABEL).orEmpty()
        val sound = intent.getStringExtra(EXTRA_SOUND)
        ContextCompat.startForegroundService(context, AlarmService.ringIntent(context, label, sound))
    }

    companion object {
        const val ACTION_FIRE = "com.example.calendaralarm.action.FIRE"
        const val EXTRA_LABEL = "label"
        /** The `Playlist:` value of the alarm's event; absent for the default sound. */
        const val EXTRA_SOUND = "sound"
        private const val HANDOFF_WAKE_MS = 10_000L
    }
}
