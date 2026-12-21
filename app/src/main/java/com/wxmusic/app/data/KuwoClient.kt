package com.wxmusic.app.data

import com.wxmusic.app.core.ApiCodec
import com.wxmusic.app.core.ApiException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** 酷我加密音质（臻品母带 / 全景声 .mflac）的取链结果 */
data class KuwoEncryptedLink(
    val url: String,
    val ekey: String,
    val format: String,   // mflac / mgg / mp3 ...
    val quality: String   // master / atmos_plus / atmos / ...
)

/**
 * 酷我旧版取链接口（手机直连 nmobi.kuwo.cn，不经过万象、不耗万象积分）：
 * 万象 API 的 musicSource?quality=master 只返回加密 .mflac 的 url，没有解密所需的 ekey；
 * 该接口同样的音质档位会额外返回 ekey（DES 加密的 QMC rawKey），配合 QmcCrypto 即可实时解密出真·臻品母带 FLAC。
 * 支持档位（br 参数）：20900kmflac=臻品母带、20201kmflac=全景声 2.0、20501kmflac=全景声 5.1。
 * 接口失败时调用方回退到万象 API 的 flac（明文）。纯协议自实现（参考 bai music 与开源 qmc 文档）。
 */
class KuwoClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).callTimeout(12, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true).build()
) {
    companion object {
        const val MOBI = "http://nmobi.kuwo.cn/mobi.s"
        const val SOURCE = "kwplayerhd_ar_6.6.6.6_tianbao_T1A_qirui.apk"
        const val UA = "okhttp/4.9.0"

        /** 音质 key → 酷我 br 参数（仅加密高档位） */
        fun brFor(quality: String): String? = when (quality.lowercase()) {
            "master" -> "20900kmflac"
            "atmos" -> "20201kmflac"
            "atmos_plus" -> "20501kmflac"
            else -> null
        }

        /** 所在音质档位需要加密 ekey 才能解密 */
        fun needsEkey(quality: String): Boolean = brFor(quality) != null
    }

    /** 取加密高档位链接：返回 url + ekey；无该档位/无 ekey 时返回 null（调用方降级） */
    suspend fun encryptedLink(rid: String, quality: String): KuwoEncryptedLink? = withContext(Dispatchers.IO) {
        val br = brFor(quality) ?: return@withContext null
        val url = "$MOBI?f=web&user=0&source=${encodeParam(SOURCE)}&type=convert_url_with_sign&rid=${encodeParam(rid)}&br=$br"
        val body = try {
            val req = Request.Builder().url(url).header("User-Agent", UA).header("Accept", "application/json").get().build()
            client.newCall(req).execute().use { r ->
                if (!r.isSuccessful) return@withContext null
                r.body?.string() ?: ""
            }
        } catch (e: IOException) {
            return@withContext null
        }
        val json = try { ApiCodec.json.parseToJsonElement(body) as? JsonObject } catch (_: Exception) { null } ?: return@withContext null
        val data = json["data"] as? JsonObject ?: return@withContext null
        val u = data["url"]?.let { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
        val ekey = data["ekey"]?.let { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
        val format = data["format"]?.let { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
        if (u.isBlank() || ekey.isBlank()) return@withContext null
        KuwoEncryptedLink(url = u, ekey = ekey, format = format, quality = quality.lowercase())
    }

    private fun encodeParam(s: String): String = com.wxmusic.app.core.UrlCodec.encode(s)
}

/** 带内存缓存的 ekey 仓库：同一首歌同一档位 ekey 在有效期内复用（酷我那取链接口免费、无需缓存过期策略，仅做短缓存避免重复请求） */
class KuwoLinkCache(private val client: KuwoClient) {
    private data class Entry(val link: KuwoEncryptedLink, val expiry: Long)
    private val map = object : LinkedHashMap<String, Entry>(16, 0.75f, true) {}
    private val lock = Any()

    suspend fun get(rid: String, quality: String): KuwoEncryptedLink? {
        val key = "$rid|${quality.lowercase()}"
        synchronized(lock) {
            map[key]?.let { if (it.expiry > System.currentTimeMillis()) return it.link else map.remove(key) }
        }
        val link = client.encryptedLink(rid, quality) ?: return null
        synchronized(lock) {
            map[key] = Entry(link, System.currentTimeMillis() + 200_000L)
            while (map.size > 40) { val it = map.entries.iterator(); if (it.hasNext()) { it.next(); it.remove() } else break }
        }
        return link
    }

    fun clear() = synchronized(lock) { map.clear() }
}
