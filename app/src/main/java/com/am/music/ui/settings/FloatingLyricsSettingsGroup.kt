package com.am.music.ui.settings

import com.am.music.ui.components.Chip
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.am.music.data.island.FloatingLyricsPrefs
import com.am.music.service.FloatingLyricsService
import com.am.music.ui.theme.pressFeedback
/**
 * 设置页「悬浮歌词」分组：只有一个开关，外加一段说明。
 *
 * 不复用岛的配色 / 尺寸那套——歌词条压在别的 App 上，越简单越不碍事：
 * 一行字 + 一点点底色，位置靠用户自己拖。
 */
@Composable
internal fun FloatingLyricsSettingsGroup() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var enabled by remember { mutableStateOf(FloatingLyricsPrefs.isEnabled(context)) }
    var locked by remember { mutableStateOf(FloatingLyricsPrefs.isLocked(context)) }
    var color by remember { mutableStateOf(FloatingLyricsPrefs.color(context)) }
    var hasPermission by remember { mutableStateOf(FloatingLyricsService.canDrawOverlays(context)) }

    // 从系统「显示在其他应用上层」页回来，权限和开关都可能变了
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasPermission = FloatingLyricsService.canDrawOverlays(context)
                enabled = FloatingLyricsPrefs.isEnabled(context)
                locked = FloatingLyricsPrefs.isLocked(context)
                color = FloatingLyricsPrefs.color(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    SettingGroup(
        title = "悬浮歌词",
        summary = if (enabled) "开启 · 浮在其他应用上" else "关闭",
        initiallyExpanded = false,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Chip("关闭", !enabled) {
                enabled = false
                FloatingLyricsService.setEnabled(context, false)
            }
            Chip("开启", enabled) {
                if (!FloatingLyricsService.canDrawOverlays(context)) {
                    requestFloatingLyricsPermission(context)
                    Toast.makeText(
                        context,
                        "先允许「显示在其他应用上层」，回来再点开启",
                        Toast.LENGTH_LONG,
                    ).show()
                } else {
                    enabled = true
                    FloatingLyricsService.setEnabled(context, true)
                }
            }
        }
        if (!hasPermission) {
            Text(
                text = "缺悬浮窗权限，点「开启」去授权",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 2.dp),
            )
        }

        Text(
            text = "锁定后不接收触摸，点击滑动穿透到下面的应用。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 2.dp),
        )
        Row(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Chip("可拖动", !locked) {
                locked = false
                FloatingLyricsService.setLocked(context, false)
            }
            Chip("锁定", locked) {
                locked = true
                FloatingLyricsService.setLocked(context, true)
                if (enabled) {
                    Toast.makeText(context, "已锁定：触摸穿透，长按也关不掉了", Toast.LENGTH_SHORT).show()
                }
            }
        }
        if (locked) {
            Text(
                text = "锁定时无法长按关闭，先点「可拖动」。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 2.dp),
            )
        }

        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp),
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant,
        )

        Text(
            text = "字色",
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
        Row(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FloatingLyricsPrefs.COLOR_PRESETS.forEach { preset ->
                val selected = color == preset
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(Color(preset))
                        .border(
                            width = if (selected) 2.dp else 1.dp,
                            color = if (selected) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            },
                            shape = CircleShape,
                        )
                        .pressFeedback(scale = 0.86f, haptic = true)
                        .clickable {
                            color = preset
                            FloatingLyricsPrefs.setColor(context, preset)
                            FloatingLyricsService.refresh(context)
                        },
                )
            }
        }
    }
}

private fun requestFloatingLyricsPermission(context: Context) {
    val intent = Intent(
        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        Uri.parse("package:${context.packageName}"),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }.onFailure {
        Toast.makeText(context, "没授权页，去系统设置里手动开", Toast.LENGTH_LONG).show()
    }
}

