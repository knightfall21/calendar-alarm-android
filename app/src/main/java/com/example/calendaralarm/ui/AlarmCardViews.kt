package com.example.calendaralarm.ui

import android.content.Context
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.example.calendaralarm.R
import com.example.calendaralarm.alarm.AlarmCard
import com.example.calendaralarm.databinding.ItemAlarmBinding
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.EnumSet
import java.util.Locale

/**
 * Builds the alarm-list card: label, large time, a days line, the playlist the event names (if
 * any), and seven day circles. Display only: alarms are changed by editing the calendar, so
 * nothing on the card can be tapped.
 */
object AlarmCardViews {

    private val WEEKDAYS: Set<DayOfWeek> = EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.FRIDAY)
    private val WEEKENDS: Set<DayOfWeek> = EnumSet.of(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)

    fun create(inflater: LayoutInflater, parent: ViewGroup, card: AlarmCard): View {
        val binding = ItemAlarmBinding.inflate(inflater, parent, false)
        val context = parent.context
        val locale = Locale.getDefault()

        binding.alarmCardLabel.text = card.label

        if (DateFormat.is24HourFormat(context)) {
            binding.alarmCardTime.text = card.time.format(DateTimeFormatter.ofPattern("H:mm", locale))
            binding.alarmCardAmPm.visibility = View.GONE
        } else {
            binding.alarmCardTime.text = card.time.format(DateTimeFormatter.ofPattern("h:mm", locale))
            binding.alarmCardAmPm.text = card.time.format(DateTimeFormatter.ofPattern("a", locale))
            binding.alarmCardAmPm.visibility = View.VISIBLE
        }

        val week = weekOrder(locale)
        binding.alarmCardDays.text = if (card.repeatDays.isEmpty()) {
            oneTimeText(context, card.nextMillis)
        } else {
            repeatText(context, card.repeatDays, week, locale)
        }

        val sound = card.sound
        if (sound != null) {
            binding.alarmCardSound.text = context.getString(R.string.card_sound, sound)
            binding.alarmCardSound.contentDescription =
                context.getString(R.string.card_sound_description, sound)
            binding.alarmCardSound.visibility = View.VISIBLE
        }

        val size = context.resources.getDimensionPixelSize(R.dimen.day_circle_size)
        for (day in week) {
            val on = day in card.repeatDays
            val circle = TextView(context).apply {
                text = day.getDisplayName(TextStyle.NARROW, locale)
                contentDescription = day.getDisplayName(TextStyle.FULL, locale)
                gravity = Gravity.CENTER
                textSize = 16f
                setBackgroundResource(if (on) R.drawable.day_circle_on else R.drawable.day_circle_off)
                setTextColor(
                    ContextCompat.getColor(context, if (on) R.color.day_on_text else R.color.day_off_text)
                )
            }
            val cell = FrameLayout(context)
            cell.addView(circle, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
            binding.alarmCardWeek.addView(
                cell,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
        }

        return binding.root
    }

    /** The seven days in the order this locale's calendar shows them (Sunday or Monday first). */
    private fun weekOrder(locale: Locale): List<DayOfWeek> {
        val first = WeekFields.of(locale).firstDayOfWeek
        return (0L until 7L).map { first.plus(it) }
    }

    /** "Every day", "Weekdays", "Weekends", "Monday", or "Mon, Wed, Fri". */
    private fun repeatText(
        context: Context,
        days: Set<DayOfWeek>,
        week: List<DayOfWeek>,
        locale: Locale,
    ): String = when {
        days.size == 7 -> context.getString(R.string.every_day)
        days == WEEKDAYS -> context.getString(R.string.weekdays)
        days == WEEKENDS -> context.getString(R.string.weekends)
        days.size == 1 -> days.first().getDisplayName(TextStyle.FULL, locale)
        else -> week.filter { it in days }.joinToString(", ") {
            it.getDisplayName(TextStyle.SHORT, locale)
        }
    }

    /** "Today", "Tomorrow", or e.g. "Thursday, Nov 20". */
    private fun oneTimeText(context: Context, millis: Long): String {
        val zone = ZoneId.systemDefault()
        val date = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
        val today = LocalDate.now(zone)
        return when (date) {
            today -> context.getString(R.string.today)
            today.plusDays(1) -> context.getString(R.string.tomorrow)
            else -> DateUtils.formatDateTime(
                context,
                millis,
                DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_DATE or
                    DateUtils.FORMAT_ABBREV_MONTH,
            )
        }
    }
}
