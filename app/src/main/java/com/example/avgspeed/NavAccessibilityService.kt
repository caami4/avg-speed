package com.example.avgspeed

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent

class NavAccessibilityService : AccessibilityService() {

    private var wasInNav = false
    private val handler = Handler(Looper.getMainLooper())
    private val closeRunnable = Runnable {
        if (FloatingService.isRunning) {
            stopService(Intent(this, FloatingService::class.java))
            wasInNav = false
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val type = event.eventType
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            type != AccessibilityEvent.TYPE_WINDOWS_CHANGED) return

        val activePkg = rootInActiveWindow?.packageName?.toString()
            ?: event.packageName?.toString()
            ?: return

        if (activePkg == packageName ||
            activePkg == "com.android.systemui" ||
            activePkg.contains("inputmethod")) return

        val prefs = getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
        val defaultApps = setOf("com.waze", "com.google.android.apps.maps", "info.mapcam.droid")
        val selectedApps = prefs.getStringSet("NAV_PACKAGES", defaultApps) ?: defaultApps

        if (activePkg in selectedApps) {
            wasInNav = true
            handler.removeCallbacks(closeRunnable)
        } else if (wasInNav && FloatingService.isRunning) {
            handler.removeCallbacks(closeRunnable)
            handler.postDelayed(closeRunnable, 3000L)
        }
    }

    override fun onInterrupt() {
        handler.removeCallbacks(closeRunnable)
    }
}
