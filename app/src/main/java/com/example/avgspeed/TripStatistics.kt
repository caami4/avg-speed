package com.example.avgspeed

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TreeMap
import kotlin.math.min

enum class StatsPeriod {
    WEEK, MONTH, ALL
}

data class TripStatsPoint(
    val label: String,
    val distanceKm: Double,
    val averageSpeedKmh: Double,
    val tripCount: Int
)

data class TripStatistics(
    val tripCount: Int,
    val distanceKm: Double,
    val durationMillis: Long,
    val averageSpeedKmh: Double,
    val bestAverageSpeedKmh: Double,
    val undatedEntries: Int,
    val points: List<TripStatsPoint>
)

private data class ParsedTrip(
    val timestampMillis: Long?,
    val averageSpeedKmh: Double,
    val distanceKm: Double,
    val durationMillis: Long
)

/**
 * Pure calculations for the statistics screen. It reads the existing human-readable
 * history format, so no migration or change to saved history records is required.
 */
object TripStatisticsCalculator {
    private const val WEEK_MILLIS = 7L * 24L * 60L * 60L * 1000L
    private const val MONTH_MILLIS = 30L * 24L * 60L * 60L * 1000L
    private const val FIRST_SUPPORTED_TIMESTAMP = 946_684_800_000L // 01.01.2000

    fun calculate(
        entries: List<String>,
        period: StatsPeriod,
        nowMillis: Long = System.currentTimeMillis()
    ): TripStatistics {
        val parsed = entries.mapNotNull(::parseEntry)
        val start = when (period) {
            StatsPeriod.WEEK -> nowMillis - WEEK_MILLIS
            StatsPeriod.MONTH -> nowMillis - MONTH_MILLIS
            StatsPeriod.ALL -> Long.MIN_VALUE
        }
        val selected = parsed.filter { trip ->
            period == StatsPeriod.ALL ||
                (trip.timestampMillis != null && trip.timestampMillis in start..nowMillis)
        }

        val totalDistance = selected.sumOf { it.distanceKm }
        val totalDuration = selected.sumOf { it.durationMillis }
        val totalHours = totalDuration / 3_600_000.0
        val weightedAverage = if (totalHours > 0.0) totalDistance / totalHours else 0.0

        return TripStatistics(
            tripCount = selected.size,
            distanceKm = totalDistance,
            durationMillis = totalDuration,
            averageSpeedKmh = weightedAverage,
            bestAverageSpeedKmh = selected.maxOfOrNull { it.averageSpeedKmh } ?: 0.0,
            undatedEntries = selected.count { it.timestampMillis == null },
            points = buildPoints(selected, period, nowMillis)
        )
    }

    private fun parseEntry(raw: String): ParsedTrip? {
        val fields = raw.split('|')
        if (fields.size < 5) return null

        val timestampValue = fields[0].trim().toLongOrNull()
        val timestamp = timestampValue?.takeIf { it >= FIRST_SUPPORTED_TIMESTAMP }
        val average = parseLocalizedNumber(fields[2]) ?: return null
        val distanceKm = parseLocalizedNumber(fields[3]) ?: return null
        if (!average.isFinite() || average < 0.0 || !distanceKm.isFinite() || distanceKm <= 0.0) {
            return null
        }

        val duration = parseDurationMillis(fields[4])
            ?: if (average > 0.0) ((distanceKm / average) * 3_600_000.0).toLong() else 0L
        if (duration <= 0L) return null

        return ParsedTrip(timestamp, average, distanceKm, duration)
    }

    private fun parseLocalizedNumber(value: String): Double? {
        val match = Regex("""[-+]?\d+(?:[,.]\d+)?""").find(value) ?: return null
        return match.value.replace(',', '.').toDoubleOrNull()
    }

    private fun parseDurationMillis(value: String): Long? {
        val hours = Regex("""(\d+)\s*ч""").find(value)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val minutes = Regex("""(\d+)\s*мин""").find(value)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val seconds = Regex("""(\d+)\s*сек""").find(value)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        if (hours == 0L && minutes == 0L && seconds == 0L) return null
        return ((hours * 3600L + minutes * 60L + seconds) * 1000L)
    }

    private fun buildPoints(
        trips: List<ParsedTrip>,
        period: StatsPeriod,
        nowMillis: Long
    ): List<TripStatsPoint> {
        if (trips.isEmpty()) return emptyList()

        val dated = trips.filter { it.timestampMillis != null }
        val undated = trips.filter { it.timestampMillis == null }

        val points = when (period) {
            StatsPeriod.WEEK -> buildDailyPoints(dated, nowMillis)
            StatsPeriod.MONTH -> buildFiveDayPoints(dated, nowMillis)
            StatsPeriod.ALL -> buildMonthlyPoints(dated)
        }.toMutableList()

        if (period == StatsPeriod.ALL && undated.isNotEmpty()) {
            points.add(
                0,
                undated.toPoint("Без даты")
            )
        }
        return points
    }

    private fun buildDailyPoints(trips: List<ParsedTrip>, nowMillis: Long): List<TripStatsPoint> {
        val buckets = (-6..0).map { offset ->
            val day = dayAtOffset(nowMillis, offset)
            day to mutableListOf<ParsedTrip>()
        }
        val byDay = buckets.toMap()
        trips.forEach { trip ->
            val day = startOfDay(trip.timestampMillis ?: return@forEach)
            byDay[day]?.add(trip)
        }
        return buckets.map { (day, rows) ->
            rows.toPoint(SimpleDateFormat("EE", Locale.getDefault()).format(Date(day)))
        }
    }

    private fun buildFiveDayPoints(trips: List<ParsedTrip>, nowMillis: Long): List<TripStatsPoint> {
        val dayStarts = (0..29).map { offset -> dayAtOffset(nowMillis, offset - 29) }
        val dayIndexes = dayStarts.withIndex().associate { it.value to it.index }
        val buckets = (0..5).map { index ->
            val fromDay = Calendar.getInstance().apply {
                timeInMillis = dayStarts[index * 5]
            }.get(Calendar.DAY_OF_MONTH)
            val lastIndex = min(index * 5 + 4, 29)
            val toDay = Calendar.getInstance().apply {
                timeInMillis = dayStarts[lastIndex]
            }.get(Calendar.DAY_OF_MONTH)
            "$fromDay–$toDay" to mutableListOf<ParsedTrip>()
        }
        val rowsPerBucket = buckets.map { it.second }
        trips.forEach { trip ->
            val timestamp = trip.timestampMillis ?: return@forEach
            val day = startOfDay(timestamp)
            val dayIndex = dayIndexes[day] ?: return@forEach
            rowsPerBucket[dayIndex / 5].add(trip)
        }
        return buckets.mapIndexed { index, (label, _) -> rowsPerBucket[index].toPoint(label) }
    }

    private fun buildMonthlyPoints(trips: List<ParsedTrip>): List<TripStatsPoint> {
        val grouped = TreeMap<Int, MutableList<ParsedTrip>>()
        trips.forEach { trip ->
            val timestamp = trip.timestampMillis ?: return@forEach
            val calendar = Calendar.getInstance().apply { timeInMillis = timestamp }
            val key = calendar.get(Calendar.YEAR) * 100 + calendar.get(Calendar.MONTH)
            grouped.getOrPut(key) { mutableListOf() }.add(trip)
        }
        return grouped.entries
            .toList()
            .takeLast(12)
            .map { (key, rows) ->
                val year = key / 100
                val month = key % 100
                val calendar = Calendar.getInstance().apply {
                    clear()
                    set(Calendar.YEAR, year)
                    set(Calendar.MONTH, month)
                    set(Calendar.DAY_OF_MONTH, 1)
                }
                rows.toPoint(SimpleDateFormat("MMM yy", Locale.getDefault()).format(calendar.time))
            }
    }

    private fun dayAtOffset(timestamp: Long, offsetDays: Int): Long {
        return Calendar.getInstance().apply {
            timeInMillis = timestamp
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.DAY_OF_YEAR, offsetDays)
        }.timeInMillis
    }

    private fun startOfDay(timestamp: Long): Long {
        return Calendar.getInstance().apply {
            timeInMillis = timestamp
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    private fun List<ParsedTrip>.toPoint(label: String): TripStatsPoint {
        val distance = sumOf { it.distanceKm }
        val duration = sumOf { it.durationMillis }
        val hours = duration / 3_600_000.0
        return TripStatsPoint(
            label = label,
            distanceKm = distance,
            averageSpeedKmh = if (hours > 0.0) distance / hours else 0.0,
            tripCount = size
        )
    }
}
