package com.wxmusic.app.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * 万象数据 API 响应解析 / 归一（纯 Kotlin，无 Android 依赖，可在 JVM 单测中验证）。
 * 兼容各平台的字段差异：
 * - artist 可能是字符串、数组（字符串或 {name} 对象）、对象
 * - id 可能是数字或字符串
 * - qualities 可能是对象 {flac:{size,bitrate,level}}、数组、缺失/空（migu、bili 默认 flac/320k/128k）
 * - duration 可能为 null（酷狗）
 */
object ApiCodec {
    val json = Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false }
    private val QUALITY_KEYS = listOf("master", "hires", "flac", "atmos_plus", "atmos", "dolby", "320k", "192k", "128k", "96k")

    fun parseObject(body: String): JsonObject {
        val el: JsonElement = try {
            json.parseToJsonElement(body)
        } catch (e: Exception) {
            throw ApiException(null, "上游返回异常：${body.take(60)}", retryable = true, cause2 = e)
        }
        return el as? JsonObject ?: throw ApiException(null, "上游返回异常：不是 JSON 对象")
    }

    /** 统一错误处理：{code:0,msg:"...",errcode:11006} 形态。正常响应直接返回。 */
    fun checkError(obj: JsonObject): JsonObject {
        val hasPayload = obj["data"] != null || (obj["url"] != null && obj["url"]?.primitiveStr()?.isNotBlank() == true) || obj["rawLrc"] != null
        val code = obj["code"]?.primitiveInt()
        val errcode = obj["errcode"]?.primitiveInt()
        if (!hasPayload && errcode != null && errcode != 0) {
            val m = obj["msg"]?.primitiveStr()?.takeIf { it.isNotBlank() } ?: errText(errcode)
            throw ApiException(errcode, explain(errcode, m), isAuth = errcode == 11001 || errcode == 11002, isMaintaining = errcode == 11006, retryable = errcode !in listOf(11001, 11002, 11003))
        }
        if (!hasPayload && code == 0 && obj["msg"] != null && obj["url"] == null) {
            val m = obj["msg"]?.primitiveStr()?.takeIf { it.isNotBlank() } ?: "请求失败"
            throw ApiException(errcode ?: 0, explain(errcode, m), isAuth = errcode == 11001 || errcode == 11002, isMaintaining = errcode == 11006)
        }
        return obj
    }

    fun explain(errcode: Int?, msg: String): String = when (errcode) {
        11001, 11002 -> "$msg（请到「设置」检查 API Key）"
        else -> if (errcode != null && errcode != 0) "$msg（错误码 $errcode）" else msg
    }

    fun errText(errcode: Int): String = when (errcode) {
        11001, 11002 -> "API Key 无效或已过期"
        11006 -> "该接口维护中"
        else -> "接口返回错误 $errcode"
    }

    fun errCodeName(errcode: Int?): String = when (errcode) {
        11001 -> "Key 缺失"
        11002 -> "密钥错误"
        11006 -> "接口维护中"
        else -> if (errcode == null) "网络/解析错误" else "错误码 $errcode"
    }

    // ------------------------------------------------------------------ search

    /** 解析搜索结果列表 */
    fun parseSearch(source: String, obj: JsonObject): List<Song> {
        val arr = obj["data"] as? JsonArray ?: return emptyList()
        return arr.mapNotNull { normalizeItem(source, it) }
    }

    fun normalizeItem(src: String, el: JsonElement): Song? {
        val it = el as? JsonObject ?: return null
        val sid = firstNonBlank(
            it["id"]?.primitiveStr(), it["songmid"]?.primitiveStr(), it["mid"]?.primitiveStr(),
            it["hash"]?.primitiveStr(), it["bvid"]?.primitiveStr()
        )
        if (sid.isNullOrBlank()) return null
        val title = firstNonBlank(
            it["title"]?.primitiveStr(), it["name"]?.primitiveStr(), it["songname"]?.primitiveStr()
        )?.trim().orEmpty()
        if (title.isBlank()) return null
        val artist = artistToStr(it["artist"] ?: it["singer"] ?: it["singerList"] ?: it["author"]).ifBlank { "未知歌手" }
        val album = firstNonBlank(it["album"]?.primitiveStr(), it["albumName"]?.primitiveStr(), it["albumname"]?.primitiveStr()).orEmpty().trim()
        var dur = (it["duration"] ?: it["interval"])?.primitiveLong() ?: 0L
        if (dur < 0) dur = 0
        var artwork = firstNonBlank(
            it["artwork"]?.primitiveStr(), it["pic"]?.primitiveStr(), it["cover"]?.primitiveStr(),
            it["coverImg"]?.primitiveStr(), it["img"]?.primitiveStr()
        ).orEmpty()
        // 网易云封面是 http://p3.music.126.net，统一升级 https 避免明文/混合内容加载失败
        if (artwork.startsWith("http://") && artwork.contains("music.126.net")) artwork = "https://" + artwork.removePrefix("http://")
        val qualities = parseQualities(it["qualities"])
        val platform = it["platform"]?.primitiveStr().orEmpty()
        val fee = it["fee"]?.primitiveInt() ?: -1
        return Song(
            source = src, id = sid, title = title, artist = artist, album = album,
            duration = dur.toInt(), artwork = artwork, qualities = qualities.map { q -> q.key },
            qualityInfo = qualities, platform = platform, fee = fee
        )
    }

    fun artistToStr(el: JsonElement?): String = when (el) {
        is JsonPrimitive -> el.contentOrNull.orEmpty()
        is JsonArray -> el.mapNotNull { x ->
            when (x) {
                is JsonObject -> x["name"]?.primitiveStr()?.takeIf { it.isNotBlank() }
                    ?: x["singerName"]?.primitiveStr()?.takeIf { it.isNotBlank() }
                is JsonPrimitive -> x.contentOrNull
                else -> null
            }
        }.filter { it.isNotBlank() }.joinToString(" / ")
        is JsonObject -> el["name"]?.primitiveStr() ?: el["singerName"]?.primitiveStr() ?: ""
        else -> ""
    }

    /** qualities 归一：对象 / 数组 / 缺失 → List<QualityInfo>（缺失或为空时默认 flac/320k/128k） */
    fun parseQualities(el: JsonElement?): List<QualityInfo> {
        val out = ArrayList<QualityInfo>()
        when (el) {
            is JsonObject -> {
                for ((k, v) in el) {
                    val key = k.lowercase()
                    if (key !in QUALITY_KEYS) continue
                    val o = v as? JsonObject
                    val size = o?.get("size")?.primitiveLong() ?: (v as? JsonPrimitive)?.primitiveLong() ?: 0L
                    val br = o?.get("bitrate")?.primitiveInt() ?: 0
                    val lvl = o?.get("level")?.primitiveStr() ?: o?.get("qishuiQuality")?.primitiveStr().orEmpty()
                    out += QualityInfo(key, size, br, lvl)
                }
            }
            is JsonArray -> {
                for (v in el) {
                    val s = (v as? JsonPrimitive)?.contentOrNull?.lowercase() ?: continue
                    if (s.isNotBlank()) out += QualityInfo(s)
                }
            }
            else -> {}
        }
        if (out.isEmpty()) {
            return listOf(QualityInfo("flac"), QualityInfo("320k"), QualityInfo("128k"))
        }
        return Quality.sorted(out.map { it.key }).map { k -> out.first { it.key == k } }
    }

    // ---------------------------------------------------------------- resolve

    /**
     * 解析 musicSource 响应。
     * - 有 url → SourceResponse
     * - url 为空 / {url:"",error:"..."} → 返回带 error 的 SourceResponse（由调用方决定是否降级重试）
     */
    fun parseSource(obj: JsonObject, askedQuality: String): SourceResponse {
        val u = obj["url"]?.primitiveStr().orEmpty().trim()
        val err = obj["error"]?.primitiveStr().orEmpty()
        if (u.isBlank()) return SourceResponse(url = "", error = err.ifBlank { "该音质暂无可用地址" })
        val rawQual = obj["quality"]?.primitiveStr().orEmpty()
        val effQual = normalizeResolvedQuality(rawQual, askedQuality)
        val type = obj["type"]?.primitiveStr()?.takeIf { it.isNotBlank() } ?: obj["format"]?.primitiveStr().orEmpty()
        var size = obj["size"]?.primitiveLong() ?: 0L
        if (size <= 0L) size = obj["filesize"]?.primitiveLong() ?: 0L
        val bitrate = obj["bitrate"]?.primitiveInt() ?: 0
        val filename = obj["filename"]?.primitiveStr().orEmpty()
        val ext = Text.guessExt(filename.ifBlank { u }, if (type.isNotBlank()) type else rawQual, effQual)
        return SourceResponse(url = u, qualityRaw = rawQual, quality = effQual, type = type, size = size, bitrate = bitrate, filename = filename, error = err)
    }

    /**
     * 咪咕返回 quality:"SQ"、网易云可能返回 "hires"、汽水带 sourceQuality/format，统一映射到界面角标用的 key。
     */
    fun normalizeResolvedQuality(raw: String, asked: String): String {
        val r = raw.lowercase()
        return when {
            r.isBlank() -> asked
            r == "sq" || r == "lossless" || r == "flac" || r == "hires" || r == "master" || r == "jymaster" -> if (asked == "flac" || asked == "hires" || asked == "master") asked else "flac"
            r == "hq" || r == "exhigh" || r == "320k" || r == "highest" -> "320k"
            r == "standard" || r == "128k" || r == "medium" -> "128k"
            r in Quality.FALLBACK -> r
            else -> asked
        }
    }

    // ------------------------------------------------------------------ lyric

    fun parseLyric(obj: JsonObject): String {
        var text = firstString(obj, "rawLrc", "lyric", "lrc", "text", "raw")
        if (text.isBlank()) {
            when (val d = obj["data"]) {
                is JsonObject -> text = firstString(d, "lyric", "lrc", "rawLrc", "text")
                is JsonPrimitive -> text = d.contentOrNull.orEmpty()
                else -> {}
            }
        }
        return text
    }

    private fun firstString(o: JsonObject, vararg keys: String): String {
        for (k in keys) {
            val v = o[k]
            if (v is JsonPrimitive && v.isString) {
                val s = v.contentOrNull.orEmpty()
                if (s.isNotBlank()) return s
            }
        }
        return ""
    }

    // --------------------------------------------------------------- helpers

    fun JsonElement?.primitiveStr(): String? = when (this) {
        is JsonPrimitive -> contentOrNull
        null, is JsonNull -> null
        else -> null
    }

    fun JsonElement?.primitiveInt(): Int? = when (this) {
        is JsonPrimitive -> contentOrNull?.let { it.toDoubleOrNull()?.toInt() ?: it.toIntOrNull() }
        else -> null
    }

    fun JsonElement?.primitiveLong(): Long? = when (this) {
        is JsonPrimitive -> contentOrNull?.let { it.toDoubleOrNull()?.toLong() ?: it.toLongOrNull() }
        else -> null
    }

    fun firstNonBlank(vararg v: String?): String? = v.firstOrNull { !it.isNullOrBlank() }
}
