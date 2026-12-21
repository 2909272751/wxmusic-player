package com.wxmusic.app.data

import com.wxmusic.app.core.RecommendLogic
import com.wxmusic.app.core.SearchLogic
import com.wxmusic.app.core.Song
import com.wxmusic.app.core.Sources
import com.wxmusic.app.core.Src
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * 相似歌曲 / 智能续播推荐仓库：
 * - 以种子歌曲的「歌手名」为主关键词（万象单源搜索 1 次，选积分最低的酷我 0.5 分；失败再试网易云）
 * - 结果经 RecommendLogic.rank 评分：同歌手 +3、同专辑 +2、同语种 +2、已入库 +1，过滤变体/已在队列，同一歌手最多 2 首
 * - 结果按「种子 key」缓存当天（内存 + 内存里带日期），同一首歌重复请求不再消耗积分
 * - 若歌手名搜索没有可用结果（如冷门/外语名），退回用「歌名」搜一次
 */
class RecommendRepository(
    private val api: ApiClient,
    private val ledger: PointLedger,
    private val store: LibraryStore
) {
    private data class Entry(val list: List<Song>, val day: String)
    private val cache = ConcurrentHashMap<String, Entry>()
    private fun today(): String { val c = java.util.Calendar.getInstance(); return "${c.get(java.util.Calendar.YEAR)}-${c.get(java.util.Calendar.DAY_OF_YEAR)}" }

    /** 当天已缓存的相似推荐 */
    fun cached(seed: Song): List<Song>? = cache[seed.key + "|" + (seed.artist + seed.title).hashCode()]?.takeIf { it.day == today() }?.list

    fun clearCache() = cache.clear()

    /**
     * 取与 [seed] 相似的歌曲（最多 [limit] 首，不含种子自身与 [exclude] 里的歌）。
     * 成本：最多 1–2 次单源搜索（酷我 0.5 积分/次，优先；点歌解析本身不额外扣费）。
     */
    suspend fun similar(seed: Song, limit: Int = 8, exclude: List<Song> = emptyList()): List<Song> = withContext(Dispatchers.IO) {
        val ck = seed.key + "|" + (seed.artist + seed.title).hashCode()
        val hit = cache[ck]?.takeIf { it.day == today() }?.list
        val recorded = store.records.value.map { it.key }.toHashSet()
        val excludeKeys = exclude.map { it.key }.toHashSet()
        if (hit != null) return@withContext RecommendLogic.rank(seed, hit, excludeKeys, recorded, limit, jitterSeed = System.currentTimeMillis() / 60000)
        val queries = ArrayList<String>()
        val artistMain = seed.artist.split('/', '&', '、', ',').firstOrNull()?.trim().orEmpty()
        if (artistMain.length >= 2 && !artistMain.contains("未知")) queries += artistMain
        if (seed.title.isNotBlank()) queries += seed.title
        val pool = LinkedHashMap<String, Song>()
        for (q in queries) {
            val songs = searchCheapest(q)
            for (s in songs) pool.putIfAbsent(s.key, s)
            // 同歌手的候选够了就不再发第二次搜索（省积分）
            val sameArtist = pool.values.count { it.artist.contains(artistMain, ignoreCase = true) && artistMain.isNotEmpty() }
            if (sameArtist >= maxOf(limit, 6)) break
        }
        val ranked = RecommendLogic.rank(seed, pool.values.toList(), emptySet(), recorded, limit.coerceAtLeast(10), jitterSeed = 0L)
        if (ranked.isNotEmpty()) cache[ck] = Entry(ranked, today())
        RecommendLogic.rank(seed, ranked, excludeKeys, recorded, limit, jitterSeed = System.currentTimeMillis() / 60000)
    }

    /**
     * 基于听歌历史的「猜你喜欢」：取最近听过的若干种子（优先级：最近 1 首 > 更早；跳过未听完的降权），
     * 对每首取相似的少数几首（默认按种子缓存当天，不重复耗积分），合并去重后按种子权重交错排列。
     * 无历史 → 返回空（由调用方回退冷启动 discoverHot）。
     */
    suspend fun forYou(history: List<com.wxmusic.app.data.HistoryEntry>, limit: Int = 12): List<Song> = withContext(Dispatchers.IO) {
        val seeds = history.filter { !it.skipped || it.completed }.take(4).map { it.song }
        if (seeds.isEmpty()) return@withContext emptyList()
        val ck = "foryou|" + seeds.joinToString(",") { it.key }
        cache[ck]?.takeIf { it.day == today() }?.let { return@withContext it.list.take(limit) }
        val perSeed = ArrayList<List<Song>>()
        for ((i, seed) in seeds.withIndex()) {
            val r = runCatching { similarInternal(seed, history, limit = if (i == 0) 6 else 4) }.getOrDefault(emptyList())
            perSeed += r
            if (perSeed.sumOf { it.size } >= limit + 4) break
        }
        val out = ArrayList<Song>()
        val seen = HashSet<String>()
        var round = 0
        while (out.size < limit && round < 8) {
            var any = false
            for (list in perSeed) {
                val s = list.getOrNull(round) ?: continue
                if (seen.add(s.key)) { out += s; any = true }
                if (out.size >= limit) break
            }
            if (!any) break
            round++
        }
        if (out.isNotEmpty()) cache[ck] = Entry(out, today())
        out
    }

    private suspend fun similarInternal(seed: Song, history: List<com.wxmusic.app.data.HistoryEntry>, limit: Int): List<Song> {
        val ck = "seed|" + seed.key + "|" + (seed.artist + seed.title).hashCode()
        val recorded = store.records.value.map { it.key }.toHashSet()
        val excludeKeys = history.map { it.song.key }.toHashSet()
        val hit = cache[ck]?.takeIf { it.day == today() }?.list
        if (hit != null) return RecommendLogic.rank(seed, hit, excludeKeys, recorded, limit, jitterSeed = 0L)
        val pool = LinkedHashMap<String, Song>()
        val trusted = HashSet<String>()
        val artistMain = seed.artist.split('/', '&', '、', ',').firstOrNull()?.trim().orEmpty()
        if (artistMain.length >= 2 && !artistMain.contains("未知")) {
            for (s in searchCheapest(artistMain)) pool.putIfAbsent(s.key, s)
        }
        // 语种增强：种子为粤语/日语/韩语/英文歌手时，把对应「经典歌单」的前若干首也作为候选（歌单按天缓存，只在当天首次多花约 1 积分）
        val loc = RecommendLogic.localeOf(seed)
        val sheetKw = when (loc) { "cantonese" -> "粤语金曲"; "japanese" -> "日语 经典"; "korean" -> "韩语 热门"; "english" -> "英文经典"; else -> null }
        if (sheetKw != null) {
            for (s in localeSheetSongs(sheetKw)) { pool.putIfAbsent(s.key, s); trusted += s.key }
        }
        val ranked10 = RecommendLogic.rank(seed, pool.values.toList(), emptySet(), recorded, 16, jitterSeed = 0L, trustedKeys = trusted)
        if (ranked10.isNotEmpty()) cache[ck] = Entry(ranked10, today())
        return RecommendLogic.rank(seed, ranked10, excludeKeys, recorded, limit, jitterSeed = 0L, trustedKeys = trusted)
    }

    /** 语种经典歌单：酷我 type=sheet 搜第一个歌单（约 0.5 积分）→ sheetInfo 取歌（约 0.5 积分）；结果按天缓存，失败静默返回空 */
    private val localeSheets = ConcurrentHashMap<String, Pair<List<Song>, String>>()
    private suspend fun localeSheetSongs(keyword: String): List<Song> {
        localeSheets[keyword]?.takeIf { it.second == today() }?.let { return it.first }
        return try {
            ledger.addSearch(Src.KUWO)
            val sheets = api.searchCollections(Src.KUWO, keyword, com.wxmusic.app.core.SearchType.SHEET, 1)
            val best = sheets.firstOrNull { it.worksNum >= 20 || it.worksNum == 0 } ?: sheets.firstOrNull() ?: return emptyList()
            ledger.addSearch(Src.KUWO)
            val d = api.collectionDetail(Src.KUWO, com.wxmusic.app.core.DetailKind.SHEET, best.id, best, 1)
            val list = d.songs.take(80)
            if (list.isNotEmpty()) localeSheets[keyword] = list to today()
            list
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** 用积分最低的可用万象源搜索一次（酷我 0.5 → 咪咕 0.5 → 网易云 1.0）；QQ 账号已登录时也并发取 0 积分结果 */
    private suspend fun searchCheapest(keyword: String): List<Song> = coroutineScope {
        val order = listOf(Src.KUWO, Src.MIGU, Src.WANGYI)
        var result: List<Song> = emptyList()
        for (src in order) {
            try {
                ledger.addSearch(src)
                val list = api.search(src, keyword, 1)
                if (list.isNotEmpty()) { result = list; break }
            } catch (e: Exception) {
                // 换下一个来源
            }
        }
        result
    }

    /**
     * 没有听歌历史时的冷启动推荐：用「热门关键词」搜当前最省的 0.5 分源（酷我），按均衡去重取前 N 首。
     * 结果缓存当天，避免每次启动重复消耗积分。
     */
    suspend fun discoverHot(keywords: List<String> = DEFAULT_KEYWORDS, limit: Int = 12): List<Song> = withContext(Dispatchers.IO) {
        val ck = "hot|" + keywords.joinToString(",")
        cache[ck]?.takeIf { it.day == today() }?.let { return@withContext it.list.take(limit) }
        val pool = LinkedHashMap<String, Song>()
        for (kw in keywords.take(2)) {
            val songs = searchCheapest(kw)
            for (s in songs) pool.putIfAbsent(s.key, s)
            if (pool.size >= limit * 2) break
        }
        val list = SearchLogic.dedupe(pool.values.toList()).filter { !RecommendLogic.isVariant(it.title) }.take(limit)
        if (list.isNotEmpty()) cache[ck] = Entry(list, today())
        list
    }

    companion object {
        val DEFAULT_KEYWORDS = listOf("周杰伦 晴天", "林俊杰 江南", "陈奕迅 十年", "粤语金曲")
    }
}
