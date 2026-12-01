package com.example.calendaralarm

import android.Manifest
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.DialogInterface
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.provider.Settings
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import com.example.calendaralarm.alarm.AlarmActivity
import com.example.calendaralarm.alarm.AlarmCard
import com.example.calendaralarm.alarm.AlarmCards
import com.example.calendaralarm.alarm.AlarmScheduler
import com.example.calendaralarm.alarm.AlarmService
import com.example.calendaralarm.alarm.AlarmSound
import com.example.calendaralarm.alarm.LibraryPlaylist
import com.example.calendaralarm.alarm.PlannedAlarm
import com.example.calendaralarm.data.CalendarInfo
import com.example.calendaralarm.data.CalendarRepository
import com.example.calendaralarm.data.Prefs
import com.example.calendaralarm.databinding.ActivityMainBinding
import com.example.calendaralarm.databinding.DialogPlaylistLinkBinding
import com.example.calendaralarm.music.PlaylistBrowser
import com.example.calendaralarm.music.PlaylistListing
import com.example.calendaralarm.music.PlaylistProblem
import com.example.calendaralarm.music.YouTubeMusic
import com.example.calendaralarm.ui.AlarmCardViews
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.time.ZoneId
import java.util.Date
import java.util.concurrent.Executors

/**
 * Setup and status: permissions, which calendar drives the alarms, the alarm sound, and what is
 * armed next.
 */
class MainActivity : AppCompatActivity() {

    private data class State(
        val next: PlannedAlarm?,
        val alarms: List<AlarmCard>,
        val calendarMissing: Boolean,
        val lastSyncAt: Long,
        val youTubeMusicInstalled: Boolean,
    )

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: Prefs
    private lateinit var repo: CalendarRepository

    private val io = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val refreshRunnable = Runnable { refresh() }
    private var observing = false
    private var redirectedForRing = 0L
    private var youTubeMusicInstalled = false

    /** Set while YouTube Music's playlists are loading for the picker. */
    private var playlistLoad: PlaylistBrowser? = null

    /** Keeps the screen current while it is open; background syncs do not depend on this. */
    private val calendarObserver = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) {
            handler.removeCallbacks(refreshRunnable)
            handler.postDelayed(refreshRunnable, 1_000L)
        }
    }

    private val requestCalendar =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted && !shouldShowRequestPermissionRationale(Manifest.permission.READ_CALENDAR)) {
                openAppSettings()
            }
            startObserving()
            refresh()
        }

    private val requestNotifications =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
            ) {
                openNotificationSettings()
            }
            refresh()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs = Prefs(this)
        repo = CalendarRepository(this)

        binding.chooseCalendar.setOnClickListener { chooseCalendar() }
        binding.chooseSound.setOnClickListener { chooseSound() }
        binding.fixCalendar.setOnClickListener {
            requestCalendar.launch(Manifest.permission.READ_CALENDAR)
        }
        binding.fixNotifications.setOnClickListener { fixNotifications() }
        binding.fixExact.setOnClickListener { fixExactAlarms() }
        binding.fixFullScreen.setOnClickListener { fixFullScreen() }
        binding.testAlarm.setOnClickListener { scheduleTestAlarm() }
        binding.syncNow.setOnClickListener { refresh() }
    }

    override fun onStart() {
        super.onStart()
        startObserving()
    }

    override fun onResume() {
        super.onResume()
        // If an alarm is ringing, make sure there is a way to stop it even when the notification
        // could not be shown. Only once per ring, so Back from the alarm screen does not loop.
        if (AlarmService.isRinging && redirectedForRing != AlarmService.ringStartedAt) {
            redirectedForRing = AlarmService.ringStartedAt
            startActivity(AlarmActivity.createIntent(this, AlarmService.currentLabel))
        }
        refresh()
    }

    override fun onStop() {
        if (observing) {
            contentResolver.unregisterContentObserver(calendarObserver)
            observing = false
        }
        handler.removeCallbacks(refreshRunnable)
        super.onStop()
    }

    override fun onDestroy() {
        playlistLoad?.cancel()
        playlistLoad = null
        io.shutdown()
        super.onDestroy()
    }

    private fun startObserving() {
        if (observing || !repo.hasPermission()) return
        try {
            contentResolver.registerContentObserver(
                CalendarContract.CONTENT_URI, true, calendarObserver
            )
            observing = true
        } catch (e: SecurityException) {
            Log.w(TAG, "Could not observe the calendar", e)
        }
    }

    // ---- Loading and rendering -------------------------------------------------------------

    /** Re-syncs the alarm and redraws the screen. The calendar read happens off the UI thread. */
    private fun refresh() {
        if (io.isShutdown) return
        io.execute {
            val state = loadState()
            runOnUiThread {
                if (!isFinishing && !isDestroyed) render(state)
            }
        }
    }

    private fun loadState(): State {
        val next = AlarmScheduler.syncNow(this)
        val now = System.currentTimeMillis()
        val calendarId = prefs.calendarId
        var alarms = emptyList<AlarmCard>()
        var calendarMissing = false
        if (calendarId != Prefs.NO_CALENDAR && repo.hasPermission()) {
            try {
                calendarMissing = repo.listCalendars().none { it.id == calendarId }
                // 14 days covers every weekday at least twice, so weekly repeat days are all seen.
                alarms = AlarmCards.build(
                    repo.instances(calendarId, now, now + AlarmScheduler.LOOKAHEAD_MS),
                    now,
                    ZoneId.systemDefault(),
                    getString(R.string.untitled_event),
                )
            } catch (e: Exception) {
                Log.w(TAG, "Could not read the calendar", e)
            }
        }
        val youTubeMusic = YouTubeMusic.installedPackage(this) != null
        return State(next, alarms, calendarMissing, prefs.lastSyncAt, youTubeMusic)
    }

    private fun render(state: State) {
        val next = state.next
        if (next == null) {
            binding.nextAlarmTime.setText(R.string.no_alarm)
            binding.nextAlarmLabel.visibility = View.GONE
        } else {
            binding.nextAlarmTime.text = formatWhen(next.triggerAtMillis)
            binding.nextAlarmLabel.text = next.label
            binding.nextAlarmLabel.visibility = View.VISIBLE
        }
        binding.lastSync.text = getString(
            R.string.last_checked,
            DateFormat.getTimeFormat(this).format(Date(state.lastSyncAt)),
        )

        val calendarName = prefs.calendarName
        binding.calendarName.text = when {
            prefs.calendarId == Prefs.NO_CALENDAR || calendarName == null ->
                getString(R.string.no_calendar_chosen)
            state.calendarMissing -> getString(R.string.calendar_not_found, calendarName)
            else -> calendarName
        }

        youTubeMusicInstalled = state.youTubeMusicInstalled
        renderSound()

        val calendarOk = repo.hasPermission()
        val notificationsOk = NotificationManagerCompat.from(this).areNotificationsEnabled()
        val exactOk = AlarmScheduler.canScheduleExact(this)
        val fullScreenOk = canUseFullScreenIntent()
        binding.rowCalendar.visibility = visibleIf(!calendarOk)
        binding.rowNotifications.visibility = visibleIf(!notificationsOk)
        binding.rowExact.visibility = visibleIf(!exactOk)
        binding.rowFullScreen.visibility = visibleIf(!fullScreenOk)
        binding.permissionsOk.visibility =
            visibleIf(calendarOk && notificationsOk && exactOk && fullScreenOk)

        binding.noAlarms.visibility = visibleIf(state.alarms.isEmpty())
        binding.alarmList.removeAllViews()
        for (card in state.alarms) {
            binding.alarmList.addView(AlarmCardViews.create(layoutInflater, binding.alarmList, card))
        }
    }

    private fun renderSound() {
        val playlist = prefs.defaultPlaylist
        binding.soundName.text = when {
            playlist == null -> getString(R.string.sound_alarm_tone)
            youTubeMusicInstalled -> getString(R.string.sound_youtube_music, playlist.title)
            else -> getString(R.string.sound_youtube_music_missing, playlist.title)
        }
    }

    private fun formatWhen(millis: Long): String =
        DateUtils.formatDateTime(
            this,
            millis,
            DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_DATE or
                DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL,
        )

    private fun visibleIf(visible: Boolean): Int = if (visible) View.VISIBLE else View.GONE

    // ---- Actions ---------------------------------------------------------------------------

    private fun chooseCalendar() {
        if (!repo.hasPermission()) {
            requestCalendar.launch(Manifest.permission.READ_CALENDAR)
            return
        }
        if (io.isShutdown) return
        io.execute {
            val calendars = try {
                repo.listCalendars()
            } catch (e: Exception) {
                Log.w(TAG, "Could not list calendars", e)
                emptyList<CalendarInfo>()
            }
            runOnUiThread {
                if (!isFinishing && !isDestroyed) showCalendarDialog(calendars)
            }
        }
    }

    private fun showCalendarDialog(calendars: List<CalendarInfo>) {
        if (calendars.isEmpty()) {
            Toast.makeText(this, R.string.no_calendars_found, Toast.LENGTH_LONG).show()
            return
        }
        val names = calendars
            .map { getString(R.string.calendar_entry, it.name, it.account) }
            .toTypedArray()
        val checked = calendars.indexOfFirst { it.id == prefs.calendarId }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.choose_calendar_title)
            .setSingleChoiceItems(names, checked) { dialog, which ->
                prefs.calendarId = calendars[which].id
                prefs.calendarName = calendars[which].name
                dialog.dismiss()
                refresh()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Lists YouTube Music's playlists (off the UI thread), then offers them with the alarm tone. */
    private fun chooseSound() {
        if (playlistLoad != null) return
        binding.chooseSound.isEnabled = false
        binding.chooseSound.setText(R.string.loading_playlists)
        playlistLoad = PlaylistBrowser.load(this) { listing ->
            playlistLoad = null
            binding.chooseSound.isEnabled = true
            binding.chooseSound.setText(R.string.choose_sound)
            if (isFinishing || isDestroyed) return@load
            when (listing) {
                is PlaylistListing.Found -> showSoundDialog(listing.playlists)
                is PlaylistListing.Failed -> showSoundProblem(listing.problem)
            }
        }
    }

    /**
     * The alarm tone and the library's playlists, plus "Use a link…" for a playlist that is not
     * in the library. That is a button rather than a list entry: the list opens scrolled to the
     * chosen playlist, which would hide an entry at the top.
     */
    private fun showSoundDialog(playlists: List<LibraryPlaylist>) {
        val names = (listOf(getString(R.string.sound_alarm_tone)) + playlists.map { it.title })
            .toTypedArray()
        val current = prefs.defaultPlaylist
        val checked = if (current == null) 0 else {
            // -1 (nothing checked) for a playlist chosen by link or no longer in the library.
            playlists.indexOfFirst { it.id == current.id }.let { if (it < 0) -1 else it + 1 }
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.choose_sound_title)
            .setSingleChoiceItems(names, checked) { dialog, which ->
                saveDefaultPlaylist(if (which == 0) null else playlists[which - 1])
                dialog.dismiss()
            }
            .setNeutralButton(R.string.use_link) { _, _ -> showLinkDialog(playlists) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /**
     * Explains why there is nothing to choose from. Unless YouTube Music is missing, a playlist
     * can still be given by link; and a chosen playlist can be swapped back for the alarm tone.
     */
    private fun showSoundProblem(problem: PlaylistProblem) {
        val message = when (problem) {
            PlaylistProblem.NOT_INSTALLED -> R.string.ytm_not_installed
            PlaylistProblem.REFUSED -> R.string.ytm_refused
            PlaylistProblem.NO_ANSWER -> R.string.ytm_no_answer
            PlaylistProblem.NO_LIBRARY -> R.string.ytm_no_library
            PlaylistProblem.NO_PLAYLISTS -> R.string.ytm_no_playlists
            PlaylistProblem.NO_IDS -> R.string.ytm_no_ids
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.choose_sound_title)
            .setMessage(message)
        if (problem == PlaylistProblem.NOT_INSTALLED) {
            dialog.setPositiveButton(android.R.string.ok, null)
        } else {
            dialog.setPositiveButton(R.string.use_link) { _, _ -> showLinkDialog(emptyList()) }
                .setNegativeButton(android.R.string.cancel, null)
        }
        if (prefs.defaultPlaylist != null) {
            dialog.setNeutralButton(R.string.use_alarm_tone) { _, _ -> saveDefaultPlaylist(null) }
        }
        dialog.show()
    }

    /**
     * Asks for a playlist link or ID and makes it the default playlist. It is titled as in the
     * library if it is among the playlists just [listed], else with a generic label.
     */
    private fun showLinkDialog(listed: List<LibraryPlaylist>) {
        val field = DialogPlaylistLinkBinding.inflate(layoutInflater)
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.link_title)
            .setMessage(R.string.link_message)
            .setView(field.root)
            // Replaced once shown, so that a link without a playlist keeps the dialog open.
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        fun accept() {
            val id = AlarmSound.playlistIdFromLink(field.linkInput.text?.toString())
            if (id == null) {
                field.linkLayout.error = getString(R.string.link_no_playlist)
                return
            }
            val title = listed.firstOrNull { it.id == id }?.title
                ?: getString(R.string.playlist_from_link)
            saveDefaultPlaylist(LibraryPlaylist(id, title))
            dialog.dismiss()
        }

        dialog.setOnShowListener {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener { accept() }
        }
        field.linkInput.setOnEditorActionListener { _, actionId, event ->
            when {
                actionId == EditorInfo.IME_ACTION_DONE -> {
                    accept()
                    true
                }
                // A hardware Enter: accept on the press, and keep the release from moving focus.
                event?.keyCode == KeyEvent.KEYCODE_ENTER -> {
                    if (event.action == KeyEvent.ACTION_DOWN) accept()
                    true
                }
                else -> false
            }
        }
        field.linkInput.doAfterTextChanged { field.linkLayout.error = null }
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
        field.linkInput.requestFocus()
    }

    private fun saveDefaultPlaylist(playlist: LibraryPlaylist?) {
        prefs.defaultPlaylist = playlist
        // Playlists are only offered once YouTube Music has been found.
        if (playlist != null) youTubeMusicInstalled = true
        renderSound()
    }

    private fun scheduleTestAlarm() {
        if (io.isShutdown) return
        io.execute {
            AlarmScheduler.scheduleTest(this)
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    Toast.makeText(this, R.string.test_alarm_scheduled, Toast.LENGTH_LONG).show()
                    refresh()
                }
            }
        }
    }

    // ---- Permissions -----------------------------------------------------------------------

    private fun canUseFullScreenIntent(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return true
        return getSystemService(NotificationManager::class.java)?.canUseFullScreenIntent() != false
    }

    private fun fixNotifications() {
        val needsRuntimeGrant = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        if (needsRuntimeGrant) {
            requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            openNotificationSettings()
        }
    }

    private fun fixExactAlarms() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            launchSettings(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, packageUri()))
        }
    }

    private fun fixFullScreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            launchSettings(
                Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, packageUri())
            )
        }
    }

    private fun openNotificationSettings() {
        launchSettings(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        )
    }

    private fun openAppSettings() {
        launchSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri()))
    }

    private fun launchSettings(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "No settings screen for ${intent.action}", e)
            if (intent.action != Settings.ACTION_APPLICATION_DETAILS_SETTINGS) openAppSettings()
        }
    }

    private fun packageUri(): Uri = Uri.fromParts("package", packageName, null)

    private companion object {
        const val TAG = "MainActivity"
    }
}
