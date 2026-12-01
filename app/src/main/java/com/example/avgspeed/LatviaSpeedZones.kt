package com.example.avgspeed

import android.location.Location

data class SpeedZone(
    val id: String,
    val name: String,
    val latA: Double,
    val lonA: Double,
    val latB: Double,
    val lonB: Double,
    val limit: Int
)

data class ActiveZonePass(
    val zone: SpeedZone,
    val targetLat: Double,
    val targetLon: Double,
    val directionLabel: String
)

object LatviaSpeedZones {

    // Двусторонние участки средней скорости Латвии (A ↔ B автоматически в обе стороны)
    val zones = listOf(
        // A7: Кекава (24.2 км) <-> Иецава (40.1 км)
        SpeedZone("A7_1", "A7: Ķekava – Iecava", 56.7865, 24.2348, 56.6472, 24.2051, 90),
        // A5: Рижская объездная Стуниши <-> Яунмарупе и канал Мисас <-> Virši
        SpeedZone("A5_1", "A5: Stūnīši – Jaunmārupe", 56.8588, 24.0612, 56.8935, 23.9885, 90),
        SpeedZone("A5_2", "A5: Misas kanāls – Virši", 56.8260, 24.1980, 56.8485, 24.1040, 90),
        // A4: Рижская объездная P4 <-> Маза Югла и P5 <-> A6
        SpeedZone("A4_1", "A4: P4 – Mazā Jugla", 56.9520, 24.3310, 56.9185, 24.3420, 90),
        SpeedZone("A4_2", "A4: P5 – Daugavpils šos.", 56.9130, 24.3435, 56.8660, 24.3480, 90),
        // A1: Лиласте <-> Гауя и Витрупе <-> Светциемс
        SpeedZone("A1_1", "A1: Lilaste – Gauja", 57.1528, 24.3165, 57.2075, 24.3642, 90),
        SpeedZone("A1_2", "A1: Vitrupe – Svētciems", 57.6485, 24.3790, 57.7180, 24.3645, 90),
        // A2: Сигулда <-> Аугшлигатне и Иерики <-> P20
        SpeedZone("A2_1", "A2: Sigulda – Augšlīgatne", 57.1488, 24.8895, 57.1985, 25.0020, 90),
        SpeedZone("A2_2", "A2: Ieriķi – P20 (Cēsis)", 57.2080, 25.1580, 57.2245, 25.2350, 90),
        // A3: Страупе <-> Плацис и Сталбе <-> Рубене
        SpeedZone("A3_1", "A3: Straupe – Plācis", 57.3380, 24.9420, 57.3580, 24.9750, 90),
        SpeedZone("A3_2", "A3: Stalbe – Rubene", 57.3720, 25.0310, 57.4650, 25.2180, 90),
        // A6: Дзелмес <-> Уплеяс, Кокнесе <-> Айзкраукле, Плявиняс <-> Крустпилс
        SpeedZone("A6_1", "A6: Dzelmes – Uplejas", 56.6780, 24.9650, 56.6350, 25.1380, 90),
        SpeedZone("A6_2", "A6: Koknese – Aizkraukle", 56.6420, 25.3850, 56.6250, 25.5950, 90),
        SpeedZone("A6_3", "A6: Pļaviņas – Krustpils", 56.6150, 25.7420, 56.5480, 25.8450, 90),
        // A8: Элея <-> Граница с Литвой
        SpeedZone("A8_1", "A8: Eleja – LT robeža", 56.4850, 23.6980, 56.3320, 23.6050, 90),
        // A9: 10-й км <-> Каги, Тирели <-> Калнциемс, Блидене <-> Броцени
        SpeedZone("A9_1", "A9: 10.km – Kaģi", 56.9210, 23.8650, 56.8850, 23.6820, 90),
        SpeedZone("A9_2", "A9: Tīreļi – Kalnciems", 56.8680, 23.6350, 56.8010, 23.5120, 90),
        SpeedZone("A9_3", "A9: Blīdene – Brocēni", 56.6650, 22.7120, 56.6690, 22.5250, 90),
        // A10: Кудра <-> Смарде и объездная Тукумса
        SpeedZone("A10_1", "A10: Kūdra – Smārde", 56.9485, 23.5410, 56.9540, 23.4320, 90),
        SpeedZone("A10_2", "A10: Tukums apvedceļš", 56.9520, 23.1850, 56.9680, 23.1120, 90),
        // P80: Тинужи <-> Зиедини
        SpeedZone("P80_1", "P80: Tīnūži – Ziediņi", 56.8185, 24.5950, 56.8240, 24.6150, 90)
    )

       fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Float {
        val res = FloatArray(1)
        Location.distanceBetween(lat1, lon1, lat2, lon2, res)
        return res[0]
    }

    }

    fun checkGateEntry(lat: Double, lon: Double, radiusMeters: Float = 75f): ActiveZonePass? {
        for (z in zones) {
            if (distanceMeters(lat, lon, z.latA, z.lonA) <= radiusMeters) {
                return ActiveZonePass(z, z.latB, z.lonB, "${z.name} (→)")
            }
            if (distanceMeters(lat, lon, z.latB, z.lonB) <= radiusMeters) {
                return ActiveZonePass(z, z.latA, z.lonA, "${z.name} (←)")
            }
        }
        return null
    }
}
