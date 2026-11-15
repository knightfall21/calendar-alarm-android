package com.example.calendaralarm.alarm

import org.junit.Assert.assertEquals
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
}
