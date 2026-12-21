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

/**
 * 全局音质档位（设置默认播放/下载音质、逐曲选择、下载选择共用）：
 * 臻品母带 → 全景声 → Hi-Res → FLAC → OGG 640K → 320K → 128K。各来源实际可用档位由 QualityPlan / QualityChooser 判定。
 */
object Quality {
    const val MASTER = "master"
    const val ATMOS = "atmos"
    const val HIRES = "hires"
    const val FLAC = "flac"
    const val OGG640 = "ogg640"
    const val K320 = "320k"
    const val K128 = "128k"
    /** 从高到低的完整档位顺序 */
    val ALL_KEYS = listOf(MASTER, ATMOS, HIRES, FLAC, OGG640, K320, K128)
    /** 万象 API 来源的解析降级顺序（每个 key 都会真实发给接口；只对声明了该音质的歌尝试） */
    val FALLBACK = listOf(MASTER, FLAC, K320, K128)

    /**
     * 偏好音质 → 通用降级链（QQ 账号音源与界面说明用）：
     * master → master, atmos, hires, flac, ogg640, 320k, 128k … 依次向下。
     */
    fun order(preferred: String): List<String> {
        val k = preferred.lowercase()
        val idx = ALL_KEYS.indexOf(k).let { if (it < 0) ALL_KEYS.indexOf(FLAC) else it }
        return ALL_KEYS.drop(idx)
    }

    /**
     * 万象 API 来源（酷我/网易云/咪咕…）的偏好 → 尝试顺序：
     * master → master, flac, 320k, 128k；atmos → atmos, flac, 320k, 128k；
     * hires / ogg640 / flac → flac, 320k, 128k；320k → 320k, 128k；128k → 128k。
     */
    fun wxOrder(preferred: String): List<String> = when (preferred.lowercase()) {
        MASTER -> listOf(MASTER, FLAC, K320, K128)
        ATMOS -> listOf(ATMOS, FLAC, K320, K128)
        K320 -> listOf(K320, K128)
        K128 -> listOf(K128)
        else -> listOf(FLAC, K320, K128)
    }

    /** 卡片上的音质角标顺序：母带 → 无损类 → 640K → 320K / 128K */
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

    /** 档位一句短说明（设置页用，保持简洁） */
    fun shortDesc(q: String): String = when (q.lowercase()) {
        MASTER -> "约 180–200 MB · 酷我 / QQ"
        ATMOS -> "空间音频 · 酷我 / QQ"
        HIRES -> "高解析无损 · QQ"
        FLAC -> "无损 · 约 20–55 MB"
        OGG640 -> "无损 640K · QQ"
        K320 -> "高品质 320K"
        K128 -> "标准 128K"
        else -> ""
    }

    /** 设置页默认音质选项（全档位；实际可用性由 QualityPlan / QualityChooser 决定） */
    val CHOICES: List<Triple<String, String, String>> = ALL_KEYS.map { k -> Triple(k, levelText(k), shortDesc(k)) }
}

/** 某首歌在具体音源下各档位是否可选 + 不可选原因（逐曲音质选择、下载音质选择共用） */
data class QualityOption(val key: String, val label: String, val available: Boolean, val reason: String, val size: Long = 0L, val bitrate: Int = 0)

object QualityChooser {
    /**
     * 按音源/歌曲实际支持情况给出 7 档的可选状态。不可用时 available=false 并给出简短原因（置灰显示）。
     * qqLoggedIn 仅用于 QQ 账号音源的高档位说明（未登录仍可选择，解析时会提示登录）。
     */
    fun optionsFor(song: Song, qqLoggedIn: Boolean = true): List<QualityOption> {
        val src = song.source
        val declared = song.qualities.map { it.lowercase() }.toSet()
        val empty = declared.isEmpty()
        val avail: Set<String> = if (src == Src.QQ_ACCT) declared else QualityPlan.effectiveAvailable(src, song.qualities).toSet()
        val infos = song.qualityInfo
        fun has(vararg keys: String): Boolean = empty || keys.any { it in avail }
        return Quality.ALL_KEYS.map { key ->
            val qi = infos.firstOrNull { it.key.lowercase() == key }
            val (ok, reason) = when (src) {
                Src.QQ_ACCT -> when (key) {
                    // QQ 账号的母带/全景声/OGG640 直链为加密容器且不含 ekey（实测），明确置灰并说明
                    Quality.MASTER -> if (has("master")) false to "QQ 账号下加密，暂不支持" else false to "该曲无母带资源"
                    Quality.ATMOS -> if (has("atmos")) false to "QQ 账号下加密，暂不支持" else false to "该曲无全景声资源"
                    Quality.HIRES -> if (has("flac", "hires")) true to "需 SVIP 权限" else false to "该曲无无损资源"
                    Quality.FLAC -> if (has("flac", "hires")) true to "" else false to "该曲无无损资源"
                    Quality.OGG640 -> if (has("ogg640")) false to "QQ 账号下加密，暂不支持" else false to "该曲无 640K 资源"
                    Quality.K320 -> if (has("320k")) true to "" else false to "该曲无 320K 资源"
                    else -> if (has("128k")) true to "" else false to "该曲无 128K 资源"
                }
                Src.KUWO -> when (key) {
                    Quality.MASTER -> has("master") to (if (has("master")) "加密流 · 实时解密" else "该曲无母带资源")
                    Quality.ATMOS -> has("atmos", "atmos_plus") to (if (has("atmos", "atmos_plus")) "加密流 · 实时解密" else "该曲无全景声资源")
                    Quality.HIRES, Quality.OGG640 -> false to "仅 QQ账号 音源提供"
                    Quality.FLAC -> has("flac", "hires") to (if (has("flac", "hires")) "" else "该曲无无损资源")
                    Quality.K320 -> has("320k") to (if (has("320k")) "" else "该曲无 320K 资源")
                    else -> has("128k") to (if (has("128k")) "" else "该曲无 128K 资源")
                }
                else -> when (key) {
                    Quality.MASTER -> false to "仅酷我 / QQ账号 提供"
                    Quality.ATMOS -> false to "仅酷我 / QQ账号 提供"
                    Quality.HIRES, Quality.OGG640 -> false to "仅 QQ账号 音源提供"
                    Quality.FLAC -> has("flac", "hires") to (if (has("flac", "hires")) "" else "该曲无无损资源")
                    Quality.K320 -> has("320k") to (if (has("320k")) "" else "该曲无 320K 资源")
                    else -> has("128k") to (if (has("128k")) "" else "该曲无 128K 资源")
                }
            }
            QualityOption(key, Quality.levelText(key).ifBlank { Quality.badge(key) }, ok, reason, qi?.size ?: 0L, qi?.bitrate ?: 0)
        }
    }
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
