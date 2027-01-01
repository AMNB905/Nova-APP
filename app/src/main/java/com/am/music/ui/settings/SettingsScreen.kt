package com.am.music.ui.settings
import com.am.music.ui.theme.Motion
import com.am.music.ui.theme.Radius

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.am.music.ui.theme.pressScale
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.am.music.AppContainer
import com.am.music.BuildConfig
import com.am.music.data.cache.CacheSnapshot
import com.am.music.data.update.UpdateInfo
import com.am.music.playback.PlaybackNotice
import com.am.music.ui.components.FadingImage
import com.am.music.ui.components.SectionSwitchBarHeight
import com.am.music.ui.components.AmAlertDialog
import com.am.music.ui.components.SleepTimerDialog
import com.am.music.ui.components.UpdateDialog
import com.am.music.ui.components.bottomBarInset
import com.am.music.ui.components.statusBarTopPadding
import com.am.music.util.formatBytes
import kotlinx.coroutines.launch

/**
 * 设置页（Apple 分组卡片风格）。
 *
 * 归类口径保持不变：播放 / 外观与界面 / 存储与缓存 / 关于（另含灵动岛、悬浮歌词）。
 * 每组做成 iOS 设置式圆角分组卡片：分组标题在卡片外侧，行高更从容，点击整行/右侧动作；
 * 分组仍可收起，标题右侧保留这一组的现状摘要（音质、主题、总占用、版本）。
 */
@Composable
fun SettingsScreen(
    container: AppContainer,
    modifier: Modifier = Modifier,
    /** 歌词缓存不在这里一刀切：进子页面按歌挑，或者勾一批一起删。 */
    onOpenLyricsCache: () -> Unit = {},
) {
    var showSleepDialog by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val versionName = remember(context) {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull().orEmpty()
    }
    var cacheCleared by remember { mutableStateOf(false) }
    var cacheSnapshot by remember { mutableStateOf(CacheSnapshot(0L, 0L, 0L, 0L)) }
    // 占用还在统计 / 正在清理哪一项：给行内一句状态，别让按钮点了没反应
    var snapshotReady by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf<String?>(null) }
    // 会「删掉东西」的清理先问一句：误触一下删光几百 MB 下载，是不可撤销的
    var pendingClear by remember { mutableStateOf<ConfirmClear?>(null) }
    // 已下载（用户主动下载，不随缓存清理消失）的真实占用
    var downloadBytes by remember { mutableStateOf<Long?>(null) }
    // 手动「检查更新」查到新版本后，用同一套应用内更新弹窗（不跳浏览器）
    var manualUpdate by remember { mutableStateOf<UpdateInfo?>(null) }
    val scope = rememberCoroutineScope()
    val readingRecords by container.readingHistoryRepository.records.collectAsStateWithLifecycle()

    // 进设置页时取一次真实占用；每次清理完再取一次，行内数字跟着变。
    LaunchedEffect(Unit) {
        cacheSnapshot = container.cacheRepository.snapshot()
        snapshotReady = true
        downloadBytes = container.downloadsRepository.totalBytes()
    }

    val failure = container.downloadsRepository.lastFailure()
    val storageSummary = when {
        !snapshotReady -> "统计中…"
        else -> formatBytes(cacheSnapshot.totalBytes + (downloadBytes ?: 0L))
    }

    Column(
        modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .verticalScroll(rememberScrollState()),
    ) {
        Spacer(Modifier.height(statusBarTopPadding() + SectionSwitchBarHeight))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 14.dp),
        ) {
            Text(
                text = "设置",
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontSize = 34.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.8).sp,
                ),
                color = MaterialTheme.colorScheme.onSurface,
            )
        }

        PlaybackSettingsGroup(
            container = container,
            onShowSleepDialog = { showSleepDialog = true },
            onQualityChanged = { cacheCleared = false },
        )

        IslandSettingsGroup()

        FloatingLyricsSettingsGroup()

        AppearanceSettingsGroup(container)

        SettingGroup(
            title = "存储与缓存",
            summary = storageSummary,
            initiallyExpanded = true,
        ) {
            ActionRow(
                title = "音频缓存",
                subtitle = when {
                    clearing == "音频缓存" -> "正在清理…"
                    !snapshotReady -> "正在统计占用…"
                    else -> formatBytes(cacheSnapshot.audioBytes)
                },
                action = "清理",
                onAction = {
                    scope.launch {
                        clearing = "音频缓存"
                        container.cacheRepository.clearAudio()
                        cacheSnapshot = container.cacheRepository.snapshot()
                        clearing = null
                    }
                },
            )
            ActionRow(
                title = "封面缓存",
                subtitle = when {
                    clearing == "封面缓存" -> "正在清理…"
                    !snapshotReady -> "正在统计占用…"
                    else -> formatBytes(cacheSnapshot.imageBytes)
                },
                action = "清理",
                onAction = {
                    scope.launch {
                        clearing = "封面缓存"
                        container.cacheRepository.clearImages()
                        cacheSnapshot = container.cacheRepository.snapshot()
                        clearing = null
                    }
                },
            )
            ActionRow(
                title = "歌词缓存",
                subtitle = when {
                    !snapshotReady -> "正在统计占用…"
                    cacheSnapshot.lyricsBytes <= 0L -> "暂无"
                    else -> formatBytes(cacheSnapshot.lyricsBytes)
                },
                action = "管理",
                onAction = onOpenLyricsCache,
            )
            ActionRow(
                title = "资源缓存",
                subtitle = when {
                    clearing == "资源缓存" -> "正在清理…"
                    !snapshotReady -> "正在统计占用…"
                    cacheSnapshot.resourceBytes <= 0L -> "暂无"
                    else -> formatBytes(cacheSnapshot.resourceBytes)
                },
                action = "清理",
                onAction = {
                    scope.launch {
                        clearing = "资源缓存"
                        container.cacheRepository.clearResources()
                        cacheSnapshot = container.cacheRepository.snapshot()
                        clearing = null
                    }
                },
            )
            ActionRow(
                title = "阅读缓存",
                subtitle = when {
                    clearing == "阅读缓存" -> "正在清理…"
                    !snapshotReady -> "正在统计占用…"
                    cacheSnapshot.readingBytes <= 0L -> "暂无"
                    else -> formatBytes(cacheSnapshot.readingBytes)
                },
                action = "清理",
                onAction = {
                    scope.launch {
                        clearing = "阅读缓存"
                        container.cacheRepository.clearReadingCache()
                        cacheSnapshot = container.cacheRepository.snapshot()
                        clearing = null
                    }
                },
            )
            ActionRow(
                title = "漫画图片缓存",
                subtitle = when {
                    clearing == "漫画图片缓存" -> "正在清理…"
                    !snapshotReady -> "正在统计占用…"
                    cacheSnapshot.mangaImageBytes <= 0L -> "暂无"
                    else -> formatBytes(cacheSnapshot.mangaImageBytes)
                },
                action = "清理",
                onAction = {
                    scope.launch {
                        clearing = "漫画图片缓存"
                        container.cacheRepository.clearMangaImages()
                        cacheSnapshot = container.cacheRepository.snapshot()
                        clearing = null
                    }
                },
            )
            ActionRow(
                title = "小说预下载",
                subtitle = when {
                    clearing == "小说预下载" -> "正在清理…"
                    !snapshotReady -> "正在统计占用…"
                    cacheSnapshot.predownloadBytes <= 0L -> "暂无"
                    else -> formatBytes(cacheSnapshot.predownloadBytes)
                },
                action = "清理",
                onAction = {
                    pendingClear = ConfirmClear(
                        title = "清理小说预下载？",
                        message = "会删除已预下载的全部小说章节（共 ${formatBytes(cacheSnapshot.predownloadBytes)}），需要时可重新预下载。",
                    ) {
                        clearing = "小说预下载"
                        container.cacheRepository.clearPredownload()
                        cacheSnapshot = container.cacheRepository.snapshot()
                        clearing = null
                    }
                },
            )
            ActionRow(
                title = "阅读记录",
                subtitle = if (readingRecords.isEmpty()) "暂无" else "${readingRecords.size} 本",
                action = "清空",
                onAction = {
                    pendingClear = ConfirmClear(
                        title = "清空阅读记录？",
                        message = "会清空全部小说和漫画的阅读历史与断点进度，已预下载的小说不受影响。",
                        confirmLabel = "清空",
                    ) {
                        container.readingHistoryRepository.clear()
                    }
                },
            )
            ActionRow(
                title = "已下载",
                subtitle = when {
                    clearing == "已下载" -> "正在清理…"
                    downloadBytes == null -> "正在统计占用…"
                    downloadBytes == 0L -> "暂无"
                    else -> formatBytes(downloadBytes ?: 0L)
                },
                action = "清理",
                onAction = {
                    pendingClear = ConfirmClear(
                        title = "清理已下载？",
                        message = "会删掉全部 ${formatBytes(downloadBytes ?: 0L)} 下载文件，离线就听不了了。",
                    ) {
                        clearing = "已下载"
                        container.downloadsRepository.clearAll()
                        downloadBytes = container.downloadsRepository.totalBytes()
                        clearing = null
                    }
                },
            )
            // 「保存到手机」落在哪个文件夹：默认 Music/Nova，改一次就记住
            val saveFolder by container.settingsRepository.downloadFolder.collectAsStateWithLifecycle()
            var showFolderDialog by remember { mutableStateOf(false) }
            ActionRow(
                title = "保存到手机的目录",
                subtitle = "Music/$saveFolder",
                action = "更改",
                onAction = { showFolderDialog = true },
            )
            if (showFolderDialog) {
                com.am.music.ui.components.SaveFolderDialog(
                    current = saveFolder,
                    onConfirm = {
                        container.settingsRepository.setDownloadFolder(it)
                        showFolderDialog = false
                    },
                    onDismiss = { showFolderDialog = false },
                )
            }
            ActionRow(
                title = "一键清理",
                subtitle = when {
                    clearing == "一键清理" -> "正在清理…"
                    !snapshotReady -> "正在统计占用…"
                    else -> formatBytes(
                        cacheSnapshot.audioBytes + cacheSnapshot.imageBytes +
                            cacheSnapshot.lyricsBytes + cacheSnapshot.resourceBytes +
                            cacheSnapshot.readingBytes + cacheSnapshot.mangaImageBytes
                    )
                },
                action = "全清",
                onAction = {
                    pendingClear = ConfirmClear(
                        title = "一键清理缓存？",
                        message = "会清掉音频、封面、歌词、资源缓存、阅读缓存和漫画图片缓存，小说预下载、阅读记录和已下载的歌曲不受影响。",
                    ) {
                        clearing = "一键清理"
                        container.cacheRepository.clearAll()
                        cacheSnapshot = container.cacheRepository.snapshot()
                        clearing = null
                    }
                },
            )
            ActionRow(
                title = "播放直链缓存",
                subtitle = if (cacheCleared) "已清空" else null,
                action = "清空",
                onAction = {
                    container.onlineMusicRepository.clearStreamCache()
                    cacheCleared = true
                },
                showDivider = false,
            )
        }

        // 下载失败过就把它摆出来：用户不用回忆，也不用猜是不是「卡死」
        if (failure != null) {
            SettingGroup(
                title = "下载诊断",
                summary = "有 1 条失败记录",
                initiallyExpanded = true,
            ) {
                InfoRow("最近一次失败", failure.first)
                InfoRow("发生在", if (failure.second > 0L) formatClock(failure.second) else "未知时间")
                ActionRow(
                    title = "清掉这条记录",
                    action = "清除",
                    onAction = { container.downloadsRepository.clearLastFailure() },
                    showDivider = false,
                )
            }
        }

        SettingGroup(title = "关于", summary = versionName, initiallyExpanded = true) {
            AuthorRow()
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
            )
            ActionRow(
                title = "检查更新",
                action = "检查",
                onAction = {
                    scope.launch {
                        // 手动点检查更新，绕开 30 分钟缓存：刚发版时不能被旧结果骗成「已是最新」
                        val info = container.updateChecker.load(forceRefresh = true)
                        if (info == null) {
                            // 失败也分种类：限流、连不上、Release 缺字段。笼统一句「失败」
                            // 会让人反复点，反而更容易撞限额
                            PlaybackNotice.brief(
                                "检查更新失败：" + (container.updateChecker.lastFailure ?: "网络不通")
                            )
                            return@launch
                        }
                        if (info.latestCode <= BuildConfig.VERSION_CODE) {
                            PlaybackNotice.brief("已经是最新版本 $versionName")
                            return@launch
                        }
                        PlaybackNotice.brief("发现新版本 ${info.latestName}，可在弹窗里直接下载")
                        manualUpdate = info
                    }
                },
            )
            // 不再把接口地址摆出来：普通用户用不到，逆向的人倒是一眼就能抄走
            InfoRow("版本", versionName.ifBlank { "0.6.27" }, showDivider = false)
        }

        if (showSleepDialog) {
            SleepTimerDialog(
                onPick = { minutes ->
                    container.sleepTimer.start(minutes)
                    showSleepDialog = false
                    PlaybackNotice.brief("已设置 $minutes 分钟后暂停")
                },
                onDismiss = { showSleepDialog = false },
            )
        }

        manualUpdate?.let { info ->
            UpdateDialog(
                info = info,
                forced = false,
                currentName = versionName,
                onFinish = { manualUpdate = null },
                onLater = { manualUpdate = null },
            )
        }

        Spacer(Modifier.height(28.dp + bottomBarInset()))
    }

    pendingClear?.let { pending ->
        AmAlertDialog(
            onDismissRequest = { pendingClear = null },
            title = { Text(pending.title, style = MaterialTheme.typography.titleMedium) },
            text = { Text(pending.message, style = MaterialTheme.typography.bodyMedium) },
            confirmButton = {
                TextButton(onClick = {
                    pendingClear = null
                    scope.launch { pending.run() }
                }) { Text(pending.confirmLabel) }
            },
            dismissButton = {
                TextButton(onClick = { pendingClear = null }) { Text("取消") }
            },
        )
    }
}

/** 清理前置确认的内容：说什么、点了之后做什么。 */
private data class ConfirmClear(
    val title: String,
    val message: String,
    val confirmLabel: String = "清理",
    val run: suspend () -> Unit,
)

/**
 * iOS 设置式分组卡片：分组标题在卡片外侧，左侧是分组名、右侧是现状摘要与折叠箭头；
 * 展开后的内容装进 22dp 圆角的分组卡片里。点标题仍可收起，展开状态跟着标题记住。
 */
@Composable
internal fun SettingGroup(
    title: String,
    summary: String? = null,
    initiallyExpanded: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    var expanded by rememberSaveable(title) { mutableStateOf(initiallyExpanded) }
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = Motion.settle(),
        label = "groupChevron",
    )

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pressScale(0.985f)
                .clickable { expanded = !expanded }
                .padding(start = 20.dp, end = 18.dp, top = 20.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.2.sp,
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (summary != null && summary.isNotBlank()) {
                // 摘要会变（「统计中…」→ 真实占用、音质档位、主题名）：淡换而不是跳字
                AnimatedContent(
                    targetState = summary,
                    transitionSpec = {
                        fadeIn(tween(Motion.EXIT, delayMillis = 20)) togetherWith fadeOut(tween(Motion.FAST))
                    },
                    label = "groupSummary",
                ) { text ->
                    Text(
                        text = text,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(6.dp))
            }
            Icon(
                imageVector = Icons.Default.ExpandMore,
                contentDescription = if (expanded) "收起" else "展开",
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                modifier = Modifier
                    .size(18.dp)
                    .rotate(chevronRotation),
            )
        }

        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(
                animationSpec = tween(Motion.EXIT, easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)),
            ) + fadeIn(tween(Motion.FAST)),
            exit = shrinkVertically(animationSpec = tween(Motion.EXIT)) + fadeOut(tween(Motion.FAST)),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.96f))
                    .border(
                        width = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f),
                        shape = RoundedCornerShape(22.dp),
                    )
                    .padding(vertical = 4.dp),
                content = content,
            )
        }
    }
}

/**
 * 关于页的作者行：头像 + 名字。
 *
 * 头像是 QQ 头像服务的固定地址，用户给的是 http，这里必须是 https——
 * targetSdk 28+ 起明文 http 会被系统直接拦掉，图永远不出现。
 */
@Composable
private fun AuthorRow() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            FadingImage(
                model = AUTHOR_AVATAR_URL,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column {
            Text(
                text = "作者",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "AM",
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

/** 作者头像：https 必填（明文 http 会被系统拦掉）。 */
private const val AUTHOR_AVATAR_URL =
    "https://q2.qlogo.cn/headimg_dl?dst_uin=1958832195&spec=5"


@Composable
internal fun ActionRow(
    title: String,
    subtitle: String? = null,
    action: String,
    onAction: () -> Unit,
    showDivider: Boolean = true,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .padding(start = 16.dp, end = 10.dp, top = 9.dp, bottom = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 1.dp),
                    )
                }
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .pressScale(0.94f)
                    .clickable(onClick = onAction)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Text(
                    text = action,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = 16.dp),
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
            )
        }
    }
}

@Composable
internal fun InfoRow(label: String, value: String, showDivider: Boolean = true) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 46.dp)
                .padding(horizontal = 16.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = 16.dp),
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
            )
        }
    }
}

/** 失败发生的时刻：一小时以内报分钟，其余报日期，够用户对上「我刚才试的那次」。 */
private fun formatClock(millis: Long): String {
    val diff = System.currentTimeMillis() - millis
    return when {
        diff < 60_000 -> "刚刚"
        diff < 3_600_000 -> "${diff / 60_000} 分钟前"
        else -> {
            val fmt = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA)
            fmt.format(java.util.Date(millis))
        }
    }
}
