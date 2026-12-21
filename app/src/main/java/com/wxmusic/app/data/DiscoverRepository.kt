package com.wxmusic.app.data

import com.wxmusic.app.core.ArtistCard
import com.wxmusic.app.core.CollectionCard
import com.wxmusic.app.core.CollectionDetail
import com.wxmusic.app.core.DetailKind
import com.wxmusic.app.core.DiscoverTopic
import com.wxmusic.app.core.TopListGroup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * 发现页数据仓库（内存缓存 1 小时，避免重复消耗积分）：
 * - 榜单：topLists（按 酷我/网易云/咪咕 三源聚合）+ topListDetail（详情缓存 1h）
 * - 分类主题：歌单搜索（酷我 0.5 分/次，type=sheet）→ 歌单详情 sheetInfo
 * - 搜索分段：专辑/歌单（酷我，回退网易云）、歌手
 * - 专辑/歌单/歌手详情与歌手作品分页
 */
class DiscoverRepository(private val api: ApiClient, val ledger: PointLedger) {
    private data class CacheEntry(val value: Any, val expiry: Long)
    private val cache = ConcurrentHashMap<String, CacheEntry>()
    private val ttl = 3_600_000L
    private val detailTtl = 1_800_000L
    private fun get(key: String): Any? = cache[key]?.let { if (it.expiry > System.currentTimeMillis()) it.value else { cache.remove(key); null } }
    private fun put(key: String, value: Any, ttlMs: Long = ttl) { cache[key] = CacheEntry(value, System.currentTimeMillis() + ttlMs) }
    fun clearCache() = cache.clear()

    /** 捕获普通异常但继续抛出 CancellationException（避免协程取消被吞掉后继续执行） */
    private inline fun <T> apiSafe(block: () -> T): Result<T> = try { Result.success(block()) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { Result.failure(e) }

    /** 榜单分组（酷我为主；失败再试网易云/咪咕）；缓存 1h */
    suspend fun topLists(): List<TopListGroup> = withContext(Dispatchers.IO) {
        get("topLists")?.let { return@withContext it as List<TopListGroup> }
        var res: List<TopListGroup> = emptyList()
        for (src in listOf(com.wxmusic.app.core.Src.KUWO, com.wxmusic.app.core.Src.WANGYI, com.wxmusic.app.core.Src.MIGU)) {
            res = apiSafe { api.topLists(src) }.getOrDefault(emptyList())
            if (res.isNotEmpty()) break
        }
        if (res.isNotEmpty()) put("topLists", res)
        res
    }

    suspend fun topDetail(source: String, card: CollectionCard): CollectionDetail = withContext(Dispatchers.IO) {
        val key = "top|$source|${card.id}"
        get(key)?.let { return@withContext it as CollectionDetail }
        val d = api.topListDetail(source, card.id, card)
        if (d.songs.isNotEmpty()) put(key, d, detailTtl)
        d
    }

    /** 专辑/歌单搜索（先酷我 0.5 分，结果为空再网易云 1 分） */
    suspend fun searchCollections(keyword: String, type: String, page: Int = 1): List<CollectionCard> = withContext(Dispatchers.IO) {
        val key = "col|$type|$page|$keyword"
        get(key)?.let { return@withContext it as List<CollectionCard> }
        var res: List<CollectionCard> = emptyList()
        for (src in listOf(com.wxmusic.app.core.Src.KUWO, com.wxmusic.app.core.Src.WANGYI)) {
            ledger.addSearch(src)
            res = apiSafe { api.searchCollections(src, keyword, type, page) }.getOrDefault(emptyList())
            if (res.isNotEmpty()) break
        }
        if (res.isNotEmpty()) put(key, res)
        res
    }

    /** 歌手搜索 */
    suspend fun searchArtists(keyword: String, page: Int = 1): List<ArtistCard> = withContext(Dispatchers.IO) {
        val key = "artist|$page|$keyword"
        get(key)?.let { return@withContext it as List<ArtistCard> }
        var res: List<ArtistCard> = emptyList()
        for (src in listOf(com.wxmusic.app.core.Src.KUWO, com.wxmusic.app.core.Src.WANGYI)) {
            ledger.addSearch(src)
            res = apiSafe { api.searchArtists(src, keyword, page) }.getOrDefault(emptyList())
            if (res.isNotEmpty()) break
        }
        if (res.isNotEmpty()) put(key, res)
        res
    }

    /** 分类主题 → 歌单列表（取第一个关键词；无结果试第二个） */
    suspend fun topicSheets(topic: DiscoverTopic): List<CollectionCard> = withContext(Dispatchers.IO) {
        val key = "topic|${topic.key}"
        get(key)?.let { return@withContext it as List<CollectionCard> }
        var res: List<CollectionCard> = emptyList()
        for (kw in topic.keywords) {
            res = apiSafe { api.searchCollections(com.wxmusic.app.core.Src.KUWO, kw, topic.type, 1) }.getOrDefault(emptyList())
                .filter { it.title.isNotBlank() && it.worksNum >= 0 }
            if (res.isNotEmpty()) break
        }
        if (res.isNotEmpty()) put(key, res, ttlUntilMidnight())
        res
    }

    /** 到当天 24:00 的毫秒数（分类结果按天缓存） */
    private fun ttlUntilMidnight(): Long {
        val c = java.util.Calendar.getInstance()
        val now = c.timeInMillis
        c.set(java.util.Calendar.HOUR_OF_DAY, 24); c.set(java.util.Calendar.MINUTE, 0); c.set(java.util.Calendar.SECOND, 0); c.set(java.util.Calendar.MILLISECOND, 0)
        return (c.timeInMillis - now).coerceAtLeast(60_000L)
    }

    /** 专辑 / 歌单 / 榜单 详情（缓存 30 分钟） */
    suspend fun detail(kind: DetailKind, source: String, card: CollectionCard, page: Int = 1): CollectionDetail = withContext(Dispatchers.IO) {
        val key = "detail|${kind.name}|$source|${card.id}|$page"
        get(key)?.let { return@withContext it as CollectionDetail }
        val d = api.collectionDetail(source, kind, card.id, card, page)
        if (d.songs.isNotEmpty()) put(key, d, detailTtl)
        d
    }

    /** 歌单/专辑搜索后进入详情：kuwo 的搜索结果是 酷我；wangyi 专辑等用各自来源 */
    suspend fun artistWorks(artist: ArtistCard, page: Int): CollectionDetail = withContext(Dispatchers.IO) {
        val key = "works|${artist.source}|${artist.id}|$page"
        get(key)?.let { return@withContext it as CollectionDetail }
        val card = CollectionCard(id = artist.id, title = artist.name, artist = "歌手", artwork = artist.avatar, worksNum = artist.worksNum, source = artist.source)
        val d = api.collectionDetail(artist.source, DetailKind.ARTIST, artist.id, card, page)
        if (d.songs.isNotEmpty()) put(key, d, detailTtl)
        d
    }
}
