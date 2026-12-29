package com.charlie.weather.data

import android.content.Context
import com.charlie.weather.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.time.Duration
import java.time.LocalDateTime

/** App、背景更新與小工具共用的天氣資料來源（Open-Meteo + 中央氣象署）。 */
class WeatherRepository private constructor(context: Context) {
    val store = CityStore(context)
    private val settings = AppSettings(context)
    private val cwa = CwaRepository(context.cacheDir)

    /** 氣象署等附加資料的下載：不跟著單次重新整理取消，下載完的檔案留給之後使用 */
    private val extrasScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val googleRoutes = BuildConfig.GOOGLE_MAPS_API_KEY.takeIf { it.isNotBlank() }?.let {
        GoogleRoutes(it, context.packageName, GoogleRoutes.certSha1(context))
    }

    private val tdx = BuildConfig.TDX_CLIENT_ID.takeIf { it.isNotBlank() && BuildConfig.TDX_CLIENT_SECRET.isNotBlank() }?.let {
        TdxRoadEvents(it, BuildConfig.TDX_CLIENT_SECRET)
    }

    private val traffic = BuildConfig.TDX_CLIENT_ID.takeIf { it.isNotBlank() && BuildConfig.TDX_CLIENT_SECRET.isNotBlank() }?.let {
        TdxTraffic(it, BuildConfig.TDX_CLIENT_SECRET, context.cacheDir)
    }

    /** 外框內的即時路況（TDX）；沒有金鑰或查不到時是空的，並附上原因 */
    suspend fun traffic(south: Double, west: Double, north: Double, east: Double): TrafficResult =
        traffic?.segments(south, west, north, east) ?: TrafficResult(emptyList(), TdxTraffic.NO_KEY)

    private val speedCameras = SpeedCameraRepository(context.filesDir)
    val cameraReports = CameraReportRepository(context)

    /** 固定式測速照相清單（設定關閉時是空的）；騎乘中模式開始時用來補上路線的測速照相 */
    suspend fun speedCameras(): List<SpeedCamera> = if (settings.speedCameras) speedCameras.cameras() else emptyList()

    /** 可以回報移動式測速：這個版本有 Firebase 設定，且開啟了測速照相提醒 */
    val canReportCameras: Boolean get() = settings.speedCameras && cameraReports.available

    /** 開啟了測速照相提醒，但資料下載失敗、也沒有舊資料 */
    val speedCamerasUnavailable: Boolean get() = settings.speedCameras && speedCameras.unavailable

    /** 固定式測速照相，不管設定（使用者自己開了行車提醒） */
    suspend fun allSpeedCameras(): List<SpeedCamera> = speedCameras.cameras()

    /** 使用者回報、還沒失效的移動式測速（設定關閉時是空的） */
    suspend fun mobileCameras(): List<SpeedCamera> = if (settings.speedCameras) cameraReports.recent() else emptyList()

    /**
     * 舊版的通勤卡與通勤通知併入常用路線：升級後第一次啟動（或背景更新）時，
     * 把住家 ⇄ 公司轉成「上班」「下班」兩條路線，只做一次。
     */
    @Synchronized
    fun migrateCommute() {
        if (settings.commuteMigrated) return
        val mode = store.loadLastRoute()?.mode ?: TravelMode.SCOOTER
        Commute.migrate(store.loadFavoriteRoutes(), store.loadCities(), settings.legacyCommute, mode)
            ?.let(store::saveFavoriteRoutes)
        settings.commuteMigrated = true
    }

    /** 有 Google 金鑰：行車時間含路況，會隨出發時間改變 */
    val trafficAwareRoutes: Boolean get() = googleRoutes != null

    /** 小工具與通知使用的城市：有定位時是「我的位置」，否則是列表第一個城市。 */
    fun primaryCity(): City? = store.loadLocationCity() ?: store.loadCities().firstOrNull()

    /**
     * 下載 Open-Meteo 預報，並套用中央氣象署、颱風與環境部空品資料。
     *
     * 氣象署的檔案很大（一個地點要 5～6 MB），網路慢時會拖很久；Open-Meteo 回來之後最多再等
     * [EXTRAS_WAIT_MS]，還沒下載完就先用磁碟上的舊檔案組出結果，讓下拉重新整理盡快結束。
     * 下載會在背景繼續（存進快取）；完成後若有 [onLateExtras]，用新資料重新組一次交給它。
     *
     * @param lowData 背景更新且使用行動網路時為 true，減少下載量
     * @param waitForExtras 背景更新（沒有人在等畫面）時為 true：等附加資料全部下載完
     */
    suspend fun fetch(
        city: City,
        lowData: Boolean = false,
        waitForExtras: Boolean = false,
        onLateExtras: ((Weather) -> Unit)? = null,
    ): Weather = coroutineScope {
        // 附加資料放在獨立的 scope：等候逾時後不會卡住這次的重新整理，下載也不會因此中斷
        val cwaData = extrasScope.async {
            if (!settings.useCwa) return@async null
            try {
                cwa.load(city.latitude, city.longitude, allowNetwork = true, lowData = lowData)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
        val typhoons = extrasScope.async { typhoonsFor(city, allowNetwork = true) }
        val moenv = extrasScope.async { moenvStation(city, allowNetwork = true) }
        val airQuality = extrasScope.async { WeatherApi.fetchAirQualityJson(city.latitude, city.longitude) }
        val forecastJson = WeatherApi.fetchForecastJson(city.latitude, city.longitude)
        // 空品與氣象署資料共用同一段等候時間
        val deadline = System.currentTimeMillis() + EXTRAS_WAIT_MS
        fun remaining() = (deadline - System.currentTimeMillis()).coerceAtLeast(1)
        val airQualityJson = if (waitForExtras) airQuality.await() else withTimeoutOrNull(remaining()) { airQuality.await() }
        val now = System.currentTimeMillis()
        val base = withContext(Dispatchers.Default) { WeatherApi.parse(forecastJson, airQualityJson, now) }
        store.saveCache(city.id, CachedWeather(forecastJson, airQualityJson, now))

        val ready = if (waitForExtras) {
            awaitAll(cwaData, typhoons, moenv)
            true
        } else {
            withTimeoutOrNull(remaining()) { awaitAll(cwaData, typhoons, moenv) } != null
        }
        if (ready) {
            return@coroutineScope withContext(Dispatchers.Default) {
                base.withCwa(cwaData.await()).withExtras(typhoons.await(), moenv.await())
            }
        }
        // 還沒下載完：先用快取的檔案（可能是舊的）
        val fallback = withContext(Dispatchers.Default) {
            val cachedCwa = if (cwaData.isCompleted) cwaData.await() else cachedCwa(city)
            val cachedTyphoons = if (typhoons.isCompleted) typhoons.await() else typhoonsFor(city, allowNetwork = false)
            val cachedMoenv = if (moenv.isCompleted) moenv.await() else moenvStation(city, allowNetwork = false)
            base.withCwa(cachedCwa).withExtras(cachedTyphoons, cachedMoenv)
        }
        if (onLateExtras != null) {
            extrasScope.launch {
                val late = runCatching {
                    withContext(Dispatchers.Default) {
                        base.withCwa(cwaData.await()).withExtras(typhoons.await(), moenv.await())
                    }
                }.getOrNull() ?: return@launch
                onLateExtras(late)
            }
        }
        fallback
    }

    private suspend fun cachedCwa(city: City): CwaData? =
        if (!settings.useCwa) null else runCatching { cwa.load(city.latitude, city.longitude, allowNetwork = false) }.getOrNull()

    /**
     * 規劃 [from] 到 [to] 的路線，並取得沿途各取樣點的逐時預報（台灣套用氣象署鄉鎮預報與雨量站）。
     * 預報一次查完，之後改出發時間只要用 [RoutePlanner.evaluate] 重新計算
     * （使用 Google 路況時，行車時間隨出發時間改變，需要重新查詢）。
     */
    suspend fun routeData(
        from: City,
        to: City,
        mode: TravelMode,
        departure: LocalDateTime? = null,
        via: List<City> = emptyList(),
    ): RouteData = routeOptions(from, to, mode, departure, via).first()

    /**
     * 同 [routeData]，[alternatives] 時另外規劃最多兩條替代路線，每條都查沿途天氣
     * （所有取樣點一次向 Open-Meteo 查詢）。第一條是建議路線。
     */
    suspend fun routeOptions(
        from: City,
        to: City,
        mode: TravelMode,
        departure: LocalDateTime? = null,
        via: List<City> = emptyList(),
        alternatives: Boolean = false,
    ): List<RouteData> = coroutineScope {
        fun City.latLon() = LatLon(latitude, longitude)
        val paths = RouteApi.routes(from.latLon(), to.latLon(), mode, departure, googleRoutes, via.map { it.latLon() }, alternatives)
        weatherAlong(from, to, mode, departure, via, paths, withNowcast = true)
    }

    /**
     * 騎乘中改用導航路線（Valhalla）重新查沿途天氣：導航走的路和查天氣時的路線不一樣時，雨區才會畫在真正要走的路上。
     * 和查路線時一樣合併相近的點一次查詢，查過的點有快取（[WeatherApi.fetchForecastJsonsChunked]），不會多花很多額度。
     */
    suspend fun weatherAlong(base: RouteData, path: RoutePath): RouteData =
        weatherAlong(base.from, base.to, base.mode, LocalDateTime.now(), base.via, listOf(path), withNowcast = false)
            .first().copy(nowcast = base.nowcast)

    private suspend fun weatherAlong(
        from: City,
        to: City,
        mode: TravelMode,
        departure: LocalDateTime?,
        via: List<City>,
        paths: List<RoutePath>,
        /** 騎乘中重查時不必再下載雷達（騎乘中每 10 分鐘另外更新） */
        withNowcast: Boolean,
    ): List<RouteData> = coroutineScope {
        val sampled = paths.map { RoutePlanner.sample(it, stepKm = settings.routeStepKm.toDouble()) }
        val points = sampled.flatten()
        // 相近的點合併查詢；分批並行，單一批次失敗只影響那些點
        // Open-Meteo 整批查不到（額度用完、服務故障）時先不讓整條路線失敗：台灣的點改用氣象署鄉鎮預報
        val forecasts = async {
            val (sites, siteOf) = RoutePlanner.forecastGroups(points.map { it.position })
            val jsons = try {
                WeatherApi.fetchForecastJsonsChunked(sites, RoutePlanner.forecastDays(departure))
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                return@async Result.failure<List<String?>>(e)
            }
            Result.success(siteOf.map { jsons.getOrNull(it) })
        }
        val cwaData = async {
            if (!settings.useCwa) return@async points.map<RoutePoint, CwaData?> { null }
            // 第一個點先下載共用的檔案（測站、縣市預報、雨量站），其他點再並行使用快取
            val first = cwaAt(points.first().position)
            listOf(first) + points.drop(1).map { p -> async { cwaAt(p.position) } }.map { it.await() }
        }
        // 雷達短時預報只在 1 小時內出發時有用，其他時候不下載（約 2.7MB）
        val nowcast = async {
            val minutes = departure?.let { Duration.between(LocalDateTime.now(), it).toMinutes() } ?: 0
            if (!withNowcast || !settings.useCwa || minutes !in -15..60) return@async null
            try {
                cwa.nowcast(allowNetwork = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
        // 道路事件是「現在」的狀況，只在 3 小時內出發時查
        val events = async {
            val minutes = departure?.let { Duration.between(LocalDateTime.now(), it).toMinutes() } ?: 0
            if (tdx == null || minutes !in -15..180) return@async emptyList()
            tdx.events()
        }
        val cameras = async {
            // 移動式測速的回報 2 小時內失效，只在 2 小時內出發時一起列出
            val minutes = departure?.let { Duration.between(LocalDateTime.now(), it).toMinutes() } ?: 0
            val mobile = if (minutes in -15..120) async { mobileCameras() } else null
            speedCameras() + mobile?.await().orEmpty()
        }
        val now = System.currentTimeMillis()
        val forecastResult = forecasts.await()
        val jsons = forecastResult.getOrNull() ?: List(points.size) { null }
        val cwas = cwaData.await()
        val radar = nowcast.await()
        val allEvents = events.await()
        val allCameras = cameras.await()
        val resolved: List<Pair<Weather, WeatherSource>?> = withContext(Dispatchers.Default) {
            points.indices.map { i ->
                val cwa = cwas.getOrNull(i)
                val fromOpenMeteo = jsons.getOrNull(i)?.let { json ->
                    runCatching { WeatherApi.parse(json, null, now).withCwa(cwa) }.getOrNull()
                }
                when {
                    fromOpenMeteo != null ->
                        fromOpenMeteo to if (fromOpenMeteo.cwa != null) WeatherSource.OPEN_METEO_CWA else WeatherSource.OPEN_METEO
                    else -> cwaOnlyWeather(cwa, now)?.let { it to WeatherSource.CWA_ONLY }
                }
            }
        }
        // 備援也沒有（國外、沒開氣象署資料）時照舊顯示 Open-Meteo 的錯誤原因
        if (resolved.all { it == null }) forecastResult.exceptionOrNull()?.let { throw it }
        val weathers = resolved.map { it?.first }
        val sources = resolved.map { it?.second }
        var offset = 0
        paths.mapIndexed { k, path ->
            val count = sampled[k].size
            val near = withContext(Dispatchers.Default) { TdxRoadEvents.near(allEvents, path.points) }
            // 步行與單車不會被測速
            val cameraMode = settings.speedCameras && mode != TravelMode.WALK && mode != TravelMode.BIKE
            val onRoute = if (!cameraMode) emptyList<RouteCamera>() else withContext(Dispatchers.Default) { SpeedCameraRepository.along(allCameras, path) }
            RouteData(
                from, to, mode, path, sampled[k], weathers.subList(offset, offset + count), via, radar, near, onRoute,
                camerasChecked = cameraMode,
                camerasUnavailable = cameraMode && speedCamerasUnavailable,
                weatherSources = sources.subList(offset, offset + count),
            ).also { offset += count }
        }
    }

    /** 最新的雷達短時預報（騎乘中每 10 分鐘更新一次）；不使用氣象署資料或失敗時為 null */
    suspend fun nowcast(): RainNowcast? {
        if (!settings.useCwa) return null
        return try {
            cwa.nowcast(allowNetwork = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    private suspend fun cwaAt(p: LatLon): CwaData? = try {
        cwa.load(p.latitude, p.longitude, allowNetwork = true)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /** 東亞範圍內的城市才顯示颱風資訊。 */
    private suspend fun typhoonsFor(city: City, allowNetwork: Boolean): List<Typhoon> {
        if (!settings.useCwa || city.latitude !in -5.0..50.0 || city.longitude !in 95.0..165.0) return emptyList()
        return try {
            cwa.typhoons(allowNetwork)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** 台灣城市：最近的環境部空品測站（需要 MOENV_API_KEY）。 */
    private suspend fun moenvStation(city: City, allowNetwork: Boolean): MoenvStation? {
        val key = BuildConfig.MOENV_API_KEY
        if (key.isBlank() || city.latitude !in 21.5..26.6 || city.longitude !in 118.0..122.6) return null
        return try {
            val url = "${MoenvParser.DATASET_URL}?api_key=$key&limit=1000&format=JSON"
            cwa.cachedText("moenv_aqx_p_432.json", url, MOENV_TTL, allowNetwork)
                ?.let { MoenvParser.nearest(MoenvParser.parse(it), city.latitude, city.longitude) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    private fun Weather.withExtras(typhoons: List<Typhoon>, moenv: MoenvStation?): Weather = copy(
        typhoons = typhoons,
        airQuality = moenv?.let {
            AirQuality(
                usAqi = it.aqi ?: return@let null,
                pm25 = it.pm25,
                pm10 = it.pm10,
                stationName = it.name,
                status = it.status,
                pollutant = it.pollutant,
            )
        } ?: airQuality,
    )

    /** 只用磁碟快取（不連網）組出天氣資料；已經完全過期時為 null。 */
    suspend fun cached(city: City): Weather? = withContext(Dispatchers.Default) {
        val cache = store.loadCache(city.id) ?: return@withContext null
        // 快取可能是好幾天前的：先拿掉已經過去的日子與時段，否則會把前幾天當成「今天」
        val base = runCatching { WeatherApi.parse(cache.forecastJson, cache.airQualityJson, cache.fetchedAtMillis) }.getOrNull()
            ?.asOf()
            ?: return@withContext null
        base.withCwa(cachedCwa(city)).withExtras(typhoonsFor(city, allowNetwork = false), moenvStation(city, allowNetwork = false))
    }

    companion object {
        private const val MOENV_TTL = 30 * 60_000L

        /** Open-Meteo 回來之後，最多再等氣象署等附加資料多久 */
        private const val EXTRAS_WAIT_MS = 4_000L

        @Volatile
        private var instance: WeatherRepository? = null

        fun get(context: Context): WeatherRepository =
            instance ?: synchronized(this) {
                instance ?: WeatherRepository(context.applicationContext).also { instance = it }
            }
    }
}
