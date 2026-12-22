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
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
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
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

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
        val app = application as WxApp
        app.playback.foregroundResumed = true
        // v1.7.0：锁屏解冻后回到前台，若播放器被冻结回 IDLE 且用户本想播放，静默恢复 prepare
        runCatching { app.playback.onAppForeground() }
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
    val haptic = LocalHapticFeedback.current
    val ctrl = remember { SearchController(app, scope) }
    // 主界面 4 页：0 首页(搜索) / 1 发现 / 2 曲库 / 3 设置 —— HorizontalPager 支持左右滑动切换（v1.5.0）；
    // rememberPagerState 内部使用 rememberSaveable，旋转/进程重建后保留当前页。
    val pagerState = rememberPagerState(pageCount = { 4 })
    // v1.8.0 性能：此处只读 currentPage（跨过半页阈值才变一次），不读 currentPageOffsetFraction ——
    // 连续偏移交给 BottomNav 内的 derivedStateOf + NavItem 各自读取，滑动时只有 Tab 栏重组，AppRoot 不每帧重组。
    val tab = pagerState.currentPage
    // settledPage：滑动停稳后才变化，用于「进入发现页才加载」（预组合相邻页时不触发网络请求/耗积分）
    val settledPage = pagerState.settledPage
    val tabJob = remember { TabJob() }
    val goTab: (Int) -> Unit = { i ->
        if (i in 0..3 && !(i == pagerState.currentPage && !pagerState.isScrollInProgress)) {
            tabJob.job?.cancel()
            tabJob.job = scope.launch { pagerState.animateScrollToPage(i) }
        }
    }
    val dnav = app.discoverNav
    val pickerSongs by app.playlistPicker.collectAsStateWithLifecycle()
    var queueOpen by remember { mutableStateOf(false) }
    var npMounted by remember { mutableStateOf(openNowPlaying.value) }
    var qqLoginOpen by remember { mutableStateOf(false) }
    val toastState by app.toast.collectAsStateWithLifecycle()
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val current by app.playback.current.collectAsStateWithLifecycle()
    val activeCount = app.downloads.tasks.collectAsStateWithLifecycle().value.count { it.active || it.paused }
    // 有覆盖层/弹层打开时禁用 pager 横滑，避免与全屏播放页下拉/队列/详情/弹层手势冲突
    val overlayOpen = dnav.detail != null || pickerSongs.isNotEmpty() || openNowPlaying.value || queueOpen || qqLoginOpen

    // 首次使用：积分消耗说明（每次安装一次）
    var showPointsIntro by remember { mutableStateOf(!settings.pointsTipShown) }
    // v1.7.0：首次启动的「允许后台运行」引导（锁屏持续播放不被系统冻结；可去设置/取消并记住不再提示）
    var showBatteryIntro by remember { mutableStateOf(!settings.batteryTipShown) }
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
            tab != 0 -> goTab(0)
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
        val pageStateHolder = rememberSaveableStateHolder()
        // 滑动到页边界（首页继续右滑 / 设置页继续左滑）时给一次轻微触觉反馈（400ms 节流，避免连续震动）
        val edgeHaptic = remember(pagerState) {
            var lastAt = 0L
            object : NestedScrollConnection {
                override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                    if (source == NestedScrollSource.UserInput && kotlin.math.abs(available.x) > 2f && kotlin.math.abs(consumed.x) < 0.5f) {
                        val now = android.os.SystemClock.uptimeMillis()
                        if (now - lastAt > 400L) {
                            lastAt = now
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    }
                    return Offset.Zero
                }
            }
        }
        Box(Modifier.fillMaxSize().padding(bottom = bottomPad)) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize().nestedScroll(edgeHaptic),
                userScrollEnabled = !overlayOpen,
                // v1.8.0：预组合相邻 1 页（开始滑动时下一屏已就绪 → 不再首帧现组合整页掉帧、感觉滑不动）；
                // 发现页的数据加载由 settledPage==1（active）门控：预组合不触发任何网络请求/耗积分。
                beyondViewportPageCount = 1,
                // 吸附动画：临界阻尼弹簧（无过冲），一次最多滑 1 页，手感稳定
                flingBehavior = PagerDefaults.flingBehavior(
                    state = pagerState,
                    pagerSnapDistance = PagerSnapDistance.atMost(1),
                    snapAnimationSpec = spring(dampingRatio = 1f, stiffness = Spring.StiffnessMediumLow)
                ),
                key = { it }
            ) { page ->
                // SaveableStateHolder：页面滑出组合区（超出相邻 1 页）后被回收时保留其 rememberSaveable 状态（滚动位置等）
                pageStateHolder.SaveableStateProvider(page) {
                    when (page) {
                        0 -> SearchPage(
                            app = app, ctrl = ctrl, onNavigateSettings = { goTab(3) }, onNavigateLibrary = { goTab(2) },
                            bottomContentPadding = PaddingValues(0.dp), onRequestQqLogin = { qqLoginOpen = true }
                        )
                        1 -> DiscoverPage(app = app, nav = dnav, bottomContentPadding = PaddingValues(0.dp), active = settledPage == 1)
                        2 -> LibraryPage(app = app, bottomContentPadding = PaddingValues(0.dp), onGoSearch = { goTab(0) })
                        else -> SettingsPage(app = app, bottomContentPadding = PaddingValues(0.dp))
                    }
                }
            }
        }

        // ---------- 底部：迷你播放条 + 导航栏 ----------
        Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding()) {
            MiniPlayerBar(app = app, onExpand = { if (current != null) openNowPlaying.value = true })
            Spacer(Modifier.height(8.dp))
            BottomNav(
                pagerState = pagerState, activeDownloads = activeCount,
                onTab = { i -> goTab(i) }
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

        // ---------- 首次启动：允许后台运行引导（积分说明之后展示，不叠加） ----------
        if (showBatteryIntro && !showPointsIntro) {
            ConfirmDialog(
                title = "允许后台运行",
                message = "锁屏后持续播放需要允许后台运行，否则系统可能冻结播放导致断流。点「去设置」把聚合音乐加入电池优化白名单（忽略电池优化）；也可随时在「设置 → 后台播放」修改。",
                confirmText = "去设置", danger = false, dontShowAgain = true,
                onConfirm = { app.settings.markBatteryTipShown(); showBatteryIntro = false; com.wxmusic.app.data.BatteryHelper.openRequest(ctx) },
                onDismiss = { app.settings.markBatteryTipShown(); showBatteryIntro = false }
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

/** Tab 点击动画任务持有者（避免把 Job 放进 Compose State） */
private class TabJob { var job: Job? = null }

@Composable
private fun BottomNav(pagerState: PagerState, activeDownloads: Int, onTab: (Int) -> Unit) {
    // 底部只保留 4 个等宽 Tab（首页/发现/曲库/设置）；播放模式按钮已移到迷你播放条（v1.5.0）
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(62.dp).clip(RoundedCornerShape(24.dp))
            .background(Color(0xF213131B)).border(1.dp, Palette.LineStrong, RoundedCornerShape(24.dp)).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 连续位置 = currentPage + 偏移小数（0..3），只在 BottomNav 内 derivedStateOf：滑动时仅 Tab 栏重组
        val pagePos = remember(pagerState) { derivedStateOf { (pagerState.currentPage + pagerState.currentPageOffsetFraction).coerceIn(0f, 3f) } }
        val active: (Int) -> () -> Float = { i -> { (1f - kotlin.math.abs(pagePos.value - i)).coerceIn(0f, 1f) } }
        NavItem("首页", Icons.Rounded.Search, active(0), Palette.Accent, Modifier.weight(1f)) { onTab(0) }
        NavItem("发现", Icons.Rounded.Explore, active(1), Palette.Accent, Modifier.weight(1f)) { onTab(1) }
        NavItem("曲库", Icons.Rounded.LibraryMusic, active(2), Palette.Accent, Modifier.weight(1f), badge = if (activeDownloads > 0) "$activeDownloads" else null) { onTab(2) }
        NavItem("设置", Icons.Rounded.Settings, active(3), Palette.Accent, Modifier.weight(1f)) { onTab(3) }
    }
}

@Composable
private fun NavItem(label: String, icon: ImageVector, activeProvider: () -> Float, color: Color, modifier: Modifier = Modifier, badge: String? = null, onClick: () -> Unit) {
    // active ∈ [0,1]：随 pager 拖动连续变化 —— 图标颜色从暖灰过渡到琥珀、下划线宽度 4→18dp、文字淡入
    // v1.5.1：图标放大（21→28dp，选中态再放大到 31dp），Tab 栏 4 个等宽项不再显得空；未选中也保留小圆点下划线位
    // v1.8.0：active 通过 provider 在 NavItem 自己的组合作用域读取 → 每帧只有 4 个轻量 NavItem 重组，不波及 AppRoot / 页面内容
    val active = activeProvider()
    val tint = lerp(Palette.TextSecondary, color, active)
    val selected = active > 0.5f
    val iconSize = 28.dp + 3.dp * active
    Column(
        modifier = modifier.pressScale(0.92f, true, onClick).padding(vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(contentAlignment = Alignment.TopEnd) {
                Icon(icon, label, tint = tint, modifier = Modifier.size(iconSize))
                if (badge != null) {
                    Box(Modifier.clip(CircleShape).background(Palette.Bad).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
                        Text(badge, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            if (active > 0.2f) {
                Spacer(Modifier.width(5.dp))
                Text(
                    label, color = if (selected) Palette.TextPrimary else Palette.TextSecondary,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold, fontSize = 14.sp),
                    modifier = Modifier.alpha(((active - 0.2f) / 0.6f).coerceIn(0f, 1f))
                )
            }
        }
        Spacer(Modifier.height(3.dp))
        Box(Modifier.size(width = (4f + 14f * active).dp, height = 3.dp).clip(CircleShape).background(Palette.Accent.copy(alpha = active)))
    }
}
