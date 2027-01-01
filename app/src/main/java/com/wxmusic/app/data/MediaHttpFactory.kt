package com.wxmusic.app.data

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.wxmusic.app.core.QmcCipher
import com.wxmusic.app.core.QmcCrypto
import okhttp3.Request
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import okhttp3.OkHttpClient
import java.io.File
import java.util.Collections

/**
 * 播放用数据源工厂：
 * - OkHttp（统一 UA；按 CDN 域名在 open 时给 DataSpec 注入 Referer：B站/网易云必须，其他来源不需要）
 * - 边播边缓存（LRU，256 MB；ExoPlayer CacheDataSource，缓存 key 即 URL）
 * - 允许跨协议重定向（http → https）
 */
@OptIn(UnstableApi::class)
class MediaHttpFactory(
    context: Context,
    private val client: OkHttpClient,
    private val ua: String,
    cacheRoot: File,
    /** v2.0.3：播放缓存上限（来自设置 maxCacheMb；只在 SimpleCache 首次创建时生效，修改设置后下次启动应用） */
    maxCacheBytes: Long = MAX_CACHE_BYTES
) : DataSource.Factory {

    companion object {
        // 边播边缓存上限 256 MB（原 512 MB：移动端省存储，LRU 自动淘汰最久未播的）
        const val MAX_CACHE_BYTES = 256L * 1024 * 1024

        /** 按 CDN 域名决定 Referer；B站/网易云必须，其他返回 null（实测任意 UA 均可直连） */
        fun refererFor(url: String): String? = MediaReferer.forUrl(url)

        @Volatile private var simpleCache: SimpleCache? = null
        @Volatile private var activeLimitBytes: Long = MAX_CACHE_BYTES

        /**
         * 取（或首次创建）播放缓存。容量只在**首次创建**时按设置生效；之后修改设置不热切换
         * （CacheDataSource 可能正在使用旧实例，强行释放有崩溃风险），设置页会提示「下次启动生效」。
         */
        @Synchronized
        fun cacheFor(root: File, maxBytes: Long = MAX_CACHE_BYTES): SimpleCache {
            simpleCache?.let { return it }
            val dir = File(root, "media_cache").apply { mkdirs() }
            val bytes = maxBytes.coerceIn(64L * 1024 * 1024, 4096L * 1024 * 1024)
            activeLimitBytes = bytes
            val sc = SimpleCache(dir, LeastRecentlyUsedCacheEvictor(bytes))
            simpleCache = sc
            return sc
        }

        /** 当前实际生效的上限（字节）——设置页用于显示「本次运行上限」 */
        fun activeLimitBytes(): Long = activeLimitBytes

        fun cachedBytes(root: File): Long = cacheFor(root).cacheSpace

        fun clearCache(root: File) {
            val sc = cacheFor(root)
            for (k in sc.keys.toList()) runCatching { sc.removeResource(k) }
        }

        internal fun withReferer(dataSpec: DataSpec): DataSpec {
            val ref = refererFor(dataSpec.uri.toString()) ?: return dataSpec
            return dataSpec.withRequestHeaders(Collections.singletonMap("Referer", ref))
        }

        /**
         * 加密播放地址编码进 MediaItem URI：原 CDN 地址作为 `u` 参数，ekey 作为 `e` 参数（以 okhttp 的编码）。
         * 这样 ExoPlayer 侧无需改动播放控制逻辑，QmcDataSource 在 open() 时从 URI 取回两者并实时解密。
         */
        const val QMC_SCHEME = "wxqmc"
        fun qmcUri(url: String, ekey: String): String =
            "$QMC_SCHEME://stream?u=" + com.wxmusic.app.core.UrlCodec.encode(url) + "&e=" + com.wxmusic.app.core.UrlCodec.encode(ekey)
        fun parseQmcUri(uri: android.net.Uri): Pair<String, String>? {
            if (uri.scheme != QMC_SCHEME) return null
            val u = uri.getQueryParameter("u") ?: return null
            val e = uri.getQueryParameter("e") ?: ""
            return u to e
        }
    }

    /**
     * QMC 加密音频（酷我 臻品母带 / 全景声 .mflac）边播边解密数据源：
     * - 每次 read() 从上游 CDN 按当前位置续读密文（OkHttp 流式，不整文件下载、不占内存），
     *   再按「本块在整个文件中的偏移」用 QmcCipher 原地解密后交给 ExoPlayer
     * - 拖进度条（seek）：ExoPlayer 带 position 重新 open()，上游按 Range 从新位置取流，QMC 是 1:1 异或流可任意偏移解密
     * - 若上游不支持 Range（返回 200 而我们请求了中间偏移），仍能正确处理：跳过前 offset 字节
     */
    @OptIn(UnstableApi::class)
    private class QmcDataSource(
        private val ok: OkHttpClient,
        private val ua: String,
        private val upstream: DataSource.Factory? // 可选：本地缓存/普通数据源；null 时直接 OkHttp
    ) : BaseDataSource(/* isNetwork = */ true) {
        private var call: okhttp3.Call? = null
        private var stream: java.io.InputStream? = null
        private var cipher: QmcCipher? = null
        private var uri: android.net.Uri? = null
        private var responseHeaders: Map<String, List<String>> = emptyMap()
        private var filePos = 0L
        private var bytesRemaining = C.LENGTH_UNSET.toLong()
        private var opened = false

        override fun open(dataSpec: DataSpec): Long {
            uri = dataSpec.uri
            val (realUrl, ekey) = parseQmcUri(dataSpec.uri) ?: throw java.io.IOException("无效的加密流地址")
            transferInitializing(dataSpec)
            cipher = QmcCrypto.cipherFromEkey(ekey)
            val start = dataSpec.position
            val rb = Request.Builder().url(realUrl).header("User-Agent", ua)
            refererFor(realUrl)?.let { rb.header("Referer", it) }
            if (start > 0 || dataSpec.length != C.LENGTH_UNSET.toLong()) rb.header("Range", "bytes=$start-")
            val c = ok.newCall(rb.build())
            call = c
            val resp = c.execute()
            val code = resp.code
            if (!resp.isSuccessful) {
                resp.close()
                throw androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException(code, "", null, responseHeaders, dataSpec, ByteArray(0))
            }
            responseHeaders = resp.headers.toMultimap()
            // v2.3.3：原先 stream 为可空字段、后面用 stream!!（若中间状态被重置会 NPE 崩溃播放线程）；
            // 现在取到本地非空 val，空响应时立即失败并带出明确 IOException。
            val ins = resp.body?.byteStream() ?: run {
                resp.close()
                throw java.io.IOException("空响应")
            }
            stream = ins
            var skip = 0L
            if (start > 0 && code == 200) {
                // 上游忽略了 Range：手动跳过
                skip = start
            }
            if (skip > 0) {
                var left = skip
                while (left > 0) {
                    val s = ins.skip(left)
                    if (s <= 0) { val b = ins.read(); if (b < 0) break; left-- } else left -= s
                }
            }
            filePos = start
            val cl = resp.body?.contentLength() ?: -1L
            bytesRemaining = when {
                code == 206 -> if (cl >= 0) cl else C.LENGTH_UNSET.toLong()
                cl >= 0 -> (cl - skip).coerceAtLeast(0)
                else -> C.LENGTH_UNSET.toLong()
            }
            if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
                bytesRemaining = if (bytesRemaining == C.LENGTH_UNSET.toLong()) dataSpec.length else minOf(bytesRemaining, dataSpec.length)
            }
            opened = true
            transferStarted(dataSpec)
            return bytesRemaining
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
            val want = if (bytesRemaining == C.LENGTH_UNSET.toLong()) length else minOf(length.toLong(), bytesRemaining).toInt()
            val n = stream?.read(buffer, offset, want) ?: return C.RESULT_END_OF_INPUT
            if (n < 0) return C.RESULT_END_OF_INPUT
            cipher?.decrypt(buffer, offset, n, filePos.toInt())
            filePos += n
            if (bytesRemaining != C.LENGTH_UNSET.toLong()) bytesRemaining -= n
            bytesTransferred(n)
            return n
        }

        override fun getUri(): android.net.Uri? = uri
        override fun getResponseHeaders(): Map<String, List<String>> = responseHeaders

        override fun close() {
            try { stream?.close() } catch (_: Exception) {}
            stream = null
            try { call?.cancel() } catch (_: Exception) {}
            call = null
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }

    private val cache: Cache = cacheFor(cacheRoot, maxCacheBytes)

    /** HttpDataSource 包装：open 前按 URL 给 DataSpec 注入 Referer 头 */
    private class RefererHttpDataSource(private val delegate: HttpDataSource) : HttpDataSource {
        override fun addTransferListener(transferListener: TransferListener) {
            delegate.addTransferListener(transferListener)
        }
        override fun open(dataSpec: DataSpec): Long {
            return delegate.open(withReferer(dataSpec))
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = delegate.read(buffer, offset, length)
        override fun getUri() = delegate.uri
        override fun getResponseCode(): Int = delegate.responseCode
        override fun getResponseHeaders(): Map<String, List<String>> = delegate.responseHeaders
        override fun close() = delegate.close()
        override fun setRequestProperty(name: String, value: String) = delegate.setRequestProperty(name, value)
        override fun clearRequestProperty(name: String) = delegate.clearRequestProperty(name)
        override fun clearAllRequestProperties() = delegate.clearAllRequestProperties()
    }

    /** DataSource 包装：open 前按 URL 给 DataSpec 注入 Referer 头 */
    private class RefererDataSource(private val delegate: DataSource) : DataSource {
        override fun addTransferListener(transferListener: TransferListener) = delegate.addTransferListener(transferListener)
        override fun open(dataSpec: DataSpec): Long = delegate.open(withReferer(dataSpec))
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = delegate.read(buffer, offset, length)
        override fun getUri() = delegate.uri
        override fun getResponseHeaders(): Map<String, List<String>> = delegate.responseHeaders
        override fun close() = delegate.close()
    }

    private val okFactory: HttpDataSource.Factory = object : HttpDataSource.Factory {
        private val base = OkHttpDataSource.Factory(client).setUserAgent(ua)
        override fun createDataSource(): HttpDataSource = RefererHttpDataSource(base.createDataSource())
        override fun setDefaultRequestProperties(defaultRequestProperties: Map<String, String>): HttpDataSource.Factory {
            base.setDefaultRequestProperties(defaultRequestProperties)
            return this
        }
    }

    private val defaultFactory: DataSource.Factory = DefaultDataSource.Factory(context, okFactory)

    private val finalFactory: DataSource.Factory = object : DataSource.Factory {
        override fun createDataSource(): DataSource = RefererDataSource(defaultFactory.createDataSource())
    }

    override fun createDataSource(): DataSource {
        val cached = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(finalFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .createDataSource()
        // 根据 MediaItem 的 URI scheme 在运行时路由：wxqmc:// → QMC 解密数据源；其余走原有（缓存 + 明文 HTTP）
        return RoutingDataSource(client, ua, cached)
    }

    /** 把 DataSource 创建延迟到 open() 时按 scheme 决定（ExoPlayer 每个 MediaItem 调一次 createDataSource，open 才能看到真实 URI） */
    private class RoutingDataSource(private val ok: OkHttpClient, private val ua: String, private val plain: DataSource) : DataSource {
        private var delegate: DataSource? = null
        private var listener: TransferListener? = null
        override fun addTransferListener(transferListener: TransferListener) {
            listener = transferListener
            plain.addTransferListener(transferListener)
        }
        override fun open(dataSpec: DataSpec): Long {
            val d = when {
                parseQmcUri(dataSpec.uri) != null -> QmcDataSource(ok, ua, null).also { listener?.let { l -> it.addTransferListener(l) } }
                else -> plain
            }
            delegate = d
            return d.open(dataSpec)
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = delegate?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT
        override fun getUri(): android.net.Uri? = delegate?.uri
        override fun getResponseHeaders(): Map<String, List<String>> = delegate?.responseHeaders ?: emptyMap()
        override fun close() {
            try { delegate?.close() } catch (_: Exception) {}
            delegate = null
        }
    }
}


/**
 * MediaItem.mediaId 编码：ExoPlayer/MediaSession 会把 mediaId 拼进 bundle key，
 * 含 '|' 等字符时部分系统版本/通知栏会出问题；这里做 URL 安全编码，解码后仍是 song.key。
 */
object MediaIds {
    fun encode(key: String): String = com.wxmusic.app.core.UrlCodec.encode(key)
    fun decode(id: String): String = runCatching { java.net.URLDecoder.decode(id, "UTF-8") }.getOrDefault(id)
}


/** CDN Referer 规则（纯 Kotlin，无 media3 依赖；播放数据源与探测共用） */
object MediaReferer {
    fun forUrl(url: String): String? = when {
        url.contains("bilivideo.com") || url.contains("bilibili.com") || url.contains("hdslb.com") -> "https://www.bilibili.com/"
        url.contains("music.126.net") || url.contains("126.net") -> "https://music.163.com/"
        url.contains("music.qq.com") || url.contains("y.qq.com") || url.contains("qqmusic.qq.com") -> "https://y.qq.com/"
        else -> null
    }
}
