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

    private val hideWidgetRunnable = Runnable {
        val prefs = getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
        // If a selected navigator became foreground again, its event cancels this runnable.
        if (wasInSelectedNavigator && FloatingService.isRunning) {
            stopService(Intent(this, FloatingService::class.java))
        }
        wasInSelectedNavigator = false
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val type = event.eventType
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            type != AccessibilityEvent.TYPE_WINDOWS_CHANGED) return

        val activePkg = rootInActiveWindow?.packageName?.toString()
            ?: event.packageName?.toString()
            ?: return

        // Ignore our own UI, system UI and keyboard. These are transient overlays,
        // not evidence that the user closed the navigation app.
        if (activePkg == packageName || activePkg == "com.android.systemui" ||
            activePkg.contains("inputmethod")) return

        val prefs = getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("AUTO_NAV_WIDGET", false)) return

        val defaults = setOf("com.waze", "com.google.android.apps.maps", "info.mapcam.droid")
        val selected = prefs.getStringSet("NAV_PACKAGES", defaults)?.toSet() ?: defaults

        if (activePkg in selected) {
            handler.removeCallbacks(hideWidgetRunnable)

            // A new navigator session clears the manual-close lock. While the same
            // session is active, manually closing the bubble must not reopen it.
            if (!wasInSelectedNavigator) {
                prefs.edit().putBoolean("NAV_WIDGET_MANUALLY_CLOSED", false).apply()
            }
            wasInSelectedNavigator = true

            val manuallyClosed = prefs.getBoolean("NAV_WIDGET_MANUALLY_CLOSED", false)
            val overlayAllowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)
            if (!manuallyClosed && overlayAllowed && !FloatingService.isRunning) {
                val serviceIntent = Intent(this, FloatingService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(serviceIntent)
                else startService(serviceIntent)
            }
        } else if (wasInSelectedNavigator) {
            // Keep the widget during brief app switches. Any selected navigator
            // returning within 60 seconds cancels this pending hide.
            handler.removeCallbacks(hideWidgetRunnable)
            handler.postDelayed(hideWidgetRunnable, 60_000L)
        }
    }

    override fun onInterrupt() {
        handler.removeCallbacks(hideWidgetRunnable)
    }

    override fun onDestroy() {
        handler.removeCallbacks(hideWidgetRunnable)
        super.onDestroy()
    }
}
