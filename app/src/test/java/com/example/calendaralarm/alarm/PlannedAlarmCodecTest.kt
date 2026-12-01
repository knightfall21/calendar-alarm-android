package com.example.calendaralarm.alarm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlannedAlarmCodecTest {

    private fun roundTrip(alarms: List<PlannedAlarm>): List<PlannedAlarm> =
        PlannedAlarmCodec.decode(PlannedAlarmCodec.encode(alarms))

    @Test
    fun emptyPlanRoundTrips() {
        assertEquals("", PlannedAlarmCodec.encode(emptyList()))
        assertEquals(emptyList<PlannedAlarm>(), PlannedAlarmCodec.decode(""))
        assertEquals(emptyList<PlannedAlarm>(), PlannedAlarmCodec.decode(null))
    }

    @Test
    fun planRoundTripsInOrder() {
        val plan = listOf(
            PlannedAlarm(1_794_711_600_000, "shutdown devices"),
            PlannedAlarm(1_794_748_500_000, "Wake up · Take pills"),
            PlannedAlarm(1_794_749_400_000, ""),
            PlannedAlarm(1_794_800_000_000, "Café ☕ 9am"),
        )
        assertEquals(plan, roundTrip(plan))
    }

    @Test
    fun lineBreaksAndBackslashesInLabelsSurvive() {
        val plan = listOf(
            PlannedAlarm(1000, "Line one\nline two"),
            PlannedAlarm(2000, "C:\\path\\name"),
            PlannedAlarm(3000, "backslash then n: \\n is not a line break"),
            PlannedAlarm(4000, "ends with a backslash \\"),
            PlannedAlarm(5000, "Windows\r\nline break"),
        )
        assertEquals(plan, roundTrip(plan))
    }

    @Test
    fun oneAlarmPerLine() {
        val text = PlannedAlarmCodec.encode(
            listOf(PlannedAlarm(1000, "Two\nlines"), PlannedAlarm(2000, "Second"))
        )
        assertEquals(2, text.split('\n').size)
    }

    @Test
    fun unreadableLinesAreSkipped() {
        val decoded = PlannedAlarmCodec.decode("abc def\n1000 Good\n\n-5 Negative time\n2000")
        assertEquals(listOf(PlannedAlarm(1000, "Good"), PlannedAlarm(2000, "")), decoded)
    }

    // ---- Playlists -------------------------------------------------------------------------

    @Test
    fun soundsRoundTrip() {
        val plan = listOf(
            PlannedAlarm(1000, "Wake up", sound = "Morning Mix"),
            PlannedAlarm(2000, "Gym", sound = "https://music.youtube.com/playlist?list=PLabc&si=x"),
            PlannedAlarm(3000, "No playlist"),
            PlannedAlarm(4000, "", sound = "LM"),
            PlannedAlarm(5000, "Empty value", sound = ""),
        )
        assertEquals(plan, roundTrip(plan))
    }

    @Test
    fun soundFollowsTheLabelAfterATab() {
        assertEquals(
            "1000 Wake up\tMorning Mix\n2000 No playlist",
            PlannedAlarmCodec.encode(
                listOf(
                    PlannedAlarm(1000, "Wake up", sound = "Morning Mix"),
                    PlannedAlarm(2000, "No playlist"),
                )
            ),
        )
    }

    @Test
    fun tabsAndEscapesInLabelAndSoundSurvive() {
        val plan = listOf(
            PlannedAlarm(1000, "Tab\tin the label", sound = "Tab\tin the sound"),
            PlannedAlarm(2000, "Ends with a backslash \\", sound = "C:\\music\\"),
            PlannedAlarm(3000, "Two\nlines", sound = "Also\r\ntwo"),
            PlannedAlarm(4000, "backslash then t: \\t", sound = "\\t\t\\"),
        )
        assertEquals(plan, roundTrip(plan))
        val text = PlannedAlarmCodec.encode(plan)
        assertEquals(4, text.split('\n').size)
        assertTrue(text.split('\n').all { line -> line.count { it == '\t' } == 1 })
    }

    @Test
    fun linesSavedBeforePlaylistsStillDecode() {
        // The format written by earlier versions: no tab, no sound.
        val decoded = PlannedAlarmCodec.decode(
            "1794748500000 Wake up · Take pills\n1794749400000 \n1794800000000 C:\\\\path"
        )
        assertEquals(
            listOf(
                PlannedAlarm(1_794_748_500_000, "Wake up · Take pills"),
                PlannedAlarm(1_794_749_400_000, ""),
                PlannedAlarm(1_794_800_000_000, "C:\\path"),
            ),
            decoded,
        )
        assertTrue(decoded.all { it.sound == null })
    }
}
