package com.am.music.data.float3d

import android.content.Context
import android.content.SharedPreferences

/**
 * 3D 悬浮窗（桌面悬浮迷你播放器）的开关、位置与收起状态。
 *
 * 和悬浮歌词一样独立一份 SharedPreferences：服务在 App 退到后台时仍在跑，
 * 设置页也要读写，直接读盘最省心；进程被回收重建后能回到用户拖到的位置。
 */
object Float3DPrefs {

    private const val PREFS = "ammusic_float3d"
    private const val KEY_ON = "f3_on"
    private const val KEY_X = "f3_x"
    private const val KEY_Y = "f3_y"
    private const val KEY_COLLAPSED = "f3_collapsed"

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ON, false)

    fun setEnabled(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_ON, on).apply()
    }

    /** -1 表示还没拖过，服务按「右上角留出状态栏」摆。 */
    fun x(context: Context): Int = prefs(context).getInt(KEY_X, -1)

    fun y(context: Context): Int = prefs(context).getInt(KEY_Y, -1)

    fun setPosition(context: Context, x: Int, y: Int) {
        prefs(context).edit().putInt(KEY_X, x).putInt(KEY_Y, y).apply()
    }

    /** 收起成一颗小球时也记住，下次开窗还是球，不用重新收一遍。 */
    fun isCollapsed(context: Context): Boolean = prefs(context).getBoolean(KEY_COLLAPSED, false)

    fun setCollapsed(context: Context, collapsed: Boolean) {
        prefs(context).edit().putBoolean(KEY_COLLAPSED, collapsed).apply()
    }
}
