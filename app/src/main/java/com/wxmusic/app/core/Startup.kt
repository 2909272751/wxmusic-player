package com.wxmusic.app.core

import android.os.Process
import android.os.SystemClock
import android.util.Log

/**
 * 冷启动分段打点（v1.4.0）：
 * - 以进程创建时刻 [Process.getStartElapsedRealtime]（API 24+）为 0 点，记录 Application.onCreate / Activity.onCreate /
 *   setContent / 首帧 / 首次绘制完成 等节点耗时，输出到 logcat tag [TAG]。
 * - 查看：`adb logcat -d -s WxStartup`；系统口径：`adb shell am start -W`（TotalTime = 首帧）。
 * - 所有 mark 只做一次 elapsedRealtime 差值 + 一行日志，开销可忽略。
 */
object Startup {
    const val TAG = "WxStartup"
    private val startElapsed: Long = runCatching { Process.getStartElapsedRealtime() }.getOrDefault(0L)
        .takeIf { it > 0L } ?: SystemClock.elapsedRealtime()

    @Volatile var firstFrameMs: Long = -1L
        private set
    @Volatile var fullyDrawnMs: Long = -1L
        private set

    /** 距进程启动的毫秒数 */
    fun sinceStart(): Long = (SystemClock.elapsedRealtime() - startElapsed).coerceAtLeast(0L)

    /** 记录一个节点并打日志，返回距进程启动的毫秒数 */
    fun mark(name: String): Long {
        val t = sinceStart()
        if (name == "first_frame" && firstFrameMs < 0) firstFrameMs = t
        if (name == "fully_drawn" && fullyDrawnMs < 0) fullyDrawnMs = t
        Log.i(TAG, "$name +${t}ms")
        return t
    }
}
