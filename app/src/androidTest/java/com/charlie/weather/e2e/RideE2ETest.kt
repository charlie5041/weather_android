package com.charlie.weather.e2e

import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.charlie.weather.MainActivity
import com.charlie.weather.data.AppSettings
import com.charlie.weather.data.City
import com.charlie.weather.data.LatLon
import com.charlie.weather.data.TravelMode
import com.charlie.weather.data.WeatherRepository
import com.charlie.weather.sync.RideService
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.roundToInt

/**
 * 模擬器上的導航畫面自動測試：真的 App、真的路線與路況查詢，GPS 用假的位置沿路線移動。
 * 只在 .github/workflows/ride-e2e.yml（手動執行）跑；截圖與每秒狀態存到 App 的外部檔案目錄，workflow 拉出來印在 log。
 *
 * 地點都用公開地標，不用任何人的住家或公司。不會按「回報測速」（會真的送出）。
 * 檢查不過不讓測試失敗，只記成 CHECK FAIL：一次跑完所有情境，看截圖再判斷。
 */
@RunWith(AndroidJUnit4::class)
class RideE2ETest {
    private lateinit var h: RideHarness

    @Before
    fun setUp() {
        h = RideHarness()
        h.grantAll()
        AppSettings(h.ctx).apply {
            setupDone = true
            batteryPromptShown = true
            askedActivityPermission = true
            askedNotificationPermission = true
            speedCameras = true
            recordJourneys = true
        }
        h.gps.start()
    }

    @After
    fun tearDown() {
        h.finishTrafficWatch()
        if (RideService.active.value) RideService.stop(h.ctx, discard = true)
        Thread.sleep(1500)
        h.gps.stop()
        h.shots.close()
    }

    /** 市區路線：轉彎卡更新、走過變灰、路況顏色、抵達判定 */
    @Test
    fun cityRoute() {
        h.begin("cityRoute")
        val data = h.startRoute(TAIPEI_STATION, ZHONGXIAO_FUXING)
        val path = h.waitNavPath() ?: data.path.points
        h.shots.note("route ${data.path.source} ${"%.2f".format(data.path.distanceKm)} km, navPath=${path.size} 點")
        h.shots.take("start")
        val end = h.driveAlong(path, kmh = 40.0, shotEverySec = 20)
        h.shots.take("near_end")
        h.holdAt(end, seconds = 25, until = { !RideService.active.value })
        h.check("arrived", !RideService.active.value, "抵達後 25 秒內結束導航")
        h.shots.take("after_arrive")
    }

    /** 走錯路：離開路線 200 公尺後應顯示「重新規劃路線…」，換成新路線後照新路線騎到終點 */
    @Test
    fun offRoute() {
        h.begin("offRoute")
        h.startRoute(SUN_YAT_SEN_HALL, TAIPEI_101)
        val path = h.waitNavPath() ?: error("沒有導航路線")
        val first = path
        h.shots.take("start")
        val turnAt = h.driveAlong(path, kmh = 35.0, stopAfterM = 350.0, shotEverySec = 0)
        h.shots.take("before_off")
        // 往路線的右手邊（垂直）走出去
        val heading = Geo.bearing(Geo.along(path, 330.0).first, turnAt)
        val off = Geo.offset(turnAt, heading + 90, 220.0)
        var sawNote = false
        h.driveAlong(listOf(turnAt, off), kmh = 25.0, shotEverySec = 0) { live ->
            if (live?.navNote?.contains("重新規劃") == true && !sawNote) {
                sawNote = true
                h.shots.take("rerouting")
            }
        }
        h.holdAt(off, seconds = 30, until = { RideService.live.value?.navPath?.let { it != first } == true })
        val second = RideService.live.value?.navPath
        h.check("rerouted", second != null && second != first, "偏離後換成新路線（看到提示=$sawNote）")
        h.shots.take("rerouted")
        if (second != null && second != first) {
            val end = h.driveAlong(second, kmh = 35.0, shotEverySec = 25)
            h.holdAt(end, seconds = 25, until = { !RideService.active.value })
            h.check("arrived_after_reroute", !RideService.active.value, "重新規劃後抵達")
        }
    }

    /** 滑掉 App：有目的地的導航應結束；直接出發要繼續 */
    @Test
    fun swipeAway() {
        h.begin("swipeAway")
        val data = h.startRoute(TAIPEI_STATION, XIMEN)
        val path = h.waitNavPath() ?: data.path.points
        h.driveAlong(path, kmh = 30.0, stopAfterM = 150.0, shotEverySec = 0)
        h.shots.take("riding")
        h.swipeFromRecents()
        h.holdAt(Geo.along(path, 150.0).first, seconds = 8, until = { !RideService.active.value })
        h.check("route_ends_on_swipe", !RideService.active.value, "有目的地：滑掉後導航結束")
        h.shots.take("after_swipe_route")

        h.launchApp()
        Thread.sleep(2000)
        h.startDrive()
        h.holdAt(TAIPEI_STATION, seconds = 5)
        h.shots.take("drive_started")
        h.swipeFromRecents()
        h.holdAt(TAIPEI_STATION, seconds = 8)
        h.check("drive_continues_on_swipe", RideService.live.value != null, "直接出發：滑掉後繼續")
        h.shots.take("after_swipe_drive")
    }

    /** 直接出發經過固定式測速照相：距離倒數、速限紅圈、超速提醒 */
    @Test
    fun speedCamera() {
        h.begin("speedCamera")
        val cameras = runBlocking { WeatherRepository.get(h.ctx).allSpeedCameras() }
        // 台北市區、有單一拍攝方向與速限的固定式測速
        val camera = cameras.filter {
            !it.mobile && it.limit != null && it.travelHeading != null &&
                it.position.latitude in 25.02..25.08 && it.position.longitude in 121.50..121.58
        }.minByOrNull { Geo.distance(it.position, TAIPEI_STATION) }
        h.check("camera_found", camera != null, "共 ${cameras.size} 筆測速資料")
        camera ?: return
        val heading = camera.travelHeading!!
        h.shots.note("camera ${camera.address} 速限 ${camera.limit} 方向 ${camera.direction} (${heading.roundToInt()}°)")
        val start = Geo.offset(camera.position, heading + 180, 900.0)
        val end = Geo.offset(camera.position, heading, 250.0)
        h.holdAt(start, seconds = 3)
        h.launchApp()
        Thread.sleep(2000)
        h.startDrive()
        h.holdAt(start, seconds = 6)
        h.shots.take("drive_start")
        var sawCamera = false
        var sawLimit = false
        h.driveAlong(listOf(start, end), kmh = (camera.limit!! + 15).toDouble(), shotEverySec = 6) { live ->
            if (live?.camera != null) sawCamera = true
            if (live?.cameraLimit != null) sawLimit = true
        }
        h.check("camera_alert", sawCamera, "接近測速時有提醒")
        h.check("camera_limit", sawLimit, "有顯示速限")
    }

    companion object {
        val TAIPEI_STATION = LatLon(25.04776, 121.51706)
        val ZHONGXIAO_FUXING = LatLon(25.04163, 121.54389)
        val SUN_YAT_SEN_HALL = LatLon(25.04004, 121.56026)
        val TAIPEI_101 = LatLon(25.03364, 121.56500)
        val XIMEN = LatLon(25.04211, 121.50809)

        fun city(id: String, name: String, p: LatLon) = City(id, name, "臺北市", p.latitude, p.longitude)
    }
}

/** 共用：權限、假 GPS、啟動導航、沿路移動、截圖 */
class RideHarness {
    val inst = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
    val ctx: android.content.Context = inst.targetContext
    val gps = FakeGps(ctx)
    var shots = Shots(ctx, "setup", inst) { dismissAnr() }
    private var scenario: ActivityScenario<MainActivity>? = null

    fun shell(cmd: String): String =
        inst.uiAutomation.executeShellCommand(cmd).use { fd ->
            android.os.ParcelFileDescriptor.AutoCloseInputStream(fd).bufferedReader().readText()
        }

    fun grantAll() {
        val pkg = ctx.packageName
        listOf("ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION", "POST_NOTIFICATIONS", "ACTIVITY_RECOGNITION")
            .forEach { shell("pm grant $pkg android.permission.$it") }
        shell("appops set $pkg android:mock_location allow")
        shell("dumpsys deviceidle whitelist +$pkg")
    }

    private var trafficWatch: Thread? = null
    private val areaTraffic = java.util.concurrent.atomic.AtomicInteger(0)
    private val routeTrafficStates = java.util.concurrent.atomic.AtomicInteger(0)

    /**
     * 有路線時路況只畫路線上的車多／壅塞，不該出現順暢（FREE）。每 100 毫秒看一次 live
     * （每秒取樣會漏掉一閃而過的整片附近路況），出現就記下來。
     */
    private fun watchRouteTraffic() {
        if (trafficWatch != null) return
        trafficWatch = Thread {
            var last: com.charlie.weather.data.LiveRide? = null
            while (!Thread.currentThread().isInterrupted) {
                val live = RideService.live.value
                if (live !== last && live != null) {
                    last = live
                    if (live.navPath != null && live.traffic.isNotEmpty()) routeTrafficStates.incrementAndGet()
                    if (live.navPath != null && live.traffic.any { it.level == com.charlie.weather.data.TrafficLevel.FREE }) {
                        if (areaTraffic.incrementAndGet() <= 5) {
                            shots.note("AREA_TRAFFIC path=${live.navPath?.size} 路況=${live.traffic.groupingBy { it.level }.eachCount()}")
                        }
                    }
                }
                try { Thread.sleep(100) } catch (e: InterruptedException) { break }
            }
        }.apply { isDaemon = true; start() }
    }

    fun finishTrafficWatch() {
        val t = trafficWatch ?: return
        t.interrupt()
        t.join(1000)
        trafficWatch = null
        check("no_area_traffic_on_route", areaTraffic.get() == 0,
            "有路線時出現順暢路段 ${areaTraffic.get()} 次（路線上有路況的狀態 ${routeTrafficStates.get()} 次）")
    }

    fun begin(name: String) {
        shots.close()
        shots = Shots(ctx, name, inst) { dismissAnr() }
        shots.note("SCENARIO $name")
    }

    fun check(name: String, ok: Boolean, detail: String) = shots.note("CHECK ${if (ok) "PASS" else "FAIL"} $name：$detail")

    fun launchApp() {
        if (scenario == null) scenario = ActivityScenario.launch(Intent(ctx, MainActivity::class.java))
        else ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun openRideScreen() {
        ctx.startActivity(
            Intent(ctx, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_OPEN_RIDE, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
    }

    /** 在起點等定位、查路線（真的網路查詢）、開始導航並打開導航畫面 */
    fun startRoute(from: LatLon, to: LatLon): com.charlie.weather.data.RouteData {
        watchRouteTraffic()
        holdAt(from, seconds = 3)
        launchApp()
        Thread.sleep(2000)
        val data = runBlocking {
            WeatherRepository.get(ctx).routeData(
                RideE2ETest.city("e2e-from", "起點", from),
                RideE2ETest.city("e2e-to", "終點", to),
                TravelMode.CAR,
            )
        }
        RideService.start(ctx, data)
        openRideScreen()
        return data
    }

    fun startDrive() {
        RideService.startDrive(ctx)
        openRideScreen()
    }

    /** 等 Valhalla 導航路線（最多 40 秒），期間一直在原地回報位置 */
    fun waitNavPath(): List<LatLon>? {
        val here = gps.last ?: return null
        holdAt(here, seconds = 40, until = { RideService.live.value?.navPath != null })
        return RideService.live.value?.navPath.also { if (it == null) shots.note("40 秒內沒有導航路線：${summary()}") }
    }

    /** 停在 [p] 最多 [seconds] 秒，每秒回報一次位置並記錄狀態；[until] 成立就提早結束 */
    fun holdAt(p: LatLon, seconds: Int, until: () -> Boolean = { false }) {
        repeat(seconds) {
            if (until()) return
            gps.push(p, bearing = gps.lastBearing, speedMps = 0f)
            Thread.sleep(1000)
            shots.note("hold ${summary()}")
        }
    }

    /**
     * 沿 [path] 以 [kmh] 每秒移動一次；[stopAfterM] 走到這裡就停。
     * 每 [shotEverySec] 秒截一張（0 不定時截），轉彎指示換了也截一張。回傳停下的位置。
     */
    fun driveAlong(
        path: List<LatLon>,
        kmh: Double,
        stopAfterM: Double = Double.MAX_VALUE,
        shotEverySec: Int,
        onTick: (com.charlie.weather.data.LiveRide?) -> Unit = {},
    ): LatLon {
        val total = Geo.length(path)
        val stepM = kmh / 3.6
        var d = 0.0
        var sec = 0
        var lastPrimary: String? = RideService.live.value?.nav?.primary
        var pending = -1
        var here = path.first()
        while (d < minOf(total, stopAfterM)) {
            d = minOf(d + stepM, total, stopAfterM)
            val (p, bearing) = Geo.along(path, d)
            here = p
            gps.push(p, bearing.toFloat(), (kmh / 3.6).toFloat())
            Thread.sleep(1000)
            sec++
            val live = RideService.live.value
            shots.note("t=$sec d=${d.roundToInt()}/${total.roundToInt()} ${summary(live)}")
            onTick(live)
            val primary = live?.nav?.primary
            if (primary != lastPrimary) {
                lastPrimary = primary
                pending = sec + 2
            }
            if (sec == pending) shots.take("turn_${sec}s")
            else if (shotEverySec > 0 && sec % shotEverySec == 0) shots.take("t${sec}s")
            if (live == null && RideService.active.value.not()) {
                shots.note("導航在 d=${d.roundToInt()} 公尺時結束")
                break
            }
        }
        return here
    }

    /**
     * 打開最近使用的 App 按「全部清除」（等於把卡片滑掉，系統一樣會呼叫 onTaskRemoved）。
     * 模擬器的桌面 App 常卡住，直接滑卡片不可靠。
     */
    fun swipeFromRecents() {
        val device = androidx.test.uiautomator.UiDevice.getInstance(inst)
        val clear = java.util.regex.Pattern.compile("Clear all|全部清除|清除全部")
        var cleared = false
        for (attempt in 1..3) {
            device.pressRecentApps()
            Thread.sleep(3000)
            dismissAnr()
            var button = device.findObject(androidx.test.uiautomator.By.text(clear))
            repeat(4) {
                if (button == null) {
                    device.swipe(device.displayWidth / 5, device.displayHeight / 2, device.displayWidth * 4 / 5, device.displayHeight / 2, 15)
                    Thread.sleep(800)
                    button = device.findObject(androidx.test.uiautomator.By.text(clear))
                }
            }
            shots.take("recents")
            if (button != null) {
                button.click()
                cleared = true
                break
            }
            device.pressHome()
            Thread.sleep(1500)
        }
        shots.note("最近使用的 App：${if (cleared) "已全部清除" else "找不到全部清除"}")
        Thread.sleep(1500)
        device.pressHome()
        scenario = null
    }

    /** 模擬器的桌面 App 常跳「沒有回應」，按「等待」關掉，免得蓋住截圖 */
    fun dismissAnr() {
        val device = androidx.test.uiautomator.UiDevice.getInstance(inst)
        repeat(2) {
            val wait = device.findObject(androidx.test.uiautomator.By.text(java.util.regex.Pattern.compile("Wait|等待"))) ?: return
            wait.click()
            Thread.sleep(500)
        }
    }

    fun summary(l: com.charlie.weather.data.LiveRide? = RideService.live.value): String {
        if (l == null) return "live=null active=${RideService.active.value}"
        val nav = l.nav?.let { "${it.kind} ${it.distanceM.roundToInt()}m「${it.primary}」剩${it.remainingM.roundToInt()}m then=${it.then}" }
        val traffic = l.traffic.groupingBy { it.level }.eachCount()
        val markers = l.markers.joinToString(",") { "${it.kind}:${it.text}" }
        val ahead = l.ahead.joinToString(",") { "${it.kind} ${"%.1f".format(it.km)}km ${it.title}" }
        return "title=${l.title} | detail=${l.detail} | 時速=${l.speedKmh} | nav=$nav | note=${l.navNote} | path=${l.navPath?.size} | " +
            "路況=$traffic ${l.trafficNote ?: ""} | 標示=[$markers] | 測速=${l.camera}/${l.cameraDetail}/${l.cameraLimit} | 前方=[$ahead]"
    }
}

class FakeGps(private val ctx: android.content.Context) {
    private val lm = ctx.getSystemService(android.location.LocationManager::class.java)
    private val providers = listOf(android.location.LocationManager.GPS_PROVIDER, android.location.LocationManager.NETWORK_PROVIDER)
    var last: LatLon? = null
        private set
    var lastBearing = 0f
        private set

    @Suppress("DEPRECATION")
    fun start() {
        providers.forEach { p ->
            runCatching { lm.removeTestProvider(p) }
            lm.addTestProvider(p, false, false, false, false, true, true, true, android.location.Criteria.POWER_LOW, android.location.Criteria.ACCURACY_FINE)
            lm.setTestProviderEnabled(p, true)
        }
    }

    fun stop() = providers.forEach { runCatching { lm.removeTestProvider(it) } }

    fun push(p: LatLon, bearing: Float, speedMps: Float) {
        last = p
        lastBearing = bearing
        providers.forEach { provider ->
            val loc = android.location.Location(provider).apply {
                latitude = p.latitude
                longitude = p.longitude
                altitude = 15.0
                accuracy = if (provider == android.location.LocationManager.GPS_PROVIDER) 4f else 30f
                this.bearing = (bearing + 360) % 360
                speed = speedMps
                time = System.currentTimeMillis()
                elapsedRealtimeNanos = android.os.SystemClock.elapsedRealtimeNanos()
            }
            lm.setTestProviderLocation(provider, loc)
        }
    }
}

/** 截圖與狀態記錄，存在 Android/data/<套件>/files/e2e/<情境>/ */
class Shots(
    ctx: android.content.Context,
    name: String,
    private val inst: android.app.Instrumentation,
    private val beforeShot: () -> Unit = {},
) {
    private val dir = java.io.File(ctx.getExternalFilesDir(null), "e2e/$name").apply {
        deleteRecursively()
        mkdirs()
    }
    private val log = java.io.File(dir, "timeline.txt").bufferedWriter()
    private var n = 0
    private val start = System.currentTimeMillis()

    fun take(label: String) {
        beforeShot()
        val bmp = inst.uiAutomation.takeScreenshot() ?: return note("SHOT 失敗 $label")
        val file = java.io.File(dir, "%02d_%s.png".format(n++, label))
        file.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        note("SHOT ${file.name}")
    }

    fun note(line: String) {
        val text = "[${(System.currentTimeMillis() - start) / 1000}s] $line"
        android.util.Log.i("RideE2E", text)
        log.appendLine(text)
        log.flush()
    }

    fun close() = runCatching { log.close() }
}

object Geo {
    private const val R = 6_371_000.0

    fun distance(a: LatLon, b: LatLon): Double {
        val dLat = Math.toRadians(b.latitude - a.latitude)
        val dLon = Math.toRadians(b.longitude - a.longitude)
        val x = Math.sin(dLat / 2).let { it * it } +
            Math.cos(Math.toRadians(a.latitude)) * Math.cos(Math.toRadians(b.latitude)) * Math.sin(dLon / 2).let { it * it }
        return 2 * R * Math.asin(Math.sqrt(x))
    }

    fun bearing(a: LatLon, b: LatLon): Double {
        val la1 = Math.toRadians(a.latitude)
        val la2 = Math.toRadians(b.latitude)
        val dLon = Math.toRadians(b.longitude - a.longitude)
        val y = Math.sin(dLon) * Math.cos(la2)
        val x = Math.cos(la1) * Math.sin(la2) - Math.sin(la1) * Math.cos(la2) * Math.cos(dLon)
        return (Math.toDegrees(Math.atan2(y, x)) + 360) % 360
    }

    fun offset(p: LatLon, bearingDeg: Double, meters: Double): LatLon {
        val d = meters / R
        val b = Math.toRadians(bearingDeg)
        val la1 = Math.toRadians(p.latitude)
        val lo1 = Math.toRadians(p.longitude)
        val la2 = Math.asin(Math.sin(la1) * Math.cos(d) + Math.cos(la1) * Math.sin(d) * Math.cos(b))
        val lo2 = lo1 + Math.atan2(Math.sin(b) * Math.sin(d) * Math.cos(la1), Math.cos(d) - Math.sin(la1) * Math.sin(la2))
        return LatLon(Math.toDegrees(la2), Math.toDegrees(lo2))
    }

    fun length(path: List<LatLon>): Double = path.zipWithNext { a, b -> distance(a, b) }.sum()

    /** 沿路線 [m] 公尺處的位置與行進方位 */
    fun along(path: List<LatLon>, m: Double): Pair<LatLon, Double> {
        var left = m
        for ((a, b) in path.zipWithNext()) {
            val seg = distance(a, b)
            if (seg <= 0) continue
            if (left <= seg) {
                val f = left / seg
                return LatLon(a.latitude + (b.latitude - a.latitude) * f, a.longitude + (b.longitude - a.longitude) * f) to bearing(a, b)
            }
            left -= seg
        }
        val n = path.size
        return path.last() to if (n >= 2) bearing(path[n - 2], path[n - 1]) else 0.0
    }
}
