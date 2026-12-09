package com.am.music.service

import android.app.Notification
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
 * 登录后启动、登出即停；通知渠道 0.7.70 起设为 IMPORTANCE_NONE，
 * 也就是系统里其实有一条前台通知，但通知栏、锁屏、状态栏都看不到它。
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
        .setPriority(NotificationCompat.PRIORITY_LOW)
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

    /**
     * 0.7.70 起这条通知对用户完全不可见（渠道 IMPORTANCE_NONE）：
     * 前台服务是系统强制要的，但没必要在通知栏占一行「正在接收…」。
     * 0.7.69 用过的可见渠道顺手删掉，免得升级后还留着。
     */
    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        runCatching { nm.deleteNotificationChannel(LEGACY_CHANNEL_ID) }
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "后台消息保活", NotificationManager.IMPORTANCE_NONE).apply {
                description = "不显示通知，仅用于保持后台接收私信与好友申请"
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
                lockscreenVisibility = Notification.VISIBILITY_SECRET
            },
        )
    }

    companion object {
        private const val CHANNEL_ID = "nova_social_sync_quiet"
        private const val LEGACY_CHANNEL_ID = "nova_social_sync"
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
