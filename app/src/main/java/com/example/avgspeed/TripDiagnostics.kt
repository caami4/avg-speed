package com.example.avgspeed

import android.app.ActivityManager
import android.app.AppOpsManager
import android.os.BatteryManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Debug
import android.os.SystemClock
import android.provider.Settings
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Local, opt-in diagnostics for field testing.
 * Logs stay in app-private storage and are exported only when the user asks.
 */
object TripDiagnostics {
    private const val PREFS = "SpeedPrefs"
    private const val KEY_ENABLED = "DIAG_RECORDING"
    private const val KEY_SESSION_ID = "DIAG_SESSION_ID"
    private const val KEY_GPS_COORDINATES = "DIAG_GPS_COORDINATES"
    private const val MAX_LOG_BYTES = 25L * 1024L * 1024L
    private const val GPS_SAMPLE_INTERVAL_MS = 3000L
    private const val RUNTIME_SAMPLE_INTERVAL_MS = 60_000L
    private const val STORAGE_SAMPLE_INTERVAL_MS = 300_000L

    private val writer = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "AvgSpeed-Diagnostics").apply { isDaemon = true }
    }
    private val lastGpsSampleAt = ConcurrentHashMap<String, Long>()
    private val lastRuntimeSampleAt = AtomicLong(0L)
    private val lastStorageSampleAt = AtomicLong(0L)
    @Volatile private var logLimitReached = false

    fun isRecording(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    fun includesGpsCoordinates(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_GPS_COORDINATES, false)

    fun setGpsCoordinates(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_GPS_COORDINATES, enabled).apply()
        log(context, "gps_coordinate_logging_changed", mapOf("enabled" to enabled))
    }

    fun startSession(context: Context, includeCoordinates: Boolean): String {
        val app = context.applicationContext
        val id = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) +
            "_" + UUID.randomUUID().toString().take(8)
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_GPS_COORDINATES, includeCoordinates)
            .putString(KEY_SESSION_ID, id)
            .putBoolean(KEY_ENABLED, true)
            .commit()
        logLimitReached = false
        lastGpsSampleAt.clear()
        lastRuntimeSampleAt.set(0L)
        log(app, "diagnostics_session_started", collectRuntimeSnapshot(app, includeStorage = true).toMutableMap().apply {
            put("gpsCoordinatesIncluded", includeCoordinates)
            put("privacyNotice", "Report is stored locally. Exact coordinates are included only when enabled.")
        })
        // Flush the initial marker before the user may power-cycle the head unit.
        try { writer.submit { Unit }.get(3, TimeUnit.SECONDS) } catch (_: Exception) {}
        return id
    }

    fun stopSession(context: Context) {
        log(context, "diagnostics_session_stopped", collectRuntimeSnapshot(context, includeStorage = true))
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, false).commit()
    }

    fun log(context: Context, event: String, data: Map<String, Any?> = emptyMap()) {
        if (!isRecording(context)) return
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val sessionId = prefs.getString(KEY_SESSION_ID, null) ?: return
        val row = JSONObject().apply {
            put("timeUtc", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.format(Date()))
            put("timestampMs", System.currentTimeMillis())
            put("elapsedRealtimeMs", SystemClock.elapsedRealtime())
            put("sessionId", sessionId)
            put("event", event)
            val payload = JSONObject()
            data.forEach { (key, value) -> payload.put(key, value ?: JSONObject.NULL) }
            put("data", payload)
        }.toString()

        writer.execute {
            try {
                val file = sessionFile(app, sessionId) ?: return@execute
                if (logLimitReached || file.length() >= MAX_LOG_BYTES) {
                    if (!logLimitReached) {
                        logLimitReached = true
                        file.appendText(
                            JSONObject().put("event", "diagnostics_log_size_limit_reached")
                                .put("timestampMs", System.currentTimeMillis()).toString() + "\n",
                            Charsets.UTF_8
                        )
                    }
                    return@execute
                }
                file.appendText(row + "\n", Charsets.UTF_8)
            } catch (_: Exception) {
                // Diagnostics must never interrupt the driving app.
            }
        }
    }

    fun logLocationSample(
        context: Context,
        source: String,
        location: Location,
        decision: GpsDecision? = null,
        accepted: Boolean? = null
    ) {
        if (!isRecording(context)) return
        val now = SystemClock.elapsedRealtime()
        val previous = lastGpsSampleAt[source] ?: 0L
        if (now - previous < GPS_SAMPLE_INTERVAL_MS) return
        lastGpsSampleAt[source] = now

        val data = mutableMapOf<String, Any?>(
            "source" to source,
            "accuracyMeters" to if (location.hasAccuracy()) location.accuracy else null,
            "speedMetersPerSecond" to if (location.hasSpeed()) location.speed else null,
            "bearingDegrees" to if (location.hasBearing()) location.bearing else null,
            "altitudeMeters" to if (location.hasAltitude()) location.altitude else null,
            "provider" to location.provider,
            "fixElapsedRealtimeNanos" to location.elapsedRealtimeNanos,
            "acceptedByFilter" to (accepted ?: decision?.accepted),
            "rejectReason" to decision?.rejectReason?.name,
            "segmentBreak" to decision?.segmentBreak?.name,
            "stepDistanceMeters" to decision?.stepDistanceMeters,
            "deltaSeconds" to decision?.deltaSeconds
        )
        val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val activeNetwork = connectivity.activeNetwork
        val networkCapabilities = if (activeNetwork != null) connectivity.getNetworkCapabilities(activeNetwork) else null
        data["internetValidated"] = networkCapabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        data["networkWifi"] = networkCapabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        data["networkCellular"] = networkCapabilities?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
        if (includesGpsCoordinates(context)) {
            data["latitude"] = location.latitude
            data["longitude"] = location.longitude
        }
        log(context, "gps_sample", data)
    }

    fun logRuntimeSnapshot(context: Context, source: String, force: Boolean = false) {
        if (!isRecording(context)) return
        val now = SystemClock.elapsedRealtime()
        while (true) {
            val previous = lastRuntimeSampleAt.get()
            if (!force && now - previous < RUNTIME_SAMPLE_INTERVAL_MS) return
            if (lastRuntimeSampleAt.compareAndSet(previous, now)) break
        }
        val snapshot = collectRuntimeSnapshot(context).toMutableMap()
        snapshot["source"] = source
        log(context, "runtime_snapshot", snapshot)
    }

    fun runtimeSummary(context: Context): String {
        val state = collectRuntimeSnapshot(context, includeStorage = true)
        val rows = listOf(
            "Устройство: ${state["manufacturer"]} ${state["model"]}",
            "Android: ${state["androidRelease"]} (API ${state["sdkInt"]})",
            "Версия AvgSpeed LV: ${state["appVersion"]} (${state["versionCode"]})",
            "GPS включён: ${state["gpsEnabled"]}",
            "Разрешение GPS: ${state["fineLocationPermission"]}",
            "Показ поверх окон: ${state["overlayPermission"]}",
            "Служба автопоказа: ${state["accessibilityEnabled"]}",
            "Доступ к статистике приложений: ${state["usageAccessEnabled"]}",
            "Автопоказ включён: ${state["autoWidgetEnabled"]}",
            "Интернет подтверждён: ${state["internetValidated"]}",
            "Батарея: ${state["batteryPercent"]}%",
            "Температура батареи: ${state["batteryTempC"]} °C",
            "Память приложения (PSS): ${state["appPssKb"]} КБ",
            "Java heap: ${state["javaHeapUsedKb"]} / ${state["javaHeapMaxKb"]} КБ",
            "Native heap: ${state["nativeHeapAllocatedKb"]} КБ",
            "Файлы приложения: ${state["appFilesBytes"]} байт",
            "Кэш приложения: ${state["appCacheBytes"]} байт",
            "Диагностика: ${state["appDiagnosticsBytes"]} байт",
            "Всего хранилище приложения: ${state["appStorageTotalBytes"]} байт",
            "Свободная RAM устройства: ${state["availableRamKb"]} КБ",
            "Распознавание участков: ${state["latviaZonesEnabled"]}"
        )
        return rows.joinToString("\n")
    }

    fun exportTo(context: Context, uri: android.net.Uri): Int {
        val app = context.applicationContext
        val sessionId = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_SESSION_ID, null) ?: throw IllegalStateException("Нет диагностической сессии")
        val bytes = writer.submit<ByteArray> {
            val file = sessionFile(app, sessionId)
                ?: throw IllegalStateException("Диагностический файл не найден")
            if (!file.exists()) throw IllegalStateException("В этой сессии пока нет записей")
            file.readBytes()
        }.get(20, TimeUnit.SECONDS)
        app.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) }
            ?: throw IllegalStateException("Не удалось открыть файл для сохранения")
        return bytes.size
    }

    fun exportFileName(context: Context): String {
        val id = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_SESSION_ID, null) ?: "session"
        return "AvgSpeedLV_diagnostics_$id.jsonl"
    }

    private fun sessionFile(context: Context, sessionId: String): File? {
        val directory = File(context.filesDir, "diagnostics")
        if (!directory.exists() && !directory.mkdirs()) return null
        return File(directory, "AvgSpeedLV_$sessionId.jsonl")
    }

    private fun collectRuntimeSnapshot(context: Context, includeStorage: Boolean = false): Map<String, Any?> {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val battery = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val batteryLevel = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val batteryScale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val batteryPercent = if (batteryLevel >= 0 && batteryScale > 0) batteryLevel * 100 / batteryScale else -1
        val batteryTemp = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
        val batteryVoltage = battery?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) ?: -1
        val batteryStatus = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val batteryPlugged = battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0

        val activityManager = app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memoryInfo)

        val javaRuntime = Runtime.getRuntime()
        val javaHeapUsedKb = (javaRuntime.totalMemory() - javaRuntime.freeMemory()) / 1024L
        val javaHeapAllocatedKb = javaRuntime.totalMemory() / 1024L
        val javaHeapMaxKb = javaRuntime.maxMemory() / 1024L
        val nativeHeapAllocatedKb = Debug.getNativeHeapAllocatedSize() / 1024L

        val storageNow = SystemClock.elapsedRealtime()
        val shouldSampleStorage = includeStorage ||
            storageNow - lastStorageSampleAt.get() >= STORAGE_SAMPLE_INTERVAL_MS
        val storage = if (shouldSampleStorage) {
            lastStorageSampleAt.set(storageNow)
            AppStorageUsage.measure(app.filesDir, app.cacheDir, app.codeCacheDir)
        } else null

        val connectivity = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val activeNetwork = connectivity.activeNetwork
        val capabilities = if (activeNetwork != null) connectivity.getNetworkCapabilities(activeNetwork) else null
        val locationManager = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val gpsEnabled = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) locationManager.isLocationEnabled
            else locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)
        } catch (_: Exception) { false }

        val overlayAllowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(app)
        val enabledServices = Settings.Secure.getString(
            app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()
        val targetService = ComponentName(app, NavAccessibilityService::class.java)
        val accessibilityEnabled = enabledServices.split(':').any {
            val item = ComponentName.unflattenFromString(it.trim())
            item?.packageName == targetService.packageName && item.className == targetService.className
        }
        val usageAccess = try {
            val appOps = app.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            @Suppress("DEPRECATION")
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), app.packageName)
            } else {
                appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), app.packageName)
            }
            mode == AppOpsManager.MODE_ALLOWED
        } catch (_: Exception) { false }

        val packageInfo = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                app.packageManager.getPackageInfo(app.packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                app.packageManager.getPackageInfo(app.packageName, 0)
            }
        } catch (_: Exception) { null }
        val versionCode = if (packageInfo == null) -1L else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packageInfo.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            packageInfo.versionCode.toLong()
        }

        return mapOf(
            "manufacturer" to Build.MANUFACTURER,
            "model" to Build.MODEL,
            "device" to Build.DEVICE,
            "androidRelease" to Build.VERSION.RELEASE,
            "sdkInt" to Build.VERSION.SDK_INT,
            "appVersion" to (packageInfo?.versionName ?: "unknown"),
            "versionCode" to versionCode,
            "batteryPercent" to batteryPercent,
            "batteryTempC" to if (batteryTemp >= 0) batteryTemp / 10.0 else -1,
            "batteryVoltageMv" to batteryVoltage,
            "batteryStatus" to batteryStatus,
            "batteryPlugged" to batteryPlugged,
            "appPssKb" to Debug.getPss(),
            "javaHeapUsedKb" to javaHeapUsedKb,
            "javaHeapAllocatedKb" to javaHeapAllocatedKb,
            "javaHeapMaxKb" to javaHeapMaxKb,
            "nativeHeapAllocatedKb" to nativeHeapAllocatedKb,
            "appFilesBytes" to (storage?.filesBytes ?: -1L),
            "appCacheBytes" to (storage?.cacheBytes ?: -1L),
            "appCodeCacheBytes" to (storage?.codeCacheBytes ?: -1L),
            "appDiagnosticsBytes" to (storage?.diagnosticsBytes ?: -1L),
            "appStorageTotalBytes" to (storage?.totalBytes ?: -1L),
            "appStorageFileCount" to (storage?.fileCount ?: -1),
            "storageSampled" to (storage != null),
            "availableRamKb" to memoryInfo.availMem / 1024L,
            "totalRamKb" to memoryInfo.totalMem / 1024L,
            "lowMemory" to memoryInfo.lowMemory,
            "gpsEnabled" to gpsEnabled,
            "fineLocationPermission" to (app.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED),
            "coarseLocationPermission" to (app.checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED),
            "overlayPermission" to overlayAllowed,
            "accessibilityEnabled" to accessibilityEnabled,
            "usageAccessEnabled" to usageAccess,
            "autoWidgetEnabled" to prefs.getBoolean("AUTO_NAV_WIDGET", false),
            "selectedNavPackages" to (prefs.getStringSet("NAV_PACKAGES", setOf("com.waze", "com.google.android.apps.maps", "info.mapcam.droid"))?.joinToString(",") ?: ""),
            "widgetHideDelaySeconds" to prefs.getInt("NAV_WIDGET_HIDE_DELAY_SEC", 15),
            "latviaZonesEnabled" to prefs.getBoolean("AUTO_ZONES_LV", true),
            "internetValidated" to (capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true),
            "networkWifi" to (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true),
            "networkCellular" to (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true),
            "networkEthernet" to (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true),
            "networkConnected" to (activeNetwork != null)
        )
    }
}
