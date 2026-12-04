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
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.util.Locale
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

        val btnRadarRegistry = Button(this).apply {
            text = "🇱🇻 РАДАРЫ ЛАТВИИ — СПИСОК И ПРОВЕРКА"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#263B53"))
                cornerRadius = 18f
            }
            setPadding(18, 18, 18, 18)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 12 }
            setOnClickListener { showRadarRegistryDialog() }
        }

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
            btnWazeCombo, btnOverlay, btnCloseOverlay, bottomRow, btnRadarRegistry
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
        val tvNavHideDelay = TextView(this).apply {
            text = "⏱ Задержка скрытия кружка: ${prefs.getInt("NAV_WIDGET_HIDE_DELAY_SEC", 15).coerceIn(0, 200)} сек."
            textSize = 13f
            setPadding(0, 2, 0, 2)
        }
        val seekNavHideDelay = SeekBar(this).apply {
            max = 200
            progress = prefs.getInt("NAV_WIDGET_HIDE_DELAY_SEC", 15).coerceIn(0, 200)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    tvNavHideDelay.text = "⏱ Задержка скрытия кружка: $progress сек."
                    if (fromUser) prefs.edit().putInt("NAV_WIDGET_HIDE_DELAY_SEC", progress).apply()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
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
        val btnWidgetContent = makeMenuCard("🧩  СОДЕРЖИМОЕ ВИДЖЕТА") {
            showWidgetContentDialog(prefs)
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
            tvNavHideDelay, seekNavHideDelay,
            radioGroup, tvSizeLabel, seekSize, tvAlphaLabel, seekAlpha,
            customRow, swYellow, swAutoReset, swLatviaZones,
            swAutoNavWidget, btnChooseNavApps, btnWidgetContent, btnAudio, btnAppearance, btnShortcut, btnAbout
        ).forEach { box.addView(it) }

        applyTextScale(box, prefs.getFloat("UI_SCALE", 1.0f))
        val scrollSettings = ScrollView(this).apply { addView(box) }

        AlertDialog.Builder(this)
            .setTitle("⚙️ Настройки виджета")
            .setView(scrollSettings)
            .setPositiveButton("Готово", null)
            .show()
    }

    private fun showRadarRegistryDialog() {
        val prefs = getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
        val checked = prefs.getStringSet("RADAR_VERIFIED_IDS", emptySet())?.toMutableSet() ?: mutableSetOf()
        val defaults = LatviaSpeedZones.defaultZones
        val customs = LatviaSpeedZones.getCustomZones(this)
        val all = customs + defaults
        val verifiedCount = all.count { checked.contains(it.id) }
        val recordedCount = all.count { it.routePoints.size >= 2 }
        fun endpointMatchScore(standard: SpeedZone, custom: SpeedZone): Pair<Double, Double> {
            val directA = LatviaSpeedZones.distanceMeters(standard.latA, standard.lonA, custom.latA, custom.lonA).toDouble()
            val directB = LatviaSpeedZones.distanceMeters(standard.latB, standard.lonB, custom.latB, custom.lonB).toDouble()
            val reverseA = LatviaSpeedZones.distanceMeters(standard.latA, standard.lonA, custom.latB, custom.lonB).toDouble()
            val reverseB = LatviaSpeedZones.distanceMeters(standard.latB, standard.lonB, custom.latA, custom.lonA).toDouble()
            val direct = directA + directB
            val reverse = reverseA + reverseB
            return if (direct <= reverse) Pair(direct, maxOf(directA, directB)) else Pair(reverse, maxOf(reverseA, reverseB))
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 20, 36, 16)
        }
        val summary = TextView(this).apply {
            text = "Участки средней скорости\nВ базе: ${all.size} • GPS-трек записан: $recordedCount • Отмечено проверенными: $verifiedCount\n\nГалочку «Проверено мной» ставь только после сверки реального участка и направления. Наличие записи в базе само по себе не означает, что координаты подтверждены.\n\nТеперь можно привязать свой проверенный GPS-трек к стандартному участку. Исходная запись сохраняется, а автоматическое распознавание использует твой маршрут."
            textSize = 14f
            setPadding(0, 0, 0, 16)
        }
        box.addView(summary)

        fun addSection(title: String, zones: List<SpeedZone>, isCustom: Boolean) {
            box.addView(TextView(this).apply {
                text = title
                textSize = 16f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, 12, 0, 8)
            })
            zones.forEach { zone ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, 8, 0, 8)
                }
                val routeStatus = if (zone.routePoints.size >= 2) {
                    "GPS-трек: есть (${zone.routePoints.size} точек)"
                } else {
                    "GPS-трек: отсутствует — автостарт пока не готов"
                }
                val details = TextView(this).apply {
                    text = "${zone.name}\n${zone.lengthKm().let { String.format(Locale.US, "%.1f", it) }} км • лимит ${zone.limit} км/ч\n$routeStatus"
                    textSize = 13f
                }
                val check = CheckBox(this).apply {
                    text = "Проверено мной (координаты и направление)"
                    textSize = 13f
                    isChecked = checked.contains(zone.id)
                    setOnCheckedChangeListener { _, value ->
                        if (value) checked.add(zone.id) else checked.remove(zone.id)
                        prefs.edit().putStringSet("RADAR_VERIFIED_IDS", checked.toSet()).apply()
                    }
                }
                row.addView(details)
                row.addView(check)

                if (isCustom) {
                    val linkedDefaults = defaults.filter { LatviaSpeedZones.getMergedCustomId(this, it.id) == zone.id }
                    if (linkedDefaults.isNotEmpty()) {
                        row.addView(TextView(this).apply {
                            text = "🔗 Используется вместо: ${linkedDefaults.joinToString { it.name }}"
                            textSize = 12f
                            setTextColor(Color.parseColor("#80CBC4"))
                        })
                    }
                } else {
                    val linkedCustomId = LatviaSpeedZones.getMergedCustomId(this, zone.id)
                    if (linkedCustomId != null) {
                        val linked = customs.firstOrNull { it.id == linkedCustomId }
                        row.addView(TextView(this).apply {
                            text = if (linked != null) {
                                "✅ Используется твой GPS-трек: ${linked.name} • ${linked.routePoints.size} точек • ${String.format(Locale.US, "%.1f", linked.lengthKm())} км"
                            } else "⚠️ Привязанный маршрут не найден"
                            textSize = 12f
                            setTextColor(Color.parseColor("#80CBC4"))
                        })
                        val restore = Button(this).apply {
                            text = "↩ Вернуть стандартную запись"
                            setOnClickListener {
                                AlertDialog.Builder(this@MainActivity)
                                    .setTitle("Вернуть стандартный участок?")
                                    .setMessage("Для ${zone.name} снова будут использоваться стандартные координаты. Твой GPS-трек останется в разделе «Мои записанные участки».")
                                    .setPositiveButton("Вернуть") { _, _ ->
                                        LatviaSpeedZones.restoreDefaultZone(this@MainActivity, zone.id)
                                        showRadarRegistryDialog()
                                    }
                                    .setNegativeButton("Отмена", null)
                                    .show()
                            }
                        }
                        row.addView(restore)
                    } else {
                        val candidates = customs.map { custom ->
                            val score = endpointMatchScore(zone, custom)
                            Triple(custom, score.first, score.second)
                        }.filter { it.third <= 6000.0 }
                            .sortedBy { it.second }
                        val linkButton = Button(this).apply {
                            text = if (candidates.isEmpty()) "Выбрать мой GPS-трек" else "🔗 Найти / привязать мой GPS-трек (${candidates.size})"
                            setOnClickListener {
                                if (customs.isEmpty()) {
                                    Toast.makeText(this@MainActivity, "Сначала запиши свой GPS-маршрут", Toast.LENGTH_SHORT).show()
                                } else {
                                    val options = customs.map { custom ->
                                        val score = endpointMatchScore(zone, custom)
                                        val isCandidate = score.second <= 6000.0
                                        val marker = if (isCandidate) "✓ возможное совпадение" else "⚠ далеко от концов участка"
                                        "${custom.name} • ${String.format(Locale.US, "%.1f", custom.lengthKm())} км • ${custom.routePoints.size} точек • $marker"
                                    }.toTypedArray()
                                    AlertDialog.Builder(this@MainActivity)
                                        .setTitle("Выбери свой маршрут для ${zone.name}")
                                        .setItems(options) { _, which ->
                                            val selected = customs[which]
                                            val score = endpointMatchScore(zone, selected)
                                            val warning = if (score.second <= 6000.0) {
                                                "Концы маршрутов близки (максимальное расхождение около ${(score.second / 1000.0).let { String.format(Locale.US, "%.1f", it) }} км)."
                                            } else {
                                                "Внимание: концы маршрутов отличаются более чем на 6 км. Проверь, что это действительно тот же участок."
                                            }
                                            AlertDialog.Builder(this@MainActivity)
                                                .setTitle("Заменить стандартный трек?")
                                                .setMessage("Стандартный участок: ${zone.name}\nТвой маршрут: ${selected.name}\nТвой GPS-трек: ${selected.routePoints.size} точек, ${String.format(Locale.US, "%.1f", selected.lengthKm())} км, лимит ${selected.limit} км/ч.\n\n$warning\n\nТвой маршрут останется в пользовательской базе. В автоматическом распознавании он заменит стандартную запись. Это действие можно отменить.")
                                                .setPositiveButton("Заменить моим GPS-треком") { _, _ ->
                                                    LatviaSpeedZones.replaceDefaultWithCustom(this@MainActivity, zone.id, selected.id)
                                                    val updatedChecks = prefs.getStringSet("RADAR_VERIFIED_IDS", emptySet())?.toMutableSet() ?: mutableSetOf()
                                                    updatedChecks.add(zone.id)
                                                    updatedChecks.add(selected.id)
                                                    prefs.edit().putStringSet("RADAR_VERIFIED_IDS", updatedChecks).apply()
                                                    Toast.makeText(this@MainActivity, "Твой GPS-трек привязан к ${zone.name}", Toast.LENGTH_LONG).show()
                                                    showRadarRegistryDialog()
                                                }
                                                .setNegativeButton("Отмена", null)
                                                .show()
                                        }
                                        .setNegativeButton("Закрыть", null)
                                        .show()
                                }
                            }
                        }
                        row.addView(linkButton)
                    }
                }
                box.addView(row)
                val line = View(this).apply {
                    setBackgroundColor(Color.parseColor("#44515F"))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, 1
                    )
                }
                box.addView(line)
            }
        }

        addSection("Мои записанные участки", customs, true)
        addSection("Стандартные участки в приложении", defaults, false)
        box.addView(TextView(this).apply {
            text = "Одиночные стационарные радары\nИх список пока не внесён в приложение. Добавим отдельным разделом после сверки официальных координат CSDD/LVC — не будем подставлять приблизительные точки."
            textSize = 13f
            setPadding(0, 18, 0, 8)
        })
        val scroll = ScrollView(this).apply { addView(box) }
        AlertDialog.Builder(this)
            .setTitle("🇱🇻 Реестр радаров и участков")
            .setView(scroll)
            .setPositiveButton("Готово", null)
            .setNeutralButton("Снять все отметки") { _, _ ->
                prefs.edit().remove("RADAR_VERIFIED_IDS").apply()
                Toast.makeText(this, "Отметки проверки сброшены", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun showWidgetContentDialog(prefs: android.content.SharedPreferences) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 20, 40, 16)
        }
        fun option(title: String, key: String, defaultValue: Boolean): Switch {
            return Switch(this).apply {
                text = title
                textSize = 14f
                isChecked = prefs.getBoolean(key, defaultValue)
                setPadding(0, 8, 0, 8)
                setOnCheckedChangeListener { _, checked ->
                    prefs.edit().putBoolean(key, checked).apply()
                    notifyWidgetUpdate()
                }
            }
        }
        box.addView(TextView(this).apply {
            text = "Главная средняя скорость всегда остаётся крупной. Выбери дополнительные данные:"
            textSize = 13f
            setPadding(0, 0, 0, 10)
        })
        box.addView(option("Текущая скорость", "WIDGET_SHOW_CURRENT", true))
        box.addView(option("Пройденное расстояние", "WIDGET_SHOW_DISTANCE", true))
        box.addView(option("Время движения", "WIDGET_SHOW_TIME", true))
        box.addView(option("Название участка", "WIDGET_SHOW_ROUTE", false))
        box.addView(option("Оставшееся расстояние участка", "WIDGET_SHOW_REMAINING", false))
        box.addView(option("Лимит скорости", "WIDGET_SHOW_LIMIT", true))
        box.addView(option("Автоматический размер текста", "WIDGET_AUTO_TEXT_SIZE", true))
        applyTextScale(box, prefs.getFloat("UI_SCALE", 1.0f))
        AlertDialog.Builder(this)
            .setTitle("🧩 Содержимое виджета")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Готово", null)
            .setNeutralButton("По умолчанию") { _, _ ->
                prefs.edit()
                    .putBoolean("WIDGET_SHOW_CURRENT", true)
                    .putBoolean("WIDGET_SHOW_DISTANCE", true)
                    .putBoolean("WIDGET_SHOW_TIME", true)
                    .putBoolean("WIDGET_SHOW_ROUTE", false)
                    .putBoolean("WIDGET_SHOW_REMAINING", false)
                    .putBoolean("WIDGET_SHOW_LIMIT", true)
                    .putBoolean("WIDGET_AUTO_TEXT_SIZE", true)
                    .apply()
                notifyWidgetUpdate()
            }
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
        val savedTrackCount = try {
            org.json.JSONArray(prefs.getString("ZONE_TRACK_POINTS", "[]") ?: "[]").length()
        } catch (_: Exception) { 0 }
        val recordingActive = prefs.getBoolean("ZONE_TRACK_RECORDING", false)

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 20, 36, 12)
        }
        val tvStatus = TextView(this).apply {
            textSize = 14f
            setPadding(0, 0, 0, 14)
            text = if (recordingActive) {
                "🔴 Запись трека продолжается. Точек: $savedTrackCount. Для завершения нажмите «ТОЧКА Б — ФИНИШ»."
            } else if (savedTrackCount > 0) {
                "Есть сохранённая запись из $savedTrackCount GPS-точек. Можно завершить её или начать новую."
            } else {
                "Запишите участок одним проездом: нажмите старт у первой рамки, затем финиш у второй. GPS-трек сохранится целиком."
            }
        }

        fun largeRecordButton(label: String, color: String): Button = Button(this).apply {
            text = label
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor(color))
                cornerRadius = 18f
            }
            setPadding(18, 22, 18, 22)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 12 }
        }

        val btnA = largeRecordButton("📍 ТОЧКА А — СТАРТ ЗАПИСИ", "#167C45")
        val btnB = largeRecordButton("🏁 ТОЧКА Б — ФИНИШ И СОХРАНЕНИЕ", "#245EA8")
        btnA.setOnClickListener {
            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions()
                Toast.makeText(this, "Разрешите точную геолокацию и повторите", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
                AlertDialog.Builder(this)
                    .setTitle("Нужно разрешение")
                    .setMessage("Для фоновой записи GPS-трека разрешите AvgSpeed LV показываться поверх окон.")
                    .setPositiveButton("Открыть настройки") { _, _ ->
                        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                    }
                    .setNegativeButton("Отмена", null)
                    .show()
                return@setOnClickListener
            }
            val serviceIntent = Intent(this, FloatingService::class.java).apply { action = "ZONE_TRACK_START" }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(serviceIntent) else startService(serviceIntent)
            tvStatus.text = "🔴 Запись GPS-трека идёт в фоновом сервисе. Можно открыть навигатор. В конце участка нажмите «ТОЧКА Б — ФИНИШ»."
            Toast.makeText(this, "Запись участка началась", Toast.LENGTH_SHORT).show()
        }

        btnB.setOnClickListener {
            val stopIntent = Intent(this, FloatingService::class.java).apply { action = "ZONE_TRACK_STOP" }
            if (FloatingService.isRunning) startService(stopIntent)
            val arr = try {
                org.json.JSONArray(prefs.getString("ZONE_TRACK_POINTS", "[]") ?: "[]")
            } catch (_: Exception) { org.json.JSONArray() }
            val points = mutableListOf<GeoPoint>()
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i) ?: continue
                points.add(GeoPoint(p.optDouble("lat"), p.optDouble("lon")))
            }
            if (points.size < 2) {
                Toast.makeText(this, "Пока записано мало GPS-точек. Проверьте, что запись была включена и GPS работал.", Toast.LENGTH_LONG).show()
                tvStatus.text = "Недостаточно GPS-точек: ${points.size}. Запись можно продолжить."
                return@setOnClickListener
            }
            val first = points.first()
            val last = points.last()
            val lengthMeters = (1 until points.size).sumOf { i ->
                LatviaSpeedZones.distanceMeters(points[i - 1].lat, points[i - 1].lon, points[i].lat, points[i].lon).toDouble()
            }
            if (lengthMeters < 250.0) {
                Toast.makeText(this, "Трек слишком короткий: ${lengthMeters.toInt()} м. Участок не создан.", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            val saveBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(40, 16, 40, 8)
            }
            val tvLen = TextView(this).apply {
                text = "GPS-точек: ${points.size}\nДлина трека: ${String.format(Locale.US, "%.2f", lengthMeters / 1000.0)} км"
                textSize = 15f
            }
            val etName = EditText(this).apply { hint = "Название (например, A7 Кекава — Иецава)" }
            val etLim = EditText(this).apply {
                hint = "Лимит км/ч (например, 90)"
                inputType = android.text.InputType.TYPE_CLASS_NUMBER
                setText("90")
            }
            saveBox.addView(tvLen)
            saveBox.addView(etName)
            saveBox.addView(etLim)
            AlertDialog.Builder(this)
                .setTitle("Сохранить GPS-маршрут")
                .setView(saveBox)
                .setPositiveButton("Сохранить") { _, _ ->
                    val name = etName.text.toString().ifBlank { "Мой участок" }
                    val limit = (etLim.text.toString().toIntOrNull() ?: 90).coerceIn(30, 130)
                    LatviaSpeedZones.addCustomZone(
                        this,
                        SpeedZone("custom_${System.currentTimeMillis()}", name, first.lat, first.lon, last.lat, last.lon, limit, points)
                    )
                    prefs.edit().remove("ZONE_TRACK_POINTS").putBoolean("ZONE_TRACK_RECORDING", false).apply()
                    tvStatus.text = "✅ Участок «$name» сохранён: ${points.size} точек, ${String.format(Locale.US, "%.2f", lengthMeters / 1000.0)} км. Обратный маршрут будет распознаваться автоматически."
                    Toast.makeText(this, "Участок сохранён в базе", Toast.LENGTH_LONG).show()
                }
                .setNegativeButton("Отмена", null)
                .show()
        }

        val backupRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 8, 0, 8)
        }
        val btnCopy = Button(this).apply {
            text = "📋 Копировать базу"
            textSize = 12f
            setOnClickListener {
                val json = prefs.getString("CUSTOM_ZONES_JSON", "[]") ?: "[]"
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("AvgSpeedZones", json))
                Toast.makeText(this@MainActivity, "База участков скопирована", Toast.LENGTH_SHORT).show()
            }
        }
        val btnPaste = Button(this).apply {
            text = "📥 Импорт базы"
            textSize = 12f
            setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                val clip = cm.primaryClip?.getItemAt(0)?.text?.toString()?.trim() ?: ""
                if (clip.startsWith("[")) {
                    prefs.edit().putString("CUSTOM_ZONES_JSON", clip).apply()
                    Toast.makeText(this@MainActivity, "База импортирована", Toast.LENGTH_SHORT).show()
                } else Toast.makeText(this@MainActivity, "В буфере нет базы участков", Toast.LENGTH_SHORT).show()
            }
        }
        backupRow.addView(btnCopy, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        backupRow.addView(btnPaste, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        box.addView(tvStatus)
        box.addView(btnA)
        box.addView(btnB)
        box.addView(backupRow)

        val zones = LatviaSpeedZones.getCustomZones(this)
        if (zones.isEmpty()) {
            box.addView(TextView(this).apply {
                text = "Сохранённых пользовательских участков пока нет."
                setPadding(0, 12, 0, 0)
            })
        } else {
            zones.forEachIndexed { index, zone ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, 8, 0, 8)
                }
                val info = TextView(this).apply {
                    text = "${index + 1}. ${zone.name} ( ${zone.routePoints.size} точек • ${String.format(Locale.US, "%.2f", zone.lengthKm())} км • ${zone.limit} км/ч)"
                    textSize = 13f
                }
                val edit = Button(this).apply {
                    text = "✏️"
                    setOnClickListener {
                        // Reload the latest saved object: the row's captured zone may be stale
                        // after the user has renamed the route in a previous edit.
                        val currentZone = LatviaSpeedZones.getCustomZones(this@MainActivity)
                            .firstOrNull { it.id == zone.id } ?: zone
                        val editBox = LinearLayout(this@MainActivity).apply {
                            orientation = LinearLayout.VERTICAL
                            setPadding(36, 16, 36, 8)
                        }
                        fun field(label: String, value: String, numeric: Boolean = false): EditText {
                            return EditText(this@MainActivity).apply {
                                hint = label
                                setText(value)
                                if (numeric) inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
                            }
                        }
                        val nameField = field("Название участка", currentZone.name)
                        val limitField = field("Лимит скорости, км/ч", currentZone.limit.toString(), true)
                        val latAField = field("Широта точки А", currentZone.latA.toString(), true)
                        val lonAField = field("Долгота точки А", currentZone.lonA.toString(), true)
                        val latBField = field("Широта точки Б", currentZone.latB.toString(), true)
                        val lonBField = field("Долгота точки Б", currentZone.lonB.toString(), true)
                        editBox.addView(TextView(this@MainActivity).apply {
                            text = "Трек: ${currentZone.routePoints.size} GPS-точек • ${String.format(Locale.US, "%.2f", currentZone.lengthKm())} км. Изменение координат обновит крайние точки трека."
                            textSize = 13f
                        })
                        listOf(nameField, limitField, latAField, lonAField, latBField, lonBField).forEach { editBox.addView(it) }
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("✏️ Редактировать участок")
                            .setView(ScrollView(this@MainActivity).apply { addView(editBox) })
                            .setPositiveButton("Сохранить") { _, _ ->
                                val latA = latAField.text.toString().trim().replace(',', '.').toDoubleOrNull()
                                val lonA = lonAField.text.toString().trim().replace(',', '.').toDoubleOrNull()
                                val latB = latBField.text.toString().trim().replace(',', '.').toDoubleOrNull()
                                val lonB = lonBField.text.toString().trim().replace(',', '.').toDoubleOrNull()
                                val limit = limitField.text.toString().toIntOrNull()
                                val name = nameField.text.toString().trim()
                                if (name.isBlank() || latA == null || lonA == null || latB == null || lonB == null ||
                                    latA !in -90.0..90.0 || latB !in -90.0..90.0 ||
                                    lonA !in -180.0..180.0 || lonB !in -180.0..180.0 ||
                                    limit == null || limit !in 30..130) {
                                    Toast.makeText(this@MainActivity, "Проверь название, координаты и лимит 30–130 км/ч", Toast.LENGTH_LONG).show()
                                    return@setPositiveButton
                                }
                                val updatedPoints = currentZone.routePoints.toMutableList()
                                if (updatedPoints.size >= 2) {
                                    updatedPoints[0] = GeoPoint(latA, lonA)
                                    updatedPoints[updatedPoints.lastIndex] = GeoPoint(latB, lonB)
                                }
                                val updated = zone.copy(
                                    name = name, limit = limit,
                                    latA = latA, lonA = lonA, latB = latB, lonB = lonB,
                                    routePoints = updatedPoints
                                )
                                LatviaSpeedZones.updateCustomZone(this@MainActivity, updated)
                                info.text = "${index + 1}. ${updated.name} (${updated.routePoints.size} точек • ${String.format(Locale.US, "%.2f", updated.lengthKm())} км • ${updated.limit} км/ч)"
                                Toast.makeText(this@MainActivity, "Участок обновлён", Toast.LENGTH_SHORT).show()
                            }
                            .setNegativeButton("Отмена", null)
                            .show()
                    }
                }
                val delete = Button(this).apply {
                    text = "🗑️"
                    setOnClickListener {
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("Удалить участок?")
                            .setMessage("«${zone.name}» будет удалён вместе с записанным GPS-треком.")
                            .setPositiveButton("Удалить") { _, _ ->
                                LatviaSpeedZones.deleteCustomZone(this@MainActivity, zone.id)
                                row.visibility = View.GONE
                                Toast.makeText(this@MainActivity, "Участок удалён", Toast.LENGTH_SHORT).show()
                            }
                            .setNegativeButton("Отмена", null)
                            .show()
                    }
                }
                row.addView(info, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(edit)
                row.addView(delete)
                box.addView(row)
            }
        }

        applyTextScale(box, prefs.getFloat("UI_SCALE", 1.0f))
        val scroll = ScrollView(this).apply { addView(box) }
        AlertDialog.Builder(this)
            .setTitle("📍 Запись GPS-трека участка")
            .setView(scroll)
            .setPositiveButton("Закрыть", null)
            .show()
    }

}
