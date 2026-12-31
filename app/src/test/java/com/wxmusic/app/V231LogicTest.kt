package com.wxmusic.app

import com.wxmusic.app.core.ApiException
import com.wxmusic.app.core.DownloadRules
import com.wxmusic.app.core.FileNames
import com.wxmusic.app.core.ListRules
import com.wxmusic.app.core.MediaExtrasCodec
import com.wxmusic.app.data.PointLedger
import com.wxmusic.app.core.PostHandle
import com.wxmusic.app.core.QqLoginCheck
import com.wxmusic.app.core.Song
import com.wxmusic.app.core.Src
import com.wxmusic.app.core.Text
import com.wxmusic.app.core.runCatchingCancellable
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v2.3.1 总整理（第二轮）测试补强：把 v2.3.0 / v2.3.1 的运行时修复里可抽出的纯逻辑做 JVM 单测。
 * 覆盖：下载任务归属/入队决策/续传音质/分片丢弃/进度、文件名 UTF-8 字节截断、列表稳定 key、
 * 历史合并、积分账本串行落盘、可取消感知 runCatching、QQ post 回退链决策、深链解析。
 */
class V231LogicTest {

    // ------------------------------------------------------------ DownloadRules

    @Test fun download_ownerCheck_onlyCurrentJobMayMutateState() {
        val a = Any(); val b = Any()
        assertTrue(DownloadRules.isOwner(a, a))
        assertFalse(DownloadRules.isOwner(a, b))
        assertFalse(DownloadRules.isOwner(null, a))       // 被 pause()/cancel() 移除后 → 旧协程放手
        assertFalse(DownloadRules.isOwner(a, null))
    }

    @Test fun download_enqueueDecision_matrix() {
        assertEquals(DownloadRules.Enqueue.RESTART, DownloadRules.enqueueAction(null, "", "flac"))
        assertEquals(DownloadRules.Enqueue.SKIP_ALREADY_DONE, DownloadRules.enqueueAction(DownloadRules.Kind.COMPLETED, "flac", "flac"))
        assertEquals(DownloadRules.Enqueue.SKIP_IN_FLIGHT, DownloadRules.enqueueAction(DownloadRules.Kind.QUEUED, "", "flac"))
        assertEquals(DownloadRules.Enqueue.SKIP_IN_FLIGHT, DownloadRules.enqueueAction(DownloadRules.Kind.RESOLVING, "", "flac"))
        assertEquals(DownloadRules.Enqueue.SKIP_IN_FLIGHT, DownloadRules.enqueueAction(DownloadRules.Kind.DOWNLOADING, "", "flac"))
        // 已暂停：同音质 → 继续；换音质 → 取消后重下
        assertEquals(DownloadRules.Enqueue.RESUME, DownloadRules.enqueueAction(DownloadRules.Kind.PAUSED, "flac", "FLAC"))
        assertEquals(DownloadRules.Enqueue.RESTART, DownloadRules.enqueueAction(DownloadRules.Kind.PAUSED, "flac", "320k"))
        assertEquals(DownloadRules.Enqueue.RESTART, DownloadRules.enqueueAction(DownloadRules.Kind.FAILED, "flac", "flac"))
        assertEquals(DownloadRules.Enqueue.RESTART, DownloadRules.enqueueAction(DownloadRules.Kind.CANCELLED, "flac", "flac"))
        // active 判定
        assertTrue(DownloadRules.Kind.QUEUED.active && DownloadRules.Kind.RESOLVING.active && DownloadRules.Kind.DOWNLOADING.active)
        assertFalse(DownloadRules.Kind.PAUSED.active || DownloadRules.Kind.COMPLETED.active || DownloadRules.Kind.FAILED.active || DownloadRules.Kind.CANCELLED.active)
    }

    @Test fun download_resumeQuality_dropPartial_percent_expired() {
        assertEquals("flac", DownloadRules.resumeQuality("FLAC", "320k"))
        assertEquals("320k", DownloadRules.resumeQuality("", "320k"))        // 任务无记录 → 用偏好
        assertEquals("128k", DownloadRules.resumeQuality("  ", "128K"))
        assertTrue(DownloadRules.shouldDropPartial(0L))
        assertTrue(DownloadRules.shouldDropPartial(-5L))
        assertFalse(DownloadRules.shouldDropPartial(1L))                      // 续传保留分片
        assertEquals(50, DownloadRules.percent(500, 1000))
        assertEquals(100, DownloadRules.percent(2000, 1000))                 // 超额 clamp
        assertEquals(0, DownloadRules.percent(0, 1000))
        assertNull(DownloadRules.percent(500, 0))                            // 总大小未知
        assertTrue(DownloadRules.isExpiredUrl("下载地址已过期"))
        assertTrue(DownloadRules.isExpiredUrl("CDN 返回 HTTP 404"))
        assertFalse(DownloadRules.isExpiredUrl("网络错误"))
        assertFalse(DownloadRules.isExpiredUrl(null))
    }

    // ------------------------------------------------------------ FileNames

    @Test fun fileName_utf8ByteCap_andSanitize() {
        // 普通：歌手 - 歌名.ext
        val s = Song(source = Src.KUWO, id = "1", title = "晴天", artist = "周杰伦")
        assertEquals("周杰伦 - 晴天.flac", "${FileNames.baseName(s.artist, s.title)}.flac")
        // 非法字符清洗 + 空 → 兜底
        val bad = Song(source = Src.KUWO, id = "2", title = "a/b:c*d?", artist = "")
        assertFalse(FileNames.baseName(bad.artist, bad.title).contains('/'))
        assertFalse(FileNames.baseName(bad.artist, bad.title).contains(':'))
        assertEquals("未知歌手", FileNames.baseName("", null).substringBefore(" -"))
        // 超长中文：标题 120 字 + 歌手 30 字 → 3 字节/字，截断后 UTF-8 字节数 ≤ 180，且不丢扩展名余量
        val longTitle = "任时光匆匆流去粤语情亦未老".repeat(12)
        val longArtist = "群星合唱团".repeat(6)
        val base = FileNames.baseName(longArtist, longTitle)
        val bytes = base.toByteArray(Charsets.UTF_8).size
        assertTrue("bytes=$bytes should be <= 180", bytes <= 180)
        assertTrue(bytes > 120)                                              // 不会截得过短
        assertTrue((base + ".flac").toByteArray(Charsets.UTF_8).size < 255)  // NAME_MAX 留余量
        // 4 字节字符（emoji）不能从中间截断 → 合法 UTF-8 且不含孤立代理
        val emoji = FileNames.baseName("A", "🎵".repeat(80), maxBytes = 40)
        val emojiBytes = emoji.toByteArray(Charsets.UTF_8).size
        assertTrue(emojiBytes <= 40)
        assertEquals(emoji, String(emoji.toByteArray(Charsets.UTF_8), Charsets.UTF_8))   // 可无损往返
        assertTrue(emoji.contains("🎵"))
        // 非法字符替换：/ : * ? " < > | 全部变 _
        val unsafe = Text.safeName("a/b\\c:d*e?f\"g<h>i|j")
        assertEquals("a_b_c_d_e_f_g_h_i_j", unsafe)
    }

    // ------------------------------------------------------------ ListRules

    @Test fun list_stableKeys_surviveMiddleRemoval() {
        val keys = listOf("kuwo|1", "kuwo|2", "kuwo|3", "kuwo|1", "kuwo|2")
        val k = ListRules.stableKeys(keys)
        assertEquals(listOf("kuwo|1", "kuwo|2", "kuwo|3", "kuwo|1#1", "kuwo|2#1"), k)
        assertEquals(k.size, k.toSet().size)                                  // 唯一
        // 删除下标 1（kuwo|2）后，其余项 key 不变（不会整体错位）
        val after = ListRules.stableKeys(keys.filterIndexed { i, _ -> i != 1 })
        assertEquals(listOf("kuwo|1", "kuwo|3", "kuwo|1#1", "kuwo|2"), after)
        assertEquals(k[0], after[0]); assertEquals(k[2], after[1])
        // 空列表 / 单项
        assertTrue(ListRules.stableKeys(emptyList()).isEmpty())
        assertEquals(listOf("a"), ListRules.stableKeys(listOf("a")))
    }

    @Test fun list_mergeRecent_memoryWins_dedup_sorted_limited() {
        data class E(val k: String, val t: Long, val v: String)
        val mem = listOf(E("a", 300, "mem"), E("b", 200, "mem"))
        val disk = listOf(E("a", 100, "disk"), E("c", 400, "disk"), E("d", 50, "disk"))
        val m = ListRules.mergeRecent(mem, disk, { it.k }, { it.t }, 3)
        assertEquals(listOf("c", "a", "b"), m.map { it.k })                   // 按时间倒序，取前 3
        assertEquals("mem", m.first { it.k == "a" }.v)                       // 同 key 取内存版本
        // 空内存 → 直接用磁盘（排序限量）；空磁盘 → 用内存
        assertEquals(listOf("c", "a"), ListRules.mergeRecent(emptyList(), disk, { it.k }, { it.t }, 2).map { it.k })
        assertEquals(listOf("a", "b"), ListRules.mergeRecent(mem, emptyList(), { it.k }, { it.t }, 10).map { it.k })
    }

    // ------------------------------------------------------------ PointLedger 串行落盘

    @Test fun pointLedger_serialSaves_finalStatePersisted() {
        // 用相对路径（项目根下的 .scratch 若不存在则退回工作目录）—— 不用系统 temp（部分沙箱环境不允许在那里建文件）
        val dir = File("build/tmp/ledger_test").apply { mkdirs() }
        val f = File(dir, "point_stats_${System.nanoTime()}.json")
        try {
            val ledger = PointLedger(f)
            // 连续快速写入（触发防抖 + 多次 reset 后立即保存）→ 全部经 Mutex 串行落盘
            repeat(30) { ledger.add("search", 0.5) }
            ledger.addResolve("kuwo", "flac")
            ledger.reset()
            ledger.add("search", 1.0)
            // 等防抖落盘完成（最多 3s）
            val deadline = System.currentTimeMillis() + 3000
            var ok = false
            while (System.currentTimeMillis() < deadline) {
                if (f.exists() && f.length() > 0 && runCatching { f.readText().contains("search") }.getOrDefault(false)) { ok = true; break }
                Thread.sleep(50)
            }
            // 重新读回：只有 reset 之后那一条（reset 之前的不应被旧快照“写回来”）
            val ledger2 = PointLedger(f)
            Thread.sleep(400)
            val hist = ledger2.history.value
            assertTrue("ledger file should exist and be parseable", ok)
            assertEquals(1, hist.size)
            assertEquals("search", hist[0].label)
            assertEquals(1.0, hist[0].points, 1e-6)
        } finally { f.delete(); File(f.parentFile, f.name + ".tmp").delete() }
    }

    // ------------------------------------------------------------ runCatchingCancellable

    @Test fun runCatchingCancellable_rethrowsCancellation_keepsFailures() {
        var caught: CancellationException? = null
        try {
            runCatchingCancellable { throw CancellationException("cancelled") }
        } catch (e: CancellationException) { caught = e }
        assertNotNull("CancellationException must propagate", caught)
        val r = runCatchingCancellable { throw IllegalStateException("boom") }
        assertTrue(r.isFailure)
        assertTrue(r.exceptionOrNull() is IllegalStateException)
        assertEquals(42, runCatchingCancellable { 42 }.getOrThrow())
    }

    // ------------------------------------------------------------ QQ post fallback decision

    @Test fun postHandle_decidesSignVsFallbackFromResponseCodes() {
        // 签名通道返回 code=0 → 直接用签名结果（不再回退）
        assertTrue(PostHandle.useSigned(true, 0, 0))
        // 签名返回非 0 或顶层 code 非 0 → 回退未签名
        assertFalse(PostHandle.useSigned(true, -1, 0))
        assertFalse(PostHandle.useSigned(true, 0, 1900000))
        // 未启用签名 → 直接未签名
        assertFalse(PostHandle.useSigned(false, 0, 0))
        // 签名异常 → 回退
        assertFalse(PostHandle.useSigned(true, null, null))
    }

    // ------------------------------------------------------------ QQ login check classification (v2.3.2)

    @Test fun qqLoginCheck_networkErrorMustNotInvalidateCredential() {
        assertEquals(QqLoginCheck.Outcome.VALID, QqLoginCheck.classify(parseOk = true, networkFailed = false))
        assertEquals(QqLoginCheck.Outcome.INVALID, QqLoginCheck.classify(parseOk = false, networkFailed = false))   // 服务端明确未登录
        assertEquals(QqLoginCheck.Outcome.NETWORK, QqLoginCheck.classify(parseOk = false, networkFailed = true))    // 超时/DNS/服务异常
        // 只有明确 INVALID 才清凭证 / 标记失效；NETWORK 必须保留凭证
        assertTrue(QqLoginCheck.shouldLogout(QqLoginCheck.Outcome.INVALID))
        assertTrue(QqLoginCheck.shouldMarkExpired(QqLoginCheck.Outcome.INVALID))
        assertFalse(QqLoginCheck.shouldLogout(QqLoginCheck.Outcome.NETWORK))
        assertFalse(QqLoginCheck.shouldMarkExpired(QqLoginCheck.Outcome.NETWORK))
        assertFalse(QqLoginCheck.shouldLogout(QqLoginCheck.Outcome.VALID))
        assertFalse(QqLoginCheck.shouldMarkExpired(QqLoginCheck.Outcome.VALID))
        // 即使网络失败但（理论上）parseOk=true，也按 NETWORK 处理
        assertEquals(QqLoginCheck.Outcome.NETWORK, QqLoginCheck.classify(parseOk = true, networkFailed = true))
    }

        // ------------------------------------------------------------ Deep link / MediaExtrasCodec

    @Test fun deepLink_likeAndLyricsPrefixes() {
        assertTrue(MediaExtrasCodec.isLikeDeepLink(MediaExtrasCodec.RATING_URI_LIKE))
        assertTrue(MediaExtrasCodec.isLikeDeepLink(MediaExtrasCodec.RATING_URI_LIKE + "?x=1"))
        assertFalse(MediaExtrasCodec.isLikeDeepLink(MediaExtrasCodec.RATING_URI_LYRICS))
        assertTrue(MediaExtrasCodec.isLyricsDeepLink(MediaExtrasCodec.RATING_URI_LYRICS))
        assertFalse(MediaExtrasCodec.isLyricsDeepLink(null))
        assertFalse(MediaExtrasCodec.isLikeDeepLink("wxmusic://media/other"))
    }

    // ------------------------------------------------------------ ApiException auth classification

    @Test fun apiException_authFlags() {
        assertTrue(ApiException(11002, "bad key").isAuth)
        assertTrue(ApiException(11001, "bad key").isAuth)
        assertTrue(ApiException(401, "unauth").isAuth)
        assertFalse(ApiException(500, "server").isAuth)
        assertTrue(ApiException(11006, "maintain").isMaintaining)
    }
}
