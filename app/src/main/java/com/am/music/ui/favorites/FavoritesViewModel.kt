package com.am.music.ui.favorites

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.am.music.AppContainer
import com.am.music.data.model.Song
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class FavoritesUiState(
    val songs: List<Song> = emptyList(),
    val isLoading: Boolean = true,
    /** true = 新加入的排在最上面（默认）；false = 加入顺序在前。切换会整体重排落库。 */
    val newestFirst: Boolean = true,
)

class FavoritesViewModel(private val container: AppContainer) : ViewModel() {

    private val _uiState = MutableStateFlow(FavoritesUiState())
    val uiState: StateFlow<FavoritesUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            // 本地曲库用来「刷新」本地曲目的 uri / 封面（文件可能被移动或重新扫描过）；
            // 在线曲目则直接由库里保存的元数据还原，不再依赖本地曲库。
            // 曲库给流：没扫完也先出收藏列表，扫完自动补本地歌的封面。
            launch {
                container.favoritesRepository.observeSongs(container.localMusicRepository.library).collect { songs ->
                    _uiState.update { it.copy(songs = songs, isLoading = false) }
                }
            }
            container.settingsRepository.favoritesNewestFirst.collect { newest ->
                _uiState.update { it.copy(newestFirst = newest) }
            }
        }
        viewModelScope.launch {
            runCatching { container.localMusicRepository.loadSongs() }
        }
    }

    /**
     * 「新加入在上 / 在下」切换：翻转偏好，并按加入时间把现有收藏整体重排落库
     * （与歌单页同一套口径）。拖动排序后以 position 为准，再次切换会按 addedAt 重排。
     */
    fun toggleNewestFirst() {
        viewModelScope.launch {
            val newest = !container.settingsRepository.favoritesNewestFirst.value
            container.settingsRepository.setFavoritesNewestFirst(newest)
            container.favoritesRepository.reorderByAddedAt(newest)
        }
    }

    /** 拖动中的临时移动：只改内存顺序，松手（拖动结束）由 commitOrder 落库。 */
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
        viewModelScope.launch { container.favoritesRepository.reorder(songIds) }
    }

    fun clearAll() {
        viewModelScope.launch { container.favoritesRepository.clearAll() }
    }
}
