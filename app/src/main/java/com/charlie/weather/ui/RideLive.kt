package com.charlie.weather.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.charlie.weather.data.AheadItem
import com.charlie.weather.data.AheadKind
import com.charlie.weather.data.City
import com.charlie.weather.data.NavStops
import com.charlie.weather.data.NextStop
import com.charlie.weather.data.RideMarker
import com.charlie.weather.data.StopPreview
import com.charlie.weather.data.Geo
import com.charlie.weather.data.GpsSignal
import com.charlie.weather.data.LatLon
import com.charlie.weather.data.LiveRide
import com.charlie.weather.data.NavGuide
import com.charlie.weather.data.NavInstruction
import com.charlie.weather.data.NowWeather
import com.charlie.weather.data.RainNowcast
import com.charlie.weather.data.RideAhead
import com.charlie.weather.data.SunClock
import com.charlie.weather.data.TurnKind
import com.charlie.weather.ui.theme.Palette
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

private fun liveLabel(live: LiveRide) = when {
    live.paused -> "已暫停"
    live.recordOnly -> "記錄足跡"
    live.routeName != null -> "導航中"
    else -> "行車提醒"
}

/** 例：1:05:09、12:30 */
internal fun clockLabel(ms: Long): String {
    val seconds = ms / 1000
    return if (seconds >= 3600) {
        "%d:%02d:%02d".format(Locale.US, seconds / 3600, seconds / 60 % 60, seconds % 60)
    } else {
        "%d:%02d".format(Locale.US, seconds / 60, seconds % 60)
    }
}

/** 每秒更新的現在時間（記錄中的時間走秒、時速與 GPS 訊號過時判斷用） */
@Composable
private fun rememberNow(ticking: Boolean, clock: () -> Long): Long {
    val now by produceState(clock(), ticking) {
        while (ticking) {
            value = clock()
            delay(1000)
        }
    }
    return now
}

/**
 * 進行中橫條：騎乘中或行車提醒時固定在分頁列上方，三個分頁都看得到。
 * 點橫條打開騎乘中畫面；右邊直接結束。
 */
@Composable
fun LiveBar(live: LiveRide, onOpen: () -> Unit, onStop: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Palette.LiveSoft.copy(alpha = 0.92f))
            .border(1.dp, Palette.Live.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClickLabel = "打開騎乘中畫面", onClick = onOpen)
            .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(if (live.paused) Palette.Warn else Palette.Live))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                when {
                    live.recordOnly || live.paused -> liveLabel(live) + live.recordedKm?.let { " · %.1f 公里".format(Locale.US, it) }.orEmpty()
                    live.routeName != null -> "導航中 · ${live.camera ?: live.title}"
                    else -> live.camera ?: live.title
                },
                color = Palette.LiveInk,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                live.routeName ?: if (live.recordOnly && !live.paused) "關掉螢幕也會繼續記錄" else live.detail.lineSequence().first(),
                color = Palette.LiveInk.copy(alpha = 0.8f),
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            "結束",
            color = Palette.LiveInk,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(Color.White.copy(alpha = 0.7f))
                .clickable(role = Role.Button, onClick = onStop)
                .padding(horizontal = 14.dp, vertical = 8.dp),
        )
    }
}


/** 騎乘畫面要不要用深色：所在位置日落後到日出前（還沒有位置時用路線起點，再沒有用台北） */
fun rideIsNight(live: LiveRide, now: Long): Boolean {
    val where = live.position ?: live.navPath?.firstOrNull() ?: LatLon(25.04, 121.56)
    return SunClock.isNight(where, Instant.ofEpochMilli(now))
}

/** 騎乘畫面的顏色：白天淺色毛玻璃、晚上深色 */
private class RideColors(val dark: Boolean) {
    // 不透明：半透明底加陰影會在卡片裡透出一塊深色方框
    val glass = if (dark) Color(0xFF1C1C1E) else Color(0xFFFFFFFF)
    val ink = if (dark) Color(0xFFF1F5F9) else Palette.Ink
    val ink2 = if (dark) Color(0xFFCBD5E1) else Palette.Ink2
    val card = if (dark) Color(0xFF0C4A6E) else Palette.Primary
    val thenRow = if (dark) Color(0xFF111827) else Color.White
    val mapPlaceholder = if (dark) Color(0xFF111827) else Color(0xFFE8EEF4)
    val puck = if (dark) Color(0xFF0284C7) else Palette.Primary
    val softButton = if (dark) Color(0xFF2C2C2E) else Color(0xFFF1F5F9)
    val danger = if (dark) Color(0xFF7F1D1D) else Palette.DangerSoft
    val dangerInk = if (dark) Color(0xFFFECACA) else Palette.DangerInk
}

/**
 * 騎乘中畫面（地圖版）：整個畫面是地圖，跟著目前位置與行進方向轉。
 * 有目的地時上方是轉彎卡（轉彎方向、距離、路名、接著的轉彎、目前時速）；
 * 測速照相接近時轉彎卡下面多一條橘色提醒，畫面四邊有橘色流光。
 * 底部一條小欄（抵達時間、剩幾分鐘、剩幾公里；沒有目的地時是騎乘時間、里程、爬升），
 * 點一下展開暫停、結束、路線總覽、收起。
 */
@Composable
fun RideScreen(
    live: LiveRide,
    /** 可以回報移動式測速時才顯示按鈕 */
    onReportCamera: (() -> Unit)?,
    onStop: () -> Unit,
    onClose: () -> Unit,
    keepScreenOn: Boolean = false,
    /** 記錄足跡時才有：暫停與繼續 */
    onPause: (() -> Unit)? = null,
    onResume: (() -> Unit)? = null,
    /** 開關語音提示 */
    onVoice: (Boolean) -> Unit = {},
    clock: () -> Long = System::currentTimeMillis,
    /** 截圖測試裡沒有地圖引擎，只畫底色 */
    showMap: Boolean = true,
    /** 導航中加停靠點／換目的地的搜尋畫面（選到地點呼叫 onPick）；null 時不顯示「停靠」按鈕 */
    stopSearch: (@Composable (onPick: (City) -> Unit, onClose: () -> Unit) -> Unit)? = null,
    /** 預覽加上停靠點（false）或改成新的終點（true）後的路線 */
    onPreviewStop: suspend (City, Boolean) -> Result<StopPreview> = { _, _ -> Result.failure(IllegalStateException()) },
    onApplyStop: (StopPreview) -> Unit = {},
    /** 停靠點提示的「現在繼續」 */
    onContinueStop: () -> Unit = {},
) {
    // 時速與 GPS 訊號要隨時判斷是否過時，所以沒在記錄足跡時也每秒更新
    val now = rememberNow(!live.paused, clock)
    val view = LocalView.current
    DisposableEffect(keepScreenOn) {
        view.keepScreenOn = keepScreenOn
        onDispose { view.keepScreenOn = false }
    }
    val night = remember(now / 60_000, live.position == null) { rideIsNight(live, now) }
    val colors = remember(night) { RideColors(night) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var overview by rememberSaveable { mutableStateOf(false) }
    // 拖過地圖：不再跟著目前位置，直到按「回到目前位置」
    var free by rememberSaveable { mutableStateOf(false) }
    val density = LocalDensity.current
    val puckFraction = 0.66f
    var rainScreen by remember { mutableStateOf(emptyList<Offset>()) }
    val pathLength = remember(live.navPath) { live.navPath?.let(Geo::lengthM) ?: 0.0 }
    // 走過的部分改灰色；離路線太遠時不知道走到哪，不畫
    val passedM = live.nav?.takeIf { it.offRouteM <= NavGuide.OFF_ROUTE_M }?.let { pathLength - it.remainingM } ?: 0.0
    // 底部卡片的實際高度（字體大小、說明有幾行都會變），地圖標示放在它上面
    var bottomCards by remember { mutableStateOf(0) }
    // 加停靠點：搜尋中 → 預覽新路線 → 加入
    var picking by remember { mutableStateOf(false) }
    var pendingPlace by remember { mutableStateOf<City?>(null) }
    var asDestination by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<StopPreview?>(null) }
    var previewError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pendingPlace, asDestination) {
        val place = pendingPlace ?: return@LaunchedEffect
        preview = null
        previewError = null
        onPreviewStop(place, asDestination)
            .onSuccess { preview = it }
            .onFailure { previewError = it.message ?: "查不到路線，請稍後再試" }
    }
    val previewing = pendingPlace != null
    // 返回鍵先關掉搜尋或預覽，不要直接離開導航畫面
    BackHandler(enabled = picking) { picking = false }
    BackHandler(enabled = previewing && !picking) { pendingPlace = null }
    LaunchedEffect(live.rainSpots.isEmpty()) { if (live.rainSpots.isEmpty()) rainScreen = emptyList() }
    // 看雨區：拉遠到附近（有路線時是整條路線），再按一次回來；有雷達資料才有
    val onRainView: (() -> Unit)? = if (live.radar == null || live.position == null) null else ({
        overview = free || !overview
        free = false
    })
    BoxWithConstraints(Modifier.fillMaxSize().background(colors.mapPlaceholder)) {
        // 手機橫放：高度放不下上下兩疊卡片，改成左邊一欄放轉彎、沿路前方與底部欄，右邊留給地圖
        val wide = maxWidth > maxHeight && maxHeight < 600.dp
        val panel = if (wide) minOf(maxWidth * 0.48f, 400.dp) else 0.dp
        val screenWidth = maxWidth
        if (showMap) {
            RideMap(
                position = live.position,
                bearing = live.bearing,
                route = preview?.path ?: live.navPath,
                dark = night,
                overview = overview || previewing,
                following = !free,
                onUserMove = { free = true },
                puckFraction = puckFraction,
                topInsetPx = with(density) { (if (wide) 90.dp else 260.dp).roundToPx() },
                bottomInsetPx = with(density) { (if (wide) 80.dp else 170.dp).roundToPx() },
                modifier = Modifier.fillMaxSize(),
                rainSpots = live.rainSpots,
                rainLines = live.rainLines,
                onRainScreen = { rainScreen = it },
                traffic = live.traffic,
                passedM = if (previewing) 0.0 else passedM,
                markers = preview?.let { p ->
                    live.markers.filter { it.kind != AheadKind.STOP } +
                        p.via.mapIndexed { i, c -> RideMarker(AheadKind.STOP, LatLon(c.latitude, c.longitude), "${i + 1} ${c.displayName}") } +
                        listOfNotNull(p.to.takeIf { p.asDestination }?.let { RideMarker(AheadKind.ARRIVE, LatLon(it.latitude, it.longitude), "終點 ${it.displayName}") })
                } ?: live.markers,
                radar = live.radar,
                bottomCardsPx = bottomCards,
                leftInsetPx = with(density) { panel.roundToPx() },
            )
        }
        if (live.position != null && !overview && !free && !previewing) {
            Puck(colors, Modifier.align(BiasAlignment(panel / (screenWidth - PUCK), puckFraction * 2 - 1)))
        }
        // 雨絲：前方預報會下雨的地方（跟著地圖），加上目前位置正在下雨時的位置附近
        val wetHere = live.weather?.wet == true && live.position != null && !overview && !free
        if (wetHere || rainScreen.isNotEmpty()) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val here = Offset((constraints.maxWidth + with(density) { panel.toPx() }) / 2f, constraints.maxHeight * puckFraction)
                Precipitation(
                    snow = live.weather?.weatherCode?.let(WeatherCodes::isSnow) == true,
                    centers = rainScreen + listOfNotNull(here.takeIf { wetHere }),
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        if (live.camera != null) CameraGlow(Modifier.fillMaxSize())

        val nav = live.nav
        val ahead: @Composable (Modifier) -> Unit = { modifier ->
            val rain = live.nearbyRain.takeIf { nav == null }
            when {
                live.ahead.isNotEmpty() -> AheadList(withStop(RideAhead.withNavArrival(live.ahead, nav, java.time.LocalDateTime.now()), live), colors, modifier)
                nav != null -> AheadCard("沿路前方", live.title, live.detail, colors, modifier)
                else -> AheadCard(
                    label = if (live.routeName != null) "沿路前方" else if (rain != null) "${liveLabel(live)}中 · 附近的雨" else liveLabel(live),
                    title = rain?.title ?: live.title,
                    detail = rain?.detail ?: live.navNote?.let { "$it\n${live.detail}" } ?: live.detail,
                    colors = colors,
                    modifier = modifier,
                )
            }
        }
        // 時速（有轉彎卡時在卡片裡）、天氣、語音
        val chips: @Composable () -> Unit = {
            if (nav == null) SpeedChip(live.speedKmh(now), live.cameraLimit.takeIf { live.camera != null }, colors)
            live.weather?.let { WeatherChip(it, night, colors, onRainView) }
            live.voice?.let { VoiceButton(it, colors) { onVoice(!it) } }
            if (stopSearch != null && live.navPath != null && live.routeName != null) StopButton(colors) { picking = true }
        }
        val turn: @Composable () -> Unit = {
            val stop = live.nextStop
            if (stop?.arrived == true) {
                ArrivedStopCard(stop, live.stopsLeft, live.destination, onContinueStop)
            } else {
                nav?.let { TurnCard(it, live.speedKmh(now), live.camera, live.cameraLimit, live.navNote, colors) }
                stop?.let { NextStopStrip(it, colors) }
            }
        }
        val cameraStrip: @Composable () -> Unit = {
            if (nav == null) live.camera?.let { CameraStrip(it, Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))) }
        }
        // 圖例、路況說明、GPS 與按鈕
        val controls: @Composable () -> Unit = {
            if (live.radar != null && (overview || free)) RadarLegend(colors)
            live.trafficNote?.let { TrafficNote(it, colors) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                live.gps(now)?.let { GpsChip(it, colors) }
                Spacer(Modifier.weight(1f))
                if (free || overview) {
                    RecenterButton(colors) {
                        free = false
                        overview = false
                    }
                    Spacer(Modifier.width(10.dp))
                }
                if (!live.paused) onReportCamera?.let { ReportButton(it) }
            }
        }
        val bar: @Composable () -> Unit = {
            BottomBar(
                live = live,
                now = now,
                colors = colors,
                expanded = expanded,
                onToggle = { expanded = !expanded },
                onPause = if (live.startedAt != null) (if (live.paused) onResume else onPause) else null,
                onStop = onStop,
                onOverview = if ((live.navPath?.size ?: 0) < 2) onRainView else ({
                    overview = !overview
                    free = false
                }),
                overviewLabel = if ((live.navPath?.size ?: 0) >= 2) "路線總覽" else "看附近雨區",
                overview = overview,
                onClose = onClose,
            )
        }

        if (wide) {
            Row(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 12.dp, vertical = 8.dp)) {
                Column(Modifier.width(panel - 12.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    // 放不下時可以捲動，底部欄永遠看得到
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        turn()
                        cameraStrip()
                        ahead(Modifier.fillMaxWidth())
                    }
                    bar()
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(10.dp)) { chips() }
                    Spacer(Modifier.weight(1f))
                    Column(Modifier.fillMaxWidth().onSizeChanged { bottomCards = it.height }, verticalArrangement = Arrangement.spacedBy(10.dp)) { controls() }
                }
            }
        } else {
            Column(
                Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                turn()
                Row(verticalAlignment = Alignment.Top) {
                    ahead(Modifier.weight(1f))
                    Spacer(Modifier.width(10.dp))
                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(10.dp)) { chips() }
                }
                cameraStrip()
            }
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { bottomCards = it.height }
                    .navigationBarsPadding().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (!previewing) {
                    controls()
                    bar()
                }
            }
        }
        pendingPlace?.let { place ->
            StopPreviewSheet(
                place = place,
                preview = preview,
                error = previewError,
                asDestination = asDestination,
                colors = colors,
                onDestination = { asDestination = it },
                onCancel = { pendingPlace = null },
                onConfirm = { p ->
                    onApplyStop(p)
                    pendingPlace = null
                },
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
                    .then(if (wide) Modifier.padding(start = panel) else Modifier),
            )
        }
        if (picking && stopSearch != null) {
            Box(Modifier.fillMaxSize()) {
                stopSearch(
                    { city ->
                        picking = false
                        asDestination = false
                        pendingPlace = city
                    },
                    { picking = false },
                )
            }
        }
    }
}

/** 下一個停靠點放進「沿路前方」清單（照距離排，抵達在最後） */
private fun withStop(items: List<AheadItem>, live: LiveRide): List<AheadItem> {
    val stop = live.nextStop ?: return items
    val km = (stop.distanceM ?: return items) / 1000
    val item = AheadItem(AheadKind.STOP, km, "停靠 ${stop.name}", position = stop.position)
    return (items + item).sortedBy { if (it.kind == AheadKind.ARRIVE) Double.MAX_VALUE else it.km }
}

/** 目前位置標記的大小 */
private val PUCK = 46.dp

/** 目前位置：地圖是行進方向朝上，箭頭固定朝上 */
@Composable
private fun Puck(colors: RideColors, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(PUCK)
            .shadow(6.dp, CircleShape)
            .clip(CircleShape)
            .background(Color.White)
            .padding(4.dp)
            .clip(CircleShape)
            .background(colors.puck)
            .semantics { contentDescription = "目前位置" },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(20.dp)) {
            val p = Path().apply {
                moveTo(size.width / 2, 0f)
                lineTo(size.width, size.height)
                lineTo(size.width / 2, size.height * 0.72f)
                lineTo(0f, size.height)
                close()
            }
            drawPath(p, Color.White)
        }
    }
}

@Composable
private fun TurnCard(nav: NavInstruction, speed: Int?, camera: String?, limit: Int?, note: String?, colors: RideColors) {
    Column(Modifier.fillMaxWidth().shadow(8.dp, RoundedCornerShape(22.dp)).clip(RoundedCornerShape(22.dp)).background(colors.card)) {
        Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                TurnArrow(nav.kind, Color.White, Modifier.size(48.dp))
                val (value, unit) = NavGuide.shortDistance(nav.distanceM)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(value, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Black, maxLines = 1, softWrap = false)
                    Text(" $unit", color = Color.White, fontSize = 13.sp, maxLines = 1, softWrap = false, modifier = Modifier.padding(bottom = 4.dp))
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(nav.primary, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Black, lineHeight = 29.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                nav.toward?.let { Text(it, color = Color.White.copy(alpha = 0.85f), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            Spacer(Modifier.width(10.dp))
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                BasicText(
                    speed?.toString() ?: "–",
                    style = TextStyle(color = Color.White, fontWeight = FontWeight.Black, fontSize = 34.sp),
                    maxLines = 1,
                )
                Text("公里/時", color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp)
            }
            if (camera != null && limit != null) {
                Spacer(Modifier.width(10.dp))
                LimitSign(limit)
            }
        }
        val thenText = note ?: nav.then
        if (thenText != null) {
            Row(
                Modifier.fillMaxWidth().background(colors.thenRow).padding(horizontal = 16.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(if (note != null) "" else "接著", color = colors.ink2, fontSize = 13.sp)
                if (note == null) {
                    nav.thenKind?.let {
                        Spacer(Modifier.width(8.dp))
                        TurnArrow(it, colors.ink, Modifier.size(18.dp))
                    }
                    Spacer(Modifier.width(8.dp))
                }
                Text(thenText, color = colors.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        camera?.let { CameraStrip(it, Modifier.fillMaxWidth()) }
    }
}

/** 語音開關：喇叭有聲波是開著，打叉是靜音 */
@Composable
private fun VoiceButton(on: Boolean, colors: RideColors, onClick: () -> Unit) {
    val ink = if (on) colors.ink else colors.ink2
    Box(
        Modifier.size(52.dp).shadow(4.dp, CircleShape).clip(CircleShape).background(colors.glass)
            .clickable(role = Role.Button, onClickLabel = if (on) "靜音" else "開啟語音", onClick = onClick)
            .semantics { contentDescription = if (on) "語音提示開著" else "語音提示已靜音" },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(26.dp)) {
            val w = size.width
            val h = size.height
            val speaker = Path().apply {
                moveTo(w * 0.08f, h * 0.36f)
                lineTo(w * 0.26f, h * 0.36f)
                lineTo(w * 0.5f, h * 0.14f)
                lineTo(w * 0.5f, h * 0.86f)
                lineTo(w * 0.26f, h * 0.64f)
                lineTo(w * 0.08f, h * 0.64f)
                close()
            }
            drawPath(speaker, ink)
            val stroke = Stroke(width = w * 0.09f, cap = StrokeCap.Round)
            if (on) {
                listOf(0.16f, 0.34f).forEach { r ->
                    drawArc(ink, -45f, 90f, false, topLeft = Offset(w * (0.54f - r), h * (0.5f - r)), size = Size(w * r * 2, h * r * 2), style = stroke)
                }
            } else {
                drawLine(ink, Offset(w * 0.64f, h * 0.38f), Offset(w * 0.9f, h * 0.64f), strokeWidth = w * 0.09f, cap = StrokeCap.Round)
                drawLine(ink, Offset(w * 0.9f, h * 0.38f), Offset(w * 0.64f, h * 0.64f), strokeWidth = w * 0.09f, cap = StrokeCap.Round)
            }
        }
    }
}

/** 測速照相提醒：橘底深色字（對比 6:1 以上，大太陽下也看得清楚） */
@Composable
private fun CameraStrip(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier.background(Palette.Camera).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CameraIcon(Palette.Ink, Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text(text.removePrefix("📷").trim(), color = Palette.Ink, fontSize = 17.sp, fontWeight = FontWeight.Black, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun CameraIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.11f, join = StrokeJoin.Round)
        drawRoundRect(color, topLeft = Offset(w * 0.06f, h * 0.28f), size = Size(w * 0.88f, h * 0.6f), cornerRadius = CornerRadius(w * 0.12f), style = stroke)
        drawLine(color, Offset(w * 0.34f, h * 0.2f), Offset(w * 0.66f, h * 0.2f), strokeWidth = w * 0.11f, cap = StrokeCap.Round)
        drawCircle(color, radius = w * 0.17f, center = Offset(w / 2, h * 0.58f), style = stroke)
    }
}

/**
 * 轉彎箭頭：直走、稍向、轉、急轉依角度畫；迴轉畫成 U 形；抵達畫圓點；圓環畫圈加箭頭。
 */
@Composable
private fun TurnArrow(kind: TurnKind, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.semantics { contentDescription = NavGuide.verb(kind) }) {
        val w = size.width
        val h = size.height
        val stroke = w * 0.13f
        fun head(tip: Offset, angleDeg: Float) {
            val a = Math.toRadians(angleDeg.toDouble())
            val len = w * 0.26f
            val back = Offset(tip.x - (len * kotlin.math.sin(a)).toFloat(), tip.y + (len * kotlin.math.cos(a)).toFloat())
            val px = (len * 0.62f * kotlin.math.cos(a)).toFloat()
            val py = (len * 0.62f * kotlin.math.sin(a)).toFloat()
            drawPath(
                Path().apply {
                    moveTo(tip.x, tip.y)
                    lineTo(back.x + px, back.y + py)
                    lineTo(back.x - px, back.y - py)
                    close()
                },
                color,
            )
        }
        when (kind) {
            TurnKind.ARRIVE -> {
                drawCircle(color, radius = w * 0.3f, center = Offset(w / 2, h * 0.42f), style = Stroke(stroke))
                drawCircle(color, radius = w * 0.1f, center = Offset(w / 2, h * 0.42f))
                drawLine(color, Offset(w / 2, h * 0.72f), Offset(w / 2, h * 0.95f), strokeWidth = stroke, cap = StrokeCap.Round)
            }
            TurnKind.UTURN -> {
                val path = Path().apply {
                    moveTo(w * 0.68f, h * 0.95f)
                    lineTo(w * 0.68f, h * 0.42f)
                    cubicTo(w * 0.68f, h * 0.08f, w * 0.28f, h * 0.08f, w * 0.28f, h * 0.42f)
                    lineTo(w * 0.28f, h * 0.62f)
                }
                drawPath(path, color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
                head(Offset(w * 0.28f, h * 0.82f), 180f)
            }
            TurnKind.ROUNDABOUT -> {
                drawCircle(color, radius = w * 0.2f, center = Offset(w / 2, h * 0.5f), style = Stroke(stroke))
                drawLine(color, Offset(w / 2, h * 0.95f), Offset(w / 2, h * 0.7f), strokeWidth = stroke, cap = StrokeCap.Round)
                drawLine(color, Offset(w * 0.64f, h * 0.36f), Offset(w * 0.78f, h * 0.22f), strokeWidth = stroke, cap = StrokeCap.Round)
                head(Offset(w * 0.9f, h * 0.1f), 45f)
            }
            else -> {
                val angle = when (kind) {
                    TurnKind.SLIGHT_RIGHT, TurnKind.KEEP_RIGHT, TurnKind.MERGE -> 45f
                    TurnKind.RIGHT -> 90f
                    TurnKind.SHARP_RIGHT -> 135f
                    TurnKind.SLIGHT_LEFT, TurnKind.KEEP_LEFT -> -45f
                    TurnKind.LEFT -> -90f
                    TurnKind.SHARP_LEFT -> -135f
                    else -> 0f
                }
                val corner = Offset(w / 2, if (angle == 0f) h * 0.3f else h * 0.5f)
                drawLine(color, Offset(w / 2, h * 0.95f), corner, strokeWidth = stroke, cap = StrokeCap.Round)
                val a = Math.toRadians(angle.toDouble())
                val len = if (angle == 0f) 0f else w * 0.26f
                val end = Offset(corner.x + (len * kotlin.math.sin(a)).toFloat(), corner.y - (len * kotlin.math.cos(a)).toFloat())
                if (len > 0f) drawLine(color, corner, end, strokeWidth = stroke, cap = StrokeCap.Round)
                val tipLen = w * 0.2f
                val tip = Offset(end.x + (tipLen * kotlin.math.sin(a)).toFloat(), end.y - (tipLen * kotlin.math.cos(a)).toFloat())
                head(tip, angle)
            }
        }
    }
}

@Composable
private fun AheadCard(label: String, title: String, detail: String, colors: RideColors, modifier: Modifier = Modifier) {
    Column(modifier.shadow(4.dp, RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp)).background(colors.glass).padding(horizontal = 14.dp, vertical = 10.dp)) {
        Text(label, color = colors.ink2, fontSize = 12.sp)
        Text(title, color = colors.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (detail.isNotBlank()) Text(detail, color = colors.ink2, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

/** 目前位置的天氣：溫度與天氣圖示；下雨時改成藍底「下雨中」加雨量 */
@Composable
private fun WeatherChip(weather: NowWeather, night: Boolean, colors: RideColors, onClick: (() -> Unit)? = null) {
    val wet = weather.wet
    val snow = weather.weatherCode?.let(WeatherCodes::isSnow) == true
    val background = if (wet) Palette.Primary else colors.glass
    val ink = if (wet) Color.White else colors.ink
    val ink2 = if (wet) Color.White.copy(alpha = 0.85f) else colors.ink2
    val label = when {
        wet && snow -> "下雪中"
        wet -> "下雨中"
        // 和地圖一致：有上色但還不到「下雨」的門檻
        !snow && (weather.rainMm ?: 0.0) >= RainNowcast.DRAWN_MM -> "毛毛雨"
        else -> weather.weatherCode?.let(WeatherCodes::description) ?: "目前天氣"
    }
    val temp = weather.temperature?.deg()
    val mm = weather.rainMm?.takeIf { wet && it > 0 }?.let { "%.1f mm".format(Locale.US, it) }
    Row(
        Modifier.shadow(4.dp, RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp)).background(background)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClickLabel = "看雨區", onClick = onClick) else Modifier)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .semantics { contentDescription = listOfNotNull("目前天氣", label, temp, mm).joinToString("，") },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        weather.weatherCode?.let { WeatherIcon(it, isDay = !night, size = 26.dp, cloudColor = if (wet) Color.White else Palette.Ink3) }
        Spacer(Modifier.width(8.dp))
        Column {
            Text(listOfNotNull(temp, label).joinToString(" "), color = ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            mm?.let { Text("每小時 $it", color = ink2, fontSize = 12.sp, maxLines = 1) }
            if (onClick != null) Text("看雨區 ›", color = ink, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}

/**
 * 雨絲／雪花：畫在每個 [centers]（畫面座標）附近，中間濃、往外淡，不整片下。
 * 用在目前位置正在下雨，以及地圖上前方預報會下雨的地方。系統關掉動畫時畫成不動的一層。
 */
@Composable
private fun Precipitation(snow: Boolean, centers: List<Offset>, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val animationsOff = remember(context) {
        android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
    val transition = rememberInfiniteTransition(label = "precipitation")
    val fall by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(if (snow) 6000 else 1100, easing = LinearEasing)),
        label = "fall",
    )
    // 每一團的雨滴：相對中心的位置（-1～1）與速度
    val drops = remember(snow) {
        val random = java.util.Random(7)
        List(if (snow) 22 else 34) { Triple(random.nextFloat() * 2 - 1, random.nextFloat(), 0.6f + random.nextFloat() * 0.8f) }
    }
    val color = if (snow) Color.White else Color(0xFF1E6FB8)
    Canvas(modifier) {
        val radius = 90.dp.toPx()
        val t = if (animationsOff) 0f else fall
        centers.forEach { center ->
            if (center.x < -radius || center.y < -radius || center.x > size.width + radius || center.y > size.height + radius) return@forEach
            drops.forEach { (dx, y, speed) ->
                val px = center.x + dx * radius
                val py = center.y - radius + ((y + t * speed) % 1f) * radius * 2
                val distance = (Offset(px, py) - center).getDistance()
                val fade = (1f - distance / radius).coerceIn(0f, 1f)
                if (fade <= 0f) return@forEach
                if (snow) {
                    drawCircle(color.copy(alpha = 0.85f * fade), radius = 2.5.dp.toPx() * speed, center = Offset(px + 6.dp.toPx() * kotlin.math.sin((t + dx) * 6.28f), py))
                } else {
                    val length = 16.dp.toPx() * speed
                    drawLine(
                        color.copy(alpha = 0.6f * fade),
                        start = Offset(px, py),
                        end = Offset(px - length * 0.18f, py + length),
                        strokeWidth = 1.6.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
            }
        }
    }
}

/** 「沿路前方」清單：測速照相、壅塞、開始下雨、路面濕滑、抵達，依距離排 */
@Composable
private fun AheadList(items: List<AheadItem>, colors: RideColors, modifier: Modifier = Modifier) {
    Column(
        modifier.shadow(4.dp, RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp)).background(colors.glass)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("沿路前方", color = colors.ink2, fontSize = 12.sp)
        items.forEach { item ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(aheadColor(item.kind)))
                Spacer(Modifier.width(8.dp))
                val (number, unit) = RideAhead.distanceParts(item.km)
                Column(Modifier.width(56.dp)) {
                    Text(number, color = colors.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                    if (unit.isNotEmpty()) Text(unit, color = colors.ink2, fontSize = 11.sp, maxLines = 1)
                }
                Column(Modifier.weight(1f)) {
                    Text(item.title, color = colors.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    item.detail?.let { Text(it, color = colors.ink2, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }
        }
    }
}

private fun aheadColor(kind: AheadKind) = when (kind) {
    AheadKind.CAMERA -> Color(0xFFF59E0B)
    AheadKind.JAM -> Color(0xFFDC2626)
    AheadKind.RAIN -> Color(0xFF1E6FB8)
    AheadKind.WET_ROAD -> Color(0xFF64748B)
    AheadKind.STOP -> Color(0xFF0369A1)
    AheadKind.ARRIVE -> Color(0xFF16A34A)
}

@Composable
private fun SpeedChip(speed: Int?, limit: Int?, colors: RideColors) {
    Column(
        Modifier.shadow(4.dp, RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp)).background(colors.glass).padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(speed?.toString() ?: "–", color = colors.ink, fontSize = 34.sp, fontWeight = FontWeight.Black, lineHeight = 38.sp)
        Text("公里/時", color = colors.ink2, fontSize = 12.sp)
        limit?.let {
            Spacer(Modifier.height(6.dp))
            LimitSign(it)
        }
    }
}

/** 速限標誌：白底紅圈，測速照相接近時才出現 */
@Composable
private fun LimitSign(limit: Int) {
    Box(
        Modifier.size(44.dp).clip(CircleShape).background(Color.White).border(4.dp, Color(0xFFDC2626), CircleShape)
            .semantics(mergeDescendants = true) { contentDescription = "速限 $limit" },
        contentAlignment = Alignment.Center,
    ) {
        Text("$limit", color = Palette.Ink, fontSize = (18.dp.value / LocalDensity.current.fontScale).sp, fontWeight = FontWeight.Black, maxLines = 1, softWrap = false)
    }
}

/** 拖過地圖或看路線總覽時出現：回到跟著目前位置、行進方向朝上 */
@Composable
private fun RecenterButton(colors: RideColors, onClick: () -> Unit) {
    Text(
        "◎ 回到目前位置",
        color = colors.ink,
        fontSize = 15.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .shadow(4.dp, RoundedCornerShape(24.dp))
            .clip(RoundedCornerShape(24.dp))
            .background(colors.glass)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
    )
}

@Composable
private fun ReportButton(onClick: () -> Unit) {
    Text(
        "回報測速",
        color = Palette.Ink,
        fontSize = 16.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .shadow(4.dp, RoundedCornerShape(24.dp))
            .clip(RoundedCornerShape(24.dp))
            .background(Palette.Accent)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 13.dp),
    )
}

@Composable
private fun BottomBar(
    live: LiveRide,
    now: Long,
    colors: RideColors,
    expanded: Boolean,
    onToggle: () -> Unit,
    onPause: (() -> Unit)?,
    onStop: () -> Unit,
    onOverview: (() -> Unit)?,
    overviewLabel: String,
    overview: Boolean,
    onClose: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .shadow(6.dp, RoundedCornerShape(20.dp))
            .clip(RoundedCornerShape(20.dp))
            .background(colors.glass)
            .clickable(role = Role.Button, onClickLabel = if (expanded) "收起選單" else "打開暫停與結束", onClick = onToggle)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Box(Modifier.align(Alignment.CenterHorizontally).size(width = 36.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(colors.ink2.copy(alpha = 0.4f)))
        Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp)) {
            barCells(live, now).forEach { (value, label) ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(value, color = colors.ink, fontSize = 22.sp, fontWeight = FontWeight.Black, maxLines = 1, softWrap = false)
                    Text(label, color = colors.ink2, fontSize = 12.sp, maxLines = 1)
                }
            }
        }
        if (expanded) {
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                onPause?.let { PanelButton(if (live.paused) "繼續" else "暫停", colors.softButton, colors.ink, it, Modifier.weight(1f)) }
                PanelButton("結束", colors.danger, colors.dangerInk, onStop, Modifier.weight(1f))
            }
            Row(Modifier.padding(top = 10.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                onOverview?.let { PanelButton(if (overview) "跟著我" else overviewLabel, colors.softButton, colors.ink, it, Modifier.weight(1f)) }
                PanelButton("收起畫面", colors.softButton, colors.ink, onClose, Modifier.weight(1f))
            }
        }
    }
}

/** 底部欄的三格：有轉彎指示時是抵達時間、剩幾分鐘、剩幾公里；否則是騎乘時間、里程、爬升 */
private fun barCells(live: LiveRide, now: Long): List<Pair<String, String>> {
    val nav = live.nav
    if (nav != null) {
        val eta = Instant.ofEpochMilli(now + (nav.remainingMinutes * 60_000).toLong()).atZone(ZoneId.systemDefault())
        return listOf(
            "%02d:%02d".format(Locale.US, eta.hour, eta.minute) to "抵達",
            nav.minutesText to "分鐘",
            nav.kmText to "公里",
        )
    }
    if (live.paused) return listOf("已暫停" to clockLabel(live.movingMs(now)), "%.1f".format(Locale.US, live.recordedKm ?: 0.0) to "公里")
    return listOf(
        (if (live.startedAt != null) clockLabel(live.movingMs(now)) else "–") to "時間",
        (live.recordedKm?.let { "%.1f".format(Locale.US, it) } ?: "–") to "公里",
        (live.climbM?.let { "%.0f".format(Locale.US, it) } ?: "–") to "爬升 公尺",
    )
}

@Composable
private fun PanelButton(text: String, background: Color, color: Color, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Text(
        text,
        color = color,
        fontSize = 17.sp,
        fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center,
        modifier = modifier
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(background)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 15.dp),
    )
}

/** GPS 訊號：三格訊號＋文字；綠（良好）、黃（普通）、橘（弱）、灰（搜尋中） */
/** 地圖上雷達色塊的圖例；只在拉遠或拖動地圖時顯示 */
@Composable
private fun RadarLegend(colors: RideColors) {
    Row(
        Modifier
            .shadow(3.dp, RoundedCornerShape(12.dp))
            .clip(RoundedCornerShape(12.dp))
            .background(colors.glass)
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("未來 1 小時", color = colors.ink2, fontSize = 12.sp, maxLines = 1)
        listOf(0.5f to "小雨", 2f to "1 mm", 7f to "5 mm", 20f to "10 mm 以上").forEach { (mm, label) ->
            Spacer(Modifier.width(8.dp))
            Box(Modifier.size(12.dp).clip(RoundedCornerShape(3.dp)).background(Color(nowcastArgb(mm)).copy(alpha = 1f)))
            Spacer(Modifier.width(3.dp))
            Text(label, color = colors.ink, fontSize = 12.sp, maxLines = 1)
        }
    }
}

/** 沒有路況時的原因（小字），截圖就看得出是沒資料、查詢失敗還是額度用完 */
@Composable
private fun TrafficNote(text: String, colors: RideColors) {
    Text(
        "路況：$text",
        color = colors.ink2,
        fontSize = 12.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .shadow(3.dp, RoundedCornerShape(12.dp))
            .clip(RoundedCornerShape(12.dp))
            .background(colors.glass)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

@Composable
private fun GpsChip(signal: GpsSignal, colors: RideColors) {
    val color = when (signal) {
        GpsSignal.GOOD -> Palette.Live
        GpsSignal.FAIR -> Palette.Warn
        GpsSignal.WEAK -> Palette.Camera
        GpsSignal.SEARCHING -> colors.ink2
    }
    val bars = when (signal) {
        GpsSignal.GOOD -> 3
        GpsSignal.FAIR -> 2
        GpsSignal.WEAK -> 1
        GpsSignal.SEARCHING -> 0
    }
    Row(
        Modifier
            .shadow(3.dp, RoundedCornerShape(50))
            .clip(RoundedCornerShape(50))
            .background(colors.glass)
            .padding(horizontal = 12.dp, vertical = 7.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(width = 14.dp, height = 12.dp)) {
            val bw = size.width / 4
            for (i in 0 until 3) {
                val bh = size.height * (i + 1) / 3
                drawRoundRect(
                    if (i < bars) color else colors.ink2.copy(alpha = 0.3f),
                    topLeft = Offset(i * bw * 1.5f, size.height - bh),
                    size = Size(bw, bh),
                    cornerRadius = CornerRadius(bw / 3),
                )
            }
        }
        Spacer(Modifier.width(6.dp))
        Text(signal.label, color = colors.ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

/**
 * 測速照相接近時畫面四邊的橘色流光（像 Gemini 的邊框）：顏色沿著邊繞圈，約 1.6 秒亮暗一次。
 * 系統開了「移除動畫」時只留不動的橘色光。
 */
@Composable
private fun CameraGlow(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val animationsOff = remember(context) {
        android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
    val transition = rememberInfiniteTransition(label = "camera-glow")
    val angle by transition.animateFloat(0f, 360f, infiniteRepeatable(tween(3500, easing = LinearEasing)), label = "angle")
    val pulse by transition.animateFloat(0.75f, 0.4f, infiniteRepeatable(tween(1600), RepeatMode.Reverse), label = "pulse")
    val colors = intArrayOf(0xFFF97316.toInt(), 0xFFFDBA74.toInt(), 0xFFF59E0B.toInt(), 0xFFEA580C.toInt(), 0xFFFB923C.toInt(), 0xFFFFEDD5.toInt(), 0xFFF97316.toInt())
    Canvas(modifier) {
        val a = if (animationsOff) 0f else angle
        val alpha = if (animationsOff) 0.75f else pulse
        val shader = android.graphics.SweepGradient(size.width / 2, size.height / 2, colors, null).apply {
            setLocalMatrix(android.graphics.Matrix().apply { setRotate(a, size.width / 2, size.height / 2) })
        }
        val brush = ShaderBrush(shader)
        // 由外往內三層，越內越淡，看起來是柔和的一圈光
        listOf(20.dp to 0.3f, 12.dp to 0.55f, 5.dp to 1f).forEach { (width, strength) ->
            val px = width.toPx()
            drawRect(brush, topLeft = Offset(px / 2, px / 2), size = Size(size.width - px, size.height - px), alpha = alpha * strength, style = Stroke(px))
        }
    }
}


/** 「停靠」：導航中加停靠點或換目的地 */
@Composable
private fun StopButton(colors: RideColors, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(52.dp).shadow(4.dp, CircleShape).clip(CircleShape).background(colors.glass)
                .clickable(role = Role.Button, onClickLabel = "加停靠點或換目的地", onClick = onClick)
                .semantics { contentDescription = "加停靠點或換目的地" },
            contentAlignment = Alignment.Center,
        ) {
            val ink = if (colors.dark) Color(0xFF7DD3FC) else Palette.Primary
            Canvas(Modifier.size(26.dp)) {
                val w = size.width
                val h = size.height
                val stroke = Stroke(width = w * 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                // 地標針加一個＋
                val pin = Path().apply {
                    moveTo(w * 0.42f, h * 0.92f)
                    cubicTo(w * 0.1f, h * 0.6f, w * 0.08f, h * 0.48f, w * 0.08f, h * 0.38f)
                    cubicTo(w * 0.08f, h * 0.18f, w * 0.24f, h * 0.04f, w * 0.42f, h * 0.04f)
                    cubicTo(w * 0.6f, h * 0.04f, w * 0.76f, h * 0.18f, w * 0.76f, h * 0.38f)
                }
                drawPath(pin, ink, style = stroke)
                drawLine(ink, Offset(w * 0.78f, h * 0.6f), Offset(w * 0.78f, h * 0.96f), strokeWidth = w * 0.09f, cap = StrokeCap.Round)
                drawLine(ink, Offset(w * 0.6f, h * 0.78f), Offset(w * 0.96f, h * 0.78f), strokeWidth = w * 0.09f, cap = StrokeCap.Round)
            }
        }
        Text("停靠", color = colors.ink, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp))
    }
}

/** 轉彎卡下面一行：下一個停靠點和還有多遠 */
@Composable
private fun NextStopStrip(stop: NextStop, colors: RideColors) {
    Row(
        Modifier.fillMaxWidth().shadow(2.dp, RoundedCornerShape(14.dp)).clip(RoundedCornerShape(14.dp)).background(colors.glass)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StopNumber(stop.index + 1, Palette.Primary, Color.White)
        Spacer(Modifier.width(8.dp))
        Text("下一站 ${stop.name}", color = colors.ink, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        stop.distanceM?.let { Text(NavStops.distanceText(it), color = colors.ink2, fontSize = 14.sp) }
    }
}

@Composable
private fun StopNumber(n: Int, background: Color, ink: Color) {
    Box(Modifier.size(24.dp).clip(CircleShape).background(background), contentAlignment = Alignment.Center) {
        Text("$n", color = ink, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

/** 到了停靠點：騎離後自動導航下一站，也可以按「現在繼續」 */
@Composable
private fun ArrivedStopCard(stop: NextStop, stopsLeft: Int, destination: String?, onContinue: () -> Unit) {
    val green = Color(0xFF15803D)
    Column(
        Modifier.fillMaxWidth().shadow(4.dp, RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp)).background(green)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StopNumber(stop.index + 1, Color.White, green)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("已到 ${stop.name}", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val next = if (stopsLeft > 1) "下一站" else destination ?: "終點"
                Text("騎離後自動導航到$next", color = Color.White, fontSize = 14.sp)
            }
        }
        PanelButton("現在繼續", Color.White, green, onContinue, Modifier.fillMaxWidth())
    }
}

/** 加停靠點或換目的地前的預覽：多花幾分鐘、多騎幾公里、幾點到 */
@Composable
private fun StopPreviewSheet(
    place: City,
    preview: StopPreview?,
    error: String?,
    asDestination: Boolean,
    colors: RideColors,
    onDestination: (Boolean) -> Unit,
    onCancel: () -> Unit,
    onConfirm: (StopPreview) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)
            .shadow(6.dp, RoundedCornerShape(20.dp)).clip(RoundedCornerShape(20.dp)).background(colors.glass)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(place.displayName, color = colors.ink, fontSize = 19.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(false to "先去這裡（下一站）", true to "改成新的目的地").forEach { (dest, label) ->
                val on = dest == asDestination
                Text(
                    label,
                    color = if (on) Palette.Primary else colors.ink,
                    fontSize = 14.sp,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp))
                        .background(if (on) Color(0xFFE0F2FE) else colors.softButton)
                        .clickable(role = Role.RadioButton) { onDestination(dest) }
                        .padding(vertical = 12.dp),
                )
            }
        }
        when {
            error != null -> Text(error, color = colors.dangerInk, fontSize = 14.sp)
            preview == null -> Text("規劃路線中…", color = colors.ink2, fontSize = 14.sp)
            else -> {
                val arrival = java.time.LocalTime.now().plusSeconds((preview.totalMinutes * 60).toLong())
                val cells = if (preview.asDestination || preview.extraMinutes == null) {
                    listOf(
                        "全程" to "%.0f 分".format(java.util.Locale.US, kotlin.math.ceil(preview.totalMinutes)),
                        "距離" to "%.1f 公里".format(java.util.Locale.US, preview.totalKm),
                    )
                } else {
                    listOf(
                        "多花" to "%+.0f 分".format(java.util.Locale.US, kotlin.math.ceil(preview.extraMinutes)),
                        "多騎" to "%+.1f 公里".format(java.util.Locale.US, preview.extraKm ?: 0.0),
                    )
                } + ("抵達${preview.to.displayName}" to "%02d:%02d".format(java.util.Locale.US, arrival.hour, arrival.minute))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    cells.forEach { (label, value) ->
                        Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(colors.softButton).padding(10.dp)) {
                            Text(label, color = colors.ink2, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(value, color = colors.ink, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                }
                if (preview.via.isNotEmpty()) {
                    Text(
                        "抵達時間含每個停靠點停留 ${NavStops.DWELL_MINUTES.toInt()} 分鐘",
                        color = colors.ink2,
                        fontSize = 12.sp,
                    )
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PanelButton("取消", colors.softButton, colors.ink, onCancel, Modifier.width(96.dp))
            val ready = preview
            PanelButton(
                if (asDestination) "改去這裡" else "加入並繼續導航",
                if (ready != null) Palette.Primary else colors.softButton,
                if (ready != null) Color.White else colors.ink2,
                { ready?.let(onConfirm) },
                Modifier.weight(1f),
            )
        }
    }
}
