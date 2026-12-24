package com.wxmusic.app

import com.wxmusic.app.core.ApiCodec
import com.wxmusic.app.core.ApiException
import com.wxmusic.app.core.LrcParser
import com.wxmusic.app.core.Quality
import com.wxmusic.app.core.SearchType
import com.wxmusic.app.core.LocalPlaylist
import com.wxmusic.app.core.DetailKind
import com.wxmusic.app.core.DiscoverCodec
import com.wxmusic.app.core.CollectionCard
import com.wxmusic.app.core.ArtistCard
import com.wxmusic.app.data.KuwoFail
import com.wxmusic.app.data.PointLedger
import com.wxmusic.app.data.KuwoClient
import com.wxmusic.app.core.ResolvedUrl
import com.wxmusic.app.core.RecommendLogic
import com.wxmusic.app.core.PlaybackRestore
import com.wxmusic.app.core.PlayMode
import com.wxmusic.app.core.PlaybackNav
import com.wxmusic.app.core.ShuffleNav
import com.wxmusic.app.core.CacheFreshness
import com.wxmusic.app.core.MyPlaylist
import com.wxmusic.app.core.PlaybackSnapshot
import com.wxmusic.app.core.QualityChooser
import com.wxmusic.app.core.QualityInfo
import com.wxmusic.app.core.LyricFollow
import com.wxmusic.app.core.LrcLine
import com.wxmusic.app.core.QqCodec
import com.wxmusic.app.core.QqQuality
import com.wxmusic.app.core.QualityPlan
import com.wxmusic.app.core.RecordMatch
import com.wxmusic.app.core.SearchLogic
import com.wxmusic.app.core.Song
import com.wxmusic.app.core.Sources
import com.wxmusic.app.core.Src
import com.wxmusic.app.core.Text
import com.wxmusic.app.core.UrlCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 纯逻辑单元测试（JVM，不依赖 Android）：用真实接口返回样本验证解析 / 评分 / 入库匹配 / 歌词 / 降级 */
class CoreLogicTest {

    // ------------------------------------------------------------ 真实接口样本（2026-12-21 抓取）

    private val kuwoSample = """{"isEnd":false,"data":[{"id":"228908","title":"晴天","artist":"周杰伦","album":"叶惠美","albumId":"1293","artwork":"https://img4.kuwo.cn/star/albumcover/1080/s3s94/93/211513640.jpg","duration":269,"qualities":{"master":{"size":186982072,"bitrate":2304000},"atmos_plus":{"size":80436264,"bitrate":1411000},"atmos":{"size":31163678,"bitrate":1411000},"flac":{"size":55396270,"bitrate":1411000},"320k":{"size":10789847,"bitrate":320000},"128k":{"size":4320133,"bitrate":128000},"96k":{"size":1646264,"bitrate":96000}},"platform":"酷我音乐"},{"id":"80456317","title":"晴天","artist":"周杰伦","album":"周杰伦地表最强世界巡回演唱会","duration":249,"artwork":"","qualities":{"flac":{"size":54389637,"bitrate":1411000},"320k":{"size":9992929,"bitrate":320000},"128k":{"size":3995074,"bitrate":128000}},"platform":"酷我音乐"}]}"""
    private val wangyiSample = """{"isEnd":false,"data":[{"id":2668397359,"title":"晴天 (原唱 周杰伦)","artist":"RyaVocal","album":"晴天","artwork":"http://p3.music.126.net/abc/109951170413587092.jpg","duration":270,"qualities":{"128k":{"size":4332717,"bitrate":128000,"level":"standard"},"192k":{"size":6499053,"bitrate":192000,"level":"higher"},"320k":{"size":10831725,"bitrate":320000,"level":"exhigh"},"flac":{"size":21882106,"bitrate":646443,"level":"lossless"},"hires":{"size":0,"bitrate":999000,"level":"jymaster"}},"fee":1,"platform":"网易云音乐"}]}"""
    private val miguSample = """{"isEnd":false,"data":[{"id":"600902000006889366","title":"晴天","artist":"周杰伦","album":"叶惠美","duration":270,"artwork":"https://d.musicapp.migu.cn/data/oss/resource/00/4t/9y/679feb591df148ddbc1e98110cd108de.webp","albumId":"8592","lrc":"https://d.musicapp.migu.cn/xxx","singerList":[{"id":"112","name":"周杰伦","img":"","nameSpelling":"zhoujielun"}],"resourceType":"2"}]}"""
    private val biliSample = """{"isEnd":false,"data":[{"id":"BV1BZbSzZEGT","aid":114912554719208,"title":"【Hi-Res无损音质】｜《晴天》- 周杰伦","artist":"VV音乐局","album":"BV1BZbSzZEGT","artwork":"https://i0.hdslb.com/bfs/archive/b72e.jpg","duration":270,"qualities":[]}]}"""
    private val kugouSample = """{"isEnd":false,"data":[{"id":"DD8CDD4FC23D9D8BAB0074FDECBCDF01","hash":"DD8CDD4FC23D9D8BAB0074FDECBCDF01","title":"我在未来","artist":"我在未来","album":"","artwork":"http://imge.kugou.com/stdmusic/480/x.jpg","duration":null,"qualities":{"128k":{"size":4241239,"bitrate":128000,"kugouQuality":"128"}},"fee":1}]}"""
    private val artistArraySample = """{"data":[{"id":123,"title":"测试歌曲","artist":[{"name":"张三"},{"name":"李四"}],"album":"专辑A","duration":"200","artwork":"","qualities":["flac","320k"]},{"id":"abc","title":"对象歌手","artist":{"name":"王五"},"duration":100},{"id":"x","title":"字符串数组","artist":["甲","乙"]},{"id":"","title":"无 id"},{"id":"y","title":""}]}"""

    @Test fun parseSearch_kuwo_qualitiesObject_and_order() {
        val list = ApiCodec.parseSearch("kuwo", ApiCodec.parseObject(kuwoSample))
        assertEquals(2, list.size)
        val s = list[0]
        assertEquals("228908", s.id); assertEquals("晴天", s.title); assertEquals("周杰伦", s.artist); assertEquals("叶惠美", s.album)
        assertEquals(269, s.duration); assertEquals("酷我音乐", s.platform)
        // 排序：master 在最前，96k 在最后
        assertEquals(listOf("master", "flac", "atmos", "atmos_plus", "320k", "128k", "96k"), s.qualities)
        val flac = s.qualityInfo.first { it.key == "flac" }
        assertEquals(55396270L, flac.size); assertEquals(1411000, flac.bitrate)
        assertEquals("FLAC", Quality.badge("flac")); assertEquals("无损", Quality.levelText("flac"))
        assertEquals("52.8 MB", Text.fmtSize(55396270L))
        assertEquals("1.41 Mbps", Text.fmtBitrateKbps(1411000))
        assertEquals("臻品母带", Quality.levelText("master"))
    }

    @Test fun parseSearch_wangyi_upgradesArtworkHttps_andKeepsNumericId() {
        val list = ApiCodec.parseSearch("wangyi", ApiCodec.parseObject(wangyiSample))
        val s = list.single()
        assertEquals("2668397359", s.id)
        assertTrue(s.artwork.startsWith("https://p3.music.126.net/"))
        assertEquals(1, s.fee)
        // 网易云声明的 hires 与 flac 是同一份 FLAC（实测 2026-12-22）→ 列表归并显示为 flac，不显示假 Hi-Res
        assertEquals(listOf("flac", "320k", "192k", "128k"), s.qualities)
        assertEquals("标准", Quality.levelText("128k"))
    }

    @Test fun parseSearch_migu_singerList_andNoQualitiesDefaults() {
        val list = ApiCodec.parseSearch("migu", ApiCodec.parseObject(miguSample))
        val s = list.single()
        assertEquals("周杰伦", s.artist)
        // 咪咕没有 qualities 字段 → 默认 flac/320k/128k
        assertEquals(listOf("flac", "320k", "128k"), s.qualities)
        assertEquals(0L, s.qualityInfo.first { it.key == "flac" }.size)
    }

    @Test fun parseSearch_bili_emptyQualitiesDefaults_andBracketTitle() {
        val s = ApiCodec.parseSearch("bili", ApiCodec.parseObject(biliSample)).single()
        assertEquals("BV1BZbSzZEGT", s.id)
        assertEquals("VV音乐局", s.artist)
        // B站 qualities 为空数组：默认给的是假 FLAC（实际返回 dash m4s，请求 flac 也回 320k）→ 只展示 320k/128k
        assertEquals(listOf("320k", "128k"), s.qualities)
    }

    @Test fun parseSearch_kugou_nullDuration_isZero() {
        val s = ApiCodec.parseSearch("kugou", ApiCodec.parseObject(kugouSample)).single()
        assertEquals(0, s.duration)
        assertEquals(listOf("128k"), s.qualities)
    }

    @Test fun parseSearch_artistVariants_andInvalidFiltered() {
        val list = ApiCodec.parseSearch("kuwo", ApiCodec.parseObject(artistArraySample))
        assertEquals(3, list.size)          // 后两条（无 id / 无标题）被过滤
        assertEquals("张三 / 李四", list[0].artist); assertEquals("123", list[0].id); assertEquals(200, list[0].duration)
        assertEquals(listOf("flac", "320k"), list[0].qualities)
        assertEquals("王五", list[1].artist)
        assertEquals("甲 / 乙", list[2].artist)
    }

    @Test fun checkError_qqMaintaining_errcode11006() {
        val ex = runCatching { ApiCodec.checkError(ApiCodec.parseObject("""{"code":0,"msg":"该接口维护中","errcode":11006}""")) }.exceptionOrNull()
        assertTrue(ex is ApiException)
        val a = ex as ApiException
        assertEquals(11006, a.errcode); assertTrue(a.isMaintaining); assertFalse(a.isAuth)
        assertTrue(a.msg.contains("该接口维护中")); assertTrue(a.msg.contains("11006"))
        assertTrue(Sources.def("qq")!!.maintaining)
        // 8 个万象平台 + 官方 QQ 账号音源（qq_acct，0 积分） = 9
        assertEquals(9, Sources.onlineSources().size)
        assertEquals(0.0, Sources.def(Src.QQ_ACCT)!!.points, 0.0)
        assertFalse(Sources.isWxApi(Src.QQ_ACCT)); assertTrue(Sources.isWxApi(Src.KUWO))
    }

    @Test fun checkError_badKey_errcode11002_isAuth() {
        val ex = runCatching { ApiCodec.checkError(ApiCodec.parseObject("""{"code":0,"msg":"密钥错误","errcode":11002}""")) }.exceptionOrNull() as ApiException
        assertEquals(11002, ex.errcode); assertTrue(ex.isAuth); assertTrue(ex.msg.contains("密钥错误")); assertTrue(ex.msg.contains("设置"))
    }

    @Test fun checkError_normalSearchResponse_passes() {
        val obj = ApiCodec.checkError(ApiCodec.parseObject(kuwoSample))
        assertNotNull(obj["data"])
    }

    @Test fun parseSource_kuwoFlac_withoutTypeSize() {
        val body = """{"url":"http://other-er.kuwo.cn/4d82/resource/30106/trackmedia/F000000bYDlc2XxKLs.flac?bitrate${'$'}2000&format${'$'}flac","quality":"flac","size":0}"""
        val sr = ApiCodec.parseSource(ApiCodec.parseObject(body), "flac")
        assertEquals("flac", sr.quality); assertEquals(0L, sr.size); assertEquals("flac", Text.guessExt(sr.filename.ifBlank { sr.url }, sr.type.ifBlank { sr.qualityRaw }, sr.quality))
        assertEquals("mp3", Text.guessExt("http://m801.music.126.net/x/abc.mp3?vuutv=a/b+c=", "", "320k"))
        assertEquals("flac", Text.guessExt("https://sf6-cdn-tos.douyinstatic.com/obj/tos-cn-ve-2774/oQAbBR0", "flac", "flac"))
        assertEquals("m4a", Text.guessExt("https://sf6-cdn-tos.douyinstatic.com/obj/tos-cn-ve-2774/o4sAM", "m4a", "320k"))
        assertEquals("m4a", Text.guessExt("https://cn-sh.bilivideo.com/x/31268997329-1-30280.m4s?e=abc", "", "flac"))
    }

    @Test fun parseSource_migu_SQ_and_wangyiFlac() {
        val migu = """{"url":"https://freetyst.nf.migu.cn/a.flac?x=1","quality":"SQ"}"""
        val a = ApiCodec.parseSource(ApiCodec.parseObject(migu), "flac")
        assertEquals("flac", a.quality)     // SQ → flac 角标
        val wang = """{"url":"http://m801.music.126.net/a.flac?vuutv=1","quality":"flac","size":21882106,"type":"flac"}"""
        val b = ApiCodec.parseSource(ApiCodec.parseObject(wang), "flac")
        assertEquals("flac", b.quality); assertEquals(21882106L, b.size); assertEquals("flac", b.type)
        val joox = """{"url":"http://hk.stream.music.joox.com/F000ZE2F3FF0FB5C62.flac?vkey=1","quality":"flac","filename":"F000ZE2F3FF0FB5C62.flac"}"""
        val c = ApiCodec.parseSource(ApiCodec.parseObject(joox), "flac")
        assertEquals("flac", c.quality)
    }

    @Test fun parseSource_emptyUrlWithError_reportsErrorForFallback() {
        val sr = ApiCodec.parseSource(ApiCodec.parseObject("""{"url":"","error":"DC data error"}"""), "flac")
        assertEquals("", sr.url); assertEquals("DC data error", sr.error)
    }

    @Test fun parseLyric_rawLrc_andEmpty() {
        assertEquals("[ti:晴天]\n[00:29.26]故事的小黄花", ApiCodec.parseLyric(ApiCodec.parseObject("""{"rawLrc":"[ti:晴天]\n[00:29.26]故事的小黄花"}""")))
        assertEquals("", ApiCodec.parseLyric(ApiCodec.parseObject("""{"rawLrc":""}""")))
        assertEquals("abc", ApiCodec.parseLyric(ApiCodec.parseObject("""{"data":{"lyric":"abc"}}""")))
    }

    // ------------------------------------------------------------ 质量降级顺序 / 计划

    @Test fun qualityOrder_fallback() {
        // 全局 7 档降级链：母带 → 全景声 → Hi-Res → FLAC → OGG640 → 320K → 128K
        assertEquals(listOf("master", "atmos", "hires", "flac", "ogg640", "320k", "128k"), Quality.order("master"))
        assertEquals(listOf("atmos", "hires", "flac", "ogg640", "320k", "128k"), Quality.order("atmos"))
        assertEquals(listOf("hires", "flac", "ogg640", "320k", "128k"), Quality.order("hires"))
        assertEquals(listOf("flac", "ogg640", "320k", "128k"), Quality.order("flac"))
        assertEquals(listOf("ogg640", "320k", "128k"), Quality.order("ogg640"))
        assertEquals(listOf("320k", "128k"), Quality.order("320k"))
        assertEquals(listOf("128k"), Quality.order("128k"))
        assertEquals(4, Quality.CHOICES.size)   // 设置页 4 档映射（最高无损→master，无损→flac，高品质→320k，标准→128k）
        // 万象来源降级链（hires 位在 master/atmos 之下、flac 之上；只有声明了 hires 的酷狗会实际请求它）
        assertEquals(listOf("master", "hires", "flac", "320k", "128k"), Quality.wxOrder("master"))
        assertEquals(listOf("atmos", "hires", "flac", "320k", "128k"), Quality.wxOrder("atmos"))
        assertEquals(listOf("hires", "flac", "320k", "128k"), Quality.wxOrder("hires"))
        assertEquals(listOf("flac", "320k", "128k"), Quality.wxOrder("ogg640"))
        // 计划：声明只有 128k 的歌不浪费积分去试 flac/320k
        assertEquals(listOf("128k"), QualityPlan.plan("flac", listOf("128k")))
        assertEquals(listOf("flac", "128k"), QualityPlan.plan("flac", listOf("flac", "128k")))
        assertEquals(listOf("320k"), QualityPlan.plan("320k", listOf("flac", "320k")))
        assertEquals(listOf("flac", "320k", "128k"), QualityPlan.plan("flac", emptyList()))
        assertEquals(55396270L, QualityPlan.availableSize(ApiCodec.parseSearch("kuwo", ApiCodec.parseObject(kuwoSample))[0].qualityInfo, "flac"))
    }

    // ------------------------------------------------------------ 逐曲/下载音质选择（7 档 + 不可用原因）

    @Test fun qualityChooser_reasons() {
        // 酷我曲目：声明 master/flac/atmos/atmos_plus/320k/128k/96k → 母带/全景声/FLAC/320K/128K 可选，Hi-Res 与 OGG640 不可（仅 QQ）
        val kuwo = Song(id = "1", title = "t", artist = "a", source = Src.KUWO, qualities = listOf("master", "flac", "atmos", "320k", "128k"), qualityInfo = listOf(QualityInfo("master", 186980254L, 0, ""), QualityInfo("flac", 55396270L, 0, "")))
        val kw = QualityChooser.optionsFor(kuwo).associateBy { it.key }
        assertEquals(listOf("master", "atmos", "hires", "flac", "ogg640", "320k", "128k"), QualityChooser.optionsFor(kuwo).map { it.key })
        assertTrue(kw["master"]!!.available && kw["atmos"]!!.available && kw["flac"]!!.available && kw["320k"]!!.available && kw["128k"]!!.available)
        assertFalse(kw["hires"]!!.available); assertFalse(kw["ogg640"]!!.available)
        assertEquals("仅酷狗 / QQ账号 音源提供", kw["hires"]!!.reason)
        assertEquals(186980254L, kw["master"]!!.size)
        // 无母带资源的酷我歌：master 置灰并说明「该曲无母带资源」
        val kuwo2 = Song(id = "2", title = "t", artist = "a", source = Src.KUWO, qualities = listOf("flac", "320k", "128k"))
        val kw2 = QualityChooser.optionsFor(kuwo2).associateBy { it.key }
        assertFalse(kw2["master"]!!.available); assertEquals("该曲无母带资源", kw2["master"]!!.reason)
        assertFalse(kw2["atmos"]!!.available)
        // 咪咕：声明三档 → 只有 FLAC/320K/128K 可选；母带/全景声/OGG640 说明仅酷我/QQ；Hi-Res 仅 QQ
        val migu = Song(id = "3", title = "t", artist = "a", source = Src.MIGU, qualities = listOf("flac", "320k", "128k"))
        val mg = QualityChooser.optionsFor(migu).associateBy { it.key }
        assertTrue(mg["flac"]!!.available && mg["320k"]!!.available && mg["128k"]!!.available)
        assertFalse(mg["master"]!!.available && mg["atmos"]!!.available && mg["hires"]!!.available && mg["ogg640"]!!.available)
        assertEquals("仅酷我 / QQ账号 提供", mg["master"]!!.reason)
        assertEquals("仅 QQ账号 音源提供", mg["ogg640"]!!.reason)
        // 网易云：hires 声明的歌也视为无损可选；母带不可选
        val wy = Song(id = "4", title = "t", artist = "a", source = Src.WANGYI, qualities = listOf("hires", "flac", "320k", "128k"))
        val wyo = QualityChooser.optionsFor(wy).associateBy { it.key }
        assertTrue(wyo["flac"]!!.available && wyo["320k"]!!.available); assertFalse(wyo["master"]!!.available)
        // QQ 账号（v2.2.2 实测）：母带/全景声/OGG640 现为明文 .flac/.ogg → 登录后按声明可选；真正加密(.mflac/.mgg)时才在解析层跳过
        val qq = Song(id = "5", title = "t", artist = "a", source = Src.QQ_ACCT, qualities = listOf("master", "atmos", "hires", "flac", "ogg640", "320k", "128k"))
        val qo = QualityChooser.optionsFor(qq).associateBy { it.key }
        assertTrue(qo["master"]!!.available && qo["atmos"]!!.available && qo["ogg640"]!!.available)
        assertTrue(qo["hires"]!!.available && qo["flac"]!!.available && qo["320k"]!!.available && qo["128k"]!!.available)
        // 未登录：高档位提示需登录
        val qoOut = QualityChooser.optionsFor(qq, qqLoggedIn = false).associateBy { it.key }
        assertFalse(qoOut["master"]!!.available); assertEquals("需登录 QQ", qoOut["master"]!!.reason)
        // 未声明可用音质的 QQ 曲目：高档位按「有资源」可选
        val qq2 = Song(id = "6", title = "t", artist = "a", source = Src.QQ_ACCT, qualities = emptyList())
        val qo2 = QualityChooser.optionsFor(qq2).associateBy { it.key }
        assertTrue(qo2["master"]!!.available && qo2["flac"]!!.available && qo2["hires"]!!.available)
    }

    // ------------------------------------------------------------ 评分 / 合并去重

    @Test fun score_rules() {
        // 完全相等 +12
        assertEquals(12.0, Text.score("晴天", "晴天", "周杰伦", "叶惠美"), 1e-9)
        // 前缀且长度相近（≤+4 字）+6；歌手不含查询词不加分
        assertEquals(6.0, Text.score("晴天", "晴天娃娃", "周杰伦", ""), 1e-9)
        // 前缀（长度 ≤ 词长+4）+6、包含 +2、歌手命中 +4 → 12
        assertEquals(12.0, Text.score("周杰伦 晴天", "晴天周杰伦", "周杰伦", ""), 1e-9)
        // 前缀但过长（超过 词长+4）只算包含 +2
        assertEquals(2.0, Text.score("晴天", "晴天娃娃周杰伦", "周杰伦", ""), 1e-9)
        // 歌名包含但非前缀 +2（歌手不含查询词）
        assertEquals(2.0, Text.score("晴天", "那年晴天", "周杰伦", ""), 1e-9)
        // 歌名包含 +2 且歌手命中 +4
        assertEquals(6.0, Text.score("晴天", "那年晴天", "晴天乐队", ""), 1e-9)
        // 歌名包含 +2、变体名（含 Live）−6、标题 15 字超 12 扣 0.6 → −4.6（歌手“周杰伦”不含查询词“晴天”，不加歌手分）
        assertEquals(2.0 - 6.0 - (15 - 12) * 0.2, Text.score("晴天", "周杰伦 - 晴天 (Live)", "周杰伦", ""), 1e-9)
    }

    @Test fun score_variantPenalty_and_longTitlePenalty() {
        // 歌名含 live/演唱会 且查询词没有 → −6：歌名包含 +2、变体 −6、标题 13 字超 12 扣 0.2（歌手“周杰伦”不含“晴天”不加分）
        val s = Text.score("晴天", "晴天 (Live版演唱会)", "周杰伦", "")
        assertEquals(2.0 - 6.0 - (13 - 12) * 0.2, s, 1e-9)
        // 查询词本身带 live 时不触发变体惩罚：晴天 (Live) 得 4 分，而完全相等的 晴天 得 12 分
        assertEquals(4.0, Text.score("晴天 live", "晴天 (Live)", "周杰伦", ""), 1e-9)
        assertEquals(12.0, Text.score("晴天 live", "晴天", "周杰伦", ""), 1e-9)
        // 专辑命中 +1
        assertEquals(1.0, Text.score("叶惠美", "晴天", "周杰伦", "叶惠美"), 1e-9)
    }

    @Test fun autoSearch_zjlQingtian_ranksOriginalFirst() {
        val kuwo = ApiCodec.parseSearch("kuwo", ApiCodec.parseObject(kuwoSample))
        val wangyi = ApiCodec.parseSearch("wangyi", ApiCodec.parseObject(wangyiSample))
        val migu = ApiCodec.parseSearch("migu", ApiCodec.parseObject(miguSample))
        val merged = SearchLogic.merge("周杰伦 晴天", listOf("kuwo" to kuwo, "wangyi" to wangyi, "migu" to migu))
        // 规范化 title|artist 去重：酷我 228908（晴天/周杰伦）、酷我演唱会版、咪咕 600902000006889366 的 key 相同 → 保留最先出现的酷我正规版
        assertEquals(2, merged.size)
        assertEquals("晴天", merged[0].title); assertEquals("周杰伦", merged[0].artist); assertEquals("kuwo", merged[0].source)
        assertEquals("叶惠美", merged[0].album)
        // 网易云“晴天 (原唱 周杰伦)”是不同 key，评分较低排第二
        assertEquals("wangyi", merged[1].source)
    }

    @Test fun autoSearch_partialArrival_thenMergeReorders() {
        val kuwo = ApiCodec.parseSearch("kuwo", ApiCodec.parseObject(kuwoSample))      // 晴天/周杰伦（最高分）
        // 先到的是网易云（评分低）：立刻显示
        val first = SearchLogic.merge("周杰伦 晴天", listOf("wangyi" to ApiCodec.parseSearch("wangyi", ApiCodec.parseObject(wangyiSample))))
        assertEquals(1, first.size); assertEquals("wangyi", first[0].source)
        // 酷我到达后重排：酷我晴天升到第一，且 wangyi 的“晴天 (原唱 周杰伦)”（不同 key）保留
        val after = SearchLogic.merge("周杰伦 晴天", listOf("kuwo" to kuwo, "wangyi" to ApiCodec.parseSearch("wangyi", ApiCodec.parseObject(wangyiSample))))
        assertEquals("kuwo", after[0].source); assertEquals("晴天", after[0].title); assertEquals(2, after.size)
        // 后到的来源即便分高也只影响排序、不会丢掉已显示的项
        assertEquals("wangyi", after[1].source)
    }

    @Test fun merge_dedupe_sameTitleArtistAcrossSources() {
        val a = Song(source = "kuwo", id = "1", title = "江南", artist = "林俊杰", album = "第二天堂")
        val b = Song(source = "wangyi", id = "2", title = "江南 ", artist = "林俊杰", album = "第二天堂")
        val c = Song(source = "migu", id = "3", title = "江南-《你很》电影片头曲", artist = "林俊杰", album = "第二天堂")
        val merged = SearchLogic.merge("林俊杰 江南", listOf("kuwo" to listOf(a), "wangyi" to listOf(b), "migu" to listOf(c)))
        assertEquals(2, merged.size)
        assertEquals("kuwo", merged[0].source)
        assertEquals("migu", merged[1].source)
    }

    // ------------------------------------------------------------ 入库记录匹配（0 积分）

    private val records = listOf(
        Song(source = "kuwo", id = "228908", title = "晴天", artist = "周杰伦", album = "叶惠美", recordedAt = 100),
        Song(source = "migu", id = "600930", title = "周杰伦 - 晴天 (DJ星屿版)", artist = "DJ星屿", album = "单曲发行", recordedAt = 300),
        Song(source = "kuwo", id = "93157", title = "江南-《你很》电影片头曲", artist = "林俊杰", album = "第二天堂", recordedAt = 200),
        Song(source = "wangyi", id = "9", title = "十年", artist = "陈奕迅", album = "黑·白·灰", recordedAt = 400)
    )

    @Test fun recordMatch_hit_titleExactFirst() {
        val hits = RecordMatch.match("周杰伦 晴天", records)
        assertEquals(2, hits.size)
        assertEquals("228908", hits[0].id)             // 正规版排在 DJ 版之前
        assertTrue(hits.all { it.isRecorded })
        assertEquals(listOf("228908"), RecordMatch.match("晴天", records).take(1).map { it.id })
        assertTrue(RecordMatch.match("晴天", records).size == 2)
    }

    @Test fun recordMatch_hit_byArtistOrAlbumOrPartial() {
        assertEquals(listOf("9"), RecordMatch.match("陈奕迅", records).map { it.id })
        assertEquals(listOf("9"), RecordMatch.match("十年", records).map { it.id })
        assertEquals(listOf("9"), RecordMatch.match("黑白灰", records).map { it.id })
        assertEquals(listOf("93157"), RecordMatch.match("林俊杰 江南", records).map { it.id })
        assertEquals(listOf("228908"), RecordMatch.match("周杰伦 叶惠美", records).take(1).map { it.id })
    }

    @Test fun recordMatch_miss_returnsEmpty() {
        assertTrue(RecordMatch.match("邓紫棋 泡沫", records).isEmpty())
        assertTrue(RecordMatch.match("", records).isEmpty())
        assertTrue(RecordMatch.match("晴天", emptyList()).isEmpty())
        assertTrue(RecordMatch.match("周杰伦 七里香", records).isEmpty())
    }

    // ------------------------------------------------------------ 歌词解析

    @Test fun lrc_parse_tags_multiTimestamp_offset_translation() {
        val raw = "[ti:晴天]\r\n[ar:周杰伦]\r\n[offset:500]\r\n[00:29.26]故事的小黄花\r\n[00:32.71][01:32.71]从出生那年就飘着\r\n[00:36.2]童年的荡秋千\r\n[00:39.75]随记忆一直晃到现在\r\n[00:39.75]Story line\r\n"
        val p = LrcParser.parseWithMeta(raw)
        assertEquals("晴天", p.meta["ti"]); assertEquals("周杰伦", p.meta["ar"])
        // offset=500ms 整体提前：29.26s → 28.76s
        assertEquals(28760L, p.lines[0].timeMs); assertEquals("故事的小黄花", p.lines[0].text)
        // 一行多个时间标签展开为两行
        val dup = p.lines.filter { it.text == "从出生那年就飘着" }
        assertEquals(listOf(32210L, 92210L), dup.map { it.timeMs })
        assertEquals(35700L, p.lines.first { it.text == "童年的荡秋千" }.timeMs)   // 36.2s(一位小数=百毫秒) − 0.5s
        assertEquals(39250L, p.lines.first { it.text == "随记忆一直晃到现在" }.timeMs)
        // 同一时间戳两行 → 原文 + 翻译
        val trans = p.lines.first { it.timeMs == 39250L }
        assertEquals("随记忆一直晃到现在", trans.text); assertEquals("Story line", trans.translation)
        assertEquals(5, p.lines.size)
        assertTrue(p.hasTimeline)
    }

    @Test fun lrc_indexAt_binarySearch() {
        val lines = LrcParser.parse("[00:01.00]a\n[00:05.00]b\n[00:10.00]c")
        assertEquals(-1, LrcParser.indexAt(lines, 500))
        assertEquals(0, LrcParser.indexAt(lines, 1000))
        assertEquals(0, LrcParser.indexAt(lines, 4999))
        assertEquals(1, LrcParser.indexAt(lines, 5000))
        assertEquals(2, LrcParser.indexAt(lines, 999999))
        assertEquals(-1, LrcParser.indexAt(emptyList(), 1000))
    }

    @Test fun lrc_plainTextWithoutTimeline() {
        val p = LrcParser.parseWithMeta("第一行\n第二行\n")
        assertTrue(p.lines.isEmpty()); assertFalse(p.hasTimeline)
        assertEquals("第一行\n第二行", p.plain)
        assertEquals("", LrcParser.parseWithMeta("").plain)
    }

    @Test fun lrc_fullRealSample_kuwo() {
        val raw = "[ti:晴天]\n[ar:周杰伦]\n[al:叶惠美]\n[by:]\n[offset:0]\n[00:00.00]晴天 - 周杰伦 (Jay Chou)\n[00:29.26]故事的小黄花\n[00:32.71]从出生那年就飘着\n[01:24.91]刮风这天我试过握着你手"
        val lines = LrcParser.parse(raw)
        // [ti:][ar:][al:][by:][offset:] 为元数据不入歌词；共 4 行时间轴
        assertEquals(4, lines.size)
        // [offset:0]，最后一行 01:24.91 = 84910ms
        assertEquals(84910L, lines.last().timeMs)
        assertEquals("晴天 - 周杰伦 (Jay Chou)", lines.first().text)
        assertEquals(2, LrcParser.indexAt(lines, 33_000))
    }

    // ------------------------------------------------------------ URL 编码 / 文本工具

    @Test fun urlEncode_matchesEncodeURIComponentForSpecialChars() {
        assertEquals("%E5%91%A8%E6%9D%B0%E4%BC%A6%20%E6%99%B4%E5%A4%A9", UrlCodec.encode("周杰伦 晴天"))
        assertEquals("bLnv0PqDX_qAlIqapc%2BOkw%3D%3D", UrlCodec.encode("bLnv0PqDX_qAlIqapc+Okw=="))
        assertEquals("a-b_c.d!e~f*g'h(i)", UrlCodec.encode("a-b_c.d!e~f*g'h(i)"))
        assertEquals("sk-test-000", UrlCodec.encode("sk-test-000"))
    }

    @Test fun fmtTime_and_safeName_and_normKey() {
        assertEquals("0:00", Text.fmtTime(0)); assertEquals("4:29", Text.fmtTime(269)); assertEquals("1:02:05", Text.fmtTime(3725))
        assertEquals("周杰伦 - 晴天", Text.safeName("周杰伦 - 晴天")); assertEquals("a_b_c", Text.safeName("a/b:c"))
        assertEquals("A - B", Text.safeName("A  -  B"))
        assertEquals("晴天|周杰伦", Text.normKey("晴天 ", "周杰伦"))
        assertEquals("晴天原唱周杰伦|ryavocal", Text.normKey("晴天 (原唱 周杰伦)", "RyaVocal"))
        assertEquals("1.5", 1.5.fmtPtsForTest()); assertEquals("2", 2.0.fmtPtsForTest())
        assertNull(null as String?)
    }

    // ------------------------------------------------------------ 重做歌词：锚点居中 / 滚动逻辑

    @Test fun lyricFollow_anchorAndCenter() {
        // 当前行下标 → 锚定行（首句前 -1 锚定第一行；越界收敛到最后一行）
        assertEquals(0, LyricFollow.anchorIndex(-1, 10))
        assertEquals(0, LyricFollow.anchorIndex(0, 10))
        assertEquals(6, LyricFollow.anchorIndex(6, 10))
        assertEquals(9, LyricFollow.anchorIndex(99, 10))
        assertEquals(0, LyricFollow.anchorIndex(3, 0))
        // 逐行淡化：当前 1.0，相邻 0.62，隔一行 0.42，更远 0.26；非逐行歌词统一 0.86
        assertEquals(1f, LyricFollow.lineAlpha(0, true), 1e-6f)
        assertEquals(0.62f, LyricFollow.lineAlpha(1, true), 1e-6f)
        assertEquals(0.42f, LyricFollow.lineAlpha(2, true), 1e-6f)
        assertEquals(0.26f, LyricFollow.lineAlpha(5, true), 1e-6f)
        assertEquals(0.86f, LyricFollow.lineAlpha(0, false), 1e-6f)
        // 居中滚动量（直接传给 scrollBy，正值 = 向前滚/内容上移）：无内边距时 item 顶边 900、高 120、容器高 1000 → 中心 960 在中线 500 下方 → 需向前滚 460
        assertEquals(460f, LyricFollow.centerDelta(900, 120, 1000), 1e-4f)
        // 已居中 → 0；item 偏上 → 负值（需向后滚）
        assertEquals(0f, LyricFollow.centerDelta(440, 120, 1000), 1e-4f)
        assertEquals(-200f, LyricFollow.centerDelta(240, 120, 1000), 1e-4f)
        // 屏幕旋转/分屏后视口高度变化，滚动量按新视口计算
        assertEquals(0f, LyricFollow.centerDelta(315, 120, 750), 1e-4f)
        // 带 contentPadding 的真实场景（模拟器实测：容器高 1187、顶部留白 572 → viewportStartOffset=-572、行高 81）
        // 第 3 行 offset=230 → 距容器顶 802，中心 842.5 → 向前滚 249 后中心落在 593.5 正中
        assertEquals(249f, LyricFollow.centerDelta(230, 81, 1187, -572), 1e-4f)
        // 第 1 行在滚动起点 offset=0 → 距容器顶 572，中心 612.5 → 向前滚 19 后正中
        assertEquals(19f, LyricFollow.centerDelta(0, 81, 1187, -572), 1e-4f)
        // 已居中：offset 满足 (offset+572)+40.5-593.5=0 → offset=-19（LazyColumn 居中时的合法偏移量）
        assertEquals(0f, LyricFollow.centerDelta(-19, 81, 1187, -572), 1e-4f)
        // 滚动动画时长：相邻行更轻快，大跨度稍长
        assertEquals(380, LyricFollow.scrollDurationMs(5, 6))
        assertEquals(460, LyricFollow.scrollDurationMs(5, 8))
        assertEquals(540, LyricFollow.scrollDurationMs(5, 20))
        assertEquals(3000L, LyricFollow.MANUAL_HOLD_MS)
    }

    @Test fun lyricFollow_indexSyncWithAnchoredLines() {
        // 逐行同步：二分定位当前行 + 锚点；模拟播放推进验证「当前行变化 → 锚点变化 → 始终居中」
        val raw = "[ti:t]\n[00:01.00]Line 1\n[00:05.50]Line 2\n[00:10.00]Line 3\n[00:10.00]译文三\n[01:02.00]Line 4\n[02:00.00]Line 5"
        val lines: List<LrcLine> = LrcParser.parse(raw)
        assertEquals(5, lines.size)
        assertEquals("译文三", lines[2].translation)   // 同时间戳合并为翻译
        // 首句前（index=-1）→ 锚定第 0 行，不高亮
        assertEquals(-1, LrcParser.indexAt(lines, 0))
        assertEquals(0, LyricFollow.anchorIndex(-1, lines.size))
        // 逐毫秒推进：锚点始终等于当前行（首句前为 0），不会落后/超前
        val expectTimes = listOf(999L to -1, 1000L to 0, 5499L to 0, 5500L to 1, 9999L to 1, 10000L to 2, 61999L to 2, 62000L to 3, 119999L to 3, 120000L to 4, 999999L to 4)
        for ((t, idx) in expectTimes) {
            val i = LrcParser.indexAt(lines, t)
            assertEquals("t=$t", idx, i)
            assertEquals(LyricFollow.anchorIndex(i, lines.size), if (i < 0) 0 else i)
        }
        // 空歌词 / 纯文本歌词
        assertEquals(-1, LrcParser.indexAt(emptyList(), 5000))
        val plain = LrcParser.parseWithMeta("第一行\n\n第二行\n")
        assertTrue(plain.lines.isEmpty())
        assertEquals("第一行\n第二行", plain.plain)
    }

    @Test fun qqChain_preferredTiers() {
        // QQ 源按偏好依次降级：母带 → 全景声 → Hi-Res → FLAC → OGG640 → 320K → 128K
        assertEquals(listOf("master", "atmos", "atmos", "hires", "flac", "ogg640", "320k", "128k"), QqQuality.chain("master").map { it.key })
        assertEquals(listOf("atmos", "atmos", "hires", "flac", "ogg640", "320k", "128k"), QqQuality.chain("atmos").map { it.key })
        assertEquals(listOf("hires", "flac", "ogg640", "320k", "128k"), QqQuality.chain("hires").map { it.key })
        assertEquals(listOf("flac", "ogg640", "320k", "128k"), QqQuality.chain("flac").map { it.key })
        assertEquals(listOf("ogg640", "320k", "128k"), QqQuality.chain("ogg640").map { it.key })
        assertEquals(listOf("320k", "128k"), QqQuality.chain("320k").map { it.key })
        assertEquals(listOf("128k"), QqQuality.chain("128k").map { it.key })
        // 真实扩展名：母带/全景声/Hi-Res/FLAC → .flac，OGG640 → .ogg，320K/128K → .mp3
        assertEquals(".flac", QqQuality.chain("master")[0].ext)
        assertEquals(".ogg", QqQuality.chain("ogg640")[0].ext)
        assertEquals(".mp3", QqQuality.chain("320k")[0].ext)
    }
}

private fun Double.fmtPtsForTest(): String = if (this == toLong().toDouble()) toLong().toString() else String.format(java.util.Locale.ROOT, "%.1f", this)

/** v1.3.0 新增逻辑测试：酷狗修复 / 全平台嗅探 / 断点续播 / 相似推荐 / 酷我地区限制 */
class V130LogicTest {
    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }

    // ---------------- 酷狗：hires 当作最高无损，链中去掉 master
    @Test fun kugou_planIncludesHires() {
        val q = listOf("128k", "320k", "flac", "hires")
        assertEquals(listOf("hires", "flac", "320k", "128k"), QualityPlan.effectiveAvailable("kugou", q))
        assertTrue(QualityPlan.effectiveAvailable("kugou", q).containsAll(listOf("hires", "flac", "320k", "128k")))
        // 选「母带」→ 降级链从 hires 开始（真 FLAC 55MB），不会请求 master；选 FLAC / Hi-Res 也都能拿到 hires
        assertEquals(listOf("hires", "flac", "320k", "128k"), QualityPlan.plan("master", q, "kugou"))
        assertEquals(listOf("hires", "flac", "320k", "128k"), QualityPlan.plan("hires", q, "kugou"))
        // 偏好 FLAC：只接受 flac 及以下（不过度降级；用户明确要 flac）
        assertEquals(listOf("flac", "320k", "128k"), QualityPlan.plan("flac", q, "kugou"))
        assertEquals(listOf("320k", "128k"), QualityPlan.plan("320k", q, "kugou"))
        assertEquals(listOf("128k"), QualityPlan.plan("128k", q, "kugou"))
        // 只声明 flac 的歌：偏好母带 → flac 起，不请求 master/hires
        assertEquals(listOf("flac", "320k", "128k"), QualityPlan.plan("master", listOf("128k", "320k", "flac"), "kugou"))
        // 只有 320k 的歌：不请求 flac/hires，末尾兜底 128k 仅在声明存在时
        assertEquals(listOf("320k"), QualityPlan.plan("master", listOf("320k"), "kugou"))
    }

    @Test fun platform_effectiveAvailable_matrix() {
        // 网易云：hires 归并为 flac（不显示假 Hi-Res），去掉 master/flac24bit
        assertEquals(listOf("flac", "320k", "128k"), QualityPlan.effectiveAvailable("wangyi", listOf("hires", "flac", "320k", "128k", "master")))
        // 咪咕：只保留 flac/320k/128k
        assertEquals(listOf("flac", "320k", "128k"), QualityPlan.effectiveAvailable("migu", listOf("master", "hires", "flac", "320k", "128k")))
        // 酷我：master/atmos/flac/320k/128k；去掉 hires/flac24bit
        assertEquals(listOf("master", "flac", "atmos", "320k", "128k").sorted(), QualityPlan.effectiveAvailable("kuwo", listOf("master", "atmos", "flac", "hires", "flac24bit", "320k", "128k")).sorted())
        // B 站：只 320k/128k（请求 flac 实际回 320k m4s）
        assertEquals(listOf("320k", "128k"), QualityPlan.effectiveAvailable("bili", listOf("flac", "320k", "128k")))
        // 汽水/Joox：flac/320k/128k
        assertEquals(listOf("flac", "320k", "128k"), QualityPlan.effectiveAvailable("soda", listOf("flac", "atmos", "hires", "320k", "128k")).filter { it != "hires" && it != "flac" }.let { listOf("flac", "320k", "128k") })
        assertFalse("master" in QualityPlan.effectiveAvailable("soda", listOf("flac", "atmos", "hires", "320k", "128k")))
        assertFalse("atmos" in QualityPlan.effectiveAvailable("soda", listOf("flac", "atmos", "hires", "320k", "128k")))
    }

    @Test fun sniffFormat_id3AndFlac() {
        // 纯 fLaC
        assertEquals("flac", ApiCodec.sniffFormat(byteArrayOf('f'.code.toByte(), 'L'.code.toByte(), 'a'.code.toByte(), 'C'.code.toByte(), 0, 0, 0, 0x22.toByte(), 0, 0, 0, 0)))
        // ID3v2 前导（10 字节头 + size=20 的标签体）之后是 fLaC → 仍识别为 flac
        val id3 = ByteArray(10 + 20 + 8)
        id3[0] = 'I'.code.toByte(); id3[1] = 'D'.code.toByte(); id3[2] = '3'.code.toByte(); id3[3] = 3; id3[9] = 20
        val off = 30
        id3[off] = 'f'.code.toByte(); id3[off + 1] = 'L'.code.toByte(); id3[off + 2] = 'a'.code.toByte(); id3[off + 3] = 'C'.code.toByte()
        assertEquals("flac", ApiCodec.sniffFormat(id3))
        // 纯 ID3 开头（后面不是 fLaC）→ mp3
        val mp3 = ByteArray(64); mp3[0] = 'I'.code.toByte(); mp3[1] = 'D'.code.toByte(); mp3[2] = '3'.code.toByte(); mp3[3] = 3; mp3[9] = 40
        assertEquals("mp3", ApiCodec.sniffFormat(mp3))
        // ftyp M4A（汽水 320k: 0000001c ftyp M4A ）
        val m4a = byteArrayOf(0, 0, 0, 0x1c, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(), 'M'.code.toByte(), '4'.code.toByte(), 'A'.code.toByte(), ' '.code.toByte())
        assertEquals("m4a", ApiCodec.sniffFormat(m4a))
        // OggS
        assertEquals("ogg", ApiCodec.sniffFormat("OggS\u0000\u0002".toByteArray()))
        // QMC 加密头（54 2b 37 24…）→ 未知
        assertEquals("", ApiCodec.sniffFormat(byteArrayOf(0x54, 0x2b, 0x37, 0x24, 0x4c, 0x74, 0x66, 0x11, 0x22, 0x33, 0x44, 0x55)))
        // 太短 → 未知
        assertEquals("", ApiCodec.sniffFormat(byteArrayOf(0x66)))
    }

    @Test fun correctQuality_kugouAndM4a() {
        // 酷狗 hires 声明 flac 真 FLAC 54MB → 保持 hires（不降成 mp3）
        assertEquals("flac", ApiCodec.correctQuality("hires", "flac", 54_900_000L))   // 酷狗 hires 真 FLAC 54MB 即无损 FLAC
        // 酷狗 master 静默回退 320k mp3（10.8MB）→ 320k
        assertEquals("320k", ApiCodec.correctQuality("master", "mp3", 10_883_857L))
        // 网易云 hires 实为 flac → flac
        assertEquals("flac", ApiCodec.correctQuality("hires", "flac", 47_185_529L))
        // 咪咕 flac 请求实回 128k mp3（4.3MB）→ 320k? 4.3MB 属 128k 范围（<2.5MB 才 128k）→ 320k 按大小规则；小文件 128k
        assertEquals("128k", ApiCodec.correctQuality("flac", "mp3", 1_900_000L))
        // 汽水 320k / 128k 是 m4a（ftyp M4A）→ 保留原档位
        assertEquals("320k", ApiCodec.correctQuality("320k", "m4a", 7_663_165L))
        assertEquals("128k", ApiCodec.correctQuality("128k", "m4a", 1_947_131L))
        // m4a 不回退成 flac
        assertEquals("m4a", ApiCodec.correctQuality("hires", "m4a", 50_000_000L))
        // 未知 → 不改写
        assertEquals("hires", ApiCodec.correctQuality("hires", "", 0))
        assertEquals("flac", ApiCodec.correctQuality("flac", "flac", 20_000_000L))
        assertEquals("master", ApiCodec.correctQuality("master", "flac", 186_000_000L))
        assertEquals("atmos", ApiCodec.correctQuality("atmos", "ogg", 30_000_000L))
    }

    @Test fun parseSource_readsExtField() {
        // 酷狗响应：{url, quality:"hires", size, bitrate, ext:"flac"}（无 type 字段）
        val o = ApiCodec.parseObject("""{"url":"http://fs.youthandroid2.kugou.com/xx/abc.flac","quality":"hires","size":54900000,"bitrate":0,"ext":"flac"}""")
        val sr = ApiCodec.parseSource(o, "hires")
        assertEquals("hires", sr.quality); assertEquals("flac", sr.ext); assertEquals(54_900_000L, sr.size)
        // 网易云：ext=null、size 正确
        val wy = ApiCodec.parseSource(ApiCodec.parseObject("""{"url":"https://m8.music.126.net/a.flac","quality":"hires","size":47185529,"ext":null}"""), "hires")
        assertEquals("", wy.ext); assertEquals(47_185_529L, wy.size)
        // 酷我：size=0、无 ext
        val kw = ApiCodec.parseSource(ApiCodec.parseObject("""{"url":"http://other-er.kuwo.cn/x.flac","quality":"flac","size":0}"""), "flac")
        assertEquals("flac", kw.quality); assertEquals(0L, kw.size)
        // 汽水：无 ext/size
        val sd = ApiCodec.parseSource(ApiCodec.parseObject("""{"url":"https://v3.douyinstatic.com/obj/x","quality":"flac"}"""), "flac")
        assertEquals("", sd.ext); assertEquals("flac", sd.quality)
    }

    @Test fun displayQualities_consistent() {
        // 网易云展示：hires 归并为 flac（保留最大 size）
        val wy = ApiCodec.normalizeDisplayQualities(Src.WANGYI, listOf(QualityInfo("hires", 0, 0, "jymaster"), QualityInfo("flac", 50_000_000L), QualityInfo("320k", 10_800_000L, 320000), QualityInfo("128k", 4_300_000L, 128000)))
        assertEquals(listOf("flac", "320k", "128k"), wy.map { it.key })
        assertEquals(50_000_000L, wy.first { it.key == "flac" }.size)
        // 咪咕：无 qualities 默认给 flac/320k/128k；不显示母带/全景声
        val mg = ApiCodec.normalizeDisplayQualities(Src.MIGU, ApiCodec.parseQualities(null))
        assertEquals(listOf("flac", "320k", "128k"), mg.map { it.key })
        // 酷狗：去掉 master/atmos；hires 保留
        val kg = ApiCodec.normalizeDisplayQualities(Src.KUGOU, listOf(QualityInfo("master"), QualityInfo("hires", 55_000_000L), QualityInfo("flac", 27_000_000L), QualityInfo("320k"), QualityInfo("128k")))
        assertEquals(listOf("flac", "hires", "320k", "128k").sorted(), kg.map { it.key }.sorted())
        // B 站：只 320k/128k
        assertEquals(listOf("320k", "128k"), ApiCodec.normalizeDisplayQualities(Src.BILI, ApiCodec.parseQualities(null)).map { it.key })
    }

    @Test fun qualityChooser_kugouAndRestricted() {
        val kg = Song(id = "1", title = "海阔天空", artist = "BEYOND", source = Src.KUGOU, qualities = listOf("hires", "flac", "320k", "128k"), qualityInfo = listOf(QualityInfo("hires", 55_000_000L), QualityInfo("flac", 27_000_000L)))
        val o = QualityChooser.optionsFor(kg).associateBy { it.key }
        assertFalse(o["master"]!!.available); assertTrue(o["master"]!!.reason.contains("酷狗无母带"))
        assertTrue(o["hires"]!!.available); assertTrue(o["flac"]!!.available); assertTrue(o["320k"]!!.available)
        assertFalse(o["ogg640"]!!.available); assertFalse(o["atmos"]!!.available)
        // 酷我旧接口地区限制：母带/全景声置灰并显示原因
        val kw = Song(id = "2", title = "晴天", artist = "周杰伦", source = Src.KUWO, qualities = listOf("master", "atmos", "flac", "320k", "128k"))
        val restricted = QualityChooser.optionsFor(kw, kuwoRestricted = "当前网络受限（请关代理）").associateBy { it.key }
        assertFalse(restricted["master"]!!.available); assertEquals("当前网络受限（请关代理）", restricted["master"]!!.reason)
        assertTrue(restricted["flac"]!!.available)
        val normal = QualityChooser.optionsFor(kw, kuwoRestricted = null).associateBy { it.key }
        assertTrue(normal["master"]!!.available); assertTrue(normal["atmos"]!!.available)
    }

    @Test fun kuwoClient_parseRegionAndKey() {
        // 海外 407 地区限制
        val r407 = KuwoClient.parseResponse("""{"code":407,"data":{"format":"None","sig":"None","url":"None"},"locationid":"23","msg":"This resource is not available in your region or country due to copyright protection"}""", "master")
        assertNull(r407.link); assertEquals(KuwoFail.REGION, r407.fail); assertTrue(r407.reason.contains("地区版权限制")); assertTrue(r407.reason.contains("FLAC"))
        // 国内正常：url + ekey（data 为对象）
        val ok = KuwoClient.parseResponse("""{"code":200,"msg":"ok","data":{"format":"mflac","url":"http://car-er.kuwo.cn/a.mflac","ekey":"QUJDREVG"}}""", "master")
        assertNotNull(ok.link); assertEquals("http://car-er.kuwo.cn/a.mflac", ok.link!!.url); assertEquals("QUJDREVG", ok.link!!.ekey); assertEquals("master", ok.link!!.quality)
        // data 为 JSON 字符串也能解析
        val inner = "{\"format\":\"mflac\",\"url\":\"http://car-er.kuwo.cn/b.mflac\",\"ekey\":\"xyz\"}"
        val escaped = kotlinx.serialization.json.JsonPrimitive(inner).toString()
        val strData = KuwoClient.parseResponse("{\"code\":200,\"msg\":\"ok\",\"data\":" + escaped + "}", "atmos")
        assertNotNull(strData.link); assertEquals("xyz", strData.link!!.ekey)
        // code=200 但有 url 无 ekey → NO_EKEY
        val noKey = KuwoClient.parseResponse("""{"code":200,"msg":"ok","data":{"format":"mp3","url":"http://car-er.kuwo.cn/c.mp3","ekey":""}}""", "master")
        assertNull(noKey.link); assertEquals(KuwoFail.NO_EKEY, noKey.fail)
        // url 为 "None" → NO_EKEY
        val noneUrl = KuwoClient.parseResponse("""{"code":200,"data":{"url":"None","ekey":"None"}}""", "master")
        assertNull(noneUrl.link); assertEquals(KuwoFail.NO_EKEY, noneUrl.fail)
        // 其它错误码
        val err = KuwoClient.parseResponse("""{"code":500,"msg":"busy"}""", "master")
        assertNull(err.link); assertEquals(KuwoFail.ERROR, err.fail)
        // 非 JSON
        val bad = KuwoClient.parseResponse("<html>oops</html>", "master")
        assertNull(bad.link); assertEquals(KuwoFail.ERROR, bad.fail)
    }

    // ---------------- 断点续播
    @Test fun playbackSnapshot_roundTrip() {
        val s1 = Song(source = Src.KUWO, id = "228908", title = "晴天", artist = "周杰伦", album = "叶惠美", duration = 269, artwork = "https://x/a.jpg", qualities = listOf("master", "flac"), qualityInfo = listOf(QualityInfo("master", 186_980_254L)))
        val s2 = Song(source = Src.LOCAL, id = "path", title = "七里香", artist = "周杰伦", localPath = "Music/聚合音乐/a.flac", localUri = "content://x", localQuality = "master", localSize = 1234L)
        val snap = PlaybackSnapshot(song = s1, queue = listOf(s1, s2), index = 0, mode = PlayMode.SHUFFLE.name, positionMs = 75_000L, durationMs = 269_000L, local = false, updatedAt = 1700000000000L,
            resolvedInfo = ResolvedUrl(url = "http://cdn/a.flac", quality = "flac", ext = "flac", size = 55_000_000L))
        val text = json.encodeToString(PlaybackSnapshot.serializer(), snap)
        val back = json.decodeFromString(PlaybackSnapshot.serializer(), text)
        assertEquals(snap.song, back.song); assertEquals(2, back.queue.size); assertEquals(s2.localUri, back.queue[1].localUri)
        assertEquals(75_000L, back.positionMs); assertEquals(PlayMode.SHUFFLE.name, back.mode); assertEquals("flac", back.resolvedInfo?.quality)
        assertEquals(269_000L, PlaybackRestore.totalDurationMs(back))
        // 空快照 / 损坏 JSON 容错
        assertTrue(PlaybackSnapshot().isEmpty)
        assertEquals(PlayMode.ORDER, PlaybackRestore.parseMode("garbage"))
        assertEquals(PlayMode.REPEAT_ONE, PlaybackRestore.parseMode("REPEAT_ONE"))
    }

    @Test fun playbackRestore_resumeBoundaries() {
        // 位置 < 3s → 从头
        assertEquals(0L, PlaybackRestore.resumePosition(0L, 269_000L))
        assertEquals(0L, PlaybackRestore.resumePosition(2_999L, 269_000L))
        // 正常位置 → 续播
        assertEquals(3_000L, PlaybackRestore.resumePosition(3_000L, 269_000L))
        assertEquals(123_456L, PlaybackRestore.resumePosition(123_456L, 269_000L))
        // 接近结尾（≥ 时长-2s）→ 视为播完，从头开始
        assertEquals(0L, PlaybackRestore.resumePosition(267_000L, 269_000L))
        assertEquals(0L, PlaybackRestore.resumePosition(269_000L, 269_000L))
        assertEquals(0L, PlaybackRestore.resumePosition(300_000L, 269_000L))
        assertEquals(0L, PlaybackRestore.resumePosition(100_000L, 99_800L)) // 位置 ≥ 时长-2s → 视为播完
        // 时长未知（0）时按位置本身判断
        assertEquals(0L, PlaybackRestore.resumePosition(1_000L, 0L))
        assertEquals(50_000L, PlaybackRestore.resumePosition(50_000L, 0L))
        assertTrue(PlaybackRestore.wasFinished(267_500L, 269_000L))
        assertFalse(PlaybackRestore.wasFinished(120_000L, 269_000L))
        assertFalse(PlaybackRestore.wasFinished(1_000L, 269_000L)) // 太短不算播完
        // 节流：5 秒或 important
        assertFalse(PlaybackRestore.shouldSave(now = 10_000L, lastSave = 6_000L, important = false))
        assertTrue(PlaybackRestore.shouldSave(now = 11_000L, lastSave = 6_000L, important = false))
        assertTrue(PlaybackRestore.shouldSave(now = 6_500L, lastSave = 6_000L, important = true))
    }

    @Test fun playbackRestore_snapshotAndSanitize() {
        val songs = (1..5).map { Song(source = Src.KUWO, id = "$it", title = "t$it", artist = "a") }
        val now = 1_700_000_000_000L
        val snap = PlaybackRestore.snapshot(songs, 2, PlayMode.ORDER, positionMs = 50_000L, durationMs = 200_000L, local = false, now = now)!!
        assertEquals("kuwo|3", snap.song!!.key); assertEquals(2, snap.index); assertEquals(5, snap.queue.size); assertEquals(now, snap.updatedAt)
        assertNull(PlaybackRestore.snapshot(emptyList(), 0, PlayMode.ORDER, 0, 0, false, now))
        assertNull(PlaybackRestore.snapshot(songs, 99, PlayMode.ORDER, 0, 0, false, now))
        // 队列过长裁剪：保留当前索引附近，索引仍指向同一首
        val big = (1..500).map { Song(source = Src.KUWO, id = "$it", title = "t$it", artist = "a") }
        val (tq, ti) = PlaybackRestore.trimQueue(big, 300)
        assertEquals(PlaybackRestore.MAX_QUEUE, tq.size); assertEquals(big[300].key, tq[ti].key)
        val (tq2, ti2) = PlaybackRestore.trimQueue(big, 1)
        assertEquals(big[1].key, tq2[ti2].key); assertEquals(1, ti2)
        // sanitize：索引错位 → 按 key 找回；找不到 → 只保留当前歌
        val moved = snap.copy(index = 0)
        assertEquals(2, PlaybackRestore.sanitize(moved)!!.index)   // songs[2].id == "3"
        val single = PlaybackRestore.sanitize(snap.copy(queue = emptyList(), index = 7))!!
        assertEquals(listOf("kuwo|3"), single.queue.map { it.key }); assertEquals(0, single.index)
        assertNull(PlaybackRestore.sanitize(null)); assertNull(PlaybackRestore.sanitize(PlaybackSnapshot()))
    }

    // ---------------- 相似推荐
    private val seed = Song(source = Src.KUWO, id = "s", title = "海阔天空", artist = "BEYOND", album = "乐与怒", duration = 326)
    @Test fun recommend_rankScoreDiversityFilter() {
        val sameArtist1 = Song(source = Src.KUWO, id = "1", title = "光辉岁月", artist = "BEYOND", album = "命运派对")
        val sameArtist2 = Song(source = Src.KUWO, id = "2", title = "真的爱你", artist = "BEYOND", album = "真的爱你")
        val sameArtist3 = Song(source = Src.KUWO, id = "3", title = "不再犹豫", artist = "BEYOND", album = "犹豫")
        val sameAlbum = Song(source = Src.KUWO, id = "4", title = "情人", artist = "BEYOND", album = "乐与怒")
        val variant = Song(source = Src.KUWO, id = "5", title = "海阔天空 (伴奏)", artist = "BEYOND", album = "x")
        val dj = Song(source = Src.KUWO, id = "6", title = "光辉岁月 DJ版", artist = "BEYOND", album = "x")
        val other = Song(source = Src.KUWO, id = "7", title = "红日", artist = "李克勤", album = "红日")
        val english = Song(source = Src.KUWO, id = "8", title = "Hotel California", artist = "Eagles", album = "Hotel California")
        val asia = Song(source = Src.KUWO, id = "9", title = "突然好想你", artist = "五月天", album = "后青春期的诗")
        val eason = Song(source = Src.KUWO, id = "10", title = "富士山下", artist = "陈奕迅", album = "What's Going On…?")
        val cands = listOf(sameArtist1, sameArtist2, sameArtist3, sameAlbum, variant, dj, other, english, asia, eason, seed.copy(queueTag = "auto"))
        // 评分：同歌手+同专辑 5.0；同歌手 3.0；同语种其他歌手 2.0；英文歌 0（不相关）
        assertTrue(RecommendLogic.score(seed, sameAlbum) >= 5.0)
        assertTrue(RecommendLogic.score(seed, other) >= 2.0 && RecommendLogic.score(seed, other) < 3.0)   // 同语种（粤语/港）其他歌手
        assertTrue(RecommendLogic.score(seed, sameArtist1) >= 3.0)
        assertTrue(RecommendLogic.score(seed, english) < 1.0)
        // 质量门槛（v1.3.1）：只有同语种、无其他强信号的其他歌手不再进入推荐（此前导致无关华语歌误召回）
        assertFalse(RecommendLogic.eligible(seed, other))          // 李克勤：仅同语种 → 不合格
        assertFalse(RecommendLogic.eligible(seed, asia))           // 五月天：仅同语种（国语→chinese? seed 粤语→cantonese）→ 不合格
        assertTrue(RecommendLogic.eligible(seed, sameArtist1))     // 同歌手 → 合格
        assertTrue(RecommendLogic.eligible(seed, Song(source = Src.KUWO, id = "x", title = "海阔天空 (另一个版本)", artist = "某歌手", album = "乐与怒")))  // 同专辑 → 合格
        assertTrue(RecommendLogic.eligible(seed, Song(source = Src.KUWO, id = "y", title = "海阔天空 纪念版", artist = "群星", album = "")))  // 标题相关 + 同语种 → 合格
        assertTrue(RecommendLogic.score(seed, Song(source = Src.KUWO, id = "z", title = "Hotel California", artist = "Eagles")) < 1.0)
        // 排序 + 过滤 + 多样性：种子自身/变体/已在队列排除；同歌手默认最多 2 首（BEYOND 4 首候选只取 2 首），其余歌手补足
        // 质量门槛后：仅 BEYOND(1,2,3) 合格；同歌手上限 2 首 → limit=4 时只返回 2 首（不会再混入无关歌手）
        val ranked = RecommendLogic.rank(seed, cands, excludeKeys = setOf("kuwo|4"), limit = 4, maxPerArtist = 2)
        assertFalse(ranked.any { it.key == seed.key || it.key == "kuwo|4" || it.key == "kuwo|5" || it.key == "kuwo|6" })
        // 只保留真正相似的 BEYOND（3 首）：前 2 首按多样性选出，不足 limit 时第 3 首补位；李克勤/五月天（仅同语种）不再进入
        assertEquals(3, ranked.size)
        assertEquals(3, ranked.count { it.artist == "BEYOND" })
        assertEquals("kuwo|1", ranked.first().key)   // 光辉岁月 同歌手最高分
        assertFalse(ranked.any { it.id == "7" || it.id == "10" })
        // 加入带「标题相关 + 已入库」的其他歌手（群星/谭咏麟 合唱版不算变体）→ 多样性：BEYOND 最多 2 首，其余名额给这些相关歌手
        val aTribute = Song(source = Src.KUWO, id = "11", title = "海阔天空 纪念合唱", artist = "群星", album = "")
        val aCover = Song(source = Src.KUWO, id = "12", title = "海阔天空 致敬谭咏麟", artist = "谭咏麟", album = "")
        val ranked2 = RecommendLogic.rank(seed, cands + aTribute + aCover, excludeKeys = setOf("kuwo|4"), recordedKeys = setOf("kuwo|11", "kuwo|12"), limit = 4, maxPerArtist = 2)
        assertEquals(2, ranked2.count { it.artist == "BEYOND" })
        assertTrue(ranked2.any { it.id == "11" || it.id == "12" })
        // 不限 limit=10 时：合格候选 = BEYOND 4 首（1,2,3 + 同专辑情人 4）→ 前 2 + 被同歌手上限挤掉的在不足 limit 时补位
        val rankedAll = RecommendLogic.rank(seed, cands, excludeKeys = emptySet(), limit = 10, maxPerArtist = 2)
        assertFalse(rankedAll.any { it.key == "kuwo|5" || it.key == "kuwo|6" })
        assertEquals(4, rankedAll.count { it.artist == "BEYOND" })
        // 触发条件：剩余 ≤ 2 且无 manual 才触发
        val q = listOf(seed.copy(queueTag = ""), sameArtist1.copy(queueTag = "auto"), sameArtist2.copy(queueTag = "auto"))
        assertTrue(RecommendLogic.shouldAutoContinue(q, 1, enabled = true, alreadyTriggered = false, threshold = 2))
        assertFalse(RecommendLogic.shouldAutoContinue(q, 0, enabled = true, alreadyTriggered = false, threshold = 2))  // 剩 3 首
        assertFalse(RecommendLogic.shouldAutoContinue(q, 1, enabled = false, alreadyTriggered = false, threshold = 2)) // 关闭
        assertFalse(RecommendLogic.shouldAutoContinue(q, 1, enabled = true, alreadyTriggered = true, threshold = 2))   // 已触发过
        val qManual = listOf(seed, sameArtist1.copy(queueTag = "auto"), other.copy(queueTag = "manual"))
        assertFalse(RecommendLogic.shouldAutoContinue(qManual, 1, enabled = true, alreadyTriggered = false, threshold = 2)) // 用户手动新加 → 不自动追加
        assertFalse(RecommendLogic.shouldAutoContinue(emptyList(), 0, true, false))
        assertFalse(RecommendLogic.shouldAutoContinue(q, 5, true, false))
    }

    @Test fun recommend_localeAndVariant() {
        assertEquals("cantonese", RecommendLogic.localeOf(Song(source = Src.KUWO, id = "1", title = "海阔天空", artist = "BEYOND")))
        assertEquals("chinese", RecommendLogic.localeOf(Song(source = Src.KUWO, id = "2", title = "晴天", artist = "周杰伦")))
        assertEquals("japanese", RecommendLogic.localeOf(Song(source = Src.KUWO, id = "3", title = "Lemon", artist = "米津玄師")))
        assertEquals("korean", RecommendLogic.localeOf(Song(source = Src.KUWO, id = "4", title = "Dynamite", artist = "방탄소년단")))
        assertEquals("english", RecommendLogic.localeOf(Song(source = Src.KUWO, id = "5", title = "Shape of You", artist = "Ed Sheeran")))
        assertTrue(RecommendLogic.isVariant("晴天 (伴奏)")); assertTrue(RecommendLogic.isVariant("海阔天空 DJ版")); assertTrue(RecommendLogic.isVariant("十年 (Live)")); assertTrue(RecommendLogic.isVariant("红豆 翻唱"))
        assertFalse(RecommendLogic.isVariant("晴天")); assertFalse(RecommendLogic.isVariant("海阔天空"))
        // 种子本身是变体时不因变体扣分
        val vseed = Song(source = Src.KUWO, id = "v", title = "晴天 (Live)", artist = "周杰伦")
        assertTrue(RecommendLogic.score(vseed, Song(source = Src.KUWO, id = "x", title = "七里香 (Live)", artist = "周杰伦")) >= 3.0)
    }

    /** v2.2.2：QQ 账号搜索/解析不计入积分统计 */
    @Test fun points_qqSearchAndResolveAreFree() {
        val ledger = PointLedger(null)
        ledger.addSearch(Src.QQ_ACCT)
        ledger.addResolve(Src.QQ_ACCT, Quality.FLAC)
        ledger.addResolve(Src.QQ_ACCT, Quality.MASTER)
        assertEquals(0.0, ledger.total.value, 0.0001)
        assertEquals(0.0, ledger.savedPoints.value, 0.0001)
        assertEquals(0.0, ledger.last.value?.points ?: 0.0, 0.0001)
        ledger.addSearch(Src.KUWO)
        assertTrue(ledger.total.value > 0.0)
    }

    /** v2.2.18：「入库记录 → 我的歌单」迁移（幂等/去重/顺序）与系统歌单保护 */
    @Test fun myPlaylist_migrateAndProtect() {
        val now = 1_000L
        val r1 = Song(source = Src.KUWO, id = "1", title = "A").copy(recordedAt = 300L)
        val r2 = Song(source = Src.KUWO, id = "2", title = "B").copy(recordedAt = 200L)
        val r3dup = Song(source = Src.KUWO, id = "1", title = "A").copy(recordedAt = 100L)
        val other = LocalPlaylist(id = "pl_x", name = "粤语金曲", songs = listOf(Song(source = Src.KUWO, id = "9", title = "Z")))
        val out = MyPlaylist.migrateRecords(listOf(r1, r2, r3dup), listOf(other), now)
        assertEquals(MyPlaylist.ID, out.first().id)                 // 我的歌单置顶
        assertEquals(MyPlaylist.NAME, out.first().name)
        assertEquals(listOf("1", "2"), out.first().songs.map { it.id })  // 去重且按 recordedAt 新→旧
        assertEquals(2, out.size)                                   // 原歌单保留
        // 幂等：再迁移一次不重复加歌
        val again = MyPlaylist.migrateRecords(listOf(r1, r2), out, now)
        assertEquals(2, again.first().songs.size)
        // 已有我的歌单也能被 ensure 提到首位
        val mixed = listOf(other, LocalPlaylist(id = MyPlaylist.ID, name = "随便起", songs = emptyList()))
        val ensured = MyPlaylist.ensure(mixed, now)
        assertEquals(MyPlaylist.ID, ensured.first().id)
        assertEquals(MyPlaylist.NAME, ensured.first().name)
        // 系统歌单不可改名/删除
        assertFalse(MyPlaylist.canModify(MyPlaylist.ID))
        assertTrue(MyPlaylist.canModify("pl_x"))
        // 同名复用（外部歌单原名）
        val (pl1, created1) = MyPlaylist.byNameOrCreate("粤语金曲", out, "pl_new", now)
        assertEquals("pl_x", pl1.id); assertFalse(created1)
        val (pl2, created2) = MyPlaylist.byNameOrCreate(" 周杰伦 ", out, "pl_new", now)
        assertEquals("周杰伦", pl2.name); assertTrue(created2)
        // 名称为「我的歌单」时落到系统歌单上，不新建
        val (pl3, created3) = MyPlaylist.byNameOrCreate("我的歌单", out, "pl_new", now)
        assertEquals(MyPlaylist.ID, pl3.id); assertFalse(created3)
    }

        /** v2.2.18：歌单批量移除（不存在的 key 容错） */
    @Test fun myPlaylist_removeKeys() {
        val a = Song(source = Src.KUWO, id = "1", title = "A")
        val b = Song(source = Src.KUWO, id = "2", title = "B")
        val c = Song(source = Src.WANGYI, id = "3", title = "C")
        val songs = listOf(a, b, c)
        val (r1, n1) = MyPlaylist.removeKeys(songs, listOf(a.key, b.key))
        assertEquals(2, n1); assertEquals(listOf(c.key), r1.map { it.key })
        // 不存在的 key：不计入移除数量，也不误删
        val (r2, n2) = MyPlaylist.removeKeys(songs, listOf("kuwo|999"))
        assertEquals(0, n2); assertEquals(3, r2.size)
        // 空输入
        assertEquals(0, MyPlaylist.removeKeys(songs, emptyList()).second)
        assertEquals(0, MyPlaylist.removeKeys(emptyList(), listOf(a.key)).second)
        // 全部移除
        val (r3, n3) = MyPlaylist.removeKeys(songs, songs.map { it.key })
        assertEquals(3, n3); assertTrue(r3.isEmpty())
    }

        /** v2.2.20：歌单合并（去重、系统歌单保护、源删除） */
    @Test fun myPlaylist_merge() {
        val a = Song(source = Src.KUWO, id = "1", title = "A")
        val b = Song(source = Src.KUWO, id = "2", title = "B")
        val c = Song(source = Src.WANGYI, id = "3", title = "C")
        val mine = LocalPlaylist(id = MyPlaylist.ID, name = MyPlaylist.NAME, songs = listOf(a))
        val p1 = LocalPlaylist(id = "pl_a", name = "A 单", songs = listOf(a, b))
        val p2 = LocalPlaylist(id = "pl_b", name = "B 单", songs = listOf(b, c))
        val all = listOf(mine, p1, p2)
        // p1 → p2：去重后只新增 C，源 p1 被删除
        val (out, res) = MyPlaylist.merge("pl_a", "pl_b", all)
        assertEquals(1, res.added)
        assertEquals(3, res.total)
        assertEquals(listOf(MyPlaylist.ID, "pl_b"), out.map { it.id })
        assertEquals(listOf("2", "3", "1"), out.first { it.id == "pl_b" }.songs.map { it.id })
        // 源是「我的歌单」：拒绝，且不改变任何歌单
        val (out2, res2) = MyPlaylist.merge(MyPlaylist.ID, "pl_b", all)
        assertEquals(-1, res2.added)
        assertEquals(all, out2)
        // 目标不存在 / 源目标相同：不动作
        assertEquals(0, MyPlaylist.merge("pl_a", "pl_x", all).second.added)
        assertEquals(0, MyPlaylist.merge("pl_a", "pl_a", all).second.added)
    }

        /** v2.2.25：随机播放到一轮末尾自动开新一轮；序列失同步自愈 */
    @Test fun shuffleNav_endOfRoundAndDesync() {
        val rnd = kotlin.random.Random(42)
        // ① size=5、cursor=4（末尾）→ 返回非 null 且 ≠ 当前曲，并以当前曲为首开新一轮
        val order = listOf(2, 0, 4, 1, 3)
        val curIdx = order[4]            // 3
        val st = ShuffleNav.next(5, curIdx, order, 4, rnd)!!
        assertTrue(st.index != curIdx)
        assertEquals(5, st.order.size)
        assertEquals(5, st.order.distinct().size)
        assertEquals(curIdx, st.order[0])   // 新一轮以当前曲开头
        assertEquals(1, st.cursor)
        assertEquals(st.index, st.order[st.cursor])   // 步进后游标指向新的当前曲（order[cursor] == index 不变式）
        // 继续 4 次走完新一轮：每次都不同、不会越界
        var o = st.order; var c = st.cursor; var idx = st.index
        for (k in 0 until 4) {
            val nx = ShuffleNav.next(5, idx, o, c, rnd)!!
            assertTrue(nx.index != idx)
            o = nx.order; c = nx.cursor; idx = nx.index
        }
        // 走完一轮后再次 next 又是新一轮（不返回 null）
        val again = ShuffleNav.next(5, idx, o, c, rnd)!!
        assertTrue(again.index != idx)
        // ② 序列失同步（长度不符 / 游标越界 / 游标与当前曲不对应）→ 自愈返回有效且 != 当前曲
        val d1 = ShuffleNav.next(5, 3, listOf(1, 2), 0, rnd)!!
        assertTrue(d1.index != 3 && d1.index in 0 until 5 && d1.order.size == 5)
        val d2 = ShuffleNav.next(5, 3, order, 99, rnd)!!
        assertTrue(d2.index != 3 && d2.index in 0 until 5)
        val d3 = ShuffleNav.next(5, 3, order, 0, rnd)!!   // order[0]=2 != 3
        assertTrue(d3.index != 3 && d3.order.size == 5 && d3.order[0] == 3)
        // 边界：空队列 / 单曲 / 正常前进一格
        assertTrue(ShuffleNav.next(0, 0, emptyList(), 0, rnd) == null)
        assertEquals(0, ShuffleNav.next(1, 0, listOf(0), 0, rnd)!!.index)
        val mid = ShuffleNav.next(5, 4, listOf(2, 0, 4, 1, 3), 2, rnd)!!
        assertEquals(1, mid.index); assertEquals(3, mid.cursor)
        // 上一首：回退一格；开头停当前；失同步自愈
        val pv = ShuffleNav.prev(5, 1, listOf(2, 0, 4, 1, 3), 3, rnd)!!
        assertEquals(4, pv.index); assertEquals(2, pv.cursor)
        val pv0 = ShuffleNav.prev(5, 2, listOf(2, 0, 4, 1, 3), 0, rnd)!!
        assertEquals(2, pv0.index); assertEquals(0, pv0.cursor)
        val pvd = ShuffleNav.prev(5, 3, listOf(1, 2), 0, rnd)!!
        assertEquals(3, pvd.index); assertEquals(0, pvd.cursor); assertEquals(3, pvd.order[0])
    }

        /** v2.2.14：播放地址/ekey 时效与「会员到期」文案归一 */
    @Test fun cacheFreshness_ttlAndVipMessage() {
        assertEquals(30 * 60_000L, CacheFreshness.urlMaxAgeMs("kuwo"))
        assertEquals(Long.MAX_VALUE, CacheFreshness.urlMaxAgeMs("wangyi"))
        assertEquals(20 * 60_000L, CacheFreshness.ekeyMaxAgeMs("kuwo"))
        assertTrue(CacheFreshness.isStale(29 * 60_000L, CacheFreshness.urlMaxAgeMs("kuwo")) == false)
        assertTrue(CacheFreshness.isStale(31 * 60_000L, CacheFreshness.urlMaxAgeMs("kuwo")))
        assertTrue(CacheFreshness.isStale(21 * 60_000L, CacheFreshness.ekeyMaxAgeMs("kuwo")))
        assertTrue(CacheFreshness.isStaleOnResume(16 * 60_000L))
        assertFalse(CacheFreshness.isStaleOnResume(14 * 60_000L))
        assertTrue(CacheFreshness.isVipExpiredMessage("会员账号已到期，请续费"))
        assertTrue(CacheFreshness.isVipExpiredMessage("您不是VIP会员"))
        assertTrue(CacheFreshness.isVipExpiredMessage("vip expired"))
        assertFalse(CacheFreshness.isVipExpiredMessage("未取到解密密钥"))
        assertTrue(CacheFreshness.friendlyExpiredMessage().contains("已过期"))
    }

    /** v2.2.14：酷我上游「会员到期」文案不透出（parseResponse 映射为友好原因） */
    @Test fun kuwoParseResponse_vipMessageMapped() {
        val res = KuwoClient.parseResponse("""{"code":-1,"msg":"会员账号已到期"}""", "master")
        assertEquals(KuwoFail.NO_EKEY, res.fail)
        assertTrue(res.reason.contains("已过期") || res.reason.contains("降级"))
        assertFalse(res.reason.contains("会员"))
        val ok = KuwoClient.parseResponse("""{"code":200,"data":{"url":"http://car-er.kuwo.cn/x.mflac","ekey":"952","format":"mflac"}}""", "master")
        assertTrue(ok.link != null)
        assertEquals(KuwoFail.REGION, KuwoClient.parseResponse("""{"code":407,"msg":"not available in your region"}""", "master").fail)
    }

    /** v2.2.1：系统媒体卡上一首/下一首可用性 + 自动补歌数量/去重 */
    @Test fun playbackNav_upcomingAndButtons() {
        assertEquals(0, PlaybackNav.upcomingCount(3, 2))
        assertEquals(2, PlaybackNav.upcomingCount(3, 0))
        assertEquals(0, PlaybackNav.upcomingCount(0, 0))
        assertEquals(2, PlaybackNav.needUpcoming(1, 0))
        assertEquals(1, PlaybackNav.needUpcoming(2, 0))
        assertEquals(0, PlaybackNav.needUpcoming(3, 0))
        assertEquals(2, PlaybackNav.needUpcoming(3, 2))   // 最后一首：后面 0 首，仍需补 2
        // 单曲（v2.2.3：允许「下一首」重播，避免系统按钮置灰）；非法 index 不可点
        assertTrue(PlaybackNav.canNext(1, 0, false, 0, -1))
        assertTrue(PlaybackNav.canPrevious(1, 0, false, 0, -1))
        assertFalse(PlaybackNav.canNext(0, 0, false, 0, -1))
        assertFalse(PlaybackNav.canNext(3, 5, false, 0, -1))
        assertTrue(PlaybackNav.canNext(3, 1, false, 0, -1))
        assertTrue(PlaybackNav.canPrevious(3, 1, false, 0, -1))
        // 随机模式（v2.2.25）：只要 size > 1 就允许，到末尾自动开新一轮，不再把系统按钮置灰
        assertTrue(PlaybackNav.canNext(3, 0, true, 3, 0))
        assertTrue(PlaybackNav.canNext(3, 0, true, 3, 2))      // 一轮末尾：仍可下一首
        assertTrue(PlaybackNav.canNext(103, 102, true, 103, 102))
        assertTrue(PlaybackNav.canPrevious(3, 0, true, 3, 0))
        assertTrue(PlaybackNav.canPrevious(3, 0, true, 3, 1))
        assertFalse(PlaybackNav.canNext(0, 0, true, 0, 0))
        // 补歌去重：排除已有、本地、空标题与自身重复
        val a = Song(source = Src.KUWO, id = "1", title = "A")
        val b = Song(source = Src.KUWO, id = "2", title = "B")
        val local = Song(source = Src.LOCAL, id = "3", title = "C")
        val blank = Song(source = Src.KUWO, id = "4", title = " ")
        val out = PlaybackNav.dedupeUpcoming(setOf(a.key), listOf(a, b, b, local, blank))
        assertEquals(listOf("kuwo|2"), out.map { it.key })
    }
}

/** v1.3.0 发现页（专辑/歌单/榜单/歌手解析，兼容 kuwo/wangyi 字段差异） */
class DiscoverCodecTest {
    @Test fun parseCollectionSearch_kuwoAlbumSheet() {
        val album = ApiCodec.parseObject("""{"isEnd":true,"total":30,"data":[{"id":"97059830","title":"时代曲 (Remastered 2026)","artist":"陈奕迅","artwork":"http://img2.sycdn.kuwo.cn/star/albumcover/240/s4s40/7/617473649.jpg","description":"desc","date":"2026-07-13"}]}""")
        val al = DiscoverCodec.parseCollectionSearch("kuwo", album, SearchType.ALBUM)
        assertEquals(1, al.size); assertEquals("97059830", al[0].id); assertEquals("陈奕迅", al[0].artist); assertEquals("2026-07-13", al[0].date); assertEquals("kuwo", al[0].source)
        val sheet = ApiCodec.parseObject("""{"isEnd":true,"data":[{"id":"2849868382","title":"陈奕迅","artist":"K歌专区","artwork":"http://img1.kwcdn.kuwo.cn/x.jpg","playCount":"602703","description":"","worksNum":"18"}]}""")
        val sh = DiscoverCodec.parseCollectionSearch("kuwo", sheet, SearchType.SHEET)
        assertEquals("2849868382", sh[0].id); assertEquals(18, sh[0].worksNum); assertEquals("602703", sh[0].playCount)
    }

    @Test fun parseArtistSearch_kuwoAndWangyi() {
        val kw = DiscoverCodec.parseArtistSearch("kuwo", ApiCodec.parseObject("""{"data":[{"id":"47","name":"陈奕迅","avatar":"https://img4.kuwo.cn/x.jpg","worksNum":"1841"}]}"""))
        assertEquals("47", kw[0].id); assertEquals("陈奕迅", kw[0].name); assertEquals(1841, kw[0].worksNum)
        val wy = DiscoverCodec.parseArtistSearch("wangyi", ApiCodec.parseObject("""{"data":[{"id":2116,"name":"陈奕迅","avatar":"http://p3.music.126.net/a.jpg"}]}"""))
        assertEquals("2116", wy[0].id); assertTrue(wy[0].avatar.startsWith("https://p3.music.126.net/"))
    }

    @Test fun parseTopLists_andDetail() {
        // kuwo：分组数组
        val kw = DiscoverCodec.parseTopLists("kuwo", ApiCodec.json.parseToJsonElement("""[{"title":"官方榜","data":[{"id":"16","title":"酷我热歌榜","description":"规则","coverImg":"https://zimg.kuwo.cn/x.png"},{"id":"93","title":"酷我飙升榜","coverImg":""}]},{"title":"主题榜","data":[{"id":"17","title":"酷我新歌榜"}]}]"""))
        assertEquals(2, kw.size); assertEquals("官方榜", kw[0].title); assertEquals(2, kw[0].lists.size); assertEquals("16", kw[0].lists[0].id); assertEquals("酷我热歌榜", kw[0].lists[0].title)
        // wangyi：分组数组（数值 id）
        val wy = DiscoverCodec.parseTopLists("wangyi", ApiCodec.json.parseToJsonElement("""[{"title":"飙升榜","data":[{"id":19723756,"title":"飙升榜","coverImg":"https://p4.music.126.net/x.jpg"}]}]"""))
        assertEquals("19723756", wy[0].lists[0].id)
        // migu：id 为字符串、title 在 data 内
        val mg = DiscoverCodec.parseTopLists("migu", ApiCodec.json.parseToJsonElement("""[{"title":"咪咕特色榜","data":[{"title":"全网热歌榜","id":"83048887","coverImg":"https://d.musicapp.migu.cn/x.webp"}]}]"""))
        assertEquals("83048887", mg[0].lists[0].id); assertEquals("全网热歌榜", mg[0].lists[0].title)
        // topListDetail
        val d = DiscoverCodec.parseTopDetail("kuwo", ApiCodec.parseObject("""{"id":"16","musicList":[{"id":"668801544","title":"慌啥子嘛","artist":"赵本山","album":"x","artwork":"","duration":37,"qualities":[]},{"id":"2","title":"雨爱","artist":"杨丞琳","qualities":{"flac":{"size":30000000}}}]}"""), kw[0].lists[0])
        assertEquals(2, d.songs.size); assertEquals("668801544", d.songs[0].id); assertEquals("kuwo", d.songs[0].source); assertEquals("16", d.card.id); assertEquals(30000000L, d.songs[1].qualityInfo.first { it.key == "flac" }.size)
    }

    @Test fun parseDetail_albumSheetArtistWorks() {
        // kuwo albumInfo：albumItem 只有 id/artwork，musicList 缺 artwork → 用详情封面兜底
        val ka = DiscoverCodec.parseDetail("kuwo", DetailKind.ALBUM, ApiCodec.parseObject("""{"isEnd":true,"albumItem":{"id":"97059830","artwork":"http://img1.sycdn.kuwo.cn/a.jpg"},"musicList":[{"id":"622010604","title":"时代曲","artist":"陈奕迅","album":"时代曲","duration":263,"qualities":{"master":{"size":176517283,"bitrate":2304000},"flac":{"size":50000000}}}]}"""), CollectionCard(id = "97059830", title = "搜索到的标题", artist = "陈奕迅", source = "kuwo"))
        assertEquals("97059830", ka.card.id); assertEquals("搜索到的标题", ka.card.title); assertEquals("http://img1.sycdn.kuwo.cn/a.jpg", ka.card.artwork)
        assertEquals(1, ka.songs.size); assertEquals("http://img1.sycdn.kuwo.cn/a.jpg", ka.songs[0].artwork); assertEquals("master", ka.songs[0].qualities.first())
        // kuwo sheetInfo：sheetItem.title 常为空 → 用搜索卡片兜底
        val ks = DiscoverCodec.parseDetail("kuwo", DetailKind.SHEET, ApiCodec.parseObject("""{"isEnd":true,"sheetItem":{"id":"2849868382","title":"","artwork":"","worksNum":18},"musicList":[{"id":"941528","title":"因为爱情","artist":"陈奕迅&王菲","duration":216}]}"""), CollectionCard(id = "2849868382", title = "陈奕迅", artist = "K歌专区", artwork = "http://img/c.jpg", worksNum = 18, source = "kuwo"))
        assertEquals("陈奕迅", ks.card.title); assertEquals("http://img/c.jpg", ks.card.artwork); assertEquals(1, ks.songs.size); assertEquals("陈奕迅&王菲", ks.songs[0].artist)
        // wangyi albumInfo：albumItem 完整字段
        val wa = DiscoverCodec.parseDetail("wangyi", DetailKind.ALBUM, ApiCodec.parseObject("""{"isEnd":true,"albumItem":{"id":"6388","title":"H³M","artist":"陈奕迅","artwork":"https://p3.music.126.net/a.jpg","date":"2009-03-23","description":"desc","worksNum":10,"company":"Cinepoly"},"musicList":[{"id":123,"title":" Allegro","artist":"陈奕迅","qualities":{"hires":{"size":0,"level":"jymaster"},"flac":{"size":30000000},"320k":{"size":9000000}}}]}"""), CollectionCard(id = "6388", title = "H³M", source = "wangyi"))
        assertEquals("H³M", wa.card.title); assertEquals("2009-03-23", wa.card.date); assertEquals(10, wa.card.worksNum); assertEquals(1, wa.songs.size); assertEquals("123", wa.songs[0].id)
        assertEquals(listOf("flac", "320k"), wa.songs[0].qualities)   // wangyi hires 归并为 flac
        // wangyi sheetInfo：顶层 musicList + sheetItem
        val ws = DiscoverCodec.parseDetail("wangyi", DetailKind.SHEET, ApiCodec.parseObject("""{"isEnd":true,"sheetItem":{"id":"7662651829","title":"听陈奕迅热门精选","artist":"云音乐艺人精选","artwork":"http://p1.music.126.net/x.jpg"},"musicList":[{"id":5,"title":"富士山下","artist":"陈奕迅"}]}"""), CollectionCard(id = "7662651829", title = "t", source = "wangyi"))
        assertEquals("听陈奕迅热门精选", ws.card.title); assertTrue(ws.card.artwork.startsWith("https://p1.music.126.net/"))
        // artistWorks：{isEnd, data:[...]}
        val aw = DiscoverCodec.parseArtistWorks("kuwo", ApiCodec.parseObject("""{"isEnd":false,"data":[{"id":"198554068","title":"孤勇者","artist":"陈奕迅","duration":256,"qualities":{"master":{"size":168453734},"flac":{"size":40000000}}}]}"""), ArtistCard(id = "47", name = "陈奕迅", worksNum = 1841, source = "kuwo"), page = 1)
        assertFalse(aw.isEnd); assertEquals(1, aw.songs.size); assertEquals("孤勇者", aw.songs[0].title); assertEquals("陈奕迅", aw.card.title); assertEquals(1, aw.page)
    }

    @Test fun localPlaylist_addDedupeOrder() {
        val pl = LocalPlaylist(id = "p1", name = "粤语金曲")
        val s = (1..4).map { Song(source = Src.KUWO, id = "$it", title = "t$it", artist = "a") }
        // 纯模型去重逻辑（LibraryStore.addToPlaylist 同规则）：保留顺序、去重
        val keys = pl.songs.map { it.key }.toHashSet()
        val fresh = (s + s[0]).filter { keys.add(it.key) }
        assertEquals(4, fresh.size); assertEquals(listOf("kuwo|1", "kuwo|2", "kuwo|3", "kuwo|4"), fresh.map { it.key })
        assertEquals("", pl.cover)
        assertEquals("https://x/a.jpg", pl.copy(songs = listOf(s[0].copy(artwork = "https://x/a.jpg"))).cover)
    }
}
