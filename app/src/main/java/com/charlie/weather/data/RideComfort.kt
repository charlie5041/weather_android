package com.charlie.weather.data

import java.time.Duration
import java.time.LocalDateTime

/**
 * 騎乘體感：整趟路上最冷那一點的體感（含車速造成的風寒）、最熱的體感，以及要穿什麼、要不要帶雨衣。
 * 只給機車與單車；汽車與步行為 null。
 */
data class RidingFeel(
    /** 要顯示的那一點的騎乘體感（°C）：天冷時是最冷的一點，天熱（最冷也有 20°）時是最熱的一點 */
    val feelsLike: Double,
    /** 那一點的氣溫（°C） */
    val temperature: Double,
    /** 算風寒用的車速（km/h） */
    val speedKmh: Double,
    /** 沿路最高的體感溫度（°C），用來判斷要不要防曬、補水 */
    val hottest: Double?,
    /** 顯示的是最熱的一點（天熱時） */
    val warm: Boolean = false,
    /** 建議的穿著，短詞，例如「防風外套」「保暖手套」 */
    val wear: List<String>,
    /** 雨衣的建議，例如「雨衣要帶」「雨衣放車廂備著」「不用帶雨衣」 */
    val rainGear: String,
)

object RideComfort {
    /** 單車平常的車速（km/h） */
    const val BIKE_KMH = 18.0

    /** 機車平常的車速（km/h）：設定裡可以改 */
    const val DEFAULT_SCOOTER_KMH = 40

    /** 目前設定的機車平常時速；[AppSettings] 讀寫時同步（背景通知與車機也用得到） */
    @Volatile
    var scooterKmh: Int = DEFAULT_SCOOTER_KMH

    /** 設定裡可選的機車平常時速 */
    val SCOOTER_KMH_OPTIONS = listOf(30, 40, 50, 60, 80)

    /** 最冷的一點也有這麼暖（°C）時，改顯示最熱的一點 */
    const val WARM_C = 20.0

    /** 路面濕滑：出發前（或經過前）這幾小時內下過雨 */
    const val WET_ROAD_HOURS = 3L

    /** 這幾小時內累積這麼多雨量（mm）才算路面還濕；毛毛雨很快就乾 */
    const val WET_ROAD_MM = 0.5

    /** 機車、單車騎乘時的平均車速（km/h），用來算風寒；步行與汽車為 0 */
    fun ridingKmh(mode: TravelMode, scooterKmh: Int = this.scooterKmh): Double = when (mode) {
        TravelMode.SCOOTER -> scooterKmh.toDouble()
        TravelMode.BIKE -> BIKE_KMH
        else -> 0.0
    }

    /**
     * 一點的騎乘體感：15°C 以下用風寒（相對風速 = 車速 + 風速），否則用一般的體感溫度。
     * 風向不知道是順風還是逆風，保守一點直接加上去。
     */
    fun feelsLike(hour: HourlyForecast, speedKmh: Double): Double {
        if (speedKmh > 0 && hour.temperature <= 15) {
            return RoutePlanner.windChill(hour.temperature, speedKmh + (hour.windSpeed.takeUnless { it.isNaN() } ?: 0.0))
        }
        return hour.apparentTemperature.takeUnless { it.isNaN() } ?: hour.temperature
    }

    fun feel(forecast: RouteForecast, scooterKmh: Int = this.scooterKmh): RidingFeel? {
        val speed = ridingKmh(forecast.data.mode, scooterKmh)
        if (speed <= 0) return null
        val points = forecast.stops.mapNotNull { stop -> stop.hour?.let { it to feelsLike(it, speed) } }
        val (coldHour, coldest) = points.minByOrNull { it.second } ?: return null
        val hotHour = forecast.stops.mapNotNull { it.hour }.filter { !it.apparentTemperature.isNaN() }.maxByOrNull { it.apparentTemperature }
        val hottest = hotHour?.apparentTemperature
        val level = forecast.stops.maxOfOrNull { it.rainLevel } ?: RainLevel.UNKNOWN
        // 夏天最冷的一點也不冷，這時顯示最熱的一點比較有用（防曬、補水）
        val warm = coldest >= WARM_C && hotHour != null
        return RidingFeel(
            feelsLike = if (warm) hottest!! else coldest,
            temperature = if (warm) hotHour!!.temperature else coldHour.temperature,
            speedKmh = speed,
            hottest = hottest,
            warm = warm,
            wear = wear(coldest, hottest),
            rainGear = rainGear(level, forecast.maxProbability),
        )
    }

    /** 依最冷的騎乘體感建議穿著；最熱的體感很高時加上防曬與補水 */
    fun wear(coldest: Double, hottest: Double?): List<String> {
        val items = when {
            coldest < 8 -> listOf("厚外套", "保暖手套", "脖圍")
            coldest < 14 -> listOf("防風外套", "保暖手套")
            coldest < 20 -> listOf("防風外套")
            coldest < 26 -> listOf("薄長袖")
            else -> listOf("透氣短袖", "防曬袖套")
        }
        val extra = if ((hottest ?: coldest) >= 33) listOf("記得補水") else emptyList()
        return items + extra
    }

    fun rainGear(level: RainLevel, maxProbability: Int): String = when {
        level >= RainLevel.WET -> "雨衣要帶"
        level == RainLevel.MAYBE || maxProbability >= 30 -> "雨衣放車廂備著"
        level == RainLevel.UNKNOWN -> "雨衣看情況"
        else -> "不用帶雨衣"
    }

    /**
     * 路面還濕：經過這一點時沒有下雨，但前 [WET_ROAD_HOURS] 小時內下過 [WET_ROAD_MM] mm 以上。
     * 用逐時預報的雨量（Open-Meteo 每小時的值是「前一小時」的累積，當天從 0 時起都有）；
     * 1 小時內經過的點另外看附近雨量站過去 1 小時的實測。
     * 回傳下過的雨量（mm），沒有時為 null。
     */
    fun recentRainMm(weather: Weather?, eta: LocalDateTime, now: LocalDateTime = LocalDateTime.now()): Double? {
        weather ?: return null
        val from = eta.minusHours(WET_ROAD_HOURS)
        val forecastMm = weather.hourly
            .filter { it.time.isAfter(from) && !it.time.isAfter(eta) }
            .sumOf { it.precipitation }
        val gaugeMm = weather.cwa?.rain
            ?.takeIf { r ->
                Duration.between(now, eta).toMinutes() in -10..60 &&
                    r.time?.let { Duration.between(it, now).abs().toMinutes() <= 40 } == true
            }
            ?.pastHour ?: 0.0
        return maxOf(forecastMm, gaugeMm).takeIf { it >= WET_ROAD_MM }
    }

    /** 路面濕滑提醒：沿路還沒在下雨、但剛下過雨的第一個點（雨量最多的那一點的雨量） */
    fun wetRoad(forecast: RouteForecast, now: LocalDateTime = LocalDateTime.now()): RouteHazard.WetRoad? {
        val mode = forecast.data.mode
        if (mode != TravelMode.SCOOTER && mode != TravelMode.BIKE) return null
        val dry = forecast.stops.mapIndexedNotNull { i, stop ->
            if (stop.wet) return@mapIndexedNotNull null
            recentRainMm(forecast.data.weathers.getOrNull(i), stop.eta, now)?.let { stop to it }
        }
        if (dry.isEmpty()) return null
        return RouteHazard.WetRoad(dry.maxOf { it.second }, dry.first().first)
    }
}
