package com.am.music.ui.settings

import com.am.music.ui.components.Chip
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.am.music.data.float3d.Float3DPrefs
import com.am.music.service.Float3DPlayerService
import com.am.music.service.FloatingLyricsService

/**
 * 设置页「3D 悬浮窗」分组：一个开关 + 两行操作说明。
 *
 * 和悬浮歌词一样要「显示在其他应用上层」，所以权限判断直接借那边的 canDrawOverlays，
 * 少一套重复逻辑，也保证两处判得一样。
 */
@Composable
internal fun Float3DSettingsGroup() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var enabled by remember { mutableStateOf(Float3DPrefs.isEnabled(context)) }
    var hasPermission by remember { mutableStateOf(FloatingLyricsService.canDrawOverlays(context)) }

    // 从系统授权页回来，开关与权限都可能变了
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasPermission = FloatingLyricsService.canDrawOverlays(context)
                enabled = Float3DPrefs.isEnabled(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    SettingGroup(
        title = "3D 悬浮窗",
        summary = if (enabled) "开启 · 浮在其他应用上" else "关闭",
        initiallyExpanded = false,
    ) {
        Text(
            text = "一块浮在其他应用上方的迷你播放器：封面分层次，跟着手机角度变换视角。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
        Row(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Chip("关闭", !enabled) {
                enabled = false
                Float3DPlayerService.setEnabled(context, false)
            }
            Chip("开启", enabled) {
                if (!FloatingLyricsService.canDrawOverlays(context)) {
                    requestFloat3DPermission(context)
                    Toast.makeText(
                        context,
                        "先允许「显示在其他应用上层」，回来再点开启",
                        Toast.LENGTH_LONG,
                    ).show()
                } else {
                    enabled = true
                    Float3DPlayerService.setEnabled(context, true)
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
            text = "单指拖动移位，两指转动视角，双击回正，长按收起成球。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
        )
        Text(
            text = "收起后：点一下展开，长按关掉。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 2.dp),
        )
    }
}

private fun requestFloat3DPermission(context: Context) {
    val intent = Intent(
        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        Uri.parse("package:${context.packageName}"),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }.onFailure {
        Toast.makeText(context, "没授权页，去系统设置里手动开", Toast.LENGTH_LONG).show()
    }
}
