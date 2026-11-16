package com.example.calendaralarm.alarm

/** One occurrence of a calendar event. A recurring event yields one of these per occurrence. */
data class EventInstance(
    val eventId: Long,
    val beginMillis: Long,
    val title: String,
    val allDay: Boolean = false,
    val cancelled: Boolean = false,
    val declined: Boolean = false,
    /** The event's recurrence rule (RFC 5545 RRULE), or null for a one-time event. */
    val rrule: String? = null,
)

/** The single alarm the app wants armed with the system. */
data class PlannedAlarm(
    val triggerAtMillis: Long,
    val label: String,
    val isSnooze: Boolean = false,
)

/**
 * The rules for turning calendar events into the next alarm. Pure Kotlin with no Android
 * dependencies, so it is covered by plain JUnit tests.
 */
object NextAlarmPicker {

    private const val MINUTE_MS = 60_000L
    const val LABEL_SEPARATOR = " · "
    const val DEFAULT_UNTITLED = "(untitled)"

    /** Events that count as alarms: timed, still in the future, not cancelled, not declined. */
    fun eligible(instances: List<EventInstance>, nowMillis: Long): List<EventInstance> =
        instances
            .filter { !it.allDay && !it.cancelled && !it.declined && it.beginMillis > nowMillis }
            .sortedBy { it.beginMillis }

    /**
     * Every upcoming alarm in the order it will ring, at most [limit] of them. Events starting
     * in the same minute are merged into one alarm that lists each title once.
     */
    fun plannedAlarms(
        instances: List<EventInstance>,
        nowMillis: Long,
        untitled: String = DEFAULT_UNTITLED,
        limit: Int = Int.MAX_VALUE,
    ): List<PlannedAlarm> =
        eligible(instances, nowMillis)
            .groupBy { it.beginMillis / MINUTE_MS } // keeps ring order: the input is sorted
            .values
            .take(limit)
            .map { sameMinute ->
                val titles = sameMinute.map { it.title.trim().ifEmpty { untitled } }.distinct()
                PlannedAlarm(sameMinute.first().beginMillis, titles.joinToString(LABEL_SEPARATOR))
            }

    /** The earliest eligible event; events starting in the same minute are merged into one alarm. */
    fun nextEventAlarm(
        instances: List<EventInstance>,
        nowMillis: Long,
        untitled: String = DEFAULT_UNTITLED,
    ): PlannedAlarm? = plannedAlarms(instances, nowMillis, untitled, limit = 1).firstOrNull()

    /**
     * The next alarm of a plan saved earlier, skipping any whose time has passed. Used while the
     * calendar itself cannot be read.
     */
    fun nextPlanned(planned: List<PlannedAlarm>, nowMillis: Long): PlannedAlarm? =
        planned
            .filter { it.triggerAtMillis > nowMillis }
            .minByOrNull { it.triggerAtMillis }

    /** Whichever of the event alarm and the pending snooze comes first; past ones are ignored. */
    fun earliest(eventAlarm: PlannedAlarm?, snooze: PlannedAlarm?, nowMillis: Long): PlannedAlarm? =
        listOfNotNull(eventAlarm, snooze)
            .filter { it.triggerAtMillis > nowMillis }
            .minByOrNull { it.triggerAtMillis }

    fun pick(
        instances: List<EventInstance>,
        snooze: PlannedAlarm?,
        nowMillis: Long,
        untitled: String = DEFAULT_UNTITLED,
    ): PlannedAlarm? = earliest(nextEventAlarm(instances, nowMillis, untitled), snooze, nowMillis)
}
