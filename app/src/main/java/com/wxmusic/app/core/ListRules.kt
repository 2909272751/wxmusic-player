package com.wxmusic.app.core

/**
 * v2.3.1：列表 key 与合并的纯逻辑（JVM 单测覆盖）。
 *
 * - [stableKeys]：为带重复项的列表生成「稳定且唯一」的 key —— 不再拼当前下标，
 *   删除中间项后其余项的 key 不变（LazyColumn 的 animateItem 不会整体错位）。
 * - [mergeRecent]：最近播放/历史的「内存 + 磁盘」合并（内存优先，按 key 去重，按时间倒序，限量）。
 */
object ListRules {
    /** 对 [keys] 生成 "key#序号"（第 n 次出现追加 #n），长度与输入一致且互不相同 */
    fun stableKeys(keys: List<String>): List<String> {
        val seen = HashMap<String, Int>(keys.size * 2)
        return keys.map { k ->
            val n = seen[k] ?: 0
            seen[k] = n + 1
            if (n == 0) k else "$k#$n"
        }
    }

    /** 简单的去重（保留首次出现顺序） */
    fun <T> distinctBy(keys: List<String>, items: List<T>): List<T> {
        val seen = HashSet<String>(keys.size * 2)
        val out = ArrayList<T>(items.size)
        for ((i, it) in items.withIndex()) {
            val k = keys.getOrElse(i) { i.toString() }
            if (seen.add(k)) out += it
        }
        return out
    }

    /**
     * 合并两组记录：内存优先（同 key 取 [memory] 的版本），按 [timeOf] 倒序，最多 [max] 条。
     */
    fun <T> mergeRecent(memory: List<T>, disk: List<T>, keyOf: (T) -> String, timeOf: (T) -> Long, max: Int): List<T> {
        if (memory.isEmpty()) return disk.sortedByDescending(timeOf).take(max)
        if (disk.isEmpty()) return memory.sortedByDescending(timeOf).take(max)
        val memKeys = memory.mapTo(HashSet()) { keyOf(it) }
        val out = ArrayList<T>(memory.size + disk.size)
        out += memory
        for (d in disk) if (keyOf(d) !in memKeys) out += d
        return out.sortedByDescending(timeOf).take(max)
    }
}

/**
 * v2.3.1：可取消感知的 runCatching —— [kotlinx.coroutines.CancellationException] 必须原样抛出，
 * 否则协程取消后被 `runCatching` 吞掉，会继续执行回退网络请求（白花积分/拖慢切页）。
 */
inline fun <T> runCatchingCancellable(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: kotlinx.coroutines.CancellationException) {
    throw e
} catch (e: Throwable) {
    Result.failure(e)
}

/**
 * v2.3.1：QQ 音乐 POST 的「签名通道优先、失败回退未签名」决策（纯逻辑，JVM 单测覆盖）。
 * 由 QqClient.postWithFallback 使用：签名响应 req_0.code / 顶层 code 任一非 0 即视为失败。
 */
object PostHandle {
    /** 签名通道的响应码是否可用（code / topCode 均为 0）；任一为 null（解析失败）也视为不可用 */
    fun useSigned(useSign: Boolean, code: Int?, topCode: Int?): Boolean {
        if (!useSign) return false
        if (code == null || topCode == null) return false
        return code == 0 && topCode == 0
    }
}
