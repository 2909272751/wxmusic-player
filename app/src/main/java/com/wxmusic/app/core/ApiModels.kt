package com.wxmusic.app.core

/** 万象数据 API 错误（带 errcode / 用户可读文案） */
class ApiException(
    val errcode: Int? = null,
    val msg: String,
    val isAuth: Boolean = errcode == 11001 || errcode == 11002 || errcode == 401 || errcode == 403,
    val isMaintaining: Boolean = errcode == 11006,
    val retryable: Boolean = true,
    cause2: Throwable? = null
) : Exception(msg, cause2)

/** 解析出的播放地址 */
data class ResolvedUrl(
    val url: String,
    val quality: String,
    val type: String = "",
    val size: Long = 0L,
    val bitrate: Int = 0,
    val ext: String = "",
    val fromCache: Boolean = false,
    /** 加密容器类型："" 明文；"qmc" 需 QMC 解密（酷我 臻品母带 / 全景声 .mflac） */
    val encryption: String = "",
    /** QMC 解密 ekey（来自酷我 mobi.s 接口；为空则无法解密） */
    val ekey: String = "",
    /** 用户请求的音质（用于判断是否发生降级） */
    val requestedQuality: String = "",
    /** 媒体真实格式（按文件魔数探测：flac / mp3 / m4a / ogg / qmc-mflac …） */
    val realFormat: String = "",
    /** 说明文案（降级/加密等提示） */
    val note: String = ""
)

/** 接口返回的播放源响应（已做字段归一） */
data class SourceResponse(
    val url: String,
    val qualityRaw: String = "",
    val quality: String = "",
    val type: String = "",
    val size: Long = 0L,
    val bitrate: Int = 0,
    val filename: String = "",
    val error: String = ""
)

/** 一句话说明某首歌的接口响应里“能解析到的音质”是什么（不花积分，来自搜索结果的 qualities） */
object QualityPlan {
    /** 每个来源真实支持的（非误导）音质档位：migu 的 master/hires 等是假档（一律回退 128k mp3），只保留 flac/320k/128k */
    fun effectiveAvailable(source: String, available: List<String>): List<String> {
        val norm = available.map { it.lowercase() }.distinct()
        return when (source) {
            Src.MIGU -> norm.filter { it == Quality.FLAC || it == Quality.K320 || it == Quality.K128 || it == "192k" || it == "96k" }
                .ifEmpty { listOf(Quality.FLAC, Quality.K320, Quality.K128) }
            Src.WANGYI -> norm.filter { it != "master" && it != "atmos" && it != "atmos_plus" && it != "dolby" && it != "ogg640" }
                .ifEmpty { listOf(Quality.FLAC, Quality.K320, Quality.K128) }
            Src.KUWO -> norm.filter { it == Quality.MASTER || it == Quality.FLAC || it == Quality.K320 || it == Quality.K128 || it == "96k" || it == "atmos" || it == "atmos_plus" }
                .ifEmpty { listOf(Quality.FLAC, Quality.K320, Quality.K128) }
            Src.QQ_ACCT, Src.QQ -> norm
            else -> norm.filter { it == Quality.FLAC || it == Quality.K320 || it == Quality.K128 }.ifEmpty { listOf(Quality.FLAC, Quality.K320, Quality.K128) }
        }
    }

    /**
     * 万物来源按偏好音质 + 可用音质，得到实际会依次尝试的解析顺序（万象 API 的降级链）：
     * 只保留可用音质里声明存在的档位（例如网易云只有 flac/320k/192k/128k 时，偏好母带也只会走 flac→320k→128k，不白花积分请求 master）。
     */
    fun plan(preferred: String, available: List<String>, source: String = ""): List<String> {
        val order = Quality.wxOrder(preferred)
        if (available.isEmpty()) return order
        val avail = if (source.isBlank()) available.map { it.lowercase() }.toSet() else effectiveAvailable(source, available).toSet()
        val filtered = order.filter { q ->
            when (q) {
                Quality.MASTER -> Quality.MASTER in avail
                Quality.ATMOS -> avail.any { it == "atmos" || it == "atmos_plus" }
                Quality.FLAC -> avail.any { it == "flac" || it == "hires" }
                Quality.K320 -> Quality.K320 in avail || "192k" in avail
                Quality.K128 -> Quality.K128 in avail || "96k" in avail
                else -> q in avail
            }
        }
        return filtered.ifEmpty { order.filter { it != Quality.MASTER && it != Quality.ATMOS }.ifEmpty { order } }
    }

    /** 取某档音质的声明大小（母带 不是 FLAC：没有该档时返回 0，而不是拿 FLAC 的大小冒充） */
    fun availableSize(infos: List<QualityInfo>, q: String): Long {
        val key = q.lowercase()
        if (key == Quality.ATMOS) return infos.filter { it.key.lowercase() == "atmos" || it.key.lowercase() == "atmos_plus" }.maxOfOrNull { it.size } ?: 0L
        return infos.firstOrNull { it.key.lowercase() == key }?.size ?: 0L
    }

    fun availableBitrate(infos: List<QualityInfo>, q: String): Int {
        val key = q.lowercase()
        if (key == Quality.ATMOS) return infos.filter { it.key.lowercase() == "atmos" || it.key.lowercase() == "atmos_plus" }.maxOfOrNull { it.bitrate } ?: 0
        return infos.firstOrNull { it.key.lowercase() == key }?.bitrate ?: 0
    }
}
