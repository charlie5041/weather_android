package com.charlie.weather.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import com.charlie.weather.ui.theme.AppTheme
import com.charlie.weather.ui.theme.aurora
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.charlie.weather.data.AirQuality
import com.charlie.weather.data.City
import com.charlie.weather.data.CurrentConditions
import com.charlie.weather.data.CwaAlert
import com.charlie.weather.data.CwaSummary
import com.charlie.weather.data.DailyForecast
import com.charlie.weather.data.HourlyForecast
import com.charlie.weather.data.PlaceSearch
import com.charlie.weather.data.TyphoonParser
import com.charlie.weather.data.Weather
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max

/**
 * 產生各畫面的截圖（CI 會推到 ci-screenshots 分支），用來在發佈前檢查排版。
 * 動畫時鐘暫停，避免背景的無限動畫讓測試無法結束。
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w400dp-h880dp-xhdpi")
class ScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val taipei = City("geo_1", "臺北市", "臺灣", 25.04, 121.53)
    private val location = City("current_location", "大安區", "我的位置", 25.03, 121.54, isCurrentLocation = true)

    private fun capture(name: String, content: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.setContent { AppTheme { content() } }
        compose.mainClock.advanceTimeBy(1500)
        compose.onRoot().captureRoboImage("build/screenshots/$name.png")
    }

    @Test
    @Config(qualifiers = "w400dp-h2900dp-xhdpi")
    fun weatherPageFull() = capture("01_weather_page_full") {
        CityWeatherPage(location, CityWeatherUi(weather = sampleWeather(code = 2, typhoon = true)), onRefresh = {}, page = 0, pageCount = 6, firstIsLocation = true)
    }

    @Test
    @Config(qualifiers = "w400dp-h1760dp-xhdpi")
    fun routeResult() {
        val home = City("addr_1", "內湖區", "臺北市內湖區", 25.08, 121.57, label = "住家")
        val work = City("addr_2", "信義區", "臺北市信義區", 25.03, 121.56, label = "公司")
        val dry = sampleWeather(code = 2)
        val wet = sampleWeather(code = 61)
        val path = com.charlie.weather.data.RoutePath(
            listOf(
                com.charlie.weather.data.LatLon(25.08, 121.57),
                com.charlie.weather.data.LatLon(25.07, 121.59),
                com.charlie.weather.data.LatLon(25.05, 121.58),
                com.charlie.weather.data.LatLon(25.03, 121.56),
            ),
            9.2, 26.0,
        )
        val points = com.charlie.weather.data.RoutePlanner.sample(path)
        val weathers = points.mapIndexed { i, _ -> if (i >= points.size / 2) wet else dry }
        val data = com.charlie.weather.data.RouteData(home, work, com.charlie.weather.data.TravelMode.SCOOTER, path, points, weathers)
        val now = dry.current.time
        val forecast = com.charlie.weather.data.RoutePlanner.evaluate(data, now, now)
        // 先把地圖圖磚載入記憶體（地圖寬 400 - 32 - 24 = 344dp、高 240dp），截圖才會有底圖；離線時只有路線
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        kotlinx.coroutines.runBlocking {
            kotlinx.coroutines.withTimeoutOrNull(20_000) {
                routeViewport(path.points, 688f, 480f, 2f).tiles().forEach { (tile, _) -> RouteMapTiles.load(context, tile) }
            }
        }
        capture("11_route") {
            androidx.compose.foundation.layout.Column(
                androidx.compose.ui.Modifier.fillMaxSize().aurora().padding(16.dp),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
            ) {
                val departures = listOf(0L, 30L, 60L, 90L, 120L, 180L).map { now.plusMinutes(it) }
                DepartureStrip(
                    departures,
                    com.charlie.weather.data.RoutePlanner.compare(data, departures, now),
                    selected = now,
                    now = now,
                    onSelect = {},
                    onCustom = {},
                )
                // 替代路線：較遠但沿途乾燥
                val longer = path.copy(distanceKm = 11.8, durationMinutes = 33.0, description = "環東大道")
                val alt = data.copy(path = longer, weathers = weathers.map { dry })
                RouteChoices(listOf(data, alt), 0, { now }, {})
                RouteResult(forecast, googleMap = false)
            }
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h1500dp-xhdpi")
    fun outingScreen() {
        val home = City("addr_1", "內湖區", "臺北市內湖區", 25.08, 121.57, label = "住家")
        val work = City("addr_2", "信義區", "臺北市信義區", 25.03, 121.56, label = "公司")
        val dry = sampleWeather(code = 2)
        val wet = sampleWeather(code = 61)
        val path = com.charlie.weather.data.RoutePath(
            listOf(com.charlie.weather.data.LatLon(25.08, 121.57), com.charlie.weather.data.LatLon(25.03, 121.56)),
            9.2, 26.0,
        )
        val points = com.charlie.weather.data.RoutePlanner.sample(path)
        val weathers = points.mapIndexed { i, _ -> if (i >= points.size / 2) wet else dry }
        val data = com.charlie.weather.data.RouteData(home, work, com.charlie.weather.data.TravelMode.SCOOTER, path, points, weathers)
        val now = dry.current.time
        val reminder = com.charlie.weather.data.RouteReminder(com.charlie.weather.data.RouteReminder.WEEKDAYS, now.hour, now.minute)
        val commute = com.charlie.weather.data.FavoriteRoute("a", "上班", home, work, com.charlie.weather.data.TravelMode.SCOOTER, reminder = reminder)
        val weekend = com.charlie.weather.data.FavoriteRoute(
            "b", "週末回老家", home, work, com.charlie.weather.data.TravelMode.CAR,
            reminder = com.charlie.weather.data.RouteReminder(setOf(java.time.DayOfWeek.SATURDAY, java.time.DayOfWeek.SUNDAY), 9, 30),
        )
        val trip = UpcomingTrip(commute, now, com.charlie.weather.data.RoutePlanner.evaluate(data, now, now))
        capture("13_outing") {
            OutingScreen(
                favorites = listOf(commute, weekend),
                upcoming = trip,
                commutePlaces = home to work,
                rideActive = false,
                onNewRoute = {},
                onOpen = { _, _ -> },
                onCreateCommute = {},
                onStartRide = {},
                onOpenSettings = {},
                onNavigate = {},
                today = now.toLocalDate(),
            )
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h880dp-xhdpi")
    fun outingScreenEmpty() = capture("14_outing_empty") {
        OutingScreen(
            favorites = emptyList(),
            upcoming = null,
            commutePlaces = City("addr_1", "內湖區", "臺北市內湖區", 25.08, 121.57, label = "住家") to
                City("addr_2", "信義區", "臺北市信義區", 25.03, 121.56, label = "公司"),
            rideActive = false,
            onNewRoute = {},
            onOpen = { _, _ -> },
            onCreateCommute = {},
            onStartRide = {},
            onOpenSettings = {},
        )
    }

    /** 中和到內湖一帶彎曲的假軌跡 */
    private fun sampleJourney(id: String, start: java.time.LocalDateTime, km: Double, minutes: Long, wiggle: Double, from: String?, to: String?, name: String? = null): com.charlie.weather.data.Journey {
        val startMs = start.toInstant(ZoneOffset.ofHours(8)).toEpochMilli()
        val points = (0..40).map { i ->
            val t = i / 40.0
            com.charlie.weather.data.TrackPoint(
                startMs + (minutes * 60_000 * t).toLong(),
                25.0 + 0.08 * t + 0.01 * kotlin.math.sin(t * PI * wiggle),
                121.5 + 0.07 * t + 0.012 * cos(t * PI * wiggle * 0.7),
            )
        }
        return com.charlie.weather.data.Journey(id, points.first().time, points.last().time, km, points, from, to, name)
    }

    private val sampleJourneys by lazy {
        listOf(
            sampleJourney("3", java.time.LocalDateTime.of(2026, 10, 21, 18, 5), 14.2, 41, 3.0, "內湖區", "中和區"),
            sampleJourney("2", java.time.LocalDateTime.of(2026, 10, 21, 8, 12), 13.6, 37, 2.0, "中和區", "內湖區"),
            sampleJourney("1", java.time.LocalDateTime.of(2026, 10, 18, 9, 30), 52.8, 128, 6.0, "中和區", "烏來區", name = "週末烏來"),
            sampleJourney("0", java.time.LocalDateTime.of(2026, 9, 28, 14, 0), 6.1, 18, 1.0, "中和區", null),
        )
    }

    @Test
    @Config(qualifiers = "w400dp-h1250dp-xhdpi")
    fun footprints() = capture("15_footprints") {
        val since = java.time.LocalDateTime.of(2026, 10, 1, 0, 0).toInstant(ZoneOffset.ofHours(8)).toEpochMilli()
        val oil = com.charlie.weather.data.MaintenanceItem("oil", "機油", 1000, since, startKm = 870.0)
        val tyre = com.charlie.weather.data.MaintenanceItem("tyre", "輪胎", 15000, since, startKm = 4200.0)
        val latest = sampleJourneys.first()
        FootprintsScreen(
            journeys = sampleJourneys,
            onOpen = {},
            onDelete = {},
            onOpenSettings = {},
            vehicleName = "Z650",
            odometerKm = 26_969.0,
            averageKmPerLiter = 22.1,
            maintenance = com.charlie.weather.data.Maintenance.statuses(listOf(oil, tyre), sampleJourneys),
            parking = com.charlie.weather.data.ParkingSpot(
                latest.id,
                com.charlie.weather.data.LatLon(latest.points.last().latitude, latest.points.last().longitude),
                latest.endTime,
            ),
            parkingAddress = "新北市中和區中正路 200 號",
            today = LocalDate.of(2026, 10, 22),
            zone = ZoneOffset.ofHours(8),
        )
    }

    private val tpe = ZoneOffset.ofHours(8)
    private fun tpeMs(m: Int, d: Int, h: Int = 9) = java.time.LocalDateTime.of(2026, m, d, h, 0).toInstant(tpe).toEpochMilli()

    private fun sampleGarage(): com.charlie.weather.data.GarageData {
        fun fuel(id: String, m: Int, d: Int, odo: Double, l: Double, cost: Int, full: Boolean = true) = com.charlie.weather.data.CarRecord(
            id, com.charlie.weather.data.RecordKind.FUEL, tpeMs(m, d), odo, cost, l, 32.7, "95", full,
        )
        val records = listOf(
            fuel("f5", 12, 24, 26_935.0, 8.2, 268),
            com.charlie.weather.data.CarRecord("s1", com.charlie.weather.data.RecordKind.SERVICE, tpeMs(12, 20), 26_780.0, 1350, items = listOf("機油"), note = "大眾車業"),
            com.charlie.weather.data.CarRecord("e1", com.charlie.weather.data.RecordKind.EXPENSE, tpeMs(12, 15), cost = 40, category = "停車", note = "信義區"),
            fuel("f4", 12, 10, 26_758.0, 7.9, 258),
            fuel("f3", 12, 2, 26_578.0, 3.0, 97, full = false),
            fuel("f2", 11, 26, 26_520.0, 8.1, 283),
            fuel("f1", 11, 12, 26_340.0, 8.0, 262),
        )
        val items = listOf(
            com.charlie.weather.data.MaintenanceItem("brake", "煞車皮", 8000, tpeMs(3, 1), lastOdoKm = 18_849.0),
            com.charlie.weather.data.MaintenanceItem("chain", "洗鏈條", 1000, tpeMs(12, 1), lastOdoKm = 26_315.0),
            com.charlie.weather.data.MaintenanceItem("oil", "機油", 3000, tpeMs(12, 20), lastOdoKm = 26_780.0),
            com.charlie.weather.data.MaintenanceItem("tyre", "輪胎", 10000, tpeMs(5, 1), lastOdoKm = 20_166.0),
            com.charlie.weather.data.MaintenanceItem("air", "輪胎打氣", 0, tpeMs(12, 24), intervalDays = 7),
            com.charlie.weather.data.MaintenanceItem("oil2", "齒輪油", 3000, tpeMs(10, 1), lastOdoKm = 25_000.0, intervalDays = 180),
        )
        return com.charlie.weather.data.GarageData("Z650", com.charlie.weather.data.Odometer(26_935.0, tpeMs(12, 24)), items, records)
    }

    private fun garageShot(name: String, tab: GarageTab) = capture(name) {
        val data = sampleGarage()
        GarageScreen(
            data = data,
            summary = garageSummary(data, emptyList(), now = tpeMs(12, 27, 10)),
            onClose = {},
            onChange = {},
            journeys = emptyList(),
            initialTab = tab,
            today = LocalDate.of(2026, 12, 27),
            zone = tpe,
        )
    }

    @Test
    @Config(qualifiers = "w400dp-h1200dp-xhdpi")
    fun garageMaintenance() = garageShot("25_garage_maintenance", GarageTab.MAINTENANCE)

    @Test
    @Config(qualifiers = "w400dp-h1300dp-xhdpi")
    fun garageRecords() = garageShot("26_garage_records", GarageTab.RECORDS)

    @Test
    @Config(qualifiers = "w400dp-h1250dp-xhdpi")
    fun garageCosts() = garageShot("27_garage_costs", GarageTab.COSTS)

    @Test
    @Config(qualifiers = "w400dp-h1100dp-xhdpi")
    fun garageForms() = capture("28_garage_forms") {
        val data = sampleGarage()
        androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.White).padding(top = 16.dp)) {
            AddRecordMenu(onPick = {}, onOdometer = {})
            FuelForm(
                initial = null,
                odometerKm = 26_969.0,
                lastFuel = "95",
                lastPrice = { com.charlie.weather.data.Garage.lastPrice(data.records, it) },
                today = LocalDate.of(2026, 12, 27),
                zone = tpe,
                onSave = {},
                onDelete = null,
            )
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h880dp-xhdpi")
    fun rideScreen() = capture("20_ride_screen") {
        val t0 = 1_760_000_000_000L
        RideScreen(
            live = com.charlie.weather.data.LiveRide(
                routeName = "中和區 → 內湖區",
                title = "約 12 分鐘後可能下雨",
                detail = "大安區一帶 · 降雨機率 70%。還有 6.4 公里，約 08:49 抵達",
                speedKmh = 42,
                gpsAt = t0 - 2_000L,
                gpsAccuracyM = 6f,
                showGps = true,
                camera = "📷 前方 400 公尺測速照相・速限 50",
                cameraDetail = "新北市中和區中正路",
                recordedKm = 7.2,
            ),
            onReportCamera = {},
            onStop = {},
            onClose = {},
            clock = { t0 },
            showMap = false,
        )
    }

    @Test
    @Config(qualifiers = "w400dp-h880dp-xhdpi")
    fun rideDriveRain() = capture("20d_ride_drive_rain") {
        val t0 = 1_760_000_000_000L
        val here = com.charlie.weather.data.LatLon(25.0, 121.5)
        val n = 61
        val radar = com.charlie.weather.data.RainNowcast(
            java.time.LocalDateTime.of(2026, 12, 29, 18, 30), 121.125, 24.625, 0.0125, n, n,
            FloatArray(n * n) { k -> if (k / n > 35) 0f else if (k % n < 25) 12f else 2.8f },
        )
        RideScreen(
            live = com.charlie.weather.data.LiveRide(
                null, "足跡記錄中", "關掉螢幕也會繼續記錄；停下來休息可以按暫停。",
                recordedKm = 0.0, recordOnly = true, startedAt = t0 - 7_000L,
                gpsAt = t0 - 2_000L, gpsAccuracyM = 6f, showGps = true, position = here,
                weather = com.charlie.weather.data.NowWeather(temperature = 18.0, weatherCode = 63, rainMm = 2.8, wet = true),
                radar = radar,
                nearbyRain = com.charlie.weather.data.RadarNearby.of(radar, here),
                trafficNote = com.charlie.weather.data.TdxTraffic.KEY_REJECTED,
            ),
            onReportCamera = null,
            onStop = {},
            onClose = {},
            clock = { t0 },
            showMap = false,
        )
    }

    @Test
    @Config(qualifiers = "w400dp-h880dp-xhdpi")
    fun rideNavScreen() = capture("20b_ride_nav") {
        val t0 = 1_760_000_000_000L
        RideScreen(
            live = com.charlie.weather.data.LiveRide(
                routeName = "中和區 → 內湖區",
                title = "約 12 分鐘後可能下雨",
                detail = "大安區一帶 · 降雨機率 70%",
                speedKmh = 47,
                gpsAt = t0 - 2_000L,
                gpsAccuracyM = 6f,
                showGps = true,
                camera = "📷 前方 420 公尺測速照相・速限 50",
                position = com.charlie.weather.data.LatLon(25.0, 121.5),
                nav = com.charlie.weather.data.NavInstruction(
                    kind = com.charlie.weather.data.TurnKind.RIGHT,
                    distanceM = 352.0,
                    primary = "右轉 中正路",
                    toward = "往 板橋",
                    then = "1.1 公里後左轉 民生路",
                    thenKind = com.charlie.weather.data.TurnKind.LEFT,
                    remainingM = 9_600.0,
                    remainingMinutes = 21.0,
                    offRouteM = 3.0,
                ),
                voice = true,
                cameraLimit = 50,
                ahead = listOf(
                    com.charlie.weather.data.AheadItem(com.charlie.weather.data.AheadKind.CAMERA, 0.42, "測速照相", "速限 50"),
                    com.charlie.weather.data.AheadItem(com.charlie.weather.data.AheadKind.JAM, 1.8, "壅塞", "約慢 3 分鐘"),
                    com.charlie.weather.data.AheadItem(com.charlie.weather.data.AheadKind.RAIN, 3.2, "開始下雨", "大安區 · 約 08:42"),
                    com.charlie.weather.data.AheadItem(com.charlie.weather.data.AheadKind.WET_ROAD, 5.0, "路面濕滑", "剛下過雨"),
                    com.charlie.weather.data.AheadItem(com.charlie.weather.data.AheadKind.ARRIVE, 9.6, "抵達公司", "約 08:55"),
                ),
                weather = com.charlie.weather.data.NowWeather(temperature = 18.0, weatherCode = 63, rainMm = 2.4, wet = true),
            ),
            onReportCamera = {},
            onStop = {},
            onClose = {},
            clock = { t0 },
            showMap = false,
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h380dp-land-xhdpi")
    fun rideDriveDrizzleLandscape() = capture("20e_ride_drive_land") {
        val t0 = 1_760_000_000_000L
        val here = com.charlie.weather.data.LatLon(25.0, 121.5)
        val n = 61
        val radar = com.charlie.weather.data.RainNowcast(
            java.time.LocalDateTime.of(2026, 12, 29, 18, 30), 121.125, 24.625, 0.0125, n, n,
            FloatArray(n * n) { k -> if (k % n > 38) 2f else 0.3f },
        )
        RideScreen(
            live = com.charlie.weather.data.LiveRide(
                null, "足跡記錄中", "關掉螢幕也會繼續記錄；停下來休息可以按暫停。",
                recordedKm = 0.0, recordOnly = true, startedAt = t0 - 7_000L,
                gpsAt = t0 - 2_000L, gpsAccuracyM = 6f, showGps = true, position = here,
                weather = com.charlie.weather.data.NowWeather(temperature = 18.0, weatherCode = 3, rainMm = 0.3, wet = false),
                radar = radar,
                nearbyRain = com.charlie.weather.data.RadarNearby.of(radar, here),
                trafficNote = com.charlie.weather.data.TdxTraffic.KEY_REJECTED,
            ),
            onReportCamera = null,
            onStop = {},
            onClose = {},
            clock = { t0 },
            showMap = false,
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h380dp-land-xhdpi")
    fun rideNavLandscape() = capture("20f_ride_nav_land") {
        val t0 = 1_760_000_000_000L
        RideScreen(
            live = com.charlie.weather.data.LiveRide(
                routeName = "中和區 → 內湖區",
                title = "約 12 分鐘後可能下雨",
                detail = "大安區一帶 · 降雨機率 70%",
                speedKmh = 47,
                gpsAt = t0 - 2_000L,
                gpsAccuracyM = 6f,
                showGps = true,
                camera = "📷 前方 420 公尺測速照相・速限 50",
                position = com.charlie.weather.data.LatLon(25.0, 121.5),
                nav = com.charlie.weather.data.NavInstruction(
                    kind = com.charlie.weather.data.TurnKind.RIGHT,
                    distanceM = 352.0,
                    primary = "右轉 中正路",
                    toward = "往 板橋",
                    then = "1.1 公里後左轉 民生路",
                    thenKind = com.charlie.weather.data.TurnKind.LEFT,
                    remainingM = 9_600.0,
                    remainingMinutes = 21.0,
                    offRouteM = 3.0,
                ),
                voice = true,
                cameraLimit = 50,
                ahead = listOf(
                    com.charlie.weather.data.AheadItem(com.charlie.weather.data.AheadKind.CAMERA, 0.42, "測速照相", "速限 50"),
                    com.charlie.weather.data.AheadItem(com.charlie.weather.data.AheadKind.JAM, 1.8, "壅塞", "約慢 3 分鐘"),
                    com.charlie.weather.data.AheadItem(com.charlie.weather.data.AheadKind.RAIN, 3.2, "開始下雨", "大安區 · 約 08:42"),
                    com.charlie.weather.data.AheadItem(com.charlie.weather.data.AheadKind.WET_ROAD, 5.0, "路面濕滑", "剛下過雨"),
                    com.charlie.weather.data.AheadItem(com.charlie.weather.data.AheadKind.ARRIVE, 9.6, "抵達公司", "約 08:55"),
                ),
                weather = com.charlie.weather.data.NowWeather(temperature = 18.0, weatherCode = 63, rainMm = 2.4, wet = true),
            ),
            onReportCamera = {},
            onStop = {},
            onClose = {},
            clock = { t0 },
            showMap = false,
        )
    }

    @Test
    @Config(qualifiers = "w400dp-h300dp-xhdpi")
    fun liveBar() = capture("21_live_bar") {
        androidx.compose.foundation.layout.Column {
            LiveBar(com.charlie.weather.data.LiveRide("中和區 → 內湖區", "約 12 分鐘後可能下雨", ""), onOpen = {}, onStop = {})
            LiveBar(com.charlie.weather.data.LiveRide(null, "行車提醒中", "前方 500 公尺內有測速照相時提醒"), onOpen = {}, onStop = {})
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h880dp-xhdpi")
    fun recordScreen() = capture("23_record_screen") {
        val t0 = 1_760_000_000_000L
        RideScreen(
            live = com.charlie.weather.data.LiveRide(
                routeName = null,
                title = "足跡記錄中",
                detail = "關掉螢幕也會繼續記錄；停下來休息可以按暫停。",
                speedKmh = 18,
                recordedKm = 12.4,
                recordOnly = true,
                startedAt = t0,
                pausedMs = 10 * 60_000L,
                climbM = 236.0,
                gpsAt = t0 + 58 * 60_000L + 10_000L,
                gpsAccuracyM = 6f,
                showGps = true,
            ),
            onReportCamera = null,
            onStop = {},
            onClose = {},
            onPause = {},
            onResume = {},
            clock = { t0 + 58 * 60_000L + 12_000L },
            showMap = false,
        )
    }

    @Test
    @Config(qualifiers = "w400dp-h300dp-xhdpi")
    fun recordBars() = capture("24_record_bars") {
        val t0 = 1_760_000_000_000L
        val live = com.charlie.weather.data.LiveRide(null, "足跡記錄中", "", recordedKm = 12.4, recordOnly = true, startedAt = t0)
        androidx.compose.foundation.layout.Column {
            LiveBar(live, onOpen = {}, onStop = {})
            LiveBar(live.copy(title = "已暫停", detail = "暫停期間不定位，時間和距離都不算。", paused = true, pausedAt = t0), onOpen = {}, onStop = {})
        }
    }

    @Test
    @Config(qualifiers = "w400dp-h800dp-xhdpi")
    fun setupScreen() = capture("22_setup") {
        SetupScreen(places = emptyList(), initialMode = com.charlie.weather.data.TravelMode.SCOOTER, onEditPlace = { _, _ -> }, onFinish = { _, _, _ -> }, onSkip = {})
    }

    @Test
    @Config(qualifiers = "w400dp-h500dp-xhdpi")
    fun footprintsEmpty() = capture("16_footprints_empty") {
        FootprintsScreen(journeys = emptyList(), onOpen = {}, onOpenSettings = {}, today = LocalDate.of(2026, 10, 22))
    }

    @Test
    @Config(qualifiers = "w400dp-h900dp-xhdpi")
    fun footprintDetail() = capture("17_footprint_detail") {
        val j = sampleJourneys[1]
        val weather = listOf(0, 9, 18, 27, 36).map { m ->
            val wet = m in 18..27
            com.charlie.weather.data.WeatherSample(j.startTime + m * 60_000L, j.points[m].position, 23.0 - m / 20.0, if (wet) 61 else 2, if (wet) 1.5 else 0.0, wet, if (wet) "大安區" else null)
        }
        FootprintDetailScreen(
            journey = j.copy(weather = weather),
            onRename = {},
            onDelete = {},
            onClose = {},
            googleMap = false,
            zone = ZoneOffset.ofHours(8),
        )
    }

    @Test
    @Config(qualifiers = "w400dp-h900dp-xhdpi")
    fun footprintReplay() = capture("17_footprint_replay") {
        FootprintDetailScreen(
            journey = sampleJourneys[2],
            onRename = {},
            onDelete = {},
            onClose = {},
            googleMap = false,
            zone = ZoneOffset.ofHours(8),
            initialReplayProgress = 0.45f,
        )
    }

    /** 同一天三趟：中和 → 土城 → 三峽 → 中和 */
    private val sampleDay by lazy {
        fun leg(id: String, h: Int, m: Int, minutes: Long, km: Double, from: String, to: String, lat0: Double, lon0: Double, lat1: Double, lon1: Double, wiggle: Double): com.charlie.weather.data.Journey {
            val startMs = java.time.LocalDateTime.of(2026, 12, 30, h, m).toInstant(ZoneOffset.ofHours(8)).toEpochMilli()
            val points = (0..30).map { i ->
                val t = i / 30.0
                com.charlie.weather.data.TrackPoint(
                    startMs + (minutes * 60_000 * t).toLong(),
                    lat0 + (lat1 - lat0) * t + 0.006 * kotlin.math.sin(t * PI * wiggle),
                    lon0 + (lon1 - lon0) * t + 0.006 * cos(t * PI * wiggle),
                )
            }
            return com.charlie.weather.data.Journey(id, points.first().time, points.last().time, km, points, from, to)
        }
        val a = leg("a", 8, 12, 48, 21.4, "中和區", "土城區", 25.00, 121.50, 24.97, 121.44, 2.0)
        val b = leg("b", 10, 35, 52, 24.9, "土城區", "三峽區", 24.97, 121.44, 24.93, 121.37, 3.0)
        val c = leg("c", 16, 26, 74, 36.3, "三峽區", "中和區", 24.93, 121.37, 25.00, 121.50, 1.5)
        val wet = com.charlie.weather.data.WeatherSample(b.startTime + 20 * 60_000L, b.points[10].position, 18.0, 61, 1.2, true)
        val dry = com.charlie.weather.data.WeatherSample(b.startTime + 38 * 60_000L, b.points[20].position, 18.0, 2, 0.0, false)
        com.charlie.weather.data.JourneyDay.group(listOf(a, b.copy(weather = listOf(wet, dry), photos = listOf(com.charlie.weather.data.JourneyPhoto("p", null, null))), c.copy(climbM = 312.0)), ZoneOffset.ofHours(8)).single()
    }

    @Test
    @Config(qualifiers = "w400dp-h1100dp-xhdpi")
    fun footprintDay() = capture("17_footprint_day") {
        FootprintDayScreen(day = sampleDay, onOpenJourney = {}, onClose = {}, googleMap = false, zone = ZoneOffset.ofHours(8))
    }

    @Test
    @Config(qualifiers = "w400dp-h900dp-xhdpi")
    fun footprintDayMerge() = capture("17_footprint_day_merge") {
        FootprintDayScreen(day = sampleDay, onOpenJourney = {}, onClose = {}, googleMap = false, zone = ZoneOffset.ofHours(8), initialMerging = true)
    }

    @Test
    @Config(qualifiers = "w400dp-h500dp-xhdpi")
    fun shareCard() = capture("18_share_card") {
        val j = sampleJourneys[1]
        val weather = listOf(0, 9, 18, 27, 36).map { m ->
            val wet = m in 18..27
            com.charlie.weather.data.WeatherSample(j.startTime + m * 60_000L, j.points[m].position, 23.0 - m / 20.0, if (wet) 61 else 2, if (wet) 1.5 else 0.0, wet)
        }
        val home = com.charlie.weather.data.PrivacyZone(j.points.first().position, 500.0)
        val route = com.charlie.weather.data.SharePrivacy.apply(j.id, j.points.map { it.position }, listOf(home))
        val card = ShareCard.draw(
            j.copy(weather = weather),
            route,
            ShareCardOptions(j.title, showClock = false, photoIds = emptyList()),
            ShareCard.viewport(route, withPhotos = false),
            tiles = emptyMap(),
            photos = emptyList(),
            zone = ZoneOffset.ofHours(8),
        )
        androidx.compose.foundation.Image(card.asImageBitmap(), contentDescription = null, modifier = androidx.compose.ui.Modifier.fillMaxSize())
    }

    @Test
    @Config(qualifiers = "w400dp-h400dp-xhdpi")
    fun routeHazards() = capture("12_route_hazards") {
        val now = java.time.LocalDateTime.of(2026, 1, 10, 17, 0)
        val stop = com.charlie.weather.data.RouteStop(
            com.charlie.weather.data.RoutePoint(com.charlie.weather.data.LatLon(24.5, 120.8), 0.4, 32.0),
            now.plusMinutes(40), "后里區", null, rainingNow = false,
        )
        androidx.compose.foundation.layout.Box(
            androidx.compose.ui.Modifier.fillMaxSize().aurora().padding(16.dp),
        ) {
            Panel {
                RidingFeelPanel(
                    com.charlie.weather.data.RidingFeel(
                        feelsLike = 8.2, temperature = 12.0, speedKmh = 50.0, hottest = 14.0,
                        wear = listOf("防風外套", "保暖手套"), rainGear = "雨衣放車廂備著",
                    ),
                )
                RouteHazards(
                    listOf(
                        com.charlie.weather.data.RouteHazard.Alert("大雨特報", listOf("苗栗縣", "臺中市")),
                        com.charlie.weather.data.RouteHazard.WetRoad(2.4, stop),
                        com.charlie.weather.data.RouteHazard.Wind(52.0, stop),
                        com.charlie.weather.data.RouteHazard.Sunset(now.plusMinutes(32), stop),
                        com.charlie.weather.data.RouteHazard.Cold(8.6, 13.0, riding = true, stop = stop),
                        com.charlie.weather.data.RouteHazard.Uv(9.0, stop),
                        com.charlie.weather.data.RouteHazard.Cameras(4, 50, 70, mobile = 1),
                    ),
                )
            }
        }
    }

    @Test
    fun typhoonScreen() = capture("08_typhoon") {
        TyphoonScreen(sampleTyphoons(), location, onClose = {})
    }

    private fun sampleTyphoons() = TyphoonParser.parse(
        requireNotNull(javaClass.classLoader?.getResource("cwa/W-C0034-005.json")).readText(),
    )

    @Test
    fun weatherPageThunder() = capture("02_weather_page_thunder") {
        CityWeatherPage(taipei, CityWeatherUi(weather = sampleWeather(code = 95, alerts = true)), onRefresh = {})
    }

    @Test
    fun cityList() = capture("03_city_list") {
        CityListScreen(
            cities = listOf(location, City("addr_1", "內湖區", "臺北市內湖區瑞光路100號", 25.08, 121.57, label = "住家", address = "臺北市內湖區瑞光路100號"), taipei, City("geo_2", "東京", "日本", 35.68, 139.69)),
            selectedIndex = 0,
            weather = mapOf(
                location.id to CityWeatherUi(sampleWeather(code = 2)),
                "addr_1" to CityWeatherUi(sampleWeather(code = 3)),
                taipei.id to CityWeatherUi(sampleWeather(code = 61)),
                "geo_2" to CityWeatherUi(sampleWeather(code = 0, isDay = false)),
            ),
            query = "",
            results = emptyList(),
            searching = false,
            onQueryChange = {},
            onAdd = {},
            onSelect = {},
            onRemove = {},
            onMove = { _, _ -> },
            onClose = {},
        )
    }

    @Test
    fun placeEditor() = capture("09_place_editor") {
        PlaceEditorScreen(
            existing = City("addr_1", "內湖區", "臺北市內湖區瑞光路100號", 25.08, 121.57, label = "住家", address = "臺北市內湖區瑞光路100號"),
            onSearch = { emptyList() },
            onUseCurrentLocation = { null },
            onSave = { _, _ -> },
            onClose = {},
        )
    }

    @Test
    fun searchSingleLetter() = capture("07_search_t") {
        val taiwan = PlaceSearch.parse(File("src/main/assets/taiwan_places.json").readText())
        val world = PlaceSearch.parseWorld(File("src/main/assets/world_cities.json").readText())
        CityListScreen(
            cities = emptyList(),
            weather = emptyMap(),
            query = "t",
            results = PlaceSearch.search("t", taiwan).map { it.toCity() } + PlaceSearch.searchWorld("t", world).map { it.toCity() },
            searching = false,
            onQueryChange = {},
            onAdd = {},
            onSelect = {},
            onRemove = {},
            onMove = { _, _ -> },
            onClose = {},
        )
    }

    @Test
    fun detailTemperature() = capture("04_detail_temperature") {
        DetailScreen(location, sampleWeather(code = 2), DetailMetric.TEMPERATURE, null, onClose = {})
    }

    @Test
    fun detailPrecipitation() = capture("05_detail_precipitation") {
        DetailScreen(location, sampleWeather(code = 61), DetailMetric.PRECIPITATION, null, onClose = {})
    }

    @Test
    @Config(qualifiers = "w400dp-h1700dp-xhdpi")
    fun settings() = capture("06_settings") {
        SettingsScreen(primaryCityName = "大安區", onDataSourceChanged = {}, onClose = {})
    }

    @Test
    @Config(qualifiers = "w400dp-h1900dp-xhdpi")
    fun settingsOuting() = capture("06_settings_outing") {
        SettingsScreen(primaryCityName = "大安區", onDataSourceChanged = {}, onClose = {}, scope = SettingsScope.OUTING)
    }

    private fun sampleWeather(code: Int, isDay: Boolean = true, alerts: Boolean = false, typhoon: Boolean = false): Weather {
        val offset = ZoneOffset.ofHours(8)
        val today = LocalDate.now(offset)
        val now = today.atTime(14, 20)
        val hourly = (0 until 240).map { i ->
            val t = today.atStartOfDay().plusHours(i.toLong())
            val temp = 26.0 + 4 * cos((t.hour - 14) / 24.0 * 2 * PI) - i / 48.0
            val rainy = code >= 51 && i % 24 in 13..18
            HourlyForecast(
                time = t,
                temperature = temp,
                weatherCode = if (rainy) code else if (i % 24 in 6..17) 2 else 1,
                precipitationProbability = if (rainy) 70 else (i * 7) % 30,
                precipitation = if (rainy) 1.2 else 0.0,
                isDay = t.hour in 6..17,
                humidity = 65 + (i % 24),
                apparentTemperature = temp + 1.5,
                windSpeed = 8.0 + (i % 12),
                windGusts = 18.0 + (i % 12),
                uvIndex = max(0.0, 9 * cos((t.hour - 12) / 12.0 * PI)),
            )
        }
        val daily = (0 until 10).map { d ->
            DailyForecast(
                date = today.plusDays(d.toLong()),
                weatherCode = listOf(2, 61, 0, 3, 80, 1, 2, 95, 0, 2)[d],
                temperatureMax = 30.0 - d % 4,
                temperatureMin = 23.0 - d % 3,
                precipitationProbability = listOf(20, 70, 0, 10, 60, 0, 20, 80, 0, 10)[d],
                precipitationSum = 0.0,
                sunrise = today.plusDays(d.toLong()).atTime(5, 43),
                sunset = today.plusDays(d.toLong()).atTime(17, 41),
                uvIndexMax = 8.0,
                description = if (d == 0) "多雲時晴" else null,
            )
        }
        return Weather(
            current = CurrentConditions(
                time = now, temperature = 29.4, apparentTemperature = 32.0, humidity = 68, dewPoint = 22.8,
                isDay = isDay, precipitation = 0.0, weatherCode = code, cloudCover = 45, pressure = 1011.0,
                windSpeed = 12.0, windDirection = 60, windGusts = 25.0, visibility = 24000.0, uvIndex = 7.0,
                description = if (code == 2) "多雲" else null,
            ),
            hourly = hourly,
            daily = daily,
            utcOffsetSeconds = 8 * 3600,
            airQuality = AirQuality(usAqi = 52, pm25 = 14.0, pm10 = 30.0, stationName = "古亭", status = "普通", pollutant = "細懸浮微粒"),
            fetchedAtMillis = System.currentTimeMillis(),
            cwa = CwaSummary(
                stationName = "臺北",
                stationDistanceKm = 2.3,
                observedAt = now.minusMinutes(10),
                township = "大安區",
                county = "臺北市",
                alerts = if (alerts) listOf(CwaAlert("大雷雨", "即時訊息", now, now.plusHours(2))) else emptyList(),
            ),
            typhoons = if (typhoon) sampleTyphoons() else emptyList(),
        )
    }
}
