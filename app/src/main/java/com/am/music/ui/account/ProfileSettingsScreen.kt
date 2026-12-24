package com.am.music.ui.account

import android.media.MediaMetadataRetriever
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.am.music.AppContainer
import com.am.music.data.account.AccountException
import com.am.music.data.account.ProfileFields
import com.am.music.data.account.ProfilePrivacy
import com.am.music.ui.components.BannerBackdrop
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.bottomBarInset
import com.am.music.ui.components.statusBarTopPadding
import com.am.music.ui.social.ProfileAvatar
import com.am.music.ui.social.ProfileCard
import com.am.music.ui.social.ProfileDivider
import com.am.music.ui.social.ProfileSection
import com.am.music.ui.social.ProfileSpace
import com.am.music.ui.theme.Layout
import com.am.music.ui.theme.Radius
import kotlinx.coroutines.launch

/**
 * 主页设置（0.7.81）。
 *
 * 主页本身只管「展示」，所有编辑都收进这一页：资料、隐私、云同步、退出登录。
 * 入口在「我的主页」底部，一个入口进到底，主页不再被一堆开关拉长。
 */
@Composable
fun ProfileSettingsScreen(
    container: AppContainer,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val session by container.accountManager.session.collectAsStateWithLifecycle()
    val syncState by container.accountManager.syncState.collectAsStateWithLifecycle()
    val user = session ?: return

    var editingNickname by rememberSaveable { mutableStateOf(false) }
    var editingBio by rememberSaveable { mutableStateOf(false) }
    var draft by rememberSaveable { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var uploadingAvatar by remember { mutableStateOf(false) }
    var uploadingBanner by remember { mutableStateOf(false) }
    var bannerPreparing by remember { mutableStateOf(false) }
    var bannerProgress by remember { mutableStateOf<Int?>(null) }
    var bannerJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var bannerGen by remember { mutableStateOf(0) }
    val mainHandler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    var syncingNow by remember { mutableStateOf(false) }

    // 隐私三开关：先按「全开」铺首帧，拉到真值再对齐；拉失败也保持全开，和默认行为一致
    var showOnline by remember { mutableStateOf(true) }
    var showNowPlaying by remember { mutableStateOf(true) }
    var showVisitors by remember { mutableStateOf(true) }
    var privacyBusy by remember { mutableStateOf(false) }

    LaunchedEffect(user.id) {
        container.accountManager.profilePrivacy().onSuccess {
            showOnline = it.showOnline
            showNowPlaying = it.showNowPlaying
            showVisitors = it.showVisitors
        }
    }

    fun pushPrivacy(
        online: Boolean = showOnline,
        nowPlaying: Boolean = showNowPlaying,
        visitors: Boolean = showVisitors,
    ) {
        val previous = ProfilePrivacy(showOnline, showNowPlaying, showVisitors)
        showOnline = online
        showNowPlaying = nowPlaying
        showVisitors = visitors
        privacyBusy = true
        scope.launch {
            container.accountManager.updatePrivacy(online, nowPlaying, visitors)
                .onSuccess { message = "隐私设置已更新" }
                .onFailure {
                    // 失败就翻回原来的位置，别让界面显示一个没生效的状态
                    showOnline = previous.showOnline
                    showNowPlaying = previous.showNowPlaying
                    showVisitors = previous.showVisitors
                    message = (it as? AccountException)?.message ?: "保存失败，稍后重试"
                }
            privacyBusy = false
        }
    }

    val context = LocalContext.current
    val pickAvatar = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            uploadingAvatar = true
            val bytes: ByteArray? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val bitmap = com.am.music.data.playlist.PlaylistCovers.decode(context, uri, maxPx = 512)
                        ?: return@runCatching null
                    val out = java.io.ByteArrayOutputStream()
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, out)
                    bitmap.recycle()
                    out.toByteArray()
                }.getOrNull()
            }
            if (bytes == null) {
                uploadingAvatar = false
                message = "这张图读不出来，换一张试试"
                return@launch
            }
            container.accountManager.uploadAvatar(bytes, "avatar.jpg")
                .onSuccess { message = "头像已更新" }
                .onFailure { message = (it as? AccountException)?.message ?: "头像上传失败，稍后重试" }
            uploadingAvatar = false
        }
    }

    val pickBanner = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        bannerJob?.cancel()
        val gen = bannerGen + 1
        bannerGen = gen
        bannerJob = scope.launch {
            bannerPreparing = true
            uploadingBanner = false
            bannerProgress = null
            try {
                val picked = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { prepareBannerPick(context, uri) }
                }
                val media = picked.getOrNull()
                if (media == null) {
                    message = picked.exceptionOrNull()?.message ?: "封面读取失败，换一张试试"
                    return@launch
                }
                bannerPreparing = false
                uploadingBanner = true
                var lastPct = -1
                container.accountManager.uploadBanner(media.bytes, media.fileName) { sent, total ->
                    val pct = if (total > 0) ((sent.toLong() * 100 / total).toInt()).coerceIn(0, 100) else 0
                    if (pct != lastPct) {
                        lastPct = pct
                        mainHandler.post {
                            if (bannerGen == gen && uploadingBanner) bannerProgress = pct
                        }
                    }
                }
                    .onSuccess { updated ->
                        container.bannerMediaCache.keepOnly(updated.banner)
                        message = "主页封面已更新"
                    }
                    .onFailure { message = (it as? AccountException)?.message ?: "封面上传失败，稍后重试" }
            } finally {
                if (bannerGen == gen) {
                    bannerPreparing = false
                    uploadingBanner = false
                    bannerProgress = null
                    bannerJob = null
                }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        Spacer(Modifier.height(statusBarTopPadding()))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 16.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MotionIconButton(onClick = onBack, modifier = Modifier.size(44.dp)) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "返回",
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
            Text(
                text = "主页设置",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
        }

        Column(Modifier.padding(horizontal = Layout.Gutter)) {
            Spacer(Modifier.height(24.dp))

            // 资料
            ProfileSection(title = "资料") {
                ProfileCard(contentPadding = 12.dp) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(Radius.Thumb))
                            .clickable(enabled = !uploadingAvatar) {
                                pickAvatar.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                )
                            },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(46.dp)) {
                            ProfileAvatar(
                                model = container.avatarCache.localFile(user.id) ?: user.avatar,
                                name = user.displayName,
                                size = 46.dp,
                            )
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .size(16.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = if (uploadingAvatar) "…" else "＋",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "头像",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            if (uploadingAvatar) {
                                Text(
                                    text = "正在上传…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Text(
                            text = "更换",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                // 主页封面：上传后显示在个人主页顶部和侧边栏顶部
                ProfileCard(contentPadding = 12.dp) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(Radius.Thumb))
                            .clickable(enabled = !uploadingBanner && !bannerPreparing) {
                                pickBanner.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo),
                                )
                            },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 76.dp, height = 44.dp)
                                .clip(RoundedCornerShape(Radius.Thumb))
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (user.banner.isNotBlank()) {
                                BannerBackdrop(
                                    model = user.banner,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Text(
                                    text = "未设置",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "主页封面",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            val bannerStatus = when {
                                bannerPreparing -> "正在处理封面…"
                                uploadingBanner -> bannerProgress?.let { "正在上传 $it%" } ?: "正在上传…"
                                user.banner.isNotBlank() -> "显示在主页和侧边栏顶部"
                                else -> "支持图片或横屏视频（≤20MB）"
                            }
                            Text(
                                text = bannerStatus,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (uploadingBanner || bannerPreparing) {
                            TextButton(
                                onClick = {
                                    bannerGen += 1
                                    bannerJob?.cancel()
                                    bannerJob = null
                                    bannerPreparing = false
                                    uploadingBanner = false
                                    bannerProgress = null
                                    message = "已取消上传"
                                },
                            ) {
                                Text(
                                    text = "取消",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        } else {
                            if (user.banner.isNotBlank()) {
                                TextButton(
                                    onClick = {
                                        container.accountManager.patchProfile(banner = "")
                                        scope.launch {
                                            container.accountManager.updateProfile(ProfileFields(banner = ""))
                                                .onSuccess {
                                                    container.bannerMediaCache.clear()
                                                    message = "主页封面已移除"
                                                }
                                                .onFailure {
                                                    container.accountManager.reloadProfile()
                                                    message = (it as? AccountException)?.message ?: "移除失败，稍后重试"
                                                }
                                        }
                                    },
                                ) {
                                    Text(
                                        text = "移除",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Text(
                                text = "更换",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                ProfileCard(contentPadding = 12.dp) {
                    EditableRow(
                        label = "昵称",
                        value = user.displayName,
                        editing = editingNickname,
                        onEditStart = { editingNickname = true; draft = user.displayName },
                        onCancel = { editingNickname = false },
                        draft = draft,
                        onDraftChange = { draft = it },
                        onSave = {
                            val next = draft.trim()
                            editingNickname = false
                            container.accountManager.patchProfile(nickname = next)
                            scope.launch {
                                container.accountManager.updateProfile(ProfileFields(nickname = next))
                                    .onFailure {
                                        container.accountManager.reloadProfile()
                                        message = (it as? AccountException)?.message ?: "保存失败"
                                    }
                            }
                        },
                    )
                    ProfileDivider()
                    EditableRow(
                        label = "签名",
                        value = user.bio.ifBlank { "还没有签名" },
                        editing = editingBio,
                        onEditStart = { editingBio = true; draft = user.bio },
                        onCancel = { editingBio = false },
                        draft = draft,
                        onDraftChange = { draft = it.take(120) },
                        onSave = {
                            val next = draft.trim()
                            editingBio = false
                            container.accountManager.patchProfile(bio = next)
                            scope.launch {
                                container.accountManager.updateProfile(ProfileFields(bio = next))
                                    .onSuccess { message = "签名已保存" }
                                    .onFailure {
                                        container.accountManager.reloadProfile()
                                        message = (it as? AccountException)?.message ?: "保存失败"
                                    }
                            }
                        },
                    )
                }
            }

            // 隐私管理：三个开关都只影响「别人看到的样子」，自己看自己永远是真实值
            Spacer(Modifier.height(ProfileSpace.Section))
            ProfileSection(title = "隐私管理") {
                ProfileCard(contentPadding = 4.dp) {
                    PrivacyRow(
                        title = "展示在线状态",
                        checked = showOnline,
                        enabled = !privacyBusy,
                        onChange = { pushPrivacy(online = it) },
                    )
                    ProfileDivider()
                    PrivacyRow(
                        title = "展示正在听",
                        checked = showNowPlaying,
                        enabled = !privacyBusy,
                        onChange = { pushPrivacy(nowPlaying = it) },
                    )
                    ProfileDivider()
                    PrivacyRow(
                        title = "展示访客记录",
                        checked = showVisitors,
                        enabled = !privacyBusy,
                        onChange = { pushPrivacy(visitors = it) },
                    )
                }
            }

            // 云同步
            Spacer(Modifier.height(ProfileSpace.Section))
            ProfileSection(title = "云同步") {
                ProfileCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "云歌单同步",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = when {
                                    syncState.syncing || syncingNow -> "正在同步…"
                                    syncState.lastError != null -> "上次同步失败：${syncState.lastError}"
                                    syncState.lastSyncAt == 0L -> "还没有同步过"
                                    else -> "上次同步：" + java.text.SimpleDateFormat("M月d日 HH:mm", java.util.Locale.getDefault())
                                        .format(java.util.Date(syncState.lastSyncAt))
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(
                            onClick = {
                                scope.launch {
                                    syncingNow = true
                                    val result = container.accountManager.syncNow()
                                    syncingNow = false
                                    message = result.fold(
                                        onSuccess = { "同步完成" },
                                        onFailure = { (it as? AccountException)?.message ?: "同步失败，稍后重试" },
                                    )
                                }
                            },
                            enabled = !syncingNow && !syncState.syncing,
                        ) {
                            Text(
                                text = if (syncingNow || syncState.syncing) "同步中…" else "立即同步",
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }
            }

            AnimatedContent(
                targetState = message,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "settingsMessage",
            ) { text ->
                if (text != null) {
                    Text(
                        text = text,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }

            Spacer(Modifier.height(ProfileSpace.Section))

            ProfileCard(contentPadding = 0.dp) {
                TextButton(
                    onClick = { scope.launch { container.accountManager.logout() } },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp),
                ) {
                    Text(
                        text = "退出登录",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }

        Spacer(Modifier.height(bottomBarInset() + 24.dp))
    }
}

/** 隐私开关的一行：标题 + 说明 + 右侧开关，整行可点。 */
@Composable
private fun PrivacyRow(
    title: String,
    checked: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.Thumb))
            .clickable(enabled = enabled) { onChange(!checked) }
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = if (enabled) onChange else null)
    }
}

/** 资料里的一行「标签 + 内容 + 编辑」；点编辑就地变成输入框。 */
@Composable
private fun EditableRow(
    label: String,
    value: String,
    editing: Boolean,
    onEditStart: () -> Unit,
    onCancel: () -> Unit,
    draft: String,
    onDraftChange: (String) -> Unit,
    onSave: () -> Unit,
) {
    Column(Modifier.padding(vertical = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.width(40.dp),
            )
            if (!editing) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Normal,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onEditStart) {
                    Text(
                        text = "编辑",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            } else {
                OutlinedTextField(
                    value = draft,
                    onValueChange = onDraftChange,
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onCancel) {
                    Text(
                        text = "取消",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = onSave, enabled = draft.isNotBlank()) {
                    Text(text = "保存", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

private const val MAX_BANNER_VIDEO_BYTES = 20 * 1024 * 1024

private class BannerPickException(message: String) : Exception(message)

private data class BannerPick(val bytes: ByteArray, val fileName: String)

/**
 * 主页封面选图/选视频后的本地处理：
 * - 图片：压成最长边 1600 的 JPEG（≤4MB）；
 * - 视频：要求横屏（考虑旋转元数据后宽 > 高）、≤20MB，直接读原始字节上传。
 */
private fun prepareBannerPick(context: android.content.Context, uri: android.net.Uri): BannerPick {
    val mime = context.contentResolver.getType(uri).orEmpty().lowercase()
    if (mime.startsWith("image/") || mime.isEmpty() || mime == "application/octet-stream") {
        val bitmap = runCatching {
            com.am.music.data.playlist.PlaylistCovers.decode(context, uri, maxPx = 1600)
        }.getOrNull()
        if (bitmap != null) {
            val out = java.io.ByteArrayOutputStream()
            bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, out)
            bitmap.recycle()
            return BannerPick(out.toByteArray(), "banner.jpg")
        }
        if (mime.startsWith("image/")) {
            throw BannerPickException("这张图读不出来，换一张试试")
        }
    }
    val retriever = MediaMetadataRetriever()
    val width: Int
    val height: Int
    val rotation: Int
    try {
        retriever.setDataSource(context, uri)
        val hasVideo = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes"
        width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
        height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
        rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        if (!hasVideo && (width <= 0 || height <= 0)) {
            throw BannerPickException("读不出这个文件，换一张图片或横屏视频试试")
        }
    } catch (e: BannerPickException) {
        throw e
    } catch (e: Exception) {
        throw BannerPickException("读不出这个文件，换一张图片或横屏视频试试")
    } finally {
        runCatching { retriever.release() }
    }
    val rotated = rotation == 90 || rotation == 270
    val effectiveWidth = if (rotated) height else width
    val effectiveHeight = if (rotated) width else height
    if (effectiveWidth <= 0 || effectiveHeight <= 0) {
        throw BannerPickException("读不出这段视频，换一个试试")
    }
    if (effectiveWidth <= effectiveHeight) {
        throw BannerPickException("请选择横屏视频（画面宽度要大于高度）")
    }
    val declaredSize = runCatching {
        context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
    }.getOrNull() ?: -1L
    if (declaredSize > MAX_BANNER_VIDEO_BYTES) {
        throw BannerPickException("视频大小需小于 20MB")
    }
    val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > MAX_BANNER_VIDEO_BYTES) throw BannerPickException("视频大小需小于 20MB")
            out.write(buf, 0, n)
        }
        out.toByteArray()
    } ?: throw BannerPickException("这段视频读不出来，换一个试试")
    val fileName = when {
        mime.contains("webm") -> "banner.webm"
        mime.contains("quicktime") || mime.contains("mov") -> "banner.mov"
        else -> "banner.mp4"
    }
    return BannerPick(bytes, fileName)
}
