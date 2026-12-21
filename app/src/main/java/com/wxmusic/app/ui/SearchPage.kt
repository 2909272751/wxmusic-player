package com.wxmusic.app.ui

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wxmusic.app.WxApp
import com.wxmusic.app.core.ApiException
import com.wxmusic.app.core.HotWords
import com.wxmusic.app.core.Quality
import com.wxmusic.app.core.QualityPlan
import com.wxmusic.app.core.RecordMatch
import com.wxmusic.app.core.Song
import com.wxmusic.app.core.SourceDef
import com.wxmusic.app.core.Sources
import com.wxmusic.app.core.Src
import com.wxmusic.app.core.Text
import com.wxmusic.app.data.DownloadStatus
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** 搜索结果状态 */
data class SearchUiState(
    val query: String = "",
    val results: List<Song> = emptyList(),
    val fromRecords: Boolean = false,
    val searching: Boolean = false,
    val progressDone: Int = 0,
    val progressTotal: Int = 0,
    val arrivedSources: List<String> = emptyList(),
    val errors: Map<String, String> = emptyMap(),
    val errorMessage: String? = null,
    val authError: Boolean = false,
    val pointsSpent: Double = 0.0,
    val scrollToTopTick: Int = 0,
    val qqSource: Boolean = false,      // 当前结果是 QQ 账号音源（0 积分）
    val qqNextPage: Int = 0,
    val loadingMore: Boolean = false
)

class SearchController(private val app: WxApp, private val scope: kotlinx.coroutines.CoroutineScope) {
    var state by mutableStateOf(SearchUiState())
        private set
    private var job: Job? = null
    private var seq = 0

    /** 首次在线搜索拦截（由 MainActivity 设置：未看过积分提示时弹窗确认） */
    var interceptOnline: ((String, String) -> Boolean)? = null

    /** 当前选中的搜索来源（保存在控制器里，切换底部 Tab 回来后保持不丢） */
    var selectedSource: String = app.settings.state.value.defaultSource

    fun updateQuery(q: String) {
        // 修改关键词时若上次是 QQ 翻页结果，清掉旧结果避免误加载
        if (state.qqSource && q.trim() != state.query) state = SearchUiState(query = q)
        else state = state.copy(query = q)
    }

    /**
     * 回车 / 点搜索：先匹配本地入库记录（0 积分，不调用 API）；未命中再在线搜索。
     * confirmed=true 表示用户已在积分提示里确认。
     */
    fun submit(query: String, source: String, confirmed: Boolean = false, forceFromRecords: Boolean = false) {
        val q = query.trim()
        if (q.isEmpty()) return
        state = state.copy(query = q)
        app.settings.pushSearchHistory(q)
        if (!forceFromRecords) {
            val hits = RecordMatch.match(q, app.store.records.value)
            if (hits.isNotEmpty()) {
                job?.cancel()
                seq++
                state = SearchUiState(query = q, results = hits, fromRecords = true, searching = false, scrollToTopTick = state.scrollToTopTick + 1)
                return
            }
        }
        if (!needsPointsTip(source) && !confirmed && interceptOnline?.invoke(q, source) == true) return
        online(q, source)
    }

    /** QQ 账号音源直连腾讯、不消耗万象积分：不弹积分提示 */
    private fun needsPointsTip(source: String): Boolean = source == com.wxmusic.app.core.Src.QQ_ACCT

    /** 「仍要在线搜索（消耗积分）」：跳过入库记录匹配，直接在线搜索 */
    fun searchOnlineFromRecords(source: String) {
        val q = state.query.trim()
        if (q.isEmpty()) return
        if (!needsPointsTip(source) && interceptOnline?.invoke(q, source) == true) return
        online(q, source)
    }

    /** 在线搜索（自动 3 源并发、先到先显示、全部到达后合并重排；单源则只花该源积分） */
    fun online(query: String, source: String) {
        val q = query.trim()
        if (q.isEmpty()) return
        job?.cancel()
        val mySeq = ++seq
        val prevTotal = state.pointsSpent
        // 自动搜索：三源 + 已登录/可用的 QQ 账号音源（0 积分，不增加耗点）
        val autoKeys = if (source == Sources.AUTO && app.repo.hasQqSource()) Sources.AUTO_KEYS + com.wxmusic.app.core.Src.QQ_ACCT else Sources.AUTO_KEYS
        state = SearchUiState(query = q, searching = true, progressTotal = if (source == Sources.AUTO) autoKeys.size else 1, pointsSpent = prevTotal, scrollToTopTick = state.scrollToTopTick + 1)
        job = scope.launch {
            try {
                if (source == Sources.AUTO) {
                    val (list, errors) = app.repo.searchAuto(q, object : com.wxmusic.app.data.SearchRepository.AutoSearchCallback {
                        override fun onPartial(songs: List<Song>, errors: Map<String, String>, done: Int, total: Int, arrived: List<String>) {
                            if (mySeq != seq) return
                            state = state.copy(
                                results = songs, errors = errors, progressDone = done, progressTotal = total,
                                arrivedSources = arrived, pointsSpent = prevTotal + estimateAutoSpent(done)
                            )
                        }
                    }, includeQq = autoKeys.size > Sources.AUTO_KEYS.size)
                    if (mySeq != seq) return@launch
                    state = state.copy(
                        results = list, searching = false, errors = errors, fromRecords = false,
                        pointsSpent = prevTotal + 1.5, arrivedSources = autoKeys.filter { it !in errors },
                        errorMessage = if (list.isEmpty() && errors.isNotEmpty()) errors.values.first() else null
                    )
                } else {
                    val list = app.repo.searchSingle(source, q)
                    if (mySeq != seq) return@launch
                    state = state.copy(
                        results = list, searching = false, progressDone = 1, progressTotal = 1, fromRecords = false,
                        pointsSpent = prevTotal + (if (source == com.wxmusic.app.core.Src.QQ_ACCT) 0.0 else (Sources.def(source)?.points ?: 0.5)),
                        arrivedSources = listOf(source), qqSource = source == com.wxmusic.app.core.Src.QQ_ACCT, qqNextPage = if (source == com.wxmusic.app.core.Src.QQ_ACCT) 2 else 0,
                        errors = if (list.isEmpty()) mapOf(source to "${Sources.label(source)}：没有找到结果") else emptyMap()
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: ApiException) {
                if (mySeq != seq) return@launch
                state = state.copy(searching = false, errorMessage = e.msg, authError = e.isAuth, fromRecords = false)
            } catch (e: Exception) {
                if (mySeq != seq) return@launch
                state = state.copy(searching = false, errorMessage = e.message ?: "搜索失败，请稍后重试", fromRecords = false)
            }
        }
    }

    private fun estimateAutoSpent(done: Int): Double = when {
        done >= 3 -> 1.5
        done >= 2 -> 1.2
        else -> 0.6
    }

    /** QQ 账号音源结果翻页（加载更多） */
    fun loadMoreQq() {
        val st = state
        if (!st.qqSource || st.loadingMore || st.searching || st.qqNextPage < 2) return
        val mySeq = seq
        val page = st.qqNextPage
        state = st.copy(loadingMore = true)
        scope.launch {
            try {
                val more = app.repo.searchQqNext(st.query, page)
                if (mySeq != seq) return@launch
                val cur = state.results
                val seen = cur.map { it.key }.toSet()
                val merged = cur + more.filter { it.key !in seen }
                state = state.copy(results = merged, loadingMore = false, qqNextPage = if (more.isEmpty()) 0 else page + 1)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (mySeq != seq) return@launch
                state = state.copy(loadingMore = false, qqNextPage = 0)
                app.showToast("加载更多失败：${e.message ?: "网络异常"}", true)
            }
        }
    }

    fun retry(source: String) = online(state.query, source)

    /** 入库记录视图内移除条目后，实时刷新命中列表 */
    fun refreshFromRecords(hits: List<Song>) {
        state = state.copy(results = hits)
    }

    fun cancel() {
        job?.cancel()
        seq++
        state = state.copy(searching = false)
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun SearchPage(
    app: WxApp,
    ctrl: SearchController,
    onNavigateSettings: () -> Unit,
    onNavigateLibrary: () -> Unit,
    bottomContentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    onRequestQqLogin: (() -> Unit)? = null
) {
    val st = ctrl.state
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val records by app.store.records.collectAsStateWithLifecycle()
    val localList by app.store.local.collectAsStateWithLifecycle()
    val online by app.online.collectAsStateWithLifecycle()
    val currentSong by app.playback.current.collectAsStateWithLifecycle()
    val playbackRunning by app.playback.isPlaying.collectAsStateWithLifecycle()
    val haptic = LocalHapticFeedback.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val listState = rememberLazyListState()

    // 来源选择：初始为设置里的默认音源；切换后立即按新来源重搜（若有查询词）
    var source by remember { mutableStateOf(ctrl.selectedSource) }
    var showAllHot by remember { mutableStateOf(false) }
    var searchType by remember { mutableIntStateOf(0) }   // 0 单曲 / 1 专辑 / 2 歌单 / 3 歌手
    val searching = st.searching
    val display = st.results

    val recordedKeys = remember(records) { records.map { it.key }.toSet() }
    val localByNorm = remember(localList) {
        val m = HashMap<String, Song>()
        for (l in localList) m.putIfAbsent(Text.norm(l.title) + "|" + Text.norm(l.artist), l)
        m
    }

    LaunchedEffect(st.scrollToTopTick) {
        if (st.scrollToTopTick > 0) runCatching { listState.animateScrollToItem(0) }
    }

    fun doSearch(q: String) {
        val query = q.trim()
        if (query.isEmpty()) return
        keyboard?.hide()
        focus.clearFocus()
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        ctrl.submit(query, source)
    }

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize().imePadding(),
        contentPadding = PaddingValues(bottom = bottomContentPadding.calculateBottomPadding() + 12.dp),
        verticalArrangement = Arrangement.spacedBy(0.dp)
    ) {
        // ============ 顶部：眉题 + 大标题 + 积分/设置 ============
        item(key = "header") {
            Column(Modifier.statusBarsPadding().padding(horizontal = 20.dp)) {
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Eyebrow("JUHE · MUSIC", Palette.Accent2, Modifier.weight(1f))
                    PointsPill(app)
                    Spacer(Modifier.width(8.dp))
                    RoundIconButton(size = 38.dp, background = Color(0x0FFFFFFF), border = Palette.Line, onClick = onNavigateSettings) {
                        Icon(Icons.Rounded.Settings, "设置", tint = Palette.TextPrimary, modifier = Modifier.size(19.dp))
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text("今夜，听点什么", style = MaterialTheme.typography.displayMedium, color = Palette.TextPrimary)
                if (!online) {
                    Spacer(Modifier.height(12.dp))
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Palette.Warn.copy(alpha = 0.10f)).border(1.dp, Palette.Warn.copy(alpha = 0.35f), RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.WifiOff, null, tint = Palette.Warn, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("离线中 · 入库记录与已下载文件仍可 0 积分播放", color = Palette.Warn, style = MaterialTheme.typography.bodySmall)
                    }
                }
                Spacer(Modifier.height(20.dp))
            }
        }

        // ============ 搜索框 ============
        item(key = "searchbox") {
            Column(Modifier.padding(horizontal = 20.dp)) {
                SearchBox(
                    value = st.query, onValueChange = { ctrl.updateQuery(it) }, onSearch = { doSearch(st.query) },
                    searching = searching, onCancel = { ctrl.cancel() }
                )
            }
        }

        // ============ 来源选择（选源省积分） ============
        item(key = "sources") {
            Column(Modifier.padding(horizontal = 20.dp)) {
                Spacer(Modifier.height(20.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Eyebrow("SEARCH SOURCE", Palette.TextTertiary, Modifier.weight(1f))
                    val def = Sources.def(source)
                    if (def != null && !def.maintaining) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(6.dp).clip(CircleShape).background(Color(sourceColor(source))))
                            Spacer(Modifier.width(5.dp))
                            Text("${def.label} · 约 ${def.points.fmtPts()} 积分/次", color = Palette.TextSecondary, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    for (def in Sources.ALL) SourceChip(
                        def, def.key == source,
                        accent = if (def.key == Src.QQ_ACCT) Color(sourceColor(Src.QQ_ACCT)) else null,
                        pointsText = if (def.key == Src.QQ_ACCT) (if (app.qqAccount.isLoggedIn) "已登录 · 0分" else "官方 · 0分") else null,
                        onSelect = { key ->
                        if (key == source) return@SourceChip
                        if (key == Src.QQ_ACCT && !app.qqAccount.isLoggedIn && !app.settings.state.value.qqTipShown) {
                            // 首次选 QQ 账号：提示登录方式（未登录仅能搜索与入库，播放需登录）
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            app.settings.update { it.copy(qqTipShown = true) }
                            onRequestQqLogin?.invoke()
                        } else {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        source = key
                        ctrl.selectedSource = key
                        if (st.query.isNotBlank()) ctrl.submit(st.query, key)
                        }
                    )
                }
                Spacer(Modifier.height(10.dp))
                val def = Sources.def(source)
                if (def != null && !def.maintaining) {
                    val desc = when (def.key) {
                        Sources.AUTO -> "酷我 + 网易云 + 咪咕 合并去重"
                        Src.KUWO -> "速度快 · 曲库全"
                        Src.WANGYI -> "华语新歌 · 无损"
                        Src.MIGU -> "正版无损"
                        Src.JOOX -> "港台海外曲库"
                        Src.KUGOU -> "酷狗曲库"
                        Src.SODA -> "抖音热歌"
                        Src.BILI -> "视频音轨"
                        Src.QQ_ACCT -> "官方直连 · 0 积分 · 母带 / 全景声 / Hi-Res / FLAC"
                        else -> ""
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(desc, color = Palette.TextTertiary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f), lineHeight = 17.sp)
                        if (source != "auto" && settings.defaultSource != source) {
                            Spacer(Modifier.width(10.dp))
                            Text(
                                "设为默认", color = Palette.Accent2, style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.clip(CircleShape).border(1.dp, Palette.Accent2.copy(alpha = 0.4f), CircleShape)
                                    .pressScale(0.92f, true) {
                                        app.settings.update { it.copy(defaultSource = source) }
                                        app.showToast("已将「${Sources.label(source)}」设为默认来源")
                                    }.padding(horizontal = 11.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
            }
        }

        // ============ 热门搜索 / 最近搜索（仅在未输入关键词时展示，结果出现后让位给列表） ============
        if (st.query.isBlank()) item(key = "hot") {
            Column(Modifier.padding(horizontal = 20.dp)) {
                Spacer(Modifier.height(24.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Eyebrow("TRENDING", Palette.TextTertiary, Modifier.weight(1f))
                    if (showAllHot) Text("收起", color = Palette.TextSecondary, style = MaterialTheme.typography.labelMedium, modifier = Modifier.pressScale(0.92f, true) { showAllHot = false }.padding(6.dp))
                }
                Spacer(Modifier.height(12.dp))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val list = if (showAllHot) HotWords.LIST else HotWords.LIST.take(10)
                    for (w in list) HotChip(w, highlighted = st.query.trim() == w) { ctrl.updateQuery(w); doSearch(w) }
                    if (!showAllHot) HotChip("更多 ▾", highlighted = false) { showAllHot = true }
                }
                if (settings.searchHistory.isNotEmpty()) {
                    Spacer(Modifier.height(18.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.History, null, tint = Palette.TextTertiary, modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(5.dp))
                        Eyebrow("RECENT", Palette.TextTertiary, Modifier.weight(1f))
                        Text("清空", color = Palette.TextTertiary, style = MaterialTheme.typography.labelMedium, modifier = Modifier.pressScale(0.92f, true) { app.settings.clearSearchHistory() }.padding(6.dp))
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (h in settings.searchHistory) HotChip(h, highlighted = false) { ctrl.updateQuery(h); doSearch(h) }
                    }
                }
                Spacer(Modifier.height(20.dp))
            }
        }

        // ============ 搜索类型分段：单曲 / 专辑 / 歌单 / 歌手 ============
        item(key = "typeSeg") {
            SearchTypeTabs(current = searchType) { nt -> searchType = nt }
        }
        if (searchType != 0) {
            // 专辑 / 歌单 / 歌手 结果（由 DiscoverSection 负责请求与渲染）
            item(key = "discoverResults") {
                DiscoverResults(app = app, type = searchType, query = st.query.ifBlank { settings.searchHistory.firstOrNull().orEmpty() }, source = source)
            }
        }

        // ============ 结果头部 ============
        if (searchType == 0) item(key = "resultHead") {
            Column(Modifier.padding(horizontal = 20.dp)) {
                when {
                    st.fromRecords -> RecordsHitBanner(
                        count = st.results.size, query = st.query, sourceLabel = Sources.label(source),
                        onOnline = { ctrl.searchOnlineFromRecords(source) }
                    )
                    searching && display.isNotEmpty() -> InlineProgress(query = st.query, source = source, done = st.progressDone, total = st.progressTotal, arrived = st.arrivedSources, count = display.size)
                    searching -> Unit
                    st.errorMessage != null && display.isEmpty() -> Unit
                    display.isNotEmpty() -> ResultSummary(query = st.query, source = source, count = display.size, arrived = st.arrivedSources, points = st.pointsSpent)
                    else -> Unit
                }
            }
        }

        // 鉴权错误 → 引导去设置
        if (searchType == 0 && st.authError && st.errorMessage != null && display.isEmpty()) {
            item(key = "authError") {
                StateMessage(
                    title = "API Key 无效或未填写",
                    subtitle = "请到「设置」填写有效的 API Key",
                    icon = { Icon(Icons.Rounded.Key, null, tint = Palette.Warn, modifier = Modifier.size(28.dp)) },
                    actionText = "去设置填写 Key", onAction = onNavigateSettings,
                    secondaryText = "重新尝试", onSecondary = { ctrl.retry(source) },
                    accent = Palette.Warn, modifier = Modifier.padding(horizontal = 8.dp)
                )
            }
        } else if (searchType == 0 && st.errorMessage != null && display.isEmpty() && !searching) {
            item(key = "error") {
                ErrorState(title = "搜索失败", message = st.errorMessage, onRetry = { ctrl.retry(source) }, offline = !online, modifier = Modifier.padding(horizontal = 8.dp))
            }
        } else if (searchType == 0 && searching && display.isEmpty()) {
            item(key = "skeleton") {
                ListSkeleton(count = 7, modifier = Modifier.animateItem())
            }
        } else if (searchType == 0 && !searching && st.query.isNotBlank() && display.isEmpty() && !st.authError) {
            item(key = "empty") {
                StateMessage(
                    title = "没有找到「${st.query}」",
                    subtitle = "换个关键词或来源试试",
                    icon = { Icon(Icons.Rounded.SearchOff, null, tint = Palette.Accent2, modifier = Modifier.size(28.dp)) },
                    actionText = "重试", onAction = { ctrl.retry(source) }, accent = Palette.Accent2, modifier = Modifier.padding(horizontal = 8.dp)
                )
            }
        } else if (searchType == 0 && st.query.isBlank() && display.isEmpty()) {
            item(key = "idle") {
                IdleHome(records, localList, onNavigateLibrary)
            }
        }

        // ============ 结果列表（单曲） ============
        if (searchType == 0) itemsIndexed(display, key = { _, s -> s.key + "|" + s.recordedAt + "|" + s.title + "|" + s.artist }) { idx, song ->
            val localMatch = localByNorm[Text.norm(song.title) + "|" + Text.norm(song.artist)]
                ?: localList.firstOrNull { Text.norm(it.title) == Text.norm(song.title) && Text.norm(song.artist).isNotEmpty() && Text.norm(it.artist).contains(Text.norm(song.artist)) }
            SongRow(
                app = app, song = song, index = idx,
                recorded = song.isRecorded || song.key in recordedKeys,
                localMatch = localMatch, fromRecords = st.fromRecords,
                playing = currentSong?.key == song.key, playbackRunning = playbackRunning,
                modifier = Modifier.animateItem(),
                onPlay = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    app.playback.playFrom(display, idx)
                },
                onToggleRecord = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    if (song.isRecorded && st.fromRecords) {
                        app.toggleRecord(song)
                        ctrl.refreshFromRecords(RecordMatch.match(st.query, app.store.records.value))
                    } else app.toggleRecord(song)
                },
                onDownload = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    app.downloads.enqueue(song, app.songPrefs[song.key] ?: settings.downloadQuality)
                }
            )
        }

        // 渐进加载中的底部提示
        if (searchType == 0 && searching && display.isNotEmpty()) {
            item(key = "loadingMore") {
                Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 8.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    BouncingDots()
                    Spacer(Modifier.width(10.dp))
                    Text("正在等待其余来源…", color = Palette.TextTertiary, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        // QQ 账号音源：加载更多（翻页）
        if (searchType == 0 && !searching && st.qqSource && display.isNotEmpty() && st.qqNextPage >= 2) {
            item(key = "qqMore") {
                Box(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 6.dp), contentAlignment = Alignment.Center) {
                    if (st.loadingMore) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            BouncingDots()
                            Spacer(Modifier.width(10.dp))
                            Text("正在加载更多…", color = Palette.TextTertiary, style = MaterialTheme.typography.bodySmall)
                        }
                    } else {
                        GhostButton("加载更多 QQ 音乐结果", color = Palette.TextPrimary, borderColor = Palette.LineStrong) { ctrl.loadMoreQq() }
                    }
                }
            }
        }

        // 部分来源失败信息
        if (searchType == 0 && !searching && st.errors.isNotEmpty() && display.isNotEmpty() && !st.fromRecords) {
            item(key = "partialErrors") {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    for ((_, msg) in st.errors) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.ErrorOutline, null, tint = Palette.Warn, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(msg, color = Palette.Warn, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

// ====================================================================== 顶部积分胶囊

/** 积分消耗估算胶囊（点击看明细） */
@Composable
private fun PointsPill(app: WxApp) {
    val total by app.ledger.total.collectAsStateWithLifecycle()
    val saved by app.ledger.savedPoints.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    val history by app.ledger.history.collectAsStateWithLifecycle()
    Box {
        Row(
            modifier = Modifier.clip(CircleShape).background(Color(0x0FFFFFFF)).border(1.dp, Palette.Line, CircleShape)
                .pressScale(0.94f, true) { open = true }.padding(horizontal = 11.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.Bolt, null, tint = Palette.Accent2, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(3.dp))
            Text("≈${total.fmtPts()}", color = Palette.TextPrimary, style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"))
        }
        if (open) {
            androidx.compose.ui.window.Dialog(onDismissRequest = { open = false }) {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(Palette.Surface).border(1.dp, Palette.LineStrong, RoundedCornerShape(28.dp)).padding(20.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Eyebrow("ESTIMATE", Palette.Accent2, Modifier.weight(1f))
                        RoundIconButton(size = 32.dp, background = Color(0x0FFFFFFF), onClick = { open = false }) { Icon(Icons.Rounded.Close, null, tint = Palette.TextSecondary, modifier = Modifier.size(17.dp)) }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text("积分消耗估算", style = MaterialTheme.typography.headlineSmall, color = Palette.TextPrimary)
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        MiniStat("累计估算消耗", "≈${total.fmtPts()}", Palette.Accent2, Modifier.weight(1f))
                        MiniStat("缓存/本地省下", "≈${saved.fmtPts()}", Palette.Good, Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(14.dp))
                    Text("自动搜索 ≈1.5–2 分/次 · 单源 0.5–1 分/次 · 解析 0.5–1 分/首\n入库、命中入库记录、本地文件：0 积分", style = MaterialTheme.typography.bodySmall, color = Palette.TextSecondary, lineHeight = 19.sp)
                    if (history.isNotEmpty()) {
                        Spacer(Modifier.height(14.dp))
                        Hairline()
                        Spacer(Modifier.height(10.dp))
                        for (h in history.take(6)) {
                            Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(h.label, color = Palette.TextSecondary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                                Text("-${h.points.fmtPts()}", color = Palette.Accent2, style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniStat(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Column(modifier.clip(RoundedCornerShape(18.dp)).background(Color(0x0FFFFFFF)).border(1.dp, Palette.Line, RoundedCornerShape(18.dp)).padding(14.dp)) {
        Text(label, color = Palette.TextSecondary, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(4.dp))
        Text(value, color = color, style = MaterialTheme.typography.headlineMedium)
    }
}

// ====================================================================== 搜索框

@Composable
private fun SearchBox(value: String, onValueChange: (String) -> Unit, onSearch: () -> Unit, searching: Boolean, onCancel: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val glow by animateFloatAsState(if (focused) 1f else 0f, tween(240), label = "glow")
    val shape = RoundedCornerShape(20.dp)
    val borderColor = if (glow > 0.5f) Palette.Accent.copy(alpha = 0.7f) else Palette.LineStrong
    Row(
        modifier = Modifier.fillMaxWidth().clip(shape).background(Palette.Surface)
            .border(1.dp, borderColor, shape)
            .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Rounded.Search, null, tint = if (focused) Palette.Accent2 else Palette.TextSecondary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f).padding(vertical = 6.dp)) {
            if (value.isEmpty()) {
                Text("歌曲、歌手或专辑…", color = Palette.TextTertiary, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            BasicTextField(
                value = value,
                onValueChange = { if (it.length <= 60) onValueChange(it) },
                singleLine = true,
                textStyle = TextStyle(color = Palette.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium),
                cursorBrush = SolidColor(Palette.Accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }
            )
        }
        AnimatedVisibility(visible = value.isNotEmpty(), enter = fadeIn(tween(150)), exit = fadeOut(tween(120))) {
            RoundIconButton(size = 30.dp, background = Color(0x12FFFFFF), onClick = { onValueChange("") }) {
                Icon(Icons.Rounded.Close, "清除", tint = Palette.TextSecondary, modifier = Modifier.size(15.dp))
            }
        }
        Spacer(Modifier.width(6.dp))
        AnimatedContent(targetState = searching, transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(120)) }, label = "searchBtn") { busy ->
            if (busy) {
                Box(
                    modifier = Modifier.clip(CircleShape).background(Color(0x14FFFFFF)).border(1.dp, Palette.LineStrong, CircleShape).pressScale(0.93f, true, onCancel).padding(horizontal = 16.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) { Text("取消", color = Palette.TextSecondary, style = MaterialTheme.typography.labelLarge) }
            } else {
                Box(
                    modifier = Modifier.clip(CircleShape).background(Palette.BrandGradient).pressScale(0.92f, true, onSearch).padding(horizontal = 20.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) { Text("搜索", color = Color(0xFF1A0D00), style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.ExtraBold)) }
            }
        }
    }
}

// ====================================================================== 来源 chips

/**
 * 来源 chip：自动 / 酷我 / 网易云 / 咪咕 / JOOX / 酷狗 / 汽水 / B站 / QQ音乐(维护中)
 * 每个来源都标注单次搜索积分；选中为暖白实心墨字（反色），其余为描边。
 */
@Composable
private fun SourceChip(def: SourceDef, selected: Boolean, accent: Color? = null, pointsText: String? = null, onSelect: (String) -> Unit) {
    val shape = RoundedCornerShape(50)
    val dotColor = Color(sourceColor(def.key))
    val acc = accent
    val bg by animateColorAsState(
        when {
            def.maintaining -> Color(0x08FFFFFF)
            selected && acc != null -> acc.copy(alpha = 0.9f)
            selected -> Palette.TextPrimary
            else -> Color(0x08FFFFFF)
        }, tween(200), label = "srcBg"
    )
    val border by animateColorAsState(
        when {
            selected -> Color.Transparent
            def.maintaining -> Palette.Warn.copy(alpha = 0.28f)
            acc != null -> acc.copy(alpha = 0.55f)
            else -> Palette.LineStrong
        }, tween(200), label = "srcBorder"
    )
    Row(
        modifier = Modifier
            .pressScale(0.93f, true) { onSelect(def.key) }
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .padding(horizontal = 13.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (def.maintaining) {
            Icon(Icons.Rounded.ErrorOutline, null, tint = Palette.Warn.copy(alpha = 0.8f), modifier = Modifier.size(12.dp))
        } else {
            Box(Modifier.size(7.dp).clip(CircleShape).background(if (def.key == Sources.AUTO) Palette.Accent else dotColor))
        }
        Spacer(Modifier.width(6.dp))
        val labelColor = when {
            selected && acc != null -> Palette.Ink
            selected -> Palette.Ink
            def.maintaining -> Palette.TextTertiary
            acc != null -> acc
            else -> Palette.TextPrimary
        }
        Text(def.label, color = labelColor, style = MaterialTheme.typography.labelLarge.copy(fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold), maxLines = 1)
        Spacer(Modifier.width(5.dp))
        Text(
            pointsText ?: if (def.maintaining) "维护中" else "≈${def.points.fmtPts()}分",
            color = when {
                selected -> Palette.Ink.copy(alpha = 0.66f)
                def.maintaining -> Palette.Warn.copy(alpha = 0.75f)
                acc != null -> acc.copy(alpha = 0.8f)
                else -> Palette.TextTertiary
            },
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold)
        )
    }
}

@Composable
private fun HotChip(text: String, highlighted: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier = Modifier
            .pressScale(0.93f, true, onClick)
            .clip(shape)
            .background(if (highlighted) Palette.Accent.copy(alpha = 0.16f) else Color(0x08FFFFFF))
            .border(1.dp, if (highlighted) Palette.Accent.copy(alpha = 0.55f) else Palette.Line, shape)
            .padding(horizontal = 13.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = if (highlighted) Palette.Accent2 else Palette.TextPrimary.copy(alpha = 0.86f), style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium, fontSize = 12.5.sp), maxLines = 1)
    }
}

// ====================================================================== 结果头部组件

/** 命中入库记录横幅：0 积分 + 「仍要在线搜索（消耗积分）」 */
@Composable
private fun RecordsHitBanner(count: Int, query: String, sourceLabel: String, onOnline: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
            .background(Brush.horizontalGradient(listOf(Palette.Good.copy(alpha = 0.16f), Palette.Good.copy(alpha = 0.04f))))
            .border(1.dp, Palette.Good.copy(alpha = 0.36f), RoundedCornerShape(22.dp)).padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(38.dp).clip(CircleShape).background(Palette.Good.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.CloudDone, null, tint = Palette.Good, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("已入库记录 · $count 首（未消耗积分）", color = Palette.Good, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold))
                Text("直接播放 0 积分", color = Palette.TextSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                modifier = Modifier.clip(CircleShape).background(Palette.TextPrimary).pressScale(0.94f, true, onOnline).padding(horizontal = 16.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("仍要在线搜索（消耗积分）", color = Palette.Ink, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.ExtraBold))
            }
            Spacer(Modifier.width(12.dp))
            val key = Sources.ALL.firstOrNull { it.label == sourceLabel }?.key ?: Sources.AUTO
            val pts = Sources.def(key)?.points ?: 1.5
            Text("$sourceLabel · 约 ${pts.fmtPts()} 积分/次", color = Palette.TextTertiary, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** 自动搜索渐进进度条：显示已到达的来源 */
@Composable
private fun InlineProgress(query: String, source: String, done: Int, total: Int, arrived: List<String>, count: Int) {
    val frac by animateFloatAsState(if (total > 0) done.toFloat() / total else 0f, tween(360), label = "prog")
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BouncingDots()
            Spacer(Modifier.width(10.dp))
            Text(
                if (source == Sources.AUTO) "并发搜索 $done/$total 个来源 · 已到 $count 首" else "正在搜索「$query」 · 已到 $count 首",
                color = Palette.TextPrimary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f)
            )
            if (source == Sources.AUTO) {
                for (k in (Sources.AUTO_KEYS + com.wxmusic.app.core.Src.QQ_ACCT).filter { it != com.wxmusic.app.core.Src.QQ_ACCT || arrived.contains(it) || done >= total }) {
                    val ok = k in arrived
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(if (ok) Color(sourceColor(k)) else Color(0x33FFFFFF)))
                        Spacer(Modifier.width(3.dp))
                        Text(Sources.label(k), color = if (ok) Palette.TextSecondary else Palette.TextTertiary, style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp))
                        Spacer(Modifier.width(8.dp))
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Box(Modifier.fillMaxWidth().height(2.dp).clip(CircleShape).background(Color(0x14FFFFFF))) {
            Box(Modifier.fillMaxWidth(frac).height(2.dp).clip(CircleShape).background(Palette.BrandGradient))
        }
    }
}

@Composable
private fun ResultSummary(query: String, source: String, count: Int, arrived: List<String>, points: Double) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            val arrivedLabel = (Sources.AUTO_KEYS + Src.QQ_ACCT).filter { it in arrived }.joinToString(" + ") { Sources.label(it) }
            Eyebrow(if (source == Sources.AUTO) "RESULTS · ${arrivedLabel.ifBlank { "在线搜索" }}" else "RESULTS · ${Sources.label(source)}", Palette.Accent2)
            Spacer(Modifier.height(5.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text("“$query”", color = Palette.TextPrimary, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(8.dp))
                Text("$count 首", color = Palette.TextSecondary, style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(Modifier.height(2.dp))
            Text("本次在线操作 ≈${points.fmtPts()} 积分 · 点音质标签看明细", color = Palette.TextTertiary, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

// ====================================================================== 空闲首页引导

@Composable
private fun IdleHome(records: List<Song>, localList: List<Song>, onNavigateLibrary: () -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            QuickEntry(Modifier.weight(1f), Icons.Rounded.Star, Palette.Good, "${records.size}", "已入库 · 0 积分", onNavigateLibrary)
            QuickEntry(Modifier.weight(1f), Icons.Rounded.DownloadDone, Palette.Accent2, "${localList.size}", "已下载 · 0 积分", onNavigateLibrary)
        }
    }
}

@Composable
private fun TipLine(no: String, text: String) {
    Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.Top) {
        Text(no, color = Palette.Accent, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.ExtraBold, fontSize = 12.sp, letterSpacing = 1.sp), modifier = Modifier.width(30.dp).padding(top = 2.dp))
        Text(text, color = Palette.TextSecondary, style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 19.sp), modifier = Modifier.weight(1f))
    }
}

@Composable
private fun QuickEntry(modifier: Modifier = Modifier, icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color, number: String, label: String, onClick: () -> Unit) {
    Column(
        modifier = modifier.pressScale(0.96f, true, onClick).clip(RoundedCornerShape(22.dp)).background(Palette.Surface).border(1.dp, Palette.Line, RoundedCornerShape(22.dp)).padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(17.dp))
            Spacer(Modifier.weight(1f))
            Text("→", color = Palette.TextTertiary, style = MaterialTheme.typography.titleMedium)
        }
        Spacer(Modifier.height(14.dp))
        Text(number, color = Palette.TextPrimary, style = MaterialTheme.typography.displayMedium)
        Spacer(Modifier.height(2.dp))
        Text(label, color = Palette.TextSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 1)
    }
}

// ====================================================================== 歌曲行（编辑式列表行，整行弹压）

/**
 * 歌曲行：封面 / 歌名 / 歌手 · 专辑 · 时长 / 音质标签（角标 + 可选大小）/ 来源标签 / 已入库 / 本地已下载 / 音效等级。
 * 整行点击直接播放；右侧：入库（0 积分）/ 下载（暂停继续）/ 播放；标题下摘要可展开逐档音质（等级·码率·大小）。
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun SongRow(
    app: WxApp,
    song: Song,
    index: Int,
    recorded: Boolean,
    localMatch: Song?,
    fromRecords: Boolean,
    playing: Boolean,
    playbackRunning: Boolean = true,
    modifier: Modifier = Modifier,
    onPlay: () -> Unit,
    onToggleRecord: (() -> Unit)? = null,
    onDownload: (() -> Unit)? = null,
    onQueueNext: (() -> Unit)? = { app.playback.playNext(song); app.showToast("已设为下一首播放：${song.title}") },
    onRemove: (() -> Unit)? = null,
    onDeleteLocal: (() -> Unit)? = null,
    onAddToPlaylist: (() -> Unit)? = { app.openPlaylistPicker(listOf(song)) }
) {
    var expandQualities by remember(song.key) { mutableStateOf(false) }
    var qualityDialog by remember(song.key) { mutableStateOf(false) }
    var pickerOpen by remember(song.key) { mutableStateOf(false) }
    val songPref = app.songPrefs[song.key]
    val dlTask = app.downloads.tasks.collectAsStateWithLifecycle().value.firstOrNull { it.key == song.key && it.status != DownloadStatus.CANCELLED }
    val shape = RoundedCornerShape(20.dp)
    val bg by animateColorAsState(if (playing) Palette.Accent.copy(alpha = 0.09f) else Color.Transparent, tween(240), label = "rowBg")
    val lineColor by animateColorAsState(if (playing) Palette.Accent.copy(alpha = 0.55f) else Color.Transparent, tween(240), label = "rowLine")

    Column(
        modifier = modifier
            .padding(horizontal = 12.dp)
            .fillMaxWidth()
            .combinedPressable(scaleDown = 0.975f, onClick = onPlay)
            .clip(shape)
            .background(bg)
            .border(1.dp, lineColor, shape)
            .padding(start = 10.dp, end = 6.dp, top = 12.dp, bottom = 8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(contentAlignment = Alignment.Center) {
                CoverImage(song, Modifier.size(60.dp), RoundedCornerShape(14.dp))
                if (playing) {
                    Box(Modifier.size(60.dp).clip(RoundedCornerShape(14.dp)).background(Color(0x99000000)), contentAlignment = Alignment.Center) {
                        PlayingBars(color = Palette.Accent2, playing = playbackRunning)
                    }
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(song.title, color = if (playing) Palette.Accent2 else Palette.TextPrimary, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, fontSize = 16.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                Text(
                    buildString {
                        append(song.artist)
                        if (song.album.isNotBlank()) append(" · ").append(song.album)
                        if (song.duration > 0) append(" · ").append(Text.fmtTime(song.duration))
                    },
                    color = Palette.TextSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(7.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (song.isLocal) {
                        Tag("本地文件", Palette.Good)
                        val q = song.localQuality
                        if (q.isNotBlank()) Tag(Quality.badge(q) + " " + Quality.levelText(q), if (Quality.isLossless(q)) Palette.Good else Palette.Accent2)
                        if (song.localSize > 0) Tag(Text.fmtSize(song.localSize), Palette.Gold)
                    } else {
                        SourceTag(song.source)
                        // 音质标签整组可点：直接切换本曲首选音质（不必进播放页/展开明细），当前首选以「首选 xx」标出
                        Row(
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).pressScale(0.94f, true) { pickerOpen = true }.padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            val displayInfos = remember(song.qualityInfo, song.source) {
                                val dispKeys = com.wxmusic.app.core.ApiCodec.normalizeDisplayQualities(song.source, song.qualityInfo).map { it.key }.toSet()
                                song.qualityInfo.filter { it.key in dispKeys }
                            }
                            if (displayInfos.isNotEmpty()) QualityTags(infos = displayInfos, max = if (expandQualities) 10 else 3)
                            else Tag("选音质", Palette.Accent2)
                            val defQ = app.settings.state.value.defaultQuality
                            val shown = songPref ?: defQ
                            Box(Modifier.clip(RoundedCornerShape(6.dp)).background(Palette.Accent.copy(alpha = if (songPref != null) 0.22f else 0.10f)).border(1.dp, Palette.Accent.copy(alpha = if (songPref != null) 0.7f else 0.32f), RoundedCornerShape(6.dp)).padding(horizontal = 5.dp, vertical = 1.5.dp)) {
                                Text((if (songPref != null) "首选 " else "切换·") + Quality.badge(shown) + " ▾", color = Palette.Accent2, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                            }
                        }
                        if (recorded) Tag("已入库", Palette.Good)
                        if (localMatch != null) Tag("本地已下载", Palette.Accent2)
                        if (dlTask != null) {
                            when (dlTask.status) {
                                DownloadStatus.DOWNLOADING, DownloadStatus.RESOLVING, DownloadStatus.QUEUED -> {
                                    val pct = if (dlTask.total > 0) "${(dlTask.progress * 100).toInt()}%" else Text.fmtSize(dlTask.bytes)
                                    Tag("下载中 $pct", Palette.Accent, filled = true)
                                }
                                DownloadStatus.PAUSED -> Tag("已暂停 ${(dlTask.progress * 100).toInt()}%", Palette.Warn)
                                DownloadStatus.FAILED -> Tag("下载失败", Palette.Bad)
                                DownloadStatus.COMPLETED -> Tag("已下载", Palette.Accent2)
                                else -> {}
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (onRemove != null) {
                    RoundIconButton(size = 36.dp, background = Color(0x0FFFFFFF), border = Palette.Line, onClick = onRemove) { Icon(Icons.Rounded.Close, "移除入库记录", tint = Palette.TextSecondary, modifier = Modifier.size(17.dp)) }
                } else if (onDeleteLocal != null) {
                    RoundIconButton(size = 36.dp, background = Color(0x0FFFFFFF), border = Palette.Line, onClick = onDeleteLocal) { Icon(Icons.Rounded.Close, "删除本地文件", tint = Palette.TextSecondary, modifier = Modifier.size(17.dp)) }
                } else {
                    if (onToggleRecord != null) {
                        RoundIconButton(
                            size = 34.dp,
                            background = if (recorded) Palette.Good.copy(alpha = 0.16f) else Color.Transparent,
                            border = if (recorded) Palette.Good.copy(alpha = 0.5f) else Palette.LineStrong,
                            onClick = onToggleRecord
                        ) { Icon(Icons.Rounded.Star, if (recorded) "已入库（点击移除）" else "入库（0 积分）", tint = if (recorded) Palette.Good else Palette.TextSecondary, modifier = Modifier.size(17.dp)) }
                    }
                    if (onAddToPlaylist != null) {
                        Spacer(Modifier.width(4.dp))
                        RoundIconButton(size = 34.dp, background = Color.Transparent, border = Palette.LineStrong, onClick = onAddToPlaylist) {
                            Icon(Icons.Rounded.PlaylistAdd, "加入歌单", tint = Palette.TextSecondary, modifier = Modifier.size(17.dp))
                        }
                    }
                    if (onDownload != null) {
                        Spacer(Modifier.width(4.dp))
                        val st = dlTask?.status
                        val active = st == DownloadStatus.DOWNLOADING || st == DownloadStatus.RESOLVING || st == DownloadStatus.QUEUED
                        RoundIconButton(
                            size = 34.dp,
                            background = if (active) Palette.Accent.copy(alpha = 0.18f) else Color.Transparent,
                            border = if (active || st == DownloadStatus.COMPLETED) Palette.Accent2.copy(alpha = 0.5f) else Palette.LineStrong,
                            onClick = {
                                when (st) {
                                    DownloadStatus.DOWNLOADING, DownloadStatus.RESOLVING, DownloadStatus.QUEUED -> { app.downloads.pause(song.key); app.showToast("已暂停：${song.title}") }
                                    DownloadStatus.PAUSED -> { app.downloads.resume(song.key); app.showToast("继续下载：${song.title}") }
                                    // 未下载 / 失败 / 已完成：打开「下载音质」选择（7 档，不可用置灰+原因）
                                    else -> qualityDialog = true
                                }
                            }
                        ) {
                            when {
                                active -> Box(contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(progress = { if (dlTask.total > 0) dlTask.progress else 0f }, modifier = Modifier.size(20.dp), color = Palette.Accent2, trackColor = Color(0x22FFFFFF), strokeWidth = 2.dp)
                                    Icon(Icons.Rounded.Pause, "暂停下载", tint = Palette.Accent2, modifier = Modifier.size(9.dp))
                                }
                                st == DownloadStatus.PAUSED -> Icon(Icons.Rounded.PlayArrow, "继续下载", tint = Palette.Warn, modifier = Modifier.size(17.dp))
                                st == DownloadStatus.COMPLETED -> Icon(Icons.Rounded.DownloadDone, "已下载", tint = Palette.Accent2, modifier = Modifier.size(17.dp))
                                st == DownloadStatus.FAILED -> Icon(Icons.Rounded.ErrorOutline, "重试下载", tint = Palette.Bad, modifier = Modifier.size(17.dp))
                                else -> Icon(Icons.Rounded.CloudDownload, "下载到手机", tint = Palette.TextSecondary, modifier = Modifier.size(17.dp))
                            }
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier.pressScale(0.88f, true, onPlay).size(40.dp).clip(CircleShape).background(if (playing) Palette.BrandGradient else Brush.horizontalGradient(listOf(Color(0x1FFFFFFF), Color(0x1FFFFFFF)))).border(1.dp, if (playing) Color.Transparent else Palette.LineStrong, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(if (playing) Icons.Rounded.GraphicEq else Icons.Rounded.PlayArrow, "播放", tint = if (playing) Palette.Ink else Palette.TextPrimary, modifier = Modifier.size(22.dp))
                    }
                }
            }
        }

        if (song.isLocal) return@Column

        // 摘要行：音质 / 大小 / 音效等级（点击展开明细）+ 下一首播放
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 74.dp, top = 8.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (song.qualityInfo.isNotEmpty()) {
                val text = if (expandQualities) "收起音质明细" else qualityBrief(song)
                Row(
                    modifier = Modifier.weight(1f).clip(CircleShape).pressScale(0.96f, true) { expandQualities = !expandQualities }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(text, color = if (expandQualities) Palette.Accent2 else Palette.TextTertiary, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium, fontSize = 10.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    Spacer(Modifier.width(3.dp))
                    Box(Modifier.size(14.dp).clip(CircleShape).background(Color(0x0FFFFFFF)), contentAlignment = Alignment.Center) {
                        Text(if (expandQualities) "▴" else "▾", color = Palette.TextTertiary, fontSize = 8.sp, lineHeight = 8.sp)
                    }
                }
            } else Spacer(Modifier.weight(1f))
            if (onQueueNext != null) {
                Row(
                    Modifier.clip(CircleShape).pressScale(0.94f, true, onQueueNext).padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.PlaylistAdd, null, tint = Palette.TextTertiary, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(3.dp))
                    Text("下一首播放", color = Palette.TextTertiary, style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp))
                }
            }
        }

        // 精确信息展开：逐档音质 等级 / 码率 / 大小
        AnimatedVisibility(visible = expandQualities && song.qualityInfo.isNotEmpty(), enter = expandVertically(tween(240)) + fadeIn(), exit = shrinkVertically(tween(180)) + fadeOut()) {
            SongQualityDetail(app, song, fromRecords, Modifier.padding(start = 74.dp, end = 4.dp, top = 6.dp))
        }
    }
    if (qualityDialog) DownloadQualityDialog(app = app, song = song, currentTask = dlTask, onDismiss = { qualityDialog = false })
    if (pickerOpen) PlaybackQualityDialog(app = app, song = song, onDismiss = { pickerOpen = false })
}

/** 一句话摘要：最高音质 + 等级 + 大小 + 码率 */
fun qualityBrief(song: Song): String {
    val infos = song.qualityInfo
    val best = Quality.sorted(infos.map { it.key }).firstOrNull() ?: return "音质信息：未知"
    val q = infos.firstOrNull { it.key == best }
    val sb = StringBuilder()
    sb.append("最高 ").append(Quality.badge(best))
    val lvl = Quality.levelText(best)
    if (lvl.isNotBlank()) sb.append(" · ").append(lvl)
    val size = q?.size ?: 0L
    if (size > 0) sb.append(" · ").append(Text.fmtSize(size))
    val br = q?.bitrate ?: 0
    if (br > 0) sb.append(" · ").append(Text.fmtBitrateKbps(br))
    val others = infos.map { it.key }.filter { it != best }
    if (others.isNotEmpty()) sb.append(" · 另含 ").append(others.joinToString(" / ") { Quality.badge(it) })
    return sb.toString()
}

/** 展开后的逐档音质明细：每档 名称 · 等级 · 码率 · 文件大小 · 是否默认解析目标 */
@Composable
private fun SongQualityDetail(app: WxApp, song: Song, fromRecords: Boolean, modifier: Modifier = Modifier) {
    val pref = app.settings.state.collectAsStateWithLifecycle().value.defaultQuality
    val userPick = app.songPrefs[song.key]
    // 实际生效的音质：该曲单独选择 > 默认音质
    val effective = userPick ?: pref
    val plan = remember(song.qualityInfo, effective, song.source) { QualityPlan.plan(effective, song.qualities, song.source) }
    val realAvail = remember(song.qualityInfo, song.source) { QualityPlan.effectiveAvailable(song.source, song.qualities) }
    val realInfos = remember(song.qualityInfo, realAvail) { song.qualityInfo.filter { it.key in realAvail } }
    Column(
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0x0FFFFFFF)).border(1.dp, Palette.Line, RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Eyebrow("AUDIO SPEC", Palette.Accent2, Modifier.weight(1f))
            Text(if (fromRecords) "入库快照 · 不耗积分" else "搜索快照 · 不耗积分", color = Palette.TextTertiary, style = MaterialTheme.typography.labelSmall)
        }
        val losslessCount = realInfos.count { Quality.isLossless(it.key) }
        val losslessSize = realInfos.filter { Quality.isLossless(it.key) }.maxOfOrNull { it.size } ?: 0L
        val maxBr = realInfos.maxOfOrNull { it.bitrate } ?: 0
        Text(
            buildString {
                append("音效等级：共 ${song.qualityInfo.size} 档，含无损 $losslessCount 档")
                if (losslessSize > 0) append(" · 最大无损 ${Text.fmtSize(losslessSize)}")
                if (maxBr > 0) append(" · 峰值码率 ${Text.fmtBitrateKbps(maxBr)}")
                if ("master" in realAvail) append(" · 支持臻品母带")
            },
            color = Palette.Good, style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold)
        )
        // 可真实解析的档位：点一下即可设为本曲首选音质（仅万象来源；QQ 账号来自其自身音质链）
        val selectable = song.source != com.wxmusic.app.core.Src.QQ_ACCT
        for (q in song.qualityInfo) {
            val supported = q.key in realAvail || song.source == com.wxmusic.app.core.Src.QQ_ACCT
            val isTarget = q.key == plan.firstOrNull()
            val isUserPick = userPick == q.key
            Row(
                Modifier.fillMaxWidth().then(
                    if (selectable && supported) Modifier.clip(RoundedCornerShape(8.dp)).pressScale(0.97f, true) {
                        // 设为本曲首选音质：在线播放与下载都优先走该档位（已在播放当前曲则立即按新音质重解析）
                        app.setSongPref(song.key, q.key)
                        if (app.playback.current.value?.key == song.key) app.playback.setSongQuality(q.key)
                        app.showToast("《${song.title}》首选音质：${Quality.badge(q.key)}" + if (q.key == Quality.MASTER) "（臻品母带 · QMC 实时解密）" else "")
                    }.padding(vertical = 2.dp) else Modifier.padding(vertical = 2.dp)
                ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val color = if (Quality.isLossless(q.key)) Palette.Good else if (q.key == "320k" || q.key == "192k") Palette.Accent2 else Palette.TextSecondary
                Tag(Quality.badge(q.key), color, filled = isTarget)
                Spacer(Modifier.width(8.dp))
                Text(Quality.levelText(q.key), color = Palette.TextPrimary, style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium), modifier = Modifier.width(56.dp))
                Text(if (q.bitrate > 0) Text.fmtBitrateKbps(q.bitrate) else "码率未知", color = Palette.TextSecondary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                Text(if (q.size > 0) Text.fmtSize(q.size) else "大小未知", color = if (q.size > 0) Palette.Gold else Palette.TextTertiary, style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"), textAlign = androidx.compose.ui.text.style.TextAlign.End)
                Spacer(Modifier.width(8.dp))
                Box(Modifier.width(52.dp), contentAlignment = Alignment.CenterEnd) {
                    when {
                        isUserPick -> Text(if (q.key == Quality.MASTER) "首选·加密" else "首选", color = Palette.Accent2, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold))
                        isTarget && userPick != null -> Text("将解析", color = Palette.Accent, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold))
                        isTarget -> Text("默认", color = Palette.Accent, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold))
                        q.key == Quality.MASTER && song.source == com.wxmusic.app.core.Src.KUWO -> Text("选母带", color = Palette.Gold, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold))
                    }
                }
            }
        }
        val hint = if (selectable) "点档位设为本曲首选；按 ${plan.joinToString(" → ") { Quality.badge(it) }} 依次解析" else ""
        Text(hint, color = Palette.TextTertiary, style = MaterialTheme.typography.labelSmall.copy(lineHeight = 16.sp))
    }
}

/** 播放中的跳动音柱 */
@Composable
fun PlayingBars(color: Color = Palette.Accent2, playing: Boolean = true, modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "bars")
    Row(modifier = modifier.height(18.dp), horizontalArrangement = Arrangement.spacedBy(2.5.dp), verticalAlignment = Alignment.CenterVertically) {
        val h0 by t.animateFloat(if (playing) 0.35f else 0.45f, if (playing) 1f else 0.55f, infiniteRepeatable(tween(520, easing = LinearEasing), RepeatMode.Reverse), label = "b0")
        val h1 by t.animateFloat(if (playing) 1f else 0.5f, if (playing) 0.3f else 0.45f, infiniteRepeatable(tween(430, easing = LinearEasing), RepeatMode.Reverse), label = "b1")
        val h2 by t.animateFloat(if (playing) 0.5f else 0.5f, if (playing) 0.95f else 0.6f, infiniteRepeatable(tween(610, easing = LinearEasing), RepeatMode.Reverse), label = "b2")
        val h3 by t.animateFloat(if (playing) 0.85f else 0.5f, if (playing) 0.4f else 0.5f, infiniteRepeatable(tween(480, easing = LinearEasing), RepeatMode.Reverse), label = "b3")
        for (h in listOf(h0, h1, h2, h3)) {
            Box(Modifier.width(3.dp).height(18.dp * h).clip(CircleShape).background(color))
        }
    }
}

/** 整行点击 + 长按（带按压缩放），列表行共用 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.combinedPressable(scaleDown: Float = 0.975f, enabled: Boolean = true, onClick: () -> Unit, onLongClick: (() -> Unit)? = null): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed && enabled) scaleDown else 1f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium), label = "rowPress")
    return this
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .combinedClickable(interactionSource = source, indication = null, enabled = enabled, onClick = onClick, onLongClick = onLongClick)
}
