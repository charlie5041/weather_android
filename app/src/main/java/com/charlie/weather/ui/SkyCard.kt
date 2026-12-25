package com.charlie.weather.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.charlie.weather.data.City
import com.charlie.weather.data.CwaRadarImage
import com.charlie.weather.data.CwaSatelliteImage
import com.charlie.weather.data.CwaWebFrames
import com.charlie.weather.data.MapTile
import com.charlie.weather.data.MapViewport
import com.charlie.weather.data.RainViewer
import com.charlie.weather.data.SkyImageryCache
import com.charlie.weather.data.WebMercator
import com.charlie.weather.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.ceil
import kotlin.math.roundToInt

private enum class SkyTab(val label: String) { Radar("雷達回波"), Satellite("衛星雲圖") }

/**
 * 天氣頁「雷達與衛星」卡片。
 * 雷達：台灣附近用氣象署的雷達整合回波圖；其他地方用 RainViewer 的全球雷達，可播放過去 1 小時。
 * 衛星：東亞用氣象署的紅外線彩色衛星雲圖；其他地方沒有免費、每 10 分鐘更新的來源，不顯示這個分頁。
 * 卡片捲到畫面附近才會組成，所以沒看到就不會下載。
 */
@Composable
fun SkyCard(city: City, refreshKey: Long, modifier: Modifier = Modifier) {
    val taiwanRadar = CwaRadarImage.covers(city.latitude, city.longitude)
    val satellite = CwaSatelliteImage.covers(city.latitude, city.longitude)
    var tab by remember(city.id) { mutableStateOf(SkyTab.Radar) }
    GlassCard(if (satellite) "雷達與衛星雲圖" else "雷達回波", modifier) {
        if (satellite) {
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SkyTab.entries.forEach { t ->
                    val active = t == tab
                    Box(
                        Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(50))
                            .background(if (active) Palette.Primary else Palette.Well)
                            .clickable(role = Role.Tab) { tab = t },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(t.label, color = if (active) Palette.OnPrimary else Palette.Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
        when {
            tab == SkyTab.Satellite && satellite -> CwaImageView(city, satelliteImage = true, refreshKey)
            taiwanRadar -> CwaImageView(city, satelliteImage = false, refreshKey)
            else -> RainViewerView(city, refreshKey)
        }
    }
}

internal object SkyImages {
    @Volatile
    private var cache: SkyImageryCache? = null
    private val decoded = mutableMapOf<String, Pair<Long, ImageBitmap>>()

    fun cache(context: Context): SkyImageryCache =
        cache ?: synchronized(this) { cache ?: SkyImageryCache(context.applicationContext.cacheDir).also { cache = it } }

    /** 解碼後的圖放記憶體（依檔案時間），左右切換地點時不必重新解碼。 */
    suspend fun decode(file: File, maxSide: Int): ImageBitmap? {
        val modified = file.lastModified()
        synchronized(decoded) { decoded[file.path]?.takeIf { it.first == modified }?.let { return it.second } }
        val image = withContext(Dispatchers.Default) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
            // 兩張圖都沒有透明，用 RGB_565 省一半記憶體
            BitmapFactory.decodeFile(
                file.path,
                BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.RGB_565
                },
            )?.asImageBitmap()
        } ?: return null
        synchronized(decoded) { decoded[file.path] = modified to image }
        return image
    }

    suspend fun decode(bytes: ByteArray): ImageBitmap? = withContext(Dispatchers.Default) {
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
    }

    suspend fun decodeBitmap(bytes: ByteArray): Bitmap? = withContext(Dispatchers.Default) {
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }
}

/** 「09:50 觀測・18 分鐘前」；時間換成手機的時區。 */
internal fun observedLabel(observed: Instant, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String {
    val local = LocalDateTime.ofInstant(observed, zone)
    val minutes = Duration.between(observed, now).toMinutes().coerceAtLeast(0)
    val ago = when {
        minutes < 1 -> "剛剛"
        minutes < 60 -> "$minutes 分鐘前"
        else -> "${minutes / 60} 小時 ${minutes % 60} 分鐘前"
    }
    return "${timeLabel(local)} 觀測・$ago"
}

private fun LocalDateTime.taiwanInstant(): Instant = toInstant(ZoneOffset.ofHours(8))

/**
 * 氣象署的雷達圖或衛星雲圖：雷達圖上標出地點；點一下全螢幕放大。
 * 按播放才下載氣象署網站上過去 2 小時的圖（雷達 13 張約 2.5MB、衛星 7 張約 2.7MB），抓過的不再抓。
 */
@Composable
private fun CwaImageView(city: City, satelliteImage: Boolean, refreshKey: Long) {
    val context = LocalContext.current
    var image by remember(satelliteImage) { mutableStateOf<ImageBitmap?>(null) }
    var time by remember(satelliteImage) { mutableStateOf<LocalDateTime?>(null) }
    var failed by remember(satelliteImage) { mutableStateOf(false) }
    var fullscreen by remember { mutableStateOf(false) }
    var playing by remember(satelliteImage) { mutableStateOf(false) }
    // 動畫的每一張：時間 → 圖；沒下載到的時間不放進來
    val frames = remember(satelliteImage, time) { mutableStateMapOf<LocalDateTime, ImageBitmap>() }
    var frameTime by remember(satelliteImage) { mutableStateOf<LocalDateTime?>(null) }
    var loadedCount by remember(satelliteImage, time) { mutableIntStateOf(0) }
    LaunchedEffect(satelliteImage, refreshKey) {
        val cache = SkyImages.cache(context)
        val result = if (satelliteImage) cache.cwaSatellite() else cache.cwaRadar()
        if (result == null) {
            failed = image == null
            return@LaunchedEffect
        }
        // 雷達圖 3600px，縮成 1800px 還看得清楚鄉鎮；衛星圖 1000～1200px
        SkyImages.decode(result.file, maxSide = 1800)?.let { image = it; failed = false }
        time = result.time
    }
    val latest = time
    val times = remember(satelliteImage, latest) {
        latest?.let {
            if (satelliteImage) CwaWebFrames.frameTimes(it, CwaWebFrames.SATELLITE_FRAMES, CwaWebFrames.SATELLITE_STEP_MINUTES)
            else CwaWebFrames.frameTimes(it, CwaWebFrames.RADAR_FRAMES, CwaWebFrames.RADAR_STEP_MINUTES)
        }.orEmpty()
    }
    LaunchedEffect(playing, times) {
        if (!playing || times.isEmpty()) {
            frameTime = null
            return@LaunchedEffect
        }
        val cache = SkyImages.cache(context)
        cache.prune()
        // 從舊到新依序下載；邊下載邊播已經有的
        launch {
            times.forEachIndexed { i, t ->
                if (t !in frames) {
                    val url = if (satelliteImage) CwaWebFrames.satelliteUrl(t) else CwaWebFrames.radarUrl(t)
                    cache.cwaFrame(url)?.let { f -> SkyImages.decode(f, maxSide = 1000)?.let { frames[t] = it } }
                }
                loadedCount = i + 1
            }
        }
        var i = 0
        while (true) {
            val available = times.filter { it in frames }
            if (available.isEmpty()) {
                delay(300)
                continue
            }
            i %= available.size
            frameTime = available[i]
            delay(if (i == available.lastIndex) 1500 else 500)
            i += 1
        }
    }
    val shownTime = frameTime ?: time
    val shown = frameTime?.let { frames[it] } ?: image
    val marker = if (satelliteImage) null else CwaRadarImage.position(city.latitude, city.longitude)
    val description = if (satelliteImage) "東亞紅外線衛星雲圖" else "台灣雷達回波圖"
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.MapPlaceholder)
            .clickable(enabled = image != null, onClickLabel = "放大") { playing = false; fullscreen = true },
        contentAlignment = Alignment.Center,
    ) {
        when {
            shown != null -> MarkedImage(shown, marker, description, Modifier.fillMaxSize())
            failed -> Text("無法下載圖片，稍後下拉重新整理", color = Palette.Ink2, fontSize = 14.sp)
            else -> CircularProgressIndicator(color = Palette.Ink2)
        }
        if (image != null && times.isNotEmpty()) {
            PlayButton(
                playing = playing,
                label = if (satelliteImage) "播放過去 2 小時衛星雲圖" else "播放過去 2 小時雷達回波",
                onClick = { playing = !playing },
                modifier = Modifier.align(Alignment.BottomStart).padding(6.dp),
            )
        }
        if (playing && loadedCount < times.size) {
            Text(
                "下載中 $loadedCount/${times.size}",
                color = Palette.Ink,
                fontSize = 12.sp,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.85f))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
    }
    Spacer(Modifier.padding(top = 8.dp))
    val source = if (satelliteImage) "中央氣象署・向日葵衛星紅外線" else "中央氣象署雷達整合回波"
    Text(
        listOfNotNull(shownTime?.let { observedLabel(it.taiwanInstant()) }, source).joinToString("　"),
        color = Palette.Ink2,
        fontSize = 13.sp,
    )
    Text(
        if (satelliteImage) "白色越亮雲越高越厚，彩色是可能有強對流的雲。按播放看過去 2 小時的變化，點圖可放大。"
        else "藍綠是小雨，黃紅是大雨或雷雨；圓點是這個地點。按播放看過去 2 小時雨帶的移動，點圖可放大。",
        color = Palette.Ink2,
        fontSize = 13.sp,
        lineHeight = 17.sp,
    )
    val img = image
    if (fullscreen && img != null) {
        ZoomableImageDialog(img, marker, description, time?.let { observedLabel(it.taiwanInstant()) }) { fullscreen = false }
    }
}

/** 地圖左下角的播放／停止圓鈕。 */
@Composable
private fun PlayButton(playing: Boolean, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(
        onClick = onClick,
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(Color.White.copy(alpha = 0.85f))
            .semantics { contentDescription = if (playing) "停止播放" else label },
    ) {
        if (playing) {
            // 核心圖示集沒有暫停圖示，自己畫兩條直線
            Canvas(Modifier.size(24.dp)) {
                val w = 4.dp.toPx()
                val h = 14.dp.toPx()
                val top = (size.height - h) / 2
                drawRect(Palette.Ink, Offset(size.width / 2 - w - 2.dp.toPx(), top), androidx.compose.ui.geometry.Size(w, h))
                drawRect(Palette.Ink, Offset(size.width / 2 + 2.dp.toPx(), top), androidx.compose.ui.geometry.Size(w, h))
            }
        } else {
            Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Palette.Ink)
        }
    }
}

/** 圖片加上地點標記（白框紅點）。 */
@Composable
private fun MarkedImage(image: ImageBitmap, marker: Pair<Float, Float>?, description: String, modifier: Modifier) {
    Box(modifier) {
        Image(image, contentDescription = description, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        if (marker != null) {
            Canvas(Modifier.fillMaxSize()) {
                // Fit 在正方形框裡：圖也是正方形，位置直接按比例
                val side = minOf(size.width, size.height)
                val left = (size.width - side) / 2
                val top = (size.height - side) / 2
                val c = Offset(left + marker.first * side, top + marker.second * side)
                drawCircle(Color.White, 6.dp.toPx(), c)
                drawCircle(Palette.Danger, 4.dp.toPx(), c)
            }
        }
    }
}

/** 全螢幕看圖：兩指縮放、拖曳，點兩下放大或還原。 */
@Composable
private fun ZoomableImageDialog(image: ImageBitmap, marker: Pair<Float, Float>?, description: String, caption: String?, onClose: () -> Unit) {
    var scale by remember { mutableStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(description, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    caption?.let { Text(it, color = Color.White.copy(alpha = 0.75f), fontSize = 13.sp) }
                }
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "關閉", tint = Color.White) }
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(0.dp))
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            scale = (scale * zoom).coerceIn(1f, 8f)
                            offset = if (scale == 1f) Offset.Zero else offset + pan
                        }
                    }
                    .pointerInput(Unit) {
                        detectTapGestures(onDoubleTap = {
                            scale = if (scale > 1.2f) 1f else 3f
                            if (scale == 1f) offset = Offset.Zero
                        })
                    },
                contentAlignment = Alignment.Center,
            ) {
                MarkedImage(
                    image,
                    marker,
                    description,
                    Modifier.fillMaxWidth().aspectRatio(1f).graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    },
                )
            }
            Text(
                "兩指縮放、點兩下放大",
                color = Color.White.copy(alpha = 0.6f),
                fontSize = 13.sp,
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(16.dp),
            )
        }
    }
}

/**
 * RainViewer 全球雷達：OpenStreetMap 底圖疊上雷達圖磚，以地點為中心、縮放 7（免費版上限）。
 * 先只抓最新一張；按播放才抓過去 1 小時的其他張，避免超過每分鐘 100 次的請求上限。
 */
@Composable
private fun RainViewerView(city: City, refreshKey: Long) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    var frames by remember { mutableStateOf<RainViewer.Frames?>(null) }
    var failed by remember { mutableStateOf(false) }
    var covered by remember(city.id) { mutableStateOf<Boolean?>(null) }
    var index by remember { mutableIntStateOf(-1) }
    var playing by remember { mutableStateOf(false) }
    LaunchedEffect(refreshKey) {
        val cache = SkyImages.cache(context)
        cache.prune()
        val f = cache.rainViewerFrames()
        if (f == null) {
            failed = frames == null
            return@LaunchedEffect
        }
        failed = false
        frames = f
        index = f.past.lastIndex
    }
    val shown = frames?.past?.takeLast(RainViewer.ANIMATION_FRAMES).orEmpty()
    val frameIndex = (index - ((frames?.past?.size ?: 0) - shown.size)).coerceIn(0, (shown.size - 1).coerceAtLeast(0))

    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.MapPlaceholder),
    ) {
        val density = LocalDensity.current.density
        val widthPx = constraints.maxWidth.toFloat()
        val heightPx = constraints.maxHeight.toFloat()
        val f = frames
        if (f == null || widthPx <= 0f) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (failed) Text("無法取得雷達資料，稍後下拉重新整理", color = Palette.Ink2, fontSize = 14.sp)
                else CircularProgressIndicator(color = Palette.Ink2)
            }
            return@BoxWithConstraints
        }
        val zoom = RainViewer.MAX_ZOOM
        val tilePx = 160f * density
        val viewport = remember(city.id, widthPx, heightPx, density) {
            val cx = WebMercator.x(city.longitude, zoom, tilePx)
            val cy = WebMercator.y(city.latitude, zoom, tilePx)
            MapViewport(zoom, tilePx, cx - widthPx / 2, cy - heightPx / 2, widthPx, heightPx)
        }
        val tiles = remember(viewport) { viewport.tiles() }
        val base = remember(viewport) {
            mutableStateMapOf<MapTile, ImageBitmap>().apply {
                tiles.forEach { (tile, _) -> RouteMapTiles.cached(tile)?.let { put(tile, it) } }
            }
        }
        // 每張雷達圖的圖磚：key 是 (時間, 圖磚)
        val radar = remember(viewport) { mutableStateMapOf<Pair<Long, MapTile>, ImageBitmap>() }
        LaunchedEffect(viewport) {
            tiles.filter { (tile, _) -> tile !in base }.forEach { (tile, _) ->
                launch { RouteMapTiles.load(context, tile)?.let { base[tile] = it } }
            }
        }
        val cache = SkyImages.cache(context)
        suspend fun loadFrame(frame: RainViewer.Frame) {
            tiles.forEach { (tile, _) ->
                if (frame.time to tile in radar) return@forEach
                cache.rainViewerTile(f, frame, tile)?.let { bytes -> SkyImages.decode(bytes)?.let { radar[frame.time to tile] = it } }
            }
        }
        LaunchedEffect(viewport, f) {
            shown.lastOrNull()?.let { loadFrame(it) }
            // 地點所在的涵蓋範圍圖磚：沒有雷達的地方塗黑，有雷達的地方透明（2026-12-25 實測：太平洋中央全黑、台灣全透明）
            val centerTile = MapTile(zoom, (WebMercator.x(city.longitude, zoom, 256f) / 256).toInt(), (WebMercator.y(city.latitude, zoom, 256f) / 256).toInt())
            cache.rainViewerCoverage(f, centerTile)?.let { bytes ->
                SkyImages.decodeBitmap(bytes)?.let { bmp ->
                    val px = (WebMercator.x(city.longitude, zoom, bmp.width.toFloat()) - centerTile.x * bmp.width).toInt().coerceIn(0, bmp.width - 1)
                    val py = (WebMercator.y(city.latitude, zoom, bmp.height.toFloat()) - centerTile.y * bmp.height).toInt().coerceIn(0, bmp.height - 1)
                    covered = android.graphics.Color.alpha(bmp.getPixel(px, py)) == 0
                }
            }
        }
        LaunchedEffect(playing, f) {
            if (!playing || shown.isEmpty()) return@LaunchedEffect
            // 依序抓舊的幾張，再循環播放；最後一張停久一點
            launch { shown.forEach { loadFrame(it) } }
            val offset = f.past.size - shown.size
            var i = 0
            while (true) {
                index = offset + i
                delay(if (i == shown.lastIndex) 1500 else 600)
                i = (i + 1) % shown.size
            }
        }
        val frame = shown.getOrNull(frameIndex)
        Canvas(Modifier.fillMaxSize()) {
            val tileSize = ceil(viewport.tilePx).toInt() + 1
            tiles.forEach { (tile, o) ->
                base[tile]?.let {
                    drawImage(it, dstOffset = IntOffset(o.first.roundToInt(), o.second.roundToInt()), dstSize = IntSize(tileSize, tileSize), filterQuality = FilterQuality.Medium)
                }
            }
            if (frame != null) {
                tiles.forEach { (tile, o) ->
                    radar[frame.time to tile]?.let {
                        drawImage(
                            it,
                            dstOffset = IntOffset(o.first.roundToInt(), o.second.roundToInt()),
                            dstSize = IntSize(tileSize, tileSize),
                            alpha = 0.8f,
                            filterQuality = FilterQuality.Medium,
                        )
                    }
                }
            }
            val c = Offset(size.width / 2, size.height / 2)
            drawCircle(Color.White, 6.dp.toPx(), c)
            drawCircle(Palette.Danger, 4.dp.toPx(), c)
        }
        PlayButton(
            playing = playing,
            label = "播放過去 1 小時",
            onClick = { playing = !playing; if (!playing) index = f.past.lastIndex },
            modifier = Modifier.align(Alignment.BottomStart).padding(6.dp),
        )
        Text(
            "© OpenStreetMap 貢獻者",
            color = Palette.Ink3,
            fontSize = 12.sp,
            modifier = Modifier.align(Alignment.BottomEnd).background(Color.White.copy(alpha = 0.7f)).padding(horizontal = 4.dp, vertical = 1.dp),
        )
    }
    Spacer(Modifier.padding(top = 8.dp))
    val frame = frames?.past?.getOrNull(index)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            frame?.let { observedLabel(Instant.ofEpochSecond(it.time)) } ?: "",
            color = Palette.Ink2,
            fontSize = 13.sp,
            modifier = Modifier.weight(1f),
        )
        // RainViewer 免費版規定要註明來源並連回官網
        Text(
            "雷達資料：RainViewer",
            color = Palette.RainText,
            fontSize = 13.sp,
            modifier = Modifier
                .heightIn(min = 32.dp)
                .clickable(role = Role.Button) { uriHandler.openUri(RainViewer.HOME) }
                .padding(horizontal = 4.dp, vertical = 6.dp),
        )
    }
    Text(
        when (covered) {
            false -> "這個地點不在雷達涵蓋範圍內，地圖上不會有回波。"
            else -> "藍色越深雨越大，粉紅是雪；圓點是這個地點。按播放看過去 1 小時的移動。"
        },
        color = Palette.Ink2,
        fontSize = 13.sp,
        lineHeight = 17.sp,
    )
}
