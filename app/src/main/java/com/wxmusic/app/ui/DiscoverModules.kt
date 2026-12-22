package com.wxmusic.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wxmusic.app.WxApp
import com.wxmusic.app.core.ArtistCard
import com.wxmusic.app.core.CollectionCard
import com.wxmusic.app.core.DetailKind
import com.wxmusic.app.core.Song
import com.wxmusic.app.core.Sources
import com.wxmusic.app.core.Src
import com.wxmusic.app.data.DiscoverRepository
import com.wxmusic.app.data.HistoryEntry
import kotlinx.coroutines.launch
import java.util.Calendar

/**
 * 发现页模块（v1.5.0，参考 QQ 音乐首页「推荐」）：每日推荐 / 热门榜单（带前 3 首预览）/ 新歌速递 / 热门歌手 /
 * 分类歌单 / 场景电台。每个模块是独立 composable，放在 LazyColumn 的 item 里 —— 只有滚动到可视区域（被 LazyColumn 组合）时
 * 才触发自己的 LaunchedEffect 加载，进入发现页只加载首屏必需，避免一次全请求耗积分。
 */

/** 左右渐隐边缘的横向列表（内容被裁切的一侧叠加 36dp 渐隐） */
@Composable
internal fun FadeEdgeRow(
    state: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp),
    spacing: androidx.compose.ui.unit.Dp = 12.dp,
    modifier: Modifier = Modifier,
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit
) {
    val canLeft by remember { derivedStateOf { state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > 4 } }
    val canRight by remember {
        derivedStateOf {
            val li = state.layoutInfo
            val last = li.visibleItemsInfo.lastOrNull()?.index ?: -1
            li.totalItemsCount > 0 && last < li.totalItemsCount - 1
        }
    }
    Box(
        modifier.fillMaxWidth().drawWithContent {
            drawContent()
            val w = 36.dp.toPx()
            if (canLeft) {
                drawRect(Brush.horizontalGradient(listOf(Color(0xFF0A0A0F), Color(0x000A0A0F)), startX = 0f, endX = w), topLeft = Offset(0f, 0f), size = Size(w, size.height))
            }
            if (canRight) {
                drawRect(Brush.horizontalGradient(listOf(Color(0x000A0A0F), Color(0xFF0A0A0F)), startX = size.width - w, endX = size.width), topLeft = Offset(size.width - w, 0f), size = Size(w, size.height))
            }
        }
    ) {
        LazyRow(state = state, contentPadding = contentPadding, horizontalArrangement = Arrangement.spacedBy(spacing), content = content)
    }
}

/** 模块标题行：左侧眉题 + 说明，右侧「更多 >」/「收起」 */
@Composable
private fun ModuleHeader(eyebrow: String, sub: String = "", subColor: Color = Palette.TextTertiary, expandable: Boolean = false, expanded: Boolean = false, onToggle: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Eyebrow(eyebrow, Palette.Accent2)
            if (sub.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(sub, style = MaterialTheme.typography.bodySmall, color = subColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (expandable && onToggle != null) {
            Text(
                if (expanded) "收起" else "更多 >", color = Palette.Accent2, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                modifier = Modifier.clip(CircleShape).pressScale(0.92f, true, onToggle).padding(horizontal = 8.dp, vertical = 6.dp)
            )
        }
    }
}

// ====================================================================== 1. 每日推荐（猜你喜欢，保留来源徽标）

@Composable
internal fun DailyModule(app: WxApp, historyEntries: List<HistoryEntry>, reloadKey: Int, active: Boolean = true) {
    // 未停稳在发现页时不组合任何内容（不跑 shimmer 动画、不发请求）
    if (!active) return
    var forYou by remember { mutableStateOf<List<Song>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var cached by remember { mutableStateOf(false) }
    LaunchedEffect(historyEntries.size, reloadKey) {
        loading = true
        try {
            if (historyEntries.isNotEmpty()) {
                val fyKey = "foryou|" + historyEntries.filter { !it.skipped || it.completed }.take(4).joinToString(",") { it.song.key }
                val wasCached = app.recommender.peekCached(fyKey)
                forYou = app.recommender.forYou(historyEntries, 12)
                cached = wasCached
            } else {
                val hotKey = "hot|" + com.wxmusic.app.data.RecommendRepository.DEFAULT_KEYWORDS.joinToString(",")
                val wasCached = app.recommender.peekCached(hotKey)
                forYou = app.recommender.discoverHot(limit = 12)
                cached = wasCached
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { forYou = emptyList() }
        loading = false
    }
    val cal = remember { Calendar.getInstance() }
    val dateLabel = "${cal.get(Calendar.MONTH) + 1}月${cal.get(Calendar.DAY_OF_MONTH)}日"
    val hasHistory = historyEntries.isNotEmpty()
    Column(Modifier.padding(top = 18.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Eyebrow("DAILY · ${if (hasHistory) "每日推荐" else "热门推荐"} · $dateLabel", Palette.Accent2)
                Spacer(Modifier.height(3.dp))
                Text(
                    (if (hasHistory) "根据你最近听过的歌推荐 · 每天更新" else "还没有听歌记录 · 先听听热门歌曲") +
                        if (cached) " · 缓存命中 0 积分" else " · 首次约 0.5–1 积分，当天缓存",
                    style = MaterialTheme.typography.bodySmall, color = if (cached) Palette.Good else Palette.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            if (forYou.isNotEmpty()) {
                Row(
                    Modifier.clip(CircleShape).background(Palette.Accent.copy(alpha = 0.18f)).border(1.dp, Palette.Accent.copy(alpha = 0.5f), CircleShape)
                        .pressScale(0.93f, true) { app.playback.playNextAll(forYou); app.showToast("已加入后续播放：${forYou.size} 首") }.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.PlayArrow, "加入后续播放", tint = Palette.Accent2, modifier = Modifier.size(13.dp))
                    Text("加入后续播放", color = Palette.Accent2, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold))
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        when {
            loading && forYou.isEmpty() -> FadeEdgeRow { items(4) { ShimmerBox(Modifier.width(128.dp).height(128.dp), RoundedCornerShape(18.dp)) } }
            forYou.isNotEmpty() -> FadeEdgeRow {
                itemsIndexed(forYou, key = { i, s -> "fy-$i-${s.key}" }) { idx, s ->
                    SongCard180(song = s, subtitle = "基于你听过", badge = s.recSource, onClick = { app.playback.playFrom(forYou, idx) }, onAdd = { app.openPlaylistPicker(listOf(s)) })
                }
            }
        }
    }
}

// ====================================================================== 2. 热门榜单（精选卡片 + 前 3 首预览；更多 → 全部榜单分组）

@Composable
internal fun HotChartsModule(app: WxApp, nav: DiscoverNav, reloadKey: Int, active: Boolean = true) {
    if (!active) return
    var charts by remember { mutableStateOf<List<CollectionCard>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<DiscoverRepository.DiscoverError?>(null) }
    var cached by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }
    var expanded by remember { mutableStateOf(false) }
    var groups by remember { mutableStateOf<List<com.wxmusic.app.core.TopListGroup>>(emptyList()) }
    var groupsLoading by remember { mutableStateOf(false) }
    var groupsError by remember { mutableStateOf<DiscoverRepository.DiscoverError?>(null) }

    LaunchedEffect(reloadKey, tick) {
        loading = true; error = null
        try {
            val r = app.discover.featuredCharts(); charts = r.value; cached = r.fromCache
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: DiscoverRepository.DiscoverError) { error = e; charts = emptyList() } catch (e: Exception) { error = DiscoverRepository.DiscoverError("加载失败", e.message ?: "请检查网络", offline = true); charts = emptyList() }
        loading = false
    }
    // 「更多」展开完整榜单分组（topLists 三源聚合，1 小时缓存 0 积分）—— 只有点开才加载
    LaunchedEffect(expanded, reloadKey, tick) {
        if (!expanded) return@LaunchedEffect
        groupsLoading = true; groupsError = null
        try {
            groups = app.discover.topLists().value
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: DiscoverRepository.DiscoverError) { groupsError = e; groups = emptyList() } catch (e: Exception) { groupsError = DiscoverRepository.DiscoverError("加载失败", e.message ?: "请检查网络", offline = true); groups = emptyList() }
        groupsLoading = false
    }

    Column(Modifier.padding(top = 24.dp)) {
        ModuleHeader(
            eyebrow = "CHARTS · 热门榜单",
            sub = when {
                error != null -> "加载失败，点此重试"
                cached -> "缓存命中 · 0 积分 · 1 小时缓存"
                else -> "前 3 首预览 · 1 小时缓存 · 点卡片看完整榜单"
            },
            subColor = if (error != null) Palette.Warn else if (cached) Palette.Good else Palette.TextTertiary,
            expandable = error == null, expanded = expanded, onToggle = { if (error != null) tick++ else expanded = !expanded }
        )
        Spacer(Modifier.height(10.dp))
        when {
            loading && charts.isEmpty() -> FadeEdgeRow {
                items(3) { ShimmerBox(Modifier.width(232.dp).height(150.dp), RoundedCornerShape(20.dp)) }
            }
            error != null -> ErrorState(title = error?.title ?: "加载失败", message = error?.msg ?: "请检查网络后重试", onRetry = { tick++ }, offline = error?.offline == true)
            else -> FadeEdgeRow(spacing = 12.dp) {
                items(charts, key = { "chart-${it.source}-${it.id}" }) { c ->
                    ChartPreviewCard(app = app, card = c, onClick = { nav.open(DetailTarget(DetailKind.TOP, c, c.source.ifBlank { Src.KUWO })) })
                }
            }
        }
        if (expanded && error == null) {
            Spacer(Modifier.height(14.dp))
            when {
                groupsLoading && groups.isEmpty() -> Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) { repeat(3) { ShimmerBox(Modifier.width(150.dp).height(150.dp), RoundedCornerShape(18.dp)) } }
                groupsError != null -> ErrorState(title = groupsError?.title ?: "加载失败", message = groupsError?.msg ?: "请检查网络后重试", onRetry = { tick++ }, offline = groupsError?.offline == true)
                else -> for (g in groups) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(3.dp).height(12.dp).clip(CircleShape).background(Palette.Accent))
                        Spacer(Modifier.width(7.dp))
                        Text(g.title, color = Palette.TextPrimary, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
                    }
                    FadeEdgeRow { items(g.lists, key = { "top-${it.source}-${it.id}" }) { c -> CollectionCardView(card = c, badge = "榜单", onClick = { nav.open(DetailTarget(DetailKind.TOP, c, c.source.ifBlank { Src.KUWO })) }) } }
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }
}

/** 热门榜单卡片：封面 + 榜名 + 来源 + 前 3 首歌名预览（每张卡片被横向列表组合时才取预览 → 懒加载省积分） */
@Composable
private fun ChartPreviewCard(app: WxApp, card: CollectionCard, onClick: () -> Unit) {
    var preview by remember(card.source, card.id) { mutableStateOf<List<Song>?>(null) }
    LaunchedEffect(card.source, card.id) {
        preview = runCatching { app.discover.chartPreview(card, 3).value }.getOrDefault(emptyList())
    }
    Column(
        Modifier.width(232.dp).pressScale(0.96f, true, onClick).clip(RoundedCornerShape(20.dp)).background(Palette.Surface).border(1.dp, Palette.Line, RoundedCornerShape(20.dp)).padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(46.dp).clip(RoundedCornerShape(12.dp))) {
                CoverImage(Song(source = card.source.ifBlank { Src.KUWO }, id = card.id, title = card.title, artwork = card.artwork), Modifier.size(46.dp), RoundedCornerShape(12.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(card.title, color = Palette.TextPrimary, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold, fontSize = 14.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(Sources.label(card.source.ifBlank { Src.KUWO }) + " · 榜单", color = Palette.TextTertiary, style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp), maxLines = 1)
            }
            Icon(Icons.Rounded.PlayArrow, "查看榜单", tint = Palette.Accent2, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.height(9.dp))
        val list = preview
        if (list == null) {
            repeat(3) { i ->
                Spacer(Modifier.height(if (i == 0) 0.dp else 7.dp))
                ShimmerBox(Modifier.fillMaxWidth(if (i == 1) 0.72f else 0.88f).height(11.dp), RoundedCornerShape(4.dp))
            }
        } else if (list.isEmpty()) {
            Text("暂无预览", color = Palette.TextTertiary, style = MaterialTheme.typography.labelSmall)
        } else {
            for ((i, s) in list.withIndex()) {
                Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${i + 1}", color = Palette.Accent2, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.ExtraBold, fontSize = 11.sp), modifier = Modifier.width(14.dp))
                    Text("${s.title} - ${s.artist}", color = Palette.TextSecondary, style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

// ====================================================================== 3. 新歌速递（新歌榜前 10 首，点播即加入队列）

@Composable
internal fun NewSongsModule(app: WxApp, reloadKey: Int, active: Boolean = true) {
    if (!active) return
    var songs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<DiscoverRepository.DiscoverError?>(null) }
    var cached by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(reloadKey, tick) {
        loading = true; error = null
        try {
            val r = app.discover.newSongs(10); songs = r.value; cached = r.fromCache
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: DiscoverRepository.DiscoverError) { error = e; songs = emptyList() } catch (e: Exception) { error = DiscoverRepository.DiscoverError("加载失败", e.message ?: "请检查网络", offline = true); songs = emptyList() }
        loading = false
    }
    Column(Modifier.padding(top = 24.dp)) {
        ModuleHeader(
            eyebrow = "NEW · 新歌速递",
            sub = when {
                error != null -> "加载失败，点此重试"
                cached -> "来自新歌榜 · 缓存命中 · 0 积分"
                else -> "新歌榜前 10 首 · 点歌即加入队列 · 约 0–0.5 积分（1 小时缓存）"
            },
            subColor = if (cached) Palette.Good else Palette.TextTertiary
        )
        Spacer(Modifier.height(10.dp))
        when {
            loading && songs.isEmpty() -> FadeEdgeRow { items(4) { ShimmerBox(Modifier.width(132.dp).height(132.dp), RoundedCornerShape(18.dp)) } }
            error != null -> ErrorState(title = error?.title ?: "加载失败", message = error?.msg ?: "请检查网络后重试", onRetry = { tick++ }, offline = error?.offline == true)
            songs.isEmpty() -> Text("新歌榜暂时没有可展示的歌曲", color = Palette.TextTertiary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
            else -> FadeEdgeRow(spacing = 12.dp) {
                itemsIndexed(songs, key = { i, s -> "ns-$i-${s.key}" }) { _, s ->
                    SongCard180(
                        song = s, subtitle = s.artist, width = 132.dp, badge = "新歌",
                        onClick = { app.playback.playNow(s); app.showToast("已加入队列并播放：${s.title}") },
                        onAdd = { app.openPlaylistPicker(listOf(s)) }
                    )
                }
            }
        }
    }
}

// ====================================================================== 4. 热门歌手（头像占位不发请求；点开才查 id 并进入歌手页）

@Composable
internal fun HotArtistsModule(app: WxApp, nav: DiscoverNav, reloadKey: Int, active: Boolean = true) {
    if (!active) return
    val scope = rememberCoroutineScope()
    val all = app.discover.HOT_ARTISTS
    var expanded by remember { mutableStateOf(false) }
    var loadingName by remember { mutableStateOf<String?>(null) }
    val shown = if (expanded) all else all.take(10)
    fun openArtist(name: String) {
        if (loadingName != null) return
        loadingName = name
        scope.launch {
            try {
                val r = app.discover.artistByName(name)
                val a: ArtistCard = r.value
                val src = a.source.ifBlank { Src.KUWO }
                nav.open(DetailTarget(DetailKind.ARTIST, CollectionCard(id = a.id, title = a.name, artist = "歌手", artwork = a.avatar, worksNum = a.worksNum, source = src), src, artist = a))
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: DiscoverRepository.DiscoverError) {
                app.showToast(e.msg, true)
            } catch (e: Exception) {
                app.showToast("加载歌手失败：${e.message ?: "请检查网络后重试"}", true)
            } finally {
                loadingName = null
            }
        }
    }
    Column(Modifier.padding(top = 24.dp)) {
        ModuleHeader(
            eyebrow = "ARTISTS · 热门歌手",
            sub = "点开歌手才加载 · 约 0.5 积分/次 · 当天缓存",
            expandable = true, expanded = expanded, onToggle = { expanded = !expanded }
        )
        Spacer(Modifier.height(12.dp))
        if (!expanded) {
            FadeEdgeRow(spacing = 6.dp) {
                itemsIndexed(shown, key = { _, n -> "art-$n" }) { _, name ->
                    ArtistChip(name = name, loading = loadingName == name, width = 76.dp, onClick = { openArtist(name) })
                }
            }
        } else {
            // 全部歌手：3 列网格（18 位）
            Column(Modifier.padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (chunk in shown.chunked(3)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (name in chunk) {
                            Box(Modifier.weight(1f)) { ArtistChip(name = name, loading = loadingName == name, width = null, onClick = { openArtist(name) }) }
                        }
                        for (i in chunk.size until 3) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

/** 歌手头像 + 名字：无头像请求（不用真实图片，除非点开后详情接口返回头像）；渐变色 + 首字占位；点击才加载 */
@Composable
private fun ArtistChip(name: String, loading: Boolean, width: androidx.compose.ui.unit.Dp?, onClick: () -> Unit) {
    val palette = listOf(
        listOf(Color(0xFFFF8A3D), Color(0xFFB5481F)),
        listOf(Color(0xFF5B8DEF), Color(0xFF2F3F86)),
        listOf(Color(0xFF34C79A), Color(0xFF1B6B5A)),
        listOf(Color(0xFFB07CFF), Color(0xFF55318A)),
        listOf(Color(0xFFFF6E9C), Color(0xFF8A2B4E)),
        listOf(Color(0xFFF2C14E), Color(0xFF8C6A1F))
    )
    val colors = palette[(name.hashCode() and 0x7fffffff) % palette.size]
    Column(
        modifier = (if (width != null) Modifier.width(width) else Modifier.fillMaxWidth()).pressScale(0.94f, true, onClick).padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(Modifier.size(62.dp).clip(CircleShape).background(Brush.linearGradient(colors)).border(1.dp, Color(0x33FFFFFF), CircleShape), contentAlignment = Alignment.Center) {
            Text(name.take(1), color = Color.White, style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.ExtraBold, fontSize = 24.sp))
            if (loading) Box(Modifier.size(62.dp).clip(CircleShape).background(Color(0x99000000)), contentAlignment = Alignment.Center) { LoadingRing(size = 22.dp, color = Color.White) }
        }
        Spacer(Modifier.height(6.dp))
        Text(name, color = Palette.TextPrimary, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = 12.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
