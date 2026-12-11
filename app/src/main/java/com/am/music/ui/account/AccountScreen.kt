package com.am.music.ui.account

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.Button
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import com.am.music.ui.social.ProfileCard
import com.am.music.ui.social.ProfileDivider
import com.am.music.ui.social.ProfileSection
import com.am.music.ui.theme.Layout
import com.am.music.ui.theme.Radius
import kotlinx.coroutines.launch

/**
 * 未登录时的账户入口：只有登录 / 注册。
 *
 * 已登录不再有独立的「账户页」——账户就是对外展示的那个个人主页，
 * 资料、成就、云同步都长在主页里，避免同一个头像和同一份统计出现两套版式。
 * 登录成功回调出去，由导航直接把这一层换成自己的主页。
 */
@Composable
fun AccountScreen(
    container: AppContainer,
    onBack: () -> Unit,
    onLoggedIn: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val session by container.accountManager.session.collectAsStateWithLifecycle()

    // 表单双态：false = 登录，true = 注册
    var registerMode by rememberSaveable { mutableStateOf(false) }
    var username by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    val user = session
    LaunchedEffect(user?.id) {
        if (user != null) onLoggedIn(user.username)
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
                text = "账户",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(24.dp))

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
    Column(Modifier.padding(horizontal = Layout.Gutter)) {
        Text(
            text = if (registerMode) "注册新账户" else "登录",
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = if (registerMode) "注册后自动登录，歌单与收藏同步到云端。" else "登录后歌单与收藏同步到云端，换设备不丢。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(24.dp))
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
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = onSubmit,
            enabled = !busy,
            modifier = Modifier
                .fillMaxWidth()
                .height(46.dp),
        ) {
            Text(if (busy) "请稍候…" else if (registerMode) "注册" else "登录")
        }
        Spacer(Modifier.height(4.dp))
        TextButton(
            onClick = onToggleMode,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = if (registerMode) "已有账户？去登录" else "没有账户？注册一个",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
                )
            }
        }
    }
}

// ── 我的主页底部：账户设置 ─────────────────────────────────

/**
 * 「我的主页」底部的账户设置。
 *
 * 主页自己负责头像展示、统计、听歌成就；这里只放主页不该有的东西：
 * 换头像、改昵称/简介、云歌单同步、退出登录。版式与主页同一条竖线、同一种卡片。
 */
@Composable
fun AccountSection(container: AppContainer, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val session by container.accountManager.session.collectAsStateWithLifecycle()
    val syncState by container.accountManager.syncState.collectAsStateWithLifecycle()
    var editingNickname by rememberSaveable { mutableStateOf(false) }
    var editingBio by rememberSaveable { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var editDraft by rememberSaveable { mutableStateOf("") }
    var syncingNow by remember { mutableStateOf(false) }
    var uploadingAvatar by remember { mutableStateOf(false) }
    val user = session ?: return
    val context = LocalContext.current

    // 头像选择：只选图片 → 解码缩到 512px → 压成 jpg → multipart 上传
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

    Column(modifier) {
        ProfileSection(title = "账户设置") {
            // 头像
            ProfileCard(contentPadding = 12.dp) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(Radius.Thumb))
                        .clickable(enabled = !uploadingAvatar) {
                            pickAvatar.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                            )
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(46.dp)) {
                        AvatarImage(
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
                        Text(
                            text = if (uploadingAvatar) "正在上传…" else "相册选一张，自动裁成方形",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = "更换",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // 资料
            ProfileCard(contentPadding = 12.dp) {
                EditableRow(
                    label = "昵称",
                    value = user.displayName,
                    editing = editingNickname,
                    onEditStart = { editingNickname = true; editDraft = user.displayName },
                    onCancel = { editingNickname = false },
                    draft = editDraft,
                    onDraftChange = { editDraft = it },
                    onSave = {
                        val next = editDraft.trim()
                        editingNickname = false
                        // 先改本地会话（页头、侧边栏、各处名字立刻变），接口在后台跑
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
                    label = "简介",
                    value = user.bio.ifBlank { "还没有简介" },
                    editing = editingBio,
                    onEditStart = { editingBio = true; editDraft = user.bio },
                    onCancel = { editingBio = false },
                    draft = editDraft,
                    onDraftChange = { editDraft = it },
                    onSave = {
                        val next = editDraft.trim()
                        editingBio = false
                        container.accountManager.patchProfile(bio = next)
                        scope.launch {
                            container.accountManager.updateProfile(ProfileFields(bio = next))
                                .onFailure {
                                    container.accountManager.reloadProfile()
                                    message = (it as? AccountException)?.message ?: "保存失败"
                                }
                        }
                    },
                )
            }

            Spacer(Modifier.height(10.dp))

            // 云同步
            ProfileCard(contentPadding = 14.dp) {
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
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // 退出
            ProfileCard(contentPadding = 0.dp) {
                TextButton(
                    onClick = {
                        scope.launch { container.accountManager.logout() }
                        message = null
                    },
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
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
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
    Column(Modifier.padding(vertical = 2.dp)) {
        if (!editing) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(40.dp),
                )
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodyLarge,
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
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(40.dp),
                )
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
                    Text(
                        text = "保存",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}
