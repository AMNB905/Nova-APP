package com.am.music.ui.local

import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.am.music.AppContainer
import com.am.music.data.model.Song
import com.am.music.playback.PlaybackNotice
import com.am.music.ui.components.ActionRowItem
import com.am.music.ui.components.AmAlertDialog
import com.am.music.ui.components.RenameSongDialog
import kotlinx.coroutines.launch

/**
 * 本地曲目的「管理」面板：改名、删除、存到公共音乐目录。
 *
 * 和在线歌曲的 [com.am.music.ui.components.SongActionsDialog] 分开：
 * 那边是收藏、加歌单、相似歌曲；这边只有「对文件本身做什么」，混在一起反而更长。
 */
@Composable
fun LocalSongActionsDialog(
    song: Song,
    container: AppContainer,
    /** 来自「已下载」分区（App 私有目录）还是系统媒体库扫描到的本机文件。 */
    downloaded: Boolean,
    onDismiss: () -> Unit,
    onChanged: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var renaming by remember { mutableStateOf(false) }
    var confirmingDelete by remember { mutableStateOf(false) }
    val folder by container.settingsRepository.downloadFolder.collectAsStateWithLifecycle()

    AmAlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
        title = { Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column {
                ActionRowItem(
                    icon = Icons.AutoMirrored.Filled.QueueMusic,
                    label = "下一首播放",
                    onClick = {
                        container.playbackManager.playNext(song)
                        onDismiss()
                    },
                )
                ActionRowItem(
                    icon = Icons.Default.Create,
                    label = "重命名",
                    onClick = { renaming = true },
                )
                if (downloaded) {
                    ActionRowItem(
                        icon = Icons.Default.Download,
                        label = "保存到手机 · Music/$folder",
                        onClick = {
                            container.mediaExporter.exportAll(listOf(song), "320", folder)
                            onDismiss()
                        },
                    )
                }
                ActionRowItem(
                    icon = Icons.Default.Delete,
                    label = "删除文件",
                    tint = MaterialTheme.colorScheme.error,
                    onClick = { confirmingDelete = true },
                )
            }
        },
    )

    if (renaming) {
        RenameSongDialog(
            current = song.title,
            onConfirm = { next ->
                renaming = false
                scope.launch {
                    if (downloaded) {
                        // 私有目录里的下载：改记录里的标题即可，磁盘文件名不动
                        container.downloadsRepository.recordsOf(song.key).forEach { row ->
                            container.downloadsRepository.renameDownload(row, next)
                        }
                        PlaybackNotice.brief("已改名为「${next.trim()}」")
                        onChanged()
                    } else {
                        container.localAudioEditor.rename(song, next) { ok ->
                            PlaybackNotice.brief(if (ok) "已改名为「${next.trim()}」" else "系统没允许改名")
                            if (ok) onChanged()
                        }
                    }
                }
                onDismiss()
            },
            onDismiss = { renaming = false },
        )
    }

    if (confirmingDelete) {
        AmAlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text("删除这首歌？") },
            text = {
                Text(
                    text = if (downloaded) "会删掉 App 里保存的这份文件" else "文件会从手机里删除",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingDelete = false
                        scope.launch {
                            if (downloaded) {
                                container.downloadsRepository.deleteSong(song.key)
                                PlaybackNotice.brief("已删除「${song.title}」")
                                onChanged()
                            } else {
                                container.localAudioEditor.delete(listOf(song)) { ok, fail ->
                                    PlaybackNotice.brief(
                                        when {
                                            ok > 0 && fail == 0 -> "已删除「${song.title}」"
                                            ok > 0 -> "已删除 $ok 首，$fail 首没删掉"
                                            else -> "系统没允许删除"
                                        }
                                    )
                                    if (ok > 0) onChanged()
                                }
                            }
                        }
                        onDismiss()
                    },
                ) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmingDelete = false }) { Text("取消") } },
        )
    }
}
