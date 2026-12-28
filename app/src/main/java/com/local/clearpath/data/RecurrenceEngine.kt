package com.local.clearpath.data

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/**
 * Pure Kotlin recurrence expansion, midnight-spanning slicing, overlap detection,
 * and summary statistics. Zero Android dependencies for easy JVM unit testing.
 */
object RecurrenceEngine {

    /** Bit index 0 = Monday .. 6 = Sunday. */
    fun dayBit(dayOfWeek: DayOfWeek): Int = 1 shl (dayOfWeek.value - 1)

    fun hasDay(weeklyMask: Int, dayOfWeek: DayOfWeek): Boolean =
        (weeklyMask and dayBit(dayOfWeek)) != 0

    /**
     * Generates all scheduled start dates of [rule] falling within [rangeStart]..[rangeEnd] (inclusive),
     * respecting [rule.startDate] and optional [rule.endDate].
     */
    fun generateDates(
        rule: TaskRule,
        rangeStart: LocalDate,
        rangeEnd: LocalDate
    ): List<LocalDate> {
        if (rule.stopped || rangeEnd.isBefore(rangeStart)) return emptyList()

        val effectiveStart = if (rangeStart.isAfter(rule.startDate)) rangeStart else rule.startDate
        val ruleEnd = rule.endDate
        val effectiveEnd = if (ruleEnd != null && ruleEnd.isBefore(rangeEnd)) ruleEnd else rangeEnd
        if (effectiveEnd.isBefore(effectiveStart)) return emptyList()

        return when (rule.recurrenceType) {
            RecurrenceType.NONE -> {
                if (!rule.startDate.isBefore(effectiveStart) && !rule.startDate.isAfter(effectiveEnd)) {
                    listOf(rule.startDate)
                } else {
                    emptyList()
                }
            }

            RecurrenceType.DAILY -> {
                val out = ArrayList<LocalDate>()
                var d = effectiveStart
                while (!d.isAfter(effectiveEnd)) {
                    out.add(d)
                    d = d.plusDays(1)
                }
                out
            }

            RecurrenceType.EVERY_N_DAYS -> {
                val step = rule.recurrenceInterval.coerceAtLeast(1).toLong()
                val daysFromOrigin = ChronoUnit.DAYS.between(rule.startDate, effectiveStart)
                val remainder = ((daysFromOrigin % step) + step) % step
                var d = if (remainder == 0L) effectiveStart else effectiveStart.plusDays(step - remainder)
                val out = ArrayList<LocalDate>()
                while (!d.isAfter(effectiveEnd)) {
                    out.add(d)
                    d = d.plusDays(step)
                }
                out
            }

            RecurrenceType.WEEKLY -> {
                val mask = if (rule.weeklyMask == 0) dayBit(rule.startDate.dayOfWeek) else rule.weeklyMask
                val out = ArrayList<LocalDate>()
                var d = effectiveStart
                while (!d.isAfter(effectiveEnd)) {
                    if (hasDay(mask, d.dayOfWeek)) {
                        out.add(d)
                    }
                    d = d.plusDays(1)
                }
                out
            }

            RecurrenceType.MONTHLY -> {
                val targetDay = rule.startDate.dayOfMonth
                val out = ArrayList<LocalDate>()
                var ym = YearMonth.from(effectiveStart)
                val endYm = YearMonth.from(effectiveEnd)
                while (!ym.isAfter(endYm)) {
                    val day = targetDay.coerceAtMost(ym.lengthOfMonth())
                    val candidate = ym.atDay(day)
                    if (!candidate.isBefore(effectiveStart) && !candidate.isAfter(effectiveEnd)) {
                        out.add(candidate)
                    }
                    ym = ym.plusMonths(1)
                }
                out
            }

            RecurrenceType.YEARLY -> {
                val targetMonth = rule.startDate.monthValue
                val targetDay = rule.startDate.dayOfMonth
                val out = ArrayList<LocalDate>()
                var year = effectiveStart.year
                while (year <= effectiveEnd.year) {
                    val ym = YearMonth.of(year, targetMonth)
                    val day = targetDay.coerceAtMost(ym.lengthOfMonth())
                    val candidate = ym.atDay(day)
                    if (!candidate.isBefore(effectiveStart) && !candidate.isAfter(effectiveEnd)) {
                        out.add(candidate)
                    }
                    year++
                }
                out
            }
        }
    }

    /**
     * Generates up to [maxCount] scheduled start dates starting from [fromDate], inclusive.
     */
    fun generateFirstNDates(
        rule: TaskRule,
        fromDate: LocalDate,
        maxCount: Int,
        maxHorizonDays: Long = 366L
    ): List<LocalDate> {
        if (rule.stopped || maxCount <= 0) return emptyList()
        val start = if (fromDate.isAfter(rule.startDate)) fromDate else rule.startDate
        val horizonEnd = start.plusDays(maxHorizonDays)
        val end = rule.endDate?.let { if (it.isBefore(horizonEnd)) it else horizonEnd } ?: horizonEnd
        if (end.isBefore(start)) return emptyList()
        val all = generateDates(rule, start, end)
        return if (all.size > maxCount) all.subList(0, maxCount) else all
    }

    /** Combines a rule with an optional override row into a resolved [TaskInstance]. */
    fun materialize(
        rule: TaskRule,
        occurrenceDate: LocalDate,
        override: TaskOccurrenceOverride?
    ): TaskInstance? {
        if (override?.isDeleted == true) return null

        val effectiveReminder: Int? = when (override?.overrideReminderEnabled) {
            null -> rule.reminderMinutesBefore
            false -> null
            true -> override.overrideReminderMinutesBefore
        }

        return TaskInstance(
            ruleId = rule.id,
            occurrenceId = override?.id,
            occurrenceDate = occurrenceDate,
            title = override?.overrideTitle ?: rule.title,
            notes = override?.overrideNotes ?: rule.notes,
            startDate = override?.overrideStartDate ?: occurrenceDate,
            startMinute = override?.overrideStartMinute ?: rule.startMinute,
            durationMinutes = override?.overrideDurationMinutes ?: rule.durationMinutes,
            colorIndex = override?.overrideColorIndex ?: rule.colorIndex,
            reminderMinutesBefore = effectiveReminder,
            status = override?.status ?: TaskStatus.PENDING,
            recurrenceType = rule.recurrenceType,
            recurrenceInterval = rule.recurrenceInterval,
            weeklyMask = rule.weeklyMask,
            ruleEndDate = rule.endDate,
            rescheduleCount = rule.rescheduleCount,
            previousOccurrenceId = rule.previousOccurrenceId,
            nextRuleId = override?.nextRuleId
        )
    }

    /** Splits a task instance into per-day slices intersecting [date]. */
    fun sliceForDate(task: TaskInstance, date: LocalDate): DaySlice? {
        val dayStart = date.atStartOfDay()
        val dayEnd = dayStart.plusDays(1)
        val taskStart = task.startDateTime
        val taskEnd = task.endDateTime

        if (!taskEnd.isAfter(dayStart) || !taskStart.isBefore(dayEnd)) {
            return null
        }

        val clampedStart = if (taskStart.isBefore(dayStart)) dayStart else taskStart
        val clampedEnd = if (taskEnd.isAfter(dayEnd)) dayEnd else taskEnd

        val startMin = ChronoUnit.MINUTES.between(dayStart, clampedStart).toInt()
        val endMin = ChronoUnit.MINUTES.between(dayStart, clampedEnd).toInt()
        if (endMin <= startMin) return null

        return DaySlice(
            task = task,
            date = date,
            sliceStartMinute = startMin,
            sliceEndMinute = endMin,
            continuedFromPrevDay = taskStart.isBefore(dayStart),
            continuesToNextDay = taskEnd.isAfter(dayEnd)
        )
    }

    /** True iff half-open intervals [startA, endA) and [startB, endB) overlap. */
    fun intervalsOverlap(
        startA: LocalDateTime,
        endA: LocalDateTime,
        startB: LocalDateTime,
        endB: LocalDateTime
    ): Boolean = startA.isBefore(endB) && startB.isBefore(endA)

    /**
     * Computes summary stats for tasks whose startDate falls in the period.
     * Completed count includes both DONE and WONT_DO.
     */
    fun computeSummary(tasks: List<TaskInstance>): PeriodSummary {
        var done = 0
        var wontDo = 0
        var notDone = 0
        var rescheduled = 0
        var pending = 0
        for (t in tasks) {
            when (t.status) {
                TaskStatus.DONE -> done++
                TaskStatus.WONT_DO -> wontDo++
                TaskStatus.NOT_DONE -> notDone++
                TaskStatus.RESCHEDULED -> rescheduled++
                TaskStatus.PENDING -> pending++
            }
        }
        return PeriodSummary(
            totalTasks = tasks.size,
            doneCount = done,
            wontDoCount = wontDo,
            notDoneCount = notDone,
            rescheduledCount = rescheduled,
            pendingCount = pending
        )
    }

    fun formatMinutes(minutesOfDay: Int): String {
        val m = minutesOfDay.coerceIn(0, 1440)
        val h = m / 60
        val min = m % 60
        val period = if (h == 24 || h < 12) "AM" else "PM"
        val h12 = when (val mod = h % 12) {
            0 -> 12
            else -> mod
        }
        return "%d:%02d %s".format(h12, min, period)
    }

    fun formatDuration(durationMinutes: Int): String {
        val hrs = durationMinutes / 60
        val mins = durationMinutes % 60
        return when {
            hrs == 0 -> "${mins}m"
            mins == 0 -> "${hrs}h"
            else -> "${hrs}h ${mins}m"
        }
    }

    fun describeRecurrence(ruleType: RecurrenceType, interval: Int, weeklyMask: Int): String {
        return when (ruleType) {
            RecurrenceType.NONE -> "One-time"
            RecurrenceType.DAILY -> "Daily"
            RecurrenceType.EVERY_N_DAYS -> if (interval <= 1) "Daily" else "Every $interval days"
            RecurrenceType.MONTHLY -> "Monthly"
            RecurrenceType.YEARLY -> "Yearly"
            RecurrenceType.WEEKLY -> {
                val names = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
                val picked = names.filterIndexed { i, _ -> (weeklyMask and (1 shl i)) != 0 }
                if (picked.isEmpty()) "Weekly" else "Weekly (${picked.joinToString(", ")})"
            }
        }
    }
}
