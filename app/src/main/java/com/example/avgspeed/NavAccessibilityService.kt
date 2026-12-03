package com.example.avgspeed

import android.accessibilityservice.AccessibilityService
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

    private val hideWidgetRunnable = Runnable {
        if (hidePending && wasInSelectedNavigator) {
            if (FloatingService.isRunning) {
                stopService(Intent(this, FloatingService::class.java))
            }
            wasInSelectedNavigator = false
        }
        hidePending = false
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return

        val type = event.eventType
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            type != AccessibilityEvent.TYPE_WINDOWS_CHANGED) return

        // Prefer the package that generated the event. The active root window can
        // temporarily belong to an overlay or another window.
        val activePkg = event.packageName?.toString()
            ?: rootInActiveWindow?.packageName?.toString()
            ?: return

        val prefs = getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("AUTO_NAV_WIDGET", false)) return

        val defaults = setOf("com.waze", "com.google.android.apps.maps", "info.mapcam.droid")
        val selected = prefs.getStringSet("NAV_PACKAGES", defaults)?.toSet() ?: defaults

        if (activePkg in selected) {
            handler.removeCallbacks(hideWidgetRunnable)
            hidePending = false

            // Clear the manual-close lock only when a new navigation session begins.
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

        // Every non-navigator foreground transition, including the Home screen,
        // is treated as a temporary switch. Keep the bubble for 30 seconds.
        // Returning to any selected navigator cancels this pending hide above.
        if (activePkg == "com.android.systemui" || activePkg.contains("inputmethod")) {
            return
        }

        // Schedule only once. Repeated events must not restart the 30-second timer.
        if (!hidePending) {
            hidePending = true
            handler.postDelayed(hideWidgetRunnable, 30_000L)
        }
    }

    override fun onInterrupt() {
        handler.removeCallbacks(hideWidgetRunnable)
        hidePending = false
    }

    override fun onDestroy() {
        handler.removeCallbacks(hideWidgetRunnable)
        hidePending = false
        super.onDestroy()
    }
}
