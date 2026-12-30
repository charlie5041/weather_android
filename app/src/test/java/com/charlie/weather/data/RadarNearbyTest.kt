package com.charlie.weather.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class RadarNearbyTest {
    private val here = LatLon(25.0, 121.5)

    /** 以 [here] 為中心的 61×61 格；dx、dy 是離中心幾格（東、北為正） */
    private fun radar(mm: (dx: Int, dy: Int) -> Float): RainNowcast {
        val n = 61
        val step = 0.0125
        val values = FloatArray(n * n) { k -> mm(k % n - 30, k / n - 30) }
        return RainNowcast(LocalDateTime.of(2026, 12, 29, 18, 30), 121.5 - 30 * step, 25.0 - 30 * step, step, n, n, values)
    }

    @Test
    fun saysWhereTheRainIs() {
        assertEquals("附近 15 公里沒有雨", RadarNearby.of(radar { _, _ -> 0f }, here)!!.title)
        val east = RadarNearby.of(radar { dx, _ -> if (dx >= 5) 2f else 0f }, here)!!
        assertTrue(east.title, east.title.startsWith("東邊約"))
    }

    @Test
    fun saysWhereItIsDry() {
        assertEquals("附近 15 公里都在下雨", RadarNearby.of(radar { _, _ -> 2f }, here)!!.title)
        val north = RadarNearby.of(radar { _, dy -> if (dy >= 4) 0f else 2f }, here)!!
        assertTrue(north.title, north.title.startsWith("往北約"))
        // 一格空隙不算離開雨區
        assertEquals("附近 15 公里都在下雨", RadarNearby.of(radar { _, dy -> if (dy == 4) 0f else 2f }, here)!!.title)
        val heavier = RadarNearby.of(radar { dx, _ -> if (dx <= -5) 12f else 2f }, here)!!
        assertTrue(heavier.detail, heavier.detail.startsWith("西邊約"))
    }

    @Test
    fun drizzleOnTheMapIsNotCalledDry() {
        // 地圖從 0.1 mm 開始上色，所以 0.3 mm 的地方不能說沒有雨
        val north = RadarNearby.of(radar { _, dy -> if (dy >= 4) 0.3f else 2f }, here)!!
        assertTrue(north.title, north.title.startsWith("往北約") && north.title.endsWith("雨變小"))
        assertEquals("這裡可能有毛毛雨", RadarNearby.of(radar { _, _ -> 0.3f }, here)!!.title)
    }

    @Test
    fun drizzleHereComesBeforeRainFarAway() {
        // 2026-12-30 實機：地圖上目前位置是淡藍色、當地下毛毛雨，卡片卻只說 11 公里外有雨
        val far = RadarNearby.of(radar { dx, _ -> if (dx >= 8) 2f else 0.3f }, here)!!
        assertEquals("這裡可能有毛毛雨", far.title)
        assertTrue(far.detail, far.detail.startsWith("東邊約") && far.detail.contains("雨較大"))
        // 這裡沒有，但近處有毛毛雨、遠處有雨：先說近的
        val near = RadarNearby.of(radar { dx, _ -> if (dx >= 9) 2f else if (dx >= 4) 0.3f else 0f }, here)!!
        assertTrue(near.title, near.title.startsWith("東邊約") && near.title.endsWith("毛毛雨"))
    }

    @Test
    fun outsideRadarHasNothingToSay() {
        assertNull(RadarNearby.of(radar { _, _ -> 2f }, LatLon(35.0, 139.0)))
    }
}
