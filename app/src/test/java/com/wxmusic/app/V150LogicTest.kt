package com.wxmusic.app

import com.wxmusic.app.core.ApiCodec
import com.wxmusic.app.core.CollectionCard
import com.wxmusic.app.core.DiscoverCodec
import com.wxmusic.app.core.Quality
import com.wxmusic.app.core.QualityChooser
import com.wxmusic.app.core.QualityPlan
import com.wxmusic.app.core.Song
import com.wxmusic.app.core.Src
import kotlinx.serialization.json.JsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
