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
import androidx.compose.ui.graphics.lerp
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
    // v2.2.6：按 ColorOS 17 锁屏实测（1264×2780 @560dpi，1dp≈3.5px）：轨道 14px≈4dp，全圆角
    val trackHeight = 4.dp
    val trackHeightDragging = 5.dp
    val compactTrackHeight = 2.5.dp
    val track = Color(0xFF3A414C).copy(alpha = 0.9f)   // 深底上实测 RGB≈(55,62,76)
    val buffered = Color.White.copy(alpha = 0.22f)
    /** 默认进度色（无封面场景）：品牌橙金 */
    val defaultAccent = Color(0xFFFF7A1A)
    /** 头部热核：已播放段最后 12% 过渡到近白 #FFFDFD */
    val headWhite = Color(0xFFFFFDFD)
    val thumb = Color.White
    val thumbSize = 6.dp
    val timeSize = 11.5.sp
    val timeColor = Color.White.copy(alpha = 0.95f)
    val timeColorRest = Color.White.copy(alpha = 0.6f)
    const val animMs = 180
    /** 流光周期（仅播放中跑，30fps）；v2.2.6 很淡，主要靠拖尾 */
    const val flowPeriodMs = 2800
    val touchHeight = 34.dp
    val compactTouchHeight = 40.dp
}

/** v2.2.6：封面主色 → 进度色（过暗混白 30%，过艳降饱和 15%；无封面用品牌橙金） */
fun progressAccentOf(albumColor: Color?): Color {
    val base = albumColor ?: return ColorOSProgressTokens.defaultAccent
    val r = base.red; val g = base.green; val b = base.blue
    val lum = 0.2126f * r + 0.7152f * g + 0.0722f * b
    var c = base
    if (lum < 0.28f) c = lerp(c, Color.White, 0.30f)
    val mx = maxOf(c.red, c.green, c.blue); val mn = minOf(c.red, c.green, c.blue)
    val sat = if (mx <= 0f) 0f else (mx - mn) / mx
    if (sat > 0.85f) {
        val gray = 0.2126f * c.red + 0.7152f * c.green + 0.0722f * c.blue
        c = lerp(c, Color(gray, gray, gray), 0.15f)
    }
    return c
}

/**
 * 统一绘制（v2.2.6 按 ColorOS 17 实测重做）：
 * - 轨道 4dp 全圆角、深灰半透明，无描边/无内高光；缓冲白 22%；
 * - 已播放段：从 [accent]（尾部 85%）线性过渡到近白，最后 12% 变成纯白热核（官方实测头 8–10px 为 (255,254,254)）；
 * - 小拖影：不是头部圆光晕，而是从头部向**左**斜向拉出的彗尾——椭圆柔光（约 44×12dp，中心偏头左 18dp）+ 一条更细更长的尾（60×5dp），
 *   向左渐隐、右侧不溢出；颜色 = 进度色柔光；
 * - 静止无圆点/光滴；拖动时头部 6dp 白点；
 * - 可选很淡的内部流光（alpha ≤0.10，播放中 30fps）。
 */
private fun DrawScope.drawColorOSProgress(
    frac: Float,
    bufFrac: Float,
    trackH: Float,
    dragging: Boolean,
    showThumb: Boolean,
    accent: Color = ColorOSProgressTokens.defaultAccent,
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
    // 1) 轨道（全圆角，无描边/内高光）
    drawRoundRect(ColorOSProgressTokens.track, Offset(0f, top), Size(size.width, trackH), r)
    // 2) 缓冲段
    if (safeBuf > 0.01f) {
        drawRoundRect(ColorOSProgressTokens.buffered, Offset(0f, top), Size(size.width * safeBuf, trackH), r)
    }
    val w = size.width * safeFrac
    if (w <= 0.5f) return
    val bandW = w.coerceAtLeast(trackH)
    // 3) 已播放光带：accent（尾，85%）→ 近白（头 12%）
    val whiteStop = ColorOSProgressTokens.headWhite
    val brush = Brush.horizontalGradient(
        0f to accent.copy(alpha = 0.85f),
        0.55f to accent,
        0.88f to lerp(accent, whiteStop, 0.92f),
        1f to whiteStop,
        startX = 0f,
        endX = bandW
    )
    drawRoundRect(brush, Offset(0f, top), Size(bandW, trackH), r)
    // 4) 小拖影（彗尾）：只在头左侧，向左渐隐；右侧不溢出
    val headX = (w + (if (dragging) dragDir.coerceIn(-1f, 1f) * 1.5.dp.toPx() else 0f)).coerceIn(0f, size.width)
    val head = Offset(headX, cy)
    val s = (if (compact) 0.55f else 1f) * glowScale
    // 主拖尾：椭圆，中心偏头左 18dp，宽 44dp 高 12dp
    val tw = 44.dp.toPx() * s
    val th = 12.dp.toPx() * s
    val tcx = (headX - 18.dp.toPx() * s).coerceIn(0f, size.width)
    drawOval(
        Brush.radialGradient(
            listOf(accent.copy(alpha = 0.55f), accent.copy(alpha = 0.20f), Color.Transparent),
            center = Offset(tcx, cy), radius = maxOf(tw, th) / 2
        ),
        topLeft = Offset((tcx - tw / 2).coerceAtLeast(-tw / 2), cy - th / 2),
        size = Size(tw, th)
    )
    // 细长尾：中心偏头左 30dp，宽 60dp 高 5dp
    val tw2 = 60.dp.toPx() * s
    val th2 = 5.dp.toPx() * s
    val tcx2 = (headX - 30.dp.toPx() * s).coerceIn(0f, size.width)
    drawOval(
        Brush.radialGradient(
            listOf(accent.copy(alpha = 0.25f), Color.Transparent),
            center = Offset(tcx2, cy), radius = maxOf(tw2, th2) / 2
        ),
        topLeft = Offset((tcx2 - tw2 / 2).coerceAtLeast(-tw2 / 2), cy - th2 / 2),
        size = Size(tw2, th2)
    )
    // 5) 头部热核：靠近头的白色亮段（已在渐变里，这里补一点径向提亮）
    drawCircle(
        Brush.radialGradient(
            listOf(Color.White.copy(alpha = 0.90f), Color.White.copy(alpha = 0.30f), Color.Transparent),
            center = head, radius = trackH * 2.2f
        ),
        radius = trackH * 2.2f, center = head
    )
    // 6) 可选的淡流光
    if (flowPhase >= 0f && bandW > trackH * 3f) {
        val p = flowPhase - kotlin.math.floor(flowPhase)
        val band = bandW * 0.30f
        val cx = -band + (bandW + band * 2f) * p
        val sx = (cx - band).coerceAtLeast(-band)
        val ex = (cx + band).coerceAtMost(bandW + band)
        if (ex > sx) {
            drawRoundRect(
                Brush.linearGradient(
                    listOf(Color.Transparent, Color.White.copy(alpha = 0.10f), Color.Transparent),
                    start = Offset(sx, top), end = Offset(ex, top + trackH)
                ),
                Offset(0f, top), Size(bandW, trackH), r
            )
        }
    }
    // 7) 拖动白点
    if (showThumb && dragging) {
        drawCircle(ColorOSProgressTokens.thumb, radius = ColorOSProgressTokens.thumbSize.toPx() / 2f, center = head)
    }
}

/** 迷你条 / 歌词页用的细进度线（2dp、无 thumb，同一套凝光配色） */
@Composable
fun ColorOSProgressTrack(frac: Float, modifier: Modifier = Modifier, height: Dp = 2.dp, accent: Color = ColorOSProgressTokens.defaultAccent) {
    val f = if (frac.isNaN()) 0f else frac.coerceIn(0f, 1f)
    Canvas(modifier.fillMaxWidth().height(height)) {
        drawColorOSProgress(f, 0f, size.height, dragging = false, showThumb = false, accent = accent, glowScale = 0.9f, flowPhase = -1f, compact = true)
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
    accent: Color = ColorOSProgressTokens.defaultAccent,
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
            val baseH = if (compact) ColorOSProgressTokens.compactTrackHeight else (if (dragging) ColorOSProgressTokens.trackHeightDragging else ColorOSProgressTokens.trackHeight)
            drawColorOSProgress(
                frac, bufFrac, baseH.toPx(), dragging = dragging, showThumb = true, accent = accent,
                glowScale = if (compact) 1f else 1f,
                flowPhase = if (compact) -1f else flowPhase,   // 迷你条不做流光（省电）
                compact = compact, dragDir = dragDir
            )
        }
        if (!compact) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 1.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                val timeStyle = MaterialTheme.typography.labelSmall.copy(fontSize = ColorOSProgressTokens.timeSize, fontFeatureSettings = "tnum")
                Text(Text.fmtTime((shownMs / 1000L).toInt()), color = ColorOSProgressTokens.timeColor, style = timeStyle)
                Text(
                    if (dragging) "-" + Text.fmtTime(((dur - shownMs) / 1000L).coerceAtLeast(0).toInt()) else Text.fmtTime((dur / 1000L).toInt()),
                    color = ColorOSProgressTokens.timeColorRest, style = timeStyle
                )
            }
        }
    }
}
