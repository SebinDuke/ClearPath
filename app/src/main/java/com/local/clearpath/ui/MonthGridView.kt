package com.local.clearpath.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextPaint
import android.view.MotionEvent
import android.view.View
import com.local.clearpath.data.ClearPathPalette
import com.local.clearpath.data.TaskInstance
import com.local.clearpath.data.TaskStatus
import java.time.LocalDate
import java.time.YearMonth

class MonthGridView(
    context: Context,
    private val onDaySelected: (LocalDate) -> Unit
) : View(context) {

    private val dp = resources.displayMetrics.density
    private val sp = resources.displayMetrics.scaledDensity
    private val theme = ThemeColors(context)

    private var yearMonth: YearMonth = YearMonth.now()
    private var selectedDate: LocalDate = LocalDate.now()
    private var tasksByDate: Map<LocalDate, List<TaskInstance>> = emptyMap()
    private val dayNames = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

    private val headerHeightPx = 26f * dp
    private var rowCount = 6

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = TimelineLayoutHelper.withAlpha(theme.divider, 180)
        strokeWidth = 0.8f * dp
    }
    private val selectedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = TimelineLayoutHelper.withAlpha(theme.accent, 34)
    }
    private val selectedBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.accent
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * dp
    }
    private val todayCirclePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.accent
    }
    private val headerPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.textSecondary
        textSize = 11f * sp
        isFakeBoldText = true
        textAlign = Paint.Align.CENTER
    }
    private val dayNumPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 12f * sp
        textAlign = Paint.Align.CENTER
    }
    private val countPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.textSecondary
        textSize = 8.5f * sp
        textAlign = Paint.Align.RIGHT
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val morePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.textSecondary
        textSize = 8.5f * sp
    }
    private val tmpRect = RectF()

    fun setData(
        month: YearMonth,
        selected: LocalDate,
        tasksStartingInMonth: List<TaskInstance>
    ) {
        this.yearMonth = month
        this.selectedDate = selected
        this.tasksByDate = tasksStartingInMonth.groupBy { it.startDate }
        val firstDow = month.atDay(1).dayOfWeek.value - 1 // Mon=0..Sun=6
        val totalCells = firstDow + month.lengthOfMonth()
        rowCount = if (totalCells <= 35) 5 else 6
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val cellH = (56f * dp).toInt()
        val height = (headerHeightPx + cellH * rowCount).toInt()
        setMeasuredDimension(width, resolveSize(height, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val colW = width.toFloat() / 7f
        val cellH = (height - headerHeightPx) / rowCount
        val today = LocalDate.now()

        // Weekday headers (Monday first)
        for (c in 0..6) {
            canvas.drawText(
                dayNames[c],
                (c + 0.5f) * colW,
                headerHeightPx * 0.68f,
                headerPaint
            )
        }
        canvas.drawLine(0f, headerHeightPx, width.toFloat(), headerHeightPx, gridPaint)

        val firstDay = yearMonth.atDay(1)
        val leadingOffset = firstDay.dayOfWeek.value - 1
        val daysInMonth = yearMonth.lengthOfMonth()

        for (cell in 0 until rowCount * 7) {
            val r = cell / 7
            val c = cell % 7
            val left = c * colW
            val top = headerHeightPx + r * cellH
            val right = left + colW
            val bottom = top + cellH

            val dayNum = cell - leadingOffset + 1
            if (dayNum in 1..daysInMonth) {
                val date = yearMonth.atDay(dayNum)
                if (date == selectedDate) {
                    tmpRect.set(left + 1f * dp, top + 1f * dp, right - 1f * dp, bottom - 1f * dp)
                    canvas.drawRoundRect(tmpRect, 5f * dp, 5f * dp, selectedPaint)
                    canvas.drawRoundRect(tmpRect, 5f * dp, 5f * dp, selectedBorderPaint)
                }

                val cx = left + colW * 0.30f
                val cy = top + 13f * dp
                if (date == today) {
                    canvas.drawCircle(cx, cy, 9.5f * dp, todayCirclePaint)
                    dayNumPaint.color = 0xFFFFFFFF.toInt()
                    dayNumPaint.isFakeBoldText = true
                } else {
                    dayNumPaint.color = theme.textPrimary
                    dayNumPaint.isFakeBoldText = false
                }
                canvas.drawText(dayNum.toString(), cx, cy + 4f * sp, dayNumPaint)

                val dayTasks = tasksByDate[date]
                if (!dayTasks.isNullOrEmpty()) {
                    val doneCnt = dayTasks.count {
                        it.status == TaskStatus.DONE || it.status == TaskStatus.WONT_DO
                    }
                    canvas.drawText(
                        "$doneCnt/${dayTasks.size}",
                        right - 4f * dp,
                        top + 14f * dp,
                        countPaint
                    )

                    val maxBars = 3
                    var barY = top + 25f * dp
                    val barH = 5.5f * dp
                    val barGap = 2.5f * dp
                    for (i in 0 until minOf(maxBars, dayTasks.size)) {
                        val t = dayTasks[i]
                        val swatch = ClearPathPalette.get(t.colorIndex)
                        val alpha = if (t.status == TaskStatus.RESCHEDULED || t.status == TaskStatus.WONT_DO || t.status == TaskStatus.NOT_DONE) 105 else 240
                        barPaint.color = TimelineLayoutHelper.withAlpha(swatch.fillColor, alpha)
                        tmpRect.set(left + 4f * dp, barY, right - 4f * dp, barY + barH)
                        canvas.drawRoundRect(tmpRect, 2.5f * dp, 2.5f * dp, barPaint)
                        barY += barH + barGap
                    }
                    if (dayTasks.size > maxBars) {
                        canvas.drawText(
                            "+${dayTasks.size - maxBars}",
                            left + 5f * dp,
                            barY + 6.5f * sp,
                            morePaint
                        )
                    }
                }
            }

            canvas.drawLine(left, top, left, bottom, gridPaint)
            canvas.drawLine(left, bottom, right, bottom, gridPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP && event.y >= headerHeightPx) {
            val colW = width.toFloat() / 7f
            val cellH = (height - headerHeightPx) / rowCount
            val c = (event.x / colW).toInt().coerceIn(0, 6)
            val r = ((event.y - headerHeightPx) / cellH).toInt().coerceIn(0, rowCount - 1)
            val cell = r * 7 + c
            val firstDay = yearMonth.atDay(1)
            val leadingOffset = firstDay.dayOfWeek.value - 1
            val dayNum = cell - leadingOffset + 1
            if (dayNum in 1..yearMonth.lengthOfMonth()) {
                val date = yearMonth.atDay(dayNum)
                selectedDate = date
                invalidate()
                onDaySelected(date)
                performClick()
            }
            return true
        }
        return event.action == MotionEvent.ACTION_DOWN
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
