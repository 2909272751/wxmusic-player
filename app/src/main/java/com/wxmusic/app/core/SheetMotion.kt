package com.wxmusic.app.core

/**
 * 全屏播放页下拉收起 / 开合过渡的纯数值逻辑（v1.8.0，JVM 单测覆盖）：
 * p ∈ [0,1]：1 = 完全展开（在屏幕原位），0 = 完全收起（在屏幕下方 heightPx 处）。
 * - 位移/缩放/圆角/透明度都是 p 的连续函数且对 p 先 clamp：任何输入都产出合法值（不会出现负 padding/负透明度）
 * - 松手吸附：下拉超过 35% 高度（p < 0.65）或 向下速度 > 1200 px/s → 收起；否则回弹展开
 */
object SheetMotion {
    const val COLLAPSE_FRACTION = 0.65f
    const val COLLAPSE_VELOCITY = 1200f
    const val MIN_SCALE = 0.93f
    const val CORNER_DP = 26f
    const val SWIPE_UP_TO_LYRICS_VELOCITY = -500f

    fun clamp(p: Float): Float = if (p.isNaN()) 0f else p.coerceIn(0f, 1f)
    /** 向下拖 dragPx（正=向下）后的新 p */
    fun dragTo(p: Float, dragPx: Float, heightPx: Float): Float = clamp(p - dragPx / heightPx.coerceAtLeast(1f))
    /** 松手：按位移比例或向下速度决定是否收起 */
    fun shouldCollapse(p: Float, velocityY: Float): Boolean = clamp(p) < COLLAPSE_FRACTION || velocityY > COLLAPSE_VELOCITY
    /** 上滑（较快）是否切到歌词 */
    fun isSwipeUpToLyrics(velocityY: Float, p: Float): Boolean = velocityY < SWIPE_UP_TO_LYRICS_VELOCITY && clamp(p) > 0.9f
    fun translationY(p: Float, heightPx: Float): Float = (1f - clamp(p)) * heightPx
    fun scale(p: Float): Float = 1f - (1f - clamp(p)) * (1f - MIN_SCALE)
    fun alpha(p: Float): Float = clamp(p)
    fun cornerDp(p: Float): Float = (1f - clamp(p)) * CORNER_DP
}
