package com.wxmusic.app

import com.wxmusic.app.core.MapCipher
import com.wxmusic.app.core.QmcCipher
import com.wxmusic.app.core.QmcCrypto
import com.wxmusic.app.core.Quality
import com.wxmusic.app.core.QualityPlan
import com.wxmusic.app.core.Rc4Cipher
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.util.Base64

/** QMC（酷我 臻品母带 / 全景声 .mflac）解密与音质档位单测 */
class QmcCryptoTest {
    private fun resource(name: String): String = javaClass.classLoader!!.getResourceAsStream(name)!!.use { it.readBytes().toString(Charsets.UTF_8) }

    /**
     * 真实样本：酷我《晴天》228908 臻品母带（.mflac，186,980,254 字节）的 ekey（来自酷我 mobi.s 接口）
     * + 万象 API 返回的 .mflac 直链前 1024 字节密文（Range 0-1023）。解密后为标准的 fLaC 头：
     * 192000 Hz / 24 bit / 2ch / 269.7s —— 即真·臻品母带。
     */
    @Test fun decryptRealKuwoMasterHead() {
        val ekey = resource("qmc_ekey_master.txt").trim()
        val head = Base64.getDecoder().decode(resource("qmc_head_master.b64").trim())
        assertEquals(1024, head.size)
        assertTrue("密文不应是明文 FLAC", QmcCrypto.looksEncrypted(head))
        val cipher = QmcCrypto.cipherFromEkey(ekey)
        assertTrue("512 字节 key → RC4 分段密码", cipher is Rc4Cipher)
        val out = head.copyOf()
        cipher.decrypt(out, 0, out.size, 0)
        assertEquals("fLaC", String(out, 0, 4, Charsets.ISO_8859_1))
        assertFalse(QmcCrypto.looksEncrypted(out))
        // STREAMINFO（fLaC 之后 4 字节块头 + 34 字节）
        val si = out.copyOfRange(8, 42)
        assertEquals(4096, ((si[0].toInt() and 0xFF) shl 8) or (si[1].toInt() and 0xFF))
        val x = si.copyOfRange(10, 18).fold(0L) { a, b -> (a shl 8) or (b.toLong() and 0xFF) }
        val sr = x ushr 44
        val ch = ((x ushr 41) and 7L).toInt() + 1
        val bps = ((x ushr 36) and 0x1FL).toInt() + 1
        assertEquals(192000L, sr); assertEquals(2, ch); assertEquals(24, bps)
        // 解密结果稳定性（防止后续重构悄悄改变算法）
        val sha = MessageDigest.getInstance("SHA-256").digest(out).joinToString("") { "%02x".format(it) }
        assertEquals("5f531fd64a62f4a72d2c4b026d4d2a7a363c193a837ec202004488112a70c7b3", sha)
    }

    /** 分块（非对齐偏移）解密与整块解密结果一致：验证按偏移随机访问（流式播放 / seek 依赖此性质） */
    @Test fun chunkedDecryptEqualsWhole() {
        val ekey = resource("qmc_ekey_master.txt").trim()
        val head = Base64.getDecoder().decode(resource("qmc_head_master.b64").trim())
        val whole = head.copyOf(); QmcCrypto.cipherFromEkey(ekey).decrypt(whole, 0, whole.size, 0)
        val piece = head.copyOf(); val c = QmcCrypto.cipherFromEkey(ekey)
        // 模拟 DataSource：每次只读一小段，起始偏移各不同
        var pos = 0
        for (step in intArrayOf(7, 121, 128, 255, 1, 512)) {
            if (pos >= head.size) break
            val n = minOf(step, head.size - pos)
            c.decrypt(piece, pos, n, pos)
            pos += n
        }
        if (pos < head.size) c.decrypt(piece, pos, head.size - pos, pos)
        assertArrayEquals(whole, piece)
    }

    /** 全景声（atmos, Q0M0…）也是 QMC 加密 .mflac，用另一把 ekey 解密后同样是 fLaC */
    @Test fun decryptRealKuwoAtmosEkey() {
        val ekey = resource("qmc_ekey_atmos.txt").trim()
        // 只验 ekey 能被解析并派生出 >300 字节的 key
        val cipher = QmcCrypto.cipherFromEkey(ekey)
        assertTrue(cipher is Rc4Cipher)
        val dummy = ByteArray(16) { 0x66 } // 'f'
        val out = dummy.copyOf(); cipher.decrypt(out, 0, 16, 0)
        // 解密输出不应仍是 16 个 'f'
        assertFalse(out.all { it == 0x66.toByte() })
    }

    @Test fun cipherSelectionByKeyLength() {
        // Map cipher（key ≤ 300）与参考实现对拍：key = 'A'..'P'，偏移 0 的 16 字节掩码
        val key = ByteArray(16) { (0x41 + it).toByte() }
        val data = ByteArray(16)
        MapCipher(key).decrypt(data, 0, 16, 0)
        val expect = byteArrayOf(0x3F, 0x8A.toByte(), 0xC1.toByte(), 0x49, 0x3F, 0x49, 0xC1.toByte(), 0x8A.toByte(), 0x3F, 0x8A.toByte(), 0xC1.toByte(), 0x49, 0x3F, 0x49, 0xC1.toByte(), 0x8A.toByte())
        assertArrayEquals(expect, data)
        // 偏移超过 0x7FFF 时按 % 0x7FFF 归一：偏移 0x8000 与偏移 1 产生同一 16 字节掩码
        val d2 = ByteArray(16); MapCipher(key).decrypt(d2, 0, 16, 0x8000)
        val d1 = ByteArray(16); MapCipher(key).decrypt(d1, 0, 16, 1)
        assertArrayEquals(d1, d2)
        // RC4（key > 300）：0..254 作为 key，偏移 0 的 16 字节 keystream 与参考一致
        val k255 = ByteArray(255) { it.toByte() }
        val d3 = ByteArray(16)
        Rc4Cipher(k255).decrypt(d3, 0, 16, 0)
        assertArrayEquals(byteArrayOf(0, 50, 16, 8, 5, 3, 2, 1, 1, 1, 0, 0, 0, 0, 0, 0), d3)
    }

    /** 本版修复：音质档位（母带 / 全景声）与真实降级顺序 */
    @Test fun qualityMasterAndPlan() {
        assertTrue(Quality.isLossless("master")); assertEquals("母带", Quality.badge("master")); assertEquals("臻品母带", Quality.levelText("master"))
        // 万象来源的降级链（wxOrder）：偏好母带 master → flac → 320k → 128k；偏好全景声 atmos → flac → 320k → 128k ……
        assertEquals(listOf("master", "hires", "flac", "320k", "128k"), Quality.wxOrder("master"))
        assertEquals(listOf("atmos", "hires", "flac", "320k", "128k"), Quality.wxOrder("atmos"))
        assertEquals(listOf("flac", "320k", "128k"), Quality.wxOrder("flac"))
        assertEquals(listOf("hires", "flac", "320k", "128k"), Quality.wxOrder("hires"))
        assertEquals(listOf("flac", "320k", "128k"), Quality.wxOrder("ogg640"))
        assertEquals(listOf("320k", "128k"), Quality.wxOrder("320k"))
        assertEquals(listOf("128k"), Quality.wxOrder("128k"))
        // 可用音质过滤：只有 FLAC/320K/192K 的网易云歌，偏好母带时不请求 master（避免无意义调用）
        assertEquals(listOf("flac", "320k"), QualityPlan.plan("master", listOf("flac", "320k", "192k"), "wangyi"))
        // 酷我歌曲声明有 master：偏好母带时计划以 master 开头
        assertEquals(listOf("master", "flac", "320k", "128k"), QualityPlan.plan("master", listOf("master", "flac", "320k", "128k", "96k"), "kuwo"))
        // 偏好 FLAC 时不会尝试 master
        assertEquals(listOf("flac", "320k", "128k"), QualityPlan.plan("flac", listOf("master", "flac", "320k", "128k"), "kuwo"))
        // 偏好全景声：酷我声明有 atmos 时走 atmos 起
        assertEquals(listOf("atmos", "flac", "320k", "128k"), QualityPlan.plan("atmos", listOf("master", "atmos", "atmos_plus", "flac", "320k", "128k"), "kuwo"))
        // 咪咕即便接口声明了 master/hires（假档），也只会走 flac/320k/128k
        assertEquals(listOf("flac", "320k", "128k"), QualityPlan.plan("master", listOf("master", "hires", "flac", "320k", "128k"), "migu"))
        assertEquals(listOf("flac", "320k"), QualityPlan.plan("master", listOf("master", "hires", "flac", "320k"), "migu"))
        // 网易云声明 hires 也按 flac 处理（同源假档不单独请求，且不提供母带）
        assertEquals(listOf("flac", "320k", "128k"), QualityPlan.plan("master", listOf("hires", "flac", "320k", "128k"), "wangyi"))
    }
}
