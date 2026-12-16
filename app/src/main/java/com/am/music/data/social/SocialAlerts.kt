package com.am.music.data.social

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.LruCache
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.am.music.MainActivity
import com.am.music.R
import com.am.music.data.account.FriendRequest
import com.am.music.data.account.SocialNotifyConversation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs
import kotlin.math.min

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

    /** 头像内存缓存：同一个人反复来消息不重复下载。 */
    private val avatarCache = LruCache<String, Bitmap>(32)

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

    /** 私信通知：右侧大图直接用对方头像（0.7.70），拉不到就画一个首字母圆标。 */
    suspend fun notifyChat(conversation: SocialNotifyConversation) {
        if (!canPost()) return
        val username = conversation.peerUsername
        if (username.isBlank()) return
        val text = previewOf(conversation.lastText)
        val icon = avatarOf(conversation.peerAvatar, conversation.displayName)
        val builder = NotificationCompat.Builder(context, CHANNEL_CHAT)
            .setSmallIcon(R.drawable.ic_notif_small)
            .setContentTitle(conversation.displayName)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setLargeIcon(icon)
            .setNumber(conversation.unread)
            .setWhen(conversation.lastTs * 1000L)
            .setShowWhen(true)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setContentIntent(chatIntent(username))
        val id = chatId(username)
        if (!post(id, builder.build())) return
        posted.add(id)
        vibrate()
    }

    fun cancelChat(username: String) {
        if (username.isBlank()) return
        val id = chatId(username)
        manager.cancel(id)
        posted.remove(id)
    }

    suspend fun notifyFriendRequest(request: FriendRequest) {
        if (!canPost()) return
        val name = request.nickname.ifBlank { request.username }
        val icon = avatarOf(request.avatar, name)
        val builder = NotificationCompat.Builder(context, CHANNEL_FRIEND)
            .setSmallIcon(R.drawable.ic_notif_small)
            .setContentTitle("好友申请")
            .setContentText("$name 请求加你为好友")
            .setStyle(NotificationCompat.BigTextStyle().bigText("$name 请求加你为好友"))
            .setLargeIcon(icon)
            .setWhen(request.ts * 1000L)
            .setShowWhen(true)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(friendsIntent())
        val id = friendId(request.fromUid)
        if (!post(id, builder.build())) return
        postedFriends.add(id)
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

    /**
     * 通知大图 = 对方头像（0.7.70）：内存缓存 → 网络下载 → 首字母圆标兜底，
     * 三条路径都裁成圆形，通知栏里看起来就是那个人的头，而不是应用图标。
     */
    private suspend fun avatarOf(url: String, name: String): Bitmap = withContext(Dispatchers.IO) {
        val key = if (url.isBlank()) "letter:$name" else url
        avatarCache.get(key)?.let { return@withContext it }
        val downloaded = if (url.isBlank()) null else runCatching { downloadAvatar(url) }.getOrNull()
        val icon = downloaded?.let { circleCrop(it) } ?: letterAvatar(name)
        avatarCache.put(key, icon)
        icon
    }

    private fun downloadAvatar(url: String): Bitmap? {
        val conn = URL(url).openConnection() as HttpURLConnection
        return try {
            conn.connectTimeout = 4_000
            conn.readTimeout = 4_000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", "Nova/Android")
            conn.inputStream.use { BitmapFactory.decodeStream(it) }
        } finally {
            conn.disconnect()
        }
    }

    /** 居中裁正方形再画成圆。 */
    private fun circleCrop(src: Bitmap): Bitmap {
        val size = ICON_SIZE
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = true }
        val shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val scale = size / min(src.width, src.height).toFloat()
        val matrix = Matrix().apply {
            setScale(scale, scale)
            postTranslate((size - src.width * scale) / 2f, (size - src.height * scale) / 2f)
        }
        shader.setLocalMatrix(matrix)
        paint.shader = shader
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint)
        return out
    }

    /** 没有头像（或下载失败）时画一个带首字母的彩色圆。 */
    private fun letterAvatar(name: String): Bitmap {
        val size = ICON_SIZE
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val hue = (abs(name.hashCode()) % 360).toFloat()
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.HSVToColor(floatArrayOf(hue, 0.42f, 0.72f))
        }
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, bg)
        val fg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = size * 0.46f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        val initial = name.trim().take(1).uppercase().ifBlank { "N" }
        val baseline = size / 2f - (fg.ascent() + fg.descent()) / 2f
        canvas.drawText(initial, size / 2f, baseline, fg)
        return out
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

    /**
     * 发通知的统一出口：canPost() 之后、真正 notify 之前权限可能被系统收回，
     * 这时 notify 会抛 SecurityException，不能让后台轮询服务跟着一起崩。
     */
    @SuppressLint("MissingPermission")
    private fun post(id: Int, notification: Notification): Boolean {
        if (!canPost()) return false
        return runCatching { manager.notify(id, notification) }.isSuccess
    }

    private fun chatId(username: String): Int = 10_000 + (username.lowercase().hashCode() and 0x3FFF)

    private fun friendId(uid: String): Int = 50_000 + (uid.hashCode() and 0x3FFF)

    companion object {
        const val CHANNEL_CHAT = "nova_social_chat"
        const val CHANNEL_FRIEND = "nova_social_friend"
        private const val FRIEND_REQUEST_ID = 9_001
        private const val ICON_SIZE = 192
    }
}
