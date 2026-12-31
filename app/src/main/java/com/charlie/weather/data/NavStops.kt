package com.charlie.weather.data

import kotlinx.coroutines.async
import java.util.Locale

/** 導航中停靠點的進度：已經過幾個、是不是正停在某一個 */
data class StopProgress(
    /** 已經到過或跳過的停靠點數（[RouteData.via] 前幾個） */
    val done: Int = 0,
    /** 正停在第 [done] 個停靠點（還沒騎離） */
    val atStop: Boolean = false,
)

enum class StopEvent { ARRIVED, LEFT, SKIPPED }

/** 下一個停靠點（畫面上方的提示與底部欄用） */
data class NextStop(
    /** 第幾個停靠點，從 0 起 */
    val index: Int,
    val name: String,
    val position: LatLon,
    /** 沿導航路線還有幾公尺；沒有導航路線時為 null */
    val distanceM: Double?,
    /** 已經到了（停在這裡） */
    val arrived: Boolean,
)

/**
 * 停靠點規則：離停靠點 [ARRIVE_M] 公尺內算到了，之後離開 [LEAVE_M] 公尺算騎走、接著導航下一站；
 * 沒停下來、沿路線騎過停靠點 [SKIP_M] 公尺就當作跳過。
 */
object NavStops {
    const val MAX = 3
    const val ARRIVE_M = 60.0
    const val LEAVE_M = 150.0
    const val SKIP_M = 300.0

    /** 每個還沒到的停靠點預估停留幾分鐘，算進抵達時間 */
    const val DWELL_MINUTES = 5.0

    /**
     * 依目前位置更新進度。[here] 目前位置；[passedStopM] 沿導航路線已經騎過下一個停靠點幾公尺（還沒到為負數，沒有導航路線為 null）。
     */
    fun advance(stops: List<LatLon>, progress: StopProgress, here: LatLon, passedStopM: Double?): Pair<StopProgress, StopEvent?> {
        val next = stops.getOrNull(progress.done) ?: return progress to null
        val d = Geo.distanceM(here, next)
        return when {
            progress.atStop && d > LEAVE_M -> StopProgress(progress.done + 1) to StopEvent.LEFT
            progress.atStop -> progress to null
            d <= ARRIVE_M -> progress.copy(atStop = true) to StopEvent.ARRIVED
            passedStopM != null && passedStopM > SKIP_M -> StopProgress(progress.done + 1) to StopEvent.SKIPPED
            else -> progress to null
        }
    }

    /** 導航路線上第 [k] 個停靠點離起點幾公尺；路線是從第 [base] 個停靠點起規劃的 */
    fun stopAlongM(route: NavRoute, base: Int, k: Int): Double? {
        val i = route.stopIndices.getOrNull(k - base) ?: return null
        return route.cumulativeM.getOrNull(i)
    }

    /** 還沒到的停靠點要多停的分鐘 */
    fun dwellMinutes(total: Int, progress: StopProgress): Double =
        (total - progress.done - if (progress.atStop) 1 else 0).coerceAtLeast(0) * DWELL_MINUTES

    /** 「1.2 公里」「350 公尺」 */
    fun distanceText(m: Double): String =
        if (m >= 1000) "%.1f 公里".format(Locale.US, m / 1000) else "${(m / 10).toInt() * 10} 公尺"

    /** 停靠點清單改成 [via]（新增、刪除或改順序）；最多 [MAX] 個 */
    fun limit(via: List<City>): List<City> = via.take(MAX)
}

/** 導航中加停靠點或換目的地前的預覽：新路線、多花多少時間與距離 */
data class StopPreview(
    val place: City,
    val asDestination: Boolean,
    val path: List<LatLon>,
    /** 套用後的停靠點與終點 */
    val via: List<City>,
    val to: City,
    /** 新路線從目前位置到終點（含停靠點停留） */
    val totalMinutes: Double,
    val totalKm: Double,
    /** 比原本的路線多花幾分鐘、多騎幾公里；原本的路線查不到時為 null */
    val extraMinutes: Double?,
    val extraKm: Double?,
)

object StopPlanner {
    /** 套用後的停靠點與終點：停靠點加在最前面（先去這裡），或改成新的終點（保留還沒到的停靠點）；停靠點已滿時為 null */
    fun plan(remaining: List<City>, to: City, place: City, asDestination: Boolean): Pair<List<City>, City>? = when {
        asDestination -> remaining to place
        remaining.size >= NavStops.MAX -> null
        else -> (listOf(place) + remaining) to to
    }

    private fun pos(c: City) = LatLon(c.latitude, c.longitude)

    /** 新舊路線都從目前位置查（Valhalla），差多少才準；查不到新路線時回傳錯誤說明 */
    suspend fun preview(
        here: LatLon,
        heading: Float?,
        mode: TravelMode,
        remaining: List<City>,
        to: City,
        place: City,
        asDestination: Boolean,
    ): Result<StopPreview> = kotlinx.coroutines.coroutineScope {
        val (via, newTo) = plan(remaining, to, place, asDestination)
            ?: return@coroutineScope Result.failure(IllegalStateException("最多 ${NavStops.MAX} 個停靠點，先到過一個再加"))
        val old = async { Valhalla.route(here, pos(to), mode, remaining.map(::pos), heading) }
        val fresh = Valhalla.route(here, pos(newTo), mode, via.map(::pos), heading)
            ?: return@coroutineScope Result.failure(java.io.IOException("查不到到「${place.displayName}」的路線，請稍後再試"))
        val before = old.await()
        val total = fresh.durationMinutes + via.size * NavStops.DWELL_MINUTES
        Result.success(
            StopPreview(
                place = place,
                asDestination = asDestination,
                path = fresh.points,
                via = via,
                to = newTo,
                totalMinutes = total,
                totalKm = fresh.distanceKm,
                extraMinutes = before?.let { total - (it.durationMinutes + remaining.size * NavStops.DWELL_MINUTES) },
                extraKm = before?.let { fresh.distanceKm - it.distanceKm },
            ),
        )
    }
}
