package com.wxmusic.app

import com.wxmusic.app.core.ApiCodec
import com.wxmusic.app.core.ApiException
import com.wxmusic.app.core.QqCheckException
import com.wxmusic.app.core.QqCredential
import com.wxmusic.app.core.QqEndpoint
import com.wxmusic.app.core.QqLoginCheck
import com.wxmusic.app.core.QqQuality
import com.wxmusic.app.core.QqSearchPool
import com.wxmusic.app.core.ResolvedUrl
import com.wxmusic.app.core.Src
import com.wxmusic.app.data.ApiClient
import com.wxmusic.app.data.PointLedger
import com.wxmusic.app.data.QqClient
import com.wxmusic.app.data.SearchRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * v2.3.3 网络层单测：用纯 java.net.ServerSocket 起本地 HTTP 桩（离线可用、零额外依赖；android.jar 里没有 com.sun.net.httpserver），
 * 离线就能把 QqClient 的「签名 → 回退」「备用池 → 回退链」「异常分类」「checkLogin 三态 + QqCheckException」
 * 以及 SearchRepository.peekCachedUrl 的 TTL / 降级方向 / 过期清理 真正跑一遍网络代码路径（之前只有纯函数单测）。
 *
 * 桩只替换请求地址（QqClient.Endpoints），请求体/签名/Cookie/解析全是线上同一套代码。
 */
class V233NetworkTest {

    /**
     * 最小 HTTP/1.1 桩服务器（纯 java.net.ServerSocket，不依赖 com.sun.net.httpserver —— 单测编译类路径是 android.jar，不含 JDK 的
     * jdk.httpserver 模块）。每连接一线程，只处理一个请求后回 Connection: close；够 OkHttp 的 GET/POST 用。
     */
    private inner class StubServer {
        private val ss = java.net.ServerSocket(0, 16, java.net.InetAddress.getByName("127.0.0.1"))
        val port: Int get() = ss.localPort
        @Volatile private var running = true
        private val pool = java.util.concurrent.Executors.newCachedThreadPool()
        fun start() {
            pool.execute {
                while (running) {
                    val sock = try { ss.accept() } catch (_: Exception) { break }
                    pool.execute { handle(sock) }
                }
            }
        }
        private fun handle(sock: java.net.Socket) {
            try {
                sock.soTimeout = 5000
                val ins = sock.getInputStream().buffered()
                val out = sock.getOutputStream()
                fun readLine(): String {
                    val sb = StringBuilder()
                    while (true) {
                        val c = ins.read()
                        if (c < 0) return sb.toString()
                        if (c == '\r'.code) { ins.read(); return sb.toString() }
                        sb.append(c.toChar())
                    }
                }
                val requestLine = readLine()
                if (requestLine.isBlank()) { sock.close(); return }
                val parts = requestLine.split(" ")
                val target = parts.getOrNull(1).orEmpty()
                val qi = target.indexOf('?')
                val path = if (qi >= 0) target.substring(0, qi) else target
                val rawQuery = if (qi >= 0) target.substring(qi + 1) else ""
                val headers = HashMap<String, String>()
                while (true) {
                    val line = readLine()
                    if (line.isEmpty()) break
                    val c = line.indexOf(':')
                    if (c > 0) headers[line.substring(0, c).trim().lowercase()] = line.substring(c + 1).trim()
                }
                val cl = headers["content-length"]?.toIntOrNull() ?: 0
                val bodyBytes = ByteArray(cl)
                var off = 0
                while (off < cl) { val n = ins.read(bodyBytes, off, cl - off); if (n < 0) break; off += n }
                val body = String(bodyBytes, 0, off, Charsets.UTF_8)

                hits.getOrPut(path) { AtomicInteger() }.incrementAndGet()
                lastQuery[path] = rawQuery
                lastCookie[path] = headers["cookie"].orEmpty()
                lastBody[path] = body
                if (delayMs > 0) Thread.sleep(delayMs)
                val reply = when (path) {
                    "/cgi-bin/musicu.fcg" -> musicuReply(body)
                    "/cgi-bin/musics.fcg" -> musicsReply(body)
                    "/soso/fcgi-bin/client_search_cp" -> clientSearchReply
                    "/soso/fcgi-bin/search_cp" -> searchCpReply
                    "/splcloud/fcgi-bin/smartbox_new.fcg" -> smartboxReply
                    else -> 404 to ""
                }
                val code = reply.first
                val bytes = reply.second.toByteArray(Charsets.UTF_8)
                val reason = when (code) { 200 -> "OK"; 403 -> "Forbidden"; 404 -> "Not Found"; 500 -> "Internal Server Error"; 502 -> "Bad Gateway"; 503 -> "Service Unavailable"; else -> "Status" }
                val head = "HTTP/1.1 $code $reason\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                out.write(head.toByteArray(Charsets.US_ASCII))
                out.write(bytes)
                out.flush()
            } catch (_: Throwable) {
            } finally {
                try { sock.close() } catch (_: Throwable) {}
            }
        }
        fun stop() {
            running = false
            try { ss.close() } catch (_: Throwable) {}
            pool.shutdownNow()
        }
    }

    private lateinit var server: StubServer
    private lateinit var base: String
    private val json = Json { ignoreUnknownKeys = true }
    /** 各路径的请求计数（断言回退链真的走了哪些接口、没走哪些） */
    private val hits = java.util.concurrent.ConcurrentHashMap<String, AtomicInteger>()
    private val lastBody = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val lastCookie = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val lastQuery = java.util.concurrent.ConcurrentHashMap<String, String>()

    @Volatile private var musicuReply: (String) -> Pair<Int, String> = { 500 to "" }
    @Volatile private var musicsReply: (String) -> Pair<Int, String> = { 500 to "" }
    @Volatile private var clientSearchReply: Pair<Int, String> = 500 to ""
    @Volatile private var searchCpReply: Pair<Int, String> = 500 to ""
    @Volatile private var smartboxReply: Pair<Int, String> = 500 to ""
    @Volatile private var delayMs: Long = 0

    private fun hit(path: String) = hits[path]?.get() ?: 0

    @Before fun setUp() {
        server = StubServer()
        server.start()
        base = "http://127.0.0.1:${server.port}"
    }

    @After fun tearDown() {
        try { server.stop() } catch (_: Throwable) {}
    }

    private fun client(readTimeoutMs: Long = 5_000, writeTimeoutMs: Long = 5_000): QqClient {
        val ok = OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS).readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS).writeTimeout(writeTimeoutMs, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(false).build()
        return QqClient(ok, QqClient.Endpoints(
            musicu = "$base/cgi-bin/musicu.fcg",
            musics = "$base/cgi-bin/musics.fcg",
            clientSearch = "$base/soso/fcgi-bin/client_search_cp",
            searchCp = "$base/soso/fcgi-bin/search_cp",
            smartbox = "$base/splcloud/fcgi-bin/smartbox_new.fcg"
        ))
    }

    private val cred = QqCredential(musicid = "123456", musickey = "Q_H_L_testkey", loginType = 0)

    // ------------------------------------------------------------ fixtures

    private fun desktopSongList(mid: String, title: String) =
        """{"code":0,"req_0":{"code":0,"data":{"body":{"song":{"totalnum":1,"list":[
          {"mid":"$mid","name":"$title","interval":269,"singer":[{"name":"周杰伦","mid":"0025"}],"album":{"name":"叶惠美","mid":"000M"},"file":{"media_mid":"003Q","size_flac":55397039}}
        ]}}}}}"""

    private fun desktopOk(prefix: String = "d"): Pair<Int, String> = 200 to desktopSongList("${prefix}001", "晴天")
    private fun clientSearchOk() = """{"code":0,"data":{"song":{"totalnum":1,"list":[
        {"mid":"cs001","name":"七里香","interval":299,"singer":[{"name":"周杰伦","mid":"0025"}],"album":{"name":"七里香","mid":"000N"},"file":{"media_mid":"003R"}}
    ]}}}"""
    private fun searchCpOk() = """{"code":0,"data":{"song":{"totalnum":1,"list":[
        {"songmid":"sc001","songname":"稻香","interval":223,"singer":[{"name":"周杰伦"}],"albumname":"魔杰座","media_mid":"003S"}
    ]}}}"""
    private fun smartboxOk() = """{"code":0,"data":{"song":{"itemlist":[{"mid":"sb001","name":"简单爱","singer":"周杰伦"}]}}}"""

    // ------------------------------------------------------------ 1. 桌面搜索主通道

    @Test fun desktopSearch_signedOk_usesMusicsOnly_andCarriesCookieAndUin() {
        musicsReply = { desktopOk("d") }
        musicuReply = { desktopOk("m") }
        val root = runBlocking { client().search("晴天", 1, cred = cred) }
        assertEquals(1, hit("/cgi-bin/musics.fcg"))
        assertEquals(0, hit("/cgi-bin/musicu.fcg"))          // 签名通道成功 → 不走不带签名的回退
        assertTrue(lastQuery["/cgi-bin/musics.fcg"].orEmpty().contains("sign=zzc"))
        assertTrue(lastBody["/cgi-bin/musics.fcg"].orEmpty().contains("\"uin\":\"123456\""))
        assertTrue("cookie=${lastCookie["/cgi-bin/musics.fcg"]}", lastCookie["/cgi-bin/musics.fcg"].orEmpty().contains("qqmusic_key=Q_H_L_testkey"))
        val pg = com.wxmusic.app.core.QqCodec.parseSearch(root, 1)
        assertEquals("d001", pg.songs[0].id)
    }

    /** v2.2.2/v2.3.3：签名通道（musics.fcg）返回非 0 code → 回退不带签名的 musicu.fcg，并取回退结果 */
    @Test fun desktopSearch_signedReturnsNonZeroCode_fallsBackToMusicu() {
        musicsReply = { 200 to """{"code":-1000,"req_0":{"code":-1000}}""" }
        musicuReply = { desktopOk("m") }
        val root = runBlocking { client().search("晴天", 1, cred = cred) }
        assertEquals(1, hit("/cgi-bin/musics.fcg"))
        assertEquals(1, hit("/cgi-bin/musicu.fcg"))
        assertEquals("m001", com.wxmusic.app.core.QqCodec.parseSearch(root, 1).songs[0].id)
    }

    /** 签名通道 HTTP 503 → 回退 musicu；两次都 500 → 走备用池下一个接口 */
    @Test fun desktopSearch_bothChannelsFail_fallsThroughPoolToClientSearch() {
        musicsReply = { 503 to "unavailable" }
        musicuReply = { 502 to "bad gateway" }
        clientSearchReply = 200 to clientSearchOk()
        val c = client()
        val root = runBlocking { c.search("晴天", 1, cred = cred) }
        assertEquals(1, hit("/cgi-bin/musics.fcg"))
        assertEquals(1, hit("/cgi-bin/musicu.fcg"))
        assertEquals(1, hit("/soso/fcgi-bin/client_search_cp"))
        assertEquals(0, hit("/soso/fcgi-bin/search_cp"))
        assertEquals(0, hit("/splcloud/fcgi-bin/smartbox_new.fcg"))
        assertEquals("cs001", com.wxmusic.app.core.QqCodec.parseSearch(root, 1).songs[0].id)
        // client_search_cp 成功 → 提为首选；desktop 失败 1 次（未到 2 次冷却阈值）
        assertEquals(QqEndpoint.CLIENT_SEARCH, c.searchPool.order().first())
        assertFalse(c.searchPool.isCooling(QqEndpoint.DESKTOP))
    }

    /** 失败计数：连续 2 次失败 → 冷却 10 分钟并排到最后；首选（smartbox）仍最先尝试；全部冷却时仍按顺序作为最后手段尝试 */
    @Test fun searchPool_twoFailuresCoolDown_thenAllCooledStillTriedLast() {
        // 第 1 轮：desktop + client_search_cp + search_cp 都失败，只有 smartbox 成功
        musicsReply = { 500 to "x" }; musicuReply = { 500 to "x" }
        clientSearchReply = 500 to "x"; searchCpReply = 500 to "x"; smartboxReply = 200 to smartboxOk()
        val c = client()
        val r1 = runBlocking { c.search("晴天", 1, cred = cred) }
        assertEquals("sb001", com.wxmusic.app.core.QqCodec.parseSearch(r1, 1).songs[0].id)
        assertEquals(1, hit("/cgi-bin/musics.fcg"))
        assertEquals(1, hit("/cgi-bin/musicu.fcg"))          // 签名失败回退一次不带签名，同一轮内不重复
        assertEquals(1, hit("/soso/fcgi-bin/client_search_cp"))
        assertEquals(1, hit("/soso/fcgi-bin/search_cp"))
        assertEquals(1, hit("/splcloud/fcgi-bin/smartbox_new.fcg"))
        assertEquals(QqEndpoint.SMARTBOX, c.searchPool.order().first())
        assertFalse(c.searchPool.isCooling(QqEndpoint.DESKTOP))   // 只失败 1 次，未到阈值
        // 第 2 轮：smartbox 也失败（第 1 次）→ 回退 desktop/client/search_cp，各自累计到第 2 次失败 → 冷却；本轮无可用结果 → 抛可行动错误
        smartboxReply = 500 to "x"
        try {
            runBlocking { c.search("晴天", 1, cred = cred) }
            fail("应当抛出 ApiException")
        } catch (e: ApiException) {
            assertTrue(e.retryable)
            assertTrue(e.msg.contains("4 个接口"))
        }
        assertTrue(c.searchPool.isCooling(QqEndpoint.DESKTOP))
        assertTrue(c.searchPool.isCooling(QqEndpoint.CLIENT_SEARCH))
        assertTrue(c.searchPool.isCooling(QqEndpoint.SEARCH_CP))
        // smartbox 只失败 1 次未冷却且是首选 → 排第一；冷却中的三个排在其后
        assertEquals(listOf(QqEndpoint.SMARTBOX, QqEndpoint.DESKTOP, QqEndpoint.CLIENT_SEARCH, QqEndpoint.SEARCH_CP), c.searchPool.order())
        // 第 3 轮：smartbox 恢复 → 首选一次命中，冷却中的 desktop 不再被白打
        val before = hit("/cgi-bin/musicu.fcg")
        smartboxReply = 200 to smartboxOk()
        val r3 = runBlocking { c.search("晴天", 1, cred = cred) }
        assertEquals("sb001", com.wxmusic.app.core.QqCodec.parseSearch(r3, 1).songs[0].id)
        assertEquals(before, hit("/cgi-bin/musicu.fcg"))
        // 全部冷却时也不会整体不可用：冷却中的按默认顺序排在最后仍会被尝试
        val allCool = QqSearchPool()
        for (ep in QqEndpoint.DEFAULT_ORDER) { allCool.markFail(ep); allCool.markFail(ep) }
        assertEquals(QqEndpoint.DEFAULT_ORDER, allCool.order())
    }

    /** 空结果也记失败：desktop 返回 0 首 → 换 client_search_cp；全部失败时抛出可行动错误（含每个接口摘要） */
    @Test fun search_emptyResultsAndAllFail_throwActionableError() {
        musicsReply = { 200 to """{"code":0,"req_0":{"code":0,"data":{"body":{"song":{"totalnum":0,"list":[]}}}}}}""" }
        musicuReply = { 200 to """{"code":0,"req_0":{"code":0,"data":{"body":{"song":{"totalnum":0,"list":[]}}}}}}""" }
        clientSearchReply = 200 to """{"code":0,"data":{"song":{"list":[]}}}"""
        searchCpReply = 200 to """{"code":0,"data":{"song":{"list":[]}}}"""
        smartboxReply = 200 to """{"code":0,"data":{"song":{"itemlist":[]}}}"""
        val c = client()
        try {
            runBlocking { c.search("不存在的歌xyz", 1, cred = cred) }
            fail("应当抛出 ApiException")
        } catch (e: ApiException) {
            assertFalse(e.isAuth)
            assertTrue(e.retryable)
            assertTrue(e.msg.contains("4 个接口"))
            assertTrue(e.msg.contains("desktop"))
            assertTrue(e.msg.contains("client_search_cp"))
            assertTrue(e.msg.contains("search_cp"))
            assertTrue(e.msg.contains("smartbox"))
        }
        // 4 个接口都失败 1 次：首选未变（desktop 仍排第一，因为还没到冷却阈值）
        assertEquals(QqEndpoint.DESKTOP, c.searchPool.order().first())
    }

    /** 未登录（无凭据/凭据不完整）→ 不发任何请求，直接给出去哪登录的可行动提示 */
    @Test fun search_withoutCredential_failsFastWithoutNetwork() {
        val c = client()
        try {
            runBlocking { c.search("晴天", 1, cred = null) }
            fail("应当抛出 ApiException")
        } catch (e: ApiException) {
            assertTrue(e.isAuth)
            assertFalse(e.retryable)
            assertTrue(e.msg.contains("设置"))
        }
        assertEquals(0, hits.values.sumOf { it.get() })
        try {
            runBlocking { c.search("晴天", 1, cred = QqCredential(musicid = "123", musickey = "")) }
            fail("应当抛出 ApiException")
        } catch (e: ApiException) {
            assertTrue(e.isAuth)
        }
        assertEquals(0, hits.values.sumOf { it.get() })
    }

    /** 取消传播：协程被取消时 CancellationException 原样抛出（不被吞成 ApiException → 不记接口失败/不冷却） */
    @Test fun search_cancellationPropagates_andPoolStaysHealthy() {
        musicsReply = { Thread.sleep(400); desktopOk() }
        musicuReply = { desktopOk() }
        val c = client()
        val sc = kotlinx.coroutines.CoroutineScope(Dispatchers.IO + SupervisorJob())
        val job = sc.async { runCatching { c.search("晴天", 1, cred = cred) } }
        Thread.sleep(120)
        job.cancel()
        runBlocking { job.join() }
        assertEquals(QqEndpoint.DESKTOP, c.searchPool.order().first())
        assertFalse(c.searchPool.isCooling(QqEndpoint.DESKTOP))
        // 随后正常搜索仍能成功（池未被污染）
        musicsReply = { desktopOk() }
        val root = runBlocking { c.search("晴天", 1, cred = cred) }
        assertEquals("d001", com.wxmusic.app.core.QqCodec.parseSearch(root, 1).songs[0].id)
    }

    // ------------------------------------------------------------ 2. 异常分类（超时 / 连接失败 / HTTP 码 / 非 JSON）

    @Test fun ioErrors_timeoutConnectHttpNonJson_areTypedAndRetryable() {
        val c = client(readTimeoutMs = 250)
        // (a) 读超时 → SocketTimeoutException → 「请求超时」可重试；签名通道与回退都超时
        musicsReply = { Thread.sleep(900); desktopOk() }
        musicuReply = { Thread.sleep(900); desktopOk() }
        clientSearchReply = 500 to "x"; searchCpReply = 500 to "x"; smartboxReply = 500 to "x"
        try {
            runBlocking { c.search("慢", 1, cred = cred) }
            fail("应当抛出")
        } catch (e: ApiException) {
            assertTrue(e.retryable); assertFalse(e.isAuth)
            assertTrue("msg=${e.msg}", e.msg.contains("请求超时"))
            // 每个接口的摘要都在（超时被归为 ApiException 文案，而不是异常类名）
            assertTrue(e.msg.contains("超时"))
        }
        // (b) 端口不可达 → ConnectException → 「连接失败」
        val deadPort = java.net.ServerSocket(0).use { it.localPort }   // 立即关闭，拿到一个几乎肯定没人监听的端口
        val dead = QqClient(OkHttpClient.Builder().connectTimeout(600, TimeUnit.MILLISECONDS).readTimeout(1, TimeUnit.SECONDS).retryOnConnectionFailure(false).build(),
            QqClient.Endpoints("http://127.0.0.1:$deadPort/a", "http://127.0.0.1:$deadPort/b", "http://127.0.0.1:$deadPort/c", "http://127.0.0.1:$deadPort/d", "http://127.0.0.1:$deadPort/e"))
        try {
            runBlocking { dead.search("晴天", 1, cred = cred) }
            fail("应当抛出")
        } catch (e: ApiException) {
            assertTrue("msg=${e.msg}", e.msg.contains("连接失败") || e.msg.contains("网络异常"))
            assertTrue(e.retryable)
        }
        // (c) HTTP 4xx/5xx → 「QQ 音乐返回 HTTP xxx」，不是鉴权错误
        musicsReply = { 403 to "forbidden" }; musicuReply = { 403 to "forbidden" }
        clientSearchReply = 403 to "forbidden"; searchCpReply = 403 to "forbidden"; smartboxReply = 403 to "forbidden"
        try {
            runBlocking { client().search("晴天", 1, cred = cred) }
            fail("应当抛出")
        } catch (e: ApiException) {
            assertFalse(e.isAuth)
            assertTrue(e.msg.contains("HTTP 403"))
        }
    }

    /** 非 JSON 响应（上游返回 HTML 错误页）→ ApiException，不崩溃；后续接口仍可兜底 */
    @Test fun nonJsonResponse_isWrapped_andFallbackStillWorks() {
        musicsReply = { 200 to "<html>bad gateway</html>" }
        musicuReply = { 200 to "<html>bad gateway</html>" }
        clientSearchReply = 200 to clientSearchOk()
        val root = runBlocking { client().search("晴天", 1, cred = cred) }
        assertEquals("cs001", com.wxmusic.app.core.QqCodec.parseSearch(root, 1).songs[0].id)
    }

    // ------------------------------------------------------------ 3. checkLogin 三态 / QqCheckException

    /** 服务端明确说未登录（req.code 非 0）→ (false,"","")，不是异常 → 上层判定 INVALID → 才清凭证 */
    @Test fun checkLogin_serverRejects_returnsFalseNotException() {
        musicuReply = { 200 to """{"code":0,"req":{"code":-1000,"data":{}}}""" }
        val (ok, nick, vip) = runBlocking { client().checkLogin(cred) }
        assertFalse(ok); assertEquals("", nick); assertEquals("", vip)
        assertEquals(QqLoginCheck.Outcome.INVALID, QqLoginCheck.classify(parseOk = ok, networkFailed = false))
        assertTrue(QqLoginCheck.shouldLogout(QqLoginCheck.Outcome.INVALID))
    }

    /** 有效凭证 → (true, 昵称, VIP)，且带上了 Cookie */
    @Test fun checkLogin_valid_returnsNickAndVip() {
        musicuReply = { 200 to """{"code":0,"req":{"code":0,"data":{"nick":"阿斌","vipname":"绿钻"}}}""" }
        val (ok, nick, vip) = runBlocking { client().checkLogin(cred) }
        assertTrue(ok); assertEquals("阿斌", nick); assertEquals("绿钻", vip)
        assertTrue(lastCookie["/cgi-bin/musicu.fcg"].orEmpty().isNotBlank())
        assertEquals(QqLoginCheck.Outcome.VALID, QqLoginCheck.classify(parseOk = ok, networkFailed = false))
        assertFalse(QqLoginCheck.shouldLogout(QqLoginCheck.Outcome.VALID))
    }

    /** v2.3.2 P1：HTTP 5xx / 超时 / 非 JSON → QqCheckException（NETWORK），绝不返回 false，更不会误删凭证 */
    @Test fun checkLogin_networkAndServerErrors_throwQqCheckException() {
        // HTTP 503
        musicuReply = { 503 to "busy" }
        try { runBlocking { client().checkLogin(cred) }; fail("应抛 QqCheckException") }
        catch (e: QqCheckException) { assertTrue(e.message.orEmpty().contains("503")) }
        // 非 JSON（解析失败）
        musicuReply = { 200 to "<html>oops</html>" }
        try { runBlocking { client().checkLogin(cred) }; fail("应抛 QqCheckException") }
        catch (e: QqCheckException) { assertNotNull(e.message) }
        // 读超时
        val slow = client(readTimeoutMs = 250)
        musicuReply = { Thread.sleep(800); 200 to """{"code":0,"req":{"code":0,"data":{"nick":"x"}}}""" }
        try { runBlocking { slow.checkLogin(cred) }; fail("应抛 QqCheckException") }
        catch (e: QqCheckException) { assertTrue("msg=${e.message}", e.message.orEmpty().contains("超时")) }
        // 连接失败
        val deadPort = java.net.ServerSocket(0).use { it.localPort }
        val dead = QqClient(OkHttpClient.Builder().connectTimeout(500, TimeUnit.MILLISECONDS).readTimeout(1, TimeUnit.SECONDS).retryOnConnectionFailure(false).build(),
            QqClient.Endpoints("http://127.0.0.1:$deadPort/a", "http://127.0.0.1:$deadPort/b", "http://127.0.0.1:$deadPort/c", "http://127.0.0.1:$deadPort/d", "http://127.0.0.1:$deadPort/e"))
        try { runBlocking { dead.checkLogin(cred) }; fail("应抛 QqCheckException") }
        catch (e: QqCheckException) { assertNotNull(e.message) }
        // 以上 NETWORK 类 → 不清凭证、不标失效
        assertEquals(QqLoginCheck.Outcome.NETWORK, QqLoginCheck.classify(parseOk = false, networkFailed = true))
        assertFalse(QqLoginCheck.shouldLogout(QqLoginCheck.Outcome.NETWORK))
        assertFalse(QqLoginCheck.shouldMarkExpired(QqLoginCheck.Outcome.NETWORK))
    }

    // ------------------------------------------------------------ 4. peekCachedUrl：TTL / 过期清理 / 降级方向

    private fun repo(): SearchRepository {
        // 沙箱里系统 Temp 不可写：用工作区内的临时目录（JUnit 结束后可留，体积极小）
        val dir = File("build/tmp/v233-repo-" + System.nanoTime().toString().takeLast(6)).apply { mkdirs() }
        return SearchRepository(ApiClient("$base/"), dir, PointLedger(null), qq = null, qqAccount = null, kuwo = null)
    }

    private fun put(repo: SearchRepository, source: String, id: String, preferredKey: String, resolvedQuality: String) {
        val m = SearchRepository::class.java.getDeclaredMethod("putCachedUrl", String::class.java, ResolvedUrl::class.java)
        m.isAccessible = true
        m.invoke(repo, "$source|$id|$preferredKey", ResolvedUrl(url = "http://x/$resolvedQuality", quality = resolvedQuality))
    }

    /** 用反射改写缓存条目的「签发时间 / 过期时间」，模拟时间流逝（不改系统时钟） */
    @Suppress("UNCHECKED_CAST")
    private fun rewriteEntry(r: SearchRepository, key: String, expiry: Long, fetchedAt: Long) {
        val f = SearchRepository::class.java.getDeclaredField("urlCache"); f.isAccessible = true
        val map = f.get(r) as LinkedHashMap<Any, Any>
        val entry = map[key] ?: error("no cache entry $key")
        val cls = entry.javaClass
        val rField = cls.getDeclaredField("r"); rField.isAccessible = true
        val ctor = cls.getDeclaredConstructors().first { it.parameterCount == 3 }
        ctor.isAccessible = true
        map[key] = ctor.newInstance(rField.get(entry), expiry, fetchedAt)
    }

    @Test fun peekCachedUrl_hitWithinTtl_missAfterTtl_andCleanup() {
        val r = repo()
        put(r, Src.KUWO, "kw1", "flac", "flac")
        val hit = r.peekCachedUrl(Src.KUWO, "kw1", "flac")
        assertNotNull(hit); assertTrue(hit!!.fromCache); assertEquals("http://x/flac", hit.url)
        // 不同 id / 不同来源不串缓存
        assertNull(r.peekCachedUrl(Src.KUWO, "kw2", "flac"))
        assertNull(r.peekCachedUrl(Src.KUGOU, "kw1", "flac"))
        // 240s 命中；maxAgeMs 可放宽（酷我 30 分钟）或收紧（0 表示不按年龄淘汰，只认 expiry）
        assertNotNull(r.peekCachedUrl(Src.KUWO, "kw1", "flac", maxAgeMs = 240_000))
        assertNotNull(r.peekCachedUrl(Src.KUWO, "kw1", "flac", maxAgeMs = 0))
        // fetchedAt 拨到 241 秒前 → 超过默认 TTL（即使 expiry 还在未来）也要被淘汰并清出缓存
        rewriteEntry(r, "${Src.KUWO}|kw1|flac", System.currentTimeMillis() + 60_000, System.currentTimeMillis() - 241_000)
        assertNull(r.peekCachedUrl(Src.KUWO, "kw1", "flac", maxAgeMs = 240_000))
        assertEquals(0, r.urlCacheSize())          // 过期条目顺手被清掉
        // 放宽到 30 分钟（酷我）时同一条目又算新鲜
        put(r, Src.KUWO, "kw1", "flac", "flac")
        rewriteEntry(r, "${Src.KUWO}|kw1|flac", System.currentTimeMillis() + 30 * 60_000, System.currentTimeMillis() - 241_000)
        assertNotNull(r.peekCachedUrl(Src.KUWO, "kw1", "flac", maxAgeMs = 30 * 60_000))
        // 但 maxAgeMs = 0（只看 expiry）同样命中
        assertNotNull(r.peekCachedUrl(Src.KUWO, "kw1", "flac", maxAgeMs = 0))
    }

    @Test fun peekCachedUrl_expiredEntry_isRemovedEvenIfAgeWithinTtl() {
        val r = repo()
        put(r, Src.KUGOU, "g1", "hires", "hires")
        rewriteEntry(r, "${Src.KUGOU}|g1|hires", System.currentTimeMillis() - 1, System.currentTimeMillis())
        assertNull(r.peekCachedUrl(Src.KUGOU, "g1", "hires"))
        assertEquals(0, r.urlCacheSize())
    }

    /** 降级方向：缓存里是低档（flac）不能当成更高档请求（master）的命中；同档可命中；invalidate 后失效 */
    @Test fun peekCachedUrl_downgradeCacheNeverSatisfiesHigherRequest() {
        val r = repo()
        put(r, Src.KUGOU, "g2", "flac", "flac")
        assertNull(r.peekCachedUrl(Src.KUGOU, "g2", "master"))               // master 的降级链里有 flac，但低于请求档 → 不命中
        val ok = r.peekCachedUrl(Src.KUGOU, "g2", "flac")
        assertNotNull(ok); assertEquals("flac", ok!!.quality)
        r.invalidateUrl(Src.KUGOU, "g2")
        assertNull(r.peekCachedUrl(Src.KUGOU, "g2", "flac"))
        // 低偏好（128k）请求：按请求键查找，不会误用其它档位的缓存（不串档）
        put(r, Src.KUGOU, "g3", "320k", "320k")
        assertNull(r.peekCachedUrl(Src.KUGOU, "g3", "128k"))
        assertNotNull(r.peekCachedUrl(Src.KUGOU, "g3", "320k"))
    }

    // ------------------------------------------------------------ 5. ApiCodec.checkError：errcode 文案与标志

    private fun obj(s: String): JsonObject = json.parseToJsonElement(s) as JsonObject

    @Test fun apiCodec_checkError_errTextAndFlags() {
        // 11001/11002：缺失/错误 API Key → 鉴权错误、不可重试（不自动重试也不该被上层吞掉）
        val e1 = runCatching { ApiCodec.checkError(obj("""{"errcode":11001,"msg":"key missing"}""")) }.exceptionOrNull() as ApiException
        assertEquals(11001, e1.errcode); assertTrue(e1.isAuth); assertFalse(e1.retryable)
        assertTrue(e1.msg.contains("key missing")); assertTrue(e1.msg.contains("检查 API Key"))
        val e2 = runCatching { ApiCodec.checkError(obj("""{"errcode":11002}""")) }.exceptionOrNull() as ApiException
        assertEquals(11002, e2.errcode); assertTrue(e2.isAuth); assertFalse(e2.retryable)
        assertTrue(e2.msg.contains("API Key 无效或已过期")); assertTrue(e2.msg.contains("检查 API Key"))
        // 11006：维护中 → isMaintaining、可重试
        val e3 = runCatching { ApiCodec.checkError(obj("""{"errcode":11006}""")) }.exceptionOrNull() as ApiException
        assertEquals(11006, e3.errcode); assertTrue(e3.isMaintaining); assertTrue(e3.retryable); assertFalse(e3.isAuth)
        assertEquals("该接口维护中", ApiCodec.errText(11006))
        // 其它错误码：文案带错误码；服务端给了 msg 优先用 msg
        val e4 = runCatching { ApiCodec.checkError(obj("""{"errcode":20001}""")) }.exceptionOrNull() as ApiException
        assertEquals(20001, e4.errcode); assertFalse(e4.isAuth); assertTrue(e4.retryable)
        assertEquals("接口返回错误 20001（错误码 20001）", e4.msg)
        val e5 = runCatching { ApiCodec.checkError(obj("""{"errcode":20002,"msg":"歌曲不存在"}""")) }.exceptionOrNull() as ApiException
        assertEquals("歌曲不存在（错误码 20002）", e5.msg)
        // code=0 且无 data/url/rawLrc 但有 msg → 也按错误抛（上游“成功壳 + 失败文案”）
        val e6 = runCatching { ApiCodec.checkError(obj("""{"code":0,"msg":"无版权"}""")) }.exceptionOrNull() as ApiException
        assertEquals("无版权", e6.msg)
        // 有 data 载荷 → 即使 errcode 非 0 也不抛（部分接口在 data 里带降级信息）
        assertNotNull(ApiCodec.checkError(obj("""{"errcode":11006,"data":{"x":1}}""")))
        assertNotNull(ApiCodec.checkError(obj("""{"url":"http://a/b.mp3"}""")))
        assertNotNull(ApiCodec.checkError(obj("""{"rawLrc":"[00:00]x"}""")))
        // 名称表
        assertEquals("Key 缺失", ApiCodec.errCodeName(11001))
        assertEquals("密钥错误", ApiCodec.errCodeName(11002))
        assertEquals("接口维护中", ApiCodec.errCodeName(11006))
        assertEquals("网络/解析错误", ApiCodec.errCodeName(null))
        assertEquals("错误码 123", ApiCodec.errCodeName(123))
    }
}
