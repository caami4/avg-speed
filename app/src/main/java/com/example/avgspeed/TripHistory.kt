package com.example.avgspeed

import android.content.Context
import android.content.SharedPreferences
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * One shared history store for measurements started from the main screen,
 * the floating widget, and automatic speed-zone passes.
 */
object TripHistory {
    private const val PREFS_NAME = "SpeedPrefs"
    private const val HISTORY_KEY = "TRIP_HISTORY"
    private const val LEGACY_HISTORY_KEY = "HISTORY_LIST"
    private const val MAX_ENTRIES = 100
    private const val MIN_DISTANCE_METERS = 100f

    @Synchronized
    fun save(
        context: Context,
        distanceMeters: Float,
        startedAtMillis: Long,
        label: String
    ): Boolean {
        if (startedAtMillis <= 0L) return false
        val durationMillis = (System.currentTimeMillis() - startedAtMillis).coerceAtLeast(0L)
        return saveWithDuration(context, distanceMeters, durationMillis, System.currentTimeMillis(), label)
    }

    /**
     * Saves a measurement whose duration was measured with elapsedRealtime().
     * Wall-clock changes must not distort the average speed or displayed duration.
     */
    @Synchronized
    fun saveWithDuration(
        context: Context,
        distanceMeters: Float,
        durationMillis: Long,
        finishedAtMillis: Long,
        label: String
    ): Boolean {
        // Ignore button taps that did not produce a meaningful trip.
        if (distanceMeters < MIN_DISTANCE_METERS || durationMillis < 1_000L || finishedAtMillis <= 0L) {
            return false
        }

        val averageKmh = (distanceMeters / 1000.0) / (durationMillis / 3_600_000.0)
        val date = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
            .format(Date(finishedAtMillis))
        val distanceText = String.format(Locale.getDefault(), "%.2f", distanceMeters / 1000.0)
        val averageText = String.format(Locale.getDefault(), "%.1f", averageKmh)
        val durationText = formatDuration(durationMillis)
        val safeLabel = label.trim().take(60)
        val labelPart = if (safeLabel.isEmpty()) "" else " | $safeLabel"

        // The timestamp before the first pipe is used for newest-first sorting.
        val entry = "$finishedAtMillis|$date | $averageText км/ч | $distanceText км | $durationText$labelPart"
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val history = loadAndMigrate(prefs)
        history.add(entry)
        store(prefs, history)
        return true
    }

    @Synchronized
    fun getEntries(context: Context): List<String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return loadAndMigrate(prefs)
            .sortedByDescending { it.substringBefore("|").toLongOrNull() ?: 0L }
    }

    @Synchronized
    fun getStatistics(
        context: Context,
        period: StatsPeriod,
        nowMillis: Long = System.currentTimeMillis()
    ): TripStatistics {
        return TripStatisticsCalculator.calculate(getEntries(context), period, nowMillis)
    }

    @Synchronized
    fun clear(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(HISTORY_KEY)
            .remove(LEGACY_HISTORY_KEY)
            .apply()
    }

    private fun loadAndMigrate(prefs: SharedPreferences): MutableSet<String> {
        val history = prefs.getStringSet(HISTORY_KEY, emptySet())
            ?.toMutableSet() ?: mutableSetOf()
        val legacyText = prefs.getString(LEGACY_HISTORY_KEY, "").orEmpty()
        val legacyEntries = legacyText.split("\n").filter { it.isNotBlank() }

        if (legacyEntries.isNotEmpty()) {
            // Legacy widget records have no epoch timestamp; place them below
            // dated records while retaining their original newest-first order.
            legacyEntries.forEachIndexed { index, oldEntry ->
                history.add("${legacyEntries.size - index}|$oldEntry")
            }
            store(prefs, history)
        }
        return history
    }

    private fun store(prefs: SharedPreferences, history: Set<String>) {
        val trimmed = history
            .sortedByDescending { it.substringBefore("|").toLongOrNull() ?: 0L }
            .take(MAX_ENTRIES)
            .toSet()
        prefs.edit()
            .putStringSet(HISTORY_KEY, trimmed)
            .remove(LEGACY_HISTORY_KEY)
            .apply()
    }

    private fun formatDuration(durationMillis: Long): String {
        val totalSeconds = (durationMillis / 1000L).toInt()
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return when {
            hours > 0 -> String.format(Locale.getDefault(), "%d ч %02d мин", hours, minutes)
            minutes > 0 -> "$minutes мин $seconds сек"
            else -> "$seconds сек"
        }
    }
}
