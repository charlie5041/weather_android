package com.charlie.weather.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToLong

class NavStopsTest {
    private fun city(name: String, lat: Double, lon: Double) = City(name, name, "", lat, lon)

    /** 往東直走約 1 公里（緯度 25 度，經度 0.001 度約 101 公尺） */
    private val east = (0..10).map { LatLon(25.0, 121.5 + it * 0.001) }
    private val stop = LatLon(25.0, 121.505)

    @Test
    fun arrivesThenLeaves() {
        var p = StopProgress()
        // 還在 300 公尺外
        NavStops.advance(listOf(stop), p, LatLon(25.0, 121.502), passedStopM = -300.0).let { (next, event) ->
            assertNull(event)
            p = next
        }
        // 到了（40 公尺內）
        NavStops.advance(listOf(stop), p, LatLon(25.0, 121.5046), passedStopM = -40.0).let { (next, event) ->
            assertEquals(StopEvent.ARRIVED, event)
            assertTrue(next.atStop)
            assertEquals(0, next.done)
            p = next
        }
        // 停著、在加油站裡走動不算離開
        NavStops.advance(listOf(stop), p, LatLon(25.0005, 121.505), passedStopM = null).let { (next, event) ->
            assertNull(event)
            p = next
        }
        // 騎離 200 公尺：這站結束
        NavStops.advance(listOf(stop), p, LatLon(25.0, 121.507), passedStopM = 200.0).let { (next, event) ->
            assertEquals(StopEvent.LEFT, event)
            assertEquals(1, next.done)
            assertFalse(next.atStop)
        }
    }

    @Test
    fun skipsWhenRiddenPast() {
        // 停靠點在路旁 100 公尺外，沒有靠近就騎過去
        val aside = LatLon(25.0009, 121.505)
        val (p1, e1) = NavStops.advance(listOf(aside), StopProgress(), LatLon(25.0, 121.507), passedStopM = 200.0)
        assertNull(e1)
        assertEquals(0, p1.done)
        val (p2, e2) = NavStops.advance(listOf(aside), p1, LatLon(25.0, 121.509), passedStopM = 400.0)
        assertEquals(StopEvent.SKIPPED, e2)
        assertEquals(1, p2.done)
    }

    @Test
    fun noStopsNoEvents() {
        val (p, e) = NavStops.advance(emptyList(), StopProgress(), LatLon(25.0, 121.5), 0.0)
        assertNull(e)
        assertEquals(StopProgress(), p)
    }

    @Test
    fun stopPositionOnRoute() {
        val route = NavRoute(east, emptyList(), 1.0, 3.0, TravelMode.SCOOTER, stopIndices = listOf(5))
        val at = NavStops.stopAlongM(route, base = 0, k = 0)!!
        assertEquals(505.0, at, 10.0)
        // 路線是從第 1 個停靠點起規劃的：第 1 個在 stopIndices[0]
        assertEquals(at, NavStops.stopAlongM(route, base = 1, k = 1)!!, 1e-9)
        assertNull(NavStops.stopAlongM(route, base = 0, k = 1))
    }

    @Test
    fun dwellCountsStopsNotReached() {
        assertEquals(10.0, NavStops.dwellMinutes(2, StopProgress()), 1e-9)
        assertEquals(5.0, NavStops.dwellMinutes(2, StopProgress(done = 0, atStop = true)), 1e-9)
        assertEquals(0.0, NavStops.dwellMinutes(2, StopProgress(done = 2)), 1e-9)
    }

    @Test
    fun planInsertsNextOrReplacesDestination() {
        val a = city("A", 25.0, 121.5)
        val b = city("B", 25.0, 121.6)
        val home = city("家", 25.1, 121.5)
        val gas = city("加油站", 25.0, 121.55)
        assertEquals(listOf(gas, a) to home, StopPlanner.plan(listOf(a), home, gas, asDestination = false))
        assertEquals(listOf(a) to gas, StopPlanner.plan(listOf(a), home, gas, asDestination = true))
        assertNull(StopPlanner.plan(listOf(a, b, a), home, gas, asDestination = false))
        // 停靠點滿了還是可以換目的地
        assertEquals(listOf(a, b, a) to gas, StopPlanner.plan(listOf(a, b, a), home, gas, asDestination = true))
    }

    @Test
    fun valhallaStopsAreBreaks() {
        val body = JSONObject(Valhalla.request(LatLon(25.0, 121.5), LatLon(25.0, 121.51), TravelMode.SCOOTER, via = listOf(stop)))
        val locations = body.getJSONArray("locations")
        assertEquals(3, locations.length())
        assertEquals("break", locations.getJSONObject(1).getString("type"))
        assertFalse(locations.getJSONObject(0).has("type"))
    }

    private fun encode(points: List<LatLon>): String {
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
            val lat = (it.latitude * 1e6).roundToLong()
            val lon = (it.longitude * 1e6).roundToLong()
            put(lat - lastLat)
            put(lon - lastLon)
            lastLat = lat
            lastLon = lon
        }
        return sb.toString()
    }

    @Test
    fun parsesStopIndicesFromLegs() {
        fun m(type: Int, begin: Int) = JSONObject().put("type", type).put("begin_shape_index", begin)
        val leg1 = JSONObject().put("shape", encode(east.subList(0, 6))).put("maneuvers", JSONArray().put(m(1, 0)).put(m(4, 5)))
        val leg2 = JSONObject().put("shape", encode(east.subList(5, 11))).put("maneuvers", JSONArray().put(m(1, 0)).put(m(4, 5)))
        val json = JSONObject().put(
            "trip",
            JSONObject().put("status", 0).put("legs", JSONArray().put(leg1).put(leg2))
                .put("summary", JSONObject().put("length", 1.0).put("time", 180.0)),
        ).toString()
        val route = Valhalla.parse(json, TravelMode.SCOOTER)!!
        assertEquals(listOf(5), route.stopIndices)
        assertEquals(stop.longitude, route.points[5].longitude, 1e-6)
        // 中途的抵達與出發不唸：只剩出發與最後的抵達
        assertEquals(listOf(TurnKind.DEPART, TurnKind.ARRIVE), route.maneuvers.map { it.kind })
    }

    @Test
    fun distanceText() {
        assertEquals("1.2 公里", NavStops.distanceText(1234.0))
        assertEquals("350 公尺", NavStops.distanceText(356.0))
    }
}
