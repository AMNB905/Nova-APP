package com.am.music.ui.account

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.am.music.AppContainer
import com.am.music.data.account.UserStats
import com.am.music.data.account.toPlayableSong
import com.am.music.ui.social.ProfileCard
import com.am.music.ui.social.ProfileChipRow
import com.am.music.ui.social.ProfileDivider
import com.am.music.ui.social.ProfileRow
import com.am.music.ui.social.ProfileSection
import com.am.music.ui.social.ProfileSpace
import com.am.music.ui.theme.Radius
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * 「听歌成就」区：自己的主页和别人的主页共用一套版式（0.7.80 随主页重排）。
 *
 * 自己的：数据来自 profile-stats（本地快照先上屏，云端回来替换），带公开开关；
 * 别人的：数据由主页把 profile-stats-public 的结果传进来（external），只读不带开关。
 * 版式：徽章墙 → 常听歌手 → 最常单曲循环（可点播）→ 公开开关。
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

    val current = stats
    ProfileSection(
        title = "听歌成就",
        modifier = modifier,
        trailing = current?.let { "已解锁 ${it.unlockedCount}/${it.badges.size}" },
    ) {
        if (current == null) {
            Text(
                text = if (error != null) error!! else if (loading) "正在统计…" else "还没有听歌数据",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@ProfileSection
        }

        // 总览：主页统计条已经给过这三个数字，默认不重复
        if (showOverview) {
            Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                BigStat("播放", current.listen?.playCount?.toString() ?: "—", "次")
                BigStat("累计", formatDuration(current.listen?.listenSec ?: 0L), "")
                BigStat("听过", current.listen?.totalSongs?.toString() ?: "—", "首")
            }
            Spacer(Modifier.height(16.dp))
        }

        // 徽章墙：4 列，未解锁压暗并给出进度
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
                            .padding(vertical = 10.dp, horizontal = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = badge.emoji,
                            fontSize = 20.sp,
                            color = if (badge.unlocked) Color.Unspecified else Color.Unspecified.copy(alpha = 0.35f),
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = badge.name,
                            style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.2.sp),
                            color = if (badge.unlocked) MaterialTheme.colorScheme.onSurface
                            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            maxLines = 1,
                        )
                        if (!badge.unlocked) {
                            Spacer(Modifier.height(4.dp))
                            val p by animateFloatAsState(badge.progress.coerceIn(0f, 1f), label = "badge_${badge.id}")
                            Box(
                                Modifier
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
            Spacer(Modifier.height(4.dp))
            SubLabel("常听歌手")
            Spacer(Modifier.height(6.dp))
            ProfileChipRow(current.topArtists.take(3).map { it.artist })
        }

        if (current.topSongs.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            SubLabel("最常单曲循环")
            Spacer(Modifier.height(6.dp))
            val songs = current.topSongs.mapNotNull { it.toPlayableSong() }
            ProfileCard {
                current.topSongs.take(3).forEachIndexed { index, item ->
                    if (index > 0) ProfileDivider()
                    val playIndex = songs.indexOfFirst { it.id == item.id }
                    ProfileRow(
                        title = item.name,
                        subtitle = item.artist,
                        trailing = "${item.count} 次",
                        cover = item.cover.takeIf { it.isNotBlank() },
                        fallback = item.name,
                        onClick = if (playIndex >= 0) ({ container.playbackManager.playContext(songs, playIndex) }) else null,
                    )
                }
            }
        }

        if (!showVisibilitySwitch) return@ProfileSection

        Spacer(Modifier.height(ProfileSpace.Section))
        ProfileCard(contentPadding = 14.dp) {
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
                Spacer(Modifier.width(10.dp))
                Switch(
                    checked = visible,
                    onCheckedChange = { on ->
                        visible = on
                        scope.launch {
                            container.accountManager.setHistoryVisibility(on)
                                .onFailure { visible = !on }
                        }
                    },
                    colors = SwitchDefaults.colors(
                        uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        uncheckedTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
                        uncheckedBorderColor = Color.Transparent,
                    ),
                )
            }
        }
    }
}

@Composable
private fun SubLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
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

/** 秒 → "3.2h" / "42min"（成就区用的粗粒度口径）。 */
fun formatListenDuration(sec: Long): String = formatDuration(sec)

private fun formatDuration(sec: Long): String {
    if (sec <= 0) return "0"
    val hours = sec / 3600.0
    return if (hours >= 1) String.format(Locale.US, "%.1f", hours) + "h" else "${sec / 60}min"
}
