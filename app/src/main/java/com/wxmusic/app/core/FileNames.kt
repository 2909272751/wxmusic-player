package com.wxmusic.app.core

/**
 * v2.3.1：安全文件名基础名（纯逻辑，JVM 单测覆盖）。
 * 安卓/类 Unix 文件名受 255 字节 NAME_MAX 限制；中文标题+多位歌手可达数百字节 → 按 UTF-8 字节截断到 [maxBytes] 以内。
 */
object FileNames {
    /** "歌手 - 歌名" 经 [Text.safeName] 清洗后按 UTF-8 字节截断到 ≤ [maxBytes]（默认 180，留出扩展名/临时后缀余量） */
    fun baseName(artist: String?, title: String?, maxBytes: Int = 180): String {
        val raw = "${Text.safeName(artist, "未知歌手")} - ${Text.safeName(title, "track")}"
        val cap = maxBytes.coerceAtLeast(8)
        val sb = StringBuilder()
        var bytes = 0
        var i = 0
        while (i < raw.length) {
            val cp = raw.codePointAt(i)
            val n = String(Character.toChars(cp)).let { it.toByteArray(Charsets.UTF_8).size }
            if (bytes + n > cap) break
            sb.appendCodePoint(cp)
            bytes += n
            i += Character.charCount(cp)
        }
        return sb.toString().trim().trimEnd('.', ' ').ifBlank { "track" }
    }
}
