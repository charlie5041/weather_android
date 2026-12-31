package com.charlie.weather.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.cos
import kotlin.math.sqrt

/** 轉彎指示的方向（決定卡片上畫哪個箭頭、說什麼） */
enum class TurnKind {
    DEPART, STRAIGHT, SLIGHT_RIGHT, RIGHT, SHARP_RIGHT, UTURN, SHARP_LEFT, LEFT, SLIGHT_LEFT,
    KEEP_RIGHT, KEEP_LEFT, MERGE, ROUNDABOUT, ARRIVE,
}

/** 一個轉彎（或出發、抵達）：從路線第 [beginIndex] 個點開始 */
data class Maneuver(
    val kind: TurnKind,
    /** 轉進去的路名；沒有名字的小路是空的 */
    val street: String,
    /** 路牌上的「往 板橋」；沒有時為 null */
    val toward: String?,
    val beginIndex: Int,
    /** 圓環第幾個出口 */
    val exitCount: Int = 0,
    /** 從這裡走到下一個轉彎預估幾分鐘；沒有資料時為 0 */
    val minutes: Double = 0.0,
)

/** 導航用的路線：路線點、每個點從起點算起的距離與轉彎 */
data class NavRoute(
    val points: List<LatLon>,
    val maneuvers: List<Maneuver>,
    val distanceKm: Double,
    val durationMinutes: Double,
    val mode: TravelMode,
    /** 每個停靠點在 [points] 的第幾個點（依順序）；沒有停靠點時是空的 */
    val stopIndices: List<Int> = emptyList(),
) {
    /** 每個點離起點多少公尺 */
    val cumulativeM: DoubleArray = DoubleArray(points.size).also { cum ->
        for (i in 1 until points.size) cum[i] = cum[i - 1] + Geo.distanceM(points[i - 1], points[i])
    }
    val lengthM: Double get() = cumulativeM.lastOrNull() ?: 0.0

    /** 離起點 [alongM] 公尺處，規劃路線時預估的車速；沒有資料時用整條路線的平均 */
    fun plannedKmh(alongM: Double): Double? {
        val i = maneuvers.indexOfLast { cumulativeM[it.beginIndex.coerceIn(cumulativeM.indices)] <= alongM }
        maneuvers.getOrNull(i)?.takeIf { it.minutes > 0 }?.let { m ->
            val from = cumulativeM[m.beginIndex.coerceIn(cumulativeM.indices)]
            val to = maneuvers.getOrNull(i + 1)?.let { cumulativeM[it.beginIndex.coerceIn(cumulativeM.indices)] } ?: lengthM
            if (to > from) return (to - from) / 1000 / (m.minutes / 60)
        }
        return if (durationMinutes > 0 && lengthM > 0) lengthM / 1000 / (durationMinutes / 60) else null
    }
}

object Geo {
    /** 短距離用的平面近似（公尺），台灣範圍內誤差很小 */
    fun distanceM(a: LatLon, b: LatLon): Double {
        val kx = 111_320.0 * cos(Math.toRadians((a.latitude + b.latitude) / 2))
        val dx = (b.longitude - a.longitude) * kx
        val dy = (b.latitude - a.latitude) * 110_570.0
        return sqrt(dx * dx + dy * dy)
    }

    fun lengthM(path: List<LatLon>): Double = path.zipWithNext { a, b -> distanceM(a, b) }.sum()

    /** 路線從起點算起的前 [meters] 公尺 */
    fun firstPart(path: List<LatLon>, meters: Double): List<LatLon> {
        if (path.size < 2 || meters <= 0) return emptyList()
        val out = mutableListOf(path.first())
        var left = meters
        for (i in 1 until path.size) {
            val a = path[i - 1]
            val b = path[i]
            val d = distanceM(a, b)
            if (d > left) {
                val f = left / d
                out += LatLon(a.latitude + (b.latitude - a.latitude) * f, a.longitude + (b.longitude - a.longitude) * f)
                return out
            }
            out += b
            left -= d
        }
        return out
    }
}

/**
 * 轉彎指示的路線：FOSSGIS 的公用 Valhalla 服務（OpenStreetMap 官網「路線」用的同一台，免金鑰），
 * 依交通方式選汽車、機車、腳踏車或步行的路網。之後量大時改自架或 Stadia Maps，只要換 [BASE_URL]。
 */
object Valhalla {
    private const val BASE_URL = "https://valhalla1.openstreetmap.de/route"

    fun costing(mode: TravelMode): String = when (mode) {
        TravelMode.CAR -> "auto"
        TravelMode.SCOOTER -> "motor_scooter"
        TravelMode.BIKE -> "bicycle"
        TravelMode.WALK -> "pedestrian"
    }

    fun request(from: LatLon, to: LatLon, mode: TravelMode, via: List<LatLon> = emptyList(), heading: Float? = null): String {
        val locations = JSONArray()
        (listOf(from) + via + to).forEachIndexed { i, p ->
            locations.put(
                JSONObject().put("lat", p.latitude).put("lon", p.longitude).apply {
                    // 起點帶行進方向，改道時不會叫人先迴轉
                    if (i == 0 && heading != null) put("heading", heading.toDouble()).put("heading_tolerance", 60)
                    // 停靠點要停下來（break）：可以在那裡迴轉，各段之間分開算
                    if (i in 1..via.size) put("type", "break")
                },
            )
        }
        return JSONObject()
            .put("locations", locations)
            .put("costing", costing(mode))
            .put("units", "kilometers")
            .put("directions_options", JSONObject().put("units", "kilometers"))
            .toString()
    }

    suspend fun route(from: LatLon, to: LatLon, mode: TravelMode, via: List<LatLon> = emptyList(), heading: Float? = null): NavRoute? =
        try {
            parse(post(request(from, to, mode, via, heading)), mode)
        } catch (e: IOException) {
            null
        } catch (e: org.json.JSONException) {
            null
        }

    fun parse(json: String, mode: TravelMode): NavRoute? {
        val trip = JSONObject(json).optJSONObject("trip") ?: return null
        if (trip.optInt("status", 0) != 0) return null
        val legs = trip.optJSONArray("legs") ?: return null
        val points = mutableListOf<LatLon>()
        val maneuvers = mutableListOf<Maneuver>()
        val stopIndices = mutableListOf<Int>()
        for (l in 0 until legs.length()) {
            val leg = legs.optJSONObject(l) ?: continue
            val offset = points.size
            points += decodePolyline(leg.optString("shape"), 6)
            if (l < legs.length() - 1 && points.isNotEmpty()) stopIndices += points.size - 1
            val list = leg.optJSONArray("maneuvers") ?: continue
            for (m in 0 until list.length()) {
                val item = list.optJSONObject(m) ?: continue
                val kind = kind(item.optInt("type"))
                // 中途點的「抵達」和下一段的「出發」不用唸
                if (l < legs.length() - 1 && kind == TurnKind.ARRIVE) continue
                if (l > 0 && kind == TurnKind.DEPART) continue
                maneuvers += Maneuver(
                    kind = kind,
                    street = street(item.optJSONArray("street_names")),
                    toward = toward(item),
                    beginIndex = offset + item.optInt("begin_shape_index"),
                    exitCount = item.optInt("roundabout_exit_count"),
                    minutes = item.optDouble("time", 0.0) / 60,
                )
            }
        }
        if (points.size < 2) return null
        val summary = trip.optJSONObject("summary")
        return NavRoute(points, maneuvers, summary?.optDouble("length", 0.0) ?: 0.0, (summary?.optDouble("time", 0.0) ?: 0.0) / 60, mode, stopIndices)
    }

    /** 路名：同一條路可能同時列出公路編號（只有「5」）和名字，優先用名字；只有編號時寫成「5 號公路」 */
    fun street(names: JSONArray?): String {
        val all = (0 until (names?.length() ?: 0)).map { names!!.optString(it).trim() }.filter { it.isNotEmpty() }
        val name = all.firstOrNull { !it.matches(ROAD_NUMBER) }
        return name ?: all.firstOrNull()?.let { "$it 號公路" }.orEmpty()
    }

    /** 公路編號，例：5、1甲、106乙 */
    private val ROAD_NUMBER = Regex("""\d+[甲乙丙丁戊己庚辛線]*""")

    private fun toward(item: JSONObject): String? {
        val sign = item.optJSONObject("sign") ?: return null
        val elements = sign.optJSONArray("exit_toward_elements") ?: sign.optJSONArray("exit_branch_elements") ?: return null
        return elements.optJSONObject(0)?.optString("text")?.takeIf { it.isNotBlank() }
    }

    /** Valhalla 的 maneuver type 編號 */
    fun kind(type: Int): TurnKind = when (type) {
        1, 2, 3 -> TurnKind.DEPART
        4, 5, 6 -> TurnKind.ARRIVE
        9 -> TurnKind.SLIGHT_RIGHT
        10 -> TurnKind.RIGHT
        11 -> TurnKind.SHARP_RIGHT
        12, 13 -> TurnKind.UTURN
        14 -> TurnKind.SHARP_LEFT
        15 -> TurnKind.LEFT
        16 -> TurnKind.SLIGHT_LEFT
        18, 20, 23, 37 -> TurnKind.KEEP_RIGHT
        19, 21, 24, 38 -> TurnKind.KEEP_LEFT
        25 -> TurnKind.MERGE
        26, 27 -> TurnKind.ROUNDABOUT
        else -> TurnKind.STRAIGHT
    }

    /** Google 編碼折線（Valhalla 用 6 位小數） */
    fun decodePolyline(encoded: String, precision: Int = 6): List<LatLon> {
        val factor = Math.pow(10.0, precision.toDouble())
        val out = mutableListOf<LatLon>()
        var index = 0
        var lat = 0L
        var lon = 0L
        while (index < encoded.length) {
            for (axis in 0..1) {
                var shift = 0
                var result = 0L
                while (true) {
                    val b = encoded[index++].code - 63
                    result = result or ((b and 0x1f).toLong() shl shift)
                    shift += 5
                    if (b < 0x20) break
                }
                val delta = if (result and 1L != 0L) (result shr 1).inv() else result shr 1
                if (axis == 0) lat += delta else lon += delta
            }
            out += LatLon(lat / factor, lon / factor)
        }
        return out
    }

    private suspend fun post(body: String): String = withContext(Dispatchers.IO) {
        val conn = URL(BASE_URL).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 20_000
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("User-Agent", "MyWeatherAndroid/1.0 (github.com/charlie5041/weather_android)")
            conn.outputStream.use { it.write(body.toByteArray()) }
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
