package com.wxmusic.app.data

import com.wxmusic.app.core.ApiException
import com.wxmusic.app.core.ArtistCard
import com.wxmusic.app.core.CollectionCard
import com.wxmusic.app.core.CollectionDetail
import com.wxmusic.app.core.DetailKind
import com.wxmusic.app.core.DiscoverTopic
import com.wxmusic.app.core.SearchType
import com.wxmusic.app.core.Song
import com.wxmusic.app.core.Src
import com.wxmusic.app.core.TopListGroup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * 发现页数据仓库（v1.4.0：失败不再静默吞错，改为抛出可行动错误 [DiscoverError]；返回值附带是否命中缓存 [Fetched]，UI 据此提示「缓存命中 · 0 积分」）：
 * - 榜单：topLists（按 酷我/网易云/咪咕 三源聚合，1h 缓存，0 积分）+ topListDetail（详情缓存 30 分钟）
 * - 分类主题：歌单搜索（酷我 0.5 分/次，type=sheet；结果按天缓存到当天 24:00）
 * - 搜索分段：专辑/歌单（酷我，回退网易云）、歌手（酷我，回退网易云；1h 缓存）
 * - 专辑/歌单/榜单/歌手详情与歌手作品分页（30 分钟缓存）
 */
class DiscoverRepository(private val api: ApiClient, val ledger: PointLedger) {

    /** 可行动错误：message 直接给用户看；offline / auth / points 供 UI 选择提示语气 */
    class DiscoverError(val title: String, val msg: String, val auth: Boolean = false, val offline: Boolean = false, val cause2: Throwable? = null) : Exception(msg, cause2)

    /** 带缓存命中标记的结果值 */
    data class Fetched<T>(val value: T, val fromCache: Boolean)

    private data class CacheEntry(val value: Any, val expiry: Long)
    private val cache = ConcurrentHashMap<String, CacheEntry>()
    private val ttl = 3_600_000L
    private val detailTtl = 1_800_000L
    private fun get(key: String): Any? = cache[key]?.let { if (it.expiry > System.currentTimeMillis()) it.value else { cache.remove(key); null } }
    private fun put(key: String, value: Any, ttlMs: Long = ttl) { cache[key] = CacheEntry(value, System.currentTimeMillis() + ttlMs) }
    fun clearCache() = cache.clear()

    /** 该 key 是否命中缓存（不触发网络）；UI 在重新进入页面时可显示「缓存命中 · 0 积分」 */
    fun peekCached(key: String): Boolean = get(key) != null

    /**
     * 统一失败包装：CancellationException 继续抛出；ApiException：
     * - 鉴权失败（Key 无效/未填）→ 引导去设置填写 Key
     * - 网络不可用/超时 → 提示检查网络后重试
     * - 其他 → 带上游原因，提示稍后重试
     */
    private fun fail(e: Throwable, what: String): Nothing {
        when (e) {
            is DiscoverError -> throw e
            is ApiException -> throw when {
                e.isAuth -> DiscoverError("API Key 无效", "请到「设置」填写有效的万象数据 API Key 后重试", auth = true, cause2 = e)
                e.msg.contains("网络") || e.msg.contains("超时") || e.msg.contains("连接") ->
                    DiscoverError("网络不可用", "${e.msg}（$what）", offline = true, cause2 = e)
                else -> DiscoverError("加载失败", "$what 失败：${e.msg}（可点重试，不重复扣费）", cause2 = e)
            }
            else -> {
                val msg = e.message.orEmpty()
                val offline = msg.contains("Unable to resolve host") || msg.contains("timeout", true) || msg.contains("Failed to connect", true) || e is java.io.IOException
                throw DiscoverError(if (offline) "网络不可用" else "加载失败", if (offline) "网络连接失败，请检查网络后重试（$what）" else "$what 失败：${msg.ifBlank { e.javaClass.simpleName }}（可点重试）", offline = offline, cause2 = e)
            }
        }
    }

    /** 多源依次尝试：空结果/异常时换下一个源；全部失败抛出最后一次的可行动错误 */
    private inline fun <T> trySources(what: String, sources: List<String>, block: (String) -> List<T>): List<T> {
        var lastErr: Throwable? = null
        for (src in sources) {
            try {
                val r = block(src)
                if (r.isNotEmpty()) return r
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                lastErr = e
                // 鉴权失败换源也没用，直接抛
                if (e is ApiException && e.isAuth) fail(e, what)
            }
        }
        if (lastErr != null) fail(lastErr, what)
        return emptyList()
    }

    /** 榜单分组（酷我为主；失败再试网易云/咪咕）；缓存 1h（0 积分） */
    suspend fun topLists(): Fetched<List<TopListGroup>> = withContext(Dispatchers.IO) {
        get("topLists")?.let { return@withContext Fetched(it as List<TopListGroup>, true) }
        val res = trySources("加载排行榜", listOf(Src.KUWO, Src.WANGYI, Src.MIGU)) { src -> api.topLists(src) }
        if (res.isEmpty()) throw DiscoverError("暂无榜单", "排行榜暂时为空，可稍后点重试")
        put("topLists", res)
        Fetched(res, false)
    }

    suspend fun topDetail(source: String, card: CollectionCard): Fetched<CollectionDetail> = withContext(Dispatchers.IO) {
        val key = "top|$source|${card.id}"
        get(key)?.let { return@withContext Fetched(it as CollectionDetail, true) }
        val d = try { api.topListDetail(source, card.id, card) } catch (e: CancellationException) { throw e } catch (e: Throwable) { fail(e, "加载榜单《${card.title}》") }
        // v1.5.0：榜单详情缓存 1 小时（热门榜单预览 / 新歌速递 / 榜单详情共用，0–0.5 积分一次）
        if (d.songs.isNotEmpty()) put(key, d, ttl)
        Fetched(d, false)
    }

    /** 专辑/歌单搜索（先酷我 0.5 分，结果为空再网易云 1 分）；1h 缓存 */
    suspend fun searchCollections(keyword: String, type: String, page: Int = 1): Fetched<List<CollectionCard>> = withContext(Dispatchers.IO) {
        val key = "col|$type|$page|$keyword"
        get(key)?.let { return@withContext Fetched(it as List<CollectionCard>, true) }
        val label = if (type == "album") "专辑" else "歌单"
        val res = trySources("搜索$label", listOf(Src.KUWO, Src.WANGYI)) { src ->
            ledger.addSearch(src)
            api.searchCollections(src, keyword, type, page)
        }
        if (res.isNotEmpty()) put(key, res)
        Fetched(res, false)
    }

    /** 歌手搜索（酷我 → 网易云）；1h 缓存 */
    suspend fun searchArtists(keyword: String, page: Int = 1): Fetched<List<ArtistCard>> = withContext(Dispatchers.IO) {
        val key = "artist|$page|$keyword"
        get(key)?.let { return@withContext Fetched(it as List<ArtistCard>, true) }
        val res = trySources("搜索歌手", listOf(Src.KUWO, Src.WANGYI)) { src ->
            ledger.addSearch(src)
            api.searchArtists(src, keyword, page)
        }
        if (res.isNotEmpty()) put(key, res)
        Fetched(res, false)
    }

    /** 分类主题 → 歌单列表（取第一个关键词；无结果试第二个）；按天缓存到当天 24:00（酷我 0.5 积分/次） */
    suspend fun topicSheets(topic: DiscoverTopic): Fetched<List<CollectionCard>> = withContext(Dispatchers.IO) {
        val key = "topic|${topic.key}"
        get(key)?.let { return@withContext Fetched(it as List<CollectionCard>, true) }
        var lastErr: Throwable? = null
        var res: List<CollectionCard> = emptyList()
        for (kw in topic.keywords) {
            try {
                ledger.addSearch(Src.KUWO)
                val r = api.searchCollections(Src.KUWO, kw, topic.type, 1).filter { it.title.isNotBlank() && it.worksNum >= 0 }
                if (r.isNotEmpty()) { res = r; break }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                lastErr = e
                if (e is ApiException && e.isAuth) fail(e, "加载「${topic.label}」精选歌单")
            }
        }
        if (res.isEmpty() && lastErr != null) fail(lastErr, "加载「${topic.label}」精选歌单")
        if (res.isNotEmpty()) put(key, res, ttlUntilMidnight())
        Fetched(res, false)
    }

    /** 到当天 24:00 的毫秒数（分类结果按天缓存） */
    private fun ttlUntilMidnight(): Long {
        val c = java.util.Calendar.getInstance()
        val now = c.timeInMillis
        c.set(java.util.Calendar.HOUR_OF_DAY, 24); c.set(java.util.Calendar.MINUTE, 0); c.set(java.util.Calendar.SECOND, 0); c.set(java.util.Calendar.MILLISECOND, 0)
        return (c.timeInMillis - now).coerceAtLeast(60_000L)
    }

    /** 专辑 / 歌单 / 榜单 详情（缓存 30 分钟，命中 0 积分） */
    suspend fun detail(kind: DetailKind, source: String, card: CollectionCard, page: Int = 1): Fetched<CollectionDetail> = withContext(Dispatchers.IO) {
        val key = "detail|${kind.name}|$source|${card.id}|$page"
        get(key)?.let { return@withContext Fetched(it as CollectionDetail, true) }
        val what = when (kind) { DetailKind.ALBUM -> "加载专辑《${card.title}》"; DetailKind.SHEET -> "加载歌单《${card.title}》"; DetailKind.TOP -> "加载榜单《${card.title}》"; DetailKind.ARTIST -> "加载歌手页" }
        val d = try { api.collectionDetail(source, kind, card.id, card, page) } catch (e: CancellationException) { throw e } catch (e: Throwable) { fail(e, what) }
        if (d.songs.isNotEmpty()) put(key, d, detailTtl)
        Fetched(d, false)
    }

    /** 歌手作品分页（30 分钟缓存） */
    suspend fun artistWorks(artist: ArtistCard, page: Int): Fetched<CollectionDetail> = withContext(Dispatchers.IO) {
        val key = "works|${artist.source}|${artist.id}|$page"
        get(key)?.let { return@withContext Fetched(it as CollectionDetail, true) }
        val card = CollectionCard(id = artist.id, title = artist.name, artist = "歌手", artwork = artist.avatar, worksNum = artist.worksNum, source = artist.source)
        val d = try { api.collectionDetail(artist.source, DetailKind.ARTIST, artist.id, card, page) } catch (e: CancellationException) { throw e } catch (e: Throwable) { fail(e, "加载歌手「${artist.name}」的作品") }
        if (d.songs.isNotEmpty()) put(key, d, detailTtl)
        Fetched(d, false)
    }

    // ====================================================================== v1.5.0 发现页新模块（热门榜单精选 / 新歌速递 / 热门歌手 / 场景电台）

    private fun today(): String { val c = java.util.Calendar.getInstance(); return "${c.get(java.util.Calendar.YEAR)}-${c.get(java.util.Calendar.DAY_OF_YEAR)}" }

    /** 单源榜单分组（各源单独缓存 1 小时，0 积分）：供热门榜单精选与「全部榜单」使用 */
    suspend fun topListsOf(source: String): Fetched<List<TopListGroup>> = withContext(Dispatchers.IO) {
        val key = "topLists|$source"
        get(key)?.let { return@withContext Fetched(it as List<TopListGroup>, true) }
        val res = trySources("加载排行榜", listOf(source)) { src -> api.topLists(src) }
        if (res.isNotEmpty()) put(key, res)
        Fetched(res, false)
    }

    /**
     * 热门榜单精选（4–8 张卡片）：酷我 热歌榜/飙升榜/新歌榜、网易云 热歌榜/飙升榜/新歌榜、咪咕 抖音热歌/全网热歌。
     * 只读 topLists（各源 1 小时缓存，0 积分）；某个源失败不影响其他源。
     */
    suspend fun featuredCharts(): Fetched<List<CollectionCard>> = withContext(Dispatchers.IO) {
        get("featuredCharts")?.let { return@withContext Fetched(it as List<CollectionCard>, true) }
        val wanted = listOf(
            Src.KUWO to listOf("热歌榜", "飙升榜", "新歌榜"),
            Src.WANGYI to listOf("热歌榜", "飙升榜", "新歌榜"),
            Src.MIGU to listOf("抖音", "全网热歌")
        )
        val out = ArrayList<CollectionCard>()
        var lastErr: Throwable? = null
        for ((src, kws) in wanted) {
            val groups = try { topListsOf(src).value } catch (e: CancellationException) { throw e } catch (e: Throwable) { if (e is ApiException && e.isAuth) throw e; lastErr = e; emptyList() }
            for (kw in kws) {
                if (out.size >= 8) break
                val hit = groups.asSequence().flatMap { it.lists.asSequence() }.firstOrNull { it.title.contains(kw) && out.none { o -> o.source == src && o.id == it.id } }
                if (hit != null) out += hit.copy(source = src)
            }
        }
        if (out.isEmpty()) { if (lastErr != null) fail(lastErr, "加载热门榜单"); throw DiscoverError("暂无榜单", "排行榜暂时为空，可稍后点重试") }
        put("featuredCharts", out)
        Fetched(out, false)
    }

    /** 榜单前 N 首预览（热门榜单卡片用）：复用 topDetail 的 1 小时缓存，0–0.5 积分；取不到返回空 */
    suspend fun chartPreview(card: CollectionCard, count: Int = 3): Fetched<List<Song>> = withContext(Dispatchers.IO) {
        try {
            val d = topDetail(card.source.ifBlank { Src.KUWO }, card)
            Fetched(d.value.songs.filter { it.title.isNotBlank() }.take(count), d.fromCache)
        } catch (e: CancellationException) { throw e } catch (e: Throwable) { Fetched(emptyList(), false) }
    }

    /** 新歌速递：新歌榜（酷我新歌榜优先）前 10 首；复用榜单详情 1 小时缓存（0–0.5 积分） */
    suspend fun newSongs(limit: Int = 10): Fetched<List<Song>> = withContext(Dispatchers.IO) {
        val key = "newSongs|$limit"
        get(key)?.let { return@withContext Fetched(it as List<Song>, true) }
        val charts = featuredCharts().value
        val pick = charts.firstOrNull { it.title.contains("新歌") } ?: charts.firstOrNull() ?: return@withContext Fetched(emptyList(), false)
        val d = topDetail(pick.source.ifBlank { Src.KUWO }, pick)
        val list = d.value.songs.filter { it.title.isNotBlank() && !com.wxmusic.app.core.RecommendLogic.isVariant(it.title) }.take(limit)
        if (list.isNotEmpty()) put(key, list)
        Fetched(list, d.fromCache)
    }

    /** 热门歌手候选名单（静态，不发任何请求；点击某个歌手时才按名字查 id） */
    val HOT_ARTISTS: List<String> = listOf(
        "周杰伦", "林俊杰", "陈奕迅", "邓紫棋", "薛之谦", "张学友", "王菲", "五月天", "杨千嬅",
        "刘德华", "孙燕姿", "莫文蔚", "李荣浩", "毛不易", "周深", "张杰", "蔡依林", "王力宏"
    )

    private data class ArtistLookup(val card: ArtistCard, val day: String)
    private val artistByName = ConcurrentHashMap<String, ArtistLookup>()

    /**
     * 按名字查歌手 id（type=artist，酷我 0.5 积分/次，失败回退网易云 1 积分）；结果按天缓存。
     * 只有用户点开某个热门歌手时才调用（页面滚动到「热门歌手」不会发请求，头像未取到前用渐变+首字占位）。
     */
    suspend fun artistByName(name: String): Fetched<ArtistCard> = withContext(Dispatchers.IO) {
        val day = today()
        artistByName[name]?.takeIf { it.day == day }?.let { return@withContext Fetched(it.card, true) }
        val res = trySources("查找歌手「$name」", listOf(Src.KUWO, Src.WANGYI)) { src ->
            ledger.addSearch(src)
            api.searchArtists(src, name, 1)
        }
        val card = res.firstOrNull { it.name.equals(name, ignoreCase = true) }
            ?: res.firstOrNull { it.name.contains(name) || name.contains(it.name) }
            ?: res.firstOrNull()
            ?: throw DiscoverError("没有找到歌手「$name」", "可稍后重试，或用搜索框搜索")
        artistByName[name] = ArtistLookup(card, day)
        Fetched(card, false)
    }

    /** 场景 / 心情歌单：酷我 type=sheet 搜关键词（约 0.5 积分/次），结果按天缓存到当天 24:00 */
    suspend fun sceneSheets(keyword: String): Fetched<List<CollectionCard>> = withContext(Dispatchers.IO) {
        val key = "scene|$keyword"
        get(key)?.let { return@withContext Fetched(it as List<CollectionCard>, true) }
        ledger.addSearch(Src.KUWO)
        val res = try {
            api.searchCollections(Src.KUWO, keyword, SearchType.SHEET, 1).filter { it.title.isNotBlank() && it.worksNum >= 0 }
        } catch (e: CancellationException) { throw e } catch (e: Throwable) { fail(e, "加载「$keyword」场景歌单") }
        if (res.isNotEmpty()) put(key, res, ttlUntilMidnight())
        Fetched(res, false)
    }

    /** 场景电台关键词（静态） */
    val SCENE_KEYWORDS: List<String> = listOf("通勤", "睡前", "学习", "运动", "咖啡", "雨天", "深夜", "治愈", "咖啡馆", "旅行")
}
