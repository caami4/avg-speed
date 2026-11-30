package com.example.avgspeed

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent

class NavAccessibilityService : AccessibilityService() {

    private var lastPackage = ""
    private var closedForCurrentSession = false

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName || pkg == "com.android.systemui") return

        val prefs = getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("AUTO_LAUNCH_NAV", false)) return

        val defaultApps = setOf("com.waze", "com.google.android.apps.maps", "info.mapcam.droid")
        val selectedApps = prefs.getStringSet("NAV_PACKAGES", defaultApps) ?: defaultApps

        if (pkg in selectedApps) {
            if (pkg != lastPackage) {
                closedForCurrentSession = false
            }
            if (!FloatingService.isRunning && !closedForCurrentSession) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)) {
                    val launchIntent = Intent(this, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                        putExtra("AUTO_START_WIDGET", true)
                    }
                    startActivity(launchIntent)
                    closedForCurrentSession = true
                }
            }
        } else {
            closedForCurrentSession = false
        }
        lastPackage = pkg
    }

    override fun onInterrupt() {}
}
