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
import java.util.Locale
import kotlin.math.abs

class FloatingService : Service() {

    companion object {
        var isRunning = false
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

    private var isCircle = true
    private var widgetSizeDp = 110
    private var widgetAlphaPct = 90
    private var speedLimit = 90
    private var speedBonus = 0

    private var isTracking = false
    private var hasFirstFix = false
    private var startTime = 0L
    private var totalDistance = 0f
    private var currentSpeedKmh = 0
    private var lastLocation: Location? = null
    private var lastVoiceTime = 0L
    private var lastTapTime = 0L
    private var isLongClosed = false

    private val handler = Handler(Looper.getMainLooper())
    private val longPressRunnable = Runnable {
        isLongClosed = true
        Toast.makeText(this, "Виджет закрыт", Toast.LENGTH_SHORT).show()
        stopSelf()
    }
    private val timerRunnable = object : Runnable {
        override fun run() {
            if (isTracking) {
                val elapsedMs = if (hasFirstFix) System.currentTimeMillis() - startTime else 0L
                val totalSec = (elapsedMs / 1000).toInt()
                val timeStr = String.format(Locale.US, "%02d:%02d", totalSec / 60, totalSec % 60)
                val distKm = String.format(Locale.US, "%.2f", totalDistance / 1000f)
                tvSubInfo.text = "$currentSpeedKmh км/ч • $distKm км\n$timeStr"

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

    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            if (!isTracking) return
            for (location in result.locations) {
                if (location.accuracy > 45f) continue
                if (location.hasSpeed()) {
                    currentSpeedKmh = (location.speed * 3.6f).toInt()
                }
                if (!hasFirstFix) {
                    hasFirstFix = true
                    startTime = System.currentTimeMillis()
                    lastLocation = location
                    if (currentSpeedKmh > 0) {
                        tvSpeed.text = String.format(Locale.US, "%.1f", currentSpeedKmh.toDouble())
                    }
                } else {
                    lastLocation?.let { prev ->
                        val dist = prev.distanceTo(location)
                        if (dist >= 1.0f) {
                            totalDistance += dist
                            lastLocation = location
                        }
                    }
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val prefs = getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
        isCircle = prefs.getBoolean("IS_CIRCLE", true)
        widgetSizeDp = prefs.getInt("SIZE", 110)
        widgetAlphaPct = prefs.getInt("ALPHA", 90)
        speedLimit = prefs.getInt("LIMIT", 90)
        speedBonus = prefs.getInt("TOLERANCE", 0)
        updateWidgetLayout()
        return START_NOT_STICKY
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        startForegroundNotification()

        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale("ru")
            }
        }

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        fusedClient = LocationServices.getFusedLocationProviderClient(this)
        rootContainer = FrameLayout(this)

        contentLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(12, 12, 12, 12)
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
            text = "СТАРТ"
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
        windowParams = WindowManager.LayoutParams(
            sizePx, sizePx, layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 40
            y = 250
        }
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
                            windowParams.x = initialX + dx
                            windowParams.y = initialY + dy
                            windowManager.updateViewLayout(rootContainer, windowParams)
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        handler.removeCallbacks(longPressRunnable)
                        if (!isMoved && !isLongClosed && event.action == MotionEvent.ACTION_UP) {
                            val now = System.currentTimeMillis()
                            if (now - lastTapTime < 350) {
                                val openMain = Intent(this@FloatingService, MainActivity::class.java).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                                }
                                startActivity(openMain)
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

        windowManager.addView(rootContainer, windowParams)
        updateWidgetLayout()
    }
    private fun updateWidgetLayout() {
        val density = resources.displayMetrics.density
        val sizePx = (widgetSizeDp * density).toInt()
        windowParams.width = sizePx
        windowParams.height = sizePx

        val scale = widgetSizeDp / 110f
        contentLayout.setPadding((4 * density).toInt(), (4 * density).toInt(), (4 * density).toInt(), (4 * density).toInt())
        tvSpeed.textSize = 41f * scale
        tvSubInfo.textSize = 13.5f * scale
        tvHint.textSize = 10.5f * scale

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
            shape = if (isCircle) GradientDrawable.OVAL else GradientDrawable.RECTANGLE
            if (!isCircle) cornerRadius = 22f * density
            setStroke((3 * density).toInt(), if (isTracking) Color.parseColor("#FF1744") else Color.parseColor("#00E676"))
        }

        val bonusText = if (speedBonus > 0) "+$speedBonus" else ""
        val limText = if (speedLimit == 0) "∞" else "$speedLimit$bonusText"
        tvHint.text = if (isTracking) "СТОП • $limText" else "СТАРТ • $limText"

        if (rootContainer.isAttachedToWindow) {
            windowManager.updateViewLayout(rootContainer, windowParams)
        }
    }
 private fun checkLimitAndAdvice(avgSpeed: Double) {
        val effectiveLimit = speedLimit + speedBonus
        if (speedLimit > 0 && avgSpeed > effectiveLimit) {
            tvSpeed.setTextColor(Color.parseColor("#FF1744"))
            val safeTarget = (speedLimit - (avgSpeed - speedLimit)).toInt().coerceAtLeast(10)
            tvHint.text = "ДЕРЖИ ~$safeTarget км/ч"
            val now = System.currentTimeMillis()
            if (now - lastVoiceTime > 8000) {
                tts?.speak("Средняя скорость ${avgSpeed.toInt()}, снизьте скорость", TextToSpeech.QUEUE_FLUSH, null, "warn")
                lastVoiceTime = now
            }
        } else {
            tvSpeed.setTextColor(Color.WHITE)
            val limText = if (speedLimit == 0) "∞" else if (speedBonus > 0) "$speedLimit+$speedBonus" else "$speedLimit"
            tvHint.text = if (isTracking) "СТОП • $limText" else "СТАРТ • $limText"
        }
    }

    private fun toggleWidgetTracking() {
        if (!isTracking) {
            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
            isTracking = true
            hasFirstFix = false
            totalDistance = 0f
            currentSpeedKmh = 0
            lastLocation = null
            tvSpeed.text = "..."
            tvSpeed.setTextColor(Color.WHITE)
            tvSubInfo.text = "0 км/ч • 0.00 км • 00:00"
            tvHint.setTextColor(Color.parseColor("#FF1744"))
            updateWidgetLayout()
            val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L).setMinUpdateIntervalMillis(500L).build()
            fusedClient.requestLocationUpdates(req, locationCallback, Looper.getMainLooper())
            handler.post(timerRunnable)
        } else {
            isTracking = false
            fusedClient.removeLocationUpdates(locationCallback)
            handler.removeCallbacks(timerRunnable)
            tvHint.setTextColor(Color.parseColor("#00E676"))
            updateWidgetLayout()
        }
    }

    private fun startForegroundNotification() {
        val channelId = "avg_speed_overlay"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "Виджет скорости", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Средняя скорость активна")
            .setContentText("Крестик или 3 сек — Закрыть, 2 тапа — Меню")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .build()
        startForeground(1, notification)
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        tts?.stop()
        tts?.shutdown()
        handler.removeCallbacks(longPressRunnable)
        handler.removeCallbacks(timerRunnable)
        if (::rootContainer.isInitialized && rootContainer.isAttachedToWindow) {
            windowManager.removeView(rootContainer)
        }
        fusedClient.removeLocationUpdates(locationCallback)
    }
}
