package com.charlie.weather.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

class SkyCardTest {
    private val taipei = ZoneOffset.ofHours(8)

    @Test
    fun observedLabelShowsClockAndAge() {
        val observed = Instant.parse("2026-12-25T01:50:00Z")
        assertEquals("上午9:50 觀測・18 分鐘前", observedLabel(observed, Instant.parse("2026-12-25T02:08:00Z"), taipei))
        assertEquals("上午9:50 觀測・剛剛", observedLabel(observed, observed, taipei))
        assertEquals("上午9:50 觀測・1 小時 5 分鐘前", observedLabel(observed, Instant.parse("2026-12-25T02:55:00Z"), taipei))
    }
}
