package com.wxmusic.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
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
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.wxmusic.app.WxApp
import com.wxmusic.app.core.ArtistCard
import com.wxmusic.app.core.CollectionCard
import com.wxmusic.app.core.CollectionDetail
import com.wxmusic.app.core.DetailKind
import com.wxmusic.app.core.DiscoverTopic
import com.wxmusic.app.core.DiscoverTopics
import com.wxmusic.app.core.Song
import com.wxmusic.app.core.Sources
import com.wxmusic.app.data.DiscoverRepository
import kotlinx.coroutines.launch

/**
 * 协程安全调用：捕获普通异常返回 failure，但 CancellationException 必须继续抛出
 * （runCatching 会把挂起函数被取消时的 CancellationException 也吞掉，随后在已离开组合的 scope 上写状态 →
 *  报 "The coroutine scope left the composition" 或被当成加载失败）。
 */
internal inline fun <T> safeRun(block: () -> T): Result<T> = try { Result.success(block()) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { Result.failure(e) }

/** 发现页内可进入的详情目标（非空时由 MainActivity 的返回键先关闭详情） */
data class DetailTarget(
    val kind: DetailKind,
    val card: CollectionCard,
    val source: String,
    val playlistId: String = "",
    val artist: ArtistCard? = null
)

/** 发现页导航状态（MainActivity 持有，用于预测性返回逐级关闭详情） */
class DiscoverNav {
    var detail by mutableStateOf<DetailTarget?>(null)
    fun open(t: DetailTarget) { detail = t }
    fun close() { detail = null }
}

// ====================================================================== 发现页（榜单 + 分类歌单 + 猜你喜欢）

@Composable
fun DiscoverPage(app: WxApp, nav: DiscoverNav, bottomContentPadding: PaddingValues, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    // 分类：首次进入不自动加载（省 0.5 积分），点选分类才请求（当天缓存）；选中分类跨 Tab 切换保留
    var topic by remember { mutableStateOf<DiscoverTopic?>(null) }
    var groups by remember { mutableStateOf<List<com.wxmusic.app.core.TopListGroup>>(emptyList()) }
    var sheets by remember { mutableStateOf<List<CollectionCard>>(emptyList()) }
    var loadingTop by remember { mutableStateOf(true) }
    var topError by remember { mutableStateOf<DiscoverRepository.DiscoverError?>(null) }
    var topCached by remember { mutableStateOf(false) }
    var loadingSheet by remember { mutableStateOf(false) }
    var sheetError by remember { mutableStateOf<DiscoverRepository.DiscoverError?>(null) }
    var sheetCached by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    val historyEntries by app.history.entries.collectAsStateWithLifecycle()
    var forYou by remember { mutableStateOf<List<Song>>(emptyList()) }
    var forYouLoading by remember { mutableStateOf(false) }
    var forYouCached by remember { mutableStateOf(false) }

    // 首次进入发现页：一句话积分提示（可不再提示）——说明各区块的积分消耗规则
    val prefs = remember { ctx.getSharedPreferences("wx_ui", android.content.Context.MODE_PRIVATE) }
    var showIntro by remember { mutableStateOf(!prefs.getBoolean("discover_tip_shown", false)) }

    // 榜单：0 积分（按天/1h 缓存）
    LaunchedEffect(reload) {
        loadingTop = true; topError = null
        try {
            val r = app.discover.topLists(); groups = r.value; topCached = r.fromCache
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: DiscoverRepository.DiscoverError) { topError = e; groups = emptyList() } catch (e: Exception) { topError = DiscoverRepository.DiscoverError("加载失败", e.message ?: "请检查网络", offline = true); groups = emptyList() }
        loadingTop = false
    }
    // 分类歌单：仅在用户点选分类后加载（按天缓存）
    LaunchedEffect(topic, reload) {
        val t = topic ?: return@LaunchedEffect
        loadingSheet = true; sheetError = null
        try {
            val r = app.discover.topicSheets(t); sheets = r.value; sheetCached = r.fromCache
            if (r.value.isEmpty()) sheetError = DiscoverRepository.DiscoverError("暂无歌单", "「${t.label}」暂时没有歌单，换个分类试试")
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: DiscoverRepository.DiscoverError) { sheetError = e; sheets = emptyList() } catch (e: Exception) { sheetError = DiscoverRepository.DiscoverError("加载失败", e.message ?: "请检查网络", offline = true); sheets = emptyList() }
        loadingSheet = false
    }
    // 猜你喜欢：基于听歌历史（最近听过的歌 → 相似推荐，按种子缓存当天）；无历史用热门冷启动（≈0.5–1 积分，按天缓存）
    LaunchedEffect(historyEntries.size, reload) {
        forYouLoading = true
        try {
            if (historyEntries.isNotEmpty()) {
                val fyKey = "foryou|" + historyEntries.filter { !it.skipped || it.completed }.take(4).joinToString(",") { it.song.key }
                val wasCached = app.recommender.peekCached(fyKey)
                forYou = app.recommender.forYou(historyEntries, 12)
                forYouCached = wasCached
            } else {
                val hotKey = "hot|" + com.wxmusic.app.data.RecommendRepository.DEFAULT_KEYWORDS.joinToString(",")
                val wasCached = app.recommender.peekCached(hotKey)
                forYou = app.recommender.discoverHot(limit = 12)
                forYouCached = wasCached
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { forYou = emptyList() }
        forYouLoading = false
    }

    Box(modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = bottomContentPadding.calculateBottomPadding() + 16.dp)
        ) {
            item(key = "dHead") {
                Column(Modifier.statusBarsPadding().padding(horizontal = 20.dp)) {
                    Spacer(Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Eyebrow("DISCOVER", Palette.Accent2, Modifier.weight(1f))
                        RoundIconButton(size = 36.dp, background = Color(0x0FFFFFFF), border = Palette.Line, onClick = { reload++ }) {
                            Icon(Icons.Rounded.Refresh, "刷新", tint = Palette.TextPrimary, modifier = Modifier.size(17.dp))
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("发现好音乐", style = MaterialTheme.typography.displayMedium, color = Palette.TextPrimary)
                }
            }

            // ---------- 猜你喜欢（听歌历史驱动） ----------
            item(key = "forYou") {
                Column(Modifier.padding(top = 18.dp)) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Eyebrow(if (historyEntries.isNotEmpty()) "FOR YOU · 猜你喜欢" else "FOR YOU · 热门推荐", Palette.Accent2)
                            Spacer(Modifier.height(3.dp))
                            Text(
                                if (historyEntries.isNotEmpty()) "根据你最近听过的歌推荐 · 每天更新" + if (forYouCached) " · 缓存命中 0 积分" else " · 首次约 0.5 积分，当天缓存"
                                else "还没有听歌记录 · 先听听热门歌曲" + if (forYouCached) " · 缓存命中 0 积分" else " · 首次约 0.5–1 积分，当天缓存",
                                style = MaterialTheme.typography.bodySmall, color = if (forYouCached) Palette.Good else Palette.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis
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
                        forYouLoading && forYou.isEmpty() -> LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(4) { ShimmerBox(Modifier.width(128.dp).height(128.dp), RoundedCornerShape(18.dp)) }
                        }
                        forYou.isNotEmpty() -> LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            itemsIndexed(forYou, key = { i, s -> "fy-$i-${s.key}" }) { idx, s ->
                                // 推荐来源标注（v1.4.0）：同歌手 / 同语种歌单 / 同专辑 / 热门
                                SongCard180(song = s, subtitle = "基于你听过", badge = s.recSource, onClick = { app.playback.playFrom(forYou, idx) }, onAdd = { app.playlistPicker2(s) })
                            }
                        }
                    }
                }
            }

            // ---------- 榜单（分组横向卡片） ----------
            item(key = "topLists") {
                Column(Modifier.padding(top = 24.dp)) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                        Eyebrow("CHARTS · 排行榜", Palette.Accent2, Modifier.weight(1f))
                        if (topError != null) Text("加载失败，点此重试", color = Palette.Warn, style = MaterialTheme.typography.labelSmall, modifier = Modifier.pressScale(0.93f, true) { reload++ }.padding(4.dp))
                        else Text(if (topCached) "缓存命中 · 0 积分" else "0 积分 · 1 小时缓存", color = if (topCached) Palette.Good else Palette.TextTertiary, style = MaterialTheme.typography.labelSmall)
                    }
                    Spacer(Modifier.height(10.dp))
                    when {
                        loadingTop && groups.isEmpty() -> LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) { items(4) { ShimmerBox(Modifier.width(150.dp).height(150.dp), RoundedCornerShape(18.dp)) } }
                        topError != null -> ErrorState(title = topError?.title ?: "加载失败", message = topError?.message ?: "请检查网络后重试", onRetry = { reload++ }, offline = topError?.offline == true)
                        else -> for (g in groups) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.width(3.dp).height(12.dp).clip(CircleShape).background(Palette.Accent))
                                Spacer(Modifier.width(7.dp))
                                Text(g.title, color = Palette.TextPrimary, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
                            }
                            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                items(g.lists, key = { "top-${it.source}-${it.id}" }) { c ->
                                    CollectionCardView(card = c, badge = "榜单", onClick = { nav.open(DetailTarget(DetailKind.TOP, c, c.source.ifBlank { "kuwo" })) })
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                        }
                    }
                }
            }

            // ---------- 分类 chips（点选才加载，首次约 0.5 积分 → 当天缓存） ----------
            item(key = "topics") {
                Column(Modifier.padding(top = 22.dp)) {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(DiscoverTopics.LIST, key = { it.key }) { t ->
                            val selected = topic?.key == t.key
                            val shape = RoundedCornerShape(50)
                            Box(
                                Modifier.pressScale(0.93f, true) { if (topic?.key == t.key) reload++ else topic = t }
                                    .clip(shape).background(if (selected) Palette.TextPrimary else Color(0x0AFFFFFF)).border(1.dp, if (selected) Color.Transparent else Palette.LineStrong, shape).padding(horizontal = 14.dp, vertical = 8.dp)
                            ) {
                                Text(t.label, color = if (selected) Palette.Ink else Palette.TextPrimary, style = MaterialTheme.typography.labelLarge.copy(fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold))
                            }
                        }
                    }
                }
            }

            // ---------- 主题歌单（横向卡片） ----------
            item(key = "topicSheets") {
                Column(Modifier.padding(top = 16.dp)) {
                    val t = topic
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(if (t != null) "${t.label} · 精选歌单" else "精选歌单", style = MaterialTheme.typography.titleLarge, color = Palette.TextPrimary)
                            Text(
                                when {
                                    t == null -> "点选上方分类加载 · 首次约 0.5 积分 · 当天缓存（重复看 0 积分）"
                                    sheetCached -> "缓存命中 · 0 积分 · 当天缓存"
                                    else -> "首次加载约 0.5 积分 · 当天缓存"
                                },
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp), color = if (sheetCached) Palette.Good else Palette.TextTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    when {
                        t == null -> LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(DiscoverTopics.LIST.take(6), key = { "sug-${it.key}" }) { tp ->
                                Box(
                                    Modifier.pressScale(0.95f, true) { topic = tp }.clip(RoundedCornerShape(50)).background(Color(0x0DFFFFFF)).border(1.dp, Palette.Line, RoundedCornerShape(50)).padding(horizontal = 14.dp, vertical = 9.dp)
                                ) { Text("${tp.label} · 0.5 分", color = Palette.TextSecondary, style = MaterialTheme.typography.labelMedium) }
                            }
                        }
                        loadingSheet && sheets.isEmpty() -> LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(3) { ShimmerBox(Modifier.width(150.dp).height(150.dp), RoundedCornerShape(18.dp)) }
                        }
                        sheetError != null -> ErrorState(title = sheetError?.title ?: "加载失败", message = sheetError?.message ?: "请检查网络后重试", onRetry = { reload++ }, offline = sheetError?.offline == true)
                        else -> LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(sheets.take(12), key = { "ts-${it.source}-${it.id}" }) { c ->
                                CollectionCardView(card = c, badge = (c.worksNum.takeIf { it > 0 }?.let { "${it} 首" } ?: c.playCount.takeIf { it.isNotBlank() }?.let { "▶ $it" }).orEmpty(), onClick = { nav.open(DetailTarget(DetailKind.SHEET, c, c.source.ifBlank { "kuwo" })) })
                            }
                        }
                    }
                }
            }

        }

        // ---------- 首次进入发现页：一句话积分说明 ----------
        if (showIntro) {
            ConfirmDialog(
                title = "发现页 · 积分说明",
                message = "榜单与「缓存命中」的区块 0 积分；猜你喜欢首次约 0.5–1 积分、分类歌单首次约 0.5 积分，之后当天/1 小时内再看都是 0 积分。",
                confirmText = "知道了", danger = false, dontShowAgain = true,
                onConfirm = { prefs.edit().putBoolean("discover_tip_shown", true).apply(); showIntro = false },
                onDismiss = { prefs.edit().putBoolean("discover_tip_shown", true).apply(); showIntro = false }
            )
        }
    }
}

/** 为当前歌曲打开歌单选择（WxApp 上无此扩展时用 playlistPicker） */
private fun WxApp.playlistPicker2(song: Song) { openPlaylistPicker(listOf(song)) }

// ====================================================================== 详情页（专辑 / 歌单 / 榜单 / 歌手 / 本地歌单）—— 覆盖层，带返回

@Composable
fun DetailOverlay(app: WxApp, nav: DiscoverNav, target: DetailTarget, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    var loading by remember(target) { mutableStateOf(true) }
    var error by remember(target) { mutableStateOf<String?>(null) }
    var errorAuth by remember(target) { mutableStateOf(false) }
    var detail by remember(target) { mutableStateOf<CollectionDetail?>(null) }
    var songs by remember(target) { mutableStateOf<List<Song>>(emptyList()) }
    var page by remember(target) { mutableIntStateOf(1) }
    var isEnd by remember(target) { mutableStateOf(true) }
    var loadingMore by remember(target) { mutableStateOf(false) }
    var reload by remember(target) { mutableIntStateOf(0) }
    var expandDesc by remember(target) { mutableStateOf(false) }
    var cacheHint by remember(target) { mutableStateOf("") }
    var renameOpen by remember(target) { mutableStateOf(false) }

    // 本地歌单
    val playlists by app.store.playlists.collectAsStateWithLifecycle()
    val localPl = remember(target.playlistId, playlists) { playlists.firstOrNull { it.id == target.playlistId } }

    LaunchedEffect(target, reload) {
        if (target.playlistId.isNotBlank()) { loading = false; songs = localPl?.songs ?: emptyList(); cacheHint = ""; return@LaunchedEffect }
        loading = true; error = null; errorAuth = false
        try {
            val r: DiscoverRepository.Fetched<CollectionDetail> = when (target.kind) {
                DetailKind.ARTIST -> target.artist?.let { app.discover.artistWorks(it, 1) } ?: app.discover.detail(DetailKind.ARTIST, target.source, target.card, 1)
                DetailKind.TOP -> app.discover.topDetail(target.source, target.card)
                DetailKind.SHEET -> if (target.card.id.startsWith("topic:")) {
                    val topic = DiscoverTopics.byKey(target.card.id.removePrefix("topic:"))
                    DiscoverRepository.Fetched(CollectionDetail(card = target.card.copy(title = topic.label, worksNum = 0), songs = emptyList()), false)
                } else app.discover.detail(DetailKind.SHEET, target.source, target.card, 1)
                DetailKind.ALBUM -> app.discover.detail(DetailKind.ALBUM, target.source, target.card, 1)
            }
            detail = r.value; songs = r.value.songs; isEnd = r.value.isEnd; page = 1
            cacheHint = if (r.fromCache) "缓存命中 · 0 积分" else ""
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: DiscoverRepository.DiscoverError) {
            error = e.msg; errorAuth = e.auth
        } catch (e: Exception) { error = "加载失败：${e.message ?: "请检查网络"}，可点重试" }
        loading = false
    }
    fun loadMore() {
        if (target.kind != DetailKind.ARTIST || isEnd || loadingMore || loading) return
        loadingMore = true
        scope.launch {
            safeRun { target.artist?.let { app.discover.artistWorks(it, page + 1) } ?: app.discover.detail(DetailKind.ARTIST, target.source, target.card, page + 1) }
                .onSuccess { r -> val d = r.value; val keys = songs.map { it.key }.toHashSet(); songs = songs + d.songs.filter { keys.add(it.key) }; isEnd = d.isEnd; page++ }
            loadingMore = false
        }
    }

    val card = detail?.card ?: target.card
    val isLocalList = target.playlistId.isNotBlank()
    val ctx = LocalContext.current
    Box(modifier.fillMaxSize().background(Palette.BgDeep)) {
        LazyColumn(Modifier.fillMaxSize().navigationBarsPadding(), contentPadding = PaddingValues(bottom = 28.dp)) {
            // ---------- 头部：封面 + 标题 + 操作 ----------
            item(key = "dh") {
                Box(Modifier.fillMaxWidth().height(300.dp)) {
                    val cover = card.artwork.ifBlank { if (target.kind == DetailKind.ARTIST) target.artist?.avatar.orEmpty() else "" }
                    if (cover.isNotBlank()) {
                        SubcomposeAsyncImage(model = ImageRequest.Builder(ctx).data(cover).crossfade(300).size(480).build(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().graphicsLayerBlur())
                    }
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color(0xB30A0A0F), 0.45f to Color(0x800A0A0F), 1f to Palette.BgDeep)))
                    Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 16.dp)) {
                        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            RoundIconButton(size = 40.dp, background = Color(0x33FFFFFF), onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回", tint = Color.White, modifier = Modifier.size(20.dp)) }
                            Spacer(Modifier.weight(1f))
                            if (isLocalList) {
                                // 本地歌单：重命名 + 删除（二次确认）
                                RoundIconButton(size = 40.dp, background = Color(0x33FFFFFF), onClick = { renameOpen = true }) { Icon(Icons.Rounded.Edit, "重命名歌单", tint = Color.White, modifier = Modifier.size(18.dp)) }
                                Spacer(Modifier.width(8.dp))
                                ConfirmDeletePlaylistButton(app = app) { app.store.deletePlaylist(target.playlistId); app.showToast("已删除歌单"); onClose() }
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        Row(verticalAlignment = Alignment.Bottom) {
                            Box(Modifier.size(112.dp).clip(if (target.kind == DetailKind.ARTIST) CircleShape else RoundedCornerShape(18.dp)).background(Brush.linearGradient(listOf(Color(0xFF2A2118), Color(0xFF141218)))).border(1.dp, Color(0x26FFFFFF), if (target.kind == DetailKind.ARTIST) CircleShape else RoundedCornerShape(18.dp))) {
                                val art = card.artwork.ifBlank { target.artist?.avatar.orEmpty() }
                                if (art.isNotBlank()) SubcomposeAsyncImage(model = ImageRequest.Builder(ctx).data(art).crossfade(200).size(320).build(), contentDescription = card.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            }
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f).padding(bottom = 4.dp)) {
                                val kindLabel: String = when { isLocalList -> "我的歌单"; target.kind == DetailKind.ALBUM -> "专辑"; target.kind == DetailKind.SHEET -> "歌单"; target.kind == DetailKind.TOP -> "榜单"; else -> "歌手" }
                                Eyebrow(kindLabel, Palette.Accent2)
                                Spacer(Modifier.height(4.dp))
                                Text(card.title.ifBlank { "未命名" }, color = Color.White, style = MaterialTheme.typography.headlineMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Spacer(Modifier.height(3.dp))
                                val meta = buildString {
                                    if (card.artist.isNotBlank() && card.artist != "歌手") append(card.artist)
                                    if (card.date.isNotBlank()) { if (isNotEmpty()) append(" · "); append(card.date) }
                                    val n = if (isLocalList) songs.size else songs.size.takeIf { it > 0 } ?: card.worksNum
                                    if (n > 0) { if (isNotEmpty()) append(" · "); append("$n 首") }
                                    if (!isLocalList && target.source.isNotBlank()) append(if (isNotEmpty()) "  ·  " else "").append(Sources.label(target.source))
                                }
                                Text(meta, color = Color(0xCCFFFFFF), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (cacheHint.isNotBlank()) Text(cacheHint, color = Palette.Good, style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp))
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                }
            }
            if (card.description.isNotBlank() && target.kind != DetailKind.TOP) {
                item(key = "desc") {
                    Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                        Text(card.description, color = Palette.TextSecondary, style = MaterialTheme.typography.bodySmall, maxLines = if (expandDesc) 20 else 2, overflow = TextOverflow.Ellipsis)
                        if (card.description.length > 60) Text(if (expandDesc) "收起" else "展开", color = Palette.Accent2, style = MaterialTheme.typography.labelMedium, modifier = Modifier.pressScale(0.93f, true) { expandDesc = !expandDesc }.padding(vertical = 4.dp))
                    }
                }
            }
            // ---------- 操作条：播放全部 / 加入队列 / 加入歌单 / 下载全部 ----------
            item(key = "dactions") {
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        Modifier.weight(1f).clip(CircleShape).background(Palette.BrandGradient).pressScale(0.95f, true) {
                            if (songs.isNotEmpty()) { app.playback.playFrom(songs, 0); app.showToast("播放全部：${songs.size} 首") } else app.showToast("列表为空", true)
                        }.padding(vertical = 11.dp),
                        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.PlayArrow, "播放全部", tint = Palette.Ink, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("播放全部", color = Palette.Ink, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.ExtraBold))
                    }
                    ActionPill("加入队列") { val n = app.playback.addToQueue(songs); app.showToast(if (n > 0) "已加入播放队列：$n 首" else "已在队列中", n == 0) }
                    ActionPill("加入歌单") { if (songs.isNotEmpty()) app.openPlaylistPicker(songs) }
                    ActionPill("下载") { app.downloads.enqueueAll(songs); app.showToast("已添加 ${songs.size} 首到下载") }
                }
            }
            when {
                loading -> item(key = "dl") { ListSkeleton(count = 6, modifier = Modifier.padding(horizontal = 8.dp)) }
                error != null -> item(key = "de") {
                    if (errorAuth) StateMessage(
                        title = "API Key 无效", subtitle = error ?: "", icon = { Icon(Icons.Rounded.Refresh, null, tint = Palette.Warn, modifier = Modifier.size(28.dp)) },
                        actionText = "重试", onAction = { reload++ }, accent = Palette.Warn
                    ) else ErrorState(title = "加载失败", message = error ?: "", onRetry = { reload++ })
                }
                songs.isEmpty() -> item(key = "dempty") { StateMessage(title = if (isLocalList) "歌单还是空的" else "暂无歌曲", subtitle = if (isLocalList) "在歌曲行或专辑/歌单页点「加入歌单」即可添加" else "换个内容试试", icon = { Icon(Icons.AutoMirrored.Rounded.QueueMusic, null, tint = Palette.TextTertiary, modifier = Modifier.size(28.dp)) }, accent = Palette.Accent2) }
                else -> itemsIndexed(songs, key = { i, s -> "ds-$i-${s.key}" }) { idx, song ->
                    SongRow(
                        app = app, song = song, index = idx, recorded = app.store.isRecorded(song.source, song.id),
                        localMatch = app.store.findLocalFor(song), fromRecords = false,
                        playing = app.playback.current.collectAsStateWithLifecycle().value?.key == song.key,
                        playbackRunning = app.playback.isPlaying.collectAsStateWithLifecycle().value,
                        modifier = Modifier.animateItem(),
                        onPlay = { app.playback.playFrom(songs, idx) },
                        onToggleRecord = { app.toggleRecord(song) },
                        onDownload = { app.downloads.enqueue(song, app.songPrefs[song.key] ?: app.settings.state.value.downloadQuality) },
                        onRemove = if (isLocalList) ({ app.store.removeFromPlaylist(target.playlistId, song.key); app.showToast("已从歌单移除") }) else null
                    )
                }
            }
            if (target.kind == DetailKind.ARTIST && !isEnd && songs.isNotEmpty()) {
                item(key = "dmore") {
                    Box(Modifier.fillMaxWidth().padding(14.dp), contentAlignment = Alignment.Center) {
                        GhostButton(if (loadingMore) "加载中…" else "加载更多作品", color = Palette.TextPrimary) { loadMore() }
                    }
                }
            }
        }
        // 重命名歌单（本地歌单）
        if (renameOpen && isLocalList) {
            NameInputSheet(
                title = "重命名歌单", eyebrow = "RENAME PLAYLIST", placeholder = "歌单名称", initial = localPl?.name ?: card.title,
                confirmText = "保存",
                onConfirm = { n -> val trimmed = n.trim(); if (trimmed.isNotEmpty()) { app.store.renamePlaylist(target.playlistId, trimmed); app.showToast("已重命名为《$trimmed》") } },
                onDismiss = { renameOpen = false }
            )
        }
    }
}

@Composable
private fun ActionPill(text: String, onClick: () -> Unit) {
    Box(
        Modifier.clip(CircleShape).background(Color(0x14FFFFFF)).border(1.dp, Palette.LineStrong, CircleShape).pressScale(0.93f, true, onClick).padding(horizontal = 10.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) { Text(text, color = Palette.TextPrimary, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), maxLines = 1) }
}

private fun Modifier.graphicsLayerBlur(): Modifier = this.blur(28.dp)

// ====================================================================== 本地歌单（曲库 Tab 内嵌）

@Composable
fun PlaylistSection(app: WxApp, nav: DiscoverNav, modifier: Modifier = Modifier) {
    val playlists by app.store.playlists.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var creating by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var renaming by remember { mutableStateOf<com.wxmusic.app.core.LocalPlaylist?>(null) }
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("我的歌单 · ${playlists.size}", color = Palette.TextSecondary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            Row(
                Modifier.clip(CircleShape).background(Palette.Accent.copy(alpha = 0.18f)).border(1.dp, Palette.Accent.copy(alpha = 0.5f), CircleShape).pressScale(0.93f, true) { creating = true; newName = "" }.padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Add, "新建歌单", tint = Palette.Accent2, modifier = Modifier.size(14.dp))
                Text("新建歌单", color = Palette.Accent2, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold))
            }
        }
        if (creating) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp).clip(RoundedCornerShape(16.dp)).background(Palette.Surface).border(1.dp, Palette.Line, RoundedCornerShape(16.dp)).padding(12.dp)) {
                val focusReq = remember { androidx.compose.ui.focus.FocusRequester() }
                LaunchedEffect(Unit) { runCatching { focusReq.requestFocus() } }
                Box(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                    if (newName.isEmpty()) Text("歌单名称（如：粤语金曲）", color = Palette.TextTertiary, style = MaterialTheme.typography.bodyMedium)
                    BasicTextField(
                        value = newName, onValueChange = { if (it.length <= 30) newName = it }, singleLine = true,
                        textStyle = androidx.compose.ui.text.TextStyle(color = Palette.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium),
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(Palette.Accent),
                        modifier = Modifier.fillMaxWidth().focusRequester(focusReq)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GradientButton("创建", Modifier.weight(1f)) {
                        val pl = app.store.createPlaylist(newName.ifBlank { "我的歌单" }); creating = false; app.showToast("已创建歌单《${pl.name}》")
                    }
                    GhostButton("取消", Modifier.weight(1f)) { creating = false }
                }
            }
        }
        if (playlists.isEmpty()) {
            StateMessage(title = "还没有歌单", subtitle = "点「新建歌单」，或在搜索/专辑/歌单页点「加入歌单」", icon = { Icon(Icons.AutoMirrored.Rounded.QueueMusic, null, tint = Palette.Accent2, modifier = Modifier.size(28.dp)) }, actionText = "新建歌单", onAction = { creating = true }, accent = Palette.Accent2)
        } else {
            for (pl in playlists) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp).pressScale(0.98f, true) {
                        nav.open(DetailTarget(DetailKind.SHEET, CollectionCard(id = pl.id, title = pl.name, artist = "我的歌单 · ${pl.songs.size} 首", artwork = pl.cover, worksNum = pl.songs.size, source = "local"), "local", playlistId = pl.id))
                    }.clip(RoundedCornerShape(18.dp)).background(Palette.Surface).border(1.dp, Palette.Line, RoundedCornerShape(18.dp)).padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)).background(Brush.linearGradient(listOf(Color(0xFF2A2118), Color(0xFF141218))))) {
                        if (pl.cover.isNotBlank()) SubcomposeAsyncImage(model = ImageRequest.Builder(LocalContext.current).data(pl.cover).crossfade(200).size(180).build(), contentDescription = pl.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Icon(Icons.AutoMirrored.Rounded.QueueMusic, null, tint = Palette.Accent2, modifier = Modifier.size(24.dp)) }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(pl.name, color = Palette.TextPrimary, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(pl.songs.firstOrNull()?.let { "${pl.songs.size} 首 · ${it.title} 等" } ?: "空歌单 · 点开可添加或删除", color = Palette.TextSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    // 重命名（v1.4.0）
                    RoundIconButton(size = 38.dp, background = Color(0x0FFFFFFF), border = Palette.Line, onClick = { renaming = pl }) {
                        Icon(Icons.Rounded.Edit, "重命名歌单", tint = Palette.TextSecondary, modifier = Modifier.size(17.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    RoundIconButton(size = 38.dp, background = Palette.Accent.copy(alpha = 0.18f), border = Palette.Accent.copy(alpha = 0.5f), onClick = { if (pl.songs.isNotEmpty()) { app.playback.playFrom(pl.songs, 0); app.showToast("播放歌单《${pl.name}》") } }) {
                        Icon(Icons.Rounded.PlayArrow, "播放歌单", tint = Palette.Accent2, modifier = Modifier.size(19.dp))
                    }
                }
            }
        }
        renaming?.let { pl ->
            NameInputSheet(
                title = "重命名歌单", eyebrow = "RENAME PLAYLIST", placeholder = "歌单名称", initial = pl.name, confirmText = "保存",
                onConfirm = { n -> val trimmed = n.trim(); if (trimmed.isNotEmpty()) { app.store.renamePlaylist(pl.id, trimmed); app.showToast("已重命名为《$trimmed》") } },
                onDismiss = { renaming = null }
            )
        }
    }
}

// ====================================================================== 加入歌单弹层（任意来源的歌曲/整张专辑/歌单 一键加入本地歌单）

@Composable
fun PlaylistPickerDialog(app: WxApp, songs: List<Song>, onDismiss: () -> Unit) {
    val playlists by app.store.playlists.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var creating by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(Palette.SurfaceHigh).border(1.dp, Palette.LineStrong, RoundedCornerShape(28.dp)).padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Eyebrow("ADD TO PLAYLIST", Palette.Accent2)
                    Spacer(Modifier.height(3.dp))
                    Text(if (songs.size == 1) "把《${songs[0].title}》加入歌单" else "把 ${songs.size} 首歌加入歌单", style = MaterialTheme.typography.titleLarge, color = Palette.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                RoundIconButton(size = 32.dp, background = Color(0x0FFFFFFF), onClick = onDismiss) { Icon(Icons.Rounded.Add, "关闭", tint = Palette.TextSecondary, modifier = Modifier.rotate45().size(17.dp)) }
            }
            Spacer(Modifier.height(12.dp))
            Column(Modifier.fillMaxWidth().heightIn(max = 380.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (pl in playlists) {
                    Row(
                        Modifier.fillMaxWidth().pressScale(0.97f, true) {
                            val n = app.store.addToPlaylist(pl.id, songs)
                            app.showToast(if (n > 0) "已添加 $n 首到《${pl.name}》" else "这些歌已在《${pl.name}》中", n == 0)
                            onDismiss()
                        }.clip(RoundedCornerShape(16.dp)).background(Color(0x0DFFFFFF)).border(1.dp, Palette.Line, RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.size(40.dp).clip(RoundedCornerShape(11.dp)).background(Brush.linearGradient(listOf(Color(0xFF2A2118), Color(0xFF141218)))), contentAlignment = Alignment.Center) {
                            Icon(Icons.AutoMirrored.Rounded.QueueMusic, null, tint = Palette.Accent2, modifier = Modifier.size(20.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(pl.name, color = Palette.TextPrimary, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${pl.songs.size} 首", color = Palette.TextSecondary, style = MaterialTheme.typography.bodySmall)
                        }
                        Icon(Icons.Rounded.Add, "加入", tint = Palette.Accent2, modifier = Modifier.size(20.dp))
                    }
                }
                if (playlists.isEmpty() && !creating) Text("还没有歌单，新建一个吧", color = Palette.TextTertiary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 6.dp))
                if (creating) {
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0x0DFFFFFF)).border(1.dp, Palette.Accent.copy(alpha = 0.5f), RoundedCornerShape(16.dp)).padding(12.dp)) {
                        val focusReq = remember { androidx.compose.ui.focus.FocusRequester() }
                        LaunchedEffect(Unit) { runCatching { focusReq.requestFocus() } }
                        Box(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                            if (newName.isEmpty()) Text("新歌单名称（如：粤语金曲）", color = Palette.TextTertiary, style = MaterialTheme.typography.bodyMedium)
                            BasicTextField(
                                value = newName, onValueChange = { if (it.length <= 30) newName = it }, singleLine = true,
                                textStyle = androidx.compose.ui.text.TextStyle(color = Palette.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium),
                                cursorBrush = androidx.compose.ui.graphics.SolidColor(Palette.Accent),
                                modifier = Modifier.fillMaxWidth().focusRequester(focusReq)
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            GradientButton("创建并添加", Modifier.weight(1f)) {
                                val pl = app.store.createPlaylist(newName.ifBlank { "我的歌单" })
                                val n = app.store.addToPlaylist(pl.id, songs)
                                app.showToast("已新建《${pl.name}》并添加 $n 首")
                                onDismiss()
                            }
                            GhostButton("取消", Modifier.weight(1f)) { creating = false }
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            GhostButton("＋ 新建歌单", Modifier.fillMaxWidth(), color = Palette.TextPrimary, borderColor = Palette.LineStrong) { creating = true; newName = "" }
        }
    }
}

private fun Modifier.rotate45(): Modifier = this.rotate(45f)

@Composable
private fun ConfirmDeletePlaylistButton(app: WxApp, onDelete: () -> Unit) {
    var ask by remember { mutableStateOf(false) }
    RoundIconButton(size = 40.dp, background = Color(0x33FFFFFF), onClick = { ask = true }) { Icon(Icons.Rounded.Delete, "删除歌单", tint = Color(0xFFFFB4BE), modifier = Modifier.size(18.dp)) }
    if (ask) ConfirmDialog(title = "删除这个歌单？", message = "只删除歌单本身，歌单里的歌曲记录不受影响。", confirmText = "删除", danger = true, onConfirm = { ask = false; onDelete() }, onDismiss = { ask = false })
}
