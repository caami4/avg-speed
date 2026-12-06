package com.example.avgspeed

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ComprehensiveRegressionTest {
    private val now = 100_000_000_000L

    private fun sample(
        lat: Double = 56.0,
        lon: Double = 24.0,
        time: Long = now - 1_000_000_000L,
        accuracy: Float? = 5f,
        speed: Float? = 10f
    ) = GpsSample(lat, lon, accuracy, speed, time)

    @Test
    fun gpsRejectsZeroNanAndInfiniteAccuracy() {
        for (accuracy in listOf(0f, Float.NaN, Float.POSITIVE_INFINITY)) {
            val decision = GpsFixFilter().accept(sample(accuracy = accuracy), now)
            assertFalse(decision.accepted)
            assertEquals(GpsRejectReason.INVALID_ACCURACY, decision.rejectReason)
        }
    }

    @Test
    fun gpsRejectsInvalidTimestampAndSpeed() {
        assertEquals(
            GpsRejectReason.INVALID_TIMESTAMP,
            GpsFixFilter().accept(sample(time = 0L), now).rejectReason
        )
        assertEquals(
            GpsRejectReason.INVALID_TIMESTAMP,
            GpsFixFilter().accept(sample(), 0L).rejectReason
        )
        for (speed in listOf(-1f, Float.NaN, Float.NEGATIVE_INFINITY)) {
            assertEquals(
                GpsRejectReason.INVALID_SPEED,
                GpsFixFilter().accept(sample(speed = speed), now).rejectReason
            )
        }
    }

    @Test
    fun gpsAcceptsConfiguredAccuracyAndSpeedBoundaries() {
        val decision = GpsFixFilter().accept(
            sample(accuracy = 45f, speed = 65f),
            now
        )
        assertTrue(decision.accepted)
        assertEquals(GpsSegmentBreak.FIRST_FIX, decision.segmentBreak)
    }

    @Test
    fun rejectedJumpDoesNotReplaceLastAcceptedGpsBaseline() {
        val filter = GpsFixFilter()
        assertTrue(filter.accept(sample(), now).accepted)

        val rejected = filter.accept(
            sample(lat = 56.01, time = now),
            now
        )
        assertEquals(GpsRejectReason.IMPLAUSIBLE_JUMP, rejected.rejectReason)

        val validFollowUp = filter.accept(
            sample(lat = 56.00001, time = now + 1_000_000_000L),
            now + 1_000_000_000L
        )
        assertTrue(validFollowUp.accepted)
        assertTrue(validFollowUp.stepDistanceMeters < 5f)
    }

    @Test
    fun distanceAccumulatorIgnoresSmallGpsJitterAndCountsMovementFromAnchor() {
        val filter = GpsFixFilter()
        val accumulator = GpsDistanceAccumulator()
        val first = sample(time = now - 2_000_000_000L)
        accumulator.onAccepted(first, filter.accept(first, now))

        val jitter = sample(lat = 56.000005, time = now - 1_000_000_000L)
        accumulator.onAccepted(jitter, filter.accept(jitter, now))

        assertEquals(0f, accumulator.totalDistanceMeters, 0.001f)

        val movement = sample(lat = 56.00004, time = now)
        accumulator.onAccepted(movement, filter.accept(movement, now + 1_000_000_000L))

        assertTrue(accumulator.totalDistanceMeters > 3f)
        assertTrue(accumulator.totalDistanceMeters < 6f)
    }

    @Test
    fun distanceAccumulatorResetClearsDistanceAndAnchor() {
        val accumulator = GpsDistanceAccumulator()
        val first = sample()
        accumulator.onAccepted(first, GpsDecision(true, segmentBreak = GpsSegmentBreak.FIRST_FIX))
        val next = sample(lat = 56.0001, time = now)
        accumulator.onAccepted(next, GpsDecision(true))
        assertTrue(accumulator.totalDistanceMeters > 0f)

        accumulator.reset()
        assertEquals(0f, accumulator.totalDistanceMeters, 0f)

        val afterReset = sample(lat = 56.1, time = now + 1_000_000_000L)
        accumulator.onAccepted(afterReset, GpsDecision(true))
        assertEquals(0f, accumulator.totalDistanceMeters, 0f)
    }

    @Test
    fun routeRecordingGuardIgnoresRejectedFixButInvalidatesOnLaterGap() {
        val guard = GpsRouteRecordingGuard()
        assertTrue(guard.onDecision(GpsDecision(true, segmentBreak = GpsSegmentBreak.FIRST_FIX)))
        assertTrue(guard.onDecision(GpsDecision(false, rejectReason = GpsRejectReason.POOR_ACCURACY)))
        assertTrue(guard.isValid)

        assertFalse(guard.onDecision(GpsDecision(true, segmentBreak = GpsSegmentBreak.GPS_GAP)))
        assertFalse(guard.isValid)
        assertTrue(guard.gapDetected)
    }

    @Test
    fun statisticsUseDurationWeightedAverageRatherThanMeanOfTripAverages() {
        val nowMillis = 1_800_000_000_000L
        val shortFast = "$nowMillis|date | 120,0 км/ч | 2,00 км | 1 мин"
        val longSlow = "${nowMillis - 1}|date | 30,0 км/ч | 30,00 км | 60 мин"

        val stats = TripStatisticsCalculator.calculate(
            listOf(shortFast, longSlow),
            StatsPeriod.ALL,
            nowMillis
        )

        assertEquals(2, stats.tripCount)
        assertEquals(32.0, stats.distanceKm, 0.001)
        assertEquals(31.4754, stats.averageSpeedKmh, 0.01)
        assertEquals(120.0, stats.bestAverageSpeedKmh, 0.001)
    }

    @Test
    fun weeklyStatisticsExcludeFutureTripsAndIncludeCurrentTimestamp() {
        val nowMillis = 1_800_000_000_000L
        val current = "$nowMillis|date | 60,0 км/ч | 10,00 км | 10 мин"
        val future = "${nowMillis + 1_000}|date | 60,0 км/ч | 10,00 км | 10 мин"

        val stats = TripStatisticsCalculator.calculate(
            listOf(current, future),
            StatsPeriod.WEEK,
            nowMillis
        )

        assertEquals(1, stats.tripCount)
        assertEquals(10.0, stats.distanceKm, 0.001)
    }

    @Test
    fun statisticsRejectZeroOrNegativeDistanceAndMalformedDuration() {
        val nowMillis = 1_800_000_000_000L
        val rows = listOf(
            "$nowMillis|date | 60,0 км/ч | 0 км | 10 мин",
            "$nowMillis|date | 60,0 км/ч | -5 км | 10 мин",
            "$nowMillis|date | 60,0 км/ч | 10 км | unknown"
        )

        val stats = TripStatisticsCalculator.calculate(rows, StatsPeriod.ALL, nowMillis)
        assertEquals(0, stats.tripCount)
    }

    @Test
    fun missingDurationCanBeDerivedFromDistanceAndAverageSpeed() {
        val nowMillis = 1_800_000_000_000L
        val row = "$nowMillis|date | 60,0 км/ч | 10,00 км |"

        val stats = TripStatisticsCalculator.calculate(listOf(row), StatsPeriod.ALL, nowMillis)
        assertEquals(1, stats.tripCount)
        assertEquals(600_000L, stats.durationMillis)
        assertEquals(60.0, stats.averageSpeedKmh, 0.001)
    }

    @Test
    fun appStorageUsageCountsNestedFilesAndReportsDiagnosticsAsASubset() {
        val root = Files.createTempDirectory("avg-files").toFile()
        val cache = Files.createTempDirectory("avg-cache").toFile()
        val codeCache = Files.createTempDirectory("avg-code-cache").toFile()

        try {
            writeBytes(File(root, "prefs.xml"), 10)
            writeBytes(File(root, "nested/routes.json"), 15)
            writeBytes(File(root, "diagnostics/ride.jsonl"), 25)
            writeBytes(File(cache, "temp.bin"), 6)
            writeBytes(File(codeCache, "compiled.bin"), 4)

            val measured = AppStorageUsage.measure(root, cache, codeCache)

            assertEquals(50L, measured.filesBytes)
            assertEquals(6L, measured.cacheBytes)
            assertEquals(4L, measured.codeCacheBytes)
            assertEquals(25L, measured.diagnosticsBytes)
            assertEquals(5, measured.fileCount)
            assertEquals(60L, measured.totalBytes)
        } finally {
            root.deleteRecursively()
            cache.deleteRecursively()
            codeCache.deleteRecursively()
        }
    }

    @Test
    fun appStorageUsageHandlesMissingAndNullDirectories() {
        val missing = Files.createTempDirectory("avg-missing").toFile()
        missing.deleteRecursively()

        val measured = AppStorageUsage.measure(missing, null, null)

        assertEquals(0L, measured.filesBytes)
        assertEquals(0L, measured.cacheBytes)
        assertEquals(0L, measured.codeCacheBytes)
        assertEquals(0L, measured.diagnosticsBytes)
        assertEquals(0, measured.fileCount)
        assertEquals(0L, measured.totalBytes)
    }

    private fun writeBytes(file: File, size: Int) {
        file.parentFile?.mkdirs()
        file.writeBytes(ByteArray(size) { 1 })
    }
}
