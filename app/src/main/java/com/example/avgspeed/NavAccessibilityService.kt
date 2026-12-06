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
    private var lastLoggedForeground: String? = null

    private val foregroundCheckRunnable = object : Runnable {
        override fun run() {
            val prefs = getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
            if (prefs.getBoolean("AUTO_NAV_WIDGET", false)) {
                val defaults = setOf("com.waze", "com.google.android.apps.maps", "info.mapcam.droid")
                val selected = prefs.getStringSet("NAV_PACKAGES", defaults)?.toSet() ?: defaults
                val foreground = getForegroundPackageFromUsageStats()
                if (foreground != null) {
                    if (foreground != lastLoggedForeground) {
                        lastLoggedForeground = foreground
                        TripDiagnostics.log(this@NavAccessibilityService, "foreground_package_changed", mapOf(
                            "packageName" to foreground,
                            "isSelectedNavigator" to selected.contains(foreground)
                        ))
                    }
                    handleForegroundPackage(foreground, selected)
                }
                TripDiagnostics.logRuntimeSnapshot(this@NavAccessibilityService, "accessibility_watchdog")
            }
            handler.postDelayed(this, 500L)
        }
    }

    private val hideWidgetRunnable = Runnable {
        if (hidePending && wasInSelectedNavigator) {
            val prefs = getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
            // A manual SHOW request made during the hide delay takes precedence
            // over the stale navigator-leave event.
            if (!prefs.getBoolean("WIDGET_MANUAL_OVERRIDE", false)) {
                hideFloatingWidget()
            }
            wasInSelectedNavigator = false
            TripDiagnostics.log(this@NavAccessibilityService, "navigator_hide_delay_elapsed")
        }
        hidePending = false
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        wasInSelectedNavigator = false
        hidePending = false
        handler.removeCallbacks(hideWidgetRunnable)
        handler.removeCallbacks(foregroundCheckRunnable)
        handler.post(foregroundCheckRunnable)
        lastLoggedForeground = null
        TripDiagnostics.log(this, "accessibility_service_connected")
        TripDiagnostics.logRuntimeSnapshot(this, "accessibility_service_connected", force = true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            event.eventType != AccessibilityEvent.TYPE_WINDOWS_CHANGED) return

        val prefs = getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("AUTO_NAV_WIDGET", false)) return
        val defaults = setOf("com.waze", "com.google.android.apps.maps", "info.mapcam.droid")
        val selected = prefs.getStringSet("NAV_PACKAGES", defaults)?.toSet() ?: defaults

        val usageForeground = getForegroundPackageFromUsageStats()
        if (usageForeground != null) {
            handleForegroundPackage(usageForeground, selected)
            return
        }

        // Without Usage Access, accessibility events are the foreground fallback.
        // Our floating widget is a non-focusable overlay, but adding/changing its
        // window can emit an event under this app's package. Prefer the actual
        // focused window underneath it; otherwise ignore a WINDOWS_CHANGED event
        // for our own package rather than treating the overlay as leaving Waze.
        val eventPackage = event.packageName?.toString()
        val rootPackage = rootInActiveWindow?.packageName?.toString()
        val foreground = if (eventPackage == packageName) {
            when {
                rootPackage != null -> rootPackage
                event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED -> return
                else -> eventPackage
            }
        } else {
            eventPackage ?: rootPackage
        } ?: return

        handleForegroundPackage(foreground, selected)
    }

    private fun getForegroundPackageFromUsageStats(): String? {
        if (!hasUsageAccess()) return null
        val usageStats = getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return null
        val now = System.currentTimeMillis()
        val events = usageStats.queryEvents(now - 60_000L, now) ?: return null
        val event = UsageEvents.Event()
        var latestPackage: String? = null
        var latestTimestamp = 0L

        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            val isForegroundEvent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                event.eventType == UsageEvents.Event.ACTIVITY_RESUMED
            } else {
                @Suppress("DEPRECATION")
                event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND
            }
            if (isForegroundEvent && event.timeStamp >= latestTimestamp) {
                latestTimestamp = event.timeStamp
                latestPackage = event.packageName
            }
        }
        return latestPackage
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

    private fun handleForegroundPackage(activePkg: String, selected: Set<String>) {
        val prefs = getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("AUTO_NAV_WIDGET", false)) return

        if (activePkg in selected) {
            handler.removeCallbacks(hideWidgetRunnable)
            hidePending = false
            prefs.edit().putBoolean("WIDGET_MANUAL_OVERRIDE", false).apply()

            if (!wasInSelectedNavigator) {
                TripDiagnostics.log(this, "navigator_entered", mapOf(
                    "packageName" to activePkg,
                    "overlayPermission" to (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)),
                    "widgetServiceAlreadyRunning" to FloatingService.isRunning
                ))
                prefs.edit().putBoolean("NAV_WIDGET_MANUALLY_CLOSED", false).apply()
            }
            wasInSelectedNavigator = true

            val manuallyClosed = prefs.getBoolean("NAV_WIDGET_MANUALLY_CLOSED", false)
            val overlayAllowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
                Settings.canDrawOverlays(this)
            if (!manuallyClosed && overlayAllowed) TripDiagnostics.log(this, "navigator_widget_show_requested", mapOf("packageName" to activePkg, "serviceAlreadyRunning" to FloatingService.isRunning))
            if (!manuallyClosed && overlayAllowed) {
                if (FloatingService.isRunning) {
                    startService(Intent(this, FloatingService::class.java).apply {
                        action = "SHOW_WIDGET"
                    })
                } else {
                    val serviceIntent = Intent(this, FloatingService::class.java)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        startForegroundService(serviceIntent)
                    } else {
                        startService(serviceIntent)
                    }
                }
            }
            return
        }

        if (!wasInSelectedNavigator) return
        TripDiagnostics.log(this, "navigator_leave_detected", mapOf("packageName" to activePkg, "manualOverride" to prefs.getBoolean("WIDGET_MANUAL_OVERRIDE", false)))
        // If the user explicitly showed the widget manually, don't let an
        // old navigator-leave transition hide it again.
        if (prefs.getBoolean("WIDGET_MANUAL_OVERRIDE", false)) {
            wasInSelectedNavigator = false
            hidePending = false
            handler.removeCallbacks(hideWidgetRunnable)
            return
        }
        // Ignore keyboards: they are transient windows, not an app switch.
        if (activePkg.contains("inputmethod")) return

        // Leaving the navigator ends the manual-close suppression period.
        // Clear it immediately, even while the widget's hide-delay is pending,
        // so a quick return to the navigator can show the widget again.
        prefs.edit().putBoolean("NAV_WIDGET_MANUALLY_CLOSED", false).apply()

        // The foreground package is polled every 500 ms. Start the hide
        // countdown only once; restarting it on every poll prevents any
        // non-zero delay from ever expiring.
        if (hidePending) return

        hidePending = true
        val delaySeconds = prefs.getInt("NAV_WIDGET_HIDE_DELAY_SEC", 15).coerceIn(0, 200)
        TripDiagnostics.log(this, "navigator_hide_timer_scheduled", mapOf("delaySeconds" to delaySeconds))
        if (delaySeconds == 0) {
            hideWidgetRunnable.run()
        } else {
            handler.postDelayed(hideWidgetRunnable, delaySeconds * 1000L)
        }
    }

    private fun hideFloatingWidget() {
        TripDiagnostics.log(this, "navigator_hide_widget_request", mapOf("serviceRunning" to FloatingService.isRunning))
        if (FloatingService.isRunning) {
            startService(Intent(this, FloatingService::class.java).apply {
                action = "HIDE_WIDGET"
            })
        }
    }

    override fun onInterrupt() {
        TripDiagnostics.log(this, "accessibility_service_interrupted")
        handler.removeCallbacks(hideWidgetRunnable)
        hidePending = false
        wasInSelectedNavigator = false

        // An accessibility interruption is not the same as the user disabling
        // this service. Keep the foreground watchdog alive so automatic widget
        // detection resumes after a transient system interruption.
        handler.removeCallbacks(foregroundCheckRunnable)
        handler.post(foregroundCheckRunnable)
    }

    override fun onDestroy() {
        TripDiagnostics.log(this, "accessibility_service_destroyed")
        handler.removeCallbacks(hideWidgetRunnable)
        handler.removeCallbacks(foregroundCheckRunnable)
        hidePending = false
        wasInSelectedNavigator = false
        super.onDestroy()
    }
}
