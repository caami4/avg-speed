package com.example.avgspeed

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat

class MainActivity : AppCompatActivity(), LocationListener {

    private lateinit var locationManager: LocationManager
    private lateinit var tvAvgSpeed: TextView
    private lateinit var tvStatus: TextView
    private lateinit var btnToggle: Button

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
            setPadding(40, 40, 40, 40)
        }

        tvAvgSpeed = TextView(this).apply {
            text = "0 км/ч"
            textSize = 64f
            setTextColor(Color.parseColor("#00E676"))
            gravity = Gravity.CENTER
        }

        tvStatus = TextView(this).apply {
            text = "Готов к замеру"
            textSize = 16f
            setTextColor(Color.GRAY)
            gravity = Gravity.CENTER
            setPadding(0, 20, 0, 80)
        }

        btnToggle = Button(this).apply {
            text = "СТАРТ"
            textSize = 24f
            setBackgroundColor(Color.parseColor("#00E676"))
            setTextColor(Color.BLACK)
            setPadding(60, 40, 60, 40)
            setOnClickListener { toggleTracking() }
        }

        layout.addView(tvAvgSpeed)
        layout.addView(tvStatus)
        layout.addView(btnToggle)
        setContentView(layout)

        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
        requestPermissions()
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
            btnToggle.text = "СТАРТ"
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
        } ?: run {
            lastLocation = location
        }
    }
}
