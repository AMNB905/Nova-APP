package com.am.music.ui.stats

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.am.music.AppContainer
import com.am.music.data.stats.ListeningStats
import com.am.music.data.stats.StatsPeriod
import com.am.music.data.stats.StatsRankItem
import com.am.music.data.stats.StatsRanking
import com.am.music.data.stats.calculateListeningStats
import com.am.music.data.stats.canGoNext
import com.am.music.data.stats.shift
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate

data class ListeningStatsUiState(
    val period: StatsPeriod = StatsPeriod.DAY,
    val anchor: LocalDate = LocalDate.now(),
    val today: LocalDate = LocalDate.now(),
    val ranking: StatsRanking = StatsRanking.SONG,
    val stats: ListeningStats? = null,
    val canGoNext: Boolean = false,
    val isLoading: Boolean = true,
) {
    val rankItems: List<StatsRankItem>
        get() = when (ranking) {
            StatsRanking.SONG -> stats?.topSongs.orEmpty()
            StatsRanking.ARTIST -> stats?.topArtists.orEmpty()
        }
}

class ListeningStatsViewModel(container: AppContainer) : ViewModel() {

    private val period = MutableStateFlow(StatsPeriod.DAY)
    private val anchor = MutableStateFlow(LocalDate.now())
    private val ranking = MutableStateFlow(StatsRanking.SONG)

    val uiState: StateFlow<ListeningStatsUiState> = combine(
        container.listeningStatsRepository.records,
        period,
        anchor,
        ranking,
    ) { records, selectedPeriod, selectedAnchor, selectedRanking ->
        val today = LocalDate.now()
        val stats = calculateListeningStats(
            records = records,
            anchor = selectedAnchor,
            today = today,
            period = selectedPeriod,
        )
        ListeningStatsUiState(
            period = selectedPeriod,
            anchor = selectedAnchor,
            today = today,
            ranking = selectedRanking,
            stats = stats,
            canGoNext = selectedPeriod.canGoNext(selectedAnchor, today),
            isLoading = false,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = ListeningStatsUiState(),
    )

    fun selectPeriod(next: StatsPeriod) {
        if (period.value == next) return
        period.value = next
        anchor.value = LocalDate.now()
    }

    fun selectRanking(next: StatsRanking) {
        ranking.value = next
    }

    fun previous() {
        anchor.value = period.value.shift(anchor.value, -1)
    }

    fun next() {
        val today = LocalDate.now()
        if (!period.value.canGoNext(anchor.value, today)) return
        anchor.value = period.value.shift(anchor.value, 1)
    }
}