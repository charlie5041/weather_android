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
        assertEquals(mapOf("A" to TrafficLevel.FREE, "B" to TrafficLevel.JAM, "F" to TrafficLevel.FREE), levels)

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

    @Test
    fun alongRouteKeepsOnlySlowSegmentsOnTheRoute() {
        val path = listOf(LatLon(25.0, 121.5), LatLon(25.01, 121.5))
        val onRouteJam = TrafficSegment(listOf(LatLon(25.002, 121.5), LatLon(25.004, 121.5)), TrafficLevel.JAM)
        val onRouteFree = TrafficSegment(listOf(LatLon(25.002, 121.5), LatLon(25.004, 121.5)), TrafficLevel.FREE)
        val farJam = TrafficSegment(listOf(LatLon(25.002, 121.52), LatLon(25.004, 121.52)), TrafficLevel.JAM)
        assertEquals(listOf(onRouteJam), TrafficArea.alongRoute(listOf(onRouteJam, onRouteFree, farJam), path))
    }

    @Test
    fun noteExplainsMissingTraffic() {
        assertNull(TdxTraffic.note(found = true, failures = emptyList()))
        assertEquals("這附近沒有 TDX 路況資料", TdxTraffic.note(found = false, failures = emptyList()))
        assertNull(TdxTraffic.note(found = true, failures = listOf("省道路段 HTTP 429")))
        assertEquals("TDX 每分鐘次數已滿，1 分鐘後再查", TdxTraffic.note(found = false, failures = listOf("省道即時 HTTP 429")))
        assertTrue(TdxTraffic.note(found = false, failures = listOf("國道路段 HTTP 401"))!!.startsWith("TDX 金鑰無效"))
        assertTrue(TdxTraffic.note(found = true, failures = listOf("臺北即時 HTTP 500"))!!.startsWith("部分查不到"))
    }
}
