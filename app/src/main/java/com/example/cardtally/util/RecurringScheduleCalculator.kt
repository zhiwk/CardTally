package com.example.cardtally.util

import com.example.cardtally.model.RecurringRecord
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/** Pure calendar rules for recurring record due dates. */
object RecurringScheduleCalculator {
    fun dayAfter(date: String): String = format(parse(date).apply { add(Calendar.DAY_OF_YEAR, 1) })

    /** Keep the new rule anchored to its own start, even when its first dates are excluded. */
    fun firstOnOrAfter(recurring: RecurringRecord, lowerBound: String): String {
        val first = initialDueDate(recurring.startDate, recurring)
        if (first >= lowerBound) return first
        val anchor = parse(first)
        if (recurring.frequency == RecurringRecord.INTERVAL) {
            val interval = (recurring.intervalDays ?: 1).coerceAtLeast(1)
            val days = (parse(lowerBound).timeInMillis - anchor.timeInMillis) / 86_400_000L
            val remainder = (days % interval).toInt()
            return format(parse(lowerBound).apply {
                if (remainder != 0) add(Calendar.DAY_OF_YEAR, interval - remainder)
            })
        }
        return normalizeDueDate(lowerBound, recurring.copy(
            weeklyDay = recurring.weeklyDay ?: isoDay(anchor),
            monthlyDay = recurring.monthlyDay ?: anchor.get(Calendar.DAY_OF_MONTH),
            yearlyMonth = recurring.yearlyMonth ?: anchor.get(Calendar.MONTH) + 1,
            yearlyDay = recurring.yearlyDay ?: anchor.get(Calendar.DAY_OF_MONTH)
        ))
    }

    fun initialDueDate(startDate: String, recurring: RecurringRecord): String {
        val calendar = parse(startDate)
        when (recurring.frequency) {
            RecurringRecord.WEEKLY -> {
                val current = isoDay(calendar)
                val target = recurring.weeklyDay ?: current
                calendar.add(Calendar.DAY_OF_YEAR, (target - current + 7) % 7)
            }
            RecurringRecord.MONTHLY -> return normalizeDueDate(
                startDate,
                recurring.copy(monthlyDay = recurring.monthlyDay ?: calendar.get(Calendar.DAY_OF_MONTH))
            )
            RecurringRecord.YEARLY -> return normalizeDueDate(
                startDate,
                recurring.copy(
                    yearlyMonth = recurring.yearlyMonth ?: calendar.get(Calendar.MONTH) + 1,
                    yearlyDay = recurring.yearlyDay ?: calendar.get(Calendar.DAY_OF_MONTH)
                )
            )
            RecurringRecord.INTERVAL -> Unit
        }
        return format(calendar)
    }

    fun normalizeDueDate(date: String, recurring: RecurringRecord): String {
        val calendar = parse(date)
        var attempts = 0
        while (!matches(calendar, recurring) && attempts < 4000) {
            calendar.add(Calendar.DAY_OF_YEAR, 1)
            attempts++
        }
        require(matches(calendar, recurring)) { "Recurring rule has no matching date" }
        return format(calendar)
    }

    fun nextDate(date: String, recurring: RecurringRecord): String {
        val calendar = parse(date)
        when (recurring.frequency) {
            RecurringRecord.WEEKLY -> calendar.add(Calendar.DAY_OF_YEAR, 7)
            RecurringRecord.MONTHLY -> {
                val target = recurring.monthlyDay ?: calendar.get(Calendar.DAY_OF_MONTH)
                calendar.set(Calendar.DAY_OF_MONTH, 1)
                do {
                    calendar.add(Calendar.MONTH, 1)
                    val max = calendar.getActualMaximum(Calendar.DAY_OF_MONTH)
                    if (target <= max) {
                        calendar.set(Calendar.DAY_OF_MONTH, if (target == 0) max else target)
                        break
                    }
                } while (true)
            }
            RecurringRecord.YEARLY -> {
                val month = (recurring.yearlyMonth ?: calendar.get(Calendar.MONTH) + 1) - 1
                val day = recurring.yearlyDay ?: calendar.get(Calendar.DAY_OF_MONTH)
                do {
                    calendar.add(Calendar.YEAR, 1)
                    calendar.set(Calendar.MONTH, month)
                    val max = calendar.getActualMaximum(Calendar.DAY_OF_MONTH)
                    if (day <= max) {
                        calendar.set(Calendar.DAY_OF_MONTH, day)
                        break
                    }
                } while (true)
            }
            RecurringRecord.INTERVAL -> calendar.add(Calendar.DAY_OF_YEAR, (recurring.intervalDays ?: 1).coerceAtLeast(1))
            else -> calendar.add(Calendar.DAY_OF_YEAR, 1)
        }
        return format(calendar)
    }

    private fun matches(calendar: Calendar, recurring: RecurringRecord): Boolean = when (recurring.frequency) {
        RecurringRecord.WEEKLY -> recurring.weeklyDay == null || isoDay(calendar) == recurring.weeklyDay
        RecurringRecord.MONTHLY -> {
            val day = recurring.monthlyDay
            day == null || if (day == 0) calendar.get(Calendar.DAY_OF_MONTH) == calendar.getActualMaximum(Calendar.DAY_OF_MONTH)
            else calendar.get(Calendar.DAY_OF_MONTH) == day
        }
        RecurringRecord.YEARLY -> {
            (recurring.yearlyMonth == null || calendar.get(Calendar.MONTH) + 1 == recurring.yearlyMonth) &&
                (recurring.yearlyDay == null || calendar.get(Calendar.DAY_OF_MONTH) == recurring.yearlyDay)
        }
        else -> true
    }

    private fun isoDay(calendar: Calendar): Int =
        if (calendar.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY) 7 else calendar.get(Calendar.DAY_OF_WEEK) - 1

    // Date-only arithmetic uses a fixed zone so DST does not shorten an interval by a day.
    private fun formatter() = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
        isLenient = false
        timeZone = TimeZone.getTimeZone("UTC")
    }

    private fun parse(date: String): Calendar {
        val parser = formatter()
        val parsed = requireNotNull(parser.parse(date)) { "Invalid date: $date" }
        require(parser.format(parsed) == date)
        return Calendar.getInstance(parser.timeZone, Locale.US).apply { time = parsed }
    }

    private fun format(calendar: Calendar): String = formatter().format(calendar.time)
}
