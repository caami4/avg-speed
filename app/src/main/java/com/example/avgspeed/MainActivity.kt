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
import android.view.View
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

        styleMainScreen(layout, tvAvgSpeed, tvStatus, limitRow, tolRow, prefs.getFloat("UI_SCALE", 1.0f))

        setContentView(rootScroll)
        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
        requestPermissions()
    }

    private fun styleMainScreen(root: LinearLayout, tvSpeed: TextView, tvSt: TextView, lRow: LinearLayout, tRow: LinearLayout, scale: Float) {
        fun cardBg(hex: String) = android.graphics.drawable.GradientDrawable().apply {
            setColor(Color.parseColor(hex))
            cornerRadius = 24f
            setStroke(2, Color.parseColor("#2A3441"))
        }
        root.setBackgroundColor(Color.parseColor("#0D1117"))
        tvSpeed.background = cardBg("#161B22")
        tvSpeed.setPadding(24, 24, 24, 12)
        lRow.background = cardBg("#161B22")
        lRow.setPadding(12, 12, 12, 12)
        tRow.background = cardBg("#161B22")
        tRow.setPadding(12, 12, 12, 12)
        applyTextScale(root, scale)
    }

    private fun applyTextScale(v: View, scale: Float) {
        if (v is TextView) {
            val base = (v.getTag(0x7f010001) as? Float) ?: (v.textSize / resources.displayMetrics.scaledDensity).also {
                v.setTag(0x7f010001, it)
            }
            v.textSize = base * scale
        }
        if (v is android.view.ViewGroup) {
            for (i in 0 until v.childCount) applyTextScale(v.getChildAt(i), scale)
        }
    }

    private fun showSettingsDialog(prefs: android.content.SharedPreferences) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 24, 40, 16)
        }

        val curScale = prefs.getFloat("UI_SCALE", 1.0f)
        val tvFontLabel = TextView(this).apply {
            text = "Размер текста меню: ${(curScale * 100).toInt()}%"
            textSize = 14f
            setPadding(0, 0, 0, 6)
        }
        val seekFont = SeekBar(this).apply {
            max = 70
            progress = ((curScale - 0.8f) * 100).toInt().coerceIn(0, 70)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val newScale = 0.8f + (p / 100f)
                    tvFontLabel.text = "Размер текста меню: ${(newScale * 100).toInt()}%"
                    if (fromUser) {
                        prefs.edit().putFloat("UI_SCALE", newScale).apply()
                        applyTextScale(box, newScale)
                        (window.decorView.findViewById<View>(android.R.id.content) as? android.view.ViewGroup)?.let {
                            applyTextScale(it, newScale)
                        }
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }

        val radioGroup = RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 12, 0, 0)
        }
        val rbCircle = RadioButton(this).apply { id = View.generateViewId(); text = "Круглый   "; textSize = 14f }
        val rbSquare = RadioButton(this).apply { id = View.generateViewId(); text = "Квадратный"; textSize = 14f }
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
            textSize = 13f
            setOnClickListener { showNavAppsPickerDialog(prefs) }
        }
        val btnZones = Button(this).apply {
            text = "📍 Мои участки и калибровка (Точка А / Б)"
            textSize = 13f
            setOnClickListener { showZoneCalibrateDialog() }
        }
        val btnAudio = Button(this).apply {
            text = "🔊 Настройки звука и выбор сигнала"
            textSize = 13f
            setOnClickListener { showAudioSettingsDialog(prefs) }
        }
        val btnShortcut = Button(this).apply {
            text = "📌 Создать ярлык «Waze+» на экране"
            textSize = 13f
            setOnClickListener { createWazePlusShortcut() }
        }

        listOf(
            tvFontLabel, seekFont,
            radioGroup, tvSizeLabel, seekSize, tvAlphaLabel, seekAlpha,
            customRow, swYellow, swAutoReset, swAutoNav, swLatviaZones,
            btnSelectNavApps, btnZones, btnAudio, btnShortcut
        ).forEach { box.addView(it) }

        applyTextScale(box, prefs.getFloat("UI_SCALE", 1.0f))
        val scrollSettings = ScrollView(this).apply { addView(box) }

        AlertDialog.Builder(this)
            .setTitle("⚙️ Настройки виджета")
            .setView(scrollSettings)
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
        if (::locationManager.isInitialized) {
            locationManager.removeUpdates(this)
        }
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
        val checkedItems = BooleanArray(packages.size) { i -> packages[i] in currentSet }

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

    private fun showAudioSettingsDialog(prefs: android.content.SharedPreferences) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 20, 40, 15)
        }
        val rgTone = RadioGroup(this)
        val tones = listOf(
            "🔔 Мягкий двойной сигнал",
            "🚨 Тревожный гудок",
            "📡 Короткий радарный пик",
            "🎵 Высокий колокольчик",
            "🗣️ Только голос (без писка)"
        )
        val curTone = prefs.getInt("ALERT_TONE", 0)
        tones.forEachIndexed { idx, label ->
            val rb = RadioButton(this).apply {
                id = View.generateViewId()
                text = label
                textSize = 14f
                isChecked = (idx == curTone)
                setOnClickListener {
                    prefs.edit().putInt("ALERT_TONE", idx).apply()
                    if (idx < 4) {
                        val tg = android.media.ToneGenerator(android.media.AudioManager.STREAM_ALARM, 95)
                        val toneType = when (idx) {
                            1 -> android.media.ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK
                            2 -> android.media.ToneGenerator.TONE_PROP_BEEP
                            3 -> android.media.ToneGenerator.TONE_PROP_ACK
                            else -> android.media.ToneGenerator.TONE_PROP_BEEP2
                        }
                        tg.startTone(toneType, 350)
                    }
                }
            }
            rgTone.addView(rb)
        }
        box.addView(rgTone)
        applyTextScale(box, prefs.getFloat("UI_SCALE", 1.0f))

        AlertDialog.Builder(this)
            .setTitle("🔊 Настройки звука и сигнала")
            .setView(box)
            .setPositiveButton("Готово", null)
            .show()
    }

    private fun createWazePlusShortcut() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val sm = getSystemService(android.content.pm.ShortcutManager::class.java)
            if (sm != null && sm.isRequestPinShortcutSupported) {
                val shortcutIntent = Intent(this, MainActivity::class.java).apply {
                    action = Intent.ACTION_VIEW
                    putExtra("SHORTCUT_WAZE_PLUS", true)
                }
                val info = android.content.pm.ShortcutInfo.Builder(this, "waze_plus_combo")
                    .setShortLabel("Waze+")
                    .setLongLabel("Waze + средняя скорость")
                    .setIcon(android.graphics.drawable.Icon.createWithResource(this, android.R.drawable.ic_menu_compass))
                    .setIntent(shortcutIntent)
                    .build()
                sm.requestPinShortcut(info, null)
                Toast.makeText(this, "📌 Ярлык «Waze+» добавляется на экран!", Toast.LENGTH_SHORT).show()
            }
        }
    }
        private fun showZoneCalibrateDialog() {
        val prefs = getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
        val hasA = prefs.contains("CAL_LAT_A")
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 20, 36, 12)
        }
        val tvStatus = TextView(this).apply {
            text = if (hasA) "✅ Точка А записана! Проедьте вторую рамку → «Точка Б»." else "1. Под первой рамкой → «Точка А».\n2. Под второй рамкой → «Точка Б»."
            textSize = 13f
            setPadding(0, 0, 0, 12)
        }

        fun getGpsNow(): Location? {
            if (androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.ACCESS_FINE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED) return null
            val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
            return lm.getLastKnownLocation(LocationManager.GPS_PROVIDER) ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        }

        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btnA = Button(this).apply {
            text = "📍 Точка А"
            setOnClickListener {
                val loc = getGpsNow()
                if (loc != null) {
                    prefs.edit().putFloat("CAL_LAT_A", loc.latitude.toFloat()).putFloat("CAL_LON_A", loc.longitude.toFloat()).apply()
                    tvStatus.text = "✅ Точка А сохранена (${String.format(java.util.Locale.US, "%.5f, %.5f", loc.latitude, loc.longitude)})."
                    Toast.makeText(this@MainActivity, "📍 Точка А записана!", Toast.LENGTH_SHORT).show()
                } else Toast.makeText(this@MainActivity, "Нет сигнала GPS.", Toast.LENGTH_SHORT).show()
            }
        }
        val btnB = Button(this).apply {
            text = "🏁 Точка Б"
            setOnClickListener {
                val loc = getGpsNow()
                if (loc == null) { Toast.makeText(this@MainActivity, "Нет сигнала GPS.", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
                if (!prefs.contains("CAL_LAT_A")) { Toast.makeText(this@MainActivity, "Сначала нажмите «Точка А»!", Toast.LENGTH_SHORT).show(); return@setOnClickListener }
                val latA = prefs.getFloat("CAL_LAT_A", 0f).toDouble()
                val lonA = prefs.getFloat("CAL_LON_A", 0f).toDouble()
                val distKm = LatviaSpeedZones.distanceMeters(latA, lonA, loc.latitude, loc.longitude) / 1000.0
                val etName = EditText(this@MainActivity).apply { hint = "Название (напр. Кекава - Иецава)" }
                val etLim = EditText(this@MainActivity).apply {
                    hint = "Лимит (напр. 90)"
                    inputType = android.text.InputType.TYPE_CLASS_NUMBER
                    setText("90")
                }
                val saveBox = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 20, 40, 10); addView(etName); addView(etLim) }
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Новый участок (${String.format(java.util.Locale.US, "%.2f", distKm)} км)")
                    .setView(saveBox)
                    .setPositiveButton("Сохранить") { _, _ ->
                        val name = etName.text.toString().trim().ifEmpty { "Мой участок" }
                        val lim = etLim.text.toString().toIntOrNull() ?: 90
                                        LatviaSpeedZones.addCustomZone(
                    this@MainActivity,
                                               SpeedZone("custom_${System.currentTimeMillis()}", name, latA, lonA, loc.latitude, loc.longitude, lim)

                )

                        prefs.edit().remove("CAL_LAT_A").remove("CAL_LON_A").apply()
                        Toast.makeText(this@MainActivity, "✅ Участок «$name» сохранён!", Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("Отмена", null).show()
            }
        }
        btnRow.addView(btnA, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        btnRow.addView(btnB, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val backupRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 8, 0, 8) }
        val btnCopy = Button(this).apply {
            text = "📋 Копировать"
            textSize = 12f
            setOnClickListener {
                val json = prefs.getString("CUSTOM_ZONES_JSON", "[]") ?: "[]"
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("AvgSpeedZones", json))
                Toast.makeText(this@MainActivity, "📋 Участки скопированы в буфер!", Toast.LENGTH_SHORT).show()
            }
        }
        val btnPaste = Button(this).apply {
            text = "📥 Вставить"
            textSize = 12f
            setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                val clip = cm.primaryClip?.getItemAt(0)?.text?.toString()?.trim() ?: ""
                if (clip.startsWith("[")) {
                    prefs.edit().putString("CUSTOM_ZONES_JSON", clip).apply()
                    Toast.makeText(this@MainActivity, "✅ Участки импортированы!", Toast.LENGTH_SHORT).show()
                } else Toast.makeText(this@MainActivity, "В буфере нет списка участков", Toast.LENGTH_SHORT).show()
            }
        }
        backupRow.addView(btnCopy, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        backupRow.addView(btnPaste, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        box.addView(tvStatus)
        box.addView(btnRow)
        box.addView(backupRow)

        val zones = LatviaSpeedZones.getCustomZones(this)
        if (zones.isEmpty()) {
            box.addView(TextView(this).apply { text = "Сохранённых участков пока нет."; setPadding(0, 12, 0, 0) })
        } else {
            zones.forEachIndexed { idx, z ->
                val lenKm = LatviaSpeedZones.distanceMeters(z.latA, z.lonA, z.latB, z.lonB) / 1000.0
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, 8, 0, 8) }
                val tvInfo = TextView(this).apply {
                    text = "${idx + 1}. ${z.name} (${z.limit} км/ч • ${String.format(java.util.Locale.US, "%.2f", lenKm)} км)"
                    textSize = 13f
                }
                val btnDel = Button(this).apply {
                    text = "🗑️"
                    setOnClickListener {
                                            LatviaSpeedZones.deleteCustomZone(this@MainActivity, z.id)
                                   Toast.makeText(this@MainActivity, "Удалено", Toast.LENGTH_SHORT).show()
                    }
                }
                row.addView(tvInfo, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(btnDel)
                box.addView(row)
            }
        }
        applyTextScale(box, prefs.getFloat("UI_SCALE", 1.0f))

        val scroll = ScrollView(this).apply { addView(box) }
        AlertDialog.Builder(this)
            .setTitle("📍 Мои участки и калибровка")
            .setView(scroll)
            .setPositiveButton("Закрыть", null)
            .show()
    }
}

