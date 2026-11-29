package com.example.avgspeed

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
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
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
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
    private lateinit var seekSize: SeekBar
    private lateinit var tvSizeLabel: TextView
    private lateinit var etSpeedLimit: EditText

    private var isTracking = false
    private var startTime = 0L
    private var totalDistance = 0f
    private var currentSpeedKmh = 0
    private var lastLocation: Location? = null
    private var lastBeepTime = 0L

    private val handler = Handler(Looper.getMainLooper())
    private val timerRunnable = object : Runnable {
        override fun run() {
            if (isTracking) {
                val elapsedHours = (System.currentTimeMillis() - startTime) / 3600000.0
                if (elapsedHours > 0.0002) {
                    val avgSpeed = ((totalDistance / 1000.0) / elapsedHours).toInt()
                    val distKm = String.format("%.2f", totalDistance / 1000.0)
                    tvAvgSpeed.text = "$avgSpeed км/ч"
                    tvStatus.text = "Тек: $currentSpeedKmh км/ч  |  Путь: $distKm км"

                    val limit = etSpeedLimit.text.toString().toIntOrNull() ?: 0
                    if (limit > 0 && avgSpeed > limit) {
                        tvAvgSpeed.setTextColor(Color.parseColor("#FF1744"))
                        playAlertBeep()
                    } else {
                        tvAvgSpeed.setTextColor(Color.parseColor("#00E676"))
                    }
                }
                handler.postDelayed(this, 500)
            }
        }
    }

    private fun playAlertBeep() {
        val now = System.currentTimeMillis()
        if (now - lastBeepTime > 4000) {
            lastBeepTime = now
            try {
                ToneGenerator(AudioManager.STREAM_ALARM, 90).startTone(ToneGenerator.TONE_PROP_BEEP2, 300)
            } catch (_: Exception) {}
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val prefs = getSharedPreferences("SpeedWidgetPrefs", Context.MODE_PRIVATE)
        val savedCircle = prefs.getBoolean("IS_CIRCLE", true)
        val savedAlpha = prefs.getInt("ALPHA_PERCENT", 85)
        val savedSize = prefs.getInt("SIZE_DP", 110)
        val savedLimit = prefs.getInt("SPEED_LIMIT", 0)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#121212"))
            setPadding(35, 18, 35, 18)
        }

        tvAvgSpeed = TextView(this).apply {
            text = "0 км/ч"
            textSize = 46f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#00E676"))
            gravity = Gravity.CENTER
        }

        tvStatus = TextView(this).apply {
            text = "Обычный режим"
            textSize = 14f
            setTextColor(Color.LTGRAY)
            gravity = Gravity.CENTER
            setPadding(0, 4, 0, 14)
        }

        btnToggle = Button(this).apply {
            text = "СТАРТ (НА ВЕСЬ ЭКРАН)"
            textSize = 15f
            setBackgroundColor(Color.parseColor("#00E676"))
            setTextColor(Color.BLACK)
            setPadding(40, 20, 40, 20)
            setOnClickListener { toggleTracking() }
        }

        val limitRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 20, 0, 8)
        }

        val tvLimitLabel = TextView(this).apply {
            text = "Лимит скорости (км/ч):  "
            textSize = 14f
            setTextColor(Color.WHITE)
        }

        etSpeedLimit = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = "0"
            setHintTextColor(Color.GRAY)
            setTextColor(Color.YELLOW)
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#242424"))
            setPadding(30, 8, 30, 8)
            if (savedLimit > 0) setText(savedLimit.toString())
        }

        limitRow.addView(tvLimitLabel)
        limitRow.addView(etSpeedLimit)
        val presetsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 2, 0, 12)
        }

        val presets = listOf(0 to "Выкл", 50 to "50", 70 to "70", 90 to "90", 110 to "110")
        for ((valSpeed, label) in presets) {
            val btnPreset = Button(this).apply {
                text = label
                textSize = 12f
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor("#2A2A2A"))
                setPadding(18, 8, 18, 8)
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(6, 0, 6, 0) }
                layoutParams = lp
                setOnClickListener {
                    if (valSpeed == 0) etSpeedLimit.setText("")
                    else etSpeedLimit.setText(valSpeed.toString())
                }
            }
            presetsRow.addView(btnPreset)
        }

        val divider = TextView(this).apply {
            text = "─── Настройки виджета поверх Waze ───"
            textSize = 13f
            setTextColor(Color.GRAY)
            gravity = Gravity.CENTER
            setPadding(0, 12, 0, 6)
        }

        val radioGroup = RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 6)
        }

        radioCircle = RadioButton(this).apply {
            text = "Круглый   "
            setTextColor(Color.WHITE)
            isChecked = savedCircle
        }

        val radioSquare = RadioButton(this).apply {
            text = "Квадратный"
            setTextColor(Color.WHITE)
            isChecked = !savedCircle
        }

        radioGroup.addView(radioCircle)
        radioGroup.addView(radioSquare)

        tvSizeLabel = TextView(this).apply {
            text = "Размер виджета: $savedSize"
            textSize = 13f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }

        seekSize = SeekBar(this).apply {
            max = 80
            progress = (savedSize - 70).coerceIn(0, 80)
            setPadding(40, 2, 40, 8)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    tvSizeLabel.text = "Размер виджета: ${progress + 70}"
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }

        tvAlphaLabel = TextView(this).apply {
            text = "Непрозрачность виджета: $savedAlpha%"
            textSize = 13f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }

        seekAlpha = SeekBar(this).apply {
            max = 80
            progress = (savedAlpha - 20).coerceIn(0, 80)
            setPadding(40, 2, 40, 14)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    tvAlphaLabel.text = "Непрозрачность виджета: ${progress + 20}%"
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }

        val btnOverlay = Button(this).apply {
            text = "ОТКРЫТЬ ПОВЕРХ ОКОН"
            textSize = 15f
            setBackgroundColor(Color.parseColor("#2979FF"))
            setTextColor(Color.WHITE)
            setPadding(40, 22, 40, 22)
            setOnClickListener { startOverlayMode() }
        }

        val btnCloseOverlay = Button(this).apply {
            text = "УБРАТЬ ВИДЖЕТ С ЭКРАНА"
            textSize = 12f
            setBackgroundColor(Color.parseColor("#333333"))
            setTextColor(Color.parseColor("#FF5252"))
            setPadding(30, 16, 30, 16)
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 10 }
            layoutParams = lp
            setOnClickListener {
                stopService(Intent(this@MainActivity, FloatingService::class.java))
                Toast.makeText(this@MainActivity, "Виджет закрыт", Toast.LENGTH_SHORT).show()
            }
        }

        layout.addView(tvAvgSpeed)
        layout.addView(tvStatus)
        layout.addView(btnToggle)
        layout.addView(limitRow)
        layout.addView(presetsRow)
        layout.addView(divider)
        layout.addView(radioGroup)
        layout.addView(tvSizeLabel)
        layout.addView(seekSize)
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
        val sizeDp = seekSize.progress + 70
        val isCircle = radioCircle.isChecked
        val speedLimit = etSpeedLimit.text.toString().toIntOrNull() ?: 0

        getSharedPreferences("SpeedWidgetPrefs", Context.MODE_PRIVATE).edit()
            .putBoolean("IS_CIRCLE", isCircle)
            .putInt("ALPHA_PERCENT", alphaPercent)
            .putInt("SIZE_DP", sizeDp)
            .putInt("SPEED_LIMIT", speedLimit)
            .apply()

        val serviceIntent = Intent(this, FloatingService::class.java).apply {
            putExtra("IS_CIRCLE", isCircle)
            putExtra("ALPHA_PERCENT", alphaPercent)
            putExtra("SIZE_DP", sizeDp)
            putExtra("SPEED_LIMIT", speedLimit)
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
            currentSpeedKmh = 0
            lastLocation = null

            tvAvgSpeed.text = "0 км/ч"
            tvAvgSpeed.setTextColor(Color.parseColor("#00E676"))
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

            btnToggle.text = "СТАРТ (НА ВЕСЬ ЭКРАН)"
            btnToggle.setBackgroundColor(Color.parseColor("#00E676"))
            btnToggle.setTextColor(Color.BLACK)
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
}
class FloatingService : Service(), LocationListener {

    private lateinit var windowManager: WindowManager
    private lateinit var floatingView: LinearLayout
    private lateinit var tvSpeed: TextView
    private lateinit var tvSubInfo: TextView
    private lateinit var tvHint: TextView
    private lateinit var locationManager: LocationManager
    private lateinit var windowParams: WindowManager.LayoutParams

    private var isCircle = true
    private var alphaValue = 0.85f
    private var sizeDp = 110
    private var customLimit = 0
    private var speedLimit = 0

    private var isTracking = false
    private var startTime = 0L
    private var totalDistance = 0f
    private var currentSpeedKmh = 0
    private var lastLocation: Location? = null
    private var lastBeepTime = 0L
    private var lastTapTime = 0L

    private val handler = Handler(Looper.getMainLooper())
    private val timerRunnable = object : Runnable {
        override fun run() {
            if (isTracking) {
                val elapsedHours = (System.currentTimeMillis() - startTime) / 3600000.0
                if (elapsedHours > 0.0002) {
                    val avgSpeed = ((totalDistance / 1000.0) / elapsedHours).toInt()
                    val distKm = String.format("%.1f", totalDistance / 1000.0)
                    tvSpeed.text = "$avgSpeed"
                    tvSubInfo.text = "$currentSpeedKmh | $distKm км"

                    if (speedLimit > 0 && avgSpeed > speedLimit) {
                        tvSpeed.setTextColor(Color.parseColor("#FF1744"))
                        playAlertBeep()
                    } else {
                        tvSpeed.setTextColor(Color.WHITE)
                    }
                }
                handler.postDelayed(this, 500)
            }
        }
    }

    private fun playAlertBeep() {
        val now = System.currentTimeMillis()
        if (now - lastBeepTime > 4000) {
            lastBeepTime = now
            try {
                ToneGenerator(AudioManager.STREAM_ALARM, 90).startTone(ToneGenerator.TONE_PROP_BEEP2, 300)
            } catch (_: Exception) {}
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
        sizeDp = intent?.getIntExtra("SIZE_DP", 110) ?: 110
        customLimit = intent?.getIntExtra("SPEED_LIMIT", 0) ?: 0
        speedLimit = customLimit
        alphaValue = percent / 100f

        if (::floatingView.isInitialized) {
            floatingView.alpha = alphaValue
            updateHintText()
            updateWidgetSizeAndStyle()
        }
        return START_NOT_STICKY
    }

    override fun onCreate() {
        super.onCreate()
        startForegroundNotification()

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager

        val sizePx = (sizeDp * resources.displayMetrics.density).toInt()

        floatingView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            alpha = alphaValue
        }

        tvSpeed = TextView(this).apply {
            text = "0"
            textSize = sizeDp * 0.27f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }

        tvSubInfo = TextView(this).apply {
            text = "0 | 0.0 км"
            textSize = sizeDp * 0.095f
            setTextColor(Color.LTGRAY)
            gravity = Gravity.CENTER
        }

        tvHint = TextView(this).apply {
            text = "СТАРТ"
            textSize = sizeDp * 0.095f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#00E676"))
            gravity = Gravity.CENTER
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

        windowParams = WindowManager.LayoutParams(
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
                        initialX = windowParams.x
                        initialY = windowParams.y
                        initialTouchX = event.rawX
                        initialTouchY = event.rawY
                        isMoved = false
                        isLongPressed = false
                        longPressHandler.postDelayed(longPressRunnable, 3000)
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - initialTouchX).toInt()
                        val dy = (event.rawY - initialTouchY).toInt()
                        if (Math.abs(dx) > 12 || Math.abs(dy) > 12) {
                            isMoved = true
                            longPressHandler.removeCallbacks(longPressRunnable)
                            windowParams.x = initialX + dx
                            windowParams.y = initialY + dy
                            windowManager.updateViewLayout(floatingView, windowParams)
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        longPressHandler.removeCallbacks(longPressRunnable)
                        if (!isMoved && !isLongPressed && event.action == MotionEvent.ACTION_UP) {
                            val now = System.currentTimeMillis()
                            if (now - lastTapTime < 350) {
                                cycleLimitOnTheGo()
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
    }

    private fun cycleLimitOnTheGo() {
        val steps = mutableListOf(0, 50, 70, 90, 110)
        if (customLimit > 0 && !steps.contains(customLimit)) {
            steps.add(customLimit)
            steps.sort()
        }
        val idx = steps.indexOf(speedLimit)
        speedLimit = steps[(idx + 1) % steps.size]
        updateHintText()
        val msg = if (speedLimit > 0) "Лимит: $speedLimit км/ч" else "Лимит выключен"
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun updateHintText() {
        val limStr = if (speedLimit > 0) " • $speedLimit" else ""
        if (isTracking) {
            tvHint.text = "СТОП$limStr"
            tvHint.setTextColor(Color.parseColor("#FF1744"))
        } else {
            tvHint.text = "СТАРТ$limStr"
            tvHint.setTextColor(Color.parseColor("#00E676"))
        }
    }

    private fun updateWidgetSizeAndStyle() {
        val sizePx = (sizeDp * resources.displayMetrics.density).toInt()
        windowParams.width = sizePx
        windowParams.height = sizePx
        tvSpeed.textSize = sizeDp * 0.27f
        tvSubInfo.textSize = sizeDp * 0.095f
        tvHint.textSize = sizeDp * 0.095f

        val bg = GradientDrawable().apply {
            setColor(Color.parseColor("#121212"))
            shape = if (isCircle) GradientDrawable.OVAL else GradientDrawable.RECTANGLE
            if (!isCircle) cornerRadius = sizeDp * 0.24f
            setStroke(6, if (isTracking) Color.parseColor("#FF1744") else Color.parseColor("#00E676"))
        }
        floatingView.background = bg
        windowManager.updateViewLayout(floatingView, windowParams)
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
            updateHintText()
            updateWidgetSizeAndStyle()

            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 1f, this)
            handler.post(timerRunnable)
        } else {
            isTracking = false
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
            updateHintText()
            updateWidgetSizeAndStyle()

            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 1f, this)
            handler.post(timerRunnable)
        } else {
            isTracking = false
            locationManager.removeUpdates(this)
            handler.removeCallbacks(timerRunnable)

            updateHintText()
            updateWidgetSizeAndStyle()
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

        val stopIntent = Intent(this, FloatingService::class.java).apply {
            action = "ACTION_STOP_SERVICE"
        }
        val stopPending = PendingIntent.getService(
            this, 0, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Средняя скорость активна")
            .setContentText("Тап: старт/стоп | 2 тапа: смена лимита | 3 сек: закрыть")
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
