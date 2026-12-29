package com.charlie.weather.data

import kotlin.math.roundToInt

/**
 * 轉彎語音：每個轉彎最多說兩次，先說「前方 300 公尺右轉」，快到了再說一次。
 * 多早說依車速（走路、騎車、開車差很多）；兩個轉彎靠很近時，第一個轉彎前就一起說。
 */
class NavVoice {
    private var turn = NONE
    private var said = 0
    private var thenSaid = false

    /** 換路線或重新開始時從頭說 */
    fun reset() {
        turn = NONE
        said = 0
        thenSaid = false
    }

    /** 這次定位該說的話；不用說時為 null */
    fun next(nav: NavInstruction, mode: TravelMode, speedKmh: Int?): String? {
        if (nav.turnIndex != turn) {
            // 上一個轉彎時已經一起預告過，就只在快到時再說
            said = if (turn != NONE && thenSaid) FAR else 0
            turn = nav.turnIndex
            thenSaid = false
        }
        val near = nearM(mode, speedKmh)
        if (nav.distanceM <= near) {
            if (said >= NEAR) return null
            said = NEAR
            if (nav.kind == TurnKind.ARRIVE) return "即將抵達目的地"
            val gap = nav.thenDistanceM
            val soon = nav.then?.takeIf { gap != null && gap <= near + CHAIN_M }
            thenSaid = soon != null
            return "前方${spoken(nav.primary)}" + (soon?.let { "，接著${spoken(it)}" } ?: "")
        }
        // 直走不用預告；離「快到了」太近時等下一句就好
        if (said >= FAR || nav.kind == TurnKind.STRAIGHT || nav.distanceM > farM(mode, speedKmh) || nav.distanceM < near + 30) return null
        said = FAR
        return "前方${distance(nav.distanceM)}${spoken(nav.primary)}" + (nav.toward?.let { "，$it" } ?: "")
    }

    companion object {
        private const val NONE = -1
        private const val FAR = 1
        private const val NEAR = 2

        /** 兩個轉彎相距「快到了」的距離再加這麼多公尺內，就一起說 */
        private const val CHAIN_M = 150.0

        private fun ms(mode: TravelMode, speedKmh: Int?): Double = (speedKmh?.takeIf { it >= 3 } ?: when (mode) {
            TravelMode.CAR, TravelMode.SCOOTER -> 40
            TravelMode.BIKE -> 15
            else -> 5
        }) / 3.6

        /** 約 7 秒前說「快到了」 */
        fun nearM(mode: TravelMode, speedKmh: Int?): Double = when (mode) {
            TravelMode.CAR, TravelMode.SCOOTER -> (ms(mode, speedKmh) * 7).coerceIn(40.0, 200.0)
            TravelMode.BIKE -> (ms(mode, speedKmh) * 7).coerceIn(25.0, 60.0)
            else -> 20.0
        }

        /** 約 30 秒前預告 */
        fun farM(mode: TravelMode, speedKmh: Int?): Double = when (mode) {
            TravelMode.CAR, TravelMode.SCOOTER -> (ms(mode, speedKmh) * 30).coerceIn(250.0, 1000.0)
            TravelMode.BIKE -> (ms(mode, speedKmh) * 30).coerceIn(100.0, 200.0)
            else -> 80.0
        }

        private fun distance(m: Double): String =
            if (m >= 975) "1 公里" else "${(((m / 50).roundToInt() * 50).takeIf { m >= 100 } ?: ((m / 10).roundToInt() * 10))} 公尺"

        /** 畫面上動作和路名中間有空格，念的時候不要停頓 */
        private fun spoken(text: String): String = text.replace(Regex("(?<=[轉口入環右左走]) "), "")

        fun start(route: NavRoute): String =
            "開始導航，全程${NavGuide.distanceLabel(route.lengthM)}，約 ${route.durationMinutes.roundToInt().coerceAtLeast(1)} 分鐘"
    }
}
