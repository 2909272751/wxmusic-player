package com.wxmusic.app.ui

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.wxmusic.app.WxApp
import com.wxmusic.app.core.ApiException
import com.wxmusic.app.core.RecordMatch
import com.wxmusic.app.core.Song
import com.wxmusic.app.core.Sources
import com.wxmusic.app.core.Src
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
        // v2.3.1 审计：关键词改了但旧请求还在飞 → 旧结果回来会覆盖成「新关键词 + 旧结果」；
        // 改词时取消在途搜索（loadMore 也取消）并清掉旧结果，保持展示与输入一致。
        if (q.trim() != state.query) {
            job?.cancel()
            loadMoreJob?.cancel()
            seq++
            state = SearchUiState(query = q, scrollToTopTick = state.scrollToTopTick)
        } else {
            state = state.copy(query = q)
        }
    }

    /**
     * 回车 / 点搜索：先匹配「我的歌单/本地歌单」（0 积分，不调用 API）；未命中再在线搜索。
     * confirmed=true 表示用户已在积分提示里确认。
     */
    fun submit(query: String, source: String, confirmed: Boolean = false, forceFromRecords: Boolean = false) {
        val q = query.trim()
        if (q.isEmpty()) return
        state = state.copy(query = q)
        app.settings.pushSearchHistory(q)
        if (!forceFromRecords) {
            // v2.2.18：入库并入歌单 → 先匹配全部本地歌单（我的歌单 + 自定义歌单）
            val hits = RecordMatch.match(q, app.store.allPlaylistSongs())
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

    /** 「仍要在线搜索（消耗积分）」：跳过歌单匹配，直接在线搜索 */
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
        val autoKeys = if (source == Sources.AUTO && app.repo.hasQqSource() && app.repo.qqLoggedIn()) Sources.AUTO_KEYS + com.wxmusic.app.core.Src.QQ_ACCT else Sources.AUTO_KEYS
        state = SearchUiState(query = q, searching = true, progressTotal = if (source == Sources.AUTO) autoKeys.size else 1, pointsSpent = prevTotal, scrollToTopTick = state.scrollToTopTick + 1)
        job = scope.launch {
            try {
                if (source == Sources.AUTO) {
                    val (list, errors) = app.repo.searchAuto(q, object : com.wxmusic.app.data.SearchRepository.AutoSearchCallback {
                        override fun onPartial(songs: List<Song>, errors: Map<String, String>, done: Int, total: Int, arrived: List<String>) {
                            if (mySeq != seq) return
                            state = state.copy(
                                results = songs, errors = errors, progressDone = done, progressTotal = total,
                                arrivedSources = arrived, pointsSpent = prevTotal + estimateAutoSpent(arrived)
                            )
                        }
                    }, includeQq = autoKeys.size > Sources.AUTO_KEYS.size)
                    if (mySeq != seq) return@launch
                    state = state.copy(
                        results = list, searching = false, errors = errors, fromRecords = false,
                        pointsSpent = prevTotal + estimateAutoSpent(autoKeys.filter { it !in errors }), arrivedSources = autoKeys.filter { it !in errors },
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

    /** v2.2.3：按「实际到达的来源」估算本次消耗（QQ 账号 0 积分；自动源各自单价相加） */
    private fun estimateAutoSpent(arrived: List<String>): Double =
        arrived.filter { it != com.wxmusic.app.core.Src.QQ_ACCT }.sumOf { Sources.def(it)?.points ?: 0.5 }

    /** QQ 账号音源结果翻页（加载更多） */
    fun loadMoreQq() {
        val st = state
        if (!st.qqSource || st.loadingMore || st.searching || st.qqNextPage < 2) return
        val mySeq = seq
        val page = st.qqNextPage
        state = st.copy(loadingMore = true)
        loadMoreJob?.cancel()
        loadMoreJob = scope.launch {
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
                // v2.2.3：失败保留 qqNextPage（可重试），不再永久隐藏「加载更多」
                state = state.copy(loadingMore = false)
                app.showToast("加载更多失败：${e.message ?: "网络异常"}（可重试）", true)
            }
        }
    }

    private var loadMoreJob: Job? = null

    fun retry(source: String) = online(state.query, source)

    /** 歌单命中视图内移出条目后，实时刷新命中列表 */
    fun refreshFromRecords(hits: List<Song>) {
        state = state.copy(results = hits)
    }

    fun cancel() {
        job?.cancel()
        seq++
        state = state.copy(searching = false)
    }
}
