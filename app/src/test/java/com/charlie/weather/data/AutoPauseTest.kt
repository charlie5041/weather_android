package com.charlie.weather.data

import org.junit.Assert.assertEquals
import org.junit.Test

class AutoPauseTest {
    @Test
    fun defaultKeepsOldTimes() {
        assertEquals(5, AutoPause.minutes(0, recordOnly = true))
        assertEquals(10, AutoPause.minutes(0, recordOnly = false))
    }

    @Test
    fun chosenMinutesApplyToBothModes() {
        assertEquals(3, AutoPause.minutes(3, recordOnly = true))
        assertEquals(3, AutoPause.minutes(3, recordOnly = false))
        assertEquals(15 * 60_000L, AutoPause.ms(15, recordOnly = false))
    }

    @Test
    fun labels() {
        assertEquals("預設", AutoPause.label(0))
        assertEquals("10", AutoPause.label(10))
    }
}
