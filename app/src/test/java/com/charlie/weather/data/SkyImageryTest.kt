package com.charlie.weather.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class SkyImageryTest {
    @Test
    fun radarTimeFromMetadata() {
        // 2026-12-25 實際下載的 O-A0058-003.json（節錄）
        val json = """{"cwaopendata":{"dataid":"O-A0058-003","dataset":{"datasetInfo":{"parameterSet":{"LongitudeRange":"118.0-124.0","LatitudeRange":"20.5-26.5","ImageDimension":"3600x3600"}},"resource":{"mimeType":"image/png","ProductURL":"https://cwaopendata.s3.ap-northeast-1.amazonaws.com/Observation/O-A0058-003.png"},"DateTime":"2026-12-25T09:50:00+08:00"}}}"""
        assertEquals(LocalDateTime.of(2026, 12, 25, 9, 50), CwaRadarImage.parseTime(json))
        assertNull(CwaRadarImage.parseTime("{}"))
    }

    @Test
    fun satelliteTimeFromMetadata() {
        val json = """{"cwaopendata":{"dataset":{"GeoInfo":{"LongitudeRange":"102.0-155.0","LatitudeRange":"0.0-50.0"},"ObsTime":{"Datetime":"2026-12-25T09:50:00+08:00"},"Resource":{"ResourceDesc":"高解析東亞紅外線彩色衛星雲圖"}}}}"""
        assertEquals(LocalDateTime.of(2026, 12, 25, 9, 50), CwaSatelliteImage.parseTime(json))
    }

    @Test
    fun radarCoversTaiwanAndOutlyingIslands() {
        assertTrue(CwaRadarImage.covers(25.04, 121.56)) // 台北
        assertTrue(CwaRadarImage.covers(21.95, 120.80)) // 墾丁
        assertTrue(CwaRadarImage.covers(24.43, 118.32)) // 金門
        assertTrue(CwaRadarImage.covers(26.16, 119.95)) // 馬祖
        assertFalse(CwaRadarImage.covers(35.68, 139.69)) // 東京
        assertFalse(CwaRadarImage.covers(22.32, 114.17)) // 香港
    }

    @Test
    fun radarPositionMatchesImageGrid() {
        // 圖是經緯度等距：台北在 (2136, 876) / 3600
        val (x, y) = CwaRadarImage.position(25.04, 121.56)
        assertEquals(2136 / 3600f, x, 0.001f)
        assertEquals(876 / 3600f, y, 0.001f)
    }

    @Test
    fun satelliteCoversEastAsiaOnly() {
        assertTrue(CwaSatelliteImage.covers(25.04, 121.56))
        assertTrue(CwaSatelliteImage.covers(35.68, 139.69)) // 東京
        assertTrue(CwaSatelliteImage.covers(13.75, 100.50)) // 曼谷
        assertFalse(CwaSatelliteImage.covers(51.51, -0.13)) // 倫敦
        assertFalse(CwaSatelliteImage.covers(40.71, -74.0)) // 紐約
    }

    @Test
    fun parsesRainViewerFramesOldestFirst() {
        val json = """{"version":"2.0","generated":1609402525,"host":"https://tilecache.rainviewer.com","radar":{"past":[{"time":1609402200,"path":"/v2/radar/1609402200"},{"time":1609401600,"path":"/v2/radar/1609401600"}],"nowcast":[]},"satellite":{"infrared":[]}}"""
        val frames = RainViewer.parseFrames(json)!!
        assertEquals("https://tilecache.rainviewer.com", frames.host)
        assertEquals(listOf(1609401600L, 1609402200L), frames.past.map { it.time })
        assertEquals(
            "https://tilecache.rainviewer.com/v2/radar/1609402200/256/7/107/54/2/1_1.png",
            RainViewer.tileUrl(frames.host, frames.past.last(), MapTile(7, 107, 54)),
        )
        assertEquals(
            "https://tilecache.rainviewer.com/v2/coverage/0/256/7/107/54/0/0_0.png",
            RainViewer.coverageUrl(frames.host, MapTile(7, 107, 54)),
        )
    }

    @Test
    fun emptyRainViewerResponseIsNull() {
        assertNull(RainViewer.parseFrames("""{"host":"h","radar":{"past":[]}}"""))
        assertNull(RainViewer.parseFrames("not json"))
    }

    @Test
    fun cwaWebFrameUrlsMatchTheWebsite() {
        // 2026-12-25 在氣象署網站實際下載成功的檔名
        val t = LocalDateTime.of(2026, 12, 25, 10, 50)
        assertEquals("https://www.cwa.gov.tw/Data/radar/CV1_TW_1000_202612251050.png", CwaWebFrames.radarUrl(t))
        assertEquals(
            "https://www.cwa.gov.tw/Data/satellite/LCC_IR1_CR_1000/LCC_IR1_CR_1000-2026-12-25-10-50.jpg",
            CwaWebFrames.satelliteUrl(t),
        )
    }

    @Test
    fun frameTimesGoBackFromLatestOldestFirst() {
        val latest = LocalDateTime.of(2026, 12, 25, 0, 10)
        val radar = CwaWebFrames.frameTimes(latest, CwaWebFrames.RADAR_FRAMES, CwaWebFrames.RADAR_STEP_MINUTES)
        assertEquals(13, radar.size)
        assertEquals(LocalDateTime.of(2026, 12, 24, 22, 10), radar.first()) // 跨日
        assertEquals(latest, radar.last())
        val sat = CwaWebFrames.frameTimes(latest, CwaWebFrames.SATELLITE_FRAMES, CwaWebFrames.SATELLITE_STEP_MINUTES)
        assertEquals(listOf(22 * 60 + 10, 22 * 60 + 30, 22 * 60 + 50, 23 * 60 + 10, 23 * 60 + 30, 23 * 60 + 50, 10), sat.map { it.hour * 60 + it.minute })
        // 不是整 10 分的時間先往下取整
        assertEquals(LocalDateTime.of(2026, 12, 25, 10, 50), CwaWebFrames.frameTimes(LocalDateTime.of(2026, 12, 25, 10, 57, 30), 1, 10).single())
    }
}
