package com.wxmusic.app.ui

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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 「毛玻璃 / 液态玻璃」（Glassmorphism）设计令牌与组件（v1.9.0，深色 Nocturne 主题的全局质感升级）：
 * - 只使用**渐变 + 1dp 高光描边 + 半透明叠加**模拟玻璃，不做实时 backdrop blur（Compose 上逐帧大半径模糊开销高、兼容性差）；
 * - 播放页已用封面预模糊静态图（Modifier.blur 作用于静态层，不随帧变化）；列表项/导航/弹层均为轻量渐变，无逐项模糊；
 * - 所有面板统一：上亮下暗的白色渐变叠加（10% → 2%）、白色高光描边（22% → 6%）、圆角 22–28dp，可叠加品牌色 tint。
 */
object GlassTokens {
    val panelTop = Color.White.copy(alpha = 0.10f)
    val panelBottom = Color.White.copy(alpha = 0.02f)
    val borderTop = Color.White.copy(alpha = 0.22f)
    val borderBottom = Color.White.copy(alpha = 0.06f)
    val highlight = Color.White.copy(alpha = 0.30f)
    val corner = 24.dp
    val cornerLarge = 28.dp
    val panelBrush: Brush get() = Brush.verticalGradient(listOf(panelTop, panelBottom))
    val borderBrush: Brush get() = Brush.verticalGradient(listOf(borderTop, borderBottom))
    /** 深色玻璃底（导航栏/迷你条等需要保证文字对比度的区域）：深色半透明 + 白色上高光 */
    fun darkGlass(base: Color = Color(0xFF13131B), baseAlpha: Float = 0.86f): Brush = Brush.verticalGradient(
        listOf(
            Color.White.copy(alpha = 0.10f).over(base.copy(alpha = baseAlpha)),
            Color.White.copy(alpha = 0.02f).over(base.copy(alpha = baseAlpha))
        )
    )
    /** 品牌色玻璃（迷你条）：保留专辑主色但叠玻璃高光 */
    fun tintGlass(tint: Color): Brush = Brush.verticalGradient(
        listOf(
            tint.copy(alpha = 0.58f),
            Color.White.copy(alpha = 0.06f),
            Color(0xFF141218)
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

/** 玻璃面板：半透明白渐变 + 高光描边（可指定 Shape / 圆角 / 品牌色 tint / 强度） */
@Composable
fun Modifier.glassSurface(
    shape: Shape = RoundedCornerShape(GlassTokens.corner),
    tint: Color? = null,
    intensity: Float = 1f
): Modifier {
    val bg = if (tint == null) GlassTokens.panelBrush else GlassTokens.tintGlass(tint)
    return this
        .clip(shape)
        .background(bg)
        .border(1.dp, GlassTokens.borderBrush, shape)
}

/** 玻璃面板 + 顶部 1px 高光（更「液态」的厚玻璃感；用于导航栏/弹层/迷你条） */
@Composable
fun Modifier.glassHighlight(shape: Shape = RoundedCornerShape(GlassTokens.corner)): Modifier =
    this.drawWithContent {
        drawContent()
        // 顶部 1px 白色渐隐高光（左侧 30% → 透明），模拟玻璃边缘折射
        drawRect(
            brush = Brush.horizontalGradient(listOf(GlassTokens.highlight, Color.Transparent)),
            topLeft = Offset(0f, 0f),
            size = androidx.compose.ui.geometry.Size(size.width * 0.55f, 1.2.dp.toPx())
        )
    }

/** 深色玻璃条（底部导航/迷你条容器）：深色半透明渐变 + 高光描边 + 顶部高光 */
@Composable
fun Modifier.glassBar(shape: RoundedCornerShape = RoundedCornerShape(GlassTokens.corner)): Modifier =
    this.clip(shape)
        .background(GlassTokens.darkGlass())
        .border(1.dp, GlassTokens.borderBrush, shape)
        .glassHighlight(shape)

/** 玻璃卡片容器（设置分区/歌单行/详情操作条）：统一内边距由调用方控制 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(GlassTokens.cornerLarge),
    content: @Composable () -> Unit
) {
    Box(modifier.glassSurface(shape).glassHighlight(shape)) { content() }
}

/** 玻璃细分割线（顶部高光感） */
@Composable
fun GlassHairline(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(Brush.horizontalGradient(listOf(GlassTokens.borderTop, Color.Transparent))))
}
