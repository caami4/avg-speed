package com.example.avgspeed

import android.content.Context
import android.location.Location
import org.json.JSONArray
import org.json.JSONObject

data class GeoPoint(val lat: Double, val lon: Double)

data class SpeedZone(
    val id: String,
    val name: String,
    val latA: Double,
    val lonA: Double,
    val latB: Double,
    val lonB: Double,
    val limit: Int,
    val routePoints: List<GeoPoint> = emptyList()
) {
    fun lengthKm(): Float {
        if (routePoints.size < 2) return LatviaSpeedZones.distanceMeters(latA, lonA, latB, lonB) / 1000f
        var meters = 0f
        for (i in 1 until routePoints.size) {
            meters += LatviaSpeedZones.distanceMeters(
                routePoints[i - 1].lat, routePoints[i - 1].lon,
                routePoints[i].lat, routePoints[i].lon
            )
        }
        return meters / 1000f
    }
}

data class ActiveZonePass(
    val zone: SpeedZone,
    val targetLat: Double,
    val targetLon: Double,
    val directionLabel: String
)

object LatviaSpeedZones {

    val defaultZones = listOf(
        SpeedZone("A7_1", "A7: Ķekava – Iecava", 56.7865, 24.2348, 56.6472, 24.2051, 90),
        SpeedZone("A5_1", "A5: Stūnīši – Jaunmārupe", 56.8588, 24.0612, 56.8935, 23.9885, 90),
        SpeedZone("A5_2", "A5: Misas kanāls – Virši", 56.8260, 24.1980, 56.8485, 24.1040, 90),
        SpeedZone("A4_1", "A4: P4 – Mazā Jugla", 56.9520, 24.3310, 56.9185, 24.3420, 90),
        SpeedZone("A4_2", "A4: P5 – Daugavpils šos.", 56.9130, 24.3435, 56.8660, 24.3480, 90),
        SpeedZone("A1_1", "A1: Lilaste – Gauja", 57.1528, 24.3165, 57.2075, 24.3642, 90),
        SpeedZone("A1_2", "A1: Vitrupe – Svētciems", 57.6485, 24.3790, 57.7180, 24.3645, 90),
        SpeedZone("A2_1", "A2: Sigulda – Augšlīgatne", 57.1488, 24.8895, 57.1985, 25.0020, 90),
        SpeedZone("A2_2", "A2: Ieriķi – P20 (Cēsis)", 57.2080, 25.1580, 57.2245, 25.2350, 90),
        SpeedZone("A3_1", "A3: Straupe – Plācis", 57.3380, 24.9420, 57.3580, 24.9750, 90),
        SpeedZone("A3_2", "A3: Stalbe – Rubene", 57.3720, 25.0310, 57.4650, 25.2180, 90),
        SpeedZone("A6_1", "A6: Dzelmes – Uplejas", 56.6780, 24.9650, 56.6350, 25.1380, 90),
        SpeedZone("A6_2", "A6: Koknese – Aizkraukle", 56.6420, 25.3850, 56.6250, 25.5950, 90),
        SpeedZone("A6_3", "A6: Pļaviņas – Krustpils", 56.6150, 25.7420, 56.5480, 25.8450, 90),
        SpeedZone("A8_1", "A8: Eleja – LT robeža", 56.4850, 23.6980, 56.3320, 23.6050, 90),
        SpeedZone("A9_1", "A9: 10.km – Kaģi", 56.9210, 23.8650, 56.8850, 23.6820, 90),
        SpeedZone("A9_2", "A9: Tīreļi – Kalnciems", 56.8680, 23.6350, 56.8010, 23.5120, 90),
        SpeedZone("A9_3", "A9: Blīdene – Brocēni", 56.6650, 22.7120, 56.6690, 22.5250, 90),
        SpeedZone("A10_1", "A10: Kūdra – Smārde", 56.9485, 23.5410, 56.9540, 23.4320, 90),
        SpeedZone("A10_2", "A10: Tukums apvedceļš", 56.9520, 23.1850, 56.9680, 23.1120, 90),
        SpeedZone("P80_1", "P80: Tīnūži – Ziediņi", 56.8185, 24.5950, 56.8240, 24.6150, 90)
    )

    fun getCustomZones(ctx: Context): MutableList<SpeedZone> {
        val prefs = ctx.getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
        val raw = prefs.getString("CUSTOM_ZONES_JSON", null) ?: return mutableListOf()
        val list = mutableListOf<SpeedZone>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    SpeedZone(
                        o.getString("id"), o.getString("name"),
                        o.getDouble("latA"), o.getDouble("lonA"),
                        o.getDouble("latB"), o.getDouble("lonB"),
                        o.optInt("limit", 90),
                        run {
                            val points = mutableListOf<GeoPoint>()
                            val route = o.optJSONArray("routePoints")
                            if (route != null) {
                                for (j in 0 until route.length()) {
                                    val p = route.getJSONObject(j)
                                    points.add(GeoPoint(p.getDouble("lat"), p.getDouble("lon")))
                                }
                            }
                            points
                        }
                    )
                )
            }
        } catch (_: Exception) {}
        return list
    }

    private fun saveCustomZones(ctx: Context, list: List<SpeedZone>) {
        val prefs = ctx.getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
        val arr = JSONArray()
        for (z in list) {
            val o = JSONObject().apply {
                put("id", z.id); put("name", z.name)
                put("latA", z.latA); put("lonA", z.lonA)
                put("latB", z.latB); put("lonB", z.lonB)
                put("limit", z.limit)
                val route = JSONArray()
                z.routePoints.forEach { point ->
                    route.put(JSONObject().put("lat", point.lat).put("lon", point.lon))
                }
                put("routePoints", route)
            }
            arr.put(o)
        }
        prefs.edit().putString("CUSTOM_ZONES_JSON", arr.toString()).apply()
    }

    private fun getMergedZoneIds(ctx: Context): Map<String, String> {
        val raw = ctx.getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
            .getString("ZONE_MERGED_DEFAULTS_JSON", "{}") ?: "{}"
        val result = mutableMapOf<String, String>()
        try {
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val customId = obj.optString(key, "")
                if (customId.isNotBlank()) result[key] = customId
            }
        } catch (_: Exception) {}
        return result
    }

    fun getMergedCustomId(ctx: Context, defaultZoneId: String): String? =
        getMergedZoneIds(ctx)[defaultZoneId]

    fun replaceDefaultWithCustom(ctx: Context, defaultZoneId: String, customZoneId: String) {
        val defaultExists = defaultZones.any { it.id == defaultZoneId }
        val customExists = getCustomZones(ctx).any { it.id == customZoneId && it.routePoints.size >= 2 }
        if (!defaultExists || !customExists) return
        val merged = getMergedZoneIds(ctx).toMutableMap()
        merged[defaultZoneId] = customZoneId
        val obj = JSONObject()
        merged.forEach { (key, value) -> obj.put(key, value) }
        ctx.getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
            .edit().putString("ZONE_MERGED_DEFAULTS_JSON", obj.toString()).apply()
    }

    fun restoreDefaultZone(ctx: Context, defaultZoneId: String) {
        val merged = getMergedZoneIds(ctx).toMutableMap()
        merged.remove(defaultZoneId)
        val obj = JSONObject()
        merged.forEach { (key, value) -> obj.put(key, value) }
        ctx.getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
            .edit().putString("ZONE_MERGED_DEFAULTS_JSON", obj.toString()).apply()
    }

    fun getAllZones(ctx: Context): List<SpeedZone> {
        val customs = getCustomZones(ctx)
        val merged = getMergedZoneIds(ctx)
        val linkedCustomIds = merged.values.toSet()
        val standaloneCustoms = customs.filterNot { linkedCustomIds.contains(it.id) }
        val effectiveDefaults = defaultZones.map { standard ->
            val customId = merged[standard.id]
            val custom = customs.firstOrNull { it.id == customId && it.routePoints.size >= 2 }
            if (custom == null) standard else custom.copy(
                id = standard.id,
                name = standard.name,
                limit = custom.limit
            )
        }
        return standaloneCustoms + effectiveDefaults
    }

    fun addCustomZone(ctx: Context, zone: SpeedZone) {
        val list = getCustomZones(ctx)
        list.add(0, zone)
        saveCustomZones(ctx, list)
    }

    fun updateCustomZone(ctx: Context, updated: SpeedZone) {
        val list = getCustomZones(ctx)
        val idx = list.indexOfFirst { it.id == updated.id }
        if (idx >= 0) {
            list[idx] = updated
            saveCustomZones(ctx, list)
        }
    }

    fun deleteCustomZone(ctx: Context, id: String) {
        val list = getCustomZones(ctx).filter { it.id != id }
        saveCustomZones(ctx, list)
    }

    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Float {
        val res = FloatArray(1)
        Location.distanceBetween(lat1, lon1, lat2, lon2, res)
        return res[0]
    }

    private fun distanceToRouteMeters(lat: Double, lon: Double, points: List<GeoPoint>): Float {
        if (points.size < 2) return Float.MAX_VALUE
        val metersPerLat = 111320.0
        val metersPerLon = 111320.0 * kotlin.math.cos(Math.toRadians(lat))
        var best = Double.MAX_VALUE
        for (i in 1 until points.size) {
            val a = points[i - 1]
            val b = points[i]
            val ax = (a.lon - lon) * metersPerLon
            val ay = (a.lat - lat) * metersPerLat
            val bx = (b.lon - lon) * metersPerLon
            val by = (b.lat - lat) * metersPerLat
            val dx = bx - ax
            val dy = by - ay
            val denom = dx * dx + dy * dy
            val t = if (denom <= 0.001) 0.0 else ((-ax * dx - ay * dy) / denom).coerceIn(0.0, 1.0)
            val px = ax + t * dx
            val py = ay + t * dy
            best = minOf(best, kotlin.math.sqrt(px * px + py * py))
        }
        return best.toFloat()
    }

    fun isLocationOnRecordedRoute(zone: SpeedZone, lat: Double, lon: Double, corridorMeters: Float = 45f): Boolean {
        return zone.routePoints.size < 2 || distanceToRouteMeters(lat, lon, zone.routePoints) <= corridorMeters
    }

    fun checkGateEntry(ctx: Context, lat: Double, lon: Double, radiusMeters: Float = 130f, ignoredZoneId: String? = null): ActiveZonePass? {
        for (z in getAllZones(ctx)) {
            // Automatic activation requires a recorded road polyline. Endpoint-only legacy
            // entries are intentionally excluded to avoid triggering on parallel roads.
            if (z.routePoints.size < 2 || z.id == ignoredZoneId) continue
            val onRecordedRoad = distanceToRouteMeters(lat, lon, z.routePoints) <= 45f
            if (onRecordedRoad && distanceMeters(lat, lon, z.latA, z.lonA) <= radiusMeters) {
                return ActiveZonePass(z, z.latB, z.lonB, "${z.name} (→)")
            }
            if (onRecordedRoad && distanceMeters(lat, lon, z.latB, z.lonB) <= radiusMeters) {
                return ActiveZonePass(z, z.latA, z.lonA, "${z.name} (←)")
            }
        }
        return null
    }
}
