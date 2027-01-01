package com.am.music.ui.player.lyriccard

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.am.music.AppContainer
import com.am.music.data.lyrics.LrcParser
import com.am.music.data.model.LyricLine
import com.am.music.data.model.Song
import com.am.music.ui.components.DialogImmersive
import com.am.music.ui.components.rememberCustomCover
import com.am.music.ui.player.lyricmv.loadCoverBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val CARD_BG = Color(LYRIC_CARD_BG)
private val CARD_INK = Color(0xFF191B20)
private val CARD_SECONDARY = Color(0xFF424752)
private val CARD_PRIMARY = Color(0xFF495C91)

/**
 * 歌词卡片独立路由：入口在播放页 / 歌词页「更多」菜单。
 *
 * 进入时先拿到封面字节和当前歌词，再启动本地 WebView 编辑器；之后即使切歌，
 * 这一页也继续编辑进入时的那首歌。
 */
@Composable
internal fun LyricCardRoute(
    container: AppContainer,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    // 整页从创建、加载到 WebView 编辑态都保持系统栏隐藏，内容铺满整屏。
    DialogImmersive()
    val account by container.accountManager.session.collectAsStateWithLifecycle()
    val nickname = account?.displayName?.trim().orEmpty()
    val song = remember { container.playbackManager.state.value.currentSong }
    if (song == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }

    val customCover = rememberCustomCover(song.key)
    var coverBytes by remember(song.key) { mutableStateOf<ByteArray?>(null) }
    var coverWaitDone by remember(song.key) { mutableStateOf(false) }
    var lyricLines by remember(song.key) { mutableStateOf<List<LyricLine>?>(null) }
    var lyricWaitDone by remember(song.key) { mutableStateOf(false) }

    // 封面只做短暂等待：拿不到也先进入页面，晚到的封面由 Web 页面增量刷新。
    LaunchedEffect(song.key, song.artworkUri?.toString(), customCover?.path) {
        coverBytes = withContext(Dispatchers.IO) {
            loadCoverBytes(context, container, song.artworkUri, customCover?.path)
        }
    }
    LaunchedEffect(song.key) {
        delay(350L)
        coverWaitDone = true
    }

    LaunchedEffect(song.key) {
        lyricLines = withContext(Dispatchers.IO) {
            loadLyricCardLines(container, song)
        }
    }
    LaunchedEffect(song.key) {
        delay(1_600L)
        lyricWaitDone = true
    }

    val ready = (coverBytes != null || coverWaitDone) && (lyricLines != null || lyricWaitDone)
    val lyricsText = remember(lyricLines) { lyricLines?.let(::lyricCardLyricsText).orEmpty() }
    val initialPlayback = remember(song.key) { container.playbackManager.state.value }
    val durationMs = remember(song.key) {
        initialPlayback.durationMs.takeIf { it > 0L } ?: song.durationMs
    }
    val positionMs = remember(song.key) { initialPlayback.positionMs.coerceAtLeast(0L) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(CARD_BG),
    ) {
        if (ready) {
            LyricCardScreen(
                song = song,
                lyrics = lyricsText,
                coverBytes = coverBytes,
                durationMs = durationMs,
                positionMs = positionMs,
                nickname = nickname,
                onBack = onBack,
            )
        } else {
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    strokeWidth = 2.dp,
                    color = CARD_PRIMARY,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "正在准备歌词卡片",
                    style = MaterialTheme.typography.bodyMedium,
                    color = CARD_SECONDARY,
                )
            }
        }
    }
}

@Composable
private fun LyricCardScreen(
    song: Song,
    lyrics: String,
    coverBytes: ByteArray?,
    durationMs: Long,
    positionMs: Long,
    nickname: String,
    onBack: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val onBackState = rememberUpdatedState(onBack)
    var pageError by remember { mutableStateOf<String?>(null) }
    var generation by remember { mutableIntStateOf(0) }
    val controller = remember(song.key) {
        LyricCardWebController(context).also { c ->
            c.onClose = { onBackState.value() }
            c.onPageError = { pageError = it }
            c.update(song, lyrics, coverBytes, durationMs, positionMs, nickname)
        }
    }

    LaunchedEffect(song.key, lyrics, coverBytes, durationMs, positionMs, nickname) {
        controller.update(song, lyrics, coverBytes, durationMs, positionMs, nickname)
    }

    BackHandler(enabled = true) { onBack() }

    // 真·全屏沉浸：Web 页面一直铺到状态栏、挖孔和导航栏下方，不再用系统栏高度留出空白色带。
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(CARD_BG)
            .imePadding(),
    ) {
        key(generation) {
            LyricCardWebSurface(
                controller = controller,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (pageError != null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(CARD_BG)
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = "歌词卡片页面加载失败",
                    style = MaterialTheme.typography.titleMedium,
                    color = CARD_INK,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = pageError.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = CARD_SECONDARY,
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = onBack) { Text("返回") }
                    TextButton(
                        onClick = {
                            pageError = null
                            generation += 1
                        },
                    ) { Text("重试") }
                }
            }
        }
    }
}

private suspend fun loadLyricCardLines(
    container: AppContainer,
    song: Song,
): List<LyricLine> {
    runCatching { container.lyricsRepository.load(song) }.getOrNull()?.let { return it }
    runCatching { container.lyricsRepository.readCache(song.key) }.getOrNull()?.let { return it }
    if (!song.isOnline) return emptyList()

    var online: com.am.music.data.model.OnlineLyrics? = null
    for (attempt in 0 until 2) {
        online = runCatching { container.onlineMusicRepository.lyricsBundle(song) }.getOrNull()
        if (!online?.lrc.isNullOrBlank()) break
        if (attempt == 0) delay(350L)
        online = null
    }
    val bundle = online?.takeIf { it.lrc.isNotBlank() } ?: return emptyList()
    val lines = runCatching { LrcParser.parseOnline(bundle) }
        .getOrNull()
        .orEmpty()
        .filter { it.text.isNotBlank() }
    if (lines.isNotEmpty()) {
        runCatching {
            container.lyricsRepository.writeCache(song.key, lines, song.title, song.artist)
        }
    }
    return lines
}