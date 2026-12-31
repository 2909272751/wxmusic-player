package com.wxmusic.app.player

import android.net.Uri
import android.os.Bundle
import android.support.v4.media.RatingCompat
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.HeartRating
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.wxmusic.app.WxApp
import com.wxmusic.app.core.ShuffleNav
import com.wxmusic.app.core.ApiException
import com.wxmusic.app.core.LrcLine
import com.wxmusic.app.core.LrcParser
import com.wxmusic.app.core.PlayMode
import com.wxmusic.app.core.PlaybackRestore
import com.wxmusic.app.core.PlaybackSnapshot
import com.wxmusic.app.core.MediaExtrasCodec
import com.wxmusic.app.core.Quality
import com.wxmusic.app.core.ResolvedUrl
import com.wxmusic.app.core.Song
import com.wxmusic.app.data.ApiClient
import com.wxmusic.app.data.MediaHttpFactory
import com.wxmusic.app.data.MediaIds
import com.wxmusic.app.data.PlaybackStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 播放控制器：包装 Media3 ExoPlayer（直连 CDN 播放），负责
 * - 队列管理（顺序 / 单曲循环 / 随机；随机使用洗牌序并保留可预测的“上一首”）
 * - 播放地址解析（缓存 240s；命中本地已下载文件 0 积分；失败自动降级音质）
 * - 歌词加载（缓存 1 小时）与逐行同步索引
 * - 本地已下载文件优先播放（0 积分、离线可播）
 * - 播放失败：402/403 等视为地址失效 → 强制重新解析一次；仍失败 → 尝试队列里同名歌曲的其他源候选 → 提示带错误信息
 * 进程内单例（WxApp.playback），PlaybackService 的 MediaSession 直接驱动同一个 ExoPlayer。
 */
@OptIn(UnstableApi::class)
class PlaybackController(private val app: WxApp) {
    companion object {
        private const val TAG = "PlaybackController"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /**
     * v2.0.5 P0 修复：ExoPlayer 创建于主线程，任何 `player.*` 访问必须在主线程（否则
     * `IllegalStateException: Player is accessed on the wrong thread`）。
     * 后台协程（歌词 IO、withContext(Default) 之后等）统一走 [onPlayerThread] 切回主线程。
     * 注意：这里用 Looper.getMainLooper() 判定，不先触碰 `player`（避免懒创建落在错误线程）。
     */
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private inline fun onPlayerThread(crossinline block: () -> Unit) {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) block()
        else mainHandler.post { block() }
    }

    init {
        // v2.0.4：入库（收藏）状态变化时刷新媒体元数据（ColorOS 心形），只在变化时触发、不每帧
        // （collect 在 scope = Main 上；refreshMetadataForCurrent 自身再做线程保护）
        scope.launch {
            app.store.records.collect {
                if (_current.value != null) refreshMetadataForCurrent()
            }
        }
    }

    // ------------------------------------------------------------------ state

    data class LyricState(
        val raw: String = "",
        val lines: List<LrcLine> = emptyList(),
        val plain: String = "",
        val loading: Boolean = false,
        val error: String = ""
    )

    private val _queue = MutableStateFlow<List<Song>>(emptyList())
    val queue: StateFlow<List<Song>> = _queue.asStateFlow()

    private val _index = MutableStateFlow(-1)
    val index: StateFlow<Int> = _index.asStateFlow()

    private val _current = MutableStateFlow<Song?>(null)
    val current: StateFlow<Song?> = _current.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _buffering = MutableStateFlow(false)
    val buffering: StateFlow<Boolean> = _buffering.asStateFlow()

    private val _resolving = MutableStateFlow(false)
    val resolving: StateFlow<Boolean> = _resolving.asStateFlow()

    /** 正在解析 / 已解析到的实际音质、大小（界面显示「FLAC · 无损 · 53.4 MB」） */
    private val _resolvedInfo = MutableStateFlow<ResolvedUrl?>(null)
    val resolvedInfo: StateFlow<ResolvedUrl?> = _resolvedInfo.asStateFlow()

    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    private val _durationMs = MutableStateFlow(0L)
    val durationMs: StateFlow<Long> = _durationMs.asStateFlow()

    private val _bufferedMs = MutableStateFlow(0L)
    val bufferedMs: StateFlow<Long> = _bufferedMs.asStateFlow()

    private val _playMode = MutableStateFlow(PlayMode.ORDER)
    val playMode: StateFlow<PlayMode> = _playMode.asStateFlow()

    private val _volume = MutableStateFlow(1f)
    val volume: StateFlow<Float> = _volume.asStateFlow()

    private val _speed = MutableStateFlow(1f)
    val speed: StateFlow<Float> = _speed.asStateFlow()

    private val _lyric = MutableStateFlow(LyricState())
    val lyric: StateFlow<LyricState> = _lyric.asStateFlow()

    private val _lyricIndex = MutableStateFlow(-1)
    val lyricIndex: StateFlow<Int> = _lyricIndex.asStateFlow()

    private val _playingLocal = MutableStateFlow(false)
    val playingLocal: StateFlow<Boolean> = _playingLocal.asStateFlow()

    /** 用户为「当前曲目」单独选择的音质（null = 跟随设置里的默认音质） */
    private val _songQuality = MutableStateFlow<String?>(null)
    val songQuality: StateFlow<String?> = _songQuality.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    /** 断点续播：冷启动恢复后为 true，表示当前歌只是「还原上次进度」，尚未真正 prepare / 解析（点播放才从 lastPos 继续） */
    private val _restored = MutableStateFlow(false)
    val restored: StateFlow<Boolean> = _restored.asStateFlow()
    private var pendingResumeMs: Long = 0L      // 恢复后待续播的位置（0 = 从头）
    private var pendingNextIndex: Int = -1      // 上次已播完 → 恢复后点播放从队列下一首开始
    /** 最近播放（最多 200 首，含历史时间；持久化到 recent_plays.json） */
    private val _recent = MutableStateFlow<List<Song>>(emptyList())
    val recent: StateFlow<List<Song>> = _recent.asStateFlow()
    /** 最近播放（磁盘加载完成后填充；不阻塞主线程） */
    private val _recentLoaded = MutableStateFlow(false)
    val recentLoaded: StateFlow<Boolean> = _recentLoaded.asStateFlow()

    private val store: PlaybackStore = PlaybackStore(app)
    @Volatile private var lastSavedAt = 0L
    @Volatile private var restoredFromDisk = false
    @Volatile private var lastRecordedKey = ""
    private var persistJob: Job? = null

    private val _shuffleOrder = MutableStateFlow<List<Int>>(emptyList())
    private val _shuffleCursor = MutableStateFlow(-1)

    /** 由 PlaybackService 设置：播放状态变化时回调（用于更新媒体会话/通知） */
    var onPlayerChanged: (() -> Unit)? = null

    /** 请求启动 PlaybackService（由控制器在需要后台播放时调用） */
    var serviceStarter: (() -> Unit)? = null

    /** 智能续播：队列剩余 ≤ 该数且末尾没有用户手动新加的歌时，触发推荐追加 */
    private val CONTINUE_THRESHOLD = 2
    private var continueJob: Job? = null
    @Volatile private var continueConsumed = false
    /** 最近一次自动续播的状态（UI 显示「已为你追加相似推荐 · 基于《xxx》」/「正在为你挑选相似歌曲…」） */
    private val _continueNote = MutableStateFlow<String?>(null)
    val continueNote: StateFlow<String?> = _continueNote.asStateFlow()

    // ------------------------------------------------------------------ player

    val player: ExoPlayer by lazy {
        val ok = com.wxmusic.app.data.Http.forMedia()
        val httpFactory = MediaHttpFactory(app, ok, ApiClient.UA, app.cacheDir, app.settings.state.value.maxCacheMb * 1024L * 1024L)
        val factory = DefaultMediaSourceFactory(httpFactory)
        ExoPlayer.Builder(app)
            .setMediaSourceFactory(factory)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                /* handleAudioFocus = */ true
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build().also { p ->
                p.addListener(playerListener)
                attachTicker(p)
            }
    }

    /**
     * 给 MediaSession 用的包装 Player（v2.2.1 P0）：
     * ExoPlayer 始终只持有 1 个 MediaItem（地址按需解析），系统媒体卡/锁屏/流体云会因此认为
     * 「下一首/上一首」不可用、把按钮置灰。这里把队列的 canNext/canPrevious 映射到 Player 的
     * hasNext/hasPrevious 与可用命令，并把 seekToNext/Previous 转给控制器的 next()/previous()。
     */
    @OptIn(UnstableApi::class)
    val sessionPlayer: Player by lazy {
        object : ForwardingPlayer(player) {
            override fun hasNextMediaItem(): Boolean = canNext()
            override fun hasPreviousMediaItem(): Boolean = canPrevious()

            override fun getAvailableCommands(): Player.Commands {
                val base = super.getAvailableCommands()
                val cn = canNext()
                val cp = canPrevious()
                val b = Player.Commands.Builder()
                for (i in 0 until base.size()) {
                    val cmd = base.get(i)
                    val keep = when (cmd) {
                        Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> cn
                        Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> cp
                        else -> true
                    }
                    if (keep) b.add(cmd)
                }
                if (cn) {
                    if (!base.contains(Player.COMMAND_SEEK_TO_NEXT)) b.add(Player.COMMAND_SEEK_TO_NEXT)
                    if (!base.contains(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)) b.add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                }
                if (cp) {
                    if (!base.contains(Player.COMMAND_SEEK_TO_PREVIOUS)) b.add(Player.COMMAND_SEEK_TO_PREVIOUS)
                    if (!base.contains(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)) b.add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                }
                return b.build()
            }

            /** v2.2.8：ForwardingPlayer 的 isCommandAvailable 委托给裸 player；必须覆写，否则 MediaSessionLegacyStub 判定不可点 */
            override fun isCommandAvailable(command: Int): Boolean = getAvailableCommands().contains(command)

            // v2.2.15 P0 修复：对象体内 `next()`/`previous()` 会解析为 ForwardingPlayer 自己的成员
            // （转发给裸 ExoPlayer，只有 1 个 MediaItem → 什么都不做）→ 锁屏/流体云/媒体键的下一首一直无效。
            // 必须显式调用外层控制器的 `this@PlaybackController.next()` / `this@PlaybackController.previous()`。
            override fun seekToNext() { Log.i(TAG, "sessionPlayer.seekToNext -> controller.next()"); this@PlaybackController.next() }
            override fun seekToNextMediaItem() { Log.i(TAG, "sessionPlayer.seekToNextMediaItem -> controller.next()"); this@PlaybackController.next() }
            override fun seekToPrevious() { Log.i(TAG, "sessionPlayer.seekToPrevious -> controller.previous(restartIfLong=false)"); this@PlaybackController.previous(restartIfLong = false) }
            override fun seekToPreviousMediaItem() { Log.i(TAG, "sessionPlayer.seekToPreviousMediaItem -> controller.previous(restartIfLong=false)"); this@PlaybackController.previous(restartIfLong = false) }
            // ForwardingPlayer.hasNext() 委托给裸 player（恒 false）→ 映射到队列（Player 无 hasPrevious 成员）
            override fun hasNext(): Boolean = canNext()
            override fun getNextMediaItemIndex(): Int = if (canNext()) 0 else C.INDEX_UNSET
            override fun getPreviousMediaItemIndex(): Int = if (canPrevious()) 0 else C.INDEX_UNSET
        }
    }

    /** 队列是否还有下一首（系统媒体卡按钮可用性；与 [next] 的 ORDER/单曲行为一致） */
    fun canNext(): Boolean = com.wxmusic.app.core.PlaybackNav.canNext(
        _queue.value.size, _index.value, _playMode.value == PlayMode.SHUFFLE,
        _shuffleOrder.value.size, _shuffleCursor.value
    )

    /** 队列是否还有上一首 */
    fun canPrevious(): Boolean = com.wxmusic.app.core.PlaybackNav.canPrevious(
        _queue.value.size, _index.value, _playMode.value == PlayMode.SHUFFLE,
        _shuffleOrder.value.size, _shuffleCursor.value
    )

    /**
     * 队列变化后让 MediaSession 重新读取 PlayerInfo（命令/上一首下一首可用性）：
     * 用「原地 seek 到当前位置」触发一次 Player 事件，不改变播放位置、不打断播放；
     * 仅在上次通知的 canNext/canPrevious 发生变化或 [force] 时执行。
     */
    private var notifiedCanNext: Boolean? = null
    private var notifiedCanPrev: Boolean? = null
    fun notifyQueueChanged(force: Boolean = false) {
        val cn = canNext(); val cp = canPrevious()
        synchronized(this) {
            if (!force && cn == notifiedCanNext && cp == notifiedCanPrev) return
            notifiedCanNext = cn; notifiedCanPrev = cp
        }
        onPlayerThread {
            val p = runCatching { player }.getOrNull() ?: return@onPlayerThread
            if (p.mediaItemCount > 0 && p.currentMediaItemIndex >= 0) {
                runCatching { p.seekTo(p.currentMediaItemIndex, p.currentPosition) }
            }
        }
    }

    private var tickerJob: Job? = null
    /** 播放状态变化信号（v1.7.0 自律省电：暂停/空闲时 ticker 直接挂起不轮询，等信号唤醒） */
    private val tickerSignal = MutableStateFlow(0)

    /** 前台 Activity 是否 RESUMED（MainActivity LifecycleResumeEffect 维护） */
    @Volatile var foregroundResumed: Boolean = false
    /** 全屏沉浸播放页是否展开且前台可见（NowPlayingSheet 维护） */
    @Volatile var nowPlayingExpanded: Boolean = false

    private fun attachTicker(p: ExoPlayer) {
        tickerJob?.cancel()
        // v2.0.5：确保 ticker 协程一定在主线程启动（player 只在主线程访问）
        tickerJob = scope.launch(Dispatchers.Main.immediate) {
            while (true) {
                val playing = p.isPlaying
                if (playing || p.playbackState == Player.STATE_BUFFERING) {
                    _positionMs.value = p.currentPosition.coerceAtLeast(0L)
                    val d = p.duration
                    if (d != C.TIME_UNSET && d > 0) _durationMs.value = d
                    _bufferedMs.value = p.bufferedPosition.coerceAtLeast(0L)
                    val lines = _lyric.value.lines
                    if (lines.isNotEmpty()) {
                        val idx = LrcParser.indexAt(lines, _positionMs.value)
                        if (idx != _lyricIndex.value) _lyricIndex.value = idx
                    }
                    // 断点续播：播放中每 5 秒持久化一次位置（节流，IO 线程写）
                    persistIfDue(important = false)
                    // 进度轮询节拍（v1.4.0）：全屏播放页可见且播放中 100ms；仅迷你条/列表 250ms；
                    // 缓冲 400ms；App 退后台 500ms（仅保证节流持久化）
                    delay(com.wxmusic.app.core.UiCadence.tickDelayMs(playing, p.playbackState == Player.STATE_BUFFERING, foregroundResumed, nowPlayingExpanded))
                } else {
                    // v1.7.0 自律省电：暂停/结束/空闲时**不再轮询**（旧版暂停仍每 1000ms 空转），挂起等待状态变化信号
                    tickerSignal.first { p.isPlaying || p.playbackState == Player.STATE_BUFFERING }
                }
            }
        }
    }

    // ------------------------------------------------------------------ first-play latency（首播延迟打点）

    /** 首播延迟追踪（点击→READY / →出声）；逻辑见 core/PlayLatency.kt，JVM 单测覆盖 */
    private val latency = com.wxmusic.app.core.PlayLatency()
    val lastFirstPlayReadyMs: Long get() = latency.lastReadyMs

    private fun beginPlayLatency(song: Song) { latency.begin(song.key) }

    private fun logReadyLatency() {
        val ms = latency.markReady() ?: return
        Log.i(TAG, "first_play_ready latency=${ms}ms song=${latency.song} local=${_playingLocal.value} quality=${_resolvedInfo.value?.quality.orEmpty()}")
    }

    private fun logAudioLatency() {
        val ms = latency.markAudio() ?: return
        Log.i(TAG, "first_play_audio latency=${ms}ms song=${latency.song} local=${_playingLocal.value}")
    }

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _isPlaying.value = isPlaying
            if (isPlaying) {
                // 真正开始播放：清除「待续播/已还原」标记，并立即记录一次位置
                _restored.value = false
                // v2.2.12：播放成功即清除之前残留的错误（例如换 Key 前的「密钥错误」）
                _error.value = null
                logAudioLatency()
                persistIfDue(important = true)
                // 听歌历史：记录一次播放（去重置顶）
                val cur = _current.value
                if (cur != null) { playedFromMs = _positionMs.value; app.history.onPlay(cur) }
                // v1.7.0：未加入电池优化白名单时，首次播放发一条低优先级提示通知（仅一次，可关闭）
                app.maybeNotifyBackgroundTip()
            } else {
                // 暂停：立即保存当前进度；把当前位置落一次（ticker 已停，避免进度显示滞后）
                runCatching { player.currentPosition }.getOrNull()?.takeIf { it >= 0 }?.let { _positionMs.value = it }
                persistIfDue(important = true)
            }
            if (isPlaying) {
                // v2.2.13：每次真正开始播放都检查一次自动补歌（断点续播/暂停继续/系统下一首等路径）
                scope.launch(Dispatchers.Main.immediate) {
                    delay(600)
                    try { maybeSmartContinue("playing") } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.e(TAG, "maybeSmartContinue(playing) crashed", e) }
                }
            }
            tickerSignal.value += 1
            onPlayerChanged?.invoke()
        }
        override fun onPlaybackStateChanged(playbackState: Int) {
            _buffering.value = playbackState == Player.STATE_BUFFERING
            if (playbackState == Player.STATE_ENDED) onTrackEnded()
            if (playbackState == Player.STATE_READY) {
                logReadyLatency()
                val d = player.duration
                if (d != C.TIME_UNSET && d > 0) _durationMs.value = d
                _error.value = null
                onPlayerChanged?.invoke()
            }
            tickerSignal.value += 1
        }
        override fun onPlayerError(error: PlaybackException) {
            handlePlaybackError(error)
        }
    }

    // ------------------------------------------------------------------ persistence / restore

    init {
        // 冷启动零阻塞：文件读取（最近播放 + 断点续播快照）全部放到 IO 线程，加载完再写入 StateFlow
        // （StateFlow 碰撞自动合并，不会有并发写问题）；UI 首帧不等磁盘。
        scope.launch(Dispatchers.IO) {
            com.wxmusic.app.core.Startup.mark("playback_disk_load_start")
            val recent = runCatching { store.loadRecent() }.getOrDefault(emptyList())
            if (recent.isNotEmpty()) _recent.value = recent
            _recentLoaded.value = true
            com.wxmusic.app.core.Startup.mark("playback_recent_loaded")
            // v2.0.5：恢复只写 StateFlow；若其中任何路径触碰 player（懒创建）也必须在主线程 → 切回主线程执行
            onPlayerThread { restoreFromDisk() }
            com.wxmusic.app.core.Startup.mark("playback_restore_done")
        }
    }

    private fun restoreFromDisk() {
        // v2.3.0 审计 #4：冷启动异步加载期间用户已经手动点播（_current 非空 / 已开始加载）→ 放弃磁盘快照，避免覆盖当前队列
        if (_current.value != null || loadToken != 0) { Log.i(TAG, "restoreFromDisk: skip, playback already started"); return }
        val snap = PlaybackRestore.sanitize(store.load()) ?: return
        val song = snap.song ?: return
        val q = snap.queue
        val idx = snap.index
        val durMs = PlaybackRestore.totalDurationMs(snap)
        _queue.value = q
        _index.value = idx
        _playMode.value = PlaybackRestore.parseMode(snap.mode)
        _current.value = song
        _durationMs.value = durMs
        _positionMs.value = snap.positionMs.coerceIn(0L, if (durMs > 0) durMs else Long.MAX_VALUE)
        _resolvedInfo.value = snap.resolvedInfo
        _playingLocal.value = snap.local || song.isLocal
        _restored.value = true
        _isPlaying.value = false
        _songQuality.value = app.songPrefs[song.key]
        restoredFromDisk = true
        // 还原的曲目不计入「正在播放」历史；点播放后才会 onPlay
        // 上次已播完（位置接近结尾）→ 点击播放时从队列下一首开始；否则从上次位置继续
        if (PlaybackRestore.wasFinished(snap.positionMs, durMs)) {
            pendingResumeMs = 0L
            pendingNextIndex = if (_playMode.value == PlayMode.REPEAT_ONE) idx else ((idx + 1) % q.size.coerceAtLeast(1))
        } else {
            pendingResumeMs = PlaybackRestore.resumePosition(snap.positionMs, durMs)
            pendingNextIndex = -1
        }
        lastSavedAt = 0L
    }

    /** 当前队列/位置生成快照 */
    private fun currentSnapshot(): PlaybackSnapshot? = PlaybackRestore.snapshot(
        queue = _queue.value, index = _index.value, mode = _playMode.value,
        positionMs = _positionMs.value, durationMs = _durationMs.value, local = _playingLocal.value, now = System.currentTimeMillis(),
        resolved = if (isPendingRestore()) null else _resolvedInfo.value
    )

    /** 节流持久化（important=true 用于暂停/切歌/退后台/解析完成等关键时刻，立即写） */
    fun persistIfDue(important: Boolean) {
        val now = System.currentTimeMillis()
        if (!PlaybackRestore.shouldSave(now, lastSavedAt, important)) return
        // 还没真正解析成功的「已还原」状态：只有位置变化不用重写（磁盘里已有），除非 important（如用户拖动进度）
        val snap = currentSnapshot() ?: return
        lastSavedAt = now
        val job = persistJob
        if (job != null && job.isActive && !important) return
        persistJob = scope.launch(Dispatchers.IO) { runCatching { store.save(snap) } }
    }

    /** 立即写入快照（切歌时调用：先保存新歌 + 待续播位置） */
    private fun persistSnapshotNow(song: Song) {
        val snap = PlaybackRestore.snapshot(_queue.value, _index.value, _playMode.value, _positionMs.value, _durationMs.value, _playingLocal.value || song.isLocal, System.currentTimeMillis(), resolved = if (song.isLocal) _resolvedInfo.value else null) ?: return
        lastSavedAt = System.currentTimeMillis()
        persistJob?.cancel()
        persistJob = scope.launch(Dispatchers.IO) { runCatching { store.save(snap) } }
    }

    /** 立即持久化（退出到后台 / onStop 时由 Activity 调用） */
    fun persistNow() {
        if (_current.value == null) return
        val snap = currentSnapshot() ?: return
        lastSavedAt = System.currentTimeMillis()
        persistJob?.cancel()
        persistJob = scope.launch(Dispatchers.IO) { runCatching { store.save(snap) } }
    }

    /** 记录到「最近播放」（去重后置顶，最多 200 首），持久化 */
    private fun recordRecent(song: Song) {
        if (song.isLocal) return
        val cur = _recent.value
        val next = (listOf(song) + cur.filter { it.key != song.key }).take(200)
        _recent.value = next
        scope.launch(Dispatchers.IO) { runCatching { store.saveRecent(next) } }
    }

    // ------------------------------------------------------------------ queue ops

    /** 播放列表中的第 index 首（替换整个队列） */
    fun playFrom(list: List<Song>, index: Int) {
        if (list.isEmpty() || index !in list.indices) return
        _restored.value = false; pendingResumeMs = 0L; pendingNextIndex = -1
        continueConsumed = false
        _continueNote.value = null
        // 用户选择播放一个列表：列表内的歌视为用户手动队列（去掉历史自动追加的标记）
        _queue.value = list.map { if (it.queueTag == "auto") it.copy(queueTag = "") else it }
        _index.value = index
        resetShuffle(index)
        loadCurrent(autoPlay = true)
    }

    /** 播放单曲（队列里已有则跳过去，否则追加到队列尾） */
    fun playNow(song: Song) {
        _restored.value = false; pendingResumeMs = 0L; pendingNextIndex = -1
        val q = _queue.value
        val existing = q.indexOfFirst { it.key == song.key && it.source == song.source }
        if (existing >= 0) {
            _index.value = existing
            resetShuffle(existing)
        } else {
            // 用户手动新加歌：带 manual 标记，排队的自动续播候选作废
            _queue.value = q + song.copy(queueTag = "manual")
            _index.value = _queue.value.size - 1
            continueConsumed = false
            resetShuffle(_index.value)
        }
        loadCurrent(autoPlay = true)
    }

    /** 加入播放队列末尾（不打断播放）；返回实际加入数量（已在队列/本地的跳过） */
    fun addToQueue(songs: List<Song>): Int {
        val q = _queue.value.toMutableList()
        val keys = q.map { it.key }.toHashSet()
        val add = songs.filter { !it.isLocal && keys.add(it.key) }.map { it.copy(queueTag = "manual", recordedAt = 0L) }
        if (add.isEmpty()) return 0
        q.addAll(add)
        _queue.value = q
        continueConsumed = false
        if (_playMode.value == PlayMode.SHUFFLE) rebuildShuffle(q.size, _index.value.coerceAtLeast(0))
        persistIfDue(important = true)
        notifyQueueChanged()
        return add.size
    }

    /** 用新列表替换后续播放（保留当前正在播的这首歌，其后换成 list） */
    /** 插入为“下一首播放” */
    fun playNext(song: Song) {
        // v2.3.0 审计 #3：当前正在播的歌「下一首播放」= 不变（否则把自己挪到后面导致 _index 指向别的歌、播完重复）
        val cur = _queue.value.getOrNull(_index.value)
        if (cur != null && cur.key == song.key && cur.source == song.source) return
        val q = _queue.value.toMutableList()
        q.removeAll { it.key == song.key && it.source == song.source }
        val at = (_index.value + 1).coerceIn(0, q.size)
        q.add(at, song.copy(queueTag = "manual"))
        continueConsumed = false
        _queue.value = q
        if (_playMode.value == PlayMode.SHUFFLE) rebuildShuffle(q.size, _index.value)
        notifyQueueChanged()
    }

    /**
     * 智能续播：把推荐歌曲追加到队尾（带 "auto" 标记），不打断当前播放。
     * @param basedOn 种子歌曲（用于界面提示）
     * @return 实际追加的数量
     */
    fun appendAutoRecommended(songs: List<Song>, basedOn: Song, note: String = "已为你追加相似推荐 · 基于《${basedOn.title}》"): Int {
        if (songs.isEmpty()) return 0
        val q = _queue.value.toMutableList()
        val keys = q.map { it.key }.toHashSet()
        val add = songs.filter { it.key !in keys && !it.isLocal }.map { it.copy(queueTag = "auto", recordedAt = 0L, recSource = it.recSource) }
        if (add.isEmpty()) return 0
        q.addAll(add)
        _queue.value = q
        _continueNote.value = note
        if (_playMode.value == PlayMode.SHUFFLE) rebuildShuffle(q.size, _index.value.coerceAtLeast(0))
        persistIfDue(important = true)
        notifyQueueChanged()
        return add.size
    }

    /**
     * v2.2.1：保证「当前之后至少 2 首」（系统媒体卡下一首首次播放就可用）。
     * 由控制器在切歌/开始播放后调用：不足则异步取相似推荐追加到队尾（0.5–1.5 积分，当天同种子缓存 0 积分）；
     * 关闭「智能续播」不补；同一时间只跑一个补歌任务，失败静默重试一次；补完刷新 MediaSession 命令。
     */
    private fun maybeSmartContinue(reason: String = "") {
        Log.i(TAG, "maybeSmartContinue called reason=$reason q=${_queue.value.size} idx=${_index.value} smart=${app.settings.state.value.smartContinue}")
        val tag = if (reason.isBlank()) "smartContinue" else "smartContinue($reason)"
        if (!app.settings.state.value.smartContinue) { Log.i(TAG, "$tag: skip disabled"); return }
        val q = _queue.value
        val idx = _index.value
        if (q.isEmpty() || idx !in q.indices) { Log.i(TAG, "$tag: skip bad queue q=${q.size} idx=$idx"); return }
        val need = com.wxmusic.app.core.PlaybackNav.needUpcoming(q.size, idx, 2)
        if (need == 0) { Log.i(TAG, "$tag: skip enough upcoming q=${q.size} idx=$idx"); return }
        if (continueJob?.isActive == true) { Log.i(TAG, "$tag: skip job active q=${q.size} idx=$idx"); return }
        Log.i(TAG, "$tag: start need=$need q=${q.size} idx=$idx src=${app.settings.state.value.defaultSource}")
        continueJob = scope.launch {
            val seed = _current.value ?: _queue.value.getOrNull(_index.value) ?: return@launch
            val prefSrc = app.settings.state.value.defaultSource
            _continueNote.value = if (prefSrc == "qq_acct") "正在用 QQ 账号（0 积分）挑选与《${seed.title}》相似的歌曲…" else "正在为你挑选与《${seed.title}》相似的歌曲…"
            var added = 0
            for (attempt in 0..1) {
                try {
                    // 排除队列（含当前/待播）与最近播放，减少重复；结果自带去重与本地过滤
                    val exclude = (_queue.value + _recent.value.take(10)).distinctBy { it.key }
                    val recs = app.recommender.similar(seed, limit = 8, exclude = exclude)
                    if (recs.isNotEmpty()) {
                        added = appendAutoRecommended(recs, seed)
                        break
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "smartContinue: attempt=$attempt failed: ${e.message}")
                    if (attempt == 0) delay(1500)
                }
            }
            Log.i(TAG, "smartContinue: done added=$added q=${_queue.value.size} src=${app.settings.state.value.defaultSource}")
            if (added == 0) _continueNote.value = null else notifyQueueChanged(force = true)
        }
    }

    /** 从队列移除（若移除的是当前曲目，则从该位置开始播放新曲目；队列清空则停止） */
    fun removeFromQueue(position: Int) {
        val q = _queue.value.toMutableList()
        if (position !in q.indices) return
        q.removeAt(position)
        val cur = _index.value
        _queue.value = q
        notifyQueueChanged(force = true)
        if (q.isEmpty()) {
            stop()
            return
        }
        if (position < cur) {
            _index.value = cur - 1
            rebuildShuffle(q.size, _index.value)
        } else if (position == cur) {
            // v2.3.0 审计 #17：缓冲/解析中移除当前行时 _isPlaying 还是 false → 用播放意图判断，避免下一首静默不播
            val wasActive = _isPlaying.value || _buffering.value || _resolving.value || runCatching { player.playWhenReady }.getOrDefault(false)
            _index.value = position.coerceAtMost(q.size - 1)
            resetShuffle(_index.value)
            loadCurrent(autoPlay = wasActive)
        }
    }

    fun clearQueue() {
        // v2.3.0 审计 #8：取消在途的智能续播补歌，避免清空后推荐结果又追加进空队列
        continueJob?.cancel(); continueJob = null
        stop()
        continueConsumed = false
        _continueNote.value = null
        _queue.value = emptyList()
        _index.value = -1
        _shuffleOrder.value = emptyList()
        _shuffleCursor.value = -1
        notifyQueueChanged(force = true)
    }

    fun jumpTo(position: Int) {
        val q = _queue.value
        if (position !in q.indices) return
        if (!isPendingRestore()) settleHistory()
        _restored.value = false; pendingResumeMs = 0L; pendingNextIndex = -1
        _index.value = position
        if (_playMode.value == PlayMode.SHUFFLE) {
            _shuffleOrder.value = shuffled(q.size, position)
            _shuffleCursor.value = 0
        }
        loadCurrent(autoPlay = true)
    }

    /** 下一首（用户点击或自然播完）。返回是否成功切换 */
    fun next(userInitiated: Boolean = true): Boolean {
        val q = _queue.value
        Log.i(TAG, "next(userInitiated=$userInitiated) q=${q.size} idx=${_index.value} mode=${_playMode.value}")
        if (q.isEmpty()) return false
        if (!isPendingRestore()) settleHistory()
        val n = nextIndex(q.size, userInitiated)
        // v2.2.25：只有「队列真的只有 1 首」才走「尽力补歌 → 不行就重播当前」；队列 >1 时 nextIndex 必然返回不同的下一首
        // （ORDER 取下一格、SHUFFLE 到末尾自动开新一轮），不能再落到 recoverContinueThen 重播当前。
        if (n == null || (q.size == 1 && n == _index.value)) {
            if (userInitiated && q.isNotEmpty()) {
                Log.i(TAG, "next: single-item queue (size=${q.size}), trigger continue then replay current")
                recoverContinueThen {
                    loadCurrent(autoPlay = true)
                }
                return true
            }
            if (n != null) { _index.value = n; loadCurrent(autoPlay = true); return true }
            return false
        }
        _index.value = n
        loadCurrent(autoPlay = true)
        return true
    }

    /** v2.2.13：单曲/队列不足时「下一首」的兜底：等最多 4 秒看能否补到新歌，补到就直接切到新歌；否则重播当前曲 */
    private fun recoverContinueThen(fallback: () -> Unit) {
        val q0 = _queue.value.size
        val idx0 = _index.value
        val token = ++loadToken // 旧 loadJob 取消，避免重播把后续状态覆盖
        loadJob?.cancel()
        loadJob = scope.launch {
            try {
                _resolving.value = true
                maybeSmartContinue("nextFallback")
                // 等 continueJob 结束（最多 4s）
                val cj = continueJob
                if (cj != null && cj.isActive) {
                    withTimeoutOrNull(4000L) { cj.join() }
                }
                if (token != loadToken) return@launch
                _resolving.value = false
                val q = _queue.value
                if (q.size > q0 && idx0 >= 0 && idx0 < q.size) {
                    // 补到新歌：切到当前之后的第一首（若是 auto 追加）
                    val nextIdx = (idx0 + 1).coerceAtMost(q.size - 1)
                    _index.value = nextIdx
                    Log.i(TAG, "nextFallback: continue added ${q.size - q0} songs, jump to ${q[nextIdx].title}")
                    loadCurrent(autoPlay = true)
                } else {
                    Log.i(TAG, "nextFallback: no new songs (q=${q.size}), replay current")
                    fallback()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "nextFallback failed: ${e.message}")
                if (token == loadToken) { _resolving.value = false; fallback() }
            }
        }
    }

    fun previous(restartIfLong: Boolean = true) {
        val q = _queue.value
        if (q.isEmpty()) return
        // v2.2.16：系统媒体卡/锁屏/流体云的“上一首”直接切上一首（用户反馈：播放到一半先回本曲开头要按两次，体验不对）；
        // 站内按钮保留“>3 秒先回本曲开头”的常见习惯（restartIfLong = true）。
        if (restartIfLong && _positionMs.value > 3000L) {
            seekTo(0L)
            return
        }
        val n = prevIndex(q.size) ?: return
        if (!isPendingRestore()) settleHistory()
        _index.value = n
        loadCurrent(autoPlay = true)
    }

    /** 切到相邻曲目但保持播放/暂停状态（移除当前曲目时用） */
    private fun onTrackEnded() {
        val q = _queue.value
        if (q.isEmpty()) return
        // v2.3.0 审计 #2：切歌期间旧曲仍在播（v2.2.16），旧曲自然播完时新曲还在解析 → 不能把它当成「当前曲播完」去切下一首
        if (_resolving.value || loadJob?.isActive == true) { Log.i(TAG, "onTrackEnded: ignore, load in progress"); return }
        settleHistory(ended = true)
        // 播放到结尾：把持久化位置记为结尾（恢复时据此判断「已播完」→ 从下一首或从头开始）
        _positionMs.value = _durationMs.value.takeIf { it > 0 } ?: _positionMs.value
        when (_playMode.value) {
            PlayMode.REPEAT_ONE -> {
                seekTo(0L)
                player.play()
            }
            PlayMode.ORDER -> {
                if (_index.value >= q.size - 1) {
                    _isPlaying.value = false
                    onPlayerChanged?.invoke()
                } else {
                    _index.value = _index.value + 1
                    loadCurrent(autoPlay = true)
                }
            }
            PlayMode.SHUFFLE -> {
                // v2.2.25：一轮放完 → 以当前曲为首开新一轮继续播（不再停播）
                val n = nextIndex(q.size, userInitiated = false)
                if (n == null) {
                    _isPlaying.value = false
                    onPlayerChanged?.invoke()
                } else {
                    _index.value = n
                    loadCurrent(autoPlay = true)
                }
            }
        }
    }

    /**
     * 下一首下标（v2.2.25）：
     * - ORDER / REPEAT_ONE：循环取下一格；
     * - SHUFFLE：走 [ShuffleNav.next] —— 到一轮末尾自动以当前曲为首开新一轮（不返回 null 触发「重播当前」），
     *   序列失同步时先重建再取下一首（自愈）；
     * - size ≤ 1：只有 0 号（队列空返回 null）。
     */
    private fun nextIndex(size: Int, userInitiated: Boolean): Int? {
        if (size <= 0) return null
        if (size == 1) return 0
        return when (_playMode.value) {
            PlayMode.ORDER, PlayMode.REPEAT_ONE -> (_index.value + 1) % size
            PlayMode.SHUFFLE -> {
                val step = ShuffleNav.next(size, _index.value, _shuffleOrder.value, _shuffleCursor.value)
                if (step != null) {
                    _shuffleOrder.value = step.order
                    _shuffleCursor.value = step.cursor
                }
                step?.index
            }
        }
    }

    private fun prevIndex(size: Int): Int? {
        if (size <= 0) return null
        if (size == 1) return 0
        return when (_playMode.value) {
            PlayMode.ORDER, PlayMode.REPEAT_ONE -> (_index.value - 1 + size) % size
            PlayMode.SHUFFLE -> {
                val step = ShuffleNav.prev(size, _index.value, _shuffleOrder.value, _shuffleCursor.value)
                if (step != null) {
                    _shuffleOrder.value = step.order
                    _shuffleCursor.value = step.cursor
                }
                step?.index
            }
        }
    }

    /** [first, 其余乱序] */
    private fun shuffled(size: Int, first: Int): List<Int> = ShuffleNav.shuffled(size, first)

    private fun rebuildShuffle(size: Int, around: Int) {
        if (_playMode.value != PlayMode.SHUFFLE) return
        _shuffleOrder.value = shuffled(size, around.coerceIn(0, (size - 1).coerceAtLeast(0)))
        _shuffleCursor.value = 0
    }

    private fun resetShuffle(index: Int) {
        if (_playMode.value == PlayMode.SHUFFLE) rebuildShuffle(_queue.value.size, index)
        else { _shuffleOrder.value = emptyList(); _shuffleCursor.value = -1 }
    }

    fun setPlayMode(mode: PlayMode) {
        _playMode.value = mode
        if (mode == PlayMode.SHUFFLE) rebuildShuffle(_queue.value.size, _index.value.coerceAtLeast(0))
        if (!isPendingRestore()) persistIfDue(important = true)
        notifyQueueChanged(force = true)   // v2.2.3：随机/单曲模式影响上一首/下一首可用性
    }

    fun cyclePlayMode(): PlayMode {
        val n = when (_playMode.value) {
            PlayMode.ORDER -> PlayMode.REPEAT_ONE
            PlayMode.REPEAT_ONE -> PlayMode.SHUFFLE
            PlayMode.SHUFFLE -> PlayMode.ORDER
        }
        setPlayMode(n)
        return n
    }

    // ------------------------------------------------------------------ transport

    /** 当前是否处于「冷启动还原、尚未真正加载」状态 */
    fun isPendingRestore(): Boolean = _restored.value && runCatching { player.playbackState == Player.STATE_IDLE }.getOrDefault(false)

    /** 从断点续播状态开始播放：上次未播完 → 从上次位置继续（startAtMs）；上次已播完 → 从队列下一首开始 */
    private fun resumeFromRestore() {
        val q = _queue.value
        val idx = _index.value
        _restored.value = false
        val nextIdx = pendingNextIndex
        val startAt = pendingResumeMs
        pendingResumeMs = 0L
        pendingNextIndex = -1
        if (nextIdx >= 0 && nextIdx in q.indices && nextIdx != idx) {
            _index.value = nextIdx
            resetShuffle(nextIdx)
            // v2.2.14：从断点恢复一律 force 重解析（久退后内存缓存/ekey 可能已过期）
            startLoad(q[nextIdx], autoPlay = true, force = true, startAtMs = 0L)
        } else {
            val song = q.getOrNull(idx) ?: _current.value ?: return
            startLoad(song, autoPlay = true, force = true, startAtMs = startAt)
        }
    }

    /**
     * v1.7.0：解锁/回到前台时调用——若用户本来在播放（playWhenReady）但被系统冻结导致播放器回到 IDLE，静默重新 prepare 恢复
     * （不重新解析地址、不花积分；地址真失效时会走 onPlayerError 的重新解析/退避重试）。
     */
    /** v2.2.12：兜底——每次全屏播放页打开（或回到前台）都检查一次补歌；maybeSmartContinue 内部只对「之后不足 2 首」生效，已有补歌结果时不会重复消耗积分 */
    fun onNowPlayingOpened() {
        // v2.2.12：当前之后不足 2 首就补（按当前默认音源）；已有结果/开关关闭不会重复花积分
        Log.i(TAG, "onNowPlayingOpened()")
        scope.launch(Dispatchers.Main.immediate) {
            delay(300)
            try { maybeSmartContinue("nowPlayingOpened") } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.e(TAG, "maybeSmartContinue(nowPlayingOpened) crashed", e) }
        }
    }

    fun onAppForeground() {
        runCatching {
            val p = player
            if (p.playbackState == Player.STATE_IDLE && p.playWhenReady && p.mediaItemCount > 0 && _error.value == null && !isPendingRestore()) {
                Log.i(TAG, "onAppForeground: resume prepare after IDLE (playWhenReady=true)")
                p.prepare()
            }
            // v2.2.14：久退回来（距上次解析 > 15 分钟）→ 静默 force 重解析当前曲并从当前位置续播（酷我 URL/ekey 可能过期）
            val song = _current.value
            if (song != null && !song.isLocal && !_playingLocal.value && !isPendingRestore()) {
                val age = System.currentTimeMillis() - lastResolvedAt
                if (lastResolvedAt > 0 && com.wxmusic.app.core.CacheFreshness.isStaleOnResume(age)) {
                    val playing = p.playWhenReady || _isPlaying.value
                    Log.i(TAG, "onAppForeground: address stale age=${age / 1000}s, silent re-resolve current ${song.key}")
                    refreshCurrentSilently(song, keepPlaying = playing)
                }
            }
        }
    }

    /** v2.2.14：静默重新解析当前曲（force）并从当前位置续播；不弹错、不打断 UI */
    private fun refreshCurrentSilently(song: Song, keepPlaying: Boolean) {
        val pos = _positionMs.value.takeIf { it > 0 } ?: runCatching { player.currentPosition }.getOrDefault(0L)
        startLoad(song, autoPlay = keepPlaying, force = true, startAtMs = pos.coerceAtLeast(0L))
    }

    fun togglePlayPause() {
        if (_current.value == null) return
        if (isPendingRestore()) { resumeFromRestore(); return }
        val p = player
        if (p.isPlaying) p.pause()
        else if (p.playbackState == Player.STATE_IDLE || p.playbackState == Player.STATE_ENDED || p.playbackState == Player.STATE_READY) p.play()
        else if (p.playbackState == Player.STATE_BUFFERING) p.playWhenReady = true
        else loadCurrent(autoPlay = true)
    }

    fun play() {
        // v2.0.5：若从非主线程（通知/深链/协程）触发，统一切回主线程访问 player
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) { onPlayerThread { play() }; return }
        if (_current.value == null) return
        if (isPendingRestore()) { resumeFromRestore(); return }
        val p = player
        if (p.playbackState == Player.STATE_IDLE) loadCurrent(autoPlay = true) else { p.playWhenReady = true; if (p.playbackState != Player.STATE_BUFFERING) p.play() }
    }

    fun pause() {
        if (isPendingRestore()) return
        settleHistory()
        player.pause()
    }

    fun stop() {
        continueJob?.cancel(); continueJob = null
        try { player.stop() } catch (_: Exception) {}
        _isPlaying.value = false
        _buffering.value = false
        _resolving.value = false
        _current.value = null
        _resolvedInfo.value = null
        _lyric.value = LyricState()
        _lyricIndex.value = -1
        _positionMs.value = 0L
        _durationMs.value = 0L
        _bufferedMs.value = 0L
        _error.value = null
        _playingLocal.value = false
        _restored.value = false
        pendingResumeMs = 0L
        pendingNextIndex = -1
        lastSavedAt = 0L
        persistJob?.cancel()
        scope.launch(Dispatchers.IO) { runCatching { store.clear() } }
        onPlayerChanged?.invoke()
    }

    fun seekTo(ms: Long) {
        val dur = _durationMs.value
        val target = ms.coerceIn(0L, if (dur > 0) dur else Long.MAX_VALUE)
        // v2.3.0 审计 #16：切歌解析中（旧曲 A 还在播、新曲 B 未 setMedia）拖动进度 → 记为 B 的起始位置，不去 seek A
        if (_resolving.value || (loadJob?.isActive == true && _queue.value.getOrNull(_index.value)?.let { it.key != _current.value?.key } == true)) {
            _positionMs.value = target
            resumeAtMs = target
            return
        }
        if (isPendingRestore()) {
            // 还原状态直接拖动进度：只更新待续播位置（点播放时从新位置开始）
            _positionMs.value = target
            pendingResumeMs = if (dur > 0 && target >= dur - 2000L) 0L else target
            _restored.value = true
            persistIfDue(important = true)
            return
        }
        player.seekTo(target)
        _positionMs.value = target
        val lines = _lyric.value.lines
        if (lines.isNotEmpty()) _lyricIndex.value = LrcParser.indexAt(lines, target)
        persistIfDue(important = true)
    }

    fun seekBy(deltaMs: Long) = seekTo(_positionMs.value + deltaMs)

    fun setVolume(v: Float) {
        val c = v.coerceIn(0f, 1f)
        player.volume = c
        _volume.value = c
    }

    fun setSpeed(s: Float) {
        val c = s.coerceIn(0.5f, 2f)
        player.setPlaybackSpeed(c)
        _speed.value = c
    }

    // ------------------------------------------------------------------ loading

    private var loadJob: Job? = null
    private var loadToken = 0
    private var lyricJob: Job? = null
    private var retryCount = 0
    private var triedFallback = false
    /** v1.7.0：网络冻结/断开类错误的静默退避重试计数（1s→2s→4s，最多 3 次，不重新解析不花积分） */
    private var netRetry = 0
    private var netRetryJob: Job? = null
    /** 当前曲目的“实际播放地址”，用于强制刷新时与旧地址比较 */
    private var currentUrl: String = ""
    /** 本次加载完成后要跳到的起始位置（断点续播；0 = 从头） */
    private var resumeAtMs: Long = 0L
    /** v2.2.14：最近一次解析播放地址的时间（ms）；久退回前台 > 15 分钟 → 静默 force 重解析并从当前位置续播 */
    @Volatile private var lastResolvedAt: Long = 0L
    /** 本首开始播放时的位置 / 切歌时结算历史用 */
    private var playedFromMs: Long = 0L
    private fun settleHistory(ended: Boolean = false) {
        val cur = _current.value ?: return
        if (cur.isLocal) return
        val dur = _durationMs.value
        val pos = _positionMs.value
        val listened = (pos - playedFromMs).coerceAtLeast(0L)
        val completed = ended || (dur > 0 && pos >= dur - 4000L)
        val skipped = !completed && dur > 20_000L && listened in 1..9_000L
        app.history.onProgress(cur.key, completed, skipped)
    }

    private fun loadCurrent(autoPlay: Boolean) {
        val song = _queue.value.getOrNull(_index.value) ?: return
        startLoad(song, autoPlay, force = false)
    }

    /** 解析请求带的偏好音质（逐曲首选 > 默认播放音质） */
    fun preferredFor(song: Song): String = app.songPrefs[song.key] ?: app.settings.state.value.defaultQuality

    /**
     * 为当前曲目切换音质并立即重新解析播放（如 选中「臻品母带」→ 请求 master，经 QMC 解密播放）。
     * 若该曲/该源不提供所选音质，会按真实降级链降级并在 note 中说明。
     */
    fun setSongQuality(quality: String) {
        val song = _current.value ?: return
        app.setSongPref(song.key, quality)
        _songQuality.value = quality
        if (isPendingRestore()) return   // 还原待播状态：只改首选档位，点播放时按新档位加载
        // 热切保持当前进度：不强制作废地址缓存 —— 若目标档位 240s 内解析过（如刚切走又切回）则 0 积分直接命中；
        // 否则按新档位解析（仅当目标档位未缓存时才会请求），并从原位置继续
        val keepAt = _positionMs.value
        startLoad(song, autoPlay = isPlaying.value || runCatching { player.playWhenReady }.getOrDefault(false), force = false, startAtMs = keepAt)
    }

    /** 恢复跟随默认音质 */
    fun clearSongQuality() {
        val song = _current.value ?: return
        app.setSongPref(song.key, null)
        _songQuality.value = null
        if (isPendingRestore()) return
        val keepAt = _positionMs.value
        startLoad(song, autoPlay = isPlaying.value || runCatching { player.playWhenReady }.getOrDefault(false), force = false, startAtMs = keepAt)
    }

    private fun startLoad(song: Song, autoPlay: Boolean, force: Boolean, startAtMs: Long = 0L) {
        val token = ++loadToken
        loadJob?.cancel()
        lyricJob?.cancel()
        netRetryJob?.cancel()
        netRetry = 0
        retryCount = 0
        triedFallback = false
        resumeAtMs = startAtMs.coerceAtLeast(0L)
        currentUrl = ""
        _error.value = null
        _restored.value = false
        // v2.2.16：切到另一首歌时不清旧地址、不提前 stop 播放器 —— 旧歌继续播到新地址解析完成，
        // 再从同一帧换成新曲目（避免“停止→空白/待解析→重新播放”的闪一下）。同一首重载（重试/换音质）保持原逻辑。
        val switchingTrack = _current.value?.key != song.key
        if (!switchingTrack) _resolvedInfo.value = null
        _current.value = song
        _positionMs.value = resumeAtMs
        _durationMs.value = song.duration.toLong() * 1000L
        _bufferedMs.value = 0L
        _lyric.value = LyricState(loading = true)
        _lyricIndex.value = -1
        _playingLocal.value = false
        _resolving.value = false
        _songQuality.value = app.songPrefs[song.key]
        beginPlayLatency(song)
        serviceStarter?.invoke()
        // 立即持久化「当前曲目」快照（保留待续播位置），进程被杀也能恢复到这首歌
        lastSavedAt = 0L
        persistSnapshotNow(song)
        onPlayerChanged?.invoke()
        // v2.2.1：系统媒体卡上一首/下一首可用性随队列刷新（只触发 PlayerInfo 刷新，不打断播放）
        notifyQueueChanged(force = true)
        // 智能续播 / 自动补歌：保证当前之后至少 2 首（关闭「智能续播」则不补），不打断当前播放
        scope.launch {
            delay(300)
            try { maybeSmartContinue("startLoad") } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.e(TAG, "maybeSmartContinue(startLoad) crashed", e) }
        }

        val p = player
        // v2.2.16：切歌时不 stop（旧歌继续播到 setMedia 换曲那一刻），只保留播放意图
        if (!switchingTrack) p.stop()
        p.playWhenReady = autoPlay

        // 歌词与解析并行（本地文件没有在线歌词）
        if (!song.isLocal) lyricJob = scope.launch(Dispatchers.IO) { loadLyric(song, token) }

        loadJob = scope.launch {
            try {
                // 1) 优先本地已下载文件（0 积分、离线可播）
                val local = if (app.settings.state.value.preferLocal) app.store.findLocalFor(song) else null
                if (local != null) {
                    _playingLocal.value = true
                    lastResolvedAt = System.currentTimeMillis()
                    _resolvedInfo.value = ResolvedUrl(url = local.localUri, quality = local.localQuality.ifBlank { "local" }, ext = local.localPath.substringAfterLast('.', "flac"))
                    setMedia(local.localUri, song.copy(title = local.title, artist = local.artist, album = local.album.ifBlank { song.album }, artwork = local.artwork.ifBlank { song.artwork }), isLocal = true)
                    if (token != loadToken) return@launch
                    if (resumeAtMs > 0) app.showToast("从 ${com.wxmusic.app.core.Text.fmtTime((resumeAtMs / 1000).toInt())} 继续播放（本地文件，0 积分）") else app.showToast("正在播放本地文件（${local.localQuality.uppercase()}，0 积分）")
                    recordRecent(song)
                    return@launch
                }
                // 2) 在线解析（240s 缓存；命中缓存 0 积分；QQ 账号音源直连腾讯、不走万象积分）
                _resolving.value = true
                val pref = preferredFor(song)
                app.repo.rememberSong(song)
                if (song.source == com.wxmusic.app.core.Src.QQ_ACCT) app.repo.rememberQqSong(song)
                val r = app.repo.resolve(song.source, song.id, pref, force = force)
                if (token != loadToken) return@launch
                _resolving.value = false
                _resolvedInfo.value = r
                currentUrl = r.url
                lastResolvedAt = System.currentTimeMillis()
                if (song.source == com.wxmusic.app.core.Src.QQ_ACCT) {
                    // 未登录 / 权限不足自动降级时提示
                    app.repo.lastQqDowngrade?.let { app.showToast(it, isError = false) }
                } else {
                    if (r.fromCache) app.ledger.addSaved(if (Quality.isLossless(r.quality)) 1.0 else 0.5)
                    // 降级提示（如选了母带但该曲/该源没有母带 → 已降级为 FLAC/320K）
                    if (r.note.isNotBlank()) app.showToast(r.note, isError = false)
                }
                // 酷我 臻品母带/全景声：QMC 加密流 → 用 wxqmc:// 交给 QmcDataSource 边读边解密
                val playUrl = if (r.encryption == "qmc" && r.ekey.isNotBlank()) com.wxmusic.app.data.MediaHttpFactory.qmcUri(r.url, r.ekey) else r.url
                setMedia(playUrl, song, isLocal = false)
                recordRecent(song)
                if (resumeAtMs >= PlaybackRestore.MIN_RESUME_MS) app.showToast("从 ${com.wxmusic.app.core.Text.fmtTime((resumeAtMs / 1000).toInt())} 继续播放")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (token != loadToken) return@launch
                _resolving.value = false
                _error.value = when (e) {
                    is ApiException -> e.msg
                    else -> e.message ?: "解析播放地址失败"
                }
                _buffering.value = false
                _isPlaying.value = false
                // v2.3.0 审计 #1：切歌时旧曲 A 仍在播放器里 —— 新曲 B 解析失败必须把 A 停掉并清掉旧音质信息，否则点播放会接着播 A
                if (switchingTrack) { runCatching { p.stop() }; _resolvedInfo.value = null }
                p.playWhenReady = false
                app.showToast("解析失败：${_error.value}", isError = true)
                onPlayerChanged?.invoke()
            }
        }
    }

    // ------------------------------------------------------------ ColorOS 流体云 / 系统心形元数据（v2.0.4）

    private fun artUriFor(song: Song): String? {
        val localCover = app.store.coverFile(song)
        return when {
            song.artwork.isNotBlank() -> song.artwork
            localCover.exists() -> Uri.fromFile(localCover).toString()
            else -> null
        }
    }

    /** 当前曲 metadata extras：ratingUri（心形深链）+ lyricInfo（JSON）+ 旧 RATING/USER_RATING 兼容 */
    private fun extrasFor(song: Song): Bundle {
        val recorded = app.store.isRecorded(song.source, song.id)
        val lyr = _lyric.value
        val has = MediaExtrasCodec.hasLyric(lyr.raw, lyr.plain)
        return Bundle().apply {
            putString(MediaExtrasCodec.KEY_RATING_URI, MediaExtrasCodec.RATING_URI_LIKE)
            putString(
                MediaExtrasCodec.KEY_LYRIC_INFO,
                MediaExtrasCodec.lyricInfoJson(
                    songName = song.title,
                    artist = song.artist,
                    songId = song.id,
                    lyric = lyr.raw,
                    noLyric = !has
                )
            )
            // 兼容读取旧 key 的厂商系统（ColorOS 会读 RATING 决定心形实心/空心）
            val rating = RatingCompat.newHeartRating(recorded)
            putParcelable("android.media.metadata.RATING", rating)
            putParcelable("android.media.metadata.USER_RATING", rating)
        }
    }

    private fun buildMetadata(song: Song): MediaMetadata {
        val recorded = app.store.isRecorded(song.source, song.id)
        val durMs = when {
            durationMs.value > 0 -> durationMs.value
            song.duration > 0 -> song.duration * 1000L
            else -> 0L
        }
        return MediaMetadata.Builder()
            .setTitle(song.title)
            .setArtist(song.artist)
            .setAlbumTitle(song.album.ifBlank { null })
            .setArtworkUri(artUriFor(song)?.let { Uri.parse(it) })
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setUserRating(HeartRating(recorded))
            .setDurationMs(if (durMs > 0) durMs else null)
            .setExtras(extrasFor(song))
            .build()
    }

    private fun requestMetadataFor(song: Song): MediaItem.RequestMetadata =
        MediaItem.RequestMetadata.Builder()
            .setExtras(extrasFor(song))
            .build()

    /**
     * 刷新当前曲目的 metadata（入库状态变化 / 歌词加载完成时调用；不要每帧调用）：
     * 用 replaceMediaItem 原位替换当前 MediaItem，保持播放；若个别机型导致位置跳变则回 seek 到原位置。
     * v2.0.5：整个函数体（含所有 player.* 读取）都在主线程执行 —— 歌词加载完成时调用方在 IO/Default 线程。
     */
    private fun refreshMetadataForCurrent() {
        onPlayerThread {
            val song = _current.value ?: return@onPlayerThread
            val p = runCatching { player }.getOrNull() ?: return@onPlayerThread
            val idx = runCatching { p.currentMediaItemIndex }.getOrNull() ?: return@onPlayerThread
            if (idx < 0) return@onPlayerThread
            val item = runCatching { p.getMediaItemAt(idx) }.getOrNull() ?: return@onPlayerThread
            if (MediaIds.decode(item.mediaId ?: "") != song.key) return@onPlayerThread
            val pos = runCatching { p.currentPosition }.getOrDefault(0L)
            val newItem = item.buildUpon()
                .setMediaMetadata(buildMetadata(song))
                .setRequestMetadata(requestMetadataFor(song))
                .build()
            runCatching { p.replaceMediaItem(idx, newItem) }
            val nowPos = runCatching { p.currentPosition }.getOrDefault(pos)
            if (kotlin.math.abs(nowPos - pos) > 1000L) runCatching { p.seekTo(pos) }
        }
    }

    private fun setMedia(uri: String, song: Song, isLocal: Boolean) {
        val p = player
        val meta = buildMetadata(song)
        val startAt = resumeAtMs
        resumeAtMs = 0L
        val item = MediaItem.Builder()
            .setMediaId(MediaIds.encode(song.key))
            .setUri(Uri.parse(uri))
            .setMediaMetadata(meta)
            .setRequestMetadata(requestMetadataFor(song))
            .build()
        if (startAt > 0L) {
            // 断点续播：带起始位置 prepare（在线重新解析地址后从该位置继续；本地文件同理）
            p.setMediaItem(item, startAt)
        } else {
            p.setMediaItem(item)
        }
        p.prepare()
    }

    private suspend fun loadLyric(song: Song, token: Int) {
        val raw = app.repo.lyric(song.source, song.id)
        val parsed = withContext(Dispatchers.Default) { LrcParser.parseWithMeta(raw) }
        if (token != loadToken) return
        _lyric.value = LyricState(raw = raw, lines = parsed.lines, plain = parsed.plain, loading = false, error = if (raw.isBlank()) "暂无歌词" else "")
        _lyricIndex.value = LrcParser.indexAt(parsed.lines, _positionMs.value)
        refreshMetadataForCurrent()   // 歌词加载完成更新 lyricInfo（每次切歌只更新一次，不随每句刷新）
    }

    /** v2.2.12：清除残留播放错误（换新 Key / 成功播放 / 设置页保存后调用） */
    fun clearPlaybackError() {
        if (_error.value != null) _error.value = null
    }

    /** 手动重试当前曲目（忽略地址缓存、歌词也重试） */
    fun retryCurrent() {
        val song = _current.value ?: return
        if (!song.isLocal) app.repo.invalidateUrl(song.source, song.id)
        startLoad(song, autoPlay = true, force = true)
    }

    // ------------------------------------------------------------------ error handling

    private fun handlePlaybackError(error: PlaybackException) {
        val song = _current.value ?: return
        val codeName = PlaybackException.getErrorCodeName(error.errorCode)
        val httpCode = (error.cause as? androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException)?.responseCode
        val detail = com.wxmusic.app.core.TrackError.describe(codeName, httpCode, (error.cause ?: error).javaClass.simpleName)
        Log.w(TAG, "playback error $detail for ${song.key}: ${error.message}")
        if (_playingLocal.value || song.isLocal) {
            _isPlaying.value = false
            _error.value = "本地文件无法播放（可能已被移动或删除）"
            app.showToast("播放失败：${_error.value}", isError = true)
            return
        }
        // v1.7.0：锁屏/后台被系统冻结后网络断开/超时 → 静默退避重试（1s→2s→4s，最多 3 次，直接重试原地址不花积分）
        val wasPlayWhenReady = runCatching { player.playWhenReady }.getOrDefault(false)
        if (com.wxmusic.app.core.BgPolicy.isNetworkishError(codeName, httpCode) && wasPlayWhenReady && netRetry < com.wxmusic.app.core.BgPolicy.MAX_NET_RETRIES) {
            netRetry++
            val waitMs = com.wxmusic.app.core.BgPolicy.retryDelayMs(netRetry)
            val token = loadToken
            Log.i(TAG, "network error ($codeName) for ${song.key}, silent retry #$netRetry in ${waitMs}ms")
            netRetryJob?.cancel()
            netRetryJob = scope.launch {
                delay(waitMs)
                if (token != loadToken) return@launch
                val p = player
                if (p.playbackState == Player.STATE_IDLE) {
                    val pos = _positionMs.value
                    runCatching { p.seekTo(pos) }
                    p.prepare()
                    p.playWhenReady = true
                }
            }
            return
        }
        // 第一次失败：视为地址过期 / 403 / 网络抖动 → 强制重新解析一次并重试
        if (retryCount == 0) {
            retryCount = 1
            val token = ++loadToken
            loadJob?.cancel()
            val posBefore = _positionMs.value.takeIf { it > 0 } ?: resumeAtMs
            val friendly = if (song.source == com.wxmusic.app.core.Src.KUWO) com.wxmusic.app.core.CacheFreshness.friendlyExpiredMessage() else null
            app.showToast(friendly ?: "播放出错（${codeName}${if (httpCode != null) " · HTTP $httpCode" else ""}），正在重新解析地址…", isError = true)
            loadJob = scope.launch {
                try {
                    _resolving.value = true
                    val r = app.repo.resolve(song.source, song.id, preferredFor(song), force = true)
                    if (token != loadToken) return@launch
                    _resolving.value = false
                    _resolvedInfo.value = r
                    currentUrl = r.url
                    lastResolvedAt = System.currentTimeMillis()
                    if (song.source == com.wxmusic.app.core.Src.QQ_ACCT) app.repo.lastQqDowngrade?.let { app.showToast(it, isError = false) }
                    else if (r.note.isNotBlank()) app.showToast(r.note, isError = false)
                    val playUrl = if (r.encryption == "qmc" && r.ekey.isNotBlank()) com.wxmusic.app.data.MediaHttpFactory.qmcUri(r.url, r.ekey) else r.url
                    // 重解析成功后从出错位置继续（不从头开始）
                    resumeAtMs = posBefore
                    setMedia(playUrl, song, isLocal = false)
                    player.playWhenReady = true
                } catch (e: Exception) {
                    if (token != loadToken) return@launch
                    _resolving.value = false
                    tryFallbackOrFail(song, detail, (e as? ApiException)?.msg ?: e.message ?: "")
                }
            }
            return
        }
        tryFallbackOrFail(song, detail, "")
    }

    /**
     * 候选尝试：当前曲目重解析后仍失败 → 在队列里寻找“同名（规范化 title|artist 相同）的其他源”候选尝试；
     * 没有候选 → 提示错误（toast 带错误信息），保留队列与当前曲目，用户可手动重试或换一首。
     */
    private fun tryFallbackOrFail(song: Song, codeName: String, extra: String) {
        if (!triedFallback) {
            triedFallback = true
            val q = _queue.value
            val alt = q.firstOrNull { s ->
                !s.isLocal && s.normKey == song.normKey && !(s.source == song.source && s.id == song.id)
            }
            if (alt != null) {
                app.showToast("《${song.title}》此源播放失败（$codeName），自动尝试候选：${alt.displayPlatform}", isError = true)
                // 用候选替换队列当前位置，保持索引一致；保留当前进度位置
                val keepAt = _positionMs.value
                val q2 = _queue.value.toMutableList()
                if (_index.value in q2.indices) q2[_index.value] = alt
                _queue.value = q2
                startLoad(alt, autoPlay = true, force = false, startAtMs = keepAt)
                return
            }
        }
        val safeExtra = if (com.wxmusic.app.core.CacheFreshness.isVipExpiredMessage(extra)) com.wxmusic.app.core.CacheFreshness.friendlyExpiredMessage() else extra
        val detail = com.wxmusic.app.core.TrackError.failText(codeName, safeExtra)
        _error.value = detail
        _isPlaying.value = false
        _buffering.value = false
        player.playWhenReady = false
        // toast 直接带上错误码（codeName / HTTP 状态 / 异常类型），方便用户反馈定位
        app.showToast("$detail，可点重试或换一个音源", isError = true)
        onPlayerChanged?.invoke()
    }

    /** 测试/退出用 */
    fun release() {
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) { onPlayerThread { release() }; return }
        loadJob?.cancel()
        lyricJob?.cancel()
        tickerJob?.cancel()
        netRetryJob?.cancel()
        try { player.release() } catch (_: Exception) {}
    }
}
