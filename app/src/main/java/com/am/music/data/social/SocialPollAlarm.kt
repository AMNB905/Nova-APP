package com.am.music.data.social

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.am.music.AMMusicApp

/**
 * 后台消息唤醒（0.7.71）。
 *
 * 0.7.69/0.7.70 用的是前台服务保活，但前台服务必须有通知：MIN 级会占一行、隐藏渠道又会被
 * 部分 ROM 直接干掉，两个要求（不显示通知 + 后台照样收到）互相打架。
 *
 * 现在换成系统闹钟：每 60 秒唤醒一次进程，进程一起来 [SocialWatcher] 就顺势轮询一遍，
 * 有新的私信/好友申请立刻发通知；通知栏一条都不占。Doze 下系统会把唤醒压到大约 9 分钟一次，
 * 这是系统的硬限制，任何 App 都绕不过。
 */
object SocialPollAlarm {

    const val ACTION_POLL = "com.am.music.action.SOCIAL_POLL"

    /** 正常状态下的唤醒间隔。 */
    private const val INTERVAL_MS = 60_000L

    /** 登录后开始；重复调用只会把下一次唤醒时间往后推，不会排两条。 */
    fun schedule(context: Context) = scheduleNext(context, INTERVAL_MS)

    fun cancel(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        runCatching { am.cancel(pendingIntent(context)) }
    }

    /**
     * 排下一次唤醒。
     * 能拿精确闹钟权限就用 exact（准点），拿不到就退成 non-exact——
     * 系统会在这附近几十秒到几分钟内叫醒我们，够用来收消息了。
     */
    fun scheduleNext(context: Context, delayMs: Long = INTERVAL_MS) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val at = System.currentTimeMillis() + delayMs.coerceAtLeast(10_000L)
        val pi = pendingIntent(context)
        runCatching {
            val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
            if (exact) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            }
        }
    }

    private fun pendingIntent(context: Context): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            Intent(context, SocialPollReceiver::class.java).setAction(ACTION_POLL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private const val REQUEST_CODE = 7301
}

/**
 * 闹钟到点 / 开机 / 装完新包 都走这里：
 * 先把下一次排好，再让轮询器立刻拉一遍（进程刚起来时它自己的循环也会拉，重复一次无害，
 * 因为去重靠的是本地记下的 lastTs）。
 */
class SocialPollReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? AMMusicApp ?: return
        if (app.container.accountManager.session.value == null) {
            SocialPollAlarm.cancel(context)
            return
        }
        SocialPollAlarm.scheduleNext(context)
        if (intent.action == SocialPollAlarm.ACTION_POLL) {
            runCatching { app.container.socialWatcher.pollNow() }
        }
    }
}
