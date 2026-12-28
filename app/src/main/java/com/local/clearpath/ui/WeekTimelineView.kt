package com.local.clearpath.ui

import android.content.Context
import android.graphics.Canvas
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
import com.local.clearpath.data.TaskInstance
import com.local.clearpath.data.TaskStatus
import java.time.LocalDate
import java.time.LocalTime

class WeekTimelineView(
    context: Context,
    private val onTaskClick: (TaskInstance) -> Unit,
    private val onEmptySlotClick: (LocalDate, Int) -> Unit
) : View(context) {

    private val dp = resources.displayMetrics.density
    private val sp = resources.displayMetrics.scaledDensity
    private val theme = ThemeColors(context)

    val gutterWidthPx: Float = 36f * dp
    val hourHeightPx: Float = 48f * dp
    private val topPadPx: Float = 8f * dp
    private val bottomPadPx: Float = 20f * dp

    private var weekStart: LocalDate = LocalDate.now()
    private var placedByCol: List<List<PlacedSlice>> = List(7) { emptyList() }

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.divider
        strokeWidth = 0.8f * dp
    }
    private val colLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = TimelineLayoutHelper.withAlpha(theme.divider, 140)
        strokeWidth = 0.8f * dp
    }
    private val todayBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = TimelineLayoutHelper.withAlpha(theme.accent, 18)
    }
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.textSecondary
        textSize = 9.5f * sp
        textAlign = Paint.Align.RIGHT
    }
    private val nowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = theme.nowLine
        strokeWidth = 2f * dp
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * dp
    }
    private val dashedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * dp
        pathEffect = DashPathEffect(floatArrayOf(3f * dp, 3f * dp), 0f)
    }
    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 9.5f * sp
        isFakeBoldText = true
    }

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onSingleTapUp(e: MotionEvent): Boolean {
                val x = e.x
                val y = e.y
                for (colList in placedByCol) {
                    for (i in colList.indices.reversed()) {
                        if (colList[i].rect.contains(x, y)) {
                            onTaskClick(colList[i].slice.task)
                            return true
                        }
                    }
                }
                if (x >= gutterWidthPx) {
                    val colW = (width - gutterWidthPx) / 7f
                    val colIdx = ((x - gutterWidthPx) / colW).toInt().coerceIn(0, 6)
                    val minutes = (((y - topPadPx) / hourHeightPx) * 60f).toInt().coerceIn(0, 1380)
                    val snapped = (minutes / 30) * 30
                    onEmptySlotClick(weekStart.plusDays(colIdx.toLong()), snapped)
                    return true
                }
                return false
            }
        }
    )

    fun setData(weekStartMonday: LocalDate, slicesByDay: Map<LocalDate, List<DaySlice>>) {
        this.weekStart = weekStartMonday
        this.placedByCol = (0L..6L).map { offset ->
            val d = weekStartMonday.plusDays(offset)
            TimelineLayoutHelper.packSlices(slicesByDay[d] ?: emptyList())
        }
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
        val colW = (width - gutterWidthPx).coerceAtLeast(7f) / 7f
        val today = LocalDate.now()

        // Today column highlight & vertical gridlines
        for (c in 0..6) {
            val left = gutterWidthPx + c * colW
            if (weekStart.plusDays(c.toLong()) == today) {
                canvas.drawRect(left, topPadPx, left + colW, topPadPx + 24f * hourHeightPx, todayBgPaint)
            }
            canvas.drawLine(left, topPadPx, left, topPadPx + 24f * hourHeightPx, colLinePaint)
        }
        canvas.drawLine(width.toFloat(), topPadPx, width.toFloat(), topPadPx + 24f * hourHeightPx, colLinePaint)

        // Hour gridlines & labels
        for (h in 0..24) {
            val y = topPadPx + h * hourHeightPx
            canvas.drawLine(gutterWidthPx, y, width.toFloat(), y, linePaint)
            if (h < 24) {
                canvas.drawText(
                    TimelineLayoutHelper.formatCompactHour(h),
                    gutterWidthPx - 4f * dp,
                    y + 3.5f * sp,
                    labelPaint
                )
            }
        }

        // Draw blocks per day column
        val corner = 4f * dp
        val minBlockH = 16f * dp
        for (c in 0..6) {
            val colLeft = gutterWidthPx + c * colW
            val list = placedByCol[c]
            for (p in list) {
                val s = p.slice
                val t = s.task
                val subW = colW / p.totalColumns
                val left = colLeft + p.column * subW + 1f * dp
                val right = left + subW - 2f * dp
                val top = topPadPx + (s.sliceStartMinute / 60f) * hourHeightPx + 0.5f * dp
                val rawBottom = topPadPx + (s.sliceEndMinute / 60f) * hourHeightPx - 0.5f * dp
                val bottom = maxOf(rawBottom, top + minBlockH)
                p.rect.set(left, top, right, bottom)

                val swatch = ClearPathPalette.get(t.colorIndex)
                val isMuted = t.status == TaskStatus.WONT_DO || t.status == TaskStatus.NOT_DONE || t.status == TaskStatus.RESCHEDULED
                val fillAlpha = when (t.status) {
                    TaskStatus.PENDING -> 240
                    TaskStatus.DONE -> 175
                    TaskStatus.WONT_DO -> 85
                    TaskStatus.NOT_DONE -> 60
                    TaskStatus.RESCHEDULED -> 60
                }
                fillPaint.color = TimelineLayoutHelper.withAlpha(swatch.fillColor, fillAlpha)
                canvas.drawRoundRect(p.rect, corner, corner, fillPaint)

                val bp = if (t.status == TaskStatus.RESCHEDULED || t.status == TaskStatus.NOT_DONE) dashedPaint else borderPaint
                bp.color = swatch.borderColor
                canvas.drawRoundRect(p.rect, corner, corner, bp)

                titlePaint.color = if (isMuted) theme.textPrimary else swatch.textColor
                val availW = (right - left - 4f * dp).coerceAtLeast(4f)
                val prefix = TimelineLayoutHelper.statusPrefix(t.status)
                val label = TextUtils.ellipsize(
                    "$prefix${t.title}",
                    titlePaint,
                    availW,
                    TextUtils.TruncateAt.END
                ).toString()
                canvas.drawText(label, left + 2.5f * dp, top + 11.5f * sp, titlePaint)
            }
        }

        // Current time line across today's column
        for (c in 0..6) {
            if (weekStart.plusDays(c.toLong()) == today) {
                val now = LocalTime.now()
                val nowMin = now.hour * 60 + now.minute
                val y = topPadPx + (nowMin / 60f) * hourHeightPx
                val left = gutterWidthPx + c * colW
                canvas.drawCircle(left, y, 3.5f * dp, nowPaint)
                canvas.drawLine(left, y, left + colW, y, nowPaint)
                break
            }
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
