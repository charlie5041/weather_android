package com.charlie.weather.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackReplayTest {
    private val t0 = 1_760_000_000_000L

    private fun pt(sec: Long, lat: Double) = TrackPoint(t0 + sec * 1000, lat, 121.5)

    @Test
    fun needsTwoPoints() {
        assertNull(TrackReplay.of(emptyList()))
        assertNull(TrackReplay.of(listOf(pt(0, 25.0))))
    }

    @Test
    fun startAndEndMatchTrack() {
        val r = TrackReplay.of(listOf(pt(0, 25.0), pt(60, 25.01), pt(120, 25.02)))!!
        assertEquals(25.0, r.at(0.0).position.latitude, 1e-9)
        assertEquals(25.02, r.at(1.0).position.latitude, 1e-9)
        assertEquals(t0 + 120_000, r.at(1.0).time)
        assertEquals(r.totalKm, r.at(1.0).km, 1e-9)
    }

    @Test
    fun longStopIsShortened() {
        // 騎 2 分鐘、原地停 1 小時（吃飯或暫停）、再騎 2 分鐘
        val r = TrackReplay.of(listOf(pt(0, 25.0), pt(120, 25.01), pt(3720, 25.01), pt(3840, 25.02)))!!
        assertTrue(r.timed)
        // 停留只算 20 秒，整條時間軸約 4 分 20 秒
        assertEquals(260_000.0, r.axisMs, 1.0)
        // 進度一半時已經過了停留點，正在第二段
        val mid = r.at(0.5)
        assertEquals(25.01, mid.position.latitude, 1e-9)
        assertTrue(r.at(0.6).position.latitude > 25.01)
    }

    @Test
    fun fasterSegmentPlaysFaster() {
        // 前 1.1 公里花 4 分鐘、後 1.1 公里花 1 分鐘：播到一半時還在前段
        val r = TrackReplay.of(listOf(pt(0, 25.0), pt(240, 25.01), pt(300, 25.02)))!!
        val f = r.at(0.5)
        assertEquals(0, f.index)
        assertTrue(f.position.latitude < 25.01)
        assertEquals(t0 + 150_000, f.time)
    }

    @Test
    fun brokenTimesFallBackToDistance() {
        // 時間全部一樣（例如 GPX 每點同一個時間）：依距離等速播
        val r = TrackReplay.of(listOf(pt(0, 25.0), pt(0, 25.01), pt(0, 25.03)))!!
        assertFalse(r.timed)
        assertNull(r.at(0.5).time)
        assertEquals(r.totalKm / 2, r.at(0.5).km, 1e-6)
    }

    @Test
    fun playbackLengthStaysReasonable() {
        fun trip(minutes: Long) = TrackReplay.of(listOf(pt(0, 25.0), pt(minutes * 60, 25.0 + minutes * 0.004)))!!
        // 21 分鐘約 14 秒，5 小時 18 分最多 40 秒
        assertEquals(14_100L, trip(21).playbackMs)
        assertEquals(TrackReplay.MAX_PLAYBACK_MS, trip(318).playbackMs)
        assertTrue(trip(3).playbackMs >= TrackReplay.MIN_PLAYBACK_MS)
    }

    @Test
    fun traveledEndsAtCurrentPosition() {
        val r = TrackReplay.of(listOf(pt(0, 25.0), pt(60, 25.01), pt(120, 25.02)))!!
        val f = r.at(0.75)
        val done = r.traveled(f)
        assertEquals(3, done.size)
        assertEquals(f.position, done.last())
    }
}
