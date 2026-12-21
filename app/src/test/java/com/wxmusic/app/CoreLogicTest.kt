package com.wxmusic.app

import com.wxmusic.app.core.ApiCodec
import com.wxmusic.app.core.ApiException
import com.wxmusic.app.core.LrcParser
import com.wxmusic.app.core.Quality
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
        // 无损类排序：FLAC 在 Hi-Res 之前（母带 > FLAC > 全景声 > 杜比 > Hi-Res > OGG640 > 320K …）
        assertEquals(listOf("flac", "hires", "320k", "192k", "128k"), s.qualities)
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
        assertEquals(listOf("flac", "320k", "128k"), s.qualities)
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
        assertEquals(7, Quality.CHOICES.size)
        // 万象来源降级链
        assertEquals(listOf("master", "flac", "320k", "128k"), Quality.wxOrder("master"))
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
        assertEquals("仅 QQ账号 音源提供", kw["hires"]!!.reason)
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
        // QQ 账号：母带/全景声/OGG640 实测为加密容器 → 置灰并说明「QQ 账号下加密，暂不支持」；Hi-Res/FLAC/320K/128K 可选
        val qq = Song(id = "5", title = "t", artist = "a", source = Src.QQ_ACCT, qualities = listOf("master", "atmos", "hires", "flac", "ogg640", "320k", "128k"))
        val qo = QualityChooser.optionsFor(qq).associateBy { it.key }
        assertFalse(qo["master"]!!.available); assertEquals("QQ 账号下加密，暂不支持", qo["master"]!!.reason)
        assertFalse(qo["atmos"]!!.available); assertFalse(qo["ogg640"]!!.available)
        assertTrue(qo["hires"]!!.available && qo["flac"]!!.available && qo["320k"]!!.available && qo["128k"]!!.available)
        // 未声明可用音质的 QQ 曲目：高档位按「有资源」可选，仍受加密限制
        val qq2 = Song(id = "6", title = "t", artist = "a", source = Src.QQ_ACCT, qualities = emptyList())
        val qo2 = QualityChooser.optionsFor(qq2).associateBy { it.key }
        assertFalse(qo2["master"]!!.available); assertTrue(qo2["flac"]!!.available && qo2["hires"]!!.available)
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
        assertEquals("sk-f2f32c3f150b67cdcebb144d8e39b904", UrlCodec.encode("sk-f2f32c3f150b67cdcebb144d8e39b904"))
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
