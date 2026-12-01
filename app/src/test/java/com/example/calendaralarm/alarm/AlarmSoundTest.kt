package com.example.calendaralarm.alarm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AlarmSoundTest {

    private val pl = "PLFgquLnL59alCl_2TQvOiD5Vgm1hCaGSI"
    private val album = "OLAK5uy_kR5_mBdtJRGCKb1N4K3m6vhgTXjCs1Rm0"
    private val curated = "RDCLAK5uy_kmPRjHDECIcuVwnKsx2Ng7fyNgFKWNJFs"

    // ---- Finding the Playlist: line --------------------------------------------------------

    @Test
    fun plainTextLineIsFound() {
        assertEquals(
            "Morning Mix",
            AlarmSound.playlistValue("Get up!\nPlaylist: Morning Mix\nThen coffee"),
        )
    }

    @Test
    fun lineIsCaseInsensitiveAndToleratesSpacing() {
        assertEquals("Chill", AlarmSound.playlistValue("PLAYLIST: Chill"))
        assertEquals("Chill", AlarmSound.playlistValue("playlist:Chill"))
        assertEquals("Chill", AlarmSound.playlistValue("   Playlist :   Chill   "))
        assertEquals("Chill", AlarmSound.playlistValue("Notes\r\nPlaylist: Chill\r\nMore"))
    }

    @Test
    fun firstPlaylistLineWins() {
        assertEquals("One", AlarmSound.playlistValue("Playlist: One\nPlaylist: Two"))
    }

    @Test
    fun blankPlaylistLineIsSkipped() {
        assertEquals("Two", AlarmSound.playlistValue("Playlist:\nPlaylist:   \nPlaylist: Two"))
        assertNull(AlarmSound.playlistValue("Playlist:   "))
    }

    @Test
    fun noPlaylistLine() {
        assertNull(AlarmSound.playlistValue(null))
        assertNull(AlarmSound.playlistValue(""))
        assertNull(AlarmSound.playlistValue("Just a note"))
        // Only a line that starts with "Playlist:" counts.
        assertNull(AlarmSound.playlistValue("My playlist: Chill"))
        assertNull(AlarmSound.playlistValue("Playlists: Chill"))
    }

    @Test
    fun surroundingQuotesAreRemoved() {
        assertEquals("Morning Mix", AlarmSound.playlistValue("Playlist: \"Morning Mix\""))
        assertEquals("Morning Mix", AlarmSound.playlistValue("Playlist: “Morning Mix”"))
        assertEquals("Rock \"n\" Roll", AlarmSound.playlistValue("Playlist: Rock \"n\" Roll"))
    }

    // ---- Google Calendar's HTML ------------------------------------------------------------

    @Test
    fun lineBreakTagsSplitLines() {
        assertEquals(
            "Morning Mix",
            AlarmSound.playlistValue("Get up!<br>Playlist: Morning Mix<br/>Then coffee"),
        )
    }

    @Test
    fun blockTagsSplitLines() {
        assertEquals(
            "Morning Mix",
            AlarmSound.playlistValue("<div>Get up!</div><div>Playlist: Morning Mix</div>"),
        )
        assertEquals(
            "Morning Mix",
            AlarmSound.playlistValue("<ul><li>Coffee</li><li>Playlist: Morning Mix</li></ul>"),
        )
    }

    @Test
    fun formattingTagsAndNbspAreRemoved() {
        assertEquals(
            "Morning Mix",
            AlarmSound.playlistValue("<b>Playlist:</b>&nbsp;<i>Morning</i>&nbsp;Mix&nbsp;"),
        )
        assertEquals(
            "Morning Mix",
            AlarmSound.playlistValue("<html-blob><span>Playlist: Morning Mix</span></html-blob>"),
        )
    }

    @Test
    fun entitiesAreDecoded() {
        assertEquals("Rock & Roll", AlarmSound.playlistValue("Playlist: Rock &amp; Roll"))
        assertEquals("Rock'n'Roll", AlarmSound.playlistValue("Playlist: Rock&#39;n&#x27;Roll"))
        assertEquals("<3 & more", AlarmSound.playlistValue("Playlist: &lt;3 &amp; more"))
        // Decoded once only: "&amp;lt;" is the text "&lt;".
        assertEquals("a &lt; b", AlarmSound.playlistValue("Playlist: a &amp;lt; b"))
        assertEquals("&unknown; stays", AlarmSound.playlistValue("Playlist: &unknown; stays"))
    }

    @Test
    fun plainTextThatIsNotHtmlIsLeftAlone() {
        assertEquals("Rock <3 & Roll", AlarmSound.playlistValue("Playlist: Rock <3 & Roll"))
    }

    @Test
    fun autoLinkedUrlBecomesTheUrl() {
        val url = "https://music.youtube.com/playlist?list=$pl"
        assertEquals(url, AlarmSound.playlistValue("Playlist: <a href=\"$url\">$url</a>"))
    }

    @Test
    fun youTubeLinkTargetWinsOverItsText() {
        val url = "https://music.youtube.com/playlist?list=$pl"
        assertEquals(
            url,
            AlarmSound.playlistValue("Playlist: <a href=\"$url\" target=\"_blank\">Morning</a>"),
        )
    }

    @Test
    fun otherLinksKeepTheirText() {
        assertEquals(
            "Morning",
            AlarmSound.playlistValue("Playlist: <a href=\"https://example.com/x\">Morning</a>"),
        )
    }

    @Test
    fun ampersandInLinkIsDecoded() {
        val value = AlarmSound.playlistValue(
            "Playlist: https://www.youtube.com/watch?v=dQw4w9WgXcQ&amp;list=$pl"
        )
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=$pl", value)
        assertEquals(PlaylistRef.Id(pl), AlarmSound.parse(value))
    }

    // ---- Classifying the value -------------------------------------------------------------

    @Test
    fun youTubeMusicLinkBecomesItsListId() {
        assertEquals(
            PlaylistRef.Id(pl),
            AlarmSound.parse("https://music.youtube.com/playlist?list=$pl"),
        )
        assertEquals(
            PlaylistRef.Id(pl),
            AlarmSound.parse("https://music.youtube.com/playlist?list=$pl&si=AbCdEf123"),
        )
    }

    @Test
    fun youTubeLinksBecomeTheirListId() {
        assertEquals(
            PlaylistRef.Id(pl),
            AlarmSound.parse("https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=$pl&index=3"),
        )
        assertEquals(PlaylistRef.Id(pl), AlarmSound.parse("https://m.youtube.com/playlist?list=$pl"))
        assertEquals(PlaylistRef.Id(pl), AlarmSound.parse("https://youtube.com/playlist?list=$pl"))
        assertEquals(PlaylistRef.Id(pl), AlarmSound.parse("https://youtu.be/dQw4w9WgXcQ?list=$pl"))
        assertEquals(PlaylistRef.Id(album), AlarmSound.parse("music.youtube.com/playlist?list=$album"))
        assertEquals(PlaylistRef.Id(pl), AlarmSound.parse("HTTPS://MUSIC.YOUTUBE.COM/playlist?list=$pl"))
    }

    @Test
    fun linkFollowedByANoteStillCounts() {
        assertEquals(
            PlaylistRef.Id(pl),
            AlarmSound.parse("https://music.youtube.com/playlist?list=$pl (wake-up songs)"),
        )
    }

    @Test
    fun browseLinkBecomesItsPlaylistId() {
        assertEquals(PlaylistRef.Id(pl), AlarmSound.parse("https://music.youtube.com/browse/VL$pl"))
    }

    @Test
    fun linksWithoutAPlaylistOrFromOtherSitesAreNames() {
        val video = "https://music.youtube.com/watch?v=dQw4w9WgXcQ"
        assertEquals(PlaylistRef.Name(video), AlarmSound.parse(video))
        val other = "https://example.com/playlist?list=$pl"
        assertEquals(PlaylistRef.Name(other), AlarmSound.parse(other))
    }

    @Test
    fun bareIdsAreUsedAsIs() {
        assertEquals(PlaylistRef.Id(pl), AlarmSound.parse(pl))
        assertEquals(PlaylistRef.Id("PL55713C70BA91BD6E"), AlarmSound.parse("PL55713C70BA91BD6E"))
        assertEquals(PlaylistRef.Id(album), AlarmSound.parse(album))
        assertEquals(PlaylistRef.Id(curated), AlarmSound.parse(curated))
        assertEquals(PlaylistRef.Id("LM"), AlarmSound.parse("LM"))
    }

    @Test
    fun leadingVlIsStripped() {
        assertEquals(PlaylistRef.Id(pl), AlarmSound.parse("VL$pl"))
        assertEquals(PlaylistRef.Id("LM"), AlarmSound.parse("VLLM"))
        assertEquals(PlaylistRef.Id(album), AlarmSound.parse("VL$album"))
    }

    @Test
    fun anythingElseIsAName() {
        assertEquals(PlaylistRef.Name("Morning Mix"), AlarmSound.parse("Morning Mix"))
        assertEquals(PlaylistRef.Name("Chill"), AlarmSound.parse("  Chill  "))
        // Words that only start like an ID.
        assertEquals(PlaylistRef.Name("PLAYLIST"), AlarmSound.parse("PLAYLIST"))
        assertEquals(PlaylistRef.Name("Plans"), AlarmSound.parse("Plans"))
        assertEquals(PlaylistRef.Name("lm"), AlarmSound.parse("lm"))
        assertEquals(PlaylistRef.Name("VL"), AlarmSound.parse("VL"))
        // An ID with a space in it is not an ID.
        assertEquals(PlaylistRef.Name("$pl x"), AlarmSound.parse("$pl x"))
    }

    @Test
    fun blankValueIsNothing() {
        assertNull(AlarmSound.parse(null))
        assertNull(AlarmSound.parse(""))
        assertNull(AlarmSound.parse("   "))
    }

    // ---- A pasted link ("Use a link…" in the picker) ---------------------------------------

    @Test
    fun pastedPlaylistLinksGiveTheirId() {
        assertEquals(pl, AlarmSound.playlistIdFromLink("https://www.youtube.com/playlist?list=$pl"))
        assertEquals(
            pl,
            AlarmSound.playlistIdFromLink("https://youtube.com/playlist?list=$pl&si=Ab12Cd34Ef"),
        )
        assertEquals(pl, AlarmSound.playlistIdFromLink("https://music.youtube.com/playlist?list=$pl"))
        assertEquals(
            pl,
            AlarmSound.playlistIdFromLink(
                "https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=$pl&index=4"
            ),
        )
        assertEquals(pl, AlarmSound.playlistIdFromLink("https://youtu.be/dQw4w9WgXcQ?list=$pl"))
        assertEquals(pl, AlarmSound.playlistIdFromLink("https://m.youtube.com/playlist?list=$pl"))
        assertEquals(pl, AlarmSound.playlistIdFromLink("youtube.com/playlist?list=$pl"))
        assertEquals(pl, AlarmSound.playlistIdFromLink("https://music.youtube.com/browse/VL$pl"))
    }

    @Test
    fun pastedBareIdsAreAcceptedWithoutVl() {
        assertEquals(pl, AlarmSound.playlistIdFromLink("  $pl \n"))
        assertEquals(pl, AlarmSound.playlistIdFromLink("VL$pl"))
        assertEquals("LM", AlarmSound.playlistIdFromLink("LM"))
        assertEquals(album, AlarmSound.playlistIdFromLink(album))
        assertEquals(curated, AlarmSound.playlistIdFromLink(curated))
    }

    @Test
    fun linkInsideSharedTextIsFound() {
        assertEquals(
            pl,
            AlarmSound.playlistIdFromLink(
                "Wake-up songs (https://music.youtube.com/playlist?list=$pl)"
            ),
        )
        assertEquals(
            pl,
            AlarmSound.playlistIdFromLink("Listen: \"https://youtube.com/playlist?list=$pl&si=x\"."),
        )
        assertEquals(
            pl,
            AlarmSound.playlistIdFromLink(
                "https://youtu.be/dQw4w9WgXcQ\nhttps://youtube.com/playlist?list=$pl"
            ),
        )
    }

    @Test
    fun pastedTextWithoutAPlaylistIsRejected() {
        assertNull(AlarmSound.playlistIdFromLink(null))
        assertNull(AlarmSound.playlistIdFromLink(""))
        assertNull(AlarmSound.playlistIdFromLink("   "))
        assertNull(AlarmSound.playlistIdFromLink("Morning Mix"))
        assertNull(AlarmSound.playlistIdFromLink("PLAYLIST"))
        assertNull(AlarmSound.playlistIdFromLink("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertNull(AlarmSound.playlistIdFromLink("https://youtu.be/dQw4w9WgXcQ"))
        assertNull(AlarmSound.playlistIdFromLink("https://www.youtube.com/@SomeChannel"))
        assertNull(AlarmSound.playlistIdFromLink("https://example.com/playlist?list=$pl"))
        assertNull(AlarmSound.playlistIdFromLink("https://music.youtube.com/playlist?list="))
    }

    // ---- Event playlist, else default playlist, else alarm tone ----------------------------

    @Test
    fun eventPlaylistComesFirstWithTheDefaultAsFallback() {
        assertEquals(
            SoundTarget.Playlist(PlaylistRef.Name("Chill"), fallbackId = "PLdefault"),
            AlarmSound.target("Chill", "PLdefault"),
        )
        assertEquals(
            SoundTarget.Playlist(PlaylistRef.Id(pl), fallbackId = null),
            AlarmSound.target(pl, null),
        )
    }

    @Test
    fun withoutAnEventPlaylistTheDefaultPlays() {
        assertEquals(SoundTarget.Playlist(PlaylistRef.Id("PLdefault")), AlarmSound.target(null, "PLdefault"))
        assertEquals(SoundTarget.Playlist(PlaylistRef.Id("PLdefault")), AlarmSound.target("  ", "PLdefault"))
    }

    @Test
    fun withNeitherTheAlarmToneRings() {
        assertEquals(SoundTarget.AlarmTone, AlarmSound.target(null, null))
        assertEquals(SoundTarget.AlarmTone, AlarmSound.target("", " "))
    }

    // ---- Looking a name up in the library --------------------------------------------------

    private val library = listOf(
        LibraryPlaylist("LM", "Liked music"),
        LibraryPlaylist("PLmorning", "Morning  Mix"),
        LibraryPlaylist("PLchill", "Chill"),
        LibraryPlaylist("PLchill2", "chill"),
    )

    @Test
    fun nameMatchesIgnoringCaseAndSpacing() {
        assertEquals(
            "PLmorning",
            AlarmSound.resolve(SoundTarget.Playlist(PlaylistRef.Name("morning mix")), library),
        )
        assertEquals(
            "PLchill",
            AlarmSound.resolve(SoundTarget.Playlist(PlaylistRef.Name("CHILL")), library),
        )
    }

    @Test
    fun unknownNameFallsBackToTheDefault() {
        val target = SoundTarget.Playlist(PlaylistRef.Name("Nope"), fallbackId = "PLdefault")
        assertEquals("PLdefault", AlarmSound.resolve(target, library))
        assertEquals("PLdefault", AlarmSound.resolve(target, emptyList()))
    }

    @Test
    fun unknownNameWithoutADefaultResolvesToNothing() {
        assertNull(AlarmSound.resolve(SoundTarget.Playlist(PlaylistRef.Name("Nope")), library))
    }

    @Test
    fun idNeedsNoLibrary() {
        val target = SoundTarget.Playlist(PlaylistRef.Id(pl), fallbackId = "PLdefault")
        assertEquals(pl, AlarmSound.resolve(target, emptyList()))
    }

    // ---- Safety net: media volume at the alarm volume's level ------------------------------

    @Test
    fun mediaVolumeMatchesTheAlarmVolumesShare() {
        assertEquals(15, AlarmSound.mediaVolumeFor(7, 7, 15))
        assertEquals(11, AlarmSound.mediaVolumeFor(5, 7, 15))
        assertEquals(4, AlarmSound.mediaVolumeFor(1, 7, 25))
        assertEquals(0, AlarmSound.mediaVolumeFor(0, 7, 25))
    }

    @Test
    fun mediaVolumeHandlesOddRanges() {
        assertEquals(25, AlarmSound.mediaVolumeFor(9, 7, 25))
        assertEquals(0, AlarmSound.mediaVolumeFor(-1, 7, 25))
        assertEquals(0, AlarmSound.mediaVolumeFor(3, 0, 25))
        assertEquals(0, AlarmSound.mediaVolumeFor(3, 7, 0))
    }
}
