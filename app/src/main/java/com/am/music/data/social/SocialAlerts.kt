package com.am.music.data.social

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.am.music.MainActivity
import com.am.music.R
import com.am.music.data.account.FriendRequest
import com.am.music.data.account.SocialNotifyConversation

/**
 * 私信 / 好友申请的系统通知（0.7.67）。
 *
 * 没有推送通道，所以这是「本地轮询发现新消息 → 本地发通知」：
 * 通知走各自的渠道（重要度高、能横幅），震动用 Vibrator 直接打，
 * 不依赖渠道开关，夜里手机静音时也能感觉到一下。
 */
class SocialAlerts(private val context: Context) {

    private val manager = NotificationManagerCompat.from(context)

    /** 自己发过的通知 id；登出/清空时只撤这些，别碰播放器那条前台通知。 */
    private val posted = java.util.Collections.synchronizedSet(mutableSetOf<Int>())
    private val postedFriends = java.util.Collections.synchronizedSet(mutableSetOf<Int>())

    fun ensureChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_CHAT, "私信消息", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "好友私聊的新消息"
                enableVibration(false)
                enableLights(true)
                lightColor = 0xFF7C6CF0.toInt()
                setShowBadge(true)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_FRIEND, "好友申请", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "有人请求加你为好友"
                enableVibration(false)
                enableLights(true)
                lightColor = 0xFF7C6CF0.toInt()
                setShowBadge(true)
            },
        )
    }

    fun canPost(): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return manager.areNotificationsEnabled()
    }

    fun notifyChat(conversation: SocialNotifyConversation) {
        if (!canPost()) return
        val username = conversation.peerUsername
        if (username.isBlank()) return
        val text = previewOf(conversation.lastText)
        val builder = NotificationCompat.Builder(context, CHANNEL_CHAT)
            .setSmallIcon(R.drawable.ic_notif_small)
            .setContentTitle(conversation.displayName)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setNumber(conversation.unread)
            .setWhen(conversation.lastTs * 1000L)
            .setShowWhen(true)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setContentIntent(chatIntent(username))
        val id = chatId(username)
        manager.notify(id, builder.build())
        posted.add(id)
        vibrate()
    }

    fun cancelChat(username: String) {
        if (username.isBlank()) return
        val id = chatId(username)
        manager.cancel(id)
        posted.remove(id)
    }

    fun notifyFriendRequest(request: FriendRequest) {
        if (!canPost()) return
        val name = request.nickname.ifBlank { request.username }
        val builder = NotificationCompat.Builder(context, CHANNEL_FRIEND)
            .setSmallIcon(R.drawable.ic_notif_small)
            .setContentTitle("好友申请")
            .setContentText("$name 请求加你为好友")
            .setStyle(NotificationCompat.BigTextStyle().bigText("$name 请求加你为好友"))
            .setWhen(request.ts * 1000L)
            .setShowWhen(true)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(friendsIntent())
        manager.notify(friendId(request.fromUid), builder.build())
        postedFriends.add(friendId(request.fromUid))
        vibrate()
    }

    fun cancelFriendRequest(fromUid: String) {
        if (fromUid.isBlank()) return
        val id = friendId(fromUid)
        manager.cancel(id)
        posted.remove(id)
        postedFriends.remove(id)
    }

    /** 只撤好友申请那几条，不动私信和播放器。 */
    fun cancelAllFriendRequests() {
        postedFriends.toList().forEach { manager.cancel(it) }
        postedFriends.clear()
    }

    fun cancelAllSocial() {
        posted.toList().forEach { manager.cancel(it) }
        posted.clear()
        postedFriends.clear()
    }

    private fun previewOf(raw: String): String = when {
        raw.isBlank() -> "发来一条新消息"
        raw.length > 80 -> raw.take(80) + "…"
        else -> raw
    }

    private fun chatIntent(username: String): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_OPEN_CHAT, username)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            chatId(username),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun friendsIntent(): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_OPEN_FRIENDS, true)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            FRIEND_REQUEST_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun vibrate() {
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Vibrator::class.java)
            } ?: return
            if (!vibrator.hasVibrator()) return
            vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 90, 70, 90), -1))
        }
    }

    private fun chatId(username: String): Int = 10_000 + (username.lowercase().hashCode() and 0x3FFF)

    private fun friendId(uid: String): Int = 50_000 + (uid.hashCode() and 0x3FFF)

    companion object {
        const val CHANNEL_CHAT = "nova_social_chat"
        const val CHANNEL_FRIEND = "nova_social_friend"
        private const val FRIEND_REQUEST_ID = 9_001
    }
}
