package com.am.music.ui.playlists

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.am.music.AppContainer
import com.am.music.data.db.PlaylistWithCount
import com.am.music.data.model.OnlinePlatform
import com.am.music.data.online.LinkResolver
import com.am.music.data.online.PlaylistLinkParser
import com.am.music.data.online.PlaylistLinkResult
import com.am.music.data.playlist.PlaylistCovers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 导入时一页取多少首：够快（几百毫秒）又不至于把请求打太碎。 */
private const val IMPORT_PAGE_SIZE = 200

data class PlaylistsUiState(
    val playlists: List<PlaylistWithCount> = emptyList(),
    val favoriteCount: Int = 0,
    val recentCount: Int = 0,
    /** 首次从库里读到之前为 true：这段时间铺骨架，避免先闪一屏「还没歌单」。 */
    val isLoading: Boolean = true,
)

/**
 * 导入进度。
 *
 * 三步都要有话说：认链接 → 取歌单 → 写库。用户一贯讨厌「点了没反应」，
 * 742 首的歌单取一次要几秒，只给一个转圈是不够的。
 */
data class ImportState(
    val running: Boolean = false,
    val step: String = "",
    val error: String? = null,
    val done: String? = null,
    /** 歌单封面：取到歌单之后才有，用来把进度画成一叠真封面。 */
    val coverUrl: String? = null,
    /** 歌单里前几首的封面：铺在歌单封面两侧，随每页取回往前滚。 */
    val songCovers: List<String> = emptyList(),
    /** 已经攒到手的曲目数。 */
    val songCount: Int = 0,
    /** 歌单标称总曲数：>0 时进度条走确定进度，=0 时退回不定态。 */
    val total: Int = 0,
) {
    val active: Boolean get() = running || error != null || done != null

    /** 0..1，总数还未知时给 0。 */
    val progress: Float
        get() = if (total > 0) (songCount.toFloat() / total).coerceIn(0f, 1f) else 0f
}

class PlaylistsViewModel(private val container: AppContainer) : ViewModel() {

    private val _uiState = MutableStateFlow(PlaylistsUiState())
    val uiState: StateFlow<PlaylistsUiState> = _uiState.asStateFlow()

    private val _importState = MutableStateFlow(ImportState())
    val importState: StateFlow<ImportState> = _importState.asStateFlow()

    private var importJob: Job? = null

    init {
        viewModelScope.launch {
            // 墙上的「N 首」必须和点进去看到的一致：直接数解析后的列表，
            // 不再数库里那些「文件已经不在、列表会静默丢掉」的原始行。
            val library = container.localMusicRepository.loadSongs().associateBy { it.key }
            combine(
                container.playlistRepository.observePlaylists(),
                container.favoritesRepository.observeSongs(library),
                container.recentlyPlayedRepository.observeSongs(library),
            ) { playlists, favorites, recent ->
                PlaylistsUiState(
                    playlists = playlists,
                    favoriteCount = favorites.size,
                    recentCount = recent.size,
                )
            }.collect { _uiState.value = it.copy(isLoading = false) }
        }
    }

    fun create(name: String) {
        viewModelScope.launch { container.playlistRepository.create(name) }
    }

    fun rename(playlistId: Long, name: String) {
        viewModelScope.launch { container.playlistRepository.rename(playlistId, name) }
    }

    fun delete(playlistId: Long) {
        val coverPath = _uiState.value.playlists.firstOrNull { it.id == playlistId }?.coverPath
        viewModelScope.launch {
            // 这个歌单曾同步到云端：删之前记墓碑，下次同步带给服务端，防止并集复活
            container.accountManager.cloudIdFor(playlistId)?.let { cloudId ->
                container.accountManager.recordCloudPlaylistDeletion(cloudId)
            }
            container.playlistRepository.delete(playlistId)
            withContext(Dispatchers.IO) { PlaylistCovers.remove(coverPath) }
        }
    }

    /**
     * 换封面：先把选中的图拷进私有目录缩成 1200px 的 jpg，成功才写库。
     * 失败（图读不出来、空间不足）就什么都不改，界面还挂着原来的封面。
     */
    fun setCover(playlistId: Long, bitmap: Bitmap) {
        viewModelScope.launch {
            val path = withContext(Dispatchers.IO) {
                PlaylistCovers.saveBitmap(container.appContext, playlistId, bitmap)
            } ?: return@launch
            container.playlistRepository.setCover(playlistId, path)
            withContext(Dispatchers.IO) { bitmap.recycle() }
        }
    }

    /** 恢复默认：库里置空，顺手把那张图删掉。 */
    fun clearCover(playlistId: Long, path: String?) {
        viewModelScope.launch {
            container.playlistRepository.setCover(playlistId, null)
            withContext(Dispatchers.IO) { PlaylistCovers.remove(path) }
        }
    }

    /**
     * 从一段分享文案导入歌单。
     *
     * 整段文案直接进来也行（分享文案里混着一堆表情和推广），[PlaylistLinkParser] 只挑第一条链接。
     * 二维码识别出来的也是这里进——QQ 卡片二维码里是短链，先展开再解析。
     */
    fun importFromLink(raw: String) {
        importJob?.cancel()
        importJob = viewModelScope.launch {
            when (val parsed = PlaylistLinkParser.parse(raw)) {
                is PlaylistLinkResult.Failed ->
                    _importState.value = ImportState(error = parsed.message)

                is PlaylistLinkResult.Ok -> loadAndSave(parsed.platform, parsed.id)

                is PlaylistLinkResult.ShortLink -> {
                    _importState.value = ImportState(running = true, step = "链接是短链，正在展开…")
                    val finalUrl = runCatching { LinkResolver.resolve(parsed.url) }.getOrNull()
                    if (finalUrl == null) {
                        _importState.value = ImportState(
                            error = "短链没能展开（网络不通，或者链接已失效）。把歌单打开后重新「复制链接」再试。",
                        )
                        return@launch
                    }
                    when (val again = PlaylistLinkParser.parse(finalUrl)) {
                        is PlaylistLinkResult.Ok -> loadAndSave(again.platform, again.id)
                        else -> _importState.value = ImportState(
                            error = "短链展开后认不出歌单。请在歌单页点「分享 → 复制链接」，用那条完整链接。",
                        )
                    }
                }
            }
        }
    }

    /**
     * 取歌单 → 写本地。
     *
     * 网易云走「先要头、再按页取」：头一次请求几百毫秒，封面、歌名、总曲数立刻能画出来；
     * 之后每页 200 首，取回一页就把进度和两侧封面往前推一格。742 首的歌单从「干等一分钟」
     * 变成「封面先亮、数字一直在涨」，失败也只在真的取不到时才报。
     * QQ 的详情接口本来就一次给全量，维持原样。
     */
    private suspend fun loadAndSave(platform: OnlinePlatform, playlistId: String) {
        _importState.value = ImportState(running = true, step = "正在读取${platform.label}歌单…")

        if (platform == OnlinePlatform.NETEASE) {
            val head = runCatching {
                container.onlineMusicRepository.playlistHead(playlistId, platform)
            }.getOrNull()
            if (head?.meta != null || !head?.previewSongs.isNullOrEmpty()) {
                val meta = head.meta
                val collected = head.previewSongs.toMutableList()
                var total = meta?.trackCount ?: 0
                val title = meta?.name ?: "歌单"
                _importState.value = ImportState(
                    running = true,
                    step = "正在读取「$title」",
                    coverUrl = meta?.coverUrl,
                    songCovers = coversOf(collected),
                    songCount = collected.size,
                    total = total,
                )
                var offset = collected.size
                while (total <= 0 || offset < total) {
                    currentCoroutineContext().ensureActive()
                    val page = runCatching {
                        container.onlineMusicRepository.playlistSongPage(
                            playlistId,
                            platform,
                            offset,
                            IMPORT_PAGE_SIZE,
                        )
                    }.getOrNull()
                    if (page == null || page.songs.isEmpty()) break
                    if (page.trackCount > total) total = page.trackCount
                    collected += page.songs
                    offset += page.songs.size
                    _importState.value = ImportState(
                        running = true,
                        step = "已取 ${collected.size} / ${maxOf(total, collected.size)} 首",
                        coverUrl = meta?.coverUrl,
                        songCovers = coversOf(collected),
                        songCount = collected.size,
                        total = total,
                    )
                    if (page.songs.size < IMPORT_PAGE_SIZE) break
                }
                if (collected.isNotEmpty()) {
                    finishImport(
                        songs = collected,
                        rawName = meta?.name,
                        coverUrl = meta?.coverUrl,
                        trackCount = maxOf(total, collected.size),
                    )
                    return
                }
                // 一首都没取到：继续走下面的全量取法，让失败分支给出原因
            }
        }

        val bundle = runCatching {
            container.onlineMusicRepository.playlistBundle(playlistId, platform)
        }.getOrNull()

        if (bundle == null) {
            _importState.value = ImportState(
                error = "没连上服务器。检查网络后再试一次（这条链接本身没问题）。",
            )
            return
        }
        if (bundle.songs.isEmpty()) {
            _importState.value = ImportState(
                error = "这个歌单取不到曲目：可能设了私密、全部下架，或者这会儿被限流。过几分钟再试。",
            )
            return
        }
        finishImport(
            songs = bundle.songs,
            rawName = bundle.name,
            coverUrl = bundle.coverUrl,
            trackCount = bundle.trackCount,
        )
    }

    /** 写库 + 收尾文案。取到手的曲目一律走这里，两个平台的收尾口径才一致。 */
    private suspend fun finishImport(
        songs: List<com.am.music.data.model.Song>,
        rawName: String?,
        coverUrl: String?,
        trackCount: Int,
    ) {
        val name = uniqueName(rawName ?: "导入的歌单")
        val covers = coversOf(songs)
        _importState.value = ImportState(
            running = true,
            step = "收到「$name」${songs.size} 首，正在写入本地…",
            coverUrl = coverUrl,
            songCovers = covers,
            songCount = songs.size,
            total = maxOf(trackCount, songs.size),
        )

        val written = runCatching {
            container.playlistRepository.createWithSongs(name, songs)
        }

        _importState.value = if (written.isSuccess) {
            // 上游偶发只给一部分（QQ 详情接口是固定页），数量对不上时必须在结果里说清楚，
            // 否则用户会以为「导入少了」是我们的问题
            val short = (trackCount - songs.size).takeIf { it > 0 }
            ImportState(
                coverUrl = coverUrl,
                songCovers = covers,
                songCount = songs.size,
                total = maxOf(trackCount, songs.size),
                done = buildString {
                    append("已导入「").append(name).append("」")
                        .append(songs.size).append(" 首")
                    if (short != null) {
                        append("\n歌单标称 ").append(trackCount)
                            .append(" 首，上游只返回了 ").append(songs.size)
                            .append(" 首（多出来的那 ")
                            .append(short).append(" 首接口没给）")
                    }
                },
            )
        } else {
            ImportState(error = "写入本地失败（存储空间不足？）。已回滚，没有留下半个歌单。")
        }
    }

    /** 两侧卡片用的封面：取最新取回的四首，随分页往前滚。 */
    private fun coversOf(songs: List<com.am.music.data.model.Song>): List<String> =
        songs.takeLast(4).mapNotNull { it.artworkUri?.toString() }

    /** 取数阶段可以取消；写库是单个事务，走到那一步就让它写完。 */
    fun cancelImport() {
        importJob?.cancel()
        importJob = null
        _importState.value = ImportState()
    }

    fun dismissImport() {
        _importState.value = ImportState()
    }

    /** 同名歌单会在列表里分不清，追加「 (2)」「 (3)」。 */
    private fun uniqueName(base: String): String {
        val existing = _uiState.value.playlists.map { it.name }.toSet()
        if (base !in existing) return base
        var index = 2
        while ("$base ($index)" in existing) index++
        return "$base ($index)"
    }
}



