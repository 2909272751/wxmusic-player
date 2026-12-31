package com.wxmusic.app.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.provider.MediaStore
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.wxmusic.app.MainActivity
import com.wxmusic.app.R
import com.wxmusic.app.core.ApiException
import com.wxmusic.app.core.Quality
import com.wxmusic.app.core.ResolvedUrl
import com.wxmusic.app.core.Song
import com.wxmusic.app.core.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class DownloadStatus { QUEUED, RESOLVING, DOWNLOADING, PAUSED, COMPLETED, FAILED, CANCELLED;
    /** v2.3.1：映射到纯逻辑层 DownloadRules.Kind（避免 core 依赖 data） */
    fun toKind(): com.wxmusic.app.core.DownloadRules.Kind = com.wxmusic.app.core.DownloadRules.Kind.valueOf(name)
}

data class DownloadTask(
    val key: String,
    val song: Song,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val bytes: Long = 0L,
    val total: Long = 0L,          // 0 表示未知（服务器未给 Content-Length）
    val quality: String = "",      // 实际下载的音质（解析结果）
    val requestedQuality: String = "", // 用户选择的偏好音质（重试/续传沿用）
    val ext: String = "",
    val error: String = "",
    val speedBps: Long = 0L,
    val savedPath: String = "",    // 下载完成后的本地路径
    val savedUri: String = ""
) {
    val progress: Float get() = if (total > 0) (bytes.toFloat() / total).coerceIn(0f, 1f) else 0f
    val active: Boolean get() = status == DownloadStatus.QUEUED || status == DownloadStatus.RESOLVING || status == DownloadStatus.DOWNLOADING
    val paused: Boolean get() = status == DownloadStatus.PAUSED
}

/**
 * 下载管理器（进程级单例，由 WxApp 创建；DownloadService 负责前台保活与通知栏进度）。
 * - 解析地址（按偏好音质，FLAC 优先，自动降级 320K / 128K）
 * - 支持 进度 / 暂停 / 继续（断点续传）/ 取消 / 重试
 * - 保存到 Music/万象点歌台/歌手 - 歌名.flac（Android 10+ 走 MediaStore 分区存储，下载中 IS_PENDING=1，完成后可见）
 * - 公共目录写入失败时（Android 9 及以下 / 部分 ROM）回退到应用私有 downloads 目录
 */
class DownloadManager private constructor(private val app: Context) {

    companion object {
        private const val TAG = "DownloadManager"
        const val CHANNEL_ID = "wx_download"
        const val NOTIF_ID = 0x1001

        @Volatile private var inst: DownloadManager? = null
        fun get(ctx: Context): DownloadManager = inst ?: synchronized(this) {
            inst ?: DownloadManager(ctx.applicationContext).also { inst = it }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http: OkHttpClient = Http.forDownload()

    private val _tasks = MutableStateFlow<List<DownloadTask>>(emptyList())
    val tasks: StateFlow<List<DownloadTask>> = _tasks.asStateFlow()

    lateinit var library: LibraryStore
    lateinit var repo: SearchRepository
    lateinit var settings: SettingsStore
    var onNotify: ((String, Boolean) -> Unit)? = null

    private val jobs = ConcurrentHashMap<String, Job>()
    private val calls = ConcurrentHashMap<String, Call>()
    private val currentCallOwner = ConcurrentHashMap<String, Job>()
    private val sinks = ConcurrentHashMap<String, Sink>()
    private val urlRefreshed = ConcurrentHashMap<String, Boolean>()   // 已为某任务刷新过一次过期地址
    private val notifJobLock = Any()
    private var notifJob: Job? = null

    // ------------------------------------------------------------ public API

    fun hasActive(): Boolean = _tasks.value.any { it.active }

    fun activeTasks(): List<DownloadTask> = _tasks.value.filter { it.active }

    /** 用户为某首歌单独选的音质（下载优先用；null 用默认下载音质） */
    @Volatile var qualityOverride: ((Song) -> String?)? = null

    fun enqueue(song: Song, preferredQuality: String, requestedQuality: String? = null) {
        if (song.isLocal) return
        val key = song.key
        val reqQ = (requestedQuality ?: preferredQuality).lowercase()
        val existing = _tasks.value.firstOrNull { it.key == key }
        if (existing != null) {
            // v2.3.1：入队决策抽成纯逻辑 DownloadRules.enqueueAction（JVM 单测覆盖）
            when (com.wxmusic.app.core.DownloadRules.enqueueAction(existing.status.toKind(), existing.requestedQuality, reqQ)) {
                com.wxmusic.app.core.DownloadRules.Enqueue.SKIP_ALREADY_DONE -> { onNotify?.invoke("《${song.title}》已下载到手机", false); return }
                com.wxmusic.app.core.DownloadRules.Enqueue.SKIP_IN_FLIGHT -> { onNotify?.invoke("《${song.title}》正在下载中", false); return }
                // 已暂停且音质相同：继续；选了不同音质：取消后按新音质重新下载
                com.wxmusic.app.core.DownloadRules.Enqueue.RESUME -> { resume(key); return }
                com.wxmusic.app.core.DownloadRules.Enqueue.RESTART -> if (existing.active || existing.status == DownloadStatus.PAUSED || existing.status == DownloadStatus.FAILED) cancel(key)
            }
        }
        // 本地已有同名文件：直接标记完成，不重复下载、不扣积分
        val localHit = library.findLocalFor(song)
        if (localHit != null) {
            upsert(DownloadTask(key, song, DownloadStatus.COMPLETED, bytes = localHit.localSize, total = localHit.localSize, quality = localHit.localQuality, savedPath = localHit.localPath, savedUri = localHit.localUri))
            onNotify?.invoke("本地已有《${song.title}》，无需重复下载", false)
            return
        }
        urlRefreshed.remove(key)
        // 显式指定的音质优先；否则沿用「播放页逐曲首选」，再否则用设置里的默认下载音质
        val prefQ = requestedQuality?.lowercase() ?: reqQ
        // 记住歌曲声明可用的音质，解析时只尝试这些档位（避免白花积分）
        repo.rememberSong(song)
        upsert(DownloadTask(key, song, DownloadStatus.QUEUED, quality = Quality.badge(prefQ), requestedQuality = prefQ))
        ensureService()
        jobs[key] = scope.launch { runTask(key, song, prefQ, startAt = 0L) }
    }

    /** 批量下载（专辑/歌单/推荐列表）：跳过本地文件与已存在的任务，逐个入队（并发由调度限制） */
    fun enqueueAll(songs: List<Song>, preferredQuality: String? = null) {
        val q = preferredQuality ?: settings.state.value.downloadQuality
        for (s in songs) if (!s.isLocal) enqueue(s, q)
    }

    /** 暂停：取消网络请求，已下载的部分保留（私有目录 .part 可续传；公共目录 MediaStore pending 记录重新打开时从头写） */
    fun pause(key: String) {
        val t = _tasks.value.firstOrNull { it.key == key } ?: return
        if (!t.active) return
        jobs.remove(key)?.cancel()
        calls.remove(key)?.cancel()
        sinks.remove(key)?.close(commit = false)
        update(key) { it.copy(status = DownloadStatus.PAUSED, speedBps = 0) }
        syncNotification()
    }

    /** 继续（私有目录 .part 用 Range 断点续传） */
    fun resume(key: String) {
        val t = _tasks.value.firstOrNull { it.key == key } ?: return
        if (t.status != DownloadStatus.PAUSED) return
        update(key) { it.copy(status = DownloadStatus.QUEUED, error = "") }
        ensureService()
        val prefQ = com.wxmusic.app.core.DownloadRules.resumeQuality(t.requestedQuality, qualityOverride?.invoke(t.song) ?: settings.state.value.downloadQuality)
        // 续传必须沿用同一音质（.part 是已解析档位的字节流）
        update(key) { it.copy(requestedQuality = prefQ, quality = Quality.badge(prefQ)) }
        jobs[key] = scope.launch { runTask(key, t.song, prefQ, startAt = t.bytes) }
    }

    /** 取消：停止下载并清理临时文件/记录 */
    fun cancel(key: String) {
        jobs.remove(key)?.cancel()
        calls.remove(key)?.cancel()
        sinks.remove(key)?.close(commit = false, delete = true)
        _tasks.update { list -> list.filter { it.key != key } }
        syncNotification()
    }

    fun remove(key: String) {
        val t = _tasks.value.firstOrNull { it.key == key } ?: return
        if (t.active || t.status == DownloadStatus.PAUSED) cancel(key) else { _tasks.update { list -> list.filter { it.key != key } }; syncNotification() }
    }

    fun retry(key: String) {
        val t = _tasks.value.firstOrNull { it.key == key } ?: return
        val q = t.requestedQuality.ifBlank { settings.state.value.downloadQuality }
        cancel(key)
        enqueue(t.song, q, q)
    }

    /** 用户为某个（暂停/失败/已完成）任务改选下载音质：取消旧任务并按新音质重新下载 */
    fun redownload(key: String, newQuality: String) {
        val t = _tasks.value.firstOrNull { it.key == key } ?: return
        cancel(key)
        enqueue(t.song, newQuality, newQuality)
    }

    fun clearFinished() {
        _tasks.value = _tasks.value.filter { !it.status.isFinished() }
        syncNotification()
    }

    fun shutdown() {
        scope.cancel()
    }

    // ------------------------------------------------------------ internals

    private fun DownloadStatus.isFinished(): Boolean = this == DownloadStatus.COMPLETED || this == DownloadStatus.FAILED || this == DownloadStatus.CANCELLED

    private fun upsert(t: DownloadTask) {
        // v2.3.0 审计 #9：主线程（暂停/取消）与 IO 线程（进度）并发改任务表 → 用 CAS 循环（update）代替读-改-写
        _tasks.update { list -> list.filter { it.key != t.key } + t }
    }

    private fun update(key: String, f: (DownloadTask) -> DownloadTask) {
        _tasks.update { list -> list.map { if (it.key == key) f(it) else it } }
    }

    private fun ensureService() {
        try {
            val i = Intent(app, DownloadService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ContextCompat.startForegroundService(app, i) else app.startService(i)
        } catch (e: Exception) {
            Log.w(TAG, "start DownloadService failed", e)
        }
        synchronized(notifJobLock) {
            if (notifJob == null || notifJob?.isActive != true) {
                notifJob = scope.launch {
                    while (isActive) {
                        DownloadService.postProgress(app, this@DownloadManager)
                        if (!hasActive()) break
                        delay(700)
                    }
                }
            }
        }
    }

    private fun syncNotification() {
        DownloadService.postProgress(app, this)
        if (!hasActive()) {
            synchronized(notifJobLock) { notifJob?.cancel(); notifJob = null }
            try { app.stopService(Intent(app, DownloadService::class.java)) } catch (_: Exception) {}
        }
    }

    // v2.3.0 审计 #13：并发上限 3 —— enqueueAll 一次入队 100 首时不再同时发 100 个解析请求/文件流
    private val dlGate = kotlinx.coroutines.sync.Semaphore(3)

    private suspend fun runTask(key: String, song: Song, preferredQuality: String, startAt: Long) {
        try {
            dlGate.withPermit { runTaskInner(key, song, preferredQuality, startAt) }
        } catch (e: CancellationException) {
            if (jobs[key] !== coroutineContext[Job]) return
            val cur = _tasks.value.firstOrNull { it.key == key }
            if (cur != null && cur.status != DownloadStatus.PAUSED && cur.status != DownloadStatus.CANCELLED) {
                update(key) { it.copy(status = DownloadStatus.CANCELLED) }
            }
        } finally {
            if (jobs[key] === coroutineContext[Job]) jobs.remove(key)
            if (calls[key] == null || currentCallOwner[key] === coroutineContext[Job]) calls.remove(key)
            if (!hasActive()) syncNotification()
        }
    }

    private suspend fun runTaskInner(key: String, song: Song, preferredQuality: String, startAt: Long) {
        try {
            update(key) { it.copy(status = DownloadStatus.RESOLVING, error = "", bytes = startAt) }
            var r: ResolvedUrl
            repo.rememberQqSong(song)
            try {
                r = repo.resolve(song.source, song.id, preferredQuality)
            } catch (e: ApiException) {
                if (e.isAuth || !e.retryable) throw e
                // 解析失败（可能缓存地址刚失效）强制重新解析一次
                r = repo.resolve(song.source, song.id, preferredQuality, force = true)
            }
            val qmc = r.encryption == "qmc" && r.ekey.isNotBlank()
            // 加密高档位（酷我母带/全景声）下载后解密为明文 FLAC，保存为 .flac；
            // 其余按解析到的真实格式扩展名（酷狗 hires/flac → .flac（响应 ext=flac），网易云 hires → .flac（魔数），汽水 320k → .m4a）
            val realExt = r.ext.lowercase()
            val ext = when {
                qmc -> "flac"
                realExt.isNotBlank() && realExt != "mflac" && realExt != "m4s" -> realExt
                r.url.substringBefore('?').lowercase().let { it.endsWith(".m4s") } -> "m4s"
                else -> Text.guessExt(r.url, r.type, r.quality)
            }
            val quality = r.quality.ifBlank { preferredQuality }
            if (song.source == com.wxmusic.app.core.Src.QQ_ACCT) repo.lastQqDowngrade?.let { onNotify?.invoke("《${song.title}》$it", false) }
            else if (r.note.isNotBlank()) onNotify?.invoke("《${song.title}》${r.note}", false)
            // 实际音质与所选不同 → 明确提示实际下载到的音质
            if (r.note.isBlank() && quality.lowercase() != preferredQuality.lowercase() && QualityRole.isDowngrade(preferredQuality, quality)) {
                onNotify?.invoke("《${song.title}》已自动降级为 ${com.wxmusic.app.core.Quality.badge(quality)}（所选 ${com.wxmusic.app.core.Quality.badge(preferredQuality)} 不可用）", false)
            }
            update(key) { it.copy(status = DownloadStatus.DOWNLOADING, quality = quality, ext = ext, total = r.size) }
            // 实际音质与所选不同 → 在任务上标注「已降级」（界面显示所选 → 实际），并提示
            if (r.note.isNotBlank() && quality.lowercase() != preferredQuality.lowercase()) {
                update(key) { it.copy(error = "") }
            }
            // 封面离线缓存（失败不影响下载）
            cacheCover(song)
            val sink = openSink(song, ext, quality)
            sinks[key] = sink
            // v2.3.0 审计 #10：全新入队（startAt == 0）时丢弃旧 .part —— 换音质重下时旧分片属于另一条码流，Range 续传会拼出坏文件
            val dropPartial = com.wxmusic.app.core.DownloadRules.shouldDropPartial(startAt)
            if (dropPartial) runCatching { sink.deletePartial() }
            val resumeFrom = if (dropPartial) 0L else when (sink) {
                is PublicSink -> sink.partLength()
                is PrivateSink -> sink.partLength()
            }
            val size = downloadWithResume(key, r, sink, resumeFrom)
            // v2.3.0 审计 #11：下载完成但已非当前任务（取消/重试替换）→ 放弃提交，避免遗留幽灵文件
            if (jobs[key] !== coroutineContext[Job]) { runCatching { sink.close(commit = false, delete = true) }; return }
            sinks.remove(key)
            update(key) { it.copy(bytes = size, speedBps = 0) }
            val (uri, path, finalSize) = sink.commit()
            if (jobs[key] !== coroutineContext[Job]) return
            library.putLocalMeta(song, path, uri, finalSize, quality)
            library.refreshLocal()
            update(key) { it.copy(status = DownloadStatus.COMPLETED, bytes = finalSize, total = finalSize, speedBps = 0, savedPath = path, savedUri = uri) }
            onNotify?.invoke("已下载到手机：${song.title}（${Text.fmtSize(finalSize)}，离线播放 0 积分）", false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            sinks.remove(key)?.close(commit = false)
            val expired = e is IOException && (e.message?.contains("过期") == true || e.message?.contains("404") == true)
            val msg = when {
                // v2.2.3：QQ 登录过期给明确指引（不吞原因）
                e is ApiException && e.isAuth && song.source == com.wxmusic.app.core.Src.QQ_ACCT ->
                    "需重新登录 QQ：设置 → QQ 音乐账号（${e.msg}）"
                e is ApiException -> e.msg
                // 地址过期：作废该曲地址缓存，提示用户点重试（重试会自动重新解析，已下载部分保留）
                expired && urlRefreshed[key] != true -> {
                    urlRefreshed[key] = true
                    repo.invalidateUrl(song.source, song.id)
                    // 重新解析并自动继续（携带已下载字节断点续传）；finally 里只清理本协程自己的 job/call，不会误删新任务
                    val next = runCatching { repo.resolve(song.source, song.id, preferredQuality, force = true) }.getOrNull()
                    // v2.3.0 审计 #12：解析期间用户可能已暂停/取消 → 不再覆盖状态、不弹失败
                    if (jobs[key] !== coroutineContext[Job]) return
                    val have = _tasks.value.firstOrNull { it.key == key }?.bytes ?: 0L
                    if (next != null && have > 0 && jobs[key] === coroutineContext[Job]) {
                        update(key) { it.copy(status = DownloadStatus.QUEUED, error = "") }
                        jobs[key] = scope.launch { runTask(key, song, preferredQuality, startAt = have) }
                        throw CancellationException("refreshed")
                    }
                    "下载地址已过期，已自动刷新，请点重试继续"
                }
                e is IOException -> "网络错误（${e.javaClass.simpleName}：${e.message ?: "无详情"}）"
                else -> "${e.javaClass.simpleName}：${e.message ?: "下载失败"}"
            }
            if (jobs[key] !== coroutineContext[Job]) return
            update(key) { it.copy(status = DownloadStatus.FAILED, error = msg, speedBps = 0) }
            onNotify?.invoke("下载失败：${song.title} · $msg", true)
        }
        // finally 清理移到外层 runTask（包住 Semaphore 许可释放）
    }

    private suspend fun cacheCover(song: Song) {
        val art = song.artwork
        if (art.isBlank() || !art.startsWith("http")) return
        val f = library.coverFile(song)
        if (f.exists() && f.length() > 0) return
        try {
            val req = Request.Builder().url(art).header("User-Agent", com.wxmusic.app.data.ApiClient.UA).header("Referer", "https://music.163.com/").build()
            http.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val bytes = resp.body?.bytes()
                    if (bytes != null && bytes.isNotEmpty()) f.writeBytes(bytes)
                }
            }
        } catch (_: Exception) {
        }
    }

    // --------------------------------------------------------------- sinks

    private sealed class Sink {
        @Volatile var wrote: Long = 0
        abstract fun close(commit: Boolean, delete: Boolean = false)
        /** v2.3.0：丢弃遗留的分片文件（换音质重新下载前调用） */
        open fun deletePartial() {}
        /** 收尾并返回 (uri, path, size)；成功提交后才算完成 */
        abstract suspend fun commit(): Triple<String, String, Long>
    }

    /**
     * 公共 Music/万象点歌台/（Android 10+）：
     * - 下载期间写应用私有临时文件（支持 Range 断点续传），完成后一次性写入 MediaStore 公共音频库并清除 IS_PENDING
     * - 同名文件去重：MediaStore 已有同名记录时复用该记录（覆盖内容并通过 IS_PENDING 让系统重新索引）
     */
    private inner class PublicSink(val song: Song, val ext: String, val quality: String) : Sink() {
        private val resolver = app.contentResolver
        private val displayPath: String = library.publicDisplayPath(song, ext)
        private val fileName = library.fileNameFor(song, ext)
        private val tmp: File = File(File(app.cacheDir, "dl_tmp").apply { mkdirs() }, Text.norm(song.artist + song.title).take(48) + "_" + (song.key.hashCode() and 0x7fffffff) + "." + ext + ".part")
        private var stream: OutputStream? = null

        override fun close(commit: Boolean, delete: Boolean) {
            try { stream?.flush() } catch (_: Exception) {}
            try { stream?.close() } catch (_: Exception) {}
            stream = null
            if (delete) tmp.delete()
        }

        fun partLength(): Long = if (tmp.exists()) tmp.length() else 0L
        override fun deletePartial() { runCatching { tmp.delete() } }
        fun tmpFile(): File = tmp

        fun openWrite(append: Boolean): OutputStream {
            tmp.parentFile?.mkdirs()
            if (!append) tmp.delete()
            wrote = if (append) tmp.length() else 0L
            val s = FileOutputStream(tmp, append)
            stream = s
            return s
        }

        override suspend fun commit(): Triple<String, String, Long> {
            close(commit = true)
            val size = tmp.length()
            val uri = withContext(Dispatchers.IO) { publishToMediaStore(song, fileName, ext, tmp, size) }
            tmp.delete()
            return Triple(uri, displayPath, size)
        }

        private fun publishToMediaStore(song: Song, fileName: String, ext: String, src: File, size: Long): String {
            val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val rel = library.publicRelDir()
            var target: Uri? = null
            resolver.query(collection, arrayOf(MediaStore.Audio.Media._ID), "${MediaStore.Audio.Media.RELATIVE_PATH}=? AND ${MediaStore.Audio.Media.DISPLAY_NAME}=?", arrayOf(rel, fileName), null)?.use { c ->
                if (c.moveToFirst()) target = android.content.ContentUris.withAppendedId(collection, c.getLong(0))
            }
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Audio.Media.MIME_TYPE, Text.mimeFor(ext))
                put(MediaStore.Audio.Media.TITLE, song.title)
                put(MediaStore.Audio.Media.ARTIST, song.artist)
                put(MediaStore.Audio.Media.ALBUM, song.album.ifBlank { "聚合音乐" })
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val uri: Uri = if (target != null) {
                // 复用已有记录：先标记 pending，写入新内容后再解除
                resolver.update(target!!, values, null, null)
                target!!
            } else {
                values.put(MediaStore.Audio.Media.RELATIVE_PATH, rel)
                val u = resolver.insert(collection, values) ?: throw IOException("无法在 Music/${LibraryStore.ALBUM_DIR} 创建文件")
                target = u
                u
            }
            try {
                resolver.openOutputStream(uri, "wt")?.use { out -> src.inputStream().use { input -> input.copyTo(out, 256 * 1024) } }
                    ?: throw IOException("无法写入公共音乐库")
            } catch (e: Exception) {
                // 旧记录写入失败：删除后重新插入
                runCatching { resolver.delete(uri, null, null) }
                throw IOException("写入 Music/${LibraryStore.ALBUM_DIR} 失败：${e.message}")
            }
            val done = ContentValues().apply {
                put(MediaStore.Audio.Media.IS_PENDING, 0)
                put(MediaStore.Audio.Media.SIZE, size)
            }
            resolver.update(uri, done, null, null)
            return uri.toString()
        }
    }

    /** 应用私有 downloads/（Android 9 及以下或公共目录不可写时兜底；.part 支持 Range 续传） */
    private inner class PrivateSink(val song: Song, val ext: String, val quality: String) : Sink() {
        private val file: File = library.privateFile(song, ext)
        private val part: File = File(file.parentFile, ".${file.name}.part")
        private var stream: OutputStream? = null
        private val displayPath: String = "私有目录/downloads/${file.name}"

        fun partLength(): Long = if (part.exists()) part.length() else 0L
        override fun deletePartial() { runCatching { part.delete() } }

        fun openWrite(append: Boolean): OutputStream {
            part.parentFile?.mkdirs()
            if (!append) part.delete()
            wrote = if (append) part.length() else 0L
            val s = FileOutputStream(part, append)
            stream = s
            return s
        }

        override fun close(commit: Boolean, delete: Boolean) {
            try { stream?.flush() } catch (_: Exception) {}
            try { stream?.close() } catch (_: Exception) {}
            stream = null
            if (delete) part.delete()
        }

        override suspend fun commit(): Triple<String, String, Long> {
            close(commit = true)
            if (file.exists()) file.delete()
            if (!part.renameTo(file)) {
                part.copyTo(file, overwrite = true)
                part.delete()
            }
            return Triple(Uri.fromFile(file).toString(), "private:" + file.name, file.length())
        }
    }

    private fun openSink(song: Song, ext: String, quality: String): Sink {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                // 公共目录可用性探测：尝试查询 MediaStore（无权限/不可用时抛异常 → 回退私有目录）
                val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                app.contentResolver.query(collection, arrayOf(MediaStore.Audio.Media._ID), null, null, null)?.close()
                return PublicSink(song, ext, quality)
            } catch (e: Exception) {
                Log.w(TAG, "public sink unavailable, fallback to private dir", e)
            }
        }
        return PrivateSink(song, ext, quality)
    }

    /**
     * 以 Range 续传方式下载到临时文件（公共 sink 写 cache/dl_tmp；私有 sink 写 downloads/.part），返回文件总大小。
     * 暂停/取消通过 call.cancel() 中断：已下载的 .part 保留，继续时带 Range 头断点续传；若服务器不支持 Range（返回 200）则从头覆盖。
     */
    private suspend fun downloadWithResume(key: String, r: ResolvedUrl, sink: Sink, startAt: Long): Long {
        var resumeFrom = startAt.coerceAtLeast(0L)
        var attempt = 0
        while (true) {
            attempt++
            val rb = Request.Builder().url(r.url).header("User-Agent", com.wxmusic.app.data.ApiClient.UA)
            refererFor(r.url).takeIf { it.isNotBlank() }?.let { rb.header("Referer", it) }
            if (resumeFrom > 0) rb.header("Range", "bytes=$resumeFrom-")
            val call = http.newCall(rb.build())
            calls[key] = call
            coroutineContext[Job]?.let { currentCallOwner[key] = it }
            try {
                val rs: Response = call.await()
                rs.use { resp ->
                    if (resp.code == 416) {
                        update(key) { it.copy(bytes = resumeFrom, total = resumeFrom) }
                        return resumeFrom
                    }
                    if (!resp.isSuccessful) {
                        val hint = when (resp.code) {
                            403, 410 -> "下载地址已过期"
                            404 -> "资源不存在"
                            else -> "CDN 返回 HTTP ${resp.code}"
                        }
                        throw IOException(hint)
                    }
                    val body = resp.body ?: throw IOException("下载响应为空")
                    val append = resumeFrom > 0 && resp.code == 206
                    val cl = body.contentLength()
                    val total = if (resp.code == 206) resumeFrom + cl else if (cl > 0) cl else 0L
                    var written: Long
                    val out: OutputStream = when (sink) {
                        is PublicSink -> sink.openWrite(append)
                        is PrivateSink -> sink.openWrite(append)
                    }
                    written = sink.wrote
                    // QMC 加密流（酷我母带/全景声）：边下载边按文件偏移 XOR 解密，落盘即明文 FLAC；续传的 .part 已是解密后的明文，偏移从 written 起
                    val cipher: com.wxmusic.app.core.QmcCipher? = if (r.encryption == "qmc" && r.ekey.isNotBlank()) com.wxmusic.app.core.QmcCrypto.cipherFromEkey(r.ekey) else null
                    update(key) { it.copy(bytes = written, total = total) }
                    val buf = ByteArray(128 * 1024)
                    val src = body.byteStream()
                    var lastReport = System.currentTimeMillis()
                    var lastBytes = written
                    while (true) {
                        if (call.isCanceled()) throw CancellationException("cancelled")
                        val n = src.read(buf)
                        if (n < 0) break
                        if (n == 0) continue
                        if (cipher != null) cipher.decrypt(buf, 0, n, written.toInt())
                        out.write(buf, 0, n)
                        written += n
                        sink.wrote = written
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= 300) {
                            val speed = ((written - lastBytes) * 1000.0 / (now - lastReport)).toLong()
                            update(key) { it.copy(bytes = written, speedBps = speed) }
                            lastReport = now
                            lastBytes = written
                        }
                    }
                    out.flush()
                    if (written < 4096) throw IOException("下载内容过小（$written 字节），可能地址已失效")
                    if (total > 0 && written < total) {
                        // 连接提前断开：保留已写部分，续传一次
                        throw IOException("下载不完整（$written/$total）")
                    }
                    update(key) { it.copy(bytes = written, speedBps = 0) }
                    return written
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                if (call.isCanceled()) throw CancellationException("paused")
                if (attempt >= 2) throw e
                // 网络抖动 / 提前断开：保留已写部分，本次带 Range 续传
                resumeFrom = when (sink) {
                    is PublicSink -> sink.partLength()
                    is PrivateSink -> sink.partLength()
                }
            } finally {
                calls.remove(key, call)
            }
        }
    }

    /** B站 CDN 不带 Referer 会返回 403；网易云/酷我/咪咕/JOOX/汽水/酷狗实测任意 UA 均可直连 */
    private fun refererFor(url: String): String = when {
        url.contains("bilivideo.com") || url.contains("bilibili.com") || url.contains("hdslb.com") -> "https://www.bilibili.com/"
        url.contains("music.126.net") || url.contains("126.net") -> "https://music.163.com/"
        url.contains("qqmusic.qq.com") || url.contains("qq.com") -> "https://y.qq.com/"
        else -> ""
    }
}

/** OkHttp Call → 可取消挂起 */
private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { runCatching { cancel() } }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (cont.isActive) cont.resumeWithException(e)
        }
        override fun onResponse(call: Call, response: Response) {
            if (cont.isActive) cont.resume(response) else response.close()
        }
    })
}

/** 下载前台服务：保活 + 通知栏进度（带 暂停/取消 动作） */
class DownloadService : Service() {
    companion object {
        private const val TAG = "DownloadService"

        fun ensureChannel(ctx: Context): NotificationManager {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(DownloadManager.CHANNEL_ID) == null) {
                val ch = NotificationChannel(DownloadManager.CHANNEL_ID, "下载进度", NotificationManager.IMPORTANCE_LOW)
                ch.description = "显示歌曲下载到手机的进度"
                ch.setShowBadge(false)
                ch.enableVibration(false)
                nm.createNotificationChannel(ch)
            }
            return nm
        }

        fun postProgress(ctx: Context, dm: DownloadManager) {
            try {
                val nm = ensureChannel(ctx)
                val active = dm.activeTasks()
                if (active.isEmpty()) { nm.cancel(DownloadManager.NOTIF_ID); return }
                val first = active.first()
                val count = active.size
                val sumBytes = active.sumOf { it.bytes }
                val sumTotal = active.sumOf { it.total }
                val downloading = active.any { it.status == DownloadStatus.DOWNLOADING }
                val pct = com.wxmusic.app.core.DownloadRules.percent(sumBytes, sumTotal) ?: 0
                val title = if (count == 1) "正在下载：${first.song.title}" else "正在下载 $count 首歌 · $pct%"
                val sub = when (first.status) {
                    DownloadStatus.RESOLVING -> "正在解析播放地址…"
                    DownloadStatus.QUEUED -> "准备中…"
                    else -> {
                        val sp = if (first.speedBps > 0) " · " + Text.fmtSize(first.speedBps) + "/s" else ""
                        val q = first.quality.uppercase() + if (first.ext.isNotBlank()) " · " + first.ext.uppercase() else ""
                        if (count == 1) "$q · ${Text.fmtSize(first.bytes)}${if (first.total > 0) " / " + Text.fmtSize(first.total) else ""}$sp"
                        else "总计 ${Text.fmtSize(sumBytes)}${if (sumTotal > 0) " / " + Text.fmtSize(sumTotal) else ""}$sp"
                    }
                }
                val contentIntent = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                val pauseIntent = PendingIntent.getService(ctx, 1, Intent(ctx, DownloadService::class.java).setAction(ACTION_PAUSE_ALL), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                val cancelIntent = PendingIntent.getService(ctx, 2, Intent(ctx, DownloadService::class.java).setAction(ACTION_CANCEL_ALL), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                val b = NotificationCompat.Builder(ctx, DownloadManager.CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_stat_download)
                    .setContentTitle(title)
                    .setContentText(sub)
                    .setContentIntent(contentIntent)
                    .setOnlyAlertOnce(true)
                    .setOngoing(true)
                    .setSilent(true)
                    .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                    .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                    .setPriority(NotificationCompat.PRIORITY_LOW)
                    .addAction(R.drawable.ic_stat_pause, "全部暂停", pauseIntent)
                    .addAction(R.drawable.ic_stat_close, "全部取消", cancelIntent)
                if (!downloading || sumTotal <= 0) b.setProgress(0, 0, true) else b.setProgress(100, pct, false)
                nm.notify(DownloadManager.NOTIF_ID, b.build())
            } catch (e: Exception) {
                Log.w(TAG, "postProgress failed", e)
            }
        }

        const val ACTION_PAUSE_ALL = "com.wxmusic.app.action.DOWNLOAD_PAUSE_ALL"
        const val ACTION_CANCEL_ALL = "com.wxmusic.app.action.DOWNLOAD_CANCEL_ALL"
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val dm = DownloadManager.get(this)
        when (intent?.action) {
            ACTION_CANCEL_ALL -> dm.activeTasks().forEach { dm.cancel(it.key) }
            ACTION_PAUSE_ALL -> dm.activeTasks().forEach { dm.pause(it.key) }
            else -> {
                ensureChannel(this)
                val n: Notification = NotificationCompat.Builder(this, DownloadManager.CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_stat_download).setContentTitle("正在准备下载…").setOngoing(true).setSilent(true)
                    .setPriority(NotificationCompat.PRIORITY_LOW).build()
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        ServiceCompat.startForeground(this, DownloadManager.NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                    } else startForeground(DownloadManager.NOTIF_ID, n)
                } catch (e: Exception) {
                    Log.w(TAG, "startForeground failed", e)
                }
            }
        }
        if (!dm.hasActive()) {
            try { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
            stopSelf()
        }
        return START_NOT_STICKY
    }
}
