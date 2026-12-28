package com.local.clearpath.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class TaskRepository(context: Context) {

    private val dbHelper = ClearPathDbHelper(context.applicationContext)

    /** Returns all non-deleted instances whose effective startDate is within [startDate]..[endDate]. */
    fun getInstancesStartingInRange(startDate: LocalDate, endDate: LocalDate): List<TaskInstance> {
        val db = dbHelper.readableDatabase
        val rules = loadRulesOverlappingDateWindow(db, startDate, endDate)
        val overridesByRule = loadOverridesForRules(db, rules.map { it.id })
        val result = ArrayList<TaskInstance>()
        val seenKeys = HashSet<String>()

        for (rule in rules) {
            val overrides = overridesByRule[rule.id] ?: emptyMap()
            val generated = RecurrenceEngine.generateDates(rule, startDate, endDate)
            for (occDate in generated) {
                val ov = overrides[occDate]
                val inst = RecurrenceEngine.materialize(rule, occDate, ov) ?: continue
                if (!inst.startDate.isBefore(startDate) && !inst.startDate.isAfter(endDate)) {
                    result.add(inst)
                    seenKeys.add("${rule.id}:${occDate}")
                }
            }
            // Include any occurrence whose override moved its startDate into this range.
            for ((occDate, ov) in overrides) {
                val key = "${rule.id}:${occDate}"
                if (key in seenKeys || ov.isDeleted) continue
                val ovStart = ov.overrideStartDate ?: continue
                if (!ovStart.isBefore(startDate) && !ovStart.isAfter(endDate)) {
                    val inst = RecurrenceEngine.materialize(rule, occDate, ov) ?: continue
                    result.add(inst)
                    seenKeys.add(key)
                }
            }
        }

        result.sortWith(compareBy<TaskInstance> { it.startDate }.thenBy { it.startMinute }.thenBy { it.title })
        return result
    }

    /**
     * Returns all visual day slices intersecting [startDate]..[endDate], including midnight-spanning
     * tasks that started before [startDate].
     */
    fun getSlicesByDay(startDate: LocalDate, endDate: LocalDate): Map<LocalDate, List<DaySlice>> {
        val db = dbHelper.readableDatabase
        val lookbackDays = maxTaskSpanDays(db)
        val queryStart = startDate.minusDays(lookbackDays)
        val instances = getInstancesStartingInRange(queryStart, endDate)

        val map = LinkedHashMap<LocalDate, MutableList<DaySlice>>()
        var d = startDate
        while (!d.isAfter(endDate)) {
            map[d] = ArrayList()
            d = d.plusDays(1)
        }

        for (inst in instances) {
            var day = if (inst.startDate.isBefore(startDate)) startDate else inst.startDate
            val lastDay = inst.endDateTime.minusMinutes(1).toLocalDate()
            val clampedLast = if (lastDay.isAfter(endDate)) endDate else lastDay
            while (!day.isAfter(clampedLast)) {
                RecurrenceEngine.sliceForDate(inst, day)?.let { slice ->
                    map[day]?.add(slice)
                }
                day = day.plusDays(1)
            }
        }
        return map
    }

    fun getSummaryForRange(startDate: LocalDate, endDate: LocalDate): PeriodSummary {
        return RecurrenceEngine.computeSummary(getInstancesStartingInRange(startDate, endDate))
    }

    fun findInstance(ruleId: Long, occurrenceDate: LocalDate): TaskInstance? {
        val db = dbHelper.readableDatabase
        val rule = loadRuleById(db, ruleId) ?: return null
        val ov = loadOverride(db, ruleId, occurrenceDate)
        return RecurrenceEngine.materialize(rule, occurrenceDate, ov)
    }

    /** Resolves a previous task link for the reschedule chain tracker. */
    fun getRescheduleLinkByOccurrenceId(occurrenceId: Long): RescheduleLinkInfo? {
        val db = dbHelper.readableDatabase
        db.rawQuery(
            """
            SELECT o.id, o.rule_id, o.occurrence_date, o.status,
                   o.override_title, o.override_start_date, o.override_start_minute, o.override_duration_minutes,
                   r.title, r.start_minute, r.duration_minutes
            FROM ${ClearPathDbHelper.TABLE_OCCURRENCES} o
            JOIN ${ClearPathDbHelper.TABLE_RULES} r ON r.id = o.rule_id
            WHERE o.id = ?
            """.trimIndent(),
            arrayOf(occurrenceId.toString())
        ).use { c ->
            if (!c.moveToFirst()) return null
            val occDate = LocalDate.parse(c.getString(2))
            val startDate = if (c.isNull(5)) occDate else LocalDate.parse(c.getString(5))
            return RescheduleLinkInfo(
                occurrenceId = c.getLong(0),
                ruleId = c.getLong(1),
                title = if (c.isNull(4)) c.getString(8) else c.getString(4),
                date = startDate,
                startMinute = if (c.isNull(6)) c.getInt(9) else c.getInt(6),
                durationMinutes = if (c.isNull(7)) c.getInt(10) else c.getInt(7),
                status = TaskStatus.fromDb(c.getString(3))
            )
        }
    }

    /** Resolves the next task created when an occurrence was rescheduled. */
    fun getRescheduleLinkByNextRuleId(nextRuleId: Long): RescheduleLinkInfo? {
        val db = dbHelper.readableDatabase
        val rule = loadRuleById(db, nextRuleId) ?: return null
        val ov = loadOverride(db, rule.id, rule.startDate)
        val inst = RecurrenceEngine.materialize(rule, rule.startDate, ov) ?: return null
        return RescheduleLinkInfo(
            occurrenceId = inst.occurrenceId,
            ruleId = inst.ruleId,
            title = inst.title,
            date = inst.startDate,
            startMinute = inst.startMinute,
            durationMinutes = inst.durationMinutes,
            status = inst.status
        )
    }

    fun createTask(draft: TaskDraft): SaveResult<Long> {
        val validationError = validateDraft(draft)
        if (validationError != null) return SaveResult.Error(validationError)

        val db = dbHelper.writableDatabase
        val candidateRule = draftToRule(id = 0L, draft = draft, rescheduleCount = 0, previousOccurrenceId = null)
        val conflict = findPendingConflictForRule(db, candidateRule, excludeRuleId = null)
        if (conflict != null) return SaveResult.Conflict(conflict)

        val ruleId = insertRule(db, candidateRule)
        return SaveResult.Success(ruleId)
    }

    fun updateTaskStatus(
        ruleId: Long,
        occurrenceDate: LocalDate,
        newStatus: TaskStatus
    ): SaveResult<Unit> {
        if (newStatus == TaskStatus.RESCHEDULED) {
            return SaveResult.Error("Use reschedule() to mark a task as rescheduled.")
        }
        val db = dbHelper.writableDatabase
        db.beginTransaction()
        try {
            val existing = loadOverride(db, ruleId, occurrenceDate)
            if (existing?.status == TaskStatus.RESCHEDULED) {
                return SaveResult.Error("This task was rescheduled and its status is locked.")
            }
            if (existing?.status == TaskStatus.NOT_DONE) {
                return SaveResult.Error("This task was marked Not Done and its status is locked.")
            }
            val now = System.currentTimeMillis()
            if (existing == null) {
                val values = ContentValues().apply {
                    put("rule_id", ruleId)
                    put("occurrence_date", occurrenceDate.toString())
                    put("status", newStatus.dbValue)
                    put("is_deleted", 0)
                    put("status_updated_at_millis", now)
                }
                db.insertOrThrow(ClearPathDbHelper.TABLE_OCCURRENCES, null, values)
            } else {
                val values = ContentValues().apply {
                    put("status", newStatus.dbValue)
                    put("status_updated_at_millis", now)
                }
                db.update(
                    ClearPathDbHelper.TABLE_OCCURRENCES,
                    values,
                    "id = ?",
                    arrayOf(existing.id.toString())
                )
            }
            db.setTransactionSuccessful()
            return SaveResult.Success(Unit)
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Marks the original occurrence as RESCHEDULED (permanently locked) and spawns a new
     * one-time task tracking rescheduleCount + 1 and previousOccurrenceId.
     */
    fun rescheduleOccurrence(
        instance: TaskInstance,
        newStartDate: LocalDate,
        newStartMinute: Int,
        newDurationMinutes: Int,
        newColorIndex: Int,
        newReminderMinutesBefore: Int?
    ): SaveResult<Long> {
        if (instance.status == TaskStatus.RESCHEDULED) {
            return SaveResult.Error("This task has already been rescheduled.")
        }
        if (instance.status == TaskStatus.NOT_DONE) {
            return SaveResult.Error("Not Done tasks are locked and cannot be rescheduled.")
        }
        val newDraft = TaskDraft(
            title = instance.title,
            notes = instance.notes,
            startDate = newStartDate,
            startMinute = newStartMinute,
            durationMinutes = newDurationMinutes,
            colorIndex = newColorIndex,
            reminderMinutesBefore = newReminderMinutesBefore,
            recurrenceType = RecurrenceType.NONE
        )
        val validationError = validateDraft(newDraft)
        if (validationError != null) return SaveResult.Error(validationError)

        val db = dbHelper.writableDatabase
        db.beginTransaction()
        try {
            // Check PENDING overlaps excluding the original occurrence itself.
            val newStart = LocalDateTime.of(newStartDate, LocalTime.of(newStartMinute / 60, newStartMinute % 60))
            val newEnd = newStart.plusMinutes(newDurationMinutes.toLong())
            val conflict = findPendingConflictForInterval(
                db = db,
                start = newStart,
                end = newEnd,
                excludeRuleId = instance.ruleId,
                excludeOccurrenceDate = instance.occurrenceDate
            )
            if (conflict != null) return SaveResult.Conflict(conflict)

            // 1. Ensure occurrence row exists and lock it as RESCHEDULED.
            val now = System.currentTimeMillis()
            val existing = loadOverride(db, instance.ruleId, instance.occurrenceDate)
            val prevOccId: Long = if (existing == null) {
                val values = ContentValues().apply {
                    put("rule_id", instance.ruleId)
                    put("occurrence_date", instance.occurrenceDate.toString())
                    put("status", TaskStatus.RESCHEDULED.dbValue)
                    put("is_deleted", 0)
                    put("status_updated_at_millis", now)
                }
                db.insertOrThrow(ClearPathDbHelper.TABLE_OCCURRENCES, null, values)
            } else {
                val values = ContentValues().apply {
                    put("status", TaskStatus.RESCHEDULED.dbValue)
                    put("status_updated_at_millis", now)
                }
                db.update(
                    ClearPathDbHelper.TABLE_OCCURRENCES,
                    values,
                    "id = ?",
                    arrayOf(existing.id.toString())
                )
                existing.id
            }

            // 2. Insert new one-time task linked to prevOccId with incremented reschedule_count.
            val newRule = draftToRule(
                id = 0L,
                draft = newDraft,
                rescheduleCount = instance.rescheduleCount + 1,
                previousOccurrenceId = prevOccId
            )
            val newRuleId = insertRule(db, newRule)

            // 3. Store forward pointer so the old locked task can also jump to the new task.
            val linkValues = ContentValues().apply { put("next_rule_id", newRuleId) }
            db.update(
                ClearPathDbHelper.TABLE_OCCURRENCES,
                linkValues,
                "id = ?",
                arrayOf(prevOccId.toString())
            )

            db.setTransactionSuccessful()
            return SaveResult.Success(newRuleId)
        } finally {
            db.endTransaction()
        }
    }

    /** Edits only this single occurrence (works for both one-time and recurring tasks). */
    fun editSingleOccurrence(
        instance: TaskInstance,
        draft: TaskDraft
    ): SaveResult<Unit> {
        if (instance.isLocked) {
            val msg = if (instance.status == TaskStatus.NOT_DONE) {
                "Not Done tasks cannot be edited."
            } else {
                "Rescheduled tasks cannot be edited."
            }
            return SaveResult.Error(msg)
        }
        val toValidate = if (instance.isRecurring) {
            draft.copy(recurrenceType = RecurrenceType.NONE, endDate = null)
        } else {
            draft
        }
        val validationError = validateDraft(toValidate)
        if (validationError != null) return SaveResult.Error(validationError)

        val db = dbHelper.writableDatabase
        db.beginTransaction()
        try {
            if (instance.status == TaskStatus.PENDING) {
                val start = LocalDateTime.of(
                    draft.startDate,
                    LocalTime.of(draft.startMinute / 60, draft.startMinute % 60)
                )
                val end = start.plusMinutes(draft.durationMinutes.toLong())
                val conflict = findPendingConflictForInterval(
                    db = db,
                    start = start,
                    end = end,
                    excludeRuleId = instance.ruleId,
                    excludeOccurrenceDate = instance.occurrenceDate
                )
                if (conflict != null) return SaveResult.Conflict(conflict)
            }

            if (!instance.isRecurring) {
                // One-time task: update the rule directly so it stays clean.
                val values = ContentValues().apply {
                    put("title", draft.title.trim())
                    put("notes", draft.notes.trim())
                    put("start_date", draft.startDate.toString())
                    put("start_minute", draft.startMinute)
                    put("duration_minutes", draft.durationMinutes)
                    put("color_index", draft.colorIndex.coerceIn(0, ClearPathPalette.COUNT - 1))
                    if (draft.reminderMinutesBefore == null) {
                        putNull("reminder_minutes_before")
                    } else {
                        put("reminder_minutes_before", draft.reminderMinutesBefore)
                    }
                    // Allow upgrading a one-time task into a recurring rule when editing.
                    if (draft.recurrenceType != RecurrenceType.NONE) {
                        val candidate = draftToRule(
                            id = instance.ruleId,
                            draft = draft,
                            rescheduleCount = instance.rescheduleCount,
                            previousOccurrenceId = instance.previousOccurrenceId
                        )
                        val recConflict = findPendingConflictForRule(db, candidate, excludeRuleId = instance.ruleId)
                        if (recConflict != null) return SaveResult.Conflict(recConflict)
                        put("recurrence_type", draft.recurrenceType.dbValue)
                        put("recurrence_interval", draft.recurrenceInterval.coerceAtLeast(1))
                        put("weekly_mask", draft.weeklyMask)
                        if (draft.endDate == null) putNull("end_date") else put("end_date", draft.endDate.toString())
                    }
                }
                db.update(
                    ClearPathDbHelper.TABLE_RULES,
                    values,
                    "id = ?",
                    arrayOf(instance.ruleId.toString())
                )
            } else {
                // Recurring occurrence: store an override row so the rest of the series is untouched.
                val existing = loadOverride(db, instance.ruleId, instance.occurrenceDate)
                val values = ContentValues().apply {
                    put("override_title", draft.title.trim())
                    put("override_notes", draft.notes.trim())
                    put("override_start_date", draft.startDate.toString())
                    put("override_start_minute", draft.startMinute)
                    put("override_duration_minutes", draft.durationMinutes)
                    put("override_color_index", draft.colorIndex.coerceIn(0, ClearPathPalette.COUNT - 1))
                    if (draft.reminderMinutesBefore == null) {
                        put("override_reminder_enabled", 0)
                        putNull("override_reminder_minutes_before")
                    } else {
                        put("override_reminder_enabled", 1)
                        put("override_reminder_minutes_before", draft.reminderMinutesBefore)
                    }
                }
                if (existing == null) {
                    values.put("rule_id", instance.ruleId)
                    values.put("occurrence_date", instance.occurrenceDate.toString())
                    values.put("status", instance.status.dbValue)
                    values.put("is_deleted", 0)
                    db.insertOrThrow(ClearPathDbHelper.TABLE_OCCURRENCES, null, values)
                } else {
                    db.update(
                        ClearPathDbHelper.TABLE_OCCURRENCES,
                        values,
                        "id = ?",
                        arrayOf(existing.id.toString())
                    )
                }
            }
            db.setTransactionSuccessful()
            return SaveResult.Success(Unit)
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Stops the old recurring series from [fromDate] onward (preserving past history),
     * and creates a new task/series starting at [newDraft].
     */
    fun replaceSeriesFromDate(
        oldRuleId: Long,
        fromDate: LocalDate,
        newDraft: TaskDraft
    ): SaveResult<Long> {
        val validationError = validateDraft(newDraft)
        if (validationError != null) return SaveResult.Error(validationError)

        val db = dbHelper.writableDatabase
        db.beginTransaction()
        try {
            val oldRule = loadRuleById(db, oldRuleId)
                ?: return SaveResult.Error("Original task series not found.")

            val candidate = draftToRule(id = 0L, draft = newDraft, rescheduleCount = 0, previousOccurrenceId = null)
            val conflict = findPendingConflictForRule(
                db = db,
                candidate = candidate,
                excludeRuleId = oldRuleId,
                excludeRuleFromDate = fromDate
            )
            if (conflict != null) return SaveResult.Conflict(conflict)

            stopRuleFromDateInDb(db, oldRule, fromDate)
            val newId = insertRule(db, candidate)
            db.setTransactionSuccessful()
            return SaveResult.Success(newId)
        } finally {
            db.endTransaction()
        }
    }

    fun deleteSingleOccurrence(instance: TaskInstance): SaveResult<Unit> {
        if (instance.isLocked) {
            val msg = if (instance.status == TaskStatus.NOT_DONE) {
                "Not Done tasks are kept as locked history."
            } else {
                "Rescheduled tasks are kept as locked history."
            }
            return SaveResult.Error(msg)
        }
        val db = dbHelper.writableDatabase
        db.beginTransaction()
        try {
            if (!instance.isRecurring) {
                val values = ContentValues().apply { put("stopped", 1) }
                db.update(
                    ClearPathDbHelper.TABLE_RULES,
                    values,
                    "id = ?",
                    arrayOf(instance.ruleId.toString())
                )
            } else {
                val existing = loadOverride(db, instance.ruleId, instance.occurrenceDate)
                if (existing == null) {
                    val values = ContentValues().apply {
                        put("rule_id", instance.ruleId)
                        put("occurrence_date", instance.occurrenceDate.toString())
                        put("status", instance.status.dbValue)
                        put("is_deleted", 1)
                    }
                    db.insertOrThrow(ClearPathDbHelper.TABLE_OCCURRENCES, null, values)
                } else {
                    val values = ContentValues().apply { put("is_deleted", 1) }
                    db.update(
                        ClearPathDbHelper.TABLE_OCCURRENCES,
                        values,
                        "id = ?",
                        arrayOf(existing.id.toString())
                    )
                }
            }
            db.setTransactionSuccessful()
            return SaveResult.Success(Unit)
        } finally {
            db.endTransaction()
        }
    }

    /** Stops a recurring series from [fromDate] onward, preserving all earlier history. */
    fun stopSeriesFromDate(ruleId: Long, fromDate: LocalDate): SaveResult<Unit> {
        val db = dbHelper.writableDatabase
        db.beginTransaction()
        try {
            val rule = loadRuleById(db, ruleId)
                ?: return SaveResult.Error("Task series not found.")
            stopRuleFromDateInDb(db, rule, fromDate)
            db.setTransactionSuccessful()
            return SaveResult.Success(Unit)
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Returns upcoming PENDING task occurrences that have a reminder scheduled strictly after [now].
     * Used by ReminderScheduler to keep AlarmManager lean and exact.
     */
    fun getUpcomingPendingReminders(now: LocalDateTime, maxCount: Int = 16): List<TaskInstance> {
        val startDate = now.toLocalDate()
        val endDate = startDate.plusDays(90)
        val candidates = getInstancesStartingInRange(startDate, endDate)
        return candidates
            .asSequence()
            .filter { it.status == TaskStatus.PENDING && it.reminderMinutesBefore != null }
            .filter {
                val rt = it.reminderDateTime
                rt != null && rt.isAfter(now.minusMinutes(1))
            }
            .sortedBy { it.reminderDateTime }
            .take(maxCount)
            .toList()
    }

    // --- Internal helpers ---

    private fun stopRuleFromDateInDb(db: SQLiteDatabase, rule: TaskRule, fromDate: LocalDate) {
        if (!fromDate.isAfter(rule.startDate)) {
            val values = ContentValues().apply { put("stopped", 1) }
            db.update(ClearPathDbHelper.TABLE_RULES, values, "id = ?", arrayOf(rule.id.toString()))
        } else {
            val newEnd = fromDate.minusDays(1)
            val values = ContentValues().apply { put("end_date", newEnd.toString()) }
            db.update(ClearPathDbHelper.TABLE_RULES, values, "id = ?", arrayOf(rule.id.toString()))
        }
    }

    private fun validateDraft(draft: TaskDraft): String? {
        if (draft.title.isBlank()) return "Please enter a task title."
        if (draft.startMinute !in 0..1439) return "Invalid start time."
        if (draft.durationMinutes < 1) return "End time must be after start time."
        if (draft.colorIndex !in 0 until ClearPathPalette.COUNT) return "Please choose one of the 16 colors."
        if (draft.reminderMinutesBefore != null && draft.reminderMinutesBefore < 0) {
            return "Reminder minutes cannot be negative."
        }
        if (draft.recurrenceType == RecurrenceType.EVERY_N_DAYS && draft.recurrenceInterval < 1) {
            return "Repeat interval must be at least 1 day."
        }
        if (draft.recurrenceType == RecurrenceType.WEEKLY && draft.weeklyMask == 0) {
            return "Please select at least one weekday."
        }
        if (draft.endDate != null && draft.endDate.isBefore(draft.startDate)) {
            return "Repeat end date cannot be before the task start date."
        }
        return null
    }

    private fun findPendingConflictForRule(
        db: SQLiteDatabase,
        candidate: TaskRule,
        excludeRuleId: Long?,
        excludeRuleFromDate: LocalDate? = null
    ): ConflictInfo? {
        val dates = RecurrenceEngine.generateFirstNDates(
            rule = candidate,
            fromDate = candidate.startDate,
            maxCount = 400,
            maxHorizonDays = 366L
        )
        for (d in dates) {
            val start = LocalDateTime.of(d, LocalTime.of(candidate.startMinute / 60, candidate.startMinute % 60))
            val end = start.plusMinutes(candidate.durationMinutes.toLong())
            val conflict = findPendingConflictForInterval(
                db = db,
                start = start,
                end = end,
                excludeRuleId = excludeRuleId,
                excludeOccurrenceDate = null,
                excludeRuleFromDate = excludeRuleFromDate
            )
            if (conflict != null) return conflict
        }
        return null
    }

    private fun findPendingConflictForInterval(
        db: SQLiteDatabase,
        start: LocalDateTime,
        end: LocalDateTime,
        excludeRuleId: Long?,
        excludeOccurrenceDate: LocalDate?,
        excludeRuleFromDate: LocalDate? = null
    ): ConflictInfo? {
        val lookbackDays = maxTaskSpanDays(db)
        val rangeStart = start.toLocalDate().minusDays(lookbackDays)
        val rangeEnd = end.minusMinutes(1).toLocalDate()
        val rules = loadRulesOverlappingDateWindow(db, rangeStart, rangeEnd)
        val overridesByRule = loadOverridesForRules(db, rules.map { it.id })

        for (rule in rules) {
            val overrides = overridesByRule[rule.id] ?: emptyMap()
            val checkedDates = HashSet<LocalDate>()

            val dates = RecurrenceEngine.generateDates(rule, rangeStart, rangeEnd)
            for (occDate in dates) {
                checkedDates.add(occDate)
                if (shouldExclude(rule.id, occDate, excludeRuleId, excludeOccurrenceDate, excludeRuleFromDate)) {
                    continue
                }
                val inst = RecurrenceEngine.materialize(rule, occDate, overrides[occDate]) ?: continue
                if (inst.status != TaskStatus.PENDING) continue
                if (RecurrenceEngine.intervalsOverlap(start, end, inst.startDateTime, inst.endDateTime)) {
                    return ConflictInfo(inst.title, inst.startDate, inst.startMinute, inst.durationMinutes)
                }
            }

            // Also check overrides moved into this date window from outside.
            for ((occDate, ov) in overrides) {
                if (occDate in checkedDates || ov.isDeleted) continue
                if (shouldExclude(rule.id, occDate, excludeRuleId, excludeOccurrenceDate, excludeRuleFromDate)) {
                    continue
                }
                val inst = RecurrenceEngine.materialize(rule, occDate, ov) ?: continue
                if (inst.status != TaskStatus.PENDING) continue
                if (RecurrenceEngine.intervalsOverlap(start, end, inst.startDateTime, inst.endDateTime)) {
                    return ConflictInfo(inst.title, inst.startDate, inst.startMinute, inst.durationMinutes)
                }
            }
        }
        return null
    }

    private fun shouldExclude(
        ruleId: Long,
        occDate: LocalDate,
        excludeRuleId: Long?,
        excludeOccurrenceDate: LocalDate?,
        excludeRuleFromDate: LocalDate?
    ): Boolean {
        if (excludeRuleId == null || ruleId != excludeRuleId) return false
        if (excludeOccurrenceDate != null) return occDate == excludeOccurrenceDate
        if (excludeRuleFromDate != null) return !occDate.isBefore(excludeRuleFromDate)
        return true
    }

    private fun maxTaskSpanDays(db: SQLiteDatabase): Long {
        var maxMins = 1440L
        db.rawQuery(
            "SELECT MAX(duration_minutes) FROM ${ClearPathDbHelper.TABLE_RULES} WHERE stopped = 0",
            null
        ).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) {
                maxMins = maxOf(maxMins, c.getLong(0))
            }
        }
        db.rawQuery(
            "SELECT MAX(override_duration_minutes) FROM ${ClearPathDbHelper.TABLE_OCCURRENCES} WHERE is_deleted = 0",
            null
        ).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) {
                maxMins = maxOf(maxMins, c.getLong(0))
            }
        }
        return (maxMins / 1440L) + 2L
    }

    private fun draftToRule(
        id: Long,
        draft: TaskDraft,
        rescheduleCount: Int,
        previousOccurrenceId: Long?
    ): TaskRule {
        val weeklyMask = if (draft.recurrenceType == RecurrenceType.WEEKLY && draft.weeklyMask == 0) {
            RecurrenceEngine.dayBit(draft.startDate.dayOfWeek)
        } else {
            draft.weeklyMask
        }
        return TaskRule(
            id = id,
            title = draft.title.trim(),
            notes = draft.notes.trim(),
            startDate = draft.startDate,
            startMinute = draft.startMinute,
            durationMinutes = draft.durationMinutes,
            colorIndex = draft.colorIndex.coerceIn(0, ClearPathPalette.COUNT - 1),
            reminderMinutesBefore = draft.reminderMinutesBefore,
            recurrenceType = draft.recurrenceType,
            recurrenceInterval = draft.recurrenceInterval.coerceAtLeast(1),
            weeklyMask = weeklyMask,
            endDate = if (draft.recurrenceType == RecurrenceType.NONE) null else draft.endDate,
            stopped = false,
            rescheduleCount = rescheduleCount,
            previousOccurrenceId = previousOccurrenceId,
            createdAtMillis = System.currentTimeMillis()
        )
    }

    private fun insertRule(db: SQLiteDatabase, rule: TaskRule): Long {
        val values = ContentValues().apply {
            put("title", rule.title)
            put("notes", rule.notes)
            put("start_date", rule.startDate.toString())
            put("start_minute", rule.startMinute)
            put("duration_minutes", rule.durationMinutes)
            put("color_index", rule.colorIndex)
            if (rule.reminderMinutesBefore == null) {
                putNull("reminder_minutes_before")
            } else {
                put("reminder_minutes_before", rule.reminderMinutesBefore)
            }
            put("recurrence_type", rule.recurrenceType.dbValue)
            put("recurrence_interval", rule.recurrenceInterval)
            put("weekly_mask", rule.weeklyMask)
            if (rule.endDate == null) putNull("end_date") else put("end_date", rule.endDate.toString())
            put("stopped", if (rule.stopped) 1 else 0)
            put("reschedule_count", rule.rescheduleCount)
            if (rule.previousOccurrenceId == null) {
                putNull("previous_occurrence_id")
            } else {
                put("previous_occurrence_id", rule.previousOccurrenceId)
            }
            put("created_at_millis", rule.createdAtMillis)
        }
        return db.insertOrThrow(ClearPathDbHelper.TABLE_RULES, null, values)
    }

    private fun loadRulesOverlappingDateWindow(
        db: SQLiteDatabase,
        rangeStart: LocalDate,
        rangeEnd: LocalDate
    ): List<TaskRule> {
        val out = ArrayList<TaskRule>()
        // Include rules whose recurrence overlaps OR that have any override moved into the window.
        val sql = """
            SELECT DISTINCT r.*
            FROM ${ClearPathDbHelper.TABLE_RULES} r
            LEFT JOIN ${ClearPathDbHelper.TABLE_OCCURRENCES} o ON o.rule_id = r.id
            WHERE r.stopped = 0
              AND (
                    (r.start_date <= ? AND (r.end_date IS NULL OR r.end_date >= ?))
                 OR (o.override_start_date IS NOT NULL AND o.override_start_date <= ? AND o.override_start_date >= ?)
              )
        """.trimIndent()
        db.rawQuery(
            sql,
            arrayOf(rangeEnd.toString(), rangeStart.toString(), rangeEnd.toString(), rangeStart.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out.add(readRule(c))
            }
        }
        return out
    }

    private fun loadRuleById(db: SQLiteDatabase, id: Long): TaskRule? {
        db.rawQuery(
            "SELECT * FROM ${ClearPathDbHelper.TABLE_RULES} WHERE id = ?",
            arrayOf(id.toString())
        ).use { c ->
            return if (c.moveToFirst()) readRule(c) else null
        }
    }

    private fun loadOverride(
        db: SQLiteDatabase,
        ruleId: Long,
        occurrenceDate: LocalDate
    ): TaskOccurrenceOverride? {
        db.rawQuery(
            "SELECT * FROM ${ClearPathDbHelper.TABLE_OCCURRENCES} WHERE rule_id = ? AND occurrence_date = ?",
            arrayOf(ruleId.toString(), occurrenceDate.toString())
        ).use { c ->
            return if (c.moveToFirst()) readOverride(c) else null
        }
    }

    private fun loadOverridesForRules(
        db: SQLiteDatabase,
        ruleIds: List<Long>
    ): Map<Long, Map<LocalDate, TaskOccurrenceOverride>> {
        if (ruleIds.isEmpty()) return emptyMap()
        val result = HashMap<Long, MutableMap<LocalDate, TaskOccurrenceOverride>>()
        // Chunk by 500 to stay well below SQLite's variable limit.
        for (chunk in ruleIds.chunked(500)) {
            val placeholders = chunk.joinToString(",") { "?" }
            val args = chunk.map { it.toString() }.toTypedArray()
            db.rawQuery(
                "SELECT * FROM ${ClearPathDbHelper.TABLE_OCCURRENCES} WHERE rule_id IN ($placeholders)",
                args
            ).use { c ->
                while (c.moveToNext()) {
                    val ov = readOverride(c)
                    result.getOrPut(ov.ruleId) { HashMap() }[ov.occurrenceDate] = ov
                }
            }
        }
        return result
    }

    private fun readRule(c: Cursor): TaskRule {
        val endDateIdx = c.getColumnIndexOrThrow("end_date")
        val remIdx = c.getColumnIndexOrThrow("reminder_minutes_before")
        val prevIdx = c.getColumnIndexOrThrow("previous_occurrence_id")
        return TaskRule(
            id = c.getLong(c.getColumnIndexOrThrow("id")),
            title = c.getString(c.getColumnIndexOrThrow("title")),
            notes = c.getString(c.getColumnIndexOrThrow("notes")),
            startDate = LocalDate.parse(c.getString(c.getColumnIndexOrThrow("start_date"))),
            startMinute = c.getInt(c.getColumnIndexOrThrow("start_minute")),
            durationMinutes = c.getInt(c.getColumnIndexOrThrow("duration_minutes")),
            colorIndex = c.getInt(c.getColumnIndexOrThrow("color_index")),
            reminderMinutesBefore = if (c.isNull(remIdx)) null else c.getInt(remIdx),
            recurrenceType = RecurrenceType.fromDb(c.getString(c.getColumnIndexOrThrow("recurrence_type"))),
            recurrenceInterval = c.getInt(c.getColumnIndexOrThrow("recurrence_interval")),
            weeklyMask = c.getInt(c.getColumnIndexOrThrow("weekly_mask")),
            endDate = if (c.isNull(endDateIdx)) null else LocalDate.parse(c.getString(endDateIdx)),
            stopped = c.getInt(c.getColumnIndexOrThrow("stopped")) != 0,
            rescheduleCount = c.getInt(c.getColumnIndexOrThrow("reschedule_count")),
            previousOccurrenceId = if (c.isNull(prevIdx)) null else c.getLong(prevIdx),
            createdAtMillis = c.getLong(c.getColumnIndexOrThrow("created_at_millis"))
        )
    }

    private fun readOverride(c: Cursor): TaskOccurrenceOverride {
        val titleIdx = c.getColumnIndexOrThrow("override_title")
        val notesIdx = c.getColumnIndexOrThrow("override_notes")
        val dateIdx = c.getColumnIndexOrThrow("override_start_date")
        val minIdx = c.getColumnIndexOrThrow("override_start_minute")
        val durIdx = c.getColumnIndexOrThrow("override_duration_minutes")
        val colIdx = c.getColumnIndexOrThrow("override_color_index")
        val remIdx = c.getColumnIndexOrThrow("override_reminder_minutes_before")
        val remEnIdx = c.getColumnIndexOrThrow("override_reminder_enabled")
        val statusUpdIdx = c.getColumnIndexOrThrow("status_updated_at_millis")
        val nextIdx = c.getColumnIndexOrThrow("next_rule_id")

        return TaskOccurrenceOverride(
            id = c.getLong(c.getColumnIndexOrThrow("id")),
            ruleId = c.getLong(c.getColumnIndexOrThrow("rule_id")),
            occurrenceDate = LocalDate.parse(c.getString(c.getColumnIndexOrThrow("occurrence_date"))),
            status = TaskStatus.fromDb(c.getString(c.getColumnIndexOrThrow("status"))),
            isDeleted = c.getInt(c.getColumnIndexOrThrow("is_deleted")) != 0,
            overrideTitle = if (c.isNull(titleIdx)) null else c.getString(titleIdx),
            overrideNotes = if (c.isNull(notesIdx)) null else c.getString(notesIdx),
            overrideStartDate = if (c.isNull(dateIdx)) null else LocalDate.parse(c.getString(dateIdx)),
            overrideStartMinute = if (c.isNull(minIdx)) null else c.getInt(minIdx),
            overrideDurationMinutes = if (c.isNull(durIdx)) null else c.getInt(durIdx),
            overrideColorIndex = if (c.isNull(colIdx)) null else c.getInt(colIdx),
            overrideReminderMinutesBefore = if (c.isNull(remIdx)) null else c.getInt(remIdx),
            overrideReminderEnabled = if (c.isNull(remEnIdx)) null else c.getInt(remEnIdx) != 0,
            statusUpdatedAtMillis = if (c.isNull(statusUpdIdx)) null else c.getLong(statusUpdIdx),
            nextRuleId = if (c.isNull(nextIdx)) null else c.getLong(nextIdx)
        )
    }
}
