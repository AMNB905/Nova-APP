package com.am.music.ui.artist

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.am.music.data.model.OnlinePlatform
import com.am.music.data.online.Singer
import com.am.music.ui.theme.Radius
import com.am.music.ui.theme.pressScale

/**
 * 歌手头像。
 *
 * 用 2dp 小圆角而不是圆形：这里整页都是方块封面（歌单、专辑、歌曲行全是小圆角），
 * 唯独头像做正圆会让版面出现两种几何语言。缩略图为空的账号是撑满的浅底块。
 */
@Composable
fun SingerAvatar(
    url: String?,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(Radius.Control)
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
        if (!url.isNullOrBlank()) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(size)
                    .clip(shape),
            )
        }
    }
}

/** 搜索结果里的一行歌手：头像 / 名字 / 别名或简介 / 粉丝数。 */
@Composable
fun SingerRow(
    singer: Singer,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .pressScale(0.985f)
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SingerAvatar(url = singer.avatar, size = 44.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = singer.name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val sub = singer.alias.ifBlank { singer.brief }.replace('\n', ' ').trim()
            if (sub.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = sub,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        singer.fansCount?.let { fans ->
            Text(
                text = "${formatCount(fans)} 粉丝",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

/** 分区标题：左侧小标题，右侧可带一句统计。 */
@Composable
fun ArtistSectionHeader(
    title: String,
    trailing: String? = null,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 24.dp, end = 24.dp, top = 18.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = title, style = MaterialTheme.typography.titleSmall)
        if (!trailing.isNullOrBlank()) {
            Text(
                text = trailing,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 12,345 → 1.2万；1.2亿 → 1.2亿。统计数字只用来看量级，不追精确。 */
fun formatCount(value: Long): String = when {
    value >= 100_000_000L -> trimZero(value / 10_000_000L / 10.0) + "亿"
    value >= 10_000L -> trimZero(value / 1_000L / 10.0) + "万"
    else -> value.toString()
}

private fun trimZero(v: Double): String {
    val text = String.format(java.util.Locale.US, "%.1f", v)
    return if (text.endsWith(".0")) text.dropLast(2) else text
}
/**
 * 搜索页顶部的一条「找歌手」：搜歌的时候脑子想的常常是某个人，
 * 四列结果里全是歌，给一条直达歌手主页的路，不用退回搜索框改词。
 */
@Composable
fun ArtistSearchShortcut(
    query: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "找歌手「${query.trim()}」",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "›",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

/**
 * 一行歌手名。
 *
 * 合作曲（`A/B`）拆开逐个显示、逐个可点：点谁就进谁的主页。整串显示的话，
 * 点下去只能搜到「A/B」这个不存在的名字。超过三个只显示前三个 + 「等 N 人」，
 * 单行放不下时也不会把时长挤出屏幕。
 */
@Composable
fun RowScope.ArtistNames(
    artist: String,
    platform: OnlinePlatform?,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    maxShown: Int = 3,
) {
    val names = ArtistNavigator.splitArtists(artist)
    if (names.isEmpty()) return
    val shown = names.take(maxShown)
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        shown.forEachIndexed { index, name ->
            if (index > 0) {
                Text(text = "/", style = style, color = color, maxLines = 1)
            }
            val clickable = ArtistNavigator.canOpen(platform, name)
            Text(
                text = name,
                style = style,
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = if (clickable) {
                    Modifier.clickable { ArtistNavigator.open(platform, name) }
                } else {
                    Modifier
                },
            )
        }
        if (names.size > shown.size) {
            Text(
                text = " 等 ${names.size} 人",
                style = style,
                color = color,
                maxLines = 1,
            )
        }
    }
}