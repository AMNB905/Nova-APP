package com.am.music.data.local

import android.content.ContentUris
import android.database.ContentObserver
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import com.am.music.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class LocalMusicRepository(private val context: Context) {

    private val _library = MutableStateFlow<Map<String, Song>>(emptyMap())
    private val scanMutex = Mutex()

    @Volatile
    private var invalidationGeneration = 0L

    @Volatile
    private var loadedGeneration = -1L

    private val contentObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            invalidationGeneration++
        }
    }

    init {
        context.applicationContext.contentResolver.registerContentObserver(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            true,
            contentObserver,
        )
    }

    /**
     * 最近一次扫到的本地曲库（按 key 索引），进程内常驻。
     *
     * 以前每个页面（最近听过 / 我喜欢 / 歌单详情）都各自 await 一次 MediaStore，
     * 曲库大的机器上一次扫描就要几百毫秒到几秒，页面就一直停在骨架上——「不能秒开」。
     * 现在扫描只做一次、结果放进这个流：页面先拿空表/旧表立刻出内容，扫完自动补上。
     */
    val library: StateFlow<Map<String, Song>> = _library.asStateFlow()

    /** 当前快照，不触发扫描。没扫过就是空表。 */
    fun snapshot(): Map<String, Song> = _library.value

    /** 需要主动重扫时传 forceRefresh；否则复用未被 MediaStore 改动的有效快照。 */
    suspend fun loadSongs(forceRefresh: Boolean = false): List<Song> = withContext(Dispatchers.IO) {
        scanMutex.withLock {
            if (!forceRefresh && loadedGeneration == invalidationGeneration) {
                return@withLock _library.value.values.toList()
            }
            val scanGeneration = invalidationGeneration
            val projection = arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.ALBUM,
                MediaStore.Audio.Media.ALBUM_ID,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.DATA,
            )
            val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND " +
                "${MediaStore.Audio.Media.DURATION} >= $MIN_DURATION_MS"
            val sortOrder = "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC"

            val songs = mutableListOf<Song>()
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                null,
                sortOrder,
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val albumIdCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
                val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val dataCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val albumId = cursor.getLong(albumIdCol)
                    val artist = cursor.getString(artistCol)
                    songs += Song(
                        id = id.toString(),
                        title = cursor.getString(titleCol) ?: "未知标题",
                        artist = if (artist == null || artist == MediaStore.UNKNOWN_STRING) "未知歌手" else artist,
                        album = cursor.getString(albumCol) ?: "未知专辑",
                        durationMs = cursor.getLong(durationCol),
                        uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id),
                        albumArtUri = ContentUris.withAppendedId(ALBUM_ART_URI, albumId),
                        localPath = cursor.getString(dataCol),
                    )
                }
            }
            _library.value = songs.associateBy { it.key }
            loadedGeneration = scanGeneration
            songs
        }
    }

    /** 还没扫过就先扫一次，扫过直接给快照（给必须在协程里拿一份完整表的调用方用）。 */
    suspend fun ensureLibrary(): Map<String, Song> {
        if (loadedGeneration == invalidationGeneration) return _library.value
        loadSongs()
        return _library.value
    }

    companion object {
        private const val MIN_DURATION_MS = 30_000L
        private val ALBUM_ART_URI: Uri = Uri.parse("content://media/external/audio/albumart")
    }
}
