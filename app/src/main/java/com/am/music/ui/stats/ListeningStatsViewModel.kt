package com.am.music.ui.stats

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.am.music.AppContainer
import com.am.music.data.stats.ListeningStats
import com.am.music.data.stats.StatsPeriod
import com.am.music.data.stats.calculateListeningStats
import com.am.music.data.stats.canGoNext
import com.am.music.data.stats.shift
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

data class ListeningStatsUiState(
    val period: StatsPeriod = StatsPeriod.DAY,
    val anchor: LocalDate = LocalDate.now(),
    val today: LocalDate = LocalDate.now(),
    val stats: ListeningStats? = null,
    val canGoNext: Boolean = false,
    val isLoading: Boolean = true,
)

class ListeningStatsViewModel(container: AppContainer) : ViewModel() {

    private val period = MutableStateFlow(StatsPeriod.DAY)
    private val anchor = MutableStateFlow(LocalDate.now())

    init {
        // 进统计页顺手对一次云端：其他设备新听的时长/重装后恢复的数据会即时合并进来。
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { container.listeningStatsSync.syncIfStale() }
        }
    }

    val uiState: StateFlow<ListeningStatsUiState> = combine(
        container.listeningStatsRepository.records,
        period,
        anchor,
    ) { records, selectedPeriod, selectedAnchor ->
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
            stats = stats,
            canGoNext = selectedPeriod.canGoNext(selectedAnchor, today),
            isLoading = false,
        )
    }
        // 全量记录聚合放到后台线程，切周期/日期和统计落库更新都不在主线程扫列表
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = ListeningStatsUiState(),
        )

    fun selectPeriod(next: StatsPeriod) {
        if (period.value == next) return
        period.value = next
        anchor.value = LocalDate.now()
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