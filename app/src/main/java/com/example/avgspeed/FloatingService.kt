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
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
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

class FloatingService : Service(), TextToSpeech.OnInitListener {

    companion object {
        var isRunning = false
    }

    private lateinit var windowManager: WindowManager
    private lateinit var windowParams: WindowManager.LayoutParams
    private lateinit var floatingView: LinearLayout
    private lateinit var tvSpeed: TextView
    private lateinit var tvSubInfo: TextView
    private lateinit var tvHint: TextView
    private lateinit var fusedClient: FusedLocationProviderClient

    private var tts: TextToSpeech? = null
    private var ttsReady = false

    private var isCircle = true
    private var widgetSizeDp = 140
    private var widgetAlphaPct = 90
    private var speedLimit = 90
    private var speedTolerance = 0

    private var isTracking = false
    private var hasFirstFix = false
    private var startTime = 0L
    private var totalDistance = 0f
    private var currentSpeedKmh = 0
    private var lastLocation: Location? = null
    private var lastVoiceTime = 0L
    private var lastTapTime = 0L
    private var isLongClosed = false
    private val toneGen = ToneGenerator(AudioManager.STREAM_ALARM, 100)

    private val handler = Handler(Looper.getMainLooper())
    private val longPressRunnable = Runnable {
        isLongClosed = true
        Toast.makeText(this, "Виджет закрыт", Toast.LENGTH_SHORT).show()
        stopSelf()
    }

    private val timerRunnable = object : Runnable {
        override fun run() {
            if (isTracking) {
                var elapsedSec = 0L
                if (hasFirstFix) {
                    elapsedSec = (System.currentTimeMillis() - startTime) / 1000L
                    val elapsedHours = elapsedSec / 3600.0
                    if (elapsedHours > 0.0001) {
                        val avgSpeed = (totalDistance / 1000.0) / elapsedHours
                        tvSpeed.text = String.format(Locale.US, "%.1f", avgSpeed)
                        checkLimit(avgSpeed, elapsedHours)
                    }
                }
                val mm = elapsedSec / 60
                val ss = elapsedSec % 60
                val timeStr = String.format(Locale.US, "%02d:%02d", mm, ss)
                val distKm = String.format(Locale.US, "%.2f", totalDistance / 1000f)
                tvSubInfo.text = "$currentSpeedKmh км/ч • $distKm км • $timeStr"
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

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val res = tts?.setLanguage(Locale("ru", "RU"))
            ttsReady = (res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val prefs = getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
        isCircle = prefs.getBoolean("IS_CIRCLE", true)
        widgetSizeDp = prefs.getInt("SIZE", 140)
        widgetAlphaPct = prefs.getInt("ALPHA", 90)
        speedLimit = prefs.getInt("LIMIT", 90)
        speedTolerance = prefs.getInt("TOLERANCE", 0)
        updateWidgetLayout()
        return START_NOT_STICKY
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        startForegroundNotification()
        tts = TextToSpeech(this, this)

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        fusedClient = LocationServices.getFusedLocationProviderClient(this)

        floatingView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(10, 10, 10, 10)
        }

        tvSpeed = TextView(this).apply {
            text = "0.0"
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            includeFontPadding = false
        }

        tvSubInfo = TextView(this).apply {
            text = "0 км/ч • 0.00 км • 00:00"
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

        listOf(tvSpeed, tvSubInfo, tvHint).forEach { floatingView.addView(it) }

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
        floatingView.setOnTouchListener(object : View.OnTouchListener {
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
                            windowManager.updateViewLayout(floatingView, windowParams)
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

        windowManager.addView(floatingView, windowParams)
        updateWidgetLayout()
    }

    private fun updateWidgetLayout() {
        val density = resources.displayMetrics.density
        val sizePx = (widgetSizeDp * density).toInt()
        windowParams.width = sizePx
        windowParams.height = sizePx

        val scale = widgetSizeDp / 140f
        tvSpeed.textSize = 32f * scale
        tvSubInfo.textSize = 14f * scale
        tvHint.textSize = 13.5f * scale

        val alphaByte = ((widgetAlphaPct / 100f) * 255).toInt().coerceIn(40, 255)
        floatingView.background = GradientDrawable().apply {
            setColor(Color.argb(alphaByte, 18, 18, 18))
            shape = if (isCircle) GradientDrawable.OVAL else GradientDrawable.RECTANGLE
            if (!isCircle) cornerRadius = 24f * density
            setStroke((3 * density).toInt(), if (isTracking) Color.parseColor("#FF1744") else Color.parseColor("#00E676"))
        }
        val limText = if (speedLimit == 0) "∞" else "$speedLimit+$speedTolerance"
        tvHint.text = if (isTracking) "СТОП • $limText" else "СТАРТ • $limText"

        if (floatingView.isAttachedToWindow) {
            windowManager.updateViewLayout(floatingView, windowParams)
        }
    }

    private fun checkLimit(avgSpeed: Double, elapsedHours: Double) {
        val effectiveLimit = speedLimit + speedTolerance
        val limText = if (speedLimit == 0) "∞" else "$speedLimit+$speedTolerance"
        if (speedLimit > 0 && avgSpeed > effectiveLimit) {
            tvSpeed.setTextColor(Color.parseColor("#FF1744"))
            val recSpeed = (effectiveLimit - (avgSpeed - effectiveLimit)).toInt().coerceAtLeast(20)
            tvHint.text = "ДЕРЖИ ~$recSpeed"
            val now = System.currentTimeMillis()
            if (now - lastVoiceTime > 8000) {
                val avgInt = avgSpeed.toInt()
                if (ttsReady) {
                    tts?.speak("Средняя $avgInt, снизьте до $recSpeed", TextToSpeech.QUEUE_FLUSH, null, "warn")
                } else {
                    toneGen.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 300)
                }
                lastVoiceTime = now
            }
        } else {
            tvSpeed.setTextColor(Color.WHITE)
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

            val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L)
                .setMinUpdateIntervalMillis(500L)
                .build()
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
            .setContentText("Тап — Старт/Стоп, 2 тапа — Меню, 3 сек — Закрыть")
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
        if (::floatingView.isInitialized && floatingView.isAttachedToWindow) {
            windowManager.removeView(floatingView)
        }
        fusedClient.removeLocationUpdates(locationCallback)
    }
}
