package com.charlie.weather.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.roundToLong

class NavGuideTest {
    /** 測試用的折線編碼（和 Valhalla 一樣 6 位小數） */
    private fun encode(points: List<LatLon>, precision: Int = 6): String {
        val factor = Math.pow(10.0, precision.toDouble())
        val sb = StringBuilder()
        var lastLat = 0L
        var lastLon = 0L
        fun put(v: Long) {
            var x = if (v < 0) (v shl 1).inv() else v shl 1
            while (x >= 0x20) {
                sb.append(((0x20 or (x and 0x1f).toInt()) + 63).toChar())
                x = x shr 5
            }
            sb.append((x + 63).toInt().toChar())
        }
        points.forEach {
            val lat = (it.latitude * factor).roundToLong()
            val lon = (it.longitude * factor).roundToLong()
            put(lat - lastLat)
            put(lon - lastLon)
            lastLat = lat
            lastLon = lon
        }
        return sb.toString()
    }

    @Test
    fun decodesGoogleExample() {
        // Google 文件的範例（5 位小數）
        val pts = Valhalla.decodePolyline("_p~iF~ps|U_ulLnnqC_mqNvxq`@", 5)
        assertEquals(3, pts.size)
        assertEquals(38.5, pts[0].latitude, 1e-6)
        assertEquals(-120.2, pts[0].longitude, 1e-6)
        assertEquals(43.252, pts[2].latitude, 1e-6)
        assertEquals(-126.453, pts[2].longitude, 1e-6)
    }

    @Test
    fun roundTripsPrecision6() {
        val pts = listOf(LatLon(25.033964, 121.564468), LatLon(25.034, 121.5655), LatLon(25.0351, 121.5655))
        val back = Valhalla.decodePolyline(encode(pts), 6)
        assertEquals(pts.size, back.size)
        pts.zip(back).forEach { (a, b) ->
            assertEquals(a.latitude, b.latitude, 1e-6)
            assertEquals(a.longitude, b.longitude, 1e-6)
        }
    }

    /** 往東走約 330 公尺，右轉（往南）中正路約 220 公尺，抵達 */
    private val line = listOf(
        LatLon(25.0000, 121.5000),
        LatLon(25.0000, 121.5016),
        LatLon(25.0000, 121.5033),
        LatLon(24.9990, 121.5033),
        LatLon(24.9980, 121.5033),
    )

    private fun response(): String {
        fun m(type: Int, begin: Int, street: String?, toward: String? = null) = JSONObject()
            .put("type", type)
            .put("begin_shape_index", begin)
            .put("instruction", "x")
            .apply { if (street != null) put("street_names", JSONArray().put(street)) }
            .apply {
                if (toward != null) put("sign", JSONObject().put("exit_toward_elements", JSONArray().put(JSONObject().put("text", toward))))
            }
        val maneuvers = JSONArray()
            .put(m(1, 0, "民生路"))
            .put(m(10, 2, "中正路", "板橋"))
            .put(m(4, 4, null))
        val leg = JSONObject().put("shape", encode(line)).put("maneuvers", maneuvers)
        val trip = JSONObject()
            .put("status", 0)
            .put("legs", JSONArray().put(leg))
            .put("summary", JSONObject().put("length", 0.55).put("time", 90.0))
        return JSONObject().put("trip", trip).toString()
    }

    @Test
    fun parsesValhallaTrip() {
        val route = Valhalla.parse(response(), TravelMode.SCOOTER)
        assertNotNull(route)
        route!!
        assertEquals(5, route.points.size)
        assertEquals(3, route.maneuvers.size)
        assertEquals(TurnKind.RIGHT, route.maneuvers[1].kind)
        assertEquals("中正路", route.maneuvers[1].street)
        assertEquals("板橋", route.maneuvers[1].toward)
        assertEquals(1.5, route.durationMinutes, 1e-9)
        assertTrue(route.lengthM in 500.0..620.0)
    }

    @Test
    fun failedTripIsNull() {
        assertNull(Valhalla.parse("""{"trip":{"status":442,"legs":[]}}""", TravelMode.CAR))
        assertNull(Valhalla.parse("""{"error":"No path could be found"}""", TravelMode.CAR))
    }

    @Test
    fun costingFollowsTravelMode() {
        assertEquals("motor_scooter", Valhalla.costing(TravelMode.SCOOTER))
        assertEquals("auto", Valhalla.costing(TravelMode.CAR))
        assertEquals("bicycle", Valhalla.costing(TravelMode.BIKE))
        assertEquals("pedestrian", Valhalla.costing(TravelMode.WALK))
        val body = JSONObject(Valhalla.request(line.first(), line.last(), TravelMode.SCOOTER, heading = 90f))
        assertEquals("motor_scooter", body.getString("costing"))
        assertEquals(90.0, body.getJSONArray("locations").getJSONObject(0).getDouble("heading"), 1e-9)
    }

    @Test
    fun instructionBeforeTurn() {
        val route = Valhalla.parse(response(), TravelMode.SCOOTER)!!
        // 剛出發，在民生路上
        val start = NavGuide.instruction(route, LatLon(25.0000, 121.5002))!!
        assertEquals(TurnKind.RIGHT, start.kind)
        assertEquals("右轉 中正路", start.primary)
        assertEquals("往 板橋", start.toward)
        assertTrue("distance ${start.distanceM}", start.distanceM in 290.0..330.0)
        assertEquals(TurnKind.ARRIVE, start.thenKind)
        assertTrue(start.then!!.endsWith("後抵達目的地"))
        assertTrue(start.offRouteM < 5)
    }

    @Test
    fun instructionAfterTurnPointsToArrival() {
        val route = Valhalla.parse(response(), TravelMode.SCOOTER)!!
        val after = NavGuide.instruction(route, LatLon(24.9985, 121.5033))!!
        assertEquals(TurnKind.ARRIVE, after.kind)
        assertEquals("抵達目的地", after.primary)
        assertNull(after.then)
        assertTrue(after.distanceM in 40.0..70.0)
    }

    @Test
    fun offRouteDistance() {
        val route = Valhalla.parse(response(), TravelMode.SCOOTER)!!
        // 往北偏 200 公尺
        val off = NavGuide.instruction(route, LatLon(25.0018, 121.5010))!!
        assertTrue(off.offRouteM > NavGuide.OFF_ROUTE_M)
    }

    @Test
    fun distanceLabels() {
        assertEquals("350 公尺", NavGuide.distanceLabel(347.0))
        assertEquals("1.2 公里", NavGuide.distanceLabel(1180.0))
        assertEquals("10 公尺", NavGuide.distanceLabel(2.0))
        assertEquals("350" to "公尺", NavGuide.shortDistance(352.0))
        assertEquals("1.1" to "公里", NavGuide.shortDistance(1080.0))
    }

    @Test
    fun sunClockTaipei() {
        val tpe = ZoneId.of("Asia/Taipei")
        val taipei = LatLon(25.04, 121.56)
        fun at(h: Int, m: Int) = ZonedDateTime.of(2026, 12, 29, h, m, 0, 0, tpe).toInstant()
        // 台北 12 月底日落約 17:15、日出約 06:35
        assertFalse(SunClock.isNight(taipei, at(12, 0)))
        assertFalse(SunClock.isNight(taipei, at(17, 0)))
        assertTrue(SunClock.isNight(taipei, at(17, 35)))
        assertTrue(SunClock.isNight(taipei, at(6, 15)))
        assertFalse(SunClock.isNight(taipei, at(7, 0)))
    }

    @Test
    fun jamsAndCamerasAreMarkedOnTheMap() {
        val path = listOf(LatLon(25.0, 121.5), LatLon(25.1, 121.5))
        val traffic = listOf(RouteTraffic(path, TrafficLevel.JAM, 2_000.0, 3_000.0, 3.2))
        val markers = RideAhead.markers(emptyList(), listOf(SpeedCamera(path[0], "測試路", 60, null)), traffic, 0.0)
        assertEquals(listOf("測速 60", "壅塞"), markers.map { it.text })
        assertEquals(emptyList<RideMarker>(), RideAhead.markers(emptyList(), emptyList(), traffic, 3_000.0))
    }

    @Test
    fun firstPartStopsAtTheDistance() {
        val path = listOf(LatLon(25.0, 121.5), LatLon(25.01, 121.5), LatLon(25.02, 121.5))
        val part = Geo.firstPart(path, 1_658.55)
        assertEquals(3, part.size)
        assertEquals(25.015, part.last().latitude, 1e-4)
        assertEquals(emptyList<LatLon>(), Geo.firstPart(path, 0.0))
    }

    @Test
    fun roadNameIsPreferredOverItsNumber() {
        // 2026-12-29 模擬器：台北車站旁的路顯示「左轉 5」
        assertEquals("忠孝西路一段", Valhalla.street(JSONArray().put("5").put("忠孝西路一段")))
        assertEquals("5 號公路", Valhalla.street(JSONArray().put("5")))
        assertEquals("1甲 號公路", Valhalla.street(JSONArray().put("1甲")))
        assertEquals("", Valhalla.street(null))
    }
}
