package com.charlie.weather.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/** Open-Meteo 查不到時，台灣路段改用氣象署鄉鎮預報；結果最後註明資料來源 */
class RouteFallbackTest {
    private val now = LocalDateTime.of(2026, 12, 25, 10, 20)

    private fun cwa(): CwaData {
        val start = LocalDateTime.of(2026, 12, 25, 9, 0)
        val temps = (0 until 6).associate { start.plusHours(it.toLong()) to 20.0 + it }
        val blocks = listOf(
            CwaBlock(start, start.plusHours(3), 20, null, "多雲"),
            CwaBlock(start.plusHours(3), start.plusHours(6), 80, null, "短暫陣雨"),
        )
        val daily = listOf(CwaDaily(LocalDate.of(2026, 12, 25), 25.0, 18.0, true, 60, null, "多雲短暫陣雨"))
        return CwaData(observation = null, forecast = CwaForecast("臺中市", "北區", temps, blocks, daily), alerts = emptyList())
    }

    @Test fun buildsHourlyFromTownshipForecast() {
        val w = cwaOnlyWeather(cwa(), 0L, now)
        assertNotNull(w)
        w!!
        assertEquals(6, w.hourly.size)
        assertEquals(20, w.hourly[0].precipitationProbability)
        assertEquals(80, w.hourly[4].precipitationProbability)
        assertEquals(23.0, w.hourly[3].temperature, 0.01)
        assertEquals("北區", w.cwa?.township)
        val hour = RoutePlanner.nearestHour(w, now.plusHours(2))
        assertEquals(80, hour?.precipitationProbability)
    }

    @Test fun noTownshipForecastMeansNoFallback() {
        assertNull(cwaOnlyWeather(CwaData(null, null, emptyList()), 0L, now))
        assertNull(cwaOnlyWeather(null, 0L, now))
    }

    @Test fun sourceNoteNamesProviders() {
        assertEquals("天氣資料：Open-Meteo", weatherSourceNote(listOf(WeatherSource.OPEN_METEO, WeatherSource.OPEN_METEO)))
        assertEquals("天氣資料：Open-Meteo、中央氣象署", weatherSourceNote(listOf(WeatherSource.OPEN_METEO_CWA)))
        assertNull(weatherSourceNote(emptyList()))
    }

    @Test fun sourceNoteExplainsFallback() {
        val note = weatherSourceNote(listOf(WeatherSource.CWA_ONLY, WeatherSource.CWA_ONLY, null))!!
        assertTrue(note, note.startsWith("天氣資料：中央氣象署（Open-Meteo 暫時查不到"))
        assertTrue(note, note.contains("3 個點中有 2 個"))
        assertTrue(note, note.contains("1 個點查不到天氣"))
    }
}
