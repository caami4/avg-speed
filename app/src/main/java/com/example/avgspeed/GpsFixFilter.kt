package com.example.avgspeed

import kotlin.math.*

data class GpsSample(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float?,
    val speedMetersPerSecond: Float?,
    val elapsedRealtimeNanos: Long
)

enum class GpsRejectReason {
    INVALID_COORDINATES, MISSING_ACCURACY, INVALID_ACCURACY, POOR_ACCURACY,
    INVALID_TIMESTAMP, STALE_FIX, FUTURE_FIX, INVALID_SPEED, EXCESSIVE_SPEED,
    NON_MONOTONIC_TIME, IMPLAUSIBLE_JUMP
}

enum class GpsSegmentBreak { FIRST_FIX, GPS_GAP }

data class GpsDecision(
    val accepted: Boolean,
    val rejectReason: GpsRejectReason? = null,
    val segmentBreak: GpsSegmentBreak? = null,
    val stepDistanceMeters: Float = 0f,
    val deltaSeconds: Double = 0.0
)

/** Stateful validator. Use a separate instance for every independent GPS stream. */
class GpsFixFilter(
    private val maxAccuracyMeters: Float = 45f,
    private val maxAgeNanos: Long = 15_000_000_000L,
    private val futureToleranceNanos: Long = 2_000_000_000L,
    private val maxSpeedMetersPerSecond: Float = 65f,
    private val maxGapSeconds: Double = 15.0,
    private val minimumPlausibleJumpMeters: Float = 25f,
    private val accuracyAllowanceCapMeters: Float = 20f
) {
    private var previous: GpsSample? = null

    @Synchronized
    fun accept(sample: GpsSample, nowElapsedRealtimeNanos: Long): GpsDecision {
        if (!sample.latitude.isFinite() || !sample.longitude.isFinite() ||
            sample.latitude !in -90.0..90.0 || sample.longitude !in -180.0..180.0) {
            return reject(GpsRejectReason.INVALID_COORDINATES)
        }
        val accuracy = sample.accuracyMeters ?: return reject(GpsRejectReason.MISSING_ACCURACY)
        if (!accuracy.isFinite() || accuracy <= 0f) return reject(GpsRejectReason.INVALID_ACCURACY)
        if (accuracy > maxAccuracyMeters) return reject(GpsRejectReason.POOR_ACCURACY)

        val fixTime = sample.elapsedRealtimeNanos
        if (fixTime <= 0L || nowElapsedRealtimeNanos <= 0L) return reject(GpsRejectReason.INVALID_TIMESTAMP)
        val age = nowElapsedRealtimeNanos - fixTime
        if (age > maxAgeNanos) return reject(GpsRejectReason.STALE_FIX)
        if (age < -futureToleranceNanos) return reject(GpsRejectReason.FUTURE_FIX)

        val speed = sample.speedMetersPerSecond
        if (speed != null && (!speed.isFinite() || speed < 0f)) return reject(GpsRejectReason.INVALID_SPEED)
        if (speed != null && speed > maxSpeedMetersPerSecond) return reject(GpsRejectReason.EXCESSIVE_SPEED)

        val prev = previous
        if (prev == null) {
            previous = sample
            return GpsDecision(true, segmentBreak = GpsSegmentBreak.FIRST_FIX)
        }

        val deltaNanos = fixTime - prev.elapsedRealtimeNanos
        if (deltaNanos <= 0L) return reject(GpsRejectReason.NON_MONOTONIC_TIME)
        val deltaSeconds = deltaNanos / 1_000_000_000.0
        if (deltaSeconds > maxGapSeconds) {
            previous = sample
            return GpsDecision(true, segmentBreak = GpsSegmentBreak.GPS_GAP, deltaSeconds = deltaSeconds)
        }

        val distance = distanceMeters(prev.latitude, prev.longitude, sample.latitude, sample.longitude)
        val allowance = min(prev.accuracyMeters ?: 0f, accuracyAllowanceCapMeters) +
            min(accuracy, accuracyAllowanceCapMeters)
        val maximumPlausible = max(minimumPlausibleJumpMeters,
            deltaSeconds.toFloat() * maxSpeedMetersPerSecond + allowance)
        if (distance > maximumPlausible) return reject(GpsRejectReason.IMPLAUSIBLE_JUMP)

        previous = sample
        return GpsDecision(true, stepDistanceMeters = distance, deltaSeconds = deltaSeconds)
    }

    @Synchronized fun reset() { previous = null }

    private fun reject(reason: GpsRejectReason) = GpsDecision(false, rejectReason = reason)

    companion object {
        fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Float {
            val earthRadius = 6_371_000.0
            val p1 = Math.toRadians(lat1)
            val p2 = Math.toRadians(lat2)
            val dp = Math.toRadians(lat2 - lat1)
            val dl = Math.toRadians(lon2 - lon1)
            val a = sin(dp / 2).pow(2) + cos(p1) * cos(p2) * sin(dl / 2).pow(2)
            return (2 * earthRadius * asin(sqrt(a.coerceIn(0.0, 1.0)))).toFloat()
        }
    }
}

/** Counts real movement while suppressing isolated GPS jitter below the deadband. */
class GpsDistanceAccumulator(private val minimumStepMeters: Float = 2.5f) {
    private var anchor: GpsSample? = null
    var totalDistanceMeters: Float = 0f
        private set

    fun onAccepted(sample: GpsSample, decision: GpsDecision) {
        if (decision.segmentBreak != null || anchor == null) {
            anchor = sample
            return
        }
        val start = anchor ?: run { anchor = sample; return }
        val fromAnchor = GpsFixFilter.distanceMeters(
            start.latitude, start.longitude, sample.latitude, sample.longitude
        )
        if (fromAnchor >= minimumStepMeters) {
            totalDistanceMeters += fromAnchor
            anchor = sample
        }
    }

    fun reset() { anchor = null; totalDistanceMeters = 0f }
}

/** A single-polyline route must not silently bridge a prolonged GPS outage. */
class GpsRouteRecordingGuard {
    var isValid = true
        private set
    var gapDetected = false
        private set
    private var hasRecordingFix = false

    fun onDecision(decision: GpsDecision): Boolean {
        if (!decision.accepted || !isValid) return isValid
        // The first accepted fix establishes the recording's own baseline.
        if (!hasRecordingFix) {
            hasRecordingFix = true
            return true
        }
        if (decision.segmentBreak == GpsSegmentBreak.GPS_GAP) {
            isValid = false
            gapDetected = true
        }
        return isValid
    }

    fun invalidate() { isValid = false; gapDetected = true }
    fun reset() { isValid = true; gapDetected = false; hasRecordingFix = false }
}
