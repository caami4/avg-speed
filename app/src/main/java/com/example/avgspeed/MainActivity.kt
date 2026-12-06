package com.example.avgspeed

import android.Manifest
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.res.ColorStateList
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
import android.os.SystemClock
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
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
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat

class MainActivity : AppCompatActivity(), LocationListener {

    private lateinit var locationManager: LocationManager
    private lateinit var tvAvgSpeed: TextView
    private lateinit var tvStatus: TextView
    private lateinit var tvLimitLabel: TextView
    private lateinit var btnToggle: Button
    private var navAppsPickerDialog: AlertDialog? = null
    private val menuDialogs = mutableMapOf<String, AlertDialog>()
    private var radarPointsStatus: TextView? = null
    private var radarCaptureListener: LocationListener? = null
    private var radarCaptureTimeout: Runnable? = null
    private var autoNavWidgetSwitch: Switch? = null
    private var autoNavPermissionStatus: TextView? = null
    private var suppressAutoNavSwitchCallback = false

    private val radarExportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            try {
                val json = buildRadarPointsExport()
                contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(json) }
                Toast.makeText(this, "Файл точек радаров сохранён", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                Toast.makeText(this, "Не удалось сохранить файл: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private val radarImportLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) importRadarPointsFile(uri)
    }

    private var isTracking = false
    private var measurementStartElapsedRealtime = 0L
    private var hasFirstGpsFix = false
    private var totalDistance = 0f
    private val gpsFixFilter = GpsFixFilter()
    private val gpsDistanceAccumulator = GpsDistanceAccumulator()
    private var speedLimit = 90
    private var speedTolerance = 0
    private val handler = Handler(Looper.getMainLooper())
    private val timerRunnable = object : Runnable {
        override fun run() {
            if (isTracking) {
                if (hasFirstGpsFix) {
                    val elapsedMs = (SystemClock.elapsedRealtime() - measurementStartElapsedRealtime).coerceAtLeast(0L)
                    val elapsedHours = elapsedMs / 3600000.0
                    if (elapsedHours > 0.0001) {
                        val avgSpeed = (totalDistance / 1000.0) / elapsedHours
                        tvAvgSpeed.text = String.format("%.1f км/ч", avgSpeed)
                    }
                }
                handler.postDelayed(this, 500)
            }
        }
    }

       override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TripDiagnostics.log(this, "main_activity_created", mapOf("intentAction" to intent?.action))
        TripDiagnostics.logRuntimeSnapshot(this, "main_activity_created", force = true)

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
                val svc = Intent(this, FloatingService::class.java).apply {
                    action = "MANUAL_SHOW_WIDGET"
                }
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
            text = "СТАРТ ЗАМЕРА"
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
            text = "ПОКАЗАТЬ ВИДЖЕТ"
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
            text = "СКРЫТЬ ВИДЖЕТ"
            textSize = 12f
            setBackgroundColor(Color.parseColor("#2A1818"))
            setTextColor(Color.parseColor("#FF5252"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 10 }
            setOnClickListener {
                getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE).edit()
                    .putBoolean("WIDGET_MANUAL_OVERRIDE", false)
                    .apply()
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
            setOnClickListener { showHistoryDialog() }
        }
        bottomRow.addView(btnSettings)
        bottomRow.addView(btnQuickZones)
        bottomRow.addView(btnHistory)

        val btnStatistics = Button(this).apply {
            text = "📈  СТАТИСТИКА ПОЕЗДОК"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.parseColor("#164E63"), Color.parseColor("#263B75"))
            ).apply {
                cornerRadius = 20f
                setStroke(2, Color.parseColor("#3A718B"))
            }
            setPadding(20, 20, 20, 20)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 10 }
            setOnClickListener { showStatisticsDialog() }
        }

        val btnRadarPoints = Button(this).apply {
            text = "📡 СБОР ТОЧЕК РАДАРОВ • ФАЙЛ"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#315B50"))
                cornerRadius = 18f
            }
            setPadding(18, 18, 18, 18)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 12 }
            setOnClickListener { showRadarPointsDialog() }
        }

        val btnRadarRegistry = Button(this).apply {
            text = "🇱🇻 БАЗА УЧАСТКОВ СРЕДНЕЙ СКОРОСТИ"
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
            btnOverlay, btnCloseOverlay, bottomRow, btnStatistics, btnRadarPoints, btnRadarRegistry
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

    /**
     * Shows at most one instance of each logical menu/dialog.
     * Different keys allow intentional step-by-step dialogs (for example,
     * manual merge selection -> GPS route selection -> confirmation).
     */
    private fun AlertDialog.Builder.showStyled(key: String): AlertDialog {
        menuDialogs[key]?.let { existing ->
            if (existing.isShowing) return existing
            menuDialogs.remove(key)
        }

        val dialog = create()
        menuDialogs[key] = dialog
        dialog.setOnDismissListener {
            if (menuDialogs[key] === dialog) menuDialogs.remove(key)
        }
        dialog.setOnShowListener { applyMenuDialogStyle(dialog) }
        dialog.show()
        applyMenuDialogStyle(dialog)
        return dialog
    }

    private fun dismissStyled(key: String) {
        menuDialogs[key]?.dismiss()
    }

    private fun applyMenuDialogStyle(dialog: AlertDialog) {
        val density = resources.displayMetrics.density
        fun dp(value: Float) = value * density
        val backgroundColor = Color.parseColor("#111821")
        val cardColor = Color.parseColor("#18222E")
        val borderColor = Color.parseColor("#344252")
        val accentColor = Color.parseColor("#00D39A")
        val textColor = Color.parseColor("#E8EEF5")
        val mutedColor = Color.parseColor("#9CA3AF")
        val dangerColor = Color.parseColor("#FF6B78")

        dialog.window?.let { window ->
            window.setBackgroundDrawable(GradientDrawable().apply {
                setColor(backgroundColor)
                cornerRadius = dp(22f)
                setStroke(dp(1f).toInt().coerceAtLeast(1), borderColor)
            })
            window.setDimAmount(0.66f)
            window.setLayout(
                (resources.displayMetrics.widthPixels * 0.93f).toInt(),
                android.view.WindowManager.LayoutParams.WRAP_CONTENT
            )
        }

        val titleViewId = resources.getIdentifier("alertTitle", "id", "android")
        if (titleViewId != 0) {
            dialog.window?.decorView?.findViewById<TextView>(titleViewId)?.apply {
                setTextColor(Color.WHITE)
                textSize = 19f
                typeface = Typeface.DEFAULT_BOLD
            }
        }
        dialog.window?.decorView?.findViewById<TextView>(android.R.id.message)?.apply {
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 14f
        }

        val checkedTint = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(accentColor, Color.parseColor("#718096"))
        )

        fun styleView(view: View) {
            when (view) {
                is EditText -> {
                    view.setTextColor(textColor)
                    view.setHintTextColor(mutedColor)
                    view.background = GradientDrawable().apply {
                        setColor(cardColor)
                        cornerRadius = dp(12f)
                        setStroke(dp(1f).toInt().coerceAtLeast(1), borderColor)
                    }
                    view.setPadding(dp(12f).toInt(), dp(10f).toInt(), dp(12f).toInt(), dp(10f).toInt())
                }
                is Switch -> {
                    view.setTextColor(textColor)
                    view.thumbTintList = checkedTint
                    view.trackTintList = ColorStateList(
                        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                        intArrayOf(Color.parseColor("#397D70"), Color.parseColor("#465363"))
                    )
                }
                is RadioButton -> {
                    view.setTextColor(textColor)
                    view.buttonTintList = checkedTint
                }
                is CheckBox -> {
                    view.setTextColor(textColor)
                    view.buttonTintList = checkedTint
                }
                is SeekBar -> {
                    view.progressTintList = ColorStateList.valueOf(accentColor)
                    view.thumbTintList = ColorStateList.valueOf(Color.parseColor("#8AF0D1"))
                }
                is Button -> {
                    val label = view.text?.toString()?.uppercase(Locale.ROOT).orEmpty()
                    val destructive = listOf("УДАЛИТЬ", "ОЧИСТИТЬ", "СБРОСИТЬ").any { label.contains(it) }
                    val primary = listOf(
                        "СОХРАНИТЬ", "СРАВНИТЬ", "ОБЪЕДИНИТЬ", "ЗАПИСАТЬ",
                        "ИМПОРТ", "ЭКСПОРТ", "ПРИМЕНИТЬ", "СТАРТ"
                    ).any { label.contains(it) }
                    view.setTextColor(if (destructive) Color.parseColor("#FFD8DC") else Color.WHITE)
                    view.typeface = Typeface.DEFAULT_BOLD
                    view.background = GradientDrawable(
                        if (primary) GradientDrawable.Orientation.LEFT_RIGHT else GradientDrawable.Orientation.LEFT_RIGHT,
                        when {
                            destructive -> intArrayOf(Color.parseColor("#6B2937"), Color.parseColor("#4A202B"))
                            primary -> intArrayOf(Color.parseColor("#167B68"), Color.parseColor("#205B72"))
                            else -> intArrayOf(Color.parseColor("#263444"), Color.parseColor("#202D3A"))
                        }
                    ).apply {
                        cornerRadius = dp(13f)
                        setStroke(dp(1f).toInt().coerceAtLeast(1), when {
                            destructive -> Color.parseColor("#9A4654")
                            primary -> Color.parseColor("#438E83")
                            else -> borderColor
                        })
                    }
                    view.setPadding(dp(12f).toInt(), dp(9f).toInt(), dp(12f).toInt(), dp(9f).toInt())
                }
                is TextView -> {
                    val color = view.currentTextColor
                    val brightness = (Color.red(color) * 0.299 + Color.green(color) * 0.587 + Color.blue(color) * 0.114)
                    if (brightness < 82.0) view.setTextColor(textColor)
                }
                is ScrollView -> view.setBackgroundColor(backgroundColor)
            }

            if (view is ViewGroup) {
                for (index in 0 until view.childCount) styleView(view.getChildAt(index))
            }
        }

        dialog.window?.decorView?.let(::styleView)
        dialog.listView?.apply {
            setBackgroundColor(backgroundColor)
            divider = android.graphics.drawable.ColorDrawable(borderColor)
            dividerHeight = dp(1f).toInt().coerceAtLeast(1)
            cacheColorHint = backgroundColor
        }

        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.apply {
            setTextColor(accentColor)
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
        }
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.apply {
            setTextColor(mutedColor)
            textSize = 14f
        }
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.apply {
            setTextColor(Color.parseColor("#70C7FF"))
            textSize = 14f
        }
    }

    private fun showSettingsDialog(prefs: android.content.SharedPreferences) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 24, 40, 16)
        }

        val widgetStyleLabel = TextView(this).apply {
            text = "Стиль виджета"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 8, 0, 4)
        }
        val widgetStyleGroup = RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            setPadding(0, 0, 0, 8)
        }
        val rbClassicWidget = RadioButton(this).apply {
            id = View.generateViewId()
            text = "Классический"
            textSize = 13f
        }
        val rbNewWidget = RadioButton(this).apply {
            id = View.generateViewId()
            text = "Широкий"
            textSize = 13f
        }
        widgetStyleGroup.addView(rbClassicWidget)
        widgetStyleGroup.addView(rbNewWidget)
        val isNewWidget = prefs.getBoolean("WIDGET_STYLE_NEW", false)
        if (isNewWidget) rbNewWidget.isChecked = true else rbClassicWidget.isChecked = true
        widgetStyleGroup.setOnCheckedChangeListener { _, checkedId ->
            prefs.edit().putBoolean("WIDGET_STYLE_NEW", checkedId == rbNewWidget.id).apply()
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

        val sizeRangeLabels = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            val smaller = TextView(this@MainActivity).apply {
                text = "Меньше"
                textSize = 11f
                setTextColor(Color.GRAY)
            }
            val larger = TextView(this@MainActivity).apply {
                text = "Больше"
                textSize = 11f
                setTextColor(Color.GRAY)
                gravity = android.view.Gravity.END
            }
            addView(smaller, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(larger, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }

        val tvAlphaLabel = TextView(this).apply {
            text = "Прозрачность: ${100 - prefs.getInt("ALPHA", 90)}%"
            textSize = 13f
            setPadding(0, 14, 0, 4)
        }
        val seekAlpha = SeekBar(this).apply {
            max = 80
            progress = (100 - prefs.getInt("ALPHA", 90)).coerceIn(0, 80)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val al = 100 - p
                    tvAlphaLabel.text = "Прозрачность: ${100 - al}%"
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
            text = "🟡 Предупреждать за 3 км/ч до лимита"
            textSize = 13f
            isChecked = prefs.getBoolean("YELLOW_ZONE", true)
            setPadding(0, 12, 0, 12)
            setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean("YELLOW_ZONE", isChecked).apply()
                notifyWidgetUpdate()
            }
        }
        val swAutoReset = Switch(this).apply {
            text = "⏱️ Сбрасывать замер после стоянки более 3 минут"
            textSize = 13f
            isChecked = prefs.getBoolean("AUTO_RESET", true)
            setPadding(0, 12, 0, 8)
            setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean("AUTO_RESET", isChecked).apply()
                notifyWidgetUpdate()
            }
        }
        val swLatviaZones = Switch(this).apply {
            text = "🇱🇻 Автостарт/финиш на участках средней скорости"
            textSize = 13f
            isChecked = prefs.getBoolean("AUTO_ZONES_LV", true)
            setPadding(0, 12, 0, 14)
            setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean("AUTO_ZONES_LV", isChecked).apply()
                notifyWidgetUpdate()
            }
        }


        val swAutoNavWidget = Switch(this).apply {
            text = "🚗 Автопоказ виджета с навигатором"
            textSize = 13f
            isChecked = prefs.getBoolean("AUTO_NAV_WIDGET", false) &&
                isNavServiceEnabled() && hasOverlayPermission()
            setPadding(0, 12, 0, 4)
            setOnCheckedChangeListener { _, enabled ->
                if (suppressAutoNavSwitchCallback) return@setOnCheckedChangeListener
                if (enabled) {
                    beginAutoNavWidgetEnable(prefs)
                } else {
                    prefs.edit()
                        .putBoolean("AUTO_NAV_WIDGET", false)
                        .remove("AUTO_NAV_WIDGET_PENDING_STAGE")
                        .apply()
                    updateAutoNavPermissionUi(prefs)
                }
            }
        }.also { autoNavWidgetSwitch = it }

        val tvAutoNavStatus = TextView(this).apply {
            textSize = 11f
            setPadding(0, 0, 0, 8)
            setTextColor(Color.GRAY)
        }.also { autoNavPermissionStatus = it }
        updateAutoNavPermissionUi(prefs)

        val tvNavHideDelay = TextView(this).apply {
            text = "Задержка скрытия виджета: ${prefs.getInt("NAV_WIDGET_HIDE_DELAY_SEC", 15).coerceIn(0, 200)} сек."
            textSize = 13f
            setPadding(0, 2, 0, 2)
        }
        val seekNavHideDelay = SeekBar(this).apply {
            max = 200
            progress = prefs.getInt("NAV_WIDGET_HIDE_DELAY_SEC", 15).coerceIn(0, 200)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    tvNavHideDelay.text = "Задержка скрытия виджета: $progress сек."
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

        val btnChooseNavApps = makeMenuCard("📱  ВЫБРАТЬ НАВИГАТОРЫ") {
            showNavAppsPickerDialog(prefs)
        }
        val btnWidgetContent = makeMenuCard("🧩  ДАННЫЕ НА ВИДЖЕТЕ") {
            showWidgetContentDialog(prefs)
        }
        val btnAudio = makeMenuCard("🔊  ЗВУК И ПРЕДУПРЕЖДЕНИЯ") {
            showAudioSettingsDialog(prefs)
        }
        val btnAppearance = makeMenuCard("🎨  ТЕМА И РАЗМЕР ТЕКСТА") {
            showAppearanceDialog(prefs)
        }
        val btnShortcut = makeMenuCard("📌  СОЗДАТЬ ЯРЛЫК «WAZE+»") {
            createWazePlusShortcut()
        }
        val btnDiagnostics = makeMenuCard("🧪  ДИАГНОСТИКА ПОЕЗДКИ") {
            startActivity(Intent(this, DiagnosticsActivity::class.java))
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
                .showStyled("about")
        }

        fun addSettingsSection(title: String) {
            box.addView(TextView(this).apply {
                text = title
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor(if (isLight) "#526273" else "#80CBC4"))
                setPadding(0, 20, 0, 6)
            })
        }

        addSettingsSection("ПОВЕДЕНИЕ")
        listOf(swAutoNavWidget, tvAutoNavStatus, tvNavHideDelay, seekNavHideDelay, btnChooseNavApps).forEach { box.addView(it) }

        addSettingsSection("ВНЕШНИЙ ВИД ВИДЖЕТА")
        listOf(widgetStyleLabel, widgetStyleGroup, tvSizeLabel, seekSize, sizeRangeLabels, tvAlphaLabel, seekAlpha).forEach { box.addView(it) }

        addSettingsSection("КОНТРОЛЬ СКОРОСТИ")
        listOf(customRow, swYellow, swLatviaZones).forEach { box.addView(it) }

        addSettingsSection("АВТОМАТИЗАЦИЯ")
        box.addView(swAutoReset)

        addSettingsSection("ДОПОЛНИТЕЛЬНО")
        listOf(btnDiagnostics, btnWidgetContent, btnAudio, btnAppearance, btnAbout).forEach { box.addView(it) }

        applyTextScale(box, prefs.getFloat("UI_SCALE", 1.0f))
        val scrollSettings = ScrollView(this).apply { addView(box) }

        AlertDialog.Builder(this)
            .setTitle("⚙️ Настройки")
            .setView(scrollSettings)
            .setPositiveButton("Готово", null)
            .showStyled("settings")
    }

    private fun showRadarRegistryDialog(refresh: Boolean = false) {
        if (refresh) {
            dismissStyled("radar_registry")
        } else if (menuDialogs["radar_registry"]?.isShowing == true) {
            return
        }
        val defaults = LatviaSpeedZones.defaultZones
        val customs = LatviaSpeedZones.getCustomZones(this)
        // Linked custom tracks remain in the database and in the recording/editing
        // menu, but are represented by their standard zone in this registry.
        val linkedCustomIds = defaults.mapNotNull { standard ->
            LatviaSpeedZones.getMergedCustomId(this, standard.id)
        }.toSet()
        val visibleCustoms = customs.filterNot { linkedCustomIds.contains(it.id) }

        data class RouteMatch(
            val standard: SpeedZone,
            val custom: SpeedZone,
            val gateADistance: Double,
            val gateBDistance: Double,
            val direction: String,
            val score: Double
        )

        // Finds the nearest point on the WHOLE recorded GPS polyline, not just
        // the first and last GPS fixes. Also returns its distance along the track.
        fun closestPointOnTrack(
            lat: Double,
            lon: Double,
            points: List<GeoPoint>
        ): Pair<Double, Double>? {
            if (points.size < 2) return null
            val metersPerLat = 111320.0
            val metersPerLon = 111320.0 * kotlin.math.cos(Math.toRadians(lat)).coerceAtLeast(0.01)
            var travelled = 0.0
            var bestDistance = Double.MAX_VALUE
            var bestAlong = 0.0

            for (i in 1 until points.size) {
                val a = points[i - 1]
                val b = points[i]
                val ax = (a.lon - lon) * metersPerLon
                val ay = (a.lat - lat) * metersPerLat
                val bx = (b.lon - lon) * metersPerLon
                val by = (b.lat - lat) * metersPerLat
                val dx = bx - ax
                val dy = by - ay
                val denominator = dx * dx + dy * dy
                val segmentLength = LatviaSpeedZones.distanceMeters(a.lat, a.lon, b.lat, b.lon).toDouble()

                if (denominator > 0.01) {
                    val t = ((-ax * dx - ay * dy) / denominator).coerceIn(0.0, 1.0)
                    val px = ax + t * dx
                    val py = ay + t * dy
                    val distance = kotlin.math.sqrt(px * px + py * py)
                    if (distance < bestDistance) {
                        bestDistance = distance
                        bestAlong = travelled + segmentLength * t
                    }
                }
                travelled += segmentLength
            }
            return if (bestDistance == Double.MAX_VALUE) null else bestDistance to bestAlong
        }

        fun findRouteMatch(standard: SpeedZone, custom: SpeedZone): RouteMatch? {
            val points = custom.routePoints
            if (points.size < 2) return null

            val nearestA = closestPointOnTrack(standard.latA, standard.lonA, points) ?: return null
            val nearestB = closestPointOnTrack(standard.latB, standard.lonB, points) ?: return null
            val routeLength = custom.lengthKm().toDouble() * 1000.0
            if (routeLength < 100.0) return null

            // The two standard gates must lie near clearly different parts of the
            // recorded track. This avoids matching both gates to one short section.
            val alongSeparation = kotlin.math.abs(nearestA.second - nearestB.second)
            if (alongSeparation < routeLength * 0.55) return null

            // Try both travel directions. The lower endpoint overrun is the more
            // plausible orientation of the built-in A/B gates on the user's track.
            val forwardOverrun = nearestA.second + (routeLength - nearestB.second)
            val reverseOverrun = (routeLength - nearestA.second) + nearestB.second
            val reverse = reverseOverrun < forwardOverrun
            val endOverrun = minOf(forwardOverrun, reverseOverrun)
            val maxGateGap = maxOf(nearestA.first, nearestB.first)

            // Keep a reasonably broad candidate window; the list is ranked so the
            // user can inspect likely matches instead of accepting an automatic link.
            if (maxGateGap > 4000.0) return null

            val meanGateGap = (nearestA.first + nearestB.first) / 2.0
            val score = meanGateGap + endOverrun * 0.30
            return RouteMatch(
                standard = standard,
                custom = custom,
                gateADistance = nearestA.first,
                gateBDistance = nearestB.first,
                direction = if (reverse) "в обратном направлении" else "в прямом направлении",
                score = score
            )
        }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 20, 36, 16)
        }
        box.addView(TextView(this).apply {
            text = "Участки средней скорости\nОтдельных GPS-маршрутов: ${visibleCustoms.size} • Уже объединено: ${linkedCustomIds.size} • Стандартных участков: ${defaults.size}\n\nПосле объединения в этом реестре показывается одна запись — встроенный участок с твоим GPS-треком. Исходный маршрут не удаляется и остаётся в меню записи и редактирования."
            textSize = 14f
            setPadding(0, 0, 0, 16)
        })
        fun addSection(title: String, zones: List<SpeedZone>, customSection: Boolean) {
            box.addView(TextView(this).apply {
                text = title
                textSize = 16f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, 12, 0, 8)
            })
            zones.forEach { zone ->
                val linkedDefault = if (customSection) defaults.firstOrNull {
                    LatviaSpeedZones.getMergedCustomId(this, it.id) == zone.id
                } else null
                val linkedCustomId = if (!customSection) LatviaSpeedZones.getMergedCustomId(this, zone.id) else null
                val linkedCustom = linkedCustomId?.let { id -> customs.firstOrNull { it.id == id } }
                val status = when {
                    customSection && linkedDefault != null -> "Используется для: ${linkedDefault.name}"
                    !customSection && linkedCustom != null -> "Используется твой GPS-трек: ${linkedCustom.name}"
                    zone.routePoints.size >= 2 -> "GPS-трек: ${zone.routePoints.size} точек"
                    else -> "GPS-трек пока не записан"
                }
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, 7, 0, 7)
                }
                val info = TextView(this).apply {
                    text = "${zone.name}\n${String.format(Locale.US, "%.1f", zone.lengthKm())} км • лимит ${zone.limit} км/ч\n$status"
                    textSize = 13f
                    setPadding(0, 3, 8, 3)
                }
                row.addView(info, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                if (!customSection && linkedCustom != null) {
                    row.addView(Button(this).apply {
                        text = "ОТКРЕПИТЬ"
                        textSize = 10f
                        isAllCaps = false
                        setOnClickListener {
                            AlertDialog.Builder(this@MainActivity)
                                .setTitle("Отменить объединение?")
                                .setMessage("Для участка «${zone.name}» снова будет использоваться встроенная запись. GPS-маршрут «${linkedCustom.name}» останется сохранённым отдельно.")
                                .setNegativeButton("Оставить как есть", null)
                                .setPositiveButton("Отменить объединение") { _, _ ->
                                    LatviaSpeedZones.restoreDefaultZone(this@MainActivity, zone.id)
                                    Toast.makeText(this@MainActivity, "Объединение отменено. GPS-маршрут сохранён.", Toast.LENGTH_LONG).show()
                                    showRadarRegistryDialog(refresh = true)
                                }
                                .showStyled("unmerge_confirm")
                        }
                    })
                }
                box.addView(row)
                box.addView(View(this).apply {
                    setBackgroundColor(Color.parseColor("#44515F"))
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
                })
            }
        }


        val manualMergeButton = Button(this).apply {
            text = "РУЧНОЕ ОБЪЕДИНЕНИЕ УЧАСТКОВ"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#176B91"))
                cornerRadius = 16f
            }
            setPadding(16, 18, 16, 18)
            setOnClickListener {
                val freshDefaults = LatviaSpeedZones.defaultZones
                val freshCustoms = LatviaSpeedZones.getCustomZones(this@MainActivity)
                val linkedIds = freshDefaults.mapNotNull { standard ->
                    LatviaSpeedZones.getMergedCustomId(this@MainActivity, standard.id)
                }.toSet()
                val availableDefaults = freshDefaults.filter {
                    LatviaSpeedZones.getMergedCustomId(this@MainActivity, it.id) == null
                }
                val availableCustoms = freshCustoms.filter {
                    it.routePoints.size >= 2 && !linkedIds.contains(it.id)
                }

                if (availableDefaults.isEmpty() || availableCustoms.isEmpty()) {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Нет доступных пар")
                        .setMessage(
                            if (availableDefaults.isEmpty()) {
                                "Все встроенные участки уже объединены."
                            } else {
                                "Нет свободных GPS-маршрутов с записанными точками. Сначала запиши маршрут в меню «УЧАСТКИ»."
                            }
                        )
                        .setPositiveButton("Понятно", null)
                        .showStyled("manual_merge_no_pairs")
                    return@setOnClickListener
                }

                val standardLabels = availableDefaults.map { zone ->
                    "${zone.name} • ${String.format(Locale.US, "%.1f", zone.lengthKm())} км"
                }.toTypedArray()

                AlertDialog.Builder(this@MainActivity)
                    .setTitle("1/2 • Выбери встроенный участок")
                    .setItems(standardLabels) { _, standardIndex ->
                        val standard = availableDefaults[standardIndex]
                        val currentLinkedCustomId = LatviaSpeedZones.getMergedCustomId(this@MainActivity, standard.id)
                        if (currentLinkedCustomId != null) {
                            Toast.makeText(this@MainActivity, "Этот встроенный участок уже объединён", Toast.LENGTH_LONG).show()
                            showRadarRegistryDialog(refresh = true)
                            return@setItems
                        }

                        val nowLinkedIds = freshDefaults.mapNotNull { item ->
                            LatviaSpeedZones.getMergedCustomId(this@MainActivity, item.id)
                        }.toSet()
                        val selectableCustoms = LatviaSpeedZones.getCustomZones(this@MainActivity).filter {
                            it.routePoints.size >= 2 && !nowLinkedIds.contains(it.id)
                        }
                        if (selectableCustoms.isEmpty()) {
                            Toast.makeText(this@MainActivity, "Свободных GPS-маршрутов больше нет", Toast.LENGTH_LONG).show()
                            return@setItems
                        }
                        val customLabels = selectableCustoms.map { zone ->
                            "${zone.name} • ${String.format(Locale.US, "%.1f", zone.lengthKm())} км • ${zone.routePoints.size} точек • лимит ${zone.limit}"
                        }.toTypedArray()

                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("2/2 • Выбери свой GPS-маршрут")
                            .setItems(customLabels) { _, customIndex ->
                                val custom = selectableCustoms[customIndex]
                                AlertDialog.Builder(this@MainActivity)
                                    .setTitle("Подтвердить ручное объединение?")
                                    .setMessage(
                                        "Встроенный участок:\n${standard.name} • ${String.format(Locale.US, "%.1f", standard.lengthKm())} км\n\nТвой GPS-маршрут:\n${custom.name} • ${String.format(Locale.US, "%.1f", custom.lengthKm())} км • ${custom.routePoints.size} точек\n\nПосле подтверждения в реестре останется одна запись встроенного участка с твоим GPS-треком. Исходный GPS-маршрут сохранится в меню записи и редактирования. Проверь, что выбрана именно та дорога."
                                    )
                                    .setNegativeButton("Назад", null)
                                    .setPositiveButton("Объединить") { _, _ ->
                                        LatviaSpeedZones.replaceDefaultWithCustom(this@MainActivity, standard.id, custom.id)
                                        Toast.makeText(this@MainActivity, "Объединено: ${standard.name}", Toast.LENGTH_LONG).show()
                                        showRadarRegistryDialog(refresh = true)
                                    }
                                    .showStyled("manual_merge_confirm")
                            }
                            .setNegativeButton("Назад", null)
                            .showStyled("manual_merge_custom_picker")
                    }
                    .setNegativeButton("Отмена", null)
                    .showStyled("manual_merge_standard_picker")
            }
        }

        val compareButton = Button(this).apply {
            text = "СРАВНИТЬ МОИ GPS-МАРШРУТЫ"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#236A50"))
                cornerRadius = 16f
            }
            setPadding(16, 18, 16, 18)
            setOnClickListener {
                if (customs.none { it.routePoints.size >= 2 }) {
                    AlertDialog.Builder(this@MainActivity)
                        .setMessage("Пока нет записанных GPS-маршрутов для сравнения.")
                        .setPositiveButton("Понятно", null)
                        .showStyled("compare_no_routes")
                    return@setOnClickListener
                }
                val alreadyLinkedCustomIds = defaults.mapNotNull { standard ->
                    LatviaSpeedZones.getMergedCustomId(this@MainActivity, standard.id)
                }.toSet()
                val availableCustoms = customs.filter {
                    it.routePoints.size >= 2 && !alreadyLinkedCustomIds.contains(it.id)
                }
                val matches = mutableListOf<RouteMatch>()
                defaults.forEach { standard ->
                    if (LatviaSpeedZones.getMergedCustomId(this@MainActivity, standard.id) != null) return@forEach
                    availableCustoms.forEach { custom ->
                        findRouteMatch(standard, custom)?.let(matches::add)
                    }
                }
                val rankedMatches = matches.sortedBy { it.score }.take(15)
                if (rankedMatches.isEmpty()) {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Совпадений не найдено")
                        .setMessage("Не нашёл кандидатов, у которых обе встроенные контрольные точки достаточно близко подходят к разным концам твоего GPS-трека. Ничего не изменено. Можно будет связать участок вручную.")
                        .setPositiveButton("ОК", null)
                        .showStyled("compare_no_matches")
                } else {
                    val resultBox = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(32, 12, 32, 8)
                    }
                    resultBox.addView(TextView(this@MainActivity).apply {
                        text = "Кандидаты отсортированы по близости двух встроенных контрольных точек к твоему GPS-треку. Для каждой точки ищется ближайшее место на всей записанной линии, а не только на её концах. Направление проверяется в обе стороны. Это подсказки, не автоматическое подтверждение — перед объединением проверь название и участок."
                        textSize = 14f
                        setPadding(0, 0, 0, 12)
                    })
                    rankedMatches.forEachIndexed { index, match ->
                        val standard = match.standard
                        val custom = match.custom
                        val gateADistance = match.gateADistance
                        val gateBDistance = match.gateBDistance
                        val card = LinearLayout(this@MainActivity).apply {
                            orientation = LinearLayout.VERTICAL
                            setPadding(0, 10, 0, 12)
                        }
                        card.addView(TextView(this@MainActivity).apply {
                            text = "${index + 1}. ${standard.name}\nБаза: ${String.format(Locale.US, "%.1f", standard.lengthKm())} км\n\nТвой маршрут: ${custom.name}\nТрек: ${String.format(Locale.US, "%.1f", custom.lengthKm())} км • ${custom.routePoints.size} GPS-точек • лимит ${custom.limit} км/ч\nБлижайшая точка встроенного входа А до твоего трека: ${String.format(Locale.US, "%.2f", gateADistance / 1000.0)} км\nБлижайшая точка встроенного выхода Б до твоего трека: ${String.format(Locale.US, "%.2f", gateBDistance / 1000.0)} км\nНаправление: ${match.direction}"
                            textSize = 14f
                        })
                        card.addView(Button(this@MainActivity).apply {
                            text = "ОБЪЕДИНИТЬ ЭТИ УЧАСТКИ"
                            setOnClickListener {
                                AlertDialog.Builder(this@MainActivity)
                                    .setTitle("Подтвердить объединение?")
                                    .setMessage("Твой маршрут «${custom.name}» (${String.format(Locale.US, "%.1f", custom.lengthKm())} км, ${custom.routePoints.size} GPS-точек) будет использоваться вместо стандартной записи «${standard.name}» (${String.format(Locale.US, "%.1f", standard.lengthKm())} км).\n\nОригинальный GPS-трек останется сохранён. Объединение можно отменить в реестре.")
                                    .setPositiveButton("Да, объединить") { _, _ ->
                                        LatviaSpeedZones.replaceDefaultWithCustom(this@MainActivity, standard.id, custom.id)
                                        Toast.makeText(this@MainActivity, "Готово: используется твой GPS-трек для ${standard.name}", Toast.LENGTH_LONG).show()
                                        dismissStyled("compare_results")
                                        showRadarRegistryDialog(refresh = true)
                                    }
                                    .setNegativeButton("Отмена", null)
                                    .showStyled("compare_merge_confirm")
                            }
                        })
                        resultBox.addView(card)
                        resultBox.addView(View(this@MainActivity).apply {
                            setBackgroundColor(Color.parseColor("#44515F"))
                            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
                        })
                    }
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Найдены возможные совпадения")
                        .setView(ScrollView(this@MainActivity).apply { addView(resultBox) })
                        .setPositiveButton("Закрыть", null)
                        .showStyled("compare_results")
                }
            }
        }
        box.addView(manualMergeButton)
        box.addView(compareButton)
        if (visibleCustoms.isNotEmpty()) {
            addSection("Отдельные GPS-маршруты", visibleCustoms, true)
        } else {
            box.addView(TextView(this).apply {
                text = "Все сохранённые GPS-маршруты уже связаны со встроенными участками. Они по-прежнему доступны в меню записи и редактирования."
                textSize = 12f
                setPadding(0, 12, 0, 8)
            })
        }
        addSection("Стандартные участки в приложении", defaults, false)
        box.addView(TextView(this).apply {
            text = "Стационарные радары пока не добавлены: их внесём после проверки точных координат."
            textSize = 12f
            setPadding(0, 14, 0, 4)
        })

        val scroll = ScrollView(this).apply { addView(box) }
        AlertDialog.Builder(this)
            .setTitle("🇱🇻 Реестр радаров и участков")
            .setView(scroll)
            .setPositiveButton("Готово", null)
            .showStyled("radar_registry")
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
            .setTitle("🧩 Данные на виджете")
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
            .showStyled("widget_content")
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
            .showStyled("appearance")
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
        val intent = Intent(this, FloatingService::class.java).apply {
            action = "MANUAL_SHOW_WIDGET"
        }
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
            TripDiagnostics.log(this, "main_manual_measurement_start_requested", mapOf("finePermission" to (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED)))
            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions()
                return
            }
            isTracking = true
            measurementStartElapsedRealtime = 0L
            hasFirstGpsFix = false
            gpsFixFilter.reset()
            gpsDistanceAccumulator.reset()
            totalDistance = 0f
            tvAvgSpeed.text = "0.0 км/ч"
            btnToggle.text = "СТОП"
            btnToggle.setBackgroundColor(Color.parseColor("#D50000"))
            btnToggle.setTextColor(Color.WHITE)
            tvStatus.text = "Ожидание точного GPS-сигнала..."
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this)
        } else {
            TripDiagnostics.log(this, "main_manual_measurement_stop_requested", mapOf("distanceMeters" to totalDistance, "hasFirstGpsFix" to hasFirstGpsFix))
            isTracking = false
            btnToggle.text = "СТАРТ ЗАМЕРА"
            btnToggle.setBackgroundColor(Color.parseColor("#00C853"))
            btnToggle.setTextColor(Color.BLACK)
            tvStatus.text = "Обычный режим"
            locationManager.removeUpdates(this)
            handler.removeCallbacks(timerRunnable)
            if (hasFirstGpsFix) saveHistoryEntry()
            else tvStatus.text = "Замер отменён: GPS-координаты не получены"
        }
    }

    private fun saveHistoryEntry() {
        TripHistory.saveWithDuration(
            context = this,
            distanceMeters = totalDistance,
            durationMillis = (SystemClock.elapsedRealtime() - measurementStartElapsedRealtime).coerceAtLeast(0L),
            finishedAtMillis = System.currentTimeMillis(),
            label = "Главный экран"
        )
    }

    private fun showHistoryDialog() {
        val history = TripHistory.getEntries(this)
        val message = if (history.isEmpty()) {
            "Пока нет сохранённых поездок."
        } else {
            history.joinToString("\n\n") { it.substringAfter("|", it) }
        }

        val builder = AlertDialog.Builder(this)
            .setTitle("📊 История замеров")
            .setMessage(message)
            .setPositiveButton("Закрыть", null)

        if (history.isNotEmpty()) {
            builder.setNeutralButton("Очистить") { _, _ ->
                TripHistory.clear(this)
                Toast.makeText(this, "История очищена", Toast.LENGTH_SHORT).show()
            }
        }
        builder.showStyled("history")
    }


    private fun showStatisticsDialog() {
        if (menuDialogs["statistics"]?.isShowing == true) return
        var selectedPeriod = StatsPeriod.MONTH
        fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

        val darkBackground = Color.parseColor("#0D1117")
        val cardBackground = Color.parseColor("#161F2A")
        val strokeColor = Color.parseColor("#2D3B4B")
        val mainText = Color.WHITE
        val mutedText = Color.parseColor("#9CA3AF")
        val green = Color.parseColor("#00D39A")
        val blue = Color.parseColor("#40C4FF")

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(darkBackground)
        }
        val screen = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(12))
            setBackgroundColor(darkBackground)
        }
        scroll.addView(screen)

        screen.addView(TextView(this).apply {
            text = "ТВОИ ПОЕЗДКИ"
            textSize = 21f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(mainText)
        })
        screen.addView(TextView(this).apply {
            text = "Статистика замеров средней скорости"
            textSize = 13f
            setTextColor(mutedText)
            setPadding(0, dp(3), 0, dp(16))
        })

        val tabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#121A24"))
                cornerRadius = dp(15).toFloat()
                setStroke(dp(1), strokeColor)
            }
        }
        screen.addView(tabs, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(46)
        ))

        val tabViews = mutableListOf<Pair<StatsPeriod, TextView>>()
        fun updateTabs() {
            tabViews.forEach { (period, view) ->
                val active = period == selectedPeriod
                view.background = GradientDrawable().apply {
                    setColor(if (active) Color.parseColor("#245B55") else Color.TRANSPARENT)
                    cornerRadius = dp(11).toFloat()
                    if (active) setStroke(dp(1), Color.parseColor("#3E9B87"))
                }
                view.setTextColor(if (active) Color.WHITE else mutedText)
                view.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }
        }

        val dataContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(16), 0, 0)
        }
        screen.addView(dataContainer)

        fun addSectionTitle(parent: LinearLayout, title: String, subtitle: String = "") {
            parent.addView(TextView(this).apply {
                text = title
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(mainText)
                setPadding(dp(2), dp(14), 0, dp(4))
            })
            if (subtitle.isNotBlank()) {
                parent.addView(TextView(this).apply {
                    text = subtitle
                    textSize = 11f
                    setTextColor(mutedText)
                    setPadding(dp(2), 0, 0, dp(8))
                })
            }
        }

        fun metricCard(title: String, value: String, accent: Int, note: String = ""): LinearLayout {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(13), dp(12), dp(10), dp(12))
                background = GradientDrawable().apply {
                    setColor(cardBackground)
                    cornerRadius = dp(16).toFloat()
                    setStroke(dp(1), strokeColor)
                }
            }
            card.addView(TextView(this).apply {
                text = title
                textSize = 11f
                setTextColor(mutedText)
            })
            card.addView(TextView(this).apply {
                text = value
                textSize = 21f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(accent)
                setPadding(0, dp(6), 0, dp(2))
                maxLines = 1
            })
            if (note.isNotBlank()) {
                card.addView(TextView(this).apply {
                    text = note
                    textSize = 10f
                    setTextColor(mutedText)
                    maxLines = 1
                })
            }
            return card
        }

        fun addMetricRow(parent: LinearLayout, left: LinearLayout, right: LinearLayout) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(left, LinearLayout.LayoutParams(0, dp(98), 1f).apply {
                rightMargin = dp(5)
                bottomMargin = dp(8)
            })
            row.addView(right, LinearLayout.LayoutParams(0, dp(98), 1f).apply {
                leftMargin = dp(5)
                bottomMargin = dp(8)
            })
            parent.addView(row)
        }

        fun chartCard(title: String, subtitle: String, metric: StatsChartView.Metric, stats: TripStatistics) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(8))
                background = GradientDrawable().apply {
                    setColor(cardBackground)
                    cornerRadius = dp(18).toFloat()
                    setStroke(dp(1), strokeColor)
                }
            }
            card.addView(TextView(this).apply {
                text = title
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(mainText)
            })
            card.addView(TextView(this).apply {
                text = subtitle
                textSize = 10f
                setTextColor(mutedText)
                setPadding(0, dp(3), 0, dp(2))
            })
            val chart = StatsChartView(this).apply {
                this.metric = metric
                points = stats.points
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(176)
                )
            }
            card.addView(chart)
            dataContainer.addView(card, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) })
        }

        fun formatStatsDuration(durationMillis: Long): String {
            val totalMinutes = durationMillis / 60_000L
            val hours = totalMinutes / 60L
            val minutes = totalMinutes % 60L
            return when {
                hours > 0L -> "${hours} ч ${minutes} мин"
                totalMinutes > 0L -> "${totalMinutes} мин"
                durationMillis > 0L -> "${durationMillis / 1000L} сек"
                else -> "—"
            }
        }

        fun refreshStatistics() {
            dataContainer.removeAllViews()
            val stats = TripHistory.getStatistics(this, selectedPeriod)
            if (stats.tripCount == 0) {
                val emptyCard = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(dp(20), dp(30), dp(20), dp(30))
                    background = GradientDrawable().apply {
                        setColor(cardBackground)
                        cornerRadius = dp(18).toFloat()
                        setStroke(dp(1), strokeColor)
                    }
                }
                emptyCard.addView(TextView(this).apply {
                    text = "📍"
                    textSize = 32f
                    gravity = Gravity.CENTER
                })
                emptyCard.addView(TextView(this).apply {
                    text = when (selectedPeriod) {
                        StatsPeriod.WEEK -> "За последние 7 дней замеров нет"
                        StatsPeriod.MONTH -> "За последние 30 дней замеров нет"
                        StatsPeriod.ALL -> "История пока пустая"
                    }
                    textSize = 14f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(mainText)
                    gravity = Gravity.CENTER
                    setPadding(0, dp(10), 0, dp(5))
                })
                emptyCard.addView(TextView(this).apply {
                    text = "Сделай несколько поездок — здесь появятся графики и итоги"
                    textSize = 11f
                    setTextColor(mutedText)
                    gravity = Gravity.CENTER
                })
                dataContainer.addView(emptyCard)
                return
            }

            val count = metricCard("ЗАМЕРОВ", stats.tripCount.toString(), blue)
            val distance = metricCard(
                "ПРОЙДЕНО",
                String.format(Locale.getDefault(), "%.1f км", stats.distanceKm),
                green
            )
            val duration = metricCard(
                "ВРЕМЯ В ПУТИ",
                formatStatsDuration(stats.durationMillis),
                Color.parseColor("#B388FF")
            )
            val average = metricCard(
                "СРЕДНЯЯ СКОРОСТЬ",
                String.format(Locale.getDefault(), "%.1f км/ч", stats.averageSpeedKmh),
                Color.parseColor("#FFD166"),
                "Взвешенное значение"
            )
            val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            addMetricRow(grid, count, distance)
            addMetricRow(grid, duration, average)
            dataContainer.addView(grid)

            val bestCard = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(15), dp(12), dp(15), dp(12))
                background = GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(Color.parseColor("#173A35"), Color.parseColor("#172A3B"))
                ).apply {
                    cornerRadius = dp(16).toFloat()
                    setStroke(dp(1), Color.parseColor("#315B58"))
                }
            }
            val bestText = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            bestText.addView(TextView(this).apply {
                text = "ЛУЧШАЯ СРЕДНЯЯ СКОРОСТЬ"
                textSize = 10f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor("#A7DCD0"))
            })
            bestText.addView(TextView(this).apply {
                text = "Самый быстрый сохранённый замер"
                textSize = 10f
                setTextColor(mutedText)
                setPadding(0, dp(3), 0, 0)
            })
            bestCard.addView(bestText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            bestCard.addView(TextView(this).apply {
                text = String.format(Locale.getDefault(), "%.1f км/ч", stats.bestAverageSpeedKmh)
                textSize = 19f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor("#7CF0C5"))
            })
            dataContainer.addView(bestCard, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) })

            addSectionTitle(dataContainer, "Динамика расстояния", "Сколько километров пройдено за период")
            chartCard("Расстояние", "км", StatsChartView.Metric.DISTANCE, stats)
            addSectionTitle(dataContainer, "Динамика средней скорости", "Средняя скорость по дням, неделям или месяцам")
            chartCard("Средняя скорость", "км/ч", StatsChartView.Metric.SPEED, stats)

            val note = when (selectedPeriod) {
                StatsPeriod.WEEK -> "Показаны замеры за последние 7 дней."
                StatsPeriod.MONTH -> "Показаны замеры за последние 30 дней."
                StatsPeriod.ALL -> "Итоги рассчитаны по сохранённой истории — до 100 последних записей."
            }
            val extra = if (selectedPeriod == StatsPeriod.ALL && stats.undatedEntries > 0) {
                " ${stats.undatedEntries} старых записей без даты учтены в общих итогах, но не попали в календарный график."
            } else ""
            dataContainer.addView(TextView(this).apply {
                text = note + extra
                textSize = 10f
                setTextColor(mutedText)
                setPadding(dp(3), dp(2), dp(3), dp(8))
            })
        }

        listOf(
            StatsPeriod.WEEK to "7 ДНЕЙ",
            StatsPeriod.MONTH to "30 ДНЕЙ",
            StatsPeriod.ALL to "ВСЁ ВРЕМЯ"
        ).forEach { (period, title) ->
            val tab = TextView(this).apply {
                text = title
                textSize = 10f
                gravity = Gravity.CENTER
                setPadding(dp(5), 0, dp(5), 0)
                setOnClickListener {
                    selectedPeriod = period
                    updateTabs()
                    refreshStatistics()
                }
            }
            tabViews.add(period to tab)
            tabs.addView(tab, LinearLayout.LayoutParams(0, dp(38), 1f))
        }
        updateTabs()
        refreshStatistics()

        val dialog = AlertDialog.Builder(this)
            .setView(scroll)
            .setPositiveButton("ЗАКРЫТЬ", null)
            .create()
        menuDialogs["statistics"] = dialog
        dialog.setOnDismissListener {
            if (menuDialogs["statistics"] === dialog) menuDialogs.remove("statistics")
        }
        dialog.show()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(green)
    }

    private fun radarPointsArray(): JSONArray {
        val raw = getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
            .getString("RADAR_POINTS_JSON", "[]") ?: "[]"
        return try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
    }

    private fun updateRadarPointsStatus() {
        val points = radarPointsArray()
        val zonesCount = LatviaSpeedZones.getCustomZones(this).size
        val latest = (points.length() - 1 downTo maxOf(0, points.length() - 3))
            .mapNotNull { index -> points.optJSONObject(index) }
            .joinToString("\n") { point ->
                val name = point.optString("name", "Радар")
                val lat = point.optDouble("lat", 0.0)
                val lon = point.optDouble("lon", 0.0)
                val accuracy = point.optDouble("accuracy", -1.0)
                val accuracyText = if (accuracy >= 0) " • ±${accuracy.toInt()} м" else ""
                "$name: ${String.format(Locale.US, "%.6f", lat)}, ${String.format(Locale.US, "%.6f", lon)}$accuracyText"
            }
        radarPointsStatus?.text = buildString {
            append("Отдельных точек: ${points.length()} • GPS-участков: $zonesCount")
            if (latest.isNotBlank()) append("\n\nПоследние отметки:\n$latest")
        }
    }

    private fun showRadarPointsDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 20, 32, 12)
        }
        box.addView(TextView(this).apply {
            text = "Отмечай точку радара отдельным нажатием. Экспорт переносит и эти отметки, и записанные GPS-маршруты участков средней скорости. Нажимай кнопку только когда это безопасно или попроси пассажира."
            textSize = 14f
            setPadding(0, 0, 0, 14)
        })

        radarPointsStatus = TextView(this).apply {
            textSize = 13f
            setPadding(0, 0, 0, 12)
        }
        box.addView(radarPointsStatus)

        val btnCapture = Button(this).apply {
            text = "📍 ЗАПИСАТЬ ТОЧКУ РАДАРА"
            textSize = 16f
            isAllCaps = false
            minHeight = (68 * resources.displayMetrics.density).toInt()
            setOnClickListener { captureRadarPoint() }
        }
        box.addView(btnCapture, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = 10 })

        val transferRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val btnExport = Button(this).apply {
            text = "📤 ЭКСПОРТ БАЗЫ"
            textSize = 12f
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                if (radarPointsArray().length() == 0 &&
                    LatviaSpeedZones.getCustomZones(this@MainActivity).isEmpty()) {
                    Toast.makeText(this@MainActivity, "Пока нет сохранённых точек или GPS-участков", Toast.LENGTH_SHORT).show()
                } else {
                    val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(java.util.Date())
                    radarExportLauncher.launch("AvgSpeedLV_radar_data_$stamp.json")
                }
            }
        }
        val btnImport = Button(this).apply {
            text = "📥 ИМПОРТ БАЗЫ"
            textSize = 12f
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                radarImportLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
            }
        }
        transferRow.addView(btnExport)
        transferRow.addView(btnImport)
        box.addView(transferRow)

        val bottomRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val btnDeleteLast = Button(this).apply {
            text = "УДАЛИТЬ ПОСЛЕДНЮЮ"
            textSize = 11f
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                val points = radarPointsArray()
                if (points.length() > 0) {
                    points.remove(points.length() - 1)
                    getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE).edit()
                        .putString("RADAR_POINTS_JSON", points.toString()).apply()
                    updateRadarPointsStatus()
                    Toast.makeText(this@MainActivity, "Последняя точка удалена", Toast.LENGTH_SHORT).show()
                }
            }
        }
        val btnClear = Button(this).apply {
            text = "ОЧИСТИТЬ ВСЁ"
            textSize = 11f
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity)
                    .setMessage("Удалить все сохранённые точки радаров?")
                    .setNegativeButton("Отмена", null)
                    .setPositiveButton("Удалить") { _, _ ->
                        getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE).edit()
                            .putString("RADAR_POINTS_JSON", "[]").apply()
                        updateRadarPointsStatus()
                    }
                    .showStyled("radar_points_clear")
            }
        }
        bottomRow.addView(btnDeleteLast)
        bottomRow.addView(btnClear)
        box.addView(bottomRow)

        updateRadarPointsStatus()
        AlertDialog.Builder(this)
            .setTitle("📡 Сбор координат и перенос базы")
            .setView(box)
            .setNegativeButton("Закрыть", null)
            .showStyled("radar_points")
    }

    @Suppress("DEPRECATION")
    private fun captureRadarPoint() {
        if (!::locationManager.isInitialized) {
            Toast.makeText(this, "GPS ещё не готов", Toast.LENGTH_SHORT).show()
            return
        }
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions()
            return
        }
        if (!locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            Toast.makeText(this, "Включи GPS в настройках телефона", Toast.LENGTH_LONG).show()
            return
        }
        if (radarCaptureListener != null) {
            Toast.makeText(this, "Ожидаю GPS-координаты предыдущей отметки", Toast.LENGTH_SHORT).show()
            return
        }
        // Prefer the same fresh, filtered Fused Location fix used by the zone engine.
        val serviceFix = FloatingService.latestGpsFix()
        if (serviceFix != null && System.currentTimeMillis() - serviceFix.time in 0L..2_000L &&
            (!serviceFix.hasAccuracy() || serviceFix.accuracy <= 60f)) {
            saveRadarPoint(serviceFix)
            return
        }

        // Fallback to the system GPS cache if the widget service is not running.
        try {
            val lastFix = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
            if (lastFix != null && System.currentTimeMillis() - lastFix.time in 0L..2_000L &&
                (!lastFix.hasAccuracy() || lastFix.accuracy <= 60f)) {
                saveRadarPoint(lastFix)
                return
            }
        } catch (_: SecurityException) {
            // Continue with the single-update request below.
        }

        Toast.makeText(this, "Получаю точные GPS-координаты…", Toast.LENGTH_SHORT).show()
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                if (radarCaptureListener !== this) return
                locationManager.removeUpdates(this)
                radarCaptureListener = null
                radarCaptureTimeout?.let { handler.removeCallbacks(it) }
                radarCaptureTimeout = null
                saveRadarPoint(location)
            }
        }
        radarCaptureListener = listener
        try {
            locationManager.requestSingleUpdate(LocationManager.GPS_PROVIDER, listener, Looper.getMainLooper())
        } catch (e: Exception) {
            radarCaptureListener = null
            Toast.makeText(this, "Не удалось получить GPS: ${e.message}", Toast.LENGTH_LONG).show()
            return
        }

        val timeout = Runnable {
            radarCaptureListener?.let { locationManager.removeUpdates(it) }
            radarCaptureListener = null
            radarCaptureTimeout = null
            Toast.makeText(this, "GPS не ответил. Повтори отметку, когда появится сигнал.", Toast.LENGTH_LONG).show()
        }
        radarCaptureTimeout = timeout
        handler.postDelayed(timeout, 12_000L)
    }

    private fun saveRadarPoint(location: Location) {
        val points = radarPointsArray()
        val accuracy = if (location.hasAccuracy()) location.accuracy.toDouble() else -1.0
        val point = JSONObject().apply {
            put("id", UUID.randomUUID().toString())
            put("name", "Радар ${points.length() + 1}")
            put("lat", location.latitude)
            put("lon", location.longitude)
            put("accuracy", accuracy)
            put("timestamp", location.time)
            put("speedKmh", if (location.hasSpeed()) (location.speed * 3.6f).toDouble() else JSONObject.NULL)
        }
        points.put(point)
        getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE).edit()
            .putString("RADAR_POINTS_JSON", points.toString()).apply()
        updateRadarPointsStatus()

        val accuracyText = if (accuracy >= 0) " (точность ±${accuracy.toInt()} м)" else ""
        Toast.makeText(this, "Точка сохранена: ${String.format(Locale.US, "%.6f", location.latitude)}, ${String.format(Locale.US, "%.6f", location.longitude)}$accuracyText", Toast.LENGTH_LONG).show()
    }

    private fun buildRadarPointsExport(): String {
        val prefs = getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
        val customZones = try {
            JSONArray(prefs.getString("CUSTOM_ZONES_JSON", "[]") ?: "[]")
        } catch (_: Exception) { JSONArray() }
        val mergedDefaults = try {
            JSONObject(prefs.getString("ZONE_MERGED_DEFAULTS_JSON", "{}") ?: "{}")
        } catch (_: Exception) { JSONObject() }

        return JSONObject().apply {
            put("format", "AvgSpeedLV.RadarDatabase")
            put("version", 1)
            put("exportedAt", System.currentTimeMillis())
            put("radarPoints", radarPointsArray())
            put("customZones", customZones)
            put("mergedDefaults", mergedDefaults)
        }.toString(2)
    }

    private fun importRadarPointsFile(uri: Uri) {
        try {
            val input = contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("Файл не удалось прочитать")
            val rawBytes = input.use { stream ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8 * 1024)
                var total = 0
                while (true) {
                    val count = stream.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > 5_000_000) {
                        throw IllegalArgumentException("Файл слишком большой (максимум 5 МБ)")
                    }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            val raw = String(rawBytes, Charsets.UTF_8)
            val trimmed = raw.trim()
            var incomingPoints = JSONArray()
            var incomingZones = JSONArray()
            var incomingMerges = JSONObject()

            if (trimmed.startsWith("[")) {
                val array = JSONArray(trimmed)
                val first = array.optJSONObject(0)
                if (first?.has("latA") == true && first.has("lonA")) {
                    incomingZones = array
                } else {
                    incomingPoints = array
                }
            } else {
                val root = JSONObject(trimmed)
                val format = root.optString("format")
                if (format.isNotBlank() && format !in setOf(
                        "AvgSpeedLV.RadarPoints",
                        "AvgSpeedLV.RadarDatabase"
                    )) {
                    throw IllegalArgumentException("Это файл другого формата AvgSpeed")
                }
                incomingPoints = root.optJSONArray("radarPoints")
                    ?: root.optJSONArray("points")
                    ?: JSONArray()
                incomingZones = root.optJSONArray("customZones") ?: JSONArray()
                incomingMerges = root.optJSONObject("mergedDefaults") ?: JSONObject()
            }

            if (incomingPoints.length() > 10_000) throw IllegalArgumentException("Слишком много отдельных GPS-точек (максимум 10 000)")
            if (incomingZones.length() > 500) throw IllegalArgumentException("Слишком много GPS-участков (максимум 500)")

            val prefs = getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
            val currentPoints = radarPointsArray()
            val knownPointIds = mutableSetOf<String>()
            for (i in 0 until currentPoints.length()) {
                currentPoints.optJSONObject(i)?.optString("id")?.takeIf { it.isNotBlank() }?.let(knownPointIds::add)
            }

            var addedPoints = 0
            var skippedPoints = 0
            for (i in 0 until incomingPoints.length()) {
                val original = incomingPoints.optJSONObject(i)
                if (original == null) {
                    skippedPoints++
                    continue
                }
                val lat = original.optDouble("lat", Double.NaN)
                val lon = original.optDouble("lon", Double.NaN)
                if (!lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) {
                    skippedPoints++
                    continue
                }

                val point = JSONObject(original.toString())
                val id = point.optString("id").ifBlank { UUID.randomUUID().toString() }
                if (!knownPointIds.add(id)) {
                    skippedPoints++
                    continue
                }
                point.put("id", id)
                if (!point.has("name")) point.put("name", "Импортированный радар")
                currentPoints.put(point)
                addedPoints++
            }

            val currentZones = try {
                JSONArray(prefs.getString("CUSTOM_ZONES_JSON", "[]") ?: "[]")
            } catch (_: Exception) { JSONArray() }
            val knownZoneIds = mutableSetOf<String>()
            for (i in 0 until currentZones.length()) {
                currentZones.optJSONObject(i)?.optString("id")?.takeIf { it.isNotBlank() }?.let(knownZoneIds::add)
            }

            var addedZones = 0
            var skippedZones = 0
            for (i in 0 until incomingZones.length()) {
                val zone = incomingZones.optJSONObject(i)
                if (zone == null) {
                    skippedZones++
                    continue
                }
                val id = zone.optString("id").trim()
                val name = zone.optString("name").trim()
                val latA = zone.optDouble("latA", Double.NaN)
                val lonA = zone.optDouble("lonA", Double.NaN)
                val latB = zone.optDouble("latB", Double.NaN)
                val lonB = zone.optDouble("lonB", Double.NaN)
                val limit = zone.optInt("limit", 90)
                val route = zone.optJSONArray("routePoints")
                var validRoute = route == null || route.length() == 0 || route.length() >= 2
                if (route != null && route.length() > 20_000) validRoute = false
                if (route != null && validRoute) {
                    for (j in 0 until route.length()) {
                        val point = route.optJSONObject(j)
                        val lat = point?.optDouble("lat", Double.NaN) ?: Double.NaN
                        val lon = point?.optDouble("lon", Double.NaN) ?: Double.NaN
                        if (!lat.isFinite() || !lon.isFinite() ||
                            lat !in -90.0..90.0 || lon !in -180.0..180.0) {
                            validRoute = false
                            break
                        }
                    }
                }
                if (id.isBlank() || id.length > 128 || name.isBlank() || name.length > 120 ||
                    !latA.isFinite() || !lonA.isFinite() || !latB.isFinite() || !lonB.isFinite() ||
                    latA !in -90.0..90.0 || latB !in -90.0..90.0 ||
                    lonA !in -180.0..180.0 || lonB !in -180.0..180.0 ||
                    limit !in 30..130 || !validRoute || !knownZoneIds.add(id)) {
                    skippedZones++
                    continue
                }

                currentZones.put(JSONObject(zone.toString()))
                addedZones++
            }

            val currentMerges = try {
                JSONObject(prefs.getString("ZONE_MERGED_DEFAULTS_JSON", "{}") ?: "{}")
            } catch (_: Exception) { JSONObject() }
            val mergeableZoneIds = mutableSetOf<String>()
            for (i in 0 until currentZones.length()) {
                val zone = currentZones.optJSONObject(i) ?: continue
                if ((zone.optJSONArray("routePoints")?.length() ?: 0) >= 2) {
                    mergeableZoneIds.add(zone.optString("id"))
                }
            }
            val mergeKeys = incomingMerges.keys()
            while (mergeKeys.hasNext()) {
                val key = mergeKeys.next()
                val customId = incomingMerges.optString(key)
                val isKnownDefault = LatviaSpeedZones.defaultZones.any { it.id == key }
                val alreadyUsedByAnotherDefault = currentMerges.keys().asSequence()
                    .filter { it != key }
                    .any { currentMerges.optString(it) == customId }
                if (isKnownDefault && mergeableZoneIds.contains(customId) &&
                    !alreadyUsedByAnotherDefault) {
                    currentMerges.put(key, customId)
                }
            }

            prefs.edit()
                .putString("RADAR_POINTS_JSON", currentPoints.toString())
                .putString("CUSTOM_ZONES_JSON", currentZones.toString())
                .putString("ZONE_MERGED_DEFAULTS_JSON", currentMerges.toString())
                .apply()

            updateRadarPointsStatus()
            Toast.makeText(
                this,
                "Импортировано: точек $addedPoints, участков $addedZones. Пропущено: $skippedPoints точек, $skippedZones участков.",
                Toast.LENGTH_LONG
            ).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Ошибка импорта: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    override fun onLocationChanged(location: Location) {
        if (!isTracking) return
        val sample = location.toGpsSample()
        val decision = gpsFixFilter.accept(sample, SystemClock.elapsedRealtimeNanos())
        TripDiagnostics.logLocationSample(this, "main_activity_manual", location, decision, decision.accepted)
        if (!decision.accepted) {
            if (decision.rejectReason != null) TripDiagnostics.log(this, "main_gps_fix_rejected", mapOf("reason" to decision.rejectReason.name))
            return
        }
        if (decision.segmentBreak != null) TripDiagnostics.log(this, "main_gps_segment_break", mapOf("type" to decision.segmentBreak.name, "gapSeconds" to decision.deltaSeconds))

        if (!hasFirstGpsFix) {
            hasFirstGpsFix = true
            measurementStartElapsedRealtime = SystemClock.elapsedRealtime()
            TripDiagnostics.log(this, "main_measurement_first_gps_fix", mapOf(
                "accuracyMeters" to if (location.hasAccuracy()) location.accuracy else null,
            ))
            tvStatus.text = "Идёт замер..."
            handler.removeCallbacks(timerRunnable)
            handler.post(timerRunnable)
        }
        gpsDistanceAccumulator.onAccepted(sample, decision)
        totalDistance = gpsDistanceAccumulator.totalDistanceMeters
    }

       override fun onDestroy() {
        TripDiagnostics.log(this, "main_activity_destroyed", mapOf("tracking" to isTracking, "distanceMeters" to totalDistance))
        menuDialogs.values.toList().forEach { dialog ->
            if (dialog.isShowing) dialog.dismiss()
        }
        menuDialogs.clear()
        navAppsPickerDialog?.dismiss()
        navAppsPickerDialog = null
        super.onDestroy()
        handler.removeCallbacks(timerRunnable)
        radarCaptureTimeout?.let { handler.removeCallbacks(it) }
        radarCaptureListener?.let { listener ->
            if (::locationManager.isInitialized) locationManager.removeUpdates(listener)
        }
        radarCaptureListener = null
        if (::locationManager.isInitialized) {
            locationManager.removeUpdates(this)
        }
    }

    override fun onResume() {
        super.onResume()
        TripDiagnostics.log(this, "main_activity_resumed")
        TripDiagnostics.logRuntimeSnapshot(this, "main_activity_resumed", force = true)
        val prefs = getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
        val pendingStage = prefs.getString("AUTO_NAV_WIDGET_PENDING_STAGE", null)

        if (pendingStage != null) {
            completePendingAutoNavWidgetEnable(prefs, pendingStage)
        } else {
            val wasEnabled = prefs.getBoolean("AUTO_NAV_WIDGET", false)
            if (wasEnabled && (!isNavServiceEnabled() || !hasOverlayPermission())) {
                prefs.edit().putBoolean("AUTO_NAV_WIDGET", false).apply()
                Toast.makeText(
                    this,
                    "Автопоказ выключен: Android отключил необходимое разрешение. Проверь специальные возможности и отображение поверх окон.",
                    Toast.LENGTH_LONG
                ).show()
            }
            updateAutoNavPermissionUi(prefs)
        }
        TripDiagnostics.log(this, "permission_state_checked", mapOf(
            "accessibilityEnabled" to isNavServiceEnabled(),
            "overlayPermission" to hasOverlayPermission(),
            "autoWidgetEnabled" to prefs.getBoolean("AUTO_NAV_WIDGET", false)
        ))
    }

    private fun hasOverlayPermission(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)
    }

    private fun isNavServiceEnabled(): Boolean {
        val enabledServices = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val target = ComponentName(this, NavAccessibilityService::class.java)

        return enabledServices.split(':').any { flattened ->
            val component = ComponentName.unflattenFromString(flattened.trim())
            component?.packageName == target.packageName &&
                component.className == target.className
        }
    }

    private fun updateAutoNavPermissionUi(prefs: android.content.SharedPreferences) {
        val serviceEnabled = isNavServiceEnabled()
        val overlayEnabled = hasOverlayPermission()
        val configured = prefs.getBoolean("AUTO_NAV_WIDGET", false)
        val actuallyEnabled = configured && serviceEnabled && overlayEnabled

        suppressAutoNavSwitchCallback = true
        autoNavWidgetSwitch?.isChecked = actuallyEnabled
        suppressAutoNavSwitchCallback = false

        autoNavPermissionStatus?.apply {
            text = when {
                !serviceEnabled -> "Не включена служба специальных возможностей AvgSpeed LV."
                !overlayEnabled -> "Не выдано разрешение на отображение поверх других окон."
                actuallyEnabled -> "Автопоказ включён. Все необходимые разрешения доступны."
                else -> "Разрешения готовы. Включи переключатель для автопоказа."
            }
            setTextColor(
                if (actuallyEnabled) Color.parseColor("#00C853")
                else if (serviceEnabled && overlayEnabled) Color.GRAY
                else Color.parseColor("#D97706")
            )
        }
    }

    private fun beginAutoNavWidgetEnable(prefs: android.content.SharedPreferences) {
        // Keep the feature OFF until Android has granted every required permission.
        prefs.edit().putBoolean("AUTO_NAV_WIDGET", false).apply()

        if (!isNavServiceEnabled()) {
            prefs.edit().putString("AUTO_NAV_WIDGET_PENDING_STAGE", "ACCESSIBILITY").apply()
            updateAutoNavPermissionUi(prefs)
            AlertDialog.Builder(this)
                .setTitle("Нужно разрешение Android")
                .setMessage("Для автопоказа включи службу AvgSpeed LV в настройках специальных возможностей. После этого вернись в приложение — разрешение будет проверено автоматически.")
                .setPositiveButton("Открыть настройки") { _, _ ->
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
                .setNegativeButton("Позже") { _, _ ->
                    clearPendingAutoNavEnable(prefs)
                }
                .setOnCancelListener {
                    clearPendingAutoNavEnable(prefs)
                }
                .showStyled("auto_nav_permission")
            return
        }

        if (!hasOverlayPermission()) {
            prefs.edit().putString("AUTO_NAV_WIDGET_PENDING_STAGE", "OVERLAY").apply()
            updateAutoNavPermissionUi(prefs)
            openOverlayPermissionSettings()
            return
        }

        activateAutoNavWidget(prefs)
    }

    private fun openOverlayPermissionSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
        }
    }

    private fun completePendingAutoNavWidgetEnable(
        prefs: android.content.SharedPreferences,
        stage: String
    ) {
        when (stage) {
            "ACCESSIBILITY" -> {
                if (!isNavServiceEnabled()) {
                    clearPendingAutoNavEnable(prefs)
                    Toast.makeText(
                        this,
                        "Разрешение специальных возможностей не выдано. Автопоказ остался выключен.",
                        Toast.LENGTH_LONG
                    ).show()
                    return
                }
                if (!hasOverlayPermission()) {
                    prefs.edit().putString("AUTO_NAV_WIDGET_PENDING_STAGE", "OVERLAY").apply()
                    updateAutoNavPermissionUi(prefs)
                    openOverlayPermissionSettings()
                    return
                }
                activateAutoNavWidget(prefs)
            }
            "OVERLAY" -> {
                if (!isNavServiceEnabled() || !hasOverlayPermission()) {
                    clearPendingAutoNavEnable(prefs)
                    Toast.makeText(
                        this,
                        "Не все разрешения выданы. Автопоказ остался выключен.",
                        Toast.LENGTH_LONG
                    ).show()
                    return
                }
                activateAutoNavWidget(prefs)
            }
            else -> clearPendingAutoNavEnable(prefs)
        }
    }

    private fun activateAutoNavWidget(prefs: android.content.SharedPreferences) {
        prefs.edit()
            .putBoolean("AUTO_NAV_WIDGET", true)
            .remove("AUTO_NAV_WIDGET_PENDING_STAGE")
            .apply()
        updateAutoNavPermissionUi(prefs)
        Toast.makeText(this, "Автопоказ виджета включён", Toast.LENGTH_SHORT).show()
    }

    private fun clearPendingAutoNavEnable(prefs: android.content.SharedPreferences) {
        prefs.edit()
            .putBoolean("AUTO_NAV_WIDGET", false)
            .remove("AUTO_NAV_WIDGET_PENDING_STAGE")
            .apply()
        updateAutoNavPermissionUi(prefs)
    }

    private fun showNavAppsPickerDialog(prefs: android.content.SharedPreferences) {
        // Do not stack identical picker dialogs if the button is tapped repeatedly.
        if (navAppsPickerDialog?.isShowing == true) return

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

        navAppsPickerDialog = AlertDialog.Builder(this)
            .setTitle("Показывать виджет при запуске:")
            .setMultiChoiceItems(labels, checkedItems) { _, which, isChecked ->
                if (isChecked) currentSet.add(packages[which]) else currentSet.remove(packages[which])
            }
            .setPositiveButton("Сохранить") { _, _ ->
                prefs.edit().putStringSet("NAV_PACKAGES", currentSet).apply()
                Toast.makeText(this, "Выбрано программ: ${currentSet.size}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Отмена", null)
            .create()
            .also { dialog ->
                dialog.setOnDismissListener {
                    if (navAppsPickerDialog === dialog) navAppsPickerDialog = null
                }
                dialog.show()
                applyMenuDialogStyle(dialog)
            }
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
            .setTitle("🔊 Звук и предупреждения")
            .setView(scroll)
            .setPositiveButton("Готово", null)
            .showStyled("audio_settings")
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
            // Explicitly override the platform Button tint so the FINISH color is not masked.
            backgroundTintList = ColorStateList.valueOf(Color.parseColor(color))
            setPadding(18, 22, 18, 22)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 12 }
        }

        val btnA = largeRecordButton("📍 СТАРТ (ТОЧКА А)", "#167C45")
        val btnB = largeRecordButton("🏁 ФИНИШ (ТОЧКА Б)", "#D97706")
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
                    .showStyled("zone_track_permission")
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
            if (prefs.getBoolean("ZONE_TRACK_INVALID", false)) {
                tvStatus.text = "Запись недействительна: GPS пропадал более 15 секунд. Начните новый трек."
                Toast.makeText(this, "Трек нельзя сохранить: обнаружен разрыв GPS. Начните запись заново.", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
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
                    prefs.edit()
                        .remove("ZONE_TRACK_POINTS")
                        .putBoolean("ZONE_TRACK_RECORDING", false)
                        .putBoolean("ZONE_TRACK_INVALID", false)
                        .apply()
                    tvStatus.text = "✅ Участок «$name» сохранён: ${points.size} точек, ${String.format(Locale.US, "%.2f", lengthMeters / 1000.0)} км. Обратный маршрут будет распознаваться автоматически."
                    Toast.makeText(this, "Участок сохранён в базе", Toast.LENGTH_LONG).show()
                }
                .setNegativeButton("Отмена", null)
                .showStyled("zone_track_save")
        }

        val backupRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 8, 0, 8)
        }
        val btnCopy = Button(this).apply {
            text = "📋 Копировать базу"
            textSize = 12f
            setOnClickListener {
                val json = buildRadarPointsExport()
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("AvgSpeedLV.RadarDatabase", json))
                Toast.makeText(this@MainActivity, "Полная база радаров и GPS-участков скопирована", Toast.LENGTH_LONG).show()
            }
        }
        val btnPaste = Button(this).apply {
            text = "📥 Импорт из файла"
            textSize = 12f
            setOnClickListener {
                radarImportLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
            }
        }
        backupRow.gravity = Gravity.CENTER_VERTICAL
        btnCopy.gravity = Gravity.CENTER
        btnPaste.gravity = Gravity.CENTER
        val backupButtonHeight = (64 * resources.displayMetrics.density).toInt()
        val backupButtonGap = (6 * resources.displayMetrics.density).toInt()
        backupRow.addView(btnCopy, LinearLayout.LayoutParams(0, backupButtonHeight, 1f).apply { marginEnd = backupButtonGap })
        backupRow.addView(btnPaste, LinearLayout.LayoutParams(0, backupButtonHeight, 1f).apply { marginStart = backupButtonGap })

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
                            .showStyled("zone_edit")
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
                            .showStyled("zone_delete")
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
            .setTitle("📍 Создание участка")
            .setView(scroll)
            .setPositiveButton("Закрыть", null)
            .showStyled("zone_calibration")
    }

}
