package com.example.avgspeed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TripStatisticsTest {
    private val now = 1_800_000_000_000L

    private fun entry(timestamp: Long, average: String, distance: String, duration: String): String {
        return "$timestamp|01.01.2027 12:00 | $average км/ч | $distance км | $duration"
    }

    private val recentFast = entry(now - 86_400_000L, "60,0", "10,00", "10 мин")
    private val recentSlow = entry(now - 2 * 86_400_000L, "20,0", "5,00", "15 мин")
    private val older = entry(now - 40 * 86_400_000L, "10,0", "5,00", "30 мин")
    private val legacy = "3|01.01.2020 10:00 | 30,0 км/ч | 2,00 км | 4 мин"

    @Test
    fun weekIncludesOnlyDatedEntriesFromLastSevenDays() {
        val stats = TripStatisticsCalculator.calculate(
            listOf(recentFast, recentSlow, older, legacy),
            StatsPeriod.WEEK,
            now
        )

        assertEquals(2, stats.tripCount)
        assertEquals(15.0, stats.distanceKm, 0.001)
        assertEquals(36.0, stats.averageSpeedKmh, 0.001)
        assertEquals(60.0, stats.bestAverageSpeedKmh, 0.001)
        assertEquals(7, stats.points.size)
        assertEquals(0, stats.undatedEntries)
    }

    @Test
    fun monthFiltersOlderTripOut() {
        val stats = TripStatisticsCalculator.calculate(
            listOf(recentFast, recentSlow, older, legacy),
            StatsPeriod.MONTH,
            now
        )

        assertEquals(2, stats.tripCount)
        assertEquals(15.0, stats.distanceKm, 0.001)
        assertEquals(6, stats.points.size)
    }

    @Test
    fun allPeriodIncludesLegacyAndKeepsUndatedEntriesOutOfCalendarBuckets() {
        val stats = TripStatisticsCalculator.calculate(
            listOf(recentFast, recentSlow, older, legacy),
            StatsPeriod.ALL,
            now
        )

        assertEquals(4, stats.tripCount)
        assertEquals(22.0, stats.distanceKm, 0.001)
        assertEquals(1, stats.undatedEntries)
        assertTrue(stats.points.first().label == "Без даты")
        assertEquals(1, stats.points.first().tripCount)
    }

    @Test
    fun emptyHistoryProducesZeroSummary() {
        val stats = TripStatisticsCalculator.calculate(emptyList(), StatsPeriod.ALL, now)

        assertEquals(0, stats.tripCount)
        assertEquals(0.0, stats.distanceKm, 0.001)
        assertEquals(0L, stats.durationMillis)
        assertEquals(0.0, stats.averageSpeedKmh, 0.001)
        assertTrue(stats.points.isEmpty())
    }

    @Test
    fun malformedEntriesAreIgnored() {
        val stats = TripStatisticsCalculator.calculate(
            listOf("not a history row", "123|date | text | text | text"),
            StatsPeriod.ALL,
            now
        )
        assertEquals(0, stats.tripCount)
    }
}
