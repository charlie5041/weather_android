package com.charlie.weather.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MaintenanceTest {
    private val hour = 3_600_000L
    private val day = 24 * hour

    /** [km] 公里、花 [minutes] 分鐘的一趟，終點在 [end] */
    private fun journey(id: String, start: Long, km: Double, minutes: Long, end: LatLon = LatLon(25.05, 121.55)) = Journey(
        id, start, start + minutes * 60_000, km,
        listOf(TrackPoint(start, 25.0, 121.5), TrackPoint(start + minutes * 60_000, end.latitude, end.longitude)),
    )

    @Test
    fun countsRidesAfterLastServiceButNotWalks() {
        val item = MaintenanceItem("oil", "機油", 1000, since = 10 * day, startKm = 100.0)
        val journeys = listOf(
            journey("before", 9 * day, 50.0, 60),
            journey("ride", 11 * day, 30.0, 45),
            journey("walk", 12 * day, 4.0, 60),
        )
        // 100（新增時填的）＋ 30；之前那趟與走路不算
        assertEquals(130.0, Maintenance.riddenKm(item, journeys), 0.001)
    }

    @Test
    fun dueSoonAndNotifyOncePerCycle() {
        val item = MaintenanceItem("oil", "機油", 1000, since = hour, startKm = 950.0)
        val soon = Maintenance.statuses(listOf(item), emptyList()).single()
        assertTrue(soon.soon)
        assertFalse(soon.due)

        val rides = listOf(journey("r", day, 80.0, 90))
        val due = Maintenance.statuses(listOf(item), rides)
        assertTrue(due.single().due)
        assertEquals(listOf(item), Maintenance.toNotify(due).map { it.item })

        val marked = Maintenance.markNotified(listOf(item), listOf(item))
        assertTrue(Maintenance.toNotify(Maintenance.statuses(marked, rides)).isEmpty())

        // 剛換好：重新算，下一輪又會通知
        val reset = Maintenance.reset(marked.single(), now = 2 * day)
        assertEquals(0.0, Maintenance.riddenKm(reset, rides), 0.0)
        assertFalse(reset.notifiedSince == reset.since)
    }

    @Test
    fun jsonRoundTrip() {
        val items = listOf(
            MaintenanceItem("a", "機油", 1000, 123L, 45.5, 0),
            MaintenanceItem("b", "輪胎", 15000, 456L, 0.0, 456L),
        )
        assertEquals(items, Maintenance.fromJson(Maintenance.toJson(items)))
        assertTrue(Maintenance.fromJson(null).isEmpty())
        assertTrue(Maintenance.fromJson("not json").isEmpty())
    }

    @Test
    fun parkingIsLatestJourneyEndUnlessHomeOldOrDismissed() {
        val now = 10 * day
        val office = LatLon(25.08, 121.57)
        val home = LatLon(25.00, 121.50)
        val toOffice = journey("2", now - 2 * hour, 12.0, 30, end = office)
        val older = journey("1", now - 5 * hour, 12.0, 30, end = home)
        val spot = Parking.spot(listOf(older, toOffice), homes = listOf(home), dismissedJourneyId = null, now = now)
        assertEquals("2", spot?.journeyId)
        assertEquals(office, spot?.position)

        assertNull(Parking.spot(listOf(toOffice), listOf(home), dismissedJourneyId = "2", now = now))
        assertNull(Parking.spot(listOf(toOffice), listOf(office), dismissedJourneyId = null, now = now))
        assertNull(Parking.spot(listOf(toOffice), emptyList(), dismissedJourneyId = null, now = now + 4 * day))
        assertTrue(Parking.navigationUri(spot!!).contains("travelmode=walking"))
    }

    @Test
    fun yearStatsOnlyCountsThatYear() {
        val zone = java.time.ZoneOffset.ofHours(8)
        fun at(y: Int, m: Int, d: Int) = java.time.LocalDateTime.of(y, m, d, 8, 0).toInstant(zone).toEpochMilli()
        val journeys = listOf(
            journey("a", at(2026, 3, 1), 20.0, 60),
            journey("b", at(2026, 11, 5), 55.5, 120),
            journey("c", at(2025, 12, 31), 99.0, 60),
        )
        val stats = YearStats.of(journeys, 2026, zone)
        assertEquals(2, stats.trips)
        assertEquals(75.5, stats.distanceKm, 0.001)
        assertEquals(3.0, stats.movingHours, 0.001)
        assertEquals(55.5, stats.longestKm, 0.001)
    }
}
