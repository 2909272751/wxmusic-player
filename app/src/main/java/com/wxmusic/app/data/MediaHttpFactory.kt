package com.wxmusic.app.data

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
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
 * - 边播边缓存（LRU，默认 512 MB；ExoPlayer CacheDataSource，缓存 key 即 URL）
 * - 允许跨协议重定向（http → https）
 */
@OptIn(UnstableApi::class)
class MediaHttpFactory(
    context: Context,
    private val client: OkHttpClient,
    private val ua: String,
    cacheRoot: File
) : DataSource.Factory {

    companion object {
        const val MAX_CACHE_BYTES = 512L * 1024 * 1024

        /** 按 CDN 域名决定 Referer；B站/网易云必须，其他返回 null（实测任意 UA 均可直连） */
        fun refererFor(url: String): String? = when {
            url.contains("bilivideo.com") || url.contains("bilibili.com") || url.contains("hdslb.com") -> "https://www.bilibili.com/"
            url.contains("music.126.net") || url.contains("126.net") -> "https://music.163.com/"
            url.contains("music.qq.com") || url.contains("y.qq.com") || url.contains("qqmusic.qq.com") -> "https://y.qq.com/"
            else -> null
        }

        @Volatile private var simpleCache: SimpleCache? = null

        @Synchronized
        fun cacheFor(root: File, maxBytes: Long = MAX_CACHE_BYTES): SimpleCache {
            simpleCache?.let { return it }
            val dir = File(root, "media_cache").apply { mkdirs() }
            val sc = SimpleCache(dir, LeastRecentlyUsedCacheEvictor(maxBytes))
            simpleCache = sc
            return sc
        }

        fun cachedBytes(root: File): Long = cacheFor(root).cacheSpace

        fun clearCache(root: File) {
            val sc = cacheFor(root)
            for (k in sc.keys.toList()) runCatching { sc.removeResource(k) }
        }

        internal fun withReferer(dataSpec: DataSpec): DataSpec {
            val ref = refererFor(dataSpec.uri.toString()) ?: return dataSpec
            return dataSpec.withRequestHeaders(Collections.singletonMap("Referer", ref))
        }
    }

    private val cache: Cache = cacheFor(cacheRoot)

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
        return CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(finalFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .createDataSource()
    }
}
