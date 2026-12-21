package com.wxmusic.app.data

import com.wxmusic.app.core.ApiCodec
import com.wxmusic.app.core.ApiException
import com.wxmusic.app.core.Quality
import com.wxmusic.app.core.ResolvedUrl
import com.wxmusic.app.core.Song
import com.wxmusic.app.core.SourceResponse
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
     * 解析播放地址：按 偏好音质 → flac → 320k → 128k 依次降级重试。
     * 每个音质失败（url 为空 / 抛错）都会尝试下一个；鉴权类错误立即抛出不再重试。
     */
    suspend fun resolve(source: String, id: String, preferredQuality: String): ResolvedUrl = withContext(Dispatchers.IO) {
        var lastErr: ApiException? = null
        for (q in Quality.order(preferredQuality)) {
            try {
                val obj = getJson(source, listOf("action" to "musicSource", "id" to id, "quality" to q))
                val sr: SourceResponse = ApiCodec.parseSource(obj, q)
                if (sr.url.isBlank()) {
                    lastErr = ApiException(null, sr.error.ifBlank { "该音质暂无可用地址" })
                    continue
                }
                return@withContext ResolvedUrl(url = sr.url, quality = sr.quality, type = sr.type, size = sr.size, bitrate = sr.bitrate, ext = sr.filename.takeIf { it.isNotBlank() } ?: "")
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

    // ------------------------------------------------------------------ lyric

    suspend fun lyric(source: String, id: String): String = withContext(Dispatchers.IO) {
        val obj = getJson(source, listOf("action" to "lyric", "id" to id))
        ApiCodec.parseLyric(obj)
    }
}
