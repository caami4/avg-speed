package com.example.avgspeed

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat

class MainActivity : AppCompatActivity(), LocationListener {

    private lateinit var locationManager: LocationManager
    private lateinit var tvAvgSpeed: TextView
    private lateinit var tvStatus: TextView
    private lateinit var btnToggle: Button
    private lateinit var radioCircle: RadioButton
    private lateinit var seekAlpha: SeekBar
    private lateinit var tvAlphaLabel: TextView

    private var isTracking = false
    private var startTime = 0L
    private var totalDistance = 0f
    private var lastLocation: Location? = null

    private val handler = Handler(Looper.getMainLooper())
    private val timerRunnable = object : Runnable {
        override fun run() {
            if (isTracking) {
                val elapsedHours = (System.currentTimeMillis() - startTime) / 3600000.0
                if (elapsedHours > 0.0002) {
                    val avgSpeed = ((totalDistance / 1000.0) / elapsedHours).toInt()
                    tvAvgSpeed.text = "$avgSpeed км/ч"
                }
                handler.postDelayed(this, 500)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#121212"))
            setPadding(40, 30, 40, 30)
        }

        tvAvgSpeed = TextView(this).apply {
            text = "0 км/ч"
            textSize = 56f
            setTextColor(Color.parseColor("#00E676"))
            gravity = Gravity.CENTER
        }

        tvStatus = TextView(this).apply {
            text = "Обычный режим"
            textSize = 14f
            setTextColor(Color.GRAY)
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 35)
        }

        btnToggle = Button(this).apply {
            text = "СТАРТ (НА ВЕСЬ ЭКРАН)"
            textSize = 17f
            setBackgroundColor(Color.parseColor("#00E676"))
            setTextColor(Color.BLACK)
            setPadding(40, 30, 40, 30)
            setOnClickListener { toggleTracking() }
        }

        val divider = TextView(this).apply {
            text = "─── Настройки виджета поверх Waze ───"
            textSize = 14f
            setTextColor(Color.LTGRAY)
            gravity = Gravity.CENTER
            setPadding(0, 50, 0, 15)
        }

        val radioGroup = RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 15)
        }

        radioCircle = RadioButton(this).apply {
            text = "Круглый   "
            setTextColor(Color.WHITE)
            isChecked = true
        }

        val radioSquare = RadioButton(this).apply {
            text = "Квадратный"
            setTextColor(Color.WHITE)
        }

        radioGroup.addView(radioCircle)
        radioGroup.addView(radioSquare)

        tvAlphaLabel = TextView(this).apply {
            text = "Непрозрачность виджета: 85%"
            textSize = 14f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, 10, 0, 5)
        }

        seekAlpha = SeekBar(this).apply {
            max = 80 // от 0 до 80, прибавим 20 -> от 20% до 100%
            progress = 65 // по умолчанию 85%
            setPadding(40, 10, 40, 25)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val percent = progress + 20
                    tvAlphaLabel.text = "Непрозрачность виджета: $percent%"
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }

        val btnOverlay = Button(this).apply {
            text = "ОТКРЫТЬ ПОВЕРХ ОКОН"
            textSize = 16f
            setBackgroundColor(Color.parseColor("#2979FF"))
            setTextColor(Color.WHITE)
            setPadding(40, 30, 40, 30)
            setOnClickListener { startOverlayMode() }
        }

        val btnCloseOverlay = Button(this).apply {
            text = "УБРАТЬ ВИДЖЕТ С ЭКРАНА"
            textSize = 14f
            setBackgroundColor(Color.parseColor("#333333"))
            setTextColor(Color.parseColor("#FF5252"))
            setPadding(30, 25, 30, 25)
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 20 }
            layoutParams = lp
            setOnClickListener {
                stopService(Intent(this@MainActivity, FloatingService::class.java))
                Toast.makeText(this@MainActivity, "Виджет закрыт", Toast.LENGTH_SHORT).show()
            }
        }

        layout.addView(tvAvgSpeed)
        layout.addView(tvStatus)
        layout.addView(btnToggle)
        layout.addView(divider)
        layout.addView(radioGroup)
        layout.addView(tvAlphaLabel)
        layout.addView(seekAlpha)
        layout.addView(btnOverlay)
        layout.addView(btnCloseOverlay)
        setContentView(layout)

        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
        requestPermissions()
    }

    private fun requestPermissions() {
        val perms = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        ActivityCompat.requestPermissions(this, perms.toTypedArray(), 1)
    }

    private fun startOverlayMode() {
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions()
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Разрешите показ поверх других окон", Toast.LENGTH_LONG).show()
            val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            startActivity(intent)
            return
        }

        if (isTracking) toggleTracking()

        val alphaPercent = seekAlpha.progress + 20
        val serviceIntent = Intent(this, FloatingService::class.java).apply {
            putExtra("IS_CIRCLE", radioCircle.isChecked)
            putExtra("ALPHA_PERCENT", alphaPercent)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent)
        } else {
            startService(serviceIntent)
        }
        moveTaskToBack(true)
    }

    private fun toggleTracking() {
        if (!isTracking) {
            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions()
                return
            }
            isTracking = true
            startTime = System.currentTimeMillis()
            totalDistance = 0f
            lastLocation = null

            tvAvgSpeed.text = "0 км/ч"
            tvStatus.text = "Поиск GPS..."
            btnToggle.text = "СТОП"
            btnToggle.setBackgroundColor(Color.parseColor("#FF1744"))
            btnToggle.setTextColor(Color.WHITE)

            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 1f, this)
            handler.post(timerRunnable)
        } else {
            isTracking = false
            locationManager.removeUpdates(this)
            handler.removeCallbacks(timerRunnable)

            tvStatus.text = "Замер остановлен"
            btnToggle.text = "СТАРТ (НА ВЕСЬ ЭКРАН)"
            btnToggle.setBackgroundColor(Color.parseColor("#00E676"))
            btnToggle.setTextColor(Color.BLACK)
        }
    }

    override fun onLocationChanged(location: Location) {
        if (!isTracking || location.accuracy > 30f) return
        tvStatus.text = "GPS активен (±${location.accuracy.toInt()}м)"

        lastLocation?.let { prev ->
            val dist = prev.distanceTo(location)
            if (dist > 2f) {
                totalDistance += dist
                lastLocation = location
            }
        } ?: run { lastLocation = location }
    }
}
class FloatingService : Service(), LocationListener {

    private lateinit var windowManager: WindowManager
    private lateinit var floatingView: LinearLayout
    private lateinit var tvSpeed: TextView
    private lateinit var tvHint: TextView
    private lateinit var locationManager: LocationManager

    private var isCircle = true
    private var alphaValue = 0.85f
    private var isTracking = false
    private var startTime = 0L
    private var totalDistance = 0f
    private var lastLocation: Location? = null

    private val handler = Handler(Looper.getMainLooper())
    private val timerRunnable = object : Runnable {
        override fun run() {
            if (isTracking) {
                val elapsedHours = (System.currentTimeMillis() - startTime) / 3600000.0
                if (elapsedHours > 0.0002) {
                    val avgSpeed = ((totalDistance / 1000.0) / elapsedHours).toInt()
                    tvSpeed.text = "$avgSpeed"
                }
                handler.postDelayed(this, 500)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "ACTION_STOP_SERVICE") {
            stopSelf()
            return START_NOT_STICKY
        }
        isCircle = intent?.getBooleanExtra("IS_CIRCLE", true) ?: true
        val percent = intent?.getIntExtra("ALPHA_PERCENT", 85) ?: 85
        alphaValue = percent / 100f

        if (::floatingView.isInitialized) {
            floatingView.alpha = alphaValue
            updateWidgetStyle()
        }
        return START_NOT_STICKY
    }

    override fun onCreate() {
        super.onCreate()
        startForegroundNotification()

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager

        val sizePx = (90 * resources.displayMetrics.density).toInt()

        floatingView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            alpha = alphaValue
        }

        tvSpeed = TextView(this).apply {
            text = "0"
            textSize = 26f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }

        tvHint = TextView(this).apply {
            text = "СТАРТ"
            textSize = 11f
            setTextColor(Color.parseColor("#00E676"))
            gravity = Gravity.CENTER
        }

        floatingView.addView(tvSpeed)
        floatingView.addView(tvHint)

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            sizePx, sizePx,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 50
            y = 300
        }

        val longPressHandler = Handler(Looper.getMainLooper())
        var isLongPressed = false
        val longPressRunnable = Runnable {
            isLongPressed = true
            Toast.makeText(this@FloatingService, "Виджет закрыт", Toast.LENGTH_SHORT).show()
            stopSelf()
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
                        initialX = params.x
                        initialY = params.y
                        initialTouchX = event.rawX
                        initialTouchY = event.rawY
                        isMoved = false
                        isLongPressed = false
                        longPressHandler.postDelayed(longPressRunnable, 3000) // удержание 3 секунды закрывает виджет
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - initialTouchX).toInt()
                        val dy = (event.rawY - initialTouchY).toInt()
                        if (Math.abs(dx) > 12 || Math.abs(dy) > 12) {
                            isMoved = true
                            longPressHandler.removeCallbacks(longPressRunnable)
                            params.x = initialX + dx
                            params.y = initialY + dy
                            windowManager.updateViewLayout(floatingView, params)
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        longPressHandler.removeCallbacks(longPressRunnable)
                        if (!isMoved && !isLongPressed && event.action == MotionEvent.ACTION_UP) {
                            toggleWidgetTracking()
                        }
                        return true
                    }
                }
                return false
            }
        })

        windowManager.addView(floatingView, params)
    }

    private fun updateWidgetStyle() {
        val bg = GradientDrawable().apply {
            setColor(Color.parseColor("#121212"))
            shape = if (isCircle) GradientDrawable.OVAL else GradientDrawable.RECTANGLE
            if (!isCircle) cornerRadius = 24f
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
            lastLocation = null

            tvSpeed.text = "0"
            tvHint.text = "СТОП"
            tvHint.setTextColor(Color.parseColor("#FF1744"))
            updateWidgetStyle()

            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 1f, this)
            handler.post(timerRunnable)
        } else {
            isTracking = false
            locationManager.removeUpdates(this)
            handler.removeCallbacks(timerRunnable)

            tvHint.text = "СТАРТ"
            tvHint.setTextColor(Color.parseColor("#00E676"))
            updateWidgetStyle()
        }
    }

    override fun onLocationChanged(location: Location) {
        if (!isTracking || location.accuracy > 30f) return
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

        val stopIntent = Intent(this, FloatingService::class.java).apply {
            action = "ACTION_STOP_SERVICE"
        }
        val stopPending = PendingIntent.getService(
            this, 0, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Средняя скорость активна")
            .setContentText("Удерживайте виджет 3 сек, чтобы закрыть")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Закрыть виджет", stopPending)
            .build()
        startForeground(1, notification)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::floatingView.isInitialized) windowManager.removeView(floatingView)
        if (::locationManager.isInitialized) locationManager.removeUpdates(this)
        handler.removeCallbacks(timerRunnable)
    }
}
