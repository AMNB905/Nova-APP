package com.am.music.ui.playlists

import android.net.Uri
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.am.music.data.db.PlaylistWithCount
import com.am.music.ui.components.AmAlertDialog
import com.am.music.ui.components.CodaGlassSurface
import com.am.music.ui.components.FadingImage
import com.am.music.ui.components.SkeletonBlock
import com.am.music.ui.components.dragReorderContainer
import com.am.music.ui.components.rememberCoverModel
import com.am.music.ui.components.rememberDragReorderState
import com.am.music.ui.components.rememberUriModel
import com.am.music.ui.theme.Motion
import com.am.music.ui.theme.pressScale
import java.io.File
import kotlin.math.roundToInt

/**
 * 歌单页的 Coda 部件（对应 Coda Sources/Coda/Features/Shared/AggregateLibrarySections.swift
 * 与 DesignSystem/Cards.swift）：
 * - 封面圆角 22dp，0.5dp 的 8% 主文字色描边；
 * - 左上角黑色 45% 胶囊徽标：图标 + 歌曲数（10sp semibold，等宽数字）；
 * - 封面下 8dp 是 15sp medium 的歌单名，固定两行高度；
 * - 两列等宽网格，列距 16dp、行距 24dp、页面左右 20dp。
 */

internal val CodaPlaylistCoverRadius = 22.dp
internal val CodaPlaylistPageInset = 20.dp

internal data class CodaPlaylistMenuAction(
    val label: String,
    val icon: ImageVector? = null,
    val onClick: () -> Unit,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CodaPlaylistCard(
    title: String,
    countLabel: String,
    badgeIcon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    coverPath: String? = null,
    coverUrl: String? = null,
    coverUri: String? = null,
    placeholderIcon: ImageVector = Icons.AutoMirrored.Filled.QueueMusic,
    placeholderTint: Color? = null,
    placeholderBackground: Color? = null,
    menuActions: List<CodaPlaylistMenuAction> = emptyList(),
) {
    val shape = RoundedCornerShape(CodaPlaylistCoverRadius)
    var menuExpanded by remember { mutableStateOf(false) }
    val tint = placeholderTint ?: MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)
    val background = placeholderBackground ?: MaterialTheme.colorScheme.surfaceVariant

    Box(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .pressScale(0.97f)
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = if (menuActions.isNotEmpty()) {
                        { menuExpanded = true }
                    } else {
                        null
                    },
                ),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(shape)
                    .background(background),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = placeholderIcon,
                    contentDescription = null,
                    modifier = Modifier.size(30.dp),
                    tint = tint,
                )
                PlaylistCoverImage(
                    coverPath = coverPath,
                    coverUrl = coverUrl,
                    coverUri = coverUri,
                    modifier = Modifier.matchParentSize(),
                )
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .border(0.5.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f), shape),
                )
                CodaCoverInfoBadge(
                    icon = badgeIcon,
                    text = countLabel,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp),
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = title,
                style = TextStyle(
                    fontSize = 17.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = (-0.1).sp,
                ),
                color = MaterialTheme.colorScheme.onSurface,
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (menuActions.isNotEmpty()) {
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
            ) {
                menuActions.forEach { action ->
                    DropdownMenuItem(
                        text = { Text(action.label) },
                        leadingIcon = action.icon?.let { icon ->
                            {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                        onClick = {
                            menuExpanded = false
                            action.onClick()
                        },
                    )
                }
            }
        }
    }
}

/** 封面的优先级照旧：自定义封面 > 第一首歌的在线封面 / 本地 URI > 占位图标。 */
@Composable
internal fun PlaylistCoverImage(
    coverPath: String?,
    coverUrl: String?,
    coverUri: String?,
    modifier: Modifier = Modifier,
) {
    val custom = coverPath?.takeIf { File(it).isFile }?.let { Uri.fromFile(File(it)) }
    val model = rememberUriModel(custom)
        ?: rememberCoverModel(coverUrl)
        ?: rememberUriModel(coverUri?.let { Uri.parse(it) })
    if (model != null) {
        FadingImage(
            model = model,
            modifier = modifier,
            contentScale = ContentScale.Crop,
        )
    }
}

/** Coda CoverBadge：黑底 45% 胶囊，白色图标 + 白色 10sp semibold 等宽文字。 */
@Composable
private fun CodaCoverInfoBadge(
    icon: ImageVector,
    text: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.45f))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(12.dp),
            tint = Color.White,
        )
        Text(
            text = text,
            style = TextStyle(
                fontSize = 10.sp,
                lineHeight = 12.sp,
                fontWeight = FontWeight.SemiBold,
                fontFeatureSettings = "tnum",
            ),
            color = Color.White,
            maxLines = 1,
        )
    }
}

/** Coda 的小玻璃胶囊 / 圆圈按钮：高 36dp，按下去缩到 94%。 */
@Composable
internal fun CodaGlassIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: androidx.compose.ui.graphics.Shape = CircleShape,
    horizontalPadding: Int = 0,
    fill: Boolean = true,
    content: @Composable () -> Unit,
) {
    CodaGlassSurface(
        modifier = modifier.height(36.dp),
        shape = shape,
    ) {
        Row(
            modifier = (if (fill) Modifier.fillMaxSize() else Modifier.height(36.dp))
                .pressScale(0.94f)
                .clickable(onClick = onClick)
                .padding(horizontal = horizontalPadding.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            content()
        }
    }
}

/** 两列歌单骨架：封面 22dp 圆角 + 两行标题占位，尺寸与真卡片一致。 */
@Composable
internal fun CodaPlaylistSkeletonGrid(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = CodaPlaylistPageInset),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        repeat(2) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                repeat(2) {
                    Column(Modifier.weight(1f)) {
                        SkeletonBlock(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f),
                            corner = CodaPlaylistCoverRadius,
                        )
                        Spacer(Modifier.height(8.dp))
                        SkeletonBlock(
                            modifier = Modifier
                                .fillMaxWidth(0.86f)
                                .height(16.dp),
                            corner = 4.dp,
                        )
                        Spacer(Modifier.height(6.dp))
                        SkeletonBlock(
                            modifier = Modifier
                                .fillMaxWidth(0.45f)
                                .height(12.dp),
                            corner = 4.dp,
                        )
                    }
                }
            }
        }
    }
}

/** 「最近播放」被收起后的一行提示，给回一条恢复的路。 */
@Composable
internal fun RecentHiddenHint(onShow: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = CodaPlaylistPageInset)
            .padding(top = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "已隐藏「最近播放」",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "恢复显示",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .clip(CircleShape)
                .pressScale(0.94f)
                .clickable(onClick = onShow)
                .padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

/**
 * Coda LibraryPlaylistOrderSheet：拖动调整歌单顺序，底部可恢复默认。
 * 顺序只在点「完成」后保存；取消 / 下滑关闭都不改。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CodaPlaylistOrderSheet(
    playlists: List<PlaylistWithCount>,
    onSave: (List<Long>?) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var entries by remember(playlists) { mutableStateOf(playlists) }
    val listState = rememberLazyListState()
    val dragState = rememberDragReorderState(
        listState = listState,
        itemCount = { entries.size },
        onMove = { from, to ->
            val mutable = entries.toMutableList()
            val moved = mutable.removeAt(from)
            mutable.add(to.coerceIn(0, mutable.size), moved)
            entries = mutable
        },
        onFinished = {},
        rowHeight = 68.dp,
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.86f)
                .navigationBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDismiss) { Text("取消") }
                Text(
                    text = "调整歌单顺序",
                    style = TextStyle(
                        fontSize = 17.sp,
                        lineHeight = 22.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { onSave(entries.map { it.id }) }) { Text("完成") }
            }

            Box(modifier = Modifier.weight(1f)) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .dragReorderContainer(dragState, enabled = entries.size >= 2),
                    contentPadding = PaddingValues(top = 4.dp),
                ) {
                    itemsIndexed(entries, key = { _, item -> "playlist-order-${item.id}" }) { index, entry ->
                        val key = "playlist-order-${entry.id}"
                        val isDragging = dragState.dragging(key)
                        val shiftY by animateFloatAsState(
                            targetValue = dragState.shiftFor(index),
                            animationSpec = tween(Motion.MICRO),
                            label = "playlistOrderShift",
                        )
                        CodaPlaylistOrderRow(
                            entry = entry,
                            modifier = Modifier
                                .fillMaxWidth()
                                .graphicsLayer {
                                    translationY = shiftY
                                    if (isDragging) alpha = 0f
                                }
                                .onSizeChanged { dragState.updateRowHeight(it.height.toFloat()) },
                        )
                    }
                }
                val draggingKey = dragState.draggingKey
                val draggingEntry = draggingKey
                    ?.let { key -> entries.firstOrNull { "playlist-order-${it.id}" == key } }
                if (draggingEntry != null) {
                    val sheetShape = RoundedCornerShape(14.dp)
                    CodaPlaylistOrderRow(
                        entry = draggingEntry,
                        showHandle = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .offset { IntOffset(0, dragState.overlayTopPx.roundToInt()) }
                            .shadow(10.dp, sheetShape)
                            .background(MaterialTheme.colorScheme.surface, sheetShape),
                    )
                }
            }

            Text(
                text = "拖动歌单调整在歌单页中的顺序，新歌单会排在最前。",
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = CodaPlaylistPageInset, vertical = 10.dp),
            )
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
            )
            Text(
                text = "恢复默认顺序",
                fontSize = 15.sp,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSave(null) }
                    .padding(horizontal = CodaPlaylistPageInset, vertical = 16.dp),
            )
        }
    }
}

@Composable
private fun CodaPlaylistOrderRow(
    entry: PlaylistWithCount,
    modifier: Modifier = Modifier,
    showHandle: Boolean = true,
) {
    Row(
        modifier = modifier
            .height(68.dp)
            .padding(horizontal = CodaPlaylistPageInset),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.QueueMusic,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f),
                modifier = Modifier.size(18.dp),
            )
            PlaylistCoverImage(
                coverPath = entry.coverPath,
                coverUrl = entry.coverUrl,
                coverUri = entry.firstUri,
                modifier = Modifier.matchParentSize(),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.name,
                style = TextStyle(
                    fontSize = 17.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${entry.songCount} 首歌曲",
                fontSize = 15.sp,
                lineHeight = 19.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        if (showHandle) {
            Icon(
                imageVector = Icons.Default.DragHandle,
                contentDescription = "拖动排序",
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
internal fun PlaylistNameDialog(
    title: String,
    initialName: String,
    confirmLabel: String = "确定",
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(initialName) }
    AmAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(title)
        },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                placeholder = { Text("歌单名称") },
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name.trim()) },
                enabled = name.isNotBlank(),
            ) { Text(confirmLabel) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}