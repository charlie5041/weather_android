package com.charlie.weather.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.math.max

/**
 * 一個保養項目：每 [intervalKm] 公里一次，從 [since]（上次保養，epoch 毫秒）起算，
 * 當時已經騎了 [startKm] 公里（新增時估計「上次換到現在騎了多少」）。
 * [notifiedSince] 等於 [since] 時表示這一輪已經通知過「該保養了」。
 *
 * 有了里程表（[Odometer]）之後改用 [lastOdoKm]：上次保養時里程表的讀數，
 * 已騎＝目前里程－[lastOdoKm]。這樣加油時填的里程會把沒記錄足跡的那幾趟也算進來。
 */
data class MaintenanceItem(
    val id: String,
    val name: String,
    val intervalKm: Int,
    val since: Long,
    val startKm: Double = 0.0,
    val notifiedSince: Long = 0,
    val lastOdoKm: Double? = null,
)

/** 一個保養項目目前的狀況 */
data class MaintenanceStatus(val item: MaintenanceItem, val riddenKm: Double) {
    val remainingKm: Double get() = item.intervalKm - riddenKm
    val due: Boolean get() = remainingKm <= 0
    /** 剩不到一成（至少 100 公里）就提早提醒 */
    val soon: Boolean get() = !due && remainingKm <= max(100.0, item.intervalKm * 0.1)
    val fraction: Double get() = (riddenKm / item.intervalKm).coerceIn(0.0, 1.0)
}

/**
 * 保養提醒：用足跡的里程自動累計，不用自己抄里程表。
 * 只算平均時速 12 km/h 以上的足跡（步行、爬山、沒有時間的 GPX 不算進機車的里程）。
 */
object Maintenance {
    /** 平均時速低於這個的足跡不算（走路、爬山） */
    const val MIN_AVERAGE_KMH = 12.0

    /** 新增時可選的項目與常見的間隔（公里）；間隔可以自己改 */
    val PRESETS = listOf(
        "機油" to 1_000,
        "齒輪油" to 3_000,
        "空氣濾清器" to 5_000,
        "煞車皮" to 8_000,
        "輪胎" to 15_000,
        "洗鏈條" to 1_000,
        "火星塞" to 10_000,
        "傳動皮帶" to 15_000,
    )

    fun counts(journey: Journey): Boolean = journey.averageKmh >= MIN_AVERAGE_KMH

    /** 只用足跡算（還沒設定里程表，或這一項還沒對上里程表） */
    fun footprintKm(item: MaintenanceItem, journeys: List<Journey>): Double =
        item.startKm + journeys.filter { it.startTime >= item.since && counts(it) }.sumOf { it.distanceKm }

    /**
     * 上次保養後騎了多少。有里程表（[odometerKm] 是目前讀數）而且這一項記了 [MaintenanceItem.lastOdoKm] 時用里程表相減，
     * 否則用足跡累計。里程表往回改小時不會變成負的。
     */
    fun riddenKm(item: MaintenanceItem, journeys: List<Journey>, odometerKm: Double? = null): Double {
        val last = item.lastOdoKm
        return if (odometerKm != null && last != null) (odometerKm - last).coerceAtLeast(0.0) else footprintKm(item, journeys)
    }

    /** 依剩餘里程排序（最該保養的在前） */
    fun statuses(items: List<MaintenanceItem>, journeys: List<Journey>, odometerKm: Double? = null): List<MaintenanceStatus> =
        items.map { MaintenanceStatus(it, riddenKm(it, journeys, odometerKm)) }.sortedBy { it.remainingKm }

    /** 新增項目；[startKm] 是「上次換到現在大約騎了幾公里」，有里程表時換算成上次保養的讀數 */
    fun create(name: String, intervalKm: Int, startKm: Double, now: Long = System.currentTimeMillis(), odometerKm: Double? = null): MaintenanceItem {
        val ridden = startKm.coerceAtLeast(0.0)
        return MaintenanceItem(
            UUID.randomUUID().toString(), name.trim(), intervalKm, now, ridden,
            lastOdoKm = odometerKm?.let { it - ridden },
        )
    }

    /** 剛保養完：從現在（或 [odometerKm] 這個讀數）重新算 */
    fun reset(item: MaintenanceItem, now: Long = System.currentTimeMillis(), odometerKm: Double? = null) =
        item.copy(since = now, startKm = 0.0, notifiedSince = 0, lastOdoKm = odometerKm)

    /**
     * 第一次對上里程表：還沒有 [MaintenanceItem.lastOdoKm] 的項目，用「足跡算出的已騎」換成里程表讀數，
     * 換算前後剩餘里程一樣。之後再改里程表時不動這些讀數，差額就是沒記錄到的里程，會算進保養。
     */
    fun anchorTo(items: List<MaintenanceItem>, journeys: List<Journey>, odometerKm: Double): List<MaintenanceItem> =
        items.map { if (it.lastOdoKm != null) it else it.copy(lastOdoKm = odometerKm - footprintKm(it, journeys)) }

    /** 到期、而且這一輪還沒通知過的項目 */
    fun toNotify(statuses: List<MaintenanceStatus>): List<MaintenanceStatus> =
        statuses.filter { it.due && it.item.notifiedSince != it.item.since }

    fun markNotified(items: List<MaintenanceItem>, notified: List<MaintenanceItem>): List<MaintenanceItem> {
        val ids = notified.map { it.id }.toSet()
        return items.map { if (it.id in ids) it.copy(notifiedSince = it.since) else it }
    }

    fun toJson(items: List<MaintenanceItem>): String = JSONArray().apply {
        items.forEach { i ->
            put(
                JSONObject()
                    .put("id", i.id)
                    .put("name", i.name)
                    .put("intervalKm", i.intervalKm)
                    .put("since", i.since)
                    .put("startKm", i.startKm)
                    .put("notifiedSince", i.notifiedSince)
                    .apply { i.lastOdoKm?.let { put("lastOdoKm", it) } },
            )
        }
    }.toString()

    fun fromJson(json: String?): List<MaintenanceItem> {
        if (json.isNullOrBlank()) return emptyList()
        val arr = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { idx ->
            val o = arr.optJSONObject(idx) ?: return@mapNotNull null
            val interval = o.optInt("intervalKm", 0).takeIf { it > 0 } ?: return@mapNotNull null
            MaintenanceItem(
                id = o.optString("id").ifEmpty { UUID.randomUUID().toString() },
                name = o.optString("name").ifEmpty { return@mapNotNull null },
                intervalKm = interval,
                since = o.optLong("since"),
                startKm = o.optDouble("startKm", 0.0).takeUnless { it.isNaN() } ?: 0.0,
                notifiedSince = o.optLong("notifiedSince"),
                lastOdoKm = o.optDouble("lastOdoKm", Double.NaN).takeUnless { it.isNaN() },
            )
        }
    }
}

/** 停車位置：最近一趟足跡的終點 */
data class ParkingSpot(val journeyId: String, val position: LatLon, val time: Long)

object Parking {
    /** 超過這麼久就不再顯示（車可能早就騎走了，只是沒記錄） */
    const val MAX_AGE_MS = 3L * 24 * 60 * 60 * 1000

    /** 終點在住家這麼近（公尺）就不顯示：在家不用找車 */
    const val HOME_RADIUS_M = 150.0

    /**
     * 最近一趟足跡的終點；太久以前、在住家附近、或使用者關掉的那一趟都不顯示。
     * [homes] 是標籤為「住家」的自訂地點。
     */
    fun spot(
        journeys: List<Journey>,
        homes: List<LatLon>,
        dismissedJourneyId: String?,
        now: Long = System.currentTimeMillis(),
    ): ParkingSpot? {
        val latest = journeys.maxByOrNull { it.endTime } ?: return null
        if (latest.id == dismissedJourneyId || now - latest.endTime > MAX_AGE_MS) return null
        val end = latest.points.lastOrNull() ?: return null
        val position = LatLon(end.latitude, end.longitude)
        if (homes.any { Track.distanceKm(it, position) * 1000 <= HOME_RADIUS_M }) return null
        return ParkingSpot(latest.id, position, latest.endTime)
    }

    /** Google 地圖步行導航回停車位置 */
    fun navigationUri(spot: ParkingSpot): String =
        "https://www.google.com/maps/dir/?api=1&destination=%.6f,%.6f&travelmode=walking&dir_action=navigate"
            .format(java.util.Locale.US, spot.position.latitude, spot.position.longitude)
}

/** 一年的騎乘統計 */
data class YearStats(
    val year: Int,
    val trips: Int,
    val distanceKm: Double,
    val movingHours: Double,
    /** 今年路上遇到雨的分鐘數（有天氣紀錄的足跡才算得出來） */
    val rainMinutes: Long,
    val longestKm: Double,
) {
    companion object {
        fun of(journeys: List<Journey>, year: Int, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): YearStats {
            val list = journeys.filter { java.time.Instant.ofEpochMilli(it.startTime).atZone(zone).year == year }
            return YearStats(
                year = year,
                trips = list.size,
                distanceKm = list.sumOf { it.distanceKm },
                movingHours = list.sumOf { it.movingMs } / 3_600_000.0,
                rainMinutes = list.sumOf { it.rainMinutes },
                longestKm = list.maxOfOrNull { it.distanceKm } ?: 0.0,
            )
        }
    }
}
