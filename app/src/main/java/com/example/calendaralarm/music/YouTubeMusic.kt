package com.example.calendaralarm.music

import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build

/**
 * How the app reaches YouTube Music patched with Morphe. Playlists are listed and played through
 * its media browser service, the one Android Auto uses:
 *
 *  - Morphe's "Android Auto third-party apps" patch lets any installed app connect to it and
 *    browse root → Library → Playlists;
 *  - Morphe's "Alarm app playback" patch puts each playlist's ID in its media item's description
 *    extras, and plays `morphe:alarm:playlist:<id>` in order on the alarm stream.
 */
object YouTubeMusic {

    /** Morphe's patched app first, then the original package name, which root installs keep. */
    val PACKAGES = listOf(
        "app.morphe.android.apps.youtube.music",
        "com.google.android.apps.youtube.music",
    )

    /** The media browser service, under the same class name in both packages. */
    const val SERVICE_CLASS =
        "com.google.android.apps.youtube.music.mediabrowser.MusicBrowserService"

    /** The Library node, a child of the browse root. */
    const val BROWSE_LIBRARY = "morphe:aa:library"

    /** The Playlists node, a child of Library. Its children are the library's playlists. */
    const val BROWSE_PLAYLISTS = "morphe-aa-library://collection/PLAYLISTS"

    /** Description-extras key holding a playlist media item's playlist ID. */
    const val EXTRA_PLAYLIST_ID = "app.morphe.music.PLAYLIST_ID"

    /** Media ID that starts a playlist, in order, as an alarm: this prefix and the playlist ID. */
    const val ALARM_MEDIA_ID_PREFIX = "morphe:alarm:playlist:"

    /**
     * Extras key, in the request to play [ALARM_MEDIA_ID_PREFIX], for a binder of this app. Alarm
     * playback then lasts until this app stops it or dies, instead of 15 minutes at most.
     */
    const val EXTRA_ALARM_TOKEN = "app.morphe.music.ALARM_TOKEN"

    fun alarmMediaId(playlistId: String): String = ALARM_MEDIA_ID_PREFIX + playlistId

    fun serviceComponent(packageName: String): ComponentName =
        ComponentName(packageName, SERVICE_CLASS)

    /** The installed, enabled YouTube Music package to use, or null if there is none. */
    fun installedPackage(context: Context): String? =
        PACKAGES.firstOrNull { applicationInfo(context, it)?.enabled == true }

    private fun applicationInfo(context: Context, packageName: String): ApplicationInfo? =
        try {
            val pm = context.packageManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
        } catch (e: PackageManager.NameNotFoundException) {
            null
        }
}
