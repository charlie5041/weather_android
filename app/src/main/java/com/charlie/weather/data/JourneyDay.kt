package com.charlie.weather.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 同一天（依出發時間）的幾趟足跡，清單收成一張、點進去看整天。
 * 只是把原本的幾趟放在一起看，不改檔案；要真的變成一趟用 [Track.merge]。
 * [journeys] 依出發時間由早到晚。
 */
data class JourneyDay(val date: LocalDate, val journeys: List<Journey>) {
    val first: Journey get() = journeys.first()
    val last: Journey get() = journeys.last()
    val count: Int get() = journeys.size

    val distanceKm: Double get() = journeys.sumOf { it.distanceKm }

    /** 各趟扣掉暫停的騎乘時間合計 */
    val movingMs: Long get() = journeys.sumOf { it.movingMs }

    /** 前一趟結束到下一趟開始的空檔，依序；時間重疊（例如匯入的 GPX 和自己記的同一段）時為 0 */
    val stops: List<Long>
        get() = (1 until journeys.size).map { (journeys[it].startTime - journeys[it - 1].endTime).coerceAtLeast(0) }

    val stopMs: Long get() = stops.sum()

    val averageKmh: Double get() = if (movingMs > 0) distanceKm / (movingMs / 3_600_000.0) else 0.0

    /** 有爬升資料的幾趟加起來；全部沒有時為 null */
    val climbM: Double? get() = journeys.mapNotNull { it.climbM }.takeIf { it.isNotEmpty() }?.sum()

    val metRain: Boolean get() = journeys.any { it.metRain }
    val rainMinutes: Long get() = journeys.sumOf { it.rainMinutes }
    val hasWeather: Boolean get() = journeys.any { it.weather.isNotEmpty() }
    val photoCount: Int get() = journeys.sumOf { it.photos.size }

    /** 整天的軌跡接起來（畫地圖、回放用） */
    val points: List<TrackPoint> get() = journeys.flatMap { it.points }

    /** 每一趟在 [points] 裡從第幾個點開始 */
    val legStarts: List<Int>
        get() = journeys.runningFold(0) { acc, j -> acc + j.points.size }.dropLast(1)

    /** 例：中和區 → 三峽區 → 中和區（連續相同的地名只列一次，查不到的略過） */
    val title: String
        get() {
            val areas = areaChain(journeys)
            return when {
                areas.size >= 2 -> areas.joinToString(" → ")
                areas.size == 1 -> "${areas[0]}一帶"
                else -> "$count 趟騎乘"
            }
        }

    /** 有任兩趟時間重疊，不能合併成一趟 */
    val overlapping: Boolean get() = (1 until journeys.size).any { journeys[it].startTime < journeys[it - 1].endTime }

    companion object {
        /** 依出發那天分組，新的一天在前；跨過午夜的那趟算在出發那天 */
        fun group(journeys: List<Journey>, zone: ZoneId = ZoneId.systemDefault()): List<JourneyDay> =
            journeys.groupBy { Instant.ofEpochMilli(it.startTime).atZone(zone).toLocalDate() }
                .map { (date, list) -> JourneyDay(date, list.sortedBy { it.startTime }) }
                .sortedByDescending { it.date }
    }
}

/**
 * 把同一天的幾趟接成一趟（[Track.merge] 的結果），原本的幾趟另外移到「最近刪除」。
 */
/** 幾趟依序經過的行政區，連續相同的只列一次，查不到的略過 */
internal fun areaChain(journeys: List<Journey>): List<String> = buildList {
    journeys.forEach { j ->
        j.fromArea?.let { if (lastOrNull() != it) add(it) }
        j.toArea?.let { if (lastOrNull() != it) add(it) }
    }
}

object JourneyMerge {
    /**
     * 新一趟的 id：沿用第一趟出發時間再加上合併時間，避免和還在「最近刪除」裡的原本那趟同名
     * （還原時兩筆會並存，要自己刪一筆）。
     */
    fun newId(first: Journey, now: Long): String = "${first.startTime}-m$now"

    /**
     * 依出發時間接起來：段與段之間的空檔算暫停（不算進時間與平均時速），照片、天氣、爬升都帶過去。
     * 少於兩趟或時間重疊時回傳 null。
     * 名稱：原本有自己取名的照順序接起來；都沒有而且經過三個以上地方時用「中和區 → 三峽區 → 中和區」，
     * 不然起訖相同時只會顯示「中和區一帶」。
     */
    fun merge(id: String, journeys: List<Journey>): Journey? {
        if (journeys.size < 2) return null
        val sorted = journeys.sortedBy { it.startTime }
        if ((1 until sorted.size).any { sorted[it].startTime < sorted[it - 1].endTime }) return null
        val gaps = (1 until sorted.size).sumOf { sorted[it].startTime - sorted[it - 1].endTime }
        return Journey(
            id = id,
            startTime = sorted.first().startTime,
            endTime = sorted.last().endTime,
            distanceKm = sorted.sumOf { it.distanceKm },
            points = sorted.flatMap { it.points },
            fromArea = sorted.first().fromArea,
            toArea = sorted.last().toArea,
            name = sorted.mapNotNull { it.name }.distinct().joinToString("＋").ifEmpty { null }
                ?: areaChain(sorted).takeIf { it.size >= 3 }?.joinToString(" → "),
            photos = sorted.flatMap { it.photos },
            weather = sorted.flatMap { it.weather }.distinctBy { it.time }.sortedBy { it.time },
            pausedMs = sorted.sumOf { it.pausedMs } + gaps,
            climbM = sorted.mapNotNull { it.climbM }.takeIf { it.isNotEmpty() }?.sum(),
        )
    }
}
