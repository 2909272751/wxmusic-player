package com.wxmusic.app.core

/** 逐行歌词 */
data class LrcLine(val timeMs: Long, val text: String, val translation: String = "")

/**
 * LRC 解析：
 * - 支持一行多个时间标签 [00:12.34][01:02.50]文本
 * - 支持 [mm:ss]、[mm:ss.x]、[mm:ss.xx]、[mm:ss.xxx]、[mm:ss:xx]
 * - 识别 [ti:] [ar:] [al:] [by:] [offset:] 等标签；offset 为正表示歌词整体提前
 * - 同一时间戳的多行：第一行原文，后续合并为翻译
 * - 非空行都没有时间标签时：视为纯文本歌词（plain），按行展示但不高亮
 */
object LrcParser {
    private val TAG = Regex("\\[(\\d{1,3})[:：](\\d{1,2})(?:[.:：](\\d{1,3}))?]")
    private val META = Regex("^\\[([a-zA-Z#]+)[:：](.*)]$")
    private val WORD_TIME = Regex("<\\d{1,3}:\\d{1,2}(?:[.:]\\d{1,3})?>")

    data class Parsed(val lines: List<LrcLine>, val meta: Map<String, String>, val plain: String) {
        val hasTimeline: Boolean get() = lines.any { it.timeMs > 0 || it.text.isNotEmpty() } && lines.size > 0 && lines.any { it.timeMs > 0 }
    }

    private fun fracToMs(frac: String?): Long {
        if (frac.isNullOrEmpty()) return 0L
        return when (frac.length) {
            1 -> frac.toLong() * 100
            2 -> frac.toLong() * 10
            else -> frac.substring(0, 3).toLong()
        }
    }

    fun parseWithMeta(raw: String): Parsed {
        if (raw.isBlank()) return Parsed(emptyList(), emptyMap(), "")
        val meta = HashMap<String, String>()
        val collected = ArrayList<Pair<Long, String>>()
        val plainLines = ArrayList<String>()
        var offset = 0L
        for (lineRaw in raw.replace("\r\n", "\n").replace('\r', '\n').split('\n')) {
            val line = lineRaw.trim()
            if (line.isEmpty()) continue
            val matches = TAG.findAll(line).toList()
            if (matches.isEmpty()) {
                val m = META.find(line)
                if (m != null) {
                    val k = m.groupValues[1].lowercase()
                    val v = m.groupValues[2].trim()
                    meta[k] = v
                    if (k == "offset") v.toLongOrNull()?.let { offset = it }
                } else {
                    plainLines += line
                }
                continue
            }
            var text = line.substring(matches.last().range.last + 1).trim()
            text = WORD_TIME.replace(text, "").trim()
            for (m in matches) {
                val mm = m.groupValues[1].toLongOrNull() ?: continue
                val ss = m.groupValues[2].toLongOrNull() ?: continue
                val ms = mm * 60_000 + ss * 1000 + fracToMs(m.groupValues[3])
                collected += ms to text
            }
        }
        val adjusted = collected.map { (t, txt) -> (t - offset).coerceAtLeast(0L) to txt }
        if (adjusted.isEmpty()) {
            return Parsed(emptyList(), meta, plainLines.joinToString("\n"))
        }
        val byTime = LinkedHashMap<Long, MutableList<String>>()
        for ((t, txt) in adjusted.sortedBy { it.first }) {
            byTime.getOrPut(t) { ArrayList() }.add(txt)
        }
        val lines = byTime.map { (t, texts) ->
            val nonEmpty = texts.filter { it.isNotEmpty() }
            if (nonEmpty.isEmpty()) LrcLine(t, "")
            else LrcLine(t, nonEmpty.first(), if (nonEmpty.size > 1) nonEmpty.drop(1).joinToString(" / ") else "")
        }
        return Parsed(lines, meta, plainLines.joinToString("\n"))
    }

    fun parse(raw: String): List<LrcLine> = parseWithMeta(raw).lines

    /** 二分查找当前时间对应的行下标；还没到第一行时返回 -1 */
    fun indexAt(lines: List<LrcLine>, positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        var lo = 0
        var hi = lines.size - 1
        var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].timeMs <= positionMs) {
                ans = mid
                lo = mid + 1
            } else hi = mid - 1
        }
        return ans
    }
}
