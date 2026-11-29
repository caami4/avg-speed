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
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import kotlin.math.abs

class FloatingService : Service(), LocationListener {

    companion object {
        var isRunning = false
    }

    private lateinit var windowManager: WindowManager
    private lateinit var windowParams: WindowManager.LayoutParams
    private lateinit var floatingView: LinearLayout
    private lateinit var tvSpeed: TextView
    private lateinit var tvSubInfo: TextView
    private lateinit var tvHint: TextView
    private lateinit var locationManager: LocationManager

    private var isCircle = true
    private var widgetSizeDp = 110
    private var widgetAlphaPct = 90
    private var speedLimit = 90

    private var isTracking = false
    private var startTime = 0L
    private var totalDistance = 0f
    private var currentSpeedKmh = 0
    private var lastLocation: Location? = null
    private var lastBeepTime = 0L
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
                val elapsedHours = (System.currentTimeMillis() - startTime) / 3600000.0
                if (elapsedHours > 0.0002) {
                    val avgSpeed = ((totalDistance / 1000.0) / elapsedHours).toInt()
                    tvSpeed.text = "$avgSpeed"
                    checkLimit(avgSpeed)
                }
                val distKm = String.format("%.1f", totalDistance / 1000f)
                tvSubInfo.text = "$currentSpeedKmh | $distKm км"
                handler.postDelayed(this, 500)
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
        updateWidgetLayout()
        return START_NOT_STICKY
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        startForegroundNotification()

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager

        floatingView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(8, 8, 8, 8)
        }

        tvSpeed = TextView(this).apply {
            text = "0"
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            includeFontPadding = false
        }

        tvSubInfo = TextView(this).apply {
            text = "0 | 0.0 км"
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

        floatingView.addView(tvSpeed)
        floatingView.addView(tvSubInfo)
        floatingView.addView(tvHint)
        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val px = (widgetSizeDp * resources.displayMetrics.density).toInt()
        windowParams = WindowManager.LayoutParams(
            px, px,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 50
            y = 300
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
                        handler.postDelayed(longPressRunnable, 3000L)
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
                    MotionEvent.ACTION_UP -> {
                        handler.removeCallbacks(longPressRunnable)
                        if (!isMoved && !isLongClosed) {
                            val now = System.currentTimeMillis()
                            if (now - lastTapTime < 350L) {
                                cycleLimit()
                                lastTapTime = 0L
                            } else {
                                lastTapTime = now
                                toggleWidgetTracking()
                            }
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

    private fun cycleLimit() {
        val limits = listOf(0, 50, 70, 90, 110)
        val idx = limits.indexOf(speedLimit)
        speedLimit = if (idx == -1 || idx == limits.lastIndex) limits[0] else limits[idx + 1]
        getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE).edit().putInt("LIMIT", speedLimit).apply()
        val msg = if (speedLimit == 0) "Лимит: ВЫКЛ" else "Лимит: $speedLimit км/ч"
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        updateWidgetLayout()
    }

    private fun checkLimit(avgSpeed: Int) {
        if (speedLimit > 0 && avgSpeed > speedLimit) {
            tvSpeed.setTextColor(Color.parseColor("#FF1744"))
            val now = System.currentTimeMillis()
            if (now - lastBeepTime > 3000L) {
                lastBeepTime = now
                toneGen.startTone(ToneGenerator.TONE_PROP_BEEP, 200)
            }
        } else {
            tvSpeed.setTextColor(Color.WHITE)
        }
    }

    private fun updateWidgetLayout() {
        if (!::floatingView.isInitialized) return
        val px = (widgetSizeDp * resources.displayMetrics.density).toInt()
        windowParams.width = px
        windowParams.height = px
        windowManager.updateViewLayout(floatingView, windowParams)

        tvSpeed.textSize = widgetSizeDp * 0.28f
        tvSubInfo.textSize = widgetSizeDp * 0.10f
        tvHint.textSize = widgetSizeDp * 0.10f

        val limStr = if (speedLimit > 0) " • $speedLimit" else ""
        tvHint.text = (if (isTracking) "СТОП" else "СТАРТ") + limStr

        val alphaInt = ((widgetAlphaPct / 100f) * 255).toInt().coerceIn(30, 255)
        val bg = GradientDrawable().apply {
            setColor(Color.argb(alphaInt, 18, 18, 18))
            shape = if (isCircle) GradientDrawable.OVAL else GradientDrawable.RECTANGLE
            if (!isCircle) cornerRadius = px * 0.22f
            setStroke(6, if (isTracking) Color.parseColor("#FF1744") else Color.parseColor("#00E676"))
        }
        floatingView.background = bg
    }
    private fun toggleWidgetTracking() {
        if (!isTracking) {
            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
            isTracking = true
            startTime = System.currentTimeMillis()
            totalDistance = 0f
            currentSpeedKmh = 0
            lastLocation = null

            tvSpeed.text = "0"
            tvSpeed.setTextColor(Color.WHITE)
            tvSubInfo.text = "0 | 0.0 км"
            tvHint.setTextColor(Color.parseColor("#FF1744"))
            updateWidgetLayout()

            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 1f, this)
            handler.post(timerRunnable)
        } else {
            isTracking = false
            locationManager.removeUpdates(this)
            handler.removeCallbacks(timerRunnable)

            tvHint.setTextColor(Color.parseColor("#00E676"))
            updateWidgetLayout()
        }
    }

    override fun onLocationChanged(location: Location) {
        if (!isTracking || location.accuracy > 30f) return
        if (location.hasSpeed()) {
            currentSpeedKmh = (location.speed * 3.6f).toInt()
        }
        lastLocation?.let { prev ->
            val dist = prev.distanceTo(location)
            if (dist > 2f) {
                totalDistance += dist
                lastLocation = location
            }
        } ?: run { lastLocation = location }
    }

    private fun startForegroundNotification() {
        val channelId = "avg_speed_overlay"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "Виджет скорости", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Средняя скорость активна")
            .setContentText("Удерживайте кружок 3 сек, чтобы закрыть")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .build()
        startForeground(1, notification)
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        toneGen.release()
        if (::floatingView.isInitialized) windowManager.removeView(floatingView)
        if (::locationManager.isInitialized) locationManager.removeUpdates(this)
        handler.removeCallbacks(timerRunnable)
    }
}
