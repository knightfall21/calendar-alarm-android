package com.example.calendaralarm.alarm

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/** One entry in the alarm list. A weekly repeating event is a single card, not one per week. */
data class AlarmCard(
    val label: String,
    /** When this alarm next rings. */
    val nextMillis: Long,
    /** Local time of day the alarm rings, to the minute. */
    val time: LocalTime,
    /** Days of the week the alarm repeats on; empty for a one-time alarm. */
    val repeatDays: Set<DayOfWeek>,
    /** The playlist the event names (its `Playlist:` value), or null. */
    val sound: String? = null,
)

/**
 * Turns event occurrences into alarm-list cards. Pure Kotlin (java.time only), so it is covered
 * by plain JUnit tests.
 */
object AlarmCards {

    private val WEEKLY_OR_DAILY =
        Regex("""(^|;)\s*FREQ\s*=\s*(WEEKLY|DAILY)\s*(;|$)""", RegexOption.IGNORE_CASE)

    /** True for events whose recurrence rule repeats on days of the week (weekly or daily). */
    fun repeatsWeekly(rrule: String?): Boolean =
        rrule != null && WEEKLY_OR_DAILY.containsMatchIn(rrule)

    /**
     * Occurrences of the same weekly or daily event at the same time of day become one card,
     * whose repeat days are the weekdays those occurrences fall on. Pass at least 7 days of
     * occurrences so every repeat day is seen. Everything else (one-time events, monthly or
     * yearly events, single moved occurrences) is one card per occurrence. Sorted by next ring.
     */
    fun build(
        instances: List<EventInstance>,
        nowMillis: Long,
        zone: ZoneId,
        untitled: String = NextAlarmPicker.DEFAULT_UNTITLED,
    ): List<AlarmCard> {
        val cards = mutableListOf<AlarmCard>()
        val repeating = LinkedHashMap<Pair<Long, LocalTime>, MutableList<EventInstance>>()

        for (event in NextAlarmPicker.eligible(instances, nowMillis)) {
            val time = localTime(event.beginMillis, zone)
            if (repeatsWeekly(event.rrule)) {
                repeating.getOrPut(event.eventId to time) { mutableListOf() } += event
            } else {
                cards += AlarmCard(
                    title(event, untitled), event.beginMillis, time, emptySet(), event.sound,
                )
            }
        }

        for ((key, occurrences) in repeating) {
            val next = occurrences.first() // eligible() is sorted by start time
            cards += AlarmCard(
                label = title(next, untitled),
                nextMillis = next.beginMillis,
                time = key.second,
                repeatDays = occurrences
                    .map { Instant.ofEpochMilli(it.beginMillis).atZone(zone).dayOfWeek }
                    .toSet(),
                sound = next.sound,
            )
        }

        return cards.sortedBy { it.nextMillis }
    }

    private fun localTime(millis: Long, zone: ZoneId): LocalTime =
        Instant.ofEpochMilli(millis).atZone(zone).toLocalTime().withSecond(0).withNano(0)

    private fun title(event: EventInstance, untitled: String): String =
        event.title.trim().ifEmpty { untitled }
}
