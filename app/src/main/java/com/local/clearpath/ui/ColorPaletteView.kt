package com.local.clearpath.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import com.local.clearpath.data.ClearPathPalette

/**
 * Compact 2x8 grid displaying strictly the 16 fixed color swatches (no labels).
 */
class ColorPaletteView(
    context: Context,
    initialIndex: Int = 10,
    private val onColorSelected: (Int) -> Unit
) : View(context) {

    var selectedIndex: Int = initialIndex.coerceIn(0, ClearPathPalette.COUNT - 1)
        set(value) {
            field = value.coerceIn(0, ClearPathPalette.COUNT - 1)
            invalidate()
        }

    private val cols = 8
    private val rows = 2
    private val dp = resources.displayMetrics.density
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * dp
    }
    private val checkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.4f * dp
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val theme = ThemeColors(context)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val cellSize = (width / cols).coerceAtLeast((36 * dp).toInt())
        val desiredHeight = (cellSize * rows + (8 * dp).toInt()).coerceAtMost((116 * dp).toInt())
        setMeasuredDimension(width, resolveSize(desiredHeight, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cellW = width.toFloat() / cols
        val cellH = height.toFloat() / rows
        val radius = (minOf(cellW, cellH) * 0.36f)

        for (i in 0 until ClearPathPalette.COUNT) {
            val r = i / cols
            val c = i % cols
            val cx = (c + 0.5f) * cellW
            val cy = (r + 0.5f) * cellH
            val swatch = ClearPathPalette.get(i)

            fillPaint.color = swatch.fillColor
            canvas.drawCircle(cx, cy, radius, fillPaint)

            if (i == selectedIndex) {
                ringPaint.color = theme.textPrimary
                canvas.drawCircle(cx, cy, radius + 3f * dp, ringPaint)

                checkPaint.color = swatch.textColor
                val s = radius * 0.45f
                canvas.drawLine(cx - s, cy + s * 0.05f, cx - s * 0.25f, cy + s * 0.75f, checkPaint)
                canvas.drawLine(cx - s * 0.25f, cy + s * 0.75f, cx + s, cy - s * 0.55f, checkPaint)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP) {
            val cellW = width.toFloat() / cols
            val cellH = height.toFloat() / rows
            val c = (event.x / cellW).toInt().coerceIn(0, cols - 1)
            val r = (event.y / cellH).toInt().coerceIn(0, rows - 1)
            val idx = r * cols + c
            if (idx in 0 until ClearPathPalette.COUNT) {
                selectedIndex = idx
                onColorSelected(idx)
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
