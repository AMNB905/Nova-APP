package com.am.music.ui.recognize

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.am.music.AppContainer
import com.am.music.data.model.ClipHit
import com.am.music.data.model.ClipStage
import com.am.music.data.model.Song
import com.am.music.data.model.VideoClip
import com.am.music.ui.components.AlbumArt
import com.am.music.ui.components.CodaAccentButton
import com.am.music.ui.components.CodaGlassButton
import com.am.music.ui.components.CodaGlassSurface as GlassSurface
import com.am.music.ui.components.CodaPlayingBars
import com.am.music.ui.components.CodaTrackListInset
import com.am.music.ui.components.CodaTrackRow
import com.am.music.ui.components.CodaTrackSeparator
import com.am.music.ui.components.MotionIconButton
import com.am.music.ui.components.statusBarTopPadding
import com.am.music.ui.online.CodaPlatformMark
import com.am.music.ui.player.FlyingCoverReflectionArt
import com.am.music.ui.theme.Motion
import com.am.music.ui.theme.pressFeedback
import com.am.music.ui.theme.pressScale
import kotlin.math.max

private enum class RecognizeMode { RECORD, LINK }

/** 听歌识曲页页边距（对齐 Coda Theme.Layout.contentInset = 20）。 */
private val RecognizePageInset = 20.dp

/**
 * 听歌识曲页：按 Coda 的设计语言重排。
 *
 * - 顶栏是 Coda 式 30sp 大标题，不再用主色标题 + 分隔线；
 * - 录音 / 链接识别用 Coda 分段选择器切换，不再把链接输入挤在录音按钮下面；
 * - 录音盘：224dp 圆盘 + 3dp 进度环 + 呼吸外圈 + 48dp 撞色主按钮式中心区；
 * - 链接识别：16dp 圆角浅底输入卡（链接 + 可选时间段）+ 全宽强调色胶囊按钮 + 阶段进度卡；
 * - 单曲结果：Coda 详情页大封面（200dp / 22dp 圆角 / 柔影 / 倒影）+ 24sp 粗体歌名 + 音源徽标；
 * - 多段命中：直接复用 Coda TrackRow 列表，左侧时间戳，右侧「播放 / 解析中 / 扫描中」。
 */
@Composable
fun RecognizeScreen(
    container: AppContainer,
    onBack: () -> Unit,
    viewModel: RecognizeViewModel = viewModel { RecognizeViewModel(container) },
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var mode by remember { mutableStateOf(RecognizeMode.RECORD) }
    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { result ->
        granted = result
        if (result) viewModel.start()
    }

    val song = uiState.song
    // 换场动画退场时 uiState.song 已被 reset 清空，保留上一份结果垫住退场内容，避免空指针。
    var lastResultSong by remember { mutableStateOf<Song?>(null) }
    if (song != null) lastResultSong = song
    // 录音 / 结果 / 多结果 三块之间是「换场」：淡出 + 从下方推上来，别让整屏硬切
    val stage = when {
        uiState.hits.size > 1 && (uiState.phase == RecognizePhase.DONE || uiState.linkStage != null) -> 2
        uiState.phase == RecognizePhase.DONE && song != null -> 1
        else -> 0
    }
    // 多段结果只可能来自链接识别，回来时直接落在链接页签
    LaunchedEffect(stage) {
        if (stage == 2) mode = RecognizeMode.LINK
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = statusBarTopPadding()),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, end = RecognizePageInset, top = 8.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MotionIconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "返回",
                    modifier = Modifier.size(19.dp),
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
            Spacer(Modifier.width(2.dp))
            Text(
                text = "听歌识曲",
                style = TextStyle(
                    fontSize = 30.sp,
                    lineHeight = 36.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.6).sp,
                ),
                color = MaterialTheme.colorScheme.onSurface,
            )
        }

        if (stage == 0) {
            Text(
                text = "放一段音乐，或粘贴视频链接，帮你找到这首歌",
                style = TextStyle(fontSize = 13.sp, lineHeight = 18.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = RecognizePageInset),
            )
            Spacer(Modifier.height(16.dp))
            RecognizeModePicker(
                mode = mode,
                onSelect = { next ->
                    if (next == mode) return@RecognizeModePicker
                    if (uiState.phase == RecognizePhase.RECORDING ||
                        uiState.phase == RecognizePhase.UPLOADING ||
                        uiState.linkStage != null
                    ) {
                        viewModel.cancel()
                    }
                    mode = next
                },
                modifier = Modifier.padding(horizontal = RecognizePageInset),
            )
            Spacer(Modifier.height(4.dp))
        }

        AnimatedContent(
            targetState = stage,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            transitionSpec = {
                (fadeIn(tween(Motion.SWAP, delayMillis = 40)) +
                    slideInVertically(tween(Motion.ENTER, easing = Motion.EmphasizedDecel)) { it / 12 }) togetherWith
                    fadeOut(tween(Motion.FAST, easing = Motion.EmphasizedAccel))
            },
            label = "recognizeStage",
        ) { current ->
            when (current) {
                2 -> HitListBlock(
                    hits = uiState.hits,
                    source = uiState.clip?.sourceLine,
                    playingKey = uiState.playingKey,
                    running = uiState.phase != RecognizePhase.DONE,
                    progress = uiState.progress,
                    onPlay = viewModel::playHit,
                    onAgain = viewModel::reset,
                    modifier = Modifier.fillMaxSize(),
                )

                1 -> lastResultSong?.let { resultSong ->
                    ResultBlock(
                        song = resultSong,
                        source = uiState.clip?.sourceLine,
                        playing = uiState.playing,
                        onPlay = viewModel::playRecognized,
                        onAgain = viewModel::reset,
                        modifier = Modifier.fillMaxSize(),
                    )
                } ?: Box(Modifier.fillMaxSize())

                else -> AnimatedContent(
                    targetState = mode,
                    modifier = Modifier.fillMaxSize(),
                    transitionSpec = {
                        fadeIn(tween(Motion.SWAP)) togetherWith fadeOut(tween(Motion.FAST))
                    },
                    label = "recognizeInputMode",
                ) { currentMode ->
                    when (currentMode) {
                        RecognizeMode.RECORD -> RecordPanel(
                            phase = uiState.phase,
                            elapsedSeconds = uiState.elapsedSeconds,
                            progress = uiState.progress,
                            onClick = {
                                when {
                                    uiState.phase == RecognizePhase.RECORDING -> viewModel.stopAndRecognize()
                                    uiState.phase == RecognizePhase.UPLOADING -> Unit
                                    uiState.linkStage != null -> Unit
                                    granted -> viewModel.start()
                                    else -> permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                        )

                        RecognizeMode.LINK -> LinkPanel(
                            link = uiState.link,
                            stage = uiState.linkStage,
                            clip = uiState.clip,
                            range = uiState.range,
                            progress = uiState.progress,
                            onLinkChange = viewModel::setLink,
                            onRangeChange = viewModel::setRange,
                            onRecognize = viewModel::recognizeLink,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }

        if (uiState.message != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = RecognizePageInset)
                    .padding(top = 4.dp, bottom = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                GlassSurface(shape = RoundedCornerShape(50)) {
                    Text(
                        text = uiState.message.orEmpty(),
                        style = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                    )
                }
            }
        }
    }
}

/** Coda 分段选择器：6% 中性底 + 选中态浮起浅色药丸，13sp 半粗体，按压缩到 97%。 */
@Composable
private fun RecognizeModePicker(
    mode: RecognizeMode,
    onSelect: (RecognizeMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        listOf(
            RecognizeMode.RECORD to ("录音识别" to Icons.Default.Mic),
            RecognizeMode.LINK to ("链接识别" to Icons.Default.Link),
        ).forEach { (target, spec) ->
            val (label, icon) = spec
            val selected = mode == target
            val shape = RoundedCornerShape(10.dp)
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(38.dp)
                    .shadow(
                        elevation = if (selected) 2.dp else 0.dp,
                        shape = shape,
                        clip = false,
                    )
                    .clip(shape)
                    .background(if (selected) MaterialTheme.colorScheme.surface else Color.Transparent)
                    .pressScale(0.97f)
                    .clickable { onSelect(target) },
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = label,
                    style = TextStyle(
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    ),
                    color = if (selected) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }
    }
}

@Composable
private fun RecordPanel(
    phase: RecognizePhase,
    elapsedSeconds: Int,
    progress: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val statusText = when (phase) {
        RecognizePhase.IDLE -> "点一下圆盘开始聆听"
        RecognizePhase.RECORDING -> "已录 $elapsedSeconds 秒 · 点圆盘停止开始识别"
        RecognizePhase.UPLOADING -> progress ?: "正在识别录音 · 大约几秒"
        RecognizePhase.DONE -> ""
    }
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.weight(1f))
        RecordButton(
            phase = phase,
            elapsedSeconds = elapsedSeconds,
            onClick = onClick,
        )
        Spacer(Modifier.height(18.dp))
        Box(
            modifier = Modifier
                .height(24.dp)
                .padding(horizontal = RecognizePageInset),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = statusText,
                style = TextStyle(fontSize = 13.sp, lineHeight = 18.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.weight(1f))
        GlassSurface(
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = RecognizePageInset)
                .padding(bottom = 22.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.GraphicEq,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "怎么识别更准",
                        style = TextStyle(
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "把手机靠近音源，录 5–10 秒后点停止",
                        style = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/**
 * Coda 风格听音盘：外层 2dp 进度环 + 录音呼吸光晕，中间 188dp 浅底圆盘带柔影；
 * 盘心固定高度，开始 / 停止 / 识别中互切换字时不重排。
 */
@Composable
private fun RecordButton(
    phase: RecognizePhase,
    elapsedSeconds: Int,
    onClick: () -> Unit,
) {
    val target = when (phase) {
        RecognizePhase.RECORDING -> elapsedSeconds.toFloat() / RecognizeViewModel.MAX_SECONDS
        RecognizePhase.UPLOADING -> 1f
        else -> 0f
    }
    // 秒针每跳一次，外圈是「长过去」而不是跳一格
    val progress by animateFloatAsState(
        targetValue = target.coerceIn(0f, 1f),
        animationSpec = tween(900, easing = Motion.EmphasizedDecel),
        label = "recordRing",
    )
    // 录音中的呼吸圈：跟真实录音状态走，停止录音就熄，不是装饰
    val breath = rememberInfiniteTransition(label = "recordBreath")
    val breathValue by breath.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1600, easing = Motion.EmphasizedDecel),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "recordBreathValue",
    )
    val breathing = if (phase == RecognizePhase.RECORDING) breathValue else 0f
    val ringColor = MaterialTheme.colorScheme.primary
    val trackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
    val discColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = RecognizePageInset),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(232.dp)
                .pressFeedback(scale = 0.96f, haptic = true)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val ringRadius = max(size.width, size.height) / 2f - 5.dp.toPx()
                // 录音时外圈一起一伏：一圈很淡的光，亮到暗再回来
                if (breathing > 0f) {
                    drawCircle(
                        color = ringColor.copy(alpha = 0.10f * breathing),
                        radius = ringRadius * (1f + 0.04f * breathing),
                        center = center,
                    )
                }
                drawCircle(
                    color = trackColor,
                    radius = ringRadius,
                    center = center,
                    style = Stroke(width = 2.dp.toPx()),
                )
                if (progress > 0f) {
                    drawArc(
                        color = ringColor,
                        startAngle = -90f,
                        sweepAngle = 360f * progress,
                        useCenter = false,
                        topLeft = Offset(center.x - ringRadius, center.y - ringRadius),
                        size = Size(ringRadius * 2, ringRadius * 2),
                        style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round),
                    )
                }
            }
            Box(
                modifier = Modifier
                    .size(184.dp)
                    .shadow(
                        elevation = 18.dp,
                        shape = CircleShape,
                        ambientColor = Color.Black.copy(alpha = 0.12f),
                        spotColor = Color.Black.copy(alpha = 0.16f),
                    )
                    .clip(CircleShape)
                    .background(discColor),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    // 图标 / 跳动的条 / 进度圈：固定 34dp 高度，三种状态不互相顶动
                    Box(
                        modifier = Modifier.height(34.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        when (phase) {
                            RecognizePhase.IDLE -> Icon(
                                imageVector = Icons.Default.GraphicEq,
                                contentDescription = null,
                                modifier = Modifier.size(30.dp),
                                tint = ringColor,
                            )

                            RecognizePhase.RECORDING -> Box(
                                modifier = Modifier.graphicsLayer {
                                    scaleX = 2f
                                    scaleY = 1.9f
                                },
                            ) {
                                CodaPlayingBars(
                                    animating = true,
                                    color = ringColor,
                                )
                            }

                            RecognizePhase.UPLOADING -> CircularProgressIndicator(
                                modifier = Modifier.size(26.dp),
                                strokeWidth = 2.4.dp,
                                color = ringColor,
                            )

                            RecognizePhase.DONE -> Unit
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Box(
                        modifier = Modifier.height(30.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        AnimatedContent(
                            targetState = phase,
                            transitionSpec = {
                                fadeIn(tween(Motion.LIST_EXIT, delayMillis = 20)) togetherWith
                                    fadeOut(tween(Motion.MICRO))
                            },
                            label = "recordPhaseText",
                        ) { p ->
                            Text(
                                text = when (p) {
                                    RecognizePhase.IDLE -> "开始识别"
                                    RecognizePhase.RECORDING -> "停止"
                                    RecognizePhase.UPLOADING -> "识别中"
                                    RecognizePhase.DONE -> ""
                                },
                                style = TextStyle(
                                    fontSize = if (p == RecognizePhase.UPLOADING) 18.sp else 22.sp,
                                    lineHeight = 28.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = (-0.2).sp,
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Box(
                        modifier = Modifier.height(18.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        AnimatedContent(
                            targetState = if (phase == RecognizePhase.RECORDING) elapsedSeconds else null,
                            transitionSpec = {
                                fadeIn(tween(Motion.FAST, delayMillis = 30)) togetherWith
                                    fadeOut(tween(Motion.MICRO))
                            },
                            label = "recordSeconds",
                        ) { sec ->
                            Text(
                                text = sec?.let { "${it}s" } ?: when (phase) {
                                    RecognizePhase.IDLE -> "3–10 秒"
                                    RecognizePhase.UPLOADING -> "请稍候"
                                    else -> ""
                                },
                                style = TextStyle(
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 链接识别：Coda 式 16dp 圆角浅底输入卡（链接 + 可选时间段）+ 全宽强调色胶囊。
 * 不弹对话框、不占整屏；识别阶段和细进度显示在按钮下面的玻璃状态卡里。
 */
@Composable
private fun LinkPanel(
    link: String,
    stage: ClipStage?,
    clip: VideoClip?,
    range: String,
    progress: String?,
    onLinkChange: (String) -> Unit,
    onRangeChange: (String) -> Unit,
    onRecognize: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val clipboard = LocalClipboardManager.current
    val busy = stage != null
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = RecognizePageInset),
    ) {
        Spacer(Modifier.height(18.dp))
        Text(
            text = "粘贴视频链接",
            style = TextStyle(
                fontSize = 21.sp,
                lineHeight = 27.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.2).sp,
            ),
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "支持抖音、B 站等分享链接；长视频可以只扫一段",
            style = TextStyle(fontSize = 12.sp, lineHeight = 17.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(14.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f))
                .padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Link,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(10.dp))
                BasicTextField(
                    value = link,
                    onValueChange = onLinkChange,
                    singleLine = true,
                    enabled = !busy,
                    textStyle = TextStyle(
                        fontSize = 15.sp,
                        lineHeight = 20.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
                    modifier = Modifier.weight(1f),
                    decorationBox = { inner ->
                        Box {
                            if (link.isEmpty()) {
                                Text(
                                    text = "粘贴分享文案或链接",
                                    style = TextStyle(fontSize = 15.sp, lineHeight = 20.sp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                                )
                            }
                            inner()
                        }
                    },
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "粘贴",
                    style = TextStyle(
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = if (busy) {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = if (busy) 0.06f else 0.12f))
                        .pressScale(0.94f)
                        .clickable(enabled = !busy) {
                            clipboard.getText()?.text?.trim()?.let { onLinkChange(it) }
                        }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
            CodaTrackSeparator(leadingInset = 0.dp, trailingInset = 0.dp)
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "只听这一段",
                    style = TextStyle(
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(82.dp),
                )
                BasicTextField(
                    value = range,
                    onValueChange = onRangeChange,
                    singleLine = true,
                    enabled = !busy,
                    textStyle = TextStyle(
                        fontSize = 15.sp,
                        lineHeight = 20.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
                    modifier = Modifier.weight(1f),
                    decorationBox = { inner ->
                        Box {
                            if (range.isEmpty()) {
                                Text(
                                    text = "选填，例如 0:30-2:00",
                                    style = TextStyle(fontSize = 13.sp, lineHeight = 18.sp),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                                )
                            }
                            inner()
                        }
                    },
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        CodaAccentButton(
            text = if (busy) "识别中…" else "识别链接",
            onClick = onRecognize,
            enabled = !busy && link.isNotBlank(),
            icon = if (busy) null else Icons.Default.Link,
            height = 50.dp,
            modifier = Modifier.fillMaxWidth(),
        )

        if (busy) {
            Spacer(Modifier.height(14.dp))
            GlassSurface(
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(15.dp),
                            strokeWidth = 1.8.dp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = stageText(stage),
                            style = TextStyle(
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    if (!progress.isNullOrBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = progress,
                            style = TextStyle(
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                fontFeatureSettings = "tnum",
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 25.dp),
                        )
                    }
                }
            }
        }

        val detail = clip?.sourceLine.orEmpty()
        if (detail.isNotBlank() && !busy) {
            Spacer(Modifier.height(12.dp))
            Text(
                text = "上一次：$detail",
                style = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(16.dp))
        GlassSurface(
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.Mic,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "整段分享文案也能粘贴",
                        style = TextStyle(
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "会自动从文案里提取链接；长视频可以限定时间段",
                        style = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

/** 链接识别的四个阶段，每个都给一句"还要等什么"的说法。 */
private fun stageText(stage: ClipStage?): String = when (stage) {
    ClipStage.PARSING -> "正在解析链接…"
    ClipStage.DOWNLOADING -> "正在下载音轨…"
    ClipStage.DECODING -> "正在从视频里抽音频…"
    ClipStage.UPLOADING -> "正在识别…"
    null -> ""
}

@Composable
private fun HitListBlock(
    hits: List<ClipHit>,
    source: String?,
    playingKey: String?,
    running: Boolean,
    progress: String?,
    onPlay: (Int) -> Unit,
    onAgain: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = RecognizePageInset)
                .padding(top = 18.dp, bottom = 8.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Text(
                text = "识别结果",
                style = TextStyle(
                    fontSize = 21.sp,
                    lineHeight = 27.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.2).sp,
                ),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (running) "扫描中 · 已听出 ${hits.size} 首" else "共 ${hits.size} 首",
                style = TextStyle(
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontFeatureSettings = "tnum",
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (running) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = RecognizePageInset)
                    .padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(12.dp),
                    strokeWidth = 1.6.dp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = progress?.takeIf { it.isNotBlank() } ?: "还在继续扫描…",
                    style = TextStyle(
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontFeatureSettings = "tnum",
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (!source.isNullOrBlank()) {
            Text(
                text = "来自 · $source",
                style = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = RecognizePageInset)
                    .padding(bottom = 6.dp),
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            hits.forEachIndexed { index, hit ->
                val isParsing = playingKey == hit.song.key
                Box(Modifier.padding(horizontal = CodaTrackListInset)) {
                    CodaTrackRow(
                        song = hit.song,
                        isCurrent = false,
                        onClick = {
                            if (!running && playingKey == null) onPlay(index)
                        },
                        onLongClick = null,
                        leading = {
                            Text(
                                text = formatPosition(hit.startSec),
                                style = TextStyle(
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                    fontWeight = FontWeight.Medium,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.width(38.dp),
                            )
                        },
                        trailingContent = {
                            val status = when {
                                running -> "扫描中"
                                isParsing -> "解析中"
                                else -> "播放"
                            }
                            val actionable = !running
                            Text(
                                text = status,
                                style = TextStyle(
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                color = if (actionable) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(
                                        if (actionable) {
                                            MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                                        } else {
                                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f)
                                        },
                                    )
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        },
                        separator = index < hits.lastIndex,
                        // 左侧时间戳 38dp + 间距 10dp + 封面 48dp + 间距 12dp，分隔线仍从歌名起点开始
                        separatorLeadingInset = 120.dp,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = RecognizePageInset)
                    .padding(top = 8.dp, bottom = 24.dp),
            ) {
                CodaGlassButton(
                    text = "换一条链接再试",
                    onClick = onAgain,
                    enabled = !running,
                    height = 46.dp,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** 12 → "0:12"，312 → "5:12"。 */
private fun formatPosition(seconds: Int): String = "%d:%02d".format(seconds / 60, seconds % 60)

@Composable
private fun ResultBlock(
    song: Song,
    source: String?,
    playing: Boolean,
    onPlay: () -> Unit,
    onAgain: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val coverPx = with(density) { 200.dp.roundToPx() }
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = RecognizePageInset)
                .padding(top = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "识别结果",
                style = TextStyle(
                    fontSize = 21.sp,
                    lineHeight = 27.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.2).sp,
                ),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (!source.isNullOrBlank()) {
                Text(
                    text = "来自视频",
                    style = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(26.dp))
        AlbumArt(
            uri = song.artworkUri,
            songKey = song.key,
            size = 200.dp,
            shape = shape,
            modifier = Modifier.shadow(
                elevation = 22.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = 0.22f),
                spotColor = Color.Black.copy(alpha = 0.24f),
            ),
        )
        if (song.artworkUri != null) {
            FlyingCoverReflectionArt(
                song = song,
                customCover = null,
                baseSidePx = coverPx,
                modifier = Modifier
                    .padding(top = 4.dp)
                    .width(200.dp)
                    .height(56.dp),
            )
        }
        Spacer(Modifier.height(18.dp))
        Text(
            text = song.title,
            style = TextStyle(
                fontSize = 24.sp,
                lineHeight = 30.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp,
            ),
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = RecognizePageInset),
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.padding(horizontal = RecognizePageInset),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val platform = song.platform
            if (platform != null) {
                CodaPlatformMark(platform = platform, size = 16.dp)
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text = listOf(song.artist, song.album).filter { it.isNotBlank() }.joinToString(" · "),
                style = TextStyle(fontSize = 13.sp, lineHeight = 18.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!source.isNullOrBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = "来自 · $source",
                style = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = RecognizePageInset),
            )
        }
        Spacer(Modifier.height(28.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = RecognizePageInset),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CodaAccentButton(
                text = if (playing) "解析中…" else "播放歌曲",
                onClick = onPlay,
                enabled = !playing,
                icon = if (playing) null else Icons.Default.PlayArrow,
                height = 50.dp,
                modifier = Modifier.weight(1f),
            )
            CodaGlassButton(
                text = "再试一次",
                onClick = onAgain,
                height = 50.dp,
            )
        }
        Spacer(Modifier.height(28.dp))
    }
}