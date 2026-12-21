package com.wxmusic.app

import com.wxmusic.app.core.PlayLatency
import com.wxmusic.app.core.RecommendLogic
import com.wxmusic.app.core.Song
import com.wxmusic.app.core.Src
import com.wxmusic.app.core.TrackError
import com.wxmusic.app.core.UiCadence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.4.0 新增纯逻辑测试：ticker 节拍 / 首播延迟打点 / 播放错误文案 / 推荐热门兜底与来源标注 / 语种门槛 */
class V140LogicTest {
    // ---------------- ticker 节拍（UiCadence）
    @Test fun cadence_ticksByVisibility() {
        // 前台 + 全屏播放页展开 + 播放中 → 100ms
        assertEquals(100L, UiCadence.tickDelayMs(playing = true, buffering = false, foregroundResumed = true, nowPlayingExpanded = true))
        // 前台 + 仅迷你条/列表可见 + 播放中 → 250ms
        assertEquals(250L, UiCadence.tickDelayMs(playing = true, buffering = false, foregroundResumed = true, nowPlayingExpanded = false))
        // 缓冲 → 400ms
        assertEquals(400L, UiCadence.tickDelayMs(playing = false, buffering = true, foregroundResumed = true, nowPlayingExpanded = true))
        // 暂停 → 1000ms
        assertEquals(1000L, UiCadence.tickDelayMs(playing = false, buffering = false, foregroundResumed = true, nowPlayingExpanded = true))
        // 退后台：播放/缓冲 500ms（仅节流持久化），暂停 1500ms
        assertEquals(500L, UiCadence.tickDelayMs(playing = true, buffering = false, foregroundResumed = false, nowPlayingExpanded = true))
        assertEquals(500L, UiCadence.tickDelayMs(playing = false, buffering = true, foregroundResumed = false, nowPlayingExpanded = false))
        assertEquals(1500L, UiCadence.tickDelayMs(playing = false, buffering = false, foregroundResumed = false, nowPlayingExpanded = false))
    }

    // ---------------- 首播延迟打点（PlayLatency）
    @Test fun latency_readyAndAudioOncePerLoad() {
        var t = 1000L
        val lat = PlayLatency { t }
        assertEquals(-1L, lat.lastReadyMs)
        lat.begin("kuwo|1")
        assertEquals("kuwo|1", lat.song)
        t = 1650L
        assertEquals(650L, lat.markReady())          // 点击 → STATE_READY = 650ms
        assertEquals(650L, lat.lastReadyMs)
        assertNull(lat.markReady())                  // 同一次加载只记一次
        t = 1900L
        assertEquals(900L, lat.markAudio())          // 点击 → 真正出声 = 900ms
        assertEquals(900L, lat.lastAudioMs)
        assertNull(lat.markAudio())
        // 切歌：重新计时（新一次加载的 ready/audio 独立记录）
        t = 5000L; lat.begin("wangyi|2"); t = 5300L
        assertEquals(300L, lat.markReady())
        assertEquals(300L, lat.lastReadyMs)
        assertNull(lat.markReady())                  // 同一次加载 ready 只记一次
        t = 5450L
        assertEquals(450L, lat.markAudio())
        assertEquals(450L, lat.lastAudioMs)
        assertNull(lat.markAudio())
        // 新一次加载在出声前就结束（例如缓冲失败后再切歌）：未调用 markAudio 前上次 audio 值保持，直到真正出声才更新
        t = 9000L; lat.begin("kuwo|3"); t = 9500L
        assertEquals(500L, lat.markReady())
        assertEquals(450L, lat.lastAudioMs)
        t = 9800L
        assertEquals(800L, lat.markAudio()); assertEquals(800L, lat.lastAudioMs)
    }

    @Test fun latency_ignoresMarksWithoutBegin() {
        val lat = PlayLatency { 100L }
        assertNull(lat.markReady()); assertNull(lat.markAudio())
        assertEquals(-1L, lat.lastReadyMs); assertEquals(-1L, lat.lastAudioMs)
    }

    // ---------------- 播放错误文案（TrackError）
    @Test fun trackError_formats() {
        assertEquals("ERROR_CODE_IO_NETWORK_CONNECTION_FAILED · HTTP 403 · InvalidResponseCodeException",
            TrackError.describe("ERROR_CODE_IO_NETWORK_CONNECTION_FAILED", 403, "InvalidResponseCodeException"))
        assertEquals("ERROR_CODE_UNSPECIFIED", TrackError.describe("ERROR_CODE_UNSPECIFIED", null, ""))
        assertEquals("播放失败（ERROR_CODE_SOURCE · HTTP 404：Source error）", TrackError.failText("ERROR_CODE_SOURCE", "Source error", 404))
        assertEquals("播放失败（ERROR_CODE_TIMEOUT）", TrackError.failText("ERROR_CODE_TIMEOUT", ""))
    }

    // ---------------- 推荐：热门兜底 / 来源标注 / 语种门槛
    private val seed = Song(source = Src.KUWO, id = "s", title = "海阔天空", artist = "BEYOND", album = "乐与怒")
    private fun song(id: String, title: String, artist: String, album: String = "") = Song(source = Src.KUWO, id = id, title = title, artist = artist, album = album)

    @Test fun recommend_hotFallbackAndSources() {
        val sameArtist = song("1", "光辉岁月", "BEYOND", "命运派对")
        val cantoneseHot = song("h1", "红日", "李克勤", "红日")               // 粤语热门（同语种）
        val chineseHot = song("h2", "晴天", "周杰伦", "叶惠美")               // 国语热门：与粤语种子不同语种 → 不应进入
        val englishHot = song("h3", "Shape of You", "Ed Sheeran")             // 英文热门 → 不同语种 → 不应进入
        val asia = song("9", "突然好想你", "五月天")                            // 普通候选（仅同语种，未入库）→ 不合格
        val trusted = song("t1", "月半小夜曲", "李克勤", "命运符号")            // 来自「粤语经典」歌单 → 可信
        val cands = listOf(sameArtist, cantoneseHot, chineseHot, englishHot, asia, trusted)
        val trustedKeys = setOf(trusted.key)
        val hotKeys = setOf(cantoneseHot.key, chineseHot.key, englishHot.key)
        // 无热门/可信：只剩同歌手（热门兜底前）
        val before = RecommendLogic.rank(seed, listOf(sameArtist, cantoneseHot, chineseHot), limit = 6)
        assertEquals(1, before.size); assertEquals("1", before[0].id)
        // 加固语种门槛：中文/英文热门不进入；粤语热门与可信歌单进入
        assertTrue(RecommendLogic.passesLocaleGate(seed, cantoneseHot))
        assertFalse(RecommendLogic.passesLocaleGate(seed, chineseHot))
        assertFalse(RecommendLogic.passesLocaleGate(seed, englishHot))
        assertFalse(RecommendLogic.passesLocaleGate(seed, song("x", "Yesterday", "The Beatles")))  // 不同歌手且不同语种 → false
    }

    @Test fun recommend_hotRankOrderAndLabels() {
        val sameArtist = song("1", "光辉岁月", "BEYOND", "命运派对")
        val trusted = song("t1", "月半小夜曲", "李克勤", "命运符号")
        val cantoneseHot = song("h1", "红日", "李克勤", "红日")
        val chineseHot = song("h2", "晴天", "周杰伦", "叶惠美")
        val asia = song("9", "突然好想你", "五月天")
        val trustedKeys = setOf(trusted.key)
        val hotKeys = setOf(cantoneseHot.key, chineseHot.key)
        val ranked = RecommendLogic.rank(seed, listOf(sameArtist, trusted, cantoneseHot, chineseHot, asia), limit = 6, trustedKeys = trustedKeys, hotKeys = hotKeys)
        val ids = ranked.map { it.id }
        assertFalse("不同语种热门不应进入", ids.contains("h2"))
        assertFalse("无关歌手不应进入", ids.contains("9"))
        assertTrue("同歌手应排第一", ids.contains("1") && ids.first() == "1")
        assertTrue("可信语种歌单候选进入", ids.contains("t1"))
        assertTrue("同语种热门兜底进入", ids.contains("h1"))
        // 排序：同歌手(3+) > 可信歌单(+同语种+可信=2+2+…) 或 热门(同语种2+1.5=3.5)
        val labelSame = RecommendLogic.sourceOf(seed, sameArtist, trustedKeys, hotKeys)
        val labelTrusted = RecommendLogic.sourceOf(seed, trusted, trustedKeys, hotKeys)
        val labelHot = RecommendLogic.sourceOf(seed, cantoneseHot, trustedKeys, hotKeys)
        assertEquals(RecommendLogic.Source.SAME_ARTIST, labelSame)
        assertEquals(RecommendLogic.Source.LOCALE_SHEET, labelTrusted)
        assertEquals(RecommendLogic.Source.HOT, labelHot)
        val m = RecommendLogic.sourceMap(seed, listOf(sameArtist, trusted, cantoneseHot), trustedKeys, hotKeys)
        assertEquals("同歌手", m[sameArtist.key]); assertEquals("同语种歌单", m[trusted.key]); assertEquals("热门", m[cantoneseHot.key])
        // 冷启动热门推荐符号
        assertEquals("热门", RecommendLogic.Source.HOT)
    }

    @Test fun recommend_eraConstraint() {
        // 种子带明确年代标签（80s/经典）时，其他歌手候选不可是另一时代（新歌/热歌/00s/10s）；未知年代放行；同歌手放行
        val classicSeed = song("c", "海阔天空", "BEYOND", "经典金曲")
        assertEquals("classic", RecommendLogic.eraOf(classicSeed))
        assertEquals("80s", RecommendLogic.eraOf(song("a", "光辉岁月", "BEYOND", "1980年代")))
        assertEquals("80s", RecommendLogic.eraOf(song("c2", "海阔天空", "BEYOND", "80年代经典金曲")))   // 明确年代优先于「经典」
        assertEquals("new", RecommendLogic.eraOf(song("b", "新歌首发", "某新人", "2026 新歌")))
        assertTrue(RecommendLogic.passesEraGate(classicSeed, song("ok", "海阔天空 纪念版", "群星", "怀旧金曲")))
        assertFalse(RecommendLogic.passesEraGate(classicSeed, song("bad", "海阔天空 2026 新歌版", "某新人", "新歌首发")))
        assertTrue(RecommendLogic.passesEraGate(classicSeed, song("unknown", "海阔天空 致敬", "某歌手", "")))   // 未知年代放行
        assertTrue(RecommendLogic.passesEraGate(classicSeed, song("same", "光辉岁月", "BEYOND", "新歌")))       // 同歌手放行
        // 跨组且 age 明确 → rank 中过滤掉（其他歌手、无同专辑/标题强信号时本就不合格；这里给「标题相关」强信号验证年代过滤）
        val coverNew = song("n", "海阔天空 新歌版", "某新人", "新歌首发")
        val coverOld = song("o", "海阔天空 纪念版", "群星", "怀旧金曲")
        val ranked = RecommendLogic.rank(classicSeed, listOf(coverNew, coverOld), limit = 5)
        assertFalse(ranked.any { it.id == "n" })
        assertTrue(ranked.any { it.id == "o" })
    }

    @Test fun recommend_sameArtistCrossLocaleAllowed() {
        // 同歌手不受语种门槛限制（歌手可能跨语种）：如周杰伦的英文歌
        val jay = song("j", "晴天", "周杰伦", "叶惠美")
        val jayEn = song("je", "Mojito", "周杰伦", "Mojito")
        assertTrue(RecommendLogic.passesLocaleGate(jay, jayEn))
        assertTrue(RecommendLogic.eligible(jay, jayEn))
        // 单测环境 localeOf 无法把纯英文歌手名判为 english 时仍以同歌手为准
        assertTrue(RecommendLogic.sameArtist(jay, jayEn))
        // 其他歌手仍需同语种或强信号
        assertFalse(RecommendLogic.passesLocaleGate(jay, song("e", "Shape of You", "Ed Sheeran")))
    }
}
