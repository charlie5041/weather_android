package com.charlie.weather.ui

import com.charlie.weather.ui.theme.Palette
import com.charlie.weather.ui.theme.aurora
import com.charlie.weather.ui.theme.glass

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.charlie.weather.data.City
import com.charlie.weather.data.Weather
import kotlinx.coroutines.delay

@Composable
fun CityListScreen(
    cities: List<City>,
    weather: Map<String, CityWeatherUi>,
    query: String,
    results: List<City>,
    searching: Boolean,
    onQueryChange: (String) -> Unit,
    onAdd: (City) -> Unit,
    onSelect: (Int) -> Unit,
    onRemove: (City) -> Unit,
    onMove: (from: Int, to: Int) -> Unit,
    onClose: () -> Unit,
    onAddPlace: () -> Unit = {},
    /** 天氣頁目前顯示的是第幾個地點，清單上標出來 */
    selectedIndex: Int = -1,
    /** 刪除後按「復原」：把城市放回原本的位置 */
    onRestore: (City, Int) -> Unit = { _, _ -> },
) {
    // 剛刪掉的地點與它原本的位置；5 秒內可以復原
    var removed by remember { mutableStateOf<Pair<City, Int>?>(null) }
    LaunchedEffect(removed) {
        if (removed != null) {
            delay(5_000)
            removed = null
        }
    }
    val remove: (City) -> Unit = { city ->
        removed = city to cities.indexOfFirst { it.id == city.id }
        onRemove(city)
    }
    Box(Modifier.fillMaxSize()) {
    Column(
        Modifier
            .fillMaxSize()
            .aurora()
            .statusBarsPadding()
            .imePadding()
            .padding(horizontal = 16.dp),
    ) {
        // 標題列：左邊返回、右邊標題。設定只放在天氣頁右上角，這裡不重複。
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = Palette.Ink)
            }
            Text("地點", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Palette.Ink, modifier = Modifier.weight(1f))
        }
        TextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            placeholder = { Text("搜尋城市或鄉鎮") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { onQueryChange("") }) { Icon(Icons.Filled.Close, contentDescription = "清除") }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = PanelColor,
                unfocusedContainerColor = PanelColor,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                focusedTextColor = Palette.Ink,
                unfocusedTextColor = Palette.Ink,
                cursorColor = Palette.Ink,
                focusedPlaceholderColor = Palette.Ink2,
                unfocusedPlaceholderColor = Palette.Ink2,
                focusedLeadingIconColor = Palette.Ink2,
                unfocusedLeadingIconColor = Palette.Ink2,
                focusedTrailingIconColor = Palette.Ink2,
                unfocusedTrailingIconColor = Palette.Ink2,
            ),
        )

        if (query.isNotBlank()) {
            SearchResults(results, searching, onAdd)
        } else {
            Spacer(Modifier.height(4.dp))
            ReorderableCityList(cities, weather, selectedIndex, onSelect, remove, onMove, onAddPlace)
        }
    }
    removed?.let { (city, index) ->
        UndoBar(
            // 住家、公司等自訂地點也是「我的地點」與分享足跡的隱私區，刪掉時說清楚
            text = if (city.label != null) "已刪除「${city.label}」，也從我的地點與隱私區移除" else "已刪除「${city.name}」",
            onUndo = {
                removed = null
                onRestore(city, index)
            },
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
    }
}

@Composable
internal fun UndoBar(text: String, onUndo: () -> Unit, modifier: Modifier = Modifier, navigationBarInset: Boolean = true) {
    Row(
        modifier
            .fillMaxWidth()
            .then(if (navigationBarInset) Modifier.navigationBarsPadding() else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Palette.Ink)
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            color = Color.White,
            fontSize = 15.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(vertical = 14.dp),
        )
        TextButton(onClick = onUndo, modifier = Modifier.heightIn(min = 48.dp)) {
            Text("復原", color = Color(0xFF7DD3FC), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

/**
 * 城市列表，沒有編輯模式：
 * - 點卡片切換到那個地點
 * - 往左或往右滑到底刪除
 * - 長按後上下拖曳調整順序
 * 「我的位置」固定在最上方，不能刪除或移動。住家、公司等地址的名稱與地址在 設定 ＞ 我的地點 修改。
 */
@Composable
private fun ReorderableCityList(
    cities: List<City>,
    weather: Map<String, CityWeatherUi>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onRemove: (City) -> Unit,
    onMove: (from: Int, to: Int) -> Unit,
    onAddPlace: () -> Unit,
) {
    val listState = rememberLazyListState()
    val haptics = LocalHapticFeedback.current
    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val currentCities by rememberUpdatedState(cities)
    val currentOnMove by rememberUpdatedState(onMove)

    fun movable(key: Any?) = currentCities.any { it.id == key && !it.isCurrentLocation }

    fun dragBy(id: String, dy: Float) {
        dragOffset += dy
        val items = listState.layoutInfo.visibleItemsInfo
        val current = items.firstOrNull { it.key == id } ?: return
        val center = current.offset + dragOffset + current.size / 2f
        val target = items.firstOrNull {
            it.key != id && movable(it.key) && center > it.offset && center < it.offset + it.size
        } ?: return
        currentOnMove(current.index, target.index)
        // 卡片已換到新位置，修正位移讓它維持在手指下方
        dragOffset -= (target.offset - current.offset)
    }

    LazyColumn(
        state = listState,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(top = 4.dp),
    ) {
        itemsIndexed(cities, key = { _, c -> c.id }) { index, city ->
            val dragging = city.id == draggingId
            val itemModifier = if (dragging) {
                Modifier
                    .zIndex(1f)
                    .graphicsLayer {
                        translationY = dragOffset
                        scaleX = 1.03f
                        scaleY = 1.03f
                        shadowElevation = 12f
                    }
            } else {
                Modifier.animateItem()
            }
            val cityWeather = weather[city.id]?.weather
            val row = @Composable {
                CityRow(city, cityWeather, onClick = { onSelect(index) }, selected = index == selectedIndex)
            }
            if (city.isCurrentLocation) {
                Box(itemModifier) { row() }
            } else {
                Box(
                    itemModifier.pointerInput(city.id) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = {
                                draggingId = city.id
                                dragOffset = 0f
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            },
                            onDrag = { change, amount ->
                                change.consume()
                                dragBy(city.id, amount.y)
                            },
                            onDragEnd = {
                                draggingId = null
                                dragOffset = 0f
                            },
                            onDragCancel = {
                                draggingId = null
                                dragOffset = 0f
                            },
                        )
                    },
                ) {
                    SwipeToDeleteRow(onDelete = { onRemove(city) }) { row() }
                }
            }
        }
        item(key = "addPlace") {
            // 搜尋框加的是城市、鄉鎮；這裡加的是有名字的地址（住家、公司），之後出門可以直接選
            Row(
                Modifier
                    .fillMaxWidth()
                    .glass(RoundedCornerShape(16.dp))
                    .clickable(onClick = onAddPlace)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Home, contentDescription = null, tint = Palette.Primary)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("新增住家、公司等地址", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Palette.Ink)
                    Text("取個名字，出門查路線時可以直接選", fontSize = 13.sp, color = Palette.Ink2)
                }
                Icon(Icons.Filled.Add, contentDescription = null, tint = Palette.Primary)
            }
        }
        item(key = "hint") {
            Column {
                Text(
                    if (cities.size > 1) "左右滑可刪除，長按後拖曳可調整順序" else "",
                    fontSize = 12.sp,
                    color = Palette.Ink2,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                )
                Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
            }
        }
    }
}

/** 滑動刪除要拖過幾成寬度 */
private const val SWIPE_DELETE_FRACTION = 0.5f

/**
 * 滑動刪除的一列。[bothWays] 為 false 時只能往左滑（從右往左），避免和左右切換分頁的習慣打架。
 * 要真的拖過一半寬度才刪：只是快速甩一下（例如捲動時手指斜了）不算，會彈回去。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SwipeToDeleteRow(onDelete: () -> Unit, bothWays: Boolean = true, content: @Composable () -> Unit) {
    val currentOnDelete by rememberUpdatedState(onDelete)
    var width by remember { mutableFloatStateOf(0f) }
    val stateRef = remember { arrayOfNulls<SwipeToDismissBoxState>(1) }
    val state = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            val dragged = stateRef[0]?.let { runCatching { kotlin.math.abs(it.requireOffset()) }.getOrNull() } ?: 0f
            if (value != SwipeToDismissBoxValue.Settled && width > 0f && dragged >= width * SWIPE_DELETE_FRACTION) {
                currentOnDelete()
                true
            } else {
                false
            }
        },
        positionalThreshold = { distance -> distance * SWIPE_DELETE_FRACTION },
    )
    stateRef[0] = state
    SwipeToDismissBox(
        state = state,
        modifier = Modifier.onSizeChanged { width = it.width.toFloat() },
        enableDismissFromStartToEnd = bothWays,
        backgroundContent = {
            // 卡片是半透明的毛玻璃，沒在滑的時候不畫紅底，否則會從卡片底下透出來
            if (state.dismissDirection == SwipeToDismissBoxValue.Settled) return@SwipeToDismissBox
            // 往哪邊滑，刪除圖示就出現在露出來的那一側
            val fromStart = state.dismissDirection == SwipeToDismissBoxValue.StartToEnd
            Box(
                Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Palette.Danger)
                    .padding(horizontal = 24.dp),
                contentAlignment = if (fromStart) Alignment.CenterStart else Alignment.CenterEnd,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Filled.Delete, contentDescription = "刪除", tint = Color.White)
                    Text("刪除", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        },
    ) {
        content()
    }
}

@Composable
private fun SearchResults(results: List<City>, searching: Boolean, onAdd: (City) -> Unit) {
    if (searching && results.isEmpty()) {
        Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = Palette.Ink)
        }
        return
    }
    if (results.isEmpty()) {
        Text("沒有結果", color = Palette.Ink2, modifier = Modifier.padding(vertical = 16.dp))
        return
    }
    LazyColumn {
        items(results, key = { it.id }) { city ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .clickable { onAdd(city) }
                    .padding(vertical = 12.dp),
            ) {
                Text(city.name, fontSize = 17.sp, color = Palette.Ink)
                if (city.subtitle.isNotBlank()) {
                    Text(city.subtitle, fontSize = 13.sp, color = Palette.Ink2)
                }
            }
            HorizontalDivider(color = Palette.Divider)
        }
    }
}

/**
 * 一列一個地點，約 76dp 高，一個畫面可以看到七、八個：
 * 左邊名稱，下面一行是行政區或當地時間加天氣；右邊目前溫度，下面最高／最低。
 * 當地時間只有和手機時區不同時才顯示（臺灣的城市都一樣，不用重複）。
 */
@Composable
private fun CityRow(
    city: City,
    weather: Weather?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
) {
    val onSky = onSkyColor(weather?.current?.isDay ?: true)
    val colors = weather?.let { backgroundColors(it.current.weatherCode, it.current.isDay) } ?: backgroundColors(1, true)
    val title = city.label ?: if (city.isCurrentLocation) "我的位置" else city.name
    val place = when {
        city.isCurrentLocation || city.label != null -> city.name
        weather != null && weather.utcOffsetSeconds != java.time.ZonedDateTime.now().offset.totalSeconds -> timeLabel(weather.localNow())
        else -> null
    }
    val second = listOfNotNull(place, weather?.current?.conditionText()).joinToString("・").ifBlank { city.subtitle }
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.verticalGradient(colors))
            .then(if (selected) Modifier.border(2.dp, Palette.Primary, shape) else Modifier)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (city.isCurrentLocation) {
                    Icon(Icons.Filled.LocationOn, contentDescription = null, tint = onSky, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    title,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = onSky,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                second,
                fontSize = 14.sp,
                color = onSky.copy(alpha = 0.85f),
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                weather?.current?.temperature?.deg() ?: "--",
                fontSize = 30.sp,
                fontWeight = FontWeight.Light,
                color = onSky,
                lineHeight = 34.sp,
            )
            weather?.today?.let {
                Text(
                    "${it.temperatureMax.deg()} / ${it.temperatureMin.deg()}",
                    fontSize = 13.sp,
                    color = onSky.copy(alpha = 0.85f),
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}
