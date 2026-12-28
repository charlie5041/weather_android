package com.charlie.weather.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.charlie.weather.data.Journey
import com.charlie.weather.data.JourneyStore
import com.charlie.weather.ui.theme.Palette
import com.charlie.weather.ui.theme.aurora
import java.time.ZoneId

/**
 * 「最近刪除」：刪掉的足跡放 30 天，可以還原（名稱、軌跡、照片都在）或永久刪除。
 * 從足跡分頁右上角選單打開。
 */
@Composable
fun RecentlyDeletedScreen(
    items: List<JourneyStore.Deleted>,
    onRestore: (Journey) -> Unit,
    onPurge: (Journey) -> Unit,
    onClose: () -> Unit,
    now: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
) {
    var confirmPurge by remember { mutableStateOf<Journey?>(null) }
    LazyColumn(
        Modifier.fillMaxSize().aurora().statusBarsPadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 48.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = Palette.Ink)
                }
                Text("最近刪除", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Palette.Ink)
            }
            Text(
                "刪掉的足跡會在這裡放 ${JourneyStore.TRASH_DAYS} 天，之後才永久刪除。",
                color = Palette.Ink2,
                fontSize = 14.sp,
                modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
            )
        }
        if (items.isEmpty()) {
            item {
                Text(
                    "沒有最近刪除的足跡",
                    color = Palette.Ink2,
                    fontSize = 15.sp,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(PanelColor).padding(20.dp),
                )
            }
        }
        items(items, key = { it.journey.id }) { d ->
            val j = d.journey
            val start = j.startDateTime(zone)
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(PanelColor).padding(start = 12.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TrackSilhouette(j.points, Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)).background(Palette.Well).padding(8.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(j.title, color = Palette.Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${start.monthValue}/${start.dayOfMonth} ${weekdayLabel(start.dayOfWeek)} · " + journeyStats(j),
                        color = Palette.Ink2,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text("${JourneyStore.trashDaysLeft(d.deletedAt, now)} 天後永久刪除", color = Palette.Ink2, fontSize = 13.sp)
                    Row {
                        TextButton(onClick = { onRestore(j) }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text("還原", color = Accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        }
                        TextButton(onClick = { confirmPurge = j }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text("永久刪除", color = Palette.Danger, fontSize = 15.sp)
                        }
                    }
                }
            }
        }
    }
    confirmPurge?.let { j ->
        AlertDialog(
            onDismissRequest = { confirmPurge = null },
            containerColor = Color.White,
            title = { Text("永久刪除「${j.title}」？", color = Palette.Ink) },
            text = { Text("路線和加入的照片副本都會刪掉，找不回來。相簿裡的照片不受影響。", color = Palette.Ink2) },
            confirmButton = {
                TextButton(onClick = {
                    confirmPurge = null
                    onPurge(j)
                }) { Text("永久刪除", color = Palette.Danger) }
            },
            dismissButton = { TextButton(onClick = { confirmPurge = null }) { Text("取消", color = Accent) } },
        )
    }
}
