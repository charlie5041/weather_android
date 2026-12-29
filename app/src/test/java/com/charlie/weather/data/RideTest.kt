package com.charlie.weather.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class RideTest {
    private val now = LocalDateTime.of(2026, 10, 6, 7, 0)
    private val home = City("a", "內湖區", "", 25.0, 121.5, label = "住家")
    private val work = City("b", "信義區", "", 25.1, 121.5, label = "公司")
    // 約 11 公里、60 分鐘的南北向直線
    private val path = RoutePath(listOf(LatLon(25.0, 121.5), LatLon(25.05, 121.5), LatLon(25.1, 121.5)), 11.1, 60.0)

    private fun weather(vararg pops: Int) = Weather(
        current = CurrentConditions(now, 25.0, 25.0, 70, 18.0, true, 0.0, 1, 30, 1012.0, 10.0, 90, 15.0, 20_000.0, 3.0),
        hourly = pops.mapIndexed { i, p -> HourlyForecast(now.plusHours(i.toLong()), 25.0, if (p >= 50) 61 else 2, p, 0.0, true) },
        daily = emptyList(),
        utcOffsetSeconds = 8 * 3600,
        airQuality = null,
        fetchedAtMillis = 0,
    )

    @Test
    fun progressProjectsOntoTheRoute() {
        val mid = RideTracker.progress(path, LatLon(25.05, 121.501))
        assertEquals(0.5, mid.fraction, 0.01)
        assertTrue(mid.offRouteKm < 0.2)
        assertEquals(5.55, mid.remainingKm, 0.1)
        // 偏離路線 2 公里
        assertTrue(RideTracker.progress(path, LatLon(25.05, 121.52)).offRouteKm > RideTracker.OFF_ROUTE_KM)
    }

    @Test
    fun shortRouteArrivesOnlyNearTheEnd() {
        // 600 公尺的路：剩 290 公尺不算抵達（實機走一半就被結束），剩 50 公尺內才算
        assertEquals(0.06, RideTracker.arriveKm(0.6), 1e-9)
        assertEquals(0.05, RideTracker.arriveKm(0.2), 1e-9)
        assertEquals(RideTracker.ARRIVE_KM, RideTracker.arriveKm(20.0), 1e-9)
    }

    @Test
    fun statusWarnsAboutRainAheadAndArrival() {
        val points = RoutePlanner.sample(path)
        // 前半段乾，後半段 8 點起會下雨
        val dry = weather(0, 0, 0)
        val wetLater = weather(0, 80, 80)
        val data = RouteData(home, work, TravelMode.SCOOTER, path, points, points.map { if (it.fraction >= 0.75) wetLater else dry })

        // 7:40 騎到一半：終點附近在 8 點後經過，會下雨
        val t = now.plusMinutes(40)
        val half = RideTracker.status(data, RideTracker.progress(path, LatLon(25.05, 121.5)), t)
        assertFalse(half.arrived)
        val rain = half.rainAhead!!
        assertTrue(rain.point.fraction >= 0.75)
        assertTrue(half.title, half.title.startsWith("約 "))
        assertEquals(java.time.Duration.between(t, rain.eta).toMinutes(), half.minutesToRain)
        assertTrue(half.text, half.text.contains("抵達"))

        // 沿路前方清單：有下雨、最後一項是抵達；雨區只含還沒經過的點
        val whole = RideTracker.whole(data, 0.5, t)
        val items = RideAhead.items(whole, 0.5, emptyList(), t)
        assertEquals(AheadKind.ARRIVE, items.last().kind)
        assertTrue(items.any { it.kind == AheadKind.RAIN })
        assertTrue(RideAhead.rainSpots(whole, 0.5).isNotEmpty())
        assertTrue(RideAhead.rainLines(whole, 0.5, null).isNotEmpty())
        // 已經在下雨：不說「開始下雨」
        assertTrue(RideAhead.items(whole, 0.5, emptyList(), t, rainingHere = true).none { it.title.startsWith("開始") })
        assertEquals("300 公尺", RideAhead.distanceLabel(0.304))
        assertEquals("1.2 公里", RideAhead.distanceLabel(1.24))
        assertEquals("165" to "公里", RideAhead.distanceParts(164.5))
        // 抵達改用轉彎指示的剩餘距離與時間（和底部一致）
        val nav = NavInstruction(TurnKind.RIGHT, 100.0, "右轉", null, null, null, 15_500.0, 28.0, 0.0)
        val synced = RideAhead.withNavArrival(items, nav, t).last()
        val at = t.plusMinutes(28)
        assertEquals(15.5, synced.km, 1e-9)
        assertEquals("約 %02d:%02d".format(at.hour, at.minute), synced.detail)

        // 已經在終點
        val done = RideTracker.status(data, RideTracker.progress(path, LatLon(25.0995, 121.5)), t)
        assertTrue(done.arrived)
        assertNull(done.rainAhead)

        // 整路都乾
        val allDry = data.copy(weathers = points.map { dry })
        assertEquals("前方不太會下雨", RideTracker.status(allDry, RideTracker.progress(path, LatLon(25.01, 121.5)), now).title)
    }

    @Test
    fun whileRainingOnlyHeavierRainIsAnnounced() {
        val points = RoutePlanner.sample(path)
        val data = RouteData(home, work, TravelMode.SCOOTER, path, points, points.map { weather(80, 80, 80) })
        val start = RideTracker.progress(path, LatLon(25.0, 121.5))
        // 2026-12-29 實機：畫面說下雨中，通知卻說「約 13 分鐘後可能下雨」
        val raining = RideTracker.status(data, start, now, rainingHere = true, hereMm = 3.6)
        assertEquals("下雨中，沿路都有雨", raining.title)
        assertNull(raining.rainAhead)

        val stop = RouteStop(points[0], now, "中正區", null, rainingNow = true, nowcastMm = 4.4)
        // 雨量站測到有雨不等於變大
        assertFalse(stop.heavierThan(3.6))
        assertFalse(stop.heavyRain)
        assertTrue(stop.copy(nowcastMm = 8.0).heavierThan(3.6))
        assertTrue(stop.copy(nowcastMm = 10.0).heavierThan(9.0))
        assertFalse(stop.copy(nowcastMm = 12.0).heavierThan(11.0))
    }

    @Test
    fun statusUsesTheSameNumbersAsTheScreen() {
        val points = RoutePlanner.sample(path)
        val data = RouteData(home, work, TravelMode.SCOOTER, path, points, points.map { weather(0, 0, 0) })
        val nav = NavInstruction(TurnKind.RIGHT, 100.0, "右轉", null, null, null, 15_500.0, 29.0, 0.0)
        val text = RideTracker.status(data, RideTracker.progress(path, LatLon(25.0, 121.5)), now, instruction = nav).text
        assertEquals("還有 15.5 公里，約 07:29 抵達", text)
    }

    @Test
    fun severalJamsAreListedWithoutPushingOutCameras() {
        val points = RoutePlanner.sample(path)
        val data = RouteData(home, work, TravelMode.CAR, path, points, points.map { weather(0, 0, 0) })
        val nav = NavAlong(NavRoute(path.points, emptyList(), 11.1, 60.0, TravelMode.CAR), 0.0)
        val jams = listOf(1_000.0, 3_000.0, 5_000.0).map { RouteTraffic(path.points, TrafficLevel.JAM, it, it + 500, 2.0) }
        val whole = RideTracker.whole(data, 0.0, now)
        val plain = RideAhead.items(whole, 0.0, emptyList(), now, nav = nav, traffic = jams)
        assertEquals(listOf(1.0, 3.0, 5.0), plain.filter { it.kind == AheadKind.JAM }.map { it.km })
        val cameras = listOf(6.0, 7.0).map {
            RouteCamera(SpeedCamera(LatLon(25.0 + it / 111, 121.5), "測試路", 50, null), it / 11.1, it)
        }
        val full = RideAhead.items(whole, 0.0, cameras, now, nav = nav, traffic = jams)
        assertEquals(RideAhead.MAX_ITEMS, full.size)
        assertEquals(2, full.count { it.kind == AheadKind.CAMERA })
        assertEquals(AheadKind.ARRIVE, full.last().kind)
    }
}
