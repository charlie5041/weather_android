package com.charlie.weather.data

import java.time.LocalDateTime
import java.util.Locale
import kotlin.math.roundToInt

/** 「沿路前方」清單的一項 */
enum class AheadKind { CAMERA, JAM, RAIN, WET_ROAD, STOP, ARRIVE }

/** 導航路線，和目前位置在路線上離起點幾公尺 */
data class NavAlong(val route: NavRoute, val alongM: Double)

data class AheadItem(
    val kind: AheadKind,
    /** 離目前位置幾公里（沿路線） */
    val km: Double,
    val title: String,
    val detail: String? = null,
    /** 地圖上標示的位置；不用標的為 null */
    val position: LatLon? = null,
)

/** 地圖上的標示：測速點（圓點加字）、下雨與壅塞的位置（只有字） */
data class RideMarker(val kind: AheadKind, val position: LatLon, val text: String)

/**
 * 有路線時「沿路前方」的清單（測速照相、壅塞、開始下雨、路面濕滑、抵達，依距離排序），
 * 以及地圖上要畫雨的路段。都只看還沒經過的部分。
 */
object RideAhead {
    /** 清單最多幾項（抵達一定在最後） */
    const val MAX_ITEMS = 5
    private const val MAX_JAMS = 3

    /** 預報取樣點離導航路線超過這麼遠（公尺）就不換算到導航路線上，照原本的距離 */
    private const val OFF_NAV_M = 3_000.0

    /**
     * [forecast] 是整條路線（沒篩掉已經過的點）的預報，取樣點順序要和 data.weathers 一致。
     * 有 [nav]（導航路線與目前位置在上面的距離）時，距離和時間都改用導航路線算，和底部的抵達、剩餘公里一致。
     * [rainingHere]：目前位置正在下雨，清單改說前方哪裡雨會停或變大，不說「開始下雨」。
     */
    fun items(
        forecast: RouteForecast,
        fraction: Double,
        cameras: List<RouteCamera>,
        now: LocalDateTime,
        nav: NavAlong? = null,
        rainingHere: Boolean = false,
        /** 目前位置的雨量（mm），用來判斷前方是不是變大 */
        hereMm: Double? = null,
        /** 導航路線上車多與壅塞的段（有 [nav] 才用） */
        traffic: List<RouteTraffic> = emptyList(),
    ): List<AheadItem> {
        val data = forecast.data
        val here = data.path.distanceKm * fraction
        val remaining = nav?.let { ((it.route.lengthM - it.alongM) / 1000).coerceAtLeast(0.0) }
            ?: (data.path.distanceKm - here).coerceAtLeast(0.0)
        fun kmTo(position: LatLon, routeKm: Double) = kmTo(position, routeKm - here, nav)
        fun etaOf(stop: RouteStop, km: Double) = etaOf(stop, km, now, nav, traffic)
        fun clock(t: LocalDateTime) = "約 %02d:%02d".format(Locale.US, t.hour, t.minute)
        val list = mutableListOf<AheadItem>()
        val ahead = forecast.stops.withIndex().filter { it.value.point.fraction >= fraction - 1e-9 }
        cameras.filter { it.distanceKm >= here - 0.02 }.sortedBy { it.distanceKm }.take(2).forEach { c ->
            list += AheadItem(
                AheadKind.CAMERA,
                kmTo(c.camera.position, c.distanceKm),
                "測速照相",
                c.camera.limit?.let { "速限 $it" },
            )
        }
        if (nav != null) {
            // 還沒走完的壅塞，最近的 [MAX_JAMS] 段；快走完的不說
            traffic.filter { it.level == TrafficLevel.JAM && it.toM > nav.alongM + 50 }.take(MAX_JAMS).forEach { jam ->
                val inside = jam.fromM <= nav.alongM
                val delay = TrafficArea.delayAhead(listOf(jam), nav.alongM).roundToInt()
                val length = (jam.toM - maxOf(jam.fromM, nav.alongM)) / 1000
                list += AheadItem(
                    AheadKind.JAM,
                    ((jam.fromM - nav.alongM) / 1000).coerceAtLeast(0.0),
                    if (inside) "壅塞中" else "壅塞",
                    if (delay >= 1) "約慢 $delay 分鐘" else "長 %.1f 公里".format(Locale.US, length),
                )
            }
        }
        if (rainingHere) {
            // 已經在下雨：說前方雨會變大的地方，沒有的話說雨停的地方
            val heavy = ahead.firstOrNull { it.value.heavierThan(hereMm) }?.value
            val dry = ahead.firstOrNull { !it.value.wet }?.value
            val stop = heavy ?: dry
            if (stop != null) {
                val km = kmTo(stop.point.position, stop.point.distanceKm)
                list += AheadItem(
                    AheadKind.RAIN,
                    km,
                    if (stop === heavy) "雨變大" else "雨停",
                    listOfNotNull(stop.place, clock(etaOf(stop, km))).joinToString(" · "),
                    position = stop.point.position,
                )
            }
        } else {
            ahead.firstOrNull { it.value.wet }?.value?.let { stop ->
                val heavy = stop.heavyRain
                val km = kmTo(stop.point.position, stop.point.distanceKm)
                list += AheadItem(
                    AheadKind.RAIN,
                    km,
                    when {
                        km < 0.1 -> if (heavy) "正在下大雨" else "正在下雨"
                        heavy -> "開始下大雨"
                        else -> "開始下雨"
                    },
                    listOfNotNull(stop.place, clock(etaOf(stop, km))).joinToString(" · "),
                    position = stop.point.position,
                )
            }
        }
        // 路面濕滑：還沒在下雨、但剛下過雨的第一個點（只提醒機車與腳踏車；正在下雨時不必再提醒）
        if (!rainingHere && (data.mode == TravelMode.SCOOTER || data.mode == TravelMode.BIKE)) {
            ahead.firstOrNull { (i, stop) -> !stop.wet && RideComfort.recentRainMm(data.weathers.getOrNull(i), stop.eta, now) != null }
                ?.value?.let { stop ->
                    list += AheadItem(
                        AheadKind.WET_ROAD,
                        kmTo(stop.point.position, stop.point.distanceKm),
                        "路面濕滑",
                        listOfNotNull(stop.place, "剛下過雨").joinToString(" · "),
                    )
                }
        }
        val arrival = nav?.let { now.plusSeconds((it.route.durationMinutes * 60 * (remaining * 1000 / it.route.lengthM.coerceAtLeast(1.0))).toLong()) }
            ?: now.plusSeconds((data.path.durationMinutes * 60 * (1 - fraction)).toLong())
        val others = list.filter { it.km < remaining }.sortedBy { it.km }.toMutableList()
        // 放不下時先拿掉比較遠的壅塞，但至少留最近的一段；測速和雨不要被壅塞擠掉
        while (others.size > MAX_ITEMS - 1) {
            val jams = others.count { it.kind == AheadKind.JAM }
            others.removeAt(if (jams > 1) others.indexOfLast { it.kind == AheadKind.JAM } else others.lastIndex)
        }
        return others + AheadItem(
            AheadKind.ARRIVE,
            remaining,
            "抵達${data.to.displayName}",
            clock(arrival),
        )
    }

    /** 某個位置離目前位置幾公里：有導航路線就投影上去算，沒有或離太遠時用 [otherwise]（天氣路線上的距離） */
    fun kmTo(position: LatLon, otherwise: Double, nav: NavAlong?): Double {
        if (nav == null || nav.route.points.size < 2) return otherwise.coerceAtLeast(0.0)
        val at = NavGuide.locate(nav.route, position)
        if (at.offRouteM > OFF_NAV_M) return otherwise.coerceAtLeast(0.0)
        return ((at.alongM - nav.alongM) / 1000).coerceAtLeast(0.0)
    }

    /** 走到 [km] 公里外的 [stop] 是幾點：有導航路線時用它的時間，加上這段路況多花的 */
    fun etaOf(stop: RouteStop, km: Double, now: LocalDateTime, nav: NavAlong?, traffic: List<RouteTraffic>): LocalDateTime {
        val route = nav?.route ?: return stop.eta
        if (route.lengthM <= 0) return stop.eta
        val delay = TrafficArea.delayAhead(traffic, nav.alongM) - TrafficArea.delayAhead(traffic, nav.alongM + km * 1000)
        return now.plusSeconds(((route.durationMinutes * (km * 1000 / route.lengthM) + delay) * 60).toLong())
    }

    /**
     * 抵達那一項改用目前的轉彎指示（和底部的抵達、分鐘、公里同一個來源）；清單是定時算的，
     * 導航路線剛規劃好或 GPS 暫時收不到時可能還是舊的數字。
     */
    fun withNavArrival(items: List<AheadItem>, nav: NavInstruction?, now: LocalDateTime): List<AheadItem> {
        if (nav == null) return items
        val arrival = now.plusSeconds((nav.remainingMinutes * 60).toLong())
        val km = nav.remainingM / 1000
        return items.filter { it.kind == AheadKind.ARRIVE || it.km < km }.map {
            if (it.kind != AheadKind.ARRIVE) it else it.copy(km = km, detail = "約 %02d:%02d".format(Locale.US, arrival.hour, arrival.minute))
        }
    }

    /** 地圖標示：前方的測速點、每段壅塞的中間、清單裡下雨（變大、停）的位置 */
    fun markers(items: List<AheadItem>, cameras: List<SpeedCamera>, traffic: List<RouteTraffic>, alongM: Double): List<RideMarker> {
        val cameraMarkers = cameras.map { c ->
            RideMarker(AheadKind.CAMERA, c.position, listOfNotNull(if (c.mobile) "移動測速" else "測速", c.limit?.toString()).joinToString(" "))
        }
        val jams = traffic.filter { it.level == TrafficLevel.JAM && it.toM > alongM }
            .map { RideMarker(AheadKind.JAM, it.points[it.points.size / 2], "壅塞") }
        val rain = items.filter { it.kind == AheadKind.RAIN && it.position != null && it.km >= 0.1 }.map {
            val text = if (it.title.startsWith("開始")) "%.1f 公里起有雨".format(Locale.US, it.km) else it.title
            RideMarker(AheadKind.RAIN, it.position!!, text)
        }
        return cameraMarkers + jams + rain
    }

    /** 地圖上畫雨雲的點：還沒經過、預報會下雨的取樣點 */
    fun rainSpots(forecast: RouteForecast, fraction: Double): List<LatLon> =
        forecast.stops.filter { it.point.fraction >= fraction - 1e-9 && it.wet }.map { it.point.position }

    /**
     * 地圖上沿路線畫的雨帶：連續會下雨的取樣點，換成導航路線上那一段（前後各多畫半個取樣間距），
     * 拉遠地圖也看得出整條路哪裡會下雨。沒有導航路線時直接連取樣點。
     */
    fun rainLines(forecast: RouteForecast, fraction: Double, nav: NavRoute?): List<List<LatLon>> {
        val stops = forecast.stops.filter { it.point.fraction >= fraction - 1e-9 }
        val zones = mutableListOf<List<RouteStop>>()
        var current = mutableListOf<RouteStop>()
        stops.forEach { stop ->
            if (stop.wet) {
                current += stop
            } else if (current.isNotEmpty()) {
                zones += current
                current = mutableListOf()
            }
        }
        if (current.isNotEmpty()) zones += current
        val spacingKm = if (forecast.stops.size >= 2) forecast.data.path.distanceKm / (forecast.stops.size - 1) else 2.0
        val padM = (spacingKm * 1000 / 2).coerceIn(300.0, 5_000.0)
        if (nav == null || nav.points.size < 2) {
            return zones.map { zone -> zone.map { it.point.position }.let { if (it.size == 1) listOf(it[0], it[0]) else it } }
        }
        val cum = nav.cumulativeM
        return zones.mapNotNull { zone ->
            val first = NavGuide.locate(nav, zone.first().point.position)
            val last = NavGuide.locate(nav, zone.last().point.position)
            if (first.offRouteM > OFF_NAV_M && last.offRouteM > OFF_NAV_M) return@mapNotNull null
            val from = (minOf(first.alongM, last.alongM) - padM).coerceAtLeast(0.0)
            val to = (maxOf(first.alongM, last.alongM) + padM).coerceAtMost(nav.lengthM)
            nav.points.filterIndexed { i, _ -> cum[i] in from..to }.takeIf { it.size >= 2 }
        }
    }

    /** 清單上的距離：1 公里內用公尺（取到 10 公尺），以上用公里 */
    fun distanceLabel(km: Double): String = distanceParts(km).let { (n, unit) -> if (unit.isEmpty()) n else "$n $unit" }

    /** 數字和單位分開，清單上單位放在數字下面才不會擠掉；100 公里以上不留小數 */
    fun distanceParts(km: Double): Pair<String, String> = when {
        km < 0.05 -> "現在" to ""
        km < 1.0 -> "${((km * 1000) / 10).toInt() * 10}" to "公尺"
        km < 100 -> "%.1f".format(Locale.US, km) to "公里"
        else -> "${km.roundToInt()}" to "公里"
    }
}
