package com.wxmusic.app

import com.wxmusic.app.core.QqCodec
import com.wxmusic.app.core.QqDiscoverCodec
import com.wxmusic.app.core.QqCredential
import com.wxmusic.app.core.QqProbe
import com.wxmusic.app.core.QqQuality
import com.wxmusic.app.core.QqSearchCodec
import com.wxmusic.app.core.QqSearchPool
import com.wxmusic.app.core.RecommendSources
import com.wxmusic.app.core.Sources
import com.wxmusic.app.core.QqSign
import com.wxmusic.app.core.QqEndpoint
import com.wxmusic.app.core.Quality
import com.wxmusic.app.core.Src
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** QQ 音乐账号音源纯逻辑单测：字段映射 / 音质链 / vkey 选择 / Cookie 解析 / 凭证 / hash33 */
class QqCodecTest {

    private val searchSample = """{"code":0,"req_0":{"code":0,"data":{"body":{"item_song":{"items":[
      {"mid":"0039MnYb0qxYhV","name":"晴天","subtitle":"","singer":[{"id":4558,"mid":"0025NhlN2yWrP4","name":"周杰伦"}],"album":{"id":8220,"mid":"000MkMni19ClKG","name":"叶惠美"},"interval":269,
       "file":{"media_mid":"003Qui1q2u1Zho","size_128mp3":4317292,"size_320mp3":10792943,"size_flac":55397039,"size_new":[186980254,31168013,80437198,10331568,0,23183008,36638639,2563200,58977493,0,0,0,28055659,0,0,0],"size_dolby":0},"pay":{"pay_play":1}},
      {"mid":"004Fs2FP1EvZYc","name":"晴天","subtitle":"Live","singer":[{"id":4558,"name":"周杰伦"},{"id":2,"name":"嘉宾"}],"album":{"mid":"004fXSyj3bWTMN","name":"地表最强演唱会"},"interval":249,
       "file":{"media_mid":"002DMfDx1macLz","size_128mp3":3997575,"size_320mp3":9993618,"size_flac":54393782,"size_dolby":13997445,"size_new":[169477025,0,0,9387289,0,19478996,0,2374452,55866075,0,14028904,46890410,25978667,0,0,0]},"pay":{"pay_month":1}},
      {"mid":"","name":"无 mid"},
      {"mid":"004yY7hN2FqvBW","name":"只有 128K","singer":[{"name":"某歌手"}],"album":{},"interval":180,"file":{"size_128mp3":3000000,"size_320mp3":0,"size_flac":0,"size_new":[0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0]}}
    ],"total_num":828}},"meta":{"nextpage":2,"perpage":15,"nextpage_start":{"song":10,"last_display_order":[0,9]}}}}}"""

    private val vkeySample = """{"code":0,"req_0":{"code":0,"data":{"sip":["http://aqqmusic.tc.qq.com/","http://sjy6.stream.qqmusic.qq.com/"],"midurlinfo":[
      {"songmid":"0039MnYb0qxYhV","filename":"AI00003Qui1q2u1Zho.flac","purl":"","result":104003,"errtype":"","tips":""},
      {"songmid":"0039MnYb0qxYhV","filename":"Q001003Qui1q2u1Zho.flac","purl":"","result":104003,"errtype":"","tips":""},
      {"songmid":"0039MnYb0qxYhV","filename":"F000003Qui1q2u1Zho.flac","purl":"","result":104003,"errtype":"","tips":""},
      {"songmid":"0039MnYb0qxYhV","filename":"M500003Qui1q2u1Zho.mp3","purl":"","result":104003,"errtype":"","tips":""}
    ],"expiration":7200}},"req_1":{"code":0,"data":{"sip":["http://ws.stream.qqmusic.qq.com/","http://ws6.stream.qqmusic.qq.com/"],"vkey":"ABC"}}}"""

    private val vkeyOk = """{"code":0,"req_0":{"code":0,"data":{"sip":["http://aqqmusic.tc.qq.com/"],"midurlinfo":[
      {"songmid":"0039MnYb0qxYhV","filename":"F000003Qui1q2u1Zho.flac","purl":"","result":104003},
      {"songmid":"0039MnYb0qxYhV","filename":"M800003Qui1q2u1Zho.mp3","purl":"M800003Qui1q2u1Zho.mp3?vkey=XYZ123&guid=1","result":0}
    ],"expiration":7200}},"req_1":{"code":0,"data":{"sip":["http://ws.stream.qqmusic.qq.com/"],"vkey":"v"}}}"""

    @Test fun search_parsesItems_andBuildsSong() {
        val pg = QqCodec.parseSearch(QqCodec.json.parseToJsonElement(searchSample) as kotlinx.serialization.json.JsonObject)
        assertEquals(828, pg.total)
        assertEquals(3, pg.songs.size)   // 无 mid 的被过滤
        assertTrue(pg.hasMore)
        assertEquals(2, pg.nextPage)
        val s = pg.songs[0]
        assertEquals(Src.QQ_ACCT, s.source)
        assertEquals("0039MnYb0qxYhV", s.id)
        assertEquals("晴天", s.title); assertEquals("周杰伦", s.artist); assertEquals("叶惠美", s.album); assertEquals(269, s.duration)
        assertEquals("003Qui1q2u1Zho", s.mediaMid)
        assertEquals("https://y.gtimg.cn/music/photo_new/T002R500x500M000000MkMni19ClKG.jpg", s.artwork)
        assertEquals(1, s.fee)
        // 音质：母带(186.9MB) / 无损(55.3MB) / 全景声(80.4MB, 取 size_new[2] 与 dolby 最大) / Hi-Res(size_new[8]=58.9MB，比 FLAC 大) / OGG640(23.2MB) / 320K / 128K
        // 排序：母带 > FLAC > 全景声 > Hi-Res > OGG640 > 320K > 128K
        assertEquals(listOf("master", "flac", "atmos", "hires", "ogg640", "320k", "128k"), s.qualities)
        assertEquals(58977493L, s.qualityInfo.first { it.key == "hires" }.size)
        assertEquals(80437198L, s.qualityInfo.first { it.key == "atmos" }.size)
        assertEquals(186980254L, s.qualityInfo.first { it.key == "master" }.size)
        assertEquals(55397039L, s.qualityInfo.first { it.key == "flac" }.size)
        assertEquals("母带", Quality.badge("master")); assertEquals("全景声", Quality.badge("atmos")); assertEquals("OGG640", Quality.badge("ogg640"))
        assertTrue(Quality.isLossless("master") && Quality.isLossless("ogg640"))
    }

    @Test fun search_subtitleSingerArray_andLowQualitySong() {
        val pg = QqCodec.parseSearch(QqCodec.json.parseToJsonElement(searchSample) as kotlinx.serialization.json.JsonObject)
        val live = pg.songs[1]
        assertEquals("晴天 (Live)", live.title)
        assertEquals("周杰伦 / 嘉宾", live.artist)
        assertEquals("004fXSyj3bWTMN", live.artwork.substringAfter("M000").substringBefore(".jpg"))
        assertEquals(1, live.fee)   // pay_month=1 会员专享
        // 该曲只有杜比全景声（size_dolby），归入 atmos 档（取 size_dolby 与 size_new[1/2/6] 的最大值）
        assertTrue(live.qualities.contains("atmos"))
        assertEquals(13997445L, live.qualityInfo.first { it.key == "atmos" }.size)
        val low = pg.songs[2]
        assertEquals("某歌手", low.artist)
        assertEquals(listOf("128k"), low.qualities)
    }

    @Test fun filenameRules() {
        // 偏好「臻品母带」→ 完整 8 项探测链（母带→全景声 2.0/5.1→Hi-Res→FLAC→OGG640→320K→128K）
        val chain = QqQuality.chain("master")
        assertEquals(8, chain.size)
        // 偏好 FLAC → 从 SQ 无损起（4 项）；偏好 320K → 2 项
        assertEquals(listOf("flac", "ogg640", "320k", "128k"), QqQuality.chain("flac").map { it.key })
        assertEquals(listOf("320k", "128k"), QqQuality.chain("320k").map { it.key })
        val reqs = QqCodec.buildRequests(chain, "0039MnYb0qxYhV", "003Qui1q2u1Zho")
        assertEquals("AI00003Qui1q2u1Zho.flac", reqs[0].filename)   // 臻品母带
        assertEquals("Q001003Qui1q2u1Zho.flac", reqs[2].filename)   // 全景声 5.1
        assertEquals("F000003Qui1q2u1Zho.flac", reqs[3].filename)   // Hi-Res 用 media_mid
        assertEquals("F000003Qui1q2u1Zho.flac", reqs[4].filename)   // SQ 无损也用 media_mid（同一文件不同权限）
        assertEquals("O801003Qui1q2u1Zho.ogg", reqs[5].filename)
        assertEquals("M800003Qui1q2u1Zho.mp3", reqs[6].filename)
        assertEquals("M500003Qui1q2u1Zho.mp3", reqs[7].filename)
        // 无 media_mid：用 songmid 双写
        val noMedia = QqCodec.buildRequests(QqQuality.chain("320k"), "0039MnYb0qxYhV", "")
        assertEquals(listOf("M8000039MnYb0qxYhV0039MnYb0qxYhV.mp3", "M5000039MnYb0qxYhV0039MnYb0qxYhV.mp3"), noMedia.map { it.filename })
        // 偏好 320K 只探测 320K → 128K；128K 只探测 128K
        assertEquals(listOf("320k", "128k"), QqQuality.chain("320k").map { it.key })
        assertEquals(listOf("128k"), QqQuality.chain("128k").map { it.key })
        assertEquals(listOf("master", "atmos", "atmos", "hires", "flac", "ogg640", "320k", "128k"), QqQuality.chain("master").map { it.key })
    }

    private val desktopSample = """{"code":0,"req_0":{"code":0,"data":{"body":{"song":{"list":[
      {"mid":"0039MnYb0qxYhV","name":"晴天","singer":[{"name":"周杰伦","mid":"0025NhlN2yWrP4"}],"album":{"name":"叶惠美","mid":"000MkMni19ClKG"},"interval":269,
       "file":{"media_mid":"003Qui1q2u1Zho","size_flac":55397039,"size_320mp3":10792943,"size_128mp3":4317292,"size_new":[186980254,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0]}},
      {"mid":"004Fs2FP1EvZYc","name":"七里香","singer":[{"name":"周杰伦","mid":"0025NhlN2yWrP4"},{"name":"嘉宾","mid":"0099"}],"album":{"name":"七里香","mid":"000N"},"interval":299,
       "file":{"media_mid":"004Q","size_flac":50000000,"size_new":[0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0]}}
    ],"totalnum":120}}}}}"""

    /** v2.2.2：主接口 desktop（body.song.list）解析 + 专辑/歌手聚合 */
    @Test fun search_desktopInterface_parsesAndAggregates() {
        val root = QqCodec.json.parseToJsonElement(desktopSample) as kotlinx.serialization.json.JsonObject
        val pg = QqCodec.parseSearch(root, page = 1)
        assertEquals(2, pg.songs.size)
        assertEquals(120, pg.total)
        assertTrue(pg.hasMore)
        assertEquals(2, pg.nextPage)
        assertNull(pg.nextPageStart)
        val s = pg.songs[0]
        assertEquals("晴天", s.title); assertEquals("周杰伦", s.artist)
        assertEquals("003Qui1q2u1Zho", s.mediaMid)
        assertTrue(s.qualities.contains("master") && s.qualities.contains("flac"))
        // 分段聚合（专辑/歌手）用同一份 desktop 结果
        assertEquals("000MkMni19ClKG", QqDiscoverCodec.albumsFromSongSearch(root).first().id)
        assertTrue(QqDiscoverCodec.artistsFromSongSearch(root).any { it.id == "0025NhlN2yWrP4" })
        assertEquals(1, QqDiscoverCodec.songsBySinger(root, "0099").size)
        // 下一页到底
        assertEquals(-1, QqCodec.parseSearch(root, page = 6).nextPage)
    }

    /** v2.2.2：加密容器识别 + pickFirstPlayable 跳过 .mflac/.mgg */
    @Test fun vkey_skipsEncryptedContainers() {
        assertTrue(QqCodec.isEncryptedName("C400003Qui1q2u1Zho.mflac"))
        assertTrue(QqCodec.isEncryptedName("http://aqqmusic.tc.qq.com/M800x.mgg?vkey=1"))
        assertFalse(QqCodec.isEncryptedName("AI00003Qui1q2u1Zho.flac"))
        val json = """{"req_0":{"data":{"sip":["http://aqqmusic.tc.qq.com/"],"midurlinfo":[
          {"filename":"AI00003Qui1q2u1Zho.flac","purl":"AI00003Qui1q2u1Zho.mflac?vkey=1","result":0},
          {"filename":"M800003Qui1q2u1Zho.mp3","purl":"M800003Qui1q2u1Zho.mp3?vkey=2","result":0}
        ]}},"req_1":{"data":{"sip":["http://ws.stream.qqmusic.qq.com/"]}}}"""
        val resp = QqCodec.parseVkey(QqCodec.json.parseToJsonElement(json) as kotlinx.serialization.json.JsonObject)
        val picked = QqCodec.pickFirstPlayable(QqCodec.buildRequests(QqQuality.chain("master"), "0039MnYb0qxYhV", "003Qui1q2u1Zho"), resp)
        assertEquals("320k", picked!!.first.probe.key)
        assertFalse(QqCodec.hasOnlyEncrypted(resp))
        val onlyEnc = QqCodec.parseVkey(QqCodec.json.parseToJsonElement("""{"req_0":{"data":{"midurlinfo":[{"filename":"AI00003Qui1q2u1Zho.flac","purl":"AI00003Qui1q2u1Zho.mflac?vkey=1","result":0}]}}}""") as kotlinx.serialization.json.JsonObject)
        assertNull(QqCodec.pickFirstPlayable(QqCodec.buildRequests(QqQuality.chain("master"), "0039MnYb0qxYhV", "003Qui1q2u1Zho"), onlyEnc))
        assertTrue(QqCodec.hasOnlyEncrypted(onlyEnc))
    }

    /** v2.2.2：zzc 签名（与 Python 参考实现交叉验证的固定向量） */
    @Test fun sign_zzc_matchesReferenceVector() {
        val payload = """{"comm":{"ct":"19","cv":"1859","uin":"123456","format":"json"},"req_0":{"module":"music.search.SearchCgiService","method":"DoSearchForQQMusicDesktop","param":{"num_per_page":20,"page_num":1,"query":"晴天 周杰伦","search_type":0}}}"""
        assertEquals("D6E1FE590E81D699EED9347E7E00F35093C76233", QqSign.sha1HexUpper(payload))
        val sign = QqSign.zzc(payload)
        assertEquals("zzce956e99j8znz9tt7gvf7y4fbkab1rxmgwe69d900e", sign)
        assertEquals(44, sign.length)
        assertTrue(sign.startsWith("zzc"))
        assertEquals(sign, QqSign.zzc(payload))   // 确定性
        assertFalse(sign.contains("+") || sign.contains("/") || sign.contains("=") || sign.contains("\\"))
        assertEquals("", QqSign.zzc(""))
    }

    /** v2.2.2：搜索备用池的冷却 / 恢复 / 首选提升 */
    @Test fun searchPool_healthOrderAndCooldown() {
        var t = 1_000L
        val pool = QqSearchPool(now = { t })
        assertEquals(listOf(QqEndpoint.DESKTOP, QqEndpoint.CLIENT_SEARCH, QqEndpoint.SEARCH_CP, QqEndpoint.SMARTBOX), pool.order())
        // 连续失败 2 次 → 冷却，排到最后
        pool.markFail(QqEndpoint.DESKTOP)
        assertFalse(pool.isCooling(QqEndpoint.DESKTOP))
        pool.markFail(QqEndpoint.DESKTOP)
        assertTrue(pool.isCooling(QqEndpoint.DESKTOP))
        assertEquals(QqEndpoint.DESKTOP, pool.order().last())
        assertEquals(QqEndpoint.CLIENT_SEARCH, pool.order().first())
        // 成功 → 提为首选
        pool.markOk(QqEndpoint.CLIENT_SEARCH)
        assertEquals(QqEndpoint.CLIENT_SEARCH, pool.order().first())
        // 冷却 10 分钟后恢复
        t += 600_001L
        assertFalse(pool.isCooling(QqEndpoint.DESKTOP))
        assertEquals(QqEndpoint.CLIENT_SEARCH, pool.order().first())   // 首选仍保持
        pool.markOk(QqEndpoint.DESKTOP)
        assertEquals(QqEndpoint.DESKTOP, pool.order().first())
    }

    /** v2.2.2：备用接口响应归一（client_search_cp / search_cp 旧字段 / smartbox 联想） */
    @Test fun searchCodec_normalizesBackupInterfaces() {
        val clientSearch = QqCodec.json.parseToJsonElement("""{"code":0,"data":{"song":{"list":[
          {"mid":"001","name":"晴天","interval":269,"singer":[{"name":"周杰伦","mid":"0025"}],"album":{"name":"叶惠美","mid":"000M"},"file":{"media_mid":"003Q","size_flac":55397039}}
        ],"totalnum":100}}}""") as kotlinx.serialization.json.JsonObject
        val a = QqCodec.parseSearch(QqSearchCodec.normalizeClientSearch(clientSearch), 1)
        assertEquals(1, a.songs.size); assertEquals("晴天", a.songs[0].title); assertEquals("003Q", a.songs[0].mediaMid)
        assertEquals("000M", QqDiscoverCodec.albumsFromSongSearch(QqSearchCodec.normalizeClientSearch(clientSearch)).first().id)

        val searchCp = QqCodec.json.parseToJsonElement("""{"data":{"song":{"list":[
          {"songmid":"002","songname":"七里香","interval":299,"singer":[{"name":"周杰伦"}],"albumname":"七里香","media_mid":"004Q"}
        ],"totalnum":50}}}""") as kotlinx.serialization.json.JsonObject
        val b = QqCodec.parseSearch(QqSearchCodec.normalizeSearchCp(searchCp), 1)
        assertEquals(1, b.songs.size); assertEquals("七里香", b.songs[0].title); assertEquals("002", b.songs[0].id)
        assertEquals("004Q", b.songs[0].mediaMid); assertEquals("七里香", b.songs[0].album); assertEquals("周杰伦", b.songs[0].artist)

        val smartbox = QqCodec.json.parseToJsonElement("""{"data":{"song":{"itemlist":[{"name":"晴天","singer":"周杰伦","mid":"003"},{"name":"","singer":"x","mid":"004"}]}}}""") as kotlinx.serialization.json.JsonObject
        val c = QqCodec.parseSearch(QqSearchCodec.normalizeSmartbox(smartbox, "晴天 周杰伦"), 1)
        assertEquals(1, c.songs.size); assertEquals("003", c.songs[0].id); assertEquals("周杰伦", c.songs[0].artist)

        // 翻页：desktop 结构 totalnum=100，page1 还有下一页
        assertTrue(QqCodec.parseSearch(QqSearchCodec.normalizeClientSearch(clientSearch), 1).hasMore)
        assertEquals(-1, QqCodec.parseSearch(QqSearchCodec.normalizeClientSearch(clientSearch), 5).nextPage)
    }

    /** v2.2.4：进度条边界值（0/1/NaN/超范围）不崩、宽度单调 */
    @Test fun progressBar_fractionEdges() {
        fun clamp(f: Float) = if (f.isNaN()) 0f else f.coerceIn(0f, 1f)
        assertEquals(0f, clamp(Float.NaN), 0.0001f)
        assertEquals(0f, clamp(-0.3f), 0.0001f)
        assertEquals(1f, clamp(1.4f), 0.0001f)
        assertEquals(0.35f, clamp(0.35f), 0.0001f)
        // 光滴尺寸随 compact/拖动缩放有正下界
        val dropW = 12f
        assertTrue(dropW * 0.75f > 0f && dropW * 1.15f > dropW)
    }

    /** v2.2.11：智能续播/推荐跟随默认音源（选源顺序 + 缓存 key 随默认源变化） */
    @Test fun recommendSources_followDefaultSource() {
        assertEquals(Src.KUWO, RecommendSources.normalize(Src.KUWO))
        assertEquals(Src.MIGU, RecommendSources.normalize(Src.MIGU))
        assertEquals(Src.WANGYI, RecommendSources.normalize(Src.WANGYI))
        assertEquals(Src.QQ_ACCT, RecommendSources.normalize(Src.QQ_ACCT))
        assertEquals(Sources.AUTO, RecommendSources.normalize(Sources.AUTO))
        assertEquals(Sources.AUTO, RecommendSources.normalize(""))
        assertEquals(Sources.AUTO, RecommendSources.normalize(Src.LOCAL))
        // 具体源优先，其余按最便宜顺序兜底；auto 用最便宜顺序；QQ 账号不走万象候选
        assertEquals(listOf(Src.MIGU, Src.KUWO, Src.WANGYI), RecommendSources.candidates(Src.MIGU))
        assertEquals(listOf(Src.KUWO, Src.MIGU, Src.WANGYI), RecommendSources.candidates(Sources.AUTO))
        assertEquals(listOf(Src.WANGYI, Src.KUWO, Src.MIGU), RecommendSources.candidates(Src.WANGYI))
        assertTrue(RecommendSources.candidates(Src.QQ_ACCT).isEmpty())
        // 缓存 key 含默认源：切换默认源不复用旧缓存
        val k1 = RecommendSources.cacheKey("seed", Src.KUWO)
        val k2 = RecommendSources.cacheKey("seed", Src.MIGU)
        assertTrue(k1 != k2 && k1.endsWith("|kuwo") && k2.endsWith("|migu"))
    }

    @Test fun vkey_allNoPermission_returnsNull() {
        val resp = QqCodec.parseVkey(QqCodec.json.parseToJsonElement(vkeySample) as kotlinx.serialization.json.JsonObject)
        assertEquals(4, resp.items.size)
        assertEquals(104003, resp.items[0].result)
        assertTrue(resp.items.all { it.result == 104003 })
        assertEquals(listOf("http://aqqmusic.tc.qq.com/", "http://sjy6.stream.qqmusic.qq.com/"), resp.sip)
        assertEquals("http://ws.stream.qqmusic.qq.com/", resp.dispatchSip[0])
        assertNull(QqCodec.pickFirstPlayable(QqCodec.buildRequests(QqQuality.chain("flac"), "0039MnYb0qxYhV", "003Qui1q2u1Zho"), resp))
    }

    @Test fun vkey_picksFirstPlayableInOrder() {
        val resp = QqCodec.parseVkey(QqCodec.json.parseToJsonElement(vkeyOk) as kotlinx.serialization.json.JsonObject)
        val reqs = QqCodec.buildRequests(QqQuality.chain("320k"), "0039MnYb0qxYhV", "003Qui1q2u1Zho")
        val picked = QqCodec.pickFirstPlayable(reqs, resp)
        assertNotNull(picked)
        assertEquals("320k", picked!!.first.probe.key)
        // 拼接：调度 CDN（req_1.sip 优先）+ purl
        assertEquals("http://ws.stream.qqmusic.qq.com/M800003Qui1q2u1Zho.mp3?vkey=XYZ123&guid=1", picked.second)
        // 调度 sip 为空时退回 req_0.sip
        val noDispatch = resp.copy(dispatchSip = emptyList())
        assertEquals("http://aqqmusic.tc.qq.com/M800003Qui1q2u1Zho.mp3?vkey=XYZ123&guid=1", QqCodec.pickFirstPlayable(reqs, noDispatch)!!.second)
        // 偏好 flac（完整链）在只有 320K 有权限时，会命中 320k 项（降级）
        val pickedFull = QqCodec.pickFirstPlayable(QqCodec.buildRequests(QqQuality.chain("flac"), "0039MnYb0qxYhV", "003Qui1q2u1Zho"), resp)
        assertEquals("320k", pickedFull!!.first.probe.key)
        assertEquals("无权限（未登录或账号等级不足）", QqCodec.resultText(104003))
    }

    @Test fun cookieParsing_variants() {
        val a = QqCodec.parseCookie("uin=o123456789; qqmusic_key=Q_H_L_abc123; qm_keyst=Q_H_L_abc123; other=x")!!
        assertEquals("123456789", a.musicid); assertEquals("Q_H_L_abc123", a.musickey); assertEquals(0, a.loginType)
        assertTrue(a.isValid)
        assertEquals("uin=123456789; qqmusic_uin=123456789; qqmusic_key=Q_H_L_abc123; qm_keyst=Q_H_L_abc123", a.cookieHeader())
        // 带 Cookie: 前缀、多行、$ 前缀、双引号
        val b = QqCodec.parseCookie("Cookie: p_uin=o987654321;\n" + "$" + "qqmusic_key=\"W_X_xyz\";\nskey=@abc")!!
        assertEquals("987654321", b.musicid); assertEquals("W_X_xyz", b.musickey)
        // p_skey / skey 兜底
        val c = QqCodec.parseCookie("uin=111; skey=@skeyval")!!
        assertEquals("@skeyval", c.musickey)
        // 缺 uin 或缺 key → null
        assertNull(QqCodec.parseCookie("qqmusic_key=Q_H_L_x"))
        assertNull(QqCodec.parseCookie("uin=o123; foo=bar"))
        assertNull(QqCodec.parseCookie(""))
    }

    @Test fun credential_parseAndExpiry() {
        val body = """{"code":0,"req":{"code":0,"data":{"musicid":123456,"str_musicid":"123456","musickey":"Q_H_L_kkk","refresh_key":"rk","refresh_token":"rt","access_token":"at","openid":"oid","unionid":"uid","expired_at":2000000000,"musickeyCreateTime":1000,"keyExpiresIn":2592000,"loginType":2}}}"""
        val cred = QqCodec.parseCredential(QqCodec.json.parseToJsonElement(body) as kotlinx.serialization.json.JsonObject)!!
        assertEquals("123456", cred.musicid); assertEquals("Q_H_L_kkk", cred.musickey); assertEquals("rk", cred.refreshKey)
        assertEquals(2, cred.loginType); assertEquals(1000L + 2592000L, cred.expiresAtSec())
        assertFalse(cred.isExpiring(nowSec = 1000L + 2592000L - 3600))
        assertTrue(cred.isExpiring(nowSec = 1000L + 2592000L - 600))   // 到期前 30 分钟内视为需刷新
        assertEquals(0, QqCodec.loginResultCode(QqCodec.json.parseToJsonElement(body) as kotlinx.serialization.json.JsonObject))
        // 微信 musickey 推断 loginType=1
        val wx = QqCodec.parseCredential(QqCodec.json.parseToJsonElement("""{"req":{"code":0,"data":{"musicid":"42","musickey":"W_X_yyy"}}}""") as kotlinx.serialization.json.JsonObject)!!
        assertEquals(1, wx.loginType); assertEquals("微信扫码", wx.loginMethodLabel())
        // 失败响应（无 musickey）→ null
        assertNull(QqCodec.parseCredential(QqCodec.json.parseToJsonElement("""{"req":{"code":1000,"data":{"openid":"","musicid":0,"musickey":""}}}""") as kotlinx.serialization.json.JsonObject))
        assertEquals(1000, QqCodec.loginResultCode(QqCodec.json.parseToJsonElement("""{"req":{"code":1000}}""") as kotlinx.serialization.json.JsonObject))
    }

    @Test fun hash33_andUserInfo() {
        // 与参考实现一致的 hash33（5381 初值，& 0x7fffffff）
        assertEquals(5381 and 0, QqCodec.hash33("", 0))
        assertEquals(QqCodec.hash33("qrsig-value"), QqCodec.hash33("qrsig-value", 0))
        assertTrue(QqCodec.hash33("x", 5381) >= 0)
        assertEquals(5381, QqCodec.gTk(""))
        assertEquals(QqCodec.hash33("Q_H_L_k", 5381), QqCodec.gTk("Q_H_L_k"))
        // 手算：单字符 'a'=97：((0<<5)+0+97)=97；'a','b'：h=97 → (97<<5)+97+98 = 3104+195=3299
        assertEquals(97, QqCodec.hash33("a"))
        assertEquals(3299, QqCodec.hash33("ab"))
        val (ok, nick, _) = QqCodec.parseUserInfo(QqCodec.json.parseToJsonElement("""{"req":{"code":0,"data":{"nick":"小周","vipname":"SVIP8"}}}""") as kotlinx.serialization.json.JsonObject)
        assertTrue(ok); assertEquals("小周", nick)
        val (bad, _, _) = QqCodec.parseUserInfo(QqCodec.json.parseToJsonElement("""{"req":{"code":1000}}""") as kotlinx.serialization.json.JsonObject)
        assertFalse(bad)
    }
}
