package com.wxmusic.app.player

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.collect.ImmutableList
import com.wxmusic.app.MainActivity
import com.wxmusic.app.R
import com.wxmusic.app.WxApp

/**
 * 后台播放服务：MediaSessionService + ExoPlayer（由 PlaybackController 持有）。
 * - 通知栏 / 锁屏控制：封面、标题、上一首/播放暂停/下一首、进度拖动
 * - 音频焦点与耳机拔出暂停由 ExoPlayer 的 AudioAttributes(handleAudioFocus) + setHandleAudioBecomingNoisy 处理
 * - 来电打断：音频焦点丢失时 ExoPlayer 自动暂停
 * - 前台保活：播放时由 media3 自动进入前台；暂停后按系统策略保留通知
 * - 会话活动：点击通知/锁屏卡片回到 MainActivity（打开正在播放页）
 */
@UnstableApi
class PlaybackService : MediaSessionService() {

    private var session: MediaSession? = null
    private lateinit var appCtx: WxApp
    private var myStarter: (() -> Unit)? = null

    override fun onCreate() {
        super.onCreate()
        appCtx = application as WxApp
        val controller = appCtx.playback
        // v2.2.3：通知按钮也用队列的 canNext/canPrevious 补命令（DefaultMediaNotificationProvider 只读命令位）
        val provider = WxMediaNotificationProvider(this, controller)
        provider.setSmallIcon(R.drawable.ic_notification_music)
        setMediaNotificationProvider(provider)

        val activityIntent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(MainActivity.EXTRA_OPEN_NOW_PLAYING, true)
        val pi = PendingIntent.getActivity(this, 100, activityIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        // v2.2.1：会话绑定包装 Player（把队列的上一首/下一首映射给系统媒体卡/锁屏/流体云）
        val s = MediaSession.Builder(this, controller.sessionPlayer)
            .setId(SESSION_ID)
            .setSessionActivity(pi)
            .build()
        session = s
        // 必须显式把会话加入本服务：media3 才会创建通知控制器、监听播放状态并弹出/更新媒体通知、在播放时进入前台
        addSession(s)
        val starter = { ensureStarted() }
        myStarter = starter
        controller.serviceStarter = starter
        controller.onPlayerChanged = { /* media3 自动随 Player 状态刷新通知；这里无需额外操作 */ }
    }

    /** 在应用处于前台时（用户点歌/切歌）以 startService 拉起，避免后台启动前台服务的限制 */
    private fun ensureStarted() {
        try {
            startService(Intent(this, PlaybackService::class.java))
        } catch (_: Exception) {
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    /** 进程被系统回收/冻结后尽量由系统重建服务（断点续播快照已持久化，重建后由 PlaybackController 恢复） */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // 仅在“没有在播放”时让系统停止服务；正在播放时保持后台播放（通知栏/锁屏控制继续可用）
        val p = session?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) {
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        // v2.2.3：只释放会话，不释放共享 ExoPlayer（归 PlaybackController/Application 管理，避免划掉任务后再播放无声）
        session?.let { s ->
            runCatching { removeSession(s) }
            runCatching { s.release() }
        }
        session = null
        // v2.3.0 审计 #15：只在仍是本服务安装的 starter 时才清空 —— 否则活动页在 onStart 重新安装的 starter 会被销毁回调抹掉，之后播放不再拉起服务
        if (appCtx.playback.serviceStarter === myStarter) appCtx.playback.serviceStarter = null
        super.onDestroy()
    }

    /**
     * v2.2.3：默认通知构建器只读 `Player.Commands`；这里在生成按钮前把队列的上一首/下一首命令补上，
     * 保证通知栏（以及调用同一 provider 的入口）不会因为 ExoPlayer 只有 1 个 MediaItem 而隐藏按钮。
     */
    private class WxMediaNotificationProvider(
        ctx: android.content.Context,
        private val controller: PlaybackController
    ) : DefaultMediaNotificationProvider(
        ctx,
        NotificationIdProvider { NOTIFICATION_ID },
        CHANNEL_ID,
        R.string.playback_channel_name
    ) {
        override fun getMediaButtons(
            session: MediaSession,
            commands: Player.Commands,
            customLayout: ImmutableList<CommandButton>,
            showPauseButton: Boolean
        ): ImmutableList<CommandButton> {
            val b = Player.Commands.Builder()
            for (i in 0 until commands.size()) b.add(commands.get(i))
            if (controller.canNext()) {
                if (!commands.contains(Player.COMMAND_SEEK_TO_NEXT)) b.add(Player.COMMAND_SEEK_TO_NEXT)
                if (!commands.contains(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)) b.add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
            }
            if (controller.canPrevious()) {
                if (!commands.contains(Player.COMMAND_SEEK_TO_PREVIOUS)) b.add(Player.COMMAND_SEEK_TO_PREVIOUS)
                if (!commands.contains(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)) b.add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
            }
            return super.getMediaButtons(session, b.build(), customLayout, showPauseButton)
        }
    }

    companion object {
        const val CHANNEL_ID = "wx_playback"
        const val NOTIFICATION_ID = 1002
        const val SESSION_ID = "wxmusic_session"
    }
}
