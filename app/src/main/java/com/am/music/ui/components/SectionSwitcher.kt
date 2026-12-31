package com.am.music.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.am.music.ui.theme.pressScale

/** 顶层的两个分区：音乐 / 影视。 */
enum class AppSection(val label: String) {
    Music("音乐"),
    Video("影视"),
}

/** 根布局提供：切换顶层分区（音乐 / 影视）。 */
val LocalSectionSwitch = staticCompositionLocalOf<(AppSection) -> Unit> { {} }

/**
 * 顶层分区切换胶囊：音乐 / 影视。
 * 放在各主页面顶部（内容顶部留白之后），用户自行点击切换，不自动跳转。
 */
@Composable
fun SectionSwitcherRow(
    selected: AppSection,
    modifier: Modifier = Modifier,
) {
    val switch = LocalSectionSwitch.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SectionSegment(
                label = AppSection.Music.label,
                selected = selected == AppSection.Music,
                onClick = { if (selected != AppSection.Music) switch(AppSection.Music) },
            )
            SectionSegment(
                label = AppSection.Video.label,
                selected = selected == AppSection.Video,
                onClick = { if (selected != AppSection.Video) switch(AppSection.Video) },
            )
        }
    }
}

@Composable
private fun SectionSegment(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val bg by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
        label = "sectionSegmentBg",
    )
    val fg by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        label = "sectionSegmentFg",
    )
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .then(if (selected) Modifier else Modifier.pressScale(0.95f))
            .clickable(enabled = !selected, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            color = fg,
        )
    }
}
