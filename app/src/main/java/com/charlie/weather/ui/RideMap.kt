package com.charlie.weather.ui

import android.graphics.Bitmap
import android.view.Gravity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.charlie.weather.data.Geo
import com.charlie.weather.data.LatLon
import com.charlie.weather.data.RainNowcast
import com.charlie.weather.data.RideMarker
import com.charlie.weather.data.TrafficSegment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.geometry.LatLngQuad
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.ImageSource
import java.util.Locale
import kotlin.math.cos
import kotlin.math.roundToInt

/**
 * 騎乘畫面的地圖：OpenFreeMap 的 OpenStreetMap 向量圖磚（免金鑰、不限量，要標示來源），
 * 白天淺色、日落後深色。路名改用中文（原本的樣式是「拼音 中文」）。
 * 地圖跟著目前位置與行進方向轉（行進方向朝上），目前位置放在畫面約 2/3 高的地方，前方看得比較多。
 * 可以用手指拖動、縮放（像 Google 地圖）：一拖就不再跟著目前位置（[onUserMove]），按「回到目前位置」才再跟著。
 */
@Composable
fun RideMap(
    position: LatLon?,
    bearing: Float?,
    route: List<LatLon>?,
    dark: Boolean,
    /** 路線總覽：整條路線放進畫面，不跟著目前位置 */
    overview: Boolean,
    /** false＝使用者拖過地圖，鏡頭不動，目前位置改畫在地圖上 */
    following: Boolean,
    onUserMove: () -> Unit,
    /** 目前位置在畫面高度的比例（0 頂端、1 底部），和畫在上面的位置標記一致 */
    puckFraction: Float,
    /** 路線總覽時上下要留給轉彎卡與底部欄的空間 */
    topInsetPx: Int,
    bottomInsetPx: Int,
    modifier: Modifier = Modifier,
    /** 前方預報會下雨的點：地圖上畫一團淡淡的雨雲，並把它們在畫面上的位置交給 [onRainScreen] 畫雨絲 */
    rainSpots: List<LatLon> = emptyList(),
    onRainScreen: (List<Offset>) -> Unit = {},
    /** 沿路線預報會下雨的路段：路線外面一圈淡藍色的雨帶，拉遠也看得到整條路哪裡會下雨 */
    rainLines: List<List<LatLon>> = emptyList(),
    /** 即時路況：琥珀＝車多、紅＝壅塞；有路線時是路線本身的分段（和路線同寬，看起來是一條線），沒有時是附近的路（順暢是綠色） */
    traffic: List<TrafficSegment> = emptyList(),
    /** 已經走過幾公尺：路線前面這段改灰色；0 不畫 */
    passedM: Double = 0.0,
    /** 測速點、壅塞、下雨的標示 */
    markers: List<RideMarker> = emptyList(),
    /** 雷達雨量（未來 1 小時）：半透明色塊，拉遠看得到附近哪裡有雨；貼近時變淡，不蓋住路 */
    radar: RainNowcast? = null,
    /** 畫面底部的卡片總共多高；地圖標示（MapLibre、資料來源）放在它上面 */
    bottomCardsPx: Int = 0,
    /** 橫放時左邊卡片欄的寬度；目前位置與路線總覽都放在右邊剩下的地方 */
    leftInsetPx: Int = 0,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    val mapView = remember {
        MapLibre.getInstance(context)
        // 中文字用地圖伺服器的字型（OpenFreeMap 有中文字）；手機本機畫中文在部分手機會變成小黑點和短線
        MapView(context, MapLibreMapOptions.createFromAttributes(context).localIdeographFontFamilyEnabled(false)).apply {
            onCreate(null)
            getMapAsync { m ->
                m.uiSettings.apply {
                    // 可以拖動、縮放；不能旋轉和傾斜（行進方向朝上，回到目前位置時再轉回來）
                    setAllGesturesEnabled(true)
                    setRotateGesturesEnabled(false)
                    setTiltGesturesEnabled(false)
                    setCompassEnabled(false)
                    setLogoGravity(Gravity.BOTTOM or Gravity.START)
                    setAttributionGravity(Gravity.BOTTOM or Gravity.START)
                }
                map = m
            }
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            mapView.onPause()
            mapView.onStop()
            mapView.onDestroy()
        }
    }

    // 換日夜樣式：重新載入後要再加一次路線圖層
    LaunchedEffect(map, dark) {
        val m = map ?: return@LaunchedEffect
        style = null
        m.setStyle(Style.Builder().fromUri(if (dark) STYLE_DARK else STYLE_LIGHT)) { loaded ->
            chineseLabels(loaded)
            addRouteLayers(loaded, dark)
            style = loaded
        }
    }

    LaunchedEffect(map, bottomInsetPx, bottomCardsPx, leftInsetPx) {
        val m = map ?: return@LaunchedEffect
        val margin = (12 * density.density).toInt()
        val bottom = if (bottomCardsPx > 0) bottomCardsPx else bottomInsetPx + margin
        m.uiSettings.setLogoMargins(leftInsetPx + margin, 0, 0, bottom)
        m.uiSettings.setAttributionMargins(leftInsetPx + margin + (92 * density.density).toInt(), 0, 0, bottom)
    }

    // 雷達範圍：有路線時是整條路線，沒有時是附近；位置取到 0.05 度（約 5 公里），不用每次定位都重畫
    val radarArea = if (route.orEmpty().size >= 2) route.orEmpty() else position?.let { p ->
        remember((p.latitude * 20).roundToInt(), (p.longitude * 20).roundToInt()) { nearbyBox(p, RADAR_KM) }
    }.orEmpty()
    LaunchedEffect(style, radar, radarArea) {
        val s = style ?: return@LaunchedEffect
        val source = s.getSource(RADAR_SOURCE) as? ImageSource ?: return@LaunchedEffect
        val raster = withContext(Dispatchers.Default) { radar?.let { nowcastRaster(it, radarArea) } }
        if (raster == null) {
            source.setImage(emptyBitmap())
        } else {
            source.setCoordinates(quad(raster.south, raster.west, raster.north, raster.east))
            source.setImage(raster.toBitmap())
        }
    }

    LaunchedEffect(style, route) {
        val s = style ?: return@LaunchedEffect
        (s.getSource(ROUTE_SOURCE) as? GeoJsonSource)?.setGeoJson(lineJson(route.orEmpty()))
    }

    // 走過的部分：每 10 公尺更新一次
    LaunchedEffect(style, route, (passedM / 10).roundToInt()) {
        val s = style ?: return@LaunchedEffect
        val passed = withContext(Dispatchers.Default) { Geo.firstPart(route.orEmpty(), passedM) }
        (s.getSource(PASSED_SOURCE) as? GeoJsonSource)?.setGeoJson(lineJson(passed))
    }

    LaunchedEffect(style, markers) {
        val s = style ?: return@LaunchedEffect
        (s.getSource(MARKER_SOURCE) as? GeoJsonSource)?.setGeoJson(markersJson(markers))
    }

    // 雨區：地圖上的雨雲跟著地圖移動；雨絲由畫面另外畫，所以地圖每動一次就重新換算畫面位置
    val spots by rememberUpdatedState(rainSpots)
    val report by rememberUpdatedState(onRainScreen)
    LaunchedEffect(style, rainSpots) {
        val s = style ?: return@LaunchedEffect
        (s.getSource(RAIN_SOURCE) as? GeoJsonSource)?.setGeoJson(pointsJson(rainSpots))
        map?.let { m -> report(onScreen(m, spots, mapView.width, mapView.height)) }
    }
    DisposableEffect(map) {
        val m = map ?: return@DisposableEffect onDispose {}
        val project = {
            report(onScreen(m, spots, mapView.width, mapView.height))
        }
        val move = MapLibreMap.OnCameraMoveListener { project() }
        val idle = MapLibreMap.OnCameraIdleListener { project() }
        m.addOnCameraMoveListener(move)
        m.addOnCameraIdleListener(idle)
        onDispose {
            m.removeOnCameraMoveListener(move)
            m.removeOnCameraIdleListener(idle)
        }
    }

    val userMoved by rememberUpdatedState(onUserMove)
    DisposableEffect(map) {
        val m = map ?: return@DisposableEffect onDispose {}
        val started = MapLibreMap.OnCameraMoveStartedListener { reason ->
            if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) userMoved()
        }
        m.addOnCameraMoveStartedListener(started)
        onDispose { m.removeOnCameraMoveStartedListener(started) }
    }

    LaunchedEffect(style, rainLines) {
        val s = style ?: return@LaunchedEffect
        (s.getSource(RAIN_LINE_SOURCE) as? GeoJsonSource)?.setGeoJson(linesJson(rainLines))
    }

    // 不跟著目前位置時（拖過地圖、路線總覽），目前位置畫在地圖上
    LaunchedEffect(style, position, following, overview) {
        val s = style ?: return@LaunchedEffect
        val show = position != null && (!following || overview)
        (s.getSource(ME_SOURCE) as? GeoJsonSource)?.setGeoJson(pointsJson(if (show) listOfNotNull(position) else emptyList()))
    }

    val onRoute = route.orEmpty().size >= 2
    LaunchedEffect(style, traffic, onRoute) {
        val s = style ?: return@LaunchedEffect
        // 有路線時和路線同寬、不透明，把那一段路線整個換色
        s.getLayer("ride-traffic")?.setProperties(
            PropertyFactory.lineWidth(if (onRoute) ROUTE_WIDTH else 5f),
            PropertyFactory.lineOpacity(if (onRoute) 1f else if (dark) 0.9f else 0.85f),
        )
        (s.getSource(TRAFFIC_SOURCE) as? GeoJsonSource)?.setGeoJson(trafficJson(traffic))
    }

    LaunchedEffect(map, style, position, bearing, overview, route, following, leftInsetPx) {
        val m = map ?: return@LaunchedEffect
        if (style == null) return@LaunchedEffect
        if (!following) return@LaunchedEffect
        val path = route.orEmpty()
        if (overview && path.size >= 2) {
            val bounds = LatLngBounds.Builder().includes(path.map { LatLng(it.latitude, it.longitude) }).build()
            val side = (32 * density.density).toInt()
            m.easeCamera(CameraUpdateFactory.newLatLngBounds(bounds, 0.0, 0.0, leftInsetPx + side, topInsetPx, side, bottomInsetPx), 800)
            return@LaunchedEffect
        }
        if (overview && position != null) {
            val bounds = LatLngBounds.Builder().includes(nearbyBox(position, OVERVIEW_KM).map { LatLng(it.latitude, it.longitude) }).build()
            val side = (12 * density.density).toInt()
            m.easeCamera(CameraUpdateFactory.newLatLngBounds(bounds, 0.0, 0.0, leftInsetPx + side, topInsetPx, side, bottomInsetPx), 800)
            return@LaunchedEffect
        }
        val target = position ?: path.firstOrNull() ?: TAIWAN
        val height = mapView.height.takeIf { it > 0 } ?: return@LaunchedEffect
        // 讓目前位置落在 puckFraction 的高度：上方留出 (2f - 1) × 高度 的邊距
        val top = ((2 * puckFraction - 1) * height).coerceAtLeast(0f).toDouble()
        val camera = CameraPosition.Builder()
            .target(LatLng(target.latitude, target.longitude))
            .zoom(if (position == null && path.isEmpty()) 7.0 else FOLLOW_ZOOM)
            .bearing((bearing ?: 0f).toDouble())
            .padding(leftInsetPx.toDouble(), top, 0.0, 0.0)
            .build()
        m.easeCamera(CameraUpdateFactory.newCameraPosition(camera), 900)
    }

    AndroidView(factory = { mapView }, modifier = modifier)
}

private const val STYLE_LIGHT = "https://tiles.openfreemap.org/styles/positron"
private const val STYLE_DARK = "https://tiles.openfreemap.org/styles/dark"
private const val ROUTE_SOURCE = "ride-route"
private const val PASSED_SOURCE = "ride-passed"
private const val MARKER_SOURCE = "ride-markers"
private const val RAIN_SOURCE = "ride-rain"
private const val RAIN_LINE_SOURCE = "ride-rain-line"
private const val ME_SOURCE = "ride-me"
private const val RADAR_SOURCE = "ride-radar"
/** 沒有路線時雷達畫到多遠、「看雨區」拉遠到多遠（公里） */
private const val RADAR_KM = 30.0
private const val OVERVIEW_KM = 12.0

/** 以 [center] 為中心、往四邊各 [km] 公里的外框（西南、東北兩個角） */
private fun nearbyBox(center: LatLon, km: Double): List<LatLon> {
    val lat = km / 110.57
    val lon = km / (111.32 * cos(Math.toRadians(center.latitude)))
    return listOf(LatLon(center.latitude - lat, center.longitude - lon), LatLon(center.latitude + lat, center.longitude + lon))
}

private fun quad(south: Double, west: Double, north: Double, east: Double) =
    LatLngQuad(LatLng(north, west), LatLng(north, east), LatLng(south, east), LatLng(south, west))

private fun emptyBitmap(): Bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)

/** 畫雨絲的點最多幾個（太多會卡） */
private const val MAX_RAIN_SPOTS = 12

/** 畫面上看得到的雨點（多留 100px 邊，雨絲才不會在邊緣突然消失） */
private fun onScreen(m: MapLibreMap, spots: List<LatLon>, width: Int, height: Int): List<Offset> {
    val pad = 100f
    return spots.asSequence()
        .map { m.projection.toScreenLocation(LatLng(it.latitude, it.longitude)).let { p -> Offset(p.x, p.y) } }
        .filter { width <= 0 || (it.x in -pad..width + pad && it.y in -pad..height + pad) }
        .take(MAX_RAIN_SPOTS)
        .toList()
}
private const val TRAFFIC_SOURCE = "ride-traffic"
private const val ROUTE_WIDTH = 8f
private const val FOLLOW_ZOOM = 16.0
private val TAIWAN = LatLon(23.7, 121.0)

/** 原本的路名是「Zhongzheng Rd 中正路」：改成只顯示中文（沒有中文名的照原名） */
private fun chineseLabels(style: Style) {
    style.layers.filterIsInstance<SymbolLayer>().forEach { layer ->
        if (layer.textField.isNull || layer.id.contains("shield")) return@forEach
        layer.setProperties(PropertyFactory.textField(Expression.coalesce(Expression.get("name:nonlatin"), Expression.get("name"))))
    }
}

/**
 * 路線要接在哪個圖層上面：最後一個道路、鐵路或建物圖層。[layers] 是（圖層 id、是不是文字）由下到上。
 * 不能用「第一個文字圖層的下面」：深色樣式的水域名稱排在道路前面，路線和路況會被道路蓋住。
 * 也不能用「最後一個非文字圖層」：深色樣式的行政區界線排在路名後面，路線會蓋住路名。
 */
internal fun routeAnchor(layers: List<Pair<String, Boolean>>): String? =
    layers.lastOrNull { (id, text) -> !text && ROAD_LAYERS.any(id::startsWith) }?.first
        ?: layers.lastOrNull { (_, text) -> !text }?.first

private val ROAD_LAYERS = listOf("highway", "road", "railway", "tunnel", "bridge", "building")

private fun addRouteLayers(style: Style, dark: Boolean) {
    style.addSource(GeoJsonSource(ROUTE_SOURCE, lineJson(emptyList())))
    style.addSource(GeoJsonSource(RAIN_SOURCE, pointsJson(emptyList())))
    // 前方會下雨的地方：一團淡淡的雨雲（模糊的圓），畫在路線下面
    val cloud = CircleLayer("ride-rain-cloud", RAIN_SOURCE).withProperties(
        PropertyFactory.circleColor(if (dark) "#94A3B8" else "#64748B"),
        PropertyFactory.circleOpacity(if (dark) 0.35f else 0.28f),
        PropertyFactory.circleRadius(46f),
        PropertyFactory.circleBlur(1f),
    )
    style.addSource(GeoJsonSource(RAIN_LINE_SOURCE, linesJson(emptyList())))
    // 會下雨的路段：路線外圍一圈淡藍色的雨帶（拉遠時變細但不會消失）
    val rainBand = LineLayer("ride-rain-band", RAIN_LINE_SOURCE).withProperties(
        PropertyFactory.lineColor(if (dark) "#60A5FA" else "#3B82F6"),
        PropertyFactory.lineOpacity(if (dark) 0.45f else 0.35f),
        PropertyFactory.lineWidth(
            Expression.interpolate(Expression.linear(), Expression.zoom(), Expression.stop(6, 10f), Expression.stop(12, 18f), Expression.stop(16, 26f)),
        ),
        PropertyFactory.lineBlur(2f),
        PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
    )
    style.addSource(GeoJsonSource(ME_SOURCE, pointsJson(emptyList())))
    val me = CircleLayer("ride-me", ME_SOURCE).withProperties(
        PropertyFactory.circleColor(if (dark) "#38BDF8" else "#0369A1"),
        PropertyFactory.circleRadius(9f),
        PropertyFactory.circleStrokeColor("#FFFFFF"),
        PropertyFactory.circleStrokeWidth(3f),
    )
    val casing = LineLayer("ride-route-casing", ROUTE_SOURCE).withProperties(
        PropertyFactory.lineColor(if (dark) "#0F172A" else "#FFFFFF"),
        PropertyFactory.lineWidth(13f),
        PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
    )
    val line = LineLayer("ride-route-line", ROUTE_SOURCE).withProperties(
        PropertyFactory.lineColor(if (dark) "#38BDF8" else "#0369A1"),
        PropertyFactory.lineWidth(ROUTE_WIDTH),
        PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
    )
    style.addSource(GeoJsonSource(TRAFFIC_SOURCE, trafficJson(emptyList())))
    val traffic = LineLayer("ride-traffic", TRAFFIC_SOURCE).withProperties(
        PropertyFactory.lineColor(
            Expression.match(
                Expression.get("level"),
                Expression.color(android.graphics.Color.parseColor("#16A34A")),
                Expression.stop("SLOW", Expression.color(android.graphics.Color.parseColor("#F59E0B"))),
                Expression.stop("JAM", Expression.color(android.graphics.Color.parseColor("#DC2626"))),
            ),
        ),
        PropertyFactory.lineWidth(5f),
        PropertyFactory.lineOpacity(if (dark) 0.9f else 0.85f),
        PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
    )
    // 路線與路況接在最上面那個道路圖層的上面，路名的下面（見 routeAnchor）
    style.addSource(ImageSource(RADAR_SOURCE, quad(23.0, 121.0, 23.1, 121.1), emptyBitmap()))
    val radar = RasterLayer("ride-radar", RADAR_SOURCE).withProperties(
        PropertyFactory.rasterOpacity(
            Expression.interpolate(Expression.linear(), Expression.zoom(), Expression.stop(12, 0.9f), Expression.stop(15, 0.3f)),
        ),
        PropertyFactory.rasterFadeDuration(0f),
    )
    style.addSource(GeoJsonSource(PASSED_SOURCE, lineJson(emptyList())))
    val passed = LineLayer("ride-passed", PASSED_SOURCE).withProperties(
        PropertyFactory.lineColor(if (dark) "#64748B" else "#94A3B8"),
        PropertyFactory.lineWidth(ROUTE_WIDTH),
        PropertyFactory.lineCap(Property.LINE_CAP_BUTT),
        PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
    )
    val ours = listOf(radar, cloud, rainBand, casing, line, traffic, passed)
    var below = routeAnchor(style.layers.map { it.id to (it is SymbolLayer) })
    ours.forEach { layer ->
        below?.let { style.addLayerAbove(layer, it) } ?: style.addLayer(layer)
        below = layer.id
    }
    // 測速點是橘色圓點；字放在點的下方，外圍描邊才看得清楚
    style.addSource(GeoJsonSource(MARKER_SOURCE, markersJson(emptyList())))
    style.addLayer(
        CircleLayer("ride-camera", MARKER_SOURCE).withProperties(
            PropertyFactory.circleColor("#F97316"),
            PropertyFactory.circleRadius(8f),
            PropertyFactory.circleStrokeColor("#FFFFFF"),
            PropertyFactory.circleStrokeWidth(2.5f),
        ).withFilter(Expression.eq(Expression.get("kind"), Expression.literal("CAMERA"))),
    )
    // 停靠點：深藍圓點，字是「1 全家」
    style.addLayer(
        CircleLayer("ride-stop", MARKER_SOURCE).withProperties(
            PropertyFactory.circleColor("#0369A1"),
            PropertyFactory.circleRadius(10f),
            PropertyFactory.circleStrokeColor("#FFFFFF"),
            PropertyFactory.circleStrokeWidth(3f),
        ).withFilter(Expression.eq(Expression.get("kind"), Expression.literal("STOP"))),
    )
    style.addLayer(
        SymbolLayer("ride-marker-text", MARKER_SOURCE).withProperties(
            PropertyFactory.textField(Expression.get("text")),
            PropertyFactory.textFont(arrayOf("Noto Sans Bold")),
            PropertyFactory.textSize(14f),
            PropertyFactory.textAnchor(Property.TEXT_ANCHOR_TOP),
            PropertyFactory.textOffset(arrayOf(0f, 0.9f)),
            PropertyFactory.textColor(if (dark) "#F1F5F9" else "#0F172A"),
            PropertyFactory.textHaloColor(if (dark) "#0F172A" else "#FFFFFF"),
            PropertyFactory.textHaloWidth(2f),
            PropertyFactory.textPadding(6f),
        ),
    )
    // 目前位置在最上面（蓋過路名也沒關係）
    style.addLayer(me)
}

private fun pointsJson(points: List<LatLon>): String {
    val coords = points.joinToString(",") { String.format(Locale.US, "[%.6f,%.6f]", it.longitude, it.latitude) }
    return """{"type":"Feature","properties":{},"geometry":{"type":"MultiPoint","coordinates":[$coords]}}"""
}

private fun markersJson(markers: List<RideMarker>): String {
    val features = markers.joinToString(",") { m ->
        val at = String.format(Locale.US, "[%.6f,%.6f]", m.position.longitude, m.position.latitude)
        """{"type":"Feature","properties":{"kind":"${m.kind.name}","text":${org.json.JSONObject.quote(m.text)}},"geometry":{"type":"Point","coordinates":$at}}"""
    }
    return """{"type":"FeatureCollection","features":[$features]}"""
}

private fun trafficJson(segments: List<TrafficSegment>): String {
    val features = segments.joinToString(",") { segment ->
        val coords = segment.points.joinToString(",") { String.format(Locale.US, "[%.6f,%.6f]", it.longitude, it.latitude) }
        """{"type":"Feature","properties":{"level":"${segment.level.name}"},"geometry":{"type":"LineString","coordinates":[$coords]}}"""
    }
    return """{"type":"FeatureCollection","features":[$features]}"""
}

private fun linesJson(lines: List<List<LatLon>>): String {
    val parts = lines.filter { it.size >= 2 }.joinToString(",") { line ->
        "[" + line.joinToString(",") { String.format(Locale.US, "[%.6f,%.6f]", it.longitude, it.latitude) } + "]"
    }
    return """{"type":"Feature","properties":{},"geometry":{"type":"MultiLineString","coordinates":[$parts]}}"""
}

private fun lineJson(points: List<LatLon>): String {
    if (points.size < 2) return """{"type":"FeatureCollection","features":[]}"""
    val coords = points.joinToString(",") { String.format(Locale.US, "[%.6f,%.6f]", it.longitude, it.latitude) }
    return """{"type":"Feature","properties":{},"geometry":{"type":"LineString","coordinates":[$coords]}}"""
}
