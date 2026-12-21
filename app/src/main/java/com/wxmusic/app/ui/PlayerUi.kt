package com.wxmusic.app.ui

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.CloseFullscreen
import androidx.compose.material.icons.rounded.OpenInFull
import com.wxmusic.app.core.LyricFollow
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import com.wxmusic.app.core.Src
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.palette.graphics.Palette as AndroidPalette
import androidx.activity.compose.BackHandler
import coil.Coil
import coil.request.ImageRequest
import com.wxmusic.app.WxApp
import com.wxmusic.app.core.LrcLine
import com.wxmusic.app.core.PlayMode
import com.wxmusic.app.core.Quality
import com.wxmusic.app.core.QualityPlan
import com.wxmusic.app.core.ResolvedUrl
import com.wxmusic.app.core.Song
import com.wxmusic.app.core.Sources
import com.wxmusic.app.core.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.roundToInt

// ====================================================================== 主色调提取（Palette）

/** 从封面提取主色调，用于播放页背景染色（主线程外执行并缓存） */
@Composable
fun rememberAlbumColor(song: Song?): Color {
    val ctx = LocalContext.current
    val fallback = Color(0xFFB85A18)
    val color by produceState<Color>(initialValue = fallback, song?.artwork, song?.title, song?.artist) {
        val s = song ?: return@produceState
        val app = ctx.applicationContext as? WxApp
        val local = app?.store?.coverFile(s)
        val data: Any = if (local != null && local.exists() && local.length() > 0) local else s.artwork.ifBlank { return@produceState }
        if (data is String && !data.startsWith("http")) return@produceState
        value = runCatching { extractColor(ctx, data) }.getOrNull() ?: fallback
    }
    return color
}

private suspend fun extractColor(ctx: android.content.Context, data: Any): Color? = withContext(Dispatchers.IO) {
    try {
        val req = ImageRequest.Builder(ctx).data(data).allowHardware(false).size(96).build()
        val r = Coil.imageLoader(ctx).execute(req)
        val bmp: Bitmap? = (r.drawable as? BitmapDrawable)?.bitmap
        if (bmp == null) return@withContext null
        suspendCancellableCoroutine<Color?> { cont ->
            AndroidPalette.from(bmp).clearFilters().maximumColorCount(24).generate { p ->
                val c = p?.vibrantSwatch?.rgb ?: p?.lightVibrantSwatch?.rgb ?: p?.mutedSwatch?.rgb ?: p?.dominantSwatch?.rgb
                val res: Color? = c?.let { Color(0xFF000000 or it.toLong()) }
                if (cont.isActive) cont.resume(res)
            }
        }
    } catch (e: Exception) {
        null
    }
}

/** 让提取的颜色与墨色底融合：保留约一半原色 + 琥珀暖色基底，避免过曝或发灰 */
private fun tuneColor(c: Color, mix: Float = 0.5f): Color {
    val base = Color(0xFF3A2412)
    return Color(
        red = c.red * mix + base.red * (1 - mix),
        green = c.green * mix + base.green * (1 - mix),
        blue = c.blue * mix + base.blue * (1 - mix),
        alpha = 1f
    )
}

// ====================================================================== 迷你播放条（悬浮胶囊）

@Composable
fun MiniPlayerBar(app: WxApp, onExpand: () -> Unit, modifier: Modifier = Modifier) {
    val current by app.playback.current.collectAsState()
    val isPlaying by app.playback.isPlaying.collectAsState()
    val buffering by app.playback.buffering.collectAsState()
    val resolving by app.playback.resolving.collectAsState()
    val position by app.playback.positionMs.collectAsState()
    val duration by app.playback.durationMs.collectAsState()
    val song = current
    val tint = rememberAlbumColor(song)

    AnimatedVisibility(
        visible = song != null,
        enter = slideInVertically(spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow)) { it } + fadeIn(),
        exit = slideOutVertically(tween(200)) { it / 2 } + fadeOut(),
        modifier = modifier
    ) {
        if (song == null) return@AnimatedVisibility
        val frac = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
        Box(
            modifier = Modifier
                .padding(horizontal = 14.dp)
                .fillMaxWidth()
                .pressScale(0.985f, true, onExpand)
                .clip(RoundedCornerShape(24.dp))
                .background(Brush.horizontalGradient(listOf(tuneColor(tint, 0.62f), Color(0xFF1A1712))))
                .border(1.dp, Color(0x2EFFFFFF), RoundedCornerShape(24.dp))
        ) {
            Column {
                Row(
                    modifier = Modifier.padding(start = 9.dp, end = 8.dp, top = 9.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        CoverImage(song, Modifier.size(46.dp), RoundedCornerShape(13.dp))
                        if (resolving || buffering) {
                            Box(Modifier.size(46.dp).clip(RoundedCornerShape(13.dp)).background(Color(0x77000000)), contentAlignment = Alignment.Center) {
                                LoadingRing(size = 22.dp, color = Palette.Accent2)
                            }
                        }
                    }
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Text(song.title, color = Color.White, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            when {
                                resolving -> "正在解析播放地址…"
                                buffering -> "缓冲中… · ${song.artist}"
                                else -> song.artist
                            },
                            color = Color(0xB8FFFFFF), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (resolving || buffering) {
                        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { LoadingRing(size = 26.dp, stroke = 2.5.dp, color = Palette.Accent2) }
                    } else {
                        RoundIconButton(size = 44.dp, background = Color(0x1FFFFFFF), onClick = { app.playback.togglePlayPause() }) {
                            AnimatedContent(targetState = isPlaying, transitionSpec = { (scaleIn(tween(160)) + fadeIn(tween(160))) togetherWith (scaleOut(tween(120)) + fadeOut(tween(120))) }, label = "miniPlay") { playing ->
                                Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "暂停" else "播放", tint = Color.White, modifier = Modifier.size(26.dp))
                            }
                        }
                    }
                    Spacer(Modifier.width(4.dp))
                    RoundIconButton(size = 40.dp, background = Color.Transparent, onClick = { app.playback.next() }) {
                        Icon(Icons.Rounded.SkipNext, "下一首", tint = Color.White, modifier = Modifier.size(26.dp))
                    }
                }
                // 细进度条
                Canvas(Modifier.fillMaxWidth().height(2.5.dp).padding(horizontal = 14.dp)) {
                    val r = CornerRadius(size.height / 2, size.height / 2)
                    drawRoundRect(Color(0x26FFFFFF), Offset.Zero, size, r)
                    drawRoundRect(Brush.horizontalGradient(listOf(Color(0xFFFF9A3C), Color(0xFFFFD08A))), Offset.Zero, Size(size.width * frac, size.height), r)
                }
                Spacer(Modifier.height(5.dp))
            }
        }
    }
}

// ====================================================================== 全屏播放页（上滑展开、下拉收起，follow finger + spring 回弹）

@Composable
fun NowPlayingSheet(app: WxApp, visible: Boolean, onCollapse: () -> Unit, onOpenQueue: () -> Unit, onHidden: () -> Unit = {}) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val progress = remember { Animatable(0f) }
    var rendered by remember { mutableStateOf(false) }
    val screenH = LocalConfiguration.current.screenHeightDp.dp
    val heightPx = with(density) { screenH.toPx() }

    LaunchedEffect(visible) {
        if (visible) {
            if (!rendered) { rendered = true; progress.snapTo(0f) }
            progress.animateTo(1f, spring(dampingRatio = 0.88f, stiffness = Spring.StiffnessMediumLow, visibilityThreshold = 0.001f))
        } else if (rendered) {
            progress.animateTo(0f, spring(dampingRatio = 0.95f, stiffness = Spring.StiffnessMedium, visibilityThreshold = 0.001f))
            rendered = false
            onHidden()
        }
    }

    if (!rendered && !visible) return

    val p = progress.value
    val haptic = LocalHapticFeedback.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                translationY = (1f - p) * heightPx
                val s = 1f - (1f - p) * 0.05f
                scaleX = s; scaleY = s
            }
            .clipToBounds()
            .background(Palette.BgDeep)
    ) {
        NowPlayingContent(
            app = app,
            onDragBy = { dy ->
                scope.launch { progress.snapTo((progress.value + dy / heightPx).coerceIn(0f, 1f)) }
            },
            onDragEnd = { velocityY ->
                scope.launch {
                    if (progress.value < 0.60f || velocityY > 1200f) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onCollapse()
                    } else {
                        progress.animateTo(1f, spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow))
                    }
                }
            },
            onCollapse = onCollapse,
            onOpenQueue = onOpenQueue
        )
    }
}

@Composable
private fun NowPlayingContent(
    app: WxApp,
    onDragBy: (Float) -> Unit,
    onDragEnd: (Float) -> Unit,
    onCollapse: () -> Unit,
    onOpenQueue: () -> Unit
) {
    val current by app.playback.current.collectAsState()
    val isPlaying by app.playback.isPlaying.collectAsState()
    val buffering by app.playback.buffering.collectAsState()
    val resolving by app.playback.resolving.collectAsState()
    val resolved by app.playback.resolvedInfo.collectAsState()
    val position by app.playback.positionMs.collectAsState()
    val duration by app.playback.durationMs.collectAsState()
    val buffered by app.playback.bufferedMs.collectAsState()
    val playMode by app.playback.playMode.collectAsState()
    val volume by app.playback.volume.collectAsState()
    val speed by app.playback.speed.collectAsState()
    val lyric by app.playback.lyric.collectAsState()
    val lyricIndex by app.playback.lyricIndex.collectAsState()
    val playingLocal by app.playback.playingLocal.collectAsState()
    val error by app.playback.error.collectAsState()
    val lyricScale = app.settings.state.collectAsState().value.lyricFontScale

    val song = current
    val albumColor = rememberAlbumColor(song)
    val tint = tuneColor(albumColor, 0.55f)
    val saturated = Color(
        red = (albumColor.red * 0.85f + Palette.Accent.red * 0.15f).coerceIn(0f, 1f),
        green = (albumColor.green * 0.85f + Palette.Accent.green * 0.15f).coerceIn(0f, 1f),
        blue = (albumColor.blue * 0.85f + Palette.Accent.blue * 0.15f).coerceIn(0f, 1f)
    )
    var showLyrics by remember { mutableStateOf(false) }
    var fullLyrics by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    var dragVel by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(song?.key) { showLyrics = false; fullLyrics = false }
    BackHandler(enabled = fullLyrics) { fullLyrics = false }

    Box(Modifier.fillMaxSize()) {
        // ---------- 背景：封面模糊 + 主色调渐变 ----------
        if (song != null && song.artwork.isNotBlank()) {
            val ctx = LocalContext.current
            val local = remember(song.artwork) { app.store.coverFile(song) }
            val model: Any = remember(song.artwork, local.exists()) { if (local.exists() && local.length() > 0) local else song.artwork }
            coil.compose.SubcomposeAsyncImage(
                model = ImageRequest.Builder(ctx).data(model).crossfade(500).size(240).build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().blur(110.dp, BlurredEdgeTreatment.Unbounded).graphicsLayer { scaleX = 1.6f; scaleY = 1.6f; alpha = 0.50f }
            )
        }
        Canvas(Modifier.fillMaxSize()) {
            // 顶部与底部保持墨色（保证文字高对比），中段透出封面主色调的暖光
            drawRect(Brush.verticalGradient(colorStops = arrayOf(
                0f to Color(0xF20A0A0F), 0.16f to Color(0xB30A0A0F), 0.38f to tint.copy(alpha = 0.55f),
                0.62f to Color(0xD90C0C12), 0.80f to Color(0xF508080C), 1f to Color(0xFF07070A)
            )))
            val p1 = Offset(size.width * 0.5f, size.height * 0.40f)
            drawCircle(Brush.radialGradient(listOf(saturated.copy(alpha = 0.34f), Color.Transparent), center = p1, radius = size.width * 0.95f), radius = size.width * 0.95f, center = p1)
            val p2 = Offset(size.width * 0.96f, size.height * 0.22f)
            drawCircle(Brush.radialGradient(listOf(Palette.Accent.copy(alpha = 0.14f), Color.Transparent), center = p2, radius = size.width * 0.6f), radius = size.width * 0.6f, center = p2)
        }

        if (song == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("还没有播放中的歌曲", color = Palette.TextSecondary) }
            return@Box
        }

        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            // ---------- 顶部栏（下拉手势区域） ----------
            Column(
                Modifier
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        detectVerticalDragGestures(
                            onVerticalDrag = { change, dragAmount ->
                                change.consume()
                                dragVel = dragAmount * 60f
                                onDragBy(dragAmount)
                            },
                            onDragEnd = { onDragEnd(dragVel) },
                            onDragCancel = { dragVel = 0f }
                        )
                    }
            ) {
                Box(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.width(38.dp).height(4.dp).clip(CircleShape).background(Color(0x55FFFFFF)))
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RoundIconButton(size = 42.dp, background = Color(0x1FFFFFFF), border = Color(0x1FFFFFFF), onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onCollapse()
                    }) { Icon(Icons.Rounded.KeyboardArrowDown, "收起", tint = Color.White, modifier = Modifier.size(26.dp)) }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Eyebrow("NOW PLAYING", Color(0xCCFFFFFF))
                        val sub = buildString {
                            append(if (song.isLocal) "本地文件" else Sources.label(song.source))
                            append(" · ")
                            append(song.album.ifBlank { "未知专辑" })
                        }
                        Text(sub, color = Color(0xB3FFFFFF), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Row(modifier = Modifier.clip(CircleShape).background(Color(0x1FFFFFFF)).border(1.dp, Color(0x1FFFFFFF), CircleShape).padding(3.dp), verticalAlignment = Alignment.CenterVertically) {
                        ViewModePill("封面", !showLyrics) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); showLyrics = false }
                        ViewModePill("歌词", showLyrics) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); showLyrics = true }
                    }
                    Spacer(Modifier.width(8.dp))
                    RoundIconButton(size = 40.dp, background = Color(0x1FFFFFFF), border = Color(0x1FFFFFFF), onClick = onOpenQueue) {
                        Icon(Icons.AutoMirrored.Rounded.QueueMusic, "播放队列", tint = Color.White, modifier = Modifier.size(21.dp))
                    }
                }
            }

            // ---------- 中部：封面 或 歌词 ----------
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Crossfade(targetState = showLyrics, animationSpec = tween(320), label = "coverLyrics") { lyricsMode ->
                    if (!lyricsMode) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(Unit) {
                                    detectVerticalDragGestures(
                                        // 下拉：跟随手指下移（松手后按距离/速度决定收起或 spring 回弹）；上滑：松手切到歌词
                                        onDragEnd = {
                                            if (dragVel < -500f) showLyrics = true
                                            else onDragEnd(dragVel)
                                        },
                                        onVerticalDrag = { change, dragAmount -> change.consume(); dragVel = dragAmount * 60f; onDragBy(dragAmount) },
                                        onDragCancel = { dragVel = 0f; onDragEnd(0f) }
                                    )
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            AlbumCover(song = song, isPlaying = isPlaying, tint = albumColor, busy = resolving || buffering, resolved = resolved, playingLocal = playingLocal, onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                showLyrics = !showLyrics
                            })
                        }
                    } else {
                        Box(Modifier.fillMaxSize()) {
                            LyricsPanel(
                                lyric = lyric, lyricIndex = lyricIndex, positionMs = position, tint = albumColor,
                                fontScale = lyricScale, onSeekLine = { ms -> app.playback.seekTo(ms) },
                                expanded = fullLyrics,
                                modifier = Modifier.fillMaxSize().padding(horizontal = 4.dp)
                            )
                            // 展开为全屏歌词 / 收起（顶部右侧小胶囊）
                            Row(
                                modifier = Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 10.dp).clip(CircleShape)
                                    .background(Color(0x991C1A18)).border(1.dp, Color(0x33FFFFFF), CircleShape)
                                    .pressScale(0.93f, true) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); fullLyrics = !fullLyrics }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(if (fullLyrics) Icons.Rounded.CloseFullscreen else Icons.Rounded.OpenInFull, if (fullLyrics) "收起歌词" else "全屏歌词", tint = Color(0xE6FFFFFF), modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(if (fullLyrics) "收起" else "全屏", color = Color(0xE6FFFFFF), style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold))
                            }
                        }
                    }
                }
            }

            // ---------- 错误提示条 ----------
            AnimatedVisibility(visible = error != null, enter = fadeIn() + slideInVertically { it / 2 }, exit = fadeOut()) {
                val msg = error
                if (msg != null) {
                    Row(
                        modifier = Modifier.padding(horizontal = 22.dp, vertical = 4.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp))
                            .background(Palette.Bad.copy(alpha = 0.16f)).border(1.dp, Palette.Bad.copy(alpha = 0.45f), RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.ErrorOutline, null, tint = Palette.Bad, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(msg, color = Color(0xFFFFC9D0), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.width(8.dp))
                        Row(
                            Modifier.clip(CircleShape).background(Palette.Bad).pressScale(0.92f, true) { app.playback.retryCurrent() }.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.Refresh, null, tint = Color.White, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("重试", color = Color.White, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }

            // ---------- 歌曲信息 + 音质/大小标签（全屏歌词时隐藏，把整屏让给歌词） ----------
            if (!fullLyrics) Column(Modifier.fillMaxWidth().padding(horizontal = 26.dp)) {
                Text(song.title, color = Color.White, style = MaterialTheme.typography.headlineLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                Text(
                    buildString {
                        append(song.artist)
                        if (song.album.isNotBlank()) append("  —  ").append(song.album)
                    },
                    color = Color(0xB8FFFFFF), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(12.dp))
                NowPlayingQualityRow(app = app, song = song, resolved = resolved, playingLocal = playingLocal)
                Spacer(Modifier.height(14.dp))
            }

            if (fullLyrics) {
                // 全屏歌词：仅保留细进度条 + 迷你控制条
                Spacer(Modifier.height(4.dp))
                LyricsMiniControls(app = app, isPlaying = isPlaying, busy = resolving || buffering, position = position, duration = if (duration > 0) duration else song.duration * 1000L, songTitle = song.title, artist = song.artist)
            }
            // ---------- 进度条 ----------
            if (!fullLyrics) SeekBar(
                positionMs = position,
                durationMs = if (duration > 0) duration else song.duration * 1000L,
                bufferedMs = buffered,
                enabled = !resolving,
                onSeek = { ms ->
                    app.playback.seekTo(ms)
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                },
                modifier = Modifier.padding(horizontal = 24.dp)
            )

            // ---------- 控制按钮 ----------
            if (!fullLyrics) Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val modeIcon = when (playMode) {
                    PlayMode.ORDER -> Icons.Rounded.Repeat
                    PlayMode.REPEAT_ONE -> Icons.Rounded.RepeatOne
                    PlayMode.SHUFFLE -> Icons.Rounded.Shuffle
                }
                val modeColor = if (playMode == PlayMode.ORDER) Color(0xCCFFFFFF) else Palette.Accent2
                RoundIconButton(size = 44.dp, background = Color.Transparent, onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    app.showToast(app.playback.cyclePlayMode().label)
                }) { Icon(modeIcon, playMode.label, tint = modeColor, modifier = Modifier.size(23.dp)) }

                RoundIconButton(size = 58.dp, background = Color(0x1FFFFFFF), border = Color(0x24FFFFFF), onClick = { app.playback.previous() }) {
                    Icon(Icons.Rounded.SkipPrevious, "上一首", tint = Color.White, modifier = Modifier.size(34.dp))
                }

                PlayPauseOrb(isPlaying = isPlaying, busy = resolving || buffering, onClick = { app.playback.togglePlayPause() })

                RoundIconButton(size = 58.dp, background = Color(0x1FFFFFFF), border = Color(0x24FFFFFF), onClick = { app.playback.next() }) {
                    Icon(Icons.Rounded.SkipNext, "下一首", tint = Color.White, modifier = Modifier.size(34.dp))
                }

                val speedLabel = when {
                    abs(speed - 1f) < 0.01f -> "1.0x"
                    abs(speed - 0.75f) < 0.01f -> "0.75x"
                    else -> String.format(Locale.ROOT, "%.2f".trimEnd('0').let { if (it.endsWith(".")) it + "0" else it }, speed).trimEnd('0').let { if (it.endsWith(".")) it + "0x" else it + "x" }
                }
                RoundIconButton(size = 44.dp, background = Color.Transparent, onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    val speeds = listOf(1f, 1.25f, 1.5f, 2f, 0.75f, 0.5f)
                    val next = speeds[(speeds.indexOfFirst { abs(it - speed) < 0.01f } + 1) % speeds.size]
                    app.playback.setSpeed(next)
                    app.showToast("倍速 ${next}x")
                }) {
                    Text(speedLabel, color = if (abs(speed - 1f) > 0.01f) Palette.Accent2 else Color(0xCCFFFFFF), style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.ExtraBold, fontSize = 13.sp))
                }
            }

            // ---------- 音量 ----------
            if (!fullLyrics) Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 30.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val volIcon = if (volume <= 0.01f) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp
                Icon(volIcon, "音量", tint = Color(0xCCFFFFFF), modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(12.dp))
                VolumeSlider(value = volume, onChange = { app.playback.setVolume(it) }, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(12.dp))
                Text("${(volume * 100).roundToInt()}%", color = Color(0x99FFFFFF), style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"), modifier = Modifier.width(38.dp), textAlign = TextAlign.End)
            }
            if (!fullLyrics) Spacer(Modifier.height(12.dp)) else Spacer(Modifier.height(8.dp))
        }
    }
}

/** 全屏歌词底部的迷你控制条：歌名 + 细进度 + 上一首/播放/下一首 */
@Composable
private fun LyricsMiniControls(app: WxApp, isPlaying: Boolean, busy: Boolean, position: Long, duration: Long, songTitle: String, artist: String) {
    val frac = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(songTitle, color = Color.White, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(artist, color = Color(0xB3FFFFFF), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            RoundIconButton(size = 44.dp, background = Color(0x1FFFFFFF), border = Color(0x24FFFFFF), onClick = { app.playback.previous() }) {
                Icon(Icons.Rounded.SkipPrevious, "上一首", tint = Color.White, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(8.dp))
            RoundIconButton(size = 52.dp, background = Palette.Accent, onClick = { app.playback.togglePlayPause() }) {
                if (busy) LoadingRing(size = 24.dp, color = Palette.Ink) else Icon(if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (isPlaying) "暂停" else "播放", tint = Palette.Ink, modifier = Modifier.size(28.dp))
            }
            Spacer(Modifier.width(8.dp))
            RoundIconButton(size = 44.dp, background = Color(0x1FFFFFFF), border = Color(0x24FFFFFF), onClick = { app.playback.next() }) {
                Icon(Icons.Rounded.SkipNext, "下一首", tint = Color.White, modifier = Modifier.size(24.dp))
            }
        }
        Spacer(Modifier.height(10.dp))
        Canvas(Modifier.fillMaxWidth().height(3.dp)) {
            val r = CornerRadius(size.height / 2, size.height / 2)
            drawRoundRect(Color(0x33FFFFFF), Offset.Zero, size, r)
            drawRoundRect(Palette.Accent, Offset.Zero, Size(size.width * frac, size.height), r)
        }
    }
}

/** 顶部栏的 封面/歌词 小胶囊：选中为暖白实心墨字 */
@Composable
private fun ViewModePill(text: String, selected: Boolean, onClick: () -> Unit) {
    val bg by animateColorAsState(if (selected) Palette.TextPrimary else Color.Transparent, tween(180), label = "pill")
    Box(
        modifier = Modifier.clip(CircleShape).background(bg).pressScale(0.92f, true, onClick).padding(horizontal = 13.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = if (selected) Palette.Ink else Color(0xB3FFFFFF), style = MaterialTheme.typography.labelMedium.copy(fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Medium))
    }
}

/**
 * 专辑封面（不再画仿黑胶）：圆角大封面 + 投影；播放时缓慢呼吸并带一圈金色光晕，
 * 暂停时轻微上浮回弹；解析/缓冲时中心显示进度环。点击可切到歌词。
 */
@Composable
private fun AlbumCover(song: Song, isPlaying: Boolean, tint: Color, busy: Boolean, resolved: ResolvedUrl?, playingLocal: Boolean, onClick: () -> Unit) {
    val breath by rememberInfiniteTransition(label = "breath").animateFloat(1f, 1.018f, infiniteRepeatable(tween(2600, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "breathA")
    val glow by rememberInfiniteTransition(label = "glow").animateFloat(0.35f, 1f, infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "glowA")
    val lift by animateFloatAsState(if (isPlaying) 1f else 0.985f, spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessLow), label = "lift")
    // 切换封面时的交叉淡入 + 轻微放大
    val appear = remember(song.key) { Animatable(0.92f) }
    LaunchedEffect(song.key) { appear.animateTo(1f, spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMediumLow)) }

    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val maxD = minOf(maxWidth.value, maxHeight.value)
        val d = (maxD * 0.74f).coerceIn(150f, 310f).dp
        Box(contentAlignment = Alignment.Center) {
            // 暖色底光（随音乐呼吸）
            Canvas(Modifier.size(d + 110.dp)) {
                val ga = (if (isPlaying) 0.50f else 0.26f) * glow
                drawCircle(Brush.radialGradient(listOf(tint.copy(alpha = ga), Color.Transparent)), radius = size.minDimension / 2)
            }
            // 封面下方的“倒影/投影”椭圆
            Canvas(Modifier.size(d).offset(y = d + 10.dp).height(36.dp).width(d * 0.8f)) {
                drawOval(Brush.radialGradient(listOf(Color(0x99000000), Color.Transparent), center = Offset(size.width / 2, size.height / 2), radius = size.width / 2))
            }
            Box(
                modifier = Modifier
                    .size(d)
                    .graphicsLayer {
                        val s = lift * appear.value * (if (isPlaying) breath else 1f)
                        scaleX = s; scaleY = s
                    }
                    .pressScale(0.97f, true, onClick)
                    .clip(RoundedCornerShape(28.dp))
                    .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(28.dp))
            ) {
                CoverImage(song, Modifier.fillMaxSize(), RoundedCornerShape(28.dp))
                // 顶部柔光
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x22FFFFFF), Color.Transparent, Color(0x33000000)))))
                if (busy) {
                    Box(Modifier.fillMaxSize().background(Color(0x66000000)), contentAlignment = Alignment.Center) {
                        LoadingRing(size = 38.dp, stroke = 3.dp, color = Palette.Accent2)
                    }
                }
            }
            // 封面角标：以实际解析到的音质为准（解析中显示目标音质），并带上文件大小
            val actual = resolved?.quality?.takeIf { it.isNotBlank() && it != "local" }
            val badgeText = when {
                busy -> "正在解析 ${Quality.badge(song.qualities.firstOrNull() ?: Quality.FLAC)}…"
                playingLocal -> "本地文件${resolved?.quality?.takeIf { it.isNotBlank() && it != "local" }?.let { " · " + Quality.badge(it) } ?: ""} · 0 积分"
                actual != null -> {
                    val lossless = Quality.isLossless(actual)
                    val size = resolved.size.takeIf { it > 0 } ?: QualityPlan.availableSize(song.qualityInfo, actual)
                    (if (lossless) "无损音质 · ${Quality.badge(actual)}" else "${Quality.badge(actual)} · ${Quality.levelText(actual)}") + (if (size > 0) " · " + Text.fmtSize(size) else "")
                }
                else -> null
            }
            if (badgeText != null) {
                val good = busy || playingLocal || (actual != null && Quality.isLossless(actual))
                Row(
                    modifier = Modifier.align(Alignment.TopStart).offset(x = 6.dp, y = 4.dp).clip(CircleShape).background(Color(0xCC0A0A0F)).border(1.dp, Color(0x33FFFFFF), CircleShape).padding(horizontal = 11.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(5.dp).clip(CircleShape).background(if (good) Palette.Good else Palette.Accent2))
                    Spacer(Modifier.width(6.dp))
                    Text(badgeText, color = Color.White, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 10.5.sp))
                }
            }
        }
    }
}

/** 大播放按钮：琥珀渐变圆 + 按压缩放 + 播放时呼吸光环 */
@Composable
private fun PlayPauseOrb(isPlaying: Boolean, busy: Boolean, onClick: () -> Unit) {
    val breathe by rememberInfiniteTransition(label = "orb").animateFloat(1f, 1.14f, infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "orbA")
    Box(contentAlignment = Alignment.Center) {
        if (isPlaying && !busy) {
            Canvas(Modifier.size(96.dp).graphicsLayer { scaleX = breathe; scaleY = breathe; alpha = ((1.14f - breathe) / 0.14f).coerceIn(0f, 1f) * 0.7f }) {
                drawCircle(Brush.radialGradient(listOf(Palette.Accent.copy(alpha = 0.45f), Color.Transparent)), radius = size.minDimension / 2)
            }
        }
        Box(
            modifier = Modifier
                .pressScale(0.88f, true, onClick)
                .size(78.dp)
                .clip(CircleShape)
                .background(Palette.BrandGradient)
                .border(1.5.dp, Color(0x55FFFFFF), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            AnimatedContent(targetState = busy to isPlaying, transitionSpec = { (scaleIn(spring(dampingRatio = 0.5f)) + fadeIn(tween(120))) togetherWith (scaleOut(tween(120)) + fadeOut(tween(120))) }, label = "orbIcon") { st ->
                when {
                    st.first -> LoadingRing(size = 30.dp, stroke = 3.dp, color = Palette.Ink)
                    st.second -> Icon(Icons.Rounded.Pause, "暂停", tint = Palette.Ink, modifier = Modifier.size(40.dp))
                    else -> Icon(Icons.Rounded.PlayArrow, "播放", tint = Palette.Ink, modifier = Modifier.size(42.dp))
                }
            }
        }
    }
}

/**
 * 正在播放页的音质/大小信息：来源 · 实际解析音质/等级 · 大小/码率 · 本地/缓存/在线
 * + 「切换音质」：弹出本曲可选档位（来自接口声明；如酷我 母带 178 MB / FLAC / 320K / 128K），
 *   选中后立即重新解析——选「臻品母带」时请求 master，QMC 加密流由播放内核实时解密。
 */
@Composable
private fun NowPlayingQualityRow(app: WxApp, song: Song, resolved: ResolvedUrl?, playingLocal: Boolean) {
    val infos = song.qualityInfo
    val settings by app.settings.state.collectAsState()
    val userPick = app.songPrefs[song.key]
    val pref = userPick ?: settings.defaultQuality
    val actualQ = resolved?.quality?.takeIf { it.isNotBlank() && it != "local" }
    var sheetOpen by remember { mutableStateOf(false) }
    val items = ArrayList<Pair<String, Color>>()
    items += (if (song.isLocal) "本地文件" else Sources.label(song.source)) to (if (playingLocal) Palette.Good else Color(0xFFD9D2C6))
    if (actualQ != null) {
        val lossless = Quality.isLossless(actualQ)
        val color = if (lossless) Palette.Good else if (actualQ == "320k" || actualQ == "192k") Palette.Accent2 else Palette.TextSecondary
        val level = Quality.levelText(actualQ)
        val qmcTag = if (resolved?.encryption == "qmc") " · 解密" else ""
        items += (Quality.badge(actualQ) + if (level.isNotBlank()) " · $level" else "" + qmcTag).let { if (level.isBlank() && qmcTag.isNotBlank()) Quality.badge(actualQ) + qmcTag else it } to color
        val size = (resolved?.size ?: 0L).takeIf { it > 0 } ?: QualityPlan.availableSize(infos, actualQ)
        val br = (resolved?.bitrate ?: 0).takeIf { it > 0 } ?: QualityPlan.availableBitrate(infos, actualQ)
        if (size > 0) items += Text.fmtSize(size) to Palette.Gold
        else if (br > 0) items += Text.fmtBitrateKbps(br) to Palette.Gold
        val ext = resolved?.ext?.uppercase(Locale.ROOT).orEmpty()
        if (resolved?.encryption != "qmc" && ext.isNotBlank() && ext != Quality.badge(actualQ)) items += ext to Palette.TextSecondary
    } else if (playingLocal) {
        val q = resolved?.quality.orEmpty()
        if (q.isNotBlank() && q != "local") items += Quality.badge(q) to Palette.Good
        items += "0 积分" to Palette.Good
    } else {
        val best = Quality.sorted(infos.map { it.key }).firstOrNull()
        if (best != null) {
            val level = Quality.levelText(best)
            items += (Quality.badge(best) + if (level.isNotBlank()) " · $level" else "") to (if (Quality.isLossless(best)) Palette.Good else Palette.Accent2)
            val size = QualityPlan.availableSize(infos, best)
            if (size > 0) items += Text.fmtSize(size) to Palette.Gold
            val extra = infos.map { it.key }.filter { it != best }.take(2).map { Quality.badge(it) }
            if (extra.isNotEmpty()) items += ("另含 " + extra.joinToString("/")) to Color(0xB8FFFFFF)
        }
        items += ("按 ${Quality.badge(pref)} 解析") to Palette.Accent2
    }
    if (resolved?.fromCache == true && !playingLocal) items += ("缓存命中 · 0 积分") to Palette.Accent2
    if (playingLocal) items += ("0 积分") to Palette.Good
    // 降级提示（实际解析低于首选）
    if (!playingLocal && resolved != null && resolved.note.isNotBlank() && resolved.encryption != "qmc") {
        items += resolved.note.take(26) to Palette.Warn
    }
    Column(Modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            for ((text, color) in items.take(3)) {
                Box(
                    Modifier.clip(RoundedCornerShape(8.dp)).background(Color(0x1FFFFFFF)).border(1.dp, color.copy(alpha = if (color == Color(0xFFD9D2C6)) 0.22f else 0.38f), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 3.dp)
                ) { Text(text, color = color, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 10.5.sp), maxLines = 1, softWrap = false) }
            }
            // 切换音质入口（本地文件无需；接口声明了多档才显示）
            if (!song.isLocal && infos.size > 1) {
                Row(
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(Palette.Accent.copy(alpha = 0.22f)).border(1.dp, Palette.Accent.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                        .pressScale(0.93f, true) { sheetOpen = true }.padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Tune, null, tint = Palette.Accent2, modifier = Modifier.size(11.dp))
                    Spacer(Modifier.width(3.dp))
                    Text("切换音质", color = Palette.Accent2, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 10.5.sp), maxLines = 1, softWrap = false)
                }
            }
        }
    }
    if (sheetOpen) {
        PlaybackQualityDialog(app = app, song = song, onDismiss = { sheetOpen = false })
    }
}

// ====================================================================== 进度条（拖动时显示预览时间与剩余时间，松手 seek）

@Composable
private fun SeekBar(positionMs: Long, durationMs: Long, bufferedMs: Long, enabled: Boolean, onSeek: (Long) -> Unit, modifier: Modifier = Modifier) {
    var dragging by remember { mutableStateOf(false) }
    var dragMs by remember { mutableFloatStateOf(0f) }
    val shown = if (dragging) dragMs.toLong() else positionMs
    val dur = durationMs.coerceAtLeast(1L)
    val frac = (shown.toFloat() / dur).coerceIn(0f, 1f)
    val bufFrac = (bufferedMs.toFloat() / dur).coerceIn(0f, 1f)
    val thumbScale by animateFloatAsState(if (dragging) 1.8f else 1f, spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium), label = "thumb")
    Column(modifier = modifier.fillMaxWidth()) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .pointerInput(enabled, durationMs) {
                    if (!enabled) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = { off ->
                            dragging = true
                            dragMs = (off.x / size.width).coerceIn(0f, 1f) * dur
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
                .pointerInput(enabled, durationMs) {
                    if (!enabled) return@pointerInput
                    detectTapGestures { off -> onSeek(((off.x / size.width).coerceIn(0f, 1f) * dur).toLong()) }
                }
        ) {
            val cy = size.height / 2
            val trackH = 4.dp.toPx()
            val r = CornerRadius(trackH / 2, trackH / 2)
            drawRoundRect(Color(0x33FFFFFF), Offset(0f, cy - trackH / 2), Size(size.width, trackH), r)
            if (bufFrac > 0.01f) drawRoundRect(Color(0x4DFFFFFF), Offset(0f, cy - trackH / 2), Size(size.width * bufFrac, trackH), r)
            val w = size.width * frac
            drawRoundRect(Brush.horizontalGradient(listOf(Color(0xFFFF8A2B), Color(0xFFFFC46B))), Offset(0f, cy - trackH / 2), Size(w.coerceAtLeast(trackH), trackH), r)
            val tx = w.coerceIn(trackH / 2, size.width - trackH / 2)
            val tr = 6.5.dp.toPx() * thumbScale
            drawCircle(Color(0x44FF9A3C), radius = tr * 2f, center = Offset(tx, cy))
            drawCircle(Color(0xFFFFF4E0), radius = tr, center = Offset(tx, cy))
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(Text.fmtTime((shown / 1000L).toInt()), color = if (dragging) Palette.Accent2 else Color(0xE6FFFFFF), style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"))
            if (dragging) Text("-" + Text.fmtTime(((dur - shown) / 1000L).coerceAtLeast(0).toInt()), color = Palette.Accent2, style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"))
            else Text(Text.fmtTime((dur / 1000L).toInt()), color = Color(0x99FFFFFF), style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"))
        }
    }
}

// ====================================================================== 音量滑块

@Composable
private fun VolumeSlider(value: Float, onChange: (Float) -> Unit, modifier: Modifier = Modifier) {
    Canvas(
        modifier = modifier
            .height(30.dp)
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { off -> onChange((off.x / size.width).coerceIn(0f, 1f)) },
                    onHorizontalDrag = { change, _ -> change.consume(); onChange((change.position.x / size.width).coerceIn(0f, 1f)) }
                )
            }
            .pointerInput(Unit) {
                detectTapGestures { off -> onChange((off.x / size.width).coerceIn(0f, 1f)) }
            }
    ) {
        val cy = size.height / 2
        val h = 3.5.dp.toPx()
        val r = CornerRadius(h / 2, h / 2)
        drawRoundRect(Color(0x26FFFFFF), Offset(0f, cy - h / 2), Size(size.width, h), r)
        val w = size.width * value.coerceIn(0f, 1f)
        drawRoundRect(Brush.horizontalGradient(listOf(Color(0xFFFF9A3C), Color(0xFFFFC46B))), Offset(0f, cy - h / 2), Size(w.coerceAtLeast(h), h), r)
        drawCircle(Color(0xFFFFF4E0), radius = 6.5.dp.toPx(), center = Offset(w.coerceIn(6.5.dp.toPx(), size.width - 6.5.dp.toPx()), cy))
    }
}

// ====================================================================== 歌词面板（锚点居中 · 可靠自动滚动 · 手动滚动暂停跟随 · 逐行动画）

/**
 * 歌词面板（参考 QQ 音乐 / Apple Music / 椒盐音乐 的「当前行固定居中」体验）：
 * 1. 锚点布局：LazyColumn 顶部/底部 contentPadding = 视口高度/2 - 半行高，使任意一行都能滚动到视口正中；
 *    当前行始终垂直居中于此区域（BoxWithConstraints 取真实容器高度，横竖屏/分屏/字号缩放都准确）。
 * 2. 可靠自动滚动：lyricIndex 变化 → 把当前行滚动到锚点位置，并按 layoutInfo 里该 item 的真实 offset/高度
 *    计算微调量（LyricFollow.centerDelta），再等两帧校正一次（当前行加粗放大导致行高变化后仍保持正中）；
 *    首次进入歌词 / 切歌 / 加载完成 → 直接无动画定位到当前行。
 * 3. 手动滚动：检测到用户拖动/惯性（isScrollInProgress 且非程序滚动）→ 暂停自动跟随；停止 3 秒后自动恢复并回到当前行。
 * 4. 点击任意行 → 跳转到该行时间并立即居中。
 * 5. 逐行动画：当前行 21.5sp 加粗 + 暖金渐变 + 轻微放大回弹，上下行按距离递减透明度，长行自动换行不截断。
 */
@Composable
fun LyricsPanel(
    lyric: com.wxmusic.app.player.PlaybackController.LyricState,
    lyricIndex: Int,
    positionMs: Long,
    tint: Color,
    fontScale: Float = 1f,
    onSeekLine: (Long) -> Unit,
    modifier: Modifier = Modifier,
    textAlign: TextAlign = TextAlign.Center,
    expanded: Boolean = false
) {
    val timed = lyric.lines.isNotEmpty()
    val plainLines = remember(lyric.plain) { lyric.plain.split('\n').map { it.trim() }.filter { it.isNotBlank() }.map { LrcLine(-1, it) } }
    val lines: List<LrcLine> = if (timed) lyric.lines else plainLines
    val count = lines.size

    when {
        lyric.loading && count == 0 -> {
            Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                LoadingRing(size = 30.dp, stroke = 2.5.dp)
                Spacer(Modifier.height(14.dp))
                Text("歌词加载中…", color = Color(0xB3FFFFFF), style = MaterialTheme.typography.bodyMedium)
            }
        }
        count == 0 -> {
            Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Box(Modifier.size(64.dp).clip(CircleShape).background(Color(0x1FFFFFFF)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Lyrics, null, tint = Color(0x99FFFFFF), modifier = Modifier.size(30.dp))
                }
                Spacer(Modifier.height(14.dp))
                Text(if (lyric.error.isNotBlank() && lyric.error != "暂无歌词") lyric.error else "暂无歌词，请欣赏", color = Color(0xCCFFFFFF), style = MaterialTheme.typography.titleMedium)
            }
        }
        else -> LyricsAnchoredList(
            lines = lines, timed = timed, lyricIndex = lyricIndex, tint = tint, fontScale = fontScale,
            align = textAlign, onSeekLine = onSeekLine, modifier = modifier, expanded = expanded
        )
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun LyricsAnchoredList(
    lines: List<LrcLine>,
    timed: Boolean,
    lyricIndex: Int,
    tint: Color,
    fontScale: Float,
    align: TextAlign,
    onSeekLine: (Long) -> Unit,
    modifier: Modifier,
    expanded: Boolean
) {
    val listState = rememberLazyListState()
    val count = lines.size
    val anchor = LyricFollow.anchorIndex(lyricIndex, count)

    // 自动跟随状态
    var autoFollow by remember { mutableStateOf(true) }
    var programmatic by remember { mutableStateOf(false) }
    var recenterTick by remember { mutableIntStateOf(0) }
    var userScrollTick by remember { mutableIntStateOf(0) }
    var firstDone by remember(lines) { mutableStateOf(false) }
    var lastAnchor by remember { mutableIntStateOf(-1) }

    BoxWithConstraints(modifier = modifier.fillMaxSize().clipToBounds()) {
        val density = LocalDensity.current
        val viewportH = constraints.maxHeight
        val spacing = if (expanded) 24.dp else 20.dp
        // 上下留白 = 半个视口 - 8dp：必须略大于「半视口 - 半行高」，这样即使第一行/最后一行在滚动边界，
        // 它的中心也略微越过正中、可再向前/向后滚动几 dp 精确对齐到正中（否则会被边界夹住而偏上/偏下）
        val edgePad = with(density) { (viewportH / 2 - 8.dp.toPx()).coerceAtLeast(0f).toDp() }

        // ---- 手动滚动检测：只认「用户手指拖动」（DragInteraction），程序自身的自动滚动不会误触发 ----
        LaunchedEffect(listState) {
            listState.interactionSource.interactions.collect { inter ->
                if (inter is androidx.compose.foundation.interaction.DragInteraction.Start) {
                    autoFollow = false
                }
            }
        }
        // 用户滚动（含惯性滑动）停下来后 → 3 秒后自动恢复跟随并回到当前句
        LaunchedEffect(listState) {
            snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
                if (!scrolling && !autoFollow) userScrollTick++
            }
        }
        LaunchedEffect(userScrollTick) {
            if (userScrollTick == 0) return@LaunchedEffect
            delay(LyricFollow.MANUAL_HOLD_MS)
            if (!listState.isScrollInProgress && !autoFollow) {
                autoFollow = true
                recenterTick++
            }
        }

        // ---- 当前行变化 → 锚点居中 ----
        LaunchedEffect(anchor, recenterTick, timed, count, viewportH) {
            if (!timed || count == 0 || viewportH <= 0) return@LaunchedEffect
            if (!autoFollow && recenterTick == 0) return@LaunchedEffect
            if (!autoFollow) return@LaunchedEffect
            val animate = firstDone && lastAnchor >= 0 && recenterTick == 0
            val from = lastAnchor
            programmatic = true
            try {
                // 初次：无动画直接定位；之后：平滑滚动（相邻行 ~380ms，大跨度 ~540ms）
                centerAnchor(listState, anchor, viewportH, animate = animate, durationMs = LyricFollow.scrollDurationMs(from.coerceAtLeast(0), anchor))
                firstDone = true
                lastAnchor = anchor
                // 等当前行字号/字重切换引发的行高变化完成重组布局后，再校正两次确保严格居中
                repeat(if (animate) 3 else 2) {
                    delay(if (animate) 80 else 48)
                    val info = listState.layoutInfo
                    val v = info.visibleItemsInfo.firstOrNull { it.index == anchor } ?: return@repeat
                    // 行顶边在容器中的真实位置 = visibleItemsInfo.offset - viewportStartOffset（顶部 contentPadding 计入 viewportStartOffset）
                    val d = LyricFollow.centerDelta(v.offset, v.size, viewportH, info.viewportStartOffset)
                    if (abs(d) > 1.5f) {
                        if (animate) listState.animateScrollBy(d, tween(140, easing = FastOutSlowInEasing)) else listState.scrollBy(d)
                    } else return@repeat
                }
            } catch (_: CancellationException) {
            } finally {
                programmatic = false
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            contentPadding = PaddingValues(top = edgePad, bottom = edgePad),
            verticalArrangement = Arrangement.spacedBy(spacing)
        ) {
            itemsIndexed(lines, key = { i, l -> "$i-${l.timeMs}" }) { i, line ->
                val active = timed && i == lyricIndex
                val distance = if (!timed) 0 else if (lyricIndex < 0) abs(i) + 1 else abs(i - lyricIndex)
                LyricLineView(
                    line = line, active = active, distance = distance, timed = timed,
                    tint = tint, fontScale = fontScale, align = align, expanded = expanded,
                    modifier = Modifier.animateItem(),
                    onClick = {
                        if (timed && line.timeMs >= 0) {
                            // 点击跳转：恢复自动跟随并立即定位到该行
                            autoFollow = true
                            userScrollTick = 0
                            recenterTick++
                            onSeekLine(line.timeMs)
                        }
                    }
                )
            }
        }
        // 上下渐隐遮罩（不拦截触摸）
        Box(Modifier.fillMaxWidth().height(if (expanded) 96.dp else 64.dp).align(Alignment.TopCenter).background(Brush.verticalGradient(listOf(Color(0xE60A0A0F), Color(0xB30A0A0F).copy(alpha = 0.35f), Color.Transparent))))
        Box(Modifier.fillMaxWidth().height(if (expanded) 110.dp else 80.dp).align(Alignment.BottomCenter).background(Brush.verticalGradient(listOf(Color.Transparent, Color(0x990C0C12), Color(0xE60C0C12)))))
        // 用户在浏览歌词时右侧显示「回到当前句」提示，方便一键回正
        AnimatedVisibility(visible = !autoFollow && timed, enter = fadeIn(tween(160)), exit = fadeOut(tween(160)), modifier = Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = 14.dp)) {
            Row(
                modifier = Modifier.clip(CircleShape).background(Color(0xE61C1A18)).border(1.dp, Palette.Accent.copy(alpha = 0.55f), CircleShape)
                    .pressScale(0.93f, true) {
                        programmatic = true
                        recenterTick++
                        autoFollow = true
                    }.padding(horizontal = 11.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Lyrics, null, tint = Palette.Accent2, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(5.dp))
                Text("回到当前句", color = Palette.Accent2, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold))
            }
        }
    }
}

/** 把 anchor 行滚到视口正中：目标行已可见 → 直接按真实 layoutInfo 计算微调量；不可见 → 先滚到它再微调 */
private suspend fun centerAnchor(listState: androidx.compose.foundation.lazy.LazyListState, anchor: Int, viewportH: Int, animate: Boolean, durationMs: Int) {
    fun deltaNow(): Float? {
        val info = listState.layoutInfo
        val v = info.visibleItemsInfo.firstOrNull { it.index == anchor } ?: return null
        return LyricFollow.centerDelta(v.offset, v.size, viewportH, info.viewportStartOffset)
    }
    var d = deltaNow()
    if (d == null) {
        if (animate) listState.animateScrollToItem(anchor) else listState.scrollToItem(anchor)
        withFrameNanos { }
        d = deltaNow()
        if (d == null) {
            // 极少见：目标行仍未测量（视口极小），再等一帧
            withFrameNanos { }
            d = deltaNow()
        }
    }
    if (d != null && abs(d) > 0.5f) {
        if (animate) listState.animateScrollBy(d, tween(durationMs, easing = FastOutSlowInEasing)) else listState.scrollBy(d)
    }
}

@Composable
private fun LyricLineView(
    line: LrcLine, active: Boolean, distance: Int, timed: Boolean, tint: Color, fontScale: Float, align: TextAlign, expanded: Boolean,
    modifier: Modifier = Modifier, onClick: () -> Unit
) {
    // 当前行：21.5sp 加粗 + 暖金渐变 + 轻微放大回弹；其他行 16.5sp，按与当前行的距离逐级变淡
    val scale by animateFloatAsState(if (active) 1.03f else 1f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow), label = "lyScale")
    val alpha by animateFloatAsState(LyricFollow.lineAlpha(distance, timed), tween(360), label = "lyAlpha")
    val fs = fontScale.coerceIn(0.8f, 1.4f) * if (expanded) 1.06f else 1f
    val activeSize = (21.5f * fs).sp
    val idleSize = (16.5f * fs).sp
    val idleColor by animateColorAsState(Color(0xFFF5F1EA), tween(260), label = "lyColor")
    val interaction = remember { MutableInteractionSource() }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 26.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                this.alpha = alpha
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0.5f)
            }
            .clickable(interactionSource = interaction, indication = null, enabled = timed, onClick = onClick),
        horizontalAlignment = when (align) {
            TextAlign.Start -> Alignment.Start
            TextAlign.End -> Alignment.End
            else -> Alignment.CenterHorizontally
        }
    ) {
        if (active) {
            Text(
                text = line.text.ifBlank { "♪" },
                style = androidx.compose.ui.text.TextStyle(
                    brush = Brush.linearGradient(listOf(Color(0xFFFFF3DC), Color(0xFFFFC46B), Color(0xFFFFE2B0))),
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = activeSize,
                    lineHeight = (30.5f * fs).sp,
                    letterSpacing = 0.4.sp,
                    textAlign = align
                )
            )
        } else {
            Text(
                text = line.text.ifBlank { "♪" },
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = idleSize, lineHeight = (25.5f * fs).sp, textAlign = align),
                color = idleColor
            )
        }
        if (line.translation.isNotBlank()) {
            Spacer(Modifier.height(3.dp))
            Text(
                text = line.translation,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = ((if (active) 14f else 12.5f) * fs).sp, lineHeight = (20f * fs).sp, textAlign = align),
                color = if (active) Palette.Accent2.copy(alpha = 0.95f) else Color(0xFFA39E96)
            )
        }
    }
}
