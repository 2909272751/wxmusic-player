package com.wxmusic.app.data

import com.wxmusic.app.core.ApiCodec
import com.wxmusic.app.core.ApiException
import com.wxmusic.app.core.Quality
import com.wxmusic.app.core.ResolvedUrl
import com.wxmusic.app.core.Song
import com.wxmusic.app.core.SourceResponse
import com.wxmusic.app.core.Text
import com.wxmusic.app.core.UrlCodec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/**
 * 万象数据 API 客户端（纯客户端直连 https://api.vsaa.cn，不经过任何自建服务器）。
 * 接口：GET /api/music/{ep}/index.php?key=KEY&action=...
 */
class ApiClient(private val baseUrl: String = DEFAULT_BASE) {

    companion object {
        const val DEFAULT_BASE = "https://api.vsaa.cn/api/music/"
        const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36"
    }

    @Volatile var apiKey: String = ""

    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(16, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private fun url(ep: String, params: List<Pair<String, String>>): String {
        val sb = StringBuilder(baseUrl)
        if (!sb.endsWith("/")) sb.append('/')
        sb.append(ep).append("/index.php?key=").append(UrlCodec.encode(apiKey.trim()))
        for ((k, v) in params) sb.append('&').append(k).append('=').append(UrlCodec.encode(v))
        return sb.toString()
    }

    private fun friendlyIO(e: Throwable): ApiException {
        val m = when (e) {
            is UnknownHostException -> "网络不可用：无法连接服务器，请检查网络后重试"
            is SocketTimeoutException -> "请求超时：服务器响应较慢，请稍后重试"
            is ConnectException -> "连接失败：无法连接万象数据服务器，请检查网络"
            is IOException -> "网络异常：${e.message ?: e.javaClass.simpleName}"
            else -> "请求失败：${e.message ?: e.javaClass.simpleName}"
        }
        return ApiException(null, m, false, false, true, e)
    }

    private fun getJson(ep: String, params: List<Pair<String, String>>): JsonObject {
        if (apiKey.isBlank()) throw ApiException(11002, "尚未填写万象数据 API Key，请到「设置」中填写", isAuth = true, retryable = false)
        val req = Request.Builder().url(url(ep, params)).header("User-Agent", UA).header("Accept", "application/json").get().build()
        val body: String
        try {
            http.newCall(req).execute().use { r ->
                body = r.body?.string() ?: ""
                if (!r.isSuccessful) {
                    val parsed = runCatching { ApiCodec.parseObject(body) }.getOrNull()
                    val msg = parsed?.get("msg")?.let { ApiCodec.run { it.primitiveStr() } }
                    val errcode = parsed?.get("errcode")?.let { ApiCodec.run { it.primitiveInt() } }
                    throw ApiException(errcode ?: r.code, msg?.takeIf { it.isNotBlank() } ?: "服务器返回 HTTP ${r.code}", isAuth = r.code == 401 || r.code == 403)
                }
            }
        } catch (e: ApiException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: InterruptedException) {
            throw e
        } catch (e: Exception) {
            throw friendlyIO(e)
        }
        return ApiCodec.checkError(ApiCodec.parseObject(body))
    }

    // ------------------------------------------------------------------ search

    /** 搜索一个平台的一页结果 */
    suspend fun search(source: String, keyword: String, page: Int = 1): List<Song> = withContext(Dispatchers.IO) {
        val obj = getJson(source, listOf("action" to "search", "keyword" to keyword, "page" to page.toString()))
        ApiCodec.parseSearch(source, obj)
    }

    // ---------------------------------------------------------------- resolve

    /**
     * 解析播放地址（万象 API）：
     * - 按「偏好音质 → 降级链」依次请求；只对声明存在该音质的歌尝试高档位（可用音质为空时按全链）
     * - 酷我 臻品母带(master)：万象返回的是加密 .mflac（无 ekey）；改由酷我旧接口拿 url + ekey（不走万象、不耗积分），
     *   两者都有才返回 encryption=qmc；拿不到 ekey 则降级到 FLAC（明文）。
     * - 回应里的 quality 不可信：拿首个 URL 的字节（Range 0-2047）按文件魔数嗅探真实格式，并据此校正实际音质
     *   （例如咪咕/网易云声称 hires/master 实为 mp3/flac，自动纠正，不误导用户）。
     * - 结果附带 requestedQuality / note，供 UI 在发生降级时提示。
     */
    suspend fun resolve(source: String, id: String, preferredQuality: String, availableQualities: List<String> = emptyList(), kuwoLinks: KuwoLinkCache? = null): ResolvedUrl = withContext(Dispatchers.IO) {
        var lastErr: ApiException? = null
        val requested = preferredQuality.lowercase()
        val chain = planChain(source, preferredQuality, availableQualities)
        var encryptFallbackNote: String? = null
        for (q in chain) {
            try {
                if (source == com.wxmusic.app.core.Src.KUWO && q == Quality.MASTER) {
                    // 酷我 臻品母带：旧接口（免费、直连）返回加密 url + ekey
                    val link = kuwoLinks?.get(id, Quality.MASTER)
                    if (link != null) {
                        val size = probeSize(link.url)
                        return@withContext ResolvedUrl(
                            url = link.url, quality = Quality.MASTER, type = "mflac", size = size, ext = "mflac",
                            encryption = "qmc", ekey = link.ekey, requestedQuality = requested, realFormat = "qmc-flac",
                            note = "臻品母带（QMC 加密，已实时解密为 FLAC 播放）"
                        )
                    }
                    encryptFallbackNote = "未取到母带解密密钥（酷我接口暂时不可用），已自动降级"
                    // 降级继续走 flac
                }
                // 部分音质需要额外参数（万象 API 中 kuwo atmos/atmos_plus 也只能返回加密文件）
                if (source == com.wxmusic.app.core.Src.KUWO && (q == "atmos" || q == "atmos_plus")) {
                    val link = kuwoLinks?.get(id, q)
                    if (link != null) {
                        val size = probeSize(link.url)
                        return@withContext ResolvedUrl(
                            url = link.url, quality = q, type = "mflac", size = size, ext = "mflac",
                            encryption = "qmc", ekey = link.ekey, requestedQuality = requested, realFormat = "qmc-flac",
                            note = "全景声（QMC 加密，已实时解密为 FLAC 播放）"
                        )
                    }
                    continue
                }
                val obj = getJson(source, listOf("action" to "musicSource", "id" to id, "quality" to q))
                val sr: SourceResponse = ApiCodec.parseSource(obj, q)
                if (sr.url.isBlank()) {
                    lastErr = ApiException(null, sr.error.ifBlank { "该音质暂无可用地址" })
                    continue
                }
                // 嗅探真实格式
                val head = probeHead(sr.url)
                var realFmt = if (head != null) ApiCodec.sniffFormat(head) else ""
                var quality = sr.quality.ifBlank { q }
                var errType = sr.type.ifBlank { sr.qualityRaw }
                var ext = Text.guessExt(sr.filename.ifBlank { sr.url }, if (errType.isNotBlank()) errType else sr.qualityRaw, quality)
                // 万象 API 的 kuwo master 兜底（没有 ekey 时无法解密，直接跳过不返回 .mflac 给播放器）
                val looksQmc = head != null && realFmt == "" && (ext == "mflac" || ext == "mgg" || sr.url.substringBefore('?').endsWith(".mflac", true) || sr.url.substringBefore('?').endsWith(".mgg", true) || quality == Quality.MASTER)
                if (looksQmc) {
                    lastErr = ApiException(null, "该音质为加密格式且缺少解密密钥")
                    continue
                }
                if (realFmt.isNotBlank()) {
                    val corrected = ApiCodec.correctQuality(quality, realFmt, sr.size)
                    val ext2 = ApiCodec.extOfFormat(realFmt)
                    // 声称 hi-res/master 实为 flac：显示 FLAC（除非确为 master 容器）
                    if (quality != corrected) {
                        quality = corrected
                        if (ext2.isNotBlank()) ext = ext2
                        errType = realFmt
                    } else if (ext2.isNotBlank() && quality != Quality.MASTER) {
                        // 扩展名与实际一致化（例如 wangyi hires 返回 .flac）
                        ext = ext2
                    }
                }
                val note = when {
                    encryptFallbackNote != null -> encryptFallbackNote
                    quality != requested && QualityRole.isDowngrade(requested, quality) -> "当前来源不提供 ${Quality.badge(requested)}（或需会员），已自动降级为 ${Quality.badge(quality)}"
                    else -> ""
                }
                var size = sr.size
                if (size <= 0L && quality == Quality.MASTER) size = 0L
                return@withContext ResolvedUrl(
                    url = sr.url, quality = quality, type = errType, size = size, bitrate = sr.bitrate, ext = ext,
                    requestedQuality = requested, realFormat = realFmt.ifBlank { quality }, note = note
                )
            } catch (e: ApiException) {
                lastErr = e
                if (e.isAuth) throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastErr = friendlyIO(e)
            }
        }
        throw lastErr ?: ApiException(null, "无法获取播放地址")
    }

    /** 实际请求顺序：偏好音质对应的降级链 ∩ 该歌声明的可用音质（避免白花积分）；声明为空时按偏好链 */
    private fun planChain(source: String, preferred: String, available: List<String>): List<String> {
        val order = Quality.wxOrder(preferred)
        if (available.isEmpty()) return order
        val eff = com.wxmusic.app.core.QualityPlan.effectiveAvailable(source, available)
        if (eff.isEmpty()) return order.filter { it != Quality.MASTER }.ifEmpty { order }
        val avail = eff.toSet()
        val filtered = order.filter { q ->
            when (q) {
                Quality.MASTER -> "master" in avail
                Quality.ATMOS -> avail.any { it == "atmos" || it == "atmos_plus" }
                Quality.FLAC -> avail.any { it == "flac" || it == "hires" }
                Quality.K320 -> "320k" in avail || "192k" in avail
                Quality.K128 -> "128k" in avail || "96k" in avail
                else -> q in avail
            }
        }
        return filtered.ifEmpty { order.filter { it != Quality.MASTER && it != Quality.ATMOS } }
    }

    /** 读取文件前 2048 字节用于魔数判断（只花极小流量）；失败返回 null */
    private fun probeHead(url: String): ByteArray? {
        try {
            val req = Request.Builder().url(url).header("User-Agent", UA).header("Range", "bytes=0-2047").build()
            http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) return null
                val body = r.body ?: return null
                val buf = ByteArray(2048)
                var n = 0
                val ins = body.byteStream()
                while (n < buf.size) {
                    val k = ins.read(buf, n, buf.size - n)
                    if (k < 0) break
                    n += k
                }
                return if (n > 0) buf.copyOf(n) else null
            }
        } catch (e: Exception) {
            return null
        }
    }

    private fun probeSize(url: String): Long {
        try {
            val req = Request.Builder().url(url).header("User-Agent", UA).header("Range", "bytes=0-0").build()
            http.newCall(req).execute().use { r ->
                val cr = r.header("Content-Range")
                if (cr != null) {
                    val total = cr.substringAfterLast('/').toLongOrNull()
                    if (total != null && total > 0) return total
                }
                return r.header("Content-Length")?.toLongOrNull() ?: 0L
            }
        } catch (e: Exception) {
            return 0L
        }
    }

    // ------------------------------------------------------------------ lyric

    suspend fun lyric(source: String, id: String): String = withContext(Dispatchers.IO) {
        val obj = getJson(source, listOf("action" to "lyric", "id" to id))
        ApiCodec.parseLyric(obj)
    }
}

/** 音质档位关系工具：判断是否降级、给出等级序 */
object QualityRole {
    private fun rank(q: String): Int = when (q.lowercase()) {
        "master" -> 6; "atmos_plus", "atmos" -> 5; "flac", "hires" -> 4; "ogg640" -> 3; "320k", "192k" -> 2; "m4a", "mp3" -> 1; "128k", "96k", "ogg" -> 0; else -> 1
    }

    /** requested 相对 resolved 是否属于降级（resolved 低于 requested） */
    fun isDowngrade(requested: String, resolved: String): Boolean = rank(resolved) < rank(requested)
}
