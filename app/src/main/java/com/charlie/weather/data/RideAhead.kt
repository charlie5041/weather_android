package com.charlie.weather.data

import java.time.LocalDateTime
import java.util.Locale

/** 「沿路前方」清單的一項 */
enum class AheadKind { CAMERA, RAIN, WET_ROAD, ARRIVE }

data class AheadItem(
    val kind: AheadKind,
    /** 離目前位置幾公里（沿路線） */
    val km: Double,
    val title: String,
    val detail: String? = null,
)

/**
 * 有路線時「沿路前方」的清單（測速照相、開始下雨、路面濕滑、抵達，依距離排序），
 * 以及地圖上要畫雨的路段。都只看還沒經過的部分。
 */
object RideAhead {
    /** 清單最多幾項（抵達一定在最後） */
    const val MAX_ITEMS = 4

    /** [forecast] 是整條路線（沒篩掉已經過的點）的預報，取樣點順序要和 data.weathers 一致 */
    fun items(
        forecast: RouteForecast,
        fraction: Double,
        cameras: List<RouteCamera>,
        now: LocalDateTime,
    ): List<AheadItem> {
        val data = forecast.data
        val here = data.path.distanceKm * fraction
        val remaining = (data.path.distanceKm - here).coerceAtLeast(0.0)
        val list = mutableListOf<AheadItem>()
        val ahead = forecast.stops.withIndex().filter { it.value.point.fraction >= fraction - 1e-9 }
        cameras.filter { it.distanceKm >= here - 0.02 }.sortedBy { it.distanceKm }.take(2).forEach { c ->
            list += AheadItem(
                AheadKind.CAMERA,
                (c.distanceKm - here).coerceAtLeast(0.0),
                "測速照相",
                c.camera.limit?.let { "速限 $it" },
            )
        }
        ahead.firstOrNull { it.value.wet }?.value?.let { stop ->
            val heavy = stop.rainLevel == RainLevel.HEAVY
            val km = (stop.point.distanceKm - here).coerceAtLeast(0.0)
            list += AheadItem(
                AheadKind.RAIN,
                km,
                when {
                    km < 0.1 -> if (heavy) "正在下大雨" else "正在下雨"
                    heavy -> "開始下大雨"
                    else -> "開始下雨"
                },
                listOfNotNull(stop.place, "約 %02d:%02d".format(Locale.US, stop.eta.hour, stop.eta.minute)).joinToString(" · "),
            )
        }
        // 路面濕滑：還沒在下雨、但剛下過雨的第一個點（只提醒機車與腳踏車）
        if (data.mode == TravelMode.SCOOTER || data.mode == TravelMode.BIKE) {
            ahead.firstOrNull { (i, stop) -> !stop.wet && RideComfort.recentRainMm(data.weathers.getOrNull(i), stop.eta, now) != null }
                ?.value?.let { stop ->
                    list += AheadItem(
                        AheadKind.WET_ROAD,
                        (stop.point.distanceKm - here).coerceAtLeast(0.0),
                        "路面濕滑",
                        listOfNotNull(stop.place, "剛下過雨").joinToString(" · "),
                    )
                }
        }
        val arrival = now.plusSeconds((data.path.durationMinutes * 60 * (1 - fraction)).toLong())
        val others = list.filter { it.km < remaining }.sortedBy { it.km }.take(MAX_ITEMS - 1)
        return others + AheadItem(
            AheadKind.ARRIVE,
            remaining,
            "抵達${data.to.displayName}",
            "約 %02d:%02d".format(Locale.US, arrival.hour, arrival.minute),
        )
    }

    /** 地圖上要畫雨的路段：連續會下雨的取樣點（只有一點時也算一段） */
    fun rainZones(forecast: RouteForecast, fraction: Double): List<List<LatLon>> {
        val zones = mutableListOf<List<LatLon>>()
        var current = mutableListOf<LatLon>()
        forecast.stops.filter { it.point.fraction >= fraction - 1e-9 }.forEach { stop ->
            if (stop.wet) {
                current += stop.point.position
            } else if (current.isNotEmpty()) {
                zones += current
                current = mutableListOf()
            }
        }
        if (current.isNotEmpty()) zones += current
        return zones
    }

    /** 清單上的距離：1 公里內用公尺（取到 10 公尺），以上用公里 */
    fun distanceLabel(km: Double): String = when {
        km < 0.05 -> "現在"
        km < 1.0 -> "${((km * 1000) / 10).toInt() * 10} 公尺"
        else -> "%.1f 公里".format(Locale.US, km)
    }
}
