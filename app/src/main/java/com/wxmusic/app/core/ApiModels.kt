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
    val fromCache: Boolean = false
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
    /** 按偏好音质 + 可用音质，得到实际会依次尝试的解析顺序（前端可提前展示“将解析为 FLAC”） */
    fun plan(preferred: String, available: List<String>): List<String> {
        val order = Quality.order(preferred)
        if (available.isEmpty()) return order
        val avail = available.map { it.lowercase() }.toSet()
        // 无损类：hires/master/atmos 也视作 flac 可用（flac 是通用无损档）
        val hasLossless = avail.any { Quality.isLossless(it) }
        val filtered = order.filter { q ->
            when (q) {
                Quality.FLAC -> hasLossless
                Quality.K320 -> "320k" in avail
                Quality.K128 -> "128k" in avail || avail.any { it == "96k" }
                else -> true
            }
        }
        // 接口对未知音质也可能降级返回，所以过滤后为空时仍保留原顺序
        return filtered.ifEmpty { order }
    }

    fun availableSize(infos: List<QualityInfo>, q: String): Long {
        val key = q.lowercase()
        if (key == Quality.FLAC) {
            return infos.firstOrNull { it.key.lowercase() == "flac" }?.size
                ?: infos.firstOrNull { Quality.isLossless(it.key) && it.size > 0 }?.size ?: 0L
        }
        return infos.firstOrNull { it.key.lowercase() == key }?.size ?: 0L
    }

    fun availableBitrate(infos: List<QualityInfo>, q: String): Int {
        val key = q.lowercase()
        if (key == Quality.FLAC) {
            return infos.firstOrNull { it.key.lowercase() == "flac" }?.bitrate
                ?: infos.firstOrNull { Quality.isLossless(it.key) && it.bitrate > 0 }?.bitrate ?: 0
        }
        return infos.firstOrNull { it.key.lowercase() == key }?.bitrate ?: 0
    }
}
