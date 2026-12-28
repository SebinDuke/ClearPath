package com.local.clearpath

import com.local.clearpath.data.ClearPathPalette
import com.local.clearpath.data.RecurrenceEngine
import com.local.clearpath.data.RecurrenceType
import com.local.clearpath.data.TaskInstance
import com.local.clearpath.data.TaskRule
import com.local.clearpath.data.TaskStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime

class RecurrenceAndStatsTest {

    private fun rule(
        startDate: LocalDate,
        type: RecurrenceType,
        interval: Int = 1,
        weeklyMask: Int = 0,
        endDate: LocalDate? = null,
        startMinute: Int = 540,
        durationMinutes: Int = 60
    ) = TaskRule(
        id = 1L,
        title = "Sample",
        notes = "",
        startDate = startDate,
        startMinute = startMinute,
        durationMinutes = durationMinutes,
        colorIndex = 10,
        reminderMinutesBefore = null,
        recurrenceType = type,
        recurrenceInterval = interval,
        weeklyMask = weeklyMask,
        endDate = endDate,
        stopped = false,
        rescheduleCount = 0,
        previousOccurrenceId = null,
        createdAtMillis = 0L
    )

    @Test
    fun paletteHasExactly16Colors() {
        assertEquals(16, ClearPathPalette.COUNT)
        assertEquals(16, ClearPathPalette.SWATCHES.size)
    }

    @Test
    fun weeklyMaskGeneratesOnlySelectedDays() {
        val start = LocalDate.of(2026, 12, 28) // Monday
        val mask = RecurrenceEngine.dayBit(DayOfWeek.MONDAY) or RecurrenceEngine.dayBit(DayOfWeek.WEDNESDAY)
        val dates = RecurrenceEngine.generateDates(
            rule(start, RecurrenceType.WEEKLY, weeklyMask = mask),
            start,
            start.plusDays(13)
        )
        assertEquals(
            listOf(
                LocalDate.of(2026, 12, 28),
                LocalDate.of(2026, 12, 30),
                LocalDate.of(2027, 1, 4),
                LocalDate.of(2027, 1, 6)
            ),
            dates
        )
    }

    @Test
    fun monthlyClampsEndOfMonth() {
        val r = rule(LocalDate.of(2026, 1, 31), RecurrenceType.MONTHLY)
        val dates = RecurrenceEngine.generateDates(r, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 4, 30))
        assertEquals(
            listOf(
                LocalDate.of(2026, 1, 31),
                LocalDate.of(2026, 2, 28),
                LocalDate.of(2026, 3, 31),
                LocalDate.of(2026, 4, 30)
            ),
            dates
        )
    }

    @Test
    fun yearlyHandlesLeapDay() {
        val r = rule(LocalDate.of(2024, 2, 29), RecurrenceType.YEARLY)
        val dates = RecurrenceEngine.generateDates(r, LocalDate.of(2024, 1, 1), LocalDate.of(2028, 12, 31))
        assertEquals(
            listOf(
                LocalDate.of(2024, 2, 29),
                LocalDate.of(2025, 2, 28),
                LocalDate.of(2026, 2, 28),
                LocalDate.of(2027, 2, 28),
                LocalDate.of(2028, 2, 29)
            ),
            dates
        )
    }

    @Test
    fun everyNDaysRespectsStartOffsetAndEndDate() {
        val r = rule(
            startDate = LocalDate.of(2026, 12, 1),
            type = RecurrenceType.EVERY_N_DAYS,
            interval = 3,
            endDate = LocalDate.of(2026, 12, 10)
        )
        val dates = RecurrenceEngine.generateDates(r, LocalDate.of(2026, 12, 5), LocalDate.of(2026, 12, 20))
        assertEquals(
            listOf(
                LocalDate.of(2026, 12, 7),
                LocalDate.of(2026, 12, 10)
            ),
            dates
        )
    }

    @Test
    fun midnightSpanningTaskSlicesAcrossBothDays() {
        val d1 = LocalDate.of(2026, 12, 28)
        val d2 = LocalDate.of(2026, 12, 29)
        val inst = TaskInstance(
            ruleId = 1L,
            occurrenceId = null,
            occurrenceDate = d1,
            title = "Night shift",
            notes = "",
            startDate = d1,
            startMinute = 23 * 60,
            durationMinutes = 150, // 23:00 -> 01:30 next day
            colorIndex = 11,
            reminderMinutesBefore = null,
            status = TaskStatus.PENDING,
            recurrenceType = RecurrenceType.NONE,
            recurrenceInterval = 1,
            weeklyMask = 0,
            ruleEndDate = null,
            rescheduleCount = 0,
            previousOccurrenceId = null,
            nextRuleId = null
        )

        val s1 = RecurrenceEngine.sliceForDate(inst, d1)
        assertNotNull(s1)
        assertEquals(23 * 60, s1!!.sliceStartMinute)
        assertEquals(1440, s1.sliceEndMinute)
        assertFalse(s1.continuedFromPrevDay)
        assertTrue(s1.continuesToNextDay)

        val s2 = RecurrenceEngine.sliceForDate(inst, d2)
        assertNotNull(s2)
        assertEquals(0, s2!!.sliceStartMinute)
        assertEquals(90, s2.sliceEndMinute)
        assertTrue(s2.continuedFromPrevDay)
        assertFalse(s2.continuesToNextDay)

        assertNull(RecurrenceEngine.sliceForDate(inst, d2.plusDays(1)))
    }

    @Test
    fun intervalOverlapIsHalfOpen() {
        val aStart = LocalDateTime.of(2026, 12, 28, 10, 0)
        val aEnd = LocalDateTime.of(2026, 12, 28, 11, 0)
        val backToBackStart = LocalDateTime.of(2026, 12, 28, 11, 0)
        val backToBackEnd = LocalDateTime.of(2026, 12, 28, 12, 0)
        assertFalse(RecurrenceEngine.intervalsOverlap(aStart, aEnd, backToBackStart, backToBackEnd))

        val crossStart = LocalDateTime.of(2026, 12, 28, 23, 30)
        val crossEnd = LocalDateTime.of(2026, 12, 29, 0, 30)
        val earlyStart = LocalDateTime.of(2026, 12, 29, 0, 15)
        val earlyEnd = LocalDateTime.of(2026, 12, 29, 1, 0)
        assertTrue(RecurrenceEngine.intervalsOverlap(crossStart, crossEnd, earlyStart, earlyEnd))
    }

    @Test
    fun summaryCountsWontDoAsCompletedAndIncludesAllInDenominator() {
        val d = LocalDate.of(2026, 12, 28)
        fun task(status: TaskStatus) = TaskInstance(
            ruleId = 1L,
            occurrenceId = null,
            occurrenceDate = d,
            title = status.name,
            notes = "",
            startDate = d,
            startMinute = 540,
            durationMinutes = 30,
            colorIndex = 0,
            reminderMinutesBefore = null,
            status = status,
            recurrenceType = RecurrenceType.NONE,
            recurrenceInterval = 1,
            weeklyMask = 0,
            ruleEndDate = null,
            rescheduleCount = 0,
            previousOccurrenceId = null,
            nextRuleId = null
        )

        val summary = RecurrenceEngine.computeSummary(
            listOf(
                task(TaskStatus.DONE),
                task(TaskStatus.WONT_DO),
                task(TaskStatus.NOT_DONE),
                task(TaskStatus.RESCHEDULED),
                task(TaskStatus.PENDING)
            )
        )
        assertEquals(5, summary.totalTasks)
        assertEquals(2, summary.completedCount) // DONE + WONT_DO
        assertEquals(1, summary.notDoneCount)
        assertEquals(1, summary.rescheduledCount)
        assertEquals(1, summary.pendingCount)
        assertEquals(40, summary.completedPercent)

        val empty = RecurrenceEngine.computeSummary(emptyList())
        assertEquals(0, empty.totalTasks)
        assertEquals(0, empty.notDoneCount)
        assertEquals(0, empty.completedPercent)
    }

    @Test
    fun notDoneAndRescheduledAreLocked() {
        assertTrue(TaskStatus.NOT_DONE.isLocked)
        assertTrue(TaskStatus.RESCHEDULED.isLocked)
        assertFalse(TaskStatus.PENDING.isLocked)
        assertFalse(TaskStatus.DONE.isLocked)
        assertFalse(TaskStatus.WONT_DO.isLocked)
    }
}
