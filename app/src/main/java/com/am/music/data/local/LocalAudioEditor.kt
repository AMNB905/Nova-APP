package com.am.music.data.local

import android.Manifest
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.am.music.data.model.Song
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * 系统弹的「允许修改/删除这些文件？」窗口。
 *
 * Android 10 起，App 不能直接改别的 App（或系统扫描进来的）媒体文件，
 * 必须由一个系统 Activity 拿到用户同意。同意窗口只能由 Activity 拉起，
 * 所以这里把 IntentSender 交给界面层，界面层挂了 launcher 之后回 [answer]。
 *
 * 关键点是 **挂起**：调用方 `await` 用户的选择，再决定要不要重试、要不要问下一个。
 * 早先那版把回调堆在 Flow 里，Android 10 一次只能批一个文件，第二个就没人问了。
 */
object MediaRequests {

    private val _pending = MutableStateFlow<IntentSender?>(null)
    val pending: StateFlow<IntentSender?> = _pending.asStateFlow()

    private var waiting: CompletableDeferred<Boolean>? = null

    /** 拉起确认窗并等用户点完；返回是否同意。 */
    suspend fun ask(sender: IntentSender): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        waiting = deferred
        _pending.value = sender
        return try {
            deferred.await()
        } finally {
            _pending.value = null
        }
    }

    fun answer(granted: Boolean) {
        waiting?.let { if (!it.isCompleted) it.complete(granted) }
        waiting = null
        _pending.value = null
    }
}

/**
 * 本机音乐的改名 / 删除。
 *
 * 三种情况：
 * - 文件是 App 自己写进去的（「保存到手机」导出的），直接改，系统不问；
 * - Android 11+ 是别人的文件：一次性 `createDeleteRequest` 批量问一次；
 * - Android 10 没有批量接口，只能一个文件一个确认窗，所以按顺序挨个问。
 *
 * 另外，动媒体库里的文件必须先有「音乐和音频」读取权限，否则连请求都发不出去。
 */
class LocalAudioEditor(private val context: Context) {

    private val resolver: ContentResolver = context.applicationContext.contentResolver

    data class Report(
        val deleted: Int,
        val failed: Int,
        val cancelled: Boolean = false,
        val hint: String? = null,
    )

    companion object {
        fun audioPermission(): String =
            if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
            else Manifest.permission.READ_EXTERNAL_STORAGE

        fun hasAudioPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, audioPermission()) ==
                PackageManager.PERMISSION_GRANTED
    }

    // ------------------------------------------------------------------ 删除

    /**
     * 批量删除。每一首要么删掉，要么给出原因；用户中途点「不允许」就停下，
     * 已经删掉的保留，剩下的报「已取消」——那和「系统不允许」对用户是两回事。
     */
    suspend fun delete(songs: List<Song>): Report = withContext(Dispatchers.IO) {
        if (songs.isEmpty()) return@withContext Report(0, 0)
        if (Build.VERSION.SDK_INT < 29 && !hasLegacyWrite()) {
            return@withContext Report(0, songs.size, hint = "没有存储权限，先去设置里允许")
        }

        var deleted = 0
        val blocked = mutableListOf<Song>()
        songs.forEach { song ->
            if (directDelete(song)) deleted++ else blocked += song
        }
        if (blocked.isEmpty()) return@withContext Report(deleted, 0)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val uris = blocked.mapNotNull(::uriOf)
            val sender = runCatching {
                MediaStore.createDeleteRequest(resolver, uris).intentSender
            }.getOrNull()
                ?: return@withContext Report(
                    deleted,
                    blocked.size,
                    hint = "系统没接受删除请求，可能是权限被关了",
                )
            if (!MediaRequests.ask(sender)) {
                return@withContext Report(deleted, blocked.size, cancelled = true)
            }
            blocked.forEach { if (directDelete(it)) deleted++ }
            val failed = songs.size - deleted
            return@withContext Report(
                deleted = deleted,
                failed = failed,
                hint = if (failed > 0) "同意后仍有 $failed 首被占用或已不存在" else null,
            )
        }

        // Android 10：一次一个确认窗，串行问完
        var cancelled = false
        blocked.forEach { song ->
            if (cancelled) return@forEach
            val sender = recoverSender(song) ?: return@forEach
            if (!MediaRequests.ask(sender)) {
                cancelled = true
                return@forEach
            }
            if (directDelete(song)) deleted++
        }
        val failed = songs.size - deleted
        Report(
            deleted = deleted,
            failed = failed,
            cancelled = cancelled,
            hint = if (!cancelled && failed > 0) "$failed 首没删掉，可能已被其它 App 占用" else null,
        )
    }

    // ------------------------------------------------------------------ 改名

    /** 改名（含磁盘文件名）。成功返回 true；用户拒绝返回 false。 */
    suspend fun rename(song: Song, newTitle: String): Boolean = withContext(Dispatchers.IO) {
        val title = newTitle.trim()
        if (title.isEmpty()) return@withContext false
        val uri = uriOf(song) ?: return@withContext false
        val ext = (song.localPath ?: "").substringAfterLast('.', "")
        val displayName = if (ext.isEmpty() || ext.length > 5) title else "$title.$ext"
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Audio.Media.TITLE, title)
        }

        if (tryUpdate(uri, values)) return@withContext true

        // Android 11+ 的写授权；Android 10 从异常里捞确认窗
        val sender = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                MediaStore.createWriteRequest(resolver, listOf(uri)).intentSender
            }.getOrNull()
        } else {
            null
        } ?: recoverUpdateSender(uri, values)

        if (sender == null) return@withContext false
        if (!MediaRequests.ask(sender)) return@withContext false
        tryUpdate(uri, values)
    }

    // ------------------------------------------------------------------ 内部

    private fun uriOf(song: Song): Uri? =
        song.id.toLongOrNull()
            ?.let { ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, it) }
            ?: song.uri

    private fun directDelete(song: Song): Boolean {
        val uri = uriOf(song) ?: return false
        val removed = runCatching { resolver.delete(uri, null, null) > 0 }.getOrDefault(false)
        return removed || stillMissing(uri)
    }

    /** 有些机型 delete 返回 0 但其实已经删了，按「已经查不到这一行」也算成功。 */
    private fun stillMissing(uri: Uri): Boolean = runCatching {
        resolver.query(uri, arrayOf(MediaStore.Audio.Media._ID), null, null, null)
            ?.use { cursor -> !cursor.moveToFirst() }
            ?: false
    }.getOrDefault(false)

    private fun tryUpdate(uri: Uri, values: ContentValues): Boolean =
        runCatching { resolver.update(uri, values, null, null) > 0 }.getOrDefault(false)

    /** Android 10：删一次，把 `RecoverableSecurityException` 里的确认窗捞出来。 */
    private fun recoverSender(song: Song): IntentSender? {
        // RecoverableSecurityException 是 Android 10 才有的类，低版本直接走不到这一步
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val uri = uriOf(song) ?: return null
        val error = runCatching { resolver.delete(uri, null, null) }.exceptionOrNull() ?: return null
        return (error as? android.app.RecoverableSecurityException)
            ?.userAction
            ?.actionIntent
            ?.intentSender
    }

    private fun recoverUpdateSender(uri: Uri, values: ContentValues): IntentSender? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val error = runCatching { resolver.update(uri, values, null, null) }.exceptionOrNull() ?: return null
        return (error as? android.app.RecoverableSecurityException)
            ?.userAction
            ?.actionIntent
            ?.intentSender
    }

    private fun hasLegacyWrite(): Boolean =
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_EXTERNAL_STORAGE,
        ) == PackageManager.PERMISSION_GRANTED
}
