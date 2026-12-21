package com.wxmusic.app.data

import com.wxmusic.app.core.CollectionCard
import com.wxmusic.app.core.DetailKind
import com.wxmusic.app.core.RecommendLogic
import com.wxmusic.app.core.SearchLogic
import com.wxmusic.app.core.SearchType
import com.wxmusic.app.core.Song
import com.wxmusic.app.core.Src
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * 相似歌曲 / 智能续播推荐仓库（v1.4.0）：
 * - 同歌手：以种子歌手名搜最便宜的源（酷我 0.5 积分）；同歌手候选直接合格，同一歌手最多 2 首
 * - 同语种歌单：种子为粤语/日语/韩语/英文歌手时，召回对应「经典歌单」前 80 首（可信候选，按天缓存）
 * - 其他歌手：只有同专辑 / 标题相关 / 已入库才合格（仅同语种不再放行）
 * - 热门兜底：候选不足时用热歌榜（topLists → topListDetail，1 小时缓存，约 0–0.5 积分）中同语种的歌补足，
 *   并标注来源（同歌手 / 同语种歌单 / 同专辑 / 热门 / 相似）
 * - 结果按「种子 key」缓存当天，同一首歌重复请求不再消耗积分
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

    /** 某个推荐缓存键当天是否已有结果（UI 据此显示「缓存命中 0 积分」） */
    fun peekCached(key: String): Boolean = cache[key]?.takeIf { it.day == today() } != null

    fun clearCache() = cache.clear()

    /**
     * 取与 [seed] 相似的歌曲（最多 [limit] 首，不含种子自身与 [exclude] 里的歌）；结果带 recSource 来源标注。
     * 成本：1–2 次单源搜索（酷我 0.5 积分/次）+ 可选语种歌单（按天缓存）+ 热歌榜兜底（1h 缓存）。
     */
    suspend fun similar(seed: Song, limit: Int = 8, exclude: List<Song> = emptyList()): List<Song> = withContext(Dispatchers.IO) {
        val ck = seed.key + "|" + (seed.artist + seed.title).hashCode()
        val hit = cache[ck]?.takeIf { it.day == today() }?.list
        val recorded = store.records.value.map { it.key }.toHashSet()
        val excludeKeys = exclude.map { it.key }.toHashSet()
        if (hit != null) return@withContext hit.filter { it.key !in excludeKeys }.take(limit)
        val artistMain = seed.artist.split('/', '&', '、', ',').firstOrNull()?.trim().orEmpty()
        val pool = LinkedHashMap<String, Song>()
        val trusted = HashSet<String>()
        val hot = HashSet<String>()
        // 1) 同歌手（歌手名搜索）；年代明确的种子追加一次「歌手 + 年代/经典」关键词限制，避免混入跨年代热歌
        if (artistMain.length >= 2 && !artistMain.contains("未知")) {
            val era = RecommendLogic.eraOf(seed)
            val eraKw = when (era) { "80s" -> "80年代"; "90s" -> "90年代"; "70s" -> "70年代"; "classic" -> "经典"; else -> null }
            val q = if (eraKw != null) "$artistMain $eraKw" else artistMain
            val first = searchCheapest(q)
            val base = if (first.isNotEmpty()) first else searchCheapest(artistMain)
            for (s in base) pool.putIfAbsent(s.key, s)
        }
        // 2) 同语种经典歌单（可信候选）
        val sheetKw = localeSheetKeyword(seed)
        if (sheetKw != null) {
            for (s in localeSheetSongs(sheetKw)) { pool.putIfAbsent(s.key, s); trusted += s.key }
        }
        // 3) 热门榜兜底（同语种热门）
        for (s in hotSongs()) { if (pool.putIfAbsent(s.key, s) == null) hot += s.key }
        // 排名（只保留合格候选）；热门只占少量基础分，强相关仍排在前面
        val ranked10 = RecommendLogic.rank(seed, pool.values.toList(), emptySet(), recorded, maxOf(limit.coerceAtLeast(10), 16), jitterSeed = 0L, trustedKeys = trusted, hotKeys = hot)
            .map { it.copy(recSource = RecommendLogic.sourceOf(seed, it, trusted, hot)) }
        if (ranked10.isNotEmpty()) cache[ck] = Entry(ranked10, today())
        ranked10.filter { it.key !in excludeKeys }.take(limit)
    }

    /** 种子语种 → 经典歌单关键词 */
    fun localeSheetKeyword(seed: Song): String? = when (RecommendLogic.localeOf(seed)) {
        "cantonese" -> "粤语金曲"
        "japanese" -> "日语 经典"
        "korean" -> "韩语 热门"
        "english" -> "英文经典"
        else -> null
    }

    /**
     * 基于听歌历史的「猜你喜欢」：取最近听过的若干种子（优先级：最近 1 首 > 更早；跳过未听完的降权），
     * 对每首取相似的少数几首（默认按种子缓存当天，不重复耗积分），合并去重后按种子权重交错排列。
     * 无历史 → 返回空（由调用方回退冷启动 discoverHot）。
     */
    suspend fun forYou(history: List<HistoryEntry>, limit: Int = 12): List<Song> = withContext(Dispatchers.IO) {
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

    private suspend fun similarInternal(seed: Song, history: List<HistoryEntry>, limit: Int): List<Song> {
        val ck = "seed|" + seed.key + "|" + (seed.artist + seed.title).hashCode()
        val recorded = store.records.value.map { it.key }.toHashSet()
        val excludeKeys = history.map { it.song.key }.toHashSet()
        val hit = cache[ck]?.takeIf { it.day == today() }?.list
        if (hit != null) return hit.filter { it.key !in excludeKeys }.take(limit)
        val pool = LinkedHashMap<String, Song>()
        val trusted = HashSet<String>()
        val hot = HashSet<String>()
        val artistMain = seed.artist.split('/', '&', '、', ',').firstOrNull()?.trim().orEmpty()
        if (artistMain.length >= 2 && !artistMain.contains("未知")) {
            val era = RecommendLogic.eraOf(seed)
            val eraKw = when (era) { "80s" -> "80年代"; "90s" -> "90年代"; "70s" -> "70年代"; "classic" -> "经典"; else -> null }
            val q = if (eraKw != null) "$artistMain $eraKw" else artistMain
            val first = searchCheapest(q)
            val base = if (first.isNotEmpty()) first else searchCheapest(artistMain)
            for (s in base) pool.putIfAbsent(s.key, s)
        }
        // 语种增强：种子为粤语/日语/韩语/英文歌手时，把对应「经典歌单」的前若干首也作为候选（歌单按天缓存，只在当天首次多花约 1 积分）
        val sheetKw = localeSheetKeyword(seed)
        if (sheetKw != null) {
            for (s in localeSheetSongs(sheetKw)) { pool.putIfAbsent(s.key, s); trusted += s.key }
        }
        // 热门榜兜底（1h 缓存）：候选不足时补足同语种热门
        for (s in hotSongs()) { if (pool.putIfAbsent(s.key, s) == null) hot += s.key }
        val ranked10 = RecommendLogic.rank(seed, pool.values.toList(), emptySet(), recorded, 16, jitterSeed = 0L, trustedKeys = trusted, hotKeys = hot)
            .map { it.copy(recSource = RecommendLogic.sourceOf(seed, it, trusted, hot)) }
        if (ranked10.isNotEmpty()) cache[ck] = Entry(ranked10, today())
        return ranked10.filter { it.key !in excludeKeys }.take(limit)
    }

    /** 语种经典歌单：酷我 type=sheet 搜第一个歌单（约 0.5 积分）→ sheetInfo 取歌（约 0.5 积分）；结果按天缓存，失败静默返回空 */
    private val localeSheets = ConcurrentHashMap<String, Pair<List<Song>, String>>()
    private suspend fun localeSheetSongs(keyword: String): List<Song> {
        localeSheets[keyword]?.takeIf { it.second == today() }?.let { return it.first }
        return try {
            ledger.addSearch(Src.KUWO)
            val sheets = api.searchCollections(Src.KUWO, keyword, SearchType.SHEET, 1)
            val best = sheets.firstOrNull { it.worksNum >= 20 || it.worksNum == 0 } ?: sheets.firstOrNull() ?: return emptyList()
            ledger.addSearch(Src.KUWO)
            val d = api.collectionDetail(Src.KUWO, DetailKind.SHEET, best.id, best, 1)
            val list = d.songs.take(80)
            if (list.isNotEmpty()) localeSheets[keyword] = list to today()
            list
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** 热歌榜（兜底候选）：topLists → 找「热歌榜」（找不到取第一个榜单）→ topListDetail 前 60 首；缓存 1 小时（与发现页榜单同 TTL） */
    private val hotCache = ConcurrentHashMap<String, Pair<List<Song>, Long>>()
    suspend fun hotSongs(): List<Song> {
        hotCache["kuwo"]?.let { (list, exp) -> if (exp > System.currentTimeMillis()) return list }
        return try {
            val groups = api.topLists(Src.KUWO)
            val lists = groups.flatMap { it.lists }
            val card: CollectionCard = lists.firstOrNull { it.title.contains("热歌") } ?: lists.firstOrNull() ?: return emptyList()
            ledger.addSearch(Src.KUWO)
            val d = api.topListDetail(Src.KUWO, card.id, card)
            val list = d.songs.filter { it.title.isNotBlank() }.take(60)
            if (list.isNotEmpty()) hotCache["kuwo"] = list to (System.currentTimeMillis() + 3_600_000L)
            list
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** 用积分最低的可用万象源搜索一次（酷我 0.5 → 咪咕 0.5 → 网易云 1.0） */
    private suspend fun searchCheapest(keyword: String): List<Song> {
        val order = listOf(Src.KUWO, Src.MIGU, Src.WANGYI)
        for (src in order) {
            try {
                ledger.addSearch(src)
                val list = api.search(src, keyword, 1)
                if (list.isNotEmpty()) return list
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // 换下一个来源
            }
        }
        return emptyList()
    }

    /**
     * 没有听歌历史时的冷启动推荐：用「热门关键词」搜当前最省的 0.5 分源（酷我），按均衡去重取前 N 首；标注来源「热门」。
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
        val list = SearchLogic.dedupe(pool.values.toList()).filter { !RecommendLogic.isVariant(it.title) }.take(limit).map { it.copy(recSource = RecommendLogic.Source.HOT) }
        if (list.isNotEmpty()) cache[ck] = Entry(list, today())
        list
    }

    companion object {
        val DEFAULT_KEYWORDS = listOf("周杰伦 晴天", "林俊杰 江南", "陈奕迅 十年", "粤语金曲")
    }
}
