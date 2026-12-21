package com.wxmusic.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wxmusic.app.BuildConfig
import com.wxmusic.app.WxApp
import com.wxmusic.app.core.ApiException
import com.wxmusic.app.core.Quality
import com.wxmusic.app.core.SourceDef
import com.wxmusic.app.core.Sources
import com.wxmusic.app.core.Text
import com.wxmusic.app.data.ApiClient
import com.wxmusic.app.data.MediaHttpFactory
import com.wxmusic.app.data.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsPage(app: WxApp, bottomContentPadding: PaddingValues, modifier: Modifier = Modifier) {
    val s by app.settings.state.collectAsState()
    val ledger by app.ledger.total.collectAsState()
    val saved by app.ledger.savedPoints.collectAsState()
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }

    var keyInput by remember(s.apiKey) { mutableStateOf(s.apiKey) }
    var keyVisible by remember { mutableStateOf(false) }
    var verifying by remember { mutableStateOf(false) }
    var verifyResult by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var confirmClear by remember { mutableStateOf<String?>(null) }

    var mediaCacheBytes by remember { mutableStateOf(0L) }
    var coverCacheBytes by remember { mutableStateOf(0L) }
    var lyricCacheBytes by remember { mutableStateOf(0L) }
    var urlCacheCount by remember { mutableStateOf(0) }
    val cacheDir = remember { java.io.File(ctx.cacheDir, "wx_cache") }
    val coverDir = remember { java.io.File(ctx.filesDir, LibraryStore_COVER) }
    suspend fun refreshStats() {
        withContext(Dispatchers.IO) {
            mediaCacheBytes = runCatching { MediaHttpFactory.cachedBytes(cacheDir) }.getOrDefault(0L)
            coverCacheBytes = coverDir.listFiles()?.sumOf { it.length() } ?: 0L
        }
        lyricCacheBytes = app.repo.lyricCacheSize()
        urlCacheCount = app.repo.urlCacheSize()
    }
    LaunchedEffect(tick) { refreshStats() }

    LazyColumn(
        modifier = modifier.fillMaxSize().imePadding(),
        contentPadding = PaddingValues(bottom = bottomContentPadding.calculateBottomPadding() + 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item(key = "stHeader") {
            Column(Modifier.statusBarsPadding().padding(horizontal = 20.dp)) {
                Spacer(Modifier.height(14.dp))
                Eyebrow("PREFERENCES", Palette.Accent2)
                Spacer(Modifier.height(12.dp))
                Text("设置", style = MaterialTheme.typography.displayMedium, color = Palette.TextPrimary)
                Spacer(Modifier.height(6.dp))
                Text("API Key · 默认音源 · 播放/下载音质 · 缓存 · 关于", style = MaterialTheme.typography.bodyMedium, color = Palette.TextSecondary)
                Spacer(Modifier.height(6.dp))
            }
        }

        // ============ API Key ============
        item(key = "apiKey") {
            SectionCard(Modifier.padding(horizontal = 16.dp), index = "01", title = "万象数据 API Key", subtitle = "在 api.vsaa.cn → 令牌管理 获取（sk- 开头）。已预填开发测试 Key，可替换为你自己的。") {
                val shape = RoundedCornerShape(16.dp)
                val valid = keyInput.trim().startsWith("sk-") && keyInput.trim().length >= 16
                val savedOk = keyInput.trim() == s.apiKey.trim()
                Row(
                    modifier = Modifier.fillMaxWidth().clip(shape).background(Palette.BgDeep)
                        .border(1.dp, if (valid) Palette.Accent.copy(alpha = 0.55f) else Palette.Bad.copy(alpha = 0.7f), shape)
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Security, null, tint = Palette.TextTertiary, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(10.dp))
                    Box(Modifier.weight(1f)) {
                        if (keyInput.isEmpty()) Text("sk-…", color = Palette.TextTertiary, style = MaterialTheme.typography.bodyMedium)
                        BasicTextField(
                            value = keyInput,
                            onValueChange = { if (it.length <= 96 && !it.contains('\n')) { keyInput = it; verifyResult = null } },
                            singleLine = true,
                            textStyle = TextStyle(color = Palette.TextPrimary, fontSize = 14.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium),
                            cursorBrush = SolidColor(Palette.Accent),
                            visualTransformation = if (keyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    RoundIconButton(size = 30.dp, background = Color(0x12FFFFFF), onClick = { keyVisible = !keyVisible }) {
                        Icon(if (keyVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (keyVisible) "隐藏" else "显示", tint = Palette.TextSecondary, modifier = Modifier.size(16.dp))
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(if (valid) Palette.Good else Palette.Bad))
                    Spacer(Modifier.width(7.dp))
                    Text(
                        when {
                            keyInput.isBlank() -> "未填写 Key — 在线搜索与解析将不可用"
                            !valid -> "格式不正确：Key 应以 sk- 开头"
                            savedOk -> "已保存 · 格式正确 · 正在使用此 Key（共 ${keyInput.trim().length} 位）"
                            else -> "已修改，尚未保存"
                        },
                        color = if (valid) Palette.TextSecondary else Palette.Bad, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    GradientButton(text = if (savedOk) "已保存" else "保存并使用", enabled = valid && !savedOk, modifier = Modifier.weight(1f)) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        app.settings.update { it.copy(apiKey = keyInput.trim()) }
                        app.api.apiKey = keyInput.trim()
                        app.showToast("API Key 已保存")
                    }
                    GhostButton(if (verifying) "验证中…" else "验证 Key") {
                        if (!valid || verifying) return@GhostButton
                        verifying = true
                        verifyResult = null
                        scope.launch {
                            val probe = ApiClient()
                            probe.apiKey = keyInput.trim()
                            try {
                                val list = probe.search("kuwo", "晴天", 1)
                                verifyResult = true to "Key 有效 ✓ 探测到 ${list.size} 条结果（本次验证约消耗 0.5 积分）"
                                app.ledger.addSearch("kuwo")
                            } catch (e: ApiException) {
                                verifyResult = false to (if (e.errcode == 11002 || e.errcode == 11001) "Key 无效：${e.msg}" else e.msg)
                            } catch (e: Exception) {
                                verifyResult = false to (e.message ?: "验证失败")
                            } finally {
                                verifying = false
                            }
                        }
                    }
                    if (keyInput.trim() != SettingsStore.DEFAULT_KEY) {
                        RoundIconButton(size = 42.dp, background = Color(0x0FFFFFFF), border = Palette.LineStrong, onClick = { keyInput = SettingsStore.DEFAULT_KEY; app.showToast("已恢复为默认测试 Key，记得点保存") }) {
                            Icon(Icons.Rounded.RestartAlt, "恢复默认 Key", tint = Palette.TextSecondary, modifier = Modifier.size(19.dp))
                        }
                    }
                }
                AnimatedVisibility(visible = verifyResult != null, enter = expandVertically(tween(200)) + fadeIn(), exit = shrinkVertically(tween(160)) + fadeOut()) {
                    val vr = verifyResult
                    if (vr != null) {
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background((if (vr.first) Palette.Good else Palette.Bad).copy(alpha = 0.12f)).padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (vr.first) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline, null, tint = if (vr.first) Palette.Good else Palette.Bad, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(7.dp))
                            Text(vr.second, color = if (vr.first) Palette.Good else Color(0xFFFFC9D0), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }

        // ============ QQ 音乐账号（官方账号音源） ============
        item(key = "qqAccount") {
            val qqCred by app.qqAccount.credential.collectAsState()
            val qqStatus by app.qqAccount.status.collectAsState()
            var showQr by remember { mutableStateOf(false) }
            var showCookie by remember { mutableStateOf(false) }
            var checking by remember { mutableStateOf(false) }
            SectionCard(Modifier.padding(horizontal = 16.dp), index = "02", title = "QQ 音乐账号（官方直连 · 0 积分）", subtitle = "登录官方 QQ 音乐账号后，可用 SVIP 音质（臻品母带 / 全景声 / Hi-Res / FLAC）直连腾讯接口播放，不消耗万象积分。凭证经 Android Keystore 加密后仅保存在本机。") {
                val cred = qqCred
                if (cred != null && cred.isValid) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(42.dp).clip(CircleShape).background(Palette.Good.copy(alpha = 0.16f)).border(1.dp, Palette.Good.copy(alpha = 0.5f), CircleShape), contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.CheckCircle, null, tint = Palette.Good, modifier = Modifier.size(22.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(cred.nickname.ifBlank { "已登录 QQ 音乐" }, color = Palette.TextPrimary, style = MaterialTheme.typography.titleMedium)
                            Text("UIN ${cred.musicid} · ${cred.loginMethodLabel()}" + (if (cred.vipText.isNotBlank()) " · ${cred.vipText}" else ""), color = Palette.TextSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    val exp = cred.expiresAtSec()
                    val now = System.currentTimeMillis() / 1000
                    val expText = when {
                        exp <= 0L -> "到期时间：上游未告知（过期将自动尝试刷新）"
                        exp > now -> "有效期至 ${Text.fmtDate(exp * 1000)}（约 ${((exp - now) / 3600).coerceAtLeast(1)} 小时后到期，过期自动刷新）"
                        else -> "已过期 ${Text.fmtDate(exp * 1000)}，请点「校验/刷新」或重新登录"
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(if (exp in 1..now) Palette.Warn else Palette.Good))
                        Spacer(Modifier.width(7.dp))
                        Text(expText, color = if (exp in 1..now) Palette.Warn else Palette.TextSecondary, style = MaterialTheme.typography.bodySmall)
                    }
                    if (qqStatus.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(qqStatus, color = if (qqStatus.contains("有效")) Palette.Good else Palette.Warn, style = MaterialTheme.typography.bodySmall)
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        GhostButton(if (checking) "校验中…" else "校验 / 刷新", color = Palette.TextPrimary) {
                            if (checking) return@GhostButton
                            checking = true
                            scope.launch {
                                app.qqAccount.verifyAndEnrich()
                                checking = false
                                app.showToast(app.qqAccount.status.value.ifBlank { "已完成校验" })
                            }
                        }
                        GhostButton("更换账号", color = Palette.TextPrimary) { app.qqAccount.logout(); app.showToast("已退出 QQ 音乐账号") }
                        GhostButton("退出登录", color = Color(0xFFFFC9D0), fill = Palette.Bad.copy(alpha = 0.12f), borderColor = Palette.Bad.copy(alpha = 0.45f)) {
                            app.qqAccount.logout(); app.showToast("已退出 QQ 音乐账号并清除本机凭证")
                        }
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(42.dp).clip(CircleShape).background(Color(0x0FFFFFFF)).border(1.dp, Palette.LineStrong, CircleShape), contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.Key, null, tint = Palette.TextSecondary, modifier = Modifier.size(20.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("未登录", color = Palette.TextPrimary, style = MaterialTheme.typography.titleMedium)
                            Text("未登录仍可搜索与入库 QQ 音乐曲目；播放需登录（否则无法获取 vkey）。", color = Palette.TextSecondary, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        GradientButton("扫码登录（QQ / 微信）", onClick = { showQr = true })
                        GhostButton("粘贴 Cookie") { showCookie = true }
                    }
                    if (qqStatus.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.ErrorOutline, null, tint = Palette.Warn, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(qqStatus, color = Palette.Warn, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Note("方式一：扫码登录（推荐，自动完成授权，无需抓 Cookie）。方式二：在电脑浏览器登录 y.qq.com 后复制 Cookie 粘贴。登录失败/过期时可随时点「校验 / 刷新」。QQ 音乐音源与万象 API 的「QQ音乐（维护中）」是两个独立来源：前者是官方账号接口直连，后者是万象代理接口。")
            }
            if (showQr) com.wxmusic.app.ui.QqLoginDialog(app, onDismiss = { showQr = false }, onLoggedIn = { }, initialMode = 0)
            if (showCookie) com.wxmusic.app.ui.QqLoginDialog(app, onDismiss = { showCookie = false }, onLoggedIn = { }, initialMode = 1)
        }

        // ============ 默认音源 ============
        item(key = "src") {
            SectionCard(Modifier.padding(horizontal = 16.dp), index = "02", title = "默认音源", subtitle = "首页搜索默认使用的来源；每次搜索前也会在首页显示并可随时切换，选单源可省积分。") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (def in Sources.ALL) {
                        val selected = s.defaultSource == def.key
                        val shape = RoundedCornerShape(50)
                        Row(
                            modifier = Modifier
                                .pressScale(0.93f, true) {
                                    if (def.maintaining) { app.showToast("QQ音乐接口维护中（errcode 11006），暂不可选", true); return@pressScale }
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    app.settings.update { it.copy(defaultSource = def.key) }
                                }
                                .clip(shape)
                                .background(if (selected) Palette.TextPrimary else Color(0x08FFFFFF))
                                .border(1.dp, if (selected) Color.Transparent else if (def.maintaining) Palette.Warn.copy(alpha = 0.28f) else Palette.LineStrong, shape)
                                .padding(horizontal = 13.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (def.maintaining) { Icon(Icons.Rounded.ErrorOutline, null, tint = Palette.Warn.copy(alpha = 0.8f), modifier = Modifier.size(12.dp)) }
                            else if (selected) { Icon(Icons.Rounded.CheckCircle, null, tint = Palette.Ink, modifier = Modifier.size(14.dp)) }
                            else Box(Modifier.size(7.dp).clip(CircleShape).background(Color(sourceColor(def.key))))
                            Spacer(Modifier.width(6.dp))
                            Text(def.label, color = if (selected) Palette.Ink else if (def.maintaining) Palette.TextTertiary else Palette.TextPrimary, style = MaterialTheme.typography.labelLarge.copy(fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold))
                            Spacer(Modifier.width(5.dp))
                            Text(if (def.maintaining) "维护中" else "≈${def.points.fmtPts()}分/次", color = if (selected) Palette.Ink.copy(alpha = 0.62f) else if (def.maintaining) Palette.Warn.copy(alpha = 0.75f) else Palette.TextTertiary, style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold))
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Note("自动 = 酷我 + 网易云 + 咪咕 并发搜索并合并去重（约 1.5–2 积分/次）；单源：酷我 / 咪咕 / JOOX / B站 ≈0.5，网易云 / 酷狗 / 汽水 ≈1，QQ音乐维护中。")
            }
        }

        // ============ 默认播放音质 ============
        item(key = "qual") {
            SectionCard(Modifier.padding(horizontal = 16.dp), index = "03", title = "默认播放音质", subtitle = "在线播放解析时优先请求的音质；源/歌曲不支持时自动依次降级：臻品母带 → FLAC → 320K → 128K。选「臻品母带」时，酷我曲目会走 master（约 180–200 MB，加密 .mflac 实时解密为 FLAC 播放）；其他来源只声明 FLAC 及以下时不会浪费积分去请求母带。") {
                QualityChoices(selected = s.defaultQuality) { key ->
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    app.settings.update { it.copy(defaultQuality = key) }
                    app.showToast("默认播放音质：${Quality.badge(key)}")
                }
                Spacer(Modifier.height(14.dp))
                Hairline()
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("优先播放本地文件", color = Palette.TextPrimary, style = MaterialTheme.typography.titleMedium)
                        Text("已下载到手机的同名歌曲直接播放本地文件，0 积分且离线可用", color = Palette.TextSecondary, style = MaterialTheme.typography.bodySmall)
                    }
                    Spacer(Modifier.width(10.dp))
                    Switch(checked = s.preferLocal, onCheckedChange = { v -> app.settings.update { it.copy(preferLocal = v) }; app.showToast(if (v) "已开启：优先播放本地文件" else "已关闭：始终在线播放") }, colors = switchColors())
                }
            }
        }

        // ============ 默认下载音质 ============
        item(key = "dlQual") {
            val local by app.store.local.collectAsState()
            val dlFallback = remember(local) {
                // 统计本地文件里实际降级下载的比例提示（有 320K/128K 本地文件时提示）
                local.count { it.localQuality.isNotBlank() && !Quality.isLossless(it.localQuality) }
            }
            SectionCard(Modifier.padding(horizontal = 16.dp), index = "04", title = "默认下载音质", subtitle = "下载到手机（Music/${LibraryStore_ALBUM}/）时优先请求的音质；同样按 臻品母带 → FLAC → 320K → 128K 自动降级。选「臻品母带」时酷我会下载加密 .mflac 并在手机内边下边解密，保存为明文 .flac（约 180–200 MB/首）。") {
                QualityChoices(selected = s.downloadQuality) { key ->
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    app.settings.update { it.copy(downloadQuality = key) }
                    app.showToast("默认下载音质：${Quality.badge(key)}")
                }
                if (dlFallback > 0) {
                    Spacer(Modifier.height(10.dp))
                    Note("本机已有 $dlFallback 首本地文件因源不支持而无损降级下载（实际音质见「我的曲库」里的本地文件标签）。")
                }
            }
        }

        // ============ 积分说明 ============
        item(key = "points") {
            SectionCard(Modifier.padding(horizontal = 16.dp), index = "05", title = "积分规则与省费技巧", subtitle = "本机估算：累计消耗 ≈${ledger.fmtPts()} 积分 · 缓存/本地已省下 ≈${saved.fmtPts()} 积分（实际以万象后台账单为准）") {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    PointRow("在线搜索 · 自动 3 源", "约 1.5–2 积分/次", Palette.Accent2)
                    PointRow("在线搜索 · 单源", "0.5（酷我/咪咕/JOOX/B站）· 1（网易云/酷狗/汽水）", Palette.Accent2)
                    PointRow("解析播放地址", "0.5–1 积分/首（按实际解析到的音质）", Palette.Accent2)
                    PointRow("入库记录", "0 积分 · 只保存歌曲信息，不下载文件", Palette.Good)
                    PointRow("搜索命中入库记录", "0 积分 · 不调用 API，直接显示", Palette.Good)
                    PointRow("240 秒内重播同一首", "0 积分 · 命中内存地址缓存", Palette.Good)
                    PointRow("播放已下载本地文件", "0 积分 · 离线可用", Palette.Good)
                    PointRow("歌词", "不单独计费（随接口免费返回）", Palette.Good)
                }
                Spacer(Modifier.height(12.dp))
                Note("体验包参考：¥9.9 / 1000 积分。省费建议：① 首页手动选 0.5 积分的单源；② 常听的歌先「入库」，之后搜索 0 积分命中；③ 喜欢的歌下载到本地，之后播放 0 积分。")
            }
        }

        // ============ 播放与歌词 ============
        item(key = "play") {
            SectionCard(Modifier.padding(horizontal = 16.dp), index = "06", title = "播放与歌词", subtitle = "播放内核 Media3 ExoPlayer：直连 CDN、边播边缓存、音频焦点、耳机拔出暂停、来电打断、后台与锁屏控制。") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Lyrics, null, tint = Palette.Accent2, modifier = Modifier.size(19.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("歌词字号", color = Palette.TextPrimary, style = MaterialTheme.typography.titleMedium)
                        Text("${(s.lyricFontScale * 100).toInt()}%（播放页歌词视图生效）", color = Palette.TextSecondary, style = MaterialTheme.typography.bodySmall)
                    }
                    Row(
                        Modifier.clip(CircleShape).background(Color(0x0FFFFFFF)).border(1.dp, Palette.LineStrong, CircleShape).pressScale(0.92f, true) { app.settings.update { it.copy(lyricFontScale = (it.lyricFontScale - 0.1f).coerceIn(0.8f, 1.4f)) } }.padding(horizontal = 14.dp, vertical = 8.dp)
                    ) { Text("A-", color = Palette.TextPrimary, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)) }
                    Spacer(Modifier.width(8.dp))
                    Row(
                        Modifier.clip(CircleShape).background(Palette.BrandGradient).pressScale(0.92f, true) { app.settings.update { it.copy(lyricFontScale = (it.lyricFontScale + 0.1f).coerceIn(0.8f, 1.4f)) } }.padding(horizontal = 14.dp, vertical = 8.dp)
                    ) { Text("A+", color = Palette.Ink, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.ExtraBold)) }
                }
            }
        }

        // ============ 缓存管理 ============
        item(key = "cache") {
            SectionCard(Modifier.padding(horizontal = 16.dp), index = "07", title = "缓存管理", subtitle = "缓存命中可以避免重复扣费；清理后不影响入库记录与已下载的本地文件。") {
                CacheRow("播放边播边缓存（LRU ≤ 512 MB）", Text.fmtSize(mediaCacheBytes).ifBlank { "0 KB" }, Palette.Accent2) { confirmClear = "media" }
                CacheRow("封面缓存", Text.fmtSize(coverCacheBytes).ifBlank { "0 KB" }, Palette.Gold) { confirmClear = "cover" }
                CacheRow("歌词缓存（1 小时有效）", Text.fmtSize(lyricCacheBytes).ifBlank { "0 KB" }, Palette.Good) { confirmClear = "lyric" }
                CacheRow("播放地址缓存（240 秒有效）", "$urlCacheCount / 160 条", Palette.Accent) { confirmClear = "url" }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GhostButton("刷新统计", Modifier.weight(1f)) { tick++ }
                    GhostButton("清空全部缓存", Modifier.weight(1f), color = Color(0xFFFFC9D0), fill = Palette.Bad.copy(alpha = 0.12f), borderColor = Palette.Bad.copy(alpha = 0.45f)) { confirmClear = "all" }
                }
                Spacer(Modifier.height(12.dp))
                Hairline()
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("重置积分估算统计", color = Palette.TextPrimary, style = MaterialTheme.typography.titleMedium)
                        Text("只清零本机估算的累计积分（≈${ledger.fmtPts()}）", color = Palette.TextSecondary, style = MaterialTheme.typography.bodySmall)
                    }
                    GhostButton("重置") { app.ledger.reset(); app.showToast("已重置本机积分估算") }
                }
            }
        }

        // ============ 关于 ============
        item(key = "about") {
            SectionCard(Modifier.padding(horizontal = 16.dp), index = "08", title = "关于万象点歌台", subtitle = null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(52.dp).clip(RoundedCornerShape(16.dp)).background(Palette.BrandGradient), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.MusicNote, null, tint = Palette.Ink, modifier = Modifier.size(28.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("万象点歌台", style = MaterialTheme.typography.titleLarge, color = Palette.TextPrimary)
                        Text("版本 v${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）· 包名 ${BuildConfig.APPLICATION_ID}", style = MaterialTheme.typography.bodySmall, color = Palette.TextSecondary)
                    }
                }
                Spacer(Modifier.height(14.dp))
                AboutLine(Icons.Rounded.AutoAwesome, "搜索 / 解析 / 歌词由 万象数据 API（api.vsaa.cn）提供")
                AboutLine(Icons.Rounded.Memory, "纯客户端直连：手机 → api.vsaa.cn → CDN，不经过任何自建服务器")
                AboutLine(Icons.Rounded.Speed, "播放内核 Media3 ExoPlayer（FLAC/MP3/M4A 直连解码、边播边缓存、音频焦点、耳机拔出暂停、来电打断）")
                AboutLine(Icons.Rounded.MusicNote, "支持来源：酷我 · 网易云 · 咪咕 · JOOX · 酷狗 · 汽水 · B站 · QQ音乐（维护中）")
                AboutLine(Icons.Rounded.Security, "API Key 仅保存在本机设置中，不会上传到任何第三方")
                Spacer(Modifier.height(8.dp))
                Note("本应用仅用于个人学习与音乐欣赏；音乐版权归各平台与版权方所有，请支持正版。")
            }
        }
    }

    confirmClear?.let { which ->
        val label = when (which) {
            "media" -> "播放边播边缓存"
            "cover" -> "封面缓存"
            "lyric" -> "歌词缓存"
            "url" -> "播放地址缓存（清空后 240 秒内的重播可能需要重新解析）"
            else -> "全部缓存（播放缓存、封面、歌词、播放地址缓存）"
        }
        ConfirmDialog(
            title = "清空$label？",
            message = "清空后不影响入库记录与已下载的本地文件。",
            confirmText = "清空", danger = true,
            onConfirm = {
                scope.launch {
                    withContext(Dispatchers.IO) {
                        when (which) {
                            "media" -> MediaHttpFactory.clearCache(cacheDir)
                            "cover" -> coverDir.listFiles()?.forEach { it.delete() }
                            "lyric" -> app.repo.clearLyricCache()
                            "url" -> app.repo.clearUrlCache()
                            else -> {
                                MediaHttpFactory.clearCache(cacheDir)
                                coverDir.listFiles()?.forEach { it.delete() }
                                app.repo.clearLyricCache()
                                app.repo.clearUrlCache()
                            }
                        }
                    }
                    confirmClear = null
                    delay(120)
                    tick++
                    app.showToast("已清理：$label")
                }
            },
            onDismiss = { confirmClear = null }
        )
    }
}

private val LibraryStore_COVER = com.wxmusic.app.data.LibraryStore.COVER_DIR
private val LibraryStore_ALBUM = com.wxmusic.app.data.LibraryStore.ALBUM_DIR

/** 三档音质单选列表（播放音质与下载音质共用） */
@Composable
private fun QualityChoices(selected: String, onSelect: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((key, title, desc) in Quality.CHOICES) {
            val isSel = selected == key
            val color = if (Quality.isLossless(key)) Palette.Good else if (key == Quality.K320) Palette.Accent2 else Palette.TextSecondary
            val shape = RoundedCornerShape(18.dp)
            Row(
                modifier = Modifier.fillMaxWidth().pressScale(0.98f, true) { onSelect(key) }.clip(shape)
                    .background(if (isSel) color.copy(alpha = 0.10f) else Color(0x06FFFFFF))
                    .border(1.dp, if (isSel) color.copy(alpha = 0.65f) else Palette.Line, shape).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(46.dp).clip(RoundedCornerShape(13.dp)).background(color.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                    Text(Quality.badge(key), color = color, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.ExtraBold))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, color = Palette.TextPrimary, style = MaterialTheme.typography.titleMedium)
                    Text(desc, color = Palette.TextSecondary, style = MaterialTheme.typography.bodySmall)
                }
                Box(
                    Modifier.size(22.dp).clip(CircleShape).background(if (isSel) color else Color.Transparent).border(1.5.dp, if (isSel) color else Palette.TextTertiary, CircleShape),
                    contentAlignment = Alignment.Center
                ) { if (isSel) Icon(Icons.Rounded.CheckCircle, null, tint = Palette.Ink, modifier = Modifier.size(15.dp)) }
            }
        }
    }
}

@Composable
fun switchColors() = SwitchDefaults.colors(
    checkedThumbColor = Palette.Ink,
    checkedTrackColor = Palette.Accent,
    uncheckedThumbColor = Palette.TextSecondary,
    uncheckedTrackColor = Color(0x22FFFFFF),
    uncheckedBorderColor = Color(0x33FFFFFF)
)

/** 编辑式分组卡片：左上编号 + 标题 + 细分隔线 + 内容 */
@Composable
private fun SectionCard(modifier: Modifier = Modifier, index: String, title: String, subtitle: String?, content: @Composable () -> Unit) {
    Column(
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp))
            .background(Palette.Surface)
            .border(1.dp, Palette.Line, RoundedCornerShape(26.dp)).padding(18.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(index, color = Palette.Accent, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp, fontSize = 12.sp))
            Spacer(Modifier.width(10.dp))
            Box(Modifier.width(18.dp).height(1.dp).background(Palette.Accent.copy(alpha = 0.6f)))
            Spacer(Modifier.width(10.dp))
            Text(title, style = MaterialTheme.typography.titleLarge, color = Palette.TextPrimary)
        }
        if (subtitle != null) {
            Spacer(Modifier.height(8.dp))
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Palette.TextSecondary, lineHeight = 18.sp)
        }
        Spacer(Modifier.height(14.dp))
        content()
    }
}

@Composable
private fun Note(text: String) {
    Text(text, color = Palette.TextTertiary, style = MaterialTheme.typography.bodySmall, lineHeight = 18.sp)
}

@Composable
private fun PointRow(label: String, value: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Box(Modifier.size(5.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(9.dp))
        Text(label, color = Palette.TextPrimary, style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.width(118.dp))
        Text(value, color = color, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun CacheRow(label: String, value: String, color: Color, onClear: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Column(Modifier.weight(1f)) {
            Text(label, color = Palette.TextPrimary, style = MaterialTheme.typography.titleSmall)
            Text(value, color = color, style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"))
        }
        Row(
            Modifier.clip(CircleShape).background(Color(0x0FFFFFFF)).border(1.dp, Palette.LineStrong, CircleShape).pressScale(0.93f, true, onClear).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.CleaningServices, null, tint = Palette.TextSecondary, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(4.dp))
            Text("清理", color = Palette.TextSecondary, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun AboutLine(icon: ImageVector, text: String) {
    Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.Top) {
        Icon(icon, null, tint = Palette.Accent2, modifier = Modifier.padding(top = 2.dp).size(15.dp))
        Spacer(Modifier.width(9.dp))
        Text(text, color = Palette.TextSecondary, style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp), modifier = Modifier.weight(1f))
    }
}
