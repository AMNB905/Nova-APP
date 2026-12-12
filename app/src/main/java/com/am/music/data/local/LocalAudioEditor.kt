package com.am.music.data.local

import android.app.PendingIntent
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.am.music.data.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 系统弹的「允许修改/删除这些文件？」窗口。
 *
 * Android 10 起，App 不能直接改别的 App（或系统扫描进来的）媒体文件，
 * 必须由一个系统 Activity 拿到用户同意。同意窗口只能由 Activity 拉起，
 * 所以这里把 IntentSender 交给界面层，界面层再挂 ActivityResultLauncher。
 */
object MediaRequests {

    data class Pending(
        val sender: IntentSender,
        val onGranted: () -> Unit,
        val onDenied: (() -> Unit)? = null,
    )

    private val _pending = MutableStateFlow<Pending?>(null)
    val pending: StateFlow<Pending?> = _pending.asStateFlow()

    fun request(sender: IntentSender, onGranted: () -> Unit, onDenied: (() -> Unit)? = null) {
        _pending.value = Pending(sender, onGranted, onDenied)
    }

    fun take(): Pending? {
        val current = _pending.value ?: return null
        _pending.value = null
        return current
    }

    fun clear() {
        _pending.value = null
    }
}

/**
 * 本机音乐的改名 / 删除。
 *
 * 两条路：
 * - 直接改：文件是 App 自己写进去的（比如从「保存到手机」导出的），系统不拦；
 * - 走确认：别的 App 放进来或系统扫描到的，抛 `RecoverableSecurityException` 或需要
 *   `createWriteRequest` / `createDeleteRequest` 的批量授权，用户点过同意才动得了。
 */
class LocalAudioEditor(private val context: Context) {

    private val resolver = context.applicationContext.contentResolver
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun uriOf(song: Song): Uri =
        song.id.toLongOrNull()
            ?.let { ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, it) }
            ?: song.uri

    /**
     * 改名。成功 / 已交给系统确认都算「已处理」，返回给界面决定提示什么。
     */
    suspend fun rename(song: Song, newTitle: String, onDone: (Boolean) -> Unit) = withContext(Dispatchers.IO) {
        val title = newTitle.trim()
        if (title.isEmpty()) {
            onDone(false)
            return@withContext
        }
        val uri = uriOf(song)
        val ext = (song.localPath ?: "").substringAfterLast('.', "")
        val displayName = if (ext.isEmpty()) title else "$title.$ext"
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Audio.Media.TITLE, title)
        }

        if (tryUpdate(uri, values)) {
            onDone(true)
            return@withContext
        }
        val sender = writeRequest(listOf(uri)) ?: fallbackSender(uri, values, onDone)
        if (sender == null) {
            onDone(false)
            return@withContext
        }
        MediaRequests.request(
            sender = sender,
            onGranted = {
                scope.launch {
                    val ok = tryUpdate(uri, values)
                    onDone(ok)
                }
            },
            onDenied = { onDone(false) },
        )
    }

    /**
     * 批量删除。系统只弹一次确认，全部一起处理。
     */
    suspend fun delete(songs: List<Song>, onDone: (Int, Int) -> Unit) = withContext(Dispatchers.IO) {
        if (songs.isEmpty()) {
            onDone(0, 0)
            return@withContext
        }
        val uris = songs.map(::uriOf)

        // 先直接试：自己写进去的文件不用问
        val (doneNow, blocked) = partitionDelete(songs, uris)
        if (blocked.isEmpty()) {
            onDone(doneNow, 0)
            return@withContext
        }

        val sender = deleteRequest(blocked.map(::uriOf)) ?: run {
            onDone(doneNow, blocked.size)
            return@withContext
        }
        MediaRequests.request(
            sender = sender,
            onGranted = {
                scope.launch(Dispatchers.IO) {
                    var ok = 0
                    blocked.forEach { song ->
                        val deleted = runCatching { resolver.delete(uriOf(song), null, null) > 0 }
                            .getOrDefault(false)
                        if (deleted) ok++
                    }
                    onDone(doneNow + ok, blocked.size - ok)
                }
            },
            onDenied = { onDone(doneNow, blocked.size) },
        )
    }

    // ------------------------------------------------------------------ 内部

    private fun partitionDelete(songs: List<Song>, uris: List<Uri>): Pair<Int, List<Song>> {
        var ok = 0
        val blocked = mutableListOf<Song>()
        songs.forEachIndexed { index, song ->
            val deleted = runCatching { resolver.delete(uris[index], null, null) > 0 }
                .getOrDefault(false)
            if (deleted) ok++ else blocked += song
        }
        return ok to blocked
    }

    private fun tryUpdate(uri: Uri, values: ContentValues): Boolean =
        runCatching { resolver.update(uri, values, null, null) > 0 }.getOrDefault(false)

    /** Android 11+：一次授权一组写操作（系统确认窗）。 */
    private fun writeRequest(uris: List<Uri>): IntentSender? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return runCatching {
            MediaStore.createWriteRequest(resolver, uris).intentSender
        }.getOrNull()
    }

    private fun deleteRequest(uris: List<Uri>): IntentSender? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            // Android 10：单文件被拦时异常里自带确认窗，拿第一个去问
            return null
        }
        return runCatching { MediaStore.createDeleteRequest(resolver, uris).intentSender }.getOrNull()
    }

    /**
     * Android 10 的兜底：直接改一次，把 `RecoverableSecurityException` 里的确认窗捞出来。
     * 拿不到就返回 null，由调用方报失败。
     */
    private fun fallbackSender(uri: Uri, values: ContentValues, onDone: (Boolean) -> Unit): IntentSender? {
        val exception = runCatching { resolver.update(uri, values, null, null) }.exceptionOrNull()
        val intentSender = (exception as? android.app.RecoverableSecurityException)
            ?.userAction
            ?.actionIntent
            ?.let { pending: PendingIntent -> pending.intentSender }
        if (intentSender == null && exception != null) onDone(false)
        return intentSender
    }
}
