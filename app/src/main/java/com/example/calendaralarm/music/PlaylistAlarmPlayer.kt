package com.example.calendaralarm.music

import android.content.Context
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.example.calendaralarm.alarm.AlarmSound
import com.example.calendaralarm.alarm.PlaylistRef
import com.example.calendaralarm.alarm.SoundTarget

/**
 * Plays a YouTube Music playlist as the alarm sound. It connects to the media browser service of
 * YouTube Music patched with Morphe, looks the playlist up if the event gave a name, then asks
 * YouTube Music's media session for `morphe:alarm:playlist:<id>`, which the "Alarm app playback"
 * patch plays in order on the alarm stream until [stop], and watches the playback state.
 *
 * [Listener.onPlaying] reports that playback has started. [Listener.onFailed] reports, at most
 * once, that it did not start within [START_TIMEOUT_MS], or that it later stopped, failed,
 * stalled or lost the connection; the caller then plays the alarm tone. Main thread only.
 */
class PlaylistAlarmPlayer(
    context: Context,
    private val musicPackage: String,
    private val listener: Listener,
) {
    interface Listener {
        /** YouTube Music is playing [playlistId]. */
        fun onPlaying(playlistId: String)

        /** The playlist did not start or no longer plays: play the alarm tone instead. */
        fun onFailed(reason: String)
    }

    private enum class State { IDLE, CONNECTING, LOOKING_UP, STARTING, PLAYING, FAILED, STOPPED }

    private val app = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private val alarmToken = Binder()

    private var state = State.IDLE
    private var target: SoundTarget.Playlist? = null
    private var playlistId: String? = null
    private var browser: MediaBrowser? = null
    private var walk: LibraryWalk? = null
    private var controller: MediaController? = null
    private var stalling = false

    private val startTimeout = Runnable {
        fail("not playing ${START_TIMEOUT_MS / 1000} s after the alarm went off")
    }
    private val stallTimeout = Runnable {
        fail("paused or buffering for ${STALL_TIMEOUT_MS / 1000} s")
    }
    private val endLateStartGuard = Runnable { releaseController() }

    fun start(target: SoundTarget.Playlist) {
        if (state != State.IDLE) return
        // One alarm plays at a time. An earlier player still watching for a late start must not
        // stop this one's playback.
        latest?.takeIf { it !== this }?.releaseController()
        latest = this
        this.target = target
        state = State.CONNECTING
        handler.postDelayed(startTimeout, START_TIMEOUT_MS)
        try {
            val connecting = MediaBrowser(
                app, YouTubeMusic.serviceComponent(musicPackage), connectionCallback, null,
            )
            browser = connecting
            connecting.connect()
        } catch (e: RuntimeException) {
            fail("could not connect to $musicPackage: $e")
        }
    }

    /** Stops YouTube Music and disconnects. Safe in any state, and more than once. */
    fun stop() {
        val was = state
        if (was == State.STOPPED) return
        state = State.STOPPED
        // After a failure everything is shut down already.
        if (was != State.FAILED) shutDown(guardLateStart = was != State.PLAYING)
    }

    private val connectionCallback = object : MediaBrowser.ConnectionCallback() {
        override fun onConnected() {
            if (state != State.CONNECTING) return
            when (val playlist = target?.playlist) {
                is PlaylistRef.Id -> play(playlist.id)
                is PlaylistRef.Name -> lookUp(playlist.name)
                null -> fail("nothing to play")
            }
        }

        override fun onConnectionFailed() {
            fail("$musicPackage refused the connection")
        }

        override fun onConnectionSuspended() {
            fail("lost the connection to $musicPackage")
        }
    }

    /** Finds a playlist by name in the library; an unknown name plays the default instead. */
    private fun lookUp(name: String) {
        val connected = browser ?: return
        state = State.LOOKING_UP
        walk = LibraryWalk(connected, handler, LOOKUP_TIMEOUT_MS) { listing ->
            walk = null
            val target = target
            if (state != State.LOOKING_UP || target == null) return@LibraryWalk
            val library = when (listing) {
                is PlaylistListing.Found -> listing.playlists
                is PlaylistListing.Failed -> {
                    Log.w(TAG, "Could not list the playlists (${listing.problem})")
                    emptyList()
                }
            }
            val id = AlarmSound.resolve(target, library)
            if (id == null) {
                fail("no playlist is called \"$name\" and no default playlist is chosen")
            } else {
                Log.i(TAG, "Playlist \"$name\" resolved to $id (${library.size} in the library)")
                play(id)
            }
        }.also { it.start() }
    }

    private fun play(id: String) {
        val connected = browser ?: return
        val session = try {
            MediaController(app, connected.sessionToken)
        } catch (e: RuntimeException) {
            fail("no media session: $e")
            return
        }
        controller = session
        playlistId = id
        state = State.STARTING
        session.registerCallback(controllerCallback, handler)
        Log.i(TAG, "Asking $musicPackage to play playlist $id")
        val controls = session.transportControls
        // Stopping first makes YouTube Music let go of the audio output of earlier playback that
        // is only paused. It would otherwise play the alarm through that one, as media: only an
        // audio output it creates once the alarm has started plays as an alarm.
        controls.stop()
        // The token tells YouTube Music that alarm playback lasts while this app lives: until
        // stop() stops it, or until this app dies without stopping it.
        val extras = Bundle().apply { putBinder(YouTubeMusic.EXTRA_ALARM_TOKEN, alarmToken) }
        controls.playFromMediaId(YouTubeMusic.alarmMediaId(id), extras)
    }

    private val controllerCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(playbackState: PlaybackState?) {
            onPlaybackState(playbackState)
        }

        override fun onSessionDestroyed() {
            if (state == State.STARTING || state == State.PLAYING) {
                fail("YouTube Music closed its media session")
            } else {
                releaseController()
            }
        }
    }

    private fun onPlaybackState(playbackState: PlaybackState?) {
        val playback = playbackState?.state ?: PlaybackState.STATE_NONE
        when (state) {
            State.STARTING -> when (playback) {
                PlaybackState.STATE_PLAYING -> {
                    state = State.PLAYING
                    handler.removeCallbacks(startTimeout)
                    listener.onPlaying(playlistId.orEmpty())
                }
                PlaybackState.STATE_ERROR -> fail("error: ${playbackState?.errorMessage}")
                // Anything else (connecting, buffering, the end of what played before) is on the
                // way; the start timeout covers it never getting there.
                else -> Unit
            }

            State.PLAYING -> when (playback) {
                PlaybackState.STATE_PLAYING -> {
                    stalling = false
                    handler.removeCallbacks(stallTimeout)
                }
                PlaybackState.STATE_STOPPED -> fail("playback stopped")
                PlaybackState.STATE_ERROR -> fail("error: ${playbackState?.errorMessage}")
                // Paused, buffering, skipping, between states: fine for a moment, not for long.
                else -> if (!stalling) {
                    stalling = true
                    handler.postDelayed(stallTimeout, STALL_TIMEOUT_MS)
                }
            }

            // Told to stop before it had started: a start that was already on its way must not
            // play on once the alarm is over (or once the alarm tone has taken over).
            State.FAILED, State.STOPPED ->
                if (playback == PlaybackState.STATE_PLAYING) stopPlayback()

            State.IDLE, State.CONNECTING, State.LOOKING_UP -> Unit
        }
    }

    private fun fail(reason: String) {
        if (state == State.FAILED || state == State.STOPPED) return
        state = State.FAILED
        Log.w(TAG, "Playlist alarm failed: $reason")
        shutDown(guardLateStart = true)
        listener.onFailed(reason)
    }

    /**
     * Stops playback and disconnects. With [guardLateStart], keeps watching the media session for
     * a while and stops any playback that only starts now.
     */
    private fun shutDown(guardLateStart: Boolean) {
        handler.removeCallbacks(startTimeout)
        handler.removeCallbacks(stallTimeout)
        stalling = false
        walk?.cancel()
        walk = null
        if (controller != null) {
            stopPlayback()
            if (guardLateStart) {
                handler.postDelayed(endLateStartGuard, LATE_START_GUARD_MS)
            } else {
                releaseController()
            }
        }
        browser?.disconnect()
        browser = null
    }

    private fun stopPlayback() {
        try {
            controller?.transportControls?.stop()
        } catch (e: RuntimeException) {
            Log.w(TAG, "Could not stop YouTube Music", e)
        }
    }

    private fun releaseController() {
        handler.removeCallbacks(endLateStartGuard)
        controller?.unregisterCallback(controllerCallback)
        controller = null
        if (latest === this) latest = null
    }

    companion object {
        private const val TAG = "PlaylistAlarmPlayer"

        /** The most recently started player. Main thread only. */
        private var latest: PlaylistAlarmPlayer? = null

        /** Without playback by then, the alarm tone takes over. */
        const val START_TIMEOUT_MS = 20_000L

        /** Looking a name up; leaves time to play the default playlist if it is not found. */
        private const val LOOKUP_TIMEOUT_MS = 10_000L

        /** How long playback may pause or buffer while ringing before the alarm tone takes over. */
        private const val STALL_TIMEOUT_MS = 20_000L

        /** How long a stopped start is watched for, in case playback begins only afterwards. */
        private const val LATE_START_GUARD_MS = 15_000L
    }
}
