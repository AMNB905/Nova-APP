package com.am.music.ui.settings
import com.am.music.ui.theme.Motion
import com.am.music.ui.theme.Radius

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.am.music.ui.theme.pressScale
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.am.music.AppContainer
import com.am.music.BuildConfig
import com.am.music.data.cache.CacheSnapshot
import com.am.music.data.update.UpdateInfo
import com.am.music.playback.PlaybackNotice
import com.am.music.ui.components.FadingImage
import com.am.music.ui.components.AppSection
import com.am.music.ui.components.SectionSwitcherRow
import com.am.music.ui.components.AmAlertDialog
import com.am.music.ui.components.Chip
import com.am.music.ui.components.SleepTimerDialog
import com.am.music.ui.components.UpdateDialog
import com.am.music.ui.components.bottomBarInset
import com.am.music.ui.components.statusBarTopPadding
import com.am.music.util.formatBytes
import kotlinx.coroutines.launch

/**
 * 设置页。
 *
 * 归类收纳的口径：**四组**——播放（音质）/ 外观（主题）/ 存储与缓存 / 关于，
 * 组标题是可点的收起展开条，标题右侧永远显示「这一组的现状」（音质档位、主题、总占用、版本），
 * 收起后也不会失去信息。原来的一长串行平铺在页面上，滑两屏还找不到「检查更新」。
 *
 * 视觉沿用全局约定：0.5dp 分隔线、24dp 页边距、2dp 圆角，没有卡片、没有阴影。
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
    var calibCleared by remember { mutableStateOf(false) }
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
            .verticalScroll(rememberScrollState()),
    ) {
        Spacer(Modifier.height(statusBarTopPadding()))
        SectionSwitcherRow(selected = AppSection.Music)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 24.dp, end = 16.dp, top = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = "设置", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
        }

        HorizontalDivider(
            modifier = Modifier.padding(top = 20.dp),
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outline,
        )

        PlaybackSettingsGroup(
            container = container,
            onShowSleepDialog = { showSleepDialog = true },
            onQualityChanged = { cacheCleared = false },
        )

        IslandSettingsGroup()

        FloatingLyricsSettingsGroup()

        AppearanceSettingsGroup(container)

        // 存储默认收起：四行清理按钮 + 一键清理不需要一直占着屏幕，标题上已经写了总占用
        SettingGroup(title = "存储与缓存", summary = storageSummary, initiallyExpanded = false) {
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
                    else -> formatBytes(cacheSnapshot.totalBytes)
                },
                action = "全清",
                onAction = {
                    pendingClear = ConfirmClear(
                        title = "一键清理缓存？",
                        message = "会清掉音频、封面、歌词、资源缓存和榜单快照（共 ${formatBytes(cacheSnapshot.totalBytes)}），已下载的歌曲不受影响。",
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
            )
        }

        // 下载失败过就把它摆出来：用户不用回忆，也不用猜是不是「卡死」
        if (failure != null) {
            SettingGroup(
                title = "下载诊断",
                summary = "有 1 条失败记录",
            ) {
                InfoRow("最近一次失败", failure.first)
                InfoRow("发生在", if (failure.second > 0L) formatClock(failure.second) else "未知时间")
                ActionRow(
                    title = "清掉这条记录",
                    action = "清除",
                    onAction = { container.downloadsRepository.clearLastFailure() },
                )
            }
        }

        SettingGroup(title = "关于", summary = versionName, initiallyExpanded = false) {
            AuthorRow()
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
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
            ActionRow(
                title = "歌词校准",
                subtitle = if (calibCleared) "已清除" else "无",
                action = "清空",
                onAction = {
                    container.lyricsRepository.clearCalibrations()
                    calibCleared = true
                },
            )
            // 不再把接口地址摆出来：普通用户用不到，逆向的人倒是一眼就能抄走
            InfoRow("版本", versionName.ifBlank { "0.6.27" })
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

        Spacer(Modifier.height(24.dp + bottomBarInset()))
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
                }) { Text("清理") }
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
    val run: suspend () -> Unit,
)

/**
 * 一个可收起的分组。
 *
 * **默认一律收起**：设置页要的是「一眼看到有哪些组」，不是把所有选项一次摊开；
 * 点标题才展开，展开状态跟着标题一起记住（rememberSaveable，滚出屏幕再回来不会自己合上）。
 *
 * 标题行永远是「标题 + 这一组的现状」，所以收起也不丢信息；展开/收起用 200ms 的
 * 高度动画，不用弹簧，避免长列表里出现回弹。
 */
@Composable
internal fun SettingGroup(
    title: String,
    summary: String? = null,
    initiallyExpanded: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    var expanded by rememberSaveable(title) { mutableStateOf(initiallyExpanded) }

    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 2.dp),
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outline,
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(0.985f)
            .clickable { expanded = !expanded }
            .padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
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
            Spacer(Modifier.width(10.dp))
        }
        // ＋/－ 也不是原地换字：展开时 ＋ 缩着退出、－ 弹出来
        AnimatedContent(
            targetState = expanded,
            transitionSpec = {
                (fadeIn(tween(Motion.FAST, delayMillis = 20)) +
                    scaleIn(spring(dampingRatio = 0.45f, stiffness = 560f), initialScale = 0.5f)) togetherWith
                    fadeOut(tween(Motion.MICRO))
            },
            label = "groupSign",
        ) { isExpanded ->
            Text(
                text = if (isExpanded) "－" else "＋",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }

    AnimatedVisibility(
        visible = expanded,
        enter = expandVertically(
            animationSpec = tween(Motion.EXIT, easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)),
        ) + fadeIn(tween(Motion.FAST)),
        exit = shrinkVertically(animationSpec = tween(Motion.EXIT)) + fadeOut(tween(Motion.FAST)),
    ) {
        Column(
            modifier = Modifier.padding(bottom = 10.dp),
            content = content,
        )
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
            .padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(Radius.Control))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            FadingImage(
                model = AUTHOR_AVATAR_URL,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column {
            Text(
                text = "作者",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(text = "AM", style = MaterialTheme.typography.bodyLarge)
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
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(end = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 24.dp),
        ) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        TextButton(
            onClick = onAction,
            contentPadding = PaddingValues(horizontal = 8.dp),
        ) {
            Text(action, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
internal fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.width(76.dp),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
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




