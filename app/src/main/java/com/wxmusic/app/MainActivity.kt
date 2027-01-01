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
import dev.chrisbanes.haze.HazeState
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
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.wxmusic.app.core.Sources
import com.wxmusic.app.player.PlaybackService
import com.wxmusic.app.ui.AmbientBackground
import com.wxmusic.app.ui.ConfirmDialog
import com.wxmusic.app.ui.DetailOverlay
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
import com.wxmusic.app.ui.glassHighlight
import com.wxmusic.app.ui.glassHazeSource
import com.wxmusic.app.ui.glassHaze
import com.wxmusic.app.ui.GlassTokens
import com.wxmusic.app.ui.glassBar
import com.wxmusic.app.ui.pressScale
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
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

    /**
     * v2.0.4：ColorOS 流体云深链。
     * - wxmusic://media/like：系统心形按钮 → 只对**当前播放曲**加入/移出「我的歌单」（toggleRecord），随后记录流触发媒体元数据刷新；
     * - wxmusic://media/lyrics：歌词入口 → 打开全屏播放页；无当前曲时忽略。
     */
    private fun handleDeepLink(intent: Intent?) {
        val uri = intent?.data?.toString() ?: return
        val app = application as? WxApp ?: return
        when {
            com.wxmusic.app.core.MediaExtrasCodec.isLikeDeepLink(uri) -> {
                val song = app.playback.current.value ?: return
                app.toggleRecord(song)
            }
            com.wxmusic.app.core.MediaExtrasCodec.isLyricsDeepLink(uri) -> {
                if (app.playback.current.value != null) openNowPlaying.value = true
            }
        }
    }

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
        if (savedInstanceState == null) handleDeepLink(intent)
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
        handleDeepLink(intent)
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
    // 主界面 3 页：0 首页(搜索) / 1 曲库 / 2 设置 —— HorizontalPager 支持左右滑动切换（v1.9.0 移除发现 Tab）；
    // rememberPagerState 内部使用 rememberSaveable，旋转/进程重建后保留当前页。
    val pagerState = rememberPagerState(pageCount = { 3 })   // v1.9.0：发现 Tab 已移除 → 首页 / 曲库 / 设置
    // v1.8.0 性能：此处只读 currentPage（跨过半页阈值才变一次），不读 currentPageOffsetFraction ——
    // 连续偏移交给 BottomNav 内的 derivedStateOf + NavItem 各自读取，滑动时只有 Tab 栏重组，AppRoot 不每帧重组。
    val tab = pagerState.currentPage
    val tabJob = remember { TabJob() }
    val goTab: (Int) -> Unit = { i ->
        if (i in 0..2 && !(i == pagerState.currentPage && !pagerState.isScrollInProgress)) {
            tabJob.job?.cancel()
            tabJob.job = scope.launch { pagerState.animateScrollToPage(i) }
        }
    }
    val dnav = app.discoverNav
    val pickerSongs by app.playlistPicker.collectAsStateWithLifecycle()
    var queueOpen by remember { mutableStateOf(false) }
    var npMounted by remember { mutableStateOf(openNowPlaying.value) }
    // v2.2.10：迷你条上滑跟手展开进度（0..1）；拖动中让全屏页露出到手指位置
    // v2.2.12：npDrag 同时就是 NowPlayingSheet 的 p（同一 float 状态）；npVel 是松手上滑初速度（进度/秒）
    val npDrag = remember { mutableFloatStateOf(0f) }
    val npDragging = remember { mutableStateOf(false) }
    val npVel = remember { mutableFloatStateOf(0f) }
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

    // v2.0.0：真实背景模糊（Haze）只用于浮动层（底部导航 / 迷你播放条）；性能模式或低端机自动回退静态玻璃
    val lowEnd = remember { runCatching { (Runtime.getRuntime().maxMemory() / (1024 * 1024)) < 256 && android.os.Build.VERSION.SDK_INT < 31 }.getOrDefault(false) }
    // v2.2.7：不再因全屏播放页/队列/详情覆盖而关闭 Haze 的「绘制效果」（着色器），否则收起时会用未预热的模糊结果重绘，造成约 0.5s 变暗突变（真机录屏确认）。
    val hazeOn = !settings.perfMode && !lowEnd
    val hazeState = remember { HazeState() }
    // v2.3.3 省电：覆盖层（全屏播放页 / 详情 / 队列）把迷你条与底部导航完全盖住时，停止底层的实时模糊：
    // - 不把底层标记为 Haze 源（contentLayer 不录制、不逐帧重录）→ 模糊子节点走 scrim 回退（视觉被覆盖层挡住）；
    // - 同时把迷你条/导航栏整列 alpha 收到 0（仍参与布局与挂载、Haze 子节点状态保持），覆盖层收起后原样恢复；
    // - 恢复时不切换样式（Haze 子节点始终是同一个）→ 不会重现 v2.2.7 的硬切闪色。详情层退出动画结束后才恢复。
    val detailOpen = dnav.detail != null
    var detailRevealed by remember { mutableStateOf(false) }
    LaunchedEffect(detailOpen) {
        if (detailOpen) detailRevealed = false
        else { delay(380); detailRevealed = true }
    }
    val hazePaused = openNowPlaying.value || queueOpen || detailOpen || (npMounted && !detailRevealed)
    val hazeActive = hazeOn && !hazePaused
    // 页边界微光（overscroll 改为边缘亮起 8% 白，而不是系统拉伸）
    var edgeGlow by remember { mutableFloatStateOf(0f) }

    Box(Modifier.fillMaxSize().background(Palette.BgDeep)) {
        val bottomPad = 134.dp
        val pageStateHolder = rememberSaveableStateHolder()
        // 模糊源：环境底 + 三页内容（Haze 读取此图层做 backdrop blur）
        Box(Modifier.fillMaxSize().glassHazeSource(if (hazeActive) hazeState else null)) {
            AmbientBackground()
            // 滑动到页边界（首页继续右滑 / 设置页继续左滑）时：一次轻触觉 + 边缘微光（替代系统 overscroll 拉伸）
            val edgeHaptic = remember(pagerState) {
                var lastAt = 0L
                object : NestedScrollConnection {
                    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                        if (source == NestedScrollSource.UserInput && kotlin.math.abs(available.x) > 2f && kotlin.math.abs(consumed.x) < 0.5f) {
                            val now = android.os.SystemClock.uptimeMillis()
                            edgeGlow = (kotlin.math.abs(available.x) / 120f).coerceIn(0f, 1f) * (if (available.x > 0) 1f else -1f)
                            if (now - lastAt > 400L) {
                                lastAt = now
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        }
                        return Offset.Zero
                    }
                }
            }
            LaunchedEffect(edgeGlow) { if (edgeGlow != 0f) { delay(160); edgeGlow = 0f } }
            // 换页跨半阈值 / 落位各一次轻触觉（节流）
            LaunchedEffect(pagerState) {
                var lastTick = 0L
                snapshotFlow { kotlin.math.round(pagerState.currentPage + pagerState.currentPageOffsetFraction) }.distinctUntilChanged().collect {
                    val now = android.os.SystemClock.uptimeMillis()
                    if (now - lastTick > 120L) { lastTick = now; haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                }
            }
            Box(Modifier.fillMaxSize().padding(bottom = bottomPad)) {
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize().nestedScroll(edgeHaptic),
                    userScrollEnabled = !overlayOpen,
                    // 预组合相邻 1 页（开始滑动时下一屏已就绪）；3 页均为本地/轻量页面，预组合无网络成本
                    beyondViewportPageCount = 1,
                    pageSpacing = 8.dp,
                    // 吸附：临界阻尼弹簧（无过冲、约 280–320ms）+ 32% 位置阈值，一次最多 1 页
                    flingBehavior = PagerDefaults.flingBehavior(
                        state = pagerState,
                        pagerSnapDistance = PagerSnapDistance.atMost(1),
                        snapAnimationSpec = spring(dampingRatio = 1f, stiffness = Spring.StiffnessMediumLow, visibilityThreshold = 0.0005f),
                        snapPositionalThreshold = 0.32f
                    ),
                    key = { it }
                ) { page ->
                    // v2.0.0 纵深过渡：页面比手指慢 18%（视差）+ 越偏离越淡（alpha -30%）越小（scale -3%）；只改 graphicsLayer，不重组
                    Box(Modifier.fillMaxSize().graphicsLayer {
                        val offset = (pagerState.currentPage - page) + pagerState.currentPageOffsetFraction
                        val ao = kotlin.math.abs(offset).coerceIn(0f, 1f)
                        translationX = -offset * size.width * 0.18f
                        alpha = 1f - ao * 0.30f
                        val sc = 1f - ao * 0.03f
                        scaleX = sc; scaleY = sc
                    }) {
                        // v2.0.0 修订：不再每页各铺一套彩色色斑（三页颜色各不相同 → 观感割裂）；三页共用底层统一的墨黑 + 暖琥珀环境底
                        // SaveableStateHolder：页面滑出组合区（超出相邻 1 页）后被回收时保留其 rememberSaveable 状态（滚动位置等）
                        pageStateHolder.SaveableStateProvider(page) {
                            when (page) {
                                0 -> SearchPage(
                                    app = app, ctrl = ctrl, onNavigateSettings = { goTab(2) },
                                    bottomContentPadding = PaddingValues(0.dp), onRequestQqLogin = { qqLoginOpen = true }
                                )
                                1 -> LibraryPage(app = app, bottomContentPadding = PaddingValues(0.dp), onGoSearch = { goTab(0) })
                                else -> SettingsPage(app = app, bottomContentPadding = PaddingValues(0.dp))
                            }
                        }
                    }
                }
            }
        }

        // 边缘微光（到页边界继续拖动时的 8% 白柔光）
        if (edgeGlow != 0f) {
            val g = edgeGlow
            Box(Modifier.fillMaxSize().padding(bottom = bottomPad).graphicsLayer { this.alpha = kotlin.math.abs(g) }
                .drawWithCache {
                    val w = size.width; val wpx = 90.dp.toPx()
                    val brush = if (g > 0f) Brush.horizontalGradient(listOf(Color.White.copy(alpha = 0.08f), Color.Transparent), startX = 0f, endX = wpx)
                    else Brush.horizontalGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.08f)), startX = w - wpx, endX = w)
                    onDrawWithContent { drawRect(brush) }
                })
        }

        // ---------- 底部：迷你播放条 + 导航栏（v2.0.0：Haze 实时模糊玻璃；v2.3.3：被覆盖层完全盖住时整体隐藏并暂停模糊） ----------
        Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().graphicsLayer { alpha = if (hazePaused) 0f else 1f }) {
            MiniPlayerBar(
                app = app,
                onExpand = { if (current != null) { npMounted = true; openNowPlaying.value = true } },
                // v2.3.3：始终传同一个 hazeState（不因暂停而切换样式/回退静态玻璃），暂停由备用源 + alpha 处理
                haze = if (hazeOn) hazeState else null,
                npDrag = npDrag,
                npDragging = npDragging,
                npVel = npVel,
                onNpDragEnd = { open ->
                    // v2.2.11 补：松手回弹到 0 后卸载拖动期间挂载的页面；打开则交给 visible 路径
                    if (!open) { npMounted = false; npVel.floatValue = 0f }
                }
            )
            Spacer(Modifier.height(8.dp))
            BottomNav(
                pagerState = pagerState, activeDownloads = activeCount,
                onTab = { i -> goTab(i) }, haze = if (hazeOn) hazeState else null
            )
            Spacer(Modifier.height(6.dp))
        }

        // ---------- 详情页覆盖层（专辑 / 歌单 / 榜单 / 歌手 / 本地歌单），覆盖底部导航 ----
        // v2.2.8：详情覆盖层用 ColorOS 风格弹簧转场（进入稍快、返回阻尼更大）
        AnimatedVisibility(
            visible = dnav.detail != null,
            enter = slideInHorizontally(spring(dampingRatio = 0.85f, stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow)) { it } + fadeIn(tween(170)),
            exit = slideOutHorizontally(spring(dampingRatio = 0.9f, stiffness = androidx.compose.animation.core.Spring.StiffnessMedium)) { it } + fadeOut(tween(140))
        ) {
            val tgt = dnav.detail
            if (tgt != null) DetailOverlay(app = app, nav = dnav, target = tgt, onClose = { dnav.close() }, modifier = Modifier.fillMaxSize())
        }
        // ---------- 加入歌单弹层（歌曲行 / 专辑 / 歌单 一键加入本地歌单） ----------
        if (pickerSongs.isNotEmpty()) {
            PlaylistPickerDialog(app = app, songs = pickerSongs, onDismiss = { app.closePlaylistPicker() })
        }

        // ---------- 全屏播放页（从底部上滑展开、下拉收起） ----------
        // v2.2.12：打开全屏播放页时兜底检查一次智能续播（暂停续播/进入播放页等非切歌路径）
        LaunchedEffect(openNowPlaying.value) { if (openNowPlaying.value) app.playback.onNowPlayingOpened() }
        // v2.2.10：拖动迷你条时立即挂载，p 从 npDrag 当前值开始 → 手指拖到哪就露出到哪
        if (npMounted || npDragging.value || openNowPlaying.value) {
            NowPlayingSheet(
                app = app, visible = openNowPlaying.value,
                onCollapse = { openNowPlaying.value = false },
                onOpenQueue = { queueOpen = true },
                onHidden = { npMounted = false; npDrag.floatValue = 0f; npVel.floatValue = 0f },
                npDrag = npDrag,
                npDragging = npDragging.value,
                npVel = npVel
            )
        }
        // ---------- 播放队列抽屉 ----------
        QueueSheet(app = app, visible = queueOpen, onDismiss = { queueOpen = false })

        // ---------- QQ 音乐账号登录（首次切到 QQ账号 来源且未登录时弹出） ----------
        if (qqLoginOpen) com.wxmusic.app.ui.QqLoginDialog(app, onDismiss = { qqLoginOpen = false }, onLoggedIn = {
            if (app.repo.qqLoggedIn()) {
                // v2.3.2：登录成功后结果来自 QQ 账号音源 → 把控制器里的来源也切到 qq_acct（否则结果头/重试/设为默认仍显示旧来源）
                ctrl.selectedSource = com.wxmusic.app.core.Src.QQ_ACCT
                ctrl.searchOnlineFromRecords("qq_acct")
            }
        })

        // ---------- Toast ----------
        ToastHost(
            toast = toastState?.let { ToastData(it.id, it.text, it.isError) },
            onDismiss = { app.clearToast(it) },
            // v2.3.0：Toast 抬到迷你条 + 底部导航之上（原 150dp 在无迷你条时正好压在底部导航上；现在固定留出 迷你条+导航+导航栏 insets）
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 196.dp)
        )

        // ---------- 首次使用：积分说明 ----------
        if (showPointsIntro) {
            ConfirmDialog(
                title = "聚合音乐",
                message = "在线搜索与解析会消耗万象数据 API 的积分（我的歌单、本地文件、QQ音乐账号音源为 0 积分）。",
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
                message = "${def?.label ?: "自动"} · $pts · 先匹配我的歌单（命中 0 积分）",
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

/**
 * 底部导航（v2.0.0 优雅版）：
 * - 一块「滑动玻璃 pill」指示器跟随 pagePos 每帧移动（graphicsLayer.translationX，不重组），松手临界阻尼 spring 吸附；
 * - 每个 Tab 的图标 + 文字固定占位（label 不再条件增删 → 无宽度跳变），图标 scale 0.94→1.06、tint lerp，文字 alpha 0.55→0.96 + 上移 4dp 淡入；
 * - 栏体 Haze 实时模糊（haze != null）或静态玻璃回退；tint 随当前页主色渐变。
 */
@Composable
private fun BottomNav(pagerState: PagerState, activeDownloads: Int, onTab: (Int) -> Unit, haze: HazeState? = null) {
    val shape = RoundedCornerShape(24.dp)
    val pagePos = remember(pagerState) { derivedStateOf { (pagerState.currentPage + pagerState.currentPageOffsetFraction).coerceIn(0f, 2f) } }
    // v2.0.0 修订：栏体恒为中性「烟黑玻璃」+ 统一暖琥珀 pill，不再随页变色（此前棕橙/紫/青三色跳变不协调）
    val active: (Int) -> () -> Float = { i -> { (1f - kotlin.math.abs(pagePos.value - i)).coerceIn(0f, 1f) } }
    var containerW by remember { mutableIntStateOf(0) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val insetPx = with(density) { 6.dp.toPx() }
    val pillInset = with(density) { 7.dp.toPx() }
    val pillH: Float = with(density) { 50.dp.toPx() }
    Box(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(62.dp)
            .then(
                if (haze != null) Modifier.glassHaze(haze, shape, blur = 24.dp, darkAlpha = 0.58f)
                    .border(1.2.dp, GlassTokens.borderBrush, shape).glassHighlight(shape)
                else Modifier.glassBar(shape)
            )
            .onSizeChanged { containerW = it.width }
    ) {
        // 单一玻璃 pill 指示器（位置 = pagePos * 每项宽度；每帧只在 graphicsLayer 里读）
        // v2.0.0 修订：用 CenterStart 容器做垂直居中（此前在 graphicsLayer 里用自身 size 算 translationY=0 → 被顶到左上角、位置发飘）
        val innerW = (containerW - insetPx * 2).coerceAtLeast(1f)
        val itemW = innerW / 3f
        val pillW = (itemW - pillInset * 2).coerceAtLeast(1f)
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
        Box(
            Modifier
                .graphicsLayer {
                    translationX = insetPx + pillInset + pagePos.value * itemW
                }
                .width(with(density) { pillW.toDp() }).height(with(density) { pillH.toDp() })
                .clip(RoundedCornerShape(22.dp))
                .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.15f), Color.White.copy(alpha = 0.04f))))
                .border(1.dp, Color.White.copy(alpha = 0.30f), RoundedCornerShape(22.dp))
                .drawWithCache {
                    val w = size.width; val h = size.height
                    val glow = Brush.radialGradient(listOf(Palette.Accent.copy(alpha = 0.14f), Color.Transparent), center = Offset(w * 0.5f, h * 0.5f), radius = w * 0.7f)
                    val hl = Brush.horizontalGradient(listOf(Color.White.copy(alpha = 0.5f), Color.Transparent), startX = 0f, endX = w * 0.6f)
                    val hlSize = androidx.compose.ui.geometry.Size(w * 0.6f, 1.dp.toPx())
                    onDrawWithContent {
                        drawContent()
                        drawCircle(glow, radius = w * 0.7f, center = Offset(w * 0.5f, h * 0.5f))
                        drawRect(hl, topLeft = Offset(0f, 0f), size = hlSize)
                    }
                }
        )
        }
        Row(Modifier.fillMaxSize().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            NavItem("首页", Icons.Rounded.Search, active(0), Palette.Accent, Modifier.weight(1f)) { onTab(0) }
            NavItem("曲库", Icons.Rounded.LibraryMusic, active(1), Palette.Accent, Modifier.weight(1f), badge = if (activeDownloads > 0) "$activeDownloads" else null) { onTab(1) }
            NavItem("设置", Icons.Rounded.Settings, active(2), Palette.Accent, Modifier.weight(1f)) { onTab(2) }
        }
    }
}

@Composable
private fun NavItem(label: String, icon: ImageVector, activeProvider: () -> Float, color: Color, modifier: Modifier = Modifier, badge: String? = null, onClick: () -> Unit) {
    // active ∈ [0,1]：在 NavItem 自己的组合作用域读取（滑动时只有 3 个轻量 NavItem 重组）
    val active = activeProvider()
    // 品牌一致的暖色：未选中暖灰 → 选中琥珀金（与全局 Accent 统一）
    val tint = lerp(Color(0xFF8E8A84), Color(0xFFFFC46B), active)
    Column(
        modifier = modifier.fillMaxHeight().pressScale(0.94f, true, onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(contentAlignment = Alignment.TopEnd) {
                Icon(
                    icon, label, tint = tint,
                    modifier = Modifier.size(24.dp).graphicsLayer {
                        val sc = 0.94f + 0.12f * active
                        scaleX = sc; scaleY = sc
                        this.alpha = 0.72f + 0.28f * active
                    }
                )
                if (badge != null) {
                    Box(Modifier.clip(CircleShape).background(Palette.Bad).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
                        Text(badge, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Spacer(Modifier.width(5.dp))
            // label 永远占位（不条件增删 → 无宽度跳变）；未选中 alpha 0.55，选中 0.96，并上移 4dp 淡入
            Text(
                label, color = Color.White,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold, fontSize = 13.sp),
                modifier = Modifier.graphicsLayer {
                    this.alpha = 0.55f + 0.41f * active
                    translationY = (1f - active) * 4.dp.toPx()
                }
            )
        }
    }
}
