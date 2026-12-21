package com.wxmusic.app.data

import com.wxmusic.app.core.ApiException
import com.wxmusic.app.core.QqCodec
import com.wxmusic.app.core.QqQuality
import com.wxmusic.app.core.Quality
import com.wxmusic.app.core.QualityPlan
import com.wxmusic.app.core.ResolvedUrl
import com.wxmusic.app.core.SearchLogic
import com.wxmusic.app.core.Song
import com.wxmusic.app.core.Sources
import com.wxmusic.app.core.Src
import kotlinx.serialization.json.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * 搜索 / 解析 / 歌词 仓库：
 * - 自动搜索：并发 kuwo + wangyi + migu（各 1 次搜索调用），先到先显示（onPartial 回调），其余到达后合并重排
 * - 解析缓存：(source,id,quality) → 240 秒；同一首歌并发的解析请求合并为一次（避免重复扣费）
 * - 歌词缓存：1 小时（内存 + 磁盘）
 */
class SearchRepository(
    private val api: ApiClient,
    private val cacheDir: File,
    val ledger: PointLedger,
    /** 官方 QQ 音乐账号音源（直连腾讯，不走万象积分） */
    private val qq: QqClient? = null,
    private val qqAccount: QqAccount? = null,
    /** 酷我旧接口（直连 nmobi.kuwo.cn）：为 臻品母带 / 全景声 取加密 url + ekey（不走万象、不耗积分） */
    private val kuwo: KuwoLinkCache? = KuwoLinkCache(KuwoClient())
) {
    /** 由 WxApp 在 QqAccount 创建后回填（两者互相需要） */
    var qqAccountRef: QqAccount? = null
    private val qqAcc: QqAccount? get() = qqAccountRef ?: qqAccount
    /** QQ 搜索翻页游标：query → (页码 → next_page_start) */
    private val qqNextStart = HashMap<String, HashMap<Int, JsonObject>>()
    /** 最近一次 QQ 播放是否发生了降级（UI 据此 toast 提示） */
    @Volatile var lastQqDowngrade: String? = null
    companion object {
        const val URL_TTL_MS = 240_000L
        const val LYRIC_TTL_MS = 3_600_000L
        const val URL_CACHE_MAX = 160
    }

    // ------------------------------------------------------------ URL cache

    private data class CachedUrl(val r: ResolvedUrl, val expiry: Long)
    private val urlCache = object : LinkedHashMap<String, CachedUrl>(64, 0.75f, true) {}
    private val urlLock = Any()
    private val urlInFlight = ConcurrentHashMap<String, Deferred<ResolvedUrl>>()
    private val lyricInFlight = ConcurrentHashMap<String, Deferred<String>>()
    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun cacheKey(source: String, id: String, q: String) = "$source|$id|$q"

    /** 查找新鲜缓存：偏好音质对应降级顺序里任一音质在 240 秒内解析过都可用 */
    fun peekCachedUrl(source: String, id: String, preferred: String): ResolvedUrl? {
        val now = System.currentTimeMillis()
        val song = songCache["$source|$id"]
        val head = if (song != null && source != Src.QQ_ACCT) QualityPlan.plan(preferred, song.qualities, source).firstOrNull() else null
        synchronized(urlLock) {
            val prefKey = preferred.lowercase()
            val keys = (listOfNotNull(head) + Quality.wxOrder(preferred) + Quality.order(preferred)).distinct()
            for (q in keys) {
                val k = cacheKey(source, id, q)
                val c = urlCache[k] ?: continue
                if (c.expiry <= now) { urlCache.remove(k); continue }
                // 只接受「实际解析到的档位 ≥ 用户选择的档位」的缓存：缓存里旧的 flac 地址不能当成 hires/母带的命中，
                // 否则刚切到更高档位会直接拿回低档缓存（显示缓存命中但音质没变）。降级方向（偏好 flac 命中之前解析的 hires）允许。
                if (QualityRole.isDowngrade(prefKey, c.r.quality.lowercase())) continue
                return c.r.copy(fromCache = true)
            }
        }
        return null
    }

    private fun putCachedUrl(keyQuality: String, r: ResolvedUrl) {
        synchronized(urlLock) {
            urlCache[keyQuality] = CachedUrl(r.copy(fromCache = false), System.currentTimeMillis() + URL_TTL_MS)
            while (urlCache.size > URL_CACHE_MAX) {
                val it = urlCache.entries.iterator()
                if (it.hasNext()) { it.next(); it.remove() } else break
            }
        }
    }

    fun invalidateUrl(source: String, id: String) {
        synchronized(urlLock) {
            urlCache.keys.filter { it.startsWith("$source|$id|") }.forEach { urlCache.remove(it) }
        }
    }

    fun clearUrlCache() = synchronized(urlLock) { urlCache.clear() }
    fun urlCacheSize(): Int = synchronized(urlLock) { urlCache.size }

    /**
     * 解析播放地址（带缓存）：
     * 命中 240 秒内的缓存直接返回（0 积分）；否则调用 API 按 flac → 320k → 128k 降级。
     * force=true 时忽略缓存（播放失败 / 403 时重新解析一次）。
     */
    suspend fun resolve(source: String, id: String, preferredQuality: String, force: Boolean = false): ResolvedUrl {
        if (!force) {
            peekCachedUrl(source, id, preferredQuality)?.let { return it }
        } else {
            invalidateUrl(source, id)
        }
        // 请求键归一：用「实际请求链的第一个档位」（例如酷狗没有母带：偏好母带与 FLAC 实际都从 hires/flac 开始 → 共用一次请求与缓存）
        val song = songCache["$source|$id"]
        val effAvail = if (song != null && source != Src.QQ_ACCT) com.wxmusic.app.core.QualityPlan.effectiveAvailable(source, song.qualities) else emptyList()
        val chainHead = if (song != null && source != Src.QQ_ACCT) com.wxmusic.app.core.QualityPlan.plan(preferredQuality, song.qualities, source).firstOrNull() else preferredQuality.lowercase()
        val key = cacheKey(source, id, chainHead ?: preferredQuality.lowercase())
        val deferred = synchronized(urlInFlight) {
            urlInFlight[key] ?: repoScope.async {
                try {
                    val r = if (source == Src.QQ_ACCT) {
                        resolveQq(id, preferredQuality)
                    } else {
                        val avail = song?.qualities ?: emptyList()
                        api.resolve(source, id, preferredQuality, avail, kuwo).also { r ->
                            // 命中母带/全景声：记下真实格式 QMC 便于下载文件名
                            if (r.encryption == "qmc") lastEncryptedNote = r.note
                        }
                    }
                    putCachedUrl(key, r)
                    // 实际解析到的音质也登记一份（例如偏好 flac 但降级到 320k，后续偏好 320k 可直接命中）
                    putCachedUrl(cacheKey(source, id, r.quality), r)
                    if (source != Src.QQ_ACCT) ledger.addResolve(source, r.quality)
                    r
                } finally {
                    urlInFlight.remove(key)
                }
            }.also { urlInFlight[key] = it }
        }
        return deferred.await()
    }

    /** QQ 音乐曲目元数据缓存（mid → Song），用于取 media_mid 做 vkey 文件名拼接 */
    private val qqSongCache = ConcurrentHashMap<String, Song>()
    /** 所有来源的曲目元数据（song.key → Song）：解析时用于取「该歌声明可用的音质」，只对这些档位尝试，避免白花积分 */
    private val songCache = ConcurrentHashMap<String, Song>()
    @Volatile var lastEncryptedNote: String? = null
    fun rememberQqSong(song: Song) { songCache[song.key] = song; if (song.source == Src.QQ_ACCT) qqSongCache[song.id] = song }
    fun rememberSong(song: Song) { if (!song.isLocal) songCache[song.key] = song }
    /** 酷我旧接口（母带/全景声 ekey）受限原因：地区限制(407) 或熔断中 → 界面把对应档位置灰并显示原因 */
    fun kuwoRestriction(): String? = kuwo?.restrictedReason()?.let { _ -> if (kuwo.restrictionKind() == KuwoFail.REGION) "当前网络受限（请关代理）" else "暂不可用，已降级" }

    /**
     * QQ 音乐解析：一次 vkey 请求探测整条音质链（臻品母带 → 全景声 → Hi-Res → FLAC → OGG640 → 320K → 128K），
     * 取第一个有权限（purl 非空）的结果；未登录或权限不足自动降级并记录 lastQqDowngrade 供 UI 提示。
     */
    private suspend fun resolveQq(mid: String, preferredQuality: String): ResolvedUrl {
        val client = qq ?: throw ApiException(null, "QQ 音乐模块未初始化")
        val acc = qqAcc
        val cred = if (acc != null && acc.isLoggedIn) acc.ensureFresh() else null
        val cached = qqSongCache[mid]
        val mediaMid = cached?.mediaMid.orEmpty()
        // QQ 的母带(AI00)/全景声(Q000,Q001)/OGG640(O801) 实测返回加密容器且无 ekey：只探测明文档位 Hi-Res→FLAC→320K→128K
        val chain = QqQuality.plainChain(preferredQuality)
        val resp = client.getVkey(mid, mediaMid, chain, cred)
        val reqs = QqCodec.buildRequests(chain, mid, mediaMid)
        // QQ 的部分高档位直链是加密容器（.mflac/.mgg）且不返回 ekey：短期内无法解密，跳过这些加密项取第一个可播的明文项
        var picked = QqCodec.pickFirstPlayable(reqs, resp)
        if (picked != null) {
            val ext0 = picked.first.probe.ext
            if (ext0 == ".mflac" || ext0 == ".mgg") {
                val resp2 = resp // 同一次响应里换下一个非加密项
                for (r in reqs) {
                    if (r.probe.ext == ".mflac" || r.probe.ext == ".mgg") continue
                    val item = resp2.items.firstOrNull { it.filename.equals(r.filename, ignoreCase = true) } ?: continue
                    if (item.purl.isBlank()) continue
                    val sips = (resp2.dispatchSip + resp2.sip).filter { it.startsWith("http") }.distinct().ifEmpty { listOf(QqCodec.QQ_FALLBACK_SIP) }
                    val purl = item.purl.trimStart('/')
                    val u = if (purl.startsWith("http")) purl else sips.first().trimEnd('/') + "/" + purl
                    picked = r to u
                    break
                }
                if (picked != null && (picked.first.probe.ext == ".mflac" || picked.first.probe.ext == ".mgg")) {
                    // 只拿到加密档位（无 ekey 无法解密）：按用户声明的音质给简短原因
                    val want = preferredQuality.lowercase()
                    val why = when (want) {
                        QqQuality.MASTER -> "臻品母带在 QQ 音乐为加密格式且缺少解密密钥，暂不支持直接播放"
                        QqQuality.ATMOS -> "全景声在 QQ 音乐为加密格式且缺少解密密钥，暂不支持直接播放"
                        else -> "该档位在 QQ 音乐为加密格式且缺少解密密钥，暂不支持直接播放"
                    }
                    throw ApiException(null, "$why；请换 FLAC/320K/128K，或改用酷我来源", retryable = false)
                }
            }
        }
        lastQqDowngrade = null
        if (picked == null) {
            // 全部无权限：区分未登录 / 需要会员
            val anyResult = resp.items.map { it.result }.distinct()
            if (cred == null) {
                acc?.markExpired("QQ 音乐需要登录后才能播放：请到「设置 → QQ 音乐账号」扫码或粘贴 Cookie 登录")
                throw ApiException(null, "QQ 音乐未登录：请到「设置 → QQ 音乐账号」扫码登录（未登录只能搜索与入库）", isAuth = false, retryable = false)
            }
            val needVip = anyResult.any { it == 104003 }
            if (needVip) throw ApiException(null, "QQ 音乐无可播音质（账号权限不足或登录态已失效，请重新登录或换其他来源）", retryable = false)
            throw ApiException(null, "QQ 音乐获取播放地址失败（${QqCodec.resultText(anyResult.firstOrNull() ?: -1)}）")
        }
        val (req, url) = picked
        val key = req.probe.key
        val prefKey = when (preferredQuality.lowercase()) {
            QqQuality.MASTER, QqQuality.ATMOS -> QqQuality.HIRES
            QqQuality.HIRES -> QqQuality.HIRES; QqQuality.FLAC -> QqQuality.FLAC
            QqQuality.OGG640 -> QqQuality.OGG640; QqQuality.K320 -> QqQuality.K320; QqQuality.K128 -> QqQuality.K128; else -> QqQuality.FLAC
        }
        if (key != prefKey) {
            val asked = if (preferredQuality.equals("master", true)) "母带（QQ 下加密）" else if (preferredQuality.equals("atmos", true)) "全景声（QQ 下加密）" else QqQuality.label(prefKey)
            lastQqDowngrade = if (cred == null) "QQ 音乐未登录，已降级为 ${QqQuality.label(key)} 试听" else "当前账号无 $asked 权限，已自动降级为 ${QqQuality.label(key)}"
        }
        val size = cached?.qualityInfo?.firstOrNull { it.key == key }?.size ?: 0L
        val rawExt = req.probe.ext.trimStart('.')
        val encrypted = rawExt == "mflac" || rawExt == "mgg"
        val ext = if (encrypted) "flac" else rawExt   // 目前高解析直链若为加密容器，无 ekey 无法解密：标记 encryption 由上层拦截
        val type = when (rawExt) { "flac", "mflac" -> "flac"; "ogg", "mgg" -> "ogg"; "mp4", "mmp4" -> "m4a"; else -> "mp3" }
        return ResolvedUrl(url = url, quality = key, type = type, size = size, bitrate = cached?.qualityInfo?.firstOrNull { it.key == key }?.bitrate ?: 0, ext = ext, fromCache = false,
            encryption = if (encrypted) "qq-enc" else "", requestedQuality = preferredQuality.lowercase(), realFormat = type,
            note = lastQqDowngrade ?: "")
    }

    // ------------------------------------------------------------ lyric cache

    private val lyricMem = ConcurrentHashMap<String, Pair<String, Long>>()

    private fun lyricFile(source: String, id: String): File {
        val dir = File(cacheDir, "lyrics").apply { mkdirs() }
        return File(dir, (source + "_" + id).replace(Regex("[^A-Za-z0-9_.-]"), "_").take(120) + ".lrc")
    }

    private fun readLyricCache(source: String, id: String): String? {
        val now = System.currentTimeMillis()
        lyricMem["$source|$id"]?.let { (t, exp) -> if (exp > now) return t else lyricMem.remove("$source|$id") }
        val f = lyricFile(source, id)
        if (f.exists() && now - f.lastModified() < LYRIC_TTL_MS) {
            val t = runCatching { f.readText() }.getOrNull()
            if (t != null) {
                lyricMem["$source|$id"] = t to (f.lastModified() + LYRIC_TTL_MS)
                return t
            }
        }
        return null
    }

    fun clearLyricCache() {
        lyricMem.clear()
        File(cacheDir, "lyrics").listFiles()?.forEach { it.delete() }
    }

    fun lyricCacheSize(): Long = (File(cacheDir, "lyrics").listFiles()?.sumOf { it.length() } ?: 0L)

    /** 歌词（缓存 1 小时）；失败返回空串不抛错 */
    suspend fun lyric(source: String, id: String, force: Boolean = false): String {
        if (source.isBlank() || id.isBlank() || source == "local") return ""
        if (source == Src.QQ_ACCT && qq == null) return ""
        if (!force) readLyricCache(source, id)?.let { return it }
        val key = "$source|$id"
        val d = synchronized(lyricInFlight) {
            lyricInFlight[key] ?: repoScope.async {
                try {
                    val t = if (source == Src.QQ_ACCT) (qq?.lyric(id) ?: "") else api.lyric(source, id)
                    if (t.isNotBlank()) {
                        val now = System.currentTimeMillis()
                        lyricMem[key] = t to (now + LYRIC_TTL_MS)
                        runCatching { lyricFile(source, id).writeText(t) }
                    }
                    t
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ""
                } finally {
                    lyricInFlight.remove(key)
                }
            }.also { lyricInFlight[key] = it }
        }
        return d.await()
    }

    // ------------------------------------------------------------ search

    /** 自动搜索进度回调 */
    interface AutoSearchCallback {
        /** 任意一个源到达（或失败）时回调；songs 为当前已到达结果的合并排序；done 为已完成的源数量，total 为总源数；arrived 为成功返回的来源列表 */
        fun onPartial(songs: List<Song>, errors: Map<String, String>, done: Int, total: Int, arrived: List<String> = emptyList())
    }

    /**
     * 自动搜索：并发 3 源（kuwo/wangyi/migu），先到先显示，全部到达后合并重排（按 title|artist 去重 + 匹配度评分）。
     * 全部源都失败时抛出 ApiException（优先返回鉴权/维护类错误）。
     */
    suspend fun searchAuto(query: String, callback: AutoSearchCallback? = null, includeQq: Boolean = false): Pair<List<Song>, Map<String, String>> {
        ledger.addSearch(Sources.AUTO)
        val withQq = includeQq && qq != null
        val keys = if (withQq) Sources.AUTO_KEYS + Src.QQ_ACCT else Sources.AUTO_KEYS
        val errors = LinkedHashMap<String, String>()
        val lists = LinkedHashMap<String, List<Song>>()
        val arrived = LinkedHashSet<String>()
        val lock = Any()
        var done = 0
        var authError: ApiException? = null
        var firstError: ApiException? = null
        coroutineScope {
            keys.map { src ->
                async(Dispatchers.IO) {
                    try {
                        val items = if (src == Src.QQ_ACCT) searchQq(query, 1) else api.search(src, query, 1)
                        for (it in items) rememberSong(it)
                        synchronized(lock) {
                            lists[src] = items
                            arrived.add(src)
                            done++
                            callback?.onPartial(mergeNow(query, keys, lists), HashMap(errors), done, keys.size, arrived.toList())
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: ApiException) {
                        synchronized(lock) {
                            errors[src] = ApiCodecErr.describe(src, e)
                            if (e.isAuth && authError == null) authError = e
                            if (firstError == null) firstError = e
                            done++
                            callback?.onPartial(mergeNow(query, keys, lists), HashMap(errors), done, keys.size, arrived.toList())
                        }
                    } catch (e: Exception) {
                        synchronized(lock) {
                            errors[src] = Sources.label(src) + "：" + (e.message ?: "未知错误")
                            if (firstError == null) firstError = ApiException(null, e.message ?: "未知错误", false, false, true, e)
                            done++
                            callback?.onPartial(mergeNow(query, keys, lists), HashMap(errors), done, keys.size, arrived.toList())
                        }
                    }
                }
            }.awaitAll()
        }
        val merged = mergeNow(query, keys, lists)
        if (merged.isEmpty() && errors.size == keys.size) {
            throw authError ?: firstError ?: ApiException(null, "搜索失败：所有来源都不可用")
        }
        return merged to errors
    }

    /** QQ 音乐搜索（0 积分）；结果按相关度排序，并缓存 Song 供后续解析使用 media_mid。pageStart 为上一页返回的 next_page_start */
    suspend fun searchQq(query: String, page: Int = 1, pageStart: JsonObject? = null): List<Song> {
        val client = qq ?: return emptyList()
        val root = client.search(query, page, pageStart)
        val pg = QqCodec.parseSearch(root)
        if (page == 1) qqNextStart.remove(query) else qqNextStart[query]?.remove(page)
        pg.nextPageStart?.let { ns -> qqNextStart.getOrPut(query) { HashMap() }[page + 1] = ns }
        for (s in pg.songs) rememberSong(s)
        return SearchLogic.merge(query, listOf(Src.QQ_ACCT to pg.songs))
    }

    /** QQ 音乐翻到下一页（page ≥ 2） */
    suspend fun searchQqNext(query: String, page: Int): List<Song> {
        val start = qqNextStart[query]?.get(page)
        return searchQq(query, page, start)
    }

    /** QQ 账号音源是否可用（客户端已初始化；搜索本身无需登录） */
    fun hasQqSource(): Boolean = qq != null
    /** 当前是否已登录 QQ 音乐账号 */
    fun qqLoggedIn(): Boolean = qqAcc?.isLoggedIn == true

    private fun mergeNow(query: String, keys: List<String>, lists: Map<String, List<Song>>): List<Song> {
        val ordered = keys.mapNotNull { k -> lists[k]?.let { k to it } }
        return SearchLogic.merge(query, ordered)
    }

    /** 单源搜索（用户选源以节省积分：酷我/咪咕/JOOX/B站 0.5 积分，网易云/酷狗/汽水 1 积分；QQ 账号音源 0 积分） */
    suspend fun searchSingle(source: String, query: String): List<Song> {
        if (source == Src.QQ_ACCT) {
            val next = qqNextStart[query]?.get(1)
            return searchQq(query, 1, next)
        }
        ledger.addSearch(source)
        val items = api.search(source, query, 1)
        for (it in items) rememberSong(it)
        // 单源也按同样的相关度规则排序，保证与自动搜索口味一致（同分保持接口原顺序）
        return if (source in Sources.AUTO_KEYS) SearchLogic.merge(query, listOf(source to items)) else SearchLogic.dedupe(items)
    }
}

object ApiCodecErr {
    fun describe(src: String, e: ApiException): String {
        val tag = Sources.label(src)
        return "$tag：${e.msg}"
    }
}

/** 即刻可用的积分消耗账本（仅本机估算统计，帮助用户感知每次搜索/解析的成本） */
class PointLedger {
    private val _total = MutableStateFlow(0.0)
    val total: StateFlow<Double> = _total.asStateFlow()

    private val _last = MutableStateFlow<LedgerEntry?>(null)
    val last: StateFlow<LedgerEntry?> = _last.asStateFlow()

    private val _history = MutableStateFlow<List<LedgerEntry>>(emptyList())
    val history: StateFlow<List<LedgerEntry>> = _history.asStateFlow()

    private var saved = 0.0
    private val _savedPoints = MutableStateFlow(0.0)
    val savedPoints: StateFlow<Double> = _savedPoints.asStateFlow()

    data class LedgerEntry(val label: String, val points: Double, val time: Long)

    fun addSearch(source: String) {
        if (source == Src.QQ_ACCT) return   // QQ 账号音源直连腾讯，不消耗万象积分
        val p = if (source == Sources.AUTO) 1.5 else (Sources.def(source)?.points ?: 0.5)
        add("在线搜索 · ${Sources.label(source)}", p)
    }

    fun addResolve(source: String, quality: String) {
        if (source == Src.QQ_ACCT) return
        // 解析播放地址 0.5–1 积分/首：无损类按 1 积分，其他 0.5 积分估算
        val p = if (Quality.isLossless(quality)) 1.0 else 0.5
        add("解析播放地址 · ${Sources.label(source)}", p)
    }

    fun addSaved(points: Double) {
        synchronized(this) {
            saved += points
            _savedPoints.value = saved
        }
    }

    private fun add(label: String, p: Double) {
        val e = LedgerEntry(label, p, System.currentTimeMillis())
        synchronized(this) {
            _total.value = _total.value + p
            _last.value = e
            _history.value = (listOf(e) + _history.value).take(50)
        }
    }

    fun reset() {
        synchronized(this) {
            _total.value = 0.0
            _last.value = null
            _history.value = emptyList()
            saved = 0.0
            _savedPoints.value = 0.0
        }
    }
}
