package com.am.music.ui.components

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** 一条一次性的新手提示。 */
data class HintData(
    val id: String,
    val text: String,
    val durationMs: Long,
)

/**
 * 轻量提示总线：页面在 `LaunchedEffect(Unit)` 里调 [HintBus.show]，宿主 [HintHost]
 * 负责渲染、计时与自动隐藏。同一时间只挂一条，新条目覆盖旧条目并重置计时。
 *
 * 每个 id 只弹一次：弹过的标记落 SharedPreferences（文件名 `hints`），首次触发后立即写入，
 * 防止异常退出后下次进页重复弹。
 */
object HintBus {
    var state by mutableStateOf<HintData?>(null)
        private set

    private var appContext: Context? = null

    /** 宿主首次组合时挂上应用上下文；show 之前调用即可。 */
    fun attach(context: Context) {
        if (appContext == null) appContext = context.applicationContext
    }

    fun show(id: String, text: String, durationMs: Long = 3_000L) {
        val ctx = appContext ?: return
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getBoolean(id, false)) return
        // 先落盘再上屏：中途崩溃也不会下次重复弹
        prefs.edit().putBoolean(id, true).apply()
        state = HintData(id, text, durationMs)
    }

    fun clear() {
        state = null
    }
}

private const val PREFS_NAME = "hints"

/**
 * 提示宿主：画在底部浮岛之上、弹窗之下的一层。
 *
 * 入场范式与浮岛上的 [NoticeBar] 一致：从底部弹簧撑开 + 淡入；到点先淡出，再清总线。
 */
@Composable
fun HintHost(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    HintBus.attach(context)

    val current = HintBus.state
    // 退出动画期间留住最后一条内容，避免先空一块再收起
    var lastHint by remember { mutableStateOf<HintData?>(null) }
    if (current != null) lastHint = current

    // 计时：到点淡出；新条目进来会重启计时（覆盖旧条目）
    LaunchedEffect(current) {
        if (current == null) return@LaunchedEffect
        delay(current.durationMs)
        HintBus.clear()
    }

    AnimatedVisibility(
        visible = current != null,
        enter = expandVertically(
            animationSpec = spring(dampingRatio = 0.9f, stiffness = 380f),
            expandFrom = Alignment.Bottom,
        ) + fadeIn(tween(200)),
        exit = shrinkVertically(
            animationSpec = tween(180),
            shrinkTowards = Alignment.Bottom,
        ) + fadeOut(tween(140)),
        modifier = modifier,
    ) {
        val hint = lastHint ?: return@AnimatedVisibility
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 0.dp,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Default.Info,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = hint.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}
