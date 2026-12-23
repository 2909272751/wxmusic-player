package com.wxmusic.app.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wxmusic.app.core.Text

/**
 * ColorOS 17「凝光视效」进度条（v2.2.0，参照官方媒体卡 docs/screenshots/coloros17-niguang.png）：
 * - 轨道 2.5dp（拖动时 3.5dp）圆角，白 16%；缓冲白 22%；
 * - 已播放段为橙金渐变（尾淡 → 头亮：#FF7A1A 25% → 70% → #FFB066 → #FFF1DF），
 *   头部再叠一团随进度移动的柔和凝光（径向，无大圆形 thumb）；
 * - 静止无 thumb；拖动时出现 6dp 白点并轻微放大；播放中 220ms 线性平滑跟随，暂停/拖动不空转；
 * - 大条（播放页，含时间）、迷你条（compact，无时间，可 tap/拖动 seek）、歌词页细线统一同一套绘制。
 * 所有尺寸/颜色集中在这里，禁止在页面里散落常量。
 */
object ColorOSProgressTokens {
    val trackHeight = 2.5.dp
    val trackHeightDragging = 3.5.dp
    val track = Color.White.copy(alpha = 0.14f)
    val trackTopHighlight = Color.White.copy(alpha = 0.10f)
    val buffered = Color.White.copy(alpha = 0.24f)
    /** 凝光光带渐变（尾淡 → 中段琥珀 → 亮金 → 头部近白暖光），v2.2.4 按官方图加深 */
    val playedStart = Color(0xFFFF6A0F).copy(alpha = 0.35f)
    val playedMid = Color(0xFFFF8A1E).copy(alpha = 0.80f)
    val playedWarm = Color(0xFFFFB65C)
    val playedHead = Color(0xFFFFF4E4)
    /** 已播放段底部暗边（增加玻璃棒的体积感） */
    val playedShade = Color(0xFFB34A00).copy(alpha = 0.25f)
    /** 内部流光高光 */
    val flow = Color.White.copy(alpha = 0.18f)
    /** 头部光滴 */
    val dropCore = Color(0xFFFFFDF6).copy(alpha = 0.95f)
    val dropMid = Color(0xFFFFD9A8).copy(alpha = 0.55f)
    val dropEdge = Color(0xFFFF9A3C).copy(alpha = 0.18f)
    /** 光滴外圈大柔光（向上下溢出） */
    val halo = Color(0xFFFFB066).copy(alpha = 0.28f)
    // 光滴尺寸（正常 / 拖动）
    val dropW = 12.dp
    val dropH = 7.dp
    val dropWDragging = 16.dp
    val dropHDragging = 9.dp
    val haloW = 28.dp
    val haloH = 15.dp
    val thumb = Color.White
    val thumbSize = 6.dp
    val thumbRing = Color(0xFFFFD9A8).copy(alpha = 0.85f)
    val timeSize = 11.sp
    val timeColor = Color.White.copy(alpha = 0.8f)
    const val animMs = 180
    /** 流光周期（仅播放中跑，30fps） */
    const val flowPeriodMs = 2800
    val touchHeight = 34.dp
    val compactTouchHeight = 40.dp   // v2.2.3：迷你条热区 ≥40dp（透明，不挡两侧按钮）
}

/**
 * 统一绘制（v2.2.4「凝光视效」重做，分层从下到上）：
 * 1) 轨道圆角矩形（白 14%）+ 顶部 1px 高光；
 * 2) 缓冲段（白 24%）；
 * 3) 已播放光带：橙金渐变 + 内部斜向流光（[flowPhase] 0..1 循环，仅播放中传入；<0 不画）+ 顶部内高光 + 底部暗边；
 * 4) 头部光滴：径向渐变椭圆（向上下溢出的大柔光 + 核心光滴），拖动时按 [dragDir] 前后偏移；
 * 5) 拖动时光滴中心 6dp 白点 + 暖色描边。
 * 全部在 draw 阶段完成，不触发重组。
 */
private fun DrawScope.drawColorOSProgress(
    frac: Float,
    bufFrac: Float,
    trackH: Float,
    dragging: Boolean,
    showThumb: Boolean,
    glowScale: Float = 1f,
    flowPhase: Float = -1f,
    compact: Boolean = false,
    dragDir: Float = 0f
) {
    val safeFrac = if (frac.isNaN()) 0f else frac.coerceIn(0f, 1f)
    val safeBuf = if (bufFrac.isNaN()) 0f else bufFrac.coerceIn(0f, 1f)
    val cy = size.height / 2
    val top = cy - trackH / 2
    val r = CornerRadius(trackH / 2, trackH / 2)
    // 1) 轨道 + 顶部内高光
    drawRoundRect(ColorOSProgressTokens.track, Offset(0f, top), Size(size.width, trackH), r)
    drawRoundRect(
        Brush.verticalGradient(listOf(ColorOSProgressTokens.trackTopHighlight, Color.Transparent), startY = top, endY = top + trackH * 0.55f),
        Offset(0f, top), Size(size.width, trackH * 0.55f), CornerRadius(trackH / 4, trackH / 4)
    )
    // 2) 缓冲段
    if (safeBuf > 0.01f) {
        drawRoundRect(ColorOSProgressTokens.buffered, Offset(0f, top), Size(size.width * safeBuf, trackH), r)
    }
    val w = size.width * safeFrac
    if (w <= 0.5f) return
    // 3) 已播放光带
    val bandW = w.coerceAtLeast(trackH)
    val brush = Brush.horizontalGradient(
        0f to ColorOSProgressTokens.playedStart,
        0.45f to ColorOSProgressTokens.playedMid,
        0.82f to ColorOSProgressTokens.playedWarm,
        1f to ColorOSProgressTokens.playedHead,
        startX = 0f,
        endX = bandW
    )
    drawRoundRect(brush, Offset(0f, top), Size(bandW, trackH), r)
    // 内部流动高光：斜向白色光带，裁剪在已播放段内，沿进度方向循环移动
    if (flowPhase >= 0f && bandW > trackH * 3f) {
        val p = flowPhase - kotlin.math.floor(flowPhase)
        val band = bandW * 0.30f
        val cx = -band + (bandW + band * 2f) * p
        val startX = (cx - band).coerceAtLeast(-band)
        val endX = (cx + band).coerceAtMost(bandW + band)
        if (endX > startX) {
            drawRoundRect(
                Brush.linearGradient(
                    listOf(Color.Transparent, ColorOSProgressTokens.flow, Color.Transparent),
                    start = Offset(startX, top),
                    end = Offset(endX, top + trackH)
                ),
                Offset(0f, top), Size(bandW, trackH), r
            )
        }
    }
    // 顶部 1px 内高光 + 底部暗边（体积感）
    drawRoundRect(
        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.35f), Color.Transparent), startY = top, endY = top + trackH * 0.5f),
        Offset(0f, top), Size(bandW, trackH * 0.5f), CornerRadius(trackH / 4, trackH / 4)
    )
    drawRoundRect(
        Brush.verticalGradient(listOf(Color.Transparent, ColorOSProgressTokens.playedShade), startY = top + trackH * 0.5f, endY = top + trackH),
        Offset(0f, top + trackH * 0.5f), Size(bandW, trackH * 0.5f), CornerRadius(trackH / 4, trackH / 4)
    )

    // 4) 头部光滴（拖动时拉长 + 按拖动方向偏移）
    val scale = (if (compact) 0.75f else 1f) * glowScale
    val dropW = (if (dragging) ColorOSProgressTokens.dropWDragging else ColorOSProgressTokens.dropW) * scale
    val dropH = (if (dragging) ColorOSProgressTokens.dropHDragging else ColorOSProgressTokens.dropH) * scale
    val headX = (w + (if (dragging) dragDir.coerceIn(-1f, 1f) * 1.5.dp.toPx() else 0f)).coerceIn(0f, size.width)
    val head = Offset(headX, cy)
    // 外圈大柔光（向上下/前方溢出，直径约 3–4 倍轨道高）
    val haloW = ColorOSProgressTokens.haloW.toPx() * scale * (if (dragging) 1.15f else 1f)
    val haloH = ColorOSProgressTokens.haloH.toPx() * scale * (if (dragging) 1.15f else 1f)
    drawOval(
        Brush.radialGradient(
            listOf(ColorOSProgressTokens.halo, Color.Transparent),
            center = head, radius = maxOf(haloW, haloH) / 2
        ),
        topLeft = Offset(head.x - haloW / 2, head.y - haloH / 2),
        size = Size(haloW, haloH)
    )
    // 核心光滴（拉长的椭圆，中心近白 → 暖金 → 透明）
    val dw = dropW.toPx()
    val dh = dropH.toPx()
    drawOval(
        Brush.radialGradient(
            listOf(
                ColorOSProgressTokens.dropCore,
                ColorOSProgressTokens.dropMid,
                ColorOSProgressTokens.dropEdge,
                Color.Transparent
            ),
            center = head, radius = maxOf(dw, dh) / 2
        ),
        topLeft = Offset(head.x - dw / 2, head.y - dh / 2),
        size = Size(dw, dh)
    )
    // 5) 拖动白点（光滴中心）+ 暖色描边
    if (showThumb && dragging) {
        val tr = ColorOSProgressTokens.thumbSize.toPx() / 2f
        drawCircle(ColorOSProgressTokens.thumbRing, radius = tr + 1.dp.toPx(), center = head)
        drawCircle(ColorOSProgressTokens.thumb, radius = tr, center = head)
    }
}

/** 迷你条 / 歌词页用的细进度线（2dp、无 thumb，同一套凝光配色） */
@Composable
fun ColorOSProgressTrack(frac: Float, modifier: Modifier = Modifier, height: Dp = 2.dp) {
    val f = frac.coerceIn(0f, 1f)
    Canvas(modifier.fillMaxWidth().height(height)) {
        drawColorOSProgress(f, 0f, size.height, dragging = false, showThumb = false, glowScale = 0.8f, flowPhase = -1f, compact = true)
    }
}

/**
 * 统一进度条（拖动手势在这里）：
 * - [compact] = true：迷你条形态，无时间标签、触控热区 40dp、细线；
 * - tap 定位、水平拖动 seek（拖动时显示白点），大条可选双击左/右半区 ±10s；
 * - [playing] 决定是否平滑跟随；拖动/暂停时 `tween(0)` 跟手不空转。
 */
@Composable
fun ColorOSSeekBar(
    positionMs: Long,
    durationMs: Long,
    bufferedMs: Long = 0L,
    enabled: Boolean,
    playing: Boolean = true,
    compact: Boolean = false,
    onSeek: (Long) -> Unit,
    onDoubleTapSeek: ((deltaMs: Long) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var dragging by remember { mutableStateOf(false) }
    var dragMs by remember { mutableFloatStateOf(0f) }
    var dragDir by remember { mutableFloatStateOf(0f) }
    // v2.2.4：流光相位只在播放中且未拖动时运行（30fps，暂停即退出）
    val flowPhase = rememberAmbientPhase(active = playing && !dragging, periodMs = ColorOSProgressTokens.flowPeriodMs, fps = 30)
    val haptic = LocalHapticFeedback.current
    val dur = durationMs.coerceAtLeast(1L)
    val target = ((if (dragging) dragMs.toLong() else positionMs).toFloat() / dur).coerceIn(0f, 1f)
    // 播放中平滑跟随（220ms 线性），暂停/拖动不动画
    val animated by animateFloatAsState(
        targetValue = target,
        animationSpec = if (!dragging && playing) tween(ColorOSProgressTokens.animMs, easing = LinearEasing) else tween(0),
        label = "oppoSeek"
    )
    val frac = if (dragging) target else animated
    val bufFrac = (bufferedMs.toFloat() / dur).coerceIn(0f, 1f)
    val shownMs = (frac * dur).toLong()

    Column(modifier = modifier.fillMaxWidth()) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (compact) ColorOSProgressTokens.compactTouchHeight else ColorOSProgressTokens.touchHeight)
                .pointerInput(enabled, durationMs, compact) {
                    // v2.2.3：compact（迷你条）只做拖动，并消费 down —— 点/拖进度线不再触发外层「打开播放页」
                    if (!enabled || !compact) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        var lastX = down.position.x
                        var moved = 0f
                        var started = false
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            val x = ch.position.x
                            moved += kotlin.math.abs(x - lastX)
                            lastX = x
                            ch.consume()
                            if (!started && moved > viewConfiguration.touchSlop) {
                                started = true
                                dragging = true
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            if (started) {
                                val nx = (lastX / size.width).coerceIn(0f, 1f) * dur
                                dragDir = if (nx > dragMs) 1f else if (nx < dragMs) -1f else 0f
                                dragMs = nx
                            }
                            if (!ch.pressed) break
                        }
                        if (started) onSeek(dragMs.toLong())
                        dragging = false
                    }
                }
                .pointerInput(enabled, durationMs, compact) {
                    if (!enabled || compact) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = { off ->
                            dragging = true
                            dragMs = (off.x / size.width).coerceIn(0f, 1f) * dur
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        },
                        onDragEnd = {
                            if (dragging) { onSeek(dragMs.toLong()); dragging = false }
                        },
                        onDragCancel = { dragging = false },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            val nx = (change.position.x / size.width).coerceIn(0f, 1f) * dur
                            dragDir = if (nx > dragMs) 1f else if (nx < dragMs) -1f else 0f
                            dragMs = nx
                        }
                    )
                }
                .pointerInput(enabled, durationMs, onDoubleTapSeek != null, compact) {
                    if (!enabled || compact) return@pointerInput
                    detectTapGestures(
                        onTap = { off -> onSeek(((off.x / size.width).coerceIn(0f, 1f) * dur).toLong()) },
                        onDoubleTap = if (onDoubleTapSeek == null) null else { off ->
                            val delta = if (off.x < size.width / 2f) -10_000L else 10_000L
                            onDoubleTapSeek.invoke(delta)
                        }
                    )
                }
        ) {
            val trackH = (if (dragging) ColorOSProgressTokens.trackHeightDragging else ColorOSProgressTokens.trackHeight).toPx()
            drawColorOSProgress(
                frac, bufFrac, trackH, dragging = dragging, showThumb = true,
                flowPhase = if (compact) -1f else flowPhase,   // 迷你条不做流光（省电）
                compact = compact, dragDir = dragDir
            )
        }
        if (!compact) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 1.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                val timeStyle = MaterialTheme.typography.labelSmall.copy(fontSize = ColorOSProgressTokens.timeSize, fontFeatureSettings = "tnum")
                Text(Text.fmtTime((shownMs / 1000L).toInt()), color = if (dragging) Palette.Accent2 else ColorOSProgressTokens.timeColor, style = timeStyle)
                Text(
                    if (dragging) "-" + Text.fmtTime(((dur - shownMs) / 1000L).coerceAtLeast(0).toInt()) else Text.fmtTime((dur / 1000L).toInt()),
                    color = if (dragging) Palette.Accent2 else Color.White.copy(alpha = 0.55f), style = timeStyle
                )
            }
        }
    }
}
