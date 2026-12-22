package com.wxmusic.app.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wxmusic.app.core.Text

/**
 * ColorOS 风格进度条（v2.1.0，参照系统流体云/锁屏媒体卡）：
 * - 细轨道 2.5dp（拖动时 3.5dp），圆角；轨道白 14%、缓冲白 22%、已播放白 92%；
 * - 头部一个柔和光点（径向渐变，无大圆形 thumb）；拖动时显示 5.5dp 白点并轻微放大；
 * - 播放中进度平滑跟随（linear 220ms），暂停/拖动时直接跟手，不做无意义动画；
 * - 时间标签 11sp 灰白（拖动时高亮差值）。
 * 所有尺寸/颜色集中在这里，禁止在页面里散落常量。
 */
object ColorOSProgressTokens {
    val trackHeight = 2.5.dp
    val trackHeightDragging = 3.5.dp
    val track = Color.White.copy(alpha = 0.14f)
    val buffered = Color.White.copy(alpha = 0.22f)
    val played = Color.White.copy(alpha = 0.92f)
    val thumb = Color.White
    val thumbSize = 5.5.dp
    val glow = Color(0xFFFFC46B).copy(alpha = 0.28f)   // 极少量品牌暖色
    val glowSoft = Color.White.copy(alpha = 0.18f)
    val timeSize = 11.sp
    const val animMs = 220
    val touchHeight = 34.dp
}

/** 迷你条/列表用的细进度线（2dp、无 thumb、无光点，避免轻量区域产生额外绘制） */
@Composable
fun ColorOSProgressTrack(frac: Float, modifier: Modifier = Modifier, height: androidx.compose.ui.unit.Dp = 2.dp) {
    val f = frac.coerceIn(0f, 1f)
    Canvas(modifier.fillMaxWidth().height(height)) {
        val r = CornerRadius(size.height / 2, size.height / 2)
        drawRoundRect(ColorOSProgressTokens.track, Offset.Zero, size, r)
        if (f > 0f) drawRoundRect(ColorOSProgressTokens.played, Offset.Zero, Size(size.width * f, size.height), r)
    }
}

/**
 * 进度条（播放页）：[positionMs]/[durationMs] 来自 ticker；[playing] 决定是否平滑动画；
 * [onSeek] 拖动/点按结束回调；[onDoubleTapSeek] 双击左/右半区快退/快进（v2.1.1）。
 */
@Composable
fun ColorOSSeekBar(
    positionMs: Long,
    durationMs: Long,
    bufferedMs: Long,
    enabled: Boolean,
    playing: Boolean = true,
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
                .height(ColorOSProgressTokens.touchHeight)
                .pointerInput(enabled, durationMs) {
                    if (!enabled) return@pointerInput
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
                .pointerInput(enabled, durationMs, onDoubleTapSeek != null) {
                    if (!enabled) return@pointerInput
                    detectTapGestures(
                        onTap = { off -> onSeek(((off.x / size.width).coerceIn(0f, 1f) * dur).toLong()) },
                        onDoubleTap = { off ->
                            val delta = if (off.x < size.width / 2f) -10_000L else 10_000L
                            onDoubleTapSeek?.invoke(delta) ?: onSeek((positionMs + delta).coerceIn(0L, dur))
                        }
                    )
                }
        ) {
            val cy = size.height / 2
            val trackH = (if (dragging) ColorOSProgressTokens.trackHeightDragging else ColorOSProgressTokens.trackHeight).toPx()
            val r = CornerRadius(trackH / 2, trackH / 2)
            drawRoundRect(ColorOSProgressTokens.track, Offset(0f, cy - trackH / 2), Size(size.width, trackH), r)
            if (bufFrac > 0.01f) drawRoundRect(ColorOSProgressTokens.buffered, Offset(0f, cy - trackH / 2), Size(size.width * bufFrac, trackH), r)
            val w = size.width * frac
            if (w > 0.5f) {
                drawRoundRect(
                    Brush.horizontalGradient(listOf(Color.White.copy(alpha = 0.78f), ColorOSProgressTokens.played)),
                    Offset(0f, cy - trackH / 2), Size(w.coerceAtLeast(trackH), trackH), r
                )
                val head = Offset(w, cy)
                // 头部柔和光点（径向渐变，静止时也很淡；拖动时更亮）
                val glowR = trackH * (if (dragging) 7f else 4.5f)
                drawCircle(Brush.radialGradient(listOf(ColorOSProgressTokens.glow, ColorOSProgressTokens.glowSoft, Color.Transparent), center = head, radius = glowR), radius = glowR, center = head)
                if (dragging) {
                    drawCircle(ColorOSProgressTokens.thumb, radius = ColorOSProgressTokens.thumbSize.toPx() * 0.5f, center = head)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 1.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            val timeStyle = MaterialTheme.typography.labelSmall.copy(fontSize = ColorOSProgressTokens.timeSize, fontFeatureSettings = "tnum")
            Text(Text.fmtTime((shownMs / 1000L).toInt()), color = if (dragging) Palette.Accent2 else Color.White.copy(alpha = 0.86f), style = timeStyle)
            Text(
                if (dragging) "-" + Text.fmtTime(((dur - shownMs) / 1000L).coerceAtLeast(0).toInt()) else Text.fmtTime((dur / 1000L).toInt()),
                color = if (dragging) Palette.Accent2 else Color.White.copy(alpha = 0.55f), style = timeStyle
            )
        }
    }
}
