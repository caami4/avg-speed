package com.example.avgspeed

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Lightweight native chart view. No chart library or network dependency is required.
 */
class StatsChartView(context: Context) : View(context) {

    enum class Metric { DISTANCE, SPEED }

    var metric: Metric = Metric.DISTANCE
        set(value) {
            field = value
            invalidate()
        }

    var points: List<TripStatsPoint> = emptyList()
        set(value) {
            field = value
            invalidate()
        }

    private val density = resources.displayMetrics.density
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF34404D.toInt()
        strokeWidth = dp(1f)
        style = Paint.Style.STROKE
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF8B98A8.toInt()
        textSize = dp(10f)
    }
    private val markPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF40C4FF.toInt()
        strokeWidth = dp(2.5f)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF00C98D.toInt()
        style = Paint.Style.FILL
    }
    private val pointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFB7F7E3.toInt()
        style = Paint.Style.FILL
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val rows = points
        if (rows.isEmpty()) {
            labelPaint.textSize = dp(12f)
            canvas.drawText("Пока недостаточно данных", dp(14f), height / 2f, labelPaint)
            return
        }

        val left = dp(42f)
        val right = width - dp(12f)
        val top = dp(12f)
        val bottom = height - dp(34f)
        val plotWidth = max(1f, right - left)
        val plotHeight = max(1f, bottom - top)
        val values = rows.map {
            if (metric == Metric.DISTANCE) it.distanceKm else it.averageSpeedKmh
        }
        val maxValue = values.maxOrNull() ?: 0.0
        val axisMax = when {
            maxValue <= 0.0 -> 1.0
            else -> max(1.0, ceil(maxValue * 1.18 / 5.0) * 5.0)
        }

        for (line in 0..3) {
            val y = bottom - plotHeight * line / 3f
            canvas.drawLine(left, y, right, y, gridPaint)
            val axisValue = axisMax * line / 3.0
            val axisText = if (axisMax < 10) String.format(java.util.Locale.getDefault(), "%.1f", axisValue)
                else String.format(java.util.Locale.getDefault(), "%.0f", axisValue)
            canvas.drawText(axisText, dp(3f), y + dp(3.5f), labelPaint)
        }

        val slot = plotWidth / rows.size
        val centers = FloatArray(rows.size)
        val valuesY = FloatArray(rows.size)
        rows.forEachIndexed { index, point ->
            val value = values[index]
            val x = left + slot * (index + 0.5f)
            val y = bottom - ((value / axisMax) * plotHeight).toFloat()
            centers[index] = x
            valuesY[index] = y

            if (metric == Metric.DISTANCE) {
                val barWidth = min(dp(28f), slot * 0.58f)
                val rect = RectF(
                    x - barWidth / 2f,
                    y.coerceAtLeast(top),
                    x + barWidth / 2f,
                    bottom
                )
                canvas.drawRoundRect(rect, dp(6f), dp(6f), barPaint)
            }
        }

        if (metric == Metric.SPEED) {
            val path = Path()
            var hasPoint = false
            rows.indices.forEach { index ->
                if (values[index] > 0.0) {
                    if (!hasPoint) {
                        path.moveTo(centers[index], valuesY[index])
                        hasPoint = true
                    } else {
                        path.lineTo(centers[index], valuesY[index])
                    }
                }
            }
            if (hasPoint) canvas.drawPath(path, linePaint)
            rows.indices.forEach { index ->
                if (values[index] > 0.0) {
                    canvas.drawCircle(centers[index], valuesY[index], dp(4f), pointPaint)
                }
            }
        }

        labelPaint.textAlign = Paint.Align.CENTER
        val labelStep = when {
            rows.size <= 7 -> 1
            rows.size <= 12 -> 2
            else -> 3
        }
        rows.forEachIndexed { index, point ->
            if (index % labelStep == 0 || index == rows.lastIndex) {
                val x = centers[index]
                canvas.drawText(point.label.take(7), x, height - dp(10f), labelPaint)
            }
        }
        labelPaint.textAlign = Paint.Align.LEFT
    }

    private fun dp(value: Float): Float = value * density
}
