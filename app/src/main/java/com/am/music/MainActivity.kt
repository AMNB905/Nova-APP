package com.am.music

import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.am.music.data.settings.ThemeMode
import com.am.music.data.float3d.Float3DPrefs
import com.am.music.data.island.FloatingLyricsPrefs
import com.am.music.data.island.IslandPrefs
import com.am.music.service.DynamicIslandService
import com.am.music.service.Float3DPlayerService
import com.am.music.service.FloatingLyricsService
import com.am.music.ui.AMMusicRoot
import com.am.music.ui.navigation.ExternalNavigation
import com.am.music.ui.theme.AMMusicTheme

class MainActivity : ComponentActivity() {

    companion object {
        /**
         * 通知 / 灵动岛点击时带上的标记：直接进播放页。
         * 不带它（比如桌面图标启动）就按正常首页进入。
         */
        const val EXTRA_OPEN_PLAYER = "com.am.music.extra.OPEN_PLAYER"

        /** 点私信通知：直接打开与这个 username 的私聊。 */
        const val EXTRA_OPEN_CHAT = "com.am.music.extra.OPEN_CHAT"

        /** 点好友申请通知：打开好友页（申请列表就在顶部）。 */
        const val EXTRA_OPEN_FRIENDS = "com.am.music.extra.OPEN_FRIENDS"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 全局沉浸：状态栏 / 导航栏一律透明，页面背景（纸白或墨黑）铺到屏幕四边。
        // SystemBarStyle.auto 只管图标明暗，真正的图标颜色在 AMMusicRoot 里按主题再对齐一次。
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        // 关掉系统给导航栏加的对比蒙层，否则纸白页面底部会多出一条灰带
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }

        val container = (application as AMMusicApp).container
        ensureIslandRunning()
        ensureFloatingLyricsRunning()
        ensureFloat3DRunning()
        handleOpenPlayerIntent(intent)
        handleSocialIntent(intent)
        setContent {
            val themeMode by container.settingsRepository.themeMode.collectAsStateWithLifecycle()
            val accentArgb by container.settingsRepository.accentColor.collectAsStateWithLifecycle()
            val darkTheme = when (themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            AMMusicTheme(
                darkTheme = darkTheme,
                accent = accentArgb.takeIf { it != 0 }?.let { androidx.compose.ui.graphics.Color(it) },
            ) {
                AMMusicRoot(container = container)
            }
        }
    }

    /**
     * 从系统媒体通知 / 灵动岛点回来：直接打开播放页。
     *
     * 热启动走 [onNewIntent]，冷启动走 onCreate 里这一次；两条路都收敛到这里。
     * 消费掉 extra，避免旋转屏幕重新走 onCreate 时又往播放页推一次。
     */
    private fun handleOpenPlayerIntent(intent: Intent?) {
        val wantsPlayer = intent?.getBooleanExtra(EXTRA_OPEN_PLAYER, false) == true
        if (!wantsPlayer) return
        intent?.removeExtra(EXTRA_OPEN_PLAYER)
        ExternalNavigation.requestOpenPlayer()
    }

    /** 通知点击：私聊 / 好友页。extra 消费掉，避免下次启动重复跳转。 */
    private fun handleSocialIntent(intent: Intent?) {
        if (intent == null) return
        val chat = intent.getStringExtra(EXTRA_OPEN_CHAT)
        if (!chat.isNullOrBlank()) {
            intent.removeExtra(EXTRA_OPEN_CHAT)
            ExternalNavigation.requestOpenChat(chat)
        }
        if (intent.getBooleanExtra(EXTRA_OPEN_FRIENDS, false)) {
            intent.removeExtra(EXTRA_OPEN_FRIENDS)
            ExternalNavigation.requestOpenFriends()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleOpenPlayerIntent(intent)
        handleSocialIntent(intent)
    }

    /**
     * 岛是普通服务，进程被系统回收后不会自己回来。这里每次回到 App 都补一次：
     * 开关还开着、悬浮窗权限也在，就重新起点。
     *
     * 只在「服务已经没了」时起：ACTION_REFRESH 会整窗重建，正在显示的岛没必要抖一下。
     */
    private fun ensureIslandRunning() {
        if (!IslandPrefs.isEnabled(this)) return
        if (!DynamicIslandService.canDrawOverlays(this)) return
        if (isIslandServiceRunning()) return
        runCatching {
            startService(
                Intent(this, DynamicIslandService::class.java)
                    .setAction(DynamicIslandService.ACTION_REFRESH)
            )
        }
    }

    private fun isIslandServiceRunning(): Boolean = DynamicIslandService.isRunning

    /**
     * 悬浮歌词同理：开关开着、权限在、服务却已经没了，就补起一次。
     * 服务被系统回收时不会落「关闭」，所以这里补起是安全的；用户长按关掉则会落关闭，不会自己回来。
     */
    private fun ensureFloatingLyricsRunning() {
        if (!FloatingLyricsPrefs.isEnabled(this)) return
        if (!FloatingLyricsService.canDrawOverlays(this)) return
        if (FloatingLyricsService.isRunning) return
        FloatingLyricsService.setEnabled(this, true)
    }

    /** 3D 悬浮窗同理：开关开着、权限在、服务不在了就补起一次。 */
    private fun ensureFloat3DRunning() {
        if (!Float3DPrefs.isEnabled(this)) return
        if (!FloatingLyricsService.canDrawOverlays(this)) return
        if (Float3DPlayerService.isRunning) return
        Float3DPlayerService.setEnabled(this, true)
    }
}


