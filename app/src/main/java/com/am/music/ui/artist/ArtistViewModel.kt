package com.am.music.ui.artist

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.am.music.AppContainer
import com.am.music.data.model.OnlinePlatform
import com.am.music.data.model.Song
import com.am.music.data.online.Singer
import com.am.music.data.online.SingerAlbum
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class ArtistUiState(
    val loading: Boolean = true,
    val failed: Boolean = false,
    val singer: Singer? = null,
    val songs: List<Song> = emptyList(),
    val albums: List<SingerAlbum> = emptyList(),
    val songsTotal: Int? = null,
    val albumsTotal: Int? = null,
    val loadingSongs: Boolean = false,
    val loadingAlbums: Boolean = false,
    val songsHasMore: Boolean = false,
    val albumsHasMore: Boolean = false,
)

/**
 * 歌手主页：一次聚合请求铺满首屏，再按需分页。
 *
 * 不做「热门 5 首 + 全部歌曲」两段：同一页里把前五首列两遍，滚动时看到重复的行，
 * 会让人以为自己滑回去了。热门榜本身就是按热度排的所有歌，一段到底更清楚。
 */
class ArtistViewModel(
    private val container: AppContainer,
    private val platform: OnlinePlatform,
    private val singerId: String,
    /** 搜索页带过来的名字；QQ 的歌曲接口在个别歌上会漏 artist，用它兜底。 */
    private val fallbackName: String = "",
) : ViewModel() {

    private val _ui = MutableStateFlow(ArtistUiState())
    val ui: StateFlow<ArtistUiState> = _ui.asStateFlow()

    /** 聚合接口已经用掉第 0 页，加载更多从第 1 页开始。 */
    private var songPage = 1
    private var albumPage = 1

    init {
        load()
    }

    fun load() {
        _ui.value = _ui.value.copy(loading = true, failed = false)
        viewModelScope.launch {
            val page = runCatching {
                container.onlineMusicRepository.singerPage(platform, singerId, fallbackName)
            }.getOrNull()
            if (page == null) {
                _ui.value = _ui.value.copy(loading = false, failed = true)
                return@launch
            }
            songPage = 1
            albumPage = 1
            val total = page.songsTotal ?: page.singer.songCount
            val albumTotal = page.albumsTotal ?: page.singer.albumCount
            _ui.value = ArtistUiState(
                loading = false,
                singer = page.singer.copy(name = page.singer.name.ifBlank { fallbackName }),
                songs = page.songs,
                albums = page.albums,
                songsTotal = total,
                albumsTotal = albumTotal,
                songsHasMore = total == null || page.songs.size < total,
                albumsHasMore = albumTotal == null || page.albums.size < albumTotal,
            )
        }
    }

    fun loadMoreSongs() {
        val state = _ui.value
        if (state.loadingSongs || !state.songsHasMore) return
        _ui.value = state.copy(loadingSongs = true)
        viewModelScope.launch {
            val page = runCatching {
                container.onlineMusicRepository.singerSongs(
                    platform = platform,
                    id = singerId,
                    name = state.singer?.name ?: fallbackName,
                    page = songPage,
                    limit = PAGE_SONGS,
                )
            }.getOrNull()
            val current = _ui.value
            if (page == null) {
                _ui.value = current.copy(loadingSongs = false)
                return@launch
            }
            songPage += 1
            val known = current.songs.mapTo(HashSet()) { it.key }
            val merged = current.songs + page.songs.filter { known.add(it.key) }
            _ui.value = current.copy(
                songs = merged,
                loadingSongs = false,
                songsTotal = page.total ?: current.songsTotal,
                // 接口没给明确的 has_more 时按「这一页不满就到底」判断，避免无限加载
                songsHasMore = page.hasMore && page.songs.isNotEmpty(),
            )
        }
    }

    fun loadMoreAlbums() {
        val state = _ui.value
        if (state.loadingAlbums || !state.albumsHasMore) return
        _ui.value = state.copy(loadingAlbums = true)
        viewModelScope.launch {
            val page = runCatching {
                container.onlineMusicRepository.singerAlbums(
                    platform = platform,
                    id = singerId,
                    name = state.singer?.name ?: fallbackName,
                    page = albumPage,
                    limit = PAGE_ALBUMS,
                )
            }.getOrNull()
            val current = _ui.value
            if (page == null) {
                _ui.value = current.copy(loadingAlbums = false)
                return@launch
            }
            albumPage += 1
            val known = current.albums.mapTo(HashSet()) { it.id }
            val merged = current.albums + page.albums.filter { known.add(it.id) }
            _ui.value = current.copy(
                albums = merged,
                loadingAlbums = false,
                albumsTotal = page.total ?: current.albumsTotal,
                albumsHasMore = page.hasMore && page.albums.isNotEmpty(),
            )
        }
    }

    private companion object {
        const val PAGE_SONGS = 30
        const val PAGE_ALBUMS = 20
    }
}