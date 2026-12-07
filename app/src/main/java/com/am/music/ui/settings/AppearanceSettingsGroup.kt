package com.am.music.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.am.music.AppContainer
import com.am.music.data.settings.ThemeMode
import com.am.music.ui.components.Chip
import com.am.music.ui.theme.ThemeAccentPresets

/** 设置页「外观」分组：主题深浅 + 主题色。 */
@Composable
internal fun AppearanceSettingsGroup(container: AppContainer) {
    val themeMode by container.settingsRepository.themeMode.collectAsStateWithLifecycle()
    val accentArgb by container.settingsRepository.accentColor.collectAsStateWithLifecycle()

    SettingGroup(title = "外观", summary = themeMode.label) {
        Row(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ThemeMode.entries.forEach { mode ->
                Chip(
                    text = mode.label,
                    selected = mode == themeMode,
                    onClick = { container.settingsRepository.setThemeMode(mode) },
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        Text(
            text = "主题色",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
        Text(
            text = "按钮图标换色。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 2.dp),
        )
        Row(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ThemeAccentPresets.forEach { preset ->
                val selected = accentArgb == preset
                // 0 = 默认黑白，就用当前前景色画一颗「黑白点」
                val fill = if (preset == 0) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    Color(preset)
                }
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(fill)
                        .border(
                            width = if (selected) 2.dp else 1.dp,
                            color = if (selected) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            },
                            shape = CircleShape,
                        )
                        .clickable {
                            container.settingsRepository.setAccentColor(preset)
                        },
                )
            }
        }
    }
}
