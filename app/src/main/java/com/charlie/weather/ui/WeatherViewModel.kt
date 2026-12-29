package com.charlie.weather.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.charlie.weather.data.fetchErrorMessage
import com.charlie.weather.data.AddressGeocoder
import com.charlie.weather.data.AddressResult
import com.charlie.weather.data.City
import com.charlie.weather.data.VoiceRoute
import com.charlie.weather.data.AppSettings
import com.charlie.weather.data.Commute
import com.charlie.weather.data.CwaParser
import com.charlie.weather.data.FavoriteRoute
import com.charlie.weather.data.FavoriteRoutes
import com.charlie.weather.data.GoogleMapsLink
import com.charlie.weather.data.LocationProvider
import com.charlie.weather.data.PlaceSearch
import com.charlie.weather.data.RouteData
import com.charlie.weather.data.RouteForecast
import com.charlie.weather.data.RoutePlanner
import com.charlie.weather.data.SavedRoute
import com.charlie.weather.data.TaiwanPlace
import com.charlie.weather.data.TravelMode
import com.charlie.weather.data.WorldCity
import com.charlie.weather.data.Weather
import com.charlie.weather.data.WeatherApi
import com.charlie.weather.data.WeatherRepository
import com.charlie.weather.widget.WeatherWidget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDateTime

data class CityWeatherUi(
    val weather: Weather? = null,
    val loading: Boolean = false,
    val error: String? = null,
)

/** 出門卡片的「下一趟」常用路線與沿路天氣 */
data class UpcomingTrip(
    val route: FavoriteRoute,
    val departure: LocalDateTime,
    val forecast: RouteForecast? = null,
    val loading: Boolean = false,
    val failed: Boolean = false,
    val fetchedAtMillis: Long = 0,
)

class WeatherViewModel(app: Application) : AndroidViewModel(app) {
    private val repository = WeatherRepository.get(app).also { it.migrateCommute() }
    private val store = repository.store
    private val locationProvider = LocationProvider(app)

    private var locationCity: City? = store.loadLocationCity()
    private var savedCities: List<City> = store.loadCities()

    private val _cities = MutableStateFlow(listOfNotNull(locationCity) + savedCities)
    val cities: StateFlow<List<City>> = _cities.asStateFlow()

    private val _weather = MutableStateFlow<Map<String, CityWeatherUi>>(emptyMap())
    val weather: StateFlow<Map<String, CityWeatherUi>> = _weather.asStateFlow()

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _searchResults = MutableStateFlow<List<City>>(emptyList())
    val searchResults: StateFlow<List<City>> = _searchResults.asStateFlow()

    private val _searching = MutableStateFlow(false)
    val searching: StateFlow<Boolean> = _searching.asStateFlow()

    private val _favorites = MutableStateFlow(store.loadFavoriteRoutes())
    val favorites: StateFlow<List<FavoriteRoute>> = _favorites.asStateFlow()

    private val _recentPlaces = MutableStateFlow(store.loadRecentPlaces())

    /** 沿路天氣最近搜尋過的地點 */
    val recentPlaces: StateFlow<List<City>> = _recentPlaces.asStateFlow()

    fun rememberPlace(city: City) {
        _recentPlaces.value = store.addRecentPlace(city)
    }

    fun clearRecentPlaces() {
        store.clearRecentPlaces()
        _recentPlaces.value = emptyList()
    }

    private val _upcoming = MutableStateFlow<UpcomingTrip?>(null)
    val upcoming: StateFlow<UpcomingTrip?> = _upcoming.asStateFlow()

    private var upcomingJob: Job? = null
    private var searchJob: Job? = null
    private var locationJob: Job? = null

    init {
        // 啟動時先用磁碟快取（含氣象署資料）立即顯示，不連網
        _cities.value.forEach { city ->
            viewModelScope.launch {
                val cached = repository.cached(city) ?: return@launch
                updateState(city.id) { state -> if (state.weather == null) state.copy(weather = cached) else state }
            }
        }
    }

    fun hasLocationPermission() = locationProvider.hasPermission()

    fun onLocationPermissionResult(granted: Boolean) {
        if (granted) {
            updateLocation(force = false)
        } else {
            if (locationCity != null) {
                locationCity = null
                store.saveLocationCity(null)
                publishCities()
            }
            ensureDefaultCity()
        }
    }

    /** 開啟 App 或回到前景時呼叫；資料超過 10 分鐘才會重新抓取。 */
    fun refreshAll(force: Boolean = false) {
        // App 放在背景好幾個小時（或跨過午夜）再回來：先把畫面上的舊資料對齊到現在，
        // 不要在新資料回來之前把昨天當成「今天」
        _weather.update { map -> map.mapValues { (_, s) -> s.weather?.let { s.copy(weather = it.asOf()) } ?: s } }
        if (locationProvider.hasPermission()) updateLocation(force)
        savedCities.forEach { refresh(it, force) }
        refreshUpcoming(force)
    }

    fun refresh(city: City, force: Boolean = false) {
        if (city.isCurrentLocation && force && locationProvider.hasPermission()) {
            updateLocation(force = true)
            return
        }
        fetch(city, force)
    }

    private fun fetch(city: City, force: Boolean) {
        val state = _weather.value[city.id]
        if (state?.loading == true) return
        val cached = state?.weather
        if (!force && cached != null && System.currentTimeMillis() - cached.fetchedAtMillis < STALE_MS) return

        updateState(city.id) { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            try {
                val weather = repository.fetch(city) { late ->
                    // 氣象署資料比較晚下載完：同一次更新的結果還在畫面上才換掉
                    updateState(city.id) { s -> if (s.weather?.fetchedAtMillis == late.fetchedAtMillis) s.copy(weather = late) else s }
                    if (repository.primaryCity()?.id == city.id) updateWidget(city, late)
                }
                updateState(city.id) { CityWeatherUi(weather = weather) }
                if (repository.primaryCity()?.id == city.id) updateWidget(city, weather)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updateState(city.id) { it.copy(loading = false, error = fetchErrorMessage(e, "最新天氣")) }
            }
        }
    }

    private fun updateLocation(force: Boolean) {
        if (locationJob?.isActive == true) return
        locationJob = viewModelScope.launch {
            locationCity?.let { updateState(it.id) { s -> s.copy(loading = s.weather == null || force) } }
            val location = locationProvider.currentLocation()
            if (location == null) {
                locationCity?.let { updateState(it.id) { s -> s.copy(loading = false) } }
                locationCity?.let { fetch(it, force) } ?: ensureDefaultCity()
                return@launch
            }
            val previous = locationCity
            val movedFar = previous == null ||
                distanceKm(previous.latitude, previous.longitude, location.latitude, location.longitude) > 1.0
            val needsName = movedFar || previous?.name == DEFAULT_LOCATION_NAME
            // 地名查詢（系統 Geocoder 要連網、沒有逾時）不擋天氣更新：先用舊名稱抓天氣，查到再換
            val city = City(LOCATION_ID, previous?.name ?: DEFAULT_LOCATION_NAME, DEFAULT_LOCATION_NAME, location.latitude, location.longitude, isCurrentLocation = true)
            locationCity = city
            store.saveLocationCity(city)
            publishCities()
            updateState(city.id) { it.copy(loading = false) }
            fetch(city, force || movedFar)
            if (needsName) viewModelScope.launch {
                val placeName = locationProvider.placeName(location.latitude, location.longitude) ?: return@launch
                val current = locationCity
                if (current != null && current.latitude == city.latitude && current.longitude == city.longitude && current.name != placeName) {
                    val named = current.copy(name = placeName)
                    locationCity = named
                    store.saveLocationCity(named)
                    publishCities()
                }
            }
        }
    }

    private fun ensureDefaultCity() {
        if (_cities.value.isEmpty()) addCity(DEFAULT_CITY)
    }

    private val geocoder = AddressGeocoder(app)

    /** 地址查詢：優先用系統地圖服務找精確地址，找不到時退回內建鄉鎮清單（大概位置）。 */
    suspend fun searchAddress(query: String): List<AddressResult> {
        val exact = geocoder.search(query)
        if (exact.isNotEmpty()) return exact
        return PlaceSearch.search(query, taiwanPlaces, limit = 5).map {
            AddressResult(area = it.name, address = it.county + it.township, latitude = it.latitude, longitude = it.longitude, approximate = true)
        }
    }

    /**
     * 用說的查沿路天氣：把句子對應到起點、終點與交通方式。
     * 地址搜尋只有一個結果就直接用；有好幾個或找不到時留下文字，讓沿路天氣頁打開搜尋讓人選。
     * 聽不出地點時回傳 null。
     */
    suspend fun voiceRoute(heard: String): RouteRequest? {
        val plan = VoiceRoute.resolve(heard, _cities.value, _favorites.value, _recentPlaces.value) ?: return null
        suspend fun place(p: VoiceRoute.Place): Pair<City?, String?> = when (p) {
            is VoiceRoute.Place.Known -> latest(p.city) to null
            VoiceRoute.Place.Here -> _cities.value.firstOrNull { it.isCurrentLocation } to null
            is VoiceRoute.Place.Search -> {
                val found = runCatching { searchAddress(p.query) }.getOrDefault(emptyList())
                if (found.size == 1) found[0].toRouteCity().also(::rememberPlace) to null else null to p.query
            }
        }
        val (from, fromQuery) = place(plan.from)
        val (to, toQuery) = place(plan.to)
        return RouteRequest(
            from = from,
            to = to,
            mode = plan.mode ?: lastRoute()?.mode ?: AppSettings(getApplication<Application>()).defaultTravelMode,
            via = plan.via.map(::latest),
            heard = heard,
            fromQuery = fromQuery,
            toQuery = toQuery,
        )
    }

    /** 目前位置的地址（新增「住家」時可以直接使用） */
    suspend fun currentAddress(): AddressResult? {
        val location = locationProvider.currentLocation() ?: return null
        return geocoder.reverse(location.latitude, location.longitude)
            ?: AddressResult(
                area = locationProvider.placeName(location.latitude, location.longitude) ?: DEFAULT_LOCATION_NAME,
                address = "%.5f, %.5f".format(location.latitude, location.longitude),
                latitude = location.latitude,
                longitude = location.longitude,
            )
    }

    /** 新增或修改自訂地點（住家、公司…），回傳它在頁面中的索引。 */
    fun saveAddressPlace(existingId: String?, label: String, result: AddressResult): Int {
        val city = City(
            id = existingId ?: "addr_${java.util.UUID.randomUUID()}",
            name = result.area,
            subtitle = result.address,
            latitude = result.latitude,
            longitude = result.longitude,
            label = label.trim(),
            address = result.address,
        )
        if (existingId == null || savedCities.none { it.id == existingId }) return addCity(city)
        savedCities = savedCities.map { if (it.id == existingId) city else it }
        store.saveCities(savedCities)
        store.removeCache(existingId)
        _weather.update { it - existingId }
        publishCities()
        fetch(city, force = true)
        return _cities.value.indexOfFirst { it.id == existingId }
    }

    /** 建議與替代路線的沿途天氣（沿路天氣畫面使用）；查詢的路線會記下來，下次開啟時直接帶入。 */
    suspend fun routeData(from: City, to: City, via: List<City>, mode: TravelMode, departure: LocalDateTime): List<RouteData> {
        store.saveLastRoute(SavedRoute(from, to, mode, via))
        return repository.routeOptions(from, to, mode, departure, via, alternatives = true)
    }

    /**
     * 從 Google 地圖分享的路線連結建立查詢：短網址先轉成完整網址，
     * 沒有座標的地點用地址查詢，「目前位置」用定位。不是路線連結時回傳 null。
     */
    suspend fun routeFromLink(text: String): RouteRequest? {
        val url = GoogleMapsLink.findUrl(text) ?: return null
        val full = runCatching { GoogleMapsLink.expand(url) }.getOrNull() ?: return null
        val route = GoogleMapsLink.parse(full) ?: return null
        val cities = route.stops.map { stop -> resolveStop(stop) }
        return RouteRequest(
            from = cities.first(),
            to = cities.last(),
            mode = route.mode,
            via = cities.subList(1, cities.size - 1).filterNotNull(),
        )
    }

    private suspend fun resolveStop(stop: GoogleMapsLink.Stop): City? {
        val position = stop.position
        val result = when {
            position != null ->
                stop.label?.let { AddressResult(area = it, address = it, latitude = position.latitude, longitude = position.longitude) }
                    ?: geocoder.reverse(position.latitude, position.longitude)
                    ?: AddressResult(area = "地圖上的位置", address = "", latitude = position.latitude, longitude = position.longitude)
            stop.name != null -> searchAddress(stop.name).firstOrNull()
            else -> currentAddress()
        }
        return result?.toRouteCity()
    }

    /** 行車時間含路況時，改出發時間要重新查詢路線 */
    val trafficAwareRoutes: Boolean get() = repository.trafficAwareRoutes

    /** 可以回報移動式測速 */
    val canReportCameras: Boolean get() = repository.canReportCameras

    /**
     * 上次查詢的路線。起點或終點是「目前位置」或自訂地點時換成最新的座標
     * （人移動了、或地點的地址改過）。
     */
    fun lastRoute(): SavedRoute? {
        val saved = store.loadLastRoute() ?: return null
        return saved.copy(from = latest(saved.from), to = latest(saved.to))
    }

    private fun latest(city: City) = _cities.value.firstOrNull { it.id == city.id } ?: city

    /** 常用路線的起終點換成最新的座標（同 [lastRoute]） */
    fun latestRoute(route: FavoriteRoute): FavoriteRoute =
        route.copy(from = latest(route.from), to = latest(route.to), via = route.via.map(::latest))

    fun saveFavorite(route: FavoriteRoute) {
        _favorites.update { list ->
            if (list.any { it.id == route.id }) list.map { if (it.id == route.id) route else it } else list + route
        }
        store.saveFavoriteRoutes(_favorites.value)
        refreshUpcoming(force = true)
    }

    /** 用住家與公司（或學校）一次建立平日的「上班」「下班」兩條常用路線 */
    fun createCommuteRoutes(
        home: City,
        work: City,
        mode: TravelMode = store.loadLastRoute()?.mode ?: AppSettings(getApplication<Application>()).defaultTravelMode,
        morningHour: Int = Commute.MORNING_HOUR,
        eveningHour: Int = Commute.EVENING_HOUR,
    ) {
        _favorites.update { list -> Commute.merge(list, Commute.routes(home, work, mode, morningHour, eveningHour)) }
        store.saveFavoriteRoutes(_favorites.value)
        refreshUpcoming(force = true)
    }

    fun removeFavorite(id: String) {
        _favorites.update { list -> list.filterNot { it.id == id } }
        store.saveFavoriteRoutes(_favorites.value)
        refreshUpcoming(force = true)
    }

    /**
     * 查 12 小時內最早出發的常用路線沿路天氣，給主頁的出門卡片；
     * 同一趟 30 分鐘內不重查。
     */
    fun refreshUpcoming(force: Boolean = false) {
        val next = FavoriteRoutes.upcoming(_favorites.value, LocalDateTime.now())
        if (next == null) {
            upcomingJob?.cancel()
            _upcoming.value = null
            return
        }
        val (route, departure) = next
        val current = _upcoming.value?.takeIf { it.route == route && it.departure == departure }
        if (!force && current != null) {
            if (current.loading) return
            if (current.forecast != null && System.currentTimeMillis() - current.fetchedAtMillis < 30 * 60_000) return
        }
        upcomingJob?.cancel()
        _upcoming.value = UpcomingTrip(route, departure, forecast = current?.forecast, loading = true)
        upcomingJob = viewModelScope.launch {
            val r = latestRoute(route)
            _upcoming.value = try {
                val data = repository.routeData(r.from, r.to, r.mode, departure, r.via)
                UpcomingTrip(route, departure, RoutePlanner.evaluate(data, departure), fetchedAtMillis = System.currentTimeMillis())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                UpcomingTrip(route, departure, forecast = current?.forecast, failed = true)
            }
        }
    }

    private val taiwanPlaces: List<TaiwanPlace> by lazy {
        runCatching {
            getApplication<Application>().assets.open("taiwan_places.json").bufferedReader().use { PlaceSearch.parse(it.readText()) }
        }.getOrDefault(emptyList())
    }

    private val worldCities: List<WorldCity> by lazy {
        runCatching {
            getApplication<Application>().assets.open("world_cities.json").bufferedReader().use { PlaceSearch.parseWorld(it.readText()) }
        }.getOrDefault(emptyList())
    }

    /** 先即時顯示內建台灣地名的模糊搜尋結果，再合併線上搜尋（台／臺兩種寫法、縮寫與機場代碼都查）。 */
    fun onQueryChange(value: String) {
        _query.value = value
        searchJob?.cancel()
        if (value.isBlank()) {
            _searchResults.value = emptyList()
            _searching.value = false
            return
        }
        val alias = PlaceSearch.expandAlias(value)
        // 縮寫或機場代碼（例如 TPE、KHH）先用展開後的名稱查內建清單
        val taiwan = (alias?.let { PlaceSearch.search(it, taiwanPlaces) }.orEmpty() + PlaceSearch.search(value, taiwanPlaces))
            .distinct()
            .map { it.toCity() }
        // 內建世界城市：輸入一個字母也能列出符合的城市
        val world = (alias?.let { PlaceSearch.searchWorld(it, worldCities, limit = 5) }.orEmpty() + PlaceSearch.searchWorld(value, worldCities))
            .distinct()
            .map { it.toCity() }
        val local = taiwan + world
        _searchResults.value = local
        // 線上搜尋至少需要兩個字元
        if (value.trim().length < 2 && alias == null) {
            _searching.value = false
            return
        }
        searchJob = viewModelScope.launch {
            delay(350)
            _searching.value = true
            // 縮寫展開後的名稱放最前面，讓 NYC → New York 排在第一
            val queries = (listOfNotNull(alias) + PlaceSearch.variants(value)).distinct()
            val online = coroutineScope {
                queries.map { q ->
                    async {
                        try {
                            WeatherApi.searchCities(q)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            emptyList()
                        }
                    }
                }.awaitAll().flatten()
            }
            // 去掉和內建地名重複（5 公里內）的線上結果
            val extra = online.distinctBy { it.id }.filter { c ->
                local.none { CwaParser.distanceKm(it.latitude, it.longitude, c.latitude, c.longitude) < 5.0 }
            }
            _searchResults.value = local + extra
            _searching.value = false
        }
    }

    /** 新增城市並回傳它在頁面中的索引。 */
    fun addCity(city: City): Int {
        clearSearch()
        val existing = _cities.value.indexOfFirst { it.id == city.id }
        if (existing >= 0) return existing
        savedCities = savedCities + city
        store.saveCities(savedCities)
        publishCities()
        if (_weather.value[city.id] == null) updateState(city.id) { it }
        fetch(city, force = false)
        return _cities.value.indexOfFirst { it.id == city.id }
    }

    fun removeCity(city: City) {
        if (city.isCurrentLocation) return
        savedCities = savedCities.filterNot { it.id == city.id }
        store.saveCities(savedCities)
        store.removeCache(city.id)
        _weather.update { it - city.id }
        publishCities()
    }

    /** 復原剛刪掉的城市：放回原本在 cities 的位置。 */
    fun restoreCity(city: City, index: Int) {
        if (city.isCurrentLocation || savedCities.any { it.id == city.id }) return
        val offset = if (locationCity != null) 1 else 0
        val at = (index - offset).coerceIn(0, savedCities.size)
        savedCities = savedCities.toMutableList().apply { add(at, city) }
        store.saveCities(savedCities)
        publishCities()
        updateState(city.id) { it }
        fetch(city, force = false)
    }

    /** 依 cities 的索引移動城市；目前位置固定在第一個，不能移動。 */
    fun moveCity(from: Int, to: Int) {
        val offset = if (locationCity != null) 1 else 0
        val f = from - offset
        val t = to - offset
        if (f !in savedCities.indices || t !in savedCities.indices || f == t) return
        savedCities = savedCities.toMutableList().apply { add(t, removeAt(f)) }
        store.saveCities(savedCities)
        publishCities()
    }

    fun clearSearch() {
        searchJob?.cancel()
        _query.value = ""
        _searchResults.value = emptyList()
        _searching.value = false
    }

    private fun publishCities() {
        val previousPrimary = _cities.value.firstOrNull()?.id
        _cities.value = listOfNotNull(locationCity) + savedCities
        val primary = _cities.value.firstOrNull()
        if (primary != null && primary.id != previousPrimary) {
            _weather.value[primary.id]?.weather?.let { updateWidget(primary, it) }
        }
    }

    private fun updateWidget(city: City, weather: Weather) {
        viewModelScope.launch {
            runCatching { WeatherWidget.update(getApplication(), city, weather) }
        }
    }

    private fun updateState(id: String, transform: (CityWeatherUi) -> CityWeatherUi) {
        _weather.update { it + (id to transform(it[id] ?: CityWeatherUi())) }
    }

    private fun distanceKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = Math.sin(dLat / 2).let { it * it } +
            Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLon / 2).let { it * it }
        return 2 * r * Math.asin(Math.sqrt(a))
    }

    companion object {
        const val LOCATION_ID = "current_location"
        const val DEFAULT_LOCATION_NAME = "我的位置"
        private const val STALE_MS = 10 * 60_000L
        val DEFAULT_CITY = City("geo_1668341", "臺北市", "臺灣", 25.0478, 121.5319)
    }
}
