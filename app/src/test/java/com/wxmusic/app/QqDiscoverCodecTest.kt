package com.wxmusic.app

import com.wxmusic.app.core.QqDiscoverCodec
import com.wxmusic.app.core.Src
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v2.0.3：QQ 账号音源的专辑/歌单/歌手分段解析（协议样本取自真实匿名接口响应，字段裁剪） */
class QqDiscoverCodecTest {

    private fun obj(s: String): JsonObject = Json.parseToJsonElement(s) as JsonObject

    private val songJson = """
        {"mid":"m1","name":"歌一","singer":[{"id":1,"mid":"s1","name":"歌手A"}],
         "album":{"id":10,"mid":"a1","name":"专辑一"},"interval":200,"time_public":"2020-01-01",
         "file":{"media_mid":"mm1","size_new":[100,200,0,0,0,0,0,0,0,0],"size_flac":900,"size_320mp3":300,"size_128mp3":100},
         "pay":{"pay_play":0,"pay_month":0}}
    """.trimIndent()

    private val searchRoot = obj("""
        {"req_0":{"data":{"body":{"item_song":{"items":[
          $songJson,
          {"mid":"m2","name":"歌二","singer":[{"id":1,"mid":"s1","name":"歌手A"},{"id":2,"mid":"s2","name":"歌手B"}],
           "album":{"id":10,"mid":"a1","name":"专辑一"},"interval":180,"file":{},"pay":{}},
          {"mid":"m3","name":"歌三","singer":[{"id":3,"mid":"s3","name":"歌手C"}],
           "album":{"id":11,"mid":"a2","name":"专辑二"},"interval":210,"file":{},"pay":{}}
        ]}}}}}
    """.trimIndent())

    @Test fun albumsFromSongSearch_dedupeByAlbumMid() {
        val albums = QqDiscoverCodec.albumsFromSongSearch(searchRoot)
        assertEquals(listOf("a1", "a2"), albums.map { it.id })
        assertEquals("专辑一", albums[0].title)
        assertEquals("歌手A", albums[0].artist)
        assertEquals("https://y.gtimg.cn/music/photo_new/T002R500x500M000a1.jpg", albums[0].artwork)
        assertEquals("2020-01-01", albums[0].date)
        assertTrue(albums.all { it.source == Src.QQ_ACCT })
    }

    @Test fun artistsFromSongSearch_dedupeBySingerMid() {
        val artists = QqDiscoverCodec.artistsFromSongSearch(searchRoot)
        assertEquals(listOf("s1", "s2", "s3"), artists.map { it.id })
        assertEquals("歌手A", artists[0].name)
        assertEquals("https://y.gtimg.cn/music/photo_new/T001R500x500M000s1.jpg", artists[0].avatar)
        assertTrue(artists.all { it.source == Src.QQ_ACCT })
    }

    @Test fun songsBySinger_filterAndNormalize() {
        val songs = QqDiscoverCodec.songsBySinger(searchRoot, "s1")
        assertEquals(2, songs.size)
        assertEquals("歌一", songs[0].title)
        assertEquals(Src.QQ_ACCT, songs[0].source)
        assertTrue(songs[0].qualities.contains("flac"))
        assertTrue(QqDiscoverCodec.songsBySinger(searchRoot, "nope").isEmpty())
    }

    @Test fun parseSmartbox_albumsAndSingers() {
        val root = obj("""
            {"data":{"album":{"count":1,"itemlist":[{"mid":"a1","name":"专辑一","singer":"歌手A"}]},
                     "singer":{"count":1,"itemlist":[{"mid":"s1","name":"歌手A"}]}}}
        """.trimIndent())
        val (albums, singers) = QqDiscoverCodec.parseSmartbox(root)
        assertEquals(1, albums.size); assertEquals("专辑一", albums[0].title)
        assertEquals("歌手A", albums[0].artist)
        assertTrue(albums[0].artwork.endsWith("T002R500x500M000a1.jpg"))
        assertEquals(1, singers.size); assertEquals("s1", singers[0].id)
        assertTrue(singers[0].avatar.endsWith("T001R500x500M000s1.jpg"))
        // 空/畸形返回不崩溃
        val (a2, s2) = QqDiscoverCodec.parseSmartbox(obj("""{"code":0}"""))
        assertTrue(a2.isEmpty() && s2.isEmpty())
    }

    @Test fun parseAlbumDetail_metaAndSongs() {
        val root = obj("""
            {"req_0":{"data":{"totalNum":2,"songList":[{"songInfo":$songJson},
              {"songInfo":{"mid":"m2","name":"歌二","singer":[{"mid":"s1","name":"歌手A"}],"album":{"mid":"a1","name":"专辑一"},"interval":180,"file":{},"pay":{}}}]}},
             "req_1":{"data":{"basicInfo":{"albumMid":"a1","albumName":"专辑一","publishDate":"2020-01-01","desc":"专辑介绍"},
                              "singer":{"singerList":[{"name":"歌手A"}]}}}}
        """.trimIndent())
        val fallback = com.wxmusic.app.core.CollectionCard(id = "a1", title = "旧标题", source = Src.QQ_ACCT)
        val d = QqDiscoverCodec.parseAlbumDetail(root, fallback)
        assertEquals("专辑一", d.card.title)
        assertEquals("歌手A", d.card.artist)
        assertEquals("2020-01-01", d.card.date)
        assertEquals("专辑介绍", d.card.description)
        assertEquals(2, d.card.worksNum)
        assertEquals(2, d.songs.size)
        assertTrue(d.isEnd)
    }

    @Test fun parseDissSquare_playlists() {
        val root = obj("""
            {"code":0,"data":{"sum":11615,"list":[
              {"dissid":"123","dissname":"粤语金曲精选","imgurl":"http://qpic.y.qq.com/x.jpg","listennum":8580121,"creator":{"name":"小明"}},
              {"dissid":"","dissname":"缺 id 跳过","imgurl":"","listennum":0}
            ]}}
        """.trimIndent())
        val cards = QqDiscoverCodec.parseDissSquare(root)
        assertEquals(1, cards.size)
        assertEquals("123", cards[0].id)
        assertEquals("粤语金曲精选", cards[0].title)
        assertEquals("小明", cards[0].artist)
        assertTrue(cards[0].artwork.startsWith("https://"))
        assertTrue(cards[0].playCount.startsWith("858"))
        assertEquals(Src.QQ_ACCT, cards[0].source)
    }

    @Test fun parseDissInfo_metaSongsAndPaging() {
        val root = obj("""
            {"req_0":{"data":{"dirinfo":{"title":"晚安集","songnum":119,"picurl":"https://y.gtimg.cn/music/photo_new/x.jpg","desc":"助眠","creator":{"name":"小明"}},
              "songlist":[$songJson]}}}
        """.trimIndent())
        val fallback = com.wxmusic.app.core.CollectionCard(id = "123", title = "旧", source = Src.QQ_ACCT)
        val p1 = QqDiscoverCodec.parseDissInfo(root, fallback, page = 1, pageSize = 100)
        assertEquals("晚安集", p1.card.title)
        assertEquals("小明", p1.card.artist)
        assertEquals(119, p1.card.worksNum)
        assertEquals(1, p1.songs.size)
        assertFalse("还有下一页", p1.isEnd)   // 1*100 < 119
        val p2 = QqDiscoverCodec.parseDissInfo(root, fallback, page = 2, pageSize = 100)
        assertTrue(p2.isEnd)                   // 2*100 >= 119
        // 空歌单：直接 isEnd
        val empty = QqDiscoverCodec.parseDissInfo(obj("""{"req_0":{"data":{"dirinfo":{"title":"空","songnum":0},"songlist":[]}}}"""), fallback, 1, 100)
        assertTrue(empty.isEnd && empty.songs.isEmpty())
    }

    @Test fun filterDissSquare_relevance() {
        fun card(id: String, title: String, creator: String, desc: String = "") =
            com.wxmusic.app.core.CollectionCard(id = id, title = title, artist = creator, description = desc, source = Src.QQ_ACCT)
        val items = listOf(
            card("1", "粤语金曲精选", "小明", "粤语 经典 老歌"),
            card("2", "周杰伦 情歌合集", "杰迷", ""),
            card("3", "摇滚之夜", "摇滚青年", ""),
            card("4", "睡前轻音乐", "小睡眠", "")
        )
        // 相关：只保留命中项
        assertEquals(listOf("1"), QqDiscoverCodec.filterDissSquare(items, "粤语").map { it.id })
        assertEquals(listOf("2"), QqDiscoverCodec.filterDissSquare(items, "周杰伦").map { it.id })
        assertEquals(listOf("3"), QqDiscoverCodec.filterDissSquare(items, "摇滚").map { it.id })
        // 不相关：空
        assertTrue(QqDiscoverCodec.filterDissSquare(items, "zzzzqq").isEmpty())
        // 多 token：摇滚（名称 +4）优先于粤语（简介 +1）
        assertEquals(listOf("3", "1"), QqDiscoverCodec.filterDissSquare(items, "摇滚 经典").map { it.id })
        // 创建者匹配（+2）
        assertEquals(listOf("4"), QqDiscoverCodec.filterDissSquare(items, "小睡眠").map { it.id })
        // 空查询：返回全部
        assertEquals(4, QqDiscoverCodec.filterDissSquare(items, "  ").size)
        // 全角/标点归一化：全角字母与标点
        assertEquals(listOf("2"), QqDiscoverCodec.filterDissSquare(items, "周杰伦！").map { it.id })
        // 完全等于 +8 > 只包含：名称为「摇滚」的排最前
        val exact = items + card("5", "摇滚", "某人")
        assertEquals("5", QqDiscoverCodec.filterDissSquare(exact, "摇滚").first().id)
        // 同 id 去重
        val dup = items + card("1", "粤语金曲精选", "小明")
        assertEquals(1, QqDiscoverCodec.filterDissSquare(dup, "粤语").size)
    }

    @Test fun mediaCachePolicy_clampAndFormat() {
        assertEquals(256, com.wxmusic.app.core.MediaCachePolicy.normalizeMb(null))
        assertEquals(256, com.wxmusic.app.core.MediaCachePolicy.normalizeMb(0))
        assertEquals(256, com.wxmusic.app.core.MediaCachePolicy.clampMb(0))
        assertEquals(64, com.wxmusic.app.core.MediaCachePolicy.clampMb(32))
        assertEquals(4096, com.wxmusic.app.core.MediaCachePolicy.clampMb(99999))
        assertEquals(512, com.wxmusic.app.core.MediaCachePolicy.clampMb(512))
        assertEquals(256L * 1024 * 1024, com.wxmusic.app.core.MediaCachePolicy.bytesOf(256))
        assertEquals("128 MB", com.wxmusic.app.core.MediaCachePolicy.label(128))
        assertEquals("1 GB", com.wxmusic.app.core.MediaCachePolicy.label(1024))
        assertEquals("2 GB", com.wxmusic.app.core.MediaCachePolicy.label(2048))
        assertTrue(com.wxmusic.app.core.MediaCachePolicy.isOption(512))
        assertFalse(com.wxmusic.app.core.MediaCachePolicy.isOption(300))
        assertEquals(256, com.wxmusic.app.core.MediaCachePolicy.mbOf(256L * 1024 * 1024))
    }

    // ---------------------------------------------------------------- v2.2.17 desktop 分段搜索（search_type 3/2/1）

    private val sheetRoot = obj("""
        {"req_0":{"code":0,"data":{"body":{"songlist":{"list":[
          {"dissid":"7021234567","dissname":"100首粤语金曲：重温港乐经典","song_count":100,
           "creator":{"name":"港乐研究所"},"imgurl":"https://p.qpic.cn/music_cover/abc/300?n=1",
           "listennum":12345678,"introduction":"经典粤语","createtime":"2019-05-01 12:00:00"},
          {"dissid":"7021234567","dissname":"重复项应被去重","song_count":1},
          {"dissid":"","dissname":"无 id 应跳过"},
          {"dissid":"7029999999","dissname":""}
        ]}}}}}
    """.trimIndent())

    @Test fun sheetsFromSearch_parsesAndDedupes() {
        val list = QqDiscoverCodec.sheetsFromSearch(sheetRoot)
        assertEquals(1, list.size)
        val c = list[0]
        assertEquals("7021234567", c.id)
        assertEquals("100首粤语金曲：重温港乐经典", c.title)
        assertEquals("港乐研究所", c.artist)
        assertEquals("https://p.qpic.cn/music_cover/abc/300", c.artwork)
        assertEquals("1234.6万", c.playCount)
        assertEquals("经典粤语", c.description)
        assertEquals(100, c.worksNum)
        assertEquals("2019-05-01", c.date)
        assertEquals(Src.QQ_ACCT, c.source)
        // 空体/缺字段容错
        assertTrue(QqDiscoverCodec.sheetsFromSearch(obj("""{"req_0":{"data":{"body":{}}}}""")).isEmpty())
        assertTrue(QqDiscoverCodec.sheetsFromSearch(obj("""{}""")).isEmpty())
    }

    private val albumRoot2 = obj("""
        {"req_0":{"code":0,"data":{"body":{"album":{"list":[
          {"albumMID":"000MkMni19ClKG","albumName":"叶惠美","singerName":"周杰伦","publicTime":"2003-07-31","song_count":11},
          {"albumMID":"000MkMni19ClKG","albumName":"重复项"},
          {"albumName":"缺 mid"},
          {"albumMID":"000OnlyMid"}
        ]}}}}}
    """.trimIndent())

    @Test fun albumsFromSearch_parsesAndDedupes() {
        val list = QqDiscoverCodec.albumsFromSearch(albumRoot2)
        assertEquals(1, list.size)
        val c = list[0]
        assertEquals("000MkMni19ClKG", c.id)
        assertEquals("叶惠美", c.title)
        assertEquals("周杰伦", c.artist)
        assertEquals("https://y.gtimg.cn/music/photo_new/T002R500x500M000000MkMni19ClKG.jpg", c.artwork)
        assertEquals("2003-07-31", c.date)
        assertEquals(11, c.worksNum)
        assertTrue(QqDiscoverCodec.albumsFromSearch(obj("""{"data":{"body":{"album":{}}}}""")).isEmpty())
        assertTrue(QqDiscoverCodec.albumsFromSearch(obj("""{"req_0":null}""")).isEmpty())
    }

    private val singerRoot = obj("""
        {"req_0":{"code":0,"data":{"body":{"singer":{"list":[
          {"singerMID":"0025NhlN2yWrP4","singerName":"周杰伦","singerPic":"https://y.gtimg.cn/x.jpg"},
          {"singerMID":"0025NhlN2yWrP4","singerName":"重复"},
          {"singerName":"缺 mid"}
        ]}}}}}
    """.trimIndent())

    @Test fun singersFromSearch_parsesAndFallbacks() {
        val list = QqDiscoverCodec.singersFromSearch(singerRoot)
        assertEquals(1, list.size)
        assertEquals("0025NhlN2yWrP4", list[0].id)
        assertEquals("周杰伦", list[0].name)
        assertEquals(Src.QQ_ACCT, list[0].source)
        // 兼容 mid/name 小写字段
        val alt = QqDiscoverCodec.singersFromSearch(obj("""{"body":{"singer":{"list":[{"mid":"m9","name":"某歌手"}]}}}"""))
        assertEquals("m9", alt.single().id)
        assertEquals("某歌手", alt.single().name)
        assertTrue(QqDiscoverCodec.singersFromSearch(obj("""{"req_0":{"data":{"body":{}}}}""")).isEmpty())
    }

        @Test fun playCountText_formats() {
        assertEquals("1.2亿", QqDiscoverCodec.playCountText(123_456_789L))
        assertEquals("8.6万", QqDiscoverCodec.playCountText(85_801L))
        assertEquals("999", QqDiscoverCodec.playCountText(999L))
        assertEquals("", QqDiscoverCodec.playCountText(0L))
    }
}
