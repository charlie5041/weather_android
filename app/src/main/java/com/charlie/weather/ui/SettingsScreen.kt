package com.charlie.weather.ui

import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.saveable.rememberSaveable
import com.charlie.weather.ui.theme.Palette
import com.charlie.weather.ui.theme.aurora

import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.charlie.weather.data.JourneyStore
import kotlinx.coroutines.launch
import java.util.Locale
import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.charlie.weather.data.AppSettings
import com.charlie.weather.data.AutoPause
import com.charlie.weather.data.BackgroundPower
import com.charlie.weather.data.City
import com.charlie.weather.data.NotificationPreset
import com.charlie.weather.data.NotificationToggles
import com.charlie.weather.data.RideComfort
import com.charlie.weather.data.RoutePlanner
import com.charlie.weather.data.MyPlaces
import com.charlie.weather.data.SharePrivacy
import com.charlie.weather.sync.MovementDetector
import com.charlie.weather.sync.WeatherNotifier
import com.charlie.weather.sync.WeatherSyncWorker

private val SectionColor = PanelColor

/**
 * 設定分兩頁：天氣分頁的齒輪開「天氣設定」，出門與足跡分頁的齒輪開「出門設定」。
 * 兩頁讀寫同一份 AppSettings；「我的地點」與通知權限提示兩頁都有。
 */
enum class SettingsScope(val title: String) {
    WEATHER("天氣設定"),
    OUTING("出門設定"),
}

@Composable
fun SettingsScreen(
    primaryCityName: String?,
    onDataSourceChanged: () -> Unit,
    onClose: () -> Unit,
    /** 城市列表（自訂地點當分享足跡的隱私區） */
    places: List<City> = emptyList(),
    onAddPlace: () -> Unit = {},
    onEditPlace: (City) -> Unit = {},
    /** 常用路線用到、但已經不在「我的地點」的地點，可以一鍵加回 */
    missingPlaces: List<City> = emptyList(),
    onRestorePlace: (City) -> Unit = {},
    /** 重新做一次出門設定（交通方式、住家公司、上下班時間） */
    onRunSetup: () -> Unit = {},
    scope: SettingsScope = SettingsScope.WEATHER,
    /** 頁尾連到另一頁設定 */
    onSwitchScope: (SettingsScope) -> Unit = {},
) {
    val context = LocalContext.current
    val settings = remember { AppSettings(context) }
    var rain by remember { mutableStateOf(settings.rainAlerts) }
    var warnings by remember { mutableStateOf(settings.warningAlerts) }
    var morning by remember { mutableStateOf(settings.morningSummary) }
    var morningHour by remember { mutableIntStateOf(settings.morningHour) }
    var canNotify by remember { mutableStateOf(WeatherNotifier.canNotify(context)) }
    var useCwa by remember { mutableStateOf(settings.useCwa) }
    var placeAlerts by remember { mutableStateOf(settings.placeAlerts) }
    var routeReminders by remember { mutableStateOf(settings.routeReminders) }
    var rideRain by remember { mutableStateOf(settings.rideRainAlerts) }
    var rideEnd by remember { mutableStateOf(settings.rideEndNotices) }
    var routeStep by remember { mutableIntStateOf(settings.routeStepKm) }
    var speedCameras by remember { mutableStateOf(settings.speedCameras) }
    var voiceAlerts by remember { mutableStateOf(settings.voiceAlerts) }
    var recordJourneys by remember { mutableStateOf(settings.recordJourneys) }
    var keepScreenOn by remember { mutableStateOf(settings.keepScreenOnRiding) }
    var scooterKmh by remember { mutableIntStateOf(settings.scooterKmh) }
    val journeyStore = remember { JourneyStore(context) }
    val journeysVersion by JourneyStore.changed.collectAsStateWithLifecycle()
    var journeyBytes by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(journeysVersion) { journeyBytes = journeyStore.usageBytes() }
    var confirmClearJourneys by remember { mutableStateOf(false) }
    var privacyRadius by remember { mutableIntStateOf(settings.sharePrivacyRadiusM) }
    var privacyExcluded by remember { mutableStateOf(settings.sharePrivacyExcluded) }
    val coroutineScope = rememberCoroutineScope()

    var backgroundOk by remember { mutableStateOf(BackgroundPower.unrestricted(context)) }
    var autoResume by remember { mutableStateOf(settings.autoResume) }
    var autoPauseMinutes by remember { mutableIntStateOf(settings.autoPauseMinutes) }
    var showParkingCard by remember { mutableStateOf(settings.showParkingCard) }
    var activityAllowed by remember { mutableStateOf(MovementDetector.hasPermission(context)) }
    val activityLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        activityAllowed = granted
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        canNotify = WeatherNotifier.canNotify(context)
        backgroundOk = BackgroundPower.unrestricted(context)
        activityAllowed = MovementDetector.hasPermission(context)
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        canNotify = granted && WeatherNotifier.canNotify(context)
        if (!granted) openNotificationSettings(context)
    }

    Column(
        Modifier
            .fillMaxSize()
            .aurora()
            .statusBarsPadding()
            // 切換天氣／出門設定時回到最上面
            .verticalScroll(remember(scope) { ScrollState(0) })
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(scope.title, fontSize = 34.sp, fontWeight = FontWeight.Bold, color = Palette.Ink, modifier = Modifier.weight(1f))
            IconButton(onClick = onClose) {
                Icon(Icons.Filled.Close, contentDescription = "關閉", tint = Palette.Ink)
            }
        }

        if (!canNotify) {
            Section {
                Text("通知目前未開啟", color = Palette.Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    if (scope == SettingsScope.WEATHER) "開啟後才能收到降雨提醒、天氣特報與每日天氣。"
                    else "開啟後才能收到常用路線出發前的沿路天氣、騎乘中前方降雨與足跡已儲存。",
                    color = Palette.Ink2,
                    fontSize = 14.sp,
                )
                TextButton(onClick = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        openNotificationSettings(context)
                    }
                }) { Text("開啟通知", color = Palette.Primary, fontSize = 16.sp) }
            }
        }

        if (scope == SettingsScope.WEATHER) {
            SectionTitle("天氣")
            Section {
                ChoiceRow("溫度", TemperatureUnit.entries, Units.temperature, { it.label }) {
                    Units.temperature = it
                    settings.temperatureUnit = it.name
                    WeatherSyncWorker.runNow(context)
                }
                HorizontalDivider(color = Palette.Divider)
                ChoiceRow("風速", WindUnit.entries, Units.wind, { if (it == WindUnit.BEAUFORT) "蒲福風級" else it.label }) {
                    Units.wind = it
                    settings.windUnit = it.name
                }
                HorizontalDivider(color = Palette.Divider)
                ToggleRow(
                    "使用中央氣象署資料",
                    "在台灣以最近測站實測、鄉鎮預報與天氣特報取代 Open-Meteo；關閉後全部使用 Open-Meteo",
                    useCwa,
                ) {
                    useCwa = it
                    settings.useCwa = it
                    onDataSourceChanged()
                }
            }

            SectionTitle("通知")
            val preset = NotificationPreset.of(NotificationToggles(rain, warnings, morning, placeAlerts, routeReminders, rideRain, rideEnd))
            fun applyPreset(p: NotificationPreset) {
                settings.notificationToggles = p.toggles
                rain = p.toggles.rain
                warnings = p.toggles.warnings
                morning = p.toggles.morning
                placeAlerts = p.toggles.places
                routeReminders = p.toggles.routes
                rideRain = p.toggles.rideRain
                rideEnd = p.toggles.rideEnd
            }
            var notifDetail by rememberSaveable { mutableStateOf(preset == null) }
            Section {
                ChoiceRow<NotificationPreset?>("通知量", NotificationPreset.entries, preset, { it?.label.orEmpty() }) { it?.let(::applyPreset) }
                Text(
                    (preset?.description ?: "自訂：開關和任何一組都不同。") + "也包含出門設定裡的出門通知。",
                    color = Palette.Ink2,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
                HorizontalDivider(color = Palette.Divider)
                // 個別開關預設收起來，設定頁不用捲三個螢幕；選了「自訂」組合時直接展開
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.Button, onClickLabel = if (notifDetail) "收起" else "展開") { notifDetail = !notifDetail },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("個別調整", color = Palette.Ink, fontSize = 17.sp, modifier = Modifier.weight(1f))
                    Text(if (notifDetail) "收起" else "4 項", color = Palette.Ink2, fontSize = 15.sp)
                }
                if (notifDetail) {
                    HorizontalDivider(color = Palette.Divider)
                    ToggleRow("天氣特報", "中央氣象署對所在縣市發布豪雨、強風、颱風等特報時通知", warnings) {
                        warnings = it
                        settings.warningAlerts = it
                    }
                    HorizontalDivider(color = Palette.Divider)
                    ToggleRow("降雨提醒", "未來 2 小時內降雨機率達 60% 時提醒（3 小時內不重複）；常用路線 2 小時內要出發時交給出發提醒", rain) {
                        rain = it
                        settings.rainAlerts = it
                    }
                    HorizontalDivider(color = Palette.Divider)
                    ToggleRow("自訂地點提醒", "住家、公司等自訂地點也會收到降雨提醒與天氣特報", placeAlerts) {
                        placeAlerts = it
                        settings.placeAlerts = it
                    }
                    HorizontalDivider(color = Palette.Divider)
                    ToggleRow("每日早晨天氣", "每天早上推送今日溫度、降雨機率與特報摘要", morning) {
                        morning = it
                        settings.morningSummary = it
                    }
                    if (morning) {
                        HourChips(listOf(6, 7, 8, 9), morningHour) {
                            morningHour = it
                            settings.morningHour = it
                        }
                    }
                }
            }
            Text(
                "通知與小工具以「${primaryCityName ?: "城市列表第一個城市"}」為準（城市列表最上方的城市），背景約每 30 分鐘更新一次。",
                color = Palette.Ink2,
                fontSize = 13.sp,
            )

            MyPlacesSection(places, missingPlaces, onAddPlace, onEditPlace, onRestorePlace)
            Text(
                "用在常用路線的起終點、地點的降雨提醒，以及分享足跡時要藏起來的範圍。",
                color = Palette.Ink2,
                fontSize = 13.sp,
            )

            SectionTitle("桌面小工具")
            Section {
                Text("在桌面空白處長按 → 小工具 → 找到「一路晴」，拖曳到桌面即可。", color = Palette.Ink, fontSize = 15.sp)
                Text("可調整成小、中、大三種尺寸：中型顯示逐時預報，大型再加上每日預報。", color = Palette.Ink2, fontSize = 14.sp)
                TextButton(onClick = { WeatherSyncWorker.runNow(context) }) {
                    Text("立即更新小工具", color = Palette.Primary, fontSize = 16.sp)
                }
            }
        } else {
            SectionTitle("騎乘與直接出發")
            Section {
                ToggleRow("測速照相提醒", "騎乘中與直接出發時，接近前 500 公尺提醒（機車與汽車）；沿路天氣也列出沿路的測速照相", speedCameras) {
                    speedCameras = it
                    settings.speedCameras = it
                }
                HorizontalDivider(color = Palette.Divider)
                ToggleRow("記錄足跡", "騎乘中與直接出發時記錄路線，結束後存到足跡。只存在這支手機；記錄時定位較頻繁，比較耗電", recordJourneys) {
                    recordJourneys = it
                    settings.recordJourneys = it
                }
                HorizontalDivider(color = Palette.Divider)
                ToggleRow("語音播報", "騎乘中與行車提醒時，用語音念出測速照相與前方降雨", voiceAlerts) {
                    voiceAlerts = it
                    settings.voiceAlerts = it
                }
                HorizontalDivider(color = Palette.Divider)
                ToggleRow("騎乘中畫面保持螢幕開啟", "點進行中橫條打開的騎乘中畫面開著時，螢幕不會自動關閉；較耗電", keepScreenOn) {
                    keepScreenOn = it
                    settings.keepScreenOnRiding = it
                }
                HorizontalDivider(color = Palette.Divider)
                ChoiceRow("機車平常時速", RideComfort.SCOOTER_KMH_OPTIONS, scooterKmh, { it.toString() }) {
                    scooterKmh = it
                    settings.scooterKmh = it
                }
            }
            Text(
                "「騎乘體感」用機車平常時速（公里/時）算車速造成的風寒；單車以時速 ${RideComfort.BIKE_KMH.toInt()} 公里計算。" +
                    "測速照相使用警政署公布的固定式測速執法地點（每週更新）與使用者回報的移動式測速，與現場可能不同，請依實際速限行駛。",
                color = Palette.Ink2,
                fontSize = 13.sp,
            )

            SectionTitle("出門通知")
            Section {
                ToggleRow("常用路線出發前", "設了出發時間的常用路線，出發前 1.5 小時內通知沿路天氣；各路線也可以個別關掉", routeReminders) {
                    routeReminders = it
                    settings.routeReminders = it
                }
                HorizontalDivider(color = Palette.Divider)
                ToggleRow("騎乘中前方降雨", "騎乘中前方 20 分鐘內會遇到雨時通知並用語音提醒；進行中橫條一直都會顯示", rideRain) {
                    rideRain = it
                    settings.rideRainAlerts = it
                }
                HorizontalDivider(color = Palette.Divider)
                ToggleRow("騎乘結束", "「足跡已儲存」「行車提醒已結束」的通知；App 開著時仍會顯示足跡已儲存", rideEnd) {
                    rideEnd = it
                    settings.rideEndNotices = it
                }
            }
            Text(
                "「通知量」一次調整全部通知（含天氣），在天氣設定裡。",
                color = Palette.Ink2,
                fontSize = 13.sp,
            )

            MyPlacesSection(places, missingPlaces, onAddPlace, onEditPlace, onRestorePlace)
            Text(
                "用在常用路線的起終點、地點的降雨提醒，以及分享足跡時要藏起來的範圍。",
                color = Palette.Ink2,
                fontSize = 13.sp,
            )
            Text(
                "重新設定交通方式與上下班時間 ›",
                color = Accent,
                fontSize = 15.sp,
                modifier = Modifier.clickable(role = Role.Button, onClick = onRunSetup).padding(horizontal = 4.dp, vertical = 4.dp),
            )

            SectionTitle("分享足跡的隱私區")
            Section {
                ChoiceRow("隱藏半徑", SharePrivacy.RADIUS_OPTIONS, privacyRadius, { if (it >= 1000) "${it / 1000} 公里" else "$it 公尺" }) {
                    privacyRadius = it
                    settings.sharePrivacyRadiusM = it
                }
                (MyPlaces.saved(places) + missingPlaces).forEach { place ->
                    HorizontalDivider(color = Palette.Divider)
                    val detail = place.address ?: place.name
                    val subtitle = if (place in missingPlaces) "常用路線用到・$detail" else detail
                    ToggleRow(place.displayName, subtitle, place.id !in privacyExcluded) { on ->
                        privacyExcluded = if (on) privacyExcluded - place.id else privacyExcluded + place.id
                        settings.sharePrivacyExcluded = privacyExcluded
                    }
                }
            }
            Text(
                "分享足跡時，這些地點周圍的路線不會出現在圖上，起點與終點也會再多藏 ${SharePrivacy.MIN_TRIM_M}–${SharePrivacy.MAX_TRIM_M} 公尺（每趟不同）。" +
                    "手機裡的足跡不受影響。",
                color = Palette.Ink2,
                fontSize = 13.sp,
            )

            SectionTitle("足跡")
            Section {
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("背景記錄", color = Palette.Ink, fontSize = 17.sp)
                        Text(
                            if (backgroundOk) "電池不限制，關掉螢幕也會持續記錄" else "電池最佳化開著，關螢幕後系統可能停掉定位；建議改成「不限制」",
                            color = Palette.Ink2,
                            fontSize = 13.sp,
                        )
                    }
                    if (!backgroundOk) {
                        TextButton(onClick = { BackgroundPower.openSettings(context) }) {
                            Text("去設定", color = Accent, fontSize = 16.sp)
                        }
                    }
                }
                HorizontalDivider(color = Palette.Divider)
                ToggleRow(
                    "移動時自動繼續",
                    when {
                        !autoResume -> "停下來太久會自動結束（只記錄足跡 1 小時、提醒測速 20 分鐘），暫停後要手動按繼續"
                        !activityAllowed -> "需要允許「體能活動」權限才能偵測開始移動；目前仍照舊停太久自動結束"
                        else -> AutoPause.describe(autoPauseMinutes) + "，暫停不限時間；開始走路、騎車或坐車時自動繼續"
                    },
                    autoResume,
                ) {
                    autoResume = it
                    settings.autoResume = it
                    if (it && !activityAllowed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        settings.askedActivityPermission = true
                        activityLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
                    }
                }
                if (autoResume) {
                    ChoiceRow("停多久自動暫停（分鐘）", AutoPause.OPTIONS, autoPauseMinutes, AutoPause::label) {
                        autoPauseMinutes = it
                        settings.autoPauseMinutes = it
                    }
                }
                HorizontalDivider(color = Palette.Divider)
                ToggleRow(
                    "停車位置",
                    "足跡頁顯示最近一趟的終點，可以導航回去找車；在住家附近或超過 3 天不顯示。卡片上按 X 也會關掉這裡",
                    showParkingCard,
                ) {
                    showParkingCard = it
                    settings.showParkingCard = it
                }
                HorizontalDivider(color = Palette.Divider)
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("足跡佔用空間", color = Palette.Ink, fontSize = 17.sp)
                        Text(
                            journeyBytes?.let { "%.1f MB（含照片）".format(Locale.US, it / 1_048_576.0) } ?: "計算中…",
                            color = Palette.Ink2,
                            fontSize = 14.sp,
                        )
                    }
                    TextButton(onClick = { confirmClearJourneys = true }, enabled = (journeyBytes ?: 0L) > 0L) {
                        Text("全部清除", color = Palette.Danger, fontSize = 16.sp)
                    }
                }
            }

            if (OfflineVoice.supported(context)) OfflineVoiceSection()

            SectionTitle("進階")
            Section {
                ChoiceRow("沿路天氣取樣間距（公里）", RoutePlanner.STEP_OPTIONS, routeStep, { it.toString() }) {
                    routeStep = it
                    settings.routeStepKm = it
                }
            }
            Text(
                "沿路線每隔幾公里查一次天氣。間距越小越細，但沿路清單越長；一條路線最多查 ${RoutePlanner.MAX_POINTS} 個點，路線很長時間距會自動放大。",
                color = Palette.Ink2,
                fontSize = 13.sp,
            )
        }

        Text(
            if (scope == SettingsScope.WEATHER) "出門與足跡的設定 ›" else "天氣與通知量的設定 ›",
            color = Accent,
            fontSize = 15.sp,
            modifier = Modifier
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button) {
                    onSwitchScope(if (scope == SettingsScope.WEATHER) SettingsScope.OUTING else SettingsScope.WEATHER)
                }
                .padding(horizontal = 4.dp, vertical = 12.dp),
        )

        val version = remember {
            runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
        }
        Text(
            "版本 ${version ?: "-"}\n資料來源：中央氣象署、環境部、警政署（政府資料開放授權條款）、Open-Meteo（CC BY 4.0）、" +
                "GeoNames（CC BY 4.0）、Natural Earth",
            color = Palette.Ink2,
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )
        Spacer(Modifier.height(8.dp))
        Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
    }
    if (confirmClearJourneys) {
        AlertDialog(
            onDismissRequest = { confirmClearJourneys = false },
            containerColor = Color.White,
            title = { Text("清除全部足跡？", color = Palette.Ink) },
            text = { Text("所有足跡與加入的照片副本都會刪除，無法復原。相簿裡的照片不受影響。", color = Palette.Ink2) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClearJourneys = false
                    coroutineScope.launch { journeyStore.clearAll() }
                }) { Text("清除", color = Palette.Danger) }
            },
            dismissButton = { TextButton(onClick = { confirmClearJourneys = false }) { Text("取消", color = Accent) } },
        )
    }
}

private fun openNotificationSettings(context: android.content.Context) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}

@Composable
private fun HourChips(hours: List<Int>, selected: Int, onSelect: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
        hours.forEach { hour ->
            val active = hour == selected
            Text(
                "${hour}:00",
                color = if (active) Palette.OnPrimary else Palette.Ink,
                fontSize = 14.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (active) Palette.Primary else Palette.Well)
                    .clickable { onSelect(hour) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, color = Palette.Ink2, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp, top = 8.dp))
}

@Composable
private fun Section(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(SectionColor)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        content = content,
    )
}

@Composable
private fun <T> ChoiceRow(title: String, options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = Palette.Ink, fontSize = 17.sp, modifier = Modifier.weight(1f))
        Row(
            Modifier.clip(RoundedCornerShape(9.dp)).background(Palette.Well).padding(2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            options.forEach { option ->
                val active = option == selected
                Text(
                    label(option),
                    color = if (active) Palette.OnPrimary else Palette.Ink,
                    fontSize = 14.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(if (active) Palette.Primary else Color.Transparent)
                        .clickable { onSelect(option) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun ToggleRow(title: String, description: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = Palette.Ink, fontSize = 17.sp)
            Text(description, color = Palette.Ink2, fontSize = 13.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = Palette.Dry, checkedThumbColor = Color.White),
        )
    }
}

/** 「我的地點」：城市列表裡有自訂名稱的地點，加上常用路線用到、但已經從清單刪掉的地點（可以加回） */
@Composable
private fun MyPlacesSection(
    places: List<City>,
    missingPlaces: List<City>,
    onAddPlace: () -> Unit,
    onEditPlace: (City) -> Unit,
    onRestorePlace: (City) -> Unit,
) {
    SectionTitle("我的地點")
    Section {
        MyPlaces.saved(places).forEach { place ->
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button) { onEditPlace(place) }.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(place.displayName, color = Palette.Ink, fontSize = 17.sp)
                    Text(place.address ?: place.name, color = Palette.Ink2, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text("›", color = Palette.Ink2, fontSize = 20.sp)
            }
            HorizontalDivider(color = Palette.Divider)
        }
        missingPlaces.forEach { place ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(place.displayName, color = Palette.Ink, fontSize = 17.sp)
                    Text(
                        "常用路線用到，但不在我的地點・${place.address ?: place.name}",
                        color = Palette.Ink2,
                        fontSize = 13.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    "加回",
                    color = Accent,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.Button, onClickLabel = "把${place.displayName}加回我的地點") { onRestorePlace(place) }
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                )
            }
            HorizontalDivider(color = Palette.Divider)
        }
        Text(
            "＋ 新增住家、公司等地點",
            color = Accent,
            fontSize = 16.sp,
            modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onAddPlace).padding(vertical = 10.dp),
        )
    }
    if (missingPlaces.isNotEmpty()) {
        Text(
            "這些地點之前從地點清單刪掉了，常用路線還記得原本的位置；分享足跡時仍會把它們周圍藏起來。加回後也會出現在天氣的地點清單。",
            color = Palette.Ink2,
            fontSize = 13.sp,
        )
    }
}

/** 出門頁語音輸入的離線辨識：查狀態、下載語言模型（Android 13 以上且手機有離線辨識服務才顯示） */
@Composable
private fun OfflineVoiceSection() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    val settings = remember { AppSettings(context) }
    var status by remember { mutableStateOf(OfflineVoice.Status.Checking) }
    var language by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableIntStateOf(-1) }
    fun refresh() {
        OfflineVoice.check(context) { s, lang ->
            // 下載中途回到這頁時，別被「排入下載」蓋掉進度
            if (!(status == OfflineVoice.Status.Downloading && progress >= 0 && s != OfflineVoice.Status.Installed)) status = s
            language = lang
            settings.offlineVoiceLanguage = if (s == OfflineVoice.Status.Installed) lang else null
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh() }

    SectionTitle("語音輸入")
    Section {
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text("離線語音辨識", color = Palette.Ink, fontSize = 17.sp)
                Text(
                    when (status) {
                        OfflineVoice.Status.Checking -> "檢查中…"
                        OfflineVoice.Status.Installed -> "已下載，用說的輸入地點不需要網路"
                        OfflineVoice.Status.Available -> "下載台灣華語語言模型後，用說的輸入地點不需要網路；沒下載時會上網辨識"
                        OfflineVoice.Status.Downloading -> if (progress >= 0) "下載中 $progress%" else "已排入下載，完成後回到這頁會更新"
                        OfflineVoice.Status.Unsupported -> "這支手機的離線辨識不支援台灣華語，語音輸入會上網辨識"
                        OfflineVoice.Status.Failed -> "下載失敗，請確認網路後再試一次"
                    },
                    color = Palette.Ink2,
                    fontSize = 13.sp,
                )
            }
            val lang = language
            if (lang != null && (status == OfflineVoice.Status.Available || status == OfflineVoice.Status.Failed)) {
                TextButton(onClick = {
                    status = OfflineVoice.Status.Downloading
                    progress = -1
                    OfflineVoice.download(context, lang, progress = { progress = it }) { result ->
                        status = result
                        if (result == OfflineVoice.Status.Installed) settings.offlineVoiceLanguage = lang
                    }
                }) {
                    Text("下載", color = Accent, fontSize = 16.sp)
                }
            }
        }
    }
}
