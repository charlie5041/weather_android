package com.charlie.weather.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceMatchTest {
    private val home = City("addr_h", "內湖區", "臺北市內湖區", 25.08, 121.57, label = "住家")
    private val work = City("addr_w", "信義區", "臺北市信義區", 25.03, 121.56, label = "公司", address = "臺北市信義區松仁路100號")
    private val gym = City("addr_g", "大安區", "臺北市大安區", 25.02, 121.54, label = "健身房")
    private val taipei = City("taipei", "臺北市", "臺灣", 25.04, 121.51)
    private val commute = FavoriteRoute("r1", "住家 → 公司", home, work, TravelMode.SCOOTER)

    @Test
    fun companyFoundInMyPlaces() {
        assertEquals(listOf(work), VoiceRoute.matchPlaces("公司", listOf(taipei, home, work), emptyList()))
    }

    @Test
    fun companyFoundInRouteWhenMyPlacesEmpty() {
        assertEquals(listOf(work), VoiceRoute.matchPlaces("公司", listOf(taipei), listOf(commute)))
    }

    @Test
    fun synonymsMatch() {
        assertEquals(listOf(home), VoiceRoute.matchPlaces("家", listOf(home, work), emptyList()))
        assertEquals(listOf(work), VoiceRoute.matchPlaces("上班", listOf(home, work), emptyList()))
    }

    @Test
    fun partialNameAndAddressMatch() {
        assertEquals(listOf(gym), VoiceRoute.matchPlaces("健身", listOf(gym, home), emptyList()))
        assertEquals(listOf(work), VoiceRoute.matchPlaces("松仁路", listOf(work), emptyList()))
        assertEquals(listOf(taipei), VoiceRoute.matchPlaces("台北市", listOf(taipei), emptyList()))
    }

    @Test
    fun samePlaceListedOnceAndBlankQueryEmpty() {
        assertEquals(listOf(work), VoiceRoute.matchPlaces("公司", listOf(work), listOf(commute), listOf(work)))
        assertTrue(VoiceRoute.matchPlaces("  ", listOf(work), listOf(commute)).isEmpty())
    }
}
