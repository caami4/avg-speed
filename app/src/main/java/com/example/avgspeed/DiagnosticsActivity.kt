package com.example.avgspeed

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity

class DiagnosticsActivity : AppCompatActivity() {

    private lateinit var recordingSwitch: Switch
    private lateinit var gpsCoordinatesSwitch: CheckBox
    private lateinit var statusText: TextView

    private val exportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            Thread {
                try {
                    val bytes = TripDiagnostics.exportTo(this, uri)
                    runOnUiThread {
                        Toast.makeText(this, "Отчёт сохранён (${bytes / 1024} КБ)", Toast.LENGTH_LONG).show()
                    }
                } catch (error: Exception) {
                    runOnUiThread {
                        Toast.makeText(this, "Не удалось сохранить отчёт: ${error.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }.start()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val background = Color.parseColor("#0D1117")
        val mainText = Color.WHITE
        val muted = Color.parseColor("#AAB4C0")
        val green = Color.parseColor("#00C853")

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(24))
            setBackgroundColor(background)
        }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(background)
            addView(content)
        }

        content.addView(TextView(this).apply {
            text = "ДИАГНОСТИКА ПОЕЗДКИ"
            textSize = 21f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(mainText)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(12))
        })
        content.addView(TextView(this).apply {
            text = "Запись работает локально в памяти приложения. После поездки сохрани отчёт и отправь мне файл — я смогу изучить последовательность событий, GPS, состояние служб, батарею и RAM."
            textSize = 14f
            setTextColor(muted)
            setPadding(0, 0, 0, dp(14))
        })

        recordingSwitch = Switch(this).apply {
            text = "Записывать диагностическую сессию"
            textSize = 16f
            setTextColor(mainText)
            isChecked = TripDiagnostics.isRecording(this@DiagnosticsActivity)
            setPadding(0, dp(12), 0, dp(12))
            setOnCheckedChangeListener { _, enabled ->
                if (enabled) {
                    val id = TripDiagnostics.startSession(
                        this@DiagnosticsActivity,
                        gpsCoordinatesSwitch.isChecked
                    )
                    Toast.makeText(this@DiagnosticsActivity, "Запись началась: $id", Toast.LENGTH_SHORT).show()
                } else {
                    TripDiagnostics.stopSession(this@DiagnosticsActivity)
                    Toast.makeText(this@DiagnosticsActivity, "Запись остановлена", Toast.LENGTH_SHORT).show()
                }
                refreshStatus()
            }
        }
        content.addView(recordingSwitch)

        gpsCoordinatesSwitch = CheckBox(this).apply {
            text = "Записывать точные GPS-координаты"
            textSize = 14f
            setTextColor(mainText)
            isChecked = TripDiagnostics.includesGpsCoordinates(this@DiagnosticsActivity)
            setPadding(0, 0, 0, dp(4))
            setOnCheckedChangeListener { _, enabled ->
                TripDiagnostics.setGpsCoordinates(this@DiagnosticsActivity, enabled)
                refreshStatus()
            }
        }
        content.addView(gpsCoordinatesSwitch)
        content.addView(TextView(this).apply {
            text = "ВНИМАНИЕ: при включении координат отчёт будет содержать точную историю маршрута. Координаты остаются на устройстве до ручного экспорта; не отправляй файл, если не хочешь делиться маршрутом."
            textSize = 12f
            setTextColor(Color.parseColor("#F0B35A"))
            setPadding(dp(30), 0, 0, dp(14))
        })

        fun makeButton(label: String, action: () -> Unit): Button =
            Button(this).apply {
                text = label
                textSize = 14f
                isAllCaps = false
                setTextColor(mainText)
                setBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.parseColor("#243244")))
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
                setOnClickListener { action() }
            }

        content.addView(makeButton("Обновить текущее состояние") { refreshStatus() })
        content.addView(makeButton("Добавить отметку о событии") { showMarkerDialog() })
        content.addView(makeButton("СОХРАНИТЬ ОТЧЁТ") {
            if (TripDiagnostics.isRecording(this)) {
                TripDiagnostics.logRuntimeSnapshot(this, "manual_export", force = true)
            }
            exportLauncher.launch(TripDiagnostics.exportFileName(this))
        }.apply {
            setBackgroundTintList(android.content.res.ColorStateList.valueOf(green))
            setTextColor(Color.BLACK)
            typeface = Typeface.DEFAULT_BOLD
        })

        statusText = TextView(this).apply {
            textSize = 13f
            setTextColor(mainText)
            setPadding(0, dp(18), 0, dp(16))
        }
        content.addView(statusText)

        content.addView(TextView(this).apply {
            text = "ПЛАН ПРОВЕРКИ"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#80CBC4"))
            setPadding(0, dp(14), 0, dp(8))
        })
        content.addView(TextView(this).apply {
            text = "1. До запуска навигатора включи запись диагностики.\n" +
                "2. Полностью выключи и снова включи автомагнитолу. Проверь первый автозапуск кружка.\n" +
                "3. Открой Waze, затем Google Maps, затем вернись в Waze. Следи за миганием и исчезновением кружка.\n" +
                "4. Выйди из навигатора, дождись скрытия кружка, затем вернись. Проверь заданную задержку.\n" +
                "5. Отключи Wi-Fi и мобильный интернет, но оставь GPS включённым. Проедь по уже проверенному радарному участку.\n" +
                "6. Проверь автоматический старт и финиш участка. После него сравни среднюю скорость, расстояние и время с показаниями навигатора/одометра.\n" +
                "7. Отдельно проверь ручной старт и стоп замера.\n" +
                "8. Для проверки батареи и памяти оставь приложение работать обычным образом хотя бы 20–30 минут. Запись сама снимет периодические показатели.\n" +
                "9. При любой проблеме нажми «Добавить отметку» и коротко опиши, что произошло. В конце сохрани отчёт."
            textSize = 13f
            setTextColor(muted)
            setPadding(0, 0, 0, dp(18))
        })

        setContentView(scroll)
        refreshStatus()
        TripDiagnostics.log(this, "diagnostics_screen_opened")
    }

    private fun refreshStatus() {
        if (!::statusText.isInitialized) return
        statusText.text = "ТЕКУЩЕЕ СОСТОЯНИЕ\n" +
            "Запись: ${if (TripDiagnostics.isRecording(this)) "ВКЛЮЧЕНА" else "выключена"}\n" +
            "Точные координаты: ${if (TripDiagnostics.includesGpsCoordinates(this)) "включены" else "не записываются"}\n\n" +
            TripDiagnostics.runtimeSummary(this)
    }

    private fun showMarkerDialog() {
        val input = EditText(this).apply {
            hint = "Например: после перехода Waze → Maps кружок исчез на 5 секунд"
            minLines = 2
            setPadding(24, 18, 24, 18)
        }
        AlertDialog.Builder(this)
            .setTitle("Отметка в диагностическом отчёте")
            .setMessage("Опиши событие. В отчёт попадёт текст и точное время.")
            .setView(input)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Добавить") { _, _ ->
                val note = input.text.toString().trim()
                if (note.isNotEmpty()) {
                    TripDiagnostics.log(this, "user_marker", mapOf("note" to note))
                    Toast.makeText(this, "Отметка добавлена", Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }
}
