package com.am.music.ui.playlists

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.am.music.AppContainer
import com.am.music.data.model.Song
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PlaylistDetailUiState(
    val name: String = "",
    val songs: List<Song> = emptyList(),
    val isLoading: Boolean = true,
    /** true = 最新加入的排在最上面；false = 普通顺序（早加入在前）。 */
    val newestFirst: Boolean = false,
    /** 是否公开到主页（0.7.81）。 */
    val isPublic: Boolean = false,
    /** 公开开关的一次性回执（失败提示），展示后由 UI 清掉。 */
    val message: String? = null,
    val coverPath: String? = null,
)

class PlaylistDetailViewModel(
    private val container: AppContainer,
    private val playlistId: Long,
) : ViewModel() {

    private val _uiState = MutableStateFlow(PlaylistDetailUiState())
    val uiState: StateFlow<PlaylistDetailUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            launch {
                container.playlistRepository.observePlaylist(playlistId).collect { entity ->
                    _uiState.update { it.copy(name = entity?.name ?: "", isPublic = entity?.isPublic ?: false, coverPath = entity?.coverPath) }
                }
            }
            // 曲库给流：媒体库没扫完也先出歌单内容，扫完自动补齐本地歌的封面
            container.playlistRepository.observeSongs(playlistId, container.localMusicRepository.library)
                .collect { songs ->
                    // 歌单里同一首只能一行：重复 key 会让列表与拖动重排都崩（key 必须唯一）
                    _uiState.update { it.copy(songs = songs.distinctBy { it.key }, isLoading = false) }
                }
            container.settingsRepository.playlistNewestFirst.collect { newest ->
                _uiState.update { it.copy(newestFirst = newest) }
            }
        }
        viewModelScope.launch {
            runCatching { container.localMusicRepository.loadSongs() }
        }
    }

    /**
     * 「最新在上 / 在下」切换：翻转全局偏好，并按加入时间把现有歌曲整体重排一次落库。
     * 拖动排序之后仍以 position 为准；再次切换会按 addedAt 重排（会覆盖自定义顺序）。
     */
    fun toggleNewestFirst() {
        viewModelScope.launch {
            val newest = !container.settingsRepository.playlistNewestFirst.value
            container.settingsRepository.setPlaylistNewestFirst(newest)
            val rows = container.playlistRepository.songsOnce(playlistId)
            val sorted = if (newest) rows.sortedByDescending { it.addedAt } else rows.sortedBy { it.addedAt }
            container.playlistRepository.reorder(playlistId, sorted.map { it.songId })
        }
    }

    /** 公开 / 取消公开到主页：UI 先翻面，接口失败再翻回来。 */
    fun togglePublic() {
        val target = !_uiState.value.isPublic
        _uiState.update { it.copy(isPublic = target, message = null) }
        viewModelScope.launch {
            container.accountManager.setPlaylistPublic(playlistId, target)
                .onSuccess { _uiState.update { it.copy(message = if (target) "已公开到主页" else "已取消公开") } }
                .onFailure { error ->
                    _uiState.update {
                        it.copy(
                            isPublic = !target,
                            message = error.message ?: "操作失败，稍后重试",
                        )
                    }
                }
        }
    }

    fun clearMessage() {
        _uiState.update { it.copy(message = null) }
    }

    fun removeSong(songId: String) {
        viewModelScope.launch { container.playlistRepository.removeSong(playlistId, songId) }
    }

    fun moveSong(from: Int, to: Int) {
        _uiState.update { state ->
            val songs = state.songs
            if (from !in songs.indices || to !in 0..songs.size) return@update state
            val reordered = songs.toMutableList().apply {
                val moved = removeAt(from)
                add(to.coerceIn(0, size), moved)
            }
            state.copy(songs = reordered)
        }
    }

    fun commitOrder() {
        val songIds = _uiState.value.songs.map { it.key }
        viewModelScope.launch { container.playlistRepository.reorder(playlistId, songIds) }
    }
}

