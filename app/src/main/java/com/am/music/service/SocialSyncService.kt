package com.am.music.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.am.music.MainActivity
import com.am.music.R

/**
 * 消息保活服务（0.7.69）。
 *
 * Android 12 起，App 退到后台几秒后就会被「缓存进程冻结」冻住，进程里的
 * [com.am.music.data.social.SocialWatcher] 轮询随之停摆——这就是后台收不到
 * 私信/好友申请通知的原因。这里用一个低优先级前台服务把进程钉在活跃状态，
 * 轮询逻辑仍然只有 SocialWatcher 一份，服务本身不拉数据、不持有 WakeLock。
 *
 * 登录后启动、登出即停；通知渠道是 MIN 级，不响不震，只在通知栏占一行。
 */
class SocialSyncService : Service() {

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification() = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_notif_small)
        .setContentTitle("Nova")
        .setContentText("正在接收私信和好友申请")
        .setPriority(NotificationCompat.PRIORITY_MIN)
        .setOngoing(true)
        .setSilent(true)
        .setShowWhen(false)
        .setContentIntent(
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
        )
        .build()

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "消息同步", NotificationManager.IMPORTANCE_MIN).apply {
                description = "保持后台接收私信与好友申请"
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
            },
        )
    }

    companion object {
        private const val CHANNEL_ID = "nova_social_sync"
        private const val NOTIFICATION_ID = 9_001

        /** 登录状态下拉起保活服务；重复调用无副作用。 */
        fun start(context: Context) {
            runCatching {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, SocialSyncService::class.java),
                )
            }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, SocialSyncService::class.java)) }
        }
    }
}
