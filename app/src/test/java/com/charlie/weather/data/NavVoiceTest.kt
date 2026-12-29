package com.charlie.weather.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NavVoiceTest {
    private fun nav(
        distance: Double, index: Int = 5, kind: TurnKind = TurnKind.RIGHT, primary: String = "右轉 西藏路",
        toward: String? = null, then: String? = null, gap: Double? = null,
    ) = NavInstruction(kind, distance, primary, toward, then, null, 9_000.0, 20.0, 0.0, index, gap)

    @Test
    fun eachTurnIsSaidTwice() {
        val voice = NavVoice()
        assertNull(voice.next(nav(900.0), TravelMode.SCOOTER, 40))
        assertEquals("前方300 公尺右轉西藏路，往 板橋", voice.next(nav(310.0, toward = "往 板橋"), TravelMode.SCOOTER, 40))
        assertNull(voice.next(nav(200.0), TravelMode.SCOOTER, 40))
        assertEquals("前方右轉西藏路", voice.next(nav(70.0), TravelMode.SCOOTER, 40))
        assertNull(voice.next(nav(20.0), TravelMode.SCOOTER, 40))
        // 下一個轉彎重新開始
        assertEquals("前方250 公尺左轉民生路", voice.next(nav(260.0, 9, TurnKind.LEFT, "左轉 民生路"), TravelMode.SCOOTER, 40))
    }

    @Test
    fun closeTurnsAreSaidTogether() {
        val voice = NavVoice()
        val first = nav(60.0, then = "200 公尺後左轉 西園路二段", gap = 200.0)
        assertEquals("前方右轉西藏路，接著200 公尺後左轉西園路二段", voice.next(first, TravelMode.SCOOTER, 40))
        val second = { d: Double -> nav(d, 9, TurnKind.LEFT, "左轉 西園路二段") }
        // 已經預告過，不再說一次「200 公尺」
        assertNull(voice.next(second(190.0), TravelMode.SCOOTER, 40))
        assertEquals("前方左轉西園路二段", voice.next(second(60.0), TravelMode.SCOOTER, 40))
    }

    @Test
    fun fasterMeansEarlierAndWalkingLater() {
        assertEquals("前方750 公尺右轉西藏路", NavVoice().next(nav(740.0), TravelMode.CAR, 100))
        assertNull(NavVoice().next(nav(100.0), TravelMode.WALK, 5))
        assertEquals("前方70 公尺右轉西藏路", NavVoice().next(nav(70.0), TravelMode.WALK, 5))
    }

    @Test
    fun arrivalAndStraight() {
        assertEquals("即將抵達目的地", NavVoice().next(nav(50.0, kind = TurnKind.ARRIVE, primary = "抵達目的地"), TravelMode.CAR, 40))
        assertNull(NavVoice().next(nav(300.0, kind = TurnKind.STRAIGHT, primary = "直走 中正路"), TravelMode.CAR, 40))
    }

    @Test
    fun totalUsesTheNumbersOnTheScreen() {
        // 畫面的分鐘是無條件進位：28.2 分鐘顯示 29
        val nav = nav(120.0).copy(remainingM = 15_460.0, remainingMinutes = 28.2)
        assertEquals("全程 15.5 公里，約 29 分鐘", NavVoice.total(nav))
    }
}
