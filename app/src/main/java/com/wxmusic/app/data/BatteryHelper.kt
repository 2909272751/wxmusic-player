package com.wxmusic.app.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

/**
 * 电池优化白名单（忽略电池优化 / 后台无限制）辅助：
 * - isExempt：PowerManager.isIgnoringBatteryOptimizations
 * - requestIntent：ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS（系统弹「允许 聚合音乐 忽略电池优化？」）
 * - listIntent / appDetailsIntent：电池优化列表、应用信息页（厂商 ROM 的设置兜底）
 */
object BatteryHelper {
    fun isExempt(ctx: Context): Boolean = runCatching {
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        pm.isIgnoringBatteryOptimizations(ctx.packageName)
    }.getOrDefault(false)

    fun requestIntent(ctx: Context): Intent =
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))

    fun listIntent(): Intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)

    fun appDetailsIntent(ctx: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))

    fun vendor(): String = Build.MANUFACTURER.orEmpty()

    /** 优先弹系统「忽略电池优化」授权；无对应界面/被 ROM 拒绝时退回电池优化列表。返回是否成功打开任一界面 */
    fun openRequest(ctx: Context): Boolean {
        if (start(ctx, requestIntent(ctx))) return true
        return start(ctx, listIntent())
    }

    fun start(ctx: Context, intent: Intent): Boolean = runCatching {
        ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess
}
