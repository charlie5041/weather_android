package com.charlie.weather.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/** 里程表最後一次的讀數：[readingKm] 是 [at] 那時候的里程；之後的足跡自動加上去。 */
data class Odometer(val readingKm: Double, val at: Long)

enum class RecordKind(val label: String) { FUEL("加油"), SERVICE("保養"), EXPENSE("費用") }

/**
 * 愛車的一筆紀錄：加油、保養或其他費用（停車、洗車、規費…）。
 * [odoKm] 是當時的里程表讀數（填了會校正里程表）；[cost] 是新台幣整數。
 */
data class CarRecord(
    val id: String,
    val kind: RecordKind,
    val time: Long,
    val odoKm: Double? = null,
    val cost: Int = 0,
    /** 加油：公升、每公升單價、油品（92、95、98、柴油）、有沒有加滿 */
    val liters: Double? = null,
    val pricePerLiter: Double? = null,
    val fuel: String? = null,
    val fullTank: Boolean = true,
    /** 保養：這次換了哪些項目（名稱，給清單顯示用） */
    val items: List<String> = emptyList(),
    /** 費用：類別（停車、洗車、規費…） */
    val category: String? = null,
    val note: String = "",
) {
    val title: String
        get() = when (kind) {
            RecordKind.FUEL -> listOfNotNull("加油", fuel).joinToString(" ")
            RecordKind.SERVICE -> if (items.isEmpty()) "保養" else items.joinToString("、")
            RecordKind.EXPENSE -> category?.takeIf { it.isNotBlank() } ?: "費用"
        }
}

/**
 * 目前里程的估計：最後一次手填的讀數＋之後增加的部分。
 * 增加的部分取「足跡累計」和「平均每天騎多少 × 天數」比較大的那個，沒開足跡的那幾天也會補上。
 */
data class OdometerEstimate(
    val readingKm: Double,
    val readingAt: Long,
    /** 讀數之後足跡加上的公里 */
    val footprintKm: Double,
    /** 從手填讀數算出的平均每天公里數；讀數不夠（少於兩筆、相隔不到 14 天）時為 null */
    val dailyKm: Double?,
    /** 讀數到現在的天數 */
    val days: Double,
) {
    /** 用平均每天推算出的增加量 */
    val rateKm: Double get() = (dailyKm ?: 0.0) * days
    val addedKm: Double get() = maxOf(footprintKm, rateKm)
    val km: Double get() = readingKm + addedKm

    /** 推算的比足跡多（有幾趟大概沒記錄到） */
    val usesRate: Boolean get() = rateKm > footprintKm

    /** 顯示時要加「約」：增加的部分不是手填的 */
    val approximate: Boolean get() = addedKm >= 0.5

    /** 太久沒校正：超過 [STALE_DAYS] 天，或估計加上去的超過 [STALE_KM] 公里 */
    val stale: Boolean get() = days >= STALE_DAYS || addedKm >= STALE_KM

    companion object {
        const val STALE_DAYS = 30.0
        const val STALE_KM = 500.0
    }
}

/** 兩次加滿之間的油耗 */
data class FuelEconomy(val recordId: String, val km: Double, val liters: Double, val cost: Int?) {
    val kmPerLiter: Double get() = km / liters
}

/** 愛車頁要的全部資料：車名、里程表、保養項目、紀錄 */
data class GarageData(
    val vehicleName: String = "",
    val odometer: Odometer? = null,
    val items: List<MaintenanceItem> = emptyList(),
    val records: List<CarRecord> = emptyList(),
)

/** 一個月的花費（新台幣） */
data class MonthCost(val month: Int, val fuel: Int, val service: Int, val expense: Int) {
    val total: Int get() = fuel + service + expense
}

/**
 * 愛車：里程表（手動校正＋足跡自動累計）、加油算油耗、保養與費用紀錄。
 *
 * 里程的算法：最後一次填的里程表讀數，加上那之後的足跡（和保養一樣不算走路、爬山）。
 * 加油、保養時填里程就會重新校正，所以沒記錄足跡的那幾趟也會補進來。
 */
object Garage {
    val FUELS = listOf("92", "95", "98", "柴油")
    val EXPENSE_CATEGORIES = listOf("停車", "洗車", "保險", "牌照稅", "燃料費", "罰單", "配件", "其他")

    /** 算平均每天里程時，至少要相隔這麼多天的兩筆讀數 */
    const val MIN_RATE_SPAN_DAYS = 14.0

    /** 只拿最近這麼多天內的讀數算平均（騎車習慣會變） */
    const val RATE_WINDOW_DAYS = 180.0

    private const val DAY_MS = 24 * 60 * 60 * 1000.0

    /** 目前的里程（只用足跡，不推算）；沒設定過里程表時為 null */
    fun odometerKm(odometer: Odometer?, journeys: List<Journey>): Double? =
        odometer?.let { o -> o.readingKm + sinceKm(o, journeys) }

    /**
     * 從手填的里程（里程表校正、加油、保養填的讀數）算平均每天騎多少。
     * 用 [until] 之前、最近 [RATE_WINDOW_DAYS] 天內最早和最晚的讀數；相隔不到 [MIN_RATE_SPAN_DAYS] 天或里程沒往上就算不出來。
     */
    fun dailyKm(data: GarageData, until: Long = Long.MAX_VALUE): Double? {
        val readings = (data.records.mapNotNull { r -> r.odoKm?.let { r.time to it } } +
            listOfNotNull(data.odometer?.let { it.at to it.readingKm }))
            .filter { it.first <= until }
            .sortedBy { it.first }
        val last = readings.lastOrNull() ?: return null
        val first = readings.firstOrNull { last.first - it.first <= RATE_WINDOW_DAYS * DAY_MS } ?: return null
        val days = (last.first - first.first) / DAY_MS
        val km = last.second - first.second
        return if (days >= MIN_RATE_SPAN_DAYS && km > 0) km / days else null
    }

    /** [now] 那一刻的里程估計；沒設定過里程表時為 null */
    fun estimate(data: GarageData, journeys: List<Journey>, now: Long = System.currentTimeMillis()): OdometerEstimate? {
        val o = data.odometer ?: return null
        val foot = journeys.filter { it.startTime >= o.at && it.startTime < now && Maintenance.counts(it) }.sumOf { it.distanceKm }
        return OdometerEstimate(o.readingKm, o.at, foot, dailyKm(data, o.at), ((now - o.at) / DAY_MS).coerceAtLeast(0.0))
    }

    /** 最後一次校正之後，足跡加上去的里程 */
    fun sinceKm(odometer: Odometer, journeys: List<Journey>): Double =
        journeys.filter { it.startTime >= odometer.at && Maintenance.counts(it) }.sumOf { it.distanceKm }

    /** 目前里程的估計值（足跡和平均每天推算取大的） */
    fun odometerKm(data: GarageData, journeys: List<Journey>, now: Long = System.currentTimeMillis()): Double? =
        estimate(data, journeys, now)?.km

    fun statuses(data: GarageData, journeys: List<Journey>, now: Long = System.currentTimeMillis()): List<MaintenanceStatus> =
        Maintenance.statuses(data.items, journeys, odometerKm(data, journeys, now), now)

    /** 改里程表讀數；第一次設定時，保養項目換算成里程表讀數（剩餘里程不變） */
    fun setOdometer(data: GarageData, journeys: List<Journey>, readingKm: Double, at: Long = System.currentTimeMillis()): GarageData {
        val reading = readingKm.coerceAtLeast(0.0)
        // 先用舊的里程表算出「新讀數那一刻」的里程，給還沒對上里程表的項目換算
        val anchored = Maintenance.anchorTo(data.items, journeys.filter { it.startTime < at }, reading)
        return data.copy(odometer = Odometer(reading, at), items = anchored)
    }

    /**
     * 新增一筆紀錄。填了里程而且不比上次校正早，就校正里程表；
     * 保養紀錄另外把 [serviceItemIds] 這些項目從這次的里程重新算。
     */
    fun addRecord(data: GarageData, journeys: List<Journey>, record: CarRecord, serviceItemIds: Set<String> = emptySet()): GarageData {
        var d = data.copy(records = (data.records + record).sortedByDescending { it.time })
        val odo = record.odoKm
        if (odo != null && record.time >= (data.odometer?.at ?: Long.MIN_VALUE)) d = setOdometer(d, journeys, odo, record.time)
        if (record.kind == RecordKind.SERVICE && serviceItemIds.isNotEmpty()) {
            // 保養那一刻的里程：有填用填的，沒填用里程表推算（沒有里程表就只靠足跡）
            val at = odo ?: estimate(d, journeys, record.time)?.km
            d = d.copy(items = d.items.map { if (it.id in serviceItemIds) Maintenance.reset(it, record.time, at) else it })
        }
        return d
    }

    /** 改一筆紀錄；改了里程而且它是最新的讀數，就重新校正 */
    fun updateRecord(data: GarageData, journeys: List<Journey>, record: CarRecord): GarageData {
        var d = data.copy(records = data.records.map { if (it.id == record.id) record else it }.sortedByDescending { it.time })
        val odo = record.odoKm
        if (odo != null && record.time >= (data.odometer?.at ?: Long.MIN_VALUE)) d = setOdometer(d, journeys, odo, record.time)
        return d
    }

    fun deleteRecord(data: GarageData, id: String): GarageData = data.copy(records = data.records.filterNot { it.id == id })

    fun newRecord(kind: RecordKind, time: Long = System.currentTimeMillis()) = CarRecord(UUID.randomUUID().toString(), kind, time)

    /**
     * 加滿到加滿算油耗：兩次加滿之間的里程 ÷ 後面那幾次加的油（含中間沒加滿的）。
     * 中間有一次沒填公升、或里程沒有往上，那一段就不算。
     */
    fun economy(records: List<CarRecord>): List<FuelEconomy> {
        val fills = records.filter { it.kind == RecordKind.FUEL }.sortedWith(compareBy({ it.time }, { it.odoKm ?: 0.0 }))
        val out = mutableListOf<FuelEconomy>()
        var lastFull: CarRecord? = null
        var liters = 0.0
        var cost = 0
        var costKnown = true
        var broken = false
        for (f in fills) {
            if (f.liters == null || f.liters <= 0) broken = true else liters += f.liters
            if (f.cost > 0) cost += f.cost else costKnown = false
            if (!f.fullTank) continue
            val prev = lastFull
            val km = if (prev?.odoKm != null && f.odoKm != null) f.odoKm - prev.odoKm else null
            if (prev != null && !broken && km != null && km > 0 && liters > 0) {
                out += FuelEconomy(f.id, km, liters, cost.takeIf { costKnown })
            }
            // 這次加滿是下一段的起點；沒填里程的加滿當不了起點
            lastFull = f.takeIf { it.odoKm != null }
            liters = 0.0
            cost = 0
            costKnown = true
            broken = false
        }
        return out
    }

    /** 平均油耗（公里／公升）：所有算得出來的段落合起來 */
    fun averageKmPerLiter(economy: List<FuelEconomy>): Double? {
        val km = economy.sumOf { it.km }
        val l = economy.sumOf { it.liters }
        return if (km > 0 && l > 0) km / l else null
    }

    /** 每公里油錢（元）：有填金額的段落 */
    fun fuelCostPerKm(economy: List<FuelEconomy>): Double? {
        val priced = economy.filter { it.cost != null }
        val km = priced.sumOf { it.km }
        return if (km > 0) priced.sumOf { it.cost!! } / km else null
    }

    /** [year] 年每個月的花費（1–12 月都有，沒花的月份是 0） */
    fun monthlyCost(records: List<CarRecord>, year: Int, zone: ZoneId = ZoneId.systemDefault()): List<MonthCost> {
        val byMonth = records.groupBy { Instant.ofEpochMilli(it.time).atZone(zone) }
            .entries.filter { it.key.year == year }
            .groupBy({ it.key.monthValue }, { it.value }).mapValues { e -> e.value.flatten() }
        return (1..12).map { m ->
            val list = byMonth[m].orEmpty()
            MonthCost(
                m,
                fuel = list.filter { it.kind == RecordKind.FUEL }.sumOf { it.cost },
                service = list.filter { it.kind == RecordKind.SERVICE }.sumOf { it.cost },
                expense = list.filter { it.kind == RecordKind.EXPENSE }.sumOf { it.cost },
            )
        }
    }

    /** 這種油最近一次的單價，新增加油時先帶入 */
    fun lastPrice(records: List<CarRecord>, fuel: String?): Double? =
        records.filter { it.kind == RecordKind.FUEL && it.pricePerLiter != null && (fuel == null || it.fuel == fuel) }
            .maxByOrNull { it.time }?.pricePerLiter

    /** 最近一次加油的油品 */
    fun lastFuel(records: List<CarRecord>): String? =
        records.filter { it.kind == RecordKind.FUEL && it.fuel != null }.maxByOrNull { it.time }?.fuel

    // ---------------- JSON ----------------

    fun odometerToJson(o: Odometer?): String? = o?.let { JSONObject().put("km", it.readingKm).put("at", it.at).toString() }

    fun odometerFromJson(json: String?): Odometer? {
        if (json.isNullOrBlank()) return null
        val o = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val km = o.optDouble("km", Double.NaN).takeUnless { it.isNaN() } ?: return null
        return Odometer(km, o.optLong("at"))
    }

    fun recordsToJson(records: List<CarRecord>): String = JSONArray().apply {
        records.forEach { r ->
            put(
                JSONObject()
                    .put("id", r.id)
                    .put("kind", r.kind.name)
                    .put("time", r.time)
                    .put("cost", r.cost)
                    .put("full", r.fullTank)
                    .put("note", r.note)
                    .put("items", JSONArray(r.items))
                    .apply {
                        r.odoKm?.let { put("odo", it) }
                        r.liters?.let { put("liters", it) }
                        r.pricePerLiter?.let { put("price", it) }
                        r.fuel?.let { put("fuel", it) }
                        r.category?.let { put("category", it) }
                    },
            )
        }
    }.toString()

    fun recordsFromJson(json: String?): List<CarRecord> {
        if (json.isNullOrBlank()) return emptyList()
        val arr = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
        fun JSONObject.double(key: String) = optDouble(key, Double.NaN).takeUnless { it.isNaN() }
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val kind = runCatching { RecordKind.valueOf(o.optString("kind")) }.getOrNull() ?: return@mapNotNull null
            val items = o.optJSONArray("items")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } }.orEmpty()
            CarRecord(
                id = o.optString("id").ifEmpty { UUID.randomUUID().toString() },
                kind = kind,
                time = o.optLong("time"),
                odoKm = o.double("odo"),
                cost = o.optInt("cost", 0),
                liters = o.double("liters"),
                pricePerLiter = o.double("price"),
                fuel = o.optString("fuel").ifEmpty { null },
                fullTank = o.optBoolean("full", true),
                items = items,
                category = o.optString("category").ifEmpty { null },
                note = o.optString("note"),
            )
        }.sortedByDescending { it.time }
    }
}
