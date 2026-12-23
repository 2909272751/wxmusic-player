package com.wxmusic.app.data

import android.content.Context
import com.wxmusic.app.core.Quality
import com.wxmusic.app.core.Sources
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AppSettings(
    val apiKey: String = SettingsStore.DEFAULT_KEY,
    val defaultSource: String = Sources.AUTO,
    val defaultQuality: String = Quality.FLAC,          // 默认播放（在线解析）音质
    val downloadQuality: String = Quality.FLAC,         // 默认下载到手机的音质
    val preferLocal: Boolean = true,
    val lyricFontScale: Float = 1f,
    /** 歌词样式：true=沉浸（上一句/当前句/下一句），false=逐行滚动居中 */
    val refinedLyrics: Boolean = true,
    /** 智能续播：队列快播完且用户没有新加歌时，自动把与最近听过的相似的歌追加到队尾（消耗少量万象积分） */
    val smartContinue: Boolean = true,
    val searchHistory: List<String> = emptyList(),
    val starterPicks: List<String> = emptyList(),
    val pointsTipShown: Boolean = false,
    /** QQ 账号音源：首次切到该来源时是否已提示过登录方式 */
    val qqTipShown: Boolean = false,
    /** 后台播放保活：首次启动的「允许后台运行」引导是否已提示（不再提示） */
    val batteryTipShown: Boolean = false,
    /** v2.0.0：首页来源顺序（自定义排序，含隐藏来源） */
    val sourceOrder: List<String> = Sources.DEFAULT_HOME_KEYS + (Sources.ALL.map { it.key } - Sources.DEFAULT_HOME_KEYS.toSet()),
    /** v2.0.0：首页显示的来源（默认 自动/酷我/网易云/咪咕/QQ账号；其余默认关闭，用户可在音源管理打开） */
    val enabledSources: List<String> = Sources.DEFAULT_HOME_KEYS,
    /** v2.0.0：性能模式（关闭实时模糊 Haze，回退静态玻璃）；默认关闭（自动检测低端机见 WxApp） */
    val perfMode: Boolean = false,
    /** v2.0.3：最大播放缓存（MB），只限制在线播放/封面/歌词缓存，下载不受上限；修改后下次启动生效 */
    val maxCacheMb: Int = com.wxmusic.app.core.MediaCachePolicy.DEFAULT_MB,
    /** v2.2.4：播放页手势（封面左右滑切歌、双击进度条 ±10s；双击封面播放/暂停已移除），默认开 */
    val gesturesEnabled: Boolean = true
)

class SettingsStore(app: Context) {
    companion object {
        /** v2.2.0：默认不内置任何 Key（公开发布前移除真实测试 Key）。未填写时在线搜索/解析不可用，界面会引导到设置填写 */
        const val DEFAULT_KEY = ""
        private const val PREF = "wx_settings"
    }

    private val prefs = app.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(load())
    val state: StateFlow<AppSettings> = _state.asStateFlow()

    private fun load(): AppSettings = AppSettings(
        apiKey = prefs.getString("apiKey", DEFAULT_KEY) ?: DEFAULT_KEY,
        defaultSource = prefs.getString("defaultSource", Sources.AUTO) ?: Sources.AUTO,
        defaultQuality = prefs.getString("defaultQuality", Quality.FLAC) ?: Quality.FLAC,
        downloadQuality = prefs.getString("downloadQuality", Quality.FLAC) ?: Quality.FLAC,
        preferLocal = prefs.getBoolean("preferLocal", true),
        lyricFontScale = prefs.getFloat("lyricFontScale", 1f),
        refinedLyrics = prefs.getBoolean("refinedLyrics", true),
        smartContinue = prefs.getBoolean("smartContinue", true),
        searchHistory = (prefs.getString("searchHistory", "") ?: "").split("\n").filter { it.isNotBlank() },
        starterPicks = (prefs.getString("starterPicks", "") ?: "").split("\n").filter { it.isNotBlank() },
        pointsTipShown = prefs.getBoolean("pointsTipShown", false),
        qqTipShown = prefs.getBoolean("qqTipShown", false),
        batteryTipShown = prefs.getBoolean("batteryTipShown", false),
        sourceOrder = prefs.getString("sourceOrder", null)?.split(",")?.filter { it.isNotBlank() }?.let { Sources.normalizeSourceOrder(it) } ?: Sources.normalizeSourceOrder(emptyList()),
        enabledSources = prefs.getString("enabledSources", null)?.split(",")?.filter { it.isNotBlank() }?.toSet()?.toList() ?: Sources.DEFAULT_HOME_KEYS,
        perfMode = prefs.getBoolean("perfMode", false),
        maxCacheMb = com.wxmusic.app.core.MediaCachePolicy.normalizeMb(prefs.getInt("maxCacheMb", com.wxmusic.app.core.MediaCachePolicy.DEFAULT_MB)),
        gesturesEnabled = prefs.getBoolean("gesturesEnabled", true)
    )

    @Synchronized
    fun update(transform: (AppSettings) -> AppSettings): AppSettings {
        val next = transform(_state.value)
        prefs.edit()
            .putString("apiKey", next.apiKey)
            .putString("defaultSource", next.defaultSource)
            .putString("defaultQuality", next.defaultQuality)
            .putString("downloadQuality", next.downloadQuality)
            .putBoolean("preferLocal", next.preferLocal)
            .putFloat("lyricFontScale", next.lyricFontScale)
            .putBoolean("refinedLyrics", next.refinedLyrics)
            .putBoolean("smartContinue", next.smartContinue)
            .putString("searchHistory", next.searchHistory.joinToString("\n"))
            .putString("starterPicks", next.starterPicks.joinToString("\n"))
            .putBoolean("pointsTipShown", next.pointsTipShown)
            .putBoolean("qqTipShown", next.qqTipShown)
            .putBoolean("batteryTipShown", next.batteryTipShown)
            .putString("sourceOrder", next.sourceOrder.joinToString(","))
            .putString("enabledSources", next.enabledSources.joinToString(","))
            .putBoolean("perfMode", next.perfMode)
            .putInt("maxCacheMb", com.wxmusic.app.core.MediaCachePolicy.clampMb(next.maxCacheMb))
            .putBoolean("gesturesEnabled", next.gesturesEnabled)
            .apply()
        _state.value = next
        return next
    }

    fun pushSearchHistory(q: String) {
        val s = q.trim()
        if (s.isEmpty()) return
        update { cur -> cur.copy(searchHistory = (listOf(s) + cur.searchHistory.filter { it != s }).take(12)) }
    }

    fun removeSearchHistory(q: String) = update { cur -> cur.copy(searchHistory = cur.searchHistory.filter { it != q }) }

    fun clearSearchHistory() = update { cur -> cur.copy(searchHistory = emptyList()) }

    fun toggleStarterPick(key: String) = update { cur ->
        if (key in cur.starterPicks) cur.copy(starterPicks = cur.starterPicks - key)
        else cur.copy(starterPicks = (cur.starterPicks + key).distinct().takeLast(60))
    }

    fun markPointsTipShown() { if (!_state.value.pointsTipShown) update { it.copy(pointsTipShown = true) } }

    fun markBatteryTipShown() { if (!_state.value.batteryTipShown) update { it.copy(batteryTipShown = true) } }

    // ------------------------------------------------------------------ v2.0.0 音源自定义

    /** 切换某来源是否在首页显示（至少保留 1 个启用项；「自动」始终可保留）。返回切换后的是否启用 */
    @Synchronized
    fun toggleSourceEnabled(key: String): Boolean {
        val cur = _state.value
        val on = cur.enabledSources.toMutableList()
        val nowOn: Boolean
        if (key in on) {
            if (on.size <= 1) return true   // 至少保留 1 个
            on.remove(key); nowOn = false
        } else { on += key; nowOn = true }
        val enabledNorm = Sources.normalizeSourceOrder(on).filter { it in on }
        update { it.copy(enabledSources = enabledNorm) }
        // 当前默认源被关闭 → 自动回落「自动」
        val after = _state.value
        if (after.defaultSource !in after.enabledSources) {
            update { it.copy(defaultSource = Sources.AUTO) }
            return nowOn
        }
        return nowOn
    }

    /** 调整来源顺序（delta = -1 上移 / +1 下移），返回是否移动成功 */
    @Synchronized
    fun moveSource(key: String, delta: Int): Boolean {
        val cur = _state.value
        val order = cur.sourceOrder.toMutableList()
        val i = order.indexOf(key)
        val j = i + delta
        if (i < 0 || j !in order.indices) return false
        val t = order[i]; order[i] = order[j]; order[j] = t
        update { it.copy(sourceOrder = order) }
        return true
    }

    /** 设为默认音源（仅允许启用中的来源；被关闭的来源回落自动） */
    @Synchronized
    fun setDefaultSource(key: String): String {
        val eff = Sources.effectiveDefaultSource(key, _state.value.enabledSources)
        if (eff != _state.value.defaultSource) update { it.copy(defaultSource = eff) }
        return eff
    }

    fun setPerfMode(on: Boolean) = update { it.copy(perfMode = on) }

    /** v2.1.1：播放页手势总开关 */
    fun setGesturesEnabled(on: Boolean) = update { it.copy(gesturesEnabled = on) }

    /** v2.0.3：设置最大播放缓存（clamp 64MB–4GB）；SimpleCache 已创建时本次运行不热切换 → 下次启动生效 */
    fun setMaxCacheMb(mb: Int): Int {
        val v = com.wxmusic.app.core.MediaCachePolicy.clampMb(mb)
        update { it.copy(maxCacheMb = v) }
        return v
    }
}
