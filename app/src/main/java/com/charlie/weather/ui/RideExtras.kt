package com.charlie.weather.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.charlie.weather.data.Maintenance
import com.charlie.weather.data.MaintenanceItem
import com.charlie.weather.data.MaintenanceStatus
import com.charlie.weather.data.ParkingSpot
import com.charlie.weather.data.RidingFeel
import com.charlie.weather.data.RouteHazard
import com.charlie.weather.data.YearStats
import com.charlie.weather.ui.theme.Palette
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToInt

/** 有「騎乘體感」區塊時，冷的提醒就重複了，不再列 */
internal fun List<RouteHazard>.withoutColdWhen(feel: RidingFeel?): List<RouteHazard> =
    if (feel == null) this else filterNot { it is RouteHazard.Cold }

/** 騎乘體感：最冷那一點含車速風寒的體感、要穿什麼、雨衣要不要帶。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RidingFeelPanel(feel: RidingFeel, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Palette.Well).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (feel.warm) "騎乘體感（最熱）" else "騎乘體感", color = Palette.Ink2, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(
                if (feel.warm) "氣溫 ${feel.temperature.deg()}" else "氣溫 ${feel.temperature.deg()} · 時速 ${feel.speedKmh.roundToInt()}",
                color = Palette.Ink2,
                fontSize = 13.sp,
            )
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Text(feel.feelsLike.deg(), color = Palette.Primary, fontSize = 34.sp, fontWeight = FontWeight.Bold, lineHeight = 36.sp)
            Spacer(Modifier.width(8.dp))
            val diff = (feel.feelsLike - feel.temperature).roundToInt()
            Text(
                when {
                    diff <= -2 -> "比氣溫冷 ${-diff} 度"
                    diff >= 2 -> "比氣溫熱 $diff 度"
                    else -> "和氣溫差不多"
                },
                color = Palette.Ink2,
                fontSize = 14.sp,
                modifier = Modifier.padding(bottom = 5.dp),
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            (feel.wear + feel.rainGear).forEach { Chip(it) }
        }
    }
}

@Composable
private fun Chip(text: String) {
    Text(
        text,
        color = Palette.Ink,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(Color.White).padding(horizontal = 10.dp, vertical = 5.dp),
    )
}

// ---------------- 足跡頁上方：年度統計、保養、停車位置 ----------------

@Composable
private fun FootPanel(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(18.dp)).background(PanelColor).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

@Composable
private fun StatCell(value: String, unit: String, caption: String, modifier: Modifier = Modifier, color: Color = Palette.Ink) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, color = color, fontSize = 26.sp, fontWeight = FontWeight.Bold, lineHeight = 28.sp)
            Text(" $unit", color = Palette.Ink2, fontSize = 13.sp, modifier = Modifier.padding(bottom = 3.dp))
        }
        Text(caption, color = Palette.Ink2, fontSize = 13.sp)
    }
}

/** 今年騎了多少：里程與趟數、騎乘時間、遇到雨的時間、最長一趟 */
@Composable
internal fun YearStatsCard(stats: YearStats) {
    FootPanel(Modifier.fillMaxWidth()) {
        Text("${stats.year} 年", color = Palette.Ink2, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth()) {
            StatCell("%,.0f".format(Locale.US, stats.distanceKm), "公里", "${stats.trips} 趟", Modifier.weight(1f))
            StatCell(
                if (stats.movingHours >= 10) "%.0f".format(Locale.US, stats.movingHours) else "%.1f".format(Locale.US, stats.movingHours),
                "小時",
                "騎乘時間",
                Modifier.weight(1f),
            )
        }
        Row(Modifier.fillMaxWidth()) {
            StatCell("${stats.rainMinutes}", "分鐘", "路上遇到雨", Modifier.weight(1f), color = Palette.RainText)
            StatCell("%.1f".format(Locale.US, stats.longestKm), "公里", "最長一趟", Modifier.weight(1f))
        }
    }
}

private fun remainingText(s: MaintenanceStatus): String = when {
    s.due -> "${s.item.name}該換了"
    else -> "${s.item.name}再 %,d 公里".format(Locale.US, s.remainingKm.roundToInt())
}

/** 最該保養的一項；點了打開保養清單。沒有項目時是「加保養提醒」。 */
@Composable
internal fun MaintenanceCard(statuses: List<MaintenanceStatus>, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    FootPanel(modifier.clickable(role = Role.Button, onClickLabel = "保養提醒", onClick = onOpen)) {
        Text("保養", color = Palette.Ink2, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        val top = statuses.firstOrNull()
        if (top == null) {
            Text("加保養提醒", color = Palette.Primary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text("機油、輪胎…用足跡里程自動算", color = Palette.Ink2, fontSize = 12.sp, lineHeight = 16.sp)
        } else {
            Text(
                remainingText(top),
                color = if (top.due) Palette.DangerInk else Palette.Ink,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
            )
            MaintenanceBar(top)
            Text(
                if (statuses.size > 1) "還有 ${statuses.size - 1} 項 · 點了看全部" else "每 %,d 公里".format(Locale.US, top.item.intervalKm),
                color = Palette.Ink2,
                fontSize = 12.sp,
            )
        }
    }
}

@Composable
private fun MaintenanceBar(s: MaintenanceStatus) {
    LinearProgressIndicator(
        progress = { s.fraction.toFloat() },
        modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
        color = when {
            s.due -> Palette.Danger
            s.soon -> Palette.Warn
            else -> Palette.Primary
        },
        trackColor = Palette.Well,
        drawStopIndicator = {},
    )
}

private fun agoText(time: Long, now: Long, zone: ZoneId): String {
    val t = Instant.ofEpochMilli(time).atZone(zone).toLocalDateTime()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val day = when (t.toLocalDate()) {
        today -> "今天"
        today.minusDays(1) -> "昨天"
        else -> "${t.monthValue}/${t.dayOfMonth}"
    }
    return "$day ${clock(t)}"
}

/** 最近一趟足跡的終點：大概的地址、什麼時候停的、步行導航回去 */
@Composable
internal fun ParkingCard(
    spot: ParkingSpot,
    address: String?,
    onNavigate: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    now: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
) {
    FootPanel(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("停車位置", color = Palette.Ink2, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Filled.Close, contentDescription = "不顯示停車位置", tint = Palette.Ink3, modifier = Modifier.size(18.dp))
            }
        }
        Text(
            address ?: "最後一趟的終點",
            color = Palette.Ink,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text("${agoText(spot.time, now, zone)} 停下", color = Palette.Ink2, fontSize = 12.sp)
        Text(
            "導航回去",
            color = Palette.Primary,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 40.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(Palette.PrimarySoft)
                .clickable(role = Role.Button, onClick = onNavigate)
                .padding(vertical = 10.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

/** 保養清單：每項的剩餘里程、「剛換好」重新算、刪除；最下面新增。 */
@Composable
internal fun MaintenanceDialog(
    statuses: List<MaintenanceStatus>,
    onReset: (MaintenanceItem) -> Unit,
    onDelete: (MaintenanceItem) -> Unit,
    onAdd: (name: String, intervalKm: Int, startKm: Double) -> Unit,
    onDismiss: () -> Unit,
) {
    var adding by remember { mutableStateOf(statuses.isEmpty()) }
    var name by remember { mutableStateOf(Maintenance.PRESETS.first().first) }
    var interval by remember { mutableStateOf(Maintenance.PRESETS.first().second.toString()) }
    var ridden by remember { mutableStateOf("0") }
    val intervalKm = interval.toIntOrNull()?.takeIf { it > 0 }
    val riddenKm = ridden.toDoubleOrNull()?.takeIf { it >= 0 }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color.White,
        title = { Text(if (adding) "加保養提醒" else "保養", color = Palette.Ink) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!adding) {
                    statuses.forEachIndexed { i, s ->
                        if (i > 0) HorizontalDivider(color = Palette.Well)
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(remainingText(s), color = if (s.due) Palette.DangerInk else Palette.Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            MaintenanceBar(s)
                            Text(
                                "已騎 %,d / %,d 公里".format(Locale.US, s.riddenKm.roundToInt(), s.item.intervalKm),
                                color = Palette.Ink2,
                                fontSize = 13.sp,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = { onReset(s.item) }) { Text("剛換好", color = Palette.Primary) }
                                TextButton(onClick = { onDelete(s.item) }) { Text("刪除", color = Palette.DangerInk) }
                            }
                        }
                    }
                    Text(
                        "里程用足跡自動累計，平均時速 12 公里以下的足跡（走路、爬山）不算。沒記錄的那幾趟不會算進去。",
                        color = Palette.Ink2,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                } else {
                    PresetChips(name) { preset ->
                        name = preset.first
                        interval = preset.second.toString()
                    }
                    OutlinedTextField(name, { name = it }, label = { Text("項目") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(
                        interval,
                        { interval = it.filter(Char::isDigit).take(6) },
                        label = { Text("每幾公里一次") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        ridden,
                        { ridden = it.filter(Char::isDigit).take(6) },
                        label = { Text("上次換到現在大約騎了幾公里") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("剛換好就填 0。之後的里程用足跡自動累計。", color = Palette.Ink2, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            if (adding) {
                TextButton(
                    enabled = name.isNotBlank() && intervalKm != null && riddenKm != null,
                    onClick = {
                        onAdd(name, intervalKm!!, riddenKm!!)
                        adding = false
                    },
                ) { Text("加入", color = Palette.Primary) }
            } else {
                TextButton(onClick = { adding = true }) { Text("新增項目", color = Palette.Primary) }
            }
        },
        dismissButton = {
            TextButton(onClick = { if (adding && statuses.isNotEmpty()) adding = false else onDismiss() }) {
                Text(if (adding && statuses.isNotEmpty()) "返回" else "關閉", color = Palette.Ink2)
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PresetChips(selected: String, onPick: (Pair<String, Int>) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Maintenance.PRESETS.forEach { preset ->
            val on = preset.first == selected
            Box(
                Modifier
                    .heightIn(min = 36.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (on) Palette.PrimarySoft else Palette.Well)
                    .clickable(role = Role.Button) { onPick(preset) }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(preset.first, color = if (on) Palette.Primary else Palette.Ink, fontSize = 14.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

/** 今年（[today] 那一年）的統計 */
internal fun yearStats(journeys: List<com.charlie.weather.data.Journey>, today: LocalDate, zone: ZoneId) = YearStats.of(journeys, today.year, zone)
