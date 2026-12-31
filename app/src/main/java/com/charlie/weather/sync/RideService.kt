package com.charlie.weather.sync

import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.charlie.weather.MainActivity
import com.charlie.weather.R
import com.charlie.weather.data.AppSettings
import com.charlie.weather.data.AutoPause
import com.charlie.weather.data.Garage
import com.charlie.weather.data.Maintenance
import com.charlie.weather.data.CameraAhead
import com.charlie.weather.data.CameraAlerts
import com.charlie.weather.data.Geo
import com.charlie.weather.data.RideMarker
import com.charlie.weather.data.RouteTraffic
import com.charlie.weather.data.CameraReportRepository
import com.charlie.weather.data.ClimbCounter
import com.charlie.weather.data.Commute
import com.charlie.weather.data.GpsSignal
import com.charlie.weather.data.JourneyStore
import com.charlie.weather.data.LatLon
import com.charlie.weather.data.LocationProvider
import com.charlie.weather.data.AheadItem
import com.charlie.weather.data.AheadKind
import com.charlie.weather.data.City
import com.charlie.weather.data.NavStops
import com.charlie.weather.data.NextStop
import com.charlie.weather.data.StopEvent
import com.charlie.weather.data.StopProgress
import com.charlie.weather.data.NowWeather
import com.charlie.weather.data.NavAlong
import com.charlie.weather.data.NearbyRain
import com.charlie.weather.data.RadarNearby
import com.charlie.weather.data.RideAhead
import com.charlie.weather.data.TrafficArea
import com.charlie.weather.data.TrafficResult
import com.charlie.weather.data.TrafficSegment
import com.charlie.weather.data.RainNowcast
import com.charlie.weather.data.ReportResult
import com.charlie.weather.data.LiveRide
import com.charlie.weather.data.NavGuide
import com.charlie.weather.data.RouteSource
import com.charlie.weather.data.RoutePath
import com.charlie.weather.data.RouteMatch
import com.charlie.weather.data.NavInstruction
import com.charlie.weather.data.Weather
import com.charlie.weather.data.NavVoice
import com.charlie.weather.data.NavRoute
import com.charlie.weather.data.Valhalla
import com.charlie.weather.data.RideTracker
import com.charlie.weather.data.RouteCamera
import com.charlie.weather.data.RouteData
import com.charlie.weather.data.SpeedCamera
import com.charlie.weather.data.SpeedCameraRepository
import com.charlie.weather.data.Track
import com.charlie.weather.data.TrackPoint
import com.charlie.weather.data.WeatherSample
import com.charlie.weather.data.TravelMode
import com.charlie.weather.data.WeatherRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDateTime
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 前景服務持續取得位置，有兩種模式：
 * - 騎乘中（有路線，[start]）：常駐通知顯示前方天氣與抵達時間；前方 20 分鐘內會遇到雨時另外跳出提醒
 *   （同一段雨只提醒一次）。開啟測速照相提醒時，路線前方 500 公尺內有測速照相也會提醒。抵達終點時停止。
 * - 行車提醒（沒有目的地，[startDrive]）：依行進方向提醒前方的測速照相；停留太久自動結束或暫停（見下）。
 * - 記錄足跡（[startRecord]）：只記錄軌跡，不提醒測速照相。
 * 停留太久時：開啟「移動時自動繼續」且有體能活動權限就自動暫停（記錄足跡 5 分鐘、行車提醒 10 分鐘），
 * 用 [MovementDetector] 等開始移動再自動繼續；否則照舊自動結束（記錄足跡 1 小時、行車提醒 20 分鐘）。
 * 前兩種模式都可以從通知「回報測速」分享移動式測速，並可用語音播報。按「結束」時停止。
 * 開啟足跡紀錄時（預設開），從開始到結束的軌跡會存成一趟足跡（[JourneyStore]），切換模式不會中斷。
 * 記錄足跡時可以暫停，不限時間：暫停期間不定位（省電），時間與距離都不算；手動暫停也會在移動時自動繼續。
 * 路線資料只放在記憶體；程序被系統回收後服務不會自行恢復。
 */
class RideService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var settings: AppSettings
    private var loops: Job? = null
    private var lastLocation: Location? = null

    /** 最近幾秒的 GPS 位置，用來自己算時速（模擬定位或部分手機回報的速度不可靠） */
    private val recentFixes = ArrayDeque<Location>()
    private var lastGpsAt = 0L
    private var alertedPlace: String? = null
    private var lastStatusAt = 0L
    private var listener: LocationListener? = null

    /**
     * GPS 不設距離門檻（停著也每 [locationIntervalMs] 收到一次，時速才會變 0、GPS 訊號才不會誤判斷訊），
     * 但只有離上次處理的點超過 [locationMinM] 才往下記錄足跡、判斷停留與測速照相，和以前系統過濾的效果一樣。
     */
    private var locationIntervalMs = LOCATION_MS
    private var locationMinM = LOCATION_M
    private var lastHandled: Location? = null

    /** 已提醒過的測速照相與提醒時間（同一處 [REALERT_MS] 內不重複） */
    private val alertedCameras = mutableMapOf<String, Long>()

    /** 行車提醒用的全部固定式測速照相 */
    private var fixedCameras: List<SpeedCamera> = emptyList()

    /** 使用者回報的移動式測速（定期更新） */
    private var mobileCameras: List<SpeedCamera> = emptyList()

    /** 騎乘中：路線上的測速照相（固定式加上最新的移動式回報） */
    private var routeCameras: List<RouteCamera> = emptyList()

    /** 行車提醒：最後一次移動超過 [STILL_KM] 的位置與時間，用來判斷停下來了 */
    private var anchor: Location? = null
    private var movedAt = 0L
    private var lastCamera: String? = null

    /** 最近一次測速照相提醒的標題、內文與時間（App 內騎乘中畫面顯示） */
    private var cameraAlert: Pair<String, String>? = null
    private var cameraAlertAt = 0L
    /** 正在接近的測速照相，和提醒後最近到幾公尺 */
    private var nearCamera: SpeedCamera? = null
    private var nearCameraM = 0.0
    /** 路線上還沒經過的測速照相（地圖標示用） */
    private var camerasAhead: List<SpeedCamera> = emptyList()

    /** 足跡紀錄：還沒寫入檔案的點、上一個記下的點與目前里程 */
    private var recording = false
    private var recordJob: Job? = null
    private val pendingPoints = mutableListOf<TrackPoint>()
    private var lastTrackPoint: TrackPoint? = null
    private var recordedKm = 0.0
    private val weatherSamples = mutableListOf<WeatherSample>()

    /** 記錄足跡的開始時間、暫停狀態與累計爬升 */
    private var startedAt = 0L
    private var paused = false
    private var pausedAt = 0L
    private var pausedMs = 0L
    private var climb = ClimbCounter()

    /** 停留太久自動暫停的；暫停期間正在用活動偵測等開始移動 */
    private var autoPaused = false
    private var watchingMovement = false

    /** 在 App 裡確認過「太短，刪除並結束」，不必再通知沒有儲存 */
    private var discardNotice = false
    private var lastGpsAccuracy: Float? = null

    /** 轉彎指示：Valhalla 規劃的導航路線、目前的指示、行進方向與偏離路線的次數 */
    private var navRoute: NavRoute? = null
    private var weatherAlongJob: Job? = null
    private var lastWeatherAlongAt = 0L
    private var navInstruction: NavInstruction? = null
    private var navNote: String? = null
    private var navJob: Job? = null
    private var lastBearing: Float? = null
    private var offRouteFixes = 0

    /** 這趟是否曾經離開過終點附近；一開始就在終點附近時不要馬上判定抵達而結束 */
    private var leftDestination = false
    /** 目前的導航路線是從第幾個停靠點起規劃的（之前的已經到過） */
    private var navStopBase = 0
    /** 導航中換過目的地或停靠點：天氣的路線可能還是舊的，抵達改看導航路線 */
    private var navChanged = false
    private var lastRerouteAt = 0L

    /** 行車提醒記錄足跡時用的雷達短時預報（騎乘中用路線資料裡的） */
    private var driveRadar: RainNowcast? = null
    /** 雷達查過一次了（不論有沒有拿到）；還沒查完前不顯示預報的雨量數字 */
    private var driveRadarTried = false

    /** 目前位置的天氣，畫面顯示用 */
    private var nowWeather: NowWeather? = null

    /** 有路線時「沿路前方」清單與要畫雨的路段 */
    private var aheadItems: List<AheadItem> = emptyList()
    private var rainSpots: List<LatLon> = emptyList()
    private var rainLines: List<List<LatLon>> = emptyList()
    /** 地圖上的即時路況 */
    private var traffic: List<TrafficSegment> = emptyList()
    private var trafficNote: String? = null
    /** 導航路線上車多與壅塞的段，用來算慢幾分鐘 */
    private var routeTraffic: List<RouteTraffic> = emptyList()
    private val trafficWake = Channel<Unit>(Channel.CONFLATED)
    private val journeys by lazy { JourneyStore(this) }

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var ttsFailed = false
    /** 語音引擎還沒準備好時先留著的最後一句 */
    private var pendingSpeech: String? = null
    private val navVoice = NavVoice()
    /** 「全程幾公里、幾分鐘」還沒說 */
    private var totalPending = false
    /** 「我的位置」的快取預報；直接出發和導航在附近時都用它的氣溫，才不會同一地點兩個數字 */
    private var localWeather: Pair<LatLon, Weather>? = null

    private val repository get() = WeatherRepository.get(this)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        settings = AppSettings(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                if (intent.getBooleanExtra(EXTRA_DISCARD, false)) discardNotice = true
                stopRide()
                return START_NOT_STICKY
            }
            ACTION_REPORT -> {
                val fromApp = intent.getBooleanExtra(EXTRA_FROM_APP, false)
                if (listener == null) stopSelf() else scope.launch { report(fromApp) }
                return START_NOT_STICKY
            }
            ACTION_PAUSE -> {
                if (loops == null) stopSelf() else pause()
                return START_NOT_STICKY
            }
            ACTION_VOICE -> {
                if (loops == null) stopSelf() else setVoice(intent.getBooleanExtra(EXTRA_VOICE_ON, true))
                return START_NOT_STICKY
            }
            ACTION_CONTINUE_STOP -> {
                if (loops == null) stopSelf() else continueFromStop()
                return START_NOT_STICKY
            }
            ACTION_CHANGE_PLAN -> {
                val change = pendingChange
                pendingChange = null
                if (loops == null) stopSelf() else if (change != null) changePlan(change.first, change.second)
                return START_NOT_STICKY
            }
            ACTION_RESUME -> {
                when {
                    loops == null -> stopSelf()
                    intent.getBooleanExtra(EXTRA_AUTO, false) -> autoResume()
                    else -> resume()
                }
                return START_NOT_STICKY
            }
        }
        if (route == null && !drive && !recordOnly) {
            stopRide()
            return START_NOT_STICKY
        }
        WeatherNotifier.createChannels(this)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        val title = when {
            route != null -> "沿路天氣提醒"
            drive -> "行車提醒"
            else -> "足跡記錄中"
        }
        try {
            ServiceCompat.startForeground(this, ID_ONGOING, ongoing(title, "正在取得位置…"), type)
        } catch (e: Exception) {
            // 沒有定位權限或系統不允許從背景啟動
            stopRide()
            return START_NOT_STICKY
        }
        _active.value = route != null
        _driving.value = drive
        cameraAlert = null
        nearCamera = null
        camerasAhead = emptyList()
        // 暫停中改開始騎乘或行車提醒：接著記錄
        if (paused) endPause()
        _live.value = LiveRide(
            routeName = route?.let { "${it.from.displayName} → ${it.to.displayName}" },
            title = title.takeIf { route == null && !drive } ?: if (route != null) "導航中" else "行車提醒中",
            detail = "正在取得位置…",
            recordOnly = recordOnly,
        )
        alertedPlace = null
        alertedCameras.clear()
        recentFixes.clear()
        lastGpsAt = 0L
        fixedCameras = emptyList()
        mobileCameras = emptyList()
        routeCameras = route?.cameras.orEmpty()
        anchor = null
        movedAt = System.currentTimeMillis()
        lastCamera = null
        lastStatusAt = 0L
        if (settings.voiceAlerts) initSpeech()
        if (!recording && (settings.recordJourneys || recordOnly)) startRecording()
        // 切換模式時重新開始定位（間隔可能不同）與背景工作
        stopLocationUpdates()
        startLocationUpdates()
        loops?.cancel()
        navRoute = null
        weatherAlongJob?.cancel()
        lastWeatherAlongAt = 0L
        navInstruction = null
        navVoice.reset()
        totalPending = false
        navNote = null
        offRouteFixes = 0
        lastBearing = null
        aheadItems = emptyList()
        rainSpots = emptyList()
        rainLines = emptyList()
        leftDestination = false
        stops = StopProgress()
        navStopBase = 0
        navChanged = false
        route?.let { data -> planNav(LatLon(data.from.latitude, data.from.longitude), null, "規劃路線中…") }
        traffic = emptyList()
        routeTraffic = emptyList()
        trafficNote = null
        loops = scope.launch {
            launch { trafficLoop() }
            launch { refreshLoop() }
            launch { driveWeatherLoop() }
            launch { cameraLoop() }
        }
        return START_NOT_STICKY
    }

    /**
     * 載入測速照相：騎乘中補上設定開啟後才查的路線（或查詢時沒抓到），行車提醒載入全部；
     * 之後每 [MOBILE_MS] 更新一次移動式測速的回報。有測速照相後改用較頻繁的定位。
     */
    private suspend fun cameraLoop() {
        val data = route
        val needCameras = settings.speedCameras && !recordOnly && (data == null || (data.mode != TravelMode.WALK && data.mode != TravelMode.BIKE))
        if (!needCameras) return
        val hadCameras = routeCameras.isNotEmpty()
        if (data == null) {
            fixedCameras = withContext(Dispatchers.IO) { repository.allSpeedCameras() }
        } else {
            // 偏離規劃路線（導航改道、自己抄小路）時改用行進方向找前方的測速照相
            val fixed = withContext(Dispatchers.IO) { repository.speedCameras() }
            fixedCameras = fixed
            if (data.cameras.isEmpty()) {
                val along = withContext(Dispatchers.Default) { SpeedCameraRepository.along(fixed, data.path) }
                route = route?.copy(cameras = along)
                routeCameras = along
            }
        }
        if (!hadCameras && (fixedCameras.isNotEmpty() || routeCameras.isNotEmpty())) {
            stopLocationUpdates()
            startLocationUpdates()
        }
        while (scope.isActive) {
            refreshMobile()
            delay(MOBILE_MS)
        }
    }

    private suspend fun refreshMobile() {
        val reports = withContext(Dispatchers.IO) { repository.cameraReports.recent() }
        mobileCameras = reports
        val data = route ?: return
        val fixed = data.cameras.filterNot { it.camera.mobile }
        val mobile = withContext(Dispatchers.Default) { SpeedCameraRepository.along(reports, data.path) }
        val combined = (fixed + mobile).sortedBy { it.fraction }
        if (combined.isNotEmpty() && routeCameras.isEmpty()) {
            routeCameras = combined
            stopLocationUpdates()
            startLocationUpdates()
        } else {
            routeCameras = combined
        }
    }

    private fun stopLocationUpdates() {
        listener?.let { l -> getSystemService(LocationManager::class.java)?.removeUpdates(l) }
        listener = null
    }

    /**
     * 即時路況每 2 分鐘更新：有導航路線時查路線經過的範圍，只留路線旁車多或壅塞的路段（路線本身是藍色）；
     * 沒有路線時查目前位置附近約 2 公里，順暢的也畫。
     */
    private suspend fun trafficLoop() {
        while (scope.isActive) {
            val here = lastLocation?.let { LatLon(it.latitude, it.longitude) }
            val path = navRoute?.points
            val box = when {
                path != null && path.size >= 2 -> TrafficArea.around(path, TRAFFIC_ROUTE_PAD_KM)
                here != null -> TrafficArea.around(listOf(here), TRAFFIC_NEAR_KM)
                else -> null
            }
            // 還沒定位，或有目的地但導航路線還沒規劃好：過幾秒再試，不要等滿 2 分鐘
            val waiting = box == null || (route != null && path == null && navJob?.isActive == true)
            var retryInMs: Long? = null
            if (box != null && !paused) {
                if (traffic.isEmpty() && trafficNote == null) {
                    // 第一次要下載路段線形，可能要一陣子
                    trafficNote = "查詢中…"
                    _live.update { it?.copy(trafficNote = trafficNote) }
                }
                val found = try {
                    repository.traffic(box[0], box[1], box[2], box[3])
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    TrafficResult(emptyList(), "查詢失敗：${e.javaClass.simpleName}")
                }
                val nav = navRoute
                // 走路、騎腳踏車不受車流影響，不算慢幾分鐘
                val motor = route?.mode == TravelMode.CAR || route?.mode == TravelMode.SCOOTER
                val onRoute = if (path == null || path.size < 2) null else withContext(Dispatchers.Default) {
                    TrafficArea.onRoute(found.segments, path) { along -> if (motor) nav?.plannedKmh(along) else null }
                }
                // 查詢期間路線規劃好或改道了：這份是照舊範圍查的，丟掉重算
                if (navRoute?.points !== path) continue
                routeTraffic = onRoute.orEmpty()
                // 導航路線還在規劃時不畫附近的路況，等路線好了直接畫路線的；規劃失敗才退回畫附近
                traffic = onRoute?.map { TrafficSegment(it.points, it.level) } ?: if (waiting) emptyList() else found.segments
                // 有路線時只畫車多、壅塞：查到路況但路線上都順暢就不必說原因
                trafficNote = found.note
                navInstruction = navInstruction?.let { old -> lastLocation?.let(::instructionAt) ?: old }
                _live.update { it?.copy(nav = navInstruction, traffic = traffic, trafficNote = trafficNote) }
                if (onRoute != null) announceTotal()
                // 「沿路前方」的壅塞和抵達時間馬上更新
                if (route != null) update()
                if (found.keyRejected) return
                retryInMs = found.retryInMs
            }
            // 換了導航路線就馬上重算，不等下一次
            withTimeoutOrNull(if (waiting) SOON_MS else retryInMs ?: TRAFFIC_MS) { trafficWake.receive() }
        }
    }

    /**
     * 騎乘中：沒有新位置時也每 2 分鐘重算（時間在走），每 10 分鐘更新雷達短時預報。
     * 行車提醒：更新常駐通知，停留太久就結束。
     */
    private suspend fun refreshLoop() {
        var lastRadar = 0L
        while (scope.isActive) {
            repository.primaryCity()?.let { city -> repository.cached(city)?.let { localWeather = LatLon(city.latitude, city.longitude) to it } }
            if (route != null && System.currentTimeMillis() - lastRadar >= RADAR_MS) {
                val radar = withContext(Dispatchers.IO) { repository.nowcast() }
                route = route?.copy(nowcast = radar ?: route?.nowcast)
                lastRadar = System.currentTimeMillis()
            } else if (route == null && (recording || drive) && System.currentTimeMillis() - lastRadar >= RADAR_MS) {
                driveRadar = withContext(Dispatchers.IO) { repository.nowcast() } ?: driveRadar
                lastRadar = System.currentTimeMillis()
                driveRadarTried = true
                // 雷達到了就馬上重算目前雨量，不要和附近的雨、導航畫面說的不一樣
                if (!paused) sampleDriveWeather()
            }
            // 暫停中不定位，也不自動結束；能自動繼續時，停下來改成自動暫停而不是結束
            val still = System.currentTimeMillis() - movedAt
            if (route == null && !paused && canAutoResume() && still >= AutoPause.ms(settings.autoPauseMinutes, recordOnly)) {
                pause(auto = true)
                delay(REFRESH_MS)
                continue
            }
            val stillMs = if (recordOnly) RECORD_STILL_MS else STILL_MS
            if (route == null && !paused && still >= stillMs) {
                if (settings.rideEndNotices) notify(
                    ID_REPORT,
                    NotificationCompat.Builder(this, WeatherNotifier.CHANNEL_RIDE)
                        .setSmallIcon(R.drawable.ic_stat_weather)
                        .setContentTitle(if (recordOnly) "足跡記錄已結束" else "行車提醒已結束")
                        .setContentText("已停留超過 ${stillMs / 60_000} 分鐘")
                        .setContentIntent(openApp())
                        .setAutoCancel(true)
                        .setTimeoutAfter(10 * 60_000L)
                        .build(),
                )
                stopRide()
                return
            }
            update()
            delay(REFRESH_MS)
        }
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        if (listener != null || !LocationProvider(this).hasPermission()) return
        val lm = getSystemService(LocationManager::class.java) ?: return
        val l = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                val now = System.currentTimeMillis()
                if (location.provider == LocationManager.GPS_PROVIDER) {
                    lastGpsAt = now
                    lastGpsAccuracy = location.accuracy.takeIf { location.hasAccuracy() }
                    recentFixes.addLast(location)
                    while (recentFixes.size > 2 && location.time - recentFixes.first().time > SPEED_WINDOW_MS) recentFixes.removeFirst()
                    val speed = speedKmh().takeUnless { paused }
                    // 停著或很慢時 GPS 的方位不可靠，地圖沿用上次的方向
                    if (location.hasBearing() && (speed ?: 0) >= MIN_BEARING_KMH) lastBearing = location.bearing
                    if (!paused) navigate(location)
                    _live.update {
                        it?.copy(
                            speedKmh = speed, gpsAt = lastGpsAt, gpsAccuracyM = lastGpsAccuracy,
                            position = LatLon(location.latitude, location.longitude), bearing = lastBearing,
                            nav = navInstruction, navPath = navRoute?.points, navNote = navNote,
                            nextStop = nextStop(), stopsLeft = stopsLeft(),
                        )
                    }
                    // 停著或移動不到門檻：只更新時速與 GPS 訊號
                    val handled = lastHandled
                    if (handled != null && handled.distanceTo(location) < locationMinM) return
                } else if (now - lastGpsAt < GPS_FRESH_MS) {
                    // 有 GPS 時不用網路定位（精度差，混在一起會讓位置跳動）
                    return
                }
                lastHandled = location
                lastLocation = location
                // 網路定位（室內收不到 GPS 時）也更新地圖位置與轉彎指示
                if (location.provider != LocationManager.GPS_PROVIDER) {
                    if (!paused) navigate(location)
                    _live.update {
                        it?.copy(
                            position = LatLon(location.latitude, location.longitude), nav = navInstruction, navPath = navRoute?.points, navNote = navNote,
                            nextStop = nextStop(), stopsLeft = stopsLeft(),
                        )
                    }
                }
                record(location)
                trackMovement(location)
                trackCamera(location)
                checkCameras(location)
                // 有測速照相時定位很頻繁，天氣不必每次都重算
                if (System.currentTimeMillis() - lastStatusAt >= STATUS_MS) update()
            }

            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) = Unit
        }
        // 要提醒測速照相或記錄足跡時需要每幾秒一次的位置，否則 20 秒、100 公尺一次就夠
        val frequent = route != null || recording || (route == null && settings.speedCameras) || routeCameras.isNotEmpty() || fixedCameras.isNotEmpty()
        val interval = if (frequent) CAMERA_LOCATION_MS else LOCATION_MS
        val distance = if (frequent) CAMERA_LOCATION_M else LOCATION_M
        locationIntervalMs = interval
        locationMinM = distance
        lastHandled = null
        // 剛開始還沒定位時先用手機最後已知的位置（10 分鐘內），地圖和轉彎指示不用等第一筆定位
        if (lastLocation == null) {
            lastLocation = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
                .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
                .filter { System.currentTimeMillis() - it.time < LAST_KNOWN_MS }
                .maxByOrNull { it.time }
                ?.also { known -> _live.update { it?.copy(position = LatLon(known.latitude, known.longitude)) } }
        }
        listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
            .forEach { provider ->
                // GPS 不設距離門檻，網路定位照舊由系統過濾
                val minM = if (provider == LocationManager.GPS_PROVIDER) 0f else distance
                runCatching { lm.requestLocationUpdates(provider, interval, minM, l, Looper.getMainLooper()) }
            }
        listener = l
    }

    private fun startRecording() {
        recording = true
        pendingPoints.clear()
        lastTrackPoint = null
        recordedKm = 0.0
        startedAt = System.currentTimeMillis()
        paused = false
        pausedMs = 0L
        climb = ClimbCounter()
        weatherSamples.clear()
        driveRadar = null
        driveRadarTried = false
        nowWeather = null
        recordJob = scope.launch {
            withContext(Dispatchers.IO) { journeys.begin() }
            while (isActive) {
                delay(FLUSH_MS)
                flushPoints()
                update()
            }
        }
    }

    /** 把精度夠、不是跳點的位置加進足跡 */
    private fun record(location: Location) {
        if (!recording) return
        val point = TrackPoint(location.time, location.latitude, location.longitude, location.accuracy.takeIf { location.hasAccuracy() })
        val previous = lastTrackPoint
        if (!Track.accept(previous, point)) return
        if (previous != null) recordedKm += Track.distanceKm(previous.position, point.position)
        lastTrackPoint = point
        pendingPoints += point
        if (location.provider == LocationManager.GPS_PROVIDER && location.hasAltitude() && altitudeReliable(location)) {
            climb.add(location.altitude)
        }
    }

    private fun altitudeReliable(location: Location): Boolean =
        !location.hasVerticalAccuracy() || location.verticalAccuracyMeters <= MAX_VERTICAL_ACCURACY_M

    /** 記錄足跡中、設定開著且有體能活動權限：暫停後偵測到移動會自動繼續 */
    private fun canAutoResume(): Boolean = recording && settings.autoResume && MovementDetector.hasPermission(this)

    /**
     * 暫停記錄：停止定位，之後的軌跡是新的一段。不限時間；
     * 能自動繼續時改用活動偵測等開始移動。[auto] 是停留太久自動暫停。
     */
    private fun pause(auto: Boolean = false) {
        if (!recording || paused) return
        paused = true
        autoPaused = auto
        pausedAt = System.currentTimeMillis()
        stopLocationUpdates()
        watchingMovement = canAutoResume() && MovementDetector.start(this)
        val batch = pendingPoints.toList()
        pendingPoints.clear()
        journeys.append(batch)
        journeys.pause()
        lastTrackPoint = null
        recentFixes.clear()
        update()
    }

    private fun resume() {
        if (!paused) return
        endPause()
        startLocationUpdates()
        update()
    }

    /** 活動偵測說開始移動了：自動繼續，另外通知一聲（可以馬上按暫停改回來） */
    private fun autoResume() {
        // 剛暫停時活動偵測可能先回報暫停前的狀態（例如還在車上），不算
        if (!paused || !watchingMovement || System.currentTimeMillis() - pausedAt < AUTO_RESUME_GRACE_MS) return
        resume()
        notify(
            ID_REPORT,
            NotificationCompat.Builder(this, WeatherNotifier.CHANNEL_RIDE)
                .setSmallIcon(R.drawable.ic_stat_weather)
                .setContentTitle("偵測到移動，已繼續記錄")
                .setContentText("不想記這段的話按「暫停」")
                .setContentIntent(openApp())
                .addAction(
                    0, "暫停",
                    PendingIntent.getService(
                        this, 5, Intent(this, RideService::class.java).setAction(ACTION_PAUSE),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    ),
                )
                .setAutoCancel(true)
                .setTimeoutAfter(2 * 60_000L)
                .build(),
        )
    }

    private fun endPause() {
        if (watchingMovement) MovementDetector.stop(this)
        watchingMovement = false
        autoPaused = false
        paused = false
        pausedMs += System.currentTimeMillis() - pausedAt
        climb.restart()
        anchor = null
        movedAt = System.currentTimeMillis()
    }

    private suspend fun flushPoints() {
        if (pendingPoints.isEmpty()) return
        val batch = pendingPoints.toList()
        pendingPoints.clear()
        withContext(Dispatchers.IO) { journeys.append(batch) }
    }

    /** 結束足跡紀錄：服務停止後仍在背景整理存檔，存好時通知 */
    private fun finishRecording() {
        if (!recording) return
        recording = false
        val job = recordJob
        recordJob = null
        val batch = pendingPoints.toList()
        pendingPoints.clear()
        val weather = weatherSamples.toList()
        weatherSamples.clear()
        val climbM = climb.climbM.takeIf { climb.hasAltitude }
        val store = journeys
        val app = applicationContext
        val notifySaved = settings.rideEndNotices
        val intentional = recordOnly && !discardNotice
        discardNotice = false
        saveScope.launch {
            job?.cancelAndJoin()
            store.append(batch)
            val journey = store.finish(weather, climbM)
            if (journey == null) {
                // 自己按「開始記錄」卻沒存到，要說一聲（騎乘與行車提醒太短是誤觸，不通知）
                if (intentional && notifySaved) savedNotice(app, "足跡太短，沒有儲存", "不到 ${(Track.MIN_KM * 1000).toInt()} 公尺或 ${Track.MIN_MS / 60_000} 分鐘的紀錄不會存")
                return@launch
            }
            JourneyStore.announce(journey)
            checkMaintenance(app, store)
            // App 開著時有「足跡已儲存」的對話框；通知可以在設定關掉
            if (!notifySaved) return@launch
            val text = "%s · %.1f 公里 · %d 分鐘".format(Locale.US, journey.title, journey.distanceKm, journey.durationMinutes)
            savedNotice(app, "足跡已儲存", text)
        }
    }

    private fun trackMovement(location: Location) {
        val last = anchor
        if (last == null || last.distanceTo(location) >= STILL_KM * 1000) {
            anchor = location
            movedAt = System.currentTimeMillis()
        }
    }

    /**
     * 目前時速：取「定位回報的速度」與「最近幾秒移動距離換算的速度」較低者，
     * 避免回報速度異常時誤提醒「請減速」。只用 GPS；太久沒有 GPS（[GpsSignal.staleMs]）就是 null。
     */
    private fun speedKmh(): Int? {
        val first = recentFixes.firstOrNull()
        val last = recentFixes.lastOrNull() ?: return null
        // GPS 斷訊（只剩網路定位或完全沒定位）時不顯示斷訊前的舊時速
        if (!GpsSignal.isFresh(System.currentTimeMillis() - lastGpsAt, GpsSignal.staleMs(locationIntervalMs))) return null
        val seconds = if (first != null) (last.time - first.time) / 1000.0 else 0.0
        return CameraAlerts.speedKmh(
            reportedKmh = if (last.hasSpeed()) last.speed * 3.6 else null,
            meters = if (first != null) first.distanceTo(last).toDouble() else null,
            seconds = seconds,
        )
    }

    /** 提醒之後距離跟著倒數；經過了就收起來 */
    private fun trackCamera(location: Location) {
        val camera = nearCamera ?: return
        val position = LatLon(location.latitude, location.longitude)
        val meters = CameraAlerts.metersLeft(camera, position, nearCameraM)
        if (meters == null) {
            nearCamera = null
            cameraAlert = null
            _live.update { it?.copy(camera = null, cameraDetail = null, cameraLimit = null) }
            return
        }
        nearCameraM = minOf(nearCameraM, Geo.distanceM(position, camera.position))
        val ahead = CameraAhead(camera, meters)
        val title = CameraAlerts.title(ahead)
        val text = CameraAlerts.detail(ahead, speedKmh())
        cameraAlert = title to text
        cameraAlertAt = System.currentTimeMillis()
        _live.update { it?.copy(camera = title, cameraDetail = text, cameraLimit = camera.limit) }
    }

    /** 前方有測速照相時提醒；騎乘中偏離路線時不提醒（可能在別條路上） */
    private fun checkCameras(location: Location) {
        val position = LatLon(location.latitude, location.longitude)
        val speed = speedKmh()
        val data = route
        val progress = data?.let { RideTracker.progress(it.path, position) }
        val found: CameraAhead? = if (data != null && progress != null && progress.offRouteKm <= CAMERA_OFF_ROUTE_KM) {
            if (routeCameras.isEmpty()) return
            CameraAlerts.onRoute(routeCameras, data.path.distanceKm, progress.fraction)
        } else {
            // 沒有路線，或偏離規劃路線（導航改道）：用行進方向找前方的測速照相
            // 停著或很慢時 GPS 的方位不可靠
            val bearing = location.bearing.toDouble().takeIf { location.hasBearing() && (speed ?: 0) >= MIN_BEARING_KMH }
            CameraAlerts.ahead(fixedCameras + mobileCameras, position, bearing)
        }
        val ahead = found ?: return
        val key = CameraAlerts.key(ahead.camera)
        val now = System.currentTimeMillis()
        if (alertedCameras[key]?.let { now - it < REALERT_MS } == true) return
        alertedCameras[key] = now
        val title = CameraAlerts.title(ahead)
        val text = CameraAlerts.detail(ahead, speed)
        notify(
            ID_CAMERA,
            NotificationCompat.Builder(this, WeatherNotifier.CHANNEL_CAMERA)
                .setSmallIcon(R.drawable.ic_stat_weather)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(openApp())
                .setAutoCancel(true)
                .setTimeoutAfter(CAMERA_NOTIFICATION_MS)
                .build(),
        )
        speak(CameraAlerts.speech(ahead, speed))
        cameraAlert = title to text
        cameraAlertAt = now
        nearCamera = ahead.camera
        nearCameraM = Geo.distanceM(position, ahead.camera.position)
        _live.update { it?.copy(camera = title, cameraDetail = text, cameraLimit = ahead.camera.limit) }
        if (route == null) {
            lastCamera = "%02d:%02d %s".format(Locale.US, LocalDateTime.now().hour, LocalDateTime.now().minute, title.removePrefix("📷 "))
            update()
        }
    }

    private fun update() {
        val location = lastLocation
        lastStatusAt = System.currentTimeMillis()
        if (paused) {
            val next = if (watchingMovement) "開始移動時會自動繼續" else "按「繼續」接著記錄"
            val text = "已記錄 %.1f 公里 · %s，%s".format(Locale.US, recordedKm, minutesLabel(movingMs()), next)
            val title = if (autoPaused) "停下來了，已自動暫停" else "已暫停"
            notify(ID_ONGOING, ongoing(title, text))
            publish(title, "暫停期間不定位，時間和距離都不算。" + if (watchingMovement) "開始走路、騎車或坐車時會自動繼續。" else "")
            return
        }
        val data = route
        if (data == null && recordOnly) {
            val text = "已記錄 %.1f 公里 · %s".format(Locale.US, recordedKm, minutesLabel(movingMs()))
            notify(ID_ONGOING, ongoing("足跡記錄中", text))
            publish("足跡記錄中", "關掉螢幕也會繼續記錄；停下來休息可以按暫停。")
            return
        }
        if (data == null) {
            if (!drive) return
            val text = buildString {
                when {
                    !settings.speedCameras -> append(if (recording) "測速照相提醒已關閉，只記錄足跡" else "測速照相提醒已關閉（出門設定 → 騎乘與直接出發）")
                    location == null -> append("正在取得位置…")
                    else -> append("前方 ${(CameraAlerts.ALERT_KM * 1000).toInt()} 公尺內有測速照相時提醒")
                }
                if (settings.speedCameras && fixedCameras.isEmpty() && mobileCameras.isEmpty() && location != null) append("（測速照相資料下載中或無法下載）")
                lastCamera?.let { append("\n上一處：$it") }
            }
            notify(ID_ONGOING, ongoing("行車提醒中", text))
            publish("行車提醒中", text)
            return
        }
        location ?: return
        val now = LocalDateTime.now()
        val progress = RideTracker.progress(data.path, LatLon(location.latitude, location.longitude))
        // 先算目前位置的天氣：已經在下雨時，通知不能說「可能下雨」
        nowWeather = routeWeather(data, progress.fraction, location, now)?.let { NowWeather(it.temperature, it.weatherCode, it.rainMm, it.wet) } ?: nowWeather
        val rainingHere = nowWeather?.wet == true
        // 距離與時間用導航路線算，和底部的抵達一致（天氣的路線和導航路線不一定是同一條）
        val along = navRoute?.let { r ->
            NavAlong(r, navInstruction?.let { (r.lengthM - it.remainingM).coerceAtLeast(0.0) } ?: NavGuide.locate(r, LatLon(location.latitude, location.longitude)).alongM)
        }
        val motorTraffic = routeTraffic.takeIf { data.mode == TravelMode.CAR || data.mode == TravelMode.SCOOTER }.orEmpty()
        val computed = RideTracker.status(
            data, progress, now,
            nav = along, instruction = navInstruction.takeIf { along != null }, traffic = motorTraffic,
            rainingHere = rainingHere, hereMm = nowWeather?.rainMm,
        )
        if (!computed.arrived) leftDestination = true
        // 按「開始」時人已經在終點附近：照常打開地圖並說明，離開終點附近後才開始判斷抵達
        val status = if (computed.arrived && !leftDestination) {
            computed.copy(
                title = "已在${data.to.displayName}附近",
                text = "離目的地不到 ${(RideTracker.arriveKm(data.path.distanceKm) * 1000).roundToInt()} 公尺。離開這附近後會開始導航；不需要就按結束。",
                arrived = false,
            )
        } else {
            computed
        }
        notify(ID_ONGOING, ongoing(status.title, status.text))
        RideTracker.whole(data, progress.fraction, now).let { whole ->
            aheadItems = RideAhead.items(
                whole, progress.fraction, routeCameras, now,
                nav = along,
                rainingHere = rainingHere,
                hereMm = nowWeather?.rainMm,
                traffic = motorTraffic,
            )
            val hereKm = data.path.distanceKm * progress.fraction
            camerasAhead = routeCameras.filter { it.distanceKm >= hereKm - 0.02 }.sortedBy { it.distanceKm }.take(MAX_CAMERA_MARKERS).map { it.camera }
            rainSpots = RideAhead.rainSpots(whole, progress.fraction)
            rainLines = RideAhead.rainLines(whole, progress.fraction, navRoute)
        }
        publish(status.title, status.text)
        sampleWeather(data, progress.fraction, location, now)
        val rain = status.rainAhead
        val minutes = status.minutesToRain
        if (rain != null && minutes != null && minutes <= ALERT_MINUTES) {
            val key = rain.place ?: rain.point.distanceKm.toInt().toString()
            if (key != alertedPlace && settings.rideRainAlerts) {
                alertedPlace = key
                notify(
                    ID_ALERT,
                    NotificationCompat.Builder(this, WeatherNotifier.CHANNEL_RIDE_ALERT)
                        .setSmallIcon(R.drawable.ic_stat_weather)
                        .setContentTitle("☔ ${status.title}")
                        .setContentText(status.rainText ?: status.text)
                        .setStyle(NotificationCompat.BigTextStyle().bigText(status.rainText ?: status.text))
                        .setContentIntent(openApp())
                        .setAutoCancel(true)
                        .build(),
                )
                speak(status.title)
            }
        } else if (rain == null) {
            // 雨過了或預報改變，之後再遇到雨可以再提醒
            alertedPlace = null
        }
        // 有轉彎指示時以導航路線的剩餘距離為準
        val navLeft = navInstruction?.remainingM
        // 還有停靠點沒到（導航路線會先經過它們）時不算抵達
        if (navRoute != null && stopsLeft() > 0) return
        // 導航中換過目的地：天氣用的路線可能還沒更新，看導航路線剩多少
        val arrivedByNav = navChanged && navLeft != null && navLeft <= NAV_ARRIVE_M
        if ((status.arrived && (navLeft == null || navLeft <= NAV_ARRIVE_M)) || arrivedByNav) stopRide()
    }

    /** 記錄的時間（扣掉暫停） */
    private fun movingMs(): Long {
        val now = System.currentTimeMillis()
        return (now - startedAt - pausedMs - if (paused) now - pausedAt else 0).coerceAtLeast(0)
    }

    private fun minutesLabel(ms: Long): String {
        val minutes = ms / 60_000
        return if (minutes >= 60) "%d 小時 %02d 分".format(Locale.US, minutes / 60, minutes % 60) else "$minutes 分鐘"
    }

    /** 現在仍有效的雷達雨量 */
    private fun currentRadar(): RainNowcast? {
        val now = LocalDateTime.now()
        return (route?.let { it.nowcast } ?: driveRadar.takeIf { route == null })?.takeIf { it.covers(now, now) }
    }

    /** 沒有路線時，附近哪裡有雨 */
    private fun nearbyRain(): NearbyRain? {
        val here = lastLocation ?: return null
        if (route != null || paused) return null
        return currentRadar()?.let { RadarNearby.of(it, LatLon(here.latitude, here.longitude)) }
    }

    /** 地圖標示：有路線時是前方的測速、壅塞與雨；直接出發時是附近的測速照相 */
    private fun markers(): List<RideMarker> {
        if (route != null) {
            val along = navRoute?.let { r -> navInstruction?.let { r.lengthM - it.remainingM } } ?: 0.0
            val data = route
            val stopMarkers = data?.via.orEmpty().withIndex().drop(stops.done).map { (i, c) ->
                RideMarker(AheadKind.STOP, LatLon(c.latitude, c.longitude), "${i + 1} ${c.displayName}")
            }
            return RideAhead.markers(aheadItems, camerasAhead, routeTraffic, along) + stopMarkers
        }
        val here = lastLocation?.takeIf { drive }?.let { LatLon(it.latitude, it.longitude) } ?: return emptyList()
        val near = (fixedCameras + mobileCameras).map { it to Geo.distanceM(here, it.position) }
            .filter { it.second <= NEAR_CAMERA_M }.sortedBy { it.second }.take(MAX_CAMERA_MARKERS).map { it.first }
        return RideAhead.markers(emptyList(), near, emptyList(), 0.0)
    }

    /** 更新 App 內的進行中橫條與騎乘中畫面 */
    private fun publish(title: String, text: String) {
        val now = System.currentTimeMillis()
        val camera = cameraAlert?.takeIf { now - cameraAlertAt < CAMERA_NOTIFICATION_MS }
        _live.value = LiveRide(
            routeName = route?.let { "${it.from.displayName} → ${it.to.displayName}" },
            title = title,
            detail = text,
            speedKmh = if (paused) null else speedKmh(),
            camera = camera?.first,
            cameraDetail = camera?.second,
            cameraLimit = nearCamera?.limit.takeIf { camera != null },
            recordedKm = recordedKm.takeIf { recording },
            recordOnly = recordOnly,
            paused = paused,
            startedAt = startedAt.takeIf { recording },
            pausedMs = pausedMs,
            pausedAt = pausedAt.takeIf { paused },
            climbM = climb.climbM.takeIf { recording && climb.hasAltitude },
            gpsAt = lastGpsAt.takeIf { it > 0 },
            gpsAccuracyM = lastGpsAccuracy,
            gpsStaleMs = GpsSignal.staleMs(locationIntervalMs),
            showGps = !paused,
            position = lastLocation?.let { LatLon(it.latitude, it.longitude) },
            bearing = lastBearing,
            nav = navInstruction,
            navPath = navRoute?.points,
            navNote = navNote,
            weather = nowWeather,
            ahead = aheadItems.takeIf { route != null }.orEmpty(),
            rainSpots = rainSpots.takeIf { route != null }.orEmpty(),
            rainLines = rainLines.takeIf { route != null }.orEmpty(),
            traffic = traffic,
            markers = markers(),
            voice = settings.voiceAlerts.takeUnless { recordOnly },
            trafficNote = trafficNote,
            radar = currentRadar(),
            nearbyRain = nearbyRain(),
            nextStop = nextStop(),
            destination = route?.to?.displayName,
            stopsLeft = stopsLeft(),
        )
    }

    /** 查轉彎指示用的路線（Valhalla）；查不到時沿用舊的，畫面只顯示沿路天氣 */
    private fun planNav(from: LatLon, heading: Float?, note: String) {
        val data = route ?: return
        navJob?.cancel()
        navNote = note
        lastRerouteAt = System.currentTimeMillis()
        navJob = scope.launch {
            val to = LatLon(data.to.latitude, data.to.longitude)
            // 改道時已經到過的停靠點不要再繞回去，還沒到的照樣保留
            val base = stops.done + if (stops.atStop) 1 else 0
            val via = data.via.drop(base).map { LatLon(it.latitude, it.longitude) }
            val planned = Valhalla.route(from, to, data.mode, via, heading)
            var first = false
            if (planned != null) {
                first = navRoute == null
                speak(if (first) "開始導航" else "已重新規劃路線")
                navVoice.reset()
                navRoute = planned
                navStopBase = base
                navNote = null
                // 路況是畫在舊路線上的，先清掉再照新路線重算
                traffic = emptyList()
                routeTraffic = emptyList()
                trafficWake.trySend(Unit)
                offRouteFixes = 0
                weatherAlongNav(planned)
            } else {
                navNote = if (navRoute == null) "無法取得轉彎指示，只提醒沿路天氣" else null
            }
            // 還沒有位置時從起點算，先顯示第一個轉彎、抵達時間和總距離
            val here = lastLocation
            if (here != null) navigate(here) else navRoute?.let { navInstruction = NavGuide.instruction(it, it.points.first()) }
            _live.update { it?.copy(nav = navInstruction, navPath = navRoute?.points, navNote = navNote, traffic = traffic, nextStop = nextStop(), stopsLeft = stopsLeft()) }
            // 「沿路前方」與雨帶馬上改用新的導航路線算，不要等下一次定時更新
            if (planned != null) {
                update()
                if (first) announceTotalSoon()
            }
        }
    }

    /**
     * 全程幾公里、幾分鐘：汽車和機車等第一次路況算進時間後再說，才會和畫面一樣；
     * 路況太久沒來就先說。
     */
    private fun announceTotalSoon() {
        totalPending = true
        if (route?.mode != TravelMode.CAR && route?.mode != TravelMode.SCOOTER) return announceTotal()
        scope.launch {
            delay(TOTAL_WAIT_MS)
            announceTotal()
        }
    }

    private fun announceTotal() {
        if (!totalPending) return
        totalPending = false
        if (!paused) navInstruction?.let { speak(NavVoice.total(it)) }
    }

    /**
     * 導航路線和查天氣時的路線不是同一條路時（例如 Google 走國道、Valhalla 走省道），沿導航路線重新查天氣，
     * 雨區、沿路前方才會對上真正要走的路。最多每 [WEATHER_ALONG_MS] 一次，避免一直改道時用掉預報額度。
     */
    private fun weatherAlongNav(nav: NavRoute) {
        val data = route ?: return
        if (weatherAlongJob?.isActive == true) return
        if (System.currentTimeMillis() - lastWeatherAlongAt < WEATHER_ALONG_MS) return
        weatherAlongJob = scope.launch {
            val differs = withContext(Dispatchers.Default) { RouteMatch.differs(data.path, nav) }
            if (!differs) return@launch
            lastWeatherAlongAt = System.currentTimeMillis()
            val path = RoutePath(nav.points, nav.distanceKm, nav.durationMinutes, RouteSource.OSM)
            val fresh = try {
                withContext(Dispatchers.IO) { repository.weatherAlong(data, path) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            } ?: return@launch
            val current = route ?: return@launch
            if (current.to != data.to) return@launch
            route = fresh.copy(nowcast = current.nowcast ?: fresh.nowcast, roadEvents = current.roadEvents)
            routeCameras = fresh.cameras
            update()
        }
    }

    /** 目前位置的轉彎指示；剩餘時間加上前方路況多花的時間 */
    private fun instructionAt(location: Location): NavInstruction? {
        val nav = navRoute ?: return null
        val plain = NavGuide.instruction(nav, LatLon(location.latitude, location.longitude)) ?: return null
        val dwell = NavStops.dwellMinutes(route?.via?.size ?: 0, stops)
        return plain.copy(remainingMinutes = plain.remainingMinutes + dwell + TrafficArea.delayAhead(routeTraffic, nav.lengthM - plain.remainingM))
    }

    /** 依目前位置更新轉彎指示；連續幾次偏離路線就從目前位置重新規劃 */
    private fun navigate(location: Location) {
        if (navRoute == null) return
        val instruction = instructionAt(location)
        navInstruction = instruction
        val accurate = !location.hasAccuracy() || location.accuracy <= REROUTE_ACCURACY_M
        if (instruction != null && accurate && instruction.offRouteM > NavGuide.OFF_ROUTE_M) offRouteFixes++ else if (accurate) offRouteFixes = 0
        val mode = route?.mode
        if (instruction != null && mode != null && accurate && !paused && instruction.offRouteM <= NavGuide.OFF_ROUTE_M) {
            navVoice.next(instruction, mode, speedKmh())?.let(::speak)
        }
        if (accurate && !paused) trackStops(location, instruction)
        val now = System.currentTimeMillis()
        if (offRouteFixes >= REROUTE_FIXES && now - lastRerouteAt >= REROUTE_MS && navJob?.isActive != true) {
            planNav(LatLon(location.latitude, location.longitude), lastBearing, "重新規劃路線…")
        }
    }

    /** 停靠點：到了說一聲，騎離後接著導航下一站；沒停騎過去就跳過 */
    private fun trackStops(location: Location, instruction: NavInstruction?) {
        val data = route ?: return
        if (data.via.isEmpty() || stops.done >= data.via.size) return
        val here = LatLon(location.latitude, location.longitude)
        val nav = navRoute
        val passed = if (nav != null && instruction != null && instruction.offRouteM <= NavGuide.OFF_ROUTE_M) {
            NavStops.stopAlongM(nav, navStopBase, stops.done)?.let { stopAt -> (nav.lengthM - instruction.remainingM) - stopAt }
        } else {
            null
        }
        val (next, event) = NavStops.advance(data.via.map { LatLon(it.latitude, it.longitude) }, stops, here, passed)
        if (event == null) return
        val name = data.via[stops.done].displayName
        stops = next
        when (event) {
            StopEvent.ARRIVED -> speak("已到$name")
            StopEvent.LEFT -> speak("繼續前往${nextName(data)}")
            StopEvent.SKIPPED -> speak("已略過$name，繼續前往${nextName(data)}")
        }
        navInstruction = instructionAt(location)
        pushNav()
    }

    private fun nextName(data: RouteData): String = data.via.getOrNull(stops.done)?.displayName ?: data.to.displayName

    /** 停靠點提示的「現在繼續」：不等騎離就當作這站結束 */
    private fun continueFromStop() {
        val data = route ?: return
        if (!stops.atStop) return
        stops = StopProgress(stops.done + 1)
        speak("繼續前往${nextName(data)}")
        lastLocation?.let { navInstruction = instructionAt(it) }
        pushNav()
    }

    /**
     * 導航中改停靠點或換目的地：照新的停靠點與終點從目前位置重新規劃，
     * 沿路天氣也馬上沿新路線重查（不等 10 分鐘的間隔）。
     */
    private fun changePlan(via: List<City>, to: City) {
        val data = route ?: return
        route = data.copy(via = NavStops.limit(via), to = to)
        stops = StopProgress()
        navStopBase = 0
        navChanged = true
        lastWeatherAlongAt = 0L
        weatherAlongJob?.cancel()
        alertedPlace = null
        val here = lastLocation
        val from = here?.let { LatLon(it.latitude, it.longitude) } ?: navRoute?.points?.firstOrNull() ?: LatLon(data.from.latitude, data.from.longitude)
        planNav(from, lastBearing, if (to != data.to) "前往新的目的地…" else "加入停靠點，重新規劃…")
        pushNav()
    }

    /** 下一個停靠點與離它多遠（沿導航路線） */
    private fun nextStop(): NextStop? {
        val data = route ?: return null
        val city = data.via.getOrNull(stops.done) ?: return null
        val nav = navRoute
        val instruction = navInstruction
        val distance = if (nav != null && instruction != null) {
            NavStops.stopAlongM(nav, navStopBase, stops.done)?.let { (it - (nav.lengthM - instruction.remainingM)).coerceAtLeast(0.0) }
        } else {
            null
        }
        return NextStop(stops.done, city.displayName, LatLon(city.latitude, city.longitude), distance, stops.atStop)
    }

    private fun stopsLeft(): Int = ((route?.via?.size ?: 0) - stops.done).coerceAtLeast(0)

    /** 轉彎指示、停靠點有變時馬上更新畫面（不等下一次定時更新） */
    private fun pushNav() {
        _live.update {
            it?.copy(
                nav = navInstruction, navPath = navRoute?.points, navNote = navNote,
                nextStop = nextStop(), stopsLeft = stopsLeft(), destination = route?.to?.displayName,
                routeName = route?.let { r -> "${r.from.displayName} → ${r.to.displayName}" },
                markers = markers(),
            )
        }
    }

    /** 足跡記錄中：每 [WEATHER_SAMPLE_MS] 記一次所在位置的天氣（用已查好的預報與雷達） */
    private fun sampleWeather(data: RouteData, fraction: Double, location: Location, now: LocalDateTime) {
        if (!recording) return
        val time = System.currentTimeMillis()
        if (weatherSamples.lastOrNull()?.let { time - it.time < WEATHER_SAMPLE_MS } == true) return
        weatherSamples += routeWeather(data, fraction, location, now) ?: return
        journeys.appendWeather(weatherSamples.last())
    }

    /** 有路線時所在位置的天氣：離「我的位置」近時用它的預報，否則用路線上最近的點；雨量用這個位置的雷達 */
    private fun routeWeather(data: RouteData, fraction: Double, location: Location, now: LocalDateTime): WeatherSample? {
        val stop = RideTracker.whole(data, fraction, now).stops.minByOrNull { kotlin.math.abs(it.point.fraction - fraction) } ?: return null
        val here = LatLon(location.latitude, location.longitude)
        val hour = localWeather?.takeIf { Geo.distanceM(it.first, here) <= LOCAL_WEATHER_M }
            ?.second?.hourly?.lastOrNull { !it.time.isAfter(now) } ?: stop.hour
        val radarMm = data.nowcast?.takeIf { it.covers(now, now) }?.at(location.latitude, location.longitude)
        val mm = radarMm ?: stop.nowcastMm ?: stop.hour?.precipitation
        val wet = if (radarMm != null) stop.rainingNow || radarMm >= RainNowcast.WET_MM else stop.wet
        return WeatherSample(
            time = System.currentTimeMillis(),
            position = LatLon(location.latitude, location.longitude),
            temperature = hour?.temperature,
            weatherCode = hour?.weatherCode,
            rainMm = mm,
            wet = wet,
            place = stop.place,
        )
    }

    /** 沒有路線時的目前天氣：還沒取得（剛開始沒有定位、雷達還沒下載好）就幾秒後再試，有了之後每 2 分鐘更新 */
    private suspend fun driveWeatherLoop() {
        var tries = 0
        while (scope.isActive) {
            if (route == null && !paused) sampleDriveWeather()
            // 一直拿不到（沒有快取的預報、雷達也沒有）就不要一直試，回到每 2 分鐘
            val soon = route == null && (nowWeather == null || driveRadar == null) && tries++ < SOON_TRIES
            delay(if (soon) SOON_MS else REFRESH_MS)
        }
    }

    /**
     * 行車提醒記錄足跡時的天氣：「我的位置」已快取的逐時預報（背景約 30 分鐘更新）加上
     * 每 10 分鐘的雷達短時預報，不另外查預報。
     */
    private suspend fun sampleDriveWeather() {
        val location = lastLocation ?: return
        val time = System.currentTimeMillis()
        val now = LocalDateTime.now()
        if (route == null) {
            // 直接出發與只記錄足跡也在畫面上顯示目前天氣（不記錄足跡時也要）
            val cachedHour = withContext(Dispatchers.Default) { repository.primaryCity()?.let { repository.cached(it) } }
                ?.hourly?.lastOrNull { !it.time.isAfter(now) }
            val mmNow = driveRadar?.takeIf { it.covers(now, now) }?.at(location.latitude, location.longitude)
            if (cachedHour != null || mmNow != null) {
                nowWeather = NowWeather(
                    temperature = cachedHour?.temperature,
                    weatherCode = cachedHour?.weatherCode,
                    rainMm = mmNow ?: cachedHour?.precipitation?.takeIf { driveRadarTried },
                    wet = if (mmNow != null) mmNow >= RainNowcast.WET_MM else cachedHour?.let(Commute::isWet) == true,
                )
                _live.update { it?.copy(weather = nowWeather, radar = currentRadar(), nearbyRain = nearbyRain()) }
            }
        }
        if (!recording) return
        if (weatherSamples.lastOrNull()?.let { time - it.time < WEATHER_SAMPLE_MS } == true) return
        val hour = withContext(Dispatchers.Default) { repository.primaryCity()?.let { repository.cached(it) } }
            ?.hourly?.lastOrNull { !it.time.isAfter(now) }
        val radarMm = driveRadar?.takeIf { it.covers(now, now) }?.at(location.latitude, location.longitude)
        if (hour == null && radarMm == null) return
        weatherSamples += WeatherSample(
            time = time,
            position = LatLon(location.latitude, location.longitude),
            temperature = hour?.temperature,
            weatherCode = hour?.weatherCode,
            rainMm = radarMm ?: hour?.precipitation,
            wet = if (radarMm != null) radarMm >= RainNowcast.WET_MM else hour?.let(Commute::isWet) == true,
        )
        journeys.appendWeather(weatherSamples.last())
    }

    /** 回報目前位置有移動式測速；從 App 按的時候另外跳出 Toast */
    private suspend fun report(fromApp: Boolean = false) {
        val location = lastLocation
        val result = if (location == null) {
            null
        } else {
            val speed = speedKmh() ?: 0
            val heading = location.bearing.toDouble().takeIf { location.hasBearing() && speed >= MIN_BEARING_KMH }
            repository.cameraReports.report(LatLon(location.latitude, location.longitude), heading)
        }
        val text = when (result) {
            null -> "還沒有取得位置，請稍後再試"
            ReportResult.SENT -> "已回報，${CameraReportRepository.TTL_MS / 3_600_000} 小時內會提醒經過的人"
            ReportResult.DUPLICATE -> "附近已經有人回報了"
            ReportResult.TOO_SOON -> "剛回報過，請稍後再試"
            ReportResult.UNAVAILABLE -> "這個版本沒有開啟回報功能"
            ReportResult.FAILED -> "回報失敗：" + (repository.cameraReports.lastError ?: "請檢查網路")
        }
        if (fromApp) Toast.makeText(this, text, Toast.LENGTH_LONG).show()
        notify(
            ID_REPORT,
            NotificationCompat.Builder(this, WeatherNotifier.CHANNEL_RIDE)
                .setSmallIcon(R.drawable.ic_stat_weather)
                .setContentTitle("回報移動式測速")
                .setContentText(text)
                .setAutoCancel(true)
                .setTimeoutAfter(15_000L)
                .build(),
        )
        speak(if (result == ReportResult.SENT) "已回報測速" else text)
        if (result == ReportResult.SENT) refreshMobile()
    }

    private val speechAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private fun initSpeech() {
        if (tts != null) return
        tts = TextToSpeech(this) { status ->
            val engine = tts ?: return@TextToSpeech
            if (status != TextToSpeech.SUCCESS) {
                ttsFailed = true
                if (pendingSpeech == VOICE_ON) voiceUnavailable()
                return@TextToSpeech
            }
            if (engine.setLanguage(Locale.TAIWAN) < TextToSpeech.LANG_AVAILABLE) engine.setLanguage(Locale.CHINESE)
            engine.setAudioAttributes(speechAttributes)
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) = utteranceEnded()

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) = utteranceEnded()
            })
            ttsReady = true
            pendingSpeech?.let(::speak)
            pendingSpeech = null
        }
    }

    private fun voiceUnavailable() {
        android.widget.Toast.makeText(this, "這支手機沒有可用的語音引擎，無法播報", android.widget.Toast.LENGTH_LONG).show()
    }

    /** 靜音或打開語音；靜音時正在說的也馬上停 */
    private fun setVoice(on: Boolean) {
        settings.voiceAlerts = on
        if (on) {
            if (ttsFailed) {
                // 可能剛裝好語音引擎，再試一次
                tts?.shutdown()
                tts = null
                ttsFailed = false
            }
            speak(VOICE_ON)
        } else {
            pendingSpeech = null
            tts?.stop()
            speaking = 0
            audioManager?.abandonAudioFocusRequest(speechFocus)
        }
        _live.update { it?.copy(voice = on.takeUnless { recordOnly }) }
    }

    private val audioManager by lazy { getSystemService(AudioManager::class.java) }

    private val speechFocus by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(speechAttributes)
            .build()
    }

    /** 還沒講完的提醒數；全部講完才還回音訊焦點（TTS 的回呼在其他執行緒） */
    @Volatile
    private var speaking = 0

    private fun utteranceEnded() {
        scope.launch(Dispatchers.Main) {
            speaking = (speaking - 1).coerceAtLeast(0)
            if (speaking == 0) audioManager?.abandonAudioFocusRequest(speechFocus)
        }
    }

    private fun speak(text: String) {
        if (!settings.voiceAlerts) return
        if (!ttsReady) {
            pendingSpeech = text
            initSpeech()
            return
        }
        // 先要音訊焦點：導航語音、音樂會暫時降低音量，不會跟提醒同時大聲講；講完再還回去
        audioManager?.requestAudioFocus(speechFocus)
        speaking++
        tts?.speak(text, TextToSpeech.QUEUE_ADD, null, "ride_${System.nanoTime()}")
    }

    private fun ongoing(title: String, text: String): Notification {
        val builder = NotificationCompat.Builder(this, WeatherNotifier.CHANNEL_RIDE)
            .setSmallIcon(R.drawable.ic_stat_weather)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSubText(if (recording && !recordOnly && !paused) "足跡記錄中 · %.1f 公里".format(Locale.US, recordedKm) else null)
            .setContentIntent(openApp())
        if (repository.cameraReports.available && settings.speedCameras && !recordOnly && !paused) {
            builder.addAction(
                0, "回報測速",
                PendingIntent.getService(
                    this, 2, Intent(this, RideService::class.java).setAction(ACTION_REPORT),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
        }
        if (recording) {
            builder.addAction(
                0, if (paused) "繼續" else "暫停",
                PendingIntent.getService(
                    this, 4, Intent(this, RideService::class.java).setAction(if (paused) ACTION_RESUME else ACTION_PAUSE),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
        }
        return builder
            .addAction(
                0, "結束",
                PendingIntent.getService(
                    this, 1, Intent(this, RideService::class.java).setAction(ACTION_STOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            .build()
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        this, 0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun notify(id: Int, notification: Notification) {
        try {
            NotificationManagerCompat.from(this).notify(id, notification)
        } catch (e: SecurityException) {
            // 沒有通知權限
        }
    }

    private fun stopRide() {
        stopLocationUpdates()
        if (watchingMovement) MovementDetector.stop(this)
        watchingMovement = false
        finishRecording()
        loops?.cancel()
        loops = null
        navJob?.cancel()
        navRoute = null
        navInstruction = null
        route = null
        drive = false
        recordOnly = false
        paused = false
        _active.value = false
        _driving.value = false
        _live.value = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /**
     * 從「最近使用」把 App 滑掉：有目的地的導航跟著結束（足跡照常存檔）；
     * 直接出發與記錄足跡是刻意讓它在背景繼續的，通知上可以暫停或結束。
     * 按 Home、關螢幕、收起畫面不會走到這裡。
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (route == null) return
        // 系統可能馬上結束程序：先把還沒寫入的點寫進檔案，存檔來不及做完時下次開 App 會補存
        if (recording) {
            journeys.append(pendingPoints.toList())
            pendingPoints.clear()
        }
        stopRide()
    }

    override fun onDestroy() {
        stopLocationUpdates()
        if (watchingMovement) MovementDetector.stop(this)
        watchingMovement = false
        // 被系統結束時：已收到的點先寫入，下次開啟 App 時補存成一趟足跡
        if (recording) {
            journeys.append(pendingPoints.toList())
            pendingPoints.clear()
            recordJob?.cancel()
            recording = false
        }
        scope.cancel()
        audioManager?.abandonAudioFocusRequest(speechFocus)
        tts?.shutdown()
        tts = null
        _active.value = false
        _driving.value = false
        _live.value = null
        super.onDestroy()
    }

    companion object {
        /** 等第一次路況最多這麼久才說全程時間 */
        private const val TOTAL_WAIT_MS = 8_000L
        private const val VOICE_ON = "語音已開啟"
        private const val ACTION_STOP = "com.charlie.weather.ride.STOP"
        private const val ACTION_REPORT = "com.charlie.weather.ride.REPORT"
        private const val ACTION_PAUSE = "com.charlie.weather.ride.PAUSE"
        private const val ACTION_RESUME = "com.charlie.weather.ride.RESUME"
        private const val ACTION_VOICE = "com.charlie.weather.ride.VOICE"
        private const val ACTION_CONTINUE_STOP = "com.charlie.weather.ride.CONTINUE_STOP"
        private const val ACTION_CHANGE_PLAN = "com.charlie.weather.ride.CHANGE_PLAN"
        private const val EXTRA_VOICE_ON = "voice_on"
        /** 「我的位置」離目前位置這麼近（公尺）才用它的氣溫 */
        private const val LOCAL_WEATHER_M = 3_000.0
        private const val ID_ONGOING = 5001
        private const val ID_ALERT = 5002
        private const val ID_CAMERA = 5003
        private const val ID_REPORT = 5004
        private const val ID_JOURNEY = 5005

        /** 足跡的定位點每隔這麼久寫入檔案一次 */
        private const val FLUSH_MS = 30_000L

        /** 足跡的天氣每隔這麼久記一次 */
        private const val WEATHER_SAMPLE_MS = 3 * 60_000L
        private const val STATUS_MS = 15_000L
        private const val CAMERA_LOCATION_MS = 2_000L
        private const val CAMERA_LOCATION_M = 10f
        private const val CAMERA_OFF_ROUTE_KM = 0.1
        private const val CAMERA_NOTIFICATION_MS = 90_000L
        /** 地圖上最多標幾個測速點；直接出發時標多近的（公尺） */
        private const val MAX_CAMERA_MARKERS = 20
        private const val NEAR_CAMERA_M = 3_000.0

        /** 同一處測速照相隔這麼久才會再提醒（繞回來再經過） */
        private const val REALERT_MS = 10 * 60_000L
        private const val MOBILE_MS = 3 * 60_000L

        private const val EXTRA_FROM_APP = "from_app"
        private const val EXTRA_DISCARD = "discard"

        /** 自己算時速用的時間範圍 */
        private const val SPEED_WINDOW_MS = 6_000L

        /** 這段時間內有 GPS 定位就不用網路定位 */
        private const val GPS_FRESH_MS = 10_000L

        /** 低於這個時速時 GPS 方位不可靠 */
        private const val MIN_BEARING_KMH = 8

        /** 行車提醒：在 [STILL_KM] 公里內停留 [STILL_MS] 就自動結束 */
        private const val STILL_KM = 0.2
        private const val STILL_MS = 20 * 60_000L

        /** 記錄足跡：停留這麼久（沒按暫停）自動結束，避免忘了按結束一直定位 */
        private const val RECORD_STILL_MS = 60 * 60_000L

        private const val EXTRA_AUTO = "auto"

        /** 暫停後這段時間內的活動轉換不自動繼續 */
        private const val AUTO_RESUME_GRACE_MS = 60_000L

        /** 高度精度比這個差（公尺）時不算爬升 */
        private const val MAX_VERTICAL_ACCURACY_M = 15f
        private const val REFRESH_MS = 2 * 60_000L
        /** 沿導航路線重查天氣最短間隔 */
        private const val WEATHER_ALONG_MS = 10 * 60_000L
        /** 天氣、路況還沒有東西可查（沒定位、路線還沒規劃好）時，多久後再試 */
        private const val SOON_MS = 10_000L
        private const val SOON_TRIES = 18
        private const val RADAR_MS = 10 * 60_000L
        private const val LOCATION_MS = 20_000L
        private const val LOCATION_M = 100f

        /** 改道：連續這麼多筆 GPS 偏離路線、精度在這以內、兩次之間至少隔這麼久 */
        private const val LAST_KNOWN_MS = 10 * 60_000L
        private const val TRAFFIC_MS = 2 * 60_000L
        private const val TRAFFIC_ROUTE_PAD_KM = 0.3
        private const val TRAFFIC_NEAR_KM = 2.0
        private const val NAV_ARRIVE_M = 50.0
        private const val REROUTE_FIXES = 3
        private const val REROUTE_ACCURACY_M = 30f
        private const val REROUTE_MS = 20_000L
        private const val ALERT_MINUTES = 20L

        /** 存足跡用，服務停止後仍要把檔案整理完 */
        private val saveScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        @Volatile
        private var route: RouteData? = null

        @Volatile
        private var drive = false

        /** 這一趟停靠點的進度 */
        @Volatile
        private var stops = StopProgress()

        /** 等服務處理的新停靠點與終點 */
        @Volatile
        private var pendingChange: Pair<List<City>, City>? = null

        @Volatile
        private var recordOnly = false

        private val _active = MutableStateFlow(false)
        private val _driving = MutableStateFlow(false)

        /** 騎乘中模式是否進行中（路線畫面用來切換按鈕） */
        val active: StateFlow<Boolean> = _active.asStateFlow()

        /** 騎乘中的路線（「回到導航」用）；不是騎乘中時為 null */
        fun currentRoute(): RouteData? = route.takeIf { _active.value }

        /** 行車提醒（沒有目的地）是否進行中 */
        val driving: StateFlow<Boolean> = _driving.asStateFlow()

        private val _live = MutableStateFlow<LiveRide?>(null)

        /** 進行中時的即時狀態（進行中橫條、騎乘中畫面）；沒有進行中時為 null */
        val live: StateFlow<LiveRide?> = _live.asStateFlow()

        /** 「足跡已儲存」等結束後的通知；服務停止後才呼叫，只用 application context */
        /** 這一趟騎完後有保養項目到期（每一輪只通知一次） */
        private suspend fun checkMaintenance(app: Context, store: JourneyStore) = MaintenanceReminder.check(app, store.list())

        private fun savedNotice(app: Context, title: String, text: String, id: Int = ID_JOURNEY) {
            try {
                NotificationManagerCompat.from(app).notify(
                    id,
                    NotificationCompat.Builder(app, WeatherNotifier.CHANNEL_RIDE)
                        .setSmallIcon(R.drawable.ic_stat_weather)
                        .setContentTitle(title)
                        .setContentText(text)
                        .setContentIntent(
                            PendingIntent.getActivity(
                                app, 3,
                                Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                            ),
                        )
                        .setAutoCancel(true)
                        .build(),
                )
            } catch (e: SecurityException) {
                // 沒有通知權限
            }
        }

        fun start(context: Context, data: RouteData) {
            route = data
            drive = false
            recordOnly = false
            ContextCompat.startForegroundService(context, Intent(context, RideService::class.java))
        }

        /** 直接出發（開著測速照相提醒時）：沒有目的地，提醒測速照相；照設定記錄足跡 */
        fun startDrive(context: Context) {
            route = null
            drive = true
            recordOnly = false
            ContextCompat.startForegroundService(context, Intent(context, RideService::class.java))
        }

        /** 直接出發（測速照相提醒關掉時）：只記錄足跡；已經在騎乘或行車提醒時不切換 */
        fun startRecord(context: Context) {
            if (_live.value != null) return
            route = null
            drive = false
            recordOnly = true
            ContextCompat.startForegroundService(context, Intent(context, RideService::class.java))
        }

        /** 還沒到的停靠點（正停著的那個不算），導航中加停靠點、換目的地時用 */
        fun remainingStops(): List<City> {
            val data = route.takeIf { _active.value } ?: return emptyList()
            return data.via.drop(stops.done + if (stops.atStop) 1 else 0)
        }

        /** 導航中的終點 */
        fun destination(): City? = route.takeIf { _active.value }?.to

        /** 導航中改成這些停靠點與終點，從目前位置重新規劃 */
        fun changePlan(context: Context, via: List<City>, to: City) {
            pendingChange = via to to
            context.startService(Intent(context, RideService::class.java).setAction(ACTION_CHANGE_PLAN))
        }

        /** 停靠點提示的「現在繼續」 */
        fun continueFromStop(context: Context) {
            context.startService(Intent(context, RideService::class.java).setAction(ACTION_CONTINUE_STOP))
        }

        fun pause(context: Context) {
            context.startService(Intent(context, RideService::class.java).setAction(ACTION_PAUSE))
        }

        fun resume(context: Context) {
            context.startService(Intent(context, RideService::class.java).setAction(ACTION_RESUME))
        }

        /** 導航畫面的靜音按鈕：和出門設定的「語音播報」是同一個開關 */
        fun setVoice(context: Context, on: Boolean) {
            context.startService(Intent(context, RideService::class.java).setAction(ACTION_VOICE).putExtra(EXTRA_VOICE_ON, on))
        }

        /** 活動偵測說開始移動了（服務在前景，可以從背景呼叫） */
        fun autoResume(context: Context) {
            if (_live.value?.paused != true) return
            runCatching {
                context.startService(Intent(context, RideService::class.java).setAction(ACTION_RESUME).putExtra(EXTRA_AUTO, true))
            }
        }

        /** 從 App 內回報移動式測速（騎乘中或行車提醒進行中才有位置與行進方向） */
        fun report(context: Context) {
            context.startService(Intent(context, RideService::class.java).setAction(ACTION_REPORT).putExtra(EXTRA_FROM_APP, true))
        }

        /** [discard]：使用者已確認太短不存，結束後不再通知「沒有儲存」 */
        fun stop(context: Context, discard: Boolean = false) {
            context.startService(Intent(context, RideService::class.java).setAction(ACTION_STOP).putExtra(EXTRA_DISCARD, discard))
        }
    }
}
