package com.charlie.weather.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrafficLiveTest {
    @Test
    fun congestionLevelsWithoutDataAreNotDrawn() {
        assertEquals(TrafficLevel.FREE, TdxTraffic.level("Highway", 1))
        assertEquals(TrafficLevel.SLOW, TdxTraffic.level("Highway", 2))
        assertEquals(TrafficLevel.JAM, TdxTraffic.level("Highway", 3))
        assertEquals(TrafficLevel.JAM, TdxTraffic.level("Highway", 5))
        // 道路封閉當成壅塞；資料異常或沒值不畫（不當成順暢）
        assertEquals(TrafficLevel.JAM, TdxTraffic.level("Highway", -1))
        assertNull(TdxTraffic.level("Highway", -99))
        assertNull(TdxTraffic.level("Highway", 0))
        assertNull(TdxTraffic.level("Highway", null))
    }

    @Test
    fun levelsFollowEachSourcesOwnScale() {
        fun levels(source: String, range: IntRange) = range.map { TdxTraffic.level(source, it) }
        val (free, slow, jam) = Triple(TrafficLevel.FREE, TrafficLevel.SLOW, TrafficLevel.JAM)
        assertEquals(listOf(free, slow, slow, jam, jam), levels("Freeway", 1..5))
        assertEquals(listOf(free, free, slow, slow, jam, jam), levels("City/Taipei", 1..6))
        assertEquals(listOf(free, slow, jam), levels("City/Kaohsiung", 1..3))
    }

    @Test
    fun parsesLiveAndShapes() {
        val live = """{"UpdateTime":"2026-12-29T16:00:00+08:00","LiveTraffics":[
            {"SectionID":"A","CongestionLevel":"1"},
            {"SectionID":"B","CongestionLevel":"3"},
            {"SectionID":"C","CongestionLevel":"-99"},
            {"SectionID":"D"},
            {"SectionID":"E","CongestionLevel":"1","DataCollectTime":"2026-12-28T19:44:35+08:00"},
            {"SectionID":"F","CongestionLevel":"1","DataCollectTime":"2026-12-29T15:55:00+08:00"}]}"""
        // E 是前一天的資料，不算即時
        val levels = TdxTraffic.parseLive("Highway", live, java.time.Instant.parse("2026-12-29T08:00:00Z"))
        assertEquals(mapOf("A" to TrafficLevel.FREE, "B" to TrafficLevel.JAM, "F" to TrafficLevel.FREE), levels.mapValues { it.value.level })

        val shapes = """{"SectionShapes":[
            {"SectionID":"A","Geometry":"LINESTRING(121.50 25.03, 121.51 25.04)"},
            {"SectionID":"B","Geometry":"POINT(121.50 25.03)"}]}"""
        val parsed = TdxTraffic.parseShapes(shapes)
        assertEquals(setOf("A"), parsed.keys)
        assertEquals(LatLon(25.04, 121.51), parsed["A"]!!.last())
    }

    @Test
    fun sourcesIncludeOnlyCitiesWithData() {
        val taipei = TdxTraffic.sourcesFor(25.02, 121.49, 25.05, 121.52)
        assertEquals("City/Taipei", taipei.first())
        assertTrue("Freeway" in taipei && "Highway" in taipei)
        assertFalse(taipei.any { it.contains("Kaohsiung") })
    }

    /** 往北 1.1 公里的路線；路段在東側約 10 公尺 */
    private val north = listOf(LatLon(25.0, 121.5), LatLon(25.01, 121.5))
    private fun section(from: Double, to: Double, level: TrafficLevel, lon: Double = 121.5001) =
        TrafficSegment(listOf(LatLon(from, lon), LatLon(to, lon)), level)

    @Test
    fun trafficIsDrawnOnTheRouteItself() {
        val colored = TrafficArea.onRoute(listOf(section(25.002, 25.006, TrafficLevel.JAM), section(25.006, 25.01, TrafficLevel.FREE)), north)
        assertEquals(listOf(TrafficLevel.JAM), colored.map { it.level })
        assertTrue(colored.single().points.all { it.longitude == 121.5 })
        assertEquals(25.002, colored.single().points.first().latitude, 0.0003)
        assertEquals(25.006, colored.single().points.last().latitude, 0.0003)
    }

    @Test
    fun delayComesFromTheCurrentSpeed() {
        // 原本預估時速 40，現在 10：1.1 公里從 1.7 分鐘變成 6.6 分鐘
        val jam = TrafficSegment(listOf(LatLon(25.0, 121.5001), LatLon(25.01, 121.5001)), TrafficLevel.JAM, 10.0)
        val colored = TrafficArea.onRoute(listOf(jam), north) { 40.0 }
        assertEquals(5.0, colored.single().delayMinutes, 0.1)
        assertEquals(2.5, TrafficArea.delayAhead(colored, colored.single().toM / 2), 0.1)
        assertEquals(0.0, TrafficArea.delayAhead(colored, colored.single().toM), 0.01)
        // 沒有原本的預估就不算
        assertEquals(0.0, TrafficArea.onRoute(listOf(jam), north).single().delayMinutes, 0.0)
    }

    @Test
    fun oppositeAndCrossingRoadsAreIgnored() {
        val opposite = section(25.01, 25.0, TrafficLevel.JAM, lon = 121.4999)
        val crossing = TrafficSegment(listOf(LatLon(25.005, 121.49), LatLon(25.005, 121.51)), TrafficLevel.JAM)
        assertTrue(TrafficArea.onRoute(listOf(opposite, crossing), north).isEmpty())
        // 反向的比較近，仍然用同方向的
        val same = section(25.0, 25.01, TrafficLevel.SLOW, lon = 121.5002)
        assertEquals(listOf(TrafficLevel.SLOW), TrafficArea.onRoute(listOf(opposite, same), north).map { it.level })
    }

    @Test
    fun shortPiecesAreMerged() {
        val pieces = listOf(
            section(25.0, 25.004, TrafficLevel.JAM),
            section(25.004, 25.0045, TrafficLevel.SLOW),
            section(25.005, 25.01, TrafficLevel.JAM),
        )
        val colored = TrafficArea.onRoute(pieces, north)
        assertEquals(listOf(TrafficLevel.JAM), colored.map { it.level })
        assertEquals(north.first(), colored.single().points.first())
        assertEquals(north.last(), colored.single().points.last())
    }

    @Test
    fun shortJamNearTheStartIsKept() {
        // 2026-12-29 實機：全長 15 公里，出門 110 公尺後轉進西藏路，200 公尺的壅塞被併掉、整段是藍色
        val long = listOf(LatLon(25.0, 121.5), LatLon(25.14, 121.5))
        val colored = TrafficArea.onRoute(listOf(section(25.001, 25.0028, TrafficLevel.JAM)), long)
        assertEquals(listOf(TrafficLevel.JAM), colored.map { it.level })
        // 前面 110 公尺沒有資料，不能一起塗紅
        // 誤差：比對半徑 30 公尺加一步 20 公尺
        assertEquals(110.0, colored.single().fromM, 50.0)
        assertEquals(310.0, colored.single().toM, 50.0)
        // 一樣短的車多照舊併掉
        assertTrue(TrafficArea.onRoute(listOf(section(25.001, 25.0028, TrafficLevel.SLOW)), long).isEmpty())
    }

    @Test
    fun noteExplainsMissingTraffic() {
        assertNull(TdxTraffic.note(found = true, failures = emptyList()))
        assertEquals("這附近沒有 TDX 路況資料", TdxTraffic.note(found = false, failures = emptyList()))
        assertNull(TdxTraffic.note(found = true, failures = listOf("省道路段 HTTP 429")))
        assertEquals("查詢太密集，1 分鐘內自動再查", TdxTraffic.note(found = false, failures = listOf("省道即時 HTTP 429")))
        assertTrue(TdxTraffic.note(found = false, failures = listOf("國道路段 HTTP 401"))!!.startsWith("TDX 金鑰無效"))
        assertTrue(TdxTraffic.note(found = true, failures = listOf("臺北即時 HTTP 500"))!!.startsWith("部分查不到"))
    }
}
