package com.charlie.weather.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 圖層順序取自 OpenFreeMap 的 positron 與 dark 樣式（2026-12-29） */
class RideMapLayersTest {
    @Test
    fun darkRouteIsAboveRoadsAndBelowRoadNames() {
        val dark = listOf(
            "water" to false, "water_name" to true, "building" to false, "highway_minor" to false,
            "highway_motorway_inner" to false, "road_oneway" to true, "railway_dashline" to false,
            "highway_name_other" to true, "highway_name_motorway" to true, "boundary_state" to false, "place_city" to true,
        )
        assertEquals("railway_dashline", routeAnchor(dark))
    }

    @Test
    fun lightRouteIsAboveBridges() {
        val light = listOf(
            "building" to false, "highway_minor" to false, "highway_motorway_bridge_inner" to false,
            "boundary_3" to false, "waterway_line_label" to true, "highway-name-minor" to true,
        )
        assertEquals("highway_motorway_bridge_inner", routeAnchor(light))
    }

    @Test
    fun unknownStyleFallsBack() {
        assertEquals("land", routeAnchor(listOf("land" to false, "names" to true)))
        assertNull(routeAnchor(emptyList()))
    }
}
