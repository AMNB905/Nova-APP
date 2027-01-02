package com.am.music.ui.stats

import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.am.music.AppContainer
import com.am.music.data.stats.SongMemory
import com.am.music.data.stats.SongMemorySnapshot
import com.am.music.data.stats.formatListeningDuration
import com.am.music.ui.components.AlbumArt
import com.am.music.ui.components.rememberCoverModel
import com.am.music.ui.components.statusBarTopPadding
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

private val MemoryBg = Color(0xFF1B1612)
private val MemoryWarm = Color(0xFFF1C58E)
private val MemoryWhite = Color(0xFFFFFFFF)
private val MemorySoft = Color(0xCCFFFFFF)
private val MemoryFaint = Color(0x8CFFFFFF)

/**
 * 我的回忆坐标：一首歌与你的全部故事（对齐网易云「回忆坐标」的卡片结构）。
 * 第一次听 / 累计播放 / 播放最多的一天 / 红心时间 / 相遇天数 / 常听时间，
 * 再加上累计陪伴、最近一次听、最长连续与年度足迹；数据由云端听歌统计 + 云库恢复。
 */
@Composable
fun SongMemoryScreen(
    container: AppContainer,
    songKey: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SongMemoryViewModel = viewModel { SongMemoryViewModel(container, songKey) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var rulesOpen by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MemoryBg),
    ) {
        MemoryBackdrop(state.snapshot?.memory)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = statusBarTopPadding()),
        ) {
            MemoryTopBar(onBack = onBack, onRules = { rulesOpen = true })
            when {
                state.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = MemoryWarm, strokeWidth = 2.dp)
                }

                state.snapshot == null -> MemoryEmpty()

                else -> MemoryContent(
                    snapshot = state.snapshot!!,
                    cloudSynced = state.cloudSynced,
                    loggedIn = state.loggedIn,
                )
            }
        }
        if (rulesOpen) MemoryRulesDialog(onDismiss = { rulesOpen = false })
    }
}

@Composable
private fun MemoryBackdrop(memory: SongMemory?) {
    val coverModel = rememberCoverModel(memory?.coverUrl)
    Box(Modifier.fillMaxSize()) {
        if (coverModel != null) {
            AsyncImage(
                model = coverModel,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(560.dp)
                    .align(Alignment.TopCenter)
                    .offset(y = (-70).dp)
                    .alpha(0.58f)
                    .blur(54.dp),
            )
        }
        // 暖色光晕 + 暗色渐变，保证白字在浅色/深色封面上都能读清
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0x552C1E12),
                            Color(0xAA1C1611),
                            Color(0xF21B1612),
                            MemoryBg,
                        ),
                        endY = 1500f,
                    ),
                ),
        )
        Box(
            Modifier
                .align(Alignment.TopCenter)
                .size(360.dp)
                .background(
                    Brush.radialGradient(
                        colors = listOf(Color(0x44F1C58E), Color.Transparent),
                    ),
                ),
        )
    }
}

@Composable
private fun MemoryTopBar(onBack: () -> Unit, onRules: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(54.dp)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(MemoryWhite.copy(alpha = 0.09f))
                .clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "返回",
                tint = MemoryWhite,
                modifier = Modifier.size(20.dp),
            )
        }
        Text(
            text = "我的回忆坐标",
            modifier = Modifier.weight(1f),
            textAlign = TextAlign.Center,
            style = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = MemoryWhite),
        )
        Box(
            modifier = Modifier
                .height(40.dp)
                .clip(CircleShape)
                .clickable(onClick = onRules)
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text("规则", style = TextStyle(fontSize = 14.sp, color = MemorySoft))
        }
    }
}

@Composable
private fun MemoryEmpty() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = "还没有这首歌的回忆",
            style = TextStyle(fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = MemoryWhite),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "回忆坐标只记录真实播放。从今天起播放一次，故事就会从这里开始。",
            style = TextStyle(fontSize = 13.sp, color = MemoryFaint),
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun MemoryContent(snapshot: SongMemorySnapshot, cloudSynced: Boolean, loggedIn: Boolean) {
    val memory = snapshot.memory
    val nowMs = remember { System.currentTimeMillis() }
    val zone = remember { ZoneId.systemDefault() }
    val daysMet = remember(memory.firstPlayedAt) { daysTogether(memory.firstPlayedAt, nowMs, zone) }
    val year = remember(nowMs) { Instant.ofEpochMilli(nowMs).atZone(zone).year }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 16.dp),
    ) {
        Spacer(Modifier.height(6.dp))
        MemoryHero(memory, snapshot, daysMet, cloudSynced, loggedIn)
        Spacer(Modifier.height(18.dp))

        MemoryRow(
            left = { FirstListenCard(memory, it) },
            right = { TotalPlayCard(memory, snapshot, year, it) },
        )
        Spacer(Modifier.height(12.dp))
        MemoryRow(
            left = { BestDayCard(memory, it) },
            right = { RedHeartCard(snapshot, it) },
        )
        Spacer(Modifier.height(12.dp))
        MemoryRow(
            left = { MeetDaysCard(daysMet, it) },
            right = { FavoriteTimeCard(memory, it) },
        )
        Spacer(Modifier.height(12.dp))
        MemoryRow(
            left = { CompanionCard(memory, it) },
            right = { LastPlayedCard(memory, nowMs, it) },
        )
        Spacer(Modifier.height(12.dp))
        YearFootprintCard(memory, year)
        Spacer(Modifier.height(28.dp))
        HowToFindMemorySection()
        Spacer(Modifier.height(28.dp))
    }
}

@Composable
private fun MemoryHero(
    memory: SongMemory,
    snapshot: SongMemorySnapshot,
    daysMet: Int,
    cloudSynced: Boolean,
    loggedIn: Boolean,
) {
    val cover = memory.coverUrl?.takeIf { it.isNotBlank() }?.let {
        runCatching { Uri.parse(it) }.getOrNull()
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(86.dp)
                .clip(CircleShape)
                .background(MemoryWhite.copy(alpha = 0.08f))
                .border(1.dp, MemoryWhite.copy(alpha = 0.18f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            AlbumArt(
                uri = cover,
                size = 78.dp,
                shape = CircleShape,
                songKey = memory.songKey,
            )
        }
        Spacer(Modifier.width(15.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = memory.title,
                style = TextStyle(fontSize = 26.sp, fontWeight = FontWeight.Bold, color = MemoryWhite),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = memory.artist,
                style = TextStyle(fontSize = 14.sp, color = MemorySoft),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(MemoryWarm),
                )
                Spacer(Modifier.width(6.dp))
                val cloudText = when {
                    cloudSynced -> "已云端同步"
                    loggedIn -> "云端同步中"
                    else -> "登录后云端同步"
                }
                Text(
                    text = "已陪你 ${daysMet} 天 · $cloudText",
                    style = TextStyle(fontSize = 11.sp, color = MemoryWarm.copy(alpha = 0.92f)),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun MemoryRow(
    left: @Composable (Modifier) -> Unit,
    right: @Composable (Modifier) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        left(Modifier.weight(1f).fillMaxHeight())
        right(Modifier.weight(1f).fillMaxHeight())
    }
}

@Composable
private fun MemoryGlassCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(MemoryWhite.copy(alpha = 0.19f), MemoryWhite.copy(alpha = 0.08f)),
                ),
            )
            .border(0.6.dp, MemoryWhite.copy(alpha = 0.13f), shape)
            .padding(16.dp),
        content = content,
    )
}

@Composable
private fun CardLabel(text: String) {
    Text(
        text = text,
        style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, color = MemorySoft),
    )
}

@Composable
private fun FirstListenCard(memory: SongMemory, modifier: Modifier = Modifier) {
    MemoryGlassCard(modifier) {
        CardLabel("第一次听")
        Spacer(Modifier.height(5.dp))
        Text(
            text = memory.title,
            style = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = MemoryWhite),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = formatDateDot(memory.firstPlayedAt),
            style = TextStyle(fontSize = 12.sp, color = MemoryFaint),
        )
        Spacer(Modifier.height(12.dp))
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            HorizonClock(Modifier.size(58.dp))
            Spacer(Modifier.height(6.dp))
            Text(
                text = formatTimeHm(memory.firstPlayedAt),
                style = TextStyle(fontSize = 21.sp, fontWeight = FontWeight.SemiBold, color = MemoryWhite),
            )
        }
    }
}

@Composable
private fun HorizonClock(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val cx = w * 0.5f
        val cy = h * 0.70f
        val r = w * 0.30f
        // 地平线
        drawLine(
            color = MemoryWhite.copy(alpha = 0.32f),
            start = Offset(w * 0.12f, cy),
            end = Offset(w * 0.88f, cy),
            strokeWidth = 1.4.dp.toPx(),
            cap = StrokeCap.Round,
        )
        // 圆形轮廓 + 下半球填充
        drawCircle(
            color = MemoryWhite.copy(alpha = 0.82f),
            radius = r,
            center = Offset(cx, cy),
            style = Stroke(width = 1.8.dp.toPx()),
        )
        clipRect(left = cx - r, top = cy, right = cx + r, bottom = cy + r) {
            drawCircle(
                color = MemoryWhite.copy(alpha = 0.86f),
                radius = r,
                center = Offset(cx, cy),
            )
        }
        // 向上的小箭头
        val arrowBottom = cy - r - 3.dp.toPx()
        val arrowTop = arrowBottom - 9.dp.toPx()
        drawLine(
            color = MemoryWhite.copy(alpha = 0.9f),
            start = Offset(cx, arrowBottom),
            end = Offset(cx, arrowTop),
            strokeWidth = 1.8.dp.toPx(),
            cap = StrokeCap.Round,
        )
        drawLine(
            color = MemoryWhite.copy(alpha = 0.9f),
            start = Offset(cx - 4.dp.toPx(), arrowTop + 4.dp.toPx()),
            end = Offset(cx, arrowTop),
            strokeWidth = 1.8.dp.toPx(),
            cap = StrokeCap.Round,
        )
        drawLine(
            color = MemoryWhite.copy(alpha = 0.9f),
            start = Offset(cx + 4.dp.toPx(), arrowTop + 4.dp.toPx()),
            end = Offset(cx, arrowTop),
            strokeWidth = 1.8.dp.toPx(),
            cap = StrokeCap.Round,
        )
    }
}

@Composable
private fun TotalPlayCard(
    memory: SongMemory,
    snapshot: SongMemorySnapshot,
    year: Int,
    modifier: Modifier = Modifier,
) {
    MemoryGlassCard(modifier) {
        CardLabel("累计播放")
        Spacer(Modifier.height(3.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = memory.playCount.toString(),
                style = TextStyle(fontSize = 27.sp, fontWeight = FontWeight.Bold, color = MemoryWhite),
            )
            Text(
                text = " 次",
                style = TextStyle(fontSize = 14.sp, color = MemorySoft),
                modifier = Modifier.padding(bottom = 3.dp),
            )
        }
        Spacer(Modifier.height(3.dp))
        val subtitle = when {
            snapshot.beatPercent > 0 -> "超越了全站${snapshot.beatPercent}%的用户"
            snapshot.playRank > 0 && snapshot.totalSongs > 0 -> "在听过的${snapshot.totalSongs}首歌里排第${snapshot.playRank}"
            memory.longestStreakDays > 1 -> "最长连续 ${memory.longestStreakDays} 天都在听"
            else -> "每一次播放都算数"
        }
        Text(
            text = subtitle,
            style = TextStyle(fontSize = 11.sp, color = MemoryFaint),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(6.dp))
        MemorySparkline(
            values = memory.monthlyPlayCounts,
            modifier = Modifier
                .fillMaxWidth()
                .height(46.dp),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "今年 ${memory.thisYearPlayCount} 次",
                style = TextStyle(fontSize = 10.sp, color = MemoryFaint),
            )
            Text(
                text = "${year}年",
                style = TextStyle(fontSize = 10.sp, color = MemoryFaint),
            )
        }
    }
}

@Composable
private fun MemorySparkline(values: List<Int>, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val vals = if (values.isEmpty()) List(12) { 0 } else values
        val max = vals.maxOrNull()?.coerceAtLeast(1) ?: 1
        val allZero = vals.all { it <= 0 }
        val points = vals.mapIndexed { index, value ->
            val x = if (vals.size == 1) w / 2f else w * index / (vals.size - 1).toFloat()
            val y = if (allZero) h * 0.78f else h * (0.90f - 0.74f * value / max)
            Offset(x, y)
        }
        val line = Path().apply {
            moveTo(points.first().x, points.first().y)
            for (i in 1 until points.size) {
                val prev = points[i - 1]
                val cur = points[i]
                val midX = (prev.x + cur.x) / 2f
                cubicTo(midX, prev.y, midX, cur.y, cur.x, cur.y)
            }
        }
        val fill = Path().apply {
            moveTo(points.first().x, points.first().y)
            for (i in 1 until points.size) {
                val prev = points[i - 1]
                val cur = points[i]
                val midX = (prev.x + cur.x) / 2f
                cubicTo(midX, prev.y, midX, cur.y, cur.x, cur.y)
            }
            lineTo(points.last().x, h)
            lineTo(points.first().x, h)
            close()
        }
        drawPath(
            path = fill,
            brush = Brush.verticalGradient(
                colors = listOf(MemoryWhite.copy(alpha = if (allZero) 0.06f else 0.22f), Color.Transparent),
                endY = h,
            ),
        )
        drawPath(
            path = line,
            color = MemoryWhite.copy(alpha = if (allZero) 0.28f else 0.86f),
            style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        if (!allZero) {
            val peak = vals.indices.maxByOrNull { vals[it] } ?: 0
            drawCircle(
                color = MemoryWhite.copy(alpha = 0.24f),
                radius = 7.dp.toPx(),
                center = points[peak],
            )
            drawCircle(
                color = MemoryWhite,
                radius = 3.2.dp.toPx(),
                center = points[peak],
            )
        }
    }
}

@Composable
private fun BestDayCard(memory: SongMemory, modifier: Modifier = Modifier) {
    MemoryGlassCard(modifier) {
        CardLabel("播放最多的一天")
        Spacer(Modifier.height(6.dp))
        Text(
            text = memory.bestDay?.let { formatDayKeyDot(it) } ?: "还在等待",
            style = TextStyle(fontSize = 21.sp, fontWeight = FontWeight.SemiBold, color = MemoryWhite),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(5.dp))
        val detail = when {
            memory.bestDay == null -> "多听几遍，这里就会亮起来"
            memory.bestDayPlays > 0 -> "这一天播放了 ${memory.bestDayPlays} 次"
            memory.bestDayListenMs > 0 -> "这一天听了 ${formatListeningDuration(memory.bestDayListenMs)}"
            else -> "这一定是很特别的一天吧"
        }
        Text(
            text = detail,
            style = TextStyle(fontSize = 11.sp, color = MemoryFaint),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (memory.bestDay != null && memory.bestDayPlays > 0) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = "这一定是很特别的一天吧",
                style = TextStyle(fontSize = 11.sp, color = MemoryWhite.copy(alpha = 0.45f)),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun RedHeartCard(snapshot: SongMemorySnapshot, modifier: Modifier = Modifier) {
    MemoryGlassCard(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CardLabel("红心时间")
            Spacer(Modifier.width(6.dp))
            Icon(
                imageVector = Icons.Default.Favorite,
                contentDescription = null,
                tint = if (snapshot.liked) Color(0xFFFF7D8A) else MemoryWhite.copy(alpha = 0.3f),
                modifier = Modifier.size(14.dp),
            )
        }
        Spacer(Modifier.height(6.dp))
        val label = when {
            snapshot.liked && snapshot.likedAt > 0L -> formatDateDot(snapshot.likedAt)
            snapshot.liked -> "已点亮红心"
            else -> "未点亮红心"
        }
        Text(
            text = label,
            style = TextStyle(fontSize = 21.sp, fontWeight = FontWeight.SemiBold, color = MemoryWhite),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(5.dp))
        val subtitle = when {
            snapshot.liked && snapshot.likedAt > 0L -> "我们的故事从这里开始"
            snapshot.liked -> "红心已点亮，回忆从今天开始"
            else -> "点亮红心，从今天开始记录"
        }
        Text(
            text = subtitle,
            style = TextStyle(fontSize = 11.sp, color = MemoryFaint),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun MeetDaysCard(daysMet: Int, modifier: Modifier = Modifier) {
    MemoryGlassCard(modifier) {
        CardLabel("相遇天数")
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = daysMet.toString(),
                style = TextStyle(fontSize = 26.sp, fontWeight = FontWeight.Bold, color = MemoryWhite),
            )
            Text(
                text = " 天",
                style = TextStyle(fontSize = 14.sp, color = MemorySoft),
                modifier = Modifier.padding(bottom = 3.dp),
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (daysMet <= 1) "今天刚刚相遇" else "喜欢的歌就要听到天荒地老",
            style = TextStyle(fontSize = 11.sp, color = MemoryFaint),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun FavoriteTimeCard(memory: SongMemory, modifier: Modifier = Modifier) {
    MemoryGlassCard(modifier) {
        CardLabel("常听时间")
        Spacer(Modifier.height(6.dp))
        val start = memory.favoriteHourStart.coerceIn(0, 21)
        val end = start + 3
        Text(
            text = "$start:00-$end:00",
            style = TextStyle(fontSize = 21.sp, fontWeight = FontWeight.SemiBold, color = MemoryWhite),
            maxLines = 1,
        )
        Spacer(Modifier.height(5.dp))
        Text(
            text = timeMood(start),
            style = TextStyle(fontSize = 11.sp, color = MemoryFaint),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CompanionCard(memory: SongMemory, modifier: Modifier = Modifier) {
    MemoryGlassCard(modifier) {
        CardLabel("累计陪伴")
        Spacer(Modifier.height(5.dp))
        Text(
            text = formatListeningDuration(memory.totalListenMs),
            style = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = MemoryWhite),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(5.dp))
        Text(
            text = "在 ${memory.playDays} 天里听过这首歌",
            style = TextStyle(fontSize = 11.sp, color = MemoryFaint),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun LastPlayedCard(memory: SongMemory, nowMs: Long, modifier: Modifier = Modifier) {
    MemoryGlassCard(modifier) {
        CardLabel("最近一次听")
        Spacer(Modifier.height(6.dp))
        Text(
            text = formatDateDot(memory.lastPlayedAt),
            style = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = MemoryWhite),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(5.dp))
        Text(
            text = "${formatTimeHm(memory.lastPlayedAt)} · ${relativeDay(memory.lastPlayedAt, nowMs)}",
            style = TextStyle(fontSize = 11.sp, color = MemoryFaint),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun YearFootprintCard(memory: SongMemory, year: Int) {
    val values = memory.monthlyPlayCounts
    val max = values.maxOrNull() ?: 0
    val peakMonth = values.indices.maxByOrNull { values[it] }?.takeIf { max > 0 }?.plus(1)
    MemoryGlassCard(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CardLabel("这一年的足迹")
            Text(
                text = if (max > 0) "${year} 年 · ${memory.thisYearPlayCount} 次" else "等待今年的第一次播放",
                style = TextStyle(fontSize = 11.sp, color = MemoryFaint),
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            for (i in 0 until 12) {
                val count = values.getOrElse(i) { 0 }
                val ratio = if (max > 0) count.toFloat() / max else 0f
                val height = if (count > 0) 8.dp + 42.dp * ratio else 4.dp
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(height)
                        .clip(RoundedCornerShape(4.dp))
                        .background(
                            if (count > 0) {
                                if (i + 1 == peakMonth) MemoryWarm else MemoryWhite.copy(alpha = 0.38f)
                            } else {
                                MemoryWhite.copy(alpha = 0.12f)
                            },
                        ),
                )
            }
        }
        Spacer(Modifier.height(5.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("1月", style = TextStyle(fontSize = 10.sp, color = MemoryFaint))
            Text(
                text = peakMonth?.let { "最常在 ${it} 月听这首歌" } ?: "每个月都值得被记住",
                style = TextStyle(fontSize = 10.sp, color = MemoryFaint),
            )
            Text("12月", style = TextStyle(fontSize = 10.sp, color = MemoryFaint))
        }
    }
}

@Composable
private fun HowToFindMemorySection() {
    Column(Modifier.fillMaxWidth()) {
        Text(
            text = "如何找到回忆坐标",
            style = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.Bold, color = MemoryWhite),
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "每一首歌都有属于你的坐标，记录会跟着账号走。",
            style = TextStyle(fontSize = 12.sp, color = MemoryFaint),
        )
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GuideCard("01", "打开歌曲信息", "在播放页的更多菜单里进入「歌曲信息」")
            GuideCard("02", "查看听歌记录", "在「听歌记录」里点一下「查看回忆坐标」")
            GuideCard("03", "云端永久保存", "登录 Nova 账号后自动上传，删了 App 重新登录也不丢")
        }
    }
}

@Composable
private fun GuideCard(number: String, title: String, desc: String) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier = Modifier
            .width(176.dp)
            .clip(shape)
            .background(MemoryWhite.copy(alpha = 0.075f))
            .border(0.6.dp, MemoryWhite.copy(alpha = 0.1f), shape)
            .padding(14.dp),
    ) {
        Text(
            text = number,
            style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MemoryWarm),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = title,
            style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MemoryWhite),
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = desc,
            style = TextStyle(fontSize = 11.sp, color = MemoryFaint, lineHeight = 16.sp),
        )
    }
}

@Composable
private fun MemoryRulesDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF2A231D),
        titleContentColor = MemoryWhite,
        textContentColor = MemorySoft,
        title = {
            Text("回忆坐标怎么算", style = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.SemiBold))
        },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RuleLine("数据起点", "只统计 2027 年 1 月 2 日之后的真实播放，旧版听歌时长不做近似补全")
                RuleLine("第一次听", "第一次开始播放这首歌的时间")
                RuleLine("累计播放", "每次开始播放计 1 次；暂停后继续播放、切歌回来都不重复计")
                RuleLine("播放最多的一天", "单日播放次数最多的一天，次数相同时取当天收听更久的那天")
                RuleLine("红心时间", "第一次收藏（点亮红心）这首歌的日期，上线前的收藏不展示旧日期")
                RuleLine("相遇天数", "从第一次听这首歌到今天，按自然日计算")
                RuleLine("常听时间", "播放最集中的连续 3 小时时段")
                RuleLine("云端保存", "听歌次数、首次播放、红心时间都会同步到你的账号，删除 App 后重新登录即可恢复")
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("知道了", color = MemoryWarm, fontWeight = FontWeight.SemiBold)
            }
        },
    )
}

@Composable
private fun RuleLine(title: String, body: String) {
    Column {
        Text(title, style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MemoryWhite))
        Text(body, style = TextStyle(fontSize = 12.sp, color = MemoryFaint, lineHeight = 17.sp))
    }
}

private fun formatDateDot(ms: Long): String {
    if (ms <= 0L) return "——"
    val date = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()
    return "%04d.%02d.%02d".format(date.year, date.monthValue, date.dayOfMonth)
}

private fun formatDayKeyDot(dayKey: String): String =
    runCatching {
        val date = LocalDate.parse(dayKey)
        "%04d.%02d.%02d".format(date.year, date.monthValue, date.dayOfMonth)
    }.getOrDefault(dayKey.replace("-", "."))

private fun formatTimeHm(ms: Long): String {
    if (ms <= 0L) return "--:--"
    val time = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalTime()
    return "%02d:%02d".format(time.hour, time.minute)
}

private fun daysTogether(firstPlayedAt: Long, nowMs: Long, zone: ZoneId): Int {
    if (firstPlayedAt <= 0L) return 1
    val first = Instant.ofEpochMilli(firstPlayedAt).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    return (ChronoUnit.DAYS.between(first, today) + 1).coerceAtLeast(1).toInt()
}

private fun relativeDay(ms: Long, nowMs: Long): String {
    if (ms <= 0L) return "等待下一次播放"
    val zone = ZoneId.systemDefault()
    val then = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    val days = ChronoUnit.DAYS.between(then, today)
    return when {
        days <= 0L -> "今天"
        days == 1L -> "昨天"
        days < 30L -> "${days}天前"
        else -> "${days / 30}个月前"
    }
}

private fun timeMood(hour: Int): String = when (hour) {
    0, 1, 2, 3 -> "夜深了，音乐还在陪你"
    4, 5, 6, 7 -> "清晨的第一缕音乐，开启一天好心情"
    8, 9, 10, 11 -> "上午的时光，有音乐刚刚好"
    12, 13, 14, 15, 16 -> "午后的慵懒，交给这首歌"
    17, 18, 19 -> "傍晚的温柔陪伴"
    else -> "夜晚的耳机，只属于你"
}
