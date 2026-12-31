package com.charlie.weather.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.ceil

/** 沿路找的地點種類：對應 OpenStreetMap 的標籤 */
enum class PlaceCategory(val label: String, val tags: List<String>) {
    FUEL("加油站", listOf("""["amenity"="fuel"]""")),
    CONVENIENCE("便利商店", listOf("""["shop"="convenience"]""")),
    PARKING("機車停車", listOf("""["amenity"="motorcycle_parking"]""", """["amenity"="parking"]["motorcycle"="yes"]""")),
    TOILETS("廁所", listOf("""["amenity"="toilets"]""")),
    CHARGING("充電／換電", listOf("""["amenity"="charging_station"]""", """["amenity"="battery_swap"]""")),
}

/** 沿路找到的一個地點 */
data class RoutePlace(
    val name: String,
    val position: LatLon,
    /** 沿導航路線在前方幾公尺 */
    val aheadM: Double,
    /** 離路線幾公尺 */
    val offRouteM: Double,
    /** 在行進方向的右邊 */
    val rightSide: Boolean,
) {
    /** 粗估繞過去再回到路線多花幾分鐘（來回離路線的距離，市區約 20 公里／時）；實際以預覽時重新規劃的路線為準 */
    val detourMinutes: Int get() = ceil(2 * offRouteM * 60 / (DETOUR_KMH * 1000)).toInt().coerceAtLeast(1)

    val detail: String
        get() = "前方 ${NavStops.distanceText(aheadM)}・" +
            if (offRouteM <= ON_ROAD_M) (if (rightSide) "路右側" else "路左側") else "離路線 ${NavStops.distanceText(offRouteM)}"

    companion object {
        const val DETOUR_KMH = 20.0
        /** 離路線這麼近算在路邊 */
        const val ON_ROAD_M = 60.0
    }
}

/**
 * 沿路找加油站、便利商店等：查 OpenStreetMap 的 Overpass API（免金鑰，和導航地圖同一份資料，
 * Google Places 依條款不能放在非 Google 的地圖上）。只找前方 [AHEAD_M] 公尺內、離路線 [RADIUS_M] 公尺內的地點。
 */
object RoutePlaces {
    private const val BASE_URL = "https://overpass-api.de/api/interpreter"
    const val RADIUS_M = 1000
    const val AHEAD_M = 30_000.0
    private const val MAX_RESULTS = 8
    private const val MAX_QUERY_POINTS = 40

    /** 前方路段取樣成查詢用的折線（最多 [MAX_QUERY_POINTS] 個點） */
    fun queryLine(route: NavRoute, fromM: Double, aheadM: Double = AHEAD_M): List<LatLon> {
        val cum = route.cumulativeM
        val inRange = route.points.indices.filter { cum[it] >= fromM && cum[it] <= fromM + aheadM }
        if (inRange.isEmpty()) return emptyList()
        val step = maxOf(1, (inRange.size + MAX_QUERY_POINTS - 1) / MAX_QUERY_POINTS)
        val picked = inRange.filterIndexed { i, _ -> i % step == 0 }.toMutableList()
        if (picked.last() != inRange.last()) picked += inRange.last()
        return picked.map { route.points[it] }
    }

    fun query(line: List<LatLon>, category: PlaceCategory): String {
        val coords = line.joinToString(",") { "%.5f,%.5f".format(java.util.Locale.US, it.latitude, it.longitude) }
        val parts = category.tags.joinToString("") { tag -> "nwr$tag(around:$RADIUS_M,$coords);" }
        return "[out:json][timeout:20];($parts);out center 80;"
    }

    /** Overpass 回傳的地點：名稱（沒有時用品牌、再沒有用種類）與座標（路線的面用中心點） */
    fun parse(json: String, category: PlaceCategory): List<Pair<String, LatLon>> {
        val elements = JSONObject(json).optJSONArray("elements") ?: return emptyList()
        return (0 until elements.length()).mapNotNull { i ->
            val e = elements.optJSONObject(i) ?: return@mapNotNull null
            val center = e.optJSONObject("center")
            val lat = if (e.has("lat")) e.optDouble("lat") else center?.optDouble("lat") ?: return@mapNotNull null
            val lon = if (e.has("lon")) e.optDouble("lon") else center?.optDouble("lon") ?: return@mapNotNull null
            if (lat.isNaN() || lon.isNaN()) return@mapNotNull null
            val tags = e.optJSONObject("tags")
            val name = listOf("name:zh", "name", "brand:zh", "brand", "operator")
                .firstNotNullOfOrNull { k -> tags?.optString(k)?.trim()?.takeIf { it.isNotEmpty() } }
                ?: category.label
            name to LatLon(lat, lon)
        }
    }

    /** 放到導航路線上：只留前方、離路線夠近的，依前方距離排序，同名又很近的只留一個 */
    fun along(found: List<Pair<String, LatLon>>, route: NavRoute, hereAlongM: Double): List<RoutePlace> {
        val places = found.mapNotNull { (name, p) ->
            val at = NavGuide.locate(route, p)
            val ahead = at.alongM - hereAlongM
            if (ahead < MIN_AHEAD_M || at.offRouteM > RADIUS_M) return@mapNotNull null
            RoutePlace(name, p, ahead, at.offRouteM, rightSide(route, at.alongM, p))
        }.sortedBy { it.aheadM }
        val out = mutableListOf<RoutePlace>()
        for (p in places) {
            if (out.any { it.name == p.name && Geo.distanceM(it.position, p.position) < 150 }) continue
            out += p
            if (out.size >= MAX_RESULTS) break
        }
        return out
    }

    /** 已經在旁邊的不列（來不及轉進去） */
    private const val MIN_AHEAD_M = 50.0

    /** 地點在路線行進方向的右邊嗎（外積的正負） */
    fun rightSide(route: NavRoute, alongM: Double, p: LatLon): Boolean {
        val cum = route.cumulativeM
        val i = cum.indexOfFirst { it >= alongM }.let { if (it <= 0) 1 else it }.coerceAtMost(route.points.size - 1)
        val a = route.points[i - 1]
        val b = route.points[i]
        val dx = b.longitude - a.longitude
        val dy = b.latitude - a.latitude
        val px = p.longitude - a.longitude
        val py = p.latitude - a.latitude
        return dx * py - dy * px < 0
    }

    suspend fun search(route: NavRoute, hereAlongM: Double, category: PlaceCategory): List<RoutePlace> {
        val line = queryLine(route, hereAlongM)
        if (line.size < 2) return emptyList()
        val found = parse(post(query(line, category)), category)
        return withContext(Dispatchers.Default) { along(found, route, hereAlongM) }
    }

    private suspend fun post(query: String): String = withContext(Dispatchers.IO) {
        val conn = URL(BASE_URL).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 25_000
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            conn.setRequestProperty("User-Agent", "MyWeatherAndroid/1.0 (github.com/charlie5041/weather_android)")
            conn.outputStream.use { it.write(("data=" + URLEncoder.encode(query, "UTF-8")).toByteArray()) }
            val code = conn.responseCode
            if (code == 429) throw IOException("查詢太頻繁，請稍後再試")
            if (code !in 200..299) throw IOException("HTTP $code")
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
