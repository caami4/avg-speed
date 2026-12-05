package com.example.avgspeed

import android.location.Location

fun Location.toGpsSample(): GpsSample = GpsSample(
    latitude = latitude,
    longitude = longitude,
    accuracyMeters = if (hasAccuracy()) accuracy else null,
    speedMetersPerSecond = if (hasSpeed()) speed else null,
    elapsedRealtimeNanos = elapsedRealtimeNanos
)
