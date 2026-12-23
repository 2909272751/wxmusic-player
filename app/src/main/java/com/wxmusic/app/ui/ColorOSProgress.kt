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
    val track = Color.White.copy(alpha = 0.16f)
    val buffered = Color.White.copy(alpha = 0.22f)
    /** 凝光渐变：尾部淡橙 → 中段品牌橙 → 亮金 → 头部近白暖光 */
    val playedStart = Color(0xFFFF7A1A).copy(alpha = 0.25f)
    val playedMid = Color(0xFFFF7A1A).copy(alpha = 0.70f)
    val playedWarm = Color(0xFFFFB066)
    val playedHead = Color(0xFFFFF1DF)
    val glowCore = Color(0xFFFFD9A8)
    val glowEdge = Color(0xFFFFB066)
    val thumb = Color.White
    val thumbSize = 6.dp
    val timeSize = 11.sp
    val timeColor = Color.White.copy(alpha = 0.8f)
    const val animMs = 180
    val touchHeight = 34.dp
    val compactTouchHeight = 40.dp   // v2.2.3：迷你条热区 ≥40dp（透明，不挡两侧按钮）
}

/** 统一绘制：轨道 / 缓冲 / 橙金凝光进度 / 头部柔光（拖动时白点） */
private fun DrawScope.drawColorOSProgress(
    frac: Float,
    bufFrac: Float,
    trackH: Float,
    dragging: Boolean,
    showThumb: Boolean,
    glowScale: Float = 1f
) {
    val cy = size.height / 2
    val r = CornerRadius(trackH / 2, trackH / 2)
    drawRoundRect(ColorOSProgressTokens.track, Offset(0f, cy - trackH / 2), Size(size.width, trackH), r)
    if (bufFrac > 0.01f) {
        drawRoundRect(ColorOSProgressTokens.buffered, Offset(0f, cy - trackH / 2), Size(size.width * bufFrac, trackH), r)
    }
    val w = size.width * frac
    if (w <= 0.5f) return
    val brush = Brush.horizontalGradient(
        0f to ColorOSProgressTokens.playedStart,
        0.55f to ColorOSProgressTokens.playedMid,
        0.86f to ColorOSProgressTokens.playedWarm,
        1f to ColorOSProgressTokens.playedHead,
        startX = 0f,
        endX = w
    )
    drawRoundRect(brush, Offset(0f, cy - trackH / 2), Size(w.coerceAtLeast(trackH), trackH), r)
    // 头部凝光：随进度头移动的柔和光团（拖动时更大更亮）
    val head = Offset(w, cy)
    val glowR = trackH * (if (dragging) 8f else 5.5f) * glowScale
    drawCircle(
        Brush.radialGradient(
            colors = listOf(
                ColorOSProgressTokens.glowCore.copy(alpha = if (dragging) 0.55f else 0.45f),
                ColorOSProgressTokens.glowEdge.copy(alpha = 0.22f),
                Color.Transparent
            ),
            center = head,
            radius = glowR
        ),
        radius = glowR,
        center = head
    )
    if (showThumb && dragging) {
        drawCircle(ColorOSProgressTokens.thumb, radius = ColorOSProgressTokens.thumbSize.toPx() / 2f, center = head)
    }
}

/** 迷你条 / 歌词页用的细进度线（2dp、无 thumb，同一套凝光配色） */
@Composable
fun ColorOSProgressTrack(frac: Float, modifier: Modifier = Modifier, height: Dp = 2.dp) {
    val f = frac.coerceIn(0f, 1f)
    Canvas(modifier.fillMaxWidth().height(height)) {
        drawColorOSProgress(f, 0f, size.height, dragging = false, showThumb = false, glowScale = 0.8f)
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
                            if (started) dragMs = (lastX / size.width).coerceIn(0f, 1f) * dur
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
                            dragMs = (change.position.x / size.width).coerceIn(0f, 1f) * dur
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
            drawColorOSProgress(frac, bufFrac, trackH, dragging = dragging, showThumb = true)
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
