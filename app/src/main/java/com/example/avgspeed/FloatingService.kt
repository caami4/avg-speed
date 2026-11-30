    override fun onCreate() {
        super.onCreate()
        isRunning = true
        startForegroundNotification()

        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale("ru")
            }
        }

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        fusedClient = LocationServices.getFusedLocationProviderClient(this)

        rootContainer = FrameLayout(this)

        contentLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(12, 12, 12, 12)
        }

        tvSpeed = TextView(this).apply {
            text = "0.0"
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            includeFontPadding = false
        }

        tvSubInfo = TextView(this).apply {
            text = "0 км/ч • 0.00 км • 00:00"
            setTextColor(Color.LTGRAY)
            gravity = Gravity.CENTER
            includeFontPadding = false
        }

        tvHint = TextView(this).apply {
            text = "СТАРТ"
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#00E676"))
            gravity = Gravity.CENTER
            includeFontPadding = false
        }

        listOf(tvSpeed, tvSubInfo, tvHint).forEach { contentLayout.addView(it) }

        btnCloseX = TextView(this).apply {
            text = "✕"
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            includeFontPadding = false
            setOnClickListener {
                Toast.makeText(this@FloatingService, "Виджет закрыт", Toast.LENGTH_SHORT).show()
                stopSelf()
            }
        }

        rootContainer.addView(contentLayout, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        rootContainer.addView(btnCloseX)

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val sizePx = (widgetSizeDp * resources.displayMetrics.density).toInt()
        windowParams = WindowManager.LayoutParams(
            sizePx, sizePx, layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 40
            y = 250
        }

        rootContainer.setOnTouchListener(object : View.OnTouchListener {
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
                        isLongClosed = false
                        handler.postDelayed(longPressRunnable, 3000)
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - initialTouchX).toInt()
                        val dy = (event.rawY - initialTouchY).toInt()
                        if (abs(dx) > 10 || abs(dy) > 10) {
                            isMoved = true
                            handler.removeCallbacks(longPressRunnable)
                            windowParams.x = initialX + dx
                            windowParams.y = initialY + dy
                            windowManager.updateViewLayout(rootContainer, windowParams)
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        handler.removeCallbacks(longPressRunnable)
                        if (!isMoved && !isLongClosed && event.action == MotionEvent.ACTION_UP) {
                            val now = System.currentTimeMillis()
                            if (now - lastTapTime < 350) {
                                val openMain = Intent(this@FloatingService, MainActivity::class.java).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                                }
                                startActivity(openMain)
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

        windowManager.addView(rootContainer, windowParams)
        updateWidgetLayout()
    }

    private fun updateWidgetLayout() {
        val density = resources.displayMetrics.density
        val sizePx = (widgetSizeDp * density).toInt()
        windowParams.width = sizePx
        windowParams.height = sizePx

        val scale = widgetSizeDp / 110f
        tvSpeed.textSize = 27f * scale
        tvSubInfo.textSize = 12.5f * scale
        tvHint.textSize = 12.5f * scale

        val xSize = (24 * density * scale.coerceIn(0.85f, 1.4f)).toInt()
        val xMargin = if (isCircle) (sizePx * 0.12f).toInt() else (6 * density).toInt()
        btnCloseX.layoutParams = FrameLayout.LayoutParams(xSize, xSize, Gravity.TOP or Gravity.END).apply {
            topMargin = xMargin
            rightMargin = xMargin
        }
        btnCloseX.textSize = 12f * scale.coerceIn(0.85f, 1.3f)
        btnCloseX.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor("#D50000"))
            setStroke((1.5f * density).toInt(), Color.WHITE)
        }

        val alphaByte = ((widgetAlphaPct / 100f) * 255).toInt().coerceIn(40, 255)
        contentLayout.background = GradientDrawable().apply {
            setColor(Color.argb(alphaByte, 18, 18, 18))
            shape = if (isCircle) GradientDrawable.OVAL else GradientDrawable.RECTANGLE
            if (!isCircle) cornerRadius = 22f * density
            setStroke((3 * density).toInt(), if (isTracking) Color.parseColor("#FF1744") else Color.parseColor("#00E676"))
        }
        val bonusStr = if (speedLimit > 0 && speedBonus > 0) "+$speedBonus" else ""
        val limText = if (speedLimit == 0) "∞" else "$speedLimit$bonusStr"
        tvHint.text = if (isTracking) "СТОП • $limText" else "СТАРТ • $limText"

        if (rootContainer.isAttachedToWindow) {
            windowManager.updateViewLayout(rootContainer, windowParams)
        }
    }
    private fun checkLimitAndAdvice(avgSpeed: Double) {
        val effectiveLimit = speedLimit + speedBonus
        if (speedLimit > 0 && avgSpeed > effectiveLimit) {
            tvSpeed.setTextColor(Color.parseColor("#FF1744"))
            val safeTarget = (effectiveLimit - (avgSpeed - effectiveLimit)).toInt().coerceAtLeast(20)
            tvHint.text = "ДЕРЖИ ~$safeTarget"
            val now = System.currentTimeMillis()
            if (now - lastVoiceTime > 12000) {
                tts?.speak("Средняя скорость ${avgSpeed.toInt()}, снизьте до $safeTarget", TextToSpeech.QUEUE_FLUSH, null, "warn")
                lastVoiceTime = now
            }
        } else {
            tvSpeed.setTextColor(Color.WHITE)
            val bonusStr = if (speedLimit > 0 && speedBonus > 0) "+$speedBonus" else ""
            val limText = if (speedLimit == 0) "∞" else "$speedLimit$bonusStr"
            tvHint.text = if (isTracking) "СТОП • $limText" else "СТАРТ • $limText"
        }
    }

    private fun toggleWidgetTracking() {
        if (!isTracking) {
            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
            isTracking = true
            hasFirstFix = false
            totalDistance = 0f
            currentSpeedKmh = 0
            lastLocation = null

            tvSpeed.text = "..."
            tvSpeed.setTextColor(Color.WHITE)
            tvSubInfo.text = "0 км/ч • 0.00 км • 00:00"
            tvHint.setTextColor(Color.parseColor("#FF1744"))
            updateWidgetLayout()

            val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L)
                .setMinUpdateIntervalMillis(500L)
                .build()
            fusedClient.requestLocationUpdates(req, locationCallback, Looper.getMainLooper())
            handler.post(timerRunnable)
        } else {
            isTracking = false
            fusedClient.removeLocationUpdates(locationCallback)
            handler.removeCallbacks(timerRunnable)
            tvHint.setTextColor(Color.parseColor("#00E676"))
            updateWidgetLayout()
        }
    }

    private fun startForegroundNotification() {
        val channelId = "avg_speed_overlay"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "Виджет скорости", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Средняя скорость активна")
            .setContentText("Крестик или 3 сек — Закрыть, 2 тапа — Меню")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .build()
        startForeground(1, notification)
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        handler.removeCallbacks(longPressRunnable)
        handler.removeCallbacks(timerRunnable)
        tts?.stop()
        tts?.shutdown()
        if (::rootContainer.isInitialized && rootContainer.isAttachedToWindow) {
            windowManager.removeView(rootContainer)
        }
        fusedClient.removeLocationUpdates(locationCallback)
    }
}
