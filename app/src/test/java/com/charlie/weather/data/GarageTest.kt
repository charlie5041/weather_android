package com.charlie.weather.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class GarageTest {
    private val hour = 3_600_000L
    private val day = 24 * hour

    private fun ride(id: String, start: Long, km: Double, minutes: Long = 60) = Journey(
        id, start, start + minutes * 60_000, km,
        listOf(TrackPoint(start, 25.0, 121.5), TrackPoint(start + minutes * 60_000, 25.1, 121.6)),
    )

    private fun fuel(id: String, time: Long, odo: Double?, liters: Double?, cost: Int = 0, full: Boolean = true) =
        CarRecord(id, RecordKind.FUEL, time, odoKm = odo, liters = liters, cost = cost, fullTank = full)

    @Test
    fun odometerIsLastReadingPlusLaterRides() {
        val journeys = listOf(ride("before", day, 20.0), ride("after", 3 * day, 30.0), ride("walk", 4 * day, 3.0))
        assertNull(Garage.odometerKm(null, journeys))
        assertEquals(26_030.0, Garage.odometerKm(Odometer(26_000.0, 2 * day), journeys)!!, 0.001)
    }

    @Test
    fun firstCalibrationKeepsRemainingThenCorrectionsCountUnrecordedKm() {
        val journeys = listOf(ride("r1", 2 * day, 100.0))
        val oil = MaintenanceItem("oil", "機油", 1000, since = day, startKm = 200.0)
        var data = GarageData(items = listOf(oil))
        // 足跡算：200＋100＝300
        assertEquals(300.0, Garage.statuses(data, journeys).single().riddenKm, 0.001)

        // 第一次設定里程表：剩餘里程不變
        data = Garage.setOdometer(data, journeys, 26_000.0, at = 3 * day)
        assertEquals(25_700.0, data.items.single().lastOdoKm!!, 0.001)
        assertEquals(300.0, Garage.statuses(data, journeys).single().riddenKm, 0.001)

        // 之後騎了 50（有記錄），加油時看到里程表是 26,120：差的 70 公里是沒記錄的，也算進保養
        val later = journeys + ride("r2", 4 * day, 50.0)
        assertEquals(26_050.0, Garage.odometerKm(data, later)!!, 0.001)
        data = Garage.addRecord(data, later, fuel("f1", 5 * day, 26_120.0, 8.0))
        assertEquals(26_120.0, Garage.odometerKm(data, later)!!, 0.001)
        assertEquals(420.0, Garage.statuses(data, later).single().riddenKm, 0.001)
    }

    @Test
    fun serviceRecordResetsPickedItemsAtThatReading() {
        val oil = MaintenanceItem("oil", "機油", 1000, since = 0, startKm = 900.0)
        val tyre = MaintenanceItem("tyre", "輪胎", 10_000, since = 0, startKm = 5_000.0)
        var data = Garage.setOdometer(GarageData(items = listOf(oil, tyre)), emptyList(), 20_000.0, at = day)
        val service = CarRecord("s1", RecordKind.SERVICE, 2 * day, odoKm = 20_010.0, cost = 1200, items = listOf("機油"))
        data = Garage.addRecord(data, emptyList(), service, setOf("oil"))
        val byId = Garage.statuses(data, emptyList()).associateBy { it.item.id }
        assertEquals(0.0, byId.getValue("oil").riddenKm, 0.001)
        assertEquals(5_010.0, byId.getValue("tyre").riddenKm, 0.001)
        assertEquals(2 * day, byId.getValue("oil").item.since)
    }

    @Test
    fun serviceWithoutOdometerFallsBackToFootprints() {
        val oil = MaintenanceItem("oil", "機油", 1000, since = 0, startKm = 900.0)
        var data = GarageData(items = listOf(oil))
        data = Garage.addRecord(data, emptyList(), CarRecord("s", RecordKind.SERVICE, 2 * day), setOf("oil"))
        val journeys = listOf(ride("r", 3 * day, 40.0))
        assertEquals(40.0, Garage.statuses(data, journeys).single().riddenKm, 0.001)
    }

    @Test
    fun economyIsFullToFullIncludingPartialFills() {
        val records = listOf(
            fuel("a", day, 1_000.0, 5.0, 160),
            fuel("b", 2 * day, 1_100.0, 2.0, 64, full = false),
            fuel("c", 3 * day, 1_220.0, 4.0, 128),
            // 沒填公升：c→d 這一段算不出來，但 d 加滿了，可以當下一段的起點
            fuel("d", 4 * day, 1_300.0, null, 100),
            fuel("e", 5 * day, 1_400.0, 4.0, 130),
            fuel("f", 6 * day, 1_510.0, 5.0, 160),
        )
        val eco = Garage.economy(records)
        assertEquals(listOf("c", "e", "f"), eco.map { it.recordId })
        // 220 公里 ÷（2＋4）公升
        assertEquals(220.0 / 6.0, eco[0].kmPerLiter, 0.001)
        assertEquals(25.0, eco[1].kmPerLiter, 0.001)
        assertEquals(22.0, eco[2].kmPerLiter, 0.001)
        assertEquals(430.0 / 15.0, Garage.averageKmPerLiter(eco)!!, 0.001)
        assertEquals((192 + 130 + 160) / 430.0, Garage.fuelCostPerKm(eco)!!, 0.001)
    }

    @Test
    fun monthlyCostAndLastPrice() {
        val z = ZoneOffset.UTC
        fun at(m: Int, d: Int) = LocalDate.of(2026, m, d).atStartOfDay(z).toInstant().toEpochMilli()
        val records = listOf(
            fuel("a", at(1, 5), null, 5.0, 160).copy(pricePerLiter = 32.0, fuel = "95"),
            CarRecord("b", RecordKind.SERVICE, at(1, 20), cost = 1000),
            CarRecord("c", RecordKind.EXPENSE, at(3, 1), cost = 40, category = "停車"),
            fuel("d", LocalDate.of(2025, 12, 31).atStartOfDay(z).toInstant().toEpochMilli(), null, 5.0, 999),
        )
        val months = Garage.monthlyCost(records, 2026, z)
        assertEquals(12, months.size)
        assertEquals(MonthCost(1, 160, 1000, 0), months[0])
        assertEquals(40, months[2].expense)
        assertEquals(1200, months.sumOf { it.total })
        assertEquals(32.0, Garage.lastPrice(records, "95")!!, 0.0)
        assertNull(Garage.lastPrice(records, "98"))
        assertEquals("停車", records[2].title)
    }

    @Test
    fun jsonRoundTrip() {
        val records = listOf(
            CarRecord("a", RecordKind.FUEL, 200L, 26_969.0, 268, 8.2, 32.7, "95", true, note = "中油"),
            CarRecord("b", RecordKind.SERVICE, 100L, null, 1350, items = listOf("機油", "機油濾芯")),
        )
        assertEquals(records, Garage.recordsFromJson(Garage.recordsToJson(records)))
        assertTrue(Garage.recordsFromJson("bad").isEmpty())
        val o = Odometer(123.5, 99L)
        assertEquals(o, Garage.odometerFromJson(Garage.odometerToJson(o)))
        assertNull(Garage.odometerFromJson(null))
        val item = MaintenanceItem("x", "機油", 1000, 5L, 0.0, 0, lastOdoKm = 25_000.0)
        assertEquals(listOf(item), Maintenance.fromJson(Maintenance.toJson(listOf(item))))
    }

    @Test
    fun dailyRateFillsDaysWithoutFootprints() {
        // 1/1 填 10,000、1/31 加油 10,600：平均每天 20 公里
        val data = GarageData(
            odometer = Odometer(10_600.0, 31 * day),
            records = listOf(fuel("a", day, 10_000.0, 5.0), fuel("b", 31 * day, 10_600.0, 5.0)),
        )
        assertEquals(20.0, Garage.dailyKm(data)!!, 0.001)
        // 之後 10 天只記了一趟 50 公里：推算 200 比足跡多，用推算
        val journeys = listOf(ride("r", 33 * day, 50.0))
        val est = Garage.estimate(data, journeys, now = 41 * day)!!
        assertEquals(10_800.0, est.km, 0.001)
        assertTrue(est.usesRate)
        assertTrue(est.approximate)
        // 足跡比推算多（最近騎比較多）就用足跡
        val busy = listOf(ride("r", 33 * day, 300.0))
        assertEquals(10_900.0, Garage.estimate(data, busy, now = 41 * day)!!.km, 0.001)
    }

    @Test
    fun dailyRateNeedsTwoReadingsFarEnoughApart() {
        val one = GarageData(odometer = Odometer(10_000.0, day))
        assertNull(Garage.dailyKm(one))
        val close = one.copy(odometer = Odometer(10_100.0, 5 * day), records = listOf(fuel("a", day, 10_000.0, 5.0)))
        assertNull(Garage.dailyKm(close))
        // 沒有足跡、算不出平均：就是讀數本身，不加「約」
        val est = Garage.estimate(close, emptyList(), now = 6 * day)!!
        assertEquals(10_100.0, est.km, 0.001)
        assertTrue(!est.approximate)
    }

    @Test
    fun staleAfterThirtyDaysOrFiveHundredKm() {
        val data = GarageData(odometer = Odometer(10_000.0, day))
        assertTrue(!Garage.estimate(data, emptyList(), now = 10 * day)!!.stale)
        assertTrue(Garage.estimate(data, emptyList(), now = 31 * day)!!.stale)
        assertTrue(Garage.estimate(data, listOf(ride("r", 2 * day, 520.0, minutes = 600)), now = 3 * day)!!.stale)
    }

    @Test
    fun maintenanceDueWithoutFootprintsUsingDailyRate() {
        // 機油每 1,000 公里，1/31 在 10,600 換；平均每天 20 公里，沒開足跡 50 天後也該到期
        val oil = MaintenanceItem("oil", "機油", 1000, since = 31 * day, lastOdoKm = 10_600.0)
        val data = GarageData(
            odometer = Odometer(10_600.0, 31 * day),
            items = listOf(oil),
            records = listOf(fuel("a", day, 10_000.0, 5.0), fuel("b", 31 * day, 10_600.0, 5.0)),
        )
        assertTrue(Garage.statuses(data, emptyList(), now = 81 * day).single().due)
        assertTrue(!Garage.statuses(data, emptyList(), now = 60 * day).single().due)
    }

    @Test
    fun fuelWithoutOdometerIsSkippedInEconomyAndKeepsOdometer() {
        val data = GarageData(odometer = Odometer(10_000.0, day))
        val d = Garage.addRecord(data, emptyList(), fuel("x", 2 * day, null, 5.0))
        assertEquals(data.odometer, d.odometer)
        assertTrue(Garage.economy(d.records).isEmpty())
    }
}
