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

        if (intent?.getBooleanExtra("SHORTCUT_WAZE_PLUS", false) == true) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)) {
                val svc = Intent(this, FloatingService::class.java).apply {
                    putExtra("FROM_NAV_COMBO", true)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svc) else startService(svc)
            }
            val wazeIntent = packageManager.getLaunchIntentForPackage("com.waze")
                ?: packageManager.getLaunchIntentForPackage("com.google.android.apps.maps")
            if (wazeIntent != null) startActivity(wazeIntent)
            finish()
            return
        }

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

        val isLight = prefs.getBoolean("LIGHT_THEME", false)
        fun makeMainCardBtn(label: String, weight: Float = 1f, rMargin: Int = 0, lMargin: Int = 0): Button {
            return Button(this).apply {
                text = label
                textSize = 10.5f
                isSingleLine = true
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(if (isLight) Color.parseColor("#111827") else Color.WHITE)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor(if (isLight) "#FFFFFF" else "#1C2128"))
                    cornerRadius = 20f
                    setStroke(2, Color.parseColor(if (isLight) "#CBD5E1" else "#30363D"))
                }
                setPadding(10, 22, 10, 22)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight).apply {
                    rightMargin = rMargin
                    leftMargin = lMargin
                }
            }
        }

        val bottomRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 20 }
        }
        val btnSettings = makeMainCardBtn("⚙️ НАСТРОЙКИ", 1f, rMargin = 5).apply {
            setOnClickListener { showSettingsDialog(prefs) }
        }
        val btnQuickZones = makeMainCardBtn("📍 УЧАСТКИ", 1f, rMargin = 5, lMargin = 5).apply {
            setOnClickListener { showZoneCalibrateDialog() }
        }
        val btnHistory = makeMainCardBtn("📊 ИСТОРИЯ", 1f, lMargin = 5).apply {
            setOnClickListener { showHistoryDialog(prefs) }
        }
        bottomRow.addView(btnSettings)
        bottomRow.addView(btnQuickZones)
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

        styleMainScreen(layout, tvAvgSpeed, tvStatus, tvLimitLabel, limitRow, tolRow, isLight, prefs.getFloat("UI_SCALE", 1.0f))

        setContentView(rootScroll)
        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
        requestPermissions()
    }

    private fun styleMainScreen(
        root: LinearLayout,
        tvSpeed: TextView,
        tvSt: TextView,
        tvLim: TextView,
        lRow: LinearLayout,
        tRow: LinearLayout,
        isLight: Boolean,
        scale: Float
    ) {
        val bgColor = if (isLight) "#F1F5F9" else "#0D1117"
        val cardColor = if (isLight) "#FFFFFF" else "#161B22"
        val strokeColor = if (isLight) "#CBD5E1" else "#2A3441"
        val textMain = if (isLight) "#111827" else "#FFFFFF"

        fun cardBg() = GradientDrawable().apply {
            setColor(Color.parseColor(cardColor))
            cornerRadius = 24f
            setStroke(2, Color.parseColor(strokeColor))
        }
        root.setBackgroundColor(Color.parseColor(bgColor))
        (root.parent as? ScrollView)?.setBackgroundColor(Color.parseColor(bgColor))
        tvSpeed.background = cardBg()
        tvSpeed.setPadding(24, 24, 24, 12)
        tvSt.setTextColor(Color.parseColor(if (isLight) "#475569" else "#9CA3AF"))
        tvLim.setTextColor(Color.parseColor(textMain))
        lRow.background = cardBg()
        lRow.setPadding(12, 12, 12, 12)
        tRow.background = cardBg()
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

        val radioGroup = RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 6, 0, 0)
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
            text = "⏱️ Авто-сброс (стоянка > 3 мин)"
            textSize = 13f
            isChecked = prefs.getBoolean("AUTO_RESET", true)
            setPadding(0, 12, 0, 8)
            setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean("AUTO_RESET", isChecked).apply()
                notifyWidgetUpdate()
            }
        }
        val swLatviaZones = Switch(this).apply {
            text = "🇱🇻 Участки Латвии (автостарт/финиш)"
            textSize = 13f
            isChecked = prefs.getBoolean("AUTO_ZONES_LV", true)
            setPadding(0, 12, 0, 14)
            setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean("AUTO_ZONES_LV", isChecked).apply()
                notifyWidgetUpdate()
            }
        }


        val swAutoNavWidget = Switch(this).apply {
            text = "🚗 Автозапуск кружка с навигатором"
            textSize = 13f
            isChecked = prefs.getBoolean("AUTO_NAV_WIDGET", false)
            setPadding(0, 12, 0, 6)
            setOnCheckedChangeListener { _, enabled ->
                prefs.edit().putBoolean("AUTO_NAV_WIDGET", enabled).apply()
                if (enabled && !isNavServiceEnabled()) {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Нужно разрешение Android")
                        .setMessage("Для автоматического появления кружка включи службу AvgSpeed LV в настройках специальных возможностей. После включения вернись в приложение.")
                        .setPositiveButton("Открыть настройки") { _, _ ->
                            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        }
                        .setNegativeButton("Позже", null)
                        .show()
                }
                if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this@MainActivity)) {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                }
            }
        }
        val isLight = prefs.getBoolean("LIGHT_THEME", false)
        fun makeMenuCard(title: String, onClick: () -> Unit): Button {
            return Button(this).apply {
                text = title
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setTextColor(if (isLight) Color.parseColor("#111827") else Color.WHITE)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor(if (isLight) "#F1F5F9" else "#1C2128"))
                    cornerRadius = 20f
                    setStroke(2, Color.parseColor(if (isLight) "#CBD5E1" else "#30363D"))
                }
                setPadding(28, 24, 28, 24)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = 14 }
                setOnClickListener { onClick() }
            }
        }

        val btnChooseNavApps = makeMenuCard("📱  ВЫБРАТЬ НАВИГАЦИОННЫЕ ПРИЛОЖЕНИЯ") {
            showNavAppsPickerDialog(prefs)
        }
        val btnAudio = makeMenuCard("🔊  НАСТРОЙКИ ЗВУКА И СИГНАЛА") {
            showAudioSettingsDialog(prefs)
        }
        val btnAppearance = makeMenuCard("🎨  ВНЕШНИЙ ВИД И РАЗМЕР ТЕКСТА") {
            showAppearanceDialog(prefs)
        }
        val btnShortcut = makeMenuCard("📌  СОЗДАТЬ ЯРЛЫК «WAZE+»") {
            createWazePlusShortcut()
        }
        val btnAbout = makeMenuCard("ℹ️  О ПРИЛОЖЕНИИ") {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                packageManager.getPackageInfo(packageName, 0)
            }
            val versionName = info.versionName ?: "неизвестно"
            val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
            AlertDialog.Builder(this@MainActivity)
                .setTitle("ℹ️ AvgSpeed LV")
                .setMessage("Версия: $versionName\nНомер сборки: $versionCode")
                .setPositiveButton("Закрыть", null)
                .show()
        }

        listOf(
            radioGroup, tvSizeLabel, seekSize, tvAlphaLabel, seekAlpha,
            customRow, swYellow, swAutoReset, swLatviaZones,
            swAutoNavWidget, btnChooseNavApps,
            btnAudio, btnAppearance, btnShortcut, btnAbout
        ).forEach { box.addView(it) }

        applyTextScale(box, prefs.getFloat("UI_SCALE", 1.0f))
        val scrollSettings = ScrollView(this).apply { addView(box) }

        AlertDialog.Builder(this)
            .setTitle("⚙️ Настройки виджета")
            .setView(scrollSettings)
            .setPositiveButton("Готово", null)
            .show()
    }

    private fun showAppearanceDialog(prefs: android.content.SharedPreferences) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 24, 40, 20)
        }

        val tvTheme = TextView(this).apply {
            text = "Тема оформления приложения:"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, 8)
        }
        val rgTheme = RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            setPadding(0, 0, 0, 18)
        }
        val rbDark = RadioButton(this).apply { id = View.generateViewId(); text = "🌙 Тёмная   "; textSize = 14f }
        val rbLight = RadioButton(this).apply { id = View.generateViewId(); text = "☀️ Светлая"; textSize = 14f }
        rgTheme.addView(rbDark)
        rgTheme.addView(rbLight)
        val isLightNow = prefs.getBoolean("LIGHT_THEME", false)
        if (isLightNow) rbLight.isChecked = true else rbDark.isChecked = true

        val curScale = prefs.getFloat("UI_SCALE", 1.0f)
        val tvFontLabel = TextView(this).apply {
            text = "Размер текста меню: ${(curScale * 100).toInt()}%"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 6, 0, 6)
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

        listOf(tvTheme, rgTheme, tvFontLabel, seekFont).forEach { box.addView(it) }
        applyTextScale(box, curScale)

        AlertDialog.Builder(this)
            .setTitle("🎨 Внешний вид и шрифт")
            .setView(box)
            .setPositiveButton("Применить") { _, _ ->
                val wantLight = (rgTheme.checkedRadioButtonId == rbLight.id)
                if (wantLight != isLightNow) {
                    prefs.edit().putBoolean("LIGHT_THEME", wantLight).apply()
                    recreate()
                }
            }
            .setNegativeButton("Отмена", null)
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
            saveHistoryEntry()
        }
    }

    private fun saveHistoryEntry() {
        val prefs = getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
        val elapsedMs = (System.currentTimeMillis() - startTime).coerceAtLeast(0L)
        val elapsedSeconds = elapsedMs / 1000L
        val average = if (elapsedMs > 0L) {
            (totalDistance / 1000.0) / (elapsedMs / 3600000.0)
        } else 0.0
        val date = java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", java.util.Locale.getDefault())
            .format(java.util.Date())

        val entry = "${System.currentTimeMillis()}|$date | " +
            "${String.format(java.util.Locale.getDefault(), "%.1f", average)} км/ч" +
            " | ${String.format(java.util.Locale.getDefault(), "%.2f", totalDistance / 1000.0)} км" +
            " | ${elapsedSeconds / 60} мин"
        val history = prefs.getStringSet("TRIP_HISTORY", emptySet())?.toMutableSet() ?: mutableSetOf()
        history.add(entry)
        val trimmedHistory = history.sortedByDescending { it.substringBefore("|").toLongOrNull() ?: 0L }
            .take(50)
            .toSet()
        prefs.edit().putStringSet("TRIP_HISTORY", trimmedHistory).apply()
    }

    private fun showHistoryDialog(prefs: android.content.SharedPreferences) {
        val history = prefs.getStringSet("TRIP_HISTORY", emptySet())
            ?.toList()
            ?.sortedByDescending { it.substringBefore("|").toLongOrNull() ?: 0L }
            ?: emptyList()

        val message = if (history.isEmpty()) {
            "Пока нет сохранённых поездок."
        } else {
            history.joinToString("\\n\\n") { it.substringAfter("|", it) }
        }

        val builder = AlertDialog.Builder(this)
            .setTitle("📊 История замеров")
            .setMessage(message)
            .setPositiveButton("Закрыть", null)

        if (history.isNotEmpty()) {
            builder.setNeutralButton("Очистить") { _, _ ->
                prefs.edit().remove("TRIP_HISTORY").apply()
                Toast.makeText(this, "История очищена", Toast.LENGTH_SHORT).show()
            }
        }
        builder.show()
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

        val swAll = Switch(this).apply {
            text = "🔊 Звук и подсказки (общий)"
            textSize = 14f
            isChecked = prefs.getBoolean("SOUND_ALL", true)
            setOnCheckedChangeListener { _, isChecked -> prefs.edit().putBoolean("SOUND_ALL", isChecked).apply() }
        }
        val tvMaster = TextView(this).apply {
            text = "Общая громкость: ${prefs.getInt("SOUND_VOLUME", 80)}%"
            textSize = 13f
            setPadding(0, 10, 0, 2)
        }
        val sbMaster = SeekBar(this).apply {
            max = 100
            progress = prefs.getInt("SOUND_VOLUME", 80)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    tvMaster.text = "Общая громкость: $p%"
                    if (fromUser) prefs.edit().putInt("SOUND_VOLUME", p).apply()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }

        val swVoice = Switch(this).apply {
            text = "🗣️ Голосовые предупреждения"
            textSize = 14f
            setPadding(0, 14, 0, 0)
            isChecked = prefs.getBoolean("SOUND_VOICE", true)
            setOnCheckedChangeListener { _, isChecked -> prefs.edit().putBoolean("SOUND_VOICE", isChecked).apply() }
        }
        val tvVoice = TextView(this).apply {
            text = "Громкость голоса: ${prefs.getInt("VOICE_VOLUME", 100)}%"
            textSize = 13f
            setPadding(0, 8, 0, 2)
        }
        val sbVoice = SeekBar(this).apply {
            max = 100
            progress = prefs.getInt("VOICE_VOLUME", 100)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    tvVoice.text = "Громкость голоса: $p%"
                    if (fromUser) prefs.edit().putInt("VOICE_VOLUME", p).apply()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }

        val swBeep = Switch(this).apply {
            text = "🔔 Звуковой сигнал (бипер)"
            textSize = 14f
            setPadding(0, 14, 0, 0)
            isChecked = prefs.getBoolean("SOUND_BEEP", true)
            setOnCheckedChangeListener { _, isChecked -> prefs.edit().putBoolean("SOUND_BEEP", isChecked).apply() }
        }
        val tvBeep = TextView(this).apply {
            text = "Громкость бипера: ${prefs.getInt("BEEP_VOLUME", 100)}%"
            textSize = 13f
            setPadding(0, 8, 0, 2)
        }
        val sbBeep = SeekBar(this).apply {
            max = 100
            progress = prefs.getInt("BEEP_VOLUME", 100)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    tvBeep.text = "Громкость бипера: $p%"
                    if (fromUser) prefs.edit().putInt("BEEP_VOLUME", p).apply()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }

        val rgTone = RadioGroup(this).apply { setPadding(0, 10, 0, 0) }
        val tones = listOf(
            "🔔 Мягкий двойной сигнал" to android.media.ToneGenerator.TONE_PROP_BEEP2,
            "🚨 Тревожный гудок" to android.media.ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK,
            "📡 Короткий радарный пик" to android.media.ToneGenerator.TONE_PROP_BEEP,
            "🎵 Высокий колокольчик" to android.media.ToneGenerator.TONE_PROP_ACK
        )
        val curTone = prefs.getInt("SOUND_TONE", android.media.ToneGenerator.TONE_PROP_BEEP2)
        tones.forEach { (label, code) ->
            val rb = RadioButton(this).apply {
                id = View.generateViewId()
                text = label
                textSize = 13f
                isChecked = (code == curTone)
                setOnClickListener {
                    prefs.edit().putInt("SOUND_TONE", code).apply()
                    val m = prefs.getInt("SOUND_VOLUME", 80) / 100f
                    val b = prefs.getInt("BEEP_VOLUME", 100)
                    val v = (m * b).toInt().coerceIn(5, 100)
                    android.media.ToneGenerator(android.media.AudioManager.STREAM_MUSIC, v).startTone(code, 300)
                }
            }
            rgTone.addView(rb)
        }

        listOf(swAll, tvMaster, sbMaster, swVoice, tvVoice, sbVoice, swBeep, tvBeep, sbBeep, rgTone).forEach { box.addView(it) }
        applyTextScale(box, prefs.getFloat("UI_SCALE", 1.0f))

        val scroll = ScrollView(this).apply { addView(box) }
        AlertDialog.Builder(this)
            .setTitle("🔊 Настройки звука и сигнала")
            .setView(scroll)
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
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(36, 20, 36, 12)

        val tvStatus = TextView(this)
        tvStatus.text = if (hasA) "✅ Точка А записана! Проедьте вторую рамку → «Точка Б»." else "1. Под первой рамкой → «Точка А».\n2. Под второй рамкой → «Точка Б»."
        tvStatus.textSize = 13f
        tvStatus.setPadding(0, 0, 0, 12)

        fun getGpsNow(): Location? {
            if (androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.ACCESS_FINE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED) return null
            val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
            return lm.getLastKnownLocation(LocationManager.GPS_PROVIDER) ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        }

        val btnRow = LinearLayout(this)
        btnRow.orientation = LinearLayout.HORIZONTAL

        val btnA = Button(this)
        btnA.text = "📍 Точка А"
        btnA.setOnClickListener {
            val loc = getGpsNow()
            if (loc == null) {
                Toast.makeText(this, "Нет GPS сигнала, включите виджет на 2 сек", Toast.LENGTH_SHORT).show()
            } else {
                prefs.edit().putFloat("CAL_LAT_A", loc.latitude.toFloat()).putFloat("CAL_LON_A", loc.longitude.toFloat()).apply()
                tvStatus.text = "✅ Точка А записана! Теперь под второй рамкой нажмите «Точка Б»."
                Toast.makeText(this, "Точка А сохранена!", Toast.LENGTH_SHORT).show()
            }
        }

        val btnB = Button(this)
        btnB.text = "🏁 Точка Б"
        btnB.setOnClickListener {
            if (!prefs.contains("CAL_LAT_A")) {
                Toast.makeText(this, "Сначала нажмите «Точка А» под первой рамкой!", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val loc = getGpsNow() ?: return@setOnClickListener
            val latA = prefs.getFloat("CAL_LAT_A", 0f).toDouble()
            val lonA = prefs.getFloat("CAL_LON_A", 0f).toDouble()
            val distKm = LatviaSpeedZones.distanceMeters(latA, lonA, loc.latitude, loc.longitude) / 1000.0

            val saveBox = LinearLayout(this)
            saveBox.orientation = LinearLayout.VERTICAL
            saveBox.setPadding(40, 16, 40, 8)

            val tvLen = TextView(this)
            tvLen.text = "Длина участка: ${String.format(java.util.Locale.US, "%.2f", distKm)} км"
            val etName = EditText(this)
            etName.hint = "Название (напр. Кекава - Иецава)"
            val etLim = EditText(this)
            etLim.hint = "Лимит км/ч (напр. 90)"
            etLim.inputType = android.text.InputType.TYPE_CLASS_NUMBER

            saveBox.addView(tvLen)
            saveBox.addView(etName)
            saveBox.addView(etLim)

            AlertDialog.Builder(this)
                .setTitle("Сохранить участок")
                .setView(saveBox)
                .setPositiveButton("Сохранить") { _, _ ->
                    val name = etName.text.toString().ifBlank { "Мой участок" }
                    val lim = etLim.text.toString().toIntOrNull() ?: 90
                    LatviaSpeedZones.addCustomZone(
                        this,
                        SpeedZone("custom_${System.currentTimeMillis()}", name, latA, lonA, loc.latitude, loc.longitude, lim)
                    )
                    prefs.edit().remove("CAL_LAT_A").remove("CAL_LON_A").apply()
                    Toast.makeText(this, "✅ Участок «$name» сохранён!", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Отмена", null)
                .show()
        }

        btnRow.addView(btnA, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        btnRow.addView(btnB, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val backupRow = LinearLayout(this)
        backupRow.orientation = LinearLayout.HORIZONTAL
        backupRow.setPadding(0, 8, 0, 8)

        val btnCopy = Button(this)
        btnCopy.text = "📋 Копировать"
        btnCopy.textSize = 12f
        btnCopy.setOnClickListener {
            val json = prefs.getString("CUSTOM_ZONES_JSON", "[]") ?: "[]"
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("AvgSpeedZones", json))
            Toast.makeText(this, "📋 Участки скопированы в буфер!", Toast.LENGTH_SHORT).show()
        }

        val btnPaste = Button(this)
        btnPaste.text = "📥 Вставить"
        btnPaste.textSize = 12f
        btnPaste.setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            val clip = cm.primaryClip?.getItemAt(0)?.text?.toString()?.trim() ?: ""
            if (clip.startsWith("[")) {
                prefs.edit().putString("CUSTOM_ZONES_JSON", clip).apply()
                Toast.makeText(this, "✅ Участки импортированы!", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "В буфере нет списка участков", Toast.LENGTH_SHORT).show()
            }
        }

        backupRow.addView(btnCopy, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        backupRow.addView(btnPaste, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        box.addView(tvStatus)
        box.addView(btnRow)
        box.addView(backupRow)

        val zones = LatviaSpeedZones.getCustomZones(this)
        if (zones.isEmpty()) {
            val tvEmpty = TextView(this)
            tvEmpty.text = "Сохранённых участков пока нет."
            tvEmpty.setPadding(0, 12, 0, 0)
            box.addView(tvEmpty)
        } else {
            zones.forEachIndexed { idx, z ->
                val lenKm = LatviaSpeedZones.distanceMeters(z.latA, z.lonA, z.latB, z.lonB) / 1000.0
                val row = LinearLayout(this)
                row.orientation = LinearLayout.HORIZONTAL
                row.gravity = Gravity.CENTER_VERTICAL
                row.setPadding(0, 8, 0, 8)

                val tvInfo = TextView(this)
                tvInfo.text = "${idx + 1}. ${z.name} (${z.limit} км/ч • ${String.format(java.util.Locale.US, "%.2f", lenKm)} км)"
                tvInfo.textSize = 13f

                val btnDel = Button(this)
                btnDel.text = "🗑️"
                btnDel.setOnClickListener {
                    LatviaSpeedZones.deleteCustomZone(this, z.id)
                    Toast.makeText(this, "Удалено", Toast.LENGTH_SHORT).show()
                }

                row.addView(tvInfo, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(btnDel)
                box.addView(row)
            }
        }

        applyTextScale(box, prefs.getFloat("UI_SCALE", 1.0f))

        val scroll = ScrollView(this)
        scroll.addView(box)
        AlertDialog.Builder(this)
            .setTitle("📍 Мои участки и калибровка")
            .setView(scroll)
            .setPositiveButton("Закрыть", null)
            .show()
    }
}
