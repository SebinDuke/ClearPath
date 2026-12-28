package com.local.clearpath.ui

import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.local.clearpath.data.ClearPathPalette
import com.local.clearpath.data.RecurrenceEngine
import com.local.clearpath.data.RecurrenceType
import com.local.clearpath.data.RescheduleLinkInfo
import com.local.clearpath.data.SaveResult
import com.local.clearpath.data.TaskDraft
import com.local.clearpath.data.TaskInstance
import com.local.clearpath.data.TaskRepository
import com.local.clearpath.data.TaskStatus
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter

object TaskDialogs {

    private val dateFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy")
    private val shortDateFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d, yyyy")

    fun showTaskDetailsDialog(
        context: Context,
        repo: TaskRepository,
        task: TaskInstance,
        onChanged: (reminderChanged: Boolean) -> Unit,
        onJumpToTask: (date: LocalDate, ruleId: Long) -> Unit,
        onRequestReminderPermissions: () -> Unit
    ) {
        val dp = context.resources.displayMetrics.density
        val theme = ThemeColors(context)
        val swatch = ClearPathPalette.get(task.colorIndex)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (18 * dp).toInt()
            setPadding(pad, (16 * dp).toInt(), pad, (10 * dp).toInt())
        }

        // Header: color dot + title
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val dot = View(context).apply {
            val size = (16 * dp).toInt()
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                marginEnd = (10 * dp).toInt()
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(swatch.fillColor)
                setStroke((1 * dp).toInt(), swatch.borderColor)
            }
        }
        val titleTv = TextView(context).apply {
            text = task.title
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(theme.textPrimary)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val statusPill = makeBadge(context, task.status.label, statusColor(task.status, theme), Color.WHITE, dp)
        header.addView(dot)
        header.addView(titleTv)
        header.addView(statusPill)
        root.addView(header)

        // Datetime summary
        val endDt = task.endDateTime
        val startStr = "${task.startDate.format(dateFmt)}  ${RecurrenceEngine.formatMinutes(task.startMinute)}"
        val endTimeMin = endDt.hour * 60 + endDt.minute
        val endDateText = if (endDt.toLocalDate() != task.startDate) {
            "${endDt.toLocalDate().format(dateFmt)}  "
        } else {
            ""
        }
        val timeInfo = "$startStr\n→ $endDateText${RecurrenceEngine.formatMinutes(endTimeMin)}  (${RecurrenceEngine.formatDuration(task.durationMinutes)})"
        root.addView(makeMetaText(context, timeInfo, theme.textPrimary, dp, topMarginDp = 12))

        if (task.isRecurring) {
            val recDesc = buildString {
                append("Repeats: ")
                append(RecurrenceEngine.describeRecurrence(task.recurrenceType, task.recurrenceInterval, task.weeklyMask))
                if (task.ruleEndDate != null) {
                    append(" until ${task.ruleEndDate.format(shortDateFmt)}")
                }
            }
            root.addView(makeMetaText(context, recDesc, theme.textSecondary, dp, topMarginDp = 6))
        }

        if (task.reminderMinutesBefore != null) {
            val lead = task.reminderMinutesBefore
            val remText = when (lead) {
                0 -> "Reminder: At start time"
                else -> "Reminder: $lead min before start"
            }
            root.addView(makeMetaText(context, remText, theme.textSecondary, dp, topMarginDp = 4))
        }

        if (task.notes.isNotBlank()) {
            root.addView(makeMetaText(context, task.notes, theme.textSecondary, dp, topMarginDp = 8))
        }

        // Reschedule chain tracker
        var dialogRef: AlertDialog? = null
        if (task.rescheduleCount > 0) {
            val badgeRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (10 * dp).toInt() }
            }
            badgeRow.addView(
                makeBadge(
                    context,
                    "Rescheduled ${task.rescheduleCount}×",
                    0xFFD97706.toInt(),
                    Color.WHITE,
                    dp
                )
            )
            root.addView(badgeRow)
        }

        task.previousOccurrenceId?.let { prevId ->
            repo.getRescheduleLinkByOccurrenceId(prevId)?.let { prev ->
                root.addView(makeLinkRow(context, "← Previous", prev, theme, dp) {
                    dialogRef?.dismiss()
                    onJumpToTask(prev.date, prev.ruleId)
                })
            }
        }

        if (task.status == TaskStatus.RESCHEDULED && task.nextRuleId != null) {
            repo.getRescheduleLinkByNextRuleId(task.nextRuleId)?.let { next ->
                root.addView(makeLinkRow(context, "→ Moved to", next, theme, dp) {
                    dialogRef?.dismiss()
                    onJumpToTask(next.date, next.ruleId)
                })
            }
        }

        // Divider
        root.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (1 * dp).toInt()
            ).apply { topMargin = (12 * dp).toInt(); bottomMargin = (10 * dp).toInt() }
            setBackgroundColor(theme.divider)
        })

        if (task.isLocked) {
            val lockMsg = if (task.status == TaskStatus.NOT_DONE) {
                "Status locked — this task was marked Not Done."
            } else {
                "Status locked — this task was rescheduled to a new slot."
            }
            root.addView(
                makeMetaText(
                    context,
                    lockMsg,
                    theme.textSecondary,
                    dp,
                    topMarginDp = 2
                )
            )
        } else {
            // Status buttons row (always available from task creation)
            val statusRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            if (task.status != TaskStatus.DONE) {
                statusRow.addView(makeActionButton(context, "Done", 0xFF16A34A.toInt(), Color.WHITE, dp) {
                    val res = repo.updateTaskStatus(task.ruleId, task.occurrenceDate, TaskStatus.DONE)
                    handleSimpleResult(context, res) {
                        dialogRef?.dismiss()
                        onChanged(true)
                    }
                })
            }
            if (task.status != TaskStatus.WONT_DO) {
                statusRow.addView(makeActionButton(context, "Won't Do", 0xFF64748B.toInt(), Color.WHITE, dp) {
                    val res = repo.updateTaskStatus(task.ruleId, task.occurrenceDate, TaskStatus.WONT_DO)
                    handleSimpleResult(context, res) {
                        dialogRef?.dismiss()
                        onChanged(true)
                    }
                })
            }
            if (task.status != TaskStatus.NOT_DONE) {
                statusRow.addView(makeActionButton(context, "Not Done", 0xFFDC2626.toInt(), Color.WHITE, dp) {
                    val res = repo.updateTaskStatus(task.ruleId, task.occurrenceDate, TaskStatus.NOT_DONE)
                    handleSimpleResult(context, res) {
                        dialogRef?.dismiss()
                        onChanged(true)
                    }
                })
            }
            if (task.status != TaskStatus.PENDING) {
                statusRow.addView(makeActionButton(context, "Pending", theme.accent, Color.WHITE, dp) {
                    val res = repo.updateTaskStatus(task.ruleId, task.occurrenceDate, TaskStatus.PENDING)
                    handleSimpleResult(context, res) {
                        dialogRef?.dismiss()
                        onChanged(true)
                    }
                })
            }
            root.addView(statusRow)

            // Reschedule / Edit / Delete row
            val secondaryRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (8 * dp).toInt() }
            }
            secondaryRow.addView(makeActionButton(context, "Reschedule", 0xFFD97706.toInt(), Color.WHITE, dp) {
                dialogRef?.dismiss()
                showRescheduleDialog(
                    context = context,
                    repo = repo,
                    task = task,
                    onSaved = {
                        onChanged(true)
                    },
                    onRequestReminderPermissions = onRequestReminderPermissions
                )
            })
            secondaryRow.addView(makeActionButton(context, "Edit", theme.surfaceAlt, theme.textPrimary, dp) {
                dialogRef?.dismiss()
                if (task.isRecurring) {
                    showRecurringScopeDialog(context, "Edit recurring task") { stopFromHere ->
                        showTaskEditorDialog(
                            context = context,
                            repo = repo,
                            initialDate = task.startDate,
                            initialStartMinute = task.startMinute,
                            existingTask = task,
                            editMode = if (stopFromHere) EditMode.REPLACE_SERIES else EditMode.SINGLE_OCCURRENCE,
                            onSaved = { onChanged(true) },
                            onRequestReminderPermissions = onRequestReminderPermissions
                        )
                    }
                } else {
                    showTaskEditorDialog(
                        context = context,
                        repo = repo,
                        initialDate = task.startDate,
                        initialStartMinute = task.startMinute,
                        existingTask = task,
                        editMode = EditMode.SINGLE_OCCURRENCE,
                        onSaved = { onChanged(true) },
                        onRequestReminderPermissions = onRequestReminderPermissions
                    )
                }
            })
            secondaryRow.addView(makeActionButton(context, "Delete", 0xFFDC2626.toInt(), Color.WHITE, dp) {
                dialogRef?.dismiss()
                if (task.isRecurring) {
                    showRecurringScopeDialog(context, "Delete recurring task") { stopFromHere ->
                        val res = if (stopFromHere) {
                            repo.stopSeriesFromDate(task.ruleId, task.occurrenceDate)
                        } else {
                            repo.deleteSingleOccurrence(task)
                        }
                        handleSimpleResult(context, res) { onChanged(true) }
                    }
                } else {
                    AlertDialog.Builder(context)
                        .setTitle("Delete task?")
                        .setMessage("Delete \"${task.title}\"?")
                        .setPositiveButton("Delete") { _, _ ->
                            val res = repo.deleteSingleOccurrence(task)
                            handleSimpleResult(context, res) { onChanged(true) }
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
            })
            root.addView(secondaryRow)
        }

        val scroll = ScrollView(context).apply { addView(root) }
        dialogRef = AlertDialog.Builder(context)
            .setView(scroll)
            .setPositiveButton("Close", null)
            .create()
        dialogRef.show()
    }

    private fun showRecurringScopeDialog(
        context: Context,
        title: String,
        onChoice: (stopFromDateOnward: Boolean) -> Unit
    ) {
        val options = arrayOf(
            "This occurrence only",
            "Stop series from this date onward"
        )
        AlertDialog.Builder(context)
            .setTitle(title)
            .setItems(options) { _, which ->
                onChoice(which == 1)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    enum class EditMode { CREATE, SINGLE_OCCURRENCE, REPLACE_SERIES }

    fun showTaskEditorDialog(
        context: Context,
        repo: TaskRepository,
        initialDate: LocalDate,
        initialStartMinute: Int,
        existingTask: TaskInstance? = null,
        editMode: EditMode = EditMode.CREATE,
        onSaved: () -> Unit,
        onRequestReminderPermissions: () -> Unit
    ) {
        val dp = context.resources.displayMetrics.density
        val theme = ThemeColors(context)

        var startDate: LocalDate = existingTask?.startDate ?: initialDate
        var startMinute: Int = existingTask?.startMinute ?: initialStartMinute.coerceIn(0, 1439)
        val initialEndDt = existingTask?.endDateTime ?: LocalDateTime.of(
            startDate,
            LocalTime.of(startMinute / 60, startMinute % 60)
        ).plusMinutes(60)
        var endDate: LocalDate = initialEndDt.toLocalDate()
        var endMinute: Int = initialEndDt.hour * 60 + initialEndDt.minute
        var selectedColor: Int = existingTask?.colorIndex ?: 10
        var selectedRecurrence: RecurrenceType = when (editMode) {
            EditMode.SINGLE_OCCURRENCE -> if (existingTask?.isRecurring == true) RecurrenceType.NONE else (existingTask?.recurrenceType ?: RecurrenceType.NONE)
            else -> existingTask?.recurrenceType ?: RecurrenceType.NONE
        }
        var weeklyMask: Int = existingTask?.weeklyMask ?: RecurrenceEngine.dayBit(startDate.dayOfWeek)
        var repeatEndDate: LocalDate? = existingTask?.ruleEndDate

        val showRecurrenceSection = !(editMode == EditMode.SINGLE_OCCURRENCE && existingTask?.isRecurring == true)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (16 * dp).toInt()
            setPadding(pad, (12 * dp).toInt(), pad, (8 * dp).toInt())
        }

        val errorBanner = TextView(context).apply {
            visibility = View.GONE
            setTextColor(Color.WHITE)
            textSize = 12.5f
            val p = (10 * dp).toInt()
            setPadding(p, p, p, p)
            background = GradientDrawable().apply {
                setColor(0xFFDC2626.toInt())
                cornerRadius = 8f * dp
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * dp).toInt() }
        }
        root.addView(errorBanner)

        val titleEt = EditText(context).apply {
            hint = "Task title"
            setText(existingTask?.title ?: "")
            setSingleLine(true)
        }
        root.addView(titleEt)

        val notesEt = EditText(context).apply {
            hint = "Notes (optional)"
            setText(existingTask?.notes ?: "")
            minLines = 1
            maxLines = 3
        }
        root.addView(notesEt)

        // Start & End datetime pickers (supports spanning over midnight)
        root.addView(makeSectionLabel(context, "Schedule (can span midnight)", theme, dp))

        val durationTv = TextView(context).apply {
            textSize = 12f
            setTextColor(theme.accent)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (4 * dp).toInt() }
        }

        val startDateBtn = makePickerButton(context, theme, dp)
        val startTimeBtn = makePickerButton(context, theme, dp)
        val endDateBtn = makePickerButton(context, theme, dp)
        val endTimeBtn = makePickerButton(context, theme, dp)

        fun refreshDateTimeButtons() {
            startDateBtn.text = startDate.format(shortDateFmt)
            startTimeBtn.text = RecurrenceEngine.formatMinutes(startMinute)
            endDateBtn.text = endDate.format(shortDateFmt)
            endTimeBtn.text = RecurrenceEngine.formatMinutes(endMinute)
            val sDt = LocalDateTime.of(startDate, LocalTime.of(startMinute / 60, startMinute % 60))
            val eDt = LocalDateTime.of(endDate, LocalTime.of(endMinute / 60, endMinute % 60))
            val mins = Duration.between(sDt, eDt).toMinutes()
            durationTv.text = when {
                mins <= 0 -> "End must be after start"
                endDate.isAfter(startDate) -> "Duration: ${RecurrenceEngine.formatDuration(mins.toInt())} (spans midnight)"
                else -> "Duration: ${RecurrenceEngine.formatDuration(mins.toInt())}"
            }
            durationTv.setTextColor(if (mins <= 0) 0xFFDC2626.toInt() else theme.accent)
        }

        startDateBtn.setOnClickListener {
            DatePickerDialog(context, { _, y, m, d ->
                val newStart = LocalDate.of(y, m + 1, d)
                val shift = java.time.temporal.ChronoUnit.DAYS.between(startDate, newStart)
                startDate = newStart
                endDate = endDate.plusDays(shift)
                refreshDateTimeButtons()
            }, startDate.year, startDate.monthValue - 1, startDate.dayOfMonth).show()
        }
        startTimeBtn.setOnClickListener {
            TimePickerDialog(context, { _, h, min ->
                val prevStartDt = LocalDateTime.of(startDate, LocalTime.of(startMinute / 60, startMinute % 60))
                val prevEndDt = LocalDateTime.of(endDate, LocalTime.of(endMinute / 60, endMinute % 60))
                val prevDur = Duration.between(prevStartDt, prevEndDt).toMinutes().coerceAtLeast(30)
                startMinute = h * 60 + min
                val newEndDt = LocalDateTime.of(startDate, LocalTime.of(h, min)).plusMinutes(prevDur)
                endDate = newEndDt.toLocalDate()
                endMinute = newEndDt.hour * 60 + newEndDt.minute
                refreshDateTimeButtons()
            }, startMinute / 60, startMinute % 60, false).show()
        }
        endDateBtn.setOnClickListener {
            DatePickerDialog(context, { _, y, m, d ->
                endDate = LocalDate.of(y, m + 1, d)
                refreshDateTimeButtons()
            }, endDate.year, endDate.monthValue - 1, endDate.dayOfMonth).show()
        }
        endTimeBtn.setOnClickListener {
            TimePickerDialog(context, { _, h, min ->
                endMinute = h * 60 + min
                refreshDateTimeButtons()
            }, endMinute / 60, endMinute % 60, false).show()
        }

        root.addView(makeLabeledPairRow(context, "Start", startDateBtn, startTimeBtn, theme, dp))
        root.addView(makeLabeledPairRow(context, "End", endDateBtn, endTimeBtn, theme, dp))
        root.addView(durationTv)
        refreshDateTimeButtons()

        // 16-color swatch picker (no labels)
        root.addView(makeSectionLabel(context, "Color (16 choices)", theme, dp))
        val paletteView = ColorPaletteView(context, selectedColor) { idx ->
            selectedColor = idx
        }
        root.addView(paletteView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        // Reminder section (custom minutes before task)
        root.addView(makeSectionLabel(context, "Notification reminder", theme, dp))
        val remCb = CheckBox(context).apply {
            text = "Send notification before task"
            isChecked = existingTask?.reminderMinutesBefore != null
            setTextColor(theme.textPrimary)
        }
        val remContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (remCb.isChecked) View.VISIBLE else View.GONE
        }
        val remInput = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = "Minutes before start (e.g. 15)"
            setText((existingTask?.reminderMinutesBefore ?: 15).toString())
        }
        val presetRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (4 * dp).toInt() }
        }
        for (preset in listOf(0, 5, 10, 15, 30, 60)) {
            val chip = TextView(context).apply {
                text = if (preset == 0) "0m" else if (preset == 60) "1h" else "${preset}m"
                textSize = 11.5f
                gravity = Gravity.CENTER
                setTextColor(theme.textPrimary)
                val hp = (8 * dp).toInt()
                val vp = (5 * dp).toInt()
                setPadding(hp, vp, hp, vp)
                background = GradientDrawable().apply {
                    setColor(theme.surfaceAlt)
                    cornerRadius = 6f * dp
                }
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = (4 * dp).toInt()
                }
                setOnClickListener { remInput.setText(preset.toString()) }
            }
            presetRow.addView(chip)
        }
        remContainer.addView(remInput)
        remContainer.addView(presetRow)
        remCb.setOnCheckedChangeListener { _, isChecked ->
            remContainer.visibility = if (isChecked) View.VISIBLE else View.GONE
        }
        root.addView(remCb)
        root.addView(remContainer)

        // Recurrence section
        val intervalEt = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = "Every N days"
            setText((existingTask?.recurrenceInterval ?: 2).coerceAtLeast(1).toString())
        }
        val weeklyRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (6 * dp).toInt() }
        }
        val dayLabels = listOf("M", "T", "W", "T", "F", "S", "S")
        val dayButtons = ArrayList<TextView>()
        for (i in 0..6) {
            val bit = 1 shl i
            val btn = TextView(context).apply {
                text = dayLabels[i]
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                val vp = (8 * dp).toInt()
                setPadding(0, vp, 0, vp)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = if (i < 6) (4 * dp).toInt() else 0
                }
                setOnClickListener {
                    weeklyMask = weeklyMask xor bit
                    updateDayChipStyle(this, (weeklyMask and bit) != 0, theme, dp)
                }
            }
            updateDayChipStyle(btn, (weeklyMask and bit) != 0, theme, dp)
            dayButtons.add(btn)
            weeklyRow.addView(btn)
        }

        val endDateRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (6 * dp).toInt() }
        }
        val repeatEndBtn = makePickerButton(context, theme, dp).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            text = repeatEndDate?.let { "Until ${it.format(shortDateFmt)}" } ?: "No end date"
        }
        val clearEndBtn = Button(context).apply {
            text = "Clear"
            textSize = 11f
            visibility = if (repeatEndDate != null) View.VISIBLE else View.GONE
        }
        repeatEndBtn.setOnClickListener {
            val base = repeatEndDate ?: startDate.plusMonths(1)
            DatePickerDialog(context, { _, y, m, d ->
                repeatEndDate = LocalDate.of(y, m + 1, d)
                repeatEndBtn.text = "Until ${repeatEndDate!!.format(shortDateFmt)}"
                clearEndBtn.visibility = View.VISIBLE
            }, base.year, base.monthValue - 1, base.dayOfMonth).show()
        }
        clearEndBtn.setOnClickListener {
            repeatEndDate = null
            repeatEndBtn.text = "No end date"
            clearEndBtn.visibility = View.GONE
        }
        endDateRow.addView(repeatEndBtn)
        endDateRow.addView(clearEndBtn)

        if (showRecurrenceSection) {
            root.addView(makeSectionLabel(context, "Repeat", theme, dp))
            val recTypes = RecurrenceType.values()
            val spinner = Spinner(context).apply {
                adapter = ArrayAdapter(
                    context,
                    android.R.layout.simple_spinner_dropdown_item,
                    recTypes.map { it.label }
                )
                setSelection(recTypes.indexOf(selectedRecurrence).coerceAtLeast(0))
            }
            root.addView(spinner)
            root.addView(weeklyRow)
            root.addView(intervalEt)
            root.addView(endDateRow)

            fun updateRecVisibility() {
                weeklyRow.visibility = if (selectedRecurrence == RecurrenceType.WEEKLY) View.VISIBLE else View.GONE
                intervalEt.visibility = if (selectedRecurrence == RecurrenceType.EVERY_N_DAYS) View.VISIBLE else View.GONE
                endDateRow.visibility = if (selectedRecurrence != RecurrenceType.NONE) View.VISIBLE else View.GONE
            }
            spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    selectedRecurrence = recTypes[position]
                    updateRecVisibility()
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
            updateRecVisibility()
        }

        val dialogTitle = when (editMode) {
            EditMode.CREATE -> "New Task"
            EditMode.SINGLE_OCCURRENCE -> "Edit Task"
            EditMode.REPLACE_SERIES -> "Edit Series From Date"
        }

        val scroll = ScrollView(context).apply { addView(root) }
        val dialog = AlertDialog.Builder(context)
            .setTitle(dialogTitle)
            .setView(scroll)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val sDt = LocalDateTime.of(startDate, LocalTime.of(startMinute / 60, startMinute % 60))
                val eDt = LocalDateTime.of(endDate, LocalTime.of(endMinute / 60, endMinute % 60))
                val durationMins = Duration.between(sDt, eDt).toMinutes().toInt()
                if (durationMins <= 0) {
                    showError(errorBanner, "End time must be after start time.")
                    return@setOnClickListener
                }
                val remMins: Int? = if (remCb.isChecked) {
                    val parsed = remInput.text.toString().trim().toIntOrNull()
                    if (parsed == null || parsed < 0) {
                        showError(errorBanner, "Enter a valid non-negative number of minutes for the reminder.")
                        return@setOnClickListener
                    }
                    parsed
                } else {
                    null
                }
                val interval = intervalEt.text.toString().trim().toIntOrNull() ?: 1
                val draft = TaskDraft(
                    title = titleEt.text.toString(),
                    notes = notesEt.text.toString(),
                    startDate = startDate,
                    startMinute = startMinute,
                    durationMinutes = durationMins,
                    colorIndex = selectedColor,
                    reminderMinutesBefore = remMins,
                    recurrenceType = selectedRecurrence,
                    recurrenceInterval = interval,
                    weeklyMask = weeklyMask,
                    endDate = if (selectedRecurrence == RecurrenceType.NONE) null else repeatEndDate
                )

                val result: SaveResult<*> = when (editMode) {
                    EditMode.CREATE -> repo.createTask(draft)
                    EditMode.SINGLE_OCCURRENCE -> repo.editSingleOccurrence(existingTask!!, draft)
                    EditMode.REPLACE_SERIES -> repo.replaceSeriesFromDate(
                        existingTask!!.ruleId,
                        existingTask.occurrenceDate,
                        draft
                    )
                }

                when (result) {
                    is SaveResult.Success -> {
                        if (remMins != null) onRequestReminderPermissions()
                        dialog.dismiss()
                        onSaved()
                    }
                    is SaveResult.Conflict -> {
                        val c = result.info
                        showError(
                            errorBanner,
                            "Overlaps pending task \"${c.conflictingTitle}\" on ${c.conflictingDate.format(shortDateFmt)} at ${RecurrenceEngine.formatMinutes(c.conflictingStartMinute)} (${RecurrenceEngine.formatDuration(c.conflictingDurationMinutes)})."
                        )
                    }
                    is SaveResult.Error -> showError(errorBanner, result.message)
                }
            }
        }
        dialog.show()
    }

    private fun showRescheduleDialog(
        context: Context,
        repo: TaskRepository,
        task: TaskInstance,
        onSaved: () -> Unit,
        onRequestReminderPermissions: () -> Unit
    ) {
        val dp = context.resources.displayMetrics.density
        val theme = ThemeColors(context)

        var newStartDate = maxOf(task.startDate, LocalDate.now())
        var newStartMinute = task.startMinute
        var newEndDt = LocalDateTime.of(
            newStartDate,
            LocalTime.of(newStartMinute / 60, newStartMinute % 60)
        ).plusMinutes(task.durationMinutes.toLong())
        var newEndDate = newEndDt.toLocalDate()
        var newEndMinute = newEndDt.hour * 60 + newEndDt.minute
        var selectedColor = task.colorIndex

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (16 * dp).toInt()
            setPadding(pad, (12 * dp).toInt(), pad, (8 * dp).toInt())
        }

        val errorBanner = TextView(context).apply {
            visibility = View.GONE
            setTextColor(Color.WHITE)
            textSize = 12.5f
            val p = (10 * dp).toInt()
            setPadding(p, p, p, p)
            background = GradientDrawable().apply {
                setColor(0xFFDC2626.toInt())
                cornerRadius = 8f * dp
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * dp).toInt() }
        }
        root.addView(errorBanner)

        root.addView(
            makeMetaText(
                context,
                "Original slot will be locked as Rescheduled. New task will be reschedule #${task.rescheduleCount + 1}.",
                theme.textSecondary,
                dp,
                topMarginDp = 0
            )
        )

        val startDateBtn = makePickerButton(context, theme, dp)
        val startTimeBtn = makePickerButton(context, theme, dp)
        val endDateBtn = makePickerButton(context, theme, dp)
        val endTimeBtn = makePickerButton(context, theme, dp)
        val durationTv = TextView(context).apply {
            textSize = 12f
            setTextColor(theme.accent)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (4 * dp).toInt() }
        }

        fun refresh() {
            startDateBtn.text = newStartDate.format(shortDateFmt)
            startTimeBtn.text = RecurrenceEngine.formatMinutes(newStartMinute)
            endDateBtn.text = newEndDate.format(shortDateFmt)
            endTimeBtn.text = RecurrenceEngine.formatMinutes(newEndMinute)
            val sDt = LocalDateTime.of(newStartDate, LocalTime.of(newStartMinute / 60, newStartMinute % 60))
            val eDt = LocalDateTime.of(newEndDate, LocalTime.of(newEndMinute / 60, newEndMinute % 60))
            val mins = Duration.between(sDt, eDt).toMinutes()
            durationTv.text = if (mins <= 0) "End must be after start" else "Duration: ${RecurrenceEngine.formatDuration(mins.toInt())}"
            durationTv.setTextColor(if (mins <= 0) 0xFFDC2626.toInt() else theme.accent)
        }

        startDateBtn.setOnClickListener {
            DatePickerDialog(context, { _, y, m, d ->
                val chosen = LocalDate.of(y, m + 1, d)
                val shift = java.time.temporal.ChronoUnit.DAYS.between(newStartDate, chosen)
                newStartDate = chosen
                newEndDate = newEndDate.plusDays(shift)
                refresh()
            }, newStartDate.year, newStartDate.monthValue - 1, newStartDate.dayOfMonth).show()
        }
        startTimeBtn.setOnClickListener {
            TimePickerDialog(context, { _, h, min ->
                val prevS = LocalDateTime.of(newStartDate, LocalTime.of(newStartMinute / 60, newStartMinute % 60))
                val prevE = LocalDateTime.of(newEndDate, LocalTime.of(newEndMinute / 60, newEndMinute % 60))
                val prevDur = Duration.between(prevS, prevE).toMinutes().coerceAtLeast(30)
                newStartMinute = h * 60 + min
                val moved = LocalDateTime.of(newStartDate, LocalTime.of(h, min)).plusMinutes(prevDur)
                newEndDate = moved.toLocalDate()
                newEndMinute = moved.hour * 60 + moved.minute
                refresh()
            }, newStartMinute / 60, newStartMinute % 60, false).show()
        }
        endDateBtn.setOnClickListener {
            DatePickerDialog(context, { _, y, m, d ->
                newEndDate = LocalDate.of(y, m + 1, d)
                refresh()
            }, newEndDate.year, newEndDate.monthValue - 1, newEndDate.dayOfMonth).show()
        }
        endTimeBtn.setOnClickListener {
            TimePickerDialog(context, { _, h, min ->
                newEndMinute = h * 60 + min
                refresh()
            }, newEndMinute / 60, newEndMinute % 60, false).show()
        }

        root.addView(makeSectionLabel(context, "New schedule", theme, dp))
        root.addView(makeLabeledPairRow(context, "Start", startDateBtn, startTimeBtn, theme, dp))
        root.addView(makeLabeledPairRow(context, "End", endDateBtn, endTimeBtn, theme, dp))
        root.addView(durationTv)
        refresh()

        root.addView(makeSectionLabel(context, "Color (16 choices)", theme, dp))
        root.addView(ColorPaletteView(context, selectedColor) { selectedColor = it })

        val remCb = CheckBox(context).apply {
            text = "Reminder (minutes before start)"
            isChecked = task.reminderMinutesBefore != null
            setTextColor(theme.textPrimary)
        }
        val remEt = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText((task.reminderMinutesBefore ?: 15).toString())
            visibility = if (remCb.isChecked) View.VISIBLE else View.GONE
        }
        remCb.setOnCheckedChangeListener { _, checked ->
            remEt.visibility = if (checked) View.VISIBLE else View.GONE
        }
        root.addView(remCb)
        root.addView(remEt)

        val scroll = ScrollView(context).apply { addView(root) }
        val dialog = AlertDialog.Builder(context)
            .setTitle("Reschedule \"${task.title}\"")
            .setView(scroll)
            .setPositiveButton("Reschedule", null)
            .setNegativeButton("Cancel", null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val sDt = LocalDateTime.of(newStartDate, LocalTime.of(newStartMinute / 60, newStartMinute % 60))
                val eDt = LocalDateTime.of(newEndDate, LocalTime.of(newEndMinute / 60, newEndMinute % 60))
                val dur = Duration.between(sDt, eDt).toMinutes().toInt()
                if (dur <= 0) {
                    showError(errorBanner, "End time must be after start time.")
                    return@setOnClickListener
                }
                val remMins: Int? = if (remCb.isChecked) {
                    val v = remEt.text.toString().trim().toIntOrNull()
                    if (v == null || v < 0) {
                        showError(errorBanner, "Enter a valid non-negative number of minutes.")
                        return@setOnClickListener
                    }
                    v
                } else {
                    null
                }
                when (val res = repo.rescheduleOccurrence(task, newStartDate, newStartMinute, dur, selectedColor, remMins)) {
                    is SaveResult.Success -> {
                        if (remMins != null) onRequestReminderPermissions()
                        dialog.dismiss()
                        onSaved()
                    }
                    is SaveResult.Conflict -> {
                        val c = res.info
                        showError(
                            errorBanner,
                            "Overlaps pending task \"${c.conflictingTitle}\" on ${c.conflictingDate.format(shortDateFmt)} at ${RecurrenceEngine.formatMinutes(c.conflictingStartMinute)}."
                        )
                    }
                    is SaveResult.Error -> showError(errorBanner, res.message)
                }
            }
        }
        dialog.show()
    }

    // --- UI helper builders ---

    private fun handleSimpleResult(context: Context, result: SaveResult<*>, onOk: () -> Unit) {
        when (result) {
            is SaveResult.Success -> onOk()
            is SaveResult.Conflict -> Toast.makeText(
                context,
                "Overlaps \"${result.info.conflictingTitle}\"",
                Toast.LENGTH_LONG
            ).show()
            is SaveResult.Error -> Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
        }
    }

    private fun showError(banner: TextView, msg: String) {
        banner.text = msg
        banner.visibility = View.VISIBLE
    }

    private fun statusColor(status: TaskStatus, theme: ThemeColors): Int = when (status) {
        TaskStatus.PENDING -> theme.accent
        TaskStatus.DONE -> 0xFF16A34A.toInt()
        TaskStatus.WONT_DO -> 0xFF64748B.toInt()
        TaskStatus.NOT_DONE -> 0xFFDC2626.toInt()
        TaskStatus.RESCHEDULED -> 0xFFD97706.toInt()
    }

    private fun makeBadge(context: Context, text: String, bg: Int, fg: Int, dp: Float): TextView =
        TextView(context).apply {
            this.text = text
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(fg)
            setPadding((8 * dp).toInt(), (3 * dp).toInt(), (8 * dp).toInt(), (3 * dp).toInt())
            background = GradientDrawable().apply {
                setColor(bg)
                cornerRadius = 12f * dp
            }
        }

    private fun makeMetaText(context: Context, text: String, color: Int, dp: Float, topMarginDp: Int): TextView =
        TextView(context).apply {
            this.text = text
            textSize = 13.5f
            setTextColor(color)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (topMarginDp * dp).toInt() }
        }

    private fun makeLinkRow(
        context: Context,
        prefix: String,
        info: RescheduleLinkInfo,
        theme: ThemeColors,
        dp: Float,
        onClick: () -> Unit
    ): TextView = TextView(context).apply {
        text = "$prefix: ${info.title} • ${info.date.format(shortDateFmt)} ${RecurrenceEngine.formatMinutes(info.startMinute)}"
        textSize = 12.5f
        setTextColor(theme.accent)
        val p = (9 * dp).toInt()
        setPadding(p, p, p, p)
        background = GradientDrawable().apply {
            setColor(theme.surfaceAlt)
            cornerRadius = 8f * dp
        }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = (8 * dp).toInt() }
        setOnClickListener { onClick() }
    }

    private fun makeActionButton(
        context: Context,
        label: String,
        bgColor: Int,
        fgColor: Int,
        dp: Float,
        onClick: () -> Unit
    ): TextView = TextView(context).apply {
        text = label
        textSize = 13f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(fgColor)
        setPadding((8 * dp).toInt(), (10 * dp).toInt(), (8 * dp).toInt(), (10 * dp).toInt())
        background = GradientDrawable().apply {
            setColor(bgColor)
            cornerRadius = 8f * dp
        }
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = (3 * dp).toInt()
            marginEnd = (3 * dp).toInt()
        }
        setOnClickListener { onClick() }
    }

    private fun makeSectionLabel(context: Context, label: String, theme: ThemeColors, dp: Float): TextView =
        TextView(context).apply {
            text = label
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(theme.textSecondary)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (12 * dp).toInt()
                bottomMargin = (4 * dp).toInt()
            }
        }

    private fun makePickerButton(context: Context, theme: ThemeColors, dp: Float): TextView =
        TextView(context).apply {
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(theme.textPrimary)
            val hp = (10 * dp).toInt()
            val vp = (9 * dp).toInt()
            setPadding(hp, vp, hp, vp)
            background = GradientDrawable().apply {
                setColor(theme.surfaceAlt)
                cornerRadius = 8f * dp
            }
        }

    private fun makeLabeledPairRow(
        context: Context,
        label: String,
        dateBtn: TextView,
        timeBtn: TextView,
        theme: ThemeColors,
        dp: Float
    ): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = (5 * dp).toInt() }
        addView(TextView(context).apply {
            text = label
            textSize = 12.5f
            setTextColor(theme.textSecondary)
            layoutParams = LinearLayout.LayoutParams((42 * dp).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        })
        addView(dateBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f).apply {
            marginEnd = (6 * dp).toInt()
        })
        addView(timeBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }

    private fun updateDayChipStyle(tv: TextView, selected: Boolean, theme: ThemeColors, dp: Float) {
        tv.setTextColor(if (selected) Color.WHITE else theme.textPrimary)
        tv.background = GradientDrawable().apply {
            setColor(if (selected) theme.accent else theme.surfaceAlt)
            cornerRadius = 6f * dp
        }
    }
}
