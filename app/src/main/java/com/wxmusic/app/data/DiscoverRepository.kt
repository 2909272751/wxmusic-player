package com.wxmusic.app.data

import com.wxmusic.app.core.ApiException
import com.wxmusic.app.core.ArtistCard
import com.wxmusic.app.core.CollectionCard
import com.wxmusic.app.core.CollectionDetail
import com.wxmusic.app.core.DetailKind
import com.wxmusic.app.core.DiscoverTopic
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
        if (d.songs.isNotEmpty()) put(key, d, detailTtl)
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
}
