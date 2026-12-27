package com.charlie.weather.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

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
    /** 每幾天一次（0＝不用時間算）；[intervalKm] 是 0 時只看天數，例如輪胎打氣每 7 天 */
    val intervalDays: Int = 0,
    /** 天數從這天起算；null 時用 [since]（新增時填「上次是幾天前」才會不同） */
    val lastDoneAt: Long? = null,
) {
    val byKm: Boolean get() = intervalKm > 0
    val byDays: Boolean get() = intervalDays > 0

    /** 例：每 3,000 公里 · 90 天、每 7 天 */
    val intervalLabel: String
        get() = "每 " + listOfNotNull(
            if (byKm) "%,d 公里".format(java.util.Locale.US, intervalKm) else null,
            if (byDays) "$intervalDays 天" else null,
        ).joinToString(" · ")
}

/** 一個保養項目目前的狀況：里程和天數哪個先到就算哪個 */
data class MaintenanceStatus(val item: MaintenanceItem, val riddenKm: Double, val now: Long = System.currentTimeMillis()) {
    val remainingKm: Double get() = item.intervalKm - riddenKm
    val elapsedDays: Double get() = ((now - (item.lastDoneAt ?: item.since)) / DAY_MS).coerceAtLeast(0.0)
    val remainingDays: Double get() = item.intervalDays - elapsedDays

    private val kmFraction: Double get() = if (item.byKm) riddenKm / item.intervalKm else 0.0
    private val dayFraction: Double get() = if (item.byDays) elapsedDays / item.intervalDays else 0.0

    /** 用掉的比例（可以超過 1），排序用 */
    val usage: Double get() = max(kmFraction, dayFraction)

    /** 天數比里程先到（畫面顯示天數） */
    val daysFirst: Boolean get() = item.byDays && (!item.byKm || dayFraction >= kmFraction)

    val due: Boolean get() = (item.byKm && remainingKm <= 0) || (item.byDays && remainingDays <= 0)

    /** 剩不到一成（里程至少 100 公里、天數至少 1 天）就提早提醒 */
    val soon: Boolean
        get() = !due && (
            (item.byKm && remainingKm <= max(100.0, item.intervalKm * 0.1)) ||
                (item.byDays && remainingDays <= max(1.0, item.intervalDays * 0.1))
            )
    val fraction: Double get() = usage.coerceIn(0.0, 1.0)

    /** 剩幾天（無條件進位） */
    val daysLeft: Int get() = kotlin.math.ceil(remainingDays).toInt()

    /** 例：剩 346 公里、剩 4 天、超過 120 公里、超過 2 天、今天到期 */
    val remainingLabel: String
        get() = when {
            daysFirst && remainingDays > 0 -> "剩 $daysLeft 天"
            daysFirst && -remainingDays < 1 -> "今天到期"
            daysFirst -> "超過 ${(-remainingDays).toInt()} 天"
            remainingKm > 0 -> "剩 %,d 公里".format(java.util.Locale.US, remainingKm.roundToInt())
            else -> "超過 %,d 公里".format(java.util.Locale.US, (-remainingKm).roundToInt())
        }

    /** 例：已騎 654、已過 3 天 */
    val progressLabel: String
        get() = if (daysFirst) "已過 ${elapsedDays.toInt()} 天" else "已騎 %,d".format(java.util.Locale.US, riddenKm.roundToInt())

    companion object {
        const val DAY_MS = 24 * 60 * 60 * 1000.0
    }
}

/** 新增保養項目時可選的常見項目：里程、天數週期（0＝不用） */
data class MaintenancePreset(val name: String, val km: Int, val days: Int = 0)

/**
 * 保養提醒：用足跡的里程自動累計，不用自己抄里程表。
 * 只算平均時速 12 km/h 以上的足跡（步行、爬山、沒有時間的 GPX 不算進機車的里程）。
 */
object Maintenance {
    /** 平均時速低於這個的足跡不算（走路、爬山） */
    const val MIN_AVERAGE_KMH = 12.0

    /** 新增時可選的項目與常見的間隔；間隔可以自己改 */
    val PRESETS = listOf(
        MaintenancePreset("機油", 1_000, 90),
        MaintenancePreset("輪胎打氣", 0, 7),
        MaintenancePreset("齒輪油", 3_000),
        MaintenancePreset("空氣濾清器", 5_000),
        MaintenancePreset("煞車皮", 8_000),
        MaintenancePreset("輪胎", 15_000),
        MaintenancePreset("洗鏈條", 1_000),
        MaintenancePreset("火星塞", 10_000),
        MaintenancePreset("傳動皮帶", 15_000),
        MaintenancePreset("電瓶", 0, 730),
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

    /** 依用掉的比例排序（最該保養的在前；里程和天數哪個先到算哪個） */
    fun statuses(
        items: List<MaintenanceItem>,
        journeys: List<Journey>,
        odometerKm: Double? = null,
        now: Long = System.currentTimeMillis(),
    ): List<MaintenanceStatus> =
        items.map { MaintenanceStatus(it, riddenKm(it, journeys, odometerKm), now) }.sortedByDescending { it.usage }

    /**
     * 新增項目；[startKm] 是「上次換到現在大約騎了幾公里」，有里程表時換算成上次保養的讀數。
     * [daysAgo] 是上次做是幾天前（有天數週期時才用）。
     */
    fun create(
        name: String,
        intervalKm: Int,
        startKm: Double,
        now: Long = System.currentTimeMillis(),
        odometerKm: Double? = null,
        intervalDays: Int = 0,
        daysAgo: Int = 0,
    ): MaintenanceItem {
        val ridden = if (intervalKm > 0) startKm.coerceAtLeast(0.0) else 0.0
        return MaintenanceItem(
            UUID.randomUUID().toString(), name.trim(), intervalKm.coerceAtLeast(0), now, ridden,
            lastOdoKm = odometerKm?.let { it - ridden },
            intervalDays = intervalDays.coerceAtLeast(0),
            lastDoneAt = if (daysAgo > 0) now - daysAgo * MaintenanceStatus.DAY_MS.toLong() else null,
        )
    }

    /** 剛保養完：從現在（或 [odometerKm] 這個讀數）重新算 */
    fun reset(item: MaintenanceItem, now: Long = System.currentTimeMillis(), odometerKm: Double? = null) =
        item.copy(since = now, startKm = 0.0, notifiedSince = 0, lastOdoKm = odometerKm, lastDoneAt = null)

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
                    .put("intervalDays", i.intervalDays)
                    .apply {
                        i.lastOdoKm?.let { put("lastOdoKm", it) }
                        i.lastDoneAt?.let { put("lastDoneAt", it) }
                    },
            )
        }
    }.toString()

    fun fromJson(json: String?): List<MaintenanceItem> {
        if (json.isNullOrBlank()) return emptyList()
        val arr = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { idx ->
            val o = arr.optJSONObject(idx) ?: return@mapNotNull null
            val interval = o.optInt("intervalKm", 0).coerceAtLeast(0)
            val days = o.optInt("intervalDays", 0).coerceAtLeast(0)
            if (interval == 0 && days == 0) return@mapNotNull null
            MaintenanceItem(
                id = o.optString("id").ifEmpty { UUID.randomUUID().toString() },
                name = o.optString("name").ifEmpty { return@mapNotNull null },
                intervalKm = interval,
                since = o.optLong("since"),
                startKm = o.optDouble("startKm", 0.0).takeUnless { it.isNaN() } ?: 0.0,
                notifiedSince = o.optLong("notifiedSince"),
                lastOdoKm = o.optDouble("lastOdoKm", Double.NaN).takeUnless { it.isNaN() },
                intervalDays = days,
                lastDoneAt = if (o.has("lastDoneAt")) o.optLong("lastDoneAt") else null,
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
