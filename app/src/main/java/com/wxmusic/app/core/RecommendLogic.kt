package com.wxmusic.app.core

/**
 * 相似推荐排序/过滤/多样性（纯逻辑，JVM 单测覆盖）。
 * 参考音乐 App 的「相似歌曲 / 电台自动连播」的简化实现（无协同过滤数据，采用 内容相似度 + 多样性重排）：
 * - 评分：同歌手（+3）、同专辑（+2）、语种/地区相近（国语/粤语/英文/日语/韩语，+2）、同年代特征（+1）、
 *   热歌/同名（+1）、已入库（+1）、非变体（live/伴奏/DJ/翻唱/remix/钢琴版 等扣分）
 * - 过滤：当前歌曲自身、已在队列/已听过的、明显的变体（除非种子本身也是变体）
 * - 多样性：同一歌手最多 2 首（重排），并带少量随机抖动避免每次结果完全一样
 */
object RecommendLogic {
    /** 语种/地区特征关键词 → 标签 */
    private val CANTONESE_HINT = listOf("粤语", "香港", "港", "TVB", "陈奕迅", "Beyond", "张学友", "刘德华", "黎明", "郭富城", "梅艳芳", "张国荣", "谭咏麟", "陈百强", "杨千嬅", "容祖儿", "李克勤", "王菲", "古巨基", "Twins", "谢霆锋", "郑秀文", "林子祥", "叶倩文", "关淑怡", "陈慧娴", "邝美云", "许冠杰", "罗文", "甄妮")
    private val JAPANESE_HINT = listOf("日语", "日本", "J-Pop", "米津玄師", "YOASOBI", "宇多田", "久石让", "仓木麻衣", "坂本龙一", "泽野弘之", "Aimer", "LiSA", "あいみょん", "Official髭男dism", "King Gnu", "菅田将暉", "星野源")
    private val KOREAN_HINT = listOf("韩语", "韩国", "K-Pop", "BTS", "BLACKPINK", "IU", "EXO", "TWICE", "aespa", "NewJeans", "SEVENTEEN", "Stray Kids", "G-DRAGON", "BIGBANG", "少女时代", "东方神起", "Super Junior", "NCT", "IVE", "LE SSERAFIM")
    private val ENGLISH_HINT = listOf("英文", "欧美", "Taylor Swift", "Ed Sheeran", "Adele", "Justin Bieber", "Bruno Mars", "Billie Eilish", "Coldplay", "Maroon 5", "Eminem", "Queen", "Michael Jackson", "The Beatles", "Avril Lavigne", "Westlife", "Backstreet Boys", "Lady Gaga", "Rihanna", "Katy Perry", "Ariana Grande", "The Weeknd", "Post Malone", "Dua Lipa")
    /** 变体关键词：live/伴奏/DJ/翻唱/remix/钢琴/片段/铃声/纯音乐/卡拉OK/instrumental/karaoke/cover/remix */
    private val VARIANT_WORDS = listOf("伴奏", "dj", "remix", "live", "现场", "翻唱", "cover", "钢琴", "纯音乐", "纯享", "片段", "铃声", "karaoke", "卡拉ok", "instrumental", "inst.", "版)", "(版", "女声版", "男声版", "烟嗓", "加速版", "慢速版", "改编", "串烧", "混音", "0.8x", "1.2x", "降调", "升调", "演奏")
    private val CLASSIC_HINTS = listOf("经典", "怀旧", "老歌", "金曲", "90年代", "80年代", "70年代", "回忆", "岁月", "留声")

    /** 推断歌曲的“语种/地区”标签（近似）：返回 cantonese/japanese/korean/english/chinese/unknown */
    fun localeOf(song: Song): String {
        val text = song.artist + " " + song.album + " " + song.title
        // 先按文字书写系统判定（日文假名 / 韩文谚文）
        if (song.title.any { it in '぀'..'ヿ' } || song.artist.any { it in '぀'..'ヿ' }) return "japanese"
        if (song.title.any { it in '가'..'힯' } || song.artist.any { it in '가'..'힯' }) return "korean"
        if (JAPANESE_HINT.any { text.contains(it, ignoreCase = true) }) return "japanese"
        if (KOREAN_HINT.any { text.contains(it, ignoreCase = true) }) return "korean"
        if (ENGLISH_HINT.any { text.contains(it, ignoreCase = true) }) return "english"
        // 纯英文歌名+歌手（无汉字）
        if (song.title.none { it in '一'..'鿿' } && song.title.count { it.isLetter() } >= 3) return "english"
        if (CANTONESE_HINT.any { text.contains(it, ignoreCase = true) }) return "cantonese"
        if (song.title.any { it in '一'..'鿿' } || song.artist.any { it in '一'..'鿿' }) return "chinese"
        return "unknown"
    }

    /** 是否变体版本（伴奏/DJ/live/翻唱等） */
    fun isVariant(title: String): Boolean {
        val t = title.lowercase()
        return VARIANT_WORDS.any { t.contains(it) }
    }

    /** 是否年代/怀旧类（可接 80-90 港台金曲 关键词） */
    fun isClassicEra(song: Song, recentCandidates: List<Song> = emptyList()): Boolean = CLASSIC_HINTS.any { (song.album + song.title + song.artist).contains(it) }

    /** 评分权重（集中常量，便于调优） */
    object W {
        const val SAME_ARTIST = 3.0
        const val SAME_ALBUM = 2.0
        const val SAME_LOCALE = 2.0
        const val TITLE_CONTAINS = 1.0
        const val TEXT_OVERLAP = 0.8
        const val RECORDED = 1.0
        const val LOSSLESS = 0.4
        const val VARIANT = -3.5
        const val JITTER = 0.6
    }

    /** 是否同一歌手（含合唱拆分后的部分匹配） */
    fun sameArtist(seed: Song, cand: Song): Boolean {
        val sa = Text.norm(seed.artist); val ca = Text.norm(cand.artist)
        if (sa.isEmpty() || ca.isEmpty()) return false
        if (sa == ca || ca.contains(sa) || sa.contains(ca)) return true
        val parts = seed.artist.split('/', '&', '、', ',').map { Text.norm(it) }.filter { it.length >= 2 }
        return parts.any { p -> ca.contains(p) }
    }

    /** 候选歌曲相对种子歌曲的相似度评分（不含随机抖动） */
    fun score(seed: Song, cand: Song, recordedKeys: Set<String> = emptySet()): Double {
        if (seed.key == cand.key) return -100.0
        var s = 0.0
        val artist = sameArtist(seed, cand)
        if (artist) s += W.SAME_ARTIST
        if (seed.album.isNotBlank() && Text.norm(seed.album) == Text.norm(cand.album)) s += W.SAME_ALBUM
        val l1 = localeOf(seed); val l2 = localeOf(cand)
        if (l1 != "unknown" && l1 == l2) s += W.SAME_LOCALE
        val overlap = textOverlapWords(seed.album + seed.title, cand.album + cand.title)
        if (seed.title.isNotBlank() && (cand.title.contains(seed.title) || seed.title.contains(cand.title))) s += W.TITLE_CONTAINS
        if (overlap > 0.4) s += W.TEXT_OVERLAP
        if (cand.key in recordedKeys) s += W.RECORDED
        if (cand.qualities.any { Quality.isLossless(it) }) s += W.LOSSLESS
        if (isVariant(cand.title) && !isVariant(seed.title)) s += W.VARIANT
        return s
    }

    /**
     * 是否「够相似」可进入推荐（质量门槛，解决无关歌手误召回）：
     * - 同歌手：直接可入（变体已在 rank 里过滤）
     * - 其他歌手：需有强信号 —— 同专辑 / 标题相关（翻唱、致敬、同名曲）/ 同语种且已入库；
     *   仅靠「同语种」的普通华语歌不再进入（之前 A20 LITE 等无关歌被误召回的原因）
     */
    fun eligible(seed: Song, cand: Song, recordedKeys: Set<String> = emptySet(), trusted: Boolean = false): Boolean {
        if (sameArtist(seed, cand)) return true
        val l1 = localeOf(seed); val l2 = localeOf(cand)
        // 可信来源（如「粤语经典」歌单）：同为该语种即合格（歌单本身就是该语种的高质量曲库）
        if (trusted && l1 != "unknown" && l1 == l2) return true
        val sameLocale = l1 != "unknown" && l1 == l2
        val sameAlbum = seed.album.isNotBlank() && Text.norm(seed.album) == Text.norm(cand.album)
        val titleRelated = seed.title.isNotBlank() && (cand.title.contains(seed.title) || seed.title.contains(cand.title) || textOverlapWords(seed.album + seed.title, cand.album + cand.title) > 0.4)
        val recorded = cand.key in recordedKeys
        // 强信号：同专辑 / 标题相关（翻唱/致敬/同名曲）→ 直接合格；或同语种且已入库
        if (sameAlbum) return true
        if (titleRelated) return true
        return sameLocale && recorded
    }

    private fun textOverlapWords(a: String, b: String): Double {
        val sa = Text.norm(a); val sb = Text.norm(b)
        if (sa.length < 2 || sb.length < 2) return 0.0
        val gramsA = (0..sa.length - 2).map { sa.substring(it, it + 2) }.toSet()
        val gramsB = (0..sb.length - 2).map { sb.substring(it, it + 2) }.toSet()
        if (gramsA.isEmpty() || gramsB.isEmpty()) return 0.0
        return gramsA.intersect(gramsB).size.toDouble() / minOf(gramsA.size, gramsB.size)
    }

    /**
     * 排序 + 过滤 + 多样性重排：
     * - 去掉种子自身、排除列表里的、变体（种子非变体时）
     * - 按分数降序；同一歌手最多 [maxPerArtist] 首（默认 2）
     * - 取前 [limit] 首；如果去掉变体/同歌手限制后不够，再从剩余里按分数补足（保持不去重）
     */
    fun rank(seed: Song, candidates: List<Song>, excludeKeys: Set<String> = emptySet(), recordedKeys: Set<String> = emptySet(), limit: Int = 10, maxPerArtist: Int = 2, jitterSeed: Long = 0L, trustedKeys: Set<String> = emptySet()): List<Song> {
        val rnd = java.util.Random(jitterSeed)
        val seen = HashSet<String>()
        seen += seed.key
        seen += excludeKeys
        val scored = ArrayList<Pair<Song, Double>>()
        for (c in candidates) {
            if (c.isLocal) continue
            if (!seen.add(c.key)) continue
            if (isVariant(c.title) && !isVariant(seed.title)) continue
            if (!eligible(seed, c, recordedKeys, trusted = c.key in trustedKeys)) continue
            val base = score(seed, c, recordedKeys)
            if (base <= 0.0) continue
            scored += c to (base + rnd.nextDouble() * W.JITTER)
        }
        // 种子歌手名（用于多样性上限）
        val seedArtistNorm = Text.norm(seed.artist)
        scored.sortByDescending { it.second }
        val out = ArrayList<Song>()
        val artistCount = HashMap<String, Int>()
        val rest = ArrayList<Pair<Song, Double>>()
        for ((c, sc) in scored) {
            val an = Text.norm(c.artist)
            val sameAsSeed = an == seedArtistNorm
            val cap = if (sameAsSeed) maxPerArtist else maxPerArtist
            val n = artistCount[an] ?: 0
            if (n >= cap) { rest += c to sc; continue }
            // 同歌手与种子歌手：保证至少先取 2 首，其余歌手穿插
            artistCount[an] = n + 1
            out += c
            if (out.size >= limit) break
        }
        if (out.size < limit) {
            for ((c, _) in rest) { out += c; if (out.size >= limit) break }
        }
        return out
    }

    /**
     * 智能续播的触发条件（纯逻辑）：
     * 设置开 + 队列非空 + 剩余（含当前）≤ threshold + 当前之后没有用户手动新加（manual）的歌 + 本次尚未触发
     */
    fun shouldAutoContinue(queue: List<Song>, index: Int, enabled: Boolean, alreadyTriggered: Boolean, threshold: Int = 2): Boolean {
        if (!enabled || alreadyTriggered) return false
        if (queue.isEmpty() || index !in queue.indices) return false
        if (queue.size - index > threshold) return false
        for (i in (index + 1) until queue.size) if (queue[i].queueTag == "manual") return false
        return true
    }
}
