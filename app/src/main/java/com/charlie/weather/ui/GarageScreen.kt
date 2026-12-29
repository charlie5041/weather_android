package com.charlie.weather.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.charlie.weather.data.CarRecord
import com.charlie.weather.data.FuelEconomy
import com.charlie.weather.data.Garage
import com.charlie.weather.data.GarageData
import com.charlie.weather.data.Maintenance
import com.charlie.weather.data.MaintenanceItem
import com.charlie.weather.data.MaintenanceStatus
import com.charlie.weather.data.RecordKind
import com.charlie.weather.ui.theme.Palette
import com.charlie.weather.ui.theme.aurora
import com.charlie.weather.ui.theme.glass
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.roundToInt

enum class GarageTab(val label: String) { MAINTENANCE("保養"), RECORDS("紀錄"), COSTS("費用") }

/** 愛車頁上打開的表單 */
private sealed interface GarageSheet {
    data object AddMenu : GarageSheet
    data class Fuel(val record: CarRecord?) : GarageSheet
    data class Service(val record: CarRecord?, val preselect: Set<String> = emptySet()) : GarageSheet
    data class Expense(val record: CarRecord?) : GarageSheet
    data class Item(val itemId: String) : GarageSheet
    data object NewItem : GarageSheet
    data object Odometer : GarageSheet
    data object Rename : GarageSheet
}

/** 算好給畫面用的數字 */
data class GarageSummary(
    val odometerKm: Double?,
    /** 最後一次填里程之後怎麼估計的（足跡或平均每天推算）；沒設定里程表時為 null */
    val estimate: com.charlie.weather.data.OdometerEstimate?,
    val statuses: List<MaintenanceStatus>,
    val economy: List<FuelEconomy>,
    val averageKmPerLiter: Double?,
    val fuelCostPerKm: Double?,
)

fun garageSummary(data: GarageData, journeys: List<com.charlie.weather.data.Journey>, now: Long = System.currentTimeMillis()): GarageSummary {
    val estimate = Garage.estimate(data, journeys, now)
    val odo = estimate?.km
    val economy = Garage.economy(data.records)
    return GarageSummary(
        odometerKm = odo,
        estimate = estimate,
        statuses = Maintenance.statuses(data.items, journeys, odo, now),
        economy = economy,
        averageKmPerLiter = Garage.averageKmPerLiter(economy),
        fuelCostPerKm = Garage.fuelCostPerKm(economy),
    )
}

/**
 * 「愛車」頁：里程表、油耗、保養進度、加油／保養／費用紀錄與花費統計。
 * 從足跡分頁的愛車卡片打開。參考愛車99：上面是油耗儀表與里程，下面三個分頁，底部「新增紀錄」。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GarageScreen(
    data: GarageData,
    summary: GarageSummary,
    onClose: () -> Unit,
    onChange: (GarageData) -> Unit,
    journeys: List<com.charlie.weather.data.Journey>,
    initialTab: GarageTab = GarageTab.MAINTENANCE,
    today: LocalDate = LocalDate.now(),
    zone: ZoneId = ZoneId.systemDefault(),
) {
    var tab by rememberSaveable { mutableStateOf(initialTab) }
    var sheet by remember { mutableStateOf<GarageSheet?>(null) }
    var confirmDelete by remember { mutableStateOf<MaintenanceItem?>(null) }
    val monthCost = remember(data.records, today, zone) { Garage.monthlyCost(data.records, today.year, zone) }

    Box(Modifier.fillMaxSize().aurora()) {
        LazyColumn(
            Modifier.fillMaxSize().statusBarsPadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 120.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "header") {
                GarageHeader(data.vehicleName, onClose = onClose, onRename = { sheet = GarageSheet.Rename })
            }
            item(key = "hero") {
                GarageHero(
                    summary = summary,
                    odometerAt = data.odometer?.at,
                    onEditOdometer = { sheet = GarageSheet.Odometer },
                    zone = zone,
                    today = today,
                )
            }
            item(key = "tiles") {
                GarageTiles(summary, monthCost[today.monthValue - 1].total)
            }
            item(key = "tabs") { GarageTabs(tab) { tab = it } }
            when (tab) {
                GarageTab.MAINTENANCE -> {
                    item(key = "items") {
                        MaintenanceList(
                            statuses = summary.statuses,
                            hasOdometer = summary.odometerKm != null,
                            onOpen = { sheet = GarageSheet.Item(it.item.id) },
                            onAdd = { sheet = GarageSheet.NewItem },
                        )
                    }
                }
                GarageTab.RECORDS -> {
                    val economyById = summary.economy.associateBy { it.recordId }
                    val groups = data.records.groupBy { YearMonth.from(Instant.ofEpochMilli(it.time).atZone(zone)) }
                    if (groups.isEmpty()) {
                        item(key = "empty") {
                            EmptyCard("還沒有紀錄", "按下面的「新增紀錄」記第一筆加油。加滿兩次、都填里程，就算得出油耗。")
                        }
                    }
                    groups.forEach { (month, list) ->
                        item(key = "m$month") {
                            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.Bottom) {
                                Text(
                                    if (month.year == today.year) "${month.monthValue} 月" else "${month.year} 年 ${month.monthValue} 月",
                                    color = Palette.Ink,
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f),
                                )
                                Text("共 ${money(list.sumOf { it.cost })}", color = Palette.Ink2, fontSize = 14.sp)
                            }
                        }
                        items(list, key = { it.id }) { r ->
                            RecordRow(r, economyById[r.id], zone) {
                                sheet = when (r.kind) {
                                    RecordKind.FUEL -> GarageSheet.Fuel(r)
                                    RecordKind.SERVICE -> GarageSheet.Service(r)
                                    RecordKind.EXPENSE -> GarageSheet.Expense(r)
                                }
                            }
                        }
                    }
                }
                GarageTab.COSTS -> {
                    item(key = "costs") { CostSummary(today.year, monthCost, today.monthValue) }
                    item(key = "fuelStats") { FuelStats(data.records, summary, today.year, zone) }
                }
            }
        }

        AddRecordButton(Modifier.align(Alignment.BottomCenter)) { sheet = GarageSheet.AddMenu }
    }

    val current = sheet
    if (current != null) {
        val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { sheet = null },
            sheetState = state,
            containerColor = Color.White,
        ) {
            Column(Modifier.navigationBarsPadding().imePadding()) {
                when (current) {
                    GarageSheet.AddMenu -> AddRecordMenu(
                        onPick = { kind ->
                            sheet = when (kind) {
                                RecordKind.FUEL -> GarageSheet.Fuel(null)
                                RecordKind.SERVICE -> GarageSheet.Service(null)
                                RecordKind.EXPENSE -> GarageSheet.Expense(null)
                            }
                        },
                        onOdometer = { sheet = GarageSheet.Odometer },
                    )
                    is GarageSheet.Fuel -> FuelForm(
                        initial = current.record,
                        odometerKm = summary.odometerKm,
                        lastFuel = Garage.lastFuel(data.records),
                        lastPrice = { Garage.lastPrice(data.records, it) },
                        today = today,
                        zone = zone,
                        onSave = { r ->
                            onChange(if (current.record == null) Garage.addRecord(data, journeys, r) else Garage.updateRecord(data, journeys, r))
                            sheet = null
                            tab = GarageTab.RECORDS
                        },
                        onDelete = current.record?.let { r -> { onChange(Garage.deleteRecord(data, r.id)); sheet = null } },
                    )
                    is GarageSheet.Service -> ServiceForm(
                        initial = current.record,
                        items = summary.statuses.map { it.item },
                        preselect = current.preselect,
                        odometerKm = summary.odometerKm,
                        today = today,
                        zone = zone,
                        onSave = { r, ids ->
                            onChange(if (current.record == null) Garage.addRecord(data, journeys, r, ids) else Garage.updateRecord(data, journeys, r))
                            sheet = null
                        },
                        onDelete = current.record?.let { r -> { onChange(Garage.deleteRecord(data, r.id)); sheet = null } },
                    )
                    is GarageSheet.Expense -> ExpenseForm(
                        initial = current.record,
                        odometerKm = summary.odometerKm,
                        today = today,
                        zone = zone,
                        onSave = { r ->
                            onChange(if (current.record == null) Garage.addRecord(data, journeys, r) else Garage.updateRecord(data, journeys, r))
                            sheet = null
                            tab = GarageTab.RECORDS
                        },
                        onDelete = current.record?.let { r -> { onChange(Garage.deleteRecord(data, r.id)); sheet = null } },
                    )
                    is GarageSheet.Item -> {
                        val status = summary.statuses.firstOrNull { it.item.id == current.itemId }
                        if (status == null) {
                            LaunchedEffect(current) { sheet = null }
                        } else {
                            ItemSheet(
                                status = status,
                                lastService = data.records.firstOrNull { it.kind == RecordKind.SERVICE && status.item.name in it.items },
                                zone = zone,
                                onServiced = { sheet = GarageSheet.Service(null, setOf(status.item.id)) },
                                onResetOnly = {
                                    val odo = summary.odometerKm
                                    onChange(data.copy(items = data.items.map { if (it.id == status.item.id) Maintenance.reset(it, odometerKm = odo) else it }))
                                    sheet = null
                                },
                                onSave = { updated ->
                                    onChange(data.copy(items = data.items.map { if (it.id == updated.id) updated else it }))
                                    sheet = null
                                },
                                onDelete = { confirmDelete = status.item },
                            )
                        }
                    }
                    GarageSheet.NewItem -> NewItemForm(
                        existing = data.items.map { it.name }.toSet(),
                        onAdd = { name, interval, days, ridden, daysAgo ->
                            onChange(
                                data.copy(
                                    items = data.items + Maintenance.create(
                                        name, interval, ridden, odometerKm = summary.odometerKm, intervalDays = days, daysAgo = daysAgo,
                                    ),
                                ),
                            )
                            sheet = null
                        },
                    )
                    GarageSheet.Odometer -> OdometerForm(summary.odometerKm) { km ->
                        onChange(Garage.setOdometer(data, journeys, km))
                        sheet = null
                    }
                    GarageSheet.Rename -> RenameForm(data.vehicleName) { name ->
                        onChange(data.copy(vehicleName = name.trim()))
                        sheet = null
                    }
                }
            }
        }
    }
    confirmDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            containerColor = Color.White,
            title = { Text("刪除「${item.name}」？", color = Palette.Ink) },
            text = { Text("只刪掉這個提醒，保養紀錄會留著。", color = Palette.Ink2) },
            confirmButton = {
                TextButton(onClick = {
                    onChange(data.copy(items = data.items.filterNot { it.id == item.id }))
                    confirmDelete = null
                    sheet = null
                }) { Text("刪除", color = Palette.Danger) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("取消", color = Palette.Ink2) } },
        )
    }
}

// ---------------- 上半部：標題、油耗與里程、三個小卡 ----------------

@Composable
private fun GarageHeader(name: String, onClose: () -> Unit, onRename: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onClose) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = Palette.Ink)
        }
        Row(
            Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable(role = Role.Button, onClickLabel = "改車名", onClick = onRename)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                name.ifBlank { "我的車" },
                color = Palette.Ink,
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(Modifier.width(6.dp))
            Icon(Icons.Filled.Edit, contentDescription = null, tint = Palette.Ink3, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun GarageHero(summary: GarageSummary, odometerAt: Long?, onEditOdometer: () -> Unit, zone: ZoneId, today: LocalDate) {
    Row(
        Modifier.fillMaxWidth().glass(strong = true).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FuelGauge(summary.averageKmPerLiter, summary.economy.lastOrNull()?.kmPerLiter, Modifier.size(132.dp))
        Spacer(Modifier.width(16.dp))
        Column(
            Modifier
                .weight(1f)
                .clip(RoundedCornerShape(14.dp))
                .clickable(role = Role.Button, onClickLabel = "修改里程", onClick = onEditOdometer)
                .padding(vertical = 4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("里程", color = Palette.Ink2, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(4.dp))
                Icon(Icons.Filled.Edit, contentDescription = null, tint = Palette.Ink3, modifier = Modifier.size(16.dp))
            }
            val odo = summary.odometerKm
            if (odo == null) {
                Text("設定里程表", color = Palette.Primary, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 6.dp))
                Text("填一次目前的里程，之後足跡自動往上加；加油時填里程會再校正。", color = Palette.Ink2, fontSize = 12.sp, lineHeight = 16.sp)
            } else {
                val est = summary.estimate
                Row(verticalAlignment = Alignment.Bottom) {
                    if (est?.approximate == true) {
                        Text("約 ", color = Palette.Ink2, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 6.dp))
                    }
                    Text(
                        "%,d".format(Locale.US, odo.roundToInt()),
                        color = Palette.Ink,
                        fontSize = 36.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 40.sp,
                        maxLines = 1,
                    )
                    Text(" 公里", color = Palette.Ink2, fontSize = 14.sp, modifier = Modifier.padding(bottom = 6.dp))
                }
                Text(
                    buildString {
                        append(odometerAt?.let { dayLabel(it, today, zone) + " " } ?: "")
                        append("填的里程")
                        if (est != null && est.approximate) {
                            if (est.usesRate) {
                                append("＋推算 %,d 公里（平均每天 %,d）".format(Locale.US, est.addedKm.roundToInt(), est.dailyKm!!.roundToInt()))
                            } else {
                                append("＋足跡 %,d 公里".format(Locale.US, est.addedKm.roundToInt()))
                            }
                        }
                    },
                    color = Palette.Ink2,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                )
                if (est?.stale == true) {
                    Text(
                        "很久沒填了，看一下儀表板，點這裡校正",
                        color = Palette.Warn,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 16.sp,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }
    }
}

/** 油耗儀表：270° 的圓弧，中間是平均油耗；一格滿弧代表 50 公里／公升 */
@Composable
private fun FuelGauge(average: Double?, latest: Double?, modifier: Modifier = Modifier) {
    val fraction = ((average ?: 0.0) / GAUGE_MAX_KMPL).coerceIn(0.0, 1.0).toFloat()
    Box(
        modifier.semantics {
            contentDescription = average?.let { "平均油耗每公升 %.1f 公里".format(Locale.US, it) } ?: "還算不出油耗"
        },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 11.dp.toPx()
            val inset = stroke / 2
            val arcSize = Size(size.width - stroke, size.height - stroke)
            drawArc(Palette.Track, 135f, 270f, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
            if (fraction > 0f) {
                drawArc(
                    Brush.sweepGradient(listOf(Palette.Rain, Palette.Primary, Palette.Rain)),
                    135f,
                    270f * fraction,
                    false,
                    Offset(inset, inset),
                    arcSize,
                    style = Stroke(stroke, cap = StrokeCap.Round),
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                average?.let { "%.1f".format(Locale.US, it) } ?: "--",
                color = Palette.Ink,
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 30.sp,
            )
            Text("公里/公升", color = Palette.Ink2, fontSize = 12.sp)
            Spacer(Modifier.height(4.dp))
            Icon(FuelIcon, contentDescription = null, tint = Palette.Primary, modifier = Modifier.size(20.dp))
            Text(
                latest?.let { "最近 %.1f".format(Locale.US, it) } ?: "加滿兩次後算",
                color = Palette.Ink3,
                fontSize = 11.sp,
            )
        }
    }
}

private const val GAUGE_MAX_KMPL = 50.0

@Composable
private fun GarageTiles(summary: GarageSummary, monthTotal: Int) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val top = summary.statuses.firstOrNull()
        Tile(
            label = top?.item?.name?.let { "下次$it" } ?: "保養",
            value = when {
                top == null -> "--"
                top.due -> "到期了"
                top.daysFirst -> "${top.daysLeft}"
                else -> "%,d".format(Locale.US, top.remainingKm.roundToInt())
            },
            unit = when {
                top == null || top.due -> ""
                top.daysFirst -> "天"
                else -> "公里"
            },
            color = when {
                top == null -> Palette.Ink3
                top.due -> Palette.DangerInk
                top.soon -> Palette.Warn
                else -> Palette.Ink
            },
            modifier = Modifier.weight(1f).fillMaxHeight(),
        )
        Tile("本月花費", "%,d".format(Locale.US, monthTotal), "元", modifier = Modifier.weight(1f).fillMaxHeight())
        Tile(
            "每公里油錢",
            summary.fuelCostPerKm?.let { "%.1f".format(Locale.US, it) } ?: "--",
            if (summary.fuelCostPerKm != null) "元" else "",
            color = if (summary.fuelCostPerKm != null) Palette.Ink else Palette.Ink3,
            modifier = Modifier.weight(1f).fillMaxHeight(),
        )
    }
}

@Composable
private fun Tile(label: String, value: String, unit: String, modifier: Modifier = Modifier, color: Color = Palette.Ink) {
    Column(
        modifier.glass(RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(label, color = Palette.Ink2, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, color = color, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            if (unit.isNotEmpty()) Text(unit, color = Palette.Ink2, fontSize = 12.sp, modifier = Modifier.padding(start = 2.dp, bottom = 3.dp))
        }
    }
}

@Composable
private fun GarageTabs(selected: GarageTab, onSelect: (GarageTab) -> Unit) {
    Row(Modifier.fillMaxWidth().glass(RoundedCornerShape(50)).padding(4.dp)) {
        GarageTab.entries.forEach { t ->
            val on = t == selected
            Text(
                t.label,
                color = if (on) Palette.Primary else Palette.Ink2,
                fontSize = 16.sp,
                fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (on) Color.White else Color.Transparent)
                    .clickable(role = Role.Tab) { onSelect(t) }
                    .padding(vertical = 11.dp),
            )
        }
    }
}

@Composable
private fun AddRecordButton(modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier
            .navigationBarsPadding()
            .padding(bottom = 20.dp)
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(50))
            .background(Palette.Accent)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 28.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Add, contentDescription = null, tint = Palette.OnAccent)
        Spacer(Modifier.width(8.dp))
        Text("新增紀錄", color = Palette.OnAccent, fontSize = 17.sp, fontWeight = FontWeight.Bold)
    }
}

// ---------------- 保養分頁 ----------------

@Composable
internal fun MaintenanceList(statuses: List<MaintenanceStatus>, hasOdometer: Boolean, onOpen: (MaintenanceStatus) -> Unit, onAdd: () -> Unit) {
    Column(Modifier.fillMaxWidth().glass().padding(vertical = 6.dp)) {
        if (statuses.isEmpty()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("還沒有保養項目", color = Palette.Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text("加上機油、輪胎…每隔幾公里提醒一次，快到了會在騎完時通知。", color = Palette.Ink2, fontSize = 14.sp)
            }
        }
        statuses.forEachIndexed { i, s ->
            if (i > 0) HorizontalDivider(color = Palette.Divider, modifier = Modifier.padding(start = 72.dp))
            MaintenanceRow(s) { onOpen(s) }
        }
        HorizontalDivider(color = Palette.Divider)
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .clickable(role = Role.Button, onClick = onAdd)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Add, contentDescription = null, tint = Palette.Primary)
            Spacer(Modifier.width(12.dp))
            Text("新增保養項目", color = Palette.Primary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
    }
    Text(
        if (hasOdometer) {
            "已騎＝目前里程－上次保養時的里程。目前里程是最後一次填的里程加上之後的足跡（平均時速 12 公里以下的走路、爬山不算），加油時填里程就會補上沒記錄的那幾趟。"
        } else {
            "還沒設定里程表，先用足跡累計（平均時速 12 公里以下的走路、爬山不算），沒記錄的那幾趟算不到。設定里程表、加油時填里程就準了。"
        },
        color = Palette.Ink2,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
    )
}

private fun statusColor(s: MaintenanceStatus) = when {
    s.due -> Palette.Danger
    s.soon -> Palette.Warn
    else -> Palette.Primary
}

@Composable
private fun MaintenanceRow(s: MaintenanceStatus, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClickLabel = "${s.item.name}的保養", onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(if (s.due) Palette.DangerSoft else Palette.PrimarySoft),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Build, contentDescription = null, tint = if (s.due) Palette.DangerInk else Palette.Primary, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(s.item.name, color = Palette.Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(s.item.intervalLabel, color = Palette.Ink2, fontSize = 13.sp)
            }
            ProgressBar(s.fraction.toFloat(), statusColor(s))
            Row {
                Text(s.progressLabel, color = Palette.Ink2, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Text(
                    s.remainingLabel,
                    color = when {
                        s.due -> Palette.DangerInk
                        s.soon -> Palette.Warn
                        else -> Palette.Ink
                    },
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Palette.Ink3, modifier = Modifier.padding(start = 4.dp))
    }
}

@Composable
private fun ProgressBar(fraction: Float, color: Color, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(Palette.Track)) {
        if (fraction > 0f) {
            Box(Modifier.fillMaxWidth(fraction.coerceIn(0.03f, 1f)).fillMaxHeight().clip(RoundedCornerShape(5.dp)).background(color))
        }
    }
}

// ---------------- 紀錄分頁 ----------------

@Composable
private fun EmptyCard(title: String, text: String) {
    Column(Modifier.fillMaxWidth().glass().padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, color = Palette.Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Text(text, color = Palette.Ink2, fontSize = 14.sp)
    }
}

private fun kindIcon(kind: RecordKind): ImageVector = when (kind) {
    RecordKind.FUEL -> FuelIcon
    RecordKind.SERVICE -> Icons.Filled.Build
    RecordKind.EXPENSE -> MoneyIcon
}

private fun kindTint(kind: RecordKind): Pair<Color, Color> = when (kind) {
    RecordKind.FUEL -> Palette.PrimarySoft to Palette.Primary
    RecordKind.SERVICE -> Color(0xFFFEF3C7) to Palette.Warn
    RecordKind.EXPENSE -> Palette.Well to Palette.Ink2
}

@Composable
internal fun RecordRow(r: CarRecord, economy: FuelEconomy?, zone: ZoneId, onClick: () -> Unit) {
    val t = Instant.ofEpochMilli(r.time).atZone(zone)
    Row(
        Modifier
            .fillMaxWidth()
            .glass(RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val (bg, fg) = kindTint(r.kind)
        Box(Modifier.size(40.dp).clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
            Icon(kindIcon(r.kind), contentDescription = r.kind.label, tint = fg, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(r.title, color = Palette.Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(
                    "${t.monthValue}/${t.dayOfMonth} ${weekdayLabel(t.dayOfWeek)}",
                    r.odoKm?.let { "%,d 公里".format(Locale.US, it.roundToInt()) },
                    r.liters?.let { "%.2f 公升".format(Locale.US, it) },
                    r.note.takeIf { it.isNotBlank() && r.kind != RecordKind.FUEL },
                ).joinToString(" · "),
                color = Palette.Ink2,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(money(r.cost), color = Palette.Ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            when {
                economy != null -> Text("%.1f km/L".format(Locale.US, economy.kmPerLiter), color = Palette.Primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                r.kind == RecordKind.FUEL && !r.fullTank -> Text("沒加滿", color = Palette.Ink3, fontSize = 12.sp)
            }
        }
    }
}

// ---------------- 費用分頁 ----------------

private val FuelColor = Palette.Primary
private val ServiceColor = Palette.Accent
private val ExpenseColor = Palette.Ink3

@Composable
internal fun CostSummary(year: Int, months: List<com.charlie.weather.data.MonthCost>, currentMonth: Int) {
    val fuel = months.sumOf { it.fuel }
    val service = months.sumOf { it.service }
    val expense = months.sumOf { it.expense }
    val total = fuel + service + expense
    Column(Modifier.fillMaxWidth().glass().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("$year 年花費", color = Palette.Ink2, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Text(money(total), color = Palette.Ink, fontSize = 32.sp, fontWeight = FontWeight.Bold)
        if (total > 0) {
            Row(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp))) {
                listOf(fuel to FuelColor, service to ServiceColor, expense to ExpenseColor).filter { it.first > 0 }.forEach { (v, c) ->
                    Box(Modifier.weight(v.toFloat()).fillMaxHeight().background(c))
                }
            }
        }
        Row(Modifier.fillMaxWidth()) {
            Legend("加油", fuel, FuelColor, Modifier.weight(1f))
            Legend("保養", service, ServiceColor, Modifier.weight(1f))
            Legend("其他", expense, ExpenseColor, Modifier.weight(1f))
        }
        HorizontalDivider(color = Palette.Divider)
        Text("每月", color = Palette.Ink2, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        MonthBars(months, currentMonth)
    }
}

@Composable
private fun Legend(label: String, value: Int, color: Color, modifier: Modifier = Modifier) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(6.dp))
            Text(label, color = Palette.Ink2, fontSize = 13.sp)
        }
        Text(money(value), color = Palette.Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** 12 個月的堆疊長條：加油（藍）、保養（琥珀）、其他（灰） */
@Composable
private fun MonthBars(months: List<com.charlie.weather.data.MonthCost>, currentMonth: Int) {
    val max = (months.maxOfOrNull { it.total } ?: 0).coerceAtLeast(1)
    Column {
        Canvas(Modifier.fillMaxWidth().height(120.dp)) {
            val slot = size.width / 12f
            val barW = slot * 0.56f
            months.forEachIndexed { i, m ->
                val x = slot * i + (slot - barW) / 2
                var y = size.height
                drawRoundRect(Palette.Track, Offset(x, 0f), Size(barW, size.height), CornerRadius(4.dp.toPx()))
                listOf(m.fuel to FuelColor, m.service to ServiceColor, m.expense to ExpenseColor).forEach { (v, c) ->
                    if (v <= 0) return@forEach
                    val h = size.height * v / max
                    y -= h
                    drawRect(c, Offset(x, y), Size(barW, h))
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            (1..12).forEach { m ->
                Text(
                    "$m",
                    color = if (m == currentMonth) Palette.Ink else Palette.Ink3,
                    fontWeight = if (m == currentMonth) FontWeight.Bold else FontWeight.Normal,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun FuelStats(records: List<CarRecord>, summary: GarageSummary, year: Int, zone: ZoneId) {
    val fills = records.filter { it.kind == RecordKind.FUEL && Instant.ofEpochMilli(it.time).atZone(zone).year == year }
    val liters = fills.sumOf { it.liters ?: 0.0 }
    val priced = fills.filter { it.pricePerLiter != null }
    Column(Modifier.fillMaxWidth().glass().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("$year 年加油", color = Palette.Ink2, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth()) {
            StatValue(summary.averageKmPerLiter?.let { "%.1f".format(Locale.US, it) } ?: "--", "公里/公升", "平均油耗", Modifier.weight(1f))
            StatValue(summary.fuelCostPerKm?.let { "%.2f".format(Locale.US, it) } ?: "--", "元", "每公里油錢", Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth()) {
            StatValue("${fills.size}", "次", "%.1f 公升".format(Locale.US, liters), Modifier.weight(1f))
            StatValue(
                if (priced.isEmpty()) "--" else "%.1f".format(Locale.US, priced.sumOf { it.pricePerLiter!! } / priced.size),
                "元/公升",
                "平均單價",
                Modifier.weight(1f),
            )
        }
        Text("油耗用「加滿到加滿」算：兩次加滿之間的里程 ÷ 後面那幾次加的油。沒加滿的那次會併到下一次加滿。", color = Palette.Ink2, fontSize = 12.sp, lineHeight = 17.sp)
    }
}

@Composable
private fun StatValue(value: String, unit: String, caption: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, color = Palette.Ink, fontSize = 24.sp, fontWeight = FontWeight.Bold, lineHeight = 26.sp)
            Text(" $unit", color = Palette.Ink2, fontSize = 12.sp, modifier = Modifier.padding(bottom = 3.dp))
        }
        Text(caption, color = Palette.Ink2, fontSize = 13.sp)
    }
}

// ---------------- 表單 ----------------

@Composable
private fun SheetTitle(title: String, subtitle: String? = null) {
    Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 12.dp)) {
        Text(title, color = Palette.Ink, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        subtitle?.let { Text(it, color = Palette.Ink2, fontSize = 14.sp) }
    }
}

/** 新增紀錄：保養、加油、費用三個大格，下面一列改里程 */
@Composable
internal fun AddRecordMenu(onPick: (RecordKind) -> Unit, onOdometer: () -> Unit) {
    Column(Modifier.padding(bottom = 16.dp)) {
        SheetTitle("新增紀錄", "記錄這台車發生的事")
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MenuTile(FuelIcon, "加油", "油量、金額", Palette.PrimarySoft, Palette.Primary, Modifier.weight(1f).fillMaxHeight()) { onPick(RecordKind.FUEL) }
            MenuTile(Icons.Filled.Build, "保養", "機油、耗材", Color(0xFFFEF3C7), Palette.Warn, Modifier.weight(1f).fillMaxHeight()) { onPick(RecordKind.SERVICE) }
            MenuTile(MoneyIcon, "費用", "停車、規費", Palette.Well, Palette.Ink2, Modifier.weight(1f).fillMaxHeight()) { onPick(RecordKind.EXPENSE) }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 12.dp)
                .heightIn(min = 56.dp)
                .clickable(role = Role.Button, onClick = onOdometer)
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Edit, contentDescription = null, tint = Palette.Ink2)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text("更新里程表", color = Palette.Ink, fontSize = 16.sp)
                Text("照儀表板上的數字填", color = Palette.Ink2, fontSize = 13.sp)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Palette.Ink3)
        }
    }
}

@Composable
private fun MenuTile(icon: ImageVector, title: String, subtitle: String, bg: Color, fg: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier
            .clip(RoundedCornerShape(18.dp))
            .background(bg)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(30.dp))
        Column {
            Text(title, color = Palette.Ink, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(subtitle, color = Palette.Ink2, fontSize = 13.sp)
        }
    }
}

@Composable
private fun FormColumn(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) { content() }
}

@Composable
private fun NumberField(value: String, onChange: (String) -> Unit, label: String, suffix: String? = null, decimal: Boolean = true, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value = value,
        onValueChange = { v -> onChange(v.filter { it.isDigit() || (decimal && it == '.') }.take(9)) },
        label = { Text(label) },
        suffix = suffix?.let { { Text(it) } },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number),
        modifier = modifier.fillMaxWidth(),
    )
}

/**
 * 里程表讀數：空白開始，旁邊顯示估計值，按「用估計值」才帶入（等於確認過）。
 * [estimateKm] 為 null 時不顯示估計（例如修改舊紀錄）。
 */
@Composable
private fun OdoField(value: String, onChange: (String) -> Unit, estimateKm: Double?, emptyHint: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        NumberField(value, onChange, "里程表（看儀表板填）", "公里", decimal = false)
        if (estimateKm != null && value.isBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "估計約 %,d 公里，$emptyHint".format(Locale.US, estimateKm.roundToInt()),
                    color = Palette.Ink2,
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { onChange(estimateKm.roundToInt().toString()) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("用估計值", color = Palette.Primary, fontSize = 14.sp)
                }
            }
        }
    }
}

@Composable
private fun SaveRow(enabled: Boolean, onSave: () -> Unit, onDelete: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onDelete != null) {
            TextButton(onClick = onDelete, modifier = Modifier.heightIn(min = 48.dp)) { Text("刪除這筆", color = Palette.DangerInk, fontSize = 16.sp) }
        }
        Spacer(Modifier.weight(1f))
        Text(
            "儲存",
            color = if (enabled) Palette.OnAccent else Palette.InkDisabled,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .heightIn(min = 52.dp)
                .width(140.dp)
                .clip(RoundedCornerShape(50))
                .background(if (enabled) Palette.Accent else Palette.Well)
                .clickable(enabled = enabled, role = Role.Button, onClick = onSave)
                .padding(vertical = 14.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> ChoiceChips(options: List<T>, selected: (T) -> Boolean, label: (T) -> String, onPick: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { o ->
            val on = selected(o)
            Row(
                Modifier
                    .heightIn(min = 40.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (on) Palette.PrimarySoft else Palette.Well)
                    .then(if (on) Modifier.border(1.dp, Palette.Primary, RoundedCornerShape(50)) else Modifier)
                    .clickable(role = Role.Checkbox) { onPick(o) }
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (on) {
                    Icon(Icons.Filled.Check, contentDescription = null, tint = Palette.Primary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                }
                Text(label(o), color = if (on) Palette.Primary else Palette.Ink, fontSize = 15.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

/** 日期：預設今天，點了選別天（選今天時用現在的時間，其他天用中午） */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateField(time: Long, today: LocalDate, zone: ZoneId, onChange: (Long) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.Well)
            .clickable(role = Role.Button, onClickLabel = "改日期") { open = true }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.DateRange, contentDescription = null, tint = Palette.Ink2, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text(dayLabel(time, today, zone, withWeekday = true), color = Palette.Ink, fontSize = 16.sp, modifier = Modifier.weight(1f))
        Text("改日期", color = Palette.Primary, fontSize = 14.sp)
    }
    if (open) {
        val date = Instant.ofEpochMilli(time).atZone(zone).toLocalDate()
        val state = rememberDatePickerState(initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { ms ->
                        val picked = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
                        onChange(
                            if (picked == today) System.currentTimeMillis() else picked.atTime(LocalTime.NOON).atZone(zone).toInstant().toEpochMilli(),
                        )
                    }
                    open = false
                }) { Text("確定", color = Palette.Primary) }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text("取消", color = Palette.Ink2) } },
        ) { DatePicker(state) }
    }
}

private fun String.num(): Double? = toDoubleOrNull()?.takeIf { it > 0 }
private fun Double.plain(decimals: Int): String =
    if (decimals == 0) roundToInt().toString() else "%.${decimals}f".format(Locale.US, this).trimEnd('0').trimEnd('.')

/**
 * 加油：單價、公升、金額三個填兩個，第三個自動算（最久沒動的那一格是自動算的）。
 * 里程照儀表板填（估計值只顯示在旁邊，按一下才帶入）；沒填的那次不算油耗、也不校正里程表。
 */
@Composable
internal fun FuelForm(
    initial: CarRecord?,
    odometerKm: Double?,
    lastFuel: String?,
    lastPrice: (String?) -> Double?,
    today: LocalDate,
    zone: ZoneId,
    onSave: (CarRecord) -> Unit,
    onDelete: (() -> Unit)?,
) {
    val base = remember { initial ?: Garage.newRecord(RecordKind.FUEL) }
    var time by remember { mutableStateOf(base.time) }
    var fuel by remember { mutableStateOf(initial?.fuel ?: lastFuel ?: "95") }
    var price by remember { mutableStateOf((initial?.pricePerLiter ?: lastPrice(fuel))?.plain(1).orEmpty()) }
    var liters by remember { mutableStateOf(initial?.liters?.plain(2).orEmpty()) }
    var cost by remember { mutableStateOf(initial?.cost?.takeIf { it > 0 }?.toString().orEmpty()) }
    var odo by remember { mutableStateOf(initial?.odoKm?.roundToInt()?.toString().orEmpty()) }
    var full by remember { mutableStateOf(initial?.fullTank ?: true) }
    var note by remember { mutableStateOf(initial?.note.orEmpty()) }
    // 最近改過的排後面；第一格是自動算的
    val order = remember { mutableStateListOf("liters", "price", "cost") }
    fun recompute() {
        val p = price.num()
        val l = liters.num()
        val c = cost.num()
        when (order.first()) {
            "liters" -> if (p != null && c != null) liters = (c / p).plain(2)
            "price" -> if (l != null && c != null) price = (c / l).plain(1)
            "cost" -> if (p != null && l != null) cost = (p * l).roundToInt().toString()
        }
    }
    fun touched(field: String) {
        order.remove(field)
        order.add(field)
        recompute()
    }
    Column {
        SheetTitle(if (initial == null) "加油" else "修改加油")
        FormColumn {
            DateField(time, today, zone) { time = it }
            ChoiceChips(Garage.FUELS, { it == fuel }, { if (it == "柴油") it else "$it 無鉛" }) {
                fuel = it
                if (initial == null) lastPrice(it)?.let { p -> price = p.plain(1); touched("price") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NumberField(price, { price = it; touched("price") }, "單價", "元/公升", modifier = Modifier.weight(1f))
                NumberField(liters, { liters = it; touched("liters") }, "公升", "公升", modifier = Modifier.weight(1f))
            }
            NumberField(cost, { cost = it; touched("cost") }, "金額", "元", decimal = false)
            OdoField(odo, { odo = it }, odometerKm.takeIf { initial == null }, "沒填這次不算油耗")
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(role = Role.Switch) { full = !full }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("加滿", color = Palette.Ink, fontSize = 16.sp)
                    Text("兩次加滿之間才算得出油耗", color = Palette.Ink2, fontSize = 13.sp)
                }
                Switch(full, { full = it }, colors = SwitchDefaults.colors(checkedTrackColor = Palette.Primary, checkedThumbColor = Color.White))
            }
            OutlinedTextField(note, { note = it.take(60) }, label = { Text("備註（加油站…）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            val l = liters.num()
            val c = cost.toIntOrNull() ?: 0
            SaveRow(
                enabled = l != null || c > 0,
                onSave = {
                    onSave(
                        base.copy(
                            time = time,
                            fuel = fuel,
                            pricePerLiter = price.num(),
                            liters = l,
                            cost = c,
                            odoKm = odo.num(),
                            fullTank = full,
                            note = note.trim(),
                        ),
                    )
                },
                onDelete = onDelete,
            )
        }
    }
}

/** 保養：勾這次換了哪些項目（存檔後這些項目從這次的里程重新算）、金額、里程、店家 */
@Composable
internal fun ServiceForm(
    initial: CarRecord?,
    items: List<MaintenanceItem>,
    preselect: Set<String>,
    odometerKm: Double?,
    today: LocalDate,
    zone: ZoneId,
    onSave: (CarRecord, Set<String>) -> Unit,
    onDelete: (() -> Unit)?,
) {
    val base = remember { initial ?: Garage.newRecord(RecordKind.SERVICE) }
    var time by remember { mutableStateOf(base.time) }
    val picked = remember {
        mutableStateListOf<String>().apply {
            addAll(initial?.items?.mapNotNull { n -> items.firstOrNull { it.name == n }?.id } ?: preselect)
        }
    }
    var cost by remember { mutableStateOf(initial?.cost?.takeIf { it > 0 }?.toString().orEmpty()) }
    var odo by remember { mutableStateOf(initial?.odoKm?.roundToInt()?.toString().orEmpty()) }
    var note by remember { mutableStateOf(initial?.note.orEmpty()) }
    // 修改舊紀錄時，原本記的項目可能已經刪掉，名稱照樣留著
    val orphanNames = initial?.items?.filter { n -> items.none { it.name == n } }.orEmpty()
    Column {
        SheetTitle(if (initial == null) "保養" else "修改保養", if (initial == null && items.isNotEmpty()) "勾選的項目會從這次重新算里程" else null)
        FormColumn {
            DateField(time, today, zone) { time = it }
            if (items.isNotEmpty()) {
                Text("這次換了", color = Palette.Ink2, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                ChoiceChips(items, { it.id in picked }, { it.name }) { item ->
                    if (item.id in picked) picked.remove(item.id) else picked.add(item.id)
                }
            }
            NumberField(cost, { cost = it }, "金額", "元", decimal = false)
            OdoField(odo, { odo = it }, odometerKm.takeIf { initial == null }, "沒填就用估計的里程重新算保養")
            OutlinedTextField(note, { note = it.take(80) }, label = { Text("店家、其他項目") }, modifier = Modifier.fillMaxWidth())
            val c = cost.toIntOrNull() ?: 0
            SaveRow(
                enabled = picked.isNotEmpty() || c > 0 || note.isNotBlank(),
                onSave = {
                    val ids = picked.toSet()
                    onSave(
                        base.copy(
                            time = time,
                            items = items.filter { it.id in ids }.map { it.name } + orphanNames,
                            cost = c,
                            odoKm = odo.num(),
                            note = note.trim(),
                        ),
                        ids,
                    )
                },
                onDelete = onDelete,
            )
        }
    }
}

/** 其他費用：類別、金額 */
@Composable
internal fun ExpenseForm(
    initial: CarRecord?,
    odometerKm: Double?,
    today: LocalDate,
    zone: ZoneId,
    onSave: (CarRecord) -> Unit,
    onDelete: (() -> Unit)?,
) {
    val base = remember { initial ?: Garage.newRecord(RecordKind.EXPENSE) }
    var time by remember { mutableStateOf(base.time) }
    var category by remember { mutableStateOf(initial?.category ?: Garage.EXPENSE_CATEGORIES.first()) }
    var cost by remember { mutableStateOf(initial?.cost?.takeIf { it > 0 }?.toString().orEmpty()) }
    var note by remember { mutableStateOf(initial?.note.orEmpty()) }
    Column {
        SheetTitle(if (initial == null) "費用" else "修改費用")
        FormColumn {
            DateField(time, today, zone) { time = it }
            ChoiceChips(Garage.EXPENSE_CATEGORIES, { it == category }, { it }) { category = it }
            NumberField(cost, { cost = it }, "金額", "元", decimal = false)
            OutlinedTextField(note, { note = it.take(60) }, label = { Text("備註") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            val c = cost.toIntOrNull() ?: 0
            SaveRow(
                enabled = c > 0,
                onSave = { onSave(base.copy(time = time, category = category, cost = c, note = note.trim(), odoKm = initial?.odoKm)) },
                onDelete = onDelete,
            )
        }
    }
}

/** 一個保養項目：進度、上次保養、記一筆保養（或只重新計算）、改名稱或週期、刪除 */
@Composable
private fun ItemSheet(
    status: MaintenanceStatus,
    lastService: CarRecord?,
    zone: ZoneId,
    onServiced: () -> Unit,
    onResetOnly: () -> Unit,
    onSave: (MaintenanceItem) -> Unit,
    onDelete: () -> Unit,
) {
    val item = status.item
    var name by remember { mutableStateOf(item.name) }
    var interval by remember { mutableStateOf(item.intervalKm.toString()) }
    var days by remember { mutableStateOf(item.intervalDays.toString()) }
    Column {
        SheetTitle(item.name, item.intervalLabel)
        FormColumn {
            ProgressBar(status.fraction.toFloat(), statusColor(status))
            Text(
                listOfNotNull(
                    if (item.byKm) "已騎 %,d 公里".format(Locale.US, status.riddenKm.roundToInt()) else null,
                    if (item.byDays) "已過 ${status.elapsedDays.toInt()} 天" else null,
                ).joinToString("、") + "，" + status.remainingLabel,
                color = if (status.due) Palette.DangerInk else Palette.Ink,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
            )
            val start = Instant.ofEpochMilli(item.lastDoneAt ?: item.since).atZone(zone)
            Text(
                buildString {
                    append("從 ${start.year}/${start.monthValue}/${start.dayOfMonth} 開始算")
                    if (item.byKm) item.lastOdoKm?.let { append("（里程 %,d）".format(Locale.US, it.roundToInt())) }
                    lastService?.let { r ->
                        val t = Instant.ofEpochMilli(r.time).atZone(zone)
                        append("。上次保養紀錄 ${t.monthValue}/${t.dayOfMonth}")
                        if (r.cost > 0) append(" ${money(r.cost)}")
                    }
                },
                color = Palette.Ink2,
                fontSize = 13.sp,
            )
            Text(
                "剛換好，記一筆保養",
                color = Palette.OnAccent,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Palette.Accent)
                    .clickable(role = Role.Button, onClick = onServiced)
                    .padding(vertical = 14.dp),
            )
            // 打氣、檢查這種不花錢的項目，不用每次都記一筆
            TextButton(onClick = onResetOnly, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text("做好了，只重新計算（不記紀錄）", color = Palette.Primary, fontSize = 15.sp)
            }
            HorizontalDivider(color = Palette.Divider)
            OutlinedTextField(name, { name = it.take(20) }, label = { Text("項目名稱") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NumberField(interval, { interval = it }, "每幾公里", "公里", decimal = false, modifier = Modifier.weight(1f))
                NumberField(days, { days = it }, "每幾天", "天", decimal = false, modifier = Modifier.weight(1f))
            }
            Text("填 0 表示不用那一種算；兩種都填時哪個先到就提醒。", color = Palette.Ink2, fontSize = 13.sp)
            val km = interval.toIntOrNull()?.takeIf { it >= 0 }
            val d = days.toIntOrNull()?.takeIf { it >= 0 }
            val valid = name.isNotBlank() && km != null && d != null && (km > 0 || d > 0)
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onDelete, modifier = Modifier.heightIn(min = 48.dp)) { Text("刪除這個提醒", color = Palette.DangerInk, fontSize = 16.sp) }
                Spacer(Modifier.weight(1f))
                TextButton(
                    enabled = valid && (name.trim() != item.name || km != item.intervalKm || d != item.intervalDays),
                    onClick = { onSave(item.copy(name = name.trim(), intervalKm = km!!, intervalDays = d!!)) },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text("儲存修改", fontSize = 16.sp) }
            }
        }
    }
}

@Composable
private fun NewItemForm(existing: Set<String>, onAdd: (name: String, km: Int, days: Int, ridden: Double, daysAgo: Int) -> Unit) {
    val presets = Maintenance.PRESETS.filter { it.name !in existing }
    val first = presets.firstOrNull() ?: Maintenance.PRESETS.first()
    var name by remember { mutableStateOf(first.name) }
    var interval by remember { mutableStateOf(first.km.toString()) }
    var days by remember { mutableStateOf(first.days.toString()) }
    var ridden by remember { mutableStateOf("0") }
    var daysAgo by remember { mutableStateOf("0") }
    Column {
        SheetTitle("新增保養項目")
        FormColumn {
            ChoiceChips(presets, { it.name == name }, { it.name }) { p ->
                name = p.name
                interval = p.km.toString()
                days = p.days.toString()
            }
            OutlinedTextField(name, { name = it.take(20) }, label = { Text("項目") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NumberField(interval, { interval = it }, "每幾公里", "公里", decimal = false, modifier = Modifier.weight(1f))
                NumberField(days, { days = it }, "每幾天", "天", decimal = false, modifier = Modifier.weight(1f))
            }
            Text("填 0 表示不用那一種算；兩種都填時哪個先到就提醒。天數到期時，沒騎車也會通知。", color = Palette.Ink2, fontSize = 13.sp, lineHeight = 18.sp)
            val km = interval.toIntOrNull()?.takeIf { it >= 0 }
            val d = days.toIntOrNull()?.takeIf { it >= 0 }
            if ((km ?: 0) > 0) NumberField(ridden, { ridden = it }, "上次換到現在大約騎了幾公里", "公里", decimal = false)
            if ((d ?: 0) > 0) NumberField(daysAgo, { daysAgo = it }, "上次是幾天前", "天前", decimal = false)
            Text("剛做好就填 0。", color = Palette.Ink2, fontSize = 13.sp)
            val r = ridden.toDoubleOrNull()?.takeIf { it >= 0 } ?: 0.0
            val ago = daysAgo.toIntOrNull()?.takeIf { it >= 0 } ?: 0
            SaveRow(
                enabled = name.isNotBlank() && km != null && d != null && (km > 0 || d > 0),
                onSave = { onAdd(name, km!!, d!!, r, ago) },
                onDelete = null,
            )
        }
    }
}

@Composable
private fun OdometerForm(current: Double?, onSave: (Double) -> Unit) {
    // 空白開始：照儀表板填，不要直接存估計值
    var km by remember { mutableStateOf("") }
    Column {
        SheetTitle("里程表", "照儀表板上的總里程填")
        FormColumn {
            NumberField(km, { km = it }, "總里程", "公里", decimal = false)
            Text(
                if (current == null) {
                    "之後的足跡會自動加上去。保養項目會換算成里程表的數字，剩餘里程不變。"
                } else {
                    "目前估計 %,d 公里。改了之後，和估計的差距（通常是沒記錄足跡的那幾趟）會算進保養里程。".format(Locale.US, current.roundToInt())
                },
                color = Palette.Ink2,
                fontSize = 13.sp,
                lineHeight = 18.sp,
            )
            val v = km.toDoubleOrNull()?.takeIf { it >= 0 }
            SaveRow(enabled = v != null, onSave = { onSave(v!!) }, onDelete = null)
        }
    }
}

@Composable
private fun RenameForm(current: String, onSave: (String) -> Unit) {
    var name by remember { mutableStateOf(current) }
    Column {
        SheetTitle("車名")
        FormColumn {
            OutlinedTextField(name, { name = it.take(20) }, label = { Text("例如 Z650、通勤小車") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            SaveRow(enabled = true, onSave = { onSave(name) }, onDelete = null)
        }
    }
}

// ---------------- 小工具 ----------------

internal fun money(v: Int): String = "$%,d".format(Locale.US, v)

private fun dayLabel(time: Long, today: LocalDate, zone: ZoneId, withWeekday: Boolean = false): String {
    val d = Instant.ofEpochMilli(time).atZone(zone).toLocalDate()
    val md = if (d.year == today.year) "${d.monthValue}/${d.dayOfMonth}" else "${d.year}/${d.monthValue}/${d.dayOfMonth}"
    val rel = when (d) {
        today -> "今天"
        today.minusDays(1) -> "昨天"
        else -> null
    }
    return when {
        withWeekday -> listOfNotNull(rel, md, weekdayLabel(d.dayOfWeek)).joinToString(" ")
        else -> rel ?: md
    }
}

private fun pathIcon(name: String, pathData: String): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
        addPath(addPathNodes(pathData), fill = SolidColor(Color.Black))
    }.build()

/** Material Symbols「local_gas_station」（Apache 2.0） */
internal val FuelIcon: ImageVector by lazy {
    pathIcon(
        "Fuel",
        "M19.77,7.23l0.01,-0.01 -3.72,-3.72L15,4.56l2.11,2.11c-0.94,0.36 -1.61,1.26 -1.61,2.33 0,1.38 1.12,2.5 2.5,2.5 0.36,0 0.69,-0.08 1,-0.21v7.21c0,0.55 -0.45,1 -1,1s-1,-0.45 -1,-1V14c0,-1.1 -0.9,-2 -2,-2h-1V5c0,-1.1 -0.9,-2 -2,-2H6c-1.1,0 -2,0.9 -2,2v16h10v-7.5h1.5v5c0,1.38 1.12,2.5 2.5,2.5s2.5,-1.12 2.5,-2.5V9c0,-0.69 -0.28,-1.32 -0.73,-1.77zM12,10H6V5h6v5zM18,10c-0.55,0 -1,-0.45 -1,-1s0.45,-1 1,-1 1,0.45 1,1 -0.45,1 -1,1z",
    )
}

/** Material Symbols「attach_money」（Apache 2.0） */
internal val MoneyIcon: ImageVector by lazy {
    pathIcon(
        "Money",
        "M11.8,10.9c-2.27,-0.59 -3,-1.2 -3,-2.15 0,-1.09 1.01,-1.85 2.7,-1.85 1.78,0 2.44,0.85 2.5,2.1h2.21c-0.07,-1.72 -1.12,-3.3 -3.21,-3.81V3h-3v2.16c-1.94,0.42 -3.5,1.68 -3.5,3.61 0,2.31 1.91,3.46 4.7,4.13 2.5,0.6 3,1.48 3,2.41 0,0.69 -0.49,1.79 -2.7,1.79 -2.06,0 -2.87,-0.92 -2.98,-2.1h-2.2c0.12,2.19 1.76,3.42 3.68,3.83V21h3v-2.15c1.95,-0.37 3.5,-1.5 3.5,-3.55 0,-2.84 -2.43,-3.97 -4.7,-4.4z",
    )
}
