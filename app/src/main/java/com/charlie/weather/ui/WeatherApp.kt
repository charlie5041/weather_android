package com.charlie.weather.ui

import android.Manifest
import android.os.Build
import android.widget.Toast
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.charlie.weather.data.AppSettings
import com.charlie.weather.data.AddressGeocoder
import com.charlie.weather.data.LatLon
import com.charlie.weather.data.GarageData
import com.charlie.weather.data.Parking
import com.charlie.weather.data.BackgroundPower
import com.charlie.weather.data.Track
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import com.charlie.weather.data.MyPlaces
import com.charlie.weather.data.SharePrivacy
import com.charlie.weather.data.City
import com.charlie.weather.data.Commute
import com.charlie.weather.data.FavoriteRoute
import com.charlie.weather.data.FavoriteRoutes
import com.charlie.weather.data.Journey
import com.charlie.weather.data.JourneyDay
import com.charlie.weather.data.JourneyStore
import com.charlie.weather.data.Gpx
import com.charlie.weather.data.RouteData
import com.charlie.weather.sync.MovementDetector
import com.charlie.weather.sync.RideService
import com.charlie.weather.sync.WeatherNotifier
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.charlie.weather.ui.theme.AppTheme
import com.charlie.weather.ui.theme.AuroraBackground
import com.charlie.weather.ui.theme.Palette
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDateTime

@Composable
fun WeatherApp(
    vm: WeatherViewModel = viewModel(),
    /** 從其他 App 分享進來的文字（Google 地圖的路線連結） */
    sharedText: String? = null,
    onSharedTextHandled: () -> Unit = {},
    /** 點常用路線的出發提醒通知開啟時，要開的路線 id */
    favoriteRouteId: String? = null,
    /** 從通知的「開始騎乘」開啟：路線查好後直接開始騎乘中模式 */
    startFavoriteRide: Boolean = false,
    onFavoriteRouteHandled: () -> Unit = {},
) {
    val cities by vm.cities.collectAsStateWithLifecycle()
    val weather by vm.weather.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    val results by vm.searchResults.collectAsStateWithLifecycle()
    val searching by vm.searching.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val upcoming by vm.upcoming.collectAsStateWithLifecycle()
    val recentPlaces by vm.recentPlaces.collectAsStateWithLifecycle()
    val riding by RideService.active.collectAsStateWithLifecycle()

    // 常用路線快要出發時直接開在「出門」，其他時候開在「天氣」
    var tab by rememberSaveable {
        mutableStateOf(if (FavoriteRoutes.departingSoon(vm.favorites.value, LocalDateTime.now())) Tab.OUTING else Tab.WEATHER)
    }
    val live by RideService.live.collectAsStateWithLifecycle()
    var showRide by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(live == null) { if (live == null) showRide = false }
    var lastLive by remember { mutableStateOf<com.charlie.weather.data.LiveRide?>(null) }
    LaunchedEffect(live) { live?.let { lastLive = it } }
    var showList by rememberSaveable { mutableStateOf(false) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    // 天氣分頁的齒輪開天氣設定；出門、足跡分頁的齒輪開出門設定
    var settingsScope by rememberSaveable { mutableStateOf(SettingsScope.WEATHER) }
    var detail by remember { mutableStateOf<DetailRequest?>(null) }
    var typhoonCityId by remember { mutableStateOf<String?>(null) }
    var showPlaceEditor by remember { mutableStateOf(false) }
    var editingPlace by remember { mutableStateOf<City?>(null) }
    var placePresetLabel by remember { mutableStateOf<String?>(null) }
    var settingsVersion by remember { mutableIntStateOf(0) }
    // 設定頁不管是按左上返回、手勢返回或跳到別頁關掉，都重新讀設定（直接出發的說明文字、騎乘中畫面等）
    LaunchedEffect(showSettings) { if (!showSettings) settingsVersion++ }
    var routeRequest by remember { mutableStateOf<RouteRequest?>(null) }
    // 出門頁的語音輸入面板
    var voiceOpen by remember { mutableStateOf(false) }
    var lastRouteRequest by remember { mutableStateOf<RouteRequest?>(null) }
    LaunchedEffect(routeRequest) { routeRequest?.let { lastRouteRequest = it } }
    val context = LocalContext.current
    var voiceHint by remember { mutableStateOf(!AppSettings(context).usedVoiceRoute) }
    // 第一次使用時的出門設定；已經有常用路線或自訂地點的人（升級前就在用）不顯示
    var showSetup by rememberSaveable {
        mutableStateOf(
            !AppSettings(context).setupDone && vm.favorites.value.isEmpty() && vm.cities.value.none { it.label != null && !it.isCurrentLocation },
        )
    }
    val journeyStore = remember { JourneyStore(context) }
    val journeysVersion by JourneyStore.changed.collectAsStateWithLifecycle()
    val savedJourney by JourneyStore.saved.collectAsStateWithLifecycle()
    var journeys by remember { mutableStateOf<List<Journey>>(emptyList()) }
    var openJourneyId by rememberSaveable { mutableStateOf<String?>(null) }
    // 同一天好幾趟的整天頁（存日期字串，轉向後還在）
    var openDayDate by rememberSaveable { mutableStateOf<String?>(null) }
    var lastDay by remember { mutableStateOf<JourneyDay?>(null) }
    var lastJourney by remember { mutableStateOf<Journey?>(null) }
    var pickPhotosFor by remember { mutableStateOf<String?>(null) }
    var addingPhotos by remember { mutableStateOf(false) }
    var importingGpx by remember { mutableStateOf(false) }
    val photoFiles = remember<PhotoFiles>(journeyStore) { { id, photo, thumb -> journeyStore.photoFile(id, photo, thumb) } }
    LaunchedEffect(journeysVersion) { journeys = journeyStore.list() }
    // 上次騎乘中程序被系統結束時，留下的紀錄補存成一趟足跡
    LaunchedEffect(Unit) { journeyStore.recover(active = RideService.live.value != null) }
    LaunchedEffect(sharedText) {
        val text = sharedText ?: return@LaunchedEffect
        Toast.makeText(context, "正在讀取 Google 地圖路線…", Toast.LENGTH_SHORT).show()
        // 讀完才清掉：清掉會改變 key，讓這個 effect 被取消
        val request = try {
            vm.routeFromLink(text)
        } finally {
            onSharedTextHandled()
        }
        if (request == null) {
            Toast.makeText(context, "無法讀取路線，請在 Google 地圖規劃路線後再分享", Toast.LENGTH_LONG).show()
        } else {
            showList = false
            showSettings = false
            detail = null
            routeRequest = request
        }
    }
    fun openFavorite(route: FavoriteRoute, departure: LocalDateTime?, autoStartRide: Boolean = false) {
        val r = vm.latestRoute(route)
        showList = false
        showSettings = false
        detail = null
        routeRequest = RouteRequest(r.from, r.to, departure, r.mode, r.via, autoStartRide = autoStartRide)
    }
    LaunchedEffect(favoriteRouteId) {
        val id = favoriteRouteId ?: return@LaunchedEffect
        vm.favorites.value.firstOrNull { it.id == id }?.let { route ->
            // 按「開始騎乘」是現在就要出發，沿路天氣從現在算起
            if (startFavoriteRide) {
                tab = Tab.OUTING
                openFavorite(route, null, autoStartRide = true)
            } else {
                openFavorite(route, route.reminder?.next(LocalDateTime.now()))
            }
        }
        onFavoriteRouteHandled()
    }
    // 第一次開始騎乘或記錄時：電池最佳化還開著就提醒一次（關螢幕後可能被系統停掉）
    var showBatteryPrompt by remember { mutableStateOf(false) }
    // 自動繼續要偵測開始移動：第一次開始騎乘或記錄時問一次體能活動權限
    val activityLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    /** [askActivity]：馬上要切到其他 App（導航）時不跳權限詢問，下次在 App 內開始時再問 */
    fun promptBackgroundOnce(askActivity: Boolean = true) {
        val settings = AppSettings(context)
        if (askActivity && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && settings.autoResume && !settings.askedActivityPermission &&
            !MovementDetector.hasPermission(context)
        ) {
            settings.askedActivityPermission = true
            activityLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
        }
        if (!settings.batteryPromptShown && !BackgroundPower.unrestricted(context)) {
            settings.batteryPromptShown = true
            showBatteryPrompt = true
        }
    }
    // 沒有定位權限時跳對話框說明原因，可以直接允許或去系統設定（不只閃一下 Toast）
    var locationAsk by remember { mutableStateOf<String?>(null) }
    fun startRide(data: RouteData) {
        if (!vm.hasLocationPermission()) {
            locationAsk = "開始後要持續定位，才能在路上提醒前方天氣與測速照相、記錄足跡。"
        } else {
            RideService.start(context, data)
            // 直接打開 App 內的導航畫面（地圖＋轉彎指示）
            showRide = true
            promptBackgroundOnce()
        }
    }
    /** 回到 App 內的導航畫面；還沒出發時等於按「出發」 */
    fun navigate(data: RouteData) {
        if (riding) showRide = true else startRide(data)
    }
    // 記錄還太短時結束要先確認（結束後不會存）
    var confirmShortStop by remember { mutableStateOf(false) }
    // 一般結束也先確認：戴手套按「暫停」很容易按到旁邊的「結束」
    var confirmStop by remember { mutableStateOf(false) }
    fun stopLive() {
        if (live?.tooShort(System.currentTimeMillis()) == true) confirmShortStop = true else confirmStop = true
    }
    val pagerState = rememberPagerState { cities.size }
    val scope = rememberCoroutineScope()

    /** 用說的查沿路天氣：把聽到的句子對應到地點後打開沿路天氣頁（「重說」也走這裡） */
    fun openVoiceRoute(heard: String) {
        scope.launch {
            val request = vm.voiceRoute(heard)
            if (request == null) {
                Toast.makeText(context, "沒聽出要去哪裡，再說一次或改用打字", Toast.LENGTH_SHORT).show()
            } else {
                routeRequest = request
            }
        }
    }
    // 刪掉的足跡先進「最近刪除」（30 天內可完整還原）；剛刪的這一筆底部另外給 5 秒「復原」
    var justDeleted by remember { mutableStateOf<Journey?>(null) }
    LaunchedEffect(justDeleted) {
        if (justDeleted != null) {
            delay(5_000)
            justDeleted = null
        }
    }
    fun deleteJourney(j: Journey) {
        justDeleted = j
        scope.launch { journeyStore.delete(j.id) }
    }
    fun undoDeleteJourney() {
        val j = justDeleted ?: return
        justDeleted = null
        scope.launch { journeyStore.restore(j.id) }
    }
    var showDeletedJourneys by rememberSaveable { mutableStateOf(false) }
    var deletedJourneys by remember { mutableStateOf<List<JourneyStore.Deleted>>(emptyList()) }
    LaunchedEffect(journeysVersion) { deletedJourneys = journeyStore.listDeleted() }
    val commutePlaces = remember(cities) { Commute.homeAndWork(cities) }
    // 足跡頁上方：愛車（里程表＋足跡、保養、加油）與停車位置（最近一趟足跡的終點）
    var garage by remember { mutableStateOf(AppSettings(context).garage) }
    fun saveGarage(data: GarageData) {
        garage = data
        AppSettings(context).garage = data
    }
    // 騎完通知會標記保養項目已通知，重新讀一次
    LaunchedEffect(journeysVersion) { garage = AppSettings(context).garage }
    val garageInfo = remember(garage, journeys) { garageSummary(garage, journeys) }
    var showGarage by rememberSaveable { mutableStateOf(false) }
    var showParkingCard by remember { mutableStateOf(AppSettings(context).showParkingCard) }
    LaunchedEffect(settingsVersion) { showParkingCard = AppSettings(context).showParkingCard }
    val parking = remember(journeys, cities, showParkingCard) {
        if (!showParkingCard) return@remember null
        val homes = cities.filter { it.label == Commute.HOME }.map { LatLon(it.latitude, it.longitude) }
        Parking.spot(journeys, homes)
    }
    var parkingAddress by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(parking?.journeyId) {
        parkingAddress = null
        val spot = parking ?: return@LaunchedEffect
        parkingAddress = AddressGeocoder(context).reverse(spot.position.latitude, spot.position.longitude)?.address
    }
    val privacyRadiusM = remember(settingsVersion) { AppSettings(context).sharePrivacyRadiusM }
    // 常用路線用到、但已經從「我的地點」刪掉的住家、公司也照樣藏起來，免得清單空了隱私區就沒了
    val missingPlaces = remember(cities, favorites) { MyPlaces.missingFromRoutes(cities, favorites) }
    val privacyZones = remember(cities, missingPlaces, settingsVersion) {
        SharePrivacy.zonesFrom(cities + missingPlaces, AppSettings(context).sharePrivacyExcluded, privacyRadiusM)
    }

    // 通知權限（Android 13+）只在第一次啟動時詢問一次，之後可在設定頁開啟
    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    fun askNotificationPermissionOnce() {
        val settings = AppSettings(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !settings.askedNotificationPermission &&
            !WeatherNotifier.canNotify(context)
        ) {
            settings.askedNotificationPermission = true
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted ->
        vm.onLocationPermissionResult(granted.values.any { it })
        askNotificationPermissionOnce()
    }

    LaunchedEffect(Unit) {
        if (!vm.hasLocationPermission()) {
            permissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        } else {
            askNotificationPermissionOnce()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refreshAll() }

    // 狀態列圖示：淺色畫面用深色圖示；晚上的天氣頁與騎乘中畫面是深色底，改用白色圖示
    val view = androidx.compose.ui.platform.LocalView.current
    // 騎乘中畫面白天是淺色地圖、日落後深色
    val darkScreen = (showRide && live?.let { rideIsNight(it, System.currentTimeMillis()) } == true) ||
        (tab == Tab.WEATHER && cities.getOrNull(pagerState.currentPage)?.let { weather[it.id]?.weather?.current?.isDay } == false)
    androidx.compose.runtime.SideEffect {
        (view.context as? android.app.Activity)?.window?.let { window ->
            androidx.core.view.WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkScreen
                isAppearanceLightNavigationBars = !darkScreen
            }
        }
    }

    AppTheme {
        Box(Modifier.fillMaxSize().background(Palette.PageBottom).then(if (voiceOpen) Modifier.blur(16.dp) else Modifier)) {
            AuroraBackground()
            if (voiceOpen) {
                // 面板是獨立視窗，不會跟著背景一起模糊
                VoiceSheet(
                    examples = RouteVoiceExamples,
                    onResult = { text ->
                        voiceOpen = false
                        openVoiceRoute(text)
                    },
                    onDismiss = { voiceOpen = false },
                    onType = {
                        voiceOpen = false
                        routeRequest = RouteRequest(cities.firstOrNull(), null, mode = vm.lastRoute()?.mode ?: AppSettings(context).defaultTravelMode)
                    },
                )
            }
            if (cities.isEmpty()) {
                WeatherBackground(1, true)
                CircularProgressIndicator(color = Palette.Primary, modifier = Modifier.align(Alignment.Center))
            } else {
                val openSettings = {
                    settingsScope = if (tab == Tab.WEATHER) SettingsScope.WEATHER else SettingsScope.OUTING
                    showSettings = true
                }
                when (tab) {
                    Tab.WEATHER -> HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize(),
                        beyondViewportPageCount = 1,
                        key = { cities.getOrNull(it)?.id ?: it },
                    ) { page ->
                        val city = cities.getOrNull(page) ?: return@HorizontalPager
                        CityWeatherPage(
                            city = city,
                            ui = weather[city.id] ?: CityWeatherUi(loading = true),
                            onRefresh = { vm.refresh(city, force = true) },
                            onOpenDetail = { metric, date -> detail = DetailRequest(city.id, metric, date) },
                            onOpenTyphoon = { typhoonCityId = city.id },
                            page = page,
                            pageCount = cities.size,
                            firstIsLocation = cities.firstOrNull()?.isCurrentLocation == true,
                            onOpenList = { showList = true },
                            onOpenSettings = openSettings,
                        )
                    }
                    Tab.OUTING -> OutingScreen(
                        favorites = favorites,
                        upcoming = upcoming,
                        commutePlaces = commutePlaces,
                        rideActive = live != null,
                        onNewRoute = {
                            routeRequest = RouteRequest(cities.firstOrNull(), null, mode = vm.lastRoute()?.mode ?: AppSettings(context).defaultTravelMode)
                        },
                        onVoice = {
                            voiceOpen = true
                            if (voiceHint) {
                                voiceHint = false
                                AppSettings(context).usedVoiceRoute = true
                            }
                        },
                        voiceHint = voiceHint,
                        onOpen = { route, departure -> openFavorite(route, departure) },
                        onCreateCommute = { (home, work) -> vm.createCommuteRoutes(home, work) },
                        onStartRide = ::startRide,
                        onOpenSettings = openSettings,
                        onNavigate = ::navigate,
                        onStartDrive = {
                            val settings = AppSettings(context)
                            when {
                                // 兩項都關掉時按鈕沒有作用，帶去設定打開
                                !settings.speedCameras && !settings.recordJourneys -> {
                                    settingsScope = SettingsScope.OUTING
                                    showSettings = true
                                }
                                !vm.hasLocationPermission() ->
                                    locationAsk = "直接出發要持續定位，才能提醒前方的測速照相、記錄足跡。"
                                // 只記錄足跡：和原本足跡分頁的「開始記錄」一樣，停下 1 小時才結束
                                !settings.speedCameras -> {
                                    RideService.startRecord(context)
                                    showRide = true
                                    promptBackgroundOnce()
                                }
                                else -> {
                                    RideService.startDrive(context)
                                    showRide = true
                                    promptBackgroundOnce()
                                }
                            }
                        },
                        recordJourneys = remember(settingsVersion) { AppSettings(context).recordJourneys },
                        speedCameras = remember(settingsVersion) { AppSettings(context).speedCameras },
                    )
                    Tab.FOOTPRINTS -> FootprintsScreen(
                        journeys = journeys,
                        onOpen = { openJourneyId = it.id },
                        onOpenDay = { openDayDate = it.date.toString() },
                        onDelete = ::deleteJourney,
                        deletedCount = deletedJourneys.size,
                        onOpenDeleted = { showDeletedJourneys = true },
                        onOpenSettings = openSettings,
                        photoFiles = photoFiles,
                        onImportGpx = { uri ->
                            scope.launch {
                                importingGpx = true
                                val result = try {
                                    journeyStore.importGpx(uri)
                                } finally {
                                    importingGpx = false
                                }
                                Toast.makeText(context, gpxImportMessage(result), Toast.LENGTH_LONG).show()
                                when (result) {
                                    is JourneyStore.GpxImport.Imported -> openJourneyId = result.journey.id
                                    is JourneyStore.GpxImport.Duplicate -> openJourneyId = result.journey.id
                                    else -> Unit
                                }
                            }
                        },
                        importing = importingGpx,
                        vehicleName = garage.vehicleName,
                        odometerKm = garageInfo.odometerKm,
                        averageKmPerLiter = garageInfo.averageKmPerLiter,
                        maintenance = garageInfo.statuses,
                        onOpenGarage = { showGarage = true },
                        parking = parking,
                        parkingAddress = parkingAddress,
                        onNavigateParking = { spot -> openMapsUri(context, Parking.navigationUri(spot)) },
                        onDismissParking = {
                            showParkingCard = false
                            AppSettings(context).showParkingCard = false
                        },
                    )
                }
                Column(Modifier.align(Alignment.BottomCenter)) {
                    if (tab == Tab.FOOTPRINTS) {
                        justDeleted?.let { j ->
                            UndoBar(text = "已移到最近刪除「${j.title}」", onUndo = ::undoDeleteJourney, navigationBarInset = false)
                        }
                    }
                    // 騎乘中或行車提醒時，三個分頁都看得到狀態，點了打開騎乘中畫面
                    live?.let { LiveBar(it, onOpen = { showRide = true }, onStop = ::stopLive) }
                    TabBar(selected = tab, onSelect = { tab = it })
                }
            }

            AnimatedVisibility(
                visible = showList,
                enter = fadeIn() + scaleIn(initialScale = 1.08f),
                exit = fadeOut() + scaleOut(targetScale = 1.08f),
            ) {
                CityListScreen(
                    cities = cities,
                    weather = weather,
                    query = query,
                    results = results,
                    searching = searching,
                    onQueryChange = vm::onQueryChange,
                    onAdd = { city ->
                        val index = vm.addCity(city)
                        showList = false
                        scope.launch { pagerState.scrollToPage(index) }
                    },
                    onSelect = { index ->
                        showList = false
                        scope.launch { pagerState.scrollToPage(index) }
                    },
                    onRemove = vm::removeCity,
                    onRestore = vm::restoreCity,
                    onMove = vm::moveCity,
                    selectedIndex = pagerState.currentPage,
                    onAddPlace = {
                        editingPlace = null
                        showPlaceEditor = true
                    },
                    onClose = {
                        vm.clearSearch()
                        showList = false
                    },
                )
            }
            AnimatedVisibility(
                visible = showSettings,
                enter = slideInHorizontally { it },
                exit = slideOutHorizontally { it },
            ) {
                SettingsScreen(
                    primaryCityName = cities.firstOrNull()?.name,
                    onDataSourceChanged = { vm.refreshAll(force = true) },
                    onClose = { showSettings = false },
                    places = cities,
                    missingPlaces = missingPlaces,
                    onRestorePlace = { vm.addCity(it) },
                    onAddPlace = {
                        editingPlace = null
                        showPlaceEditor = true
                    },
                    onEditPlace = { city ->
                        editingPlace = city
                        showPlaceEditor = true
                    },
                    onRunSetup = {
                        showSettings = false
                        showSetup = true
                    },
                    scope = settingsScope,
                    onSwitchScope = { settingsScope = it },
                )
            }
            val detailRequest = detail
            val detailCity = detailRequest?.let { req -> cities.firstOrNull { it.id == req.cityId } }
            val detailWeather = detailCity?.let { weather[it.id]?.weather }
            AnimatedVisibility(
                visible = detailRequest != null && detailWeather != null,
                enter = slideInVertically { it },
                exit = slideOutVertically { it },
            ) {
                if (detailRequest != null && detailCity != null && detailWeather != null) {
                    DetailScreen(
                        city = detailCity,
                        weather = detailWeather,
                        initialMetric = detailRequest.metric,
                        initialDate = detailRequest.date,
                        onClose = { detail = null },
                    )
                }
            }
            val typhoonCity = typhoonCityId?.let { id -> cities.firstOrNull { it.id == id } }
            val typhoons = typhoonCity?.let { weather[it.id]?.weather?.typhoons }.orEmpty()
            AnimatedVisibility(
                visible = typhoonCity != null && typhoons.isNotEmpty(),
                enter = slideInVertically { it },
                exit = slideOutVertically { it },
            ) {
                if (typhoonCity != null && typhoons.isNotEmpty()) {
                    TyphoonScreen(typhoons, typhoonCity, onClose = { typhoonCityId = null })
                }
            }
            AnimatedVisibility(
                visible = routeRequest != null,
                enter = slideInVertically { it },
                exit = slideOutVertically { it },
            ) {
                // 關閉動畫期間 routeRequest 已是 null，沿用最後一次的請求讓畫面不閃掉
                (routeRequest ?: lastRouteRequest)?.let { req ->
                    androidx.compose.runtime.key(req) {
                        RouteScreen(
                            request = req,
                            places = cities,
                            recentPlaces = recentPlaces,
                            onRememberPlace = vm::rememberPlace,
                            onClearRecentPlaces = vm::clearRecentPlaces,
                            onSearch = vm::searchAddress,
                            onUseCurrentLocation = vm::currentAddress,
                            onLoad = vm::routeData,
                            trafficAware = vm.trafficAwareRoutes,
                            favorites = favorites,
                            onSaveFavorite = vm::saveFavorite,
                            onRemoveFavorite = vm::removeFavorite,
                            rideActive = riding,
                            onStartRide = ::startRide,
                            onNavigate = ::navigate,
                            onStopRide = ::stopLive,
                            onReportCamera = if (vm.canReportCameras) {
                                { RideService.report(context) }
                            } else {
                                null
                            },
                            onVoice = ::openVoiceRoute,
                            onClose = { routeRequest = null },
                        )
                    }
                }
            }
            // 整天頁放在足跡頁之前：從整天頁點某一趟時，那趟蓋在上面，關掉回到整天頁
            val openDay = openDayDate?.let { date ->
                JourneyDay.group(journeys).firstOrNull { it.date.toString() == date }?.takeIf { it.count > 1 }
            }
            LaunchedEffect(openDay) { openDay?.let { lastDay = it } }
            // 刪到剩一趟或合併後，整天頁就沒有了
            LaunchedEffect(openDayDate, openDay, journeys) { if (openDayDate != null && openDay == null && journeys.isNotEmpty()) openDayDate = null }
            AnimatedVisibility(
                visible = openDay != null,
                enter = slideInVertically { it },
                exit = slideOutVertically { it },
            ) {
                (openDay ?: lastDay)?.let { d ->
                    FootprintDayScreen(
                        day = d,
                        onOpenJourney = { openJourneyId = it.id },
                        onClose = { openDayDate = null },
                        onMerge = { parts ->
                            scope.launch {
                                val merged = journeyStore.merge(parts.map { it.id })
                                if (merged == null) {
                                    Toast.makeText(context, "合併失敗：有兩趟時間重疊或找不到原本的足跡", Toast.LENGTH_LONG).show()
                                } else {
                                    Toast.makeText(context, "已合併成一趟，原本的 ${parts.size} 趟在「最近刪除」", Toast.LENGTH_LONG).show()
                                    openJourneyId = merged.id
                                }
                            }
                        },
                        onExportGpx = { hide ->
                            scope.launch {
                                val file = journeyStore.exportDayGpx(d, if (hide) privacyZones else null, gpxFileName(d.first.copy(name = d.title)))
                                if (file == null) {
                                    Toast.makeText(context, "藏起隱私區與起訖點後沒有剩下路線，可以改匯出完整軌跡", Toast.LENGTH_LONG).show()
                                } else {
                                    ShareCard.shareFile(context, file, Gpx.MIME, "匯出 GPX")
                                }
                            }
                        },
                        privacyZones = privacyZones,
                        privacyRadiusM = privacyRadiusM,
                        photoFiles = photoFiles,
                    )
                }
            }
            val openJourney = openJourneyId?.let { id -> journeys.firstOrNull { it.id == id } }
            LaunchedEffect(openJourney) { openJourney?.let { lastJourney = it } }
            AnimatedVisibility(
                visible = openJourney != null,
                enter = slideInVertically { it },
                exit = slideOutVertically { it },
            ) {
                (openJourney ?: lastJourney)?.let { j ->
                    FootprintDetailScreen(
                        journey = j,
                        onRename = { name -> scope.launch { journeyStore.rename(j.id, name) } },
                        onDelete = {
                            openJourneyId = null
                            deleteJourney(j)
                        },
                        onClose = { openJourneyId = null },
                        onAddPhotos = { uris ->
                            scope.launch {
                                addingPhotos = true
                                val added = try {
                                    journeyStore.addPhotos(j.id, uris)
                                } finally {
                                    addingPhotos = false
                                }
                                Toast.makeText(context, photosAddedMessage(uris.size, added.size, added.count { it.position == null }), Toast.LENGTH_LONG).show()
                            }
                        },
                        onMovePhoto = { photo, fraction -> scope.launch { journeyStore.movePhoto(j.id, photo.id, fraction) } },
                        onDeletePhoto = { photo -> scope.launch { journeyStore.deletePhoto(j.id, photo.id) } },
                        photoFiles = photoFiles,
                        addingPhotos = addingPhotos,
                        pickOnOpen = pickPhotosFor == j.id,
                        onPickHandled = { pickPhotosFor = null },
                        privacyZones = privacyZones,
                        privacyRadiusM = privacyRadiusM,
                        onExportGpx = { hide ->
                            scope.launch {
                                val file = journeyStore.exportGpx(j, if (hide) privacyZones else null, gpxFileName(j))
                                if (file == null) {
                                    Toast.makeText(context, "藏起隱私區與起訖點後沒有剩下路線，可以改匯出完整軌跡", Toast.LENGTH_LONG).show()
                                } else {
                                    ShareCard.shareFile(context, file, Gpx.MIME, "匯出 GPX")
                                }
                            }
                        },
                    )
                }
            }
            AnimatedVisibility(
                visible = showDeletedJourneys,
                enter = slideInHorizontally { it },
                exit = slideOutHorizontally { it },
            ) {
                RecentlyDeletedScreen(
                    items = deletedJourneys,
                    onRestore = { scope.launch { journeyStore.restore(it.id) } },
                    onPurge = { scope.launch { journeyStore.purge(it.id) } },
                    onClose = { showDeletedJourneys = false },
                )
            }
            AnimatedVisibility(
                visible = showGarage,
                enter = slideInHorizontally { it },
                exit = slideOutHorizontally { it },
            ) {
                GarageScreen(
                    data = garage,
                    summary = garageInfo,
                    onClose = { showGarage = false },
                    onChange = ::saveGarage,
                    journeys = journeys,
                )
            }
            AnimatedVisibility(
                visible = showRide && live != null,
                enter = slideInVertically { it },
                exit = slideOutVertically { it },
            ) {
                // 結束動畫期間 live 已是 null，沿用最後一次的狀態
                (live ?: lastLive)?.let { l ->
                    RideScreen(
                        live = l,
                        onReportCamera = if (vm.canReportCameras && AppSettings(context).speedCameras) {
                            { RideService.report(context) }
                        } else {
                            null
                        },
                        onStop = ::stopLive,
                        onClose = { showRide = false },
                        keepScreenOn = remember(settingsVersion) { AppSettings(context).keepScreenOnRiding },
                        onPause = { RideService.pause(context) },
                        onResume = { RideService.resume(context) },
                        onVoice = { on -> RideService.setVoice(context, on) },
                        stopSearch = { onPick, onClose ->
                            EndpointSearch(
                                title = "加停靠點或換目的地",
                                places = cities,
                                favorites = favorites,
                                recent = recentPlaces,
                                onRemember = vm::rememberPlace,
                                onClearRecent = vm::clearRecentPlaces,
                                onSearch = vm::searchAddress,
                                onUseCurrentLocation = vm::currentAddress,
                                onPick = onPick,
                                onClose = onClose,
                                header = { AlongRouteSection(l, onPick) },
                            )
                        },
                        onPreviewStop = { place, asDestination ->
                            val here = l.position
                            val to = RideService.destination()
                            val mode = RideService.currentRoute()?.mode
                            if (here == null || to == null || mode == null) {
                                Result.failure(IllegalStateException("還沒取得目前位置，請稍後再試"))
                            } else {
                                com.charlie.weather.data.StopPlanner.preview(here, l.bearing, mode, RideService.remainingStops(), to, place, asDestination)
                            }
                        },
                        onApplyStop = { p -> RideService.changePlan(context, p.via, p.to) },
                        onContinueStop = { RideService.continueFromStop(context) },
                    )
                }
            }
            if (confirmShortStop) {
                AlertDialog(
                    onDismissRequest = { confirmShortStop = false },
                    title = { Text("這趟還太短") },
                    text = {
                        Text(
                            "不到 ${(Track.MIN_KM * 1000).toInt()} 公尺或 ${Track.MIN_MS / 60_000} 分鐘的紀錄不會存成足跡。現在結束，這段會刪掉。",
                            color = Palette.Ink2,
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirmShortStop = false
                            RideService.stop(context, discard = true)
                        }) { Text("刪除並結束", color = Palette.Danger) }
                    },
                    dismissButton = { TextButton(onClick = { confirmShortStop = false }) { Text("繼續記錄", color = Accent) } },
                )
            }
            if (confirmStop) {
                AlertDialog(
                    onDismissRequest = { confirmStop = false },
                    title = { Text("結束這一趟？") },
                    text = {
                        Text(
                            if (live?.recordedKm != null) "結束後這趟會存到足跡。" else "結束後不再提醒前方天氣與測速照相。",
                            color = Palette.Ink2,
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            confirmStop = false
                            RideService.stop(context)
                        }) { Text("結束", color = Palette.Danger) }
                    },
                    dismissButton = { TextButton(onClick = { confirmStop = false }) { Text("繼續", color = Accent) } },
                )
            }
            locationAsk?.let { reason ->
                AlertDialog(
                    onDismissRequest = { locationAsk = null },
                    title = { Text("需要定位權限") },
                    text = { Text("$reason\n\n如果之前選了「不允許」，請到系統設定 → 權限 → 位置開啟。", color = Palette.Ink2) },
                    confirmButton = {
                        TextButton(onClick = {
                            locationAsk = null
                            permissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                        }) { Text("允許定位", color = Accent) }
                    },
                    dismissButton = {
                        TextButton(onClick = {
                            locationAsk = null
                            context.startActivity(
                                android.content.Intent(
                                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    android.net.Uri.fromParts("package", context.packageName, null),
                                ),
                            )
                        }) { Text("去系統設定", color = Palette.Ink2) }
                    },
                )
            }
            if (showBatteryPrompt) {
                AlertDialog(
                    onDismissRequest = { showBatteryPrompt = false },
                    title = { Text("讓背景記錄不中斷") },
                    text = {
                        Text(
                            "這支手機對一路晴開著電池最佳化，關掉螢幕一段時間後，系統可能停掉定位，足跡和前方降雨提醒會斷掉。" +
                                "建議到「應用程式資訊 → 電池」改成「不限制」。之後也可以在出門設定 → 足跡修改。",
                            color = Palette.Ink2,
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            showBatteryPrompt = false
                            BackgroundPower.openSettings(context)
                        }) { Text("去設定", color = Accent) }
                    },
                    dismissButton = { TextButton(onClick = { showBatteryPrompt = false }) { Text("之後再說", color = Palette.Ink2) } },
                )
            }
            savedJourney?.let { j ->
                JourneySavedDialog(
                    journey = j,
                    onAddPhotos = {
                        JourneyStore.clearSaved()
                        pickPhotosFor = j.id
                        showList = false
                        showSettings = false
                        detail = null
                        routeRequest = null
                        tab = Tab.FOOTPRINTS
                        openJourneyId = j.id
                    },
                    onDismiss = { JourneyStore.clearSaved() },
                )
            }
            AnimatedVisibility(
                visible = showSetup,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                SetupScreen(
                    places = cities,
                    initialMode = remember { AppSettings(context).defaultTravelMode },
                    onEditPlace = { label, existing ->
                        editingPlace = existing
                        placePresetLabel = label
                        showPlaceEditor = true
                    },
                    onFinish = { mode, morning, evening ->
                        val settings = AppSettings(context)
                        settings.defaultTravelMode = mode
                        settings.setupDone = true
                        Commute.homeAndWork(cities)?.let { (home, work) -> vm.createCommuteRoutes(home, work, mode, morning, evening) }
                        showSetup = false
                        tab = Tab.OUTING
                    },
                    onSkip = {
                        AppSettings(context).setupDone = true
                        showSetup = false
                    },
                )
            }
            AnimatedVisibility(
                visible = showPlaceEditor,
                enter = slideInVertically { it },
                exit = slideOutVertically { it },
            ) {
                PlaceEditorScreen(
                    existing = editingPlace,
                    onSearch = vm::searchAddress,
                    onUseCurrentLocation = vm::currentAddress,
                    onSave = { label, result ->
                        val index = vm.saveAddressPlace(editingPlace?.id, label, result)
                        showPlaceEditor = false
                        placePresetLabel = null
                        showList = false
                        scope.launch { pagerState.scrollToPage(index) }
                    },
                    onClose = {
                        showPlaceEditor = false
                        placePresetLabel = null
                    },
                    presetLabel = placePresetLabel,
                )
            }
        }
        BackHandler(enabled = showList) {
            vm.clearSearch()
            showList = false
        }
        BackHandler(enabled = detail != null) { detail = null }
        BackHandler(enabled = typhoonCityId != null) { typhoonCityId = null }
        BackHandler(enabled = showSettings) { showSettings = false }
        BackHandler(enabled = showPlaceEditor) { showPlaceEditor = false }
        BackHandler(enabled = routeRequest != null) { routeRequest = null }
        BackHandler(enabled = openDayDate != null) { openDayDate = null }
        BackHandler(enabled = openJourneyId != null) { openJourneyId = null }
        BackHandler(enabled = showGarage) { showGarage = false }
        BackHandler(enabled = showDeletedJourneys) { showDeletedJourneys = false }
        BackHandler(enabled = showRide) { showRide = false }
        BackHandler(enabled = showSetup && !showPlaceEditor) { showSetup = false }
    }
}

private enum class Tab(val label: String) { WEATHER("天氣"), OUTING("出門"), FOOTPRINTS("足跡") }

/** 底部分頁：天氣、出門、足跡。 */
@Composable
private fun TabBar(selected: Tab, onSelect: (Tab) -> Unit, modifier: Modifier = Modifier) {
    // 浮在畫面上的玻璃分頁列；選中的分頁圖示加淺藍底，不只靠顏色區分
    Row(
        modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 12.dp, end = 12.dp, bottom = 8.dp)
            // 分頁列幾乎不透明：底下捲過去的預報文字不會透出來和分頁名稱疊在一起
            .clip(RoundedCornerShape(24.dp))
            .background(Palette.TabBar, RoundedCornerShape(24.dp))
            .border(1.dp, Palette.GlassBorder, RoundedCornerShape(24.dp))
            .height(64.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Tab.entries.forEach { t ->
            val on = t == selected
            val color = if (on) Palette.Primary else Palette.Ink2
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .selectable(selected = on, role = Role.Tab, onClick = { onSelect(t) }),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (on) Palette.PrimarySoft else Color.Transparent)
                        .padding(horizontal = 18.dp, vertical = 3.dp),
                ) {
                    when (t) {
                        Tab.WEATHER -> WeatherTabIcon(color, Modifier.size(22.dp))
                        Tab.OUTING -> RouteIcon(color, Modifier.size(22.dp))
                        Tab.FOOTPRINTS -> FootprintsIcon(color, Modifier.size(22.dp))
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(t.label, color = color, fontSize = 12.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

/** 天氣分頁：太陽與雲。 */
@Composable
private fun WeatherTabIcon(color: Color, modifier: Modifier) {
    androidx.compose.foundation.Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.8.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
        drawCircle(color, radius = w * 0.16f, center = androidx.compose.ui.geometry.Offset(w * 0.36f, h * 0.36f), style = stroke)
        val cloud = androidx.compose.ui.graphics.Path().apply {
            moveTo(w * 0.36f, h * 0.84f)
            lineTo(w * 0.74f, h * 0.84f)
            cubicTo(w * 0.98f, h * 0.84f, w * 0.98f, h * 0.52f, w * 0.74f, h * 0.54f)
            cubicTo(w * 0.68f, h * 0.36f, w * 0.42f, h * 0.38f, w * 0.38f, h * 0.58f)
            cubicTo(w * 0.2f, h * 0.58f, w * 0.2f, h * 0.84f, w * 0.36f, h * 0.84f)
            close()
        }
        drawPath(cloud, color, style = stroke)
    }
}

/** 出門分頁：起點、彎曲路線與終點。 */
@Composable
private fun RouteIcon(color: Color, modifier: Modifier = Modifier.size(22.dp)) {
    androidx.compose.foundation.Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = 2.dp.toPx()
        val path = androidx.compose.ui.graphics.Path().apply {
            moveTo(w * 0.2f, h * 0.82f)
            cubicTo(w * 0.2f, h * 0.45f, w * 0.8f, h * 0.6f, w * 0.8f, h * 0.22f)
        }
        drawPath(
            path,
            color,
            style = androidx.compose.ui.graphics.drawscope.Stroke(
                width = stroke,
                cap = androidx.compose.ui.graphics.StrokeCap.Round,
                pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(stroke * 1.6f, stroke * 1.4f)),
            ),
        )
        drawCircle(color, radius = w * 0.12f, center = androidx.compose.ui.geometry.Offset(w * 0.2f, h * 0.82f))
        drawCircle(color, radius = w * 0.14f, center = androidx.compose.ui.geometry.Offset(w * 0.8f, h * 0.2f), style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
    }
}

/** 足跡分頁：地圖圖釘。 */
@Composable
private fun FootprintsIcon(color: Color, modifier: Modifier) {
    androidx.compose.foundation.Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.8.dp.toPx(), join = androidx.compose.ui.graphics.StrokeJoin.Round)
        val pin = androidx.compose.ui.graphics.Path().apply {
            moveTo(w * 0.5f, h * 0.92f)
            cubicTo(w * 0.28f, h * 0.66f, w * 0.18f, h * 0.52f, w * 0.18f, h * 0.38f)
            cubicTo(w * 0.18f, h * 0.2f, w * 0.32f, h * 0.06f, w * 0.5f, h * 0.06f)
            cubicTo(w * 0.68f, h * 0.06f, w * 0.82f, h * 0.2f, w * 0.82f, h * 0.38f)
            cubicTo(w * 0.82f, h * 0.52f, w * 0.72f, h * 0.66f, w * 0.5f, h * 0.92f)
            close()
        }
        drawPath(pin, color, style = stroke)
        drawCircle(color, radius = w * 0.1f, center = androidx.compose.ui.geometry.Offset(w * 0.5f, h * 0.38f))
    }
}

/** 例：已加入 5 張照片，其中 1 張沒有拍攝時間或不在這趟騎乘期間，可以點照片手動放到路線上 */
internal fun photosAddedMessage(picked: Int, added: Int, unplaced: Int): String = buildString {
    append(if (added == 0) "照片無法讀取" else "已加入 $added 張照片")
    if (unplaced > 0) append("，其中 $unplaced 張沒有拍攝時間或不在這趟騎乘期間，可以點照片手動放到路線上")
    if (added in 1 until picked) append("；${picked - added} 張無法讀取")
}

/** 匯入 GPX 後的提示 */
internal fun gpxImportMessage(result: JourneyStore.GpxImport): String = when (result) {
    is JourneyStore.GpxImport.Imported -> "已匯入「${result.journey.title}」"
    is JourneyStore.GpxImport.Duplicate -> "足跡裡已經有這一趟"
    JourneyStore.GpxImport.NoTime -> "這個 GPX 沒有時間，看起來是規劃的路線，不是騎過的紀錄"
    JourneyStore.GpxImport.TooShort -> "這段紀錄太短（少於 0.5 公里或 3 分鐘），沒有匯入"
    JourneyStore.GpxImport.Invalid -> "讀不到軌跡，請確認是 GPX 檔"
}

/** 匯出的檔名，例：一路晴_20261021_中和區-內湖區 */
internal fun gpxFileName(j: Journey, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String {
    val d = java.time.Instant.ofEpochMilli(j.startTime).atZone(zone)
    val title = j.title.replace(" → ", "-").replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_").take(40)
    return "一路晴_%04d%02d%02d_%s".format(java.util.Locale.US, d.year, d.monthValue, d.dayOfMonth, title)
}

