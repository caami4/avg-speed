package com.example.avgspeed

import android.Manifest
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat

class MainActivity : AppCompatActivity(), LocationListener {

    private lateinit var locationManager: LocationManager
    private lateinit var tvAvgSpeed: TextView
    private lateinit var tvStatus: TextView
    private lateinit var tvLimitLabel: TextView
    private lateinit var btnToggle: Button

    private var isTracking = false
    private var startTime = 0L
    private var totalDistance = 0f
    private var lastLocation: Location? = null
    private var speedLimit = 90
    private var speedTolerance = 0

    private val handler = Handler(Looper.getMainLooper())
    private val timerRunnable = object : Runnable {
        override fun run() {
            if (isTracking) {
                val elapsedHours = (System.currentTimeMillis() - startTime) / 3600000.0
                if (elapsedHours > 0.0001) {
                    val avgSpeed = (totalDistance / 1000.0) / elapsedHours
                    tvAvgSpeed.text = String.format("%.1f км/ч", avgSpeed)
                }
                handler.postDelayed(this, 500)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
                if (intent?.getBooleanExtra("AUTO_START_WIDGET", false) == true) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)) {
                val svc = Intent(this, FloatingService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svc) else startService(svc)
            }
            moveTaskToBack(true)
            finish()
            return
        }

        val prefs = getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
        speedLimit = prefs.getInt("LIMIT", 90)
        speedTolerance = prefs.getInt("TOLERANCE", 0)

        val rootScroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#121212"))
            isFillViewport = true
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(32, 36, 32, 36)
        }
        rootScroll.addView(layout)

        tvAvgSpeed = TextView(this).apply {
            text = "0.0 км/ч"
            textSize = 64f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#00E676"))
            gravity = Gravity.CENTER
        }

        tvStatus = TextView(this).apply {
            text = "Обычный режим"
            textSize = 14f
            setTextColor(Color.GRAY)
            gravity = Gravity.CENTER
            setPadding(0, 4, 0, 18)
        }

        btnToggle = Button(this).apply {
            text = "СТАРТ (НА ВЕСЬ ЭКРАН)"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setBackgroundColor(Color.parseColor("#00C853"))
            setTextColor(Color.BLACK)
            setPadding(24, 22, 24, 22)
            setOnClickListener { toggleTracking() }
        }
        tvLimitLabel = TextView(this).apply {
            text = "Лимит: $speedLimit (запас +$speedTolerance)"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, 26, 0, 12)
        }

        val limitRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        listOf(0 to "ВЫКЛ", 50 to "50", 70 to "70", 90 to "90").forEach { (lim, label) ->
            val btn = Button(this).apply {
                text = label
                textSize = 14f
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor("#2A2A2A"))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(5, 4, 5, 4)
                }
                setOnClickListener { applyNewLimit(lim, speedTolerance, prefs, tvLimitLabel) }
            }
            limitRow.addView(btn)
        }

        val tolRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        listOf(0, 3, 5, 8).forEach { tol ->
            val btn = Button(this).apply {
                text = "+$tol"
                textSize = 14f
                setTextColor(Color.parseColor("#80CBC4"))
                setBackgroundColor(Color.parseColor("#222222"))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(5, 4, 5, 16)
                }
                setOnClickListener { applyNewLimit(speedLimit, tol, prefs, tvLimitLabel) }
            }
            tolRow.addView(btn)
        }

        val btnOverlay = Button(this).apply {
            text = "ОТКРЫТЬ ПОВЕРХ ОКОН"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setBackgroundColor(Color.parseColor("#2979FF"))
            setTextColor(Color.WHITE)
            setPadding(24, 24, 24, 24)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 14 }
            setOnClickListener { startOverlayMode() }
        }

        val btnCloseOverlay = Button(this).apply {
            text = "УБРАТЬ ВИДЖЕТ С ЭКРАНА"
            textSize = 12f
            setBackgroundColor(Color.parseColor("#2A1818"))
            setTextColor(Color.parseColor("#FF5252"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 10 }
            setOnClickListener {
                stopService(Intent(this@MainActivity, FloatingService::class.java))
                Toast.makeText(this@MainActivity, "Виджет выключен", Toast.LENGTH_SHORT).show()
            }
        }

        val bottomRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 20 }
        }

        val btnSettings = Button(this).apply {
            text = "⚙️ НАСТРОЙКИ"
            textSize = 13f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#242424"))
                cornerRadius = 18f
                setStroke(2, Color.parseColor("#3D3D3D"))
            }
            setPadding(12, 20, 12, 20)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = 8
            }
            setOnClickListener { showSettingsDialog(prefs) }
        }

        val btnHistory = Button(this).apply {
            text = "📊 ИСТОРИЯ"
            textSize = 13f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#242424"))
                cornerRadius = 18f
                setStroke(2, Color.parseColor("#3D3D3D"))
            }
            setPadding(12, 20, 12, 20)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = 8
            }
            setOnClickListener { showHistoryDialog(prefs) }
        }
        bottomRow.addView(btnSettings)
        bottomRow.addView(btnHistory)
        val btnWazeCombo = Button(this).apply {
            text = "🚗 ЗАПУСТИТЬ WAZE + ВИДЖЕТ"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setBackgroundColor(Color.parseColor("#00B0FF"))
            setTextColor(Color.BLACK)
            setPadding(20, 18, 20, 18)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 10 }
            setOnClickListener {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this@MainActivity)) {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                } else {
                    val svc = Intent(this@MainActivity, FloatingService::class.java)
                                    svc.putExtra("FROM_NAV_COMBO", true)
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svc) else startService(svc)
                    val wazeIntent = packageManager.getLaunchIntentForPackage("com.waze")
                        ?: packageManager.getLaunchIntentForPackage("com.google.android.apps.maps")
                    if (wazeIntent != null) {
                        startActivity(wazeIntent)
                    } else {
                        Toast.makeText(this@MainActivity, "Waze не найден, виджет запущен", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        listOf(
            tvAvgSpeed, tvStatus, btnToggle,
            tvLimitLabel, limitRow, tolRow,
            btnWazeCombo, btnOverlay, btnCloseOverlay, bottomRow
        ).forEach { layout.addView(it) }

        setContentView(rootScroll)
        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
        requestPermissions()
    }

    private fun showSettingsDialog(prefs: android.content.SharedPreferences) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 24, 40, 16)
        }

        val radioGroup = RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val rbCircle = RadioButton(this).apply { text = "Круглый   "; textSize = 14f }
        val rbSquare = RadioButton(this).apply { text = "Квадратный"; textSize = 14f }
        radioGroup.addView(rbCircle)
        radioGroup.addView(rbSquare)
        if (prefs.getBoolean("IS_CIRCLE", true)) rbCircle.isChecked = true else rbSquare.isChecked = true
        radioGroup.setOnCheckedChangeListener { _, checkedId ->
            prefs.edit().putBoolean("IS_CIRCLE", checkedId == rbCircle.id).apply()
            notifyWidgetUpdate()
        }

        val tvSizeLabel = TextView(this).apply {
            text = "Размер виджета: ${prefs.getInt("SIZE", 110)}"
            textSize = 13f
            setPadding(0, 16, 0, 4)
        }
        val seekSize = SeekBar(this).apply {
            max = 110
            progress = (prefs.getInt("SIZE", 110) - 90).coerceIn(0, 110)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val sz = p + 90
                    tvSizeLabel.text = "Размер виджета: $sz"
                    prefs.edit().putInt("SIZE", sz).apply()
                    if (fromUser) notifyWidgetUpdate()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }

        val tvAlphaLabel = TextView(this).apply {
            text = "Непрозрачность: ${prefs.getInt("ALPHA", 90)}%"
            textSize = 13f
            setPadding(0, 14, 0, 4)
        }
        val seekAlpha = SeekBar(this).apply {
            max = 80
            progress = (prefs.getInt("ALPHA", 90) - 20).coerceIn(0, 80)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val al = p + 20
                    tvAlphaLabel.text = "Непрозрачность: $al%"
                    prefs.edit().putInt("ALPHA", al).apply()
                    if (fromUser) notifyWidgetUpdate()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }

        val customRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 18, 0, 10)
        }
        val etCustom = EditText(this).apply {
            hint = "Свой лимит (напр. 85)"
            inputType = InputType.TYPE_CLASS_NUMBER
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnCustomOk = Button(this).apply {
            text = "ОК"
            setOnClickListener {
                val valLim = etCustom.text.toString().toIntOrNull()
                if (valLim != null && valLim in 0..300) {
                    applyNewLimit(valLim, speedTolerance, prefs, tvLimitLabel)
                    Toast.makeText(this@MainActivity, "Лимит $valLim установлен", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this@MainActivity, "Введите число от 0 до 300", Toast.LENGTH_SHORT).show()
                }
            }
        }
        customRow.addView(etCustom)
        customRow.addView(btnCustomOk)

        val swYellow = Switch(this).apply {
            text = "🟡 Жёлтая зона (за 2 км/ч)"
            textSize = 13f
            isChecked = prefs.getBoolean("YELLOW_ZONE", true)
            setPadding(0, 12, 0, 12)
            setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean("YELLOW_ZONE", isChecked).apply()
                notifyWidgetUpdate()
            }
        }

        val swAutoReset = Switch(this).apply {
            text = "⏱ Авто-сброс (стоянка > 3 мин)"
            textSize = 13f
            isChecked = prefs.getBoolean("AUTO_RESET", true)
            setPadding(0, 12, 0, 8)
            setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean("AUTO_RESET", isChecked).apply()
                notifyWidgetUpdate()
            }
        }
        val swAutoNav = Switch(this).apply {
            text = "🚗 Автозапуск с навигатором"
            textSize = 13f
            isChecked = prefs.getBoolean("AUTO_LAUNCH_NAV", false)
            setPadding(0, 12, 0, 8)
            setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean("AUTO_LAUNCH_NAV", isChecked).apply()
                if (isChecked && !isNavServiceEnabled()) {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Нужно разрешение")
                        .setMessage("Чтобы виджет сам запускался при открытии Waze или Карт, включите «Средняя скорость» в разделе «Специальные возможности».")
                        .setPositiveButton("Открыть настройки") { _, _ ->
                            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        }
                        .setNegativeButton("Позже", null)
                        .show()
                }
            }
        }
        val swLatviaZones = Switch(this).apply {
            text = "🇱🇻 Участки Латвии (автостарт/финиш)"
            textSize = 13f
            isChecked = prefs.getBoolean("AUTO_ZONES_LV", true)
            setPadding(0, 12, 0, 8)
            setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean("AUTO_ZONES_LV", isChecked).apply()
                notifyWidgetUpdate()
            }
        }

        val btnSelectNavApps = Button(this).apply {
            text = "📱 Выбрать приложения (Waze, Карты...)"
            textSize = 12.5f
            setOnClickListener {
                showNavAppsPickerDialog(prefs)
            }
        }
listOf(radioGroup, tvSizeLabel, seekSize, tvAlphaLabel, seekAlpha, customRow, swYellow, swAutoReset, swAutoNav, swLatviaZones, btnSelectNavApps )
            .forEach { box.addView(it) }

        AlertDialog.Builder(this)
            .setTitle("⚙️ Настройки виджета")
            .setView(box)
            .setPositiveButton("Готово", null)
            .show()
    }

    private fun showHistoryDialog(prefs: android.content.SharedPreferences) {
        val raw = prefs.getString("HISTORY_LIST", "") ?: ""
        val msg = if (raw.isEmpty()) "История пока пуста.\nПроедьте участок и нажмите «Стоп» на виджете." else raw
        AlertDialog.Builder(this)
            .setTitle("📊 История замеров")
            .setMessage(msg)
            .setPositiveButton("Закрыть", null)
            .setNeutralButton("Очистить") { _, _ ->
                prefs.edit().remove("HISTORY_LIST").apply()
                Toast.makeText(this, "История очищена", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun applyNewLimit(lim: Int, tol: Int, prefs: android.content.SharedPreferences, label: TextView) {
        speedLimit = lim
        speedTolerance = tol
        label.text = "Лимит: $speedLimit (запас +$speedTolerance)"
        prefs.edit().putInt("LIMIT", speedLimit).putInt("TOLERANCE", speedTolerance).apply()
        notifyWidgetUpdate()
    }

    private fun notifyWidgetUpdate() {
        if (FloatingService.isRunning) {
            val intent = Intent(this, FloatingService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
            else startService(intent)
        }
    }

    private fun startOverlayMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Разрешите показ поверх других окон!", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        val intent = Intent(this, FloatingService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
        else startService(intent)
        moveTaskToBack(true)
    }

    private fun requestPermissions() {
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.ACCESS_FINE_LOCATION), 1)
        }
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
            btnToggle.text = "СТОП"
            btnToggle.setBackgroundColor(Color.parseColor("#D50000"))
            btnToggle.setTextColor(Color.WHITE)
            tvStatus.text = "Идёт замер..."
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 1f, this)
            handler.post(timerRunnable)
        } else {
            isTracking = false
            btnToggle.text = "СТАРТ (НА ВЕСЬ ЭКРАН)"
            btnToggle.setBackgroundColor(Color.parseColor("#00C853"))
            btnToggle.setTextColor(Color.BLACK)
            tvStatus.text = "Обычный режим"
            locationManager.removeUpdates(this)
            handler.removeCallbacks(timerRunnable)
        }
    }

    override fun onLocationChanged(location: Location) {
        if (isTracking) {
            lastLocation?.let { totalDistance += it.distanceTo(location) }
            lastLocation = location
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(timerRunnable)
        locationManager.removeUpdates(this)
    }
        private fun isNavServiceEnabled(): Boolean {
        val expected = "$packageName/${NavAccessibilityService::class.java.canonicalName}"
        val enabledServices = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return enabledServices.split(':').any { it.equals(expected, ignoreCase = true) }
    }

    private fun showNavAppsPickerDialog(prefs: android.content.SharedPreferences) {
        val pm = packageManager
        val installed = pm.getInstalledApplications(0)
            .filter { pm.getLaunchIntentForPackage(it.packageName) != null && it.packageName != packageName }
            .sortedWith(compareBy({
                it.packageName !in setOf("com.waze", "com.google.android.apps.maps", "info.mapcam.droid")
            }, {
                pm.getApplicationLabel(it).toString().lowercase()
            }))

        val labels = installed.map { pm.getApplicationLabel(it).toString() }.toTypedArray()
        val packages = installed.map { it.packageName }
        val defaultSet = setOf("com.waze", "com.google.android.apps.maps", "info.mapcam.droid")
        val currentSet = (prefs.getStringSet("NAV_PACKAGES", defaultSet) ?: defaultSet).toMutableSet()
        val checkedItems = packages.map { it in currentSet }.toBooleanArray()

        AlertDialog.Builder(this)
            .setTitle("Запускать виджет вместе с:")
            .setMultiChoiceItems(labels, checkedItems) { _, which, isChecked ->
                if (isChecked) currentSet.add(packages[which]) else currentSet.remove(packages[which])
            }
            .setPositiveButton("Сохранить") { _, _ ->
                prefs.edit().putStringSet("NAV_PACKAGES", currentSet).apply()
                Toast.makeText(this, "Выбрано программ: ${currentSet.size}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

}
