package com.wxmusic.app.player

import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.wxmusic.app.WxApp
import com.wxmusic.app.core.ApiException
import com.wxmusic.app.core.LrcLine
import com.wxmusic.app.core.LrcParser
import com.wxmusic.app.core.PlayMode
import com.wxmusic.app.core.Quality
import com.wxmusic.app.core.ResolvedUrl
import com.wxmusic.app.core.Song
import com.wxmusic.app.data.ApiClient
import com.wxmusic.app.data.MediaHttpFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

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
    private val songQualityOverride: Map<String, String> get() = app.playbackPrefs   // song.key → 音质（持久化在 WxApp）

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _shuffleOrder = MutableStateFlow<List<Int>>(emptyList())
    private val _shuffleCursor = MutableStateFlow(-1)

    /** 由 PlaybackService 设置：播放状态变化时回调（用于更新媒体会话/通知） */
    var onPlayerChanged: (() -> Unit)? = null

    /** 请求启动 PlaybackService（由控制器在需要后台播放时调用） */
    var serviceStarter: (() -> Unit)? = null

    // ------------------------------------------------------------------ player

    val player: ExoPlayer by lazy {
        val ok = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
        val httpFactory = MediaHttpFactory(app, ok, ApiClient.UA, app.cacheDir)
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

    private var tickerJob: Job? = null

    private fun attachTicker(p: ExoPlayer) {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (true) {
                if (p.isPlaying || p.playbackState == Player.STATE_BUFFERING) {
                    _positionMs.value = p.currentPosition.coerceAtLeast(0L)
                    val d = p.duration
                    if (d != C.TIME_UNSET && d > 0) _durationMs.value = d
                    _bufferedMs.value = p.bufferedPosition.coerceAtLeast(0L)
                    val lines = _lyric.value.lines
                    if (lines.isNotEmpty()) {
                        val idx = LrcParser.indexAt(lines, _positionMs.value)
                        if (idx != _lyricIndex.value) _lyricIndex.value = idx
                    }
                }
                delay(if (p.isPlaying) 50 else 250)
            }
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _isPlaying.value = isPlaying
            onPlayerChanged?.invoke()
        }
        override fun onPlaybackStateChanged(playbackState: Int) {
            _buffering.value = playbackState == Player.STATE_BUFFERING
            if (playbackState == Player.STATE_ENDED) onTrackEnded()
            if (playbackState == Player.STATE_READY) {
                val d = player.duration
                if (d != C.TIME_UNSET && d > 0) _durationMs.value = d
                _error.value = null
                onPlayerChanged?.invoke()
            }
        }
        override fun onPlayerError(error: PlaybackException) {
            handlePlaybackError(error)
        }
    }

    // ------------------------------------------------------------------ queue ops

    /** 播放列表中的第 index 首（替换整个队列） */
    fun playFrom(list: List<Song>, index: Int) {
        if (list.isEmpty() || index !in list.indices) return
        _queue.value = list.toList()
        _index.value = index
        resetShuffle(index)
        loadCurrent(autoPlay = true)
    }

    /** 播放单曲（队列里已有则跳过去，否则追加到队列尾） */
    fun playNow(song: Song) {
        val q = _queue.value
        val existing = q.indexOfFirst { it.key == song.key && it.source == song.source }
        if (existing >= 0) {
            _index.value = existing
            resetShuffle(existing)
        } else {
            _queue.value = q + song
            _index.value = _queue.value.size - 1
            resetShuffle(_index.value)
        }
        loadCurrent(autoPlay = true)
    }

    /** 插入为“下一首播放” */
    fun playNext(song: Song) {
        val q = _queue.value.toMutableList()
        q.removeAll { it.key == song.key && it.source == song.source }
        val at = (_index.value + 1).coerceIn(0, q.size)
        q.add(at, song)
        _queue.value = q
        if (_playMode.value == PlayMode.SHUFFLE) rebuildShuffle(q.size, _index.value)
    }

    /** 从队列移除（若移除的是当前曲目，则从该位置开始播放新曲目；队列清空则停止） */
    fun removeFromQueue(position: Int) {
        val q = _queue.value.toMutableList()
        if (position !in q.indices) return
        q.removeAt(position)
        val cur = _index.value
        _queue.value = q
        if (q.isEmpty()) {
            stop()
            return
        }
        if (position < cur) {
            _index.value = cur - 1
            rebuildShuffle(q.size, _index.value)
        } else if (position == cur) {
            _index.value = position.coerceAtMost(q.size - 1)
            resetShuffle(_index.value)
            loadCurrent(autoPlay = _isPlaying.value)
        }
    }

    fun clearQueue() {
        stop()
        _queue.value = emptyList()
        _index.value = -1
        _shuffleOrder.value = emptyList()
        _shuffleCursor.value = -1
    }

    fun jumpTo(position: Int) {
        val q = _queue.value
        if (position !in q.indices) return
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
        if (q.isEmpty()) return false
        val n = nextIndex(q.size, userInitiated)
        if (n == null) {
            if (userInitiated && q.isNotEmpty()) {
                // 单曲队列点“下一首”：重播当前曲
                loadCurrent(autoPlay = true)
                return true
            }
            return false
        }
        _index.value = n
        loadCurrent(autoPlay = true)
        return true
    }

    fun previous() {
        val q = _queue.value
        if (q.isEmpty()) return
        // 播放超过 3 秒时“上一首”先回到本曲开头（与主流播放器一致）
        if (_positionMs.value > 3000L) {
            seekTo(0L)
            return
        }
        val n = prevIndex(q.size) ?: return
        _index.value = n
        loadCurrent(autoPlay = true)
    }

    /** 切到相邻曲目但保持播放/暂停状态（移除当前曲目时用） */
    private fun onTrackEnded() {
        val q = _queue.value
        if (q.isEmpty()) return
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
                val n = nextIndex(q.size, userInitiated = false)
                if (n == null) {
                    // 一轮放完：停止
                    _isPlaying.value = false
                    onPlayerChanged?.invoke()
                } else {
                    _index.value = n
                    loadCurrent(autoPlay = true)
                }
            }
        }
    }

    private fun nextIndex(size: Int, userInitiated: Boolean): Int? {
        if (size <= 1) return if (userInitiated && size == 1) _index.value else null
        return when (_playMode.value) {
            PlayMode.ORDER, PlayMode.REPEAT_ONE -> (_index.value + 1) % size
            PlayMode.SHUFFLE -> {
                val ord = _shuffleOrder.value
                val cur = _shuffleCursor.value
                if (ord.size == size && cur + 1 < ord.size) {
                    _shuffleCursor.value = cur + 1
                    ord[cur + 1]
                } else null   // 一轮洗牌播放完毕
            }
        }
    }

    private fun prevIndex(size: Int): Int? {
        if (size <= 1) return if (size == 1) _index.value else null
        return when (_playMode.value) {
            PlayMode.ORDER, PlayMode.REPEAT_ONE -> (_index.value - 1 + size) % size
            PlayMode.SHUFFLE -> {
                val ord = _shuffleOrder.value
                val cur = _shuffleCursor.value
                if (ord.size == size && cur > 0) {
                    _shuffleCursor.value = cur - 1
                    ord[cur - 1]
                } else _index.value
            }
        }
    }

    /** [first, 其余乱序] */
    private fun shuffled(size: Int, first: Int): List<Int> = listOf(first) + (0 until size).filter { it != first }.shuffled()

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

    fun togglePlayPause() {
        if (_current.value == null) return
        val p = player
        if (p.isPlaying) p.pause()
        else if (p.playbackState == Player.STATE_IDLE || p.playbackState == Player.STATE_ENDED || p.playbackState == Player.STATE_READY) p.play()
        else if (p.playbackState == Player.STATE_BUFFERING) p.playWhenReady = true
        else loadCurrent(autoPlay = true)
    }

    fun play() {
        if (_current.value == null) return
        val p = player
        if (p.playbackState == Player.STATE_IDLE) loadCurrent(autoPlay = true) else { p.playWhenReady = true; if (p.playbackState != Player.STATE_BUFFERING) p.play() }
    }

    fun pause() {
        player.pause()
    }

    fun stop() {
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
        onPlayerChanged?.invoke()
    }

    fun seekTo(ms: Long) {
        val dur = _durationMs.value
        val target = ms.coerceIn(0L, if (dur > 0) dur else Long.MAX_VALUE)
        player.seekTo(target)
        _positionMs.value = target
        val lines = _lyric.value.lines
        if (lines.isNotEmpty()) _lyricIndex.value = LrcParser.indexAt(lines, target)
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
    /** 当前曲目的“实际播放地址”，用于强制刷新时与旧地址比较 */
    private var currentUrl: String = ""

    private fun loadCurrent(autoPlay: Boolean) {
        val song = _queue.value.getOrNull(_index.value) ?: return
        startLoad(song, autoPlay, force = false)
    }

    /** 当前歌实际使用的偏好音质：单曲选择优先，否则用设置里的默认音质 */
    fun effectiveQuality(song: Song? = _current.value): String {
        if (song == null) return app.settings.state.value.defaultQuality
        return songQualityOverride[song.key] ?: app.settings.state.value.defaultQuality
    }

    /** 解析请求带的偏好音质（对外暴露给下载等复用） */
    fun preferredFor(song: Song): String = songQualityOverride[song.key] ?: app.settings.state.value.defaultQuality

    /**
     * 为当前曲目切换音质并立即重新解析播放（如 选中「臻品母带」→ 请求 master，经 QMC 解密播放）。
     * 若该曲/该源不提供所选音质，会按真实降级链降级并在 note 中说明。
     */
    fun setSongQuality(quality: String) {
        val song = _current.value ?: return
        app.setPlaybackPref(song.key, quality)
        _songQuality.value = quality
        app.repo.invalidateUrl(song.source, song.id)
        startLoad(song, autoPlay = isPlaying.value || player.playWhenReady, force = true)
    }

    /** 恢复跟随默认音质 */
    fun clearSongQuality() {
        val song = _current.value ?: return
        app.setPlaybackPref(song.key, null)
        _songQuality.value = null
        app.repo.invalidateUrl(song.source, song.id)
        startLoad(song, autoPlay = isPlaying.value || player.playWhenReady, force = true)
    }

    private fun startLoad(song: Song, autoPlay: Boolean, force: Boolean) {
        val token = ++loadToken
        loadJob?.cancel()
        lyricJob?.cancel()
        retryCount = 0
        triedFallback = false
        currentUrl = ""
        _error.value = null
        _current.value = song
        _positionMs.value = 0L
        _durationMs.value = song.duration.toLong() * 1000L
        _bufferedMs.value = 0L
        _resolvedInfo.value = null
        _lyric.value = LyricState(loading = true)
        _lyricIndex.value = -1
        _playingLocal.value = false
        _resolving.value = false
        _songQuality.value = songQualityOverride[song.key]
        serviceStarter?.invoke()
        onPlayerChanged?.invoke()

        val p = player
        p.stop()
        p.playWhenReady = autoPlay

        // 歌词与解析并行（本地文件没有在线歌词）
        if (!song.isLocal) lyricJob = scope.launch(Dispatchers.IO) { loadLyric(song, token) }

        loadJob = scope.launch {
            try {
                // 1) 优先本地已下载文件（0 积分、离线可播）
                val local = if (app.settings.state.value.preferLocal) app.store.findLocalFor(song) else null
                if (local != null) {
                    _playingLocal.value = true
                    _resolvedInfo.value = ResolvedUrl(url = local.localUri, quality = local.localQuality.ifBlank { "local" }, ext = local.localPath.substringAfterLast('.', "flac"))
                    setMedia(local.localUri, song.copy(title = local.title, artist = local.artist, album = local.album.ifBlank { song.album }, artwork = local.artwork.ifBlank { song.artwork }), isLocal = true)
                    if (token != loadToken) return@launch
                    app.showToast("正在播放本地文件（${local.localQuality.uppercase()}，0 积分）")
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
                p.playWhenReady = false
                app.showToast("解析失败：${_error.value}", isError = true)
                onPlayerChanged?.invoke()
            }
        }
    }

    private fun setMedia(uri: String, song: Song, isLocal: Boolean) {
        val p = player
        val localCover = app.store.coverFile(song)
        val art: String? = when {
            song.artwork.isNotBlank() -> song.artwork
            localCover.exists() -> Uri.fromFile(localCover).toString()
            else -> null
        }
        val meta = MediaMetadata.Builder()
            .setTitle(song.title)
            .setArtist(song.artist)
            .setAlbumTitle(song.album.ifBlank { null })
            .setArtworkUri(art?.let { Uri.parse(it) })
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .build()
        val item = MediaItem.Builder()
            .setMediaId(song.key)
            .setUri(Uri.parse(uri))
            .setMediaMetadata(meta)
            .build()
        p.setMediaItem(item)
        p.prepare()
    }

    private suspend fun loadLyric(song: Song, token: Int) {
        val raw = app.repo.lyric(song.source, song.id)
        val parsed = withContext(Dispatchers.Default) { LrcParser.parseWithMeta(raw) }
        if (token != loadToken) return
        _lyric.value = LyricState(raw = raw, lines = parsed.lines, plain = parsed.plain, loading = false, error = if (raw.isBlank()) "暂无歌词" else "")
        _lyricIndex.value = LrcParser.indexAt(parsed.lines, _positionMs.value)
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
        Log.w(TAG, "playback error $codeName http=$httpCode for ${song.key}: ${error.message}")
        if (_playingLocal.value || song.isLocal) {
            _isPlaying.value = false
            _error.value = "本地文件无法播放（可能已被移动或删除）"
            app.showToast("播放失败：${_error.value}", isError = true)
            return
        }
        // 第一次失败：视为地址过期 / 403 / 网络抖动 → 强制重新解析一次并重试
        if (retryCount == 0) {
            retryCount = 1
            val token = ++loadToken
            loadJob?.cancel()
            app.showToast("播放出错（${if (httpCode != null) "HTTP $httpCode" else codeName}），正在重新解析地址…", isError = true)
            loadJob = scope.launch {
                try {
                    _resolving.value = true
                    val r = app.repo.resolve(song.source, song.id, preferredFor(song), force = true)
                    if (token != loadToken) return@launch
                    _resolving.value = false
                    _resolvedInfo.value = r
                    currentUrl = r.url
                    if (song.source == com.wxmusic.app.core.Src.QQ_ACCT) app.repo.lastQqDowngrade?.let { app.showToast(it, isError = false) }
                    else if (r.note.isNotBlank()) app.showToast(r.note, isError = false)
                    val playUrl = if (r.encryption == "qmc" && r.ekey.isNotBlank()) com.wxmusic.app.data.MediaHttpFactory.qmcUri(r.url, r.ekey) else r.url
                    setMedia(playUrl, song, isLocal = false)
                    player.playWhenReady = true
                } catch (e: Exception) {
                    if (token != loadToken) return@launch
                    _resolving.value = false
                    tryFallbackOrFail(song, httpCode?.let { "HTTP $it" } ?: codeName, (e as? ApiException)?.msg ?: e.message ?: "")
                }
            }
            return
        }
        tryFallbackOrFail(song, httpCode?.let { "HTTP $it" } ?: codeName, "")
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
                // 用候选替换队列当前位置，保持索引一致
                val q2 = _queue.value.toMutableList()
                q2[_index.value] = alt
                _queue.value = q2
                startLoad(alt, autoPlay = true, force = false)
                return
            }
        }
        val detail = buildString {
            append("播放失败（")
            append(codeName)
            if (extra.isNotBlank()) append("：").append(extra)
            append("）")
        }
        _error.value = detail
        _isPlaying.value = false
        _buffering.value = false
        player.playWhenReady = false
        app.showToast("$detail，可点重试或换一个音源", isError = true)
        onPlayerChanged?.invoke()
    }

    /** 测试/退出用 */
    fun release() {
        loadJob?.cancel()
        lyricJob?.cancel()
        tickerJob?.cancel()
        try { player.release() } catch (_: Exception) {}
    }
}
