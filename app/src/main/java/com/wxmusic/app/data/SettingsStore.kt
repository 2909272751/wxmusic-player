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
    val batteryTipShown: Boolean = false
)

class SettingsStore(app: Context) {
    companion object {
        /** 开发测试 Key，用户可在设置页改成自己的 Key */
        const val DEFAULT_KEY = "sk-f2f32c3f150b67cdcebb144d8e39b904"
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
        batteryTipShown = prefs.getBoolean("batteryTipShown", false)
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
}
