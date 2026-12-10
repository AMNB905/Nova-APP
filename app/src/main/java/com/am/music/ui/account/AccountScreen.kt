package com.am.music.ui.account

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.am.music.AppContainer
import com.am.music.data.account.AccountApi
import com.am.music.data.account.AccountException
import com.am.music.data.account.ProfileFields
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.bottomBarInset
import com.am.music.ui.components.statusBarTopPadding
import kotlinx.coroutines.launch

/**
 * 账户页：登录 / 注册 / 资料查看与编辑 / 云歌单同步入口。
 *
 * 口径与设置页一致：没有卡片没有阴影，0.5dp 分隔线、24dp 页边距。
 * 未登录时是「登录 ↔ 注册」双态表单；登录后是资料区 + 同步区。
 */
@Composable
fun AccountScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onOpenProfile: (String) -> Unit = {},
    onOpenMessages: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val session by container.accountManager.session.collectAsStateWithLifecycle()
    val syncState by container.accountManager.syncState.collectAsStateWithLifecycle()

    // 表单双态：false = 登录，true = 注册
    var registerMode by rememberSaveable { mutableStateOf(false) }
    var username by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    // 资料编辑
    var editingNickname by rememberSaveable { mutableStateOf(false) }
    var editingBio by rememberSaveable { mutableStateOf(false) }

    val user = session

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
                text = "账户",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(8.dp))

        if (user == null) {
            AuthForm(
                registerMode = registerMode,
                onToggleMode = {
                    registerMode = !registerMode
                    message = null
                },
                username = username,
                onUsernameChange = { username = it; message = null },
                password = password,
                onPasswordChange = { password = it; message = null },
                busy = busy,
                message = message,
                onSubmit = {
                    val name = username.trim()
                    val error = when {
                        !AccountApi.USERNAME_REGEX.matches(name) -> "用户名需为 3-32 位字母、数字或下划线"
                        password.length !in 8..128 -> "密码需为 8-128 位"
                        else -> null
                    }
                    scope.launch {
                        if (error != null) {
                            message = error
                            return@launch
                        }
                        busy = true
                        message = null
                        val result = if (registerMode) {
                            container.accountManager.register(name, password)
                        } else {
                            container.accountManager.login(name, password)
                        }
                        busy = false
                        result.onSuccess {
                            message = if (registerMode) "注册成功，已自动登录" else "登录成功"
                            password = ""
                        }.onFailure { failure ->
                            message = (failure as? AccountException)?.message ?: "操作失败，稍后重试"
                        }
                    }
                },
            )
        } else {
            ProfileSection(
                container = container,
                user = user,
                syncState = syncState,
                editingNickname = editingNickname,
                onEditingNicknameChange = { editingNickname = it },
                editingBio = editingBio,
                onEditingBioChange = { editingBio = it },
                message = message,
                onMessage = { message = it },
                onOpenProfile = onOpenProfile,
                onOpenMessages = onOpenMessages,
            )
        }

        Spacer(Modifier.height(bottomBarInset() + 24.dp))
    }
}

// ── 登录 / 注册表单 ────────────────────────────────────────

@Composable
private fun AuthForm(
    registerMode: Boolean,
    onToggleMode: () -> Unit,
    username: String,
    onUsernameChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    busy: Boolean,
    message: String?,
    onSubmit: () -> Unit,
) {
    Column(Modifier.padding(horizontal = 24.dp)) {
        Text(
            text = if (registerMode) "注册新账户" else "登录",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = if (registerMode) "注册成功后自动登录，歌单与收藏会同步到云端。" else "登录后歌单与收藏同步到云端，换设备不丢。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            value = username,
            onValueChange = onUsernameChange,
            label = { Text("用户名") },
            singleLine = true,
            enabled = !busy,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = password,
            onValueChange = onPasswordChange,
            label = { Text("密码") },
            singleLine = true,
            enabled = !busy,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onToggleMode, enabled = !busy) {
                Text(
                    text = if (registerMode) "已有账户？去登录" else "没有账户？注册一个",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            androidx.compose.material3.Button(onClick = onSubmit, enabled = !busy) {
                Text(if (busy) "请稍候…" else if (registerMode) "注册" else "登录")
            }
        }
        // 回执条：成功与失败同一位置淡换，不跳版
        AnimatedContent(
            targetState = message,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "authMessage",
        ) { text ->
            if (text != null) {
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 6.dp),
                )
            }
        }
    }
}

// ── 已登录：资料 + 同步 ────────────────────────────────────

/**
 * 账户管理区（0.7.68 起合并进「我的主页」底部）。
 *
 * 只保留账户才有的东西：云歌单同步、资料编辑；头像/统计/「我的主页」按钮由主页自己展示。
 */
@Composable
fun AccountSection(container: AppContainer, modifier: Modifier = Modifier) {
    val session by container.accountManager.session.collectAsStateWithLifecycle()
    val syncState by container.accountManager.syncState.collectAsStateWithLifecycle()
    var editingNickname by rememberSaveable { mutableStateOf(false) }
    var editingBio by rememberSaveable { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val user = session ?: return
    ProfileSection(
        container = container,
        user = user,
        syncState = syncState,
        editingNickname = editingNickname,
        onEditingNicknameChange = { editingNickname = it },
        editingBio = editingBio,
        onEditingBioChange = { editingBio = it },
        message = message,
        onMessage = { message = it },
        onOpenProfile = {},
        onOpenMessages = {},
        compact = true,
        modifier = modifier,
    )
}

@Composable
private fun ProfileSection(
    container: AppContainer,
    user: com.am.music.data.account.AccountUser,
    syncState: com.am.music.data.account.AccountManager.SyncState,
    editingNickname: Boolean,
    onEditingNicknameChange: (Boolean) -> Unit,
    editingBio: Boolean,
    onEditingBioChange: (Boolean) -> Unit,
    message: String?,
    onMessage: (String?) -> Unit,
    onOpenProfile: (String) -> Unit,
    onOpenMessages: () -> Unit,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var editDraft by rememberSaveable { mutableStateOf("") }
    var syncingNow by remember { mutableStateOf(false) }
    var uploadingAvatar by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current

    // 头像选择：只选图片 → 解码缩到 512px → 压成 jpg（≤2MB）→ multipart 上传
    val pickAvatar = androidx.activity.compose.rememberLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia(),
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
                onMessage("这张图读不出来，换一张试试")
                return@launch
            }
            container.accountManager.uploadAvatar(bytes, "avatar.jpg")
                .onSuccess { onMessage("头像已更新") }
                .onFailure { onMessage((it as? AccountException)?.message ?: "头像上传失败，稍后重试") }
            uploadingAvatar = false
        }
    }

    Column(modifier.padding(horizontal = 24.dp)) {
        // 主页已展示头像与统计，合并模式下只保留账户独有的设置
        if (!compact) {
            // 头像（点击换）+ 昵称 / 用户名
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clickable(enabled = !uploadingAvatar) {
                        pickAvatar.launch(
                            androidx.activity.result.PickVisualMediaRequest(
                                androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly,
                            ),
                        )
                    },
            ) {
                AvatarImage(
                    model = container.avatarCache.localFile(user.id) ?: user.avatar,
                    name = user.displayName,
                    size = 64.dp,
                )
                // 右下角相机角标：暗示「这里可以点」
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(20.dp)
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
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = user.displayName,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "@${user.username}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = if (uploadingAvatar) "正在上传头像…" else "点头像更换",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (user.bio.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = user.bio,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(12.dp))

        // 统计行：收藏 / 歌单 / 好友
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            StatCell("收藏", user.favoritesCount)
            StatCell("歌单", user.playlistsCount)
            StatCell("好友", user.friendsCount)
        }

        Spacer(Modifier.height(12.dp))

        // 社交入口：看自己主页（别人看到的视角）/ 进消息
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { onOpenProfile(user.username) }) { Text("我的主页") }
            TextButton(onClick = onOpenMessages) { Text("消息") }
        }
        }

        Spacer(Modifier.height(6.dp))

        // 听歌成就（profile-stats：累计播放/时长/徽章/常听歌手/单曲循环）
        AchievementSection(container = container)

        Spacer(Modifier.height(12.dp))

        HorizontalDivider(
            modifier = Modifier.padding(vertical = 12.dp),
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outline,
        )

        // 云同步状态 + 手动同步
        Text(
            text = "云歌单同步",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(4.dp))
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
        Spacer(Modifier.height(10.dp))
        androidx.compose.material3.Button(
            onClick = {
                scope.launch {
                    syncingNow = true
                    val result = container.accountManager.syncNow()
                    syncingNow = false
                    onMessage(
                        result.fold(
                            onSuccess = { "同步完成" },
                            onFailure = { (it as? AccountException)?.message ?: "同步失败，稍后重试" },
                        ),
                    )
                }
            },
            enabled = !syncingNow && !syncState.syncing,
        ) {
            Text(if (syncingNow || syncState.syncing) "同步中…" else "立即同步")
        }

        HorizontalDivider(
            modifier = Modifier.padding(vertical = 12.dp),
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outline,
        )

        // 资料编辑行
        Text(
            text = "资料",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(4.dp))

        EditableRow(
            label = "昵称",
            value = user.displayName,
            editing = editingNickname,
            onEditStart = { onEditingNicknameChange(true); editDraft = user.displayName },
            onCancel = { onEditingNicknameChange(false) },
            draft = editDraft,
            onDraftChange = { editDraft = it },
            onSave = {
                val next = editDraft.trim()
                onEditingNicknameChange(false)
                // 先改本地会话（页头、侧边栏、各处名字立刻变），接口在后台跑
                container.accountManager.patchProfile(nickname = next)
                scope.launch {
                    container.accountManager.updateProfile(ProfileFields(nickname = next))
                        .onFailure {
                            container.accountManager.reloadProfile()
                            onMessage((it as? AccountException)?.message ?: "保存失败")
                        }
                }
            },
        )
        EditableRow(
            label = "简介",
            value = user.bio.ifBlank { "还没有简介" },
            editing = editingBio,
            onEditStart = { onEditingBioChange(true); editDraft = user.bio },
            onCancel = { onEditingBioChange(false) },
            draft = editDraft,
            onDraftChange = { editDraft = it },
            onSave = {
                val next = editDraft.trim()
                onEditingBioChange(false)
                container.accountManager.patchProfile(bio = next)
                scope.launch {
                    container.accountManager.updateProfile(ProfileFields(bio = next))
                        .onFailure {
                            container.accountManager.reloadProfile()
                            onMessage((it as? AccountException)?.message ?: "保存失败")
                        }
                }
            },
        )

        AnimatedContent(
            targetState = message,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "profileMessage",
        ) { text ->
            if (text != null) {
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 6.dp),
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        TextButton(onClick = {
            scope.launch { container.accountManager.logout() }
            onMessage(null)
        }) {
            Text("退出登录", color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun StatCell(label: String, value: Int) {
    Column {
        Text(
            text = value.toString(),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 头像：优先本地缓存文件（启动时已落好，秒开），没有再用远端 URL，都没有就退回首字圆形占位。 */
@Composable
private fun AvatarImage(model: Any?, name: String, size: androidx.compose.ui.unit.Dp) {
    val hasImage = when (model) {
        is String -> model.isNotBlank()
        is java.io.File -> model.exists()
        null -> false
        else -> true
    }
    if (hasImage) {
        AsyncImage(
            // 本地文件不做淡入，第一帧就是图
            model = ImageRequest.Builder(LocalContext.current)
                .data(model)
                .crossfade(false)
                .build(),
            contentDescription = "头像",
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(size)
                .clip(CircleShape),
        )
    } else {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = name.firstOrNull()?.toString() ?: "?",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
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
    Column(Modifier.padding(vertical = 4.dp)) {
        if (!editing) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(48.dp),
                )
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onEditStart) { Text("编辑") }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(48.dp),
                )
                OutlinedTextField(
                    value = draft,
                    onValueChange = onDraftChange,
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onCancel) { Text("取消") }
                TextButton(onClick = onSave, enabled = draft.isNotBlank()) { Text("保存") }
            }
        }
    }
}

