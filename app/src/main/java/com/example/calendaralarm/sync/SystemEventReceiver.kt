package com.example.calendaralarm.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.calendaralarm.alarm.AlarmScheduler

/**
 * Re-arms the alarm after events that invalidate it: a reboot wipes all system alarms, an app
 * update drops them, and a clock or time-zone change can shift what "next" means.
 *
 * After a restart it runs twice: straight away while the phone is still locked, re-arming from
 * the saved plan because the calendar cannot be read yet, and again once the phone has been
 * unlocked, with a full calendar read.
 */
class SystemEventReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED -> Unit
            else -> return
        }
        val app = context.applicationContext
        val pending = goAsync()
        Thread {
            try {
                CalendarSyncJobService.ensureScheduled(app)
                AlarmScheduler.syncNow(app)
            } catch (e: Exception) {
                Log.w(TAG, "Re-arm after ${intent.action} failed", e)
            } finally {
                pending.finish()
            }
        }.start()
    }

    private companion object {
        const val TAG = "SystemEventReceiver"
    }
}
