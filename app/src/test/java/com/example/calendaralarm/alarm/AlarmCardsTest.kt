package com.example.calendaralarm.alarm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.DayOfWeek.FRIDAY
import java.time.DayOfWeek.MONDAY
import java.time.DayOfWeek.THURSDAY
import java.time.DayOfWeek.TUESDAY
import java.time.DayOfWeek.WEDNESDAY
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

class AlarmCardsTest {

    private val zone = ZoneId.of("America/New_York")

    /** Sunday 2026-11-15, 12:00 local. */
    private val now = millis(2026, 11, 15, 12, 0)

    private fun millis(y: Int, mo: Int, d: Int, h: Int, mi: Int): Long =
        LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toInstant().toEpochMilli()

    private fun event(
        id: Long,
        day: Int,
        hour: Int,
        minute: Int = 0,
        title: String = "Event $id",
        rrule: String? = null,
        allDay: Boolean = false,
        sound: String? = null,
    ) = EventInstance(
        id, millis(2026, 11, day, hour, minute), title, allDay = allDay, rrule = rrule, sound = sound,
    )

    private val weekly = "FREQ=WEEKLY;BYDAY=MO"

    @Test
    fun weeklyEventIsOneCardNotOnePerWeek() {
        // Mondays 16 and 23 Nov at 8:00.
        val cards = AlarmCards.build(
            listOf(event(1, 16, 8, rrule = weekly), event(1, 23, 8, rrule = weekly)), now, zone
        )
        assertEquals(1, cards.size)
        assertEquals(setOf(MONDAY), cards[0].repeatDays)
        assertEquals(LocalTime.of(8, 0), cards[0].time)
        assertEquals(millis(2026, 11, 16, 8, 0), cards[0].nextMillis)
    }

    @Test
    fun weeklyOnSeveralDaysCollectsAllRepeatDays() {
        val rrule = "FREQ=WEEKLY;BYDAY=MO,WE,FR"
        val cards = AlarmCards.build(
            listOf(16, 18, 20, 23, 25, 27).map { event(1, it, 7, rrule = rrule) }, now, zone
        )
        assertEquals(1, cards.size)
        assertEquals(setOf(MONDAY, WEDNESDAY, FRIDAY), cards[0].repeatDays)
    }

    @Test
    fun dailyEventRepeatsEveryDay() {
        val cards = AlarmCards.build(
            (16..29).map { event(1, it, 6, rrule = "FREQ=DAILY") }, now, zone
        )
        assertEquals(1, cards.size)
        assertEquals(DayOfWeek.values().toSet(), cards[0].repeatDays)
    }

    @Test
    fun weekdayRuleRepeatsMondayToFriday() {
        val rrule = "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR"
        val cards = AlarmCards.build(
            listOf(16, 17, 18, 19, 20).map { event(1, it, 6, rrule = rrule) }, now, zone
        )
        assertEquals(setOf(MONDAY, TUESDAY, WEDNESDAY, THURSDAY, FRIDAY), cards[0].repeatDays)
    }

    @Test
    fun oneTimeEventsAreSeparateCardsWithNoRepeatDays() {
        val cards = AlarmCards.build(listOf(event(1, 16, 8), event(2, 17, 9)), now, zone)
        assertEquals(2, cards.size)
        assertTrue(cards.all { it.repeatDays.isEmpty() })
    }

    @Test
    fun monthlyEventIsTreatedAsOneTimeCards() {
        val cards = AlarmCards.build(
            listOf(event(1, 20, 8, rrule = "FREQ=MONTHLY;BYMONTHDAY=20")), now, zone
        )
        assertEquals(1, cards.size)
        assertTrue(cards[0].repeatDays.isEmpty())
    }

    @Test
    fun sameWeeklyEventAtDifferentTimesIsSplit() {
        // A recurring event whose times differ (e.g. edited for one week) shows each time separately.
        val cards = AlarmCards.build(
            listOf(event(1, 16, 8, rrule = weekly), event(1, 23, 9, rrule = weekly)), now, zone
        )
        assertEquals(2, cards.size)
        assertEquals(listOf(LocalTime.of(8, 0), LocalTime.of(9, 0)), cards.map { it.time })
    }

    @Test
    fun cardsAreSortedByNextRing() {
        val cards = AlarmCards.build(
            listOf(
                event(1, 20, 8, title = "Late"),
                event(2, 16, 9, rrule = weekly, title = "Weekly"),
                event(3, 15, 18, title = "Tonight"),
            ),
            now,
            zone,
        )
        assertEquals(listOf("Tonight", "Weekly", "Late"), cards.map { it.label })
    }

    @Test
    fun pastAndAllDayEventsAreLeftOut() {
        val cards = AlarmCards.build(
            listOf(event(1, 15, 8), event(2, 16, 0, allDay = true), event(3, 16, 8)), now, zone
        )
        assertEquals(listOf("Event 3"), cards.map { it.label })
    }

    @Test
    fun blankTitleUsesUntitledText() {
        val cards = AlarmCards.build(listOf(event(1, 16, 8, title = " ")), now, zone, "(none)")
        assertEquals("(none)", cards[0].label)
    }

    @Test
    fun cardsShowTheirEventsPlaylist() {
        val cards = AlarmCards.build(
            listOf(
                event(1, 16, 7, title = "Gym", sound = "Workout"),
                event(2, 16, 8, title = "Plain"),
                // Mondays 16 and 23 Nov at 6:00: one card.
                event(3, 16, 6, rrule = weekly, title = "Weekly", sound = "Morning Mix"),
                event(3, 23, 6, rrule = weekly, title = "Weekly", sound = "Morning Mix"),
            ),
            now,
            zone,
        )
        assertEquals(
            listOf("Weekly" to "Morning Mix", "Gym" to "Workout", "Plain" to null),
            cards.map { it.label to it.sound },
        )
    }

    @Test
    fun recurrenceRuleDetection() {
        assertTrue(AlarmCards.repeatsWeekly("FREQ=WEEKLY;BYDAY=MO"))
        assertTrue(AlarmCards.repeatsWeekly("BYDAY=MO;FREQ=WEEKLY"))
        assertTrue(AlarmCards.repeatsWeekly("freq=daily;count=10"))
        assertFalse(AlarmCards.repeatsWeekly("FREQ=MONTHLY;BYMONTHDAY=1"))
        assertFalse(AlarmCards.repeatsWeekly("FREQ=YEARLY"))
        assertFalse(AlarmCards.repeatsWeekly(null))
    }
}
