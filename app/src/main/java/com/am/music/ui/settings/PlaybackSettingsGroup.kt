package com.am.music.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.am.music.AppContainer
import com.am.music.data.settings.AudioQuality
import com.am.music.playback.PlaybackNotice
import com.am.music.ui.components.Chip

/** 设置页「播放」分组：音质 / 混播 / 系统媒体岛 / 省流 / 定时关闭。 */
@Composable
internal fun PlaybackSettingsGroup(
    container: AppContainer,
    onShowSleepDialog: () -> Unit,
    onQualityChanged: () -> Unit,
) {
    val quality by container.settingsRepository.quality.collectAsStateWithLifecycle()
    val mixWithOthers by container.settingsRepository.mixWithOthers.collectAsStateWithLifecycle()
    val hideSystemIsland by container.settingsRepository.hideSystemMediaIsland.collectAsStateWithLifecycle()
    val dataSaver by container.settingsRepository.dataSaver.collectAsStateWithLifecycle()
    val sleepRemaining by container.sleepTimer.remainingSeconds.collectAsStateWithLifecycle()

    SettingGroup(title = "播放", summary = quality.label) {
        Row(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AudioQuality.entries.forEach { level ->
                Chip(
                    text = level.label,
                    selected = level == quality,
                    onClick = {
                        container.settingsRepository.setQuality(level)
                        // 切档后旧直链立即失效：清缓存，下一次点播按新档解析
                        container.onlineMusicRepository.clearStreamCache()
                        onQualityChanged()
                    },
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = quality.note + "。之后播放才生效。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 24.dp),
        )

        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp),
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant,
        )

        Text(
            text = "与其他应用同时播放",
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = if (mixWithOthers) {
                "允许与其他应用同时出声。"
            } else {
                "其他应用出声时自动暂停。"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
        Row(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Chip(
                text = "独占",
                selected = !mixWithOthers,
                onClick = { container.settingsRepository.setMixWithOthers(false) },
            )
            Chip(
                text = "同时播放",
                selected = mixWithOthers,
                onClick = { container.settingsRepository.setMixWithOthers(true) },
            )
        }

        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp),
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant,
        )

        Text(
            text = "系统媒体岛",
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = if (hideSystemIsland) {
                "不顶出系统媒体岛，通知栏和按键照常。"
            } else {
                "播放时由系统顶出媒体岛。"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
        Row(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Chip(
                text = "跟随系统",
                selected = !hideSystemIsland,
                onClick = { container.settingsRepository.setHideSystemMediaIsland(false) },
            )
            Chip(
                text = "关闭",
                selected = hideSystemIsland,
                onClick = { container.settingsRepository.setHideSystemMediaIsland(true) },
            )
        }

        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp),
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant,
        )

        // 0.7.33 省流模式：开着就不主动加载任何在线图片（封面/头像/横幅全空）
        Text(
            text = "省流模式",
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = if (dataSaver) {
                "已开启：封面等在线图片一律不加载，音频照常。"
            } else {
                "关闭：正常加载封面与图片。"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
        Row(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Chip(
                text = "关闭",
                selected = !dataSaver,
                onClick = { container.settingsRepository.setDataSaver(false) },
            )
            Chip(
                text = "开启",
                selected = dataSaver,
                onClick = { container.settingsRepository.setDataSaver(true) },
            )
        }

        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 2.dp),
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant,
        )

        ActionRow(
            title = "定时关闭",
            subtitle = if (sleepRemaining > 0L) {
                "还剩 ${formatRemaining(sleepRemaining)}"
            } else {
                "未开启"
            },
            action = if (sleepRemaining > 0L) "取消" else "设置",
            onAction = {
                if (sleepRemaining > 0L) {
                    container.sleepTimer.cancel()
                    PlaybackNotice.brief("已取消定时关闭")
                } else {
                    onShowSleepDialog()
                }
            },
        )
    }
}

/** 剩余时间：一小时以内报 mm:ss，超过报 h:mm:ss。 */
private fun formatRemaining(seconds: Long): String {
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return if (h > 0) {
        "%d:%02d:%02d".format(h, m, s)
    } else {
        "%02d:%02d".format(m, s)
    }
}
