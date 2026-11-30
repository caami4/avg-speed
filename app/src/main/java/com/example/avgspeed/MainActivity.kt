package com.example.avgspeed

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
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

class MainActivity : AppCompatActivity(), LocationListener {

    private lateinit var locationManager: LocationManager
    private lateinit var tvAvgSpeed: TextView
    private lateinit var tvStatus: TextView
    private lateinit var btnToggle: Button
    private lateinit var radioCircle: RadioButton

    private var isTracking = false
    private var startTime = 0L
    private var totalDistance = 0f
    private var lastLocation: Location? = null
    private var speedLimit = 90
    private var speedTolerance = 0
    private var lastBeepTime = 0L
    private val toneGen = ToneGenerator(AudioManager.STREAM_ALARM, 100)

    private val handler = Handler(Looper.getMainLooper())
    private val timerRunnable = object : Runnable {
        override fun run() {
            if (isTracking) {
                val elapsedHours = (System.currentTimeMillis() - startTime) / 3600000.0
                if (elapsedHours > 0.0002) {
                    val avgSpeed = ((totalDistance / 1000.0) / elapsedHours).toInt()
                    tvAvgSpeed.text = "$avgSpeed км/ч"
                    checkSpeedLimit(avgSpeed)
                }
                handler.postDelayed(this, 500)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val prefs = getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
        speedLimit = prefs.getInt("LIMIT", 90)
        speedTolerance = prefs.getInt("TOLERANCE", 0)
        val savedSize = prefs.getInt("SIZE", 140)
        val savedAlpha = prefs.getInt("ALPHA", 90)
        val savedCircle = prefs.getBoolean("IS_CIRCLE", true)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#121212"))
            setPadding(30, 20, 30, 20)
        }

        tvAvgSpeed = TextView(this).apply {
            text = "0 км/ч"
            textSize = 44f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#00E676"))
            gravity = Gravity.CENTER
        }

        tvStatus = TextView(this).apply {
            text = "Обычный режим"
            textSize = 13f
            setTextColor(Color.GRAY)
            gravity = Gravity.CENTER
            setPadding(0, 2, 0, 14)
        }

        btnToggle = Button(this).apply {
            text = "СТАРТ (НА ВЕСЬ ЭКРАН)"
            textSize = 15f
            setBackgroundColor(Color.parseColor("#00E676"))
            setTextColor(Color.BLACK)
            setPadding(25, 18, 25, 18)
            setOnClickListener { toggleTracking() }
        }

        val tvLimitLabel = TextView(this).apply {
            text = "Лимит: ${if (speedLimit == 0) "ВЫКЛ" else "$speedLimit"} (запас +$speedTolerance)"
            textSize = 14f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, 20, 0, 6)
        }
        val limitRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        listOf(0, 50, 70, 90).forEach { lim ->
            val btn = Button(this).apply {
                text = if (lim == 0) "ВЫКЛ" else "$lim"
                textSize = 13f
                setBackgroundColor(Color.parseColor("#2A2A2A"))
                setTextColor(Color.WHITE)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(4, 0, 4, 0)
                }
                setOnClickListener { applyNewLimit(lim, speedTolerance, prefs, tvLimitLabel) }
            }
            limitRow.addView(btn)
        }

        val tolRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 0)
        }
        listOf(0, 3, 5, 8).forEach { tol ->
            val btn = Button(this).apply {
                text = "+$tol"
                textSize = 13f
                setBackgroundColor(Color.parseColor("#22332B"))
                setTextColor(Color.parseColor("#00E676"))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(4, 0, 4, 0)
                }
                setOnClickListener { applyNewLimit(speedLimit, tol, prefs, tvLimitLabel) }
            }
            tolRow.addView(btn)
        }

        val customRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 0)
        }
        val etCustomLimit = EditText(this).apply {
            hint = "Свой лимит (напр. 85)"
            setHintTextColor(Color.GRAY)
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#222222"))
            inputType = InputType.TYPE_CLASS_NUMBER
            gravity = Gravity.CENTER
            setPadding(15, 14, 15, 14)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 2f).apply {
                setMargins(4, 0, 8, 0)
            }
        }
        val btnSetCustom = Button(this).apply {
            text = "ОК"
            textSize = 14f
            setBackgroundColor(Color.parseColor("#00E676"))
            setTextColor(Color.BLACK)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(0, 0, 4, 0)
            }
            setOnClickListener {
                val entered = etCustomLimit.text.toString().toIntOrNull()
                if (entered != null && entered in 0..300) {
                    applyNewLimit(entered, speedTolerance, prefs, tvLimitLabel)
                    etCustomLimit.text.clear()
                    val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                    imm.hideSoftInputFromWindow(etCustomLimit.windowToken, 0)
                } else {
                    Toast.makeText(this@MainActivity, "Введите число от 0 до 300", Toast.LENGTH_SHORT).show()
                }
            }
        }
        customRow.addView(etCustomLimit)
        customRow.addView(btnSetCustom)

        val divider = TextView(this).apply {
            text = "─── Настройки виджета поверх окон ───"
            textSize = 13f
            setTextColor(Color.LTGRAY)
            gravity = Gravity.CENTER
            setPadding(0, 18, 0, 8)
        }

        val radioGroup = RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            gravity = Gravity.CENTER
        }
        radioCircle = RadioButton(this).apply {
            id = View.generateViewId()
            text = "Круглый   "
            setTextColor(Color.WHITE)
            isChecked = savedCircle
        }
        val radioSquare = RadioButton(this).apply {
            id = View.generateViewId()
            text = "Квадратный"
            setTextColor(Color.WHITE)
            isChecked = !savedCircle
        }
        radioGroup.addView(radioCircle)
        radioGroup.addView(radioSquare)
        radioGroup.setOnCheckedChangeListener { _, checkedId ->
            prefs.edit().putBoolean("IS_CIRCLE", checkedId == radioCircle.id).apply()
            notifyWidgetUpdate()
        }
        val tvSizeLabel = TextView(this).apply {
            text = "Размер виджета: $savedSize"
            textSize = 13f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, 10, 0, 2)
        }
        val seekSize = SeekBar(this).apply {
            max = 140
            progress = (savedSize - 80).coerceIn(0, 140)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val sz = p + 80
                    tvSizeLabel.text = "Размер виджета: $sz"
                    prefs.edit().putInt("SIZE", sz).apply()
                    if (fromUser) notifyWidgetUpdate()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }

        val tvAlphaLabel = TextView(this).apply {
            text = "Непрозрачность виджета: $savedAlpha%"
            textSize = 13f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, 10, 0, 2)
        }
        val seekAlpha = SeekBar(this).apply {
            max = 80
            progress = (savedAlpha - 20).coerceIn(0, 80)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val al = p + 20
                    tvAlphaLabel.text = "Непрозрачность виджета: $al%"
                    prefs.edit().putInt("ALPHA", al).apply()
                    if (fromUser) notifyWidgetUpdate()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        val smartCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 18, 24, 18)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.parseColor("#1E1E1E"))
                cornerRadius = 24f
                setStroke(2, Color.parseColor("#333333"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 14 }
        }

        val swYellow = android.widget.Switch(this).apply {
            text = "🟡 Жёлтая зона (за 2 км/ч до лимита)"
            textSize = 14f
            setTextColor(Color.WHITE)
            isChecked = prefs.getBoolean("YELLOW_ZONE", true)
            setPadding(0, 6, 0, 12)
            setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean("YELLOW_ZONE", isChecked).apply()
                notifyWidgetUpdate()
            }
        }

        val swAutoReset = android.widget.Switch(this).apply {
            text = "⏱ Авто-сброс при стоянке (> 3 мин)"
            textSize = 14f
            setTextColor(Color.WHITE)
            isChecked = prefs.getBoolean("AUTO_RESET", true)
            setPadding(0, 12, 0, 6)
            setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean("AUTO_RESET", isChecked).apply()
                notifyWidgetUpdate()
            }
        }

        smartCard.addView(swYellow)
        smartCard.addView(swAutoReset)

        val btnHistory = Button(this).apply {
            text = "📊 ИСТОРИЯ ПОСЛЕДНИХ 10 ЗАМЕРОВ"
            textSize = 13f
            setTextColor(Color.parseColor("#E0E0E0"))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.parseColor("#262626"))
                cornerRadius = 20f
                setStroke(2, Color.parseColor("#444444"))
            }
            setPadding(20, 18, 20, 18)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 12 }
            setOnClickListener {
                val raw = prefs.getString("HISTORY_LIST", "") ?: ""
                val msg = if (raw.isEmpty()) "История пока пуста.\nПроедьте участок и нажмите «Стоп» на виджете." else raw
                android.app.AlertDialog.Builder(this@MainActivity)
                    .setTitle("История замеров")
                    .setMessage(msg)
                    .setPositiveButton("Закрыть", null)
                    .setNeutralButton("Очистить") { _, _ ->
                        prefs.edit().remove("HISTORY_LIST").apply()
                        Toast.makeText(this@MainActivity, "История очищена", Toast.LENGTH_SHORT).show()
                    }
                    .show()
            }
        }
 val btnOverlay = Button(this).apply {
            text = "ОТКРЫТЬ ПОВЕРХ ОКОН"
            textSize = 15f
            setBackgroundColor(Color.parseColor("#2979FF"))
            setTextColor(Color.WHITE)
            setPadding(25, 22, 25, 22)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 16 }
            setOnClickListener { startOverlayMode() }
        }

        val btnCloseOverlay = Button(this).apply {
            text = "УБРАТЬ ВИДЖЕТ С ЭКРАНА"
            textSize = 12f
            setBackgroundColor(Color.parseColor("#333333"))
            setTextColor(Color.parseColor("#FF5252"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 8 }
            setOnClickListener {
                stopService(Intent(this@MainActivity, FloatingService::class.java))
                Toast.makeText(this@MainActivity, "Виджет выключен", Toast.LENGTH_SHORT).show()
            }
        }

        listOf(
            tvAvgSpeed, tvStatus, btnToggle, tvLimitLabel, limitRow, tolRow, customRow,
            divider, radioGroup, tvSizeLabel, seekSize, tvAlphaLabel, seekAlpha,
            smartCard, btnHistory, btnOverlay, btnCloseOverlay
  ).forEach { layout.addView(it) }
        setContentView(layout)

        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
        requestPermissions()
    }

    private fun applyNewLimit(lim: Int, tol: Int, prefs: android.content.SharedPreferences, label: TextView) {
        speedLimit = lim
        speedTolerance = tol
        prefs.edit().putInt("LIMIT", lim).putInt("TOLERANCE", tol).apply()
        label.text = "Лимит: ${if (lim == 0) "ВЫКЛ" else "$lim"} (запас +$tol)"
        notifyWidgetUpdate()
    }

    private fun notifyWidgetUpdate() {
        if (FloatingService.isRunning) {
            val intent = Intent(this, FloatingService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
        }
    }

    private fun checkSpeedLimit(avgSpeed: Int) {
        val effectiveLimit = speedLimit + speedTolerance
        if (speedLimit > 0 && avgSpeed > effectiveLimit) {
            tvAvgSpeed.setTextColor(Color.parseColor("#FF1744"))
            val now = System.currentTimeMillis()
            if (now - lastBeepTime > 5000) {
                toneGen.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 300)
                lastBeepTime = now
            }
        } else {
            tvAvgSpeed.setTextColor(Color.parseColor("#00E676"))
        }
    }

    private fun requestPermissions() {
        val perms = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) perms.add(Manifest.permission.POST_NOTIFICATIONS)
        ActivityCompat.requestPermissions(this, perms.toTypedArray(), 1)
    }

    private fun startOverlayMode() {
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions()
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Разрешите показ поверх других окон", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        if (isTracking) toggleTracking()
        val intent = Intent(this, FloatingService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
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
