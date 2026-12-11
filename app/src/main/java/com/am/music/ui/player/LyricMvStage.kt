package com.am.music.ui.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.am.music.data.model.LyricLine
import com.am.music.data.model.Song
import com.am.music.playback.AudioOutputMonitor
import com.am.music.ui.components.rememberSmoothPosition
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * 歌词 MV · 影厅（移植自 folia-major 的 cinema 场景，0.7.84）。
 *
 * folia-major 的「场景」用 three.js 把播放页变成一个房间，影厅是其中的旗舰：
 * 观众席、幕布、放映机、银幕上贴着用户自己的歌词样式，镜头坐在座位上，靠拖动转头，
 * 后期再叠虚焦、泛光、暗角与胶片颗粒。那套实现跑在 WebGL/WGSL 上，Android 端没法
 * 逐个文件搬，这里按它的构图与光做了等价实现：
 *
 * - 银幕：1.85:1，四周金框，银幕上是卡拉 OK 扫光的当句歌词（上一句、下一句留淡影）；
 * - 放映机：从观众席后方的放映口射出一束光，光的粗细与亮度跟着音频峰值走；
 * - 环境：天花灯带的暖光、侧墙壁灯、幕布绒面的褶皱、三排观众席的剪影与边缘反光；
 * - 胶片：暗角 + 随机颗粒 + 轻微闪烁，暂停时「中场休息」——幕布合拢、厅灯亮起；
 * - 交互：拖动环视（银幕随之轻微偏转），点屏幕收起/唤出控制条，返回键退出。
 *
 * 为什么不直接用 Compose 的 3D：手机端只要「坐在影厅里看歌词」这一件事，
 * 用 Canvas 画空间、用 graphicsLayer 给银幕做透视，比引入 3D 引擎轻一个量级，
 * 也不会在低端机上掉帧。
 */

/** 与歌词页一致：比人声早一点点切行。 */
private const val MV_LINE_LEAD_MS = 90L

/** 银幕比例：folia 影厅的 SCREEN 是 14m × 7.57m，接近 1.85:1。 */
private const val SCREEN_ASPECT = 1.85f

/** 画面里那句最大的字占银幕高度的比例。 */
private const val CURRENT_LINE_RATIO = 0.155f
private const val OTHER_LINE_RATIO = 0.072f

/** 幕布的暖红、灯带的琥珀、文字的暖白：整套影厅只用这几种颜色，避免花。 */
private val VELVET_DARK = Color(0xFF1B0507)
private val VELVET_LIGHT = Color(0xFF3A0B10)
private val WARM_LAMP = Color(0xFFFFC27A)
private val SCREEN_WARM = Color(0xFFFFF3DF)

@Composable
internal fun LyricMvStage(
    song: Song,
    lyricsState: LyricsUiState,
    positionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    onSeek: (Long) -> Unit,
    onTogglePlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val lines = (lyricsState as? LyricsUiState.Ready)?.lines.orEmpty()
    val clock = rememberSmoothPosition(positionMs, isPlaying)
    val currentIndex = if (lines.isEmpty()) {
        -1
    } else {
        lines.indexOfLast { it.timeMs <= clock + MV_LINE_LEAD_MS }
    }

    // 环视：拖动的目标值，实际角度用弹簧跟上，松手后画面自己稳住，不会「手一停就僵住」
    var yawTarget by remember { mutableFloatStateOf(0f) }
    var pitchTarget by remember { mutableFloatStateOf(0f) }
    val yaw by animateFloatAsState(
        targetValue = yawTarget,
        animationSpec = spring(dampingRatio = 0.86f, stiffness = 220f),
        label = "mvYaw",
    )
    val pitch by animateFloatAsState(
        targetValue = pitchTarget,
        animationSpec = spring(dampingRatio = 0.86f, stiffness = 220f),
        label = "mvPitch",
    )

    // 控制条：进来先露一会儿，再自己收起；点屏幕随时唤回
    var controlsVisible by remember { mutableStateOf(true) }
    var hintVisible by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        delay(3_600)
        hintVisible = false
        controlsVisible = false
    }

    // 暂停 = 中场休息：厅灯亮、幕布合
    val intermissionState = animateFloatAsState(
        targetValue = if (isPlaying) 0f else 1f,
        animationSpec = tween(durationMillis = 1_000),
        label = "mvIntermission",
    )
    val intermission = intermissionState.value

    // 取帧时钟：只驱动画布的绘制，不进重组
    val seconds = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        var start = 0L
        while (true) {
            withFrameNanos { now ->
                if (start == 0L) start = now
                seconds.floatValue = (now - start) / 1_000_000_000f
            }
        }
    }
    val density = LocalDensity.current
    val accent = MaterialTheme.colorScheme.primary

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF050403))
            .pointerInput(Unit) {
                detectTapGestures {
                    hintVisible = false
                    controlsVisible = !controlsVisible
                }
            }
            .pointerInput(Unit) {
                detectDragGestures { change, drag ->
                    change.consume()
                    yawTarget = (yawTarget + drag.x * 0.055f).coerceIn(-10f, 10f)
                    pitchTarget = (pitchTarget - drag.y * 0.045f).coerceIn(-7f, 7f)
                }
            },
    ) {
        val widthDp = maxWidth
        val heightDp = maxHeight
        val densityValue = density.density

        // 银幕尺寸：竖屏下以「宽度为主、高度不超过画面上半部分」来定
        val screenWidth = minOf(widthDp * 0.845f, heightDp * 0.46f * SCREEN_ASPECT)
        val screenHeight = screenWidth / SCREEN_ASPECT
        val screenLeft = (widthDp - screenWidth) / 2
        val screenTop = heightDp * 0.225f

        val screenRect = Rect(
            left = screenLeft.value * densityValue,
            top = screenTop.value * densityValue,
            right = (screenLeft + screenWidth).value * densityValue,
            bottom = (screenTop + screenHeight).value * densityValue,
        )

        // 环视时整块银幕跟着镜头挪一点：给了空间感，又不至于把画面甩出去
        val lookShiftX = yaw / 10f * 18f * densityValue
        val lookShiftY = -pitch / 7f * 12f * densityValue

        CanvasFeeding(
            screenRect = screenRect,
            accent = accent,
            intermission = { intermissionState.value },
            seconds = { seconds.floatValue },
            lookShiftX = lookShiftX,
            lookShiftY = lookShiftY,
        )

        // 银幕上的画面：自己的 Box，交给 graphicsLayer 做透视，文字本身仍是 Compose 画的
        Box(
            modifier = Modifier
                .offset(x = screenLeft, y = screenTop)
                .size(screenWidth, screenHeight)
                .graphicsLayer {
                    translationX = lookShiftX
                    translationY = lookShiftY
                    rotationY = -yaw * 0.3f
                    rotationX = pitch * 0.3f
                    cameraDistance = 10f * densityValue
                },
        ) {
            ScreenPicture(
                song = song,
                lyricsState = lyricsState,
                lines = lines,
                currentIndex = currentIndex,
                clockMs = clock,
                intermission = intermission,
                modifier = Modifier.fillMaxSize(),
            )
        }

        CanvasAir(
            screenRect = screenRect,
            accent = accent,
            intermission = { intermissionState.value },
            seconds = { seconds.floatValue },
            lookShiftX = lookShiftX,
            lookShiftY = lookShiftY,
        )

        // ---- 控制层 ----
        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(tween(220)),
            exit = fadeOut(tween(220)),
            modifier = Modifier.align(Alignment.TopStart),
        ) {
            MvTopBar(song = song, onExit = onExit)
        }

        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(tween(220)) + slideInVertically(tween(260)) { it / 2 },
            exit = fadeOut(tween(200)) + slideOutVertically(tween(220)) { it / 2 },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            MvTransportBar(
                positionMs = clock,
                durationMs = durationMs,
                isPlaying = isPlaying,
                onSeek = onSeek,
                onTogglePlayPause = onTogglePlayPause,
                onPrevious = onPrevious,
                onNext = onNext,
            )
        }

        AnimatedVisibility(
            visible = hintVisible,
            enter = fadeIn(tween(400)),
            exit = fadeOut(tween(600)),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Text(
                text = "拖动环视 · 轻点屏幕收起控制",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.42f),
                modifier = Modifier.padding(bottom = 108.dp),
            )
        }
    }
}

/** 厅堂本体：后墙、灯带、幕布、舞台、观众席，全在银幕下面这一层。 */
@Composable
private fun CanvasFeeding(
    screenRect: Rect,
    accent: Color,
    intermission: () -> Float,
    seconds: () -> Float,
    lookShiftX: Float,
    lookShiftY: Float,
) {
    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val shifted = screenRect.translate(lookShiftX, lookShiftY)
        val level = AudioOutputMonitor.level()
        drawHall(
            width = w,
            height = h,
            screen = shifted,
            accent = accent,
            level = level,
            intermission = intermission(),
            seconds = seconds(),
        )
    }
}

private fun DrawScope.drawHall(
    width: Float,
    height: Float,
    screen: Rect,
    accent: Color,
    level: Float,
    intermission: Float,
    seconds: Float,
) {
    // 后墙：从接近黑往上一点点暖，银幕周围透出一圈被照亮的墙
    drawRect(
        brush = Brush.verticalGradient(
            listOf(Color(0xFF0C0A08), Color(0xFF080605), Color(0xFF050403)),
        ),
        size = Size(width, height),
    )

    // 银幕把光打在墙上：颜色取当前主题色，混一点琥珀，亮度跟音频峰值呼吸
    drawRect(
        brush = Brush.radialGradient(
            colors = listOf(
                accent.copy(alpha = 0.16f + level * 0.20f),
                Color.Transparent,
            ),
            center = screen.center,
            radius = screen.width * 0.95f,
        ),
        size = Size(width, height),
    )

    // 天花：比后墙更暗，压住画面顶部
    drawRect(
        color = Color(0xFF070606),
        size = Size(width, height * 0.16f),
    )

    // 灯带（folia 影厅的 cove strip）：两道贴着天花的暖光，带一点呼吸
    val breathe = 0.55f + 0.25f * sin(seconds * 0.7f) + intermission * 0.35f
    listOf(height * 0.052f, height * 0.098f).forEachIndexed { index, y ->
        drawLine(
            brush = Brush.horizontalGradient(
                listOf(
                    Color.Transparent,
                    WARM_LAMP.copy(alpha = 0.05f + 0.10f * breathe),
                    WARM_LAMP.copy(alpha = 0.16f + 0.24f * breathe),
                    WARM_LAMP.copy(alpha = 0.05f + 0.10f * breathe),
                    Color.Transparent,
                ),
            ),
            start = Offset(width * 0.06f, y),
            end = Offset(width * 0.94f, y),
            strokeWidth = if (index == 0) 1.4f else 2.6f,
        )
    }

    // 侧墙壁灯：两点暖光，位置比银幕略高
    val sconceY = screen.top + screen.height * 0.18f
    listOf(width * 0.075f, width * 0.925f).forEach { x ->
        drawCircle(
            brush = Brush.radialGradient(
                listOf(WARM_LAMP.copy(alpha = 0.34f), Color.Transparent),
                center = Offset(x, sconceY),
                radius = width * 0.10f,
            ),
            radius = width * 0.10f,
            center = Offset(x, sconceY),
        )
        drawCircle(color = WARM_LAMP.copy(alpha = 0.55f), radius = 2.2f, center = Offset(x, sconceY))
    }

    // 侧墙的透视：从银幕下角往画面下角收的两条暗线，给纵深
    val stageTop = screen.bottom + height * 0.012f
    listOf(
        Offset(screen.left, stageTop) to Offset(0f, height * 0.60f),
        Offset(screen.right, stageTop) to Offset(width, height * 0.60f),
    ).forEach { (from, to) ->
        drawLine(
            color = Color.White.copy(alpha = 0.035f),
            start = from,
            end = to,
            strokeWidth = 1.2f,
        )
    }

    // 舞台地面：一块向观众席压低的暗面，靠银幕那头带一点反光
    val stageFloor = Path().apply {
        moveTo(screen.left, stageTop)
        lineTo(screen.right, stageTop)
        lineTo(width, height * 0.60f)
        lineTo(0f, height * 0.60f)
        close()
    }
    drawPath(
        path = stageFloor,
        brush = Brush.verticalGradient(
            colors = listOf(
                accent.copy(alpha = 0.10f + level * 0.08f),
                Color(0xFF0A0806),
                Color(0xFF060505),
            ),
            startY = stageTop,
            endY = height * 0.60f,
        ),
    )

    // 放映机：从观众席后方的放映口射出一束光，落到银幕下沿。
    // 画在观众席之前——光束本来就要被一排排人头挡住，落在人前面就假了。
    val shutter = (0.72f + 0.28f * level) * (1f - intermission * 0.72f)
    val lampPoint = Offset(width * 0.5f, height * 1.04f)
    val leftTarget = Offset(screen.left + screen.width * 0.02f, screen.bottom)
    val rightTarget = Offset(screen.right - screen.width * 0.02f, screen.bottom)
    val beam = Path().apply {
        moveTo(lampPoint.x, lampPoint.y)
        lineTo(leftTarget.x, leftTarget.y)
        lineTo(rightTarget.x, rightTarget.y)
        close()
    }
    drawPath(
        path = beam,
        brush = Brush.verticalGradient(
            colors = listOf(
                WARM_LAMP.copy(alpha = 0.045f * shutter),
                WARM_LAMP.copy(alpha = 0.022f * shutter),
                Color.Transparent,
            ),
            startY = screen.bottom,
            endY = height,
        ),
    )
    // 光束中心的一条更亮的芯
    val core = Path().apply {
        moveTo(lampPoint.x, lampPoint.y)
        lineTo(screen.center.x - screen.width * 0.16f, screen.bottom)
        lineTo(screen.center.x + screen.width * 0.16f, screen.bottom)
        close()
    }
    drawPath(
        path = core,
        brush = Brush.verticalGradient(
            colors = listOf(
                WARM_LAMP.copy(alpha = 0.055f * shutter),
                WARM_LAMP.copy(alpha = 0.02f * shutter),
                Color.Transparent,
            ),
            startY = screen.bottom,
            endY = height,
        ),
    )

    // 灰尘：只在光束里飘，越往前走越淡、越小
    val dust = 46
    for (i in 0 until dust) {
        val seed = Random(i * 7919 + 13)
        val speed = 0.03f + seed.nextFloat() * 0.05f
        val phase = (seconds * speed + seed.nextFloat()) % 1f
        val driftX = (seed.nextFloat() - 0.5f) * width * 0.05f * (1f - phase)
        val x = lampPoint.x + (screen.center.x - lampPoint.x) * phase + driftX
        val y = lampPoint.y + (screen.bottom - lampPoint.y) * phase
        val radius = (0.7f + seed.nextFloat() * 1.5f) * (1.1f - phase)
        drawCircle(
            color = WARM_LAMP.copy(alpha = (0.10f + seed.nextFloat() * 0.20f) * shutter * (1f - phase)),
            radius = radius,
            center = Offset(x, y),
        )
    }

    // 放映口那一小团光：在画面最底部，被观众席挡掉大半
    drawCircle(
        brush = Brush.radialGradient(
            listOf(WARM_LAMP.copy(alpha = 0.22f * shutter), Color.Transparent),
            center = lampPoint,
            radius = width * 0.14f,
        ),
        radius = width * 0.14f,
        center = lampPoint,
    )

    // 幕布：两侧的绒面 + 台口上方一道横幕（小幕），中场休息时两侧合拢遮住银幕
    val closed = intermission.coerceIn(0f, 1f)
    val valanceTop = height * 0.085f
    val valanceBottom = height * 0.135f
    val curtainTop = valanceBottom - 2f
    val curtainBottom = height * 0.60f
    // 侧幕比银幕略宽一点，压住银幕两边缘：影厅里幕布本来就搭在台口上
    val curtainBaseWidth = (screen.left + width * 0.012f).coerceAtLeast(width * 0.10f)
    val curtainWidth = curtainBaseWidth + closed * (screen.width * 0.52f)
    listOf(0f, width - curtainWidth).forEachIndexed { index, left ->
        val rect = Rect(left, curtainTop, left + curtainWidth, curtainBottom)
        drawRect(
            brush = Brush.horizontalGradient(
                colors = listOf(
                    Color(0xFF0C0203),
                    VELVET_DARK,
                    VELVET_LIGHT,
                    VELVET_DARK,
                    Color(0xFF0C0203),
                ),
                startX = rect.left,
                endX = rect.right,
            ),
            topLeft = rect.topLeft,
            size = rect.size,
        )
        // 褶皱：一条条竖着的高光与暗槽交替，宽度随幕布宽度走
        val folds = 6
        for (i in 1 until folds) {
            val x = rect.left + rect.width * i / folds
            drawLine(
                color = if (i % 2 == 0) Color.White.copy(alpha = 0.02f) else Color.Black.copy(alpha = 0.10f),
                start = Offset(x, rect.top),
                end = Offset(x, rect.bottom),
                strokeWidth = rect.width / folds * 0.30f,
            )
        }
        // 幕布内沿的一道暖反光：银幕的光打在绒面上
        val edgeX = if (index == 0) rect.right - 2f else rect.left + 2f
        drawLine(
            brush = Brush.verticalGradient(
                listOf(
                    Color.Transparent,
                    accent.copy(alpha = 0.16f + level * 0.12f),
                    Color.Transparent,
                ),
                startY = rect.top,
                endY = rect.bottom,
            ),
            start = Offset(edgeX, rect.top),
            end = Offset(edgeX, rect.bottom),
            strokeWidth = 2f,
        )
    }

    // 台口横幕：一条绒布带，下沿挂一圈金穗，把「银幕上方」收住
    drawRect(
        brush = Brush.verticalGradient(
            colors = listOf(Color(0xFF150305), VELVET_DARK, Color(0xFF24060A), Color(0xFF120203)),
            startY = valanceTop,
            endY = valanceBottom,
        ),
        topLeft = Offset(0f, valanceTop),
        size = Size(width, valanceBottom - valanceTop),
    )
    for (i in 0..16) {
        val x = width * i / 16f
        drawLine(
            color = Color.Black.copy(alpha = 0.16f),
            start = Offset(x, valanceTop),
            end = Offset(x, valanceBottom),
            strokeWidth = width / 16f * 0.26f,
        )
    }
    drawLine(
        color = Color(0xFF6A5330).copy(alpha = 0.55f),
        start = Offset(0f, valanceBottom),
        end = Offset(width, valanceBottom),
        strokeWidth = 1.4f,
    )
    // 金穗：一排短短的垂线，越靠两侧越暗
    for (i in 0..48) {
        val x = width * i / 48f
        val fade = 1f - kotlin.math.abs(i - 24) / 30f
        drawLine(
            color = Color(0xFF8A6A3A).copy(alpha = (0.18f * fade).coerceAtLeast(0f)),
            start = Offset(x, valanceBottom),
            end = Offset(x, valanceBottom + height * 0.012f),
            strokeWidth = 1.1f,
        )
    }

    // 观众席：四排剪影，越靠前越大、越黑，靠背顶沿被银幕照亮一条边
    for (row in 0..3) {
        val rowY = height * (0.618f + row * 0.082f)
        val seatCount = 6 - row
        val seatWidth = width / (seatCount - 0.4f)
        val seatHeight = height * (0.044f + row * 0.008f)
        for (i in 0 until seatCount) {
            val x = (i + 0.5f) * (width / seatCount) - seatWidth / 2
            val rect = Rect(x, rowY, x + seatWidth * 0.88f, rowY + seatHeight)
            drawRoundRect(
                color = Color(0xFF050505),
                topLeft = rect.topLeft,
                size = rect.size,
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(seatHeight * 0.32f),
            )
            // 靠背顶沿的一条反光：只照亮朝银幕的那一面，越靠后的排越淡
            drawLine(
                color = accent.copy(alpha = ((0.13f - row * 0.025f) + level * 0.05f).coerceAtLeast(0.02f)),
                start = Offset(rect.left + seatHeight * 0.45f, rect.top + 0.6f),
                end = Offset(rect.right - seatHeight * 0.45f, rect.top + 0.6f),
                strokeWidth = 1.2f,
            )
            // 椅背的一点点体积：底下压一条更黑的弧
            drawLine(
                color = Color.Black.copy(alpha = 0.55f),
                start = Offset(rect.left + seatHeight * 0.2f, rect.bottom - 1.5f),
                end = Offset(rect.right - seatHeight * 0.2f, rect.bottom - 1.5f),
                strokeWidth = 2f,
            )
        }
        // 过道地灯
        listOf(width * 0.030f, width * 0.970f).forEach { x ->
            drawCircle(
                color = WARM_LAMP.copy(alpha = 0.08f + intermission * 0.20f),
                radius = 1.8f,
                center = Offset(x, rowY + seatHeight * 0.55f),
            )
        }
    }

    // 画面最底一条近黑，收住观众席
    drawRect(
        brush = Brush.verticalGradient(
            listOf(Color.Transparent, Color(0xFF030303)),
            startY = height * 0.88f,
            endY = height,
        ),
        topLeft = Offset(0f, height * 0.88f),
        size = Size(width, height * 0.12f),
    )
}

/** 空气层：放映光束、灰尘、银幕辉光、暗角、颗粒、闪烁，全压在银幕画面之上。 */
@Composable
private fun CanvasAir(
    screenRect: Rect,
    accent: Color,
    intermission: () -> Float,
    seconds: () -> Float,
    lookShiftX: Float,
    lookShiftY: Float,
) {
    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val screen = screenRect.translate(lookShiftX, lookShiftY)
        val level = AudioOutputMonitor.level()
        drawAir(
            width = w,
            height = h,
            screen = screen,
            accent = accent,
            level = level,
            intermission = intermission(),
            seconds = seconds(),
        )
    }
}

private fun DrawScope.drawAir(
    width: Float,
    height: Float,
    screen: Rect,
    accent: Color,
    level: Float,
    intermission: Float,
    seconds: Float,
) {
    // 胶片闪烁：整体亮度轻微起伏，暂停时停在一个偏暗的档
    val flicker = 0.5f + 0.5f * sin(seconds * 26f) * sin(seconds * 7.3f)

    // 放映机的快门在厅堂那一层用（光束要被观众席挡住），这一层只管镜头的后期
    val open = (1f - intermission * 0.72f).coerceIn(0f, 1f)

    // 银幕辉光：溢到边框外的光晕，亮度和音乐一起走
    drawRect(
        brush = Brush.radialGradient(
            colors = listOf(
                accent.copy(alpha = 0.07f + level * 0.10f),
                Color.Transparent,
            ),
            center = screen.center,
            radius = max(screen.width, screen.height) * 0.85f,
        ),
        topLeft = Offset(screen.left - screen.width * 0.5f, screen.top - screen.height * 0.5f),
        size = Size(screen.width * 2f, screen.height * 2f),
    )

    // 金框：一道细的金线，加一道更亮的顶光，银幕边界才立得住
    drawRoundRect(
        color = Color(0xFF3D2E19),
        topLeft = screen.topLeft - Offset(3f, 3f),
        size = Size(screen.width + 6f, screen.height + 6f),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(6f),
        style = Stroke(width = 3f),
    )
    drawLine(
        brush = Brush.horizontalGradient(
            listOf(
                Color(0xFF6A5330).copy(alpha = 0.7f),
                Color(0xFFD8B77A).copy(alpha = 0.9f),
                Color(0xFF6A5330).copy(alpha = 0.7f),
            ),
        ),
        start = Offset(screen.left, screen.top - 2f),
        end = Offset(screen.right, screen.top - 2f),
        strokeWidth = 1.4f,
    )

    // 厅灯全亮的暖雾：中场休息时观众席被照亮一点
    if (intermission > 0.01f) {
        drawRect(
            color = Color(0xFF3A2410).copy(alpha = 0.22f * intermission),
            size = Size(width, height),
        )
    }

    // 快门闪烁
    drawRect(color = Color.White.copy(alpha = 0.010f * flicker * open), size = Size(width, height))

    // 暗角
    drawRect(
        brush = Brush.radialGradient(
            colors = listOf(Color.Transparent, Color.Transparent, Color.Black.copy(alpha = 0.82f)),
            center = Offset(width * 0.5f, height * 0.42f),
            radius = max(width, height) * 0.78f,
        ),
        size = Size(width, height),
    )

    // 胶片颗粒：每帧一组随机小点，数量控制在不拖慢低端机的范围
    val grainSeed = (seconds * 24f).toInt()
    val random = Random(grainSeed)
    repeat(420) {
        val x = random.nextFloat() * width
        val y = random.nextFloat() * height
        val alpha = random.nextFloat() * 0.045f
        drawRect(
            color = Color.White.copy(alpha = alpha),
            topLeft = Offset(x, y),
            size = Size(1.3f, 1.3f),
        )
    }
}

/** 银幕上的画面：上一句、当句（卡拉 OK 扫光）、下一句，底部一行歌名。 */
@Composable
private fun ScreenPicture(
    song: Song,
    lyricsState: LyricsUiState,
    lines: List<LyricLine>,
    currentIndex: Int,
    clockMs: Long,
    intermission: Float,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(
        modifier = modifier
            .clip(RoundedCornerShape(2.dp))
            .background(Color(0xFF080605)),
    ) {
        val screenH = maxHeight
        val screenW = maxWidth
        val currentSize = screenH * CURRENT_LINE_RATIO
        val otherSize = screenH * OTHER_LINE_RATIO
        val metaSize = screenH * 0.040f

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = screenW * 0.055f, vertical = screenH * 0.09f),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            when {
                lyricsState is LyricsUiState.Loading -> {
                    Text(
                        text = "歌词加载中…",
                        fontSize = otherSize.value.sp,
                        color = SCREEN_WARM.copy(alpha = 0.42f),
                    )
                }

                lines.isEmpty() -> {
                    Text(
                        text = song.title,
                        fontSize = currentSize.value.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = SCREEN_WARM,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(screenH * 0.03f))
                    Text(
                        text = song.artist,
                        fontSize = otherSize.value.sp,
                        color = SCREEN_WARM.copy(alpha = 0.45f),
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                else -> {
                    val prev = lines.getOrNull(currentIndex - 1)?.takeIf { currentIndex > 0 }
                    val current = lines.getOrNull(currentIndex)
                    val next = lines.getOrNull(currentIndex + 1)

                    if (prev != null) {
                        Text(
                            text = prev.text,
                            fontSize = otherSize.value.sp,
                            color = SCREEN_WARM.copy(alpha = 0.22f),
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(screenH * 0.028f))
                    }

                    AnimatedContent(
                        targetState = currentIndex,
                        transitionSpec = {
                            (fadeIn(tween(260)) + slideInVertically(tween(260)) { it / 5 }) togetherWith
                                (fadeOut(tween(160)) + slideOutVertically(tween(160)) { -it / 5 })
                        },
                        label = "mvLine",
                    ) {
                        val line = lines.getOrNull(it)
                        val lit = if (line != null && line.hasTimeline) litChars(line, clockMs) else -1f
                        MvCurrentLine(
                            text = line?.text.orEmpty(),
                            fontSize = currentSize,
                            maxWidthPx = with(LocalDensity.current) {
                                (screenW - screenW * 0.11f).toPx().toInt()
                            },
                            lit = lit,
                        )
                    }

                    if (next != null) {
                        Spacer(Modifier.height(screenH * 0.028f))
                        Text(
                            text = next.text,
                            fontSize = otherSize.value.sp,
                            color = SCREEN_WARM.copy(alpha = 0.18f),
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        // 底部一行歌名：像胶片边缘的字幕，安静地待在画面里
        Text(
            text = "${song.title} · ${song.artist}",
            fontSize = metaSize.value.sp,
            color = SCREEN_WARM.copy(alpha = 0.30f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = screenH * 0.045f, start = screenW * 0.06f, end = screenW * 0.06f),
        )

        // 银幕自己的轻微闪烁与暗角：让画面像「投上去的」而不是贴在手机上
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithContent {
                    drawContent()
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.28f + intermission * 0.32f),
                            ),
                            center = center,
                            radius = max(size.width, size.height) * 0.72f,
                        ),
                    )
                },
        )
    }
}

/** 当句歌词：底层压暗，亮层按卡拉 OK 进度裁切，边界落在正在唱的那个字上。 */
@Composable
private fun MvCurrentLine(
    text: String,
    fontSize: Dp,
    maxWidthPx: Int,
    lit: Float,
) {
    if (text.isBlank()) {
        Spacer(Modifier.height(fontSize * 1.4f))
        return
    }
    // 长句先缩字号，再考虑截断：整句歌词被省略号吃掉比字小一点难受得多
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val scale = remember(text, maxWidthPx) {
        if (maxWidthPx <= 0) return@remember 1f
        var candidate = 1f
        var measured = measureMvLine(measurer, text, fontSize.value * candidate, maxWidthPx)
        while ((measured.lineCount > 2 || measured.hasVisualOverflow) && candidate > 0.6f) {
            candidate *= 0.86f
            measured = measureMvLine(measurer, text, fontSize.value * candidate, maxWidthPx)
        }
        candidate
    }
    val lineSize = fontSize * scale
    val wrapped = remember(text) { WrappedText(text, IntArray(text.length) { it }) }
    var layout by remember(text, scale) { mutableStateOf<TextLayoutResult?>(null) }
    val baseStyle = TextStyle(
        fontSize = lineSize.value.sp,
        lineHeight = (lineSize.value * 1.32f).sp,
        fontWeight = FontWeight.SemiBold,
    )
    Box(contentAlignment = Alignment.Center) {
        Text(
            text = text,
            style = baseStyle,
            color = SCREEN_WARM.copy(alpha = if (lit >= 0f) 0.42f else 0.92f),
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { layout = it },
        )
        if (lit >= 0f) {
            Text(
                text = text,
                style = baseStyle.copy(
                    color = Color.White,
                    shadow = Shadow(color = SCREEN_WARM.copy(alpha = 0.55f), blurRadius = 18f),
                ),
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.drawWithContent {
                    val measured = layout ?: return@drawWithContent
                    val path = mvSweepPath(measured, wrapped, lit)
                    clipPath(path) { this@drawWithContent.drawContent() }
                },
            )
        }
    }
}

/**
 * 长句排版预量：按银幕可用宽度量一遍，超过两行就回退一档字号。
 * 用和渲染完全相同的 TextStyle，量出来的行数才和真画出来的一致。
 */
private fun measureMvLine(
    measurer: androidx.compose.ui.text.TextMeasurer,
    text: String,
    fontSizeSp: Float,
    maxWidthPx: Int,
): TextLayoutResult = measurer.measure(
    text = androidx.compose.ui.text.AnnotatedString(text),
    style = TextStyle(
        fontSize = fontSizeSp.sp,
        lineHeight = (fontSizeSp * 1.32f).sp,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
    ),
    constraints = androidx.compose.ui.unit.Constraints(maxWidth = maxWidthPx),
)

/**
 * 扫光裁切：和歌词页同一套算法（[sweepBoundary]），只是这里文字是居中的、宽度由排版自己量。
 * 已唱完的行整行亮，当前行从左切到正在唱的那个字。
 */
private fun mvSweepPath(layout: TextLayoutResult, wrapped: WrappedText, lit: Float): Path {
    val path = Path()
    if (lit <= 0f) return path
    val total = wrapped.text.length
    if (total <= 0) return path
    val (boundary, fraction) = sweepBoundary(wrapped, lit)
    val offset = boundary.coerceIn(0, total)
    val line = layout.getLineForOffset(offset)
    for (index in 0 until line) {
        path.addRect(
            Rect(
                0f,
                layout.getLineTop(index),
                layout.size.width.toFloat(),
                layout.getLineBottom(index),
            ),
        )
    }
    val right = if (offset >= total) {
        layout.getLineRight(line)
    } else {
        val box = layout.getBoundingBox(offset)
        box.left + box.width * fraction
    }
    path.addRect(
        Rect(
            0f,
            layout.getLineTop(line),
            right.coerceAtMost(layout.size.width.toFloat()),
            layout.getLineBottom(line),
        ),
    )
    return path
}

@Composable
private fun MvTopBar(song: Song, onExit: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.38f))
                .pointerInput(Unit) { detectTapGestures { onExit() } },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "退出歌词 MV",
                tint = Color.White.copy(alpha = 0.82f),
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column {
            Text(
                text = "歌词 MV · 影厅",
                style = MaterialTheme.typography.labelMedium,
                color = Color.White.copy(alpha = 0.86f),
            )
            Text(
                text = song.title,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.42f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun MvTransportBar(
    positionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    onSeek: (Long) -> Unit,
    onTogglePlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    val fraction = if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f)),
                ),
            )
            .padding(horizontal = 20.dp)
            .padding(top = 28.dp, bottom = 30.dp),
    ) {
        // 进度：点一下跳过去，按住横向拖也跟手
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(26.dp)
                .pointerInput(durationMs) {
                    detectTapGestures { offset ->
                        if (durationMs > 0L) onSeek((offset.x / size.width * durationMs).toLong())
                    }
                }
                .pointerInput(durationMs) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            if (durationMs > 0L) onSeek((offset.x / size.width * durationMs).toLong())
                        },
                    ) { change, _ ->
                        change.consume()
                        if (durationMs > 0L) {
                            onSeek((change.position.x / size.width * durationMs).toLong())
                        }
                    }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                val centerY = size.height / 2f
                val stroke = 2.dp.toPx()
                drawLine(
                    color = Color.White.copy(alpha = 0.18f),
                    start = Offset(0f, centerY),
                    end = Offset(size.width, centerY),
                    strokeWidth = stroke,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round,
                )
                drawLine(
                    color = Color.White.copy(alpha = 0.86f),
                    start = Offset(0f, centerY),
                    end = Offset(size.width * fraction, centerY),
                    strokeWidth = stroke,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round,
                )
                drawCircle(
                    color = Color.White,
                    radius = 4.dp.toPx(),
                    center = Offset(size.width * fraction, centerY),
                )
            }
        }

        Spacer(Modifier.height(6.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = formatMvTime(positionMs),
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.62f),
            )
            Spacer(Modifier.weight(1f))
            MvControlButton(onClick = onPrevious) {
                Icon(
                    imageVector = Icons.Default.SkipPrevious,
                    contentDescription = "上一首",
                    tint = Color.White.copy(alpha = 0.86f),
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(Modifier.width(20.dp))
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.92f))
                    .pointerInput(Unit) { detectTapGestures { onTogglePlayPause() } },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (isPlaying) "暂停" else "播放",
                    tint = Color(0xFF111111),
                    modifier = Modifier.size(26.dp),
                )
            }
            Spacer(Modifier.width(20.dp))
            MvControlButton(onClick = onNext) {
                Icon(
                    imageVector = Icons.Default.SkipNext,
                    contentDescription = "下一首",
                    tint = Color.White.copy(alpha = 0.86f),
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = formatMvTime(durationMs),
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.62f),
            )
        }
    }
}

@Composable
private fun MvControlButton(onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .pointerInput(Unit) { detectTapGestures { onClick() } },
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

private fun formatMvTime(ms: Long): String {
    val total = (ms / 1000L).coerceAtLeast(0L)
    val minutes = total / 60
    val seconds = total % 60
    return "%d:%02d".format(minutes, seconds)
}






