package com.wxmusic.app

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import com.wxmusic.app.core.Song
import com.wxmusic.app.data.ApiClient
import com.wxmusic.app.data.DownloadManager
import com.wxmusic.app.data.HistoryStore
import com.wxmusic.app.data.LibraryStore
import com.wxmusic.app.data.PointLedger
import com.wxmusic.app.data.QqAccount
import com.wxmusic.app.data.QqClient
import com.wxmusic.app.data.RecommendRepository
import com.wxmusic.app.data.SearchRepository
import com.wxmusic.app.data.SettingsStore
import com.wxmusic.app.player.PlaybackController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

/**
 * 全局单例容器：手动依赖注入，冷启动不反射、不初始化多余组件，保证秒开。
 * v1.4.0：除 settings（极小，决定默认 Key/音质）外全部改为 `by lazy` 懒加载——
 * OnCreate 只做 SharedPreferences 读取 + 网络回调注册 + 后台扫描本地文件，首屏用不到的不创建。
 */
class WxApp : Application() {
    val settings: SettingsStore by lazy { SettingsStore(this) }
    val api: ApiClient by lazy { ApiClient().also { it.apiKey = settings.state.value.apiKey } }
    val store: LibraryStore by lazy { LibraryStore(this) }
    val repo: SearchRepository by lazy {
        SearchRepository(api, File(cacheDir, "wx_cache"), ledger, qqClient, qqAccount).also { it.qqAccountRef = qqAccount }
    }
    val downloads: DownloadManager by lazy {
        DownloadManager.get(this).also {
            it.library = store; it.repo = repo; it.settings = settings
            it.onNotify = { m, err -> showToast(m, err) }
            // 某首歌在播放页手动选过音质 → 下载时优先用它（否则用默认下载音质）
            it.qualityOverride = { song -> songPrefs[song.key] }
        }
    }
    /** 官方 QQ 音乐账号音源：直连腾讯接口，不消耗万象积分 */
    val qqClient: QqClient by lazy { QqClient() }
    val qqAccount: QqAccount by lazy { QqAccount(this, qqClient) }
    /** 积分统计账本（持久化到 filesDir/point_stats.json） */
    val ledger: PointLedger by lazy { PointLedger(File(filesDir, "point_stats.json")) }
    /** 相似歌曲 / 智能续播推荐仓库（懒加载，首次用到才创建） */
    val recommender: RecommendRepository by lazy {
        // v2.2.11：推荐/智能续播跟随设置的默认音源；默认 qq_acct 时用 QQ 账号搜索（0 积分）
        RecommendRepository(
            api, ledger, store,
            defaultSourceProvider = { settings.state.value.defaultSource },
            qqSearch = { kw -> repo.searchQq(kw, 1) }
        )
    }
    /** 听歌历史（最近 200 首，含完播/跳过；持久化；首次用到才读取） */
    val history: HistoryStore by lazy { HistoryStore(this) }
    /** 搜索分段 / 详情页（专辑/歌单/榜单/歌手）数据仓库（v1.9.0 发现页移除后仅保留搜索与详情所需） */
    val discover: com.wxmusic.app.data.DiscoverRepository by lazy { com.wxmusic.app.data.DiscoverRepository(api, ledger, qqClient, qqAccount) }
    /** 搜索/曲库共用的详情页导航（专辑/歌单/榜单/歌手/本地歌单详情覆盖层） */
    val discoverNav = com.wxmusic.app.ui.DiscoverNav()
    /** 逐曲首选音质（song.key → quality）：播放页「切换音质」或下载时选定后写入，在线播放与下载都优先使用；持久化到本机 */
    val songPrefs = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val songPrefsFile by lazy { java.io.File(filesDir, "song_quality_prefs.json") }

    fun loadPlaybackPrefs() {
        runCatching {
            if (songPrefsFile.exists()) {
                songPrefsFile.readText().split('\n').mapNotNull { line ->
                    val i = line.indexOf('='); if (i <= 0) null else line.substring(0, i) to line.substring(i + 1)
                }.forEach { (k, v) -> songPrefs[k] = v }
            }
        }
    }

    fun setSongPref(songKey: String, quality: String?) = synchronized(songPrefs) {
        if (quality == null) songPrefs.remove(songKey) else songPrefs[songKey] = quality
        runCatching { songPrefsFile.writeText(songPrefs.entries.joinToString("\n") { it.key + "=" + it.value }) }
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
        com.wxmusic.app.core.Startup.mark("app_onCreate_enter")
        super.onCreate()
        // 只做最轻的事：预创建 settings（首屏要用默认音质/默认源），其余懒加载
        settings
        com.wxmusic.app.core.Startup.mark("app_settings_loaded")
        // 逐曲首选音质：小文件，后台读取（不阻塞主线程）
        appScope.launch { runCatching { loadPlaybackPrefs() } }
        observeNetwork()
        com.wxmusic.app.core.Startup.mark("app_network_observer")
        // 后台线程：刷新本地已下载文件（首次访问 store 时才创建）+ 轻量预热；不阻塞冷启动
        appScope.launch {
            runCatching { store.refreshLocal() }
            com.wxmusic.app.core.Startup.mark("app_local_scan_done(bg)")
            // QQ 音乐登录态：启动后在后台校验/自动刷新一次（失败则标记为需重新登录，不阻塞界面）
            runCatching { if (qqAccount.isLoggedIn) qqAccount.verifyAndEnrich() }
        }
        com.wxmusic.app.core.Startup.mark("app_onCreate_exit")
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

    /** 「加入歌单」选中的待加入歌曲（非空时弹出本地歌单选择弹层；由 MainActivity 渲染并清空） */
    private val _playlistPicker = MutableStateFlow<List<Song>>(emptyList())
    val playlistPicker: StateFlow<List<Song>> = _playlistPicker.asStateFlow()
    fun openPlaylistPicker(songs: List<Song>) { _playlistPicker.value = songs }
    fun closePlaylistPicker() { _playlistPicker.value = emptyList() }

    fun clearToast(id: Long) {
        if (_toast.value?.id == id) _toast.value = null
    }

    /**
     * 后台播放保活提示通知（v1.7.0）：未加入电池优化白名单、正在播放时**只发一次**低优先级通知，
     * 点击直达系统「忽略电池优化」授权（不可用则电池优化列表）。渠道 wx_bg_tip 可在系统里关闭；
     * 已豁免 / 已发过 / 通知权限被拒时静默跳过，不打扰。
     */
    fun maybeNotifyBackgroundTip() {
        runCatching {
            if (com.wxmusic.app.data.BatteryHelper.isExempt(this)) return
            val prefs = getSharedPreferences("wx_ui", Context.MODE_PRIVATE)
            if (prefs.getBoolean("bg_tip_notified", false)) return
            prefs.edit().putBoolean("bg_tip_notified", true).apply()
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val ch = android.app.NotificationChannel("wx_bg_tip", "后台播放提示", android.app.NotificationManager.IMPORTANCE_LOW)
                ch.description = "锁屏持续播放提示（仅提醒一次，可关闭）"
                nm.createNotificationChannel(ch)
            }
            val intent = com.wxmusic.app.data.BatteryHelper.requestIntent(this)
            val pi = android.app.PendingIntent.getActivity(this, 101, intent, android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
            val n = androidx.core.app.NotificationCompat.Builder(this, "wx_bg_tip")
                .setSmallIcon(R.drawable.ic_notification_music)
                .setContentTitle("允许后台运行以避免锁屏被冻结")
                .setContentText("点此把「聚合音乐」加入电池优化白名单")
                .setPriority(androidx.core.app.NotificationCompat.PRIORITY_LOW)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build()
            nm.notify(1003, n)
        }
    }

    /** v2.2.18：收藏 = 加入/移出「我的歌单」（0 积分）。返回操作后是否已收藏 */
    fun toggleRecord(song: Song): Boolean {
        if (song.isLocal) return false
        return if (store.isRecorded(song.source, song.id)) {
            store.removeRecord(song.source, song.id)
            showToast("已从我的歌单移除")
            false
        } else {
            store.addRecord(song)
            showToast("已加入我的歌单（0 积分，之后搜索优先命中）")
            true
        }
    }
}
