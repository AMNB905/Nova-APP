package com.am.music.ui.stats

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.am.music.AppContainer
import com.am.music.data.stats.SongMemoryCalculator
import com.am.music.data.stats.SongMemorySnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class SongMemoryUiState(
    val loading: Boolean = true,
    val songKey: String = "",
    val snapshot: SongMemorySnapshot? = null,
    val cloudSynced: Boolean = false,
    val loggedIn: Boolean = false,
)

class SongMemoryViewModel(
    private val container: AppContainer,
    initialSongKey: String,
) : ViewModel() {

    private val _state = MutableStateFlow(SongMemoryUiState(songKey = initialSongKey))
    val state: StateFlow<SongMemoryUiState> = _state.asStateFlow()

    init {
        load(initialSongKey)
    }

    private fun load(initialKey: String) {
        viewModelScope.launch(Dispatchers.IO) {
            var key = initialKey.trim()
            if (key.isBlank()) {
                key = container.playbackManager.currentSong.value?.key?.takeIf { it.isNotBlank() }
                    ?: container.listeningStatsRepository.highlightSongKey().orEmpty()
            }
            if (key.isBlank()) {
                _state.value = SongMemoryUiState(loading = false, songKey = "")
                return@launch
            }
            val loggedIn = container.accountManager.isLoggedIn
            val local = runCatching { container.listeningStatsRepository.songMemory(key) }.getOrNull()
            val favoriteAt = favoriteAddedAt(key)
            _state.value = SongMemoryUiState(
                loading = false,
                songKey = key,
                snapshot = SongMemoryCalculator.merge(local, null, favoriteAt),
                loggedIn = loggedIn,
            )

            if (!loggedIn) return@launch
            // 进页面先合并云端最新统计，再取服务端算好的回忆坐标（全站对比、排名等）。
            runCatching { container.listeningStatsSync.syncIfStale(0L) }
            val remote = container.accountManager.fetchSongMemory(key).getOrNull()
            val mergedLocal = runCatching { container.listeningStatsRepository.songMemory(key) }.getOrNull() ?: local
            val latestFavoriteAt = favoriteAddedAt(key)
            val merged = SongMemoryCalculator.merge(mergedLocal, remote, latestFavoriteAt)
            _state.value = SongMemoryUiState(
                loading = false,
                songKey = key,
                snapshot = merged ?: _state.value.snapshot,
                cloudSynced = remote != null,
                loggedIn = container.accountManager.isLoggedIn,
            )
        }
    }

    private suspend fun favoriteAddedAt(songKey: String): Long =
        runCatching {
            container.favoritesRepository.allFavorites()
                .firstOrNull { it.songId == songKey }
                ?.addedAt ?: 0L
        }.getOrDefault(0L)
}
