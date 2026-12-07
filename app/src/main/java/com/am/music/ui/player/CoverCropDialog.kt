package com.am.music.ui.player
import com.am.music.ui.theme.Radius

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.am.music.data.cover.CoverTransform
import java.io.File

/**
 * 封面裁剪（0.7.44；0.7.45 起只裁静态图片）。
 *
 * 视窗是正方形，和播放页原封面（260dp / 1:1）同比例——用户无论放多大、拖到哪，
 * 裁出来的那一块贴回播放页都正好铺满，不会出现「裁的时候是方图、播放页被拉成扁的」。
 *
 * 交互：单指拖动移位、双指缩放；缩放范围 1x–4x，位移自动夹在「图不能露出黑边」的范围内。
 */
@Composable
internal fun CoverCropDialog(
    filePath: String,
    initial: CoverTransform,
    onDismiss: () -> Unit,
    onConfirm: (CoverTransform) -> Unit,
) {
    var scale by remember { mutableFloatStateOf(initial.scale.coerceAtLeast(1f)) }
    var offsetX by remember { mutableFloatStateOf(initial.offsetX) }
    var offsetY by remember { mutableFloatStateOf(initial.offsetY) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xF00B0B0F))
                .padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(48.dp))
            Text(
                text = "裁剪封面",
                style = MaterialTheme.typography.titleLarge,
                color = Color.White,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "比例与原封面一致（1:1）· 拖动移位、双指缩放",
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.6f),
            )
            Spacer(Modifier.height(20.dp))

            BoxWithConstraints(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                val boxSize = minOf(maxWidth, 360.dp)
                val boxPx = with(LocalDensity.current) { boxSize.toPx() }
                Box(
                    modifier = Modifier
                        .size(boxSize)
                        .clip(RoundedCornerShape(Radius.Thumb))
                        .background(Color.Black)
                        .pointerInput(boxPx) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                scale = (scale * zoom).coerceIn(1f, 4f)
                                offsetX += pan.x / boxPx
                                offsetY += pan.y / boxPx
                                val maxShift = (scale - 1f) / 2f
                                offsetX = offsetX.coerceIn(-maxShift, maxShift)
                                offsetY = offsetY.coerceIn(-maxShift, maxShift)
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    AsyncImage(
                        model = File(filePath),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                                translationX = offsetX * boxPx
                                translationY = offsetY * boxPx
                            },
                    )
                }
            }

            Spacer(Modifier.height(24.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onDismiss) {
                    Text("取消", color = Color.White.copy(alpha = 0.75f))
                }
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = {
                    onConfirm(
                        CoverTransform(
                            scale = scale,
                            offsetX = offsetX,
                            offsetY = offsetY,
                        ),
                    )
                }) {
                    Text("完成", color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}
