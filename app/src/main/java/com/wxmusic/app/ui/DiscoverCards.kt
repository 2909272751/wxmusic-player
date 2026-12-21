package com.wxmusic.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.wxmusic.app.WxApp
import com.wxmusic.app.core.ArtistCard
import com.wxmusic.app.core.CollectionCard
import com.wxmusic.app.core.DetailKind
import com.wxmusic.app.core.SearchType
import com.wxmusic.app.core.Song
import com.wxmusic.app.core.Sources
import com.wxmusic.app.data.DiscoverRepository

/**
 * 发现/搜索共用卡片与分段（v1.4.0 自 DiscoverPage.kt 拆出）：
 * SearchTypeTabs、SongCard180、CollectionCardView、CollectionGridRow、ArtistGridRow、DiscoverResults（专辑/歌单/歌手 搜索分段结果）。
 */

/** 搜索类型分段：单曲 / 专辑 / 歌单 / 歌手 */
@Composable
fun SearchTypeTabs(current: Int, onSelect: (Int) -> Unit) {
    val labels = listOf("单曲", "专辑", "歌单", "歌手")
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp).clip(CircleShape).background(Color(0x0DFFFFFF)).border(1.dp, Palette.Line, CircleShape).padding(3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        for (i in labels.indices) {
            val sel = current == i
            Box(
                Modifier.weight(1f).clip(CircleShape).background(if (sel) Palette.TextPrimary else Color.Transparent).pressScale(0.95f, true) { onSelect(i) }.padding(vertical = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(labels[i], color = if (sel) Palette.Ink else Palette.TextSecondary, style = MaterialTheme.typography.labelLarge.copy(fontWeight = if (sel) FontWeight.ExtraBold else FontWeight.SemiBold))
            }
        }
    }
}

/** 180dp 歌曲卡片（猜你喜欢 / 歌手作品横向）；badge 可显示推荐来源标注（同歌手 / 同语种歌单 / 热门） */
@Composable
fun SongCard180(song: Song, subtitle: String = "", width: androidx.compose.ui.unit.Dp = 128.dp, badge: String = "", onClick: () -> Unit, onAdd: (() -> Unit)? = null) {
    Column(Modifier.width(width).pressScale(0.96f, true, onClick)) {
        Box(Modifier.size(width).clip(RoundedCornerShape(18.dp))) {
            CoverImage(song, Modifier.fillMaxSize(), RoundedCornerShape(18.dp))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0x99000000)))))
            if (badge.isNotBlank()) {
                Box(Modifier.align(Alignment.TopStart).padding(6.dp).clip(CircleShape).background(Color(0xB3000000)).padding(horizontal = 6.dp, vertical = 2.dp)) {
                    Text(badge, color = Palette.Accent2, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 9.5.sp), maxLines = 1)
                }
            }
            if (onAdd != null) {
                Box(
                    Modifier.align(Alignment.BottomEnd).padding(6.dp).size(26.dp).clip(CircleShape).background(Color(0xAA000000)).pressScale(0.9f, true, onAdd),
                    contentAlignment = Alignment.Center
                ) { Icon(Icons.Rounded.PlaylistAdd, "加入歌单", tint = Color.White, modifier = Modifier.size(15.dp)) }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(song.title, color = Palette.TextPrimary, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(subtitle.ifBlank { song.artist }, color = Palette.TextSecondary, style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** 专辑/歌单/榜单 卡片（150dp 圆角封面 + 渐变遮罩 + 角标） */
@Composable
fun CollectionCardView(card: CollectionCard, badge: String = "", onClick: () -> Unit) {
    val ctx = LocalContext.current
    Column(Modifier.width(150.dp).pressScale(0.96f, true, onClick)) {
        Box(Modifier.size(150.dp).clip(RoundedCornerShape(18.dp)).background(Brush.linearGradient(listOf(Color(0xFF2A2118), Color(0xFF141218))))) {
            if (card.artwork.isNotBlank()) {
                SubcomposeAsyncImage(
                    model = ImageRequest.Builder(ctx).data(card.artwork).crossfade(220).size(300).build(),
                    contentDescription = card.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
                    loading = { ShimmerBox(Modifier.fillMaxSize(), RoundedCornerShape(18.dp)) }
                )
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Icon(Icons.AutoMirrored.Rounded.QueueMusic, "歌单封面", tint = Palette.TextTertiary, modifier = Modifier.size(34.dp)) }
            }
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, 0.55f to Color(0x33000000), 1f to Color(0xB3000000))))
            if (badge.isNotBlank()) {
                Box(Modifier.align(Alignment.TopStart).padding(8.dp).clip(CircleShape).background(Color(0x99000000)).padding(horizontal = 7.dp, vertical = 2.5.dp)) {
                    Text(badge, color = Color(0xE6FFFFFF), style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 10.sp))
                }
            }
            Box(Modifier.align(Alignment.BottomEnd).padding(8.dp).size(28.dp).clip(CircleShape).background(Color(0x33FFFFFF)).border(1.dp, Color(0x40FFFFFF), CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.PlayArrow, "打开", tint = Color.White, modifier = Modifier.size(17.dp))
            }
        }
        Spacer(Modifier.height(7.dp))
        Text(card.title, color = Palette.TextPrimary, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (card.artist.isNotBlank()) Text(card.artist, color = Palette.TextSecondary, style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun CollectionGridRow(cards: List<CollectionCard>, rows: Int = 3, badgeOf: (CollectionCard) -> String = { "" }, onClick: (CollectionCard) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        for (chunk in cards.chunked(rows)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (c in chunk) {
                    Box(Modifier.weight(1f)) {
                        CollectionCardView(card = c, badge = badgeOf(c), onClick = { onClick(c) })
                    }
                }
                for (i in chunk.size until rows) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
internal fun ArtistGridRow(cards: List<ArtistCard>, onClick: (ArtistCard) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        for (chunk in cards.chunked(3)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (a in chunk) {
                    Column(Modifier.weight(1f).pressScale(0.96f, true) { onClick(a) }, horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(CircleShape).background(Brush.linearGradient(listOf(Color(0xFF2A2118), Color(0xFF141218))))) {
                            if (a.avatar.isNotBlank()) {
                                SubcomposeAsyncImage(model = ImageRequest.Builder(LocalContext.current).data(a.avatar).crossfade(200).size(240).build(), contentDescription = a.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            } else {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(a.name.take(1), color = Palette.TextPrimary, style = MaterialTheme.typography.headlineMedium) }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(a.name, color = Palette.TextPrimary, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (a.worksNum > 0) Text("${a.worksNum} 首作品", color = Palette.TextTertiary, style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp))
                    }
                }
                for (i in chunk.size until 3) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

// ====================================================================== 搜索结果（专辑 / 歌单 / 歌手 分段）

/** 搜索结果状态（v1.4.0：失败给可行动错误；命中缓存显示「缓存命中 · 0 积分」） */
private sealed interface DiscoverResultState {
    data class Loading(val cachedBefore: Boolean) : DiscoverResultState
    data class Ok(val cached: Boolean) : DiscoverResultState
    data class Err(val title: String, val message: String, val auth: Boolean) : DiscoverResultState
}

@Composable
fun DiscoverResults(app: WxApp, type: Int, query: String, source: String) {
    var st by remember { mutableStateOf<DiscoverResultState>(DiscoverResultState.Loading(false)) }
    var cols by remember { mutableStateOf<List<CollectionCard>>(emptyList()) }
    var artists by remember { mutableStateOf<List<ArtistCard>>(emptyList()) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(type, query, tick) {
        if (query.isBlank()) { cols = emptyList(); artists = emptyList(); st = DiscoverResultState.Ok(false); return@LaunchedEffect }
        val cachedBefore = app.discover.peekCached(when (type) { 1 -> "col|${SearchType.ALBUM}|1|$query"; 2 -> "col|${SearchType.SHEET}|1|$query"; else -> "artist|1|$query" })
        st = DiscoverResultState.Loading(cachedBefore)
        try {
            val cached = when (type) {
                1 -> { val r = app.discover.searchCollections(query, SearchType.ALBUM); cols = r.value; r.fromCache }
                2 -> { val r = app.discover.searchCollections(query, SearchType.SHEET); cols = r.value; r.fromCache }
                else -> { val r = app.discover.searchArtists(query); artists = r.value; r.fromCache }
            }
            st = DiscoverResultState.Ok(cached)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: DiscoverRepository.DiscoverError) {
            st = DiscoverResultState.Err(e.title, e.msg, e.auth)
        } catch (e: Exception) {
            st = DiscoverResultState.Err("搜索失败", e.message ?: "请检查网络后重试", false)
        }
    }
    val target: (CollectionCard) -> DetailTarget = { c ->
        when (type) {
            1 -> DetailTarget(DetailKind.ALBUM, c, c.source.ifBlank { "kuwo" })
            2 -> DetailTarget(DetailKind.SHEET, c, c.source.ifBlank { "kuwo" })
            else -> DetailTarget(DetailKind.ARTIST, CollectionCard(id = c.id, title = c.title, artist = "歌手", artwork = c.artwork, source = c.source.ifBlank { "kuwo" }), c.source.ifBlank { "kuwo" })
        }
    }
    Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        when (val s = st) {
            is DiscoverResultState.Loading -> Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                repeat(3) { Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { repeat(3) { ShimmerBox(Modifier.weight(1f).height(150.dp), RoundedCornerShape(18.dp)) } } }
            }
            is DiscoverResultState.Err -> ErrorState(title = s.title, message = s.message, onRetry = { tick++ })
            is DiscoverResultState.Ok -> when {
                query.isBlank() -> StateMessage(title = "输入关键词搜索", subtitle = if (type == 1) "例如：叶惠美 / 陈奕迅" else if (type == 2) "例如：粤语金曲 / 周杰伦" else "例如：周杰伦 / 林俊杰", icon = { Icon(Icons.Rounded.PlaylistAdd, null, tint = Palette.Accent2, modifier = Modifier.size(26.dp)) }, accent = Palette.Accent2)
                type == 3 -> if (artists.isEmpty()) StateMessage(title = "没有找到相关歌手", icon = { Icon(Icons.Rounded.PlaylistAdd, null, tint = Palette.Accent2, modifier = Modifier.size(26.dp)) }) else Column {
                    DiscoverCacheHint(s.cached)
                    ArtistGridRow(artists) { a ->
                        app.discoverNav.open(DetailTarget(DetailKind.ARTIST, CollectionCard(id = a.id, title = a.name, artist = "歌手", artwork = a.avatar, worksNum = a.worksNum, source = a.source.ifBlank { "kuwo" }), a.source.ifBlank { "kuwo" }, artist = a))
                    }
                }
                cols.isEmpty() -> StateMessage(title = "没有找到相关${if (type == 1) "专辑" else "歌单"}", subtitle = "换个关键词试试", icon = { Icon(Icons.Rounded.PlaylistAdd, null, tint = Palette.Accent2, modifier = Modifier.size(26.dp)) })
                else -> Column {
                    DiscoverCacheHint(s.cached)
                    CollectionGridRow(cards = cols, badgeOf = { c -> if (type == 1) c.date.takeIf { it.length >= 4 } ?: "" else c.worksNum.takeIf { it > 0 }?.let { "$it 首" } ?: "" }) { c -> app.discoverNav.open(target(c)) }
                }
            }
        }
    }
}

/** 缓存命中提示（v1.4.0）：命中 1 小时/30 分钟/按天缓存时显示「0 积分」 */
@Composable
internal fun DiscoverCacheHint(cached: Boolean, modifier: Modifier = Modifier) {
    Text(
        if (cached) "缓存命中 · 0 积分" else "来自酷我（0.5 积分/次）· 1 小时内再看 0 积分",
        color = if (cached) Palette.Good else Palette.TextTertiary,
        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
        modifier = modifier.padding(horizontal = 20.dp, vertical = 4.dp)
    )
}
