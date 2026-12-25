package com.charlie.weather.data

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class RideComfortTest {
    private val start = LocalDateTime.of(2026, 1, 10, 8, 0)

    @After
    fun resetSpeed() {
        RideComfort.scooterKmh = RideComfort.DEFAULT_SCOOTER_KMH
    }

    private fun hour(time: LocalDateTime, temp: Double, mm: Double = 0.0, pop: Int = 0, wind: Double = 0.0) =
        HourlyForecast(time, temp, if (mm >= 0.5) 61 else 2, pop, mm, isDay = true, apparentTemperature = temp, windSpeed = wind)

    private fun weather(hours: List<HourlyForecast>) = Weather(
        current = CurrentConditions(start, hours.first().temperature, hours.first().temperature, 70, 10.0, true, 0.0, 2, 30, 1012.0, 5.0, 90, 10.0, 20_000.0, 1.0),
        hourly = hours,
        daily = emptyList(),
        utcOffsetSeconds = 8 * 3600,
        airQuality = null,
        fetchedAtMillis = 0,
    )

    private fun forecast(mode: TravelMode, w: Weather, departure: LocalDateTime = start): RouteForecast {
        val path = RoutePath(listOf(LatLon(25.08, 121.57), LatLon(25.03, 121.56)), 9.0, 30.0)
        val points = RoutePlanner.sample(path)
        val data = RouteData(
            City("a", "內湖區", "臺北市", 25.08, 121.57),
            City("b", "信義區", "臺北市", 25.03, 121.56),
            mode, path, points, points.map { w },
        )
        return RoutePlanner.evaluate(data, departure, departure)
    }

    @Test
    fun scooterFeelUsesConfiguredSpeedAndSuggestsLayers() {
        val w = weather((0..23).map { hour(start.withHour(0).plusHours(it.toLong()), 12.0) })
        RideComfort.scooterKmh = 50
        val feel = requireNotNull(RideComfort.feel(forecast(TravelMode.SCOOTER, w)))
        // 12°C、相對風速 50 km/h → 約 8.2°
        assertEquals(8.2, feel.feelsLike, 0.2)
        assertEquals(50.0, feel.speedKmh, 0.0)
        assertEquals(listOf("防風外套", "保暖手套"), feel.wear)
        assertEquals("不用帶雨衣", feel.rainGear)
    }

    @Test
    fun hotDayShowsHottestPoint() {
        val w = weather((0..23).map { h ->
            val t = start.withHour(0).plusHours(h.toLong())
            HourlyForecast(t, 30.0, 2, 0, 0.0, isDay = true, apparentTemperature = if (h == 8) 35.0 else 33.0)
        })
        val feel = requireNotNull(RideComfort.feel(forecast(TravelMode.SCOOTER, w)))
        assertTrue(feel.warm)
        assertEquals(35.0, feel.feelsLike, 0.01)
        assertEquals(30.0, feel.temperature, 0.01)
        assertTrue("記得補水" in feel.wear)
    }

    @Test
    fun carAndWalkHaveNoRidingFeel() {
        val w = weather((0..23).map { hour(start.withHour(0).plusHours(it.toLong()), 12.0) })
        assertNull(RideComfort.feel(forecast(TravelMode.CAR, w)))
        assertNull(RideComfort.feel(forecast(TravelMode.WALK, w)))
    }

    @Test
    fun wearFollowsColdestAndAddsWaterWhenHot() {
        assertEquals(listOf("厚外套", "保暖手套", "脖圍"), RideComfort.wear(5.0, 10.0))
        assertEquals(listOf("防風外套"), RideComfort.wear(17.0, 20.0))
        assertEquals(listOf("透氣短袖", "防曬袖套", "記得補水"), RideComfort.wear(30.0, 36.0))
    }

    @Test
    fun rainGearByRainLevel() {
        assertEquals("雨衣要帶", RideComfort.rainGear(RainLevel.WET, 80))
        assertEquals("雨衣放車廂備著", RideComfort.rainGear(RainLevel.DRY, 40))
        assertEquals("不用帶雨衣", RideComfort.rainGear(RainLevel.DRY, 10))
    }

    @Test
    fun wetRoadWhenItRainedInThePastThreeHours() {
        // 6、7 點下雨，8 點出發時已經停了
        val hours = (0..23).map { h ->
            val t = start.withHour(0).plusHours(h.toLong())
            hour(t, 16.0, mm = if (h == 6 || h == 7) 1.5 else 0.0, pop = if (h == 6 || h == 7) 80 else 0)
        }
        val hazards = forecast(TravelMode.SCOOTER, weather(hours), start.plusMinutes(10)).hazards
        val wet = hazards.filterIsInstance<RouteHazard.WetRoad>().single()
        assertEquals(3.0, wet.mm, 0.01)

        // 汽車不提醒
        assertTrue(forecast(TravelMode.CAR, weather(hours), start.plusMinutes(10)).hazards.none { it is RouteHazard.WetRoad })
        // 中午出發，雨已經停了 4 小時以上
        assertTrue(forecast(TravelMode.SCOOTER, weather(hours), start.withHour(12)).hazards.none { it is RouteHazard.WetRoad })
    }

    @Test
    fun drizzleDoesNotCount() {
        val hours = (0..23).map { h -> hour(start.withHour(0).plusHours(h.toLong()), 16.0, mm = if (h == 7) 0.2 else 0.0) }
        assertNull(RideComfort.recentRainMm(weather(hours), start))
    }
}
