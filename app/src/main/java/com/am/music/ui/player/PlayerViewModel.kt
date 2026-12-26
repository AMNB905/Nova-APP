package com.am.music.ui.player

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.am.music.AppContainer
import com.am.music.data.lyrics.AudioLyricAligner
import com.am.music.data.lyrics.LrcParser
import com.am.music.data.lyrics.LyricOffsetTable
import com.am.music.data.model.LyricLine
import com.am.music.data.model.Song
import com.am.music.playback.PlaybackState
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
import kotlinx.coroutines.withContext

sealed interface LyricsUiState {
    data object Loading : LyricsUiState
    data object NotFound : LyricsUiState
    data class Ready(val lines: List<LyricLine>) : LyricsUiState
}

/**
 * 逐句对齐的进行态。
 *
 * 做法：听到这句开口就点一下屏幕，连点几行，取中位数当整体偏移。
 * 比原来「长按某一句 → 立刻把整份歌词挪过去」稳得多——手指按下去的快慢会被多句平均掉，
 * 单句按歪一两百毫秒也带不来系统性偏差。
 */
data class LyricAlignUi(
    val active: Boolean = false,
    /** 下一句要打点的行下标（与 baseLines 同序）。 */
    val targetIndex: Int = 0,
    /** 已经打了几句。 */
    val picked: Int = 0,
    /** 当前生效的整体偏移，面板上直接显示，方便微调时对着看。 */
    val offsetMs: Long = 0L,
)

class PlayerViewModel(private val container: AppContainer) : ViewModel() {

    private companion object {
        /** 是否允许从另一个音源「搬」逐字时间过来。默认关闭：逐字只认当前歌词源自带的数据。 */
        const val CROSS_SOURCE_WORDS = false

        /** 打点前先退回这么多：让用户有一小段前奏，听清「开口」那一刻再点。 */
        const val ALIGN_PREROLL_MS = 1_400L

        /** 听到开口到手指按下去，平均要这么久；不做补偿，结果会系统性地晚。 */
        const val ALIGN_TAP_LATENCY_MS = 180L

        /** 手调步进：一下 0.1 秒，够细又不至于点十几次。 */
        const val ALIGN_NUDGE_MS = 100L

        /** 跳转后这段时间内的点击不算数：seek 还没落地，读到的位置是旧的。 */
        const val ALIGN_TAP_COOLDOWN_MS = 260L
    }

    val playbackState: StateFlow<PlaybackState> = container.playbackManager.state

    private val _lyricsState = MutableStateFlow<LyricsUiState>(LyricsUiState.NotFound)
    val lyricsState: StateFlow<LyricsUiState> = _lyricsState.asStateFlow()

    private val _lyricAlign = MutableStateFlow(LyricAlignUi())
    val lyricAlign: StateFlow<LyricAlignUi> = _lyricAlign.asStateFlow()

    val isFavorite: StateFlow<Boolean> = combine(
        container.playbackManager.state,
        container.favoritesRepository.favoriteIds,
    ) { state, ids -> state.currentSong?.key in ids }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    // ---------- 内部状态 ----------
    // 这些字段必须声明在 init 之前。init 里的 viewModelScope.launch 跑在
    // Dispatchers.Main.immediate 上，VM 构造时（当前已在线程主线程）不会重新分派，
    // 协程体会在构造过程中同步执行；字段若声明在 init 之后，读到的就是 null / 0。
    // 0.7.13 进播放页的 NPE（alignDeviations.clear()）就是这么来的——挪动前先读这段。
    private var baseLines: List<LyricLine> = emptyList()
    private var offsetMs = 0L
    private var validatedKey: String? = null
    private var autoAlignedKey: String? = null

    /** 打点过程中累计的「这句真实时间 - 歌词时间」，取中位数就是整体偏移。 */
    private val alignDeviations = mutableListOf<Long>()
    /** 进校准前的偏移：取消要原样退回去。 */
    private var alignBaseOffset = 0L
    /** baseLines 现在装的是哪首歌的词：所有拿 baseLines 做对齐/发布的地方都必须核对它，
     *  否则切歌瞬间会把 A 歌的词写进 B 歌的缓存，之后播 B 一直显示串来的歌词。 */
    private var baseLinesKey: String? = null

    /** 会话内歌词快照（最近几首）：切歌过渡的旧/新内容各取各的歌，
     *  切回 / 解析失败回滚时整份瞬时恢复，不闪 Loading、不重播过渡。 */
    private class LyricMemo(
        val lines: List<LyricLine>,
        val offsetMs: Long,
        val validatedKey: String?,
        val autoAlignedKey: String?,
        val missing: Boolean,
    )

    private val lyricsMemo = object : LinkedHashMap<String, LyricMemo>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LyricMemo>) = size > 6
    }
    /** 手调累计量，叠在中位数之上。 */
    private var alignManual = 0L
    /** 上一次跳转的时刻：跳完需要一点时间让播放器真的落位。 */
    private var lastAlignSeekAt = 0L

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
        // 音频真实时长要等播放器就绪才有；拿到之后补做一次对齐校验（搜索接口的时长有偏差）
        viewModelScope.launch {
            container.playbackManager.state.collect { state ->
                val song = state.currentSong ?: return@collect
                val duration = state.durationMs
                if (duration <= 0L || validatedKey == song.key) return@collect
                if (!song.isOnline || baseLines.isEmpty() || offsetMs != 0L ||
                    baseLinesKey != song.key
                ) {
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
        // 播到 25 秒后做一次「人声-歌词」能量对齐：解码音频前 150 秒，自动求整体偏移
        viewModelScope.launch {
            container.playbackManager.state.collect { state ->
                val song = state.currentSong ?: return@collect
                if (!song.isOnline || state.positionMs < 25_000L) return@collect
                if (autoAlignedKey == song.key) return@collect
                autoAlignedKey = song.key
                if (offsetMs != 0L || baseLines.size < 15) return@collect
                applyAutoOffset(song)
            }
        }
    }

    private suspend fun applyAutoOffset(song: Song) {
        if (baseLinesKey != song.key) return
        val url = runCatching { container.onlineMusicRepository.streamUrl(song) }.getOrNull() ?: return
        val delta = withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { AudioLyricAligner.align(url, baseLines) }.getOrNull()
        } ?: return
        if (playbackState.value.currentSong?.key != song.key) return
        offsetMs += delta
        publishLines()
        container.lyricsRepository.setCalibration(song.key, offsetMs)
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
     * 立刻写盘，下次直接用。对齐（版本校验 / 人声能量对齐）只对没对齐过的缓存跑一次，
     * 结果同样写回缓存并打标记，避免每次进页面都重算。
     */
    private suspend fun loadLyrics(song: Song, bypassMemo: Boolean = false) {
        // 快照命中：整份恢复（不闪 Loading），切回这首/解析失败回滚都不再重播过渡
        val memo = if (bypassMemo) null else lyricsMemo[song.key]
        if (memo != null) {
            if (_lyricAlign.value.active) _lyricAlign.value = LyricAlignUi()
            alignDeviations.clear()
            alignManual = 0L
            baseLinesKey = song.key
            baseLines = memo.lines
            offsetMs = memo.offsetMs
            validatedKey = memo.validatedKey
            autoAlignedKey = memo.autoAlignedKey
            publishLines()
            return
        }
        _lyricsState.value = LyricsUiState.Loading
        // 先落归属再清内容：后续所有对齐/发布都靠这个键核对，不能晚于任何挂起点
        baseLinesKey = song.key
        baseLines = emptyList()
        // 换歌 / 重新取词：进行中的对齐作废，否则旧的打点会累加到新的时间轴上
        if (_lyricAlign.value.active) _lyricAlign.value = LyricAlignUi()
        alignDeviations.clear()
        alignManual = 0L
        // 用户手动校准优先；其次用离线校准表里的逐曲偏移
        offsetMs = container.lyricsRepository.calibration(song.key)
            .takeIf { it != 0L }
            ?: LyricOffsetTable.offsetFor(song.key)
            ?: 0L
        validatedKey = null
        autoAlignedKey = null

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
            lyricsMemo[song.key] = LyricMemo(emptyList(), 0L, null, null, missing = true)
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

        if (!song.isOnline || offsetMs != 0L) {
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
        lyricsMemo[song.key] = LyricMemo(baseLines, offsetMs, validatedKey, autoAlignedKey, missing = false)
    }

    /** 供歌词过渡按歌取快照：旧/新内容各显示各的歌，同一首歌内部更新不重播过渡。 */
    fun lyricsSnapshotOf(key: String?): LyricsUiState {
        if (key != null && key == playbackState.value.currentSong?.key) return _lyricsState.value
        val memo = key?.let { lyricsMemo[it] } ?: return LyricsUiState.Loading
        if (memo.missing) return LyricsUiState.NotFound
        return LyricsUiState.Ready(shiftLines(memo.lines, memo.offsetMs))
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
        var raw: String? = null
        for (attempt in 0 until 2) {
            raw = runCatching { container.onlineMusicRepository.lyrics(song) }.getOrNull()
            if (!raw.isNullOrBlank()) break
            if (attempt == 0) delay(350L)
        }
        val text = raw?.takeIf { it.isNotBlank() } ?: return null
        return LrcParser.parse(text).takeIf { it.isNotEmpty() }
    }

    private fun publishLines() {
        // 归属闸：baseLines 是哪首歌的词，只有当前正在放的那首认领时才准上屏。
        // 拦住切歌瞬间旧词回灌（以及手动打点/偏移在换歌窗口里的误发）
        if (baseLinesKey != playbackState.value.currentSong?.key) return
        _lyricsState.value = LyricsUiState.Ready(shiftLines(baseLines, offsetMs))
        baseLinesKey?.let { key ->
            lyricsMemo[key] = LyricMemo(baseLines, offsetMs, validatedKey, autoAlignedKey, missing = false)
        }
    }

    /** 按校准偏移平移整份时间轴（整句/逐字/分段一起动，否则扫光和高亮脱节）。 */
    private fun shiftLines(lines: List<LyricLine>, offset: Long): List<LyricLine> {
        if (offset == 0L) return lines
        return lines.map { line ->
            line.copy(
                timeMs = (line.timeMs + offset).coerceAtLeast(0L),
                words = line.words.map { word ->
                    word.copy(timeMs = (word.timeMs + offset).coerceAtLeast(0L))
                },
                parts = line.parts.map { part ->
                    part.copy(timeMs = (part.timeMs + offset).coerceAtLeast(0L))
                },
            )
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

    // ---------- 逐句对齐 ----------

    /**
     * 开始逐句对齐：从长按的那一行起，先退回一小段前奏再播，
     * 然后每听到一句开口点一下屏幕，点够几句取中位数。
     *
     * 不再沿用「长按哪句就把哪句拖到此刻」——那要求手又准又快，按慢半拍整份歌词都跟着错。
     */
    fun startLyricAlign(index: Int) {
        if (baseLines.isEmpty() || index !in baseLines.indices) return
        alignDeviations.clear()
        alignBaseOffset = offsetMs
        alignManual = 0L
        _lyricAlign.value = LyricAlignUi(active = true, targetIndex = index, picked = 0, offsetMs = offsetMs)
        jumpToAlignTarget(index)
        if (!playbackState.value.isPlaying) container.playbackManager.togglePlayPause()
    }

    /** 听到这一句开口了：记一次，然后自动退到下一句的前奏。 */
    fun tapLyricAlign() {
        val alignState = _lyricAlign.value
        if (!alignState.active) return
        // 刚跳完位置的那一小段不接受打点：seek 还没落地时读到的位置是旧的，
        // 连点两下会把上一句的时间记成这一句的，宁可忽略这一下
        if (android.os.SystemClock.elapsedRealtime() - lastAlignSeekAt < ALIGN_TAP_COOLDOWN_MS) return
        val line = baseLines.getOrNull(alignState.targetIndex) ?: return
        // 位置减掉手指反应时间，得到「这一句真正开口」的时刻
        val heardAt = playbackState.value.positionMs - ALIGN_TAP_LATENCY_MS
        alignDeviations += heardAt - line.timeMs
        offsetMs = alignOffsetNow()
        publishLines()

        val next = alignState.targetIndex + 1
        if (next >= baseLines.size) {
            finishLyricAlign()
            return
        }
        _lyricAlign.value = alignState.copy(
            targetIndex = next,
            picked = alignDeviations.size,
            offsetMs = offsetMs,
        )
        jumpToAlignTarget(next)
    }

    /** 点早了 / 点晚了：撤掉最近这一笔，回到上一句重来。 */
    fun undoLyricAlign() {
        val alignState = _lyricAlign.value
        if (!alignState.active || alignDeviations.isEmpty()) return
        alignDeviations.removeAt(alignDeviations.lastIndex)
        offsetMs = alignOffsetNow()
        publishLines()
        val back = (alignState.targetIndex - 1).coerceAtLeast(0)
        _lyricAlign.value = alignState.copy(
            targetIndex = back,
            picked = alignDeviations.size,
            offsetMs = offsetMs,
        )
        jumpToAlignTarget(back)
    }

    /** 不用打点也能微调：听完觉得还差一点点，就往左/右推 0.1 秒。 */
    fun nudgeLyricAlign(forward: Boolean) {
        if (!_lyricAlign.value.active) return
        alignManual += if (forward) ALIGN_NUDGE_MS else -ALIGN_NUDGE_MS
        offsetMs = alignOffsetNow()
        publishLines()
        _lyricAlign.value = _lyricAlign.value.copy(offsetMs = offsetMs)
    }

    /** 收工：偏移落库，下次进这首歌直接用。 */
    fun finishLyricAlign() {
        val alignState = _lyricAlign.value
        if (!alignState.active) return
        _lyricAlign.value = LyricAlignUi(active = false)
        val song = playbackState.value.currentSong ?: return
        // 一次都没打点就退出：等于没校准，恢复原偏移，别把 0 写进去
        if (alignDeviations.isEmpty()) {
            offsetMs = alignBaseOffset
            publishLines()
            return
        }
        viewModelScope.launch {
            container.lyricsRepository.setCalibration(song.key, offsetMs)
        }
    }

    /** 放弃：偏移退回进入校准前的值，一个字都不落库。 */
    fun cancelLyricAlign() {
        if (!_lyricAlign.value.active) return
        _lyricAlign.value = LyricAlignUi(active = false)
        offsetMs = alignBaseOffset
        alignDeviations.clear()
        alignManual = 0L
        publishLines()
    }

    /** 中位数：几笔里有一下按歪了也不至于把整体带跑。 */
    private fun alignOffsetNow(): Long {
        if (alignDeviations.isEmpty()) return alignBaseOffset + alignManual
        val sorted = alignDeviations.sorted()
        val mid = sorted.size / 2
        val median = if (sorted.size % 2 == 1) {
            sorted[mid]
        } else {
            (sorted[mid - 1] + sorted[mid]) / 2
        }
        return median + alignManual
    }

    /** 把播放头挪到目标行的前奏处：既不会错过开口，也不用从上一句开始干等。 */
    private fun jumpToAlignTarget(index: Int) {
        val line = baseLines.getOrNull(index) ?: return
        val at = (line.timeMs + offsetMs - ALIGN_PREROLL_MS).coerceAtLeast(0L)
        lastAlignSeekAt = android.os.SystemClock.elapsedRealtime()
        container.playbackManager.seekTo(at)
    }
}