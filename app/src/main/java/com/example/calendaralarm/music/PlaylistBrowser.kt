package com.example.calendaralarm.music

import android.content.Context
import android.media.browse.MediaBrowser
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import com.example.calendaralarm.alarm.LibraryPlaylist

/** Why YouTube Music's playlists could not be listed. */
enum class PlaylistProblem {
    /** Neither YouTube Music package is installed (or it is disabled). */
    NOT_INSTALLED,

    /** It would not let this app connect: it lacks the "Android Auto third-party apps" patch. */
    REFUSED,

    /** It did not answer in time. */
    NO_ANSWER,

    /** Its browse tree has no Library → Playlists: signed out, or not patched as expected. */
    NO_LIBRARY,

    /** The library has no playlists. */
    NO_PLAYLISTS,

    /** The playlists came without their IDs: it lacks the "Alarm app playback" patch. */
    NO_IDS,
}

/** The outcome of listing YouTube Music's playlists. */
sealed interface PlaylistListing {
    data class Found(val playlists: List<LibraryPlaylist>) : PlaylistListing
    data class Failed(val problem: PlaylistProblem) : PlaylistListing
}

/**
 * Lists the playlists in YouTube Music's library for the app's playlist picker: connects to its
 * media browser service, browses root → Library → Playlists ([LibraryWalk]), and disconnects.
 * All of it runs on a background thread of its own; see [load].
 */
class PlaylistBrowser private constructor(
    context: Context,
    private val onResult: (PlaylistListing) -> Unit,
) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("PlaylistBrowser").apply { start() }
    private val worker = Handler(thread.looper)

    // Worker thread only.
    private var browser: MediaBrowser? = null
    private var walk: LibraryWalk? = null
    private var finished = false
    private val connectTimeout = Runnable { finish(PlaylistListing.Failed(PlaylistProblem.NO_ANSWER)) }

    // Main thread only.
    private var cancelled = false

    /** Stops loading and disconnects; the result is not delivered after this. Main thread. */
    fun cancel() {
        cancelled = true
        worker.post { finish(null) }
    }

    private fun start() {
        worker.post {
            val musicPackage = YouTubeMusic.installedPackage(app)
            if (musicPackage == null) {
                finish(PlaylistListing.Failed(PlaylistProblem.NOT_INSTALLED))
                return@post
            }
            worker.postDelayed(connectTimeout, CONNECT_TIMEOUT_MS)
            // Built on the worker thread: MediaBrowser delivers its callbacks on the thread that
            // created it.
            val connecting = MediaBrowser(
                app,
                YouTubeMusic.serviceComponent(musicPackage),
                object : MediaBrowser.ConnectionCallback() {
                    override fun onConnected() {
                        worker.removeCallbacks(connectTimeout)
                        val connected = browser ?: return
                        walk = LibraryWalk(connected, worker, BROWSE_TIMEOUT_MS) { finish(it) }
                            .also { it.start() }
                    }

                    override fun onConnectionFailed() {
                        finish(PlaylistListing.Failed(PlaylistProblem.REFUSED))
                    }

                    override fun onConnectionSuspended() {
                        finish(PlaylistListing.Failed(PlaylistProblem.NO_ANSWER))
                    }
                },
                null,
            )
            browser = connecting
            try {
                connecting.connect()
            } catch (e: RuntimeException) {
                Log.w(TAG, "Could not connect to $musicPackage", e)
                finish(PlaylistListing.Failed(PlaylistProblem.REFUSED))
            }
        }
    }

    /** Worker thread. Reports [result] on the main thread, unless null or cancelled. */
    private fun finish(result: PlaylistListing?) {
        if (finished) return
        finished = true
        worker.removeCallbacks(connectTimeout)
        walk?.cancel()
        walk = null
        browser?.disconnect()
        browser = null
        // Lets the disconnect, already queued, run first.
        thread.quitSafely()
        if (result != null) {
            when (result) {
                is PlaylistListing.Found -> Log.i(TAG, "Found ${result.playlists.size} playlists")
                is PlaylistListing.Failed -> Log.i(TAG, "No playlists: ${result.problem}")
            }
            main.post { if (!cancelled) onResult(result) }
        }
    }

    companion object {
        private const val TAG = "PlaylistBrowser"

        /** YouTube Music may have to start its process first. */
        private const val CONNECT_TIMEOUT_MS = 10_000L

        /** The library may have to be fetched over the network. */
        private const val BROWSE_TIMEOUT_MS = 15_000L

        /**
         * Lists YouTube Music's playlists without blocking the calling thread; [onResult] runs on
         * the main thread, once, unless the returned handle is cancelled first.
         */
        fun load(context: Context, onResult: (PlaylistListing) -> Unit): PlaylistBrowser =
            PlaylistBrowser(context, onResult).also { it.start() }
    }
}

/**
 * Walks a connected [MediaBrowser] from its root to Library → Playlists and reports, once, the
 * playlists that carry an ID, in YouTube Music's order. Each step checks that the next node is
 * listed, so a YouTube Music without the expected nodes fails quickly instead of timing out.
 *
 * Runs on [handler]'s thread, which must be the one the browser delivers its callbacks on.
 */
internal class LibraryWalk(
    private val browser: MediaBrowser,
    private val handler: Handler,
    private val timeoutMs: Long,
    private val onResult: (PlaylistListing) -> Unit,
) {
    private var finished = false
    private val subscriptions = mutableListOf<Pair<String, MediaBrowser.SubscriptionCallback>>()
    private val timeout = Runnable { finish(PlaylistListing.Failed(PlaylistProblem.NO_ANSWER)) }

    fun start() {
        handler.postDelayed(timeout, timeoutMs)
        val root = try {
            browser.root
        } catch (e: IllegalStateException) {
            finish(PlaylistListing.Failed(PlaylistProblem.NO_ANSWER))
            return
        }
        children(root) { rootItems ->
            if (rootItems.none { it.mediaId == YouTubeMusic.BROWSE_LIBRARY }) {
                finish(PlaylistListing.Failed(PlaylistProblem.NO_LIBRARY))
                return@children
            }
            children(YouTubeMusic.BROWSE_LIBRARY) { libraryItems ->
                if (libraryItems.none { it.mediaId == YouTubeMusic.BROWSE_PLAYLISTS }) {
                    finish(PlaylistListing.Failed(PlaylistProblem.NO_LIBRARY))
                    return@children
                }
                children(YouTubeMusic.BROWSE_PLAYLISTS) { finish(listing(it)) }
            }
        }
    }

    /** Stops without reporting. */
    fun cancel() = finish(null)

    /** Loads the children of [parentId] once, then hands them to [then]. */
    private fun children(parentId: String, then: (List<MediaBrowser.MediaItem>) -> Unit) {
        val callback = object : MediaBrowser.SubscriptionCallback() {
            private var answered = false

            override fun onChildrenLoaded(
                parentId: String,
                children: List<MediaBrowser.MediaItem>,
            ) {
                // Later updates to a node already read are of no interest.
                if (answered || finished) return
                answered = true
                then(children)
            }

            override fun onError(parentId: String) {
                if (answered || finished) return
                answered = true
                Log.w(TAG, "YouTube Music could not list $parentId")
                finish(PlaylistListing.Failed(PlaylistProblem.NO_LIBRARY))
            }
        }
        subscriptions += parentId to callback
        try {
            browser.subscribe(parentId, callback)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Could not browse $parentId", e)
            finish(PlaylistListing.Failed(PlaylistProblem.NO_LIBRARY))
        }
    }

    private fun listing(items: List<MediaBrowser.MediaItem>): PlaylistListing {
        if (items.isEmpty()) return PlaylistListing.Failed(PlaylistProblem.NO_PLAYLISTS)
        val playlists = items
            .mapNotNull { item ->
                val id = playlistId(item) ?: return@mapNotNull null
                val title = item.description.title?.toString()?.trim().orEmpty()
                LibraryPlaylist(id, title.ifEmpty { id })
            }
            .distinctBy { it.id }
        return if (playlists.isEmpty()) {
            PlaylistListing.Failed(PlaylistProblem.NO_IDS)
        } else {
            PlaylistListing.Found(playlists)
        }
    }

    private fun playlistId(item: MediaBrowser.MediaItem): String? =
        try {
            item.description.extras
                ?.getString(YouTubeMusic.EXTRA_PLAYLIST_ID)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
        } catch (e: RuntimeException) {
            // Extras holding a class this app cannot load fail to unparcel.
            Log.w(TAG, "Unreadable extras on ${item.mediaId}", e)
            null
        }

    private fun finish(result: PlaylistListing?) {
        if (finished) return
        finished = true
        handler.removeCallbacks(timeout)
        // Unsubscribe once the current callback, if any, has returned.
        val done = subscriptions.toList()
        subscriptions.clear()
        handler.post {
            for ((parentId, callback) in done) {
                try {
                    browser.unsubscribe(parentId, callback)
                } catch (e: RuntimeException) {
                    Log.w(TAG, "Could not unsubscribe from $parentId", e)
                }
            }
        }
        if (result != null) onResult(result)
    }

    private companion object {
        const val TAG = "LibraryWalk"
    }
}
