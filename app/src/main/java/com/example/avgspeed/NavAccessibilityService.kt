package com.example.avgspeed

import android.accessibilityservice.AccessibilityService
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent

class NavAccessibilityService : AccessibilityService() {

    private var lastPackage = ""
    private var closedForCurrentSession = false
    private val handler = Handler(Looper.getMainLooper())
    private val closeRunnable = Runnable {
        if (FloatingService.isRunning) {
            stopService(Intent(this, FloatingService::class.java))
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName || pkg == "com.android.systemui") return

        val prefs = getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
        val defaultApps = setOf("com.waze", "com.google.android.apps.maps", "info.mapcam.droid")
        val selectedApps = prefs.getStringSet("NAV_PACKAGES", defaultApps) ?: defaultApps

        if (pkg in selectedApps) {
            handler.removeCallbacks(closeRunnable)
            if (pkg != lastPackage) closedForCurrentSession = false

            if (prefs.getBoolean("AUTO_LAUNCH_NAV", false) && !FloatingService.isRunning && !closedForCurrentSession) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)) {
                    try {
                        val launchIntent = Intent(this, MainActivity::class.java).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                            putExtra("AUTO_START_WIDGET", true)
                        }
                        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                        val pi = PendingIntent.getActivity(this, 101, launchIntent, flags)
                        val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
                        am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 50, pi)
                        closedForCurrentSession = true
                    } catch (_: Exception) {}
                }
            }
        } else {
            closedForCurrentSession = false
            if (lastPackage in selectedApps && FloatingService.isRunning) {
                handler.removeCallbacks(closeRunnable)
                handler.postDelayed(closeRunnable, 3500L)
            }
        }
        lastPackage = pkg
    }

    override fun onInterrupt() {
        handler.removeCallbacks(closeRunnable)
    }
}
