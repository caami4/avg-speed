package com.example.avgspeed

internal data class WidgetPosition(val x: Int, val y: Int)

internal object WidgetPositionBounds {
    fun clamp(
        x: Int,
        y: Int,
        screenWidth: Int,
        screenHeight: Int,
        widgetWidth: Int,
        widgetHeight: Int
    ): WidgetPosition {
        val maxX = (screenWidth.coerceAtLeast(0) - widgetWidth.coerceAtLeast(0)).coerceAtLeast(0)
        val maxY = (screenHeight.coerceAtLeast(0) - widgetHeight.coerceAtLeast(0)).coerceAtLeast(0)
        return WidgetPosition(x.coerceIn(0, maxX), y.coerceIn(0, maxY))
    }
}
