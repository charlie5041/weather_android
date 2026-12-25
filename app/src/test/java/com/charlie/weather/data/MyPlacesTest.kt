package com.charlie.weather.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MyPlacesTest {
    private val home = City("addr_h", "內湖區", "臺北市內湖區", 25.08, 121.57, label = "住家")
    private val work = City("addr_w", "信義區", "臺北市信義區", 25.03, 121.56, label = "公司")
    private val taipei = City("taipei", "臺北市", "臺灣", 25.04, 121.51)
    private val here = City("current", "目前位置", "", 25.0, 121.5, isCurrentLocation = true, label = "目前位置")
    private val commute = FavoriteRoute("r1", "住家 → 公司", home, work, TravelMode.CAR)

    @Test
    fun placesDeletedFromListButUsedByRouteAreMissing() {
        assertEquals(listOf(home, work), MyPlaces.missingFromRoutes(listOf(taipei), listOf(commute)))
    }

    @Test
    fun nothingMissingWhenPlacesStillSaved() {
        assertTrue(MyPlaces.missingFromRoutes(listOf(taipei, home, work), listOf(commute)).isEmpty())
    }

    @Test
    fun reAddedPlaceWithNewIdOrSameNameIsNotMissing() {
        val sameSpot = home.copy(id = "addr_new")
        val moved = home.copy(id = "addr_moved", latitude = 24.0, longitude = 120.6)
        assertEquals(listOf(work), MyPlaces.missingFromRoutes(listOf(sameSpot), listOf(commute)))
        assertEquals(listOf(work), MyPlaces.missingFromRoutes(listOf(moved), listOf(commute)))
    }

    @Test
    fun ignoresUnlabeledAndCurrentLocationEndpoints() {
        val route = FavoriteRoute("r2", "目前位置 → 臺北市", here, taipei, TravelMode.SCOOTER, via = listOf(home))
        assertEquals(listOf(home, work), MyPlaces.missingFromRoutes(emptyList(), listOf(route, commute)))
    }

    @Test
    fun missingPlacesStillBecomePrivacyZones() {
        val zones = SharePrivacy.zonesFrom(listOf(taipei) + MyPlaces.missingFromRoutes(listOf(taipei), listOf(commute)), setOf("addr_w"), 200)
        assertEquals(listOf(PrivacyZone(LatLon(25.08, 121.57), 200.0)), zones)
    }
}
