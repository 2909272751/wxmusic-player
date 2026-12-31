package com.wxmusic.app.data

import android.content.Context
import com.wxmusic.app.core.PlaybackSnapshot
import com.wxmusic.app.core.Song
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/**
 * 断点续播持久化（应用私有文件，进程被杀/重启后仍可恢复）：
 * - playback_state.json：上次播放的歌曲 / 队列 / 索引 / 模式 / 位置
 * - recent_plays.json：最近播放列表（含时间），首页「最近播放」使用
 * 写入采用「临时文件 + 原子重命名」，避免写到一半被杀导致文件损坏；写入在 IO 线程执行，不阻塞主线程。
 */
class PlaybackStore(private val app: Context) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val stateFile = File(app.filesDir, "playback_state.json")
    private val recentFile = File(app.filesDir, "recent_plays.json")
    private val ioLock = Any()

    fun load(): PlaybackSnapshot? = runCatching {
        if (!stateFile.exists() || stateFile.length() <= 0L) null
        else json.decodeFromString(PlaybackSnapshot.serializer(), stateFile.readText())
    }.getOrNull()

    fun save(snapshot: PlaybackSnapshot) {
        val text = runCatching { json.encodeToString(PlaybackSnapshot.serializer(), snapshot) }.getOrNull() ?: return
        synchronized(ioLock) {
            runCatching {
                val tmp = File(app.filesDir, "playback_state.json.tmp")
                tmp.writeText(text)
                if (!tmp.renameTo(stateFile)) { stateFile.writeText(text); tmp.delete() }
            }
        }
    }

    fun clear() {
        synchronized(ioLock) { runCatching { stateFile.delete() } }
    }

    fun loadRecent(): List<Song> = runCatching {
        if (!recentFile.exists() || recentFile.length() <= 0L) emptyList()
        else json.decodeFromString(ListSerializer(Song.serializer()), recentFile.readText())
    }.getOrDefault(emptyList())

    fun saveRecent(list: List<Song>) {
        val text = runCatching { json.encodeToString(ListSerializer(Song.serializer()), list) }.getOrNull() ?: return
        synchronized(ioLock) {
            runCatching {
                val tmp = File(app.filesDir, "recent_plays.json.tmp")
                tmp.writeText(text)
                if (!tmp.renameTo(recentFile)) { recentFile.writeText(text); tmp.delete() }
            }
        }
    }
}


/** 听歌历史条目（含播放状态，用于推荐与「最近播放」） */
@kotlinx.serialization.Serializable
data class HistoryEntry(
    val song: Song,
    val playedAt: Long = 0L,
    val playCount: Int = 1,
    val completed: Boolean = false,   // 完整听完（≥90%）
    val skipped: Boolean = false      // 听 <15 秒就切走
)

/**
 * 听歌历史持久化（history.json）：最近 200 首，含播放次数/完播/跳过；同时暴露给推荐模块作种子与去重。
 * 写入防抖（1.5 秒合并），不阻塞播放。
 */
class HistoryStore(private val app: Context) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val file = File(app.filesDir, "history.json")
    private val _entries = kotlinx.coroutines.flow.MutableStateFlow<List<HistoryEntry>>(emptyList())
    val entries: kotlinx.coroutines.flow.StateFlow<List<HistoryEntry>> = _entries
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
    private var saveJob: kotlinx.coroutines.Job? = null

    init {
        // 异步加载：不在主线程读 200 条历史 JSON（冷启动零阻塞）
        scope.launch {
            runCatching {
                if (file.exists() && file.length() > 0) {
                    val disk = json.decodeFromString(ListSerializer(HistoryEntry.serializer()), file.readText())
                    // v2.3.0 审计 #6 / v2.3.1：加载完成前可能有新播放记录进来 → 合并（内存优先）而不是整体覆盖，纯逻辑 ListRules.mergeRecent（可单测）
                    _entries.value = com.wxmusic.app.core.ListRules.mergeRecent(_entries.value, disk, { it.song.key }, { it.playedAt }, 200)
                }
            }
        }
    }

    private fun saveSoon() {
        saveJob?.cancel()
        saveJob = scope.launch {
            kotlinx.coroutines.delay(1200)
            val text = runCatching { json.encodeToString(ListSerializer(HistoryEntry.serializer()), _entries.value) }.getOrNull() ?: return@launch
            runCatching {
                val tmp = File(app.filesDir, "history.json.tmp")
                tmp.writeText(text)
                if (!tmp.renameTo(file)) { file.writeText(text); tmp.delete() }
            }
        }
    }

    /** 开始播放一首歌：已有记录则置顶并次数 +1，否则新增 */
    @Synchronized
    fun onPlay(song: Song) {
        if (song.isLocal) return
        val now = System.currentTimeMillis()
        val cur = _entries.value
        val old = cur.firstOrNull { it.song.key == song.key }
        val entry = HistoryEntry(song = song.copy(recordedAt = old?.song?.recordedAt ?: 0L), playedAt = now, playCount = (old?.playCount ?: 0) + 1, completed = old?.completed ?: false, skipped = false)
        _entries.value = (listOf(entry) + cur.filter { it.song.key != song.key }).take(200)
        saveSoon()
    }

    /** 切歌/暂停时结算上一首的收听结果（complete=听完 / skipped=听了很短就切走） */
    @Synchronized
    fun onProgress(key: String, completed: Boolean, skipped: Boolean) {
        val cur = _entries.value
        val idx = cur.indexOfFirst { it.song.key == key }
        if (idx < 0) return
        val e = cur[idx]
        if ((completed && e.completed) || (skipped && e.skipped)) return
        val next = cur.toMutableList()
        next[idx] = e.copy(completed = e.completed || completed, skipped = e.skipped || skipped)
        _entries.value = next
        saveSoon()
    }

    fun clear() { _entries.value = emptyList(); saveSoon() }

    /** 推荐的种子：最近听过的歌（越近权重越高；跳过次数多且未完播的降权，离线本地文件忽略） */
    fun seeds(max: Int = 6): List<Song> = _entries.value.filter { !it.skipped || it.completed }.take(max).map { it.song }

    /** 已听过的歌 key（小集合，用于推荐的多样性/去重可选用） */
    fun listenedKeys(): Set<String> = _entries.value.map { it.song.key }.toHashSet()
}
