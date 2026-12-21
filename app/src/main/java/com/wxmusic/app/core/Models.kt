package com.wxmusic.app.core

import kotlinx.serialization.Serializable

/** 一个来源支持的音质（含文件大小、码率、等级说明）。 */
@Serializable
data class QualityInfo(
    val key: String,            // flac / hires / master / atmos / 320k / 192k / 128k ...
    val size: Long = 0L,        // 字节，0 表示未知
    val bitrate: Int = 0,       // bps，0 表示未知
    val level: String = ""      // 上游等级说明（如 lossless / exhigh / SQ / qishuiQuality）
)

/** 一首歌（统一模型）。source == "local" 表示已下载到手机的文件。 */
@Serializable
data class Song(
    val source: String,
    val id: String,
    val title: String,
    val artist: String = "未知歌手",
    val album: String = "",
    val duration: Int = 0,                 // 秒
    val artwork: String = "",
    val qualities: List<String> = emptyList(),
    val qualityInfo: List<QualityInfo> = emptyList(),
    val platform: String = "",
    val recordedAt: Long = 0L,             // >0 表示已入库记录（或已入库的搜索结果）
    val localUri: String = "",
    val localPath: String = "",
    val localSize: Long = 0L,
    val localQuality: String = "",
    val fee: Int = -1,                     // -1 未知；0 免费；1 付费/需会员（网易云等）
    val mediaMid: String = ""              // QQ 音乐：用于拼接 vkey 文件名的 media_mid（为空则用 songmid 双写）
) {
    val key: String get() = "$source|$id"
    val isLocal: Boolean get() = source == Src.LOCAL
    val isRecorded: Boolean get() = recordedAt > 0L
    val displayPlatform: String get() = platform.ifBlank { Sources.label(source) }

    /** 用于去重与入库匹配的规范化 key */
    val normKey: String get() = Text.normKey(title, artist)

    /** 最高可用音质的角标文字（如 FLAC / 仅 128K） */
    val bestQualityLabel: String
        get() {
            if (isLocal) return localQuality.uppercase().ifBlank { "本地" }
            val sorted = Quality.sorted(qualities)
            return if (sorted.isEmpty()) "未知音质" else Quality.badge(sorted.first())
        }
}

object Src {
    const val KUWO = "kuwo"
    const val WANGYI = "wangyi"
    const val MIGU = "migu"
    const val JOOX = "joox"
    const val KUGOU = "kugou"
    const val SODA = "soda"
    const val BILI = "bili"
    const val QQ = "qq"
    /** 官方 QQ 音乐账号音源（直连腾讯接口，不走万象积分） */
    const val QQ_ACCT = "qq_acct"
    const val LOCAL = "local"
}

data class SourceDef(
    val key: String,
    val label: String,
    val points: Double,       // 单次搜索积分
    val maintaining: Boolean = false,
    val color: Long           // 标签色（ARGB）
)

object Sources {
    const val AUTO = "auto"
    /** 自动搜索并发源，顺序即同分时的优先顺序 */
    val AUTO_KEYS = listOf(Src.KUWO, Src.WANGYI, Src.MIGU)

    val ALL: List<SourceDef> = listOf(
        SourceDef(AUTO, "自动", 1.5, false, 0xFF7B6CFF),
        SourceDef(Src.KUWO, "酷我", 0.5, false, 0xFFFFB84D),
        SourceDef(Src.WANGYI, "网易云", 1.0, false, 0xFFFF6B8A),
        SourceDef(Src.MIGU, "咪咕", 0.5, false, 0xFF42D392),
        SourceDef(Src.JOOX, "JOOX", 0.5, false, 0xFF3FD0C9),
        SourceDef(Src.KUGOU, "酷狗", 1.0, false, 0xFF5AA9FF),
        SourceDef(Src.SODA, "汽水", 1.0, false, 0xFFFF8FB1),
        SourceDef(Src.BILI, "B站", 0.5, false, 0xFFFB7299),
        SourceDef(Src.QQ, "QQ音乐", 1.0, true, 0xFFFFCF8A),
        SourceDef(Src.QQ_ACCT, "QQ账号", 0.0, false, 0xFF3ED598)
    )

    fun def(key: String): SourceDef? = ALL.firstOrNull { it.key == key }
    fun label(key: String): String = def(key)?.label ?: key
    fun color(key: String): Long = def(key)?.color ?: 0xFF9AA3BD
    fun onlineSources(): List<SourceDef> = ALL.filter { it.key != AUTO }

    /** 是否走万象数据 API（计费）；QQ 账号音源直连腾讯、不消耗万象积分 */
    fun isWxApi(key: String): Boolean = key != AUTO && key != Src.QQ_ACCT && key != Src.LOCAL
}

/** 默认音质选项（万象来源）。顺序即降级顺序：母带 → FLAC → 320K → 128K */
object Quality {
    const val MASTER = "master"
    const val FLAC = "flac"
    const val K320 = "320k"
    const val K128 = "128k"
    /** 解析降级顺序（每个 key 都会真实发给接口；只对声明了该音质的歌尝试，避免白花积分） */
    val FALLBACK = listOf(MASTER, FLAC, K320, K128)

    /**
     * 偏好音质 → 尝试顺序（降级链）。
     * - master（臻品母带）：master → flac → 320k → 128k（仅酷我真实提供 master；其他源由 QualityPlan 过滤）
     * - flac / hires / 其他：flac → 320k → 128k
     * - 320k：320k → 128k；128k：128k
     */
    fun order(preferred: String): List<String> = when (preferred.lowercase()) {
        MASTER -> listOf(MASTER, FLAC, K320, K128)
        K320 -> listOf(K320, K128)
        K128 -> listOf(K128)
        else -> listOf(FLAC, K320, K128)
    }

    /** 卡片上的音质角标顺序：母带在前 → 无损类 → 320K / 128K */
    private val rank = listOf("master", "flac", "atmos", "atmos_plus", "dolby", "hires", "ogg640", "320k", "192k", "128k", "96k")

    fun sorted(keys: List<String>): List<String> = keys.distinct().sortedBy { rank.indexOf(it.lowercase()).let { i -> if (i < 0) 99 else i } }

    fun badge(q: String): String = when (q.lowercase()) {
        "flac" -> "FLAC"
        "hires" -> "Hi-Res"
        "master" -> "母带"
        "atmos", "atmos_plus" -> "全景声"
        "dolby" -> "杜比"
        "ogg640" -> "OGG640"
        "ogg320" -> "OGG320"
        "320k" -> "320K"
        "192k" -> "192K"
        "128k" -> "128K"
        "96k" -> "96K"
        "mp3" -> "MP3"
        "m4a" -> "M4A"
        "ogg" -> "OGG"
        "flac" -> "FLAC"
        else -> q.uppercase()
    }

    fun isLossless(q: String): Boolean = q.lowercase() in setOf("flac", "hires", "master", "atmos", "atmos_plus", "dolby", "ogg640")

    /** 音质等级中文说明 */
    fun levelText(q: String): String = when (q.lowercase()) {
        "flac" -> "无损"
        "hires" -> "高解析无损"
        "master" -> "臻品母带"
        "atmos", "atmos_plus" -> "全景声"
        "dolby" -> "杜比"
        "ogg640" -> "无损 640K"
        "ogg320" -> "高品质 320K"
        "320k" -> "高品"
        "192k" -> "较高"
        "128k" -> "标准"
        "96k" -> "流畅"
        "mp3" -> "MP3 音轨"
        "m4a" -> "M4A/AAC"
        "ogg" -> "OGG"
        else -> ""
    }

    /** 音质选项（设置页 · 默认播放/下载音质，三元组：key / 标题 / 说明） */
    val CHOICES = listOf(
        Triple(MASTER, "臻品母带（最高）", "优先请求母带 master（酷我约 180–200 MB/首，QMC 加密·App 内实时解密为 FLAC）；无母带时自动降级 FLAC→320K→128K"),
        Triple(FLAC, "FLAC 无损", "优先解析明文无损 FLAC（约 20–55 MB/首），失败自动降级 320K / 128K"),
        Triple(K320, "320K 高品质", "更省流量、解析更快"),
        Triple(K128, "128K 标准", "最省流量与存储")
    )
}

/** 播放模式 */
enum class PlayMode(val label: String) { ORDER("顺序播放"), REPEAT_ONE("单曲循环"), SHUFFLE("随机播放") }

/** 搜索框热门词 */
object HotWords {
    val LIST = listOf(
        "周杰伦 晴天", "林俊杰 江南", "陈奕迅 十年", "刘德华 忘情水", "邓紫棋 泡沫", "稻香", "七里香",
        "富士山下", "海阔天空", "后来", "杨千嬅 少女的祈祷", "五月天 突然好想你", "王菲 红豆", "薛之谦 演员",
        "张学友 吻别", "莫文蔚 阴天", "孙燕姿 遇见"
    )
}
