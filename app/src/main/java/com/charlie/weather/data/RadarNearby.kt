package com.charlie.weather.data

import java.util.Locale
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** 沒有路線時，用雷達說附近哪裡有雨 */
data class NearbyRain(val title: String, val detail: String)

object RadarNearby {
    /** 往外看多遠（公里） */
    const val RANGE_KM = 15.0

    /** 每隔多遠看一點（公里），約一格雷達 */
    private const val STEP_KM = 1.4

    /** 「雨較大」：至少這麼多雨，而且比這裡多一倍以上 */
    private const val HEAVIER_MM = 5.0

    /** 地圖從多少雨量開始上色（見 nowcastArgb） */
    private const val DRAWN_MM = 0.1

    private val DIRECTIONS = listOf("北", "東北", "東", "東南", "南", "西南", "西", "西北")

    private data class Spot(val direction: String, val km: Double, val mm: Double)

    /**
     * 正在下雨時說往哪個方向最快離開雨區、哪邊雨更大；沒下雨時說最近的雨在哪裡。
     * 雷達資料是未來 1 小時的累積雨量，看不出雨往哪裡移動，所以不說。不在雷達範圍內時為 null。
     */
    fun of(radar: RainNowcast, here: LatLon): NearbyRain? {
        // 和天氣小卡用同一種算法（含相鄰一格），兩邊才不會一個說下雨、一個說沒雨
        val mmHere = radar.at(here.latitude, here.longitude) ?: return null
        val rays = DIRECTIONS.mapIndexed { k, name ->
            val angle = Math.toRadians(k * 45.0)
            generateSequence(STEP_KM) { it + STEP_KM }.takeWhile { it <= RANGE_KM }.mapNotNull { km ->
                val lat = here.latitude + km * cos(angle) / 110.57
                val lon = here.longitude + km * sin(angle) / (111.32 * cos(Math.toRadians(here.latitude)))
                radar.at(lat, lon, radius = 0)?.let { Spot(name, km, it) }
            }.toList()
        }
        val range = RANGE_KM.roundToInt()
        val note = "雷達預估未來 1 小時"
        if (mmHere < RainNowcast.WET_MM) {
            val rain = rays.flatten().filter { it.mm >= RainNowcast.WET_MM }.minByOrNull { it.km }
                ?: return NearbyRain(
                    if (rays.flatten().any { it.mm >= DRAWN_MM }) "附近 $range 公里只有零星小雨" else "附近 $range 公里沒有雨", note,
                )
            return NearbyRain("${rain.direction}邊約 ${km(rain)} 公里有雨", note)
        }
        // 連續三點（約 4 公里）都沒雨才算離開雨區；斜向走時同一格空隙會取到兩點
        fun leaving(mm: Double) = rays.mapNotNull { ray ->
            ray.windowed(3).firstOrNull { w -> w.all { it.mm < mm } }?.first()
        }.minByOrNull { it.km }
        // 「沒有雨」要和地圖一致：地圖上還有淡藍色就只能說雨變小
        val dry = leaving(DRAWN_MM)
        val lighter = if (dry == null) leaving(RainNowcast.WET_MM) else null
        val heavier = rays.flatten().filter { it.mm >= HEAVIER_MM && it.mm >= mmHere * 2 }.minByOrNull { it.km }
        return NearbyRain(
            when {
                dry != null -> "往${dry.direction}約 ${km(dry)} 公里沒有雨"
                lighter != null -> "往${lighter.direction}約 ${km(lighter)} 公里雨變小"
                else -> "附近 $range 公里都在下雨"
            },
            listOfNotNull(heavier?.let { "${it.direction}邊約 ${km(it)} 公里雨較大" }, note).joinToString("\n"),
        )
    }

    private fun km(spot: Spot) = "%.0f".format(Locale.US, spot.km)
}
