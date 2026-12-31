package com.charlie.weather.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutePlacesTest {
    /** 往東直走約 2 公里 */
    private val route = NavRoute((0..20).map { LatLon(25.0, 121.5 + it * 0.001) }, emptyList(), 2.0, 6.0, TravelMode.SCOOTER)

    private val sample = """
        {"elements":[
          {"type":"node","id":1,"lat":24.9997,"lon":121.5050,"tags":{"amenity":"fuel","name":"台塑 新埔加油站"}},
          {"type":"way","id":2,"center":{"lat":25.0006,"lon":121.5120},"tags":{"amenity":"fuel","brand":"中油"}},
          {"type":"node","id":3,"lat":25.0,"lon":121.5003,"tags":{"amenity":"fuel","name":"後面的"}},
          {"type":"node","id":4,"lat":25.03,"lon":121.51,"tags":{"amenity":"fuel","name":"太遠"}},
          {"type":"node","id":5,"lat":24.9997,"lon":121.5051,"tags":{"amenity":"fuel","name":"台塑 新埔加油站"}},
          {"type":"node","id":6,"lat":25.0002,"lon":121.5150,"tags":{"amenity":"fuel"}}
        ]}
    """.trimIndent()

    @Test
    fun parsesNamesAndCenters() {
        val found = RoutePlaces.parse(sample, PlaceCategory.FUEL)
        assertEquals(6, found.size)
        assertEquals("台塑 新埔加油站", found[0].first)
        // 沒有名字用品牌，再沒有用種類
        assertEquals("中油", found[1].first)
        assertEquals(25.0006, found[1].second.latitude, 1e-9)
        assertEquals("加油站", found[5].first)
    }

    @Test
    fun keepsOnlyAheadAndNearSortedByDistance() {
        val places = RoutePlaces.along(RoutePlaces.parse(sample, PlaceCategory.FUEL), route, hereAlongM = 100.0)
        // 「後面的」已經經過、「太遠」離路線 3 公里、重複的台塑只留一個
        assertEquals(listOf("台塑 新埔加油站", "中油", "加油站"), places.map { it.name })
        assertTrue(places.zipWithNext().all { (a, b) -> a.aheadM <= b.aheadM })
        val first = places[0]
        assertEquals(405.0, first.aheadM, 15.0)
        // 往東走，南邊是右手邊
        assertTrue(first.rightSide)
        assertFalse(places[1].rightSide)
        assertTrue(first.detail.contains("路右側"))
        assertTrue(places[1].detail.contains("離路線"))
    }

    @Test
    fun detourEstimate() {
        // 離路線 500 公尺：來回 1 公里，時速 20 公里約 3 分
        val p = RoutePlace("x", LatLon(25.0, 121.5), 1000.0, 500.0, true)
        assertEquals(3, p.detourMinutes)
        assertEquals(1, p.copy(offRouteM = 10.0).detourMinutes)
    }

    @Test
    fun queryCoversRouteAhead() {
        val line = RoutePlaces.queryLine(route, fromM = 500.0)
        assertTrue(line.first().longitude >= 121.505 - 1e-9)
        assertEquals(121.52, line.last().longitude, 1e-9)
        val q = RoutePlaces.query(line, PlaceCategory.PARKING)
        assertTrue(q.startsWith("[out:json]"))
        assertTrue(q.contains("""nwr["amenity"="motorcycle_parking"](around:1000,25.00000,121.50500"""))
        assertTrue(q.contains("""nwr["amenity"="parking"]["motorcycle"="yes"]"""))
        assertTrue(q.endsWith("out center 80;"))
    }

    @Test
    fun queryLineIsCapped() {
        val long = NavRoute((0..500).map { LatLon(25.0, 121.5 + it * 0.0005) }, emptyList(), 25.0, 60.0, TravelMode.SCOOTER)
        val line = RoutePlaces.queryLine(long, 0.0)
        assertTrue(line.size <= 41)
        assertEquals(long.points.last(), line.last())
    }
}
