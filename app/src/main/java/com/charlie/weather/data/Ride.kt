package com.charlie.weather.data

import java.time.Duration
import java.time.LocalDateTime
import java.util.Locale
import kotlin.math.cos
import kotlin.math.roundToLong
import kotlin.math.sqrt

/** 目前位置在路線上的進度 */
data class RideProgress(
    /** 0（起點）到 1（終點） */
    val fraction: Double,
    /** 離路線最近處的距離（公里），偏離路線時會變大 */
    val offRouteKm: Double,
    val remainingKm: Double,
)

/**
 * App 內進行中橫條與騎乘中畫面顯示的即時狀態，內容與常駐通知相同。
 * [routeName] 為 null 時是不設目的地的行車提醒，或 [recordOnly] 的單純記錄足跡。
 */
/** 騎乘畫面右上角的目前天氣 */
data class NowWeather(
    val temperature: Double?,
    val weatherCode: Int?,
    /** 1 小時雨量（公釐）：雷達短時預報，沒有時用逐時預報 */
    val rainMm: Double?,
    /** 正在下雨（雷達達到下雨門檻，或預報這小時會下） */
    val wet: Boolean,
)

data class LiveRide(
    val routeName: String?,
    val title: String,
    val detail: String,
    /** 最近一筆 GPS 算出的目前時速（不是平均）；要用 [speedAt] 判斷是否已經過時 */
    val speedKmh: Int? = null,
    /** 最近一次測速照相提醒（提醒後一段時間內）的標題與內文 */
    val camera: String? = null,
    val cameraDetail: String? = null,
    /** 正在接近的測速照相的速限 */
    val cameraLimit: Int? = null,
    /** 記錄足跡時目前的里程 */
    val recordedKm: Double? = null,
    /** 從「足跡」分頁開始的單純記錄（不提醒測速照相） */
    val recordOnly: Boolean = false,
    val paused: Boolean = false,
    /** 記錄足跡時：開始時間（epoch 毫秒）、已暫停的總時間與這次暫停的開始時間，畫面用來走秒 */
    val startedAt: Long? = null,
    val pausedMs: Long = 0,
    val pausedAt: Long? = null,
    /** 記錄足跡時目前的累計爬升（公尺） */
    val climbM: Double? = null,
    /** 最近一筆 GPS 定位的時間（epoch 毫秒）與精度 */
    val gpsAt: Long? = null,
    val gpsAccuracyM: Float? = null,
    /** 多久沒有 GPS 算斷訊（依定位間隔） */
    val gpsStaleMs: Long = GpsSignal.STALE_MS,
    /** 是否顯示 GPS 訊號（暫停時不顯示） */
    val showGps: Boolean = false,
    /** 地圖用：目前位置與行進方向（停著時沿用上次的方向） */
    val position: LatLon? = null,
    val bearing: Float? = null,
    /** 有目的地時的轉彎指示與導航路線；路線還沒查到或查不到時為 null */
    val nav: NavInstruction? = null,
    val navPath: List<LatLon>? = null,
    /** 導航路線的狀態說明，例：「規劃路線中…」「重新規劃路線…」 */
    val navNote: String? = null,
    /** 目前位置的天氣（雷達優先，其次逐時預報）；還沒有資料時為 null */
    val weather: NowWeather? = null,
    /** 有路線時「沿路前方」清單（依距離排序，抵達在最後） */
    val ahead: List<AheadItem> = emptyList(),
    /** 地圖上畫雨雲的點（還沒經過、預報會下雨的取樣點） */
    val rainSpots: List<LatLon> = emptyList(),
    /** 地圖上沿路線畫的雨帶（導航路線上預報會下雨的那幾段） */
    val rainLines: List<List<LatLon>> = emptyList(),
    /** 地圖上的即時路況（有路線時只放靠近路線、車多或壅塞的路段） */
    val traffic: List<TrafficSegment> = emptyList(),
    /** 地圖上的標示：測速點、壅塞、下雨 */
    val markers: List<RideMarker> = emptyList(),
    /** 語音提示開著嗎；單純記錄足跡時沒有語音，為 null（不顯示按鈕） */
    val voice: Boolean? = null,
    /** 沒有路況時的原因（沒金鑰、查詢失敗、額度用完、這附近沒資料）；有路況時為 null */
    val trafficNote: String? = null,
    /** 現在仍有效的雷達雨量（未來 1 小時），畫在地圖上 */
    val radar: RainNowcast? = null,
    /** 沒有路線時，附近哪裡有雨 */
    val nearbyRain: NearbyRain? = null,
    /** 下一個停靠點；沒有停靠點或都到過了為 null */
    val nextStop: NextStop? = null,
    /** 終點名稱（停靠點的提示說「騎離後導航到○○」用） */
    val destination: String? = null,
    /** 還沒到的停靠點數（含正停著的那個） */
    val stopsLeft: Int = 0,
) {
    /** 現在的 GPS 訊號：畫面每秒重算，斷訊時不用等服務下次更新 */
    fun gps(now: Long): GpsSignal? =
        if (!showGps) null else GpsSignal.of(gpsAccuracyM, gpsAt?.let { now - it }, gpsStaleMs)

    /** 現在的時速：超過 [gpsStaleMs] 沒有 GPS 就不顯示斷訊前的舊時速 */
    fun speedKmh(now: Long): Int? {
        val at = gpsAt ?: return null
        return speedKmh?.takeIf { GpsSignal.isFresh(now - at, gpsStaleMs) }
    }

    /** 記錄的時間（扣掉暫停） */
    fun movingMs(now: Long): Long {
        val start = startedAt ?: return 0
        val pausing = pausedAt?.let { now - it } ?: 0
        return (now - start - pausedMs - pausing).coerceAtLeast(0)
    }

    /** 記錄足跡中但距離或時間還不夠，現在結束不會存 */
    fun tooShort(now: Long): Boolean = recordedKm != null && Track.tooShort(recordedKm, movingMs(now))
}

/** GPS 訊號：依最近一次 GPS 定位的精度與多久以前 */
enum class GpsSignal(val label: String) {
    SEARCHING("搜尋 GPS"),
    WEAK("GPS 弱"),
    FAIR("GPS 普通"),
    GOOD("GPS 良好");

    companion object {
        /** 超過這麼久沒有 GPS 定位就當作沒訊號 */
        const val STALE_MS = 15_000L

        /** 定位間隔是 [intervalMs] 時，多久沒有 GPS 才算斷訊：至少 [STALE_MS]，間隔長時放寬到兩個間隔多一點 */
        fun staleMs(intervalMs: Long): Long = maxOf(STALE_MS, intervalMs * 2 + 5_000L)

        /**
         * 最近一筆 GPS 是 [ageMs] 前：還算有訊號嗎。
         * 畫面的「現在」每秒才更新一次，剛收到的定位可能比它還新（[ageMs] 是負的），那也算有訊號，
         * 不然每秒會有一瞬間誤判成斷訊，時速閃成「–」、GPS 閃成「搜尋 GPS」。
         */
        fun isFresh(ageMs: Long, staleMs: Long = STALE_MS): Boolean = ageMs <= staleMs

        fun of(accuracyM: Float?, ageMs: Long?, staleMs: Long = STALE_MS): GpsSignal {
            if (ageMs == null || !isFresh(ageMs, staleMs)) return SEARCHING
            val accuracy = accuracyM ?: return WEAK
            return when {
                accuracy > Track.MAX_ACCURACY_M -> WEAK
                accuracy > 12f -> FAIR
                else -> GOOD
            }
        }
    }
}

/**
 * 累計爬升：GPS 高度誤差大，先取最近幾個高度的平均，
 * 比參考高度高出 [thresholdM] 才算爬升，往下時把參考高度跟著降低。
 */
class ClimbCounter(private val thresholdM: Double = 5.0, private val window: Int = 5) {
    private val recent = ArrayDeque<Double>()
    private var reference: Double? = null

    var climbM: Double = 0.0
        private set

    /** 有沒有收到過高度 */
    var hasAltitude: Boolean = false
        private set

    fun add(altitudeM: Double) {
        hasAltitude = true
        recent.addLast(altitudeM)
        if (recent.size > window) recent.removeFirst()
        val smooth = recent.average()
        val ref = reference
        when {
            ref == null -> reference = smooth
            smooth - ref >= thresholdM -> {
                climbM += smooth - ref
                reference = smooth
            }
            smooth < ref -> reference = smooth
        }
    }

    /** 暫停後繼續：可能換了地方，高度重新起算（已累計的爬升保留） */
    fun restart() {
        recent.clear()
        reference = null
    }
}

/** 騎乘中通知的內容 */
data class RideStatus(
    val title: String,
    val text: String,
    /** 前方第一個會下雨（已經在下雨時是雨變大）的點；沒有時為 null */
    val rainAhead: RouteStop?,
    /** 幾分鐘後會遇到雨（[rainAhead] 的經過時間） */
    val minutesToRain: Long?,
    val arrived: Boolean,
    /** 只有雨的那一句；下雨提醒會留在通知欄，不放很快過期的剩餘公里和抵達時間 */
    val rainText: String? = null,
)

/**
 * 騎乘中模式：依目前位置找出在路線上的進度，重新估計前方各點的經過時間與天氣
 * （1 小時內的點用雷達短時預報）。
 */
object RideTracker {
    /** 離終點這麼近（公里）就算抵達；短路線改用全長的一成（最少 50 公尺），不然 600 公尺的路走一半就結束 */
    const val ARRIVE_KM = 0.3
    private const val MIN_ARRIVE_KM = 0.05

    fun arriveKm(distanceKm: Double): Double = (distanceKm * 0.1).coerceIn(MIN_ARRIVE_KM, ARRIVE_KM)

    /** 離路線超過這個距離（公里）就提示偏離路線 */
    const val OFF_ROUTE_KM = 1.0

    fun progress(path: RoutePath, position: LatLon): RideProgress {
        val pts = path.points
        if (pts.size < 2) return RideProgress(0.0, 0.0, path.distanceKm)
        val kx = 111.32 * cos(Math.toRadians(position.latitude))
        val ky = 110.57
        var walked = 0.0
        var best = Double.MAX_VALUE
        var bestAt = 0.0
        for (i in 1 until pts.size) {
            val a = pts[i - 1]
            val b = pts[i]
            val ax = (a.longitude - position.longitude) * kx
            val ay = (a.latitude - position.latitude) * ky
            val dx = (b.longitude - a.longitude) * kx
            val dy = (b.latitude - a.latitude) * ky
            val len = sqrt(dx * dx + dy * dy)
            val t = if (len == 0.0) 0.0 else ((-ax * dx - ay * dy) / (len * len)).coerceIn(0.0, 1.0)
            val x = ax + t * dx
            val y = ay + t * dy
            val d = sqrt(x * x + y * y)
            if (d < best) {
                best = d
                bestAt = walked + t * len
            }
            walked += len
        }
        val total = walked.takeIf { it > 0 } ?: return RideProgress(0.0, best, path.distanceKm)
        val fraction = (bestAt / total).coerceIn(0.0, 1.0)
        return RideProgress(fraction, best, path.distanceKm * (1 - fraction))
    }

    /** 從目前進度起的前方各點：假設照原本的行車時間騎完剩下的路 */
    fun ahead(data: RouteData, fraction: Double, now: LocalDateTime): RouteForecast {
        val forecast = whole(data, fraction, now)
        return forecast.copy(stops = forecast.stops.filter { it.point.fraction >= fraction - 1e-9 })
    }

    /** 同 [ahead] 但保留整條路線的點（順序與 data.weathers 一致） */
    fun whole(data: RouteData, fraction: Double, now: LocalDateTime): RouteForecast {
        val seconds = data.path.durationMinutes * 60
        val virtualDeparture = now.minusSeconds((seconds * fraction).roundToLong())
        return RoutePlanner.evaluate(data, virtualDeparture, now)
    }

    /**
     * 通知與橫條的文字。有 [nav]、[instruction] 時距離和時間都用導航路線算，和畫面同一組數字。
     * [rainingHere] 目前位置正在下雨（雨量 [hereMm]）：不說「可能下雨」，改說前方變大或雨停，
     * 而且只有變大才算需要提醒（[RideStatus.rainAhead]）。
     */
    fun status(
        data: RouteData,
        progress: RideProgress,
        now: LocalDateTime,
        nav: NavAlong? = null,
        instruction: NavInstruction? = null,
        traffic: List<RouteTraffic> = emptyList(),
        rainingHere: Boolean = false,
        hereMm: Double? = null,
    ): RideStatus {
        val minutesLeft = instruction?.remainingMinutes ?: (data.path.durationMinutes * (1 - progress.fraction))
        val kmLeft = instruction?.let { it.remainingM / 1000 } ?: progress.remainingKm
        val arrival = now.plusSeconds((minutesLeft * 60).toLong())
        val remain = "還有 %.1f 公里，約 %02d:%02d 抵達".format(Locale.US, kmLeft, arrival.hour, arrival.minute)
        if (progress.remainingKm <= arriveKm(data.path.distanceKm)) {
            return RideStatus("已抵達${data.to.displayName}", "沿路提醒已結束", null, null, arrived = true)
        }
        val stops = ahead(data, progress.fraction, now).stops
        val offRoute = if (progress.offRouteKm > OFF_ROUTE_KM) "已偏離路線，依最近的路段估計。" else ""
        fun kmTo(stop: RouteStop) =
            RideAhead.kmTo(stop.point.position, stop.point.distanceKm - (data.path.distanceKm - progress.remainingKm), nav)
        fun minutesTo(stop: RouteStop) =
            Duration.between(now, RideAhead.etaOf(stop, kmTo(stop), now, nav, traffic)).toMinutes().coerceAtLeast(0)
        fun where(stop: RouteStop) = stop.place ?: "前方 %.1f 公里處".format(Locale.US, kmTo(stop))
        fun amount(stop: RouteStop) =
            stop.nowcastMm?.let { "雷達預估 1 小時 %.1f mm".format(Locale.US, it) } ?: "降雨機率 ${stop.probability}%"
        if (rainingHere) {
            val heavier = stops.firstOrNull { it.heavierThan(hereMm) }
            if (heavier != null) {
                val minutes = minutesTo(heavier)
                val title = if (minutes <= 2) "雨正在變大" else "約 $minutes 分鐘後雨變大"
                val rain = "${where(heavier)}一帶 · ${amount(heavier)}"
                return RideStatus(title, "$offRoute$rain。$remain", heavier, minutes, arrived = false, rainText = rain)
            }
            val dry = stops.firstOrNull { !it.wet && (it.hour != null || it.nowcastMm != null) }
            val title = if (dry != null) "下雨中，約 ${minutesTo(dry)} 分鐘後雨停" else "下雨中，沿路都有雨"
            return RideStatus(title, offRoute + remain, null, null, arrived = false)
        }
        val rain = stops.firstOrNull { it.wet }
        if (rain == null) {
            val title = if (stops.any { it.hour == null && it.nowcastMm == null }) "前方部分路段暫無預報" else "前方不太會下雨"
            return RideStatus(title, offRoute + remain, null, null, arrived = false)
        }
        val minutes = minutesTo(rain)
        val heavy = rain.heavyRain
        val title = when {
            minutes <= 2 -> if (heavy) "目前路段有大雨" else "目前路段可能下雨"
            else -> "約 $minutes 分鐘後${if (heavy) "有大雨" else "可能下雨"}"
        }
        val text = "${where(rain)}一帶 · ${amount(rain)}"
        return RideStatus(title, "$offRoute$text。$remain", rain, minutes, arrived = false, rainText = text)
    }
}
