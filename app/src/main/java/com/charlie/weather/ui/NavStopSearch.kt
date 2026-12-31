package com.charlie.weather.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.charlie.weather.data.City
import com.charlie.weather.data.LiveRide
import com.charlie.weather.data.NavRoute
import com.charlie.weather.data.PlaceCategory
import com.charlie.weather.data.RoutePlace
import com.charlie.weather.data.RoutePlaces
import com.charlie.weather.data.TravelMode
import com.charlie.weather.ui.theme.Palette
import kotlinx.coroutines.CancellationException

/**
 * 導航中「沿路找」：選種類後查前方路線附近的地點（OpenStreetMap），依前方距離排；
 * 繞路分鐘是粗估，選了之後預覽畫面會照實際路線重算。
 */
@Composable
internal fun AlongRouteSection(live: LiveRide, onPick: (City) -> Unit) {
    val path = live.navPath ?: return
    val route = remember(path) { NavRoute(path, emptyList(), 0.0, 0.0, TravelMode.SCOOTER) }
    var category by remember { mutableStateOf<PlaceCategory?>(null) }
    var results by remember { mutableStateOf<List<RoutePlace>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    // 開啟當下的位置算一次就好，騎乘中位置一直變不必重查
    val hereAlong = remember(route) { live.nav?.let { (route.lengthM - it.remainingM).coerceAtLeast(0.0) } ?: 0.0 }
    LaunchedEffect(category) {
        val c = category ?: return@LaunchedEffect
        results = null
        error = null
        try {
            results = RoutePlaces.search(route, hereAlong, c)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = "查不到（${e.message ?: "網路問題"}），請稍後再試或改用搜尋。"
        }
    }

    SectionLabel("沿路找（前方 ${(RoutePlaces.AHEAD_M / 1000).toInt()} 公里內、離路線 ${RoutePlaces.RADIUS_M / 1000} 公里內）")
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PlaceCategory.entries.forEach { c ->
            val on = c == category
            Text(
                c.label,
                color = if (on) Palette.Primary else Palette.Ink,
                fontSize = 14.sp,
                fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(20.dp))
                    .background(if (on) Palette.PrimarySoft else Color.White)
                    .clickable(role = Role.Button) { category = c }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            )
        }
    }
    if (category != null) {
        Panel {
            val list = results
            when {
                error != null -> Text(error!!, color = Palette.CameraText, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
                list == null -> Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Palette.Ink, modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                }
                list.isEmpty() -> Text("前方路線附近沒有找到${category!!.label}。", color = Palette.Ink2, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
                else -> list.forEachIndexed { i, p ->
                    if (i > 0) HorizontalDivider(color = Palette.Divider)
                    Row(
                        Modifier.fillMaxWidth().clickable { onPick(p.toCity(category!!)) }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(p.name, color = Palette.Ink, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(p.detail, color = Palette.Ink2, fontSize = 12.sp, maxLines = 1)
                        }
                        Text(
                            "約繞 +${p.detourMinutes} 分",
                            color = if (p.detourMinutes <= 3) Color(0xFF15803D) else Color(0xFFB45309),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
        Text("資料來自 OpenStreetMap，可能缺漏或已歇業。", color = Palette.Ink2, fontSize = 12.sp)
    }
}

private fun RoutePlace.toCity(category: PlaceCategory) = City(
    id = "poi:%.5f,%.5f".format(java.util.Locale.US, position.latitude, position.longitude),
    name = name,
    subtitle = category.label,
    latitude = position.latitude,
    longitude = position.longitude,
)
