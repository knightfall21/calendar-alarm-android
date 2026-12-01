package com.example.calendaralarm.alarm

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioManager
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
import androidx.core.os.UserManagerCompat
import com.example.calendaralarm.MainActivity
import com.example.calendaralarm.R
import com.example.calendaralarm.data.Prefs
import com.example.calendaralarm.music.PlaylistAlarmPlayer
import com.example.calendaralarm.music.YouTubeMusic
import java.util.Date

/**
 * The ringing alarm: a foreground service that plays the alarm sound and shows a notification
 * whose full-screen intent opens [AlarmActivity] over the lock screen.
 *
 * The sound is a YouTube Music playlist when one applies (see [AlarmSound]) and YouTube Music can
 * play it ([PlaylistAlarmPlayer]); otherwise, or as soon as the playlist fails, the alarm tone,
 * which also vibrates. A playlist does not vibrate.
 *
 * A playlist plays until the alarm is dismissed or snoozed. The alarm tone gives up
 * [TIMEOUT_MS] after it starts and leaves a "missed alarm" notification.
 */
class AlarmService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private val timeout = Runnable { onTimeout() }
    private val checkAlarmStream = Runnable { makeSurePlaylistIsAudible() }

    private val labels = LinkedHashSet<String>()
    private var startedAt = 0L
    /** The `Playlist:` value of the ringing alarm, kept for a snooze. */
    private var sound: String? = null
    private var player: MediaPlayer? = null
    private var playlist: PlaylistAlarmPlayer? = null
    /** The media volume before the safety net raised it, to put back when ringing stops. */
    private var mediaVolumeBefore: Int? = null
    private var vibrator: Vibrator? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_RING -> ring(
                intent?.getStringExtra(EXTRA_LABEL).orEmpty(),
                intent?.getStringExtra(EXTRA_SOUND),
            )

            ACTION_SNOOZE -> {
                if (isRinging) {
                    val snoozedLabel = currentLabel
                    val snoozedSound = sound
                    stopRinging()
                    AlarmScheduler.snooze(this, snoozedLabel, snoozedSound)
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

    private fun ring(newLabel: String, newSound: String?) {
        val alreadyRinging = isRinging
        if (!alreadyRinging) {
            labels.clear()
            startedAt = System.currentTimeMillis()
            sound = newSound
        } else if (sound == null) {
            // The sound already playing goes on, but a snooze plays the first playlist named, as
            // for events that start in the same minute.
            sound = newSound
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
            startSound(sound)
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

    /**
     * Keeps the CPU awake while ringing, so the fallback to the alarm tone and the tone's timeout
     * happen on time with the screen off. It has no time limit because a playlist plays until the
     * alarm is answered; [stopRinging] releases it.
     */
    @SuppressLint("WakelockTimeout")
    private fun acquireWakeLock() {
        wakeLock = getSystemService(PowerManager::class.java)
            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CalendarAlarm:ringing")
            ?.apply {
                setReferenceCounted(false)
                acquire()
            }
    }

    /**
     * Plays the playlist that applies (the event's, else the default one) when YouTube Music can
     * play it: the phone has been unlocked since it started, which YouTube Music needs, and
     * YouTube Music is installed. Otherwise, or with no playlist, the alarm tone.
     *
     * Only the alarm tone vibrates. A playlist alarm does not, so it is silent for the few
     * seconds YouTube Music takes to start.
     */
    private fun startSound(sound: String?) {
        val target = AlarmSound.target(sound, Prefs(this).defaultPlaylist?.id)
        val musicPackage = when {
            target !is SoundTarget.Playlist -> null
            !UserManagerCompat.isUserUnlocked(this) -> {
                Log.i(TAG, "Phone not unlocked since restart; YouTube Music cannot play yet")
                null
            }
            else -> YouTubeMusic.installedPackage(this).also {
                if (it == null) Log.i(TAG, "YouTube Music is not installed")
            }
        }
        if (target is SoundTarget.Playlist && musicPackage != null) {
            Log.i(TAG, "Playing $target in $musicPackage")
            playlist = PlaylistAlarmPlayer(this, musicPackage, playlistListener)
                .also { it.start(target) }
        } else {
            startTone()
        }
    }

    private val playlistListener = object : PlaylistAlarmPlayer.Listener {
        override fun onPlaying(playlistId: String) {
            Log.i(TAG, "YouTube Music is playing $playlistId")
            // Give its player a moment to show up among the active ones before looking.
            handler.removeCallbacks(checkAlarmStream)
            handler.postDelayed(checkAlarmStream, ALARM_STREAM_CHECK_DELAY_MS)
        }

        override fun onFailed(reason: String) {
            Log.w(TAG, "The playlist is not playing ($reason); playing the alarm tone")
            handler.removeCallbacks(checkAlarmStream)
            restoreMediaVolume()
            if (isRinging) startTone()
        }
    }

    /**
     * The safety net for a playlist that plays as media instead of as an alarm: if no player is
     * playing with alarm usage, the media volume is raised to the alarm volume's level, and put
     * back when ringing stops.
     *
     * It looks again every [ALARM_STREAM_RECHECK_MS] for as long as the playlist plays, because
     * alarm playback can end early in YouTube Music: patches from before playlists played until
     * the alarm was answered end it after 15 minutes.
     */
    private fun makeSurePlaylistIsAudible() {
        if (!isRinging || player != null || mediaVolumeBefore != null) return
        handler.postDelayed(checkAlarmStream, ALARM_STREAM_RECHECK_MS)
        val audio = getSystemService(AudioManager::class.java) ?: return
        val alarmPlaying = audio.activePlaybackConfigurations.any {
            it.audioAttributes.usage == AudioAttributes.USAGE_ALARM
        }
        if (alarmPlaying) return
        val current = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val wanted = AlarmSound.mediaVolumeFor(
            audio.getStreamVolume(AudioManager.STREAM_ALARM),
            audio.getStreamMaxVolume(AudioManager.STREAM_ALARM),
            audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC),
        )
        Log.w(TAG, "Nothing is playing on the alarm stream; media volume $current, alarm level $wanted")
        if (wanted <= current) return
        try {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, wanted, 0)
            mediaVolumeBefore = current
        } catch (e: SecurityException) {
            Log.w(TAG, "Could not raise the media volume", e)
        }
    }

    private fun restoreMediaVolume() {
        val before = mediaVolumeBefore ?: return
        mediaVolumeBefore = null
        try {
            getSystemService(AudioManager::class.java)
                ?.setStreamVolume(AudioManager.STREAM_MUSIC, before, 0)
        } catch (e: SecurityException) {
            Log.w(TAG, "Could not put the media volume back", e)
        }
    }

    /**
     * The phone's alarm tone, looping on the alarm stream, and vibration with it: from the start,
     * or when it takes over from a playlist that failed. Without a playable tone it only vibrates.
     * Unanswered, it gives up after [TIMEOUT_MS].
     */
    private fun startTone() {
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, TIMEOUT_MS)
        startVibration()
        if (player != null) return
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
        if (vibrator != null) return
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
        handler.removeCallbacks(checkAlarmStream)

        playlist?.stop()
        playlist = null
        restoreMediaVolume()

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
        private const val EXTRA_SOUND = "sound"

        private const val CHANNEL_ALARM = "alarm"
        private const val CHANNEL_MISSED = "missed"
        private const val NOTIFICATION_ID = 1
        private const val MISSED_NOTIFICATION_ID = 2

        private const val REQUEST_OPEN = 10
        private const val REQUEST_SNOOZE = 11
        private const val REQUEST_DISMISS = 12
        private const val REQUEST_MISSED = 13

        /**
         * An unanswered alarm tone gives up this long after it starts and leaves a "missed alarm"
         * notice. A playlist has no limit.
         */
        private const val TIMEOUT_MS = 10L * 60 * 1000
        private val VIBRATION_PATTERN = longArrayOf(0L, 700L, 700L)

        /** How long after YouTube Music reports playing the safety net looks at what plays. */
        private const val ALARM_STREAM_CHECK_DELAY_MS = 2_000L

        /** How often the safety net looks again while the playlist plays. */
        private const val ALARM_STREAM_RECHECK_MS = 60_000L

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

        /** [sound] is the `Playlist:` value of the alarm's event, or null for the default. */
        fun ringIntent(context: Context, label: String, sound: String?): Intent =
            Intent(context, AlarmService::class.java)
                .setAction(ACTION_RING)
                .putExtra(EXTRA_LABEL, label)
                .putExtra(EXTRA_SOUND, sound)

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
