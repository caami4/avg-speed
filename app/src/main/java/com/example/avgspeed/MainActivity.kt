package com.example.avgspeed

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Icon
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
import android.speech.tts.TextToSpeech
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.util.Locale

class MainActivity : AppCompatActivity(), LocationListener {

    private lateinit var locationManager: LocationManager
    private lateinit var tvBigAvgSpeed: TextView
    private lateinit var tvStatus: TextView
    private lateinit var tvSubDetails: TextView
    private lateinit var tvAdvice: TextView
    private lateinit var btnToggle: Button
    private lateinit var layoutMainMenu: LinearLayout
    private lateinit var layoutFullScreen: LinearLayout

    private var isTracking = false
    private var totalDistance = 0f
    private var startTime = 0L
    private var lastLocation: Location? = null
    private var speedLimit = 90
    private var tts: TextToSpeech? = null
    private var lastSpokenTime = 0L

    private val handler = Handler(Looper.getMainLooper())
    private val timerRunnable = object : Runnable {
        override fun run() {
            if (isTracking) {
                updateFullScreenStats()
                handler.postDelayed(this, 1000)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
        speedLimit = prefs.getInt("SPEED_LIMIT", 90)

        if (intent?.getBooleanExtra("SHORTCUT_WAZE_PLUS", false) == true) {
            if (Settings.canDrawOverlays(this)) {
                val svc = Intent(this, FloatingService::class.java).apply {
                    putExtra("FROM_NAV_COMBO", true)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(svc)
                } else {
                    startService(svc)
                }
            }
            val wazeIntent = packageManager.getLaunchIntentForPackage("com.waze")
                ?: packageManager.getLaunchIntentForPackage("com.google.android.apps.maps")
            if (wazeIntent != null) {
                wazeIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(wazeIntent)
            }
            finish()
            return
        }

        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale("ru")
            }
        }

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#121212"))
        }

        val menuScroll = ScrollView(this)
        layoutMainMenu = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(36, 40, 36, 40)
        }
        val tvTitle = TextView(this).apply {
            text = "СРЕДНЯЯ СКОРОСТЬ LV"
            textSize = 22f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 24)
        }
        layoutMainMenu.addView(tvTitle)

        fun addMenuBtn(title: String, bgHex: String, onClick: () -> Unit): Button {
            val b = Button(this).apply {
                text = title
                textSize = 15f
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor(bgHex))
                setPadding(24, 24, 24, 24)
                setOnClickListener { onClick() }
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 14) }
            layoutMainMenu.addView(b, lp)
            return b
        }

        addMenuBtn("🚀 ЗАПУСТИТЬ ПЛАВАЮЩИЙ ВИДЖЕТ", "#00897B") {
            if (!Settings.canDrawOverlays(this)) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            } else {
                val svc = Intent(this, FloatingService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svc) else startService(svc)
                moveTaskToBack(true)
            }
        }

        val btnLimit = addMenuBtn("🚦 Лимит скорости: $speedLimit км/ч", "#263238") {}
        btnLimit.setOnClickListener {
            val limits = arrayOf("50 км/ч", "70 км/ч", "80 км/ч", "90 км/ч", "100 км/ч", "110 км/ч")
            val vals = intArrayOf(50, 70, 80, 90, 100, 110)
            AlertDialog.Builder(this)
                .setTitle("Выберите лимит скорости")
                .setItems(limits) { _, i ->
                    speedLimit = vals[i]
                    prefs.edit().putInt("SPEED_LIMIT", speedLimit).apply()
                    btnLimit.text = "🚦 Лимит скорости: $speedLimit км/ч"
                    sendBroadcast(Intent("UPDATE_WIDGET_CONFIG"))
                }.show()
        }

        addMenuBtn("🔊 Настройки звука и голоса", "#263238") { showAudioSettingsDialog(prefs) }
        addMenuBtn("🧭 Навигаторы автозапуска", "#263238") { showNavAppsPickerDialog(prefs) }
        addMenuBtn("📍 Мои участки и калибровка", "#37474F") { showZoneCalibrateDialog() }
        addMenuBtn("📌 Ярлык «Waze+» на рабочий стол", "#1565C0") { createWazePlusShortcut() }

                val btnAcc = addMenuBtn(
            if (isNavServiceEnabled()) "✅ Автозапуск с навигатором: ВКЛ" else "🔴 Включить автозапуск с навигатором",
            if (isNavServiceEnabled()) "#2E7D32" else "#455A64"
        ) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }


        menuScroll.addView(layoutMainMenu)
        root.addView(menuScroll)

        layoutFullScreen = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(32, 32, 32, 32)
            visibility = View.GONE
        }

        tvStatus = TextView(this).apply { text = "Обычный режим"; textSize = 16f; setTextColor(Color.LTGRAY) }
        tvBigAvgSpeed = TextView(this).apply {
            text = "0.0"
            textSize = 92f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#00E676"))
        }
        tvSubDetails = TextView(this).apply { text = "0 км/ч • 0.00 км • 00:00"; textSize = 18f; setTextColor(Color.WHITE) }
        tvAdvice = TextView(this).apply {
            text = "Нажмите СТАРТ для замера"
            textSize = 18f
            setTextColor(Color.YELLOW)
            gravity = Gravity.CENTER
            setPadding(0, 16, 0, 24)
        }
        btnToggle = Button(this).apply {
            text = "СТАРТ (НА ВЕСЬ ЭКРАН)"
            textSize = 18f
            setBackgroundColor(Color.parseColor("#00C853"))
            setTextColor(Color.BLACK)
            setPadding(40, 28, 40, 28)
            setOnClickListener { toggleFullScreenTracking() }
        }

        val btnBack = Button(this).apply {
            text = "⬅ Назад в меню"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.DKGRAY)
            setOnClickListener {
                layoutFullScreen.visibility = View.GONE
                layoutMainMenu.visibility = View.VISIBLE
            }
        }

        layoutFullScreen.addView(tvStatus)
        layoutFullScreen.addView(tvBigAvgSpeed)
        layoutFullScreen.addView(tvSubDetails)
        layoutFullScreen.addView(tvAdvice)
        layoutFullScreen.addView(btnToggle)
        layoutFullScreen.addView(btnBack, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, 20, 0, 0) })

        root.addView(layoutFullScreen)
        setContentView(root)

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.ACCESS_FINE_LOCATION), 100)
        }
    }

    private fun showAudioSettingsDialog(prefs: SharedPreferences) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 20, 40, 20)
        }

        val cbBeep = CheckBox(this).apply {
            text = "🔔 Звуковой сигнал (бип) при превышении"
            isChecked = prefs.getBoolean("ALERT_BEEP", true)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean("ALERT_BEEP", checked).apply()
                sendBroadcast(Intent("UPDATE_WIDGET_CONFIG"))
            }
        }
        val cbVoice = CheckBox(this).apply {
            text = "🗣️ Голосовая подсказка при превышении"
            isChecked = prefs.getBoolean("ALERT_VOICE", true)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean("ALERT_VOICE", checked).apply()
                sendBroadcast(Intent("UPDATE_WIDGET_CONFIG"))
            }
        }
        box.addView(cbBeep)
        box.addView(cbVoice)

        val tvVol = TextView(this).apply {
            val v = prefs.getInt("ALERT_VOLUME", 90)
            text = "\nГромкость оповещений: $v%"
        }
        val seekVol = SeekBar(this).apply {
            max = 100
            progress = prefs.getInt("ALERT_VOLUME", 90)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    tvVol.text = "\nГромкость оповещений: $p%"
                    prefs.edit().putInt("ALERT_VOLUME", p).apply()
                    sendBroadcast(Intent("UPDATE_WIDGET_CONFIG"))
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        box.addView(tvVol)
        box.addView(seekVol)

        val tvTone = TextView(this).apply { text = "\nВыберите мелодию сигнала:" }
        box.addView(tvTone)

        val toneNames = arrayOf("1. Короткий бип", "2. Двойной сигнал", "3. Мягкий звонок", "4. Приятный тон", "5. Внимание (высокий)")
        val toneCodes = intArrayOf(
            ToneGenerator.TONE_PROP_BEEP,
            ToneGenerator.TONE_PROP_BEEP2,
            ToneGenerator.TONE_PROP_ACK,
            ToneGenerator.TONE_SUP_CONFIRM,
            ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD
        )
        val savedTone = prefs.getInt("ALERT_TONE", ToneGenerator.TONE_PROP_BEEP)
        val rg = RadioGroup(this)

        toneNames.forEachIndexed { idx, label ->
            val rb = RadioButton(this).apply {
                id = View.generateViewId()
                text = label
                isChecked = (toneCodes[idx] == savedTone)
                setOnClickListener {
                    prefs.edit().putInt("ALERT_TONE", toneCodes[idx]).apply()
                    sendBroadcast(Intent("UPDATE_WIDGET_CONFIG"))
                    try {
                        val vol = prefs.getInt("ALERT_VOLUME", 90)
                        val tg = ToneGenerator(AudioManager.STREAM_ALARM, vol)
                        tg.startTone(toneCodes[idx], 220)
                    } catch (_: Exception) {}
                }
            }
            rg.addView(rb)
        }
        box.addView(rg)

        AlertDialog.Builder(this)
            .setTitle("🔊 Настройки звука и голоса")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Готово", null)
            .show()
    }
        private fun isNavServiceEnabled(): Boolean {
        val expected = "$packageName/${NavAccessibilityService::class.java.canonicalName}"
        val enabledServices = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return enabledServices.split(':').any { it.equals(expected, ignoreCase = true) }
    }

    private fun createWazePlusShortcut() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val sm = getSystemService(ShortcutManager::class.java)
            if (sm != null && sm.isRequestPinShortcutSupported) {
                val shortcutIntent = Intent(this, MainActivity::class.java).apply {
                    action = Intent.ACTION_VIEW
                    putExtra("SHORTCUT_WAZE_PLUS", true)
                }
                val info = ShortcutInfo.Builder(this, "waze_plus_combo")
                    .setShortLabel("Waze+")
                    .setLongLabel("Waze + средняя скорость")
                    .setIcon(Icon.createWithResource(this, android.R.drawable.ic_menu_compass))
                    .setIntent(shortcutIntent)
                    .build()
                sm.requestPinShortcut(info, null)
                Toast.makeText(this, "📌 Ярлык «Waze+» добавляется на рабочий стол!", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Лаунчер не поддерживает ярлыки", Toast.LENGTH_SHORT).show()
            }
        }
    }
    private fun showZoneCalibrateDialog() {
        val prefs = getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
        val hasA = prefs.contains("CAL_LAT_A")
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 20, 40, 15)
        }
        val tvStatus = TextView(this).apply {
            text = if (hasA) "✅ Точка А записана! Нажмите «Точка Б» под второй рамкой." else "1. Под первой рамкой → «Точка А».\n2. Под второй рамкой → «Точка Б»."
            setPadding(0, 0, 0, 12)
        }
        fun getGpsNow(): Location? {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return null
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
                    tvStatus.text = "✅ Точка А: ${String.format(Locale.US, "%.5f, %.5f", loc.latitude, loc.longitude)}"
                    Toast.makeText(this@MainActivity, "📍 Точка А сохранена!", Toast.LENGTH_SHORT).show()
                } else Toast.makeText(this@MainActivity, "Нет GPS сигнала.", Toast.LENGTH_SHORT).show()
            }
        }
        val btnB = Button(this).apply {
            text = "🏁 Точка Б"
            setOnClickListener {
                val loc = getGpsNow()
                if (loc != null && prefs.contains("CAL_LAT_A")) {
                    val latA = prefs.getFloat("CAL_LAT_A", 0f).toDouble()
                    val lonA = prefs.getFloat("CAL_LON_A", 0f).toDouble()
                    val distKm = LatviaSpeedZones.distanceMeters(latA, lonA, loc.latitude, loc.longitude) / 1000f
                    val editBox = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 20, 40, 10) }
                    val etName = EditText(this@MainActivity).apply { hint = "Название"; setText("Участок (${String.format(Locale.US, "%.1f", distKm)} км)") }
                    val etLimit = EditText(this@MainActivity).apply { hint = "Лимит км/ч"; inputType = InputType.TYPE_CLASS_NUMBER; setText(prefs.getInt("SPEED_LIMIT", 90).toString()) }
                    editBox.addView(etName); editBox.addView(etLimit)
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Сохранить (${String.format(Locale.US, "%.2f", distKm)} км)")
                        .setView(editBox)
                        .setPositiveButton("Сохранить") { _, _ ->
                            val zName = etName.text.toString().trim().ifEmpty { "Мой участок LV" }
                            val zLim = etLimit.text.toString().toIntOrNull() ?: 90
                            LatviaSpeedZones.addCustomZone(this@MainActivity, SpeedZone("USER_${System.currentTimeMillis()}", zName, latA, lonA, loc.latitude, loc.longitude, zLim))
                            prefs.edit().remove("CAL_LAT_A").remove("CAL_LON_A").apply()
                            Toast.makeText(this@MainActivity, "🏁 Участок «$zName» сохранён!", Toast.LENGTH_SHORT).show()
                            showZoneCalibrateDialog()
                        }
                        .setNegativeButton("Отмена", null)
                        .show()
                } else Toast.makeText(this@MainActivity, "Сначала запишите точку А.", Toast.LENGTH_SHORT).show()
            }
        }
        btnRow.addView(btnA); btnRow.addView(btnB)
        box.addView(tvStatus); box.addView(btnRow)

        val customZones = LatviaSpeedZones.getCustomZones(this)
        if (customZones.isNotEmpty()) {
            box.addView(TextView(this).apply { text = "\n📋 Сохранённые участки (${customZones.size}):"; setPadding(0, 10, 0, 6) })
            for (z in customZones) {
                val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 8, 0, 8) }
                row.addView(TextView(this).apply {
                    text = "• ${z.name} — ${String.format(Locale.US, "%.2f", z.lengthKm())} км (${z.limit} км/ч)\n  А: ${String.format(Locale.US, "%.5f, %.5f", z.latA, z.lonA)} → Б: ${String.format(Locale.US, "%.5f, %.5f", z.latB, z.lonB)}"
                    textSize = 12f
                })
                val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                actions.addView(Button(this).apply {
                    text = "✏️ Изменить"; textSize = 11f
                    setOnClickListener {
                        val eBox = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 15, 40, 10) }
                        val eName = EditText(this@MainActivity).apply { setText(z.name) }
                        val eLim = EditText(this@MainActivity).apply { inputType = InputType.TYPE_CLASS_NUMBER; setText(z.limit.toString()) }
                        val eCoordA = EditText(this@MainActivity).apply { setText("${z.latA}, ${z.lonA}") }
                        val eCoordB = EditText(this@MainActivity).apply { setText("${z.latB}, ${z.lonB}") }
                        listOf(eName, eLim, eCoordA, eCoordB).forEach { eBox.addView(it) }
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("✏️ Редактировать участок")
                            .setView(eBox)
                            .setPositiveButton("Сохранить") { _, _ ->
                                val pA = eCoordA.text.toString().split(",").mapNotNull { it.trim().toDoubleOrNull() }
                                val pB = eCoordB.text.toString().split(",").mapNotNull { it.trim().toDoubleOrNull() }
                                LatviaSpeedZones.updateCustomZone(this@MainActivity, SpeedZone(z.id, eName.text.toString().trim().ifEmpty { z.name }, if (pA.size == 2) pA[0] else z.latA, if (pA.size == 2) pA[1] else z.lonA, if (pB.size == 2) pB[0] else z.latB, if (pB.size == 2) pB[1] else z.lonB, eLim.text.toString().toIntOrNull() ?: z.limit))
                                showZoneCalibrateDialog()
                            }
                            .setNegativeButton("Отмена", null)
                            .show()
                    }
                })
                actions.addView(Button(this).apply {
                    text = "🗑️ Удалить"; textSize = 11f
                    setOnClickListener {
                        LatviaSpeedZones.deleteCustomZone(this@MainActivity, z.id)
                        showZoneCalibrateDialog()
                    }
                })
                row.addView(actions)
                box.addView(row)
            }
        }

        AlertDialog.Builder(this)
            .setTitle("📍 Мои участки и калибровка")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Готово", null)
            .show()
    }

    private fun showNavAppsPickerDialog(prefs: SharedPreferences) {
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

    private fun showHistoryDialog() {
        val prefs = getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
        val hist = prefs.getString("TRIP_HISTORY", null) ?: "История поездок пока пуста."
        AlertDialog.Builder(this)
            .setTitle("📜 История поездок")
            .setMessage(hist)
            .setPositiveButton("Закрыть", null)
            .setNeutralButton("Очистить") { _, _ ->
                prefs.edit().remove("TRIP_HISTORY").apply()
                Toast.makeText(this, "История очищена", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    @SuppressLint("MissingPermission")
    private fun toggleFullScreenTracking() {
        if (!isTracking) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
            isTracking = true
            totalDistance = 0f
            startTime = System.currentTimeMillis()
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
    private fun updateFullScreenStats() {
        val elapsedSec = (System.currentTimeMillis() - startTime) / 1000L
        if (elapsedSec <= 0L) return
        val avgKmh = (totalDistance / elapsedSec) * 3.6f
        tvBigAvgSpeed.text = String.format(Locale.US, "%.1f", avgKmh)
        val distKm = totalDistance / 1000f
        val mins = elapsedSec / 60L
        val secs = elapsedSec % 60L
        tvSubDetails.text = String.format(Locale.US, "Дистанция: %.2f км | Время: %02d:%02d", distKm, mins, secs)

        val prefs = getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
        val voiceOn = prefs.getBoolean("VOICE_ENABLED", true)
        val beepOn = prefs.getBoolean("BEEP_ENABLED", true)
        val toneType = prefs.getInt("BEEP_TONE", ToneGenerator.TONE_PROP_BEEP)

        if (avgKmh > speedLimit) {
            tvBigAvgSpeed.setTextColor(Color.parseColor("#FF5252"))
            tvAdvice.text = "⚠️ Превышение лимита $speedLimit км/ч!"
            if (System.currentTimeMillis() - lastSpokenTime > 12000L) {
                lastSpokenTime = System.currentTimeMillis()
                if (beepOn) {
                    try { ToneGenerator(AudioManager.STREAM_ALARM, 90).startTone(toneType, 250) } catch (_: Exception) {}
                }
                if (voiceOn) {
                    tts?.speak("Снизьте скорость, средняя ${avgKmh.toInt()}", TextToSpeech.QUEUE_FLUSH, null, null)
                }
            }
        } else {
            tvBigAvgSpeed.setTextColor(Color.parseColor("#00E676"))
            tvAdvice.text = "В пределах нормы (лимит $speedLimit км/ч)"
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
        tts?.stop()
        tts?.shutdown()
        if (::locationManager.isInitialized) {
            locationManager.removeUpdates(this)
        }
    }
}

