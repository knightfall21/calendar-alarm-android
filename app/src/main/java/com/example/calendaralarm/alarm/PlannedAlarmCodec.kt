package com.example.calendaralarm.alarm

/**
 * Text form of a list of planned alarms, so the plan can be kept in SharedPreferences.
 *
 * One alarm per line: the trigger time in milliseconds, a space, then the label with backslashes
 * and line breaks escaped. Pure Kotlin with no Android dependencies, covered by JUnit tests.
 */
object PlannedAlarmCodec {

    fun encode(alarms: List<PlannedAlarm>): String =
        alarms.joinToString("\n") { "${it.triggerAtMillis} ${escape(it.label)}" }

    /** Lines that cannot be read are skipped, so one damaged entry never costs the whole plan. */
    fun decode(text: String?): List<PlannedAlarm> {
        if (text.isNullOrEmpty()) return emptyList()
        return text.split('\n').mapNotNull { line ->
            val space = line.indexOf(' ')
            val at = (if (space < 0) line else line.substring(0, space)).toLongOrNull()
            if (at == null || at <= 0L) {
                null
            } else {
                PlannedAlarm(at, if (space < 0) "" else unescape(line.substring(space + 1)))
            }
        }
    }

    private fun escape(label: String): String = buildString(label.length) {
        for (c in label) {
            when (c) {
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                else -> append(c)
            }
        }
    }

    private fun unescape(text: String): String = buildString(text.length) {
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '\\' && i + 1 < text.length) {
                when (val escaped = text[i + 1]) {
                    'n' -> append('\n')
                    'r' -> append('\r')
                    else -> append(escaped)
                }
                i += 2
            } else {
                append(c)
                i++
            }
        }
    }
}
