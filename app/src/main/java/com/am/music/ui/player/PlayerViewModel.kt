package com.am.music.ui.player

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.am.music.AppContainer
import com.am.music.data.lyrics.LrcParser
import com.am.music.data.model.LyricLine
import com.am.music.data.model.Song
import com.am.music.data.model.SongChorus
import com.am.music.playback.PlaybackState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface LyricsUiState {
    data object Loading : LyricsUiState
    data object NotFound : LyricsUiState
    data class Ready(val lines: List<LyricLine>) : LyricsUiState
}

/** 当前歌曲的高潮信息；带 songKey 防止切歌瞬间把上一首的高潮画到新歌进度条上。 */
data class ChorusUiState(val songKey: String, val chorus: SongChorus?)

class PlayerViewModel(private val container: AppContainer) : ViewModel() {

    private companion object {
        /** 是否允许从另一个音源「搬」逐字时间过来。默认关闭：逐字只认当前歌词源自带的数据。 */
        const val CROSS_SOURCE_WORDS = false
    }

    val playbackState: StateFlow<PlaybackState> = container.playbackManager.state

    private val _lyricsState = MutableStateFlow<LyricsUiState>(LyricsUiState.NotFound)
    val lyricsState: StateFlow<LyricsUiState> = _lyricsState.asStateFlow()

    private val _chorusState = MutableStateFlow<ChorusUiState?>(null)
    val chorusState: StateFlow<ChorusUiState?> = _chorusState.asStateFlow()

    val isFavorite: StateFlow<Boolean> = combine(
        container.playbackManager.state,
        container.favoritesRepository.favoriteIds,
    ) { state, ids -> state.currentSong?.key in ids }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    // ---------- 内部状态 ----------
    // 这些字段必须声明在 init 之前。init 里的 viewModelScope.launch 跑在
    // Dispatchers.Main.immediate 上，VM 构造时（当前已在线程主线程）不会重新分派，
    // 协程体会在构造过程中同步执行；字段若声明在 init 之后，读到的就是 null / 0。
    private var baseLines: List<LyricLine> = emptyList()
    private var validatedKey: String? = null

    /** baseLines 现在装的是哪首歌的词：所有拿 baseLines 做对齐/发布的地方都必须核对它，
     *  否则切歌瞬间会把 A 歌的词写进 B 歌的缓存，之后播 B 一直显示串来的歌词。 */
    private var baseLinesKey: String? = null

    /** 会话内歌词快照（最近几首）：切歌过渡的旧/新内容各取各的歌，
     *  切回 / 解析失败回滚时整份瞬时恢复，不闪 Loading、不重播过渡。 */
    private class LyricMemo(
        val lines: List<LyricLine>,
        val validatedKey: String?,
        val missing: Boolean,
    )

    private val lyricsMemo = object : LinkedHashMap<String, LyricMemo>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LyricMemo>) = size > 6
    }

    init {
        viewModelScope.launch {
            container.playbackManager.state
                .map { it.currentSong }
                .distinctUntilChanged()
                .collectLatest { song ->
                    if (song == null) {
                        _lyricsState.value = LyricsUiState.NotFound
                    } else {
                        loadLyrics(song)
                    }
                }
        }
        // 高潮段与歌词并行加载：不挡歌词/播放，拿到后进度条自己做 900ms 涌起过渡
        viewModelScope.launch {
            container.playbackManager.state
                .map { it.currentSong }
                .distinctUntilChanged()
                .collectLatest { song ->
                    if (song == null) {
                        _chorusState.value = null
                        return@collectLatest
                    }
                    _chorusState.value = ChorusUiState(song.key, null)
                    val chorus = try {
                        container.onlineMusicRepository.climax(song)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        null
                    }
                    if (playbackState.value.currentSong?.key == song.key) {
                        _chorusState.value = ChorusUiState(song.key, chorus)
                    }
                }
        }
        // 音频真实时长要等播放器就绪才有；拿到之后补做一次对齐校验（搜索接口的时长有偏差）
        viewModelScope.launch {
            container.playbackManager.state.collect { state ->
                val song = state.currentSong ?: return@collect
                val duration = state.durationMs
                if (duration <= 0L || validatedKey == song.key) return@collect
                if (!song.isOnline || baseLines.isEmpty() || baseLinesKey != song.key) {
                    validatedKey = song.key
                    return@collect
                }
                validatedKey = song.key
                val aligned = runCatching {
                    container.lyricAligner.align(song, baseLines, duration, trustedDuration = true)
                }.getOrNull()
                // 词和时长必须是同一首歌才能写缓存；期间切了歌就整个放弃
                if (aligned != null && playbackState.value.currentSong?.key == song.key) {
                    container.lyricsRepository.writeCache(song.key, aligned, song.title, song.artist)
                    container.lyricsRepository.markAligned(song.key)
                }
                if (aligned != null && aligned != baseLines &&
                    playbackState.value.currentSong?.key == song.key
                ) {
                    baseLines = aligned
                    publishLines()
                }
            }
        }
    }

    fun importLyrics(uri: Uri) {
        val song = playbackState.value.currentSong ?: return
        container.lyricsRepository.saveImported(song.id, uri)
        // 导入要绕过快照：快照里存的还是导入前的样子
        viewModelScope.launch { loadLyrics(song, bypassMemo = true) }
    }

    fun togglePlayPause() = container.playbackManager.togglePlayPause()
    fun next() = container.playbackManager.next()
    fun previous() = container.playbackManager.previous()
    fun seekTo(positionMs: Long) = container.playbackManager.seekTo(positionMs)
    fun livePositionMs(): Long = container.playbackManager.livePositionMs()
    fun cyclePlayMode() = container.playbackManager.cyclePlayMode()

    fun cycleSpeed() = container.playbackManager.cycleSpeed()

    fun toggleFavorite() {
        val song = playbackState.value.currentSong ?: return
        viewModelScope.launch { container.favoritesRepository.toggle(song) }
    }

    /**
     * 歌词来源优先级：用户导入的 LRC → 本地同名 .lrc → **磁盘缓存** → 在线接口
     * （QQ：qq/api/lyric?mid=；网易：wy/api/lyric?id=）。
     *
     * 缓存命中就不再碰网络，所以第二次进歌词页是「立刻有词」；在线拿到的那一份也会
     * 立刻写盘，下次直接用。对齐（版本校验）只对没对齐过的缓存跑一次，
     * 结果同样写回缓存并打标记，避免每次进页面都重算。
     */
    private suspend fun loadLyrics(song: Song, bypassMemo: Boolean = false) {
        // 快照命中：整份恢复（不闪 Loading），切回这首/解析失败回滚都不再重播过渡
        val memo = if (bypassMemo) null else lyricsMemo[song.key]
        if (memo != null) {
            baseLinesKey = song.key
            baseLines = memo.lines
            validatedKey = memo.validatedKey
            publishLines()
            return
        }
        _lyricsState.value = LyricsUiState.Loading
        // 先落归属再清内容：后续所有对齐/发布都靠这个键核对，不能晚于任何挂起点
        baseLinesKey = song.key
        baseLines = emptyList()
        validatedKey = null

        val local = container.lyricsRepository.load(song)
        if (local != null) {
            baseLines = local
            publishLines()
            memoPut(song)
            return
        }

        val cached = container.lyricsRepository.readCache(song.key)
        val lines = cached ?: onlineLines(song)
        if (lines == null) {
            lyricsMemo[song.key] = LyricMemo(emptyList(), null, missing = true)
            _lyricsState.value = LyricsUiState.NotFound
            return
        }

        baseLines = lines
        publishLines()
        if (cached == null || lines !== cached) {
            // 在线刚拿到：先落盘，后续进页面零网络
            container.lyricsRepository.writeCache(song.key, lines, song.title, song.artist)
        } else {
            // 命中的是老缓存（0.7.12 之前只有哈希文件名）：补上歌名，清理页才认得出是谁
            container.lyricsRepository.tagCache(song.key, song.title, song.artist)
        }
        // 整句歌词已经显示出来了，再在后台试着把逐字时间补上（不挡第一眼）
        enrichWordsAsync(song, lines)

        if (!song.isOnline) {
            validatedKey = song.key
            memoPut(song)
            return
        }
        // 缓存已标记为「对齐过」，不必再跑算法
        if (cached != null && container.lyricsRepository.isAligned(song.key)) {
            validatedKey = song.key
            memoPut(song)
            return
        }

        val playDuration = playbackState.value.durationMs
        val duration = playDuration.takeIf { it > 0L } ?: song.durationMs
        // 期间已经切了歌：实测时长是别的歌的，对齐+写缓存都不可信，整段放弃
        if (playbackState.value.currentSong?.key != song.key) return
        val aligned = runCatching {
            container.lyricAligner.align(song, lines, duration, trustedDuration = playDuration > 0L)
        }.getOrNull()
        if (aligned != null) {
            container.lyricsRepository.writeCache(song.key, aligned, song.title, song.artist)
            container.lyricsRepository.markAligned(song.key)
            if (aligned != lines && playbackState.value.currentSong?.key == song.key) {
                baseLines = aligned
                publishLines()
            }
        }
        // 还没拿到播放器实测时长：交给 init 里的监听在时长就绪后补一次
        if (playDuration > 0L) validatedKey = song.key
        memoPut(song)
    }

    /** 把当前这首的最终形态存进快照（publishLines/各收尾点调用）。 */
    private fun memoPut(song: Song) {
        if (baseLinesKey != song.key) return
        lyricsMemo[song.key] = LyricMemo(baseLines, validatedKey, missing = false)
    }

    /** 供歌词过渡按歌取快照：旧/新内容各显示各的歌，同一首歌内部更新不重播过渡。 */
    fun lyricsSnapshotOf(key: String?): LyricsUiState {
        if (key != null && key == playbackState.value.currentSong?.key) return _lyricsState.value
        val memo = key?.let { lyricsMemo[it] } ?: return LyricsUiState.Loading
        if (memo.missing) return LyricsUiState.NotFound
        return LyricsUiState.Ready(memo.lines)
    }

    /**
     * 在线取词：先解析，解析空视为没有。
     *
     * 歌词接口偶尔会被上游/CDN 瞬时打断（实测网易云接口会返回 502 HTML 页），
     * 以前一次失败就直接当无词，进歌词页/MV 就一直空着；这里对「完全没拿到响应」
     * 的瞬时失败补一次重试，仍然失败才按无词处理。
     */
    private suspend fun onlineLines(song: Song): List<LyricLine>? {
        if (!song.isOnline) return null
        var bundle: com.am.music.data.model.OnlineLyrics? = null
        for (attempt in 0 until 2) {
            bundle = runCatching { container.onlineMusicRepository.lyricsBundle(song) }.getOrNull()
            if (!bundle?.lrc.isNullOrBlank()) break
            if (attempt == 0) delay(350L)
            bundle = null
        }
        val online = bundle?.takeIf { it.lrc.isNotBlank() } ?: return null
        return LrcParser.parseOnline(online).takeIf { it.isNotEmpty() }
    }

    private fun publishLines() {
        // 归属闸：baseLines 是哪首歌的词，只有当前正在放的那首认领时才准上屏。
        // 拦住切歌瞬间旧词回灌。
        if (baseLinesKey != playbackState.value.currentSong?.key) return
        _lyricsState.value = LyricsUiState.Ready(baseLines)
        baseLinesKey?.let { key ->
            lyricsMemo[key] = LyricMemo(baseLines, validatedKey, missing = false)
        }
    }

    /**
     * 后台补逐字时间：网易云只有整句时间，而 QQ 音源带逐字 LRC。
     * 这里只借「时间」，不换文本；补到就重新发布一次歌词（歌词页的扫光会自动开始走）。
     * 每首歌只试一次，补不到也记一笔，不会每次进歌词页都重搜一遍。
     *
     * 2026-11 决定：默认关闭。逐字只认「当前歌词源自己带的时间」——
     * 网易云的歌就老老实实整句高亮，QQ 的歌逐字扫光，不做跨源搬运，
     * 免得两个源的断句/文字版本不一致时扫光位置看着对不上。
     */
    private fun enrichWordsAsync(song: Song, lines: List<LyricLine>) {
        if (!CROSS_SOURCE_WORDS) return
        if (!song.isOnline || lines.any { it.hasWords }) return
        if (container.lyricsRepository.isWordsChecked(song.key)) return
        container.lyricsRepository.markWordsChecked(song.key)
        viewModelScope.launch {
            val enriched = runCatching { container.lyricAligner.enrichWords(song, lines) }
                .getOrNull() ?: return@launch
            if (!enriched.any { it.hasWords }) return@launch
            if (playbackState.value.currentSong?.key != song.key) return@launch
            baseLines = enriched
            publishLines()
            container.lyricsRepository.writeCache(song.key, enriched, song.title, song.artist)
        }
    }
}