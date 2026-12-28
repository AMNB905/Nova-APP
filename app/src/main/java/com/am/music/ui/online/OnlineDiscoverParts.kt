package com.am.music.ui.online
import androidx.compose.ui.graphics.RectangleShape

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.am.music.ui.theme.pressScale

/**
 * 在线页的公共小部件：连接状态、平台页签、消息块与播放量格式化。
 * 页面骨架与状态在 `OnlineMusicScreen.kt`，推荐页内容在 `CodaRecommendParts.kt`。
 */

@Composable
internal fun ConnectionStatus(reachable: Boolean?) {
    val label = when (reachable) {
        true -> "已连接"
        false -> "未连接"
        null -> "检测中"
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(5.dp)
                .clip(RectangleShape)
                .background(
                    if (reachable == false) {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    }
                ),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun PlatformTab(label: String, selected: Boolean, onClick: () -> Unit) {
    Column(modifier = Modifier.pressScale(0.94f).clickable(onClick = onClick)) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        Spacer(Modifier.height(5.dp))
        Box(
            modifier = Modifier
                .height(1.dp)
                .width(if (selected) 24.dp else 0.dp)
                .background(MaterialTheme.colorScheme.primary),
        )
    }
}


@Composable
internal fun MessageBlock(message: String, onRetry: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 28.dp),
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
        TextButton(onClick = onRetry, contentPadding = PaddingValues(0.dp)) {
            Text("重试", style = MaterialTheme.typography.labelLarge)
        }
    }
}

internal fun formatCount(count: Long): String =
    if (count >= 10000L) "%.1f万".format(count / 10000.0) else count.toString()
