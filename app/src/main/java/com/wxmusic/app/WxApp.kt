package com.wxmusic.app

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.wxmusic.app.core.Song
import com.wxmusic.app.data.ApiClient
import com.wxmusic.app.data.DownloadManager
import com.wxmusic.app.data.LibraryStore
import com.wxmusic.app.data.PointLedger
import com.wxmusic.app.data.QqAccount
import com.wxmusic.app.data.QqClient
import com.wxmusic.app.data.SearchRepository
import com.wxmusic.app.data.SettingsStore
import com.wxmusic.app.player.PlaybackController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/** 全局单例容器：手动依赖注入，冷启动不反射、不初始化多余组件，保证秒开。 */
class WxApp : Application() {
    lateinit var settings: SettingsStore
        private set
    lateinit var api: ApiClient
        private set
    lateinit var store: LibraryStore
        private set
    lateinit var repo: SearchRepository
        private set
    lateinit var downloads: DownloadManager
        private set
    /** 官方 QQ 音乐账号音源：直连腾讯接口，不消耗万象积分 */
    lateinit var qqClient: QqClient
        private set
    lateinit var qqAccount: QqAccount
        private set
    val ledger = PointLedger()
    /** 逐曲首选音质（song.key → quality）：卡片「音质明细」点选 / 播放页音质菜单写入，持久化到本机，在线解析与下载都沿用 */
    val playbackPrefs = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val playbackPrefsFile by lazy { java.io.File(filesDir, "playback_prefs.json") }

    fun loadPlaybackPrefs() {
        runCatching {
            if (playbackPrefsFile.exists()) {
                playbackPrefsFile.readText().split('\n').mapNotNull { line ->
                    val i = line.indexOf('='); if (i <= 0) null else line.substring(0, i) to line.substring(i + 1)
                }.forEach { (k, v) -> playbackPrefs[k] = v }
            }
        }
    }

    fun setPlaybackPref(songKey: String, quality: String?) = synchronized(playbackPrefs) {
        if (quality == null) playbackPrefs.remove(songKey) else playbackPrefs[songKey] = quality
        runCatching { playbackPrefsFile.writeText(playbackPrefs.entries.joinToString("\n") { it.key + "=" + it.value }) }
    }
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 播放控制器（首次访问时在主线程懒创建；播放服务也复用同一个实例） */
    val playback: PlaybackController by lazy { PlaybackController(this) }

    /** 全局 Toast / 提示消息（单次事件，UI 消费后清空） */
    data class UiMessage(val id: Long, val text: String, val isError: Boolean = false)
    private val _toast = MutableStateFlow<UiMessage?>(null)
    val toast: StateFlow<UiMessage?> = _toast.asStateFlow()
    private var msgSeq = 0L

    /** 在线状态（用于错误页提示） */
    private val _online = MutableStateFlow(true)
    val online: StateFlow<Boolean> = _online.asStateFlow()

    override fun onCreate() {
        super.onCreate()
        settings = SettingsStore(this)
        api = ApiClient().also { it.apiKey = settings.state.value.apiKey }
        store = LibraryStore(this)
        qqClient = QqClient()
        qqAccount = QqAccount(this, qqClient)
        repo = SearchRepository(api, File(cacheDir, "wx_cache"), ledger, qqClient, qqAccount)
        repo.qqAccountRef = qqAccount
        downloads = DownloadManager.get(this).also {
            it.library = store; it.repo = repo; it.settings = settings
            it.onNotify = { m, err -> showToast(m, err) }
            // 某首歌在播放页手动选过音质 → 下载时优先用它（否则用默认下载音质）
            it.qualityOverride = { song -> playbackPrefs[song.key] }
        }
        loadPlaybackPrefs()
        // 刷新本地已下载文件（后台线程，不阻塞冷启动）
        appScope.launch { runCatching { store.refreshLocal() } }
        // QQ 音乐登录态：启动后在后台校验/自动刷新一次（失败则标记为需重新登录，不阻塞界面）
        if (qqAccount.isLoggedIn) appScope.launch { runCatching { qqAccount.verifyAndEnrich() } }
        observeNetwork()
    }

    private fun observeNetwork() {
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            _online.value = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ?: false
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) { _online.value = true }
                override fun onLost(network: Network) { _online.value = false }
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    _online.value = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                }
            })
        } catch (_: Exception) {
            _online.value = true
        }
    }

    fun showToast(text: String, isError: Boolean = false) {
        _toast.value = UiMessage(++msgSeq, text, isError)
    }

    fun clearToast(id: Long) {
        if (_toast.value?.id == id) _toast.value = null
    }

    /** 入库（0 积分）：只保存歌曲信息；已入库则移除。返回操作后是否处于已入库状态 */
    fun toggleRecord(song: Song): Boolean {
        if (song.isLocal) return false
        return if (store.isRecorded(song.source, song.id)) {
            store.removeRecord(song.source, song.id)
            showToast("已从入库记录移除")
            false
        } else {
            store.addRecord(song)
            showToast("已入库（只记录不下载，之后搜索优先命中、0 积分）")
            true
        }
    }
}
