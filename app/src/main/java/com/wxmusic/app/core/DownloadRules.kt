package com.wxmusic.app.core

/**
 * v2.3.1：下载任务状态判定的纯逻辑（JVM 单测覆盖），与 data/DownloadManager 的协程归属判断保持一致。
 * - [isOwner]：只有「当前 jobs[key] 仍是本协程」才允许改状态（暂停→立刻继续 / 取消后重试 的旧协程必须放手）。
 * - [enqueueAction]：同一 key 再次入队时该做什么（跳过 / 继续 / 取消后重下）。
 * - [resumeQuality]：续传必须沿用原音质（.part 是同一码流的字节）。
 * - [shouldDropPartial]：全新下载（startAt<=0）要丢弃旧分片。
 */
object DownloadRules {
    /** 任务生命周期状态（与 data/DownloadManager.DownloadStatus 一一对应，避免 core 依赖 data） */
    enum class Kind { QUEUED, RESOLVING, DOWNLOADING, PAUSED, COMPLETED, FAILED, CANCELLED;
        val active: Boolean get() = this == QUEUED || this == RESOLVING || this == DOWNLOADING
    }

    enum class Enqueue { SKIP_ALREADY_DONE, SKIP_IN_FLIGHT, RESUME, RESTART }

    fun isOwner(currentJob: Any?, ownerJob: Any?): Boolean = currentJob != null && currentJob === ownerJob

    fun enqueueAction(existingStatus: Kind?, existingQuality: String, requestedQuality: String): Enqueue = when (existingStatus) {
        null -> Enqueue.RESTART
        Kind.COMPLETED -> Enqueue.SKIP_ALREADY_DONE
        Kind.QUEUED, Kind.RESOLVING, Kind.DOWNLOADING -> Enqueue.SKIP_IN_FLIGHT
        Kind.PAUSED -> if (existingQuality.lowercase() == requestedQuality.lowercase()) Enqueue.RESUME else Enqueue.RESTART
        Kind.FAILED, Kind.CANCELLED -> Enqueue.RESTART
    }

    /** 续传时的目标音质：沿用任务记录的音质（空则用偏好） */
    fun resumeQuality(taskQuality: String, preferred: String): String = taskQuality.ifBlank { preferred }.lowercase()

    fun shouldDropPartial(startAt: Long): Boolean = startAt <= 0L

    /** 失败是否是「地址过期」（可自动刷新后重试） */
    fun isExpiredUrl(message: String?): Boolean {
        val m = message ?: return false
        return m.contains("过期") || m.contains("404")
    }

    /** 进度百分比（0..100），总大小未知时返回 null */
    fun percent(bytes: Long, total: Long): Int? = if (total > 0) ((bytes * 100) / total).toInt().coerceIn(0, 100) else null
}
