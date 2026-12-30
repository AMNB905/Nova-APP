package com.am.music.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.am.music.ui.theme.Layout
import com.am.music.ui.theme.pressFeedback

/**
 * 全 App 唯一的搜索框。
 *
 * 之前在线页和本地页各写了一份，连图标大小、占位文案的透明度、清空按钮的进出都逐行复制，
 * 唯一差别是「回车做什么」：在线页发请求，本地页收键盘。
 * 合并之后改样式只改这一处，也不会出现两页慢慢长得不一样。
 *
 * @param onSearch 回车 / 点右侧「搜索」时做什么。传 null 表示边输边筛（本地页），
 *   回车只是收起键盘，右侧只显示清空按钮。
 */
@Composable
fun SearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
    onSearch: (() -> Unit)? = null,
    /** 打开搜索框时由外部要焦点（歌单页展开搜索条后直接弹键盘）。 */
    focusRequester: FocusRequester? = null,
    /** 输入框外轮廓，默认沿用全局直角/微圆角；推荐页等独立设计可传大圆角。 */
    shape: Shape = RoundedCornerShape(Layout.ArtRadius),
    horizontalPadding: Dp = Layout.Gutter,
    containerColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
    verticalPadding: Dp = 11.dp,
    innerHorizontalPadding: Dp = 14.dp,
    /** 可选：由外部持有 TextFieldValue（跨页面切换时保留光标/选区/输入法组合区）。 */
    valueState: TextFieldValue? = null,
    onValueStateChange: ((TextFieldValue) -> Unit)? = null,
) {
    val focusManager = LocalFocusManager.current
    val submit: () -> Unit = {
        if (onSearch != null) onSearch() else focusManager.clearFocus()
    }

    // 光标跳位修复：值在内部以 TextFieldValue（带选区/组合区）持有，同步回传。
    // 以前 value = query 是「onValueChange → 外层状态（在线页还隔着 StateFlow）→ 下一帧传回来」
    // 的异步往返，中文输入法拼音组合期间组合区会被丢掉，光标就跳到开头/末尾。
    // 现在组合中的文字永远走内部状态，外层只拿纯文本做逻辑，两边各管各的。
    var innerValue by remember {
        mutableStateOf(TextFieldValue(query, TextRange(query.length)))
    }
    // 外部值变化（清空、点历史词、换一批等）同步进来；正在组合时不动，等 IME 上屏后再对齐
    LaunchedEffect(query, valueState == null) {
        if (valueState == null && query != innerValue.text) {
            innerValue = TextFieldValue(query, TextRange(query.length))
        }
    }
    val currentValue = valueState ?: innerValue

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding)
            .clip(shape)
            .background(containerColor)
            .padding(horizontal = innerHorizontalPadding, vertical = verticalPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Default.Search,
            contentDescription = null,
            modifier = Modifier.size(15.dp),
            tint = MaterialTheme.colorScheme.secondary,
        )
        Spacer(Modifier.width(12.dp))
        BasicTextField(
            value = currentValue,
            onValueChange = { newValue ->
                if (valueState != null) {
                    onValueStateChange?.invoke(newValue)
                } else {
                    innerValue = newValue
                }
                onQueryChange(newValue.text)
            },
            modifier = Modifier
                .weight(1f)
                .let { if (focusRequester != null) it.focusRequester(focusRequester) else it },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(
                color = MaterialTheme.colorScheme.onSurface,
            ),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { submit() }),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text(
                            text = placeholder,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                        )
                    }
                    inner()
                }
            },
        )
        if (onSearch != null && query.isNotEmpty()) {
            // 输入之后「搜索」不再是清空 × 的替代品，两个都在：
            // 能靠输入法回车提交，也能抬手点一下，不用先清空再重打。
            Text(
                text = "搜索",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .pressFeedback(scale = 0.96f, haptic = true)
                    .clickable(onClick = submit)
                    .padding(start = 8.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            )
        }
        if (query.isNotEmpty()) {
            // 清空按钮弹出来（不是突然多一格），按下会缩
            IconAppear(visible = true) {
                MotionIconButton(onClick = onClear, modifier = Modifier.size(24.dp)) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "清空",
                        modifier = Modifier.size(13.dp),
                        tint = MaterialTheme.colorScheme.secondary,
                    )
                }
            }
        } else if (onSearch != null) {
            // 清空之后「搜索」两个字弹回来，和清空按钮是同一套进出
            IconAppear(visible = true) {
                Text(
                    text = "搜索",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .pressFeedback(scale = 0.96f)
                        .padding(start = 8.dp)
                        .clickable(onClick = submit),
                )
            }
        }
    }
}
