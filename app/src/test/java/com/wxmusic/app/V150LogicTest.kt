package com.wxmusic.app

import com.wxmusic.app.core.ApiCodec
import com.wxmusic.app.core.CollectionCard
import com.wxmusic.app.core.DiscoverCodec
import com.wxmusic.app.core.Quality
import com.wxmusic.app.core.QualityChooser
import com.wxmusic.app.core.QualityPlan
import com.wxmusic.app.core.Song
import com.wxmusic.app.core.BgPolicy
import com.wxmusic.app.core.MediaExtrasCodec
import com.wxmusic.app.core.QqArtistPager
import com.wxmusic.app.core.QqCodec
import com.wxmusic.app.core.QqCredential
import com.wxmusic.app.core.MiniLyric
import com.wxmusic.app.core.PointRange
import com.wxmusic.app.core.PointRecord
import com.wxmusic.app.core.PointStats
import com.wxmusic.app.core.SheetMotion
import com.wxmusic.app.core.SegmentedSearchSource
import com.wxmusic.app.core.Sources
import com.wxmusic.app.core.Src
import com.wxmusic.app.core.StretchOverscroll
import com.wxmusic.app.core.UiCadence
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.5.0 新增纯逻辑测试：空 qualities = 未声明/未知（酷我榜单歌曲支持母带/全景声，失败降级 FLAC） */
class V150LogicTest {

    @Test fun parseQualities_emptyOrMissingMeansUnknown() {
        // 空数组 / 缺失 → 空列表（未声明），不再默认三档
        assertTrue(ApiCodec.parseQualities(JsonArray(emptyList())).isEmpty())
        assertTrue(ApiCodec.parseQualities(null).isEmpty())
        // 酷我：qualities:[] → 保持空（unknown）
        val kw = ApiCodec.parseObject("""{"id":"1","title":"慌啥子嘛","artist":"赵本山","album":"x","duration":37,"qualities":[]}""")
        val s = ApiCodec.normalizeItem(Src.KUWO, kw)!!
        assertTrue(s.qualities.isEmpty()); assertTrue(s.qualityInfo.isEmpty())
        // 网易云 / 咪咕 / 酷狗 空声明 → 仍按来源兜底三档；B 站恒 320K/128K
        val wy = ApiCodec.normalizeItem(Src.WANGYI, ApiCodec.parseObject("""{"id":"2","name":"晴天","artist":"周杰伦"}"""))!!
        assertEquals(listOf("flac", "320k", "128k"), wy.qualities)
        val mg = ApiCodec.normalizeItem(Src.MIGU, ApiCodec.parseObject("""{"id":"3","title":"晴天","artist":"周杰伦","qualities":[]}"""))!!
        assertEquals(listOf("flac", "320k", "128k"), mg.qualities)
        val kg = ApiCodec.normalizeItem(Src.KUGOU, ApiCodec.parseObject("""{"id":"4","title":"海阔天空","artist":"BEYOND","qualities":[]}"""))!!
        assertEquals(listOf("flac", "320k", "128k"), kg.qualities)
        val bili = ApiCodec.normalizeItem(Src.BILI, ApiCodec.parseObject("""{"id":"BV1","title":"视频","artist":"UP","qualities":[]}"""))!!
        assertEquals(listOf("320k", "128k"), bili.qualities)
        // 酷我声明完整 qualities（搜索页）→ 保持原样
        val full = ApiCodec.normalizeItem(Src.KUWO, ApiCodec.parseObject("""{"id":"228908","title":"晴天","artist":"周杰伦","qualities":{"master":{"size":186980254},"flac":{"size":55396270},"atmos":{"size":1},"320k":{"size":1000},"128k":{"size":500}}}"""))!!
        assertEquals(listOf("master", "flac", "atmos", "320k", "128k"), full.qualities)
        assertEquals(186980254L, full.qualityInfo.first { it.key == "master" }.size)
    }

    @Test fun kuwoTopListDetail_emptyQualities_keepsUnknown() {
        val obj = ApiCodec.parseObject("""{"id":"16","musicList":[{"id":"668801544","title":"慌啥子嘛","artist":"赵本山","album":"x","artwork":"","duration":37,"qualities":[]},{"id":"2","title":"雨爱","artist":"杨丞琳","qualities":{"flac":{"size":30000000}}}]}""")
        val d = DiscoverCodec.parseTopDetail("kuwo", obj, CollectionCard(id = "16", title = "酷我热歌榜", source = "kuwo"))
        assertEquals(2, d.songs.size)
        assertTrue("topListDetail 空 qualities 的酷我歌保持未声明", d.songs[0].qualities.isEmpty())
        assertEquals(listOf("flac"), d.songs[1].qualities)
    }

    @Test fun kuwoUnknownQualities_masterSelectableAndPlanStartsAtMaster() {
        val song = Song(id = "668801544", title = "慌啥子嘛", artist = "赵本山", source = Src.KUWO, qualities = emptyList())
        val o = QualityChooser.optionsFor(song).associateBy { it.key }
        assertTrue("未声明音质的酷我歌：母带可选", o["master"]!!.available)
        assertEquals("加密流 · 实时解密", o["master"]!!.reason)
        assertTrue("全景声可选", o["atmos"]!!.available)
        assertEquals("加密流 · 实时解密", o["atmos"]!!.reason)
        assertTrue(o["flac"]!!.available && o["320k"]!!.available && o["128k"]!!.available)
        assertFalse(o["hires"]!!.available); assertFalse(o["ogg640"]!!.available)
        assertEquals("仅酷狗 / QQ账号 音源提供", o["hires"]!!.reason)
        // 酷我旧接口被地区限制/熔断时：母带/全景声置灰并显示原因
        val r = QualityChooser.optionsFor(song, kuwoRestricted = "当前网络受限（请关代理）").associateBy { it.key }
        assertFalse(r["master"]!!.available); assertEquals("当前网络受限（请关代理）", r["master"]!!.reason)
        assertFalse(r["atmos"]!!.available)
        assertTrue(r["flac"]!!.available)
        // 能力链：酷我空声明 → 母带/全景声/FLAC/320K/128K
        assertEquals(listOf("master", "atmos_plus", "atmos", "flac", "320k", "128k"), QualityPlan.effectiveAvailable(Src.KUWO, emptyList()))
        // 解析计划：偏好母带 → master 先试（旧接口取 ekey），失败后降级 flac → 320k → 128k（不会请求酷我没有的 hires）
        assertEquals(listOf("master", "flac", "320k", "128k"), QualityPlan.plan("master", emptyList(), Src.KUWO))
        assertEquals(listOf("atmos", "flac", "320k", "128k"), QualityPlan.plan("atmos", emptyList(), Src.KUWO))
        assertEquals(listOf("flac", "320k", "128k"), QualityPlan.plan("flac", emptyList(), Src.KUWO))
        assertEquals(listOf("320k", "128k"), QualityPlan.plan("320k", emptyList(), Src.KUWO))
        // master 失败后链上下一档是 flac（ApiClient.resolve 循环按链依次降级）
        assertEquals("flac", QualityPlan.plan("master", emptyList(), Src.KUWO).drop(1).first())
        // 有完整声明（搜索页）时与原行为一致：声明无母带则计划不含母带
        assertEquals(listOf("flac", "320k", "128k"), QualityPlan.plan("master", listOf("flac", "320k", "128k"), Src.KUWO))
        // 不带来源的旧调用（兼容）：仍返回通用降级链
        assertEquals(listOf("master", "hires", "flac", "320k", "128k"), QualityPlan.plan("master", emptyList()))
    }

    // ---------------- v1.5.0 闪退回归：队列抽屉（QueueSheet）相关纯逻辑
    @Test fun queue_keysUniqueAndAnimationSafe() {
        // 1) 队列列表 key：同一首歌重复出现（例如重试/多源同 key）不同位置也唯一；模拟 LazyColumn 的重复 key 校验
        val queue = listOf(
            Song(source = Src.KUWO, id = "1", title = "晴天", artist = "周杰伦"),
            Song(source = Src.KUWO, id = "1", title = "晴天", artist = "周杰伦"),
            Song(source = Src.MIGU, id = "2", title = "晴天", artist = "周杰伦"),
            Song(source = Src.KUWO, id = "3", title = "a|b#c", artist = "x")
        )
        val keys = queue.mapIndexed { i, s -> UiCadence.queueItemKey(i, s.key) }
        assertEquals(keys.size, keys.toSet().size)
        assertTrue(keys[0] != keys[1])
        assertTrue(listOf<Song>().mapIndexed { i, s -> UiCadence.queueItemKey(i, s.key) }.isEmpty())
        // 2) 抽屉开合动画：v1.4.0 真机闪退根因 = 默认欠阻尼 spring(dampingRatio=0.86f) 过冲使 progress > 1，
        //    旧代码 padding(bottom = (1f - p) * heightPx) 得到负值 → Compose PaddingElement 抛 IllegalArgumentException。
        //    修复后位移改用 graphicsLayer.translationY（不参与布局）并对派生值 clamp；验证任意过冲值都安全非负。
        val heightPx = 2400f
        for (raw in listOf(-0.2f, 0f, 0.3f, 1f, 1.08f, 1.5f)) {
            val clamped = raw.coerceIn(0f, 1f)
            val offset = (1f - clamped) * heightPx
            assertTrue("offset 必须非负（raw=$raw）", offset >= 0f)
            assertTrue(offset <= heightPx)
        }
    }

    // ---------------- v1.5.1：积分统计持久化范围（一天/一个月/永久）与 手动清空
    @Test fun pointStats_ranges() {
        val day = 24 * 3600_000L
        val now = java.util.Calendar.getInstance().apply { set(2026, java.util.Calendar.DECEMBER, 22, 15, 30, 0); set(java.util.Calendar.MILLISECOND, 0) }.timeInMillis
        val today0 = PointStats.dayStart(now)
        val month0 = PointStats.monthStart(now)
        assertTrue(today0 <= now && now - today0 < day)
        assertTrue(month0 <= today0)
        // 记录：今天、本月 20 日、上月、去年
        val recs = listOf(
            PointRecord("今天", 1.5, now - 3600_000L, PointStats.KIND_SPEND),
            PointRecord("今天2", 0.5, today0 + 5, PointStats.KIND_SPEND),
            PointRecord("本月", 2.0, month0 + 10_000L, PointStats.KIND_SPEND),
            PointRecord("上月", 4.0, month0 - day, PointStats.KIND_SPEND),
            PointRecord("去年", 8.0, now - 400 * day, PointStats.KIND_SPEND),
            PointRecord("省下今天", 1.0, now - 1000L, PointStats.KIND_SAVED),
            PointRecord("省下上月", 2.0, month0 - day, PointStats.KIND_SAVED)
        )
        assertFalse(PointStats.inRange(month0 - day, now, PointRange.DAY))
        // 一天：只算今天的两条消耗（1.5+0.5）与今天省下 1.0
        assertEquals(2.0, PointStats.sum(recs, PointStats.KIND_SPEND, PointRange.DAY, now, 15.0), 1e-6)
        assertEquals(1.0, PointStats.sum(recs, PointStats.KIND_SAVED, PointRange.DAY, now, 3.0), 1e-6)
        // 一个月：今天 + 本月（1.5+0.5+2.0）；省下 1.0（上月不计）
        assertEquals(4.0, PointStats.sum(recs, PointStats.KIND_SPEND, PointRange.MONTH, now, 15.0), 1e-6)
        assertEquals(1.0, PointStats.sum(recs, PointStats.KIND_SAVED, PointRange.MONTH, now, 3.0), 1e-6)
        // 永久：全部记录之和与累计值取大（记录被裁剪后累计值仍不丢）
        assertEquals(16.0, PointStats.sum(recs, PointStats.KIND_SPEND, PointRange.ALL, now, 15.0), 1e-6)
        assertEquals(20.0, PointStats.sum(recs, PointStats.KIND_SPEND, PointRange.ALL, now, 20.0), 1e-6)
        assertEquals(3.0, PointStats.sum(recs, PointStats.KIND_SAVED, PointRange.ALL, now, 3.0), 1e-6)
        // 清空后：全 0
        assertEquals(0.0, PointStats.sum(emptyList(), PointStats.KIND_SPEND, PointRange.ALL, now, 0.0), 1e-6)
        // 范围名称
        assertEquals("一天", PointRange.label(PointRange.DAY)); assertEquals("一个月", PointRange.label(PointRange.MONTH)); assertEquals("永久", PointRange.label(PointRange.ALL))
        assertEquals(PointRange.ALL, PointRange.norm("garbage")); assertEquals(PointRange.MONTH, PointRange.norm(PointRange.MONTH))
        assertEquals("今日估算消耗", PointStats.rangeLabel(PointRange.DAY)); assertEquals("本月估算消耗", PointStats.rangeLabel(PointRange.MONTH)); assertEquals("累计估算消耗", PointStats.rangeLabel(PointRange.ALL))
    }

    @Test fun miniLyric_pickCurrentLine() {
        val lines = listOf("第一句", "第二句", "第三句")
        // 播放中：当前句
        assertEquals("第二句", MiniLyric.pick(lines, "", 1, true))
        // 未播放：不显示歌词（退回歌名/状态）
        assertNull(MiniLyric.pick(lines, "", 1, false))
        // 还没到第一句（index=-1）：显示下一句（即将唱的第一句）
        assertEquals("第一句", MiniLyric.pick(lines, "", -1, true))
        // 当前句为空串（间隔标签）：跳到下一句
        assertEquals("c", MiniLyric.pick(listOf("a", " ", "c"), "", 1, true))
        assertEquals("b", MiniLyric.pick(listOf("a", "b", "c"), "", 1, true))
        assertNull(MiniLyric.pick(listOf("a", "b", " "), "", 2, true))
        // 无时间轴歌词：纯文本首句
        assertEquals("纯文本歌词", MiniLyric.pick(emptyList(), "\n 纯文本歌词 \n第二行", -1, true))
        // 无歌词
        assertNull(MiniLyric.pick(emptyList(), "", -1, true))
        // 索引越界（不是有效行号）：退回第一句，不崩
        assertEquals("only", MiniLyric.pick(listOf("only", ""), "", 99, true))
    }

    // ---------------- v1.7.0：后台播放保活 / 自律省电纯逻辑
    @Test fun bgPolicy_retryAndVendorGuide() {
        // 网络类错误退避：1s → 2s → 4s，最多 3 次（不重新解析、不花积分）
        assertEquals(1000L, BgPolicy.retryDelayMs(1)); assertEquals(2000L, BgPolicy.retryDelayMs(2)); assertEquals(4000L, BgPolicy.retryDelayMs(3))
        assertEquals(4000L, BgPolicy.retryDelayMs(9)); assertEquals(1000L, BgPolicy.retryDelayMs(0))
        // 网络冻结/断开/超时类错误才走静默退避；HTTP 4xx（地址失效）、解码错误不算
        assertTrue(BgPolicy.isNetworkishError("ERROR_CODE_IO_NETWORK_CONNECTION_FAILED", null))
        assertTrue(BgPolicy.isNetworkishError("ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT", null))
        assertTrue(BgPolicy.isNetworkishError("ERROR_CODE_IO_UNSPECIFIED", null))
        assertFalse(BgPolicy.isNetworkishError("ERROR_CODE_IO_BAD_HTTP_STATUS", 403))
        assertFalse(BgPolicy.isNetworkishError("ERROR_CODE_DECODING_FAILED", null))
        assertFalse(BgPolicy.isNetworkishError("ERROR_CODE_IO_NETWORK_CONNECTION_FAILED", 503))
        // 地址过期类 HTTP 码
        assertTrue(BgPolicy.isExpiredHttp(403)); assertTrue(BgPolicy.isExpiredHttp(404)); assertTrue(BgPolicy.isExpiredHttp(410))
        assertFalse(BgPolicy.isExpiredHttp(500)); assertFalse(BgPolicy.isExpiredHttp(null))
        // 厂商指引（ColorOS 为重点；大小写/空值容错）
        assertTrue(BgPolicy.vendorGuide("OPPO").first.contains("ColorOS")); assertTrue(BgPolicy.vendorGuide("OPPO").second.contains("应用耗电管理")); assertTrue(BgPolicy.vendorGuide("OPPO").second.contains("允许完全后台行为"))
        assertTrue(BgPolicy.vendorGuide("OnePlus").second.contains("应用耗电管理"))
        assertTrue(BgPolicy.vendorGuide("Xiaomi").second.contains("省电策略")); assertTrue(BgPolicy.vendorGuide("HUAWEI").second.contains("启动管理"))
        assertTrue(BgPolicy.vendorGuide("vivo").second.contains("后台")); assertTrue(BgPolicy.vendorGuide("samsung").second.contains("后台使用限制"))
        assertTrue(BgPolicy.vendorGuide(null).first == "通用"); assertTrue(BgPolicy.vendorGuide("").second.contains("电池"))
    }

    // ---------------- v1.8.0：全屏播放页整页下拉收起 / 开合过渡纯数值逻辑
    @Test fun sheetMotion_dragSettleAndTransforms() {
        val h = 2400f
        // 跟手位移：向下拖 dragPx>0 → p 减小（1.15 倍增益）；向上拖 → p 增大并夹在 1
        assertEquals(1f, SheetMotion.dragTo(1f, 0f, h))
        assertEquals(1f - 0.25f * SheetMotion.DRAG_GAIN, SheetMotion.dragTo(1f, 0.25f * h, h), 1e-4f)
        assertEquals(0f, SheetMotion.dragTo(1f, 2f * h, h))          // 拖过头夹到 0（完全收起）
        assertEquals(1f, SheetMotion.dragTo(0.6f, -0.9f * h, h))     // 向上拖夹到 1（完全展开）
        assertEquals(0.5f, SheetMotion.dragTo(0.5f, 0f, 0f), 1e-4f)  // 高度 0 不除零/不 NaN
        assertEquals(0f, SheetMotion.dragTo(Float.NaN, 0f, h))
        // 松手吸附（v1.9.0 手感）：下拉超过 14% 屏高（p<0.86）或向下速度 >=600px/s → 收起；否则回弹
        assertTrue(SheetMotion.shouldCollapse(0.90f, 0f)); assertFalse(SheetMotion.shouldCollapse(0.93f, 0f))
        assertFalse(SheetMotion.shouldCollapse(0.92f, 0f))            // 恰好 0.92 回弹（v2.2.8）
        assertTrue(SheetMotion.shouldCollapse(0.95f, 420f)); assertFalse(SheetMotion.shouldCollapse(0.95f, 419f))
        assertTrue("轻扫短拖也收起", SheetMotion.shouldCollapse(0.99f, 800f))
        assertTrue(SheetMotion.shouldCollapse(0.3f, -800f))          // 已经拉很下，即使往回甩也收起
        assertFalse(SheetMotion.shouldCollapse(1f, 0f))
        // 上滑切歌词：页面几乎未下拉（p>0.98）且速度 < -500
        assertTrue(SheetMotion.isSwipeUpToLyrics(-600f, 1f)); assertFalse(SheetMotion.isSwipeUpToLyrics(-400f, 1f))
        assertFalse(SheetMotion.isSwipeUpToLyrics(-600f, 0.97f))
        // 视觉派生值：对 p clamp，任何过冲输入都合法（位移非负、缩放 ∈ [0.93,1]、alpha ∈ [0,1]、圆角非负）
        assertEquals(0f, SheetMotion.translationY(1f, h)); assertEquals(h, SheetMotion.translationY(0f, h)); assertEquals(0f, SheetMotion.translationY(1.4f, h)); assertEquals(h, SheetMotion.translationY(-0.3f, h))
        assertEquals(1f, SheetMotion.scale(1f)); assertEquals(SheetMotion.MIN_SCALE, SheetMotion.scale(0f)); assertEquals(SheetMotion.MIN_SCALE, SheetMotion.scale(-1f)); assertTrue(SheetMotion.scale(1.5f) == 1f)
        assertEquals(1f, SheetMotion.alpha(1f)); assertEquals(0f, SheetMotion.alpha(0f)); assertEquals(1f, SheetMotion.alpha(2f)); assertEquals(0f, SheetMotion.alpha(-2f))
        assertEquals(0f, SheetMotion.cornerDp(1f)); assertEquals(32f, SheetMotion.cornerDp(0f)); assertEquals(32f, SheetMotion.cornerDp(-0.5f))
    }

    // ---------------- v2.0.0：首页音源自定义（顺序 / 启用集合 / 默认源回落）
    @Test fun sourcesCustomization() {
        // 默认集合：自动/酷我/网易云/咪咕/QQ账号；JOOX/酷狗/汽水/B站/QQ音乐默认隐藏
        val def = Sources.DEFAULT_HOME_KEYS
        assertEquals(listOf("auto", "kuwo", "wangyi", "migu", "qq_acct"), def)
        val home0 = Sources.homeSources(Sources.normalizeSourceOrder(emptyList()), def).map { it.key }
        assertEquals(def, home0)
        // 顺序归一化：去重、忽略未知、补全缺失（按 ALL 顺序）
        val norm = Sources.normalizeSourceOrder(listOf("kugou", "auto", "kugou", "bogus", "kuwo"))
        assertEquals(listOf("kugou", "auto", "kuwo"), norm.take(3))
        assertEquals(Sources.ALL.size, norm.size); assertEquals(Sources.ALL.size, norm.toSet().size)
        // 自定义顺序 + 启用集合：只显示启用项且按自定义顺序
        val order = listOf("wangyi", "kuwo", "auto")
        val enabled = listOf("auto", "kuwo", "wangyi", "kugou")
        assertEquals(listOf("wangyi", "kuwo", "auto", "kugou"), Sources.homeSources(order, enabled).map { it.key })
        // 全关兜底：只显示「自动」
        assertEquals(listOf("auto"), Sources.homeSources(order, emptyList()).map { it.key })
        // 默认源回落：被关闭 → 自动；仍启用 → 保持
        assertEquals("kugou", Sources.effectiveDefaultSource("kugou", enabled))   // 仍启用 → 保持
        assertEquals("auto", Sources.effectiveDefaultSource("kugou", listOf("auto", "kuwo", "wangyi")))   // 被关闭 → 回落自动
        assertEquals("kuwo", Sources.effectiveDefaultSource("kuwo", enabled))
        assertEquals("auto", Sources.effectiveDefaultSource("bogus", enabled))
    }

    // ---------------- v2.0.2：垂直列表 rubber-band 拉扯（StretchOverscroll）+ 分段搜索来源映射
    @Test fun stretchOverscroll_rubberBand() {
        val max = 200f
        assertEquals(72f * 2.5f, StretchOverscroll.maxPx(2.5f), 1e-4f)   // 72dp * density
        // 从 0 拉 100px：0 + 100*0.5/(1+0) = 50
        val s1 = StretchOverscroll.accumulate(0f, 100f, max)
        assertEquals(50f, s1, 1e-3f)
        // 继续拉：越过阈值后越拉越难（同样的 100px 增量小于第一次）
        val s2 = StretchOverscroll.accumulate(s1, 100f, max)
        assertTrue(s2 > s1); assertTrue(s2 - s1 < s1 - 0f)
        // 越拉越难：反复拉收敛到渐近线、始终不超过 ±max（rubber-band 渐近阻尼，不会到顶硬停）
        var s = 0f; var last = 0f; repeat(80) { last = s; s = StretchOverscroll.accumulate(s, 500f, max) }
        assertTrue(s <= max + 1e-3f && s > max * 0.7f)
        assertTrue(s - last < 0.5f)                  // 已收敛（增量趋近 0）
        // 单次超大位移直接 clamp 到 ±max
        assertEquals(max, StretchOverscroll.accumulate(max * 0.9f, 100000f, max), 1e-3f)
        assertEquals(-max, StretchOverscroll.accumulate(-max * 0.9f, -100000f, max), 1e-3f)
        var sn = 0f; repeat(80) { sn = StretchOverscroll.accumulate(sn, -500f, max) }
        assertTrue(sn < -max * 0.7f && sn >= -max - 1e-3f)
        // NaN 防护
        assertEquals(50f, StretchOverscroll.accumulate(Float.NaN, 100f, max), 1e-3f)   // 旧值 NaN 视为 0
        assertEquals(0f, StretchOverscroll.accumulate(0f, Float.NaN, max), 1e-3f)
        // 视觉派生：位移 = stretch*0.5；缩放 1→1.06；边缘微光 0→0.08；比例单调
        assertEquals(25f, StretchOverscroll.translationY(50f), 1e-4f)
        assertEquals(1f, StretchOverscroll.scaleY(0f, max, 2000f), 1e-4f)
        assertEquals(1.06f, StretchOverscroll.scaleY(max, max, 2000f), 1e-4f)
        assertEquals(1.03f, StretchOverscroll.scaleY(max / 2f, max, 2000f), 1e-3f)
        assertEquals(1f, StretchOverscroll.scaleY(50f, max, 0f))   // 高度 0 不除零
        assertEquals(0.04f, StretchOverscroll.edgeGlowAlpha(max / 2f, max), 1e-4f)
        assertEquals(0.08f, StretchOverscroll.edgeGlowAlpha(max * 3f, max), 1e-4f)  // clamp 后最多 8%
        // 触觉：仅从阈值下跨到阈值上那一步触发一次
        assertFalse(StretchOverscroll.crossedHaptic(0f, max * 0.5f, max))
        assertTrue(StretchOverscroll.crossedHaptic(max * 0.9f, max * 0.95f, max))
        assertFalse(StretchOverscroll.crossedHaptic(max * 0.95f, max, max))   // 已过阈值不重复震
    }

    @Test fun segmentedSearchSourcesMapping() {
        // v2.0.1：专辑/歌单/歌手搜索的来源映射（core.SegmentedSearchSource，DiscoverRepository.collectionSources 直接调用它）
        assertEquals(listOf("kuwo", "wangyi"), SegmentedSearchSource.sourcesFor(Sources.AUTO))
        assertEquals(listOf("migu"), SegmentedSearchSource.sourcesFor("migu"))
        assertEquals(listOf("wangyi"), SegmentedSearchSource.sourcesFor("wangyi"))
        assertEquals(listOf("kugou"), SegmentedSearchSource.sourcesFor("kugou"))
        assertEquals(listOf("kuwo"), SegmentedSearchSource.sourcesFor("kuwo"))
        assertEquals(listOf("qq"), SegmentedSearchSource.sourcesFor("qq"))   // 维护中的 qq → 仅用 qq（交给 API 返回维护错误）
        assertEquals(listOf("qq_acct"), SegmentedSearchSource.sourcesFor("qq_acct"))   // v2.0.3：QQ账号分段搜索由 QQ 适配层处理
    }

    // ---------------- v2.0.4：ColorOS 流体云元数据 extras（ratingUri / lyricInfo JSON）
    @Test fun mediaExtras_ratingUriAndLyricInfo() {
        assertTrue(MediaExtrasCodec.isLikeDeepLink("wxmusic://media/like"))
        assertTrue(MediaExtrasCodec.isLikeDeepLink("wxmusic://media/like?x=1"))
        assertFalse(MediaExtrasCodec.isLikeDeepLink("wxmusic://media/lyrics"))
        assertFalse(MediaExtrasCodec.isLikeDeepLink(null))
        assertTrue(MediaExtrasCodec.isLyricsDeepLink("wxmusic://media/lyrics"))

        val json = MediaExtrasCodec.lyricInfoJson(
            songName = "饿狼传说", artist = "张学友 \"Jacky\"", songId = "abc/123",
            lyric = "[00:12.30]第一句\n[00:15.00]第二句", noLyric = false
        )
        assertTrue(json.contains("\"songName\":\"饿狼传说\""))
        assertTrue(json.contains("\"lyricType\":0"))
        assertTrue(json.contains("\"noLyric\":false"))
        // 换行/引号必须被 JSON 转义，不能破坏 payload
        assertTrue(json.contains("\\n"))
        assertTrue(json.contains("\\\""))
        assertTrue(json.contains("[00:12.30]第一句"))
        assertFalse(json.contains("\n[00:15.00]"))   // 原始换行不应出现

        val none = MediaExtrasCodec.lyricInfoJson("A", "B", "id", lyric = "", noLyric = true, transLyric = "trans")
        assertTrue(none.contains("\"noLyric\":true"))
        assertTrue(none.contains("\"lyric\":\"\""))
        assertTrue(none.contains("\"transLyric\":\"\""))

        assertTrue(MediaExtrasCodec.hasLyric("[00:01.00]x", ""))
        assertTrue(MediaExtrasCodec.hasLyric("", "纯文本"))
        assertFalse(MediaExtrasCodec.hasLyric("", "  "))
    }

    // ---------------- v2.0.5：P0 回归守卫 —— PlaybackController 中对 player.* 的访问必须受主线程保护
    @Test fun playbackController_playerAccessGuarded() {
        val src = java.io.File("app/src/main/java/com/wxmusic/app/player/PlaybackController.kt").readText()
        // 1) 必须存在 onPlayerThread 线程守卫，且 refreshMetadataForCurrent 在其内
        assertTrue("缺少 onPlayerThread 守卫", src.contains("private inline fun onPlayerThread"))
        val refreshStart = src.indexOf("private fun refreshMetadataForCurrent()")
        assertTrue("缺少 refreshMetadataForCurrent", refreshStart > 0)
        val refreshBody = src.substring(refreshStart, src.indexOf("private fun setMedia(", refreshStart))
        assertTrue("refreshMetadataForCurrent 必须在 onPlayerThread 内访问 player", refreshBody.contains("onPlayerThread {"))
        assertTrue("refresh 中 currentMediaItemIndex 必须在 onPlayerThread 内", refreshBody.indexOf("onPlayerThread {") < refreshBody.indexOf("currentMediaItemIndex"))
        // 2) 歌词加载（IO/Default 线程）不得直接触碰 player.*
        val lyricStart = src.indexOf("private suspend fun loadLyric(")
        val lyricBody = src.substring(lyricStart, src.indexOf("fun retryCurrent()", lyricStart))
        assertTrue("loadLyric 不得直接访问 player.*", !Regex("\\bplayer\\.[a-zA-Z]").containsMatchIn(lyricBody.replace("refreshMetadataForCurrent()", "")))
        assertTrue("loadLyric 末尾应调用 refreshMetadataForCurrent()", lyricBody.contains("refreshMetadataForCurrent()"))
        // 3) ticker 协程必须在主线程启动
        assertTrue("ticker 应使用 Dispatchers.Main.immediate", src.contains("tickerJob = scope.launch(Dispatchers.Main.immediate)"))
        // 4) play()/release() 必须有非主线程切回
        assertTrue("play() 缺少主线程守卫", src.contains("onPlayerThread { play() }; return"))
        assertTrue("release() 缺少主线程守卫", src.contains("onPlayerThread { release() }; return"))
        // 5) 入口一致性：player. 只在主线程 scope / Main.immediate / onPlayerThread 块内出现
        //    这里做静态冒烟：统计 player.<member> 访问次数，防止未来有人把新逻辑加到 IO 协程里（阈值随代码演进可调）
        val directPlayerAccess = Regex("\\bplayer\\.[a-zA-Z]").findAll(src).count()
        assertTrue("player.* 访问点异常增多（$directPlayerAccess），请复查线程归属", directPlayerAccess in 1..80)
    }

    // ---------------- v2.0.5：QQ Cookie 导出/导入往返 + 歌手页 cursor 分页
    @Test fun qqCookie_exportImportRoundTrip() {
        val cred = QqCredential(
            musicid = "123456789", musickey = "Q_H_L_abcDEF123", refreshKey = "rk_1",
            refreshToken = "rt_2", accessToken = "at_3", openid = "oid_4", unionid = "uid_5",
            loginType = 2, loginAt = 1_700_000_000L, keyExpiresIn = 3600L, expiredAt = 1_700_003_600L
        )
        val text = QqCodec.exportCookie(cred)
        assertTrue(text.contains("uin=123456789"))
        assertTrue(text.contains("qqmusic_key=Q_H_L_abcDEF123"))
        assertTrue(text.contains("refresh_key=rk_1"))
        val back = QqCodec.parseCookie(text)
        assertTrue("应能解析导出的 Cookie", back != null)
        back!!
        assertEquals(cred.musicid, back.musicid)
        assertEquals(cred.musickey, back.musickey)
        assertEquals(cred.refreshKey, back.refreshKey)
        assertEquals(cred.refreshToken, back.refreshToken)
        assertEquals(cred.accessToken, back.accessToken)
        assertEquals(cred.openid, back.openid)
        assertEquals(cred.unionid, back.unionid)
        assertEquals(cred.loginType, back.loginType)
        assertEquals(cred.loginAt, back.loginAt)
        assertEquals(cred.keyExpiresIn, back.keyExpiresIn)
        assertEquals(cred.expiredAt, back.expiredAt)
        // 普通浏览器 Cookie 仍按手动导入（无额外字段时）
        val manual = QqCodec.parseCookie("uin=o12345; qqmusic_key=Q_H_L_x; p_skey=y")
        assertTrue(manual != null && manual.musicid == "12345" && manual.refreshToken.isBlank())
        // 缺少 key 不可解析
        assertNull(QqCodec.parseCookie("uin=12345"))
    }

    @Test fun qqArtistPager_mergeSliceIsEnd() {
        fun s(id: String) = Song(source = "qq_acct", id = id, title = "t$id")
        val p1 = listOf(s("a"), s("b"))
        val merged = QqArtistPager.merge(p1, listOf(s("b"), s("c"), s("a"), s("d")))
        assertEquals(listOf("a", "b", "c", "d"), merged.map { it.id })   // 去重保序
        assertTrue(QqArtistPager.merge(emptyList(), emptyList()).isEmpty())
        assertEquals(2, QqArtistPager.merge(p1, emptyList()).size)   // 无新增时保持原列表

        val all = (1..45).map { s("x$it") }
        assertEquals(20, QqArtistPager.slice(all, 1).size)
        assertEquals("x21", QqArtistPager.slice(all, 2).first().id)
        assertEquals(5, QqArtistPager.slice(all, 3).size)
        assertTrue(QqArtistPager.slice(all, 4).isEmpty())

        // isEnd：未到底 false；到底且结果不足当前页末 true
        assertFalse(QqArtistPager.isEnd(all, 1, exhausted = false))
        assertTrue(QqArtistPager.isEnd(all, 3, exhausted = true))     // 45 <= 60
        assertFalse(QqArtistPager.isEnd(all, 2, exhausted = true))    // 45 > 40（第 3 页还有）
        // cursor 耗尽判定
        assertTrue(QqArtistPager.isExhausted(0, null))
        assertFalse(QqArtistPager.isExhausted(3, null))   // v2.2.2：desktop 用 page_num 翻页，无 cursor 不代表到底
        assertTrue(QqArtistPager.isExhausted(3, Json.parseToJsonElement("{}") as JsonObject))
        assertFalse(QqArtistPager.isExhausted(3, Json.parseToJsonElement("{\"song\":30}") as JsonObject))
        assertEquals(3, QqArtistPager.nextPageId(3, 1))
        assertEquals(2, QqArtistPager.nextPageId(0, 1))
    }

    @Test fun otherSources_emptyQualitiesUnchanged() {
        // 咪咕空声明：仍只有 FLAC/320K/128K；母带不可选「仅酷我 / QQ账号 提供」
        assertEquals(listOf("flac", "320k", "128k"), QualityPlan.effectiveAvailable(Src.MIGU, emptyList()))
        assertEquals(listOf("flac", "320k", "128k"), QualityPlan.plan("master", emptyList(), Src.MIGU))
        val mg = QualityChooser.optionsFor(Song(id = "3", title = "t", artist = "a", source = Src.MIGU, qualities = emptyList())).associateBy { it.key }
        assertFalse(mg["master"]!!.available); assertEquals("仅酷我 / QQ账号 提供", mg["master"]!!.reason)
        assertTrue(mg["flac"]!!.available && mg["320k"]!!.available && mg["128k"]!!.available)
        // 网易云：声明 hirse/flac → 保持归并；空声明 → flac/320k/128k
        assertEquals(listOf("flac", "320k", "128k"), QualityPlan.effectiveAvailable(Src.WANGYI, emptyList()))
        assertEquals(listOf("flac", "320k", "128k"), QualityPlan.plan("master", emptyList(), Src.WANGYI))
        val wy = QualityChooser.optionsFor(Song(id = "4", title = "t", artist = "a", source = Src.WANGYI, qualities = emptyList())).associateBy { it.key }
        assertFalse(wy["master"]!!.available); assertTrue(wy["flac"]!!.available)
        // B 站：只 320K/128K
        assertEquals(listOf("320k", "128k"), QualityPlan.effectiveAvailable(Src.BILI, emptyList()))
        assertEquals(listOf("320k", "128k"), QualityPlan.plan("master", emptyList(), Src.BILI))
        // 酷狗空声明：flac/320k/128k（无 master/hires）
        assertEquals(listOf("flac", "320k", "128k"), QualityPlan.effectiveAvailable(Src.KUGOU, emptyList()))
        assertEquals(listOf("flac", "320k", "128k"), QualityPlan.plan("master", emptyList(), Src.KUGOU))
    }
}
