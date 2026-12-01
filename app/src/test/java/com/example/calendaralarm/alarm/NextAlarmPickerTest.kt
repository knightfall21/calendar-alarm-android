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
        sound: String? = null,
    ) = EventInstance(
        id, now + minutesFromNow * minute, title, allDay, cancelled, declined, sound = sound,
    )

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

    // ---- The saved plan: what the app works from while the calendar cannot be read ----------

    @Test
    fun plannedAlarmsAreInRingOrderWithSameMinuteMerged() {
        val planned = NextAlarmPicker.plannedAlarms(
            listOf(
                event(1, 90),
                event(2, 30, "Wake up"),
                event(3, 30, "Take pills"),
                event(4, 60),
                event(5, -5),
                event(6, 45, allDay = true),
            ),
            now,
        )
        assertEquals(
            listOf(
                PlannedAlarm(now + 30 * minute, "Wake up · Take pills"),
                PlannedAlarm(now + 60 * minute, "Event 4"),
                PlannedAlarm(now + 90 * minute, "Event 1"),
            ),
            planned,
        )
    }

    @Test
    fun plannedAlarmsStopAtTheLimit() {
        val planned = NextAlarmPicker.plannedAlarms(
            listOf(event(1, 30), event(2, 10), event(3, 20)), now, limit = 2
        )
        assertEquals(listOf(now + 10 * minute, now + 20 * minute), planned.map { it.triggerAtMillis })
    }

    @Test
    fun firstPlannedAlarmIsTheNextEventAlarm() {
        val events = listOf(event(1, 90), event(2, 30), event(3, 30, "Other"))
        assertEquals(
            NextAlarmPicker.nextEventAlarm(events, now),
            NextAlarmPicker.plannedAlarms(events, now).first(),
        )
    }

    @Test
    fun noEligibleEvents_emptyPlan() {
        assertEquals(
            emptyList<PlannedAlarm>(),
            NextAlarmPicker.plannedAlarms(listOf(event(1, -10), event(2, 5, allDay = true)), now),
        )
    }

    @Test
    fun nextPlannedSkipsAlarmsWhoseTimeHasPassed() {
        val plan = listOf(
            PlannedAlarm(now - 10 * minute, "Missed while the phone was off"),
            PlannedAlarm(now, "Due exactly now"),
            PlannedAlarm(now + 5 * minute, "Next"),
            PlannedAlarm(now + 50 * minute, "Later"),
        )
        assertEquals(PlannedAlarm(now + 5 * minute, "Next"), NextAlarmPicker.nextPlanned(plan, now))
    }

    @Test
    fun nextPlannedIsNullWhenThePlanIsEmptyOrUsedUp() {
        assertNull(NextAlarmPicker.nextPlanned(emptyList(), now))
        assertNull(NextAlarmPicker.nextPlanned(listOf(PlannedAlarm(now - minute, "Old")), now))
    }

    @Test
    fun savedPlanRingsEachAlarmInTurn() {
        // Two alarms while the phone stays locked after a restart: once the first has rung, the
        // second must be next, without a fresh calendar read.
        val plan = NextAlarmPicker.plannedAlarms(
            listOf(event(1, 10, "Wake up"), event(2, 25, "Church")), now
        )
        assertEquals("Wake up", NextAlarmPicker.nextPlanned(plan, now)?.label)
        assertEquals("Church", NextAlarmPicker.nextPlanned(plan, now + 10 * minute)?.label)
        assertNull(NextAlarmPicker.nextPlanned(plan, now + 25 * minute))
    }

    // ---- Playlists -------------------------------------------------------------------------

    @Test
    fun alarmCarriesItsEventsPlaylist() {
        val planned = NextAlarmPicker.plannedAlarms(
            listOf(event(1, 30, "Wake up", sound = "Morning Mix"), event(2, 60, "Gym")), now
        )
        assertEquals(listOf("Morning Mix", null), planned.map { it.sound })
    }

    @Test
    fun mergedMinutePlaysTheFirstPlaylistNamed() {
        val alarm = NextAlarmPicker.pick(
            listOf(
                event(1, 30, "Wake up"),
                event(2, 30, "Take pills", sound = "Morning Mix"),
                event(3, 30, "Stretch", sound = "Chill"),
                event(4, 31, "Later", sound = "Late"),
            ),
            null,
            now,
        )
        assertEquals(
            PlannedAlarm(now + 30 * minute, "Wake up · Take pills · Stretch", sound = "Morning Mix"),
            alarm,
        )
    }

    @Test
    fun mergedMinuteWithoutPlaylistsHasNoSound() {
        val alarm = NextAlarmPicker.pick(listOf(event(1, 30), event(2, 30)), null, now)
        assertNull(alarm?.sound)
    }

    @Test
    fun snoozeStillWinsOverTheSavedPlanWhenSooner() {
        val plan = listOf(PlannedAlarm(now + 30 * minute, "Church"))
        val snooze = PlannedAlarm(now + 10 * minute, "Wake up", isSnooze = true)
        assertEquals(
            snooze,
            NextAlarmPicker.earliest(NextAlarmPicker.nextPlanned(plan, now), snooze, now),
        )
    }
}
