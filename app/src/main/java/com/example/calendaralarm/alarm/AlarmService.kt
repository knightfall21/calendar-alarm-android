package com.example.calendaralarm.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.format.DateFormat
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.calendaralarm.MainActivity
import com.example.calendaralarm.R
import java.util.Date

/**
 * The ringing alarm: a foreground service that plays the alarm sound, vibrates, and shows a
 * notification whose full-screen intent opens [AlarmActivity] over the lock screen.
 */
class AlarmService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private val timeout = Runnable { onTimeout() }

    private val labels = LinkedHashSet<String>()
    private var startedAt = 0L
    private var player: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_RING -> ring(intent?.getStringExtra(EXTRA_LABEL).orEmpty())

            ACTION_SNOOZE -> {
                if (isRinging) {
                    val snoozedLabel = currentLabel
                    stopRinging()
                    AlarmScheduler.snooze(this, snoozedLabel)
                }
                stopSelf()
            }

            ACTION_DISMISS -> {
                if (isRinging) {
                    stopRinging()
                    AlarmScheduler.syncNow(this)
                }
                stopSelf()
            }

            else -> if (!isRinging) stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (isRinging) stopRinging()
        super.onDestroy()
    }

    private fun ring(newLabel: String) {
        val alreadyRinging = isRinging
        if (!alreadyRinging) {
            labels.clear()
            startedAt = System.currentTimeMillis()
        }
        // If a second alarm fires while the first is still ringing, show both and keep ringing.
        labels += newLabel.ifBlank { getString(R.string.alarm_default_label) }
        currentLabel = labels.joinToString(NextAlarmPicker.LABEL_SEPARATOR)

        createChannels(this)
        enterForeground()

        if (!alreadyRinging) {
            isRinging = true
            ringStartedAt = startedAt
            acquireWakeLock()
            startSound()
            startVibration()
            handler.postDelayed(timeout, TIMEOUT_MS)
        }

        // Arm whatever comes after this alarm.
        AlarmScheduler.syncNow(this)
    }

    private fun enterForeground() {
        val notification = buildNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Could not enter the foreground; ringing anyway", e)
        }
    }

    private fun buildNotification(): Notification {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val open = PendingIntent.getActivity(
            this, REQUEST_OPEN, AlarmActivity.createIntent(this, currentLabel), flags
        )
        val snooze = PendingIntent.getService(this, REQUEST_SNOOZE, snoozeIntent(this), flags)
        val dismiss = PendingIntent.getService(this, REQUEST_DISMISS, dismissIntent(this), flags)

        return NotificationCompat.Builder(this, CHANNEL_ALARM)
            .setSmallIcon(R.drawable.ic_alarm)
            .setContentTitle(currentLabel)
            .setContentText(DateFormat.getTimeFormat(this).format(Date(startedAt)))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setOngoing(true)
            .setAutoCancel(false)
            .setShowWhen(false)
            .setContentIntent(open)
            .setFullScreenIntent(open, true)
            .addAction(0, getString(R.string.snooze), snooze)
            .addAction(0, getString(R.string.dismiss), dismiss)
            .build()
    }

    private fun acquireWakeLock() {
        wakeLock = getSystemService(PowerManager::class.java)
            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CalendarAlarm:ringing")
            ?.apply {
                setReferenceCounted(false)
                acquire(TIMEOUT_MS + 30_000L)
            }
    }

    private fun startSound() {
        // The settings URIs come first: they play the user's chosen alarm tone from the system's
        // ringtone cache, which needs no storage permission.
        val candidates = listOfNotNull(
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
            RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM),
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
        )
        for (uri in candidates) {
            val mediaPlayer = MediaPlayer()
            try {
                mediaPlayer.setAudioAttributes(alarmAudioAttributes())
                mediaPlayer.setDataSource(this, uri)
                mediaPlayer.isLooping = true
                mediaPlayer.prepare()
                mediaPlayer.start()
                player = mediaPlayer
                return
            } catch (e: Exception) {
                Log.w(TAG, "Could not play $uri", e)
                mediaPlayer.release()
            }
        }
        Log.w(TAG, "No playable alarm sound found; vibrating only")
    }

    private fun startVibration() {
        val v = getSystemService(Vibrator::class.java) ?: return
        if (!v.hasVibrator()) return
        try {
            @Suppress("DEPRECATION")
            v.vibrate(VibrationEffect.createWaveform(VIBRATION_PATTERN, 0), alarmAudioAttributes())
            vibrator = v
        } catch (e: Exception) {
            Log.w(TAG, "Could not vibrate", e)
        }
    }

    private fun alarmAudioAttributes(): AudioAttributes =
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

    private fun onTimeout() {
        val missedLabel = currentLabel
        val missedAt = startedAt
        stopRinging()
        postMissed(missedLabel, missedAt)
        stopSelf()
    }

    private fun stopRinging() {
        handler.removeCallbacks(timeout)

        player?.let {
            try {
                if (it.isPlaying) it.stop()
            } catch (e: IllegalStateException) {
                Log.w(TAG, "Player was not in a stoppable state", e)
            }
            it.release()
        }
        player = null

        vibrator?.cancel()
        vibrator = null

        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null

        isRinging = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        sendBroadcast(Intent(ACTION_STOPPED).setPackage(packageName))
    }

    private fun postMissed(missedLabel: String, missedAt: Long) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val open = PendingIntent.getActivity(
            this, REQUEST_MISSED, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val time = DateFormat.getTimeFormat(this).format(Date(missedAt))
        val notification = NotificationCompat.Builder(this, CHANNEL_MISSED)
            .setSmallIcon(R.drawable.ic_alarm)
            .setContentTitle(getString(R.string.missed_alarm_title))
            .setContentText(getString(R.string.missed_alarm_text, missedLabel, time))
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        manager.notify(MISSED_NOTIFICATION_ID, notification)
    }

    companion object {
        private const val TAG = "AlarmService"

        const val ACTION_RING = "com.example.calendaralarm.action.RING"
        const val ACTION_SNOOZE = "com.example.calendaralarm.action.SNOOZE"
        const val ACTION_DISMISS = "com.example.calendaralarm.action.DISMISS"

        /** Broadcast (inside the app only) when ringing ends, so the alarm screen can close. */
        const val ACTION_STOPPED = "com.example.calendaralarm.action.STOPPED"

        private const val EXTRA_LABEL = "label"

        private const val CHANNEL_ALARM = "alarm"
        private const val CHANNEL_MISSED = "missed"
        private const val NOTIFICATION_ID = 1
        private const val MISSED_NOTIFICATION_ID = 2

        private const val REQUEST_OPEN = 10
        private const val REQUEST_SNOOZE = 11
        private const val REQUEST_DISMISS = 12
        private const val REQUEST_MISSED = 13

        /** An unanswered alarm gives up after this long and leaves a "missed alarm" notice. */
        private const val TIMEOUT_MS = 10L * 60 * 1000
        private val VIBRATION_PATTERN = longArrayOf(0L, 700L, 700L)

        @Volatile
        var isRinging = false
            private set

        @Volatile
        var currentLabel = ""
            private set

        /** When the current (or most recent) ring began; identifies one ring from the next. */
        @Volatile
        var ringStartedAt = 0L
            private set

        fun ringIntent(context: Context, label: String): Intent =
            Intent(context, AlarmService::class.java)
                .setAction(ACTION_RING)
                .putExtra(EXTRA_LABEL, label)

        fun snoozeIntent(context: Context): Intent =
            Intent(context, AlarmService::class.java).setAction(ACTION_SNOOZE)

        fun dismissIntent(context: Context): Intent =
            Intent(context, AlarmService::class.java).setAction(ACTION_DISMISS)

        fun createChannels(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            val alarm = NotificationChannel(
                CHANNEL_ALARM,
                context.getString(R.string.channel_alarm),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = context.getString(R.string.channel_alarm_description)
                // The service plays the sound and vibrates itself, on the alarm stream.
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            val missed = NotificationChannel(
                CHANNEL_MISSED,
                context.getString(R.string.channel_missed),
                NotificationManager.IMPORTANCE_DEFAULT,
            )
            manager.createNotificationChannels(listOf(alarm, missed))
        }
    }
}
