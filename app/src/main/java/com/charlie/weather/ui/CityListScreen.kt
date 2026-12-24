package com.charlie.weather.ui

import com.charlie.weather.ui.theme.Palette
import com.charlie.weather.ui.theme.aurora
import com.charlie.weather.ui.theme.glass

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.saveable.rememberSaveable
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
    onEditPlace: (City) -> Unit = {},
    /** 天氣頁目前顯示的是第幾個地點，清單上標出來 */
    selectedIndex: Int = -1,
) {
    var editing by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxSize()
            .aurora()
            .statusBarsPadding()
            .imePadding()
            .padding(horizontal = 16.dp),
    ) {
        // 標題列：左邊返回、中間標題、右邊編輯。設定只放在天氣頁右上角，這裡不重複。
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = Palette.Ink)
            }
            Text("地點", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Palette.Ink, modifier = Modifier.weight(1f))
            if (query.isBlank() && (editing || cities.size > 1)) {
                TextButton(onClick = { editing = !editing }) {
                    Text(
                        if (editing) "完成" else "編輯",
                        color = Palette.Primary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
        if (!editing) TextField(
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

        if (query.isNotBlank() && !editing) {
            SearchResults(results, searching, onAdd)
        } else {
            Spacer(Modifier.height(4.dp))
            ReorderableCityList(cities, weather, editing, selectedIndex, onSelect, onRemove, onMove, onEditPlace, onAddPlace)
        }
    }
}

/**
 * 城市列表（仿 iOS）：
 * - 一般模式：點卡片切換城市，向左滑刪除
 * - 編輯模式：按住右側 ≡ 拖曳排序；點左側 ⊖ 後再點「刪除」
 * 「我的位置」固定在最上方，不能刪除或移動。
 */
@Composable
private fun ReorderableCityList(
    cities: List<City>,
    weather: Map<String, CityWeatherUi>,
    editing: Boolean,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onRemove: (City) -> Unit,
    onMove: (from: Int, to: Int) -> Unit,
    onEditPlace: (City) -> Unit,
    onAddPlace: () -> Unit,
) {
    val listState = rememberLazyListState()
    val haptics = LocalHapticFeedback.current
    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var confirmingDeleteId by remember { mutableStateOf<String?>(null) }
    val currentCities by rememberUpdatedState(cities)
    val currentOnMove by rememberUpdatedState(onMove)

    LaunchedEffect(editing) {
        if (!editing) confirmingDeleteId = null
    }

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
                    }
            } else {
                Modifier.animateItem()
            }
            val cityWeather = weather[city.id]?.weather
            Box(itemModifier) {
                when {
                    editing -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.animateContentSize()) {
                        if (city.isCurrentLocation) {
                            Spacer(Modifier.width(48.dp))
                        } else {
                            IconButton(
                                onClick = { confirmingDeleteId = if (confirmingDeleteId == city.id) null else city.id },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Box(
                                    Modifier.size(24.dp).clip(CircleShape).background(Palette.Danger),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Box(Modifier.width(11.dp).height(2.dp).background(Color.White))
                                }
                            }
                        }
                        CityRow(
                            city = city,
                            weather = cityWeather,
                            // 編輯模式點自訂地點（住家、公司…）可以修改名稱與地址
                            onClick = {
                                confirmingDeleteId = null
                                if (city.label != null) onEditPlace(city)
                            },
                            modifier = Modifier.weight(1f),
                        )
                        if (confirmingDeleteId == city.id) {
                            Box(
                                Modifier
                                    .padding(start = 8.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Palette.Danger)
                                    .clickable {
                                        confirmingDeleteId = null
                                        onRemove(city)
                                    }
                                    .padding(horizontal = 14.dp, vertical = 20.dp),
                            ) {
                                Text("刪除", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            }
                        } else if (city.isCurrentLocation) {
                            Spacer(Modifier.width(44.dp))
                        } else {
                            DragHandle(
                                modifier = Modifier.pointerInput(city.id) {
                                    detectDragGestures(
                                        onDragStart = {
                                            confirmingDeleteId = null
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
                            )
                        }
                    }
                    city.isCurrentLocation -> CityRow(city, cityWeather, onClick = { onSelect(index) }, selected = index == selectedIndex)
                    else -> SwipeToDeleteRow(onDelete = { onRemove(city) }) {
                        CityRow(city, cityWeather, onClick = { onSelect(index) }, selected = index == selectedIndex)
                    }
                }
            }
        }
        if (!editing) item(key = "addPlace") {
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
                    if (editing) "按住右側 ≡ 拖曳調整順序；點住家、公司等地址可以改名稱與地址" else "向左滑可刪除",
                    fontSize = 12.sp,
                    color = Palette.Ink2,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                )
                Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
            }
        }
    }
}

/** iOS 風格的三橫線拖曳把手 */
@Composable
private fun DragHandle(modifier: Modifier = Modifier) {
    Box(modifier.size(44.dp), contentAlignment = Alignment.Center) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            repeat(3) {
                Box(Modifier.width(20.dp).height(2.dp).clip(RoundedCornerShape(1.dp)).background(Palette.Ink2))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeToDeleteRow(onDelete: () -> Unit, content: @Composable () -> Unit) {
    val currentOnDelete by rememberUpdatedState(onDelete)
    val state = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            if (value == SwipeToDismissBoxValue.EndToStart) {
                currentOnDelete()
                true
            } else {
                false
            }
        },
        positionalThreshold = { distance -> distance * 0.4f },
    )
    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            Box(
                Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Palette.Danger)
                    .padding(horizontal = 24.dp),
                contentAlignment = Alignment.CenterEnd,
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
