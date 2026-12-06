package com.example.avgspeed

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.location.Location
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

class FloatingService : Service() {

    companion object {
        @Volatile var isRunning = false
        @Volatile var isWidgetVisible = false

        @Volatile private var latestAcceptedLocation: Location? = null

        fun latestGpsFix(): Location? = latestAcceptedLocation?.let { Location(it) }
    }

    private lateinit var windowManager: WindowManager
    private lateinit var windowParams: WindowManager.LayoutParams
    private lateinit var rootContainer: FrameLayout
    private lateinit var contentLayout: LinearLayout
    private lateinit var tvSpeed: TextView
    private lateinit var tvSubInfo: TextView
    private lateinit var tvHint: TextView
    private lateinit var btnCloseX: TextView
    private lateinit var fusedClient: FusedLocationProviderClient
    private var tts: TextToSpeech? = null

    // Use WindowManager ownership (parent), not isAttachedToWindow, which can
    // briefly be false while an addView operation is already in progress.
    private fun clampWidgetPosition(persist: Boolean): Boolean {
        if (!::windowParams.isInitialized) return false
        val metrics = resources.displayMetrics
        val clamped = WidgetPositionBounds.clamp(
            x = windowParams.x,
            y = windowParams.y,
            screenWidth = metrics.widthPixels,
            screenHeight = metrics.heightPixels,
            widgetWidth = windowParams.width,
            widgetHeight = windowParams.height
        )
        if (clamped.x == windowParams.x && clamped.y == windowParams.y) return false

        val oldX = windowParams.x
        val oldY = windowParams.y
        windowParams.x = clamped.x
        windowParams.y = clamped.y
        if (persist) {
            getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE).edit()
                .putInt("WIDGET_X", clamped.x)
                .putInt("WIDGET_Y", clamped.y)
                .apply()
        }
        TripDiagnostics.log(this, "widget_position_clamped", mapOf(
            "oldX" to oldX, "oldY" to oldY,
            "x" to clamped.x, "y" to clamped.y,
            "screenWidth" to metrics.widthPixels, "screenHeight" to metrics.heightPixels,
            "widgetWidth" to windowParams.width, "widgetHeight" to windowParams.height
        ))
        return true
    }

    private fun showWidgetView() {
        if (!::rootContainer.isInitialized || !::windowManager.isInitialized) return
        clampWidgetPosition(persist = true)
        if (rootContainer.parent == null) {
            windowManager.addView(rootContainer, windowParams)
            isWidgetVisible = true
            TripDiagnostics.log(this, "widget_shown", mapOf(
                "x" to windowParams.x, "y" to windowParams.y,
                "sizeDp" to widgetSizeDp, "alphaPercent" to widgetAlphaPct,
                "circle" to isCircle,
                "newStyle" to getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE).getBoolean("WIDGET_STYLE_NEW", false)
            ))
        } else {
            isWidgetVisible = true
        }
        updateWidgetLayout()
    }

    private fun hideWidgetView() {
        if (!::rootContainer.isInitialized || !::windowManager.isInitialized) {
            isWidgetVisible = false
            return
        }
        if (rootContainer.parent != null) {
            TripDiagnostics.log(this, "widget_hidden", mapOf("x" to windowParams.x, "y" to windowParams.y))
            try {
                windowManager.removeView(rootContainer)
            } catch (_: IllegalArgumentException) {
                // Already removed by a previous HIDE request.
            }
        }
        isWidgetVisible = rootContainer.parent != null
    }

    /**
     * GPS is needed while the widget is visible for automatic zone detection,
     * or while a manual measurement / track recording is active.
     */
    private fun refreshLocationUpdates() {
        if (!::fusedClient.isInitialized) return

        val widgetVisible = ::rootContainer.isInitialized && rootContainer.parent != null
        val shouldListen = isTracking || isRecordingZoneTrack || (useLatviaZones && widgetVisible)

        if (!shouldListen) {
            if (gpsUpdatesRequested) {
                fusedClient.removeLocationUpdates(locationCallback)
                TripDiagnostics.log(this, "gps_updates_stopped", mapOf("reason" to "not_needed"))
                gpsUpdatesRequested = false
                gpsRequestIntervalMillis = 0L
            }
            return
        }

        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            TripDiagnostics.log(this, "gps_request_blocked", mapOf("reason" to "fine_location_permission_missing"))
            return
        }

        val interval = if (isTracking || isRecordingZoneTrack) 1000L else 1500L
        if (!gpsUpdatesRequested || gpsRequestIntervalMillis != interval) {
            if (gpsUpdatesRequested) {
                fusedClient.removeLocationUpdates(locationCallback)
                TripDiagnostics.log(this, "gps_updates_reconfigured", mapOf("newIntervalMs" to interval))
            }
            val minInterval = if (isTracking || isRecordingZoneTrack) 500L else 1000L
            val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, interval)
                .setMinUpdateIntervalMillis(minInterval)
                .build()
            fusedClient.requestLocationUpdates(request, locationCallback, Looper.getMainLooper())
            gpsUpdatesRequested = true
            gpsRequestIntervalMillis = interval
            TripDiagnostics.log(this, "gps_updates_started", mapOf("intervalMs" to interval, "tracking" to isTracking, "trackingMode" to trackingMode, "recordingRoute" to isRecordingZoneTrack, "widgetVisible" to widgetVisible))
        }
    }

    private var isCircle = true
    private var widgetSizeDp = 110
    private var widgetAlphaPct = 90
    private var speedLimit = 90
    private var speedBonus = 0

    private var isTracking = false
    private var trackingMode = "NONE" // NONE, MANUAL, AUTO_ZONE
    private var hasFirstFix = false
    private var measurementStartElapsedRealtime = 0L
    private var totalDistance = 0f
    private var currentSpeedKmh = 0
    private var lastLocation: Location? = null
    private var lastProcessedLocation: Location? = null
    private val gpsFixFilter = GpsFixFilter()
    private val tripDistanceAccumulator = GpsDistanceAccumulator()
    private val routeRecordingGuard = GpsRouteRecordingGuard()
    private var lastGpsDecision: GpsDecision? = null
    private var gpsUpdatesRequested = false
    private var gpsRequestIntervalMillis = 0L
    private var lastMoveTime = 0L
    private var lastVoiceTime = 0L
    private var isRecordingZoneTrack = false
    private var zonePassDistance = 0f
    private var zonePassStartElapsedRealtime = 0L
    private var lastRadarProgressLogElapsed = 0L
    private var zoneLastLocation: Location? = null

    private var lastTapTime = 0L
    private var isLongClosed = false

    private val handler = Handler(Looper.getMainLooper())
    private val longPressRunnable = Runnable {
        isLongClosed = true
        TripDiagnostics.log(this, "widget_manually_closed")
        getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE).edit()
            .putBoolean("NAV_WIDGET_MANUALLY_CLOSED", true).apply()
        Toast.makeText(this, "Виджет закрыт", Toast.LENGTH_SHORT).show()
        stopSelf()
    }

    private val timerRunnable = object : Runnable {
        override fun run() {
            if (isTracking) {
                val now = SystemClock.elapsedRealtime()
                if (useAutoReset && hasFirstFix && lastMoveTime > 0L && (now - lastMoveTime) > 180000L) {
                    Toast.makeText(this@FloatingService, "Авто-сброс (стоянка > 3 мин)", Toast.LENGTH_SHORT).show()
                    stopTrackingAndSave(saveToHistory = false)
                    return
                }

                val elapsedMs = if (hasFirstFix) (now - measurementStartElapsedRealtime).coerceAtLeast(0L) else 0L
                val totalSec = (elapsedMs / 1000).toInt()
                val timeStr = String.format(Locale.US, "%02d:%02d", totalSec / 60, totalSec % 60)
                            val prefs = getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
            val infoLines = mutableListOf<String>()
            if (prefs.getBoolean("WIDGET_SHOW_CURRENT", true)) infoLines.add("$currentSpeedKmh км/ч")
            if (prefs.getBoolean("WIDGET_SHOW_DISTANCE", true)) {
                infoLines.add(String.format(Locale.US, "%.2f км", totalDistance / 1000f))
            }
            if (prefs.getBoolean("WIDGET_SHOW_REMAINING", false) && activePass != null) {
                val remainingKm = (activePass!!.zone.lengthKm() - zonePassDistance / 1000f).coerceAtLeast(0f)
                infoLines.add("Ост. ${String.format(Locale.US, "%.1f", remainingKm)} км")
            }
            if (prefs.getBoolean("WIDGET_SHOW_TIME", true)) infoLines.add(timeStr)
            if (prefs.getBoolean("WIDGET_SHOW_ROUTE", false) && activePass != null) {
                infoLines.add(activePass!!.zone.name)
            }
            tvSubInfo.text = infoLines.chunked(3).joinToString("\n") { it.joinToString(" • ") }

 if (hasFirstFix) {
                    val elapsedHours = elapsedMs / 3600000.0
                    if (elapsedHours > 0.0001) {
                        val avgSpeed = (totalDistance / 1000.0) / elapsedHours
                        tvSpeed.text = String.format(Locale.US, "%.1f", avgSpeed)
                        checkLimitAndAdvice(avgSpeed)
                    }
                }
                handler.postDelayed(this, 400)
            }
        }
    }

    /**
     * Accept only fresh, reasonably accurate GPS fixes and reject impossible jumps.
     * This one gate protects manual distance, zone progress, and recorded polylines.
     */
    private fun isUsableGpsFix(location: Location): Boolean {
        val decision = gpsFixFilter.accept(
            location.toGpsSample(),
            SystemClock.elapsedRealtimeNanos()
        )
        lastGpsDecision = decision
        if (!decision.accepted) return false
        lastProcessedLocation = Location(location)
        latestAcceptedLocation = Location(location)
        return true
    }

    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            if (!isTracking && !useLatviaZones && !isRecordingZoneTrack) return
            for (location in result.locations) {
                val usable = isUsableGpsFix(location)
                val decision = lastGpsDecision
                TripDiagnostics.logLocationSample(this@FloatingService, "floating_service", location, decision, usable)
                TripDiagnostics.logRuntimeSnapshot(this@FloatingService, "floating_service_gps")
                if (!usable) {
                    if (decision?.rejectReason != null) TripDiagnostics.log(this@FloatingService, "gps_fix_rejected", mapOf("reason" to decision.rejectReason.name))
                    continue
                }
                if (decision == null) continue
                val sample = location.toGpsSample()

                if (decision.segmentBreak == GpsSegmentBreak.GPS_GAP) {
                    TripDiagnostics.log(this@FloatingService, "gps_segment_break", mapOf("gapSeconds" to decision.deltaSeconds))
                    currentSpeedKmh = 0
                    zoneLastLocation = null
                }
                if (isRecordingZoneTrack) {
                    val wasValid = routeRecordingGuard.isValid
                    routeRecordingGuard.onDecision(decision)
                    if (wasValid && !routeRecordingGuard.isValid) {
                        TripDiagnostics.log(this@FloatingService, "gps_track_recording_invalidated", mapOf("reason" to "gps_gap"))
                        getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE).edit()
                            .putBoolean("ZONE_TRACK_INVALID", true).apply()
                        Toast.makeText(this@FloatingService,
                            "Запись трека прервана: длительная потеря GPS. Начните запись заново.",
                            Toast.LENGTH_LONG).show()
                    }
                }

                currentSpeedKmh = if (location.hasSpeed()) {
                    (location.speed * 3.6f).toInt()
                } else if (decision.deltaSeconds > 0.0) {
                    (decision.stepDistanceMeters / decision.deltaSeconds * 3.6).toInt()
                } else 0
                if (currentSpeedKmh > 2) lastMoveTime = SystemClock.elapsedRealtime()

                if (isTracking) {
                    if (!hasFirstFix) {
                        hasFirstFix = true
                        lastMoveTime = SystemClock.elapsedRealtime()
                        measurementStartElapsedRealtime = SystemClock.elapsedRealtime()
                        lastLocation = location
                        tripDistanceAccumulator.onAccepted(sample, decision)
                        if (currentSpeedKmh > 0) {
                            tvSpeed.text = String.format(Locale.US, "%.1f", currentSpeedKmh.toDouble())
                        }
                    } else {
                        tripDistanceAccumulator.onAccepted(sample, decision)
                        totalDistance = tripDistanceAccumulator.totalDistanceMeters
                        lastLocation = location
                        if (decision.stepDistanceMeters >= 2.5f) lastMoveTime = SystemClock.elapsedRealtime()
                    }
                }

                if (isRecordingZoneTrack) appendZoneTrackPoint(location)

                val pass = activePass
                if (pass != null) {
                    val onRoute = LatviaSpeedZones.isLocationOnRecordedRoute(
                        pass.zone, location.latitude, location.longitude
                    )
                    if (!onRoute) {
                        zoneLastLocation = null
                    } else {
                        val previous = zoneLastLocation
                        if (previous == null || decision.segmentBreak != null) {
                            zoneLastLocation = location
                        } else {
                            val zoneStep = previous.distanceTo(location)
                            val deltaSeconds = (location.elapsedRealtimeNanos - previous.elapsedRealtimeNanos) /
                                1_000_000_000.0
                            if (deltaSeconds in 0.0..15.0 && zoneStep >= 2.5f && zoneStep <= 100f) {
                                zonePassDistance += zoneStep
                                zoneLastLocation = location
                            } else if (deltaSeconds > 15.0 || zoneStep > 100f) {
                                zoneLastLocation = location
                            }
                        }
                    }
                }
                handleLatviaZones(location)
            }
        }
    }

    private fun handleLatviaZones(loc: android.location.Location) {
        if (!useLatviaZones) return
        val pass = activePass
        if (pass == null) {
            // Suppress a just-finished zone until the car moves away from the finish point.
            // This prevents GPS jitter from immediately starting the same zone again,
            // while still allowing a genuine U-turn and reverse pass.
            val completedZone = recentlyCompletedZone
            val completedAt = recentlyCompletedAt
            val ignoredZoneId = if (completedZone != null && completedAt != null) {
                val movedAway = completedAt.distanceTo(loc) >= 25f
                val cooldownPassed = System.currentTimeMillis() - recentlyCompletedAtTime >= 8000L
                val stillOnRoad = LatviaSpeedZones.isLocationOnRecordedRoute(
                    completedZone, loc.latitude, loc.longitude
                )
                if (movedAway && cooldownPassed && stillOnRoad) {
                    recentlyCompletedZone = null
                    recentlyCompletedAt = null
                    recentlyCompletedAtTime = 0L
                    null
                } else {
                    completedZone.id
                }
            } else null
            val entered = LatviaSpeedZones.checkGateEntry(
                this, loc, 80f, ignoredZoneId
            )
 if (entered != null) {
                TripDiagnostics.log(this, "radar_zone_entered", mapOf(
                    "zoneId" to entered.zone.id,
                    "zoneName" to entered.zone.name,
                    "speedLimit" to entered.zone.limit,
                    "direction" to entered.directionLabel,
                    "existingManualMeasurement" to (trackingMode == "MANUAL")
                ))
                activePass = entered
                zonePassDistance = 0f
                lastRadarProgressLogElapsed = 0L
                zonePassStartElapsedRealtime = SystemClock.elapsedRealtime()
                zoneLastLocation = loc
                minDistToTarget = LatviaSpeedZones.distanceMeters(loc.latitude, loc.longitude, entered.targetLat, entered.targetLon)
                if (!isTracking) {
                    savedLimitBeforeZone = speedLimit
                    speedLimit = entered.zone.limit
                    totalDistance = 0f
                    tripDistanceAccumulator.reset()
                    tripDistanceAccumulator.onAccepted(
                        loc.toGpsSample(),
                        GpsDecision(true, segmentBreak = GpsSegmentBreak.FIRST_FIX)
                    )
                    measurementStartElapsedRealtime = SystemClock.elapsedRealtime()
                    lastMoveTime = measurementStartElapsedRealtime
                    lastLocation = loc
                    hasFirstFix = true
                    isTracking = true
                    trackingMode = "AUTO_ZONE"
                    handler.post(timerRunnable)
                } else if (trackingMode == "MANUAL") {
                    // Manual measurement remains authoritative; zone only supplies progress information.
                    lastLocation = loc
                }
                Toast.makeText(this, "🇱🇻 Старт: ${entered.directionLabel} (${entered.zone.limit} км/ч)", Toast.LENGTH_LONG).show(); playAlertBeep()
            }
        } else {
            if (!LatviaSpeedZones.isLocationOnRecordedRoute(pass.zone, loc.latitude, loc.longitude)) return
            val distToEnd = LatviaSpeedZones.distanceMeters(loc.latitude, loc.longitude, pass.targetLat, pass.targetLon)
            if (distToEnd < minDistToTarget) minDistToTarget = distToEnd

            val headingAligned = LatviaSpeedZones.isHeadingAlignedWithPass(
                loc, pass.zone, pass.targetLat, pass.targetLon
            )
            val progressLogNow = SystemClock.elapsedRealtime()
            if (progressLogNow - lastRadarProgressLogElapsed >= 15_000L) {
                lastRadarProgressLogElapsed = progressLogNow
                TripDiagnostics.log(this, "radar_zone_progress", mapOf(
                    "zoneId" to pass.zone.id,
                    "zoneName" to pass.zone.name,
                    "distanceMeters" to zonePassDistance,
                    "distanceToFinishMeters" to distToEnd,
                    "minimumDistanceToFinishMeters" to minDistToTarget,
                    "headingAligned" to headingAligned,
                    "currentSpeedKmh" to currentSpeedKmh
                ))
            }
            // Confirm enough route progress and, when available, the vehicle's course
            // before finishing. Unknown low-speed course does not block a valid finish.
            if (distToEnd <= 80f && zonePassDistance >= 100f && headingAligned != false) {
                val elapsedMillis = (SystemClock.elapsedRealtime() - zonePassStartElapsedRealtime).coerceAtLeast(0L)
                val hours = elapsedMillis / 3600000.0
                val avg = if (hours > 0.0001) (zonePassDistance / 1000.0) / hours else 0.0
                TripHistory.saveWithDuration(
                    context = this,
                    distanceMeters = zonePassDistance,
                    durationMillis = elapsedMillis,
                    finishedAtMillis = System.currentTimeMillis(),
                    label = "Радар: ${pass.zone.name}"
                )
                TripDiagnostics.log(this, "radar_zone_finished", mapOf(
                    "zoneId" to pass.zone.id,
                    "zoneName" to pass.zone.name,
                    "distanceMeters" to zonePassDistance,
                    "durationMs" to elapsedMillis,
                    "averageSpeedKmh" to avg,
                    "minimumDistanceToFinishMeters" to minDistToTarget,
                    "headingAligned" to headingAligned
                ))
                Toast.makeText(this, "🏁 Финиш ${pass.zone.name}: ср. ${String.format("%.1f", avg)} км/ч", Toast.LENGTH_LONG).show(); playAlertBeep()
                recentlyCompletedZone = pass.zone
                recentlyCompletedAt = Location(loc)
                recentlyCompletedAtTime = System.currentTimeMillis()
                activePass = null
                zoneLastLocation = null
                lastRadarProgressLogElapsed = 0L
                minDistToTarget = Float.MAX_VALUE
                if (trackingMode == "AUTO_ZONE") {
                    savedLimitBeforeZone?.let { speedLimit = it }
                    savedLimitBeforeZone = null
                    isTracking = false
                    trackingMode = "NONE"
                    handler.removeCallbacks(timerRunnable)
                }
                updateWidgetLayout()
            } else if (distToEnd - minDistToTarget > 250f) {
                TripDiagnostics.log(this, "radar_zone_pass_aborted", mapOf(
                    "zoneId" to pass.zone.id,
                    "zoneName" to pass.zone.name,
                    "distanceMeters" to zonePassDistance,
                    "distanceToFinishMeters" to distToEnd,
                    "minimumDistanceToFinishMeters" to minDistToTarget
                ))
                savedLimitBeforeZone?.let { speedLimit = it }
                activePass = null
                zoneLastLocation = null
                lastRadarProgressLogElapsed = 0L
                zonePassDistance = 0f
                savedLimitBeforeZone = null
                minDistToTarget = Float.MAX_VALUE
                if (trackingMode == "AUTO_ZONE") {
                    isTracking = false
                    trackingMode = "NONE"
                    hasFirstFix = false
                    handler.removeCallbacks(timerRunnable)
                    refreshLocationUpdates()
                }
                updateWidgetLayout()
            }
        }
    }

    private var useYellowZone = true
    private var useAutoReset = true
    private var useLatviaZones = true
    private var activePass: ActiveZonePass? = null
    private var savedLimitBeforeZone: Int? = null
    private var minDistToTarget = Float.MAX_VALUE
    private var recentlyCompletedZone: SpeedZone? = null
    private var recentlyCompletedAt: Location? = null
    private var recentlyCompletedAtTime = 0L

    private fun appendZoneTrackPoint(location: Location) {
        if (!routeRecordingGuard.isValid) return
        if (!location.hasAccuracy() || location.accuracy > 35f) return
        val prefs = getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
        val arr = try {
            org.json.JSONArray(prefs.getString("ZONE_TRACK_POINTS", "[]") ?: "[]")
        } catch (_: Exception) { org.json.JSONArray() }
        val last = if (arr.length() > 0) arr.optJSONObject(arr.length() - 1) else null
        if (last != null) {
            val distance = LatviaSpeedZones.distanceMeters(
                last.optDouble("lat"), last.optDouble("lon"),
                location.latitude, location.longitude
            )
            if (distance < 4f) return
        }
        arr.put(org.json.JSONObject().put("lat", location.latitude).put("lon", location.longitude))
        prefs.edit().putString("ZONE_TRACK_POINTS", arr.toString()).apply()
    }

    private fun startZoneTrackRecording() {
        TripDiagnostics.log(this, "gps_track_recording_started")
        val prefs = getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
        routeRecordingGuard.reset()
        prefs.edit()
            .putString("ZONE_TRACK_POINTS", "[]")
            .putBoolean("ZONE_TRACK_RECORDING", true)
            .putBoolean("ZONE_TRACK_INVALID", false)
            .apply()
        isRecordingZoneTrack = true
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            refreshLocationUpdates()
        }
        Toast.makeText(this, "Запись GPS-трека началась", Toast.LENGTH_SHORT).show()
    }

    private fun stopZoneTrackRecording() {
        TripDiagnostics.log(this, "gps_track_recording_stopped", mapOf("invalid" to routeRecordingGuard.gapDetected))
        isRecordingZoneTrack = false
        getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE).edit()
            .putBoolean("ZONE_TRACK_RECORDING", false).apply()
        refreshLocationUpdates()
        Toast.makeText(this, "Запись GPS-трека остановлена", Toast.LENGTH_SHORT).show()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        TripDiagnostics.log(this, "floating_service_start_command", mapOf("action" to action, "isRunning" to isRunning))
        if (action == "HIDE_WIDGET") {
            hideWidgetView()
            refreshLocationUpdates()
            // When no measurement or route recording needs GPS, release the
            // foreground service as well as the location subscription.
            if (!isTracking && !isRecordingZoneTrack) {
                stopSelf(startId)
            }
            return START_NOT_STICKY
        }

        val prefs = getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("WIDGET_SQUARE_REMOVED_V1", false)) {
            prefs.edit()
                .putBoolean("IS_CIRCLE", true)
                .putBoolean("WIDGET_SQUARE_REMOVED_V1", true)
                .apply()
        }
        isRecordingZoneTrack = prefs.getBoolean("ZONE_TRACK_RECORDING", false)
        isCircle = prefs.getBoolean("IS_CIRCLE", true)
        widgetSizeDp = prefs.getInt("SIZE", 110)
        widgetAlphaPct = prefs.getInt("ALPHA", 90)
        speedLimit = prefs.getInt("LIMIT", 90)
        speedBonus = prefs.getInt("TOLERANCE", 0)
        useYellowZone = prefs.getBoolean("YELLOW_ZONE", true)
        useAutoReset = prefs.getBoolean("AUTO_RESET", true)
                useLatviaZones = prefs.getBoolean("AUTO_ZONES_LV", true)

        when (action) {
            "MANUAL_SHOW_WIDGET" -> {
                prefs.edit()
                    .putBoolean("NAV_WIDGET_MANUALLY_CLOSED", false)
                    .putBoolean("WIDGET_MANUAL_OVERRIDE", true)
                    .apply()
            }
            "SHOW_WIDGET" -> {
                prefs.edit().putBoolean("WIDGET_MANUAL_OVERRIDE", false).apply()
            }
            "ZONE_TRACK_START" -> startZoneTrackRecording()
            "ZONE_TRACK_STOP" -> stopZoneTrackRecording()
        }

        updateWidgetLayout()
        showWidgetView()
        refreshLocationUpdates()

        return START_STICKY
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        TripDiagnostics.log(this, "floating_service_created")
        TripDiagnostics.logRuntimeSnapshot(this, "floating_service_created", force = true)
        startForegroundNotification()

        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale("ru")
            }
        }

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        fusedClient = LocationServices.getFusedLocationProviderClient(this)
        val prefs = getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
        if (prefs.getBoolean("ZONE_TRACK_RECORDING", false)) {
            // A service restart loses the previous GPS baseline; never join old and new points.
            routeRecordingGuard.invalidate()
            prefs.edit().putBoolean("ZONE_TRACK_INVALID", true).apply()
        }

        rootContainer = FrameLayout(this)

        contentLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }

        tvSpeed = TextView(this).apply {
            text = "0.0"
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            includeFontPadding = false
        }

        tvSubInfo = TextView(this).apply {
            text = "0 км/ч • 0.00 км\n00:00"
            setTextColor(Color.LTGRAY)
            gravity = Gravity.CENTER
            includeFontPadding = false
        }

        tvHint = TextView(this).apply {
            text = "90"
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#00E676"))
            gravity = Gravity.CENTER
            includeFontPadding = false
        }
        listOf(tvSpeed, tvSubInfo, tvHint).forEach { contentLayout.addView(it) }

        btnCloseX = TextView(this).apply {
            text = "✕"
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            includeFontPadding = false
            setOnClickListener {
                getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE).edit()
                    .putBoolean("NAV_WIDGET_MANUALLY_CLOSED", true)
                    .putBoolean("WIDGET_MANUAL_OVERRIDE", false)
                    .apply()
                Toast.makeText(this@FloatingService, "Виджет закрыт", Toast.LENGTH_SHORT).show()
                stopSelf()
            }
        }

        rootContainer.addView(contentLayout, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        rootContainer.addView(btnCloseX)

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val sizePx = (widgetSizeDp * resources.displayMetrics.density).toInt()
        val isNewWidgetStyle = prefs.getBoolean("WIDGET_STYLE_NEW", false)
        val widgetWidthPx = if (isNewWidgetStyle) (sizePx * 1.65f).toInt() else sizePx
        windowParams = WindowManager.LayoutParams(
            widgetWidthPx, sizePx, layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.getInt("WIDGET_X", 40)
            y = prefs.getInt("WIDGET_Y", 250)
        }
        clampWidgetPosition(persist = true)

        rootContainer.setOnTouchListener(object : View.OnTouchListener {
            private var initialX = 0
            private var initialY = 0
            private var initialTouchX = 0f
            private var initialTouchY = 0f
            private var isMoved = false

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initialX = windowParams.x
                        initialY = windowParams.y
                        initialTouchX = event.rawX
                        initialTouchY = event.rawY
                        isMoved = false
                        isLongClosed = false
                        handler.postDelayed(longPressRunnable, 3000)
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - initialTouchX).toInt()
                        val dy = (event.rawY - initialTouchY).toInt()
                        if (abs(dx) > 10 || abs(dy) > 10) {
                            isMoved = true
                            handler.removeCallbacks(longPressRunnable)
                            val metrics = resources.displayMetrics
                            val clamped = WidgetPositionBounds.clamp(
                                x = initialX + dx,
                                y = initialY + dy,
                                screenWidth = metrics.widthPixels,
                                screenHeight = metrics.heightPixels,
                                widgetWidth = windowParams.width,
                                widgetHeight = windowParams.height
                            )
                            windowParams.x = clamped.x
                            windowParams.y = clamped.y
                            windowManager.updateViewLayout(rootContainer, windowParams)
                        }
                        return true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        handler.removeCallbacks(longPressRunnable)
                        if (isMoved) {
                            prefs.edit()
                                .putInt("WIDGET_X", windowParams.x)
                                .putInt("WIDGET_Y", windowParams.y)
                                .apply()
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        handler.removeCallbacks(longPressRunnable)
                        if (isLongClosed) return true
                        if (isMoved) {
                            prefs.edit()
                                .putInt("WIDGET_X", windowParams.x)
                                .putInt("WIDGET_Y", windowParams.y)
                                .apply()
                        } else {
                            val now = System.currentTimeMillis()
                            if (now - lastTapTime < 350) {
                                val menuIntent = Intent(this@FloatingService, MainActivity::class.java).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                }
                                startActivity(menuIntent)
                            } else {
                                toggleWidgetTracking()
                            }
                            lastTapTime = now
                        }
                        return true
                    }
                }
                return false
            }
        })

        showWidgetView()
    }
  private fun checkLimitAndAdvice(avgSpeed: Double) {
        val effectiveLimit = speedLimit + speedBonus
        val bonusText = if (speedBonus > 0) "+$speedBonus" else ""
        val limText = if (speedLimit == 0) "∞" else "$speedLimit$bonusText"

        if (speedLimit > 0 && avgSpeed > effectiveLimit) {
            tvSpeed.setTextColor(Color.parseColor("#FF1744"))
            val safeTarget = (speedLimit - (avgSpeed - speedLimit)).toInt().coerceAtLeast(10)
            tvHint.text = "ДЕРЖИ ~$safeTarget"
            val now = System.currentTimeMillis()
                                          if (now - lastVoiceTime > 8000) {
                val prefs = getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
                val master = prefs.getInt("SOUND_VOLUME", 80).coerceIn(0, 100) / 100f
                if (prefs.getBoolean("SOUND_ALL", true)) {
                    if (prefs.getBoolean("SOUND_BEEP", true)) playAlertBeep()
                    if (prefs.getBoolean("SOUND_VOICE", true)) {
                        val voicePct = prefs.getInt("VOICE_VOLUME", 100).coerceIn(0, 100) / 100f
                        val vol = (master * voicePct).coerceIn(0f, 1f)
                        val params = android.os.Bundle().apply {
                            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, vol)
                        }
                        tts?.speak("Средняя скорость ${avgSpeed.toInt()}, снизьте скорость", TextToSpeech.QUEUE_FLUSH, params, "speed_warn")
                    }
                }
                lastVoiceTime = now
            }
        } else if (useYellowZone && speedLimit > 0 && avgSpeed >= (effectiveLimit - 3.0)) {
            tvSpeed.setTextColor(Color.parseColor("#FFD600"))
            tvHint.text = limText
        } else {
            tvSpeed.setTextColor(Color.WHITE)
            tvHint.text = limText
        }
    }

    private fun playAlertBeep() {
        val prefs = getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("SOUND_ALL", true) || !prefs.getBoolean("SOUND_BEEP", true)) return
        try {
            val master = prefs.getInt("SOUND_VOLUME", 80).coerceIn(0, 100) / 100f
            val beepPct = prefs.getInt("BEEP_VOLUME", 100).coerceIn(0, 100)
            val vol = (master * beepPct).toInt().coerceIn(0, 100)
            val tone = prefs.getInt("SOUND_TONE", android.media.ToneGenerator.TONE_PROP_BEEP2)
            val tg = android.media.ToneGenerator(android.media.AudioManager.STREAM_MUSIC, vol)
            tg.startTone(tone, 280)
        } catch (_: Exception) {}
    }

    private fun toggleWidgetTracking() {
        if (isTracking && trackingMode == "AUTO_ZONE") {
            TripDiagnostics.log(this, "measurement_mode_changed", mapOf("from" to "AUTO_ZONE", "to" to "MANUAL"))
            trackingMode = "MANUAL"
            savedLimitBeforeZone?.let { speedLimit = it }
            savedLimitBeforeZone = null
            Toast.makeText(this, "Ручной режим: измерение продолжится после участка", Toast.LENGTH_SHORT).show()
            updateWidgetLayout()
            return
        }
        if (!isTracking) {
            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "Нет разрешения на GPS!", Toast.LENGTH_SHORT).show()
                return
            }
            TripDiagnostics.log(this, "manual_measurement_started", mapOf("source" to "floating_widget"))
            isTracking = true
            trackingMode = "MANUAL"
            hasFirstFix = false
            tripDistanceAccumulator.reset()
            totalDistance = 0f
            currentSpeedKmh = 0
            lastLocation = null
            lastMoveTime = SystemClock.elapsedRealtime()
            tvSpeed.text = "..."
            tvSpeed.setTextColor(Color.WHITE)
            tvSubInfo.text = "0 км/ч • 0.00 км\n00:00"
            tvHint.setTextColor(Color.parseColor("#FF1744"))
            updateWidgetLayout()

            refreshLocationUpdates()
            handler.post(timerRunnable)
        } else {
            stopTrackingAndSave(saveToHistory = true)
        }
}
    private fun stopTrackingAndSave(saveToHistory: Boolean) {
        val elapsedForLog = if (hasFirstFix) (SystemClock.elapsedRealtime() - measurementStartElapsedRealtime).coerceAtLeast(0L) else 0L
        TripDiagnostics.log(this, "measurement_stopped", mapOf(
            "trackingMode" to trackingMode,
            "saveToHistory" to saveToHistory,
            "hasFirstGpsFix" to hasFirstFix,
            "distanceMeters" to totalDistance,
            "durationMs" to elapsedForLog
        ))
        if (saveToHistory && hasFirstFix) {
            TripHistory.saveWithDuration(
                context = this,
                distanceMeters = totalDistance,
                durationMillis = (SystemClock.elapsedRealtime() - measurementStartElapsedRealtime).coerceAtLeast(0L),
                finishedAtMillis = System.currentTimeMillis(),
                label = "Плавающий кружок"
            )
        }
        isTracking = false
        trackingMode = "NONE"
        handler.removeCallbacks(timerRunnable)
                activePass = null
        savedLimitBeforeZone?.let { speedLimit = it }
        savedLimitBeforeZone = null
        minDistToTarget = Float.MAX_VALUE
        refreshLocationUpdates()

        tvSpeed.setTextColor(Color.WHITE)
        tvHint.setTextColor(Color.parseColor("#00E676"))
        updateWidgetLayout()
    }

    private fun updateWidgetLayout() {
        val density = resources.displayMetrics.density
        val sizePx = (widgetSizeDp * density).toInt()
        val prefs = getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
        val isNewWidgetStyle = prefs.getBoolean("WIDGET_STYLE_NEW", false)
        windowParams.width = if (isNewWidgetStyle) (sizePx * 1.65f).toInt() else sizePx
        windowParams.height = sizePx
        clampWidgetPosition(persist = true)

        val scale = widgetSizeDp / 110f
        contentLayout.setPadding((2 * density).toInt(), (2 * density).toInt(), (2 * density).toInt(), (2 * density).toInt())
        tvSpeed.textSize = (if (isNewWidgetStyle) 42f else 46f) * scale
        val infoCount = listOf(
            "WIDGET_SHOW_CURRENT" to true,
            "WIDGET_SHOW_DISTANCE" to true,
            "WIDGET_SHOW_REMAINING" to false,
            "WIDGET_SHOW_TIME" to true,
            "WIDGET_SHOW_ROUTE" to false
        ).count { (key, defaultValue) -> prefs.getBoolean(key, defaultValue) }
        val autoText = prefs.getBoolean("WIDGET_AUTO_TEXT_SIZE", true)
        val infoTextSize = if (!autoText) 11.5f else when {
            infoCount <= 2 -> 14f
            infoCount <= 4 -> 12f
            else -> 10.5f
        }
        tvSubInfo.textSize = infoTextSize * scale
        tvHint.textSize = 10.5f * scale
        tvHint.visibility = if (prefs.getBoolean("WIDGET_SHOW_LIMIT", true)) View.VISIBLE else View.GONE

        val xSize = (16 * density * scale).toInt().coerceAtLeast((18 * density).toInt())
        val xMargin = (if (isCircle) 8 * density * scale else 4 * density * scale).toInt()
        btnCloseX.textSize = (8.5f * scale).coerceAtLeast(9f)
        btnCloseX.layoutParams = FrameLayout.LayoutParams(xSize, xSize).apply {
            gravity = Gravity.TOP or Gravity.END
            topMargin = xMargin
            rightMargin = xMargin
        }
        btnCloseX.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor("#E53935"))
            setStroke((1.5f * density).toInt(), Color.WHITE)
        }

        val alphaByte = ((widgetAlphaPct / 100f) * 255).toInt().coerceIn(40, 255)
        contentLayout.background = GradientDrawable().apply {
            setColor(Color.argb(alphaByte, 18, 18, 18))
            shape = if (!isNewWidgetStyle && isCircle) GradientDrawable.OVAL else GradientDrawable.RECTANGLE
            if (isNewWidgetStyle || !isCircle) cornerRadius = 22f * density
            val strokeColor = when {
                !isTracking -> Color.parseColor("#00E676")
                useYellowZone && speedLimit > 0 && (tvSpeed.text.toString().toDoubleOrNull() ?: 0.0) >= (speedLimit + speedBonus - 2.0) -> Color.parseColor("#FFD600")
                else -> Color.parseColor("#FF1744")
            }
            setStroke((3 * density).toInt(), strokeColor)
        }

        val bonusText = if (speedBonus > 0) "+$speedBonus" else ""
        val limText = if (speedLimit == 0) "∞" else "$speedLimit$bonusText"
        tvHint.text = limText

        if (rootContainer.isAttachedToWindow) {
            windowManager.updateViewLayout(rootContainer, windowParams)
        }
    }

    private fun startForegroundNotification() {
        val channelId = "avg_speed_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "Контроль средней скорости", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Средняя скорость активна")
            .setContentText("Виджет работает поверх окон")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .build()
        startForeground(1, notification)
    }
     // Save the last overlay coordinates before the service is torn down.
     // A synchronous write prevents the last position from being lost on stop.
     private fun saveWidgetPositionSynchronously() {
         if (!::windowParams.isInitialized) return
         getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE).edit()
             .putInt("WIDGET_X", windowParams.x)
             .putInt("WIDGET_Y", windowParams.y)
             .commit()
     }

     override fun onDestroy() {
        handler.removeCallbacks(longPressRunnable)
        handler.removeCallbacks(timerRunnable)

        if (::fusedClient.isInitialized) {
            if (gpsUpdatesRequested) {
                fusedClient.removeLocationUpdates(locationCallback)
                TripDiagnostics.log(this, "gps_updates_stopped", mapOf("reason" to "service_destroyed"))
            }
        }
        gpsUpdatesRequested = false
        gpsRequestIntervalMillis = 0L

        clampWidgetPosition(persist = true)
        saveWidgetPositionSynchronously()
        hideWidgetView()

        isWidgetVisible = false
        isRunning = false
        latestAcceptedLocation = null
        tts?.shutdown()
        TripDiagnostics.log(this, "floating_service_destroyed", mapOf(
            "tracking" to isTracking,
            "trackingMode" to trackingMode,
            "gpsUpdatesRequested" to gpsUpdatesRequested,
            "widgetVisible" to isWidgetVisible
        ))
        super.onDestroy()
    }
  }
