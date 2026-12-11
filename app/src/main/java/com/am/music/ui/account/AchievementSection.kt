package com.am.music.ui.account
import com.am.music.ui.theme.Radius

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.am.music.AppContainer
import com.am.music.data.account.PublicHistoryItem
import com.am.music.data.account.UserStats
import com.am.music.data.account.toPlayableSong
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * 「听歌成就」区：自己的主页和别人的主页共用一套版式（0.7.79 合并）。
 *
 * 自己的：数据来自 profile-stats（本地快照先上屏，云端回来替换），带公开开关；
 * 别人的：数据由主页把 profile-stats-public 的结果传进来（external），只读不带开关。
 * 版式：总览三数字 → 徽章墙 → 常听歌手 → 最近常听（可点播）。
 */
@Composable
fun AchievementSection(
    container: AppContainer,
    modifier: Modifier = Modifier,
    refreshKey: Int = 0,
    external: UserStats? = null,
    showVisibilitySwitch: Boolean = true,
    showOverview: Boolean = true,
) {
    val scope = rememberCoroutineScope()
    var stats by remember { mutableStateOf<UserStats?>(external) }
    var loading by remember { mutableStateOf(external == null) }
    var visible by remember { mutableStateOf(external?.historyPublic ?: true) }
    var error by remember { mutableStateOf<String?>(null) }

    // 他人主页：数据由外面统一拉，这里不再重复请求
    LaunchedEffect(refreshKey, external) {
        if (external != null) {
            stats = external
            visible = external.historyPublic
            loading = false
            return@LaunchedEffect
        }
        // 0.7.45：本地快照先上屏（收藏/歌单数取本地库，秒开），云端回来再整块替换。
        // 以前这里无条件 loading=true 等网络，弱网下整块「正在统计…」，用户以为坏了。
        if (stats == null) {
            container.accountManager.localStats()?.let {
                stats = it
                visible = it.historyPublic
                loading = false
            }
        }
        if (stats == null) loading = true
        container.accountManager.profileStats()
            .onSuccess {
                stats = it
                visible = it.historyPublic
                error = null
            }
            .onFailure {
                // 有本地数据就别用错误盖掉它：徽章照样能看，只是数字是上次同步的
                if (stats == null) error = "成就加载失败，下拉重试"
            }
        loading = false
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "听歌成就",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            stats?.let {
                Text(
                    text = "已解锁 ${it.unlockedCount}/${it.badges.size}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(10.dp))

        val current = stats
        if (current == null) {
            Text(
                text = if (error != null) error!! else if (loading) "正在统计…" else "还没有听歌数据",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@Column
        }

        // 总览：播放次数 / 累计时长 / 听过歌曲（主页统计行已有这些数字时不再重复）
        if (showOverview) {
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                BigStat("播放", current.listen?.playCount?.toString() ?: "—", "次")
                BigStat("累计", formatDuration(current.listen?.listenSec ?: 0L), "")
                BigStat("听过", current.listen?.totalSongs?.toString() ?: "—", "首")
            }
            Spacer(Modifier.height(14.dp))
        }

        // 徽章墙：4 列，未解锁半透明
        val rows = current.badges.chunked(4)
        for (row in rows) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (badge in row) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(Radius.Card))
                            .background(
                                if (badge.unlocked) MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
                                else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f),
                            )
                            .padding(vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = badge.emoji,
                            fontSize = 20.sp,
                            color = if (badge.unlocked) Color.Unspecified else Color.Unspecified.copy(alpha = 0.35f),
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = badge.name,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (badge.unlocked) MaterialTheme.colorScheme.onSurface
                            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        )
                        if (!badge.unlocked) {
                            Spacer(Modifier.height(3.dp))
                            val p by animateFloatAsState(badge.progress.coerceIn(0f, 1f), label = "badge_${badge.id}")
                            Box(
                                Modifier
                                    .padding(horizontal = 12.dp)
                                    .fillMaxWidth()
                                    .height(2.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)),
                            ) {
                                Box(
                                    Modifier
                                        .fillMaxWidth(p)
                                        .height(2.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
                                )
                            }
                        }
                    }
                }
                // 末行补位，保持 4 列等宽
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
            Spacer(Modifier.height(8.dp))
        }

        if (current.topArtists.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = "常听歌手",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = current.topArtists.take(3).joinToString(" · ") { it.artist },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }

        if (current.topSongs.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            Text(
                text = "最常单曲循环",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            val songs = current.topSongs.mapNotNull { it.toPlayableSong() }
            current.topSongs.take(3).forEach { item ->
                val index = songs.indexOfFirst { it.id == item.id }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(Radius.Card))
                        .clickable(enabled = index >= 0) {
                            if (index >= 0) container.playbackManager.playContext(songs, index)
                        }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (item.cover.isNotBlank()) {
                        AsyncImage(
                            model = item.cover,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(Radius.Thumb)),
                        )
                        Spacer(Modifier.width(10.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = item.name,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                        )
                        Text(
                            text = "${item.artist}  ·  播放 ${item.count} 次",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        if (!showVisibilitySwitch) return@Column

        Spacer(Modifier.height(8.dp))
        HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = "公开听歌成就",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = if (visible) "好友能在你的主页看到成就与最近在听" else "好友只能看到基础资料",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = visible,
                onCheckedChange = { on ->
                    visible = on
                    scope.launch {
                        container.accountManager.setHistoryVisibility(on)
                            .onFailure { visible = !on }
                    }
                },
            )
        }
    }
}

@Composable
private fun BigStat(label: String, value: String, unit: String) {
    Column {
        Text(
            text = value + if (unit.isBlank()) "" else unit,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Medium,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 秒 → "3.2 小时" / "42 分钟"（成就区用的粗粒度口径）。 */
fun formatListenDuration(sec: Long): String = formatDuration(sec)

private fun formatDuration(sec: Long): String {
    if (sec <= 0) return "0"
    val hours = sec / 3600.0
    return if (hours >= 1) String.format(Locale.US, "%.1f", hours) + "h" else "${sec / 60}min"
}
