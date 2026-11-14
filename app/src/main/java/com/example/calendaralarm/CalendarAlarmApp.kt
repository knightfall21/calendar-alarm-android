package com.example.calendaralarm

import android.app.Application
import com.example.calendaralarm.alarm.AlarmService
import com.example.calendaralarm.sync.CalendarSyncJobService

class CalendarAlarmApp : Application() {

    override fun onCreate() {
        super.onCreate()
        AlarmService.createChannels(this)
        CalendarSyncJobService.ensureScheduled(this)
    }
}
