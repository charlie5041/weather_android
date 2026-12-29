package com.charlie.weather.data

import java.util.Locale
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** 騎乘畫面上方轉彎卡的內容 */
data class NavInstruction(
    val kind: TurnKind,
    /** 離下一個轉彎多少公尺 */
    val distanceM: Double,
    /** 例：右轉 中正路 */
    val primary: String,
    /** 例：往 板橋 */
    val toward: String?,
    /** 下一個轉彎之後緊接著的那個，例：1.1 公里後左轉 民生路 */
    val then: String?,
    val thenKind: TurnKind?,
    /** 到終點還有多少公尺、大約幾分鐘 */
    val remainingM: Double,
    val remainingMinutes: Double,
    /** 離路線多遠（公尺），用來判斷要不要重新規劃 */
    val offRouteM: Double,
    /** 下一個轉彎在路線上的第幾個點，用來分辨是不是同一個轉彎 */
    val turnIndex: Int = -1,
    /** 下一個轉彎到再下一個多少公尺 */
    val thenDistanceM: Double? = null,
) {
    /** 底部欄和語音共用同一組數字：剩幾分鐘（無條件進位）、剩幾公里 */
    val minutesText: String get() = "%.0f".format(Locale.US, ceil(remainingMinutes))
    val kmText: String get() = "%.1f".format(Locale.US, remainingM / 1000)
}

/** 目前位置投影到導航路線上的結果 */
data class NavPosition(val alongM: Double, val offRouteM: Double)

object NavGuide {
    /** 離路線超過這麼遠（公尺）算偏離 */
    const val OFF_ROUTE_M = 50.0

    fun locate(route: NavRoute, position: LatLon): NavPosition {
        val pts = route.points
        val cum = route.cumulativeM
        val kx = 111_320.0 * cos(Math.toRadians(position.latitude))
        val ky = 110_570.0
        var best = Double.MAX_VALUE
        var bestAlong = 0.0
        for (i in 1 until pts.size) {
            val a = pts[i - 1]
            val b = pts[i]
            val ax = (a.longitude - position.longitude) * kx
            val ay = (a.latitude - position.latitude) * ky
            val dx = (b.longitude - a.longitude) * kx
            val dy = (b.latitude - a.latitude) * ky
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0.0) 0.0 else ((-ax * dx - ay * dy) / len2).coerceIn(0.0, 1.0)
            val x = ax + t * dx
            val y = ay + t * dy
            val d = sqrt(x * x + y * y)
            if (d < best) {
                best = d
                bestAlong = cum[i - 1] + t * (cum[i] - cum[i - 1])
            }
        }
        return NavPosition(bestAlong, if (best == Double.MAX_VALUE) 0.0 else best)
    }

    fun instruction(route: NavRoute, position: LatLon): NavInstruction? {
        if (route.points.size < 2) return null
        val at = locate(route, position)
        val cum = route.cumulativeM
        val upcoming = route.maneuvers.filter { it.kind != TurnKind.DEPART && cum[it.beginIndex.coerceIn(cum.indices)] > at.alongM + 1 }
        val next = upcoming.firstOrNull() ?: route.maneuvers.lastOrNull() ?: return null
        val nextAt = cum[next.beginIndex.coerceIn(cum.indices)]
        val after = upcoming.getOrNull(1)
        val then = after?.let {
            val gap = cum[it.beginIndex.coerceIn(cum.indices)] - nextAt
            "${distanceLabel(gap)}後${phrase(it)}"
        }
        return NavInstruction(
            kind = next.kind,
            distanceM = (nextAt - at.alongM).coerceAtLeast(0.0),
            primary = phrase(next),
            toward = next.toward?.let { "往 $it" },
            then = then,
            thenKind = after?.kind,
            remainingM = (route.lengthM - at.alongM).coerceAtLeast(0.0),
            remainingMinutes = if (route.lengthM > 0) route.durationMinutes * ((route.lengthM - at.alongM) / route.lengthM).coerceIn(0.0, 1.0) else 0.0,
            offRouteM = at.offRouteM,
            turnIndex = next.beginIndex,
            thenDistanceM = after?.let { cum[it.beginIndex.coerceIn(cum.indices)] - nextAt },
        )
    }

    fun verb(kind: TurnKind, exitCount: Int = 0): String = when (kind) {
        TurnKind.DEPART -> "出發"
        TurnKind.STRAIGHT -> "直走"
        TurnKind.SLIGHT_RIGHT -> "稍向右轉"
        TurnKind.RIGHT -> "右轉"
        TurnKind.SHARP_RIGHT -> "向右急轉"
        TurnKind.UTURN -> "迴轉"
        TurnKind.SHARP_LEFT -> "向左急轉"
        TurnKind.LEFT -> "左轉"
        TurnKind.SLIGHT_LEFT -> "稍向左轉"
        TurnKind.KEEP_RIGHT -> "靠右"
        TurnKind.KEEP_LEFT -> "靠左"
        TurnKind.MERGE -> "併入"
        TurnKind.ROUNDABOUT -> if (exitCount > 0) "圓環第 $exitCount 個出口" else "進入圓環"
        TurnKind.ARRIVE -> "抵達目的地"
    }

    /** 例：右轉 中正路；沒有路名時只說動作 */
    fun phrase(m: Maneuver): String {
        val verb = verb(m.kind, m.exitCount)
        return if (m.street.isBlank() || m.kind == TurnKind.ARRIVE) verb else "$verb ${m.street}"
    }

    /** 1,000 公尺以下取到 10 公尺（例：350 公尺），以上用公里（例：1.2 公里） */
    fun distanceLabel(m: Double): String = when {
        m >= 1000 -> "%.1f 公里".format(Locale.US, m / 1000)
        m >= 100 -> "${(m / 10).roundToInt() * 10} 公尺"
        else -> "${((m / 10).roundToInt() * 10).coerceAtLeast(10)} 公尺"
    }

    /** 轉彎卡上的大數字：350 m、1.2 km */
    fun shortDistance(m: Double): Pair<String, String> = when {
        m >= 1000 -> "%.1f".format(Locale.US, m / 1000) to "公里"
        else -> "${((m / 10).roundToInt() * 10).coerceAtLeast(0)}" to "公尺"
    }
}
