package com.wxmusic.app

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.wxmusic.app.core.PlayMode
import com.wxmusic.app.core.RecordMatch
import com.wxmusic.app.core.Sources
import com.wxmusic.app.player.PlaybackService
import com.wxmusic.app.ui.AmbientBackground
import com.wxmusic.app.ui.ConfirmDialog
import com.wxmusic.app.ui.DetailOverlay
import com.wxmusic.app.ui.DiscoverPage
import com.wxmusic.app.ui.PlaylistPickerDialog
import com.wxmusic.app.ui.LibraryPage
import com.wxmusic.app.ui.MiniPlayerBar
import com.wxmusic.app.ui.NowPlayingSheet
import com.wxmusic.app.ui.Palette
import com.wxmusic.app.ui.QueueSheet
import com.wxmusic.app.ui.SearchController
import com.wxmusic.app.ui.SearchPage
import com.wxmusic.app.ui.SettingsPage
import com.wxmusic.app.ui.ToastData
import com.wxmusic.app.ui.ToastHost
import com.wxmusic.app.ui.WxTheme
import com.wxmusic.app.ui.pressScale

class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_OPEN_NOW_PLAYING = "open_now_playing"
        const val PREFS = "wx_ui"
    }

    /** 应用是否处于前台：只有前台时才允许 startService 拉起播放服务（Android 8+ 后台启动限制） */
    @Volatile var isForeground: Boolean = false
        private set

    private val openNowPlaying = mutableStateOf(false)

    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        com.wxmusic.app.core.Startup.mark("activity_onCreate_enter")
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        if (savedInstanceState == null && intent?.getBooleanExtra(EXTRA_OPEN_NOW_PLAYING, false) == true) {
            openNowPlaying.value = true
            intent.removeExtra(EXTRA_OPEN_NOW_PLAYING)
        }
        val app = application as WxApp
        com.wxmusic.app.core.Startup.mark("activity_setContent_enter")
        setContent {
            // 首帧同步打点：组合首次执行时记录（随后可对比 am start -W TotalTime）
            androidx.compose.runtime.LaunchedEffect(Unit) { com.wxmusic.app.core.Startup.mark("compose_launched_effect") }
            WxTheme {
                AppRoot(app, openNowPlaying)
            }
        }
        window.decorView.viewTreeObserver.addOnDrawListener(object : android.view.ViewTreeObserver.OnDrawListener {
            private var done = false
            override fun onDraw() {
                if (done) return
                done = true
                com.wxmusic.app.core.Startup.mark("first_frame_drawn")
                window.decorView.post { com.wxmusic.app.core.Startup.mark("first_post_draw") }
            }
        })
        com.wxmusic.app.core.Startup.mark("activity_setContent_exit")
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) com.wxmusic.app.core.Startup.mark("window_focus(first)")
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_OPEN_NOW_PLAYING, false)) {
            openNowPlaying.value = true
            intent.removeExtra(EXTRA_OPEN_NOW_PLAYING)
        }
    }

    override fun onStart() {
        super.onStart()
        isForeground = true
        val app = application as WxApp
        app.playback.serviceStarter = { startPlaybackServiceIfForeground() }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (!prefs.getBoolean("asked_notif", false)) {
                prefs.edit().putBoolean("asked_notif", true).apply()
                notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        (application as WxApp).playback.foregroundResumed = true
    }

    override fun onPause() {
        (application as WxApp).playback.foregroundResumed = false
        super.onPause()
    }

    override fun onStop() {
        isForeground = false
        // 退到后台：立即保存断点续播进度（进程随后可能被系统回收）
        runCatching { (application as WxApp).playback.persistNow() }
        super.onStop()
    }

    private fun startPlaybackServiceIfForeground() {
        if (!isForeground) return
        try {
            startService(Intent(this, PlaybackService::class.java))
        } catch (_: Exception) {
        }
    }
}

@Composable
private fun AppRoot(app: WxApp, openNowPlaying: androidx.compose.runtime.MutableState<Boolean>) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val ctrl = remember { SearchController(app, scope) }
    var tab by remember { mutableIntStateOf(0) }   // 0 首页(搜索) / 1 发现 / 2 曲库 / 3 设置
    val dnav = app.discoverNav
    val pickerSongs by app.playlistPicker.collectAsStateWithLifecycle()
    var queueOpen by remember { mutableStateOf(false) }
    var npMounted by remember { mutableStateOf(openNowPlaying.value) }
    var qqLoginOpen by remember { mutableStateOf(false) }
    val toastState by app.toast.collectAsStateWithLifecycle()
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val current by app.playback.current.collectAsStateWithLifecycle()
    val playMode by app.playback.playMode.collectAsStateWithLifecycle()
    val activeCount = app.downloads.tasks.collectAsStateWithLifecycle().value.count { it.active || it.paused }

    // 首次使用：积分消耗说明（每次安装一次）
    var showPointsIntro by remember { mutableStateOf(!settings.pointsTipShown) }
    // 首次在线搜索前：积分提示（每次安装一次）
    val prefs = remember { ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE) }
    var tipQuery by remember { mutableStateOf<Pair<String, String>?>(null) }

    // 拦截在线搜索：首次弹出积分提示；用户确认后再放行
    DisposableEffect(Unit) {
        ctrl.interceptOnline = { q, source ->
            if (!prefs.getBoolean("online_tip_shown", false)) {
                tipQuery = q to source
                true
            } else false
        }
        onDispose { ctrl.interceptOnline = null }
    }

    LaunchedEffect(openNowPlaying.value) { if (openNowPlaying.value) npMounted = true }

    // 预测性返回（Android 13+ 与 BackHandler 兼容）：详情页 / 全屏播放页 / 队列 / 其他 Tab 逐级返回
    BackHandler(enabled = dnav.detail != null || pickerSongs.isNotEmpty() || openNowPlaying.value || queueOpen || tab != 0) {
        when {
            pickerSongs.isNotEmpty() -> app.closePlaylistPicker()
            dnav.detail != null -> dnav.close()
            queueOpen -> queueOpen = false
            openNowPlaying.value -> openNowPlaying.value = false
            tab != 0 -> tab = 0
        }
    }

    // 键盘快捷键（模拟器 / 外接键盘）：空格 播放暂停，左右 快退快进 5 秒，媒体键 上/下一首
    val view = LocalView.current
    DisposableEffect(view) {
        val listener = android.view.View.OnKeyListener { _, keyCode, event ->
            if (event.action != android.view.KeyEvent.ACTION_DOWN) return@OnKeyListener false
            when (keyCode) {
                android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, android.view.KeyEvent.KEYCODE_SPACE -> {
                    if (openNowPlaying.value || app.playback.current.value != null) { app.playback.togglePlayPause(); true } else false
                }
                android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> { app.playback.seekBy(5000); true }
                android.view.KeyEvent.KEYCODE_DPAD_LEFT -> { app.playback.seekBy(-5000); true }
                android.view.KeyEvent.KEYCODE_MEDIA_NEXT -> { app.playback.next(); true }
                android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { app.playback.previous(); true }
                else -> false
            }
        }
        view.isFocusableInTouchMode = true
        view.setOnKeyListener(listener)
        onDispose { view.setOnKeyListener(null) }
    }

    Box(Modifier.fillMaxSize().background(Palette.BgDeep)) {
        AmbientBackground()
        val bottomPad = 134.dp
        Box(Modifier.fillMaxSize().padding(bottom = bottomPad)) {
            AnimatedContent(targetState = tab, transitionSpec = {
                val dir = if (targetState > initialState) 1 else -1
                (slideInHorizontally(tween(280)) { it / 7 * dir } + fadeIn(tween(220))) togetherWith (slideOutHorizontally(tween(200)) { -it / 9 * dir } + fadeOut(tween(160)))
            }, label = "tabs") { t ->
                when (t) {
                    0 -> SearchPage(
                        app = app, ctrl = ctrl, onNavigateSettings = { tab = 3 }, onNavigateLibrary = { tab = 2 },
                        bottomContentPadding = PaddingValues(0.dp), onRequestQqLogin = { qqLoginOpen = true }
                    )
                    1 -> DiscoverPage(app = app, nav = dnav, bottomContentPadding = PaddingValues(0.dp))
                    2 -> LibraryPage(app = app, bottomContentPadding = PaddingValues(0.dp), onGoSearch = { tab = 0 })
                    else -> SettingsPage(app = app, bottomContentPadding = PaddingValues(0.dp))
                }
            }
        }

        // ---------- 底部：迷你播放条 + 导航栏 ----------
        Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding()) {
            MiniPlayerBar(app = app, onExpand = { if (current != null) openNowPlaying.value = true })
            Spacer(Modifier.height(8.dp))
            BottomNav(
                tab = tab, activeDownloads = activeCount,
                onTab = { tab = it },
                onPlayMode = { val m = app.playback.cyclePlayMode(); app.showToast(m.label) },
                playMode = playMode
            )
            Spacer(Modifier.height(6.dp))
        }

        // ---------- 详情页覆盖层（专辑 / 歌单 / 榜单 / 歌手 / 本地歌单），覆盖底部导航 ----
        AnimatedVisibility(visible = dnav.detail != null, enter = slideInHorizontally(tween(260)) { it } + fadeIn(tween(200)), exit = slideOutHorizontally(tween(220)) { it } + fadeOut(tween(160))) {
            val tgt = dnav.detail
            if (tgt != null) DetailOverlay(app = app, nav = dnav, target = tgt, onClose = { dnav.close() }, modifier = Modifier.fillMaxSize())
        }
        // ---------- 加入歌单弹层（歌曲行 / 专辑 / 歌单 一键加入本地歌单） ----------
        if (pickerSongs.isNotEmpty()) {
            PlaylistPickerDialog(app = app, songs = pickerSongs, onDismiss = { app.closePlaylistPicker() })
        }

        // ---------- 全屏播放页（从底部上滑展开、下拉收起） ----------
        if (npMounted) {
            NowPlayingSheet(
                app = app, visible = openNowPlaying.value,
                onCollapse = { openNowPlaying.value = false },
                onOpenQueue = { queueOpen = true },
                onHidden = { npMounted = false }
            )
        }
        // ---------- 播放队列抽屉 ----------
        QueueSheet(app = app, visible = queueOpen, onDismiss = { queueOpen = false })

        // ---------- QQ 音乐账号登录（首次切到 QQ账号 来源且未登录时弹出） ----------
        if (qqLoginOpen) com.wxmusic.app.ui.QqLoginDialog(app, onDismiss = { qqLoginOpen = false }, onLoggedIn = { if (app.repo.qqLoggedIn()) ctrl.searchOnlineFromRecords("qq_acct") })

        // ---------- Toast ----------
        ToastHost(
            toast = toastState?.let { ToastData(it.id, it.text, it.isError) },
            onDismiss = { app.clearToast(it) },
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 150.dp)
        )

        // ---------- 首次使用：积分说明 ----------
        if (showPointsIntro) {
            ConfirmDialog(
                title = "聚合音乐",
                message = "在线搜索与解析会消耗万象数据 API 的积分（入库、命中入库记录、本地文件、QQ音乐账号音源为 0 积分）。",
                confirmText = "我知道了", danger = false, dontShowAgain = true,
                onConfirm = { app.settings.markPointsTipShown(); showPointsIntro = false },
                onDismiss = { app.settings.markPointsTipShown(); showPointsIntro = false }
            )
        }

        // ---------- 首次在线搜索前的积分提示 ----------
        tipQuery?.let { (q, source) ->
            val def = Sources.def(source)
            val pts = when (def?.key) {
                Sources.AUTO -> "约 1.5–2 积分/次"
                null -> "约 0.5–1 积分/次"
                else -> "约 ${if (def.points == 1.0) "1" else "0.5"} 积分/次"
            }
            ConfirmDialog(
                title = "即将消耗积分在线搜索",
                message = "${def?.label ?: "自动"} · $pts · 先匹配入库记录（命中 0 积分）",
                confirmText = "继续搜索", danger = false, dontShowAgain = true,
                onConfirm = {
                    prefs.edit().putBoolean("online_tip_shown", true).apply()
                    tipQuery = null
                    ctrl.submit(q, source, confirmed = true)
                },
                onDismiss = { tipQuery = null }
            )
        }
    }
}

@Composable
private fun BottomNav(tab: Int, activeDownloads: Int, onTab: (Int) -> Unit, onPlayMode: () -> Unit, playMode: PlayMode) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(62.dp).clip(RoundedCornerShape(24.dp))
            .background(Color(0xF213131B)).border(1.dp, Palette.LineStrong, RoundedCornerShape(24.dp)).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        NavItem("首页", Icons.Rounded.Search, tab == 0, Palette.Accent, Modifier.weight(1f)) { onTab(0) }
        NavItem("发现", Icons.Rounded.Explore, tab == 1, Palette.Accent, Modifier.weight(1f)) { onTab(1) }
        NavItem("曲库", Icons.Rounded.LibraryMusic, tab == 2, Palette.Accent, Modifier.weight(1f), badge = if (activeDownloads > 0) "$activeDownloads" else null) { onTab(2) }
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            Row(
                modifier = Modifier.pressScale(0.9f, true, onPlayMode).clip(CircleShape).background(Palette.BrandGradient).padding(horizontal = 13.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    when (playMode) {
                        PlayMode.ORDER -> Icons.Rounded.Bolt
                        PlayMode.REPEAT_ONE -> Icons.Rounded.RepeatOne
                        PlayMode.SHUFFLE -> Icons.Rounded.Shuffle
                    }, playMode.label, tint = Palette.Ink, modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(when (playMode) { PlayMode.ORDER -> "顺序"; PlayMode.REPEAT_ONE -> "单曲"; PlayMode.SHUFFLE -> "随机" }, color = Palette.Ink, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.ExtraBold))
            }
        }
        NavItem("设置", Icons.Rounded.Settings, tab == 3, Palette.Accent, Modifier.weight(1f)) { onTab(3) }
    }
}

@Composable
private fun NavItem(label: String, icon: ImageVector, selected: Boolean, color: Color, modifier: Modifier = Modifier, badge: String? = null, onClick: () -> Unit) {
    Column(
        modifier = modifier.pressScale(0.92f, true, onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(contentAlignment = Alignment.TopEnd) {
                Icon(icon, label, tint = if (selected) Palette.Accent else Palette.TextSecondary, modifier = Modifier.size(21.dp))
                if (badge != null) {
                    Box(Modifier.clip(CircleShape).background(Palette.Bad).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
                        Text(badge, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            if (selected) {
                Spacer(Modifier.width(5.dp))
                Text(label, color = Palette.TextPrimary, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold, fontSize = 13.sp))
            }
        }
        Spacer(Modifier.height(4.dp))
        Box(Modifier.size(width = if (selected) 16.dp else 4.dp, height = 3.dp).clip(CircleShape).background(if (selected) Palette.Accent else Color.Transparent))
    }
}
