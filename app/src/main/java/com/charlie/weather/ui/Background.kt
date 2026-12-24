package com.charlie.weather.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * 依天氣與日夜決定的背景漸層。白天是淺色天空（上面放深色字），晚上維持深色（上面放白字），
 * 卡片一律是白色毛玻璃。白天上方的顏色對深色字 [com.charlie.weather.ui.theme.Palette.Ink] 都在 7:1 以上。
 */
fun backgroundColors(code: Int, isDay: Boolean): List<Color> = when {
    WeatherCodes.isThunder(code) -> if (isDay) listOf(Color(0xFF9AA9BC), Color(0xFFD3DAE3)) else listOf(Color(0xFF232634), Color(0xFF474D63))
    WeatherCodes.isSnow(code) -> if (isDay) listOf(Color(0xFFC6D8EA), Color(0xFFEEF4FA)) else listOf(Color(0xFF1E2838), Color(0xFF46566E))
    WeatherCodes.isRain(code) -> if (isDay) listOf(Color(0xFFA6BACE), Color(0xFFDCE5EE)) else listOf(Color(0xFF121A26), Color(0xFF2E3B4C))
    code == 45 || code == 48 -> if (isDay) listOf(Color(0xFFC3CCD4), Color(0xFFEEF1F4)) else listOf(Color(0xFF1E2329), Color(0xFF444B53))
    code == 3 -> if (isDay) listOf(Color(0xFFB0C4D8), Color(0xFFE4ECF3)) else listOf(Color(0xFF1A212C), Color(0xFF3B4757))
    code == 2 -> if (isDay) listOf(Color(0xFF8CC4EE), Color(0xFFDCEFFC)) else listOf(Color(0xFF0E1830), Color(0xFF34435F))
    else -> if (isDay) listOf(Color(0xFF7CC0F2), Color(0xFFE0F2FE)) else listOf(Color(0xFF070F26), Color(0xFF26355C))
}

/** 背景上（卡片外）的文字顏色：白天深色、晚上白色。 */
fun onSkyColor(isDay: Boolean): Color = if (isDay) com.charlie.weather.ui.theme.Palette.Ink else Color.White

@Composable
fun WeatherBackground(code: Int, isDay: Boolean, modifier: Modifier = Modifier) {
    // 系統開了「移除動畫」時只畫漸層：雲、雨、閃電都是一直重播的動畫，會讓對動態敏感的人不舒服
    val context = androidx.compose.ui.platform.LocalContext.current
    val animationsOff = remember(context) {
        android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
    Box(modifier.fillMaxSize().background(Brush.verticalGradient(backgroundColors(code, isDay)))) {
        if (animationsOff) return@Box
        val rain = WeatherCodes.isRain(code)
        val snow = WeatherCodes.isSnow(code)
        val thunder = WeatherCodes.isThunder(code)
        val fog = code == 45 || code == 48
        when {
            code <= 1 && isDay -> SunGlow()
            code <= 2 && !isDay -> StarsEffect()
        }
        // 雲層：多雲少量白雲；陰天、雨、雪、雷雨較多較暗的雲
        when {
            code == 2 -> CloudLayer(count = 3, color = Color.White, alpha = if (isDay) 0.22f else 0.12f, seed = 11)
            code == 3 || rain || snow || thunder -> {
                val tint = if (rain || thunder) (if (isDay) Color(0xFF8A9BAE) else Color(0xFFB8C2CC)) else Color.White
                CloudLayer(count = 4, color = tint, alpha = if (isDay) 0.16f else 0.1f, seed = 21, scale = 1.3f, speed = 0.6f)
                CloudLayer(count = 3, color = tint, alpha = if (isDay) 0.2f else 0.12f, seed = 22, scale = 1.7f, speed = 1f)
            }
        }
        if (fog) FogEffect()
        when {
            rain -> RainEffect(heavy = code in listOf(65, 67, 82) || thunder, isDay = isDay)
            snow -> SnowEffect(isDay)
        }
        if (thunder) LightningEffect()
    }
}

/** 晴天右上角緩慢呼吸的太陽光暈 */
@Composable
private fun SunGlow() {
    val pulse by rememberInfiniteTransition(label = "sun").animateFloat(
        initialValue = 0.92f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(tween(6000), RepeatMode.Reverse),
        label = "sunPulse",
    )
    Canvas(Modifier.fillMaxSize()) {
        val center = Offset(size.width * 0.85f, size.height * 0.06f)
        val radius = size.width * 0.75f * pulse
        drawCircle(
            Brush.radialGradient(
                listOf(Color(0xFFFFF4C2).copy(alpha = 0.45f), Color(0xFFFFE08A).copy(alpha = 0.12f), Color.Transparent),
                center = center,
                radius = radius,
            ),
            radius = radius,
            center = center,
        )
    }
}

private class CloudSpec(val x: Float, val y: Float, val width: Float, val speed: Float)

/** 一層往右緩慢飄動的雲；整層以 graphicsLayer 統一透明度，重疊處不會變深。 */
@Composable
private fun CloudLayer(count: Int, color: Color, alpha: Float, seed: Int, scale: Float = 1f, speed: Float = 1f) {
    val clouds = remember(seed, count) {
        val r = Random(seed)
        List(count) {
            CloudSpec(
                x = r.nextFloat(),
                y = 0.02f + r.nextFloat() * 0.22f,
                width = (0.45f + r.nextFloat() * 0.35f) * scale,
                speed = 0.6f + r.nextFloat() * 0.8f,
            )
        }
    }
    val progress by rememberInfiniteTransition(label = "clouds$seed").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween((90_000 / speed).toInt(), easing = LinearEasing)),
        label = "cloudProgress",
    )
    // 模糊讓雲的邊緣柔和（Android 12 以上有效）
    Canvas(Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha }.blur(18.dp, BlurredEdgeTreatment.Unbounded)) {
        clouds.forEach { c ->
            val w = c.width * size.width
            val travel = size.width + w * 2
            val x = ((c.x + progress * c.speed) % 1f) * travel - w
            drawCloud(Offset(x, c.y * size.height + w * 0.3f), w, color)
        }
    }
}

private fun DrawScope.drawCloud(center: Offset, w: Float, color: Color) {
    drawRoundRect(
        color,
        topLeft = Offset(center.x - w * 0.45f, center.y - w * 0.06f),
        size = Size(w * 0.9f, w * 0.22f),
        cornerRadius = CornerRadius(w * 0.11f, w * 0.11f),
    )
    drawCircle(color, radius = w * 0.2f, center = Offset(center.x - w * 0.25f, center.y))
    drawCircle(color, radius = w * 0.27f, center = Offset(center.x, center.y - w * 0.08f))
    drawCircle(color, radius = w * 0.2f, center = Offset(center.x + w * 0.24f, center.y + w * 0.01f))
}

/** 霧：數條柔和的水平霧帶左右流動 */
@Composable
private fun FogEffect() {
    val progress by rememberInfiniteTransition(label = "fog").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(40_000, easing = LinearEasing)),
        label = "fogProgress",
    )
    // 先畫水平流動的霧，再用垂直漸層遮罩（DstIn）讓上下邊緣淡出
    Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
        listOf(0.18f to 0.22f, 0.45f to 0.3f, 0.72f to 0.25f).forEachIndexed { i, (y, alpha) ->
            val shift = (if (i % 2 == 0) progress else 1 - progress) * size.width
            val bandHeight = size.height * 0.22f
            val top = y * size.height - bandHeight / 2
            val brush = Brush.horizontalGradient(
                listOf(Color.Transparent, Color.White.copy(alpha = alpha), Color.Transparent, Color.White.copy(alpha = alpha), Color.Transparent),
                startX = shift - size.width,
                endX = shift + size.width,
                tileMode = TileMode.Repeated,
            )
            drawRect(brush, topLeft = Offset(0f, top), size = Size(size.width, bandHeight))
            drawRect(
                Brush.verticalGradient(listOf(Color.Transparent, Color.Black, Color.Transparent), startY = top, endY = top + bandHeight),
                topLeft = Offset(0f, top),
                size = Size(size.width, bandHeight),
                blendMode = BlendMode.DstIn,
            )
        }
    }
}

/** 雷雨：每隔幾秒畫面閃白兩下 */
@Composable
private fun LightningEffect() {
    val flash by rememberInfiniteTransition(label = "lightning").animateFloat(
        initialValue = 0f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            keyframes {
                durationMillis = 7000
                0f at 0
                0f at 3000
                0.55f at 3060
                0.08f at 3160
                0.4f at 3240
                0f at 3500
                0f at 7000
            },
        ),
        label = "flash",
    )
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = flash }.background(Color.White))
}

private class Particle(val x: Float, val phase: Float, val speed: Float, val size: Float)

private fun particles(count: Int, seed: Int) = Random(seed).let { r ->
    List(count) { Particle(r.nextFloat(), r.nextFloat(), 0.7f + r.nextFloat() * 0.6f, r.nextFloat()) }
}

@Composable
private fun RainEffect(heavy: Boolean, isDay: Boolean) {
    val dropColor = if (isDay) com.charlie.weather.ui.theme.Palette.Rain else Color.White
    val drops = remember(heavy) { particles(if (heavy) 120 else 70, 1) }
    val progress by rememberInfiniteTransition(label = "rain").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
        label = "rainProgress",
    )
    Canvas(Modifier.fillMaxSize()) {
        val length = size.height * 0.035f
        drops.forEach { d ->
            val t = (progress * d.speed + d.phase) % 1f
            val y = t * (size.height + length) - length
            val x = d.x * size.width - t * size.width * 0.04f
            drawLine(
                color = dropColor.copy(alpha = 0.18f + d.size * 0.17f),
                start = Offset(x, y),
                end = Offset(x - length * 0.12f, y + length * (0.6f + d.size * 0.6f)),
                strokeWidth = 1.2f + d.size * 1.2f,
                cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
private fun SnowEffect(isDay: Boolean) {
    val flakeColor = if (isDay) Color(0xFF94A3B8) else Color.White
    val flakes = remember { particles(70, 2) }
    val progress by rememberInfiniteTransition(label = "snow").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(9000, easing = LinearEasing)),
        label = "snowProgress",
    )
    Canvas(Modifier.fillMaxSize()) {
        flakes.forEach { f ->
            val t = (progress * f.speed + f.phase) % 1f
            val y = t * (size.height + 20f) - 10f
            val x = f.x * size.width + sin((t * 4 + f.phase) * 2 * PI).toFloat() * 18f
            drawCircle(flakeColor.copy(alpha = 0.55f + f.size * 0.35f), radius = 2f + f.size * 4f, center = Offset(x, y))
        }
    }
}

@Composable
private fun StarsEffect() {
    val stars = remember { particles(80, 3) }
    val twinkle by rememberInfiniteTransition(label = "stars").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(4000, easing = LinearEasing), RepeatMode.Restart),
        label = "twinkle",
    )
    Canvas(Modifier.fillMaxSize()) {
        stars.forEach { s ->
            val alpha = 0.25f + 0.55f * (0.5f + 0.5f * sin((twinkle + s.phase) * 2 * PI).toFloat())
            drawCircle(
                Color.White.copy(alpha = alpha * (0.4f + s.size * 0.6f)),
                radius = 1f + s.size * 1.8f,
                center = Offset(s.x * size.width, s.phase * size.height * 0.55f),
            )
        }
    }
}
