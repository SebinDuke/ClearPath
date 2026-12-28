package com.local.clearpath.ui

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.local.clearpath.data.ClearPathPalette
import com.local.clearpath.data.PeriodSummary
import com.local.clearpath.data.RecurrenceEngine
import com.local.clearpath.data.TaskInstance
import com.local.clearpath.data.TaskRepository
import com.local.clearpath.data.TaskStatus
import com.local.clearpath.reminder.ReminderScheduler
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters

class MainActivity : Activity() {

    private enum class ViewMode { DAY, WEEK, MONTH }

    private lateinit var repo: TaskRepository
    private lateinit var theme: ThemeColors

    private var viewMode: ViewMode = ViewMode.DAY
    private var selectedDate: LocalDate = LocalDate.now()

    private lateinit var periodTitleTv: TextView
    private lateinit var tabDay: TextView
    private lateinit var tabWeek: TextView
    private lateinit var tabMonth: TextView

    private var lastSummary: PeriodSummary = PeriodSummary(0, 0, 0, 0, 0, 0)
    private lateinit var statTotalVal: TextView
    private lateinit var statCompletedVal: TextView
    private lateinit var statNotDoneVal: TextView
    private lateinit var statRescheduledVal: TextView
    private lateinit var statPercentVal: TextView

    private lateinit var contentContainer: FrameLayout
    private lateinit var dayScroll: ScrollView
    private lateinit var dayTimelineView: DayTimelineView

    private lateinit var weekContainer: LinearLayout
    private lateinit var weekHeaderRow: LinearLayout
    private lateinit var weekScroll: ScrollView
    private lateinit var weekTimelineView: WeekTimelineView

    private lateinit var monthContainer: LinearLayout
    private lateinit var monthGridView: MonthGridView
    private lateinit var monthDayHeaderTv: TextView
    private lateinit var monthDayTasksList: LinearLayout

    private val dayTitleFmt = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy")
    private val weekRangeFmt = DateTimeFormatter.ofPattern("MMM d")
    private val monthTitleFmt = DateTimeFormatter.ofPattern("MMMM yyyy")
    private val shortDayLetters = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

    private var dp = 1f
    private var hasAutoScrolledDay = false
    private var hasAutoScrolledWeek = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dp = resources.displayMetrics.density
        repo = TaskRepository(this)
        theme = ThemeColors(this)
        ReminderScheduler.ensureChannel(this)

        handleOpenIntent(intent)
        val root = buildRootLayout()
        setContentView(root)
        root.requestApplyInsets()
        renderCurrentView()
        ReminderScheduler.syncUpcomingReminders(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleOpenIntent(intent)
        renderCurrentView()
    }

    private fun handleOpenIntent(intent: Intent?) {
        val dateStr = intent?.getStringExtra(EXTRA_OPEN_DATE) ?: return
        runCatching {
            selectedDate = LocalDate.parse(dateStr)
            viewMode = ViewMode.DAY
        }
    }

    private fun buildRootLayout(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(theme.bg)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // Top app bar
        val topBarPadH = (14 * dp).toInt()
        val topBarPadTop = (10 * dp).toInt()
        val topBarPadBottom = (8 * dp).toInt()
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(theme.surface)
            setPadding(topBarPadH, topBarPadTop, topBarPadH, topBarPadBottom)
        }
        val appTitle = TextView(this).apply {
            text = "ClearPath"
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(theme.textPrimary)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val todayBtn = TextView(this).apply {
            text = "Today"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(theme.accent)
            setPadding((12 * dp).toInt(), (6 * dp).toInt(), (12 * dp).toInt(), (6 * dp).toInt())
            background = GradientDrawable().apply {
                setColor(TimelineLayoutHelper.withAlpha(theme.accent, 26))
                cornerRadius = 14f * dp
            }
            setOnClickListener {
                selectedDate = LocalDate.now()
                hasAutoScrolledDay = false
                hasAutoScrolledWeek = false
                renderCurrentView()
            }
        }
        val addBtn = TextView(this).apply {
            text = "+"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            val size = (36 * dp).toInt()
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                marginStart = (10 * dp).toInt()
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(theme.accent)
            }
            setOnClickListener {
                val nowHour = (LocalTime.now().hour * 60).coerceIn(0, 1380)
                openNewTaskDialog(selectedDate, nowHour)
            }
        }
        topBar.addView(appTitle)
        topBar.addView(todayBtn)
        topBar.addView(addBtn)
        root.addView(topBar)

        // Period navigation row
        val navBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(theme.surface)
            setPadding((8 * dp).toInt(), (2 * dp).toInt(), (8 * dp).toInt(), (6 * dp).toInt())
        }
        val prevBtn = makeNavArrow("‹") { shiftPeriod(-1) }
        val nextBtn = makeNavArrow("›") { shiftPeriod(1) }
        periodTitleTv = TextView(this).apply {
            textSize = 15.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(theme.textPrimary)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        navBar.addView(prevBtn)
        navBar.addView(periodTitleTv)
        navBar.addView(nextBtn)
        root.addView(navBar)

        // View mode segmented tabs (Day / Week / Month)
        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(theme.surface)
            setPadding((14 * dp).toInt(), 0, (14 * dp).toInt(), (8 * dp).toInt())
        }
        val tabShell = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            val p = (3 * dp).toInt()
            setPadding(p, p, p, p)
            background = GradientDrawable().apply {
                setColor(theme.surfaceAlt)
                cornerRadius = 10f * dp
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        tabDay = makeTabButton("Day") { viewMode = ViewMode.DAY; renderCurrentView() }
        tabWeek = makeTabButton("Week") { viewMode = ViewMode.WEEK; renderCurrentView() }
        tabMonth = makeTabButton("Month") { viewMode = ViewMode.MONTH; renderCurrentView() }
        tabShell.addView(tabDay)
        tabShell.addView(tabWeek)
        tabShell.addView(tabMonth)
        tabBar.addView(tabShell)
        root.addView(tabBar)

        // 5-Metric Summary Card (Tasks, Done*, Not Done, Resched., Done %)
        val summaryCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(theme.surface)
            setPadding((6 * dp).toInt(), (8 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt())
            setOnClickListener {
                val s = lastSummary
                val msg = buildString {
                    appendLine("Total tasks: ${s.totalTasks}")
                    appendLine("Completed (Done + Won't Do): ${s.completedCount}")
                    appendLine("  • Done: ${s.doneCount}")
                    appendLine("  • Won't Do: ${s.wontDoCount}")
                    appendLine("Not Done: ${s.notDoneCount}")
                    appendLine("Rescheduled: ${s.rescheduledCount}")
                    appendLine("Pending: ${s.pendingCount}")
                    append("Completed %: ${s.completedPercent}%")
                }
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Summary breakdown")
                    .setMessage(msg)
                    .setPositiveButton("OK", null)
                    .show()
            }
        }
        val (c1, v1) = makeStatCell("Tasks")
        val (c2, v2) = makeStatCell("Done*")
        val (c3, v3) = makeStatCell("Not Done")
        val (c4, v4) = makeStatCell("Resched.")
        val (c5, v5) = makeStatCell("Done %")
        statTotalVal = v1
        statCompletedVal = v2
        statNotDoneVal = v3
        statRescheduledVal = v4
        statPercentVal = v5
        summaryCard.addView(c1)
        summaryCard.addView(c2)
        summaryCard.addView(c3)
        summaryCard.addView(c4)
        summaryCard.addView(c5)
        root.addView(summaryCard)

        // Hairline divider
        root.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (1 * dp).toInt()
            )
            setBackgroundColor(theme.divider)
        })

        // Main content container holding Day, Week, and Month views
        contentContainer = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        // Day View
        dayTimelineView = DayTimelineView(
            context = this,
            onTaskClick = { openTaskDetails(it) },
            onEmptySlotClick = { d, min -> openNewTaskDialog(d, min) }
        )
        dayScroll = ScrollView(this).apply {
            isFillViewport = true
            addView(dayTimelineView, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        contentContainer.addView(dayScroll)

        // Week View (pinned Mon–Sun header + scrollable 7-col grid)
        weekContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        weekHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(theme.surface)
            setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
        }
        weekTimelineView = WeekTimelineView(
            context = this,
            onTaskClick = { openTaskDetails(it) },
            onEmptySlotClick = { d, min -> openNewTaskDialog(d, min) }
        )
        weekScroll = ScrollView(this).apply {
            isFillViewport = true
            addView(weekTimelineView, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        weekContainer.addView(weekHeaderRow)
        weekContainer.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (1 * dp).toInt()
            )
            setBackgroundColor(theme.divider)
        })
        weekContainer.addView(weekScroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            1f
        ))
        contentContainer.addView(weekContainer)

        // Month View (7-col grid + selected day task list below)
        monthContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        monthGridView = MonthGridView(this) { tappedDate ->
            selectedDate = tappedDate
            renderMonthDayList()
        }
        monthContainer.addView(monthGridView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        monthContainer.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (1 * dp).toInt()
            )
            setBackgroundColor(theme.divider)
        })
        val monthDayBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(theme.surface)
            setPadding((14 * dp).toInt(), (8 * dp).toInt(), (14 * dp).toInt(), (8 * dp).toInt())
        }
        monthDayHeaderTv = TextView(this).apply {
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(theme.textPrimary)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val openDayBtn = TextView(this).apply {
            text = "Open Day"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(theme.accent)
            setOnClickListener {
                viewMode = ViewMode.DAY
                renderCurrentView()
            }
        }
        monthDayBar.addView(monthDayHeaderTv)
        monthDayBar.addView(openDayBtn)
        monthContainer.addView(monthDayBar)

        val monthListScroll = ScrollView(this)
        monthDayTasksList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (12 * dp).toInt()
            setPadding(p, (6 * dp).toInt(), p, (20 * dp).toInt())
        }
        monthListScroll.addView(monthDayTasksList)
        monthContainer.addView(monthListScroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            1f
        ))
        contentContainer.addView(monthContainer)

        root.addView(contentContainer)
        root.setOnApplyWindowInsetsListener { _, insets ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val barInsets = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                )
                topBar.setPadding(
                    topBarPadH,
                    topBarPadTop + barInsets.top,
                    topBarPadH,
                    topBarPadBottom
                )
                root.setPadding(barInsets.left, 0, barInsets.right, barInsets.bottom)
            } else {
                @Suppress("DEPRECATION")
                val left = insets.systemWindowInsetLeft
                @Suppress("DEPRECATION")
                val top = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                val right = insets.systemWindowInsetRight
                @Suppress("DEPRECATION")
                val bottom = insets.systemWindowInsetBottom
                topBar.setPadding(topBarPadH, topBarPadTop + top, topBarPadH, topBarPadBottom)
                root.setPadding(left, 0, right, bottom)
            }
            insets
        }
        return root
    }

    private fun renderCurrentView() {
        updateTabStyles()
        dayScroll.visibility = if (viewMode == ViewMode.DAY) View.VISIBLE else View.GONE
        weekContainer.visibility = if (viewMode == ViewMode.WEEK) View.VISIBLE else View.GONE
        monthContainer.visibility = if (viewMode == ViewMode.MONTH) View.VISIBLE else View.GONE

        when (viewMode) {
            ViewMode.DAY -> renderDayView()
            ViewMode.WEEK -> renderWeekView()
            ViewMode.MONTH -> renderMonthView()
        }
    }

    private fun renderDayView() {
        periodTitleTv.text = selectedDate.format(dayTitleFmt)
        val summary = repo.getSummaryForRange(selectedDate, selectedDate)
        bindSummary(summary)

        val slicesByDay = repo.getSlicesByDay(selectedDate, selectedDate)
        dayTimelineView.setData(selectedDate, slicesByDay[selectedDate] ?: emptyList())

        if (!hasAutoScrolledDay) {
            hasAutoScrolledDay = true
            dayScroll.post {
                val targetMin = ((LocalTime.now().hour - 1).coerceAtLeast(0)) * 60
                dayScroll.scrollTo(0, dayTimelineView.getYForMinute(targetMin))
            }
        }
    }

    private fun renderWeekView() {
        val weekStart = selectedDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val weekEnd = weekStart.plusDays(6)
        periodTitleTv.text = if (weekStart.month == weekEnd.month) {
            "${weekStart.format(weekRangeFmt)} – ${weekEnd.dayOfMonth}, ${weekEnd.year}"
        } else {
            "${weekStart.format(weekRangeFmt)} – ${weekEnd.format(weekRangeFmt)}, ${weekEnd.year}"
        }

        val summary = repo.getSummaryForRange(weekStart, weekEnd)
        bindSummary(summary)

        // Rebuild pinned weekday headers
        weekHeaderRow.removeAllViews()
        weekHeaderRow.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                weekTimelineView.gutterWidthPx.toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        })
        val today = LocalDate.now()
        for (i in 0..6) {
            val d = weekStart.plusDays(i.toLong())
            val isToday = d == today
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    selectedDate = d
                    viewMode = ViewMode.DAY
                    hasAutoScrolledDay = false
                    renderCurrentView()
                }
            }
            cell.addView(TextView(this).apply {
                text = shortDayLetters[i]
                textSize = 10.5f
                gravity = Gravity.CENTER
                setTextColor(if (isToday) theme.accent else theme.textSecondary)
            })
            cell.addView(TextView(this).apply {
                text = d.dayOfMonth.toString()
                textSize = 12.5f
                typeface = if (isToday) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                gravity = Gravity.CENTER
                setTextColor(if (isToday) Color.WHITE else theme.textPrimary)
                val sz = (24 * dp).toInt()
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply { topMargin = (2 * dp).toInt() }
                if (isToday) {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(theme.accent)
                    }
                }
            })
            weekHeaderRow.addView(cell)
        }

        val slicesByDay = repo.getSlicesByDay(weekStart, weekEnd)
        weekTimelineView.setData(weekStart, slicesByDay)

        if (!hasAutoScrolledWeek) {
            hasAutoScrolledWeek = true
            weekScroll.post {
                val targetMin = ((LocalTime.now().hour - 1).coerceAtLeast(0)) * 60
                weekScroll.scrollTo(0, weekTimelineView.getYForMinute(targetMin))
            }
        }
    }

    private fun renderMonthView() {
        val ym = YearMonth.from(selectedDate)
        val monthStart = ym.atDay(1)
        val monthEnd = ym.atEndOfMonth()
        periodTitleTv.text = ym.format(monthTitleFmt)

        val monthTasks = repo.getInstancesStartingInRange(monthStart, monthEnd)
        bindSummary(RecurrenceEngine.computeSummary(monthTasks))
        monthGridView.setData(ym, selectedDate, monthTasks)
        renderMonthDayList()
    }

    private fun renderMonthDayList() {
        val dayTasks = repo.getInstancesStartingInRange(selectedDate, selectedDate)
        monthDayHeaderTv.text = "${selectedDate.format(dayTitleFmt)} (${dayTasks.size})"
        monthDayTasksList.removeAllViews()

        if (dayTasks.isEmpty()) {
            monthDayTasksList.addView(TextView(this).apply {
                text = "No tasks scheduled. Tap + to add one."
                textSize = 13.5f
                setTextColor(theme.textSecondary)
                setPadding((4 * dp).toInt(), (10 * dp).toInt(), (4 * dp).toInt(), (10 * dp).toInt())
            })
            return
        }

        for (t in dayTasks) {
            val swatch = ClearPathPalette.get(t.colorIndex)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                val p = (10 * dp).toInt()
                setPadding(p, p, p, p)
                background = GradientDrawable().apply {
                    setColor(theme.surface)
                    cornerRadius = 8f * dp
                    setStroke((1 * dp).toInt(), theme.divider)
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (6 * dp).toInt() }
                setOnClickListener { openTaskDetails(t) }
            }
            row.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams((6 * dp).toInt(), (32 * dp).toInt()).apply {
                    marginEnd = (10 * dp).toInt()
                }
                background = GradientDrawable().apply {
                    setColor(swatch.fillColor)
                    cornerRadius = 3f * dp
                }
            })
            val infoCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            infoCol.addView(TextView(this).apply {
                val prefix = TimelineLayoutHelper.statusPrefix(t.status)
                val suffix = if (t.rescheduleCount > 0) " (×${t.rescheduleCount})" else ""
                text = "$prefix${t.title}$suffix"
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(theme.textPrimary)
            })
            infoCol.addView(TextView(this).apply {
                text = "${RecurrenceEngine.formatMinutes(t.startMinute)} • ${RecurrenceEngine.formatDuration(t.durationMinutes)} • ${t.status.label}"
                textSize = 12f
                setTextColor(theme.textSecondary)
            })
            row.addView(infoCol)
            monthDayTasksList.addView(row)
        }
    }

    private fun bindSummary(s: PeriodSummary) {
        lastSummary = s
        statTotalVal.text = s.totalTasks.toString()
        statCompletedVal.text = s.completedCount.toString()
        statNotDoneVal.text = s.notDoneCount.toString()
        statRescheduledVal.text = s.rescheduledCount.toString()
        statPercentVal.text = "${s.completedPercent}%"
    }

    private fun shiftPeriod(delta: Long) {
        selectedDate = when (viewMode) {
            ViewMode.DAY -> selectedDate.plusDays(delta)
            ViewMode.WEEK -> selectedDate.plusWeeks(delta)
            ViewMode.MONTH -> selectedDate.plusMonths(delta)
        }
        renderCurrentView()
    }

    private fun openNewTaskDialog(date: LocalDate, startMinute: Int) {
        TaskDialogs.showTaskEditorDialog(
            context = this,
            repo = repo,
            initialDate = date,
            initialStartMinute = startMinute,
            onSaved = {
                renderCurrentView()
                ReminderScheduler.syncUpcomingReminders(this)
            },
            onRequestReminderPermissions = { ensureReminderPermissions() }
        )
    }

    private fun openTaskDetails(task: TaskInstance) {
        TaskDialogs.showTaskDetailsDialog(
            context = this,
            repo = repo,
            task = task,
            onChanged = { reminderChanged ->
                renderCurrentView()
                if (reminderChanged) ReminderScheduler.syncUpcomingReminders(this)
            },
            onJumpToTask = { targetDate, targetRuleId ->
                selectedDate = targetDate
                viewMode = ViewMode.DAY
                hasAutoScrolledDay = false
                renderCurrentView()
                val target = repo.getInstancesStartingInRange(targetDate, targetDate)
                    .firstOrNull { it.ruleId == targetRuleId }
                if (target != null) {
                    dayScroll.post {
                        dayScroll.scrollTo(0, dayTimelineView.getYForMinute(target.startMinute - 60))
                        openTaskDetails(target)
                    }
                }
            },
            onRequestReminderPermissions = { ensureReminderPermissions() }
        )
    }

    private fun ensureReminderPermissions() {
        // Request POST_NOTIFICATIONS only when the user actually enables a reminder.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_POST_NOTIF)
                return
            }
        }
        maybePromptExactAlarmPermission()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_POST_NOTIF) {
            maybePromptExactAlarmPermission()
        }
    }

    private fun maybePromptExactAlarmPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !ReminderScheduler.canScheduleExactAlarms(this)) {
            AlertDialog.Builder(this)
                .setTitle("Exact reminder timing")
                .setMessage("To deliver task notifications at the exact minute, allow \"Alarms & reminders\" for ClearPath. Without it, reminders still fire with a few minutes of leeway.")
                .setPositiveButton("Open Settings") { _, _ ->
                    val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                        data = Uri.parse("package:$packageName")
                    }
                    startActivity(intent)
                }
                .setNegativeButton("Not now", null)
                .show()
        }
    }

    private fun makeNavArrow(symbol: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = symbol
        textSize = 26f
        gravity = Gravity.CENTER
        setTextColor(theme.textPrimary)
        val w = (42 * dp).toInt()
        val h = (34 * dp).toInt()
        layoutParams = LinearLayout.LayoutParams(w, h)
        setOnClickListener { onClick() }
    }

    private fun makeTabButton(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 13f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setPadding(0, (7 * dp).toInt(), 0, (7 * dp).toInt())
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        setOnClickListener { onClick() }
    }

    private fun updateTabStyles() {
        fun apply(tv: TextView, active: Boolean) {
            tv.setTextColor(if (active) theme.textPrimary else theme.textSecondary)
            tv.background = if (active) {
                GradientDrawable().apply {
                    setColor(theme.surface)
                    cornerRadius = 8f * dp
                }
            } else {
                null
            }
        }
        apply(tabDay, viewMode == ViewMode.DAY)
        apply(tabWeek, viewMode == ViewMode.WEEK)
        apply(tabMonth, viewMode == ViewMode.MONTH)
    }

    private fun makeStatCell(label: String): Pair<LinearLayout, TextView> {
        val valueTv = TextView(this).apply {
            text = "0"
            textSize = 16.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(theme.textPrimary)
        }
        val labelTv = TextView(this).apply {
            text = label
            textSize = 10.5f
            gravity = Gravity.CENTER
            setTextColor(theme.textSecondary)
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addView(valueTv)
            addView(labelTv)
        }
        return col to valueTv
    }

    companion object {
        const val EXTRA_OPEN_DATE = "extra_open_date"
        private const val REQ_POST_NOTIF = 101
    }
}
