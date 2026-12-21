package com.wxmusic.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.wxmusic.app.WxApp
import com.wxmusic.app.core.Quality
import com.wxmusic.app.core.QualityInfo
import com.wxmusic.app.core.Song
import com.wxmusic.app.core.Sources
import com.wxmusic.app.core.Text
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** 按下的弹性缩放点击修饰（列表行、按钮共用） */
@Composable
fun Modifier.pressScale(scaleDown: Float = 0.96f, enabled: Boolean = true, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) scaleDown else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium), label = "pressScale"
    )
    return this
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .clickable(interactionSource = source, indication = null, enabled = enabled, onClick = onClick)
}

/**
 * 背景：墨黑底 + 顶部一束极克制的琥珀暖光 + 细噪点。开销很低（低频动画）。
 * intensity 控制暖光强度；tint 可被封面主色替换（播放页）。
 */
@Composable
fun AmbientBackground(modifier: Modifier = Modifier, tint: Color? = null, intensity: Float = 1f) {
    val transition = rememberInfiniteTransition(label = "ambient")
    val t by transition.animateFloat(0f, 1f, infiniteRepeatable(tween(30_000, easing = LinearEasing)), label = "t")
    Canvas(modifier = modifier.fillMaxSize()) {
        drawRect(Brush.verticalGradient(listOf(Color(0xFF0B0B12), Palette.Bg, Palette.BgDeep)))
        val w = size.width
        val h = size.height
        val warm = tint ?: Palette.Accent
        val a = 2 * PI.toFloat() * t
        // 顶部暖光（缓慢明暗呼吸）
        val breath = 0.80f + 0.20f * sin(a)
        val p1 = Offset(w * (0.86f + 0.05f * cos(a)), h * (-0.04f))
        drawCircle(Brush.radialGradient(listOf(warm.copy(alpha = 0.30f * intensity * breath), warm.copy(alpha = 0.08f * intensity * breath), Color.Transparent), center = p1, radius = w * 1.15f), radius = w * 1.15f, center = p1)
        // 中段一缕极淡的冷色平衡画面
        val p2 = Offset(w * (0.05f + 0.04f * sin(a + 1f)), h * 0.55f)
        drawCircle(Brush.radialGradient(listOf(Color(0xFF3B4C8C).copy(alpha = 0.10f * intensity), Color.Transparent), center = p2, radius = w * 0.9f), radius = w * 0.9f, center = p2)
        // 胶片颗粒（静态伪随机细点）
        var seed = 11L
        for (i in 0 until 90) {
            seed = seed * 6364136223846793005L + 1442695040888963407L
            val rx = ((seed ushr 33) and 0xFFFF) / 65535f
            seed = seed * 6364136223846793005L + 1442695040888963407L
            val ry = ((seed ushr 33) and 0xFFFF) / 65535f
            drawCircle(Color.White.copy(alpha = 0.018f + (i % 4) * 0.006f), radius = (0.7f + (i % 3) * 0.35f) * density, center = Offset(rx * w, ry * h))
        }
    }
}

/** 深色卡片：比背景略亮的表面 + 1px 发丝线 */
@Composable
fun InkCard(modifier: Modifier = Modifier, shape: Shape = CardShape, color: Color = Palette.Surface, border: Color = Palette.Line, contentPadding: PaddingValues = PaddingValues(16.dp), content: @Composable BoxScope.() -> Unit) {
    Box(
        modifier = modifier
            .clip(shape)
            .background(color)
            .border(1.dp, border, shape)
            .padding(contentPadding),
        content = content
    )
}

/** 小标签（胶囊，可选实心） */
@Composable
fun Tag(text: String, color: Color, modifier: Modifier = Modifier, filled: Boolean = false) {
    Box(
        modifier = modifier
            .clip(SmallShape)
            .background(if (filled) color else color.copy(alpha = 0.13f))
            .then(if (filled) Modifier else Modifier.border(1.dp, color.copy(alpha = 0.30f), SmallShape))
            .padding(horizontal = 6.dp, vertical = 1.5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = if (filled) Palette.Ink else color, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.3.sp, maxLines = 1)
    }
}

/** 来源标签：各自品牌色（在暖色主题下已调成低饱和） */
@Composable
fun SourceTag(source: String, modifier: Modifier = Modifier) {
    val def = Sources.def(source)
    Tag(def?.label ?: source, Color(sourceColor(source)), modifier)
}

fun sourceColor(source: String): Long = when (source) {
    "kuwo" -> 0xFFFFB84D
    "wangyi" -> 0xFFFF7D8E
    "migu" -> 0xFF5BD3A4
    "joox" -> 0xFF4FD1C5
    "kugou" -> 0xFF6FB1FF
    "soda" -> 0xFFFF94B8
    "bili" -> 0xFFFB8FA1
    "qq" -> 0xFFFFCF8A
    "qq_acct" -> 0xFF3ED598
    "local" -> 0xFF5FD4A0
    else -> 0xFFC9C2B8
}

/** 音质角标组：无损类薄荷绿，320K/192K 琥珀，128K/96K 暖灰 */
@Composable
fun QualityTags(infos: List<QualityInfo>, max: Int = 4, showSize: Boolean = false, modifier: Modifier = Modifier) {
    val list = remember(infos) { Quality.sorted(infos.map { it.key }).mapNotNull { k -> infos.firstOrNull { it.key == k } }.take(max) }
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        for (q in list) {
            val lossless = Quality.isLossless(q.key)
            val color = when {
                lossless -> Palette.Good
                q.key == "320k" || q.key == "192k" -> Palette.Accent2
                else -> Palette.TextSecondary
            }
            val label = buildString {
                append(Quality.badge(q.key))
                if (showSize && q.size > 0) {
                    append(' ')
                    append(Text.fmtSize(q.size))
                }
            }
            Tag(label, color)
        }
    }
}

/** 封面图（Coil 异步加载 + 内存/磁盘缓存；本地已缓存封面作离线兜底；无图时深色渐变 + 音符） */
@Composable
fun CoverImage(song: Song, modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(12.dp)) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as? WxApp
    val localFile = remember(song.artwork, song.title, song.artist) { app?.let { runCatching { it.store.coverFile(song) }.getOrNull() } }
    val model: Any? = remember(song.artwork, localFile?.absolutePath) {
        when {
            localFile != null && localFile.exists() && localFile.length() > 0 -> localFile
            song.artwork.isNotBlank() -> song.artwork
            else -> null
        }
    }
    val placeholder: @Composable () -> Unit = {
        Box(
            modifier = Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF2A231C), Color(0xFF15131A)))),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = Color(0x55FFFFFF), modifier = Modifier.size(22.dp))
        }
    }
    Box(modifier = modifier.clip(shape)) {
        if (model == null) placeholder()
        else SubcomposeAsyncImage(
            model = ImageRequest.Builder(ctx).data(model).crossfade(260).size(560).build(),
            contentDescription = song.title,
            contentScale = ContentScale.Crop,
            loading = { placeholder() },
            error = { placeholder() },
            modifier = Modifier.fillMaxSize()
        )
    }
}

/** 骨架屏 shimmer 块（暖白高光扫过） */
@Composable
fun ShimmerBox(modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(8.dp)) {
    val transition = rememberInfiniteTransition(label = "shimmer")
    val x by transition.animateFloat(-600f, 1500f, infiniteRepeatable(tween(1300, easing = LinearEasing)), label = "shimmerX")
    Box(
        modifier = modifier
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = listOf(Color(0x0AFFFFFF), Color(0x08FFFFFF), Color(0x1AFFFFFF), Color(0x08FFFFFF), Color(0x0AFFFFFF)),
                    start = Offset(x, 0f), end = Offset(x + 420f, 160f)
                )
            )
    )
}

/** 列表加载骨架（与 SongRow 同一版式） */
@Composable
fun ListSkeleton(count: Int = 6, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        repeat(count) { i ->
            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width(16.dp))
                ShimmerBox(Modifier.size(60.dp), RoundedCornerShape(14.dp))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ShimmerBox(Modifier.fillMaxWidth(if (i % 2 == 0) 0.58f else 0.44f).height(15.dp))
                    ShimmerBox(Modifier.fillMaxWidth(0.72f).height(11.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ShimmerBox(Modifier.width(36.dp).height(15.dp), RoundedCornerShape(5.dp))
                        ShimmerBox(Modifier.width(40.dp).height(15.dp), RoundedCornerShape(5.dp))
                    }
                }
                Spacer(Modifier.width(16.dp))
            }
        }
    }
}

/** 空态 / 错误态（带重试） */
@Composable
fun StateMessage(
    title: String, subtitle: String = "", icon: @Composable () -> Unit,
    actionText: String? = null, onAction: (() -> Unit)? = null,
    secondaryText: String? = null, onSecondary: (() -> Unit)? = null,
    modifier: Modifier = Modifier, accent: Color = Palette.Accent, actionFill: Brush? = null, actionTextColor: Color = Color(0xFF1A0D00)
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier.size(72.dp).clip(CircleShape).background(accent.copy(alpha = 0.10f)).border(1.dp, accent.copy(alpha = 0.28f), CircleShape),
            contentAlignment = Alignment.Center
        ) { icon() }
        Spacer(Modifier.height(18.dp))
        Text(title, style = MaterialTheme.typography.headlineSmall, color = Palette.TextPrimary, textAlign = TextAlign.Center)
        if (subtitle.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = Palette.TextSecondary, textAlign = TextAlign.Center, lineHeight = 21.sp)
        }
        if (actionText != null && onAction != null) {
            Spacer(Modifier.height(22.dp))
            GradientButton(text = actionText, large = true, fill = actionFill, textColor = actionTextColor, onClick = onAction)
        }
        if (secondaryText != null && onSecondary != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                secondaryText, color = Palette.TextSecondary, style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.pressScale(0.95f, true, onSecondary).padding(horizontal = 16.dp, vertical = 10.dp)
            )
        }
    }
}

@Composable
fun ErrorState(title: String, message: String, onRetry: (() -> Unit)?, modifier: Modifier = Modifier, offline: Boolean = false) {
    StateMessage(
        title = title,
        subtitle = message,
        icon = { Icon(if (offline) Icons.Rounded.WifiOff else Icons.Rounded.ErrorOutline, null, tint = Palette.Bad, modifier = Modifier.size(30.dp)) },
        actionText = if (onRetry != null) "重试" else null,
        onAction = onRetry,
        modifier = modifier,
        accent = Palette.Bad
    )
}

/** 主按钮：琥珀渐变胶囊，墨色文字，按下回弹 */
@Composable
fun GradientButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, large: Boolean = false, fill: Brush? = null, textColor: Color = Color(0xFF1A0D00), onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier = modifier
            .pressScale(0.95f, enabled, onClick)
            .clip(shape)
            .background(if (enabled) (fill ?: Palette.BrandGradient) else Brush.horizontalGradient(listOf(Color(0xFF2A2A33), Color(0xFF22222B))))
            .border(1.dp, if (enabled) Color(0x33FFFFFF) else Color.Transparent, shape)
            .padding(horizontal = if (large) 30.dp else 20.dp, vertical = if (large) 14.dp else 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = if (enabled) textColor else Palette.TextTertiary, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold, fontSize = if (large) 15.sp else 13.5.sp, letterSpacing = 0.3.sp))
    }
}

/** 次要按钮：描边胶囊 */
@Composable
fun GhostButton(text: String, modifier: Modifier = Modifier, color: Color = Palette.TextPrimary, fill: Color? = Color(0x0AFFFFFF), borderColor: Color = Palette.LineStrong, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier = modifier
            .pressScale(0.95f, true, onClick)
            .clip(shape)
            .background(fill ?: Color.Transparent)
            .border(1.dp, borderColor, shape)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = color, style = MaterialTheme.typography.labelLarge)
    }
}

/** 圆形图标按钮（按下回弹） */
@Composable
fun RoundIconButton(modifier: Modifier = Modifier, size: Dp = 44.dp, background: Color = Color(0x0FFFFFFF), border: Color = Color.Transparent, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        modifier = modifier
            .pressScale(0.88f, true, onClick)
            .size(size)
            .clip(CircleShape)
            .background(background)
            .then(if (border != Color.Transparent) Modifier.border(1.dp, border, CircleShape) else Modifier),
        contentAlignment = Alignment.Center
    ) { content() }
}

/** 自定义 Toast（墨色卡片 + 左侧状态色条） */
data class ToastData(val id: Long, val text: String, val isError: Boolean)

@Composable
fun ToastHost(toast: ToastData?, onDismiss: (Long) -> Unit, modifier: Modifier = Modifier) {
    LaunchedEffect(toast?.id) {
        if (toast != null) {
            delay(if (toast.isError) 3200 else 2200)
            onDismiss(toast.id)
        }
    }
    val shown = toast
    AnimatedVisibility(
        visible = shown != null,
        enter = fadeIn(tween(200)) + slideInVertically(spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMediumLow)) { it / 2 },
        exit = fadeOut(tween(180)) + slideOutVertically(tween(180)) { it / 3 },
        modifier = modifier
    ) {
        val t = shown ?: return@AnimatedVisibility
        val edge = if (t.isError) Palette.Bad else Palette.Good
        Row(
            modifier = Modifier
                .padding(horizontal = 20.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xF5181822))
                .border(1.dp, Color(0x1FFFFFFF), RoundedCornerShape(18.dp))
                .padding(start = 12.dp, end = 18.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.width(3.dp).height(18.dp).clip(CircleShape).background(edge))
            Spacer(Modifier.width(11.dp))
            Text(t.text, color = Palette.TextPrimary, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** 三点跳动的 “正在加载” 指示 */
@Composable
fun BouncingDots(color: Color = Palette.Accent, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "dots")
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        for (i in 0 until 3) {
            val y by transition.animateFloat(0f, -5f, infiniteRepeatable(tween(420, delayMillis = i * 120, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "dot$i")
            Box(Modifier.size(5.dp).graphicsLayer { translationY = y * density }.clip(CircleShape).background(color))
        }
    }
}

/** 小圆环进度 */
@Composable
fun LoadingRing(modifier: Modifier = Modifier, size: Dp = 18.dp, stroke: Dp = 2.dp, color: Color = Palette.Accent) {
    CircularProgressIndicator(modifier = modifier.size(size), color = color, strokeWidth = stroke, trackColor = color.copy(alpha = 0.15f))
}

/** 给内容加状态栏内边距 */
fun Modifier.topInset(): Modifier = this.statusBarsPadding()

/** 积分等小数格式化：整数不带小数点，否则保留 1 位 */
fun Double.fmtPts(): String = if (this == toLong().toDouble()) toLong().toString() else String.format(java.util.Locale.ROOT, "%.1f", this)

/** 小号全大写英文字母间距标签（杂志式眉题） */
@Composable
fun Eyebrow(text: String, color: Color = Palette.Accent2, modifier: Modifier = Modifier) {
    Text(text, color = color, style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 2.2.sp, fontWeight = FontWeight.Bold), modifier = modifier)
}

/** 横向细分割线 */
@Composable
fun Hairline(modifier: Modifier = Modifier, color: Color = Palette.Line) {
    Box(modifier.fillMaxWidth().height(1.dp).background(color))
}
