package com.am.music.ui.recent

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.am.music.AppContainer
import com.am.music.data.recent.PlayedSong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class RecentUiState(
    val entries: List<PlayedSong> = emptyList(),
    val isLoading: Boolean = true,
)

class RecentViewModel(private val container: AppContainer) : ViewModel() {

    private val _uiState = MutableStateFlow(RecentUiState())
    val uiState: StateFlow<RecentUiState> = _uiState.asStateFlow()

    init {
        // 首帧只等数据库：本地曲库还没扫完也照样出列表（在线歌不依赖它，本地歌用库里存的 uri 兜底），
        // 扫完会再发一遍把封面补齐。以前这里 await 完整媒体库扫描，曲库大就要白等好几秒。
        viewModelScope.launch {
            container.recentlyPlayedRepository.observeEntries(container.localMusicRepository.library)
                .collect { entries ->
                    _uiState.value = RecentUiState(entries = entries, isLoading = false)
                }
        }
        viewModelScope.launch {
            runCatching { container.localMusicRepository.loadSongs() }
        }
    }

    fun clear() {
        viewModelScope.launch { container.recentlyPlayedRepository.clear() }
    }
}
