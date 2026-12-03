package com.example.avgspeed

import android.accessibilityservice.AccessibilityService
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent

class NavAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var wasInSelectedNavigator = false
    private var hidePending = false
    private var lastHandledDestroyTimestamp = 0L

    private data class ForegroundSnapshot(
        val packageName: String?,
        val selectedNavigatorWasDestroyed: Boolean
    )

    private val foregroundCheckRunnable = object : Runnable {
        override fun run() {
            val prefs = getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
            if (prefs.getBoolean("AUTO_NAV_WIDGET", false)) {
                val defaults = setOf("com.waze", "com.google.android.apps.maps", "info.mapcam.droid")
                val selected = prefs.getStringSet("NAV_PACKAGES", defaults)?.toSet() ?: defaults
                val snapshot = getForegroundSnapshot(selected)
                snapshot?.let {
                    handleForegroundPackage(it.packageName, it.selectedNavigatorWasDestroyed)
                }
            }
            handler.postDelayed(this, 500L)
        }
    }

    private val hideWidgetRunnable = Runnable {
        if (hidePending && wasInSelectedNavigator) {
            stopFloatingWidget()
            wasInSelectedNavigator = false
        }
        hidePending = false
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        handler.removeCallbacks(foregroundCheckRunnable)
        handler.post(foregroundCheckRunnable)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val type = event.eventType
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            type != AccessibilityEvent.TYPE_WINDOWS_CHANGED) return

        val prefs = getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("AUTO_NAV_WIDGET", false)) return
        val defaults = setOf("com.waze", "com.google.android.apps.maps", "info.mapcam.droid")
        val selected = prefs.getStringSet("NAV_PACKAGES", defaults)?.toSet() ?: defaults

        // UsageStats is the primary source; accessibility events are a fallback.
        val snapshot = getForegroundSnapshot(selected)
        val foreground = snapshot?.packageName
            ?: event.packageName?.toString()
            ?: rootInActiveWindow?.packageName?.toString()
            ?: return
        handleForegroundPackage(foreground, snapshot?.selectedNavigatorWasDestroyed ?: false)
    }

    private fun getForegroundSnapshot(selected: Set<String>): ForegroundSnapshot? {
        if (!hasUsageAccess()) return null
        val usageStats = getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return null

        val now = System.currentTimeMillis()
        val events = usageStats.queryEvents(now - 60_000L, now) ?: return null
        val event = UsageEvents.Event()
        var latestForegroundPackage: String? = null
        var latestForegroundTime = 0L
        var latestSelectedResumeTime = 0L
        var latestSelectedDestroyTime = 0L

        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            val pkg = event.packageName ?: continue
            val timestamp = event.timeStamp

            val isResume = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                event.eventType == UsageEvents.Event.ACTIVITY_RESUMED
            } else {
                @Suppress("DEPRECATION")
                event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND
            }

            if (isResume && timestamp >= latestForegroundTime) {
                latestForegroundTime = timestamp
                latestForegroundPackage = pkg
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && pkg in selected) {
                if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED &&
                    timestamp > latestSelectedResumeTime) {
                    latestSelectedResumeTime = timestamp
                }
                if (event.eventType == UsageEvents.Event.ACTIVITY_DESTROYED &&
                    timestamp > latestSelectedDestroyTime) {
                    latestSelectedDestroyTime = timestamp
                }
            }
        }

        val destroyedAfterLeaving = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            latestSelectedDestroyTime > lastHandledDestroyTimestamp &&
            latestSelectedDestroyTime > latestSelectedResumeTime &&
            latestForegroundPackage?.let { it !in selected } == true

        if (destroyedAfterLeaving) {
            lastHandledDestroyTimestamp = latestSelectedDestroyTime
        }
        return ForegroundSnapshot(latestForegroundPackage, destroyedAfterLeaving)
    }

    private fun hasUsageAccess(): Boolean {
        val appOps = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        @Suppress("DEPRECATION")
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                android.os.Process.myUid(),
                packageName
            )
        } else {
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                android.os.Process.myUid(),
                packageName
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private fun handleForegroundPackage(
        activePkg: String?,
        selectedNavigatorWasDestroyed: Boolean
    ) {
        val prefs = getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("AUTO_NAV_WIDGET", false)) return

        val defaults = setOf("com.waze", "com.google.android.apps.maps", "info.mapcam.droid")
        val selected = prefs.getStringSet("NAV_PACKAGES", defaults)?.toSet() ?: defaults

        if (activePkg != null && activePkg in selected) {
            handler.removeCallbacks(hideWidgetRunnable)
            hidePending = false

            if (!wasInSelectedNavigator) {
                prefs.edit().putBoolean("NAV_WIDGET_MANUALLY_CLOSED", false).apply()
            }
            wasInSelectedNavigator = true

            val manuallyClosed = prefs.getBoolean("NAV_WIDGET_MANUALLY_CLOSED", false)
            val overlayAllowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
                Settings.canDrawOverlays(this)

            if (!manuallyClosed && overlayAllowed && !FloatingService.isRunning) {
                val serviceIntent = Intent(this, FloatingService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(serviceIntent)
                } else {
                    startService(serviceIntent)
                }
            }
            return
        }

        if (!wasInSelectedNavigator) return
        if (activePkg?.contains("inputmethod") == true) return

        // Back/Recents removal may destroy the navigator activity. In that case
        // hide immediately; ordinary app switching keeps the 30-second grace.
        if (selectedNavigatorWasDestroyed) {
            handler.removeCallbacks(hideWidgetRunnable)
            hidePending = false
            stopFloatingWidget()
            wasInSelectedNavigator = false
            return
        }

        if (!hidePending) {
            hidePending = true
            handler.postDelayed(hideWidgetRunnable, 30_000L)
        }
    }

    private fun stopFloatingWidget() {
        if (FloatingService.isRunning) {
            stopService(Intent(this, FloatingService::class.java))
        }
    }

    override fun onInterrupt() {
        handler.removeCallbacks(hideWidgetRunnable)
        handler.removeCallbacks(foregroundCheckRunnable)
        hidePending = false
        wasInSelectedNavigator = false
    }

    override fun onDestroy() {
        handler.removeCallbacks(hideWidgetRunnable)
        handler.removeCallbacks(foregroundCheckRunnable)
        hidePending = false
        wasInSelectedNavigator = false
        super.onDestroy()
    }
}
