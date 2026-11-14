package com.example.calendaralarm.alarm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NextAlarmPickerTest {

    private val minute = 60_000L
    private val now = 28_000_000L * minute

    private fun event(
        id: Long,
        minutesFromNow: Long,
        title: String = "Event $id",
        allDay: Boolean = false,
        cancelled: Boolean = false,
        declined: Boolean = false,
    ) = EventInstance(id, now + minutesFromNow * minute, title, allDay, cancelled, declined)

    @Test
    fun noEvents_noAlarm() {
        assertNull(NextAlarmPicker.pick(emptyList(), null, now))
    }

    @Test
    fun earliestFutureEventWins() {
        val alarm = NextAlarmPicker.pick(listOf(event(1, 90), event(2, 30), event(3, 60)), null, now)
        assertEquals(PlannedAlarm(now + 30 * minute, "Event 2"), alarm)
    }

    @Test
    fun pastAndCurrentEventsAreIgnored() {
        val alarm = NextAlarmPicker.pick(listOf(event(1, -10), event(2, 0), event(3, 5)), null, now)
        assertEquals(now + 5 * minute, alarm?.triggerAtMillis)
    }

    @Test
    fun onlyPastEvents_noAlarm() {
        assertNull(NextAlarmPicker.pick(listOf(event(1, -10), event(2, 0)), null, now))
    }

    @Test
    fun allDayEventsAreSkipped() {
        val alarm = NextAlarmPicker.pick(
            listOf(event(1, 10, allDay = true), event(2, 20)), null, now
        )
        assertEquals("Event 2", alarm?.label)
    }

    @Test
    fun cancelledAndDeclinedEventsAreSkipped() {
        val alarm = NextAlarmPicker.pick(
            listOf(event(1, 10, cancelled = true), event(2, 15, declined = true), event(3, 20)),
            null,
            now,
        )
        assertEquals("Event 3", alarm?.label)
    }

    @Test
    fun eventsInTheSameMinuteRingOnceWithBothTitles() {
        val alarm = NextAlarmPicker.pick(
            listOf(event(1, 30, "Wake up"), event(2, 30, "Take pills"), event(3, 31, "Later")),
            null,
            now,
        )
        assertEquals(PlannedAlarm(now + 30 * minute, "Wake up · Take pills"), alarm)
    }

    @Test
    fun duplicateTitlesInTheSameMinuteAreShownOnce() {
        val alarm = NextAlarmPicker.pick(
            listOf(event(1, 30, "Wake up"), event(2, 30, "Wake up")), null, now
        )
        assertEquals("Wake up", alarm?.label)
    }

    @Test
    fun blankTitleUsesUntitledText() {
        val alarm = NextAlarmPicker.pick(listOf(event(1, 30, "  ")), null, now, untitled = "(none)")
        assertEquals("(none)", alarm?.label)
    }

    @Test
    fun snoozeBeforeNextEventWins() {
        val snooze = PlannedAlarm(now + 10 * minute, "Wake up", isSnooze = true)
        assertEquals(snooze, NextAlarmPicker.pick(listOf(event(1, 30)), snooze, now))
    }

    @Test
    fun eventBeforeSnoozeWins() {
        val snooze = PlannedAlarm(now + 10 * minute, "Wake up", isSnooze = true)
        val alarm = NextAlarmPicker.pick(listOf(event(1, 5)), snooze, now)
        assertEquals(PlannedAlarm(now + 5 * minute, "Event 1"), alarm)
    }

    @Test
    fun expiredSnoozeIsIgnored() {
        val snooze = PlannedAlarm(now - minute, "Wake up", isSnooze = true)
        assertNull(NextAlarmPicker.pick(emptyList(), snooze, now))
        assertEquals("Event 1", NextAlarmPicker.pick(listOf(event(1, 5)), snooze, now)?.label)
    }

    @Test
    fun snoozeAloneRings() {
        val snooze = PlannedAlarm(now + 10 * minute, "Wake up", isSnooze = true)
        assertEquals(snooze, NextAlarmPicker.pick(emptyList(), snooze, now))
    }

    @Test
    fun eligibleIsSortedAndFiltered() {
        val eligible = NextAlarmPicker.eligible(
            listOf(event(1, 90), event(2, -5), event(3, 30, allDay = true), event(4, 10)), now
        )
        assertEquals(listOf(4L, 1L), eligible.map { it.eventId })
    }
}
