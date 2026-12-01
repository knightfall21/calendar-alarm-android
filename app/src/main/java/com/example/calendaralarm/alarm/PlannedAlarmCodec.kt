package com.example.calendaralarm.alarm

/**
 * Text form of a list of planned alarms, so the plan can be kept in SharedPreferences.
 *
 * One alarm per line: the trigger time in milliseconds, a space, then the label; if the alarm
 * names a playlist, a tab and its `Playlist:` value follow. Backslashes, line breaks and tabs in
 * the label and the value are escaped, so the only tab on a line is the separator. Lines written
 * before playlists existed have no tab and still decode. Pure Kotlin with no Android
 * dependencies, covered by JUnit tests.
 */
object PlannedAlarmCodec {

    fun encode(alarms: List<PlannedAlarm>): String =
        alarms.joinToString("\n") { alarm ->
            buildString {
                append(alarm.triggerAtMillis).append(' ').append(escape(alarm.label))
                alarm.sound?.let { append('\t').append(escape(it)) }
            }
        }

    /** Lines that cannot be read are skipped, so one damaged entry never costs the whole plan. */
    fun decode(text: String?): List<PlannedAlarm> {
        if (text.isNullOrEmpty()) return emptyList()
        return text.split('\n').mapNotNull { line ->
            val space = line.indexOf(' ')
            val at = (if (space < 0) line else line.substring(0, space)).toLongOrNull()
            if (at == null || at <= 0L) {
                null
            } else {
                val rest = if (space < 0) "" else line.substring(space + 1)
                val tab = rest.indexOf('\t')
                PlannedAlarm(
                    triggerAtMillis = at,
                    label = unescape(if (tab < 0) rest else rest.substring(0, tab)),
                    sound = if (tab < 0) null else unescape(rest.substring(tab + 1)),
                )
            }
        }
    }

    private fun escape(text: String): String = buildString(text.length) {
        for (c in text) {
            when (c) {
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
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
                    't' -> append('\t')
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
