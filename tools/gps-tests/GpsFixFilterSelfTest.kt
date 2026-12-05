package com.example.avgspeed

/**
 * Standalone JVM smoke tests. Run with kotlinc against GpsFixFilter.kt:
 * kotlinc GpsFixFilter.kt GpsFixFilterSelfTest.kt -include-runtime -d gps-tests.jar
 * java -jar gps-tests.jar
 */
object GpsFixFilterSelfTest {
    @JvmStatic
    fun main(args: Array<String>) {
        val now = 100_000_000_000L
        fun sample(lat: Double = 56.0, lon: Double = 24.0, time: Long = now - 1_000_000_000L,
                   accuracy: Float? = 5f, speed: Float? = 10f) =
            GpsSample(lat, lon, accuracy, speed, time)

        run {
            val filter = GpsFixFilter()
            val d = filter.accept(sample(), now)
            check(d.accepted && d.segmentBreak == GpsSegmentBreak.FIRST_FIX)
        }
        run {
            val d = GpsFixFilter().accept(sample(accuracy = null), now)
            check(!d.accepted && d.rejectReason == GpsRejectReason.MISSING_ACCURACY)
        }
        run {
            val d = GpsFixFilter().accept(sample(time = now - 20_000_000_000L), now)
            check(!d.accepted && d.rejectReason == GpsRejectReason.STALE_FIX)
        }
        run {
            val d = GpsFixFilter().accept(sample(lat = 91.0), now)
            check(!d.accepted && d.rejectReason == GpsRejectReason.INVALID_COORDINATES)
        }
        run {
            val d = GpsFixFilter().accept(sample(speed = 70f), now)
            check(!d.accepted && d.rejectReason == GpsRejectReason.EXCESSIVE_SPEED)
        }
        run {
            val f = GpsFixFilter()
            check(f.accept(sample(), now).accepted)
            val d = f.accept(sample(time = now - 1_500_000_000L), now)
            check(!d.accepted && d.rejectReason == GpsRejectReason.NON_MONOTONIC_TIME)
        }
        run {
            val f = GpsFixFilter()
            check(f.accept(sample(), now).accepted)
            val d = f.accept(sample(lat = 56.01, time = now), now)
            check(!d.accepted && d.rejectReason == GpsRejectReason.IMPLAUSIBLE_JUMP)
        }
        run {
            val f = GpsFixFilter()
            check(f.accept(sample(), now).accepted)
            val d = f.accept(sample(lat = 56.00001, time = now + 20_000_000_000L), now + 20_000_000_000L)
            check(d.accepted && d.segmentBreak == GpsSegmentBreak.GPS_GAP)
        }
        run {
            val f = GpsFixFilter()
            val accumulator = GpsDistanceAccumulator()
            val first = sample()
            val d1 = f.accept(first, now)
            accumulator.onAccepted(first, d1)
            val second = sample(lat = 56.00004, time = now)
            val d2 = f.accept(second, now + 1_000_000_000L)
            accumulator.onAccepted(second, d2)
            val beforeGap = accumulator.totalDistanceMeters
            val afterGap = sample(lat = 56.01, time = now + 20_000_000_000L)
            val gap = f.accept(afterGap, now + 20_000_000_000L)
            check(gap.segmentBreak == GpsSegmentBreak.GPS_GAP)
            accumulator.onAccepted(afterGap, gap)
            check(accumulator.totalDistanceMeters == beforeGap)
        }
        run {
            val guard = GpsRouteRecordingGuard()
            // If recording starts while GPS was already unavailable, the first fix is only a baseline.
            check(guard.onDecision(GpsDecision(true, segmentBreak = GpsSegmentBreak.GPS_GAP)))
            check(guard.isValid)
            check(!guard.onDecision(GpsDecision(true, segmentBreak = GpsSegmentBreak.GPS_GAP)))
            check(!guard.isValid && guard.gapDetected)
            guard.reset()
            check(guard.isValid)
        }
        run {
            val f = GpsFixFilter()
            val d = f.accept(sample(accuracy = 46f), now)
            check(!d.accepted && d.rejectReason == GpsRejectReason.POOR_ACCURACY)
        }
        run {
            val f = GpsFixFilter()
            val d = f.accept(sample(time = now + 5_000_000_000L), now)
            check(!d.accepted && d.rejectReason == GpsRejectReason.FUTURE_FIX)
        }
        println("GPS filter self-tests passed")
    }
}
