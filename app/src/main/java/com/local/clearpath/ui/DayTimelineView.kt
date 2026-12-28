package com.local.clearpath.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import com.local.clearpath.data.ClearPathPalette
import com.local.clearpath.data.DaySlice
import com.local.clearpath.data.RecurrenceEngine
import com.local.clearpath.data.TaskInstance
import com.local.clearpath.data.TaskStatus
import java.time.LocalDate
import java.time.LocalTime

internal data class PlacedSlice(
    val slice: DaySlice,
    val column: Int,
    val totalColumns: Int,
    val rect: RectF = RectF()
)

/**
 * Shared visual column packer used when a historical (DONE / WONT_DO / RESCHEDULED) task
 * shares the same time window as a newly scheduled PENDING task.
 */
internal object TimelineLayoutHelper {

    fun packSlices(slices: List<DaySlice>): List<PlacedSlice> {
        if (slices.isEmpty()) return emptyList()
        val sorted = slices.sortedWith(
            compareBy<DaySlice> { it.sliceStartMinute }.thenByDescending { it.sliceEndMinute }
        )

        val result = ArrayList<PlacedSlice>(sorted.size)
        var group = ArrayList<DaySlice>()
        var groupEnd = -1

        fun flushGroup() {
            if (group.isEmpty()) return
            val colEnds = ArrayList<Int>()
            val assignedCols = ArrayList<Int>(group.size)
            for (s in group) {
                var placedCol = -1
                for (c in colEnds.indices) {
                    if (colEnds[c] <= s.sliceStartMinute) {
                        placedCol = c
                        colEnds[c] = s.sliceEndMinute
                        break
                    }
                }
                if (placedCol == -1) {
                    placedCol = colEnds.size
                    colEnds.add(s.sliceEndMinute)
                }
                assignedCols.add(placedCol)
            }
            val totalCols = colEnds.size.coerceAtLeast(1)
            for (i in group.indices) {
                result.add(PlacedSlice(group[i], assignedCols[i], totalCols))
            }
            group = ArrayList()
            groupEnd = -1
        }

        for (s in sorted) {
            if (group.isNotEmpty() && s.sliceStartMinute >= groupEnd) {
                flushGroup()
            }
            group.add(s)
            if (s.sliceEndMinute > groupEnd) groupEnd = s.sliceEndMinute
        }
        flushGroup()
        return result
    }

    fun statusPrefix(status: TaskStatus): String = when (status) {
        TaskStatus.DONE -> "✓ "
        TaskStatus.WONT_DO -> "✕ "
        TaskStatus.NOT_DONE -> "⊘ "
        TaskStatus.RESCHEDULED -> "↻ "
        TaskStatus.PENDING -> ""
    }

    fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    fun formatHourLabel(hour: Int): String {
        val h = hour % 24
        return when {
            h == 0 -> "12 AM"
            h < 12 -> "$h AM"
            h == 12 -> "12 PM"
            else -> "${h - 12} PM"
        }
    }

    fun formatCompactHour(hour: Int): String {
        val h = hour % 24
        return when {
            h == 0 -> "12a"
            h < 12 -> "${h}a"
            h == 12 -> "12p"
            else -> "${h - 12}p"
        }
    }
}

class DayTimelineView(
    context: Context,
    private val onTaskClick: (TaskInstance) -> Unit,
    private val onEmptySlotClick: (LocalDate, Int) -> Unit
) : View(context) {

    private val dp = resources.displayMetrics.density
    private val sp = resources.displayMetrics.scaledDensity
    private val theme = ThemeColors(context)

    val hourHeightPx: Float = 62f * dp
    private val gutterWidthPx: Float = 54f * dp
    private val rightPadPx: Float = 10f * dp
    private val topPadPx: Float = 12f * dp
    private val bottomPadPx: Float = 24f * dp

    private var date: LocalDate = LocalDate.now()
    private var placed: List<PlacedSlice> = emptyList()

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.divider
        strokeWidth = 1f * dp
    }
    private val halfLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = TimelineLayoutHelper.withAlpha(theme.divider, 110)
        strokeWidth = 0.8f * dp
    }
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.textSecondary
        textSize = 11f * sp
        textAlign = Paint.Align.RIGHT
    }
    private val nowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.nowLine
        strokeWidth = 2f * dp
    }
    private val blockFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val blockBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * dp
    }
    private val dashedBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * dp
        pathEffect = DashPathEffect(floatArrayOf(5f * dp, 4f * dp), 0f)
    }
    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 13f * sp
        isFakeBoldText = true
    }
    private val metaPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 11f * sp
    }
    private val strikePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 1.2f * dp
    }

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onSingleTapUp(e: MotionEvent): Boolean {
                val x = e.x
                val y = e.y
                for (i in placed.indices.reversed()) {
                    if (placed[i].rect.contains(x, y)) {
                        onTaskClick(placed[i].slice.task)
                        return true
                    }
                }
                if (x >= gutterWidthPx) {
                    val minutes = (((y - topPadPx) / hourHeightPx) * 60f).toInt().coerceIn(0, 1410)
                    val snapped = (minutes / 30) * 30
                    onEmptySlotClick(date, snapped)
                    return true
                }
                return false
            }
        }
    )

    fun setData(date: LocalDate, slices: List<DaySlice>) {
        this.date = date
        this.placed = TimelineLayoutHelper.packSlices(slices)
        invalidate()
    }

    fun getYForMinute(minute: Int): Int =
        (topPadPx + (minute.coerceIn(0, 1440) / 60f) * hourHeightPx).toInt()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val totalHeight = (topPadPx + hourHeightPx * 24f + bottomPadPx).toInt()
        setMeasuredDimension(width, totalHeight)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val contentLeft = gutterWidthPx
        val contentRight = width - rightPadPx
        val contentWidth = (contentRight - contentLeft).coerceAtLeast(1f)

        // Hour gridlines & labels
        for (h in 0..24) {
            val y = topPadPx + h * hourHeightPx
            canvas.drawLine(contentLeft, y, contentRight, y, linePaint)
            if (h < 24) {
                canvas.drawText(
                    TimelineLayoutHelper.formatHourLabel(h),
                    gutterWidthPx - 8f * dp,
                    y + 4f * sp,
                    labelPaint
                )
                val halfY = y + hourHeightPx / 2f
                canvas.drawLine(contentLeft, halfY, contentRight, halfY, halfLinePaint)
            }
        }

        // Task blocks
        val corner = 8f * dp
        val minBlockH = 22f * dp
        for (p in placed) {
            val s = p.slice
            val t = s.task
            val colW = contentWidth / p.totalColumns
            val left = contentLeft + p.column * colW + 2f * dp
            val right = left + colW - 4f * dp
            val top = topPadPx + (s.sliceStartMinute / 60f) * hourHeightPx + 1f * dp
            val rawBottom = topPadPx + (s.sliceEndMinute / 60f) * hourHeightPx - 1f * dp
            val bottom = maxOf(rawBottom, top + minBlockH)
            p.rect.set(left, top, right, bottom)

            val swatch = ClearPathPalette.get(t.colorIndex)
            val isMuted = t.status == TaskStatus.WONT_DO || t.status == TaskStatus.NOT_DONE || t.status == TaskStatus.RESCHEDULED
            val fillAlpha = when (t.status) {
                TaskStatus.PENDING -> 242
                TaskStatus.DONE -> 185
                TaskStatus.WONT_DO -> 90
                TaskStatus.NOT_DONE -> 65
                TaskStatus.RESCHEDULED -> 65
            }
            blockFillPaint.color = TimelineLayoutHelper.withAlpha(swatch.fillColor, fillAlpha)
            canvas.drawRoundRect(p.rect, corner, corner, blockFillPaint)

            val borderPaint = if (t.status == TaskStatus.RESCHEDULED || t.status == TaskStatus.NOT_DONE) dashedBorderPaint else blockBorderPaint
            borderPaint.color = swatch.borderColor
            canvas.drawRoundRect(p.rect, corner, corner, borderPaint)

            val textColor = if (isMuted) theme.textPrimary else swatch.textColor
            val availW = (right - left - 14f * dp).coerceAtLeast(10f)
            val prefix = buildString {
                if (s.continuedFromPrevDay) append("↑ ")
                append(TimelineLayoutHelper.statusPrefix(t.status))
            }
            val suffix = buildString {
                if (t.rescheduleCount > 0) append(" ×${t.rescheduleCount}")
                if (s.continuesToNextDay) append(" ↓")
            }

            titlePaint.color = textColor
            val ellipsizedTitle = TextUtils.ellipsize(
                "$prefix${t.title}$suffix",
                titlePaint,
                availW,
                TextUtils.TruncateAt.END
            ).toString()

            val textX = left + 7f * dp
            val titleY = top + 16f * sp
            canvas.drawText(ellipsizedTitle, textX, titleY, titlePaint)

            if (t.status == TaskStatus.DONE) {
                val tw = titlePaint.measureText(ellipsizedTitle)
                strikePaint.color = TimelineLayoutHelper.withAlpha(textColor, 180)
                val sy = titleY - 4f * sp
                canvas.drawLine(textX, sy, (textX + tw).coerceAtMost(right - 6f * dp), sy, strikePaint)
            }

            val blockH = bottom - top
            if (blockH >= 38f * dp) {
                metaPaint.color = TimelineLayoutHelper.withAlpha(textColor, if (isMuted) 200 else 225)
                val timeLine = buildString {
                    append(RecurrenceEngine.formatMinutes(t.startMinute))
                    append(" • ")
                    append(RecurrenceEngine.formatDuration(t.durationMinutes))
                    if (t.reminderMinutesBefore != null && t.status == TaskStatus.PENDING) {
                        append("  🔔")
                    }
                    if (t.isRecurring) append("  ∞")
                }
                val ellipsizedMeta = TextUtils.ellipsize(
                    timeLine,
                    metaPaint,
                    availW,
                    TextUtils.TruncateAt.END
                ).toString()
                canvas.drawText(ellipsizedMeta, textX, titleY + 15f * sp, metaPaint)
            }
        }

        // Current time line on today
        if (date == LocalDate.now()) {
            val now = LocalTime.now()
            val nowMin = now.hour * 60 + now.minute
            val y = topPadPx + (nowMin / 60f) * hourHeightPx
            canvas.drawCircle(contentLeft, y, 4.5f * dp, nowPaint)
            canvas.drawLine(contentLeft, y, contentRight, y, nowPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val handled = gestureDetector.onTouchEvent(event)
        if (event.action == MotionEvent.ACTION_UP && handled) {
            performClick()
        }
        return handled || super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
