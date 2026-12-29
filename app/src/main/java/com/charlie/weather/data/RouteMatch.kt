package com.charlie.weather.data

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sqrt

/** 比較查天氣用的路線和導航路線是不是同一條路 */
object RouteMatch {
    /** 導航路線上的點離天氣路線超過這麼遠（公尺）就算走不同的路 */
    const val APART_M = 1_500.0

    /** 全長差超過這個比例也算不同 */
    const val LENGTH_RATIO = 0.08

    /** 導航路線每隔多遠（公尺）檢查一次 */
    private const val STEP_M = 1_000.0

    fun differs(weather: RoutePath, nav: NavRoute): Boolean {
        if (weather.points.size < 2 || nav.points.size < 2) return weather.points.size < 2 && nav.points.size >= 2
        if (weather.approximate) return true
        // 導航是從目前位置重新規劃時只有後半段：只比對長度不準，改看每個點離天氣路線多遠
        val navKm = nav.lengthM / 1000
        val sameStart = Geo.distanceM(weather.points.first(), nav.points.first()) < APART_M
        if (sameStart && weather.distanceKm > 0 && abs(navKm - weather.distanceKm) / weather.distanceKm > LENGTH_RATIO) return true
        var next = 0.0
        val cum = nav.cumulativeM
        for (i in nav.points.indices) {
            if (cum[i] < next && i != nav.points.lastIndex) continue
            next = cum[i] + STEP_M
            if (distanceToM(weather.points, nav.points[i]) > APART_M) return true
        }
        return false
    }

    /** 點到折線的最短距離（公尺，平面近似） */
    fun distanceToM(line: List<LatLon>, p: LatLon): Double {
        val kx = 111_320.0 * cos(Math.toRadians(p.latitude))
        val ky = 110_570.0
        var best = Double.MAX_VALUE
        for (i in 1 until line.size) {
            val ax = (line[i - 1].longitude - p.longitude) * kx
            val ay = (line[i - 1].latitude - p.latitude) * ky
            val dx = (line[i].longitude - line[i - 1].longitude) * kx
            val dy = (line[i].latitude - line[i - 1].latitude) * ky
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0.0) 0.0 else ((-ax * dx - ay * dy) / len2).coerceIn(0.0, 1.0)
            val x = ax + t * dx
            val y = ay + t * dy
            best = minOf(best, sqrt(x * x + y * y))
        }
        return best
    }
}
