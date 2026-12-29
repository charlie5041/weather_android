package com.charlie.weather.data

import java.time.Instant
import java.time.ZoneOffset
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin

/**
 * 騎乘畫面日夜切換：依所在位置算日出日落（NOAA 簡化公式，誤差約 1～2 分鐘），
 * 日落後到日出前用深色地圖。
 */
object SunClock {
    fun isNight(position: LatLon, at: Instant): Boolean {
        val altitude = altitudeDeg(position, at)
        // 太陽在地平線下 0.833 度（含大氣折射與日面半徑）就算日落
        return altitude < -0.833
    }

    /** 太陽仰角（度） */
    fun altitudeDeg(position: LatLon, at: Instant): Double {
        val utc = at.atOffset(ZoneOffset.UTC)
        val dayOfYear = utc.dayOfYear
        val hours = utc.hour + utc.minute / 60.0 + utc.second / 3600.0
        val gamma = 2 * Math.PI / 365 * (dayOfYear - 1 + (hours - 12) / 24)
        val eqTime = 229.18 * (0.000075 + 0.001868 * cos(gamma) - 0.032077 * sin(gamma) - 0.014615 * cos(2 * gamma) - 0.040849 * sin(2 * gamma))
        val decl = 0.006918 - 0.399912 * cos(gamma) + 0.070257 * sin(gamma) - 0.006758 * cos(2 * gamma) +
            0.000907 * sin(2 * gamma) - 0.002697 * cos(3 * gamma) + 0.00148 * sin(3 * gamma)
        val trueSolarMinutes = hours * 60 + eqTime + 4 * position.longitude
        val hourAngle = Math.toRadians(trueSolarMinutes / 4 - 180)
        val lat = Math.toRadians(position.latitude)
        val cosZenith = (sin(lat) * sin(decl) + cos(lat) * cos(decl) * cos(hourAngle)).coerceIn(-1.0, 1.0)
        return 90 - Math.toDegrees(acos(cosZenith))
    }
}
