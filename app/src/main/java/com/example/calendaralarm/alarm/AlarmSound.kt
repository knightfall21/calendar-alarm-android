package com.example.calendaralarm.alarm

import kotlin.math.roundToInt

/** A playlist in the YouTube Music library: its ID and its title. */
data class LibraryPlaylist(val id: String, val title: String)

/** The playlist an event's `Playlist:` line asks for. */
sealed interface PlaylistRef {
    /** A playlist ID, taken from a link or written out. Played as it is. */
    data class Id(val id: String) : PlaylistRef

    /** Anything else: a title, looked up among the library's playlists, ignoring case. */
    data class Name(val name: String) : PlaylistRef
}

/** What a ringing alarm plays. */
sealed interface SoundTarget {
    /** The phone's alarm tone. */
    data object AlarmTone : SoundTarget

    /**
     * A YouTube Music playlist. [fallbackId], the app's default playlist if one is chosen, plays
     * instead when [playlist] is a name that matches no playlist in the library.
     */
    data class Playlist(val playlist: PlaylistRef, val fallbackId: String? = null) : SoundTarget
}

/**
 * Which sound an alarm plays. An event picks a playlist with a line `Playlist: <name, link or ID>`
 * in its description; without one, the app's default playlist plays, or else the alarm tone.
 *
 * Pure Kotlin with no Android dependencies, covered by JUnit tests.
 */
object AlarmSound {

    /** YouTube Music's "Liked music" playlist. */
    private const val LIKED_MUSIC = "LM"

    /** The shortest `PL…` playlist ID: "PL" and 16 hex digits. Current ones have 32 characters. */
    private const val MIN_PL_ID_LENGTH = 18

    // ---- The Playlist: line ----------------------------------------------------------------

    private val PLAYLIST_LINE = Regex("""^\s*playlist\s*:(.*)$""", RegexOption.IGNORE_CASE)

    /**
     * The value of the first `Playlist:` line in an event description (case-insensitive), or
     * null if there is none. The HTML that Google Calendar puts in descriptions is removed first.
     */
    fun playlistValue(description: String?): String? {
        if (description.isNullOrBlank()) return null
        for (line in toPlainText(description).lineSequence()) {
            val match = PLAYLIST_LINE.matchEntire(line) ?: continue
            val value = unquote(match.groupValues[1].trim())
            if (value.isNotEmpty()) return value
        }
        return null
    }

    // ---- What the value means --------------------------------------------------------------

    /**
     * Classifies a `Playlist:` value. A youtube.com, music.youtube.com or youtu.be link becomes
     * its `list=` playlist ID; a bare playlist ID (`PL…`, `OLAK5uy_…`, `RDCLAK…` or `LM`, with
     * any leading `VL` removed) is used as it is; anything else is a playlist name.
     */
    fun parse(value: String?): PlaylistRef? {
        val text = value?.trim().orEmpty()
        if (text.isEmpty()) return null
        linkPlaylistId(text.split(WHITESPACE, limit = 2).first())?.let { return PlaylistRef.Id(it) }
        bareId(text)?.let { return PlaylistRef.Id(it) }
        return PlaylistRef.Name(text)
    }

    /**
     * The playlist ID in text pasted as a playlist link: a YouTube or YouTube Music link with a
     * `list=` playlist, found anywhere in the text so a whole shared message works too, or the
     * text itself as a bare playlist ID (`PL…`, `OLAK5uy_…`, `RDCLAK…` or `LM`, any leading `VL`
     * removed). Null if there is no playlist in it.
     */
    fun playlistIdFromLink(text: String?): String? {
        val trimmed = text?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        bareId(trimmed)?.let { return it }
        return trimmed.split(WHITESPACE).firstNotNullOfOrNull { word ->
            linkPlaylistId(word.trim(*AROUND_A_LINK))
        }
    }

    /**
     * What to play: the playlist the event names ([sound], its `Playlist:` value), else the
     * app's default playlist, else the alarm tone.
     */
    fun target(sound: String?, defaultPlaylistId: String?): SoundTarget {
        val fallback = defaultPlaylistId?.trim()?.takeIf { it.isNotEmpty() }
        val eventPlaylist = parse(sound)
        return when {
            eventPlaylist != null -> SoundTarget.Playlist(eventPlaylist, fallback)
            fallback != null -> SoundTarget.Playlist(PlaylistRef.Id(fallback))
            else -> SoundTarget.AlarmTone
        }
    }

    /**
     * The playlist ID to play: an ID as it is; a name looked up in [library]; for a name that
     * matches nothing, the fallback (default) playlist; null if there is none.
     */
    fun resolve(target: SoundTarget.Playlist, library: List<LibraryPlaylist>): String? =
        when (val playlist = target.playlist) {
            is PlaylistRef.Id -> playlist.id
            is PlaylistRef.Name -> findByName(library, playlist.name)?.id ?: target.fallbackId
        }

    /** The first playlist titled [name], ignoring case and runs of spaces. */
    fun findByName(library: List<LibraryPlaylist>, name: String): LibraryPlaylist? {
        val wanted = collapseSpaces(name)
        if (wanted.isEmpty()) return null
        return library.firstOrNull { collapseSpaces(it.title).equals(wanted, ignoreCase = true) }
    }

    /**
     * The media volume step at the same share of its range as the alarm volume, for a playlist
     * that ends up playing as media rather than as an alarm: alarm 5 of 7 is media 11 of 15.
     */
    fun mediaVolumeFor(alarmVolume: Int, alarmMax: Int, mediaMax: Int): Int {
        if (alarmMax <= 0 || mediaMax <= 0) return 0
        val share = alarmVolume.coerceIn(0, alarmMax).toDouble() / alarmMax
        return (share * mediaMax).roundToInt()
    }

    // ---- Links and IDs ---------------------------------------------------------------------

    private val WHITESPACE = Regex("""\s+""")
    private val ID_CHARS = Regex("""[A-Za-z0-9_-]+""")
    private val YOUTUBE_LINK = Regex(
        """^(?:https?://)?(?:[a-z0-9-]+\.)*(?:youtube\.com|youtu\.be)(?:[/?#].*)?$""",
        RegexOption.IGNORE_CASE,
    )
    private val LIST_PARAM = Regex("""[?&#]list=([A-Za-z0-9_-]+)""")
    /** A playlist page shown by its browse ID: music.youtube.com/browse/VL<playlist ID>. */
    private val BROWSE_PATH = Regex("""/browse/VL([A-Za-z0-9_-]+)""")
    /** Brackets, quotes and punctuation that can surround a link in a sentence. */
    private val AROUND_A_LINK =
        charArrayOf('(', ')', '[', ']', '<', '>', '"', '\'', '“', '”', '‘', '’', ',', ';', '!')

    /** The playlist ID in a YouTube or YouTube Music link, or null if it is not one. */
    private fun linkPlaylistId(link: String): String? {
        if (!YOUTUBE_LINK.matches(link)) return null
        LIST_PARAM.find(link)?.let { return stripBrowsePrefix(it.groupValues[1]) }
        return BROWSE_PATH.find(link)?.groupValues?.get(1)
    }

    /** [value] as a playlist ID, if it looks like one of the kinds YouTube Music uses. */
    private fun bareId(value: String): String? {
        if (!ID_CHARS.matches(value)) return null
        val id = stripBrowsePrefix(value)
        val looksLikeId = id == LIKED_MUSIC ||
            (id.startsWith("PL") && id.length >= MIN_PL_ID_LENGTH) ||
            (id.startsWith("OLAK5uy_") && id.length > "OLAK5uy_".length) ||
            (id.startsWith("RDCLAK") && id.length > "RDCLAK".length)
        return id.takeIf { looksLikeId }
    }

    /** YouTube Music's browse ID for a playlist is "VL" and the playlist ID. */
    private fun stripBrowsePrefix(id: String): String =
        if (id.startsWith("VL") && id.length > 2) id.substring(2) else id

    // ---- Description HTML ------------------------------------------------------------------

    private val ANCHOR = Regex(
        """<a\b[^>]*?\bhref\s*=\s*(["'])(.*?)\1[^>]*>(.*?)</a\s*>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val LINE_BREAK_TAG = Regex("""<br\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val BLOCK_TAG = Regex(
        """</?(?:p|div|li|ul|ol|h[1-6]|tr|table|blockquote|pre)\b[^>]*>""",
        RegexOption.IGNORE_CASE,
    )
    private val ANY_TAG = Regex("""</?[a-zA-Z][^>]*>""")
    private val ENTITY = Regex("""&(#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}|[a-zA-Z]+);""")
    private val NAMED_ENTITIES = mapOf(
        "nbsp" to " ", "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'",
    )

    /**
     * A description as plain text. Google Calendar keeps descriptions written on the web as
     * HTML: line breaks and blocks become new lines, other tags go, entities are decoded. A link
     * whose target is a YouTube playlist becomes that target, whatever its text says.
     */
    internal fun toPlainText(description: String): String =
        description
            .replace(ANCHOR) { link ->
                val href = decodeEntities(link.groupValues[2]).trim()
                if (linkPlaylistId(href) != null) href else link.groupValues[3]
            }
            .replace(LINE_BREAK_TAG, "\n")
            .replace(BLOCK_TAG, "\n")
            .replace(ANY_TAG, "")
            .let(::decodeEntities)
            .replace(' ', ' ')

    private fun decodeEntities(text: String): String =
        ENTITY.replace(text) { entity ->
            val name = entity.groupValues[1]
            when {
                name.startsWith("#x", ignoreCase = true) -> codePoint(name.substring(2).toIntOrNull(16))
                name.startsWith("#") -> codePoint(name.substring(1).toIntOrNull())
                else -> NAMED_ENTITIES[name.lowercase()]
            } ?: entity.value
        }

    private fun codePoint(value: Int?): String? =
        if (value == null || value <= 0 || !Character.isValidCodePoint(value)) {
            null
        } else {
            String(Character.toChars(value))
        }

    private val QUOTES = listOf("\"" to "\"", "“" to "”", "„" to "“", "«" to "»")

    /** `"Morning Mix"` → `Morning Mix`. */
    private fun unquote(value: String): String {
        for ((open, close) in QUOTES) {
            if (value.length > open.length + close.length &&
                value.startsWith(open) && value.endsWith(close)
            ) {
                return value.substring(open.length, value.length - close.length).trim()
            }
        }
        return value
    }

    private fun collapseSpaces(text: String): String = text.trim().replace(WHITESPACE, " ")
}
