package com.example.avgspeed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GpsFixFilterTest {
    private val now = 100_000_000_000L

    private fun sample(
        lat: Double = 56.0,
        lon: Double = 24.0,
        time: Long = now - 1_000_000_000L,
        accuracy: Float? = 5f,
        speed: Float? = 10f
    ) = GpsSample(lat, lon, accuracy, speed, time)

    @Test fun acceptsFirstFixAsBaseline() {
        val decision = GpsFixFilter().accept(sample(), now)
        assertTrue(decision.accepted)
        assertEquals(GpsSegmentBreak.FIRST_FIX, decision.segmentBreak)
    }

    @Test fun rejectsMissingAndPoorAccuracy() {
        assertEquals(
            GpsRejectReason.MISSING_ACCURACY,
            GpsFixFilter().accept(sample(accuracy = null), now).rejectReason
        )
        assertEquals(
            GpsRejectReason.POOR_ACCURACY,
            GpsFixFilter().accept(sample(accuracy = 46f), now).rejectReason
        )
    }

    @Test fun rejectsStaleAndFutureFixes() {
        assertEquals(
            GpsRejectReason.STALE_FIX,
            GpsFixFilter().accept(sample(time = now - 20_000_000_000L), now).rejectReason
        )
        assertEquals(
            GpsRejectReason.FUTURE_FIX,
            GpsFixFilter().accept(sample(time = now + 5_000_000_000L), now).rejectReason
        )
    }

    @Test fun rejectsInvalidCoordinatesAndExcessiveSpeed() {
        assertEquals(
            GpsRejectReason.INVALID_COORDINATES,
            GpsFixFilter().accept(sample(lat = 91.0), now).rejectReason
        )
        assertEquals(
            GpsRejectReason.EXCESSIVE_SPEED,
            GpsFixFilter().accept(sample(speed = 70f), now).rejectReason
        )
    }

    @Test fun rejectsNonMonotonicTimestamps() {
        val filter = GpsFixFilter()
        assertTrue(filter.accept(sample(), now).accepted)
        val decision = filter.accept(sample(time = now - 1_500_000_000L), now)
        assertFalse(decision.accepted)
        assertEquals(GpsRejectReason.NON_MONOTONIC_TIME, decision.rejectReason)

        // An out-of-order fix must not replace the last accepted baseline.
        val nextInOrder = filter.accept(sample(time = now), now + 1_000_000_000L)
        assertTrue(nextInOrder.accepted)
    }

    @Test fun rejectsImplausibleJumps() {
        val filter = GpsFixFilter()
        assertTrue(filter.accept(sample(), now).accepted)
        val decision = filter.accept(sample(lat = 56.01, time = now), now)
        assertEquals(GpsRejectReason.IMPLAUSIBLE_JUMP, decision.rejectReason)
    }

    @Test fun acceptsLongGapAsNewSegment() {
        val filter = GpsFixFilter()
        assertTrue(filter.accept(sample(), now).accepted)
        val decision = filter.accept(
            sample(lat = 56.00001, time = now + 20_000_000_000L),
            now + 20_000_000_000L
        )
        assertTrue(decision.accepted)
        assertEquals(GpsSegmentBreak.GPS_GAP, decision.segmentBreak)
    }

    @Test fun distanceAccumulatorDoesNotBridgeGpsGap() {
        val filter = GpsFixFilter()
        val accumulator = GpsDistanceAccumulator()
        val first = sample()
        accumulator.onAccepted(first, filter.accept(first, now))

        val second = sample(lat = 56.00004, time = now)
        accumulator.onAccepted(second, filter.accept(second, now + 1_000_000_000L))
        val distanceBeforeGap = accumulator.totalDistanceMeters

        val afterGap = sample(lat = 56.01, time = now + 20_000_000_000L)
        val gapDecision = filter.accept(afterGap, now + 20_000_000_000L)
        assertEquals(GpsSegmentBreak.GPS_GAP, gapDecision.segmentBreak)
        accumulator.onAccepted(afterGap, gapDecision)
        assertEquals(distanceBeforeGap, accumulator.totalDistanceMeters, 0.001f)
    }

    @Test fun recordingGuardAllowsInitialBaselineButInvalidatesLaterGap() {
        val guard = GpsRouteRecordingGuard()
        assertTrue(guard.onDecision(GpsDecision(true, segmentBreak = GpsSegmentBreak.GPS_GAP)))
        assertTrue(guard.isValid)
        assertFalse(guard.onDecision(GpsDecision(true, segmentBreak = GpsSegmentBreak.GPS_GAP)))
        assertFalse(guard.isValid)
        assertTrue(guard.gapDetected)
        guard.reset()
        assertTrue(guard.isValid)
        assertFalse(guard.gapDetected)
    }

    @Test fun resetClearsFilterBaseline() {
        val filter = GpsFixFilter()
        assertTrue(filter.accept(sample(), now).accepted)
        filter.reset()
        val decision = filter.accept(sample(time = now - 2_000_000_000L), now)
        assertTrue(decision.accepted)
        assertEquals(GpsSegmentBreak.FIRST_FIX, decision.segmentBreak)
    }
}
