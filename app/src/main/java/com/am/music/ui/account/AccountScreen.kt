package com.am.music.ui.account

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.am.music.AppContainer
import com.am.music.data.account.AccountApi
import com.am.music.data.account.AccountException
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.bottomBarInset
import com.am.music.ui.components.statusBarTopPadding
import com.am.music.ui.theme.Layout
import kotlinx.coroutines.launch

/**
 * 未登录时的账户入口：只有登录 / 注册。
 *
 * 已登录不再有独立的「账户页」——账户就是对外展示的那个个人主页，
 * 主页上的编辑、隐私、云同步都收在「主页设置」里（[ProfileSettingsScreen]）。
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
