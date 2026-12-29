package com.charlie.weather.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Duration
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToLong

/**
 * 交通方式：決定用哪種 OSM 路網規劃路線。[fallbackKmh] 是市區含紅綠燈與車流的平均時速，
 * 用在直線估計，也當作 OSM 行車時間的下限（OSM 依道路速限計算，沒有路況，市區常低估一半）。
 */
enum class TravelMode(val label: String, val profile: String, val fallbackKmh: Double, val rainGear: String?) {
    SCOOTER("機車", "routed-car", 25.0, "雨衣"),
    CAR("汽車", "routed-car", 22.0, null),
    BIKE("單車", "routed-bike", 13.0, "雨衣"),
    WALK("步行", "routed-foot", 4.5, "雨傘"),
}

data class LatLon(val latitude: Double, val longitude: Double)

/** 路線與行車時間的來源 */
enum class RouteSource {
    /** Google 地圖，含路況 */
    GOOGLE,

    /** OpenStreetMap 路網，不含路況 */
    OSM,

    /** 路線服務無法使用，以直線距離估計 */
    ESTIMATE,
}

/** 規劃好的路線。 */
data class RoutePath(
    val points: List<LatLon>,
    val distanceKm: Double,
    val durationMinutes: Double,
    val source: RouteSource = RouteSource.OSM,
    /** 主要道路（Google 才有），用來分辨替代路線 */
    val description: String? = null,
    /** 各段的路名（用來分辨橋上、橋下的測速照相）；直線估計時沒有 */
    val roads: List<RoadSpan> = emptyList(),
) {
    val approximate: Boolean get() = source == RouteSource.ESTIMATE
}

/** 路線上取樣的一個點；[fraction] 是從起點算起佔全程的比例（0–1）。 */
data class RoutePoint(val position: LatLon, val fraction: Double, val distanceKm: Double)

/** 查詢一次路線的結果：取樣點與各點的天氣（某點查詢失敗時為 null）。改出發時間只需重新計算，不必重抓。 */
data class RouteData(
    val from: City,
    val to: City,
    val mode: TravelMode,
    val path: RoutePath,
    val points: List<RoutePoint>,
    val weathers: List<Weather?>,
    /** 途經點（從 Google 地圖分享的路線才有） */
    val via: List<City> = emptyList(),
    /** 雷達短時預報（1 小時內出發時才有），用在 1 小時內會經過的點 */
    val nowcast: RainNowcast? = null,
    /** 路線附近的即時道路事件（有 TDX 金鑰時才有） */
    val roadEvents: List<RoadEvent> = emptyList(),
    /** 路線會經過的固定式測速照相（設定開啟時才有），依經過順序 */
    val cameras: List<RouteCamera> = emptyList(),
    /** 有查測速照相（設定開啟，機車或汽車） */
    val camerasChecked: Boolean = false,
    /** 設定開啟了測速照相提醒，但資料下載失敗、也沒有舊資料 */
    val camerasUnavailable: Boolean = false,
    /** 各點天氣的來源，與 [weathers] 對齊（舊資料可能是空的） */
    val weatherSources: List<WeatherSource?> = emptyList(),
)

/** 路線上一個點的天氣是從哪裡查的 */
enum class WeatherSource {
    /** Open-Meteo（國外，或沒開氣象署資料） */
    OPEN_METEO,
    /** Open-Meteo 再以氣象署鄉鎮預報、測站覆蓋 */
    OPEN_METEO_CWA,
    /** Open-Meteo 查不到（例如額度用完），只用氣象署鄉鎮預報 */
    CWA_ONLY,
}

/** 路線結果最後一行：天氣資料從哪裡查的；Open-Meteo 查不到改用氣象署時也說一聲 */
fun weatherSourceNote(sources: List<WeatherSource?>): String? {
    val known = sources.filterNotNull()
    if (known.isEmpty()) return null
    val names = buildList {
        if (known.any { it != WeatherSource.CWA_ONLY }) add("Open-Meteo")
        if (known.any { it != WeatherSource.OPEN_METEO }) add("中央氣象署")
    }
    val fallback = known.count { it == WeatherSource.CWA_ONLY }
    val missing = sources.size - known.size
    return buildString {
        append("天氣資料：").append(names.joinToString("、"))
        if (fallback > 0) append("（Open-Meteo 暫時查不到，${sources.size} 個點中有 $fallback 個只用氣象署鄉鎮預報）")
        if (missing > 0) append("。${missing} 個點查不到天氣")
    }
}

/** 路線上一點在「經過時間」的天氣。 */
data class RouteStop(
    val point: RoutePoint,
    val eta: LocalDateTime,
    /** 氣象署鄉鎮名稱（例如「內湖區」）；台灣以外為 null */
    val place: String?,
    val hour: HourlyForecast?,
    /** 附近雨量站顯示現在正在下雨（只在即將經過的點才採用） */
    val rainingNow: Boolean,
    val county: String? = null,
    /** 這個縣市發布中的天氣特報 */
    val alerts: List<CwaAlert> = emptyList(),
    /** 雷達預估經過時那 1 小時的雨量（mm）；不在雷達預報的 1 小時內時為 null */
    val nowcastMm: Double? = null,
) {
    /** 1 小時內會經過的點以雷達為準（比鄉鎮逐時預報準），之後用逐時預報 */
    val wet: Boolean
        get() = rainingNow || nowcastMm?.let { it >= RainNowcast.WET_MM } ?: (hour?.let(Commute::isWet) == true)

    val probability: Int
        get() = when {
            rainingNow -> 100
            nowcastMm != null -> when {
                nowcastMm >= 2 -> 90
                nowcastMm >= RainNowcast.WET_MM -> 70
                nowcastMm >= 0.1 -> 40
                else -> 10
            }
            else -> hour?.precipitationProbability ?: 0
        }

    /** 經過時那 1 小時的雨量（mm），雷達優先；都沒有時為 null */
    val rainMm: Double? get() = nowcastMm ?: hour?.precipitation

    /** 真的是大雨（雨量或雷雨）；[rainLevel] 把雨量站測到的任何雨都算成 HEAVY，不能拿來說「大雨」 */
    val heavyRain: Boolean
        get() = wet && ((rainMm ?: 0.0) >= HEAVY_MM || (nowcastMm == null && (hour?.weatherCode ?: 0) in 95..99))

    /** 比目前位置的雨（[hereMm]）明顯大：變成大雨，或多一倍而且多 2 mm 以上 */
    fun heavierThan(hereMm: Double?): Boolean {
        if (!wet) return false
        val here = hereMm ?: 0.0
        val mm = rainMm ?: 0.0
        return (heavyRain && here < HEAVY_MM) || (mm >= here * 2 && mm >= here + 2)
    }

    val rainLevel: RainLevel get() = when {
        rainingNow || (nowcastMm ?: 0.0) >= 10 -> RainLevel.HEAVY
        nowcastMm == null && ((hour?.precipitation ?: 0.0) >= 10 || (hour?.weatherCode ?: 0) in 95..99) -> RainLevel.HEAVY
        wet -> RainLevel.WET
        hour == null && nowcastMm == null -> RainLevel.UNKNOWN
        probability >= 30 -> RainLevel.MAYBE
        else -> RainLevel.DRY
    }

    companion object {
        const val HEAVY_MM = 10.0
    }
}

/** 一個點的雨況分級；地圖、沿途清單與雨況時間軸共用。 */
enum class RainLevel { UNKNOWN, DRY, MAYBE, WET, HEAVY }

/**
 * 雨況時間軸的一段：行程時間的 [start, end)（0 是出發、1 是抵達）都是同一個雨況。
 * 經過時間與距離成正比，所以比例也就是路線上的位置。
 */
data class RainSpan(val start: Double, val end: Double, val level: RainLevel)

/** 結果最上方的大字結論，與一行補充說明。 */
data class RouteVerdict(val title: String, val detail: String)

/** 沿途除了雨以外要注意的事；文字在畫面上依使用者的單位組成。 */
sealed interface RouteHazard {
    /** 經過時仍生效的天氣特報，與會經過的發布縣市 */
    data class Alert(val title: String, val counties: List<String>) : RouteHazard

    /** 路線附近的道路事件（施工、事故、封閉…） */
    data class Road(val event: RoadEvent) : RouteHazard

    /** 沿途的測速照相：處數（含 [mobile] 處使用者回報的移動式）與固定式的速限範圍 */
    data class Cameras(val count: Int, val minLimit: Int?, val maxLimit: Int?, val mobile: Int = 0) : RouteHazard

    /** 開啟了測速照相提醒，但資料無法下載 */
    object CamerasUnavailable : RouteHazard

    /** 有查測速照相，沿途沒有（只在沿路天氣畫面顯示，讓使用者知道功能有在運作） */
    object NoCameras : RouteHazard

    /** 經過時沒在下雨，但前 3 小時內下過 [mm] 的雨，路面可能還濕；stop 是第一個這樣的點 */
    data class WetRoad(val mm: Double, val stop: RouteStop) : RouteHazard

    /** 沿途最大的陣風（km/h） */
    data class Wind(val gustKmh: Double, val stop: RouteStop) : RouteHazard

    /** 路上會日落；stop 是日落後經過的第一個點 */
    data class Sunset(val time: LocalDateTime, val stop: RouteStop) : RouteHazard

    /** 沿途最低的體感溫度；騎車時含車速造成的風寒 */
    data class Cold(val feelsLike: Double, val temperature: Double, val riding: Boolean, val stop: RouteStop) : RouteHazard

    /** 沿途最高的體感溫度 */
    data class Heat(val feelsLike: Double, val stop: RouteStop) : RouteHazard

    /** 沿途最高的紫外線指數 */
    data class Uv(val index: Double, val stop: RouteStop) : RouteHazard
}

/**
 * 出發時間比較條與路線卡片的一欄：在這個時間出發時，沿途會淋雨的時間、
 * 最高的降雨機率與最嚴重的雨況。
 */
data class DepartureOption(
    val departure: LocalDateTime,
    val risk: Int,
    val level: RainLevel,
    /** 經過「會下雨」路段的時間（分鐘），依雨況時間軸計算 */
    val wetMinutes: Int = 0,
    /** [wetMinutes] 佔整趟行程的比例（0–1） */
    val wetFraction: Double = 0.0,
)

/** 沿途清單的一行：連續經過同一個鄉鎮的點。 */
data class StopGroup(val stops: List<RouteStop>) {
    val first: RouteStop get() = stops.first()
    val last: RouteStop get() = stops.last()

    /** 降雨機率最高（同機率取較早）的點，代表這一段的天氣 */
    val worst: RouteStop get() = stops.maxWith(compareBy<RouteStop> { it.probability }.thenByDescending { it.eta })
}

data class RouteForecast(
    val data: RouteData,
    val departure: LocalDateTime,
    val stops: List<RouteStop>,
    /** 比目前出發時間更不容易淋到雨的出發時間；沒有更好的選擇時為 null */
    val betterDeparture: Pair<LocalDateTime, Int>? = null,
) {
    val arrival: LocalDateTime get() = departure.plusSeconds((data.path.durationMinutes * 60).roundToLong())
    val maxProbability: Int get() = stops.maxOfOrNull { it.probability } ?: 0
    val summary: String get() = RoutePlanner.summary(this)
    val verdict: RouteVerdict get() = RoutePlanner.verdict(this)
    val hazards: List<RouteHazard> get() = RoutePlanner.hazards(this)
}

/**
 * 路線規劃：有 Google 金鑰時用 Google 地圖（含路況）；否則或失敗時用 OpenStreetMap 路網
 * （FOSSGIS 的 OSRM 服務，免金鑰）；都失敗時以直線估計。
 */
object RouteApi {
    private const val BASE_URL = "https://routing.openstreetmap.de"

    suspend fun route(
        from: LatLon,
        to: LatLon,
        mode: TravelMode,
        departure: LocalDateTime? = null,
        google: GoogleRoutes? = null,
        via: List<LatLon> = emptyList(),
    ): RoutePath = routes(from, to, mode, departure, google, via).first()

    /**
     * 建議路線與（[alternatives] 時）最多兩條替代路線；第一條是建議路線，
     * 幾乎一樣的路線只留一條。至少會有一條（都失敗時是直線估計）。
     */
    suspend fun routes(
        from: LatLon,
        to: LatLon,
        mode: TravelMode,
        departure: LocalDateTime? = null,
        google: GoogleRoutes? = null,
        via: List<LatLon> = emptyList(),
        alternatives: Boolean = false,
    ): List<RoutePath> {
        google?.routes(from, to, mode, departure, via, alternatives)?.takeIf { it.isNotEmpty() }?.let { return distinct(it) }
        val osm = try {
            parseAll(get(url(from, to, mode, via, alternatives))).map { withCityPace(it, mode) }
        } catch (e: IOException) {
            emptyList()
        } catch (e: org.json.JSONException) {
            emptyList()
        }
        return distinct(osm).ifEmpty { listOf(straightLine(from, to, mode, via)) }
    }

    /** 距離與時間都相差不到 3% 的路線視為同一條；最多三條 */
    fun distinct(paths: List<RoutePath>): List<RoutePath> {
        fun close(a: Double, b: Double) = abs(a - b) <= 0.03 * maxOf(a, b, 0.001)
        val kept = mutableListOf<RoutePath>()
        paths.forEach { p ->
            if (kept.none { close(it.distanceKm, p.distanceKm) && close(it.durationMinutes, p.durationMinutes) }) kept += p
        }
        return kept.take(3)
    }

    fun url(from: LatLon, to: LatLon, mode: TravelMode, via: List<LatLon> = emptyList(), alternatives: Boolean = false): String {
        fun p(l: LatLon) = String.format(Locale.US, "%.5f,%.5f", l.longitude, l.latitude)
        val coords = (listOf(from) + via + to).joinToString(";", transform = ::p)
        val alt = if (alternatives && via.isEmpty()) "&alternatives=true" else ""
        return "$BASE_URL/${mode.profile}/route/v1/driving/$coords?overview=full&geometries=geojson&steps=true$alt"
    }

    /** 解析 OSRM 回應的第一條路線 */
    fun parse(json: String): RoutePath? = parseAll(json).firstOrNull()

    /** 解析 OSRM 回應的所有路線（座標為 [經度, 緯度]）。 */
    fun parseAll(json: String): List<RoutePath> {
        val root = JSONObject(json)
        if (root.optString("code") != "Ok") return emptyList()
        val routes = root.optJSONArray("routes") ?: return emptyList()
        return (0 until routes.length()).mapNotNull { i -> routes.optJSONObject(i)?.let(::parseRoute) }
    }

    private fun parseRoute(route: JSONObject): RoutePath? {
        val coords = route.optJSONObject("geometry")?.optJSONArray("coordinates") ?: return null
        val points = (0 until coords.length()).mapNotNull { i ->
            coords.optJSONArray(i)?.let { LatLon(it.getDouble(1), it.getDouble(0)) }
        }
        if (points.size < 2) return null
        // 每一段的距離與路名（例如「市民大道三段」「市民大道高架道路」）
        val steps = mutableListOf<Pair<Double, String>>()
        val legs = route.optJSONArray("legs")
        for (l in 0 until (legs?.length() ?: 0)) {
            val legSteps = legs?.optJSONObject(l)?.optJSONArray("steps") ?: continue
            for (s in 0 until legSteps.length()) {
                val step = legSteps.optJSONObject(s) ?: continue
                steps += step.optDouble("distance", 0.0) to step.optString("name")
            }
        }
        return RoutePath(
            points, route.optDouble("distance", 0.0) / 1000, route.optDouble("duration", 0.0) / 60,
            roads = RoadLevels.spans(steps),
        )
    }

    /** OSM 的行車時間不得少於以市區平均時速走完全程的時間。 */
    fun withCityPace(path: RoutePath, mode: TravelMode): RoutePath =
        path.copy(durationMinutes = maxOf(path.durationMinutes, path.distanceKm / mode.fallbackKmh * 60))

    /** 直線距離 × 1.3 估計實際道路距離。 */
    fun straightLine(from: LatLon, to: LatLon, mode: TravelMode, via: List<LatLon> = emptyList()): RoutePath {
        val points = listOf(from) + via + to
        val km = points.zipWithNext { a, b -> CwaParser.distanceKm(a.latitude, a.longitude, b.latitude, b.longitude) }.sum() * 1.3
        return RoutePath(points, km, km / mode.fallbackKmh * 60, RouteSource.ESTIMATE)
    }

    private suspend fun get(url: String): String = withContext(Dispatchers.IO) {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            // 服務的使用規範要求可辨識的 User-Agent
            conn.setRequestProperty("User-Agent", "MyWeatherAndroid/1.0 (github.com/charlie5041/weather_android)")
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}

object RoutePlanner {
    /** 預設取樣間距：氣象署鄉鎮預報與 Open-Meteo 網格約數公里，再密也沒有更多資訊 */
    const val STEP_KM = 3.0

    /** 設定裡可選的取樣間距（公里） */
    val STEP_OPTIONS = listOf(1, 2, 3, 5, 10)

    /** 一次最多查幾個點（一次 Open-Meteo 請求）；路線很長時間距會自動拉大 */
    const val MAX_POINTS = 50

    /** 沿路線約每 [stepKm] 公里取一點（含起點與終點），最多 [maxPoints] 點。 */
    fun sample(path: RoutePath, stepKm: Double = STEP_KM, maxPoints: Int = MAX_POINTS): List<RoutePoint> {
        val pts = path.points
        val cumulative = DoubleArray(pts.size)
        for (i in 1 until pts.size) {
            cumulative[i] = cumulative[i - 1] +
                CwaParser.distanceKm(pts[i - 1].latitude, pts[i - 1].longitude, pts[i].latitude, pts[i].longitude)
        }
        val total = cumulative.last()
        if (total <= 0.0) return listOf(RoutePoint(pts.first(), 0.0, 0.0))
        val segments = ceil(path.distanceKm.coerceAtLeast(total) / stepKm).toInt().coerceIn(1, maxPoints - 1)
        var seg = 0
        return (0..segments).map { k ->
            val fraction = k.toDouble() / segments
            val target = total * fraction
            while (seg < pts.size - 2 && cumulative[seg + 1] < target) seg++
            val a = pts[seg]
            val b = pts[seg + 1]
            val len = cumulative[seg + 1] - cumulative[seg]
            val t = if (len <= 0.0) 0.0 else ((target - cumulative[seg]) / len).coerceIn(0.0, 1.0)
            RoutePoint(
                LatLon(a.latitude + (b.latitude - a.latitude) * t, a.longitude + (b.longitude - a.longitude) * t),
                fraction,
                path.distanceKm * fraction,
            )
        }
    }

    /** 依出發時間算出各點的經過時間與當時天氣，並找出較不會淋雨的出發時間。 */
    fun evaluate(data: RouteData, departure: LocalDateTime, now: LocalDateTime = LocalDateTime.now()): RouteForecast {
        val stops = stopsAt(data, departure, now)
        val risk = risk(stops)
        // 往後 2 小時內每 30 分鐘試一次，降雨機率明顯較低才建議
        val better = if (risk < 40) null else (1..4)
            .map { departure.plusMinutes(30L * it) }
            .map { it to risk(stopsAt(data, it, now)) }
            .filter { (_, r) -> r <= risk - 20 }
            .minByOrNull { (_, r) -> r }
        return RouteForecast(data, departure, stops, better)
    }

    /**
     * 雨況時間軸：每個取樣點代表它到前後兩點中間的那一段，相鄰同一雨況的段合併。
     */
    fun timeline(stops: List<RouteStop>): List<RainSpan> {
        val spans = mutableListOf<RainSpan>()
        stops.forEachIndexed { i, stop ->
            val start = if (i == 0) 0.0 else (stops[i - 1].point.fraction + stop.point.fraction) / 2
            val end = if (i == stops.lastIndex) 1.0 else (stop.point.fraction + stops[i + 1].point.fraction) / 2
            val level = stop.rainLevel
            val prev = spans.lastOrNull()
            if (prev != null && prev.level == level) spans[spans.lastIndex] = prev.copy(end = end)
            else spans += RainSpan(start, end, level)
        }
        return spans
    }

    /**
     * 把相近的取樣點（同一個 [cellDeg] 度的格子，約 2 公里）合成一個預報地點：Open-Meteo 的模式格點
     * 本來就這麼粗，替代路線起終點附近的點也大多重疊。回傳要查的地點，以及每個取樣點對應第幾個地點。
     */
    fun forecastGroups(points: List<LatLon>, cellDeg: Double = 0.02): Pair<List<LatLon>, List<Int>> {
        val index = LinkedHashMap<Pair<Long, Long>, Int>()
        val reps = mutableListOf<LatLon>()
        val of = points.map { p ->
            val key = Math.round(p.latitude / cellDeg) to Math.round(p.longitude / cellDeg)
            // 用格子中心當代表點：換出發時間後路線稍有不同，同一格仍對得上快取
            index.getOrPut(key) { reps += LatLon(Math.round(key.first * cellDeg * 1e4) / 1e4, Math.round(key.second * cellDeg * 1e4) / 1e4); reps.lastIndex }
        }
        return reps to of
    }

    /** 路線各點要下載幾天的逐時預報：涵蓋出發日的隔天（行程可能跨日），3–7 天 */
    fun forecastDays(departure: LocalDateTime?, now: LocalDateTime = LocalDateTime.now()): Int =
        ((departure?.let { ChronoUnit.DAYS.between(now.toLocalDate(), it.toLocalDate()) } ?: 0) + 2).toInt().coerceIn(3, 7)

    /** 依各個出發時間重新計算沿途雨況（路線與行車時間不變）。 */
    fun compare(data: RouteData, departures: List<LocalDateTime>, now: LocalDateTime = LocalDateTime.now()): List<DepartureOption> =
        departures.map { departure ->
            val stops = stopsAt(data, departure, now)
            val fraction = wetFraction(stops)
            DepartureOption(
                departure,
                risk(stops),
                stops.maxOfOrNull { it.rainLevel } ?: RainLevel.UNKNOWN,
                wetMinutes(fraction, data.path.durationMinutes),
                fraction,
            )
        }

    /** 時間軸上「會下雨／大雨」的路段佔整趟行程的比例 */
    fun wetFraction(stops: List<RouteStop>): Double =
        timeline(stops).filter { it.level >= RainLevel.WET }.sumOf { it.end - it.start }.coerceIn(0.0, 1.0)

    /** 淋雨分鐘數：有雨就至少 1 分鐘，免得短短一段被四捨五入成 0 */
    fun wetMinutes(fraction: Double, durationMinutes: Double): Int {
        if (fraction <= 0) return 0
        return (fraction * durationMinutes).roundToLong().toInt().coerceAtLeast(1)
    }

    /**
     * 建議的出發時間（或路線）：淋雨時間比目前選的少至少 5 分鐘且少一半以上，
     * 取淋雨最少的（同樣時取降雨機率低、再取較早）；沒有的話為 null。
     * 只看最高機率會被起點附近正在下的雨主導，長途時每個選項都一樣高，所以改比淋雨時間。
     */
    fun recommended(options: List<DepartureOption>, selected: LocalDateTime): DepartureOption? {
        val current = options.firstOrNull { it.departure == selected } ?: return null
        if (current.level == RainLevel.UNKNOWN) return null
        return options
            .filter { it.level != RainLevel.UNKNOWN && clearlyDrier(it, current) }
            .minWithOrNull(compareBy<DepartureOption> { it.wetMinutes }.thenBy { it.risk }.thenBy { it.departure })
    }

    /** [a] 比 [b] 明顯少淋雨 */
    fun clearlyDrier(a: DepartureOption, b: DepartureOption): Boolean =
        a.wetMinutes <= b.wetMinutes - 5 && a.wetMinutes * 2 <= b.wetMinutes

    private fun risk(stops: List<RouteStop>) = stops.maxOfOrNull { it.probability } ?: 0

    private fun stopsAt(data: RouteData, departure: LocalDateTime, now: LocalDateTime): List<RouteStop> =
        data.points.mapIndexed { i, point ->
            val eta = departure.plusSeconds((data.path.durationMinutes * 60 * point.fraction).roundToLong())
            val weather = data.weathers.getOrNull(i)
            val rain = weather?.cwa?.rain
            // 雨量站是「現在」的實測，只用在 30 分鐘內會經過的點；資料需在 40 分鐘內
            val rainingNow = rain != null && rain.raining &&
                Duration.between(now, eta).toMinutes() in -10..30 &&
                rain.time?.let { Duration.between(it, now).abs().toMinutes() <= 40 } == true
            RouteStop(
                point = point,
                eta = eta,
                place = weather?.cwa?.township,
                hour = weather?.let { nearestHour(it, eta) },
                rainingNow = rainingNow,
                county = weather?.cwa?.county,
                alerts = weather?.cwa?.alerts.orEmpty(),
                nowcastMm = data.nowcast?.takeIf { it.covers(eta, now) }?.at(point.position.latitude, point.position.longitude),
            )
        }

    /**
     * 把中途連續在同一個鄉鎮的點合併成一組，讓沿途清單短一點；起點與終點各自一組。
     * 每組以降雨機率最高的點代表。
     */
    fun group(stops: List<RouteStop>): List<StopGroup> {
        val groups = mutableListOf<MutableList<RouteStop>>()
        stops.forEachIndexed { i, stop ->
            // 中途點、前一點也是中途點，且同一個鄉鎮
            val sameAsPrev = i >= 2 && i < stops.lastIndex && stop.place != null && stop.place == stops[i - 1].place
            if (sameAsPrev) groups.last() += stop else groups += mutableListOf(stop)
        }
        return groups.map { StopGroup(it) }
    }

    /** 取最接近經過時間的整點預報（1 小時內）；路上的時間不一定是整點。 */
    fun nearestHour(weather: Weather, time: LocalDateTime): HourlyForecast? =
        weather.hourly
            .filter { abs(Duration.between(it.time, time).toMinutes()) <= 60 }
            .minByOrNull { abs(Duration.between(it.time, time).toMinutes()) }

    /**
     * 風寒體感（加拿大／美國氣象局公式），v 為氣溫 15°C 以下時的相對風速 km/h；
     * 公式原本適用 10°C 以下，台灣冬天騎車 15°C 也會覺得冷，延伸使用並不高於氣溫。
     */
    fun windChill(temperature: Double, windKmh: Double): Double {
        if (temperature > 15 || windKmh < 4.8) return temperature
        val v = Math.pow(windKmh, 0.16)
        return minOf(temperature, 13.12 + 0.6215 * temperature - 11.37 * v + 0.3965 * temperature * v)
    }

    /**
     * 沿途要注意的事：特報、道路事件、強陣風、日落、冷、熱、紫外線，最後是測速照相。
     * 汽車只看特報、陣風與日落（車內不受冷熱與日曬影響）。
     */
    fun hazards(forecast: RouteForecast): List<RouteHazard> {
        val stops = forecast.stops
        val mode = forecast.data.mode
        val exposed = mode != TravelMode.CAR
        val result = mutableListOf<RouteHazard>()

        // 經過該縣市時仍生效的特報，同一種特報合併縣市
        val alerts = linkedMapOf<String, LinkedHashSet<String>>()
        stops.forEach { stop ->
            stop.alerts
                .filter { (it.start == null || !it.start.isAfter(stop.eta)) && (it.end == null || it.end.isAfter(stop.eta)) }
                .forEach { alert -> alerts.getOrPut(alert.title) { linkedSetOf() }.apply { stop.county?.let(::add) } }
        }
        alerts.forEach { (title, counties) -> result += RouteHazard.Alert(title, counties.toList()) }
        // 道路事件最多列三則
        forecast.data.roadEvents.take(3).forEach { result += RouteHazard.Road(it) }

        // 雨停了但剛下過：橋面、白線、人孔蓋會滑（只看機車與單車）
        RideComfort.wetRoad(forecast)?.let { result += it }

        // 機車與單車 40 km/h（約 6 級）就容易被側風吹偏
        val gustLimit = if (mode == TravelMode.SCOOTER || mode == TravelMode.BIKE) 40.0 else 55.0
        stops.filter { it.hour?.windGusts?.isNaN() == false }
            .maxByOrNull { it.hour!!.windGusts }
            ?.takeIf { it.hour!!.windGusts >= gustLimit }
            ?.let { result += RouteHazard.Wind(it.hour!!.windGusts, it) }

        sunset(forecast)?.let { result += it }

        if (exposed) {
            val ride = RideComfort.ridingKmh(mode)
            stops.mapNotNull { stop ->
                val h = stop.hour ?: return@mapNotNull null
                Triple(stop, RideComfort.feelsLike(h, ride), h.temperature)
            }.minByOrNull { it.second }
                ?.takeIf { it.second <= if (ride > 0) 12.0 else 10.0 }
                ?.let { (stop, feels, temperature) -> result += RouteHazard.Cold(feels, temperature, ride > 0, stop) }

            stops.filter { it.hour?.apparentTemperature?.isNaN() == false }
                .maxByOrNull { it.hour!!.apparentTemperature }
                ?.takeIf { it.hour!!.apparentTemperature >= 36 }
                ?.let { result += RouteHazard.Heat(it.hour!!.apparentTemperature, it) }

            stops.filter { stop -> stop.hour?.let { it.isDay && !it.uvIndex.isNaN() } == true }
                .maxByOrNull { it.hour!!.uvIndex }
                ?.takeIf { it.hour!!.uvIndex >= 8 }
                ?.let { result += RouteHazard.Uv(it.hour!!.uvIndex, it) }
        }
        // 測速照相與天氣無關，放最後（卡片只顯示前兩則）
        forecast.data.cameras.takeIf { it.isNotEmpty() }?.let { cameras ->
            val limits = cameras.mapNotNull { it.camera.limit }
            result += RouteHazard.Cameras(cameras.size, limits.minOrNull(), limits.maxOrNull(), cameras.count { it.camera.mobile })
        }
        if (forecast.data.cameras.isEmpty()) {
            when {
                forecast.data.camerasUnavailable -> result += RouteHazard.CamerasUnavailable
                forecast.data.camerasChecked -> result += RouteHazard.NoCameras
            }
        }
        return result
    }

    /** 經過兩個相鄰點之間時太陽下山 */
    private fun sunset(forecast: RouteForecast): RouteHazard.Sunset? {
        val stops = forecast.stops
        for (i in 1 until stops.size) {
            val stop = stops[i]
            val sunset = forecast.data.weathers.getOrNull(i)?.daily
                ?.firstOrNull { it.date == stop.eta.toLocalDate() }?.sunset ?: continue
            if (stops[i - 1].eta.isBefore(sunset) && !stop.eta.isBefore(sunset)) return RouteHazard.Sunset(sunset, stop)
        }
        return null
    }

    fun verdict(forecast: RouteForecast): RouteVerdict {
        val stops = forecast.stops
        if (stops.all { it.hour == null && !it.rainingNow }) return RouteVerdict("暫無預報", "這段時間還沒有逐時預報資料")
        val gear = forecast.data.mode.rainGear?.let { "記得帶$it" } ?: "注意路面濕滑"
        fun where(s: RouteStop) = s.place ?: "距起點 ${"%.1f".format(Locale.US, s.point.distanceKm)} 公里處"
        val wet = stops.filter { it.wet }
        val heavy = wet.any { it.rainLevel == RainLevel.HEAVY }
        val raining = stops.firstOrNull { it.rainingNow }
        return when {
            raining != null -> RouteVerdict("${where(raining)}正在下雨", gear)
            wet.size == stops.size -> RouteVerdict(
                if (heavy) "沿路都有雨，部分大雨" else "沿路都會下雨",
                "降雨機率最高 ${forecast.maxProbability}% · $gear",
            )
            wet.isNotEmpty() -> {
                val first = wet.first()
                val rain = if (heavy) "有大雨" else "可能下雨"
                val amount = first.nowcastMm?.let { "雷達預估 1 小時 %.1f mm".format(Locale.US, it) } ?: "降雨機率 ${first.probability}%"
                RouteVerdict(
                    if (first == stops.first()) "一出發就$rain" else "${"%02d:%02d".format(first.eta.hour, first.eta.minute)} 起$rain",
                    "${where(first)}一帶 · $amount · $gear",
                )
            }
            forecast.maxProbability >= 30 -> RouteVerdict(
                "可能會下雨",
                "降雨機率最高 ${forecast.maxProbability}% · 可以備著${forecast.data.mode.rainGear ?: "雨具"}",
            )
            else -> RouteVerdict("沿路不太會下雨", "降雨機率最高 ${forecast.maxProbability}%")
        }
    }

    fun summary(forecast: RouteForecast): String {
        val stops = forecast.stops
        if (stops.all { it.hour == null && !it.rainingNow }) return "暫無這段時間的預報資料"
        val gear = forecast.data.mode.rainGear?.let { "，記得帶$it" } ?: "，注意路面濕滑"
        fun where(s: RouteStop) = s.place ?: "距起點 ${"%.1f".format(Locale.US, s.point.distanceKm)} 公里處"
        val wet = stops.filter { it.wet }
        val tip = when {
            stops.any { it.rainingNow } -> "${where(stops.first { it.rainingNow })}附近現在正在下雨$gear"
            wet.size == stops.size -> "沿路都可能下雨$gear"
            wet.isNotEmpty() -> {
                val first = wet.first()
                val heavy = wet.any { it.rainLevel == RainLevel.HEAVY }
                "約 ${"%02d:%02d".format(first.eta.hour, first.eta.minute)} 經過${where(first)}時可能${if (heavy) "有大雨" else "下雨"}" +
                    "（降雨機率 ${first.probability}%）$gear"
            }
            forecast.maxProbability >= 30 -> "沿路降雨機率最高 ${forecast.maxProbability}%，可以備著${forecast.data.mode.rainGear ?: "雨具"}"
            else -> "沿路降雨機率低，適合出發"
        }
        val better = forecast.betterDeparture?.let { (time, p) ->
            "。若改在 ${"%02d:%02d".format(time.hour, time.minute)} 出發，降雨機率約 $p%"
        }.orEmpty()
        return tip + better
    }
}
