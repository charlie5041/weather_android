package com.charlie.weather.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.charlie.weather.data.City
import com.charlie.weather.ui.theme.LocalOnSky
import com.charlie.weather.ui.theme.Palette
import androidx.compose.runtime.CompositionLocalProvider
import com.charlie.weather.data.Weather
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** 晚上深色背景上的白字加一點陰影；白天淺色背景上的深色字不加。 */
@Composable
private fun skyTextStyle(): TextStyle =
    if (LocalOnSky.current == Color.White) TextStyle(shadow = Shadow(Color.Black.copy(alpha = 0.25f), Offset(0f, 2f), 8f)) else TextStyle.Default

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CityWeatherPage(
    city: City,
    ui: CityWeatherUi,
    onRefresh: () -> Unit,
    onOpenDetail: (DetailMetric, LocalDate?) -> Unit = { _, _ -> },
    onOpenTyphoon: () -> Unit = {},
    /** 這是第幾頁、共幾頁（地點切換鈕旁的頁點） */
    page: Int = 0,
    pageCount: Int = 1,
    firstIsLocation: Boolean = false,
    onOpenList: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
) {
    val w = ui.weather
    val code = w?.current?.weatherCode ?: 1
    val isDay = w?.current?.isDay ?: true
    CompositionLocalProvider(LocalOnSky provides onSkyColor(isDay)) {
    Box(Modifier.fillMaxSize()) {
        WeatherBackground(code, isDay)
        if (w == null) {
            Column(
                Modifier.fillMaxSize().padding(horizontal = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                TopBar(city, page, pageCount, firstIsLocation, onOpenList, onOpenSettings)
                Spacer(Modifier.height(96.dp))
                if (ui.error != null && !ui.loading) {
                    Text(ui.error, color = LocalOnSky.current, fontSize = 15.sp)
                    TextButton(onClick = onRefresh) { Text("重試", color = LocalOnSky.current) }
                } else {
                    CircularProgressIndicator(color = LocalOnSky.current)
                }
            }
            return@Box
        }

        val listState = rememberLazyListState()
        val headerCollapseThreshold = with(LocalDensity.current) { 120.dp.roundToPx() }
        val collapsed by remember {
            derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > headerCollapseThreshold }
        }

        PullToRefreshBox(isRefreshing = ui.loading, onRefresh = onRefresh, modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 104.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Column {
                        TopBar(city, page, pageCount, firstIsLocation, onOpenList, onOpenSettings)
                        Header(w)
                    }
                }
                w.cwa?.alerts?.takeIf { it.isNotEmpty() }?.let { alerts ->
                    item { AlertsCard(alerts, Modifier.fillMaxWidth()) }
                }
                item { HourlyCard(w, Modifier.fillMaxWidth()) { onOpenDetail(DetailMetric.TEMPERATURE, null) } }
                item { DailyCard(w, Modifier.fillMaxWidth()) { date -> onOpenDetail(DetailMetric.TEMPERATURE, date) } }
                // 雷達回波（台灣用氣象署、其他地方用 RainViewer）與東亞衛星雲圖；捲到附近才下載
                item { SkyCard(city, w.fetchedAtMillis, Modifier.fillMaxWidth()) }
                if (w.typhoons.isNotEmpty()) {
                    item { TyphoonCard(w.typhoons, city, Modifier.fillMaxWidth(), onClick = onOpenTyphoon) }
                }
                w.airQuality?.let { aq -> item { AirQualityCard(aq, Modifier.fillMaxWidth()) } }
                item {
                    CardRow(
                        { UvCard(w, it) { onOpenDetail(DetailMetric.UV, null) } },
                        { SunCard(w, it) },
                    )
                }
                item { WindCard(w, Modifier.fillMaxWidth()) { onOpenDetail(DetailMetric.WIND, null) } }
                item {
                    CardRow(
                        { PrecipitationCard(w, it) { onOpenDetail(DetailMetric.PRECIPITATION, null) } },
                        { FeelsLikeCard(w, it) { onOpenDetail(DetailMetric.FEELS_LIKE, null) } },
                    )
                }
                item {
                    CardRow(
                        { HumidityCard(w, it) { onOpenDetail(DetailMetric.HUMIDITY, null) } },
                        { VisibilityCard(w, it) },
                    )
                }
                item {
                    CardRow(
                        { PressureCard(w, it) },
                        { CloudCoverCard(w, it) },
                    )
                }
                item { Footer(w, ui.error) }
                item { Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars)) }
            }
        }

        AnimatedVisibility(
            visible = collapsed,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            val top = backgroundColors(code, isDay).first()
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(top, top.copy(alpha = 0.92f), top.copy(alpha = 0f))))
                    .statusBarsPadding()
                    .padding(top = 6.dp, bottom = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(city.displayName, fontSize = 26.sp, color = LocalOnSky.current, style = skyTextStyle())
                Text(
                    "${w.current.temperature.deg()} | ${w.current.conditionText()}",
                    fontSize = 16.sp,
                    color = LocalOnSky.current.copy(alpha = 0.85f),
                    style = skyTextStyle(),
                )
            }
        }
    }
    }
}

@Composable
private fun CardRow(
    left: @Composable (Modifier) -> Unit,
    right: @Composable (Modifier) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        left(Modifier.weight(1f).fillMaxHeight())
        right(Modifier.weight(1f).fillMaxHeight())
    }
}

/**
 * 上方一列：左邊地點切換鈕（點了開地點清單），右邊設定。
 * 地點名稱可以用到整列寬度；第幾頁的頁點放在下面一行，不和名稱搶位置。
 */
@Composable
private fun TopBar(
    city: City,
    page: Int,
    pageCount: Int,
    firstIsLocation: Boolean,
    onOpenList: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().statusBarsPadding().padding(top = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // 目前位置有定位圖示就夠了，只寫地名；自訂地點寫「住家・內湖區」
            val text = when {
                city.label != null -> "${city.label}・${city.name}"
                else -> city.name
            }
            Box(Modifier.weight(1f)) {
            Row(
                Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Palette.Glass)
                    .clickable(role = Role.Button, onClickLabel = "切換地點", onClick = onOpenList)
                    .padding(start = 14.dp, end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (city.isCurrentLocation) {
                    Icon(Icons.Filled.LocationOn, contentDescription = "我的位置", tint = Palette.Ink, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    text,
                    color = Palette.Ink,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(2.dp))
                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = Palette.Ink2, modifier = Modifier.size(20.dp))
            }
            }
            Spacer(Modifier.width(8.dp))
            IconButton(onClick = onOpenSettings) {
                Icon(Icons.Filled.Settings, contentDescription = "設定", tint = LocalOnSky.current)
            }
        }
        if (pageCount > 1) {
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(pageCount) { i ->
                    val color = if (i == page) LocalOnSky.current else LocalOnSky.current.copy(alpha = 0.35f)
                    if (i == 0 && firstIsLocation) {
                        Icon(Icons.Filled.LocationOn, contentDescription = null, tint = color, modifier = Modifier.size(11.dp))
                    } else {
                        Box(Modifier.size(if (i == page) 8.dp else 6.dp).clip(CircleShape).background(color))
                    }
                }
            }
        }
    }
}

/** 目前溫度一行排完：左邊大字溫度，右邊天氣、高低溫與體感。 */
@Composable
private fun Header(w: Weather) {
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp, top = 12.dp, bottom = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            w.current.temperature.deg(),
            fontSize = 80.sp,
            fontWeight = FontWeight.Thin,
            color = LocalOnSky.current,
            lineHeight = 84.sp,
            style = skyTextStyle(),
        )
        Spacer(Modifier.width(16.dp))
        Column {
            Text(w.current.conditionText(), fontSize = 20.sp, color = LocalOnSky.current, fontWeight = FontWeight.Medium, style = skyTextStyle())
            w.today?.let { today ->
                Text(
                    "最高 ${today.temperatureMax.deg()}　最低 ${today.temperatureMin.deg()}",
                    fontSize = 16.sp,
                    color = LocalOnSky.current.copy(alpha = 0.85f),
                    style = skyTextStyle(),
                )
            }
            val pop = w.today?.precipitationProbability
            Text(
                "體感 ${w.current.apparentTemperature.deg()}" + (pop?.let { "・降雨 $it%" } ?: ""),
                fontSize = 16.sp,
                color = LocalOnSky.current.copy(alpha = 0.85f),
                style = skyTextStyle(),
            )
        }
    }
}

@Composable
private fun Footer(w: Weather, error: String?) {
    val updated = Instant.ofEpochMilli(w.fetchedAtMillis).atZone(ZoneId.systemDefault()).toLocalDateTime()
    val lines = buildList {
        if (error != null) add("更新失敗 · 顯示先前的資料")
        add(if (w.cwa != null) "中央氣象署 · Open-Meteo" else "Open-Meteo")
        // 不是今天抓的資料要寫出日期，才看得出是舊的
        val date = if (updated.toLocalDate() == java.time.LocalDate.now()) "" else "${updated.monthValue}/${updated.dayOfMonth} "
        add("更新於 $date${timeLabel(updated)}")
    }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        lines.forEach {
            Text(it, fontSize = 12.sp, color = LocalOnSky.current.copy(alpha = 0.75f), textAlign = TextAlign.Center)
        }
    }
}
