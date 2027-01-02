@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.am.music.ui.video

import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.am.music.AppContainer
import com.am.music.data.video.BangumiDetail
import com.am.music.data.video.Episode
import com.am.music.data.video.RelatedItem
import com.am.music.data.video.isMovieId
import com.am.music.ui.theme.Radius
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/**
 * 影视详情：封面与资料、简介、选集、相关推荐。
 * 番剧与电影共用这一页（电影 ID >= MOVIE_ID_BASE），只是文案与选集标签按影片形态调整。
 * 三个接口并行拉取，详情是主数据，剧集/相关失败不影响详情展示。
 */
@Composable
fun VideoDetailScreen(
    container: AppContainer,
    bangumiId: Int,
    onBack: () -> Unit,
    onOpenBangumi: (Int) -> Unit,
    onPlay: (Int, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val api = container.anichApi
    var detail by remember(bangumiId) { mutableStateOf<BangumiDetail?>(null) }
    var episodes by remember(bangumiId) { mutableStateOf<List<Episode>>(emptyList()) }
    var related by remember(bangumiId) { mutableStateOf<List<RelatedItem>>(emptyList()) }
    var loading by remember(bangumiId) { mutableStateOf(true) }
    var error by remember(bangumiId) { mutableStateOf(false) }
    var tick by remember(bangumiId) { mutableIntStateOf(0) }
    var showAllEpisodes by remember(bangumiId) { mutableStateOf(false) }

    LaunchedEffect(bangumiId, tick) {
        loading = true
        error = false
        coroutineScope {
            val d = async { api.detail(bangumiId) }
            val e = async { api.episodes(bangumiId) }
            val r = async { api.related(bangumiId) }
            val dd = d.await()
            detail = dd
            episodes = e.await().orEmpty()
            related = r.await().orEmpty()
            error = dd == null
        }
        loading = false
    }

    val movie = isMovieId(bangumiId)
    Column(modifier = modifier.fillMaxSize()) {
        VideoTopBar(
            title = detail?.title?.takeIf { it.isNotBlank() } ?: if (movie) "影片详情" else "番剧详情",
            onBack = onBack,
        )
        when {
            loading && detail == null -> LoadingBox()
            error && detail == null -> VideoMessage(
                text = "加载失败，请稍后重试",
                actionText = "重试",
                onAction = { tick++ },
            )
            else -> {
                val d = detail ?: return@Column
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 36.dp),
                ) {
                    item {
                        DetailHeader(d)
                    }
                    item {
                        Spacer(Modifier.height(12.dp))
                    }
                    if (d.overview.isNotBlank() || d.taglines.isNotBlank()) {
                        item {
                            Column(modifier = Modifier.padding(horizontal = 24.dp)) {
                                if (d.overview.isNotBlank()) {
                                    Text(
                                        text = d.overview,
                                        style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 24.sp),
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
                                    )
                                }
                                if (d.taglines.isNotBlank()) {
                                    Text(
                                        text = d.taglines,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(top = 6.dp),
                                    )
                                }
                            }
                        }
                    }

                    item {
                        SectionHeader(
                            title = if (movie) "播放" else "剧集",
                            trailing = if (!movie && episodes.isNotEmpty()) "${episodes.size} 集" else "",
                            modifier = Modifier.padding(top = 20.dp),
                        )
                    }
                    item {
                        if (episodes.isEmpty()) {
                            Text(
                                text = if (movie) "暂无可播放版本" else "暂无剧集",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp),
                            )
                        } else {
                            val visible = if (showAllEpisodes) episodes else episodes.take(60)
                            FlowRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 24.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                visible.forEach { ep ->
                                    VideoChip(
                                        text = episodeLabel(ep, movie),
                                        onClick = { onPlay(bangumiId, ep.sort) },
                                    )
                                }
                                if (episodes.size > 60) {
                                    VideoChip(
                                        text = if (showAllEpisodes) "收起" else "展开全部 ${episodes.size} 集",
                                        onClick = { showAllEpisodes = !showAllEpisodes },
                                    )
                                }
                            }
                        }
                    }

                    if (related.isNotEmpty()) {
                        item {
                            SectionHeader(
                                title = "相关推荐",
                                modifier = Modifier.padding(top = 20.dp),
                            )
                        }
                        item {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                items(related, key = { "${it.id}-${it.type}" }) { r ->
                                    PosterCard(
                                        title = r.title.ifBlank { r.name },
                                        image = r.image,
                                        subtitle = r.tagline,
                                        onClick = { onOpenBangumi(r.id) },
                                        modifier = Modifier.width(112.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailHeader(d: BangumiDetail) {
    Column(modifier = Modifier.padding(horizontal = 24.dp)) {
        Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
            AsyncImage(
                model = d.image,
                contentDescription = d.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(width = 108.dp, height = 150.dp)
                    .shadow(
                        elevation = 12.dp,
                        shape = VideoPosterShape,
                        ambientColor = Color.Black.copy(alpha = 0.18f),
                        spotColor = Color.Black.copy(alpha = 0.2f),
                    )
                    .clip(VideoPosterShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .border(
                        width = 0.6.dp,
                        brush = Brush.verticalGradient(
                            listOf(Color.White.copy(alpha = 0.42f), Color.White.copy(alpha = 0.04f)),
                        ),
                        shape = VideoPosterShape,
                    ),
            )
            Spacer(Modifier.width(18.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = d.title,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.2).sp,
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                val alt = d.titles.filter { it.isNotBlank() && it != d.title }.take(3)
                if (alt.isNotEmpty()) {
                    Text(
                        text = alt.joinToString(" / "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                val mainRating = d.rating.firstOrNull { it.score > 0.0 }
                if (mainRating != null) {
                    RatingLine(
                        score = mainRating.score,
                        site = mainRating.site,
                        count = mainRating.count,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                Spacer(Modifier.height(6.dp))
                val meta = buildList {
                    val status = videoStatusLabel(d.status)
                    if (status.isNotBlank()) add(status)
                    if (d.episodesTotal > 0 && !isMovieId(d.id)) add("全 ${d.episodesTotal} 集")
                    val date = formatVideoDate(d.airdate)
                    if (date.isNotEmpty()) add(date.take(4))
                    if (d.lang.isNotBlank()) add(d.lang)
                    if (d.region.isNotEmpty()) add(d.region.joinToString("/"))
                }
                if (meta.isNotEmpty()) {
                    Text(
                        text = meta.joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (d.genres.isNotEmpty()) {
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                d.genres.forEach { g -> VideoChip(text = g) }
            }
        }
        val marks = d.marks.take(10)
        if (marks.isNotEmpty()) {
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                marks.forEach { m ->
                    VideoChip(
                        text = if (m.count > 0) "${m.name} ${m.count}" else m.name,
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String, modifier: Modifier = Modifier, trailing: String = "") {
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium.copy(
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.2).sp,
            ),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        if (trailing.isNotBlank()) {
            Text(
                text = trailing,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun episodeLabel(ep: Episode, movie: Boolean = false): String {
    if (movie) return ep.title.trim().ifEmpty { "正片" }
    return buildString {
        append("第 ${ep.sort} 集")
        val t = ep.title.trim()
        val generic = t == "第${ep.sort}集" || t == "第 ${ep.sort} 集" || t.isBlank()
        if (!generic) {
            append(" ")
            append(if (t.length > 10) t.take(10) + "…" else t)
        }
    }
}
