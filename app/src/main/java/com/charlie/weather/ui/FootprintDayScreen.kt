package com.charlie.weather.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.charlie.weather.BuildConfig
import com.charlie.weather.data.Journey
import com.charlie.weather.data.JourneyDay
import com.charlie.weather.data.JourneyMerge
import com.charlie.weather.data.PrivacyZone
import com.charlie.weather.data.SharePrivacy
import com.charlie.weather.data.TrackReplay
import com.charlie.weather.ui.theme.Palette
import com.charlie.weather.ui.theme.aurora
import java.time.ZoneId
import java.util.Locale

/**
 * 同一天好幾趟的整天頁：地圖每趟一個顏色、整天回放、合計數據、各趟（點進原本的足跡頁）。
 * 分享、匯出 GPX 是整天的；選單可以把幾趟真的合併成一趟。
 */
@Composable
fun FootprintDayScreen(
    day: JourneyDay,
    onOpenJourney: (Journey) -> Unit,
    onClose: () -> Unit,
    /** 把勾選的幾趟合併成一趟（原本的移到最近刪除） */
    onMerge: (List<Journey>) -> Unit = {},
    /** 匯出整天 GPX；[hidePrivate] 時套用隱私區 */
    onExportGpx: (hidePrivate: Boolean) -> Unit = {},
    privacyZones: List<PrivacyZone> = emptyList(),
    privacyRadiusM: Int = SharePrivacy.DEFAULT_RADIUS_M,
    photoFiles: PhotoFiles = { _, _, _ -> null },
    googleMap: Boolean = BuildConfig.GOOGLE_MAPS_API_KEY.isNotBlank(),
    zone: ZoneId = ZoneId.systemDefault(),
    /** 回放一開始的進度（截圖測試用） */
    initialReplayProgress: Float = 0f,
    /** 一打開就顯示合併對話框（截圖測試用） */
    initialMerging: Boolean = false,
) {
    val points = remember(day) { day.points }
    val legStarts = remember(day) { day.legStarts }
    val replay = remember(points) { TrackReplay.of(points) }
    val key = day.journeys.joinToString { it.id }
    var replayProgress by remember(key) { mutableFloatStateOf(initialReplayProgress) }
    var replaying by remember(key) { mutableStateOf(false) }
    var replaySpeed by remember(key) { mutableIntStateOf(1) }
    LaunchedEffect(replaying, replaySpeed, replay) {
        if (!replaying || replay == null) return@LaunchedEffect
        if (replayProgress >= 1f) replayProgress = 0f
        var last = withFrameNanos { it }
        while (replayProgress < 1f) {
            val now = withFrameNanos { it }
            replayProgress = (replayProgress + (now - last) / 1_000_000f * replaySpeed / replay.playbackMs).coerceAtMost(1f)
            last = now
        }
        replaying = false
    }
    val replayFrame = replay?.takeIf { replaying || replayProgress in 0.0001f..0.9999f }?.at(replayProgress.toDouble())
    var menu by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    var merging by remember(key) { mutableStateOf(initialMerging) }
    val date = day.date
    Column(
        Modifier
            .fillMaxSize()
            .aurora()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    "${date.year}/${date.monthValue}/${date.dayOfMonth} ${weekdayLabel(date.dayOfWeek)}",
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    color = Palette.Ink,
                )
                Text("${day.count} 趟 · ${day.title}", color = Palette.Ink2, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = { sharing = true }) {
                Icon(Icons.Filled.Share, contentDescription = "分享整天", tint = Palette.Ink)
            }
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "更多", tint = Palette.Ink)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = Color.White) {
                    DropdownMenuItem(
                        text = { Text("匯出整天 GPX", color = Palette.Ink) },
                        onClick = {
                            menu = false
                            exporting = true
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("合併成一趟", color = Palette.Ink) },
                        onClick = {
                            menu = false
                            merging = true
                        },
                    )
                }
            }
            IconButton(onClick = onClose) {
                Icon(Icons.Filled.Close, contentDescription = "關閉", tint = Palette.Ink)
            }
        }
        TrackMap(
            points,
            googleMap = googleMap,
            modifier = Modifier.fillMaxWidth().height(300.dp).clip(RoundedCornerShape(14.dp)),
            traveled = replayFrame?.let { replay?.traveled(it) },
            legStarts = legStarts,
        )
        replay?.let { r ->
            ReplayBar(
                replay = r,
                distanceKm = day.distanceKm,
                progress = replayProgress,
                playing = replaying,
                speed = replaySpeed,
                zone = zone,
                onPlay = { replaying = !replaying },
                onSeek = {
                    replaying = false
                    replayProgress = it
                },
                onSpeed = { replaySpeed = if (replaySpeed >= 4) 1 else replaySpeed * 2 },
            )
        }
        DayStats(day)
        Text("這天的行程", color = Palette.Ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            day.journeys.forEachIndexed { i, j ->
                if (i > 0) {
                    val stop = day.stops[i - 1]
                    Text(
                        if (stop > 0) {
                            "停留 " + durationLabel(stop / 60_000) + day.journeys[i - 1].toArea?.let { " · $it" }.orEmpty()
                        } else {
                            "和上一趟時間重疊"
                        },
                        color = Palette.Ink2,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(start = 18.dp),
                    )
                }
                LegRow(i, j, zone, onClick = { onOpenJourney(j) })
            }
        }
        Text(
            "這裡只是把同一天的幾趟放在一起看，原本每一趟都還在，改名、加照片、刪除請點進那一趟。" +
                "騎乘時間不含趟與趟之間的停留。",
            color = Palette.Ink2,
            fontSize = 13.sp,
        )
        Spacer(Modifier.height(24.dp))
    }
    if (sharing) {
        // 分享卡畫整天的路線；照片分屬各趟，整天的卡片不放照片
        val whole = remember(day) {
            (JourneyMerge.merge(day.first.id, day.journeys) ?: day.first.copy(points = points, endTime = day.last.endTime, distanceKm = day.distanceKm))
                .copy(name = day.title, photos = emptyList())
        }
        ShareJourneyScreen(whole, privacyZones, privacyRadiusM, photoFiles, onClose = { sharing = false }, zone = zone)
    }
    if (exporting) {
        GpxExportDialog(
            zoneCount = privacyZones.size,
            radiusM = privacyRadiusM,
            onExport = { hide ->
                exporting = false
                onExportGpx(hide)
            },
            onDismiss = { exporting = false },
        )
    }
    if (merging) {
        MergeDialog(
            day = day,
            zone = zone,
            onMerge = {
                merging = false
                onMerge(it)
            },
            onDismiss = { merging = false },
        )
    }
}

@Composable
private fun DayStats(day: JourneyDay) {
    val cells = buildList {
        add("總距離" to "%.1f 公里".format(Locale.US, day.distanceKm))
        add("騎乘時間" to durationLabel(day.movingMs / 60_000))
        add("中途停留" to durationLabel(day.stopMs / 60_000))
        add("平均時速" to "%.0f 公里/時".format(Locale.US, day.averageKmh))
        day.climbM?.let { add("爬升" to "%.0f 公尺".format(Locale.US, it)) }
        if (day.hasWeather) add("淋雨" to if (day.rainMinutes > 0) "${day.rainMinutes} 分鐘" else "沒有")
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        cells.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (label, value) ->
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(PanelColor).padding(horizontal = 10.dp, vertical = 10.dp),
                    ) {
                        Text(label, color = Palette.Ink2, fontSize = 13.sp)
                        Text(value, color = Palette.Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun LegRow(index: Int, journey: Journey, zone: ZoneId, onClick: () -> Unit) {
    val start = journey.startDateTime(zone)
    Row(
        Modifier
            .fillMaxWidth()
            .height(androidx.compose.foundation.layout.IntrinsicSize.Min)
            .clip(RoundedCornerShape(14.dp))
            .background(PanelColor)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(6.dp).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(legColor(index)))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                "${clock(start)} ${journey.title}",
                color = Palette.Ink,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                journeyStats(journey) + (if (journey.metRain) " · 遇到雨" else "") +
                    if (journey.photos.isNotEmpty()) " · ${journey.photos.size} 張照片" else "",
                color = Palette.Ink2,
                fontSize = 13.sp,
            )
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Palette.Ink3)
    }
}

/** 勾選要合併的幾趟（預設全部）；只能合併相連、時間不重疊的兩趟以上 */
@Composable
private fun MergeDialog(day: JourneyDay, zone: ZoneId, onMerge: (List<Journey>) -> Unit, onDismiss: () -> Unit) {
    var picked by remember(day) { mutableStateOf(day.journeys.indices.toSet()) }
    val sorted = picked.sorted()
    val chosen = sorted.map { day.journeys[it] }
    val contiguous = sorted.isNotEmpty() && sorted.last() - sorted.first() + 1 == sorted.size
    val overlapping = (1 until chosen.size).any { chosen[it].startTime < chosen[it - 1].endTime }
    val problem = when {
        chosen.size < 2 -> "至少勾兩趟"
        !contiguous -> "只能合併相連的幾趟，中間不能跳過"
        overlapping -> "有兩趟時間重疊（例如匯入的 GPX 和自己記的是同一段），不能合併"
        else -> null
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color.White,
        title = { Text(if (chosen.size >= 2) "把 ${chosen.size} 趟合併成一趟？" else "合併成一趟", color = Palette.Ink) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                day.journeys.forEachIndexed { i, j ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(role = Role.Checkbox) { picked = if (i in picked) picked - i else picked + i },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = i in picked,
                            onCheckedChange = null,
                            colors = CheckboxDefaults.colors(checkedColor = legColor(i), uncheckedColor = Palette.Ink3),
                            modifier = Modifier.padding(12.dp).size(20.dp),
                        )
                        Text(
                            "${clock(j.startDateTime(zone))} ${j.title}",
                            color = Palette.Ink,
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "軌跡會接起來，中間停留算暫停，不算進騎乘時間和平均時速；照片、天氣、爬升都帶過去。" +
                        "原本的幾趟移到「最近刪除」，30 天內可以還原（還原後會和合併的那趟重複，要自己刪一筆）。",
                    color = Palette.Ink2,
                    fontSize = 14.sp,
                )
                problem?.let { Text(it, color = Palette.Danger, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
            }
        },
        confirmButton = {
            TextButton(onClick = { onMerge(chosen) }, enabled = problem == null) {
                Text("合併", color = if (problem == null) Accent else Palette.InkDisabled, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = Accent) } },
    )
}
