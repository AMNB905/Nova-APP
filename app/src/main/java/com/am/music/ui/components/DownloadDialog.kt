package com.am.music.ui.components
import com.am.music.ui.theme.Radius

import androidx.compose.foundation.clickable
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.am.music.AppContainer
import com.am.music.data.db.DownloadEntity
import com.am.music.data.download.DownloadStatus
import com.am.music.data.download.DownloadsRepository
import com.am.music.data.model.Song
import com.am.music.playback.PlaybackNotice
import kotlinx.coroutines.launch
import com.am.music.util.formatBytes
import com.am.music.ui.theme.Motion
import com.am.music.ui.theme.pressFeedback

/**
 * 下载面板：一首歌、三档音质，各下一份、各占一格，互不覆盖。
 *
 * 每行的右侧就是它此刻的真实状态（未下载 / 45% / 已下载 12.3 MB · 实测 320K / 失败），
 * 点一下按状态做对应的唯一动作——下载、取消、重试、删除。没有第二层菜单。
 */
@Composable
fun DownloadDialog(
    song: Song,
    container: AppContainer,
    onDismiss: () -> Unit,
) {
    val repo = container.downloadsRepository
    val tasks by repo.tasks.collectAsStateWithLifecycle()
    var rows by remember(song.key) { mutableStateOf<List<DownloadEntity>>(emptyList()) }
    var pendingDelete by remember { mutableStateOf<DownloadEntity?>(null) }
    // 音质探测：上次探过的结果直接用，没探过就等用户点
    var probes by remember(song.key) { mutableStateOf(repo.cachedProbe(song.key).orEmpty()) }
    var probing by remember(song.key) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // 每次下载状态变化都重取一次：下完那一刻行内文字要立刻从「45%」变成「已下载」
    LaunchedEffect(song.key, tasks) {
        rows = repo.recordsOf(song.key)
    }

    AmAlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
        title = {
            Column {
                Text("下载", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(2.dp))
                Text(
                    text = song.title,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        text = {
            Column(Modifier.heightIn(max = 340.dp)) {
                // 音质探测：三档一起探，只发 Range 0-1 的请求，不会真把歌下下来
                val best = probes.filter { it.available }
                    .maxByOrNull { DownloadsRepository.rank(it.quality) }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("音质探测", style = MaterialTheme.typography.bodyLarge)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = when {
                                probing -> "正在问服务器要地址…"
                                best != null -> "最高 ${best.format} · ${best.kbps}K · ${formatBytes(best.bytes)}"
                                probes.isNotEmpty() -> "这个音源一档都拿不到"
                                else -> "量一下每档真实码率和大小"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = if (probing) "探测中" else if (probes.isEmpty()) "开始" else "重探",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .clip(RoundedCornerShape(Radius.Control))
                            .clickable(enabled = !probing) {
                                probing = true
                                scope.launch {
                                    probes = runCatching { repo.probeQualities(song) }
                                        .getOrDefault(emptyList())
                                    probing = false
                                }
                            }
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                    )
                }
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.padding(bottom = 2.dp),
                )
                DownloadsRepository.QUALITIES.forEachIndexed { index, quality ->
                    if (index > 0) {
                        HorizontalDivider(
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.outline,
                            modifier = Modifier.padding(vertical = 2.dp),
                        )
                    }
                    val row = rows.firstOrNull { it.quality == quality }
                    val task = tasks["${song.key}@$quality"]
                    QualityRow(
                        quality = quality,
                        row = row,
                        task = task,
                        probe = probes.firstOrNull { it.quality == quality },
                        onClick = {
                            when {
                                task?.status == DownloadStatus.RUNNING ->
                                    repo.cancel(song.key, quality)

                                task?.status == DownloadStatus.FAILED ->
                                    repo.download(song, quality)

                                row != null -> pendingDelete = row

                                else -> repo.download(song, quality)
                            }
                        },
                    )
                }
                Spacer(Modifier.height(10.dp))
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outline,
                )
                // 保存到手机：走公共 Music 目录，能被系统音乐和其它播放器看到（和上面的离线缓存不是一回事）
                val folder by container.settingsRepository.downloadFolder.collectAsStateWithLifecycle()
                val exportStates by container.mediaExporter.states.collectAsStateWithLifecycle()
                var showFolder by remember { mutableStateOf(false) }
                val export = exportStates[song.key]
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(Radius.Control))
                            .pressFeedback(scale = 1f, dim = 0.06f)
                            .clickable { showFolder = true }
                            .padding(vertical = 2.dp),
                    ) {
                        Text("保存到手机", style = MaterialTheme.typography.bodyLarge)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = when (export?.status) {
                                com.am.music.data.download.MediaExporter.ExportState.Status.RUNNING ->
                                    if (export.total > 0) {
                                        "写入中 ${(export.fraction * 100).toInt()}%"
                                    } else {
                                        "准备写入…"
                                    }

                                com.am.music.data.download.MediaExporter.ExportState.Status.DONE ->
                                    "已保存到 Music/$folder"

                                com.am.music.data.download.MediaExporter.ExportState.Status.FAILED ->
                                    export.message ?: "保存失败"

                                null -> "Music/$folder"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (export?.status == com.am.music.data.download.MediaExporter.ExportState.Status.FAILED) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    Text(
                        text = when (export?.status) {
                            com.am.music.data.download.MediaExporter.ExportState.Status.RUNNING -> "写入中"
                            com.am.music.data.download.MediaExporter.ExportState.Status.DONE -> "再存一份"
                            else -> "保存"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (export?.status == com.am.music.data.download.MediaExporter.ExportState.Status.RUNNING) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier
                            .clip(RoundedCornerShape(Radius.Control))
                            .clickable(enabled = export?.status != com.am.music.data.download.MediaExporter.ExportState.Status.RUNNING) {
                                // 已经有本地文件就用它那一档，没有就按 320K 下一份再存
                                val quality = rows.firstOrNull()?.quality ?: "320"
                                container.mediaExporter.exportAll(listOf(song), quality, folder)
                            }
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                    )
                }

                if (showFolder) {
                    SaveFolderDialog(
                        current = folder,
                        onConfirm = {
                            container.settingsRepository.setDownloadFolder(it)
                            showFolder = false
                        },
                        onDismiss = { showFolder = false },
                    )
                }
            }
        },
    )

    pendingDelete?.let { target ->
        AmAlertDialog(
            onDismissRequest = { pendingDelete = null },
            confirmButton = {
                TextButton(
                    onClick = {
                        val victim = target
                        pendingDelete = null
                        scope.launch {
                            container.downloadsRepository.delete(victim.songKey, victim.quality)
                            PlaybackNotice.brief(
                                "已删除「${victim.title}」的${DownloadsRepository.qualityLabel(victim.quality)}下载",
                            )
                        }
                    },
                ) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("取消") }
            },
            title = {
                Text("删除这一档？")
            },
            text = {
                Text(
                    text = "${DownloadsRepository.qualityLabel(target.quality)} · ${formatBytes(target.bytes)}",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
        )
    }
}

@Composable
private fun QualityRow(
    quality: String,
    row: DownloadEntity?,
    task: com.am.music.data.download.DownloadTask?,
    probe: DownloadsRepository.QualityProbe?,
    onClick: () -> Unit,
) {
    val running = task?.status == DownloadStatus.RUNNING
    val failed = task?.status == DownloadStatus.FAILED

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.Control))
            .pressFeedback(scale = 1f, dim = 0.06f)
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = DownloadsRepository.qualityLabel(quality),
                    style = MaterialTheme.typography.bodyLarge,
                )
                Spacer(Modifier.height(2.dp))
                // 未下载 → 获取地址 → 42% → 已下载：每换一次状态淡换一次，行高不跳
                AnimatedContent(
                    targetState = when {
                        running && task.total > 0 ->
                            "${(task.fraction * 100).toInt()}% · ${formatBytes(task.received)} / ${formatBytes(task.total)}"

                        running -> "正在获取地址…"
                        failed -> task.error ?: "失败"
                        row != null -> "${formatBytes(row.bytes)} · 实测 ${row.kbps}K"
                        probe == null -> "未下载"
                        !probe.available -> "该音源没有这一档"
                        else -> "${probe.format} · 实测 ${probe.kbps}K · ${formatBytes(probe.bytes)}"
                    },
                    transitionSpec = {
                        fadeIn(tween(Motion.EXIT, delayMillis = 20)) togetherWith fadeOut(tween(Motion.FAST))
                    },
                    label = "qualityStatus",
                ) { status ->
                    Text(
                        text = status,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (failed) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Text(
                text = when {
                    running -> "取消"
                    failed -> "重试"
                    row != null -> "已下载"
                    else -> "下载"
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (running || failed) MaterialTheme.colorScheme.onSurfaceVariant
                else MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.End,
            )
        }
        // 进度线是「撑开」的：出现/收回都带高度动画，取消下载时不会把下面几行往上顶
        AnimatedVisibility(
            visible = running,
            enter = expandVertically(tween(Motion.SWAP, easing = Motion.EmphasizedDecel)) + fadeIn(tween(Motion.EXIT)),
            exit = shrinkVertically(tween(Motion.EXIT, easing = Motion.EmphasizedAccel)) + fadeOut(tween(Motion.FAST)),
        ) {
            Column {
                Spacer(Modifier.height(6.dp))
                // 下载进度本身也平滑一下：上游是几百毫秒一跳的数字，直接喂给进度条会一格一格蹦
                val fraction by animateFloatAsState(
                    targetValue = task?.fraction ?: 0f,
                    animationSpec = tween(Motion.SLOW),
                    label = "qualityProgress",
                )
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    trackColor = MaterialTheme.colorScheme.outline,
                )
            }
        }
    }
}
