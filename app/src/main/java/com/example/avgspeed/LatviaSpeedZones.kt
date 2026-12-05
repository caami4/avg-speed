package com.example.avgspeed

import android.content.Context
import android.location.Location
import android.os.Build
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
    val routePoints: List<GeoPoint> = emptyList(),
    val publishedLengthKm: Float? = null
) {
    fun lengthKm(): Float {
        if (routePoints.size < 2) return publishedLengthKm
            ?: if (latA == 0.0 && lonA == 0.0 && latB == 0.0 && lonB == 0.0) 0f
            else LatviaSpeedZones.distanceMeters(latA, lonA, latB, lonB) / 1000f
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

    private data class IndexedZone(
        val zone: SpeedZone,
        val minLat: Double,
        val maxLat: Double,
        val minLon: Double,
        val maxLon: Double
    )

    private data class RouteProjection(
        val distanceMeters: Float,
        val bearingDegrees: Float
    )

    @Volatile private var cacheInitialized = false
    private var cachedCustomRaw = ""
    private var cachedMergedRaw = ""
    private var cachedAllZones: List<SpeedZone> = emptyList()
    private var cachedIndexedZones: List<IndexedZone> = emptyList()

    // Custom GPS routes can contain thousands of points. Registry rendering asks
    // for merged IDs repeatedly, so parse the persisted JSON only when it changes.
    @Volatile private var cachedCustomZonesRaw: String? = null
    @Volatile private var cachedCustomZones: List<SpeedZone> = emptyList()

    val defaultZones = listOf(
        // Existing known routes retain their IDs so stored GPS links remain intact.
        SpeedZone("A7_1", "A7: Tilderi – Iecava", 56.7865, 24.2348, 56.6472, 24.2051, 90, publishedLengthKm = 14.8f),
        SpeedZone("A5_1", "A5: Stūnīši – Jaunmārupe", 56.8588, 24.0612, 56.8935, 23.9885, 90, publishedLengthKm = 5.5f),
        SpeedZone("A5_2", "A5: Misas kanāls – Virši", 56.8260, 24.1980, 56.8485, 24.1040, 90, publishedLengthKm = 5.9f),
        SpeedZone("A4_1", "A4: P4 – Mazā Jugla", 56.9520, 24.3310, 56.9185, 24.3420, 90, publishedLengthKm = 3.8f),
        SpeedZone("A4_2", "A4: P5 – A6 pārvads", 56.9130, 24.3435, 56.8660, 24.3480, 90, publishedLengthKm = 5.4f),
        SpeedZone("A1_1", "A1: Siguļi – Lilaste", 57.1528, 24.3165, 57.2075, 24.3642, 90, publishedLengthKm = 6.0f),
        SpeedZone("A1_2", "A1: Vitrupe – Svētciems", 57.6485, 24.3790, 57.7180, 24.3645, 90, publishedLengthKm = 6.5f),
        SpeedZone("A2_1", "A2: Sigulda – Augšlīgatne", 57.1488, 24.8895, 57.1985, 25.0020, 90, publishedLengthKm = 7.8f),
        SpeedZone("A2_2", "A2: Ieriķi – P20", 57.2080, 25.1580, 57.2245, 25.2350, 90, publishedLengthKm = 4.7f),
        SpeedZone("A3_1", "A3: Līčupe – Stalbe", 57.3380, 24.9420, 57.3580, 24.9750, 90, publishedLengthKm = 15.5f),
        SpeedZone("A3_2", "A3: Stalbe – Rubene", 57.3720, 25.0310, 57.4650, 25.2180, 90, publishedLengthKm = 15.5f),
        SpeedZone("A6_1", "A6: Dzelmes – Uplejas", 56.6780, 24.9650, 56.6350, 25.1380, 90, publishedLengthKm = 10.9f),
        SpeedZone("A6_2", "A6: Koknese – Stukmaņi", 56.6420, 25.3850, 56.6250, 25.5950, 90, publishedLengthKm = 13.6f),
        SpeedZone("A6_3", "A6: Krustpils – Stūrnieki", 56.6150, 25.7420, 56.5480, 25.8450, 90, publishedLengthKm = 5.7f),
        SpeedZone("A8_1", "A8: Spodras – Eleja", 56.4850, 23.6980, 56.3320, 23.6050, 90, publishedLengthKm = 19.2f),
        SpeedZone("A9_1", "A9: 10. km – Kaģi", 56.9210, 23.8650, 56.8850, 23.6820, 90, publishedLengthKm = 13.2f),
        SpeedZone("A9_2", "A9: Kalnciema pagrieziens – P98", 56.8680, 23.6350, 56.8010, 23.5120, 90, publishedLengthKm = 13.6f),
        SpeedZone("A9_3", "A9: Blīdene – Brocēni", 56.6650, 22.7120, 56.6690, 22.5250, 90, publishedLengthKm = 13.6f),
        SpeedZone("A10_1", "A10: Tīreļu taka – Smārde", 56.9485, 23.5410, 56.9540, 23.4320, 90, publishedLengthKm = 7.4f),
        SpeedZone("A10_2", "A10: Tukuma apļi", 56.9520, 23.1850, 56.9680, 23.1120, 90, publishedLengthKm = 4.6f),
        SpeedZone("P80_1", "P80: Tīnūži – Ziediņi", 56.8185, 24.5950, 56.8240, 24.6150, 90, publishedLengthKm = 1.3f),

        // New catalogue entries: published lengths are known, exact gate coordinates
        // will be learned from the user's GPS recordings. Zero coordinates are inert:
        // zones without routePoints are never indexed for automatic recognition.
        SpeedZone("A2_3", "A2: Bērzkrogs – Smiltenes aplis", 0.0, 0.0, 0.0, 0.0, 90, publishedLengthKm = 30.9f),
        SpeedZone("A9_4", "A9: Apšupe – Tiltiņi", 0.0, 0.0, 0.0, 0.0, 90, publishedLengthKm = 17.6f),
        SpeedZone("P80_2", "P80: P32 – Kokneses aplis", 0.0, 0.0, 0.0, 0.0, 90, publishedLengthKm = 19.2f),
        SpeedZone("A12_1", "A12: Varakļāni – Kristceļi", 0.0, 0.0, 0.0, 0.0, 90, publishedLengthKm = 7.6f),
        SpeedZone("A12_2", "A12: Greiškāni – A12 108. km", 0.0, 0.0, 0.0, 0.0, 90, publishedLengthKm = 1.8f),
        SpeedZone("P128_1", "P128: Ragaciems – Klapkalnciems", 0.0, 0.0, 0.0, 0.0, 90, publishedLengthKm = 5.8f),
        SpeedZone("P30_1", "P30: Jaunkleķeri – Krustakrogs", 0.0, 0.0, 0.0, 0.0, 90, publishedLengthKm = 6.9f),
        SpeedZone("A6_4", "A6: Pļaviņas – Aiviekstes tilts – Banderi", 0.0, 0.0, 0.0, 0.0, 90, publishedLengthKm = 5.7f),
        SpeedZone("A9_5", "A9: Tebra – Kazdanga – Cildi – Silkalni", 0.0, 0.0, 0.0, 0.0, 90, publishedLengthKm = 12.4f),
        SpeedZone("A10_3", "A10: Varkaļi – Spuņciems", 0.0, 0.0, 0.0, 0.0, 90, publishedLengthKm = 6.7f),
        SpeedZone("A10_4", "A10: Gulbju ezers – Usma", 0.0, 0.0, 0.0, 0.0, 90, publishedLengthKm = 5.8f),
        SpeedZone("A13_1", "A13: Kovališki – Rušeņica", 0.0, 0.0, 0.0, 0.0, 90, publishedLengthKm = 6.8f),
        SpeedZone("ANNE_JAUN", "Annenieki – Jaunbērze", 0.0, 0.0, 0.0, 0.0, 90, publishedLengthKm = 17.7f),

    )

    @Synchronized
    fun getCustomZones(ctx: Context): MutableList<SpeedZone> {
        val prefs = ctx.getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
        val raw = prefs.getString("CUSTOM_ZONES_JSON", null) ?: "[]"
        if (cachedCustomZonesRaw == raw) return cachedCustomZones.toMutableList()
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
        cachedCustomZones = list.toList()
        cachedCustomZonesRaw = raw
        return cachedCustomZones.toMutableList()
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
        // User-confirmed match: the saved 667-point route "Мой участок22333"
        // is the Annenieki–Jaunbērze section. Link it when that route exists locally.
        val knownAnneniekiTrackId = "custom_1796442959767"
        val hasKnownTrack = getCustomZones(ctx).any {
            it.id == knownAnneniekiTrackId && it.routePoints.size == 667
        }
        if (hasKnownTrack && !result.containsKey("ANNE_JAUN") &&
            result.values.none { it == knownAnneniekiTrackId }) {
            result["ANNE_JAUN"] = knownAnneniekiTrackId
            val obj = JSONObject()
            result.forEach { (key, value) -> obj.put(key, value) }
            ctx.getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
                .edit().putString("ZONE_MERGED_DEFAULTS_JSON", obj.toString()).apply()
        }
        return result
    }

    fun getMergedCustomId(ctx: Context, defaultZoneId: String): String? {
        // Ignore stale links whose custom route was deleted or has no usable GPS geometry.
        // Such a standard zone must remain available for manual linking.
        val customId = getMergedZoneIds(ctx)[defaultZoneId] ?: return null
        val custom = getCustomZones(ctx).firstOrNull { it.id == customId }
        return customId.takeIf { custom != null && custom.routePoints.size >= 2 }
    }

    fun replaceDefaultWithCustom(ctx: Context, defaultZoneId: String, customZoneId: String) {
        val defaultExists = defaultZones.any { it.id == defaultZoneId }
        val customExists = getCustomZones(ctx).any { it.id == customZoneId && it.routePoints.size >= 2 }
        if (!defaultExists || !customExists) return
        val merged = getMergedZoneIds(ctx).toMutableMap()
        // A custom GPS track can replace only one standard zone at a time.
        // Remove any previous link to this track before assigning the new one.
        merged.entries.removeAll { it.value == customZoneId && it.key != defaultZoneId }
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

    @Synchronized
    fun getAllZones(ctx: Context): List<SpeedZone> {
        val prefs = ctx.getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
        val customRaw = prefs.getString("CUSTOM_ZONES_JSON", "[]") ?: "[]"
        val mergedRaw = prefs.getString("ZONE_MERGED_DEFAULTS_JSON", "{}") ?: "{}"

        if (cacheInitialized && customRaw == cachedCustomRaw && mergedRaw == cachedMergedRaw) {
            return cachedAllZones
        }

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

        val zones = standaloneCustoms + effectiveDefaults
        cachedIndexedZones = zones.mapNotNull { zone ->
            if (zone.routePoints.size < 2) return@mapNotNull null
            IndexedZone(
                zone = zone,
                minLat = zone.routePoints.minOf { it.lat },
                maxLat = zone.routePoints.maxOf { it.lat },
                minLon = zone.routePoints.minOf { it.lon },
                maxLon = zone.routePoints.maxOf { it.lon }
            )
        }
        cachedCustomRaw = customRaw
        cachedMergedRaw = mergedRaw
        cachedAllZones = zones
        cacheInitialized = true
        return cachedAllZones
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
        val prefs = ctx.getSharedPreferences("SpeedPrefs", Context.MODE_PRIVATE)
        val list = getCustomZones(ctx).filter { it.id != id }
        val merged = getMergedZoneIds(ctx).filterValues { it != id }
        val mergedJson = JSONObject().apply {
            merged.forEach { (defaultId, customId) -> put(defaultId, customId) }
        }
        val zonesJson = JSONArray()
        list.forEach { zone ->
            zonesJson.put(JSONObject().apply {
                put("id", zone.id); put("name", zone.name)
                put("latA", zone.latA); put("lonA", zone.lonA)
                put("latB", zone.latB); put("lonB", zone.lonB)
                put("limit", zone.limit)
                put("routePoints", JSONArray().apply {
                    zone.routePoints.forEach { point ->
                        put(JSONObject().put("lat", point.lat).put("lon", point.lon))
                    }
                })
            })
        }
        prefs.edit()
            .putString("CUSTOM_ZONES_JSON", zonesJson.toString())
            .putString("ZONE_MERGED_DEFAULTS_JSON", mergedJson.toString())
            .apply()
    }

    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Float {
        val res = FloatArray(1)
        Location.distanceBetween(lat1, lon1, lat2, lon2, res)
        return res[0]
    }

    private fun bearingBetween(a: GeoPoint, b: GeoPoint): Float {
        val lat1 = Math.toRadians(a.lat)
        val lat2 = Math.toRadians(b.lat)
        val deltaLon = Math.toRadians(b.lon - a.lon)
        val y = kotlin.math.sin(deltaLon) * kotlin.math.cos(lat2)
        val x = kotlin.math.cos(lat1) * kotlin.math.sin(lat2) -
            kotlin.math.sin(lat1) * kotlin.math.cos(lat2) * kotlin.math.cos(deltaLon)
        return ((Math.toDegrees(kotlin.math.atan2(y, x)) + 360.0) % 360.0).toFloat()
    }

    private fun normalizeBearing(value: Float): Float = (value % 360f + 360f) % 360f

    private fun bearingDifference(first: Float, second: Float): Float {
        val difference = kotlin.math.abs(normalizeBearing(first) - normalizeBearing(second))
        return minOf(difference, 360f - difference)
    }

    private fun projectToRoute(lat: Double, lon: Double, points: List<GeoPoint>): RouteProjection? {
        if (points.size < 2) return null
        val metersPerLat = 111320.0
        val metersPerLon = 111320.0 * kotlin.math.cos(Math.toRadians(lat)).coerceAtLeast(0.01)
        var bestDistanceSquared = Double.MAX_VALUE
        var bestBearing = 0f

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
            if (denominator < 0.01) continue
            val t = ((-ax * dx - ay * dy) / denominator).coerceIn(0.0, 1.0)
            val projectedX = ax + t * dx
            val projectedY = ay + t * dy
            val distanceSquared = projectedX * projectedX + projectedY * projectedY
            if (distanceSquared < bestDistanceSquared) {
                bestDistanceSquared = distanceSquared
                bestBearing = bearingBetween(a, b)
            }
        }

        if (bestDistanceSquared == Double.MAX_VALUE) return null
        return RouteProjection(kotlin.math.sqrt(bestDistanceSquared).toFloat(), bestBearing)
    }

    private fun distanceToRouteMeters(lat: Double, lon: Double, points: List<GeoPoint>): Float {
        return projectToRoute(lat, lon, points)?.distanceMeters ?: Float.MAX_VALUE
    }

    fun isLocationOnRecordedRoute(zone: SpeedZone, lat: Double, lon: Double, corridorMeters: Float = 45f): Boolean {
        return zone.routePoints.size >= 2 &&
            distanceToRouteMeters(lat, lon, zone.routePoints) <= corridorMeters
    }

    private fun isInsideRouteBounds(indexed: IndexedZone, lat: Double, lon: Double, padMeters: Float): Boolean {
        val latPad = padMeters / 111320.0
        val cosLat = kotlin.math.cos(Math.toRadians(lat)).coerceAtLeast(0.20)
        val lonPad = padMeters / (111320.0 * cosLat)
        return lat >= indexed.minLat - latPad && lat <= indexed.maxLat + latPad &&
            lon >= indexed.minLon - lonPad && lon <= indexed.maxLon + lonPad
    }

    private fun hasReliableHeading(location: Location): Boolean {
        if (!location.hasBearing() || !location.hasSpeed() || location.speed < 3.0f) return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            location.hasBearingAccuracy()) {
            location.bearingAccuracyDegrees <= 50f
        } else {
            true
        }
    }

    fun checkGateEntry(
        ctx: Context,
        location: Location,
        radiusMeters: Float = 130f,
        ignoredZoneId: String? = null
    ): ActiveZonePass? {
        val lat = location.latitude
        val lon = location.longitude
        val headingReliable = hasReliableHeading(location)
        val vehicleBearing = if (headingReliable) location.bearing else 0f
        val candidates = mutableListOf<Pair<Double, ActiveZonePass>>()

        for (indexed in cachedIndexedZonesFor(ctx)) {
            val zone = indexed.zone
            if (zone.id == ignoredZoneId || !isInsideRouteBounds(indexed, lat, lon, radiusMeters + 55f)) continue

            val projection = projectToRoute(lat, lon, zone.routePoints) ?: continue
            if (projection.distanceMeters > 45f) continue

            val first = zone.routePoints.first()
            val last = zone.routePoints.last()
            val routeStartsAtA = distanceMeters(first.lat, first.lon, zone.latA, zone.lonA) <=
                distanceMeters(last.lat, last.lon, zone.latA, zone.lonA)
            val routeBearingAtoB = if (routeStartsAtA) projection.bearingDegrees
                else normalizeBearing(projection.bearingDegrees + 180f)
            val routeBearingBtoA = normalizeBearing(routeBearingAtoB + 180f)

            fun addCandidate(startAtA: Boolean) {
                val startLat = if (startAtA) zone.latA else zone.latB
                val startLon = if (startAtA) zone.lonA else zone.lonB
                val targetLat = if (startAtA) zone.latB else zone.latA
                val targetLon = if (startAtA) zone.lonB else zone.lonA
                val startDistance = distanceMeters(lat, lon, startLat, startLon)
                if (startDistance > radiusMeters) return

                val expectedBearing = if (startAtA) routeBearingAtoB else routeBearingBtoA
                val headingGap = if (headingReliable) bearingDifference(vehicleBearing, expectedBearing) else 0f
                // Ignore a clearly opposite heading, but do not block activation when GPS
                // cannot yet provide a trustworthy course at low speed.
                if (headingReliable && headingGap > 85f) return

                val direction = if (startAtA) "→" else "←"
                val pass = ActiveZonePass(zone, targetLat, targetLon, "${zone.name} ($direction)")
                val score = startDistance.toDouble() +
                    projection.distanceMeters * 1.5 +
                    if (headingReliable) headingGap * 0.35 else 0.0
                candidates.add(score to pass)
            }

            addCandidate(startAtA = true)
            addCandidate(startAtA = false)
        }

        return candidates.minByOrNull { it.first }?.second
    }

    /**
     * Returns null when the GPS course is not reliable enough to judge direction.
     * A false result means the vehicle is clearly travelling away from this pass's finish.
     */
    fun isHeadingAlignedWithPass(
        location: Location,
        zone: SpeedZone,
        targetLat: Double,
        targetLon: Double,
        toleranceDegrees: Float = 95f
    ): Boolean? {
        if (!hasReliableHeading(location)) return null
        val projection = projectToRoute(location.latitude, location.longitude, zone.routePoints)
            ?: return null

        val first = zone.routePoints.firstOrNull() ?: return null
        val last = zone.routePoints.lastOrNull() ?: return null
        val routeStartsAtA = distanceMeters(first.lat, first.lon, zone.latA, zone.lonA) <=
            distanceMeters(last.lat, last.lon, zone.latA, zone.lonA)
        val routeBearingAtoB = if (routeStartsAtA) projection.bearingDegrees
            else normalizeBearing(projection.bearingDegrees + 180f)
        val targetIsB = distanceMeters(targetLat, targetLon, zone.latB, zone.lonB) <=
            distanceMeters(targetLat, targetLon, zone.latA, zone.lonA)
        val expectedBearing = if (targetIsB) routeBearingAtoB
            else normalizeBearing(routeBearingAtoB + 180f)

        return bearingDifference(location.bearing, expectedBearing) <= toleranceDegrees
    }

    // Compatibility overload for callers that only have coordinates and no course.
    fun checkGateEntry(
        ctx: Context,
        lat: Double,
        lon: Double,
        radiusMeters: Float = 130f,
        ignoredZoneId: String? = null
    ): ActiveZonePass? {
        val location = Location("AvgSpeed").apply {
            latitude = lat
            longitude = lon
        }
        return checkGateEntry(ctx, location, radiusMeters, ignoredZoneId)
    }

    @Synchronized
    private fun cachedIndexedZonesFor(ctx: Context): List<IndexedZone> {
        getAllZones(ctx)
        return cachedIndexedZones
    }
}
