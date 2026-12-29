package com.charlie.weather.data

import com.charlie.weather.data.VoiceRoute.Place
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceRouteTest {
    private val home = City("addr_h", "內湖區", "臺北市內湖區", 25.08, 121.57, label = "住家")
    private val work = City("addr_w", "信義區", "臺北市信義區", 25.03, 121.56, label = "公司")
    private val gym = City("addr_g", "大安區", "臺北市大安區", 25.02, 121.54, label = "健身房")
    private val taipei = City("taipei", "臺北市", "臺灣", 25.04, 121.51)
    private val here = City("current_location", "目前位置", "", 25.0, 121.5, isCurrentLocation = true)
    private val places = listOf(here, taipei, home, work, gym)
    private val goWork = FavoriteRoute("r1", "上班", home, work, TravelMode.CAR)
    private val goHome = FavoriteRoute("r2", "下班", work, home, TravelMode.CAR)

    @Test
    fun parsesFromAndTo() {
        assertEquals(VoiceRoute.Spoken("住家", "公司", null), VoiceRoute.parse("從住家到公司"))
        assertEquals(VoiceRoute.Spoken("板橋車站", "淡水", null), VoiceRoute.parse("從 板橋車站 到 淡水。"))
        assertEquals(VoiceRoute.Spoken("公司", "家", null), VoiceRoute.parse("公司回家"))
        assertEquals(VoiceRoute.Spoken("家裡", "台北101", TravelMode.SCOOTER), VoiceRoute.parse("家裡去台北一零一，騎機車"))
    }

    @Test
    fun destinationOnly() {
        assertEquals(VoiceRoute.Spoken(null, "日月潭", null), VoiceRoute.parse("去日月潭"))
        assertEquals(VoiceRoute.Spoken(null, "家", null), VoiceRoute.parse("回家"))
        assertEquals(VoiceRoute.Spoken(null, "中山公園", TravelMode.WALK), VoiceRoute.parse("走路去中山公園"))
        assertEquals(VoiceRoute.Spoken(null, "淡水", null), VoiceRoute.parse("我要去淡水的沿路天氣"))
        assertEquals(VoiceRoute.Spoken(null, "中山公園", null), VoiceRoute.parse("中山公園"))
    }

    @Test
    fun travelModes() {
        assertEquals(TravelMode.BIKE, VoiceRoute.parse("騎腳踏車去淡水").mode)
        assertEquals(TravelMode.CAR, VoiceRoute.parse("開車去淡水").mode)
        assertEquals(TravelMode.SCOOTER, VoiceRoute.parse("去淡水 摩托車").mode)
        assertNull(VoiceRoute.parse("去淡水").mode)
    }

    @Test
    fun normalizesChineseDigitsOnlyInRuns() {
        assertEquals("台北101", VoiceRoute.normalize("臺北 一零一"))
        assertEquals("中山一路", VoiceRoute.normalize("中山一路"))
    }

    @Test
    fun resolvesMyPlacesAndAliases() {
        val plan = VoiceRoute.resolve("從家裡到健身房", places, emptyList())!!
        assertEquals(Place.Known(home), plan.from)
        assertEquals(Place.Known(gym), plan.to)
    }

    @Test
    fun unspokenStartIsCurrentLocationAndUnknownPlaceIsSearched() {
        val plan = VoiceRoute.resolve("去台北101", places, emptyList())!!
        assertEquals(Place.Here, plan.from)
        assertEquals(Place.Search("台北101"), plan.to)
    }

    @Test
    fun favoriteRouteByName() {
        val plan = VoiceRoute.resolve("上班", places, listOf(goWork, goHome))!!
        assertEquals(goWork, plan.favorite)
        assertEquals(TravelMode.CAR, plan.mode)
        assertEquals(goHome, VoiceRoute.resolve("下班", places, listOf(goWork, goHome))!!.favorite)
    }

    @Test
    fun favoriteRouteByEndpointsKeepsSpokenMode() {
        val plan = VoiceRoute.resolve("住家到公司那條，騎機車", places, listOf(goWork, goHome))!!
        assertEquals(goWork, plan.favorite)
        assertEquals(TravelMode.SCOOTER, plan.mode)
    }

    @Test
    fun homeAliasWithoutFavorites() {
        val plan = VoiceRoute.resolve("回家", places, emptyList())!!
        assertEquals(Place.Here, plan.from)
        assertEquals(Place.Known(home), plan.to)
    }

    @Test
    fun placesFromFavoritesAndRecent() {
        val parents = City("addr_p", "北屯區", "臺中市北屯區", 24.18, 120.69, label = "爸媽家")
        val trip = FavoriteRoute("r3", "回爸媽家", home, parents, TravelMode.CAR)
        assertEquals(Place.Known(parents), VoiceRoute.resolve("從公司到爸媽家", places, listOf(trip))!!.to)
        val recent = City("r_station", "板橋車站", "新北市板橋區", 25.01, 121.46)
        assertEquals(Place.Known(recent), VoiceRoute.resolve("去板橋車站", places, emptyList(), listOf(recent))!!.to)
    }

    @Test
    fun hereWordsAndEmpty() {
        assertEquals(Place.Here, VoiceRoute.resolve("從這裡到淡水", places, emptyList())!!.from)
        assertNull(VoiceRoute.resolve("騎機車", places, emptyList()))
    }
}
