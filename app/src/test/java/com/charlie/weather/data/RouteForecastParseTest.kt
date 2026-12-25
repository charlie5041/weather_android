package com.charlie.weather.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/** 沿途預報只查少數變數（省 Open-Meteo 額度），parse 要能讀缺欄位的回應 */
class RouteForecastParseTest {
    private val json = """
        {"utc_offset_seconds":28800,
         "current":{"time":"2026-12-25T10:00","weather_code":3},
         "hourly":{"time":["2026-12-25T10:00","2026-12-25T11:00"],
           "temperature_2m":[20.1,21.0],"weather_code":[3,61],"precipitation_probability":[10,70],
           "precipitation":[0.0,1.2],"is_day":[1,1],"relative_humidity_2m":[80,85],
           "apparent_temperature":[19.5,20.0],"wind_speed_10m":[10,12],"wind_gusts_10m":[20,25],"uv_index":[2,1]},
         "daily":{"time":["2026-12-25"],"sunrise":["2026-12-25T06:40"],"sunset":["2026-12-25T17:12"]}}
    """.trimIndent()

    @Test fun parsesRouteShapedResponse() {
        val w = WeatherApi.parse(json, null, 0L)
        assertEquals(2, w.hourly.size)
        assertEquals(70, w.hourly[1].precipitationProbability)
        assertEquals(1, w.daily.size)
        assertEquals(LocalDateTime.parse("2026-12-25T17:12"), w.daily[0].sunset)
        assertTrue(w.current.temperature.isNaN())
    }
}
