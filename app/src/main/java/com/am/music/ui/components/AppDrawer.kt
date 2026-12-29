package com.am.music.ui.components
import com.am.music.ui.theme.Radius

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.am.music.AppContainer
import com.am.music.data.account.AccountUser
import com.am.music.ui.navigation.Screen
import com.am.music.ui.theme.pressScale

/**
 * 打开侧边栏的回调：由根布局提供，各 tab 头部的按钮通过它唤起抽屉。
 * 默认空实现——不在抽屉层级里调用时不会误触。
 */
val LocalDrawerOpen: ProvidableCompositionLocal<() -> Unit> = staticCompositionLocalOf { {} }

/** 关闭侧边栏的回调：抽屉头部的关闭按钮通过它收起抽屉。 */
val LocalDrawerClose: ProvidableCompositionLocal<() -> Unit> = staticCompositionLocalOf { {} }

/**
 * 四个主 tab 头部左侧的抽屉入口：统一三条杠菜单图标（不随登录态变）。
 * 点一下打开全局侧边栏（账户 / 好友 / 一起听）。
 */
@Composable
fun DrawerOpenButton(container: AppContainer, modifier: Modifier = Modifier) {
    val openDrawer = LocalDrawerOpen.current
    MotionIconButton(onClick = openDrawer, modifier = modifier.size(44.dp)) {
        Icon(
            imageVector = Icons.Default.Menu,
            contentDescription = "菜单",
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(20.dp),
        )
    }
}

/**
 * 全局侧边栏：账户 / 好友 / 一起听三个入口。
 *
 * 行样式跟设置页 SettingGroup 行一致：24dp 内边距、pressScale、右侧「›」、0.5dp 分隔线；
 * 底色 surfaceContainer，圆角 20dp。未登录时好友 / 一起听先带去账户页登录。
 */
@Composable
fun AppDrawerContent(
    container: AppContainer,
    onNavigate: (Screen) -> Unit,
    onOpenProfile: (String) -> Unit = {},
    videoActive: Boolean = true,
) {
    val user by container.accountManager.session.collectAsStateWithLifecycle()

    ModalDrawerSheet(
        drawerShape = RoundedCornerShape(Radius.Sheet),
        drawerContainerColor = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(0.82f),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 顶部：展示主页封面图（和主页头图同一张）；没设封面或未登录时用主题色渐隐兜底。
            val banner = user?.banner.orEmpty()
            val hasBanner = banner.isNotBlank()
            // 按封面真实宽高比定高度，避免 4:3 / 21:9 等视频被硬裁成固定条幅后放大变形。
            var bannerAspect by remember(banner) { mutableStateOf(16f / 9f) }
            BoxWithConstraints(
                modifier = Modifier.fillMaxWidth(),
            ) {
                val targetHeight = if (hasBanner) {
                    (maxWidth / bannerAspect.coerceIn(1.2f, 2.4f))
                        .coerceIn(128.dp, 230.dp)
                } else {
                    148.dp
                }
                val headerHeight by animateDpAsState(
                    targetValue = targetHeight,
                    animationSpec = tween(220),
                    label = "drawerBannerHeight",
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(headerHeight),
                ) {
                    if (hasBanner) {
                        BannerBackdrop(
                            model = banner,
                            modifier = Modifier.fillMaxSize(),
                            active = videoActive,
                            onNaturalAspect = { aspect ->
                                if (aspect > 0f && kotlin.math.abs(aspect - bannerAspect) > 0.01f) {
                                    bannerAspect = aspect
                                }
                            },
                        )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    0f to Color.Black.copy(alpha = 0.34f),
                                    0.55f to Color.Black.copy(alpha = 0.18f),
                                    1f to MaterialTheme.colorScheme.surfaceContainer,
                                ),
                            ),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        MaterialTheme.colorScheme.surfaceContainerHigh,
                                        MaterialTheme.colorScheme.surfaceContainer,
                                    ),
                                ),
                            ),
                    )
                }

                // 头部：标题 + 关闭按钮（压在封面上，带图时用白字保证对比度）
                val closeDrawer = LocalDrawerClose.current
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "菜单",
                        style = MaterialTheme.typography.headlineMedium,
                        color = if (hasBanner) Color.White else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                    )
                    MotionIconButton(onClick = closeDrawer, modifier = Modifier.size(40.dp)) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "关闭",
                            tint = if (hasBanner) Color.White else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 24.dp),
            ) {
                Spacer(Modifier.height(8.dp))

                // 0.7.79：账户入口就是对外展示的个人主页，已登录也不再另开一份 profile 页
                AccountDrawerRow(
                    user = user,
                    onClick = { onNavigate(Screen.Account) },
                )

            DividerLine()
            // 歌手：不登录也能看，放在社交入口之前
            DrawerEntryRow(
                label = "歌手",
                onClick = { onNavigate(Screen.ArtistSearch) },
            )

            DividerLine()
            // 听歌统计存本地，不登录也能看
            DrawerEntryRow(
                label = "听歌统计",
                onClick = { onNavigate(Screen.ListeningStats) },
            )

            DividerLine()
            DrawerEntryRow(
                label = "好友",
                subtitle = user?.let { "${it.friendsCount} 位好友" },
                onClick = { onNavigate(if (user != null) Screen.Friends else Screen.Account) },
            )

            DividerLine()
            DrawerEntryRow(
                label = "消息",
                onClick = { onNavigate(if (user != null) Screen.Messages else Screen.Account) },
            )

            DividerLine()
            DrawerEntryRow(
                label = "一起听",
                onClick = { onNavigate(if (user != null) Screen.ListenTogether else Screen.Account) },
            )
            }
        }
    }
}

@Composable
private fun AccountDrawerRow(user: AccountUser?, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(0.985f)
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val avatar = user?.avatar.orEmpty()
        if (user != null && avatar.isNotBlank()) {
            AsyncImage(
                model = avatar,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape),
            )
        } else {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.Person,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = user?.displayName ?: "未登录",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = user?.let { "@${it.username}" } ?: "点此登录",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = "›",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun DrawerEntryRow(
    label: String,
    subtitle: String? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(0.985f)
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(
            text = "›",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun DividerLine() {
    HorizontalDivider(
        modifier = Modifier.padding(vertical = 4.dp),
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant,
    )
}

