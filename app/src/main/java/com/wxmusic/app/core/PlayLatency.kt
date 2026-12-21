package com.wxmusic.app.core

import android.os.SystemClock
import android.util.Log

/**
 * 首播延迟打点（v1.4.0，纯逻辑 + 系统时钟注入，JVM 单测覆盖）：
 * 记录「用户点击播放 / 切歌（开始解析）→ ExoPlayer 进入 STATE_READY」与「→ 真正开始出声（isPlaying=true）」的耗时。
 * 日志：`adb logcat -s PlaybackController` 中的 `first_play_ready latency=…ms` / `first_play_audio latency=…ms`。
 */
class PlayLatency(private val now: () -> Long = { SystemClock.elapsedRealtime() }) {
    private var startAt = 0L
    private var songKey = ""
    private var readyLogged = false
    private var audioLogged = false

    /** 最近一次首播延迟（点击→STATE_READY，毫秒；-1 未测） */
    var lastReadyMs: Long = -1L
        private set
    /** 最近一次首播延迟（点击→真正出声，毫秒；-1 未测） */
    var lastAudioMs: Long = -1L
        private set

    fun begin(key: String) {
        startAt = now()
        songKey = key
        readyLogged = false
        audioLogged = false
    }

    /** 返回本次 ready 耗时；重复调用或未 begin 时返回 null */
    fun markReady(): Long? {
        if (startAt <= 0L || readyLogged) return null
        readyLogged = true
        val ms = (now() - startAt).coerceAtLeast(0L)
        lastReadyMs = ms
        return ms
    }

    fun markAudio(): Long? {
        if (startAt <= 0L || audioLogged) return null
        audioLogged = true
        val ms = (now() - startAt).coerceAtLeast(0L)
        lastAudioMs = ms
        return ms
    }

    val song: String get() = songKey
}

/** 播放错误描述（codeName · HTTP 状态 · 异常类），纯逻辑便于单测 */
object TrackError {
    fun describe(codeName: String, httpCode: Int?, causeClass: String): String = buildString {
        append(codeName)
        if (httpCode != null) append(" · HTTP ").append(httpCode)
        if (causeClass.isNotBlank()) append(" · ").append(causeClass)
    }

    fun failText(codeName: String, extra: String = "", httpCode: Int? = null): String = buildString {
        append("播放失败（")
        append(codeName)
        if (httpCode != null) append(" · HTTP ").append(httpCode)
        if (extra.isNotBlank()) append("：").append(extra)
        append("）")
    }
}
