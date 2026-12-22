package com.wxmusic.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.haze
import dev.chrisbanes.haze.hazeChild

/**
 * 「液态玻璃 / 毛玻璃」（Liquid Glass）设计令牌与组件（v2.0.0 全面升级）：
 * - 玻璃三要素：① 背后有可透出的模糊内容（Haze 实时背景模糊只用于浮动层：底部导航 / 迷你播放条 / Toast / 顶栏；歌曲行、设置卡等
 *   列表项用静态玻璃，不做逐项 blur）；② 边缘明亮高光（1.2dp 白 38%→10% 描边 + 顶部 1.5dp 白 55% 高光）；③ 面板低不透明
 *   （白 16%→5% 或深色 55%），透出环境色 + 左上角折射光斑 + 右下角品牌色光斑 + 4% 细噪点 + 底部内阴影。
 * - 性能红线：低端机 / 设置「性能模式」关闭 Haze，回退到本文件的静态玻璃（方案 A），观感仍通透。
 */
object GlassTokens {
    val panelTop = Color.White.copy(alpha = 0.115f)
    val panelBottom = Color.White.copy(alpha = 0.035f)
    val borderTop = Color.White.copy(alpha = 0.32f)
    val borderBottom = Color.White.copy(alpha = 0.08f)
    val highlight = Color.White.copy(alpha = 0.46f)
    val innerShadow = Color.Black.copy(alpha = 0.16f)
    val corner = 24.dp
    val cornerLarge = 28.dp
    val panelBrush: Brush get() = Brush.verticalGradient(listOf(panelTop, panelBottom))
    val borderBrush: Brush get() = Brush.verticalGradient(listOf(borderTop, borderBottom))
    const val NOISE_ALPHA = 0.028f

    /** 深色玻璃底（导航栏/弹层等需要保证文字对比度的区域）：深色 0.55 + 白色上高光（v1.9.0 是 0.86，太实） */
    fun darkGlass(base: Color = Color(0xFF0E0E14), baseAlpha: Float = 0.62f): Brush = Brush.verticalGradient(
        listOf(
            Color.White.copy(alpha = 0.14f).over(base.copy(alpha = baseAlpha)),
            Color.White.copy(alpha = 0.04f).over(base.copy(alpha = baseAlpha))
        )
    )

    /** 品牌色玻璃（迷你条）：专辑主色 + 白高光 + 深底 */
    fun tintGlass(tint: Color): Brush = Brush.verticalGradient(
        listOf(
            tint.copy(alpha = 0.66f).over(Color(0xFF0E0E14).copy(alpha = 0.42f)),
            Color.White.copy(alpha = 0.07f).over(Color(0xFF141218).copy(alpha = 0.55f)),
            Color(0xFF141218).copy(alpha = 0.62f)
        )
    )
}

private fun Color.over(bg: Color): Color {
    val a = alpha + bg.alpha * (1f - alpha)
    if (a <= 0f) return Color.Transparent
    return Color(
        red = (this.red * alpha + bg.red * bg.alpha * (1f - alpha)) / a,
        green = (this.green * alpha + bg.green * bg.alpha * (1f - alpha)) / a,
        blue = (this.blue * alpha + bg.blue * bg.alpha * (1f - alpha)) / a,
        alpha = a
    )
}

/** 4% 细噪点（64×64 小位图平铺，全局缓存一张；不用大图） */
private object GlassNoise {
    val brush: ShaderBrush by lazy {
        val n = 64
        val bmp = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val px = IntArray(n * n)
        var seed = 0x2545F491L
        for (i in px.indices) {
            seed = seed * 6364136223846793005L + 1442695040888963407L
            val v = ((seed ushr 33) and 0xFF).toInt()
            px[i] = (v shl 24) or 0xFFFFFF
        }
        bmp.setPixels(px, 0, n, 0, 0, n, n)
        val img: ImageBitmap = bmp.asImageBitmap()
        ShaderBrush(ImageShader(img, TileMode.Repeated, TileMode.Repeated))
    }
}

/** 玻璃面板（v2.0.0 增强）：低不透明渐变 + 折射光斑 + 顶部高光 + 底部内阴影 + 细噪点 + 高光描边 */
@Composable
fun Modifier.glassSurface(
    shape: Shape = RoundedCornerShape(GlassTokens.corner),
    tint: Color? = null,
    brand: Color = Palette.Accent,
    noise: Boolean = true
): Modifier {
    val bg = if (tint == null) GlassTokens.panelBrush else GlassTokens.tintGlass(tint)
    return this
        .clip(shape)
        .background(bg)
        .drawWithContent {
            drawContent()
            val w = size.width; val h = size.height
            // 左上角折射光斑（白 20% 小径向渐变）
            val r1 = w * 0.42f
            drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.15f), Color.Transparent), center = Offset(0f, 0f), radius = r1), radius = r1, center = Offset(0f, 0f))
            // 右下角品牌色光斑（10%）
            val r2 = w * 0.38f
            drawCircle(Brush.radialGradient(listOf(brand.copy(alpha = 0.07f), Color.Transparent), center = Offset(w, h), radius = r2), radius = r2, center = Offset(w, h))
            // 底部内阴影（模拟玻璃厚度）
            val sh = 9.dp.toPx()
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, GlassTokens.innerShadow), startY = h - sh * 2.2f, endY = h), topLeft = Offset(0f, h - sh * 2.2f), size = Size(w, sh * 2.2f))
            // 4% 细噪点
            if (noise) drawRect(brush = GlassNoise.brush, alpha = GlassTokens.NOISE_ALPHA)
            // 顶部 1.5dp 高光（左侧 45% → 透明）
            drawRect(Brush.horizontalGradient(listOf(GlassTokens.highlight, Color.Transparent), startX = 0f, endX = w * 0.45f), topLeft = Offset(0f, 0f), size = Size(w * 0.45f, 1.5.dp.toPx()))
        }
        .border(1.2.dp, GlassTokens.borderBrush, shape)
}

/** 只叠加顶部高光 + 噪点（已有自定义背景的容器用，例如迷你条/弹层） */
@Composable
fun Modifier.glassHighlight(shape: Shape = RoundedCornerShape(GlassTokens.corner), noise: Boolean = true): Modifier =
    this.drawWithContent {
        drawContent()
        val w = size.width
        val r1 = w * 0.5f
        drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.16f), Color.Transparent), center = Offset(0f, 0f), radius = r1), radius = r1, center = Offset(0f, 0f))
        if (noise) drawRect(brush = GlassNoise.brush, alpha = GlassTokens.NOISE_ALPHA * 0.8f)
        drawRect(Brush.horizontalGradient(listOf(GlassTokens.highlight, Color.Transparent), startX = 0f, endX = w * 0.48f), topLeft = Offset(0f, 0f), size = Size(w * 0.48f, 1.5.dp.toPx()))
    }

// ====================================================================== Haze 实时背景模糊（仅用于浮动层）

/** Haze 背景源：把内容标记为可被模糊的底层（配合 [glassHaze] 使用） */
fun Modifier.glassHazeSource(state: HazeState?): Modifier = if (state != null) this.haze(state) else this

/**
 * Haze 玻璃层（随内容实时模糊）：在裁剪形状内绘制底层内容的模糊 + 深色/品牌色 tint + 噪点。
 * state 为 null（性能模式/低端机）时直接返回 this，由调用方用静态 [glassBar]/[glassSurface] 回退。
 */
fun Modifier.glassHaze(
    state: HazeState?,
    shape: Shape,
    blur: Dp = 24.dp,
    darkAlpha: Float = 0.42f,
    brand: Color = Color.Unspecified,
    noise: Float = 0.03f
): Modifier {
    if (state == null) return this
    val tintColor = if (brand == Color.Unspecified) Color(0xFF0B0B12).copy(alpha = darkAlpha)
    else brand.copy(alpha = 0.30f)
    val style = HazeStyle(
        backgroundColor = Color.Transparent,
        tint = HazeTint(tintColor),
        blurRadius = blur,
        noiseFactor = noise,
        fallbackTint = HazeTint(Color(0xFF14141C).copy(alpha = 0.80f))
    )
    return this.clip(shape).hazeChild(state, style)
}

/** 深色玻璃条（静态回退 / 非 Haze 场景）：深色 0.55 渐变 + 顶部高光 + 描边 + 细噪点 */
@Composable
fun Modifier.glassBar(
    shape: RoundedCornerShape = RoundedCornerShape(GlassTokens.corner),
    tint: Color = Color.Unspecified
): Modifier {
    val bg = if (tint == Color.Unspecified) GlassTokens.darkGlass() else {
        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.14f).over(tint.copy(alpha = 0.30f)).over(Color(0xFF0E0E14).copy(alpha = 0.50f)), Color.White.copy(alpha = 0.04f).over(Color(0xFF0E0E14).copy(alpha = 0.55f))))
    }
    return this.clip(shape)
        .background(bg)
        .drawWithContent {
            drawContent()
            val w = size.width; val h = size.height
            val r1 = w * 0.42f
            drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.16f), Color.Transparent), center = Offset(0f, 0f), radius = r1), radius = r1, center = Offset(0f, 0f))
            if (tint != Color.Unspecified) {
                val r2 = w * 0.36f
                drawCircle(Brush.radialGradient(listOf(tint.copy(alpha = 0.14f), Color.Transparent), center = Offset(w, h), radius = r2), radius = r2, center = Offset(w, h))
            }
            drawRect(brush = GlassNoise.brush, alpha = GlassTokens.NOISE_ALPHA * 0.8f)
            val sh = 8.dp.toPx()
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.12f)), startY = h - sh * 2f, endY = h), topLeft = Offset(0f, h - sh * 2f), size = Size(w, sh * 2f))
            drawRect(Brush.horizontalGradient(listOf(GlassTokens.highlight, Color.Transparent), startX = 0f, endX = w * 0.48f), topLeft = Offset(0f, 0f), size = Size(w * 0.48f, 1.5.dp.toPx()))
        }
        .border(1.2.dp, GlassTokens.borderBrush, shape)
}

/** 玻璃卡片容器（设置分区/歌单行/详情卡）：白渐变 16%→5% + 高光描边 + 顶部高光（不做 Haze） */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(GlassTokens.cornerLarge),
    brand: Color = Palette.Accent,
    content: @Composable () -> Unit
) {
    Box(modifier.glassSurface(shape, brand = brand)) { content() }
}

/** 玻璃细分割线（顶部高光感） */
@Composable
fun GlassHairline(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(Brush.horizontalGradient(listOf(GlassTokens.borderTop, Color.Transparent))))
}

/** 环境底（每页静态色斑，给玻璃提供可透出的环境色；不随滚动重绘、不做模糊） */
@Composable
fun EnvBackdrop(modifier: Modifier = Modifier, tint: Color, tint2: Color) {
    Canvas(modifier) {
        val w = size.width; val h = size.height
        drawRect(Brush.verticalGradient(listOf(Color(0xFF0B0B12), Palette.Bg, Palette.BgDeep)))
        val r = w * 1.05f
        drawCircle(Brush.radialGradient(listOf(tint.copy(alpha = 0.22f), tint.copy(alpha = 0.06f), Color.Transparent), center = Offset(w * 0.88f, h * 0.02f), radius = r), radius = r, center = Offset(w * 0.88f, h * 0.02f))
        val r2 = w * 0.95f
        drawCircle(Brush.radialGradient(listOf(tint2.copy(alpha = 0.14f), Color.Transparent), center = Offset(w * 0.06f, h * 0.62f), radius = r2), radius = r2, center = Offset(w * 0.06f, h * 0.62f))
        val r3 = w * 0.8f
        drawCircle(Brush.radialGradient(listOf(tint.copy(alpha = 0.09f), Color.Transparent), center = Offset(w * 0.5f, h * 0.98f), radius = r3), radius = r3, center = Offset(w * 0.5f, h * 0.98f))
    }
}
