package com.charlie.weather.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteMatchTest {
    private fun nav(points: List<LatLon>) = NavRoute(points, emptyList(), 0.0, 0.0, TravelMode.SCOOTER)

    private fun line(lat: Double, fromLon: Double, toLon: Double, n: Int = 50) =
        (0..n).map { LatLon(lat, fromLon + (toLon - fromLon) * it / n) }

    @Test
    fun sameRoadIsNotDifferent() {
        val weather = line(25.0, 121.0, 121.2)
        val path = RoutePath(weather, nav(weather).lengthM / 1000, 20.0)
        assertFalse(RouteMatch.differs(path, nav(weather)))
    }

    @Test
    fun parallelRoadFarAwayIsDifferent() {
        val weather = line(25.0, 121.0, 121.2)
        val path = RoutePath(weather, nav(weather).lengthM / 1000, 20.0)
        // 往北約 3 公里的另一條路
        val other = listOf(weather.first()) + line(25.027, 121.0, 121.2) + listOf(weather.last())
        assertTrue(RouteMatch.differs(path, nav(other)))
    }

    @Test
    fun rerouteOnTheSameRoadIsNotDifferent() {
        val weather = line(25.0, 121.0, 121.2)
        val path = RoutePath(weather, nav(weather).lengthM / 1000, 20.0)
        // 中途重新規劃：只剩後半段
        assertFalse(RouteMatch.differs(path, nav(line(25.0, 121.1, 121.2))))
    }
}
