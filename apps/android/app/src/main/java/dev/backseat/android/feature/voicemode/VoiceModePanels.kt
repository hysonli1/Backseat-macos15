package dev.backseat.android.feature.voicemode

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.backseat.android.ui.theme.backseatColors

/**
 * 大按钮上方的输入框预览区：
 * - 松手后还在发送 → 发送中卡片；
 * - recording 由外部触发（手指不在按钮上）→ 录音中卡片；
 * - 其余（包括按住录音中）→ 常驻的电脑输入框预览卡，实时刷新。
 *
 * 真正的开始 / 结束回调都在 [VoiceModeScreen] 的按钮上。
 */
@Composable
internal fun VoiceInfoPanel(
    finishing: Boolean,
    externalRecording: Boolean,
    connected: Boolean,
    hasMicPermission: Boolean,
    status: String,
    lastText: String?,
    error: String?,
    macText: String? = "",
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        when {
            finishing || externalRecording -> VoiceBusyPanel(
                externalRecording = externalRecording,
                status = status,
                modifier = Modifier
                    .fillMaxSize()
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )

            else -> VoiceInputPreviewCard(
                macText = macText,
                connected = connected,
                hasMicPermission = hasMicPermission,
                error = error,
                modifier = Modifier
                    .fillMaxSize()
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}
/**
 * 宽屏纯语音模式下的「电脑输入框」自由编辑卡片（策略 A：智能防抖自动保存）：
 * - 点击任意位置落光标、拖拽选区、多行滚动排版；
 * - 顶栏状态徽标 + 光标偏移胶囊 + 刷新 / 立即保存 / 收起键盘；
 * - 底部常驻简洁提示与字数统计。
 */
@Composable
internal fun VoiceEditableInputCard(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    connected: Boolean,
    hasMicPermission: Boolean,
    readable: Boolean,
    isDirty: Boolean,
    saving: Boolean,
    isFocused: Boolean,
    error: String?,
    syncNote: String?,
    conflictRemoteText: String? = null,
    onUseRemote: () -> Unit = {},
    onForceLocal: () -> Unit = {},
    onFocusChange: (Boolean) -> Unit,
    onRefresh: () -> Unit,
    onSaveNow: () -> Unit,
    onDismissKeyboard: () -> Unit,
    focusRequester: FocusRequester,
    imeVisible: Boolean = false,
    realtimePush: Boolean = false,
    busyBadge: String? = null,
    onTextLayoutResult: (TextLayoutResult?) -> Unit = {},
    syncNoteIsError: Boolean = false,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val localKeyboard = LocalSoftwareKeyboardController.current
    val scrollState = rememberScrollState()
    var textLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val bodyInteraction = remember { MutableInteractionSource() }
    val colors = MaterialTheme.backseatColors
    val shape = RoundedCornerShape(20.dp)
    val cursor = value.selection.start.coerceIn(0, value.text.length)
    val length = value.text.length
    val statusText: String
    val statusBg: Color
    val statusFg: Color
    when {
        !connected -> {
            statusText = "连接中…"
            statusBg = colors.sunken
            statusFg = colors.text3
        }
        conflictRemoteText != null -> {
            statusText = "● 有冲突"
            statusBg = colors.warn.copy(alpha = 0.16f)
            statusFg = colors.warnText
        }
        saving -> {
            statusText = "保存中…"
            statusBg = colors.accent.copy(alpha = 0.14f)
            statusFg = colors.accent
        }
        syncNoteIsError && isDirty -> {
            statusText = "● 保存失败"
            statusBg = colors.dangerBg
            statusFg = colors.dangerText
        }
        isDirty -> {
            statusText = "● 0.8s 自动保存"
            statusBg = colors.accent.copy(alpha = 0.13f)
            statusFg = colors.accent
        }
        !readable -> {
            statusText = "读不出，可起草写入"
            statusBg = colors.sunken
            statusFg = colors.text2
        }
        else -> {
            statusText = if (realtimePush) "✓ 实时同步" else "✓ 已同步"
            statusBg = colors.ok.copy(alpha = 0.14f)
            statusFg = colors.okText
        }
    }

    Column(
        modifier = modifier
            .clip(shape)
            .background(colors.card)
            .border(
                width = if (isDirty || isFocused) 1.5.dp else 1.dp,
                color = if (isDirty || isFocused) colors.accent.copy(alpha = 0.42f) else colors.line.copy(alpha = 0.7f),
                shape = shape,
            ),
    ) {
        // 顶栏工具条
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.sunken.copy(alpha = 0.72f))
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (!compact) {
                Text(
                    text = "电脑输入框",
                    color = colors.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(statusBg)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                Text(
                    text = statusText,
                    color = statusFg,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
            if (!compact) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(colors.card)
                        .border(1.dp, colors.line.copy(alpha = 0.8f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = "光标 $cursor/$length",
                        color = colors.text2,
                        fontSize = 10.5.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
            if (!busyBadge.isNullOrBlank() && compact) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(colors.accent.copy(alpha = 0.14f))
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                ) {
                    Text(
                        text = busyBadge,
                        color = colors.accent,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            EditorMiniButton(
                label = "刷新",
                enabled = connected && !saving,
                accent = false,
                onClick = onRefresh,
            )
            EditorMiniButton(
                label = "保存",
                enabled = connected && !saving && isDirty,
                accent = isDirty,
                onClick = onSaveNow,
            )
            if (!busyBadge.isNullOrBlank() && !compact) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(colors.accent.copy(alpha = 0.14f))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Text(
                        text = busyBadge,
                        color = colors.accent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
            if (imeVisible) {
                EditorMiniButton(
                    label = if (compact) "收起" else "收起键盘",
                    enabled = true,
                    accent = false,
                    onClick = onDismissKeyboard,
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.line.copy(alpha = 0.55f)),
        )
        if (conflictRemoteText != null) {
            dev.backseat.android.feature.sync.SyncConflictBanner(
                remoteText = conflictRemoteText,
                onUseRemote = onUseRemote,
                onForceLocal = onForceLocal,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }

        // 多行自由编辑正文
        // 光标移动后自动滚入可见视野
        LaunchedEffect(value.selection.start, textLayout) {
            val layout = textLayout ?: return@LaunchedEffect
            val safe = value.selection.start.coerceIn(0, value.text.length)
            val rect = layout.getCursorRect(safe)
            val top = rect.top.toInt()
            val bottom = rect.bottom.toInt()
            val current = scrollState.value
            val maxVisible = scrollState.viewportSize
            if (maxVisible > 0) {
                val pad = 28
                when {
                    top - pad < current -> scrollState.animateScrollTo((top - pad).coerceAtLeast(0))
                    bottom + pad > current + maxVisible -> scrollState.animateScrollTo(bottom + pad - maxVisible)
                }
            }
        }

        // 多行自由编辑正文
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clickable(
                    interactionSource = bodyInteraction,
                    indication = null,
                    enabled = connected,
                ) {
                    focusRequester.requestFocus()
                    localKeyboard?.show()
                }
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = connected,
                onTextLayout = { result ->
                    textLayout = result
                    onTextLayoutResult(result)
                },
                textStyle = TextStyle(
                    color = colors.text,
                    fontSize = 15.5.sp,
                    lineHeight = 24.sp,
                    fontWeight = FontWeight.Normal,
                ),
                cursorBrush = SolidColor(colors.accentFill),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
                    .onFocusChanged { onFocusChange(it.isFocused) },
                decorationBox = { innerTextField ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .drawWithContent {
                                val layout = textLayout
                                val safeOffset = value.selection.start.coerceIn(0, value.text.length)
                                if (layout != null && (value.text.isNotEmpty() || isFocused)) {
                                    val line = layout.getLineForOffset(safeOffset)
                                    val lineTop = layout.getLineTop(line)
                                    val lineBottom = layout.getLineBottom(line)
                                    drawRect(
                                        color = colors.accent.copy(alpha = 0.08f),
                                        topLeft = Offset(0f, lineTop),
                                        size = Size(size.width, (lineBottom - lineTop).coerceAtLeast(0f)),
                                    )
                                }
                                drawContent()
                                // 未聚焦时 BasicTextField 不画原生光标；补一条清晰的珊瑚橙光标竖线，确保点方向键肉眼可见。
                                if (layout != null && (!isFocused || !imeVisible)) {
                                    val rect = layout.getCursorRect(safeOffset)
                                    val caretWidth = 2.5.dp.toPx()
                                    val caretHeight = (rect.bottom - rect.top - 2.dp.toPx()).coerceAtLeast(16.dp.toPx())
                                    val maxLeft = (size.width - caretWidth).coerceAtLeast(0f)
                                    val caretLeft = rect.left.coerceIn(0f, maxLeft)
                                    drawRoundRect(
                                        color = colors.accentFill,
                                        topLeft = Offset(caretLeft, rect.top + 1.dp.toPx()),
                                        size = Size(caretWidth, caretHeight),
                                        cornerRadius = CornerRadius(caretWidth / 2f, caretWidth / 2f),
                                    )
                                }
                            },
                    ) {
                        if (value.text.isEmpty()) {
                            val hint = when {
                                !connected -> "正在连接 Mac…"
                                !hasMicPermission -> if (compact) {
                                    "点下方授权麦克风，也可以在这里直接打字起草"
                                } else {
                                    "还没有麦克风权限，点右侧按钮授权；也可以在这里直接打字起草"
                                }
                                !readable -> "当前 Mac 应用读不出输入框，你可以在这里起草排版，保存或说话后写入"
                                else -> if (compact) {
                                    "点这里自由编辑、换行排版、移动光标；按住下方说话会插入到光标处"
                                } else {
                                    "点这里自由编辑、换行排版、移动光标；按住右侧说话会插入到光标处"
                                }
                            }
                            Text(
                                text = hint,
                                color = colors.text3,
                                fontSize = 14.5.sp,
                                lineHeight = 22.sp,
                            )
                        }
                        innerTextField()
                    }
                },
            )
        }

        if (!error.isNullOrBlank()) {
            Text(
                text = error,
                color = colors.dangerText,
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
            )
        }

        // 底栏提示 + 字数
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.line.copy(alpha = 0.45f)),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val footHint = when {
                !syncNote.isNullOrBlank() -> syncNote
                isDirty -> if (compact) "编辑中，停手 0.8s 自动保存" else "编辑中已暂停自动刷新，停手 0.8s 自动保存"
                !readable -> if (compact) "读不出原文，保存/发送后写入" else "读不出原文时不会覆盖电脑已有文字，除非点击保存/发送"
                else -> if (compact) "点正文落光标，说话插到光标处" else "点任意位置落光标，或用下方方向键微调；说话直接插到光标处"
            }
            Text(
                text = footHint,
                color = colors.text3,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (compact) "光标 $cursor/$length" else "字数 $length",
                color = colors.text2,
                fontSize = 11.5.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun EditorMiniButton(
    label: String,
    enabled: Boolean,
    accent: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.backseatColors
    val shape = RoundedCornerShape(8.dp)
    val bg = when {
        accent && enabled -> colors.accent.copy(alpha = 0.14f)
        else -> colors.card
    }
    val border = when {
        accent && enabled -> colors.accent.copy(alpha = 0.45f)
        else -> colors.line.copy(alpha = 0.85f)
    }
    val fg = when {
        !enabled -> colors.text3.copy(alpha = 0.55f)
        accent -> colors.accent
        else -> colors.textSoft
    }
    Box(
        modifier = Modifier
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

/**
 * 语音模式顶部的「电脑输入框」预览卡（对齐 iOS `VoiceModeView.preview`）：
 * 读得到就显示 Mac 输入框（太长只留最后几行，实际实现给最多 5 行并省略）；
 * 读不到（终端等）显示「这个应用读不出输入框里的字，请看电脑」；空输入框显示「空的」。
 *
 * [macText] 为 null 表示当前 App 读不出输入框，空串表示读到了但输入框为空。
 */
@Composable
internal fun VoiceInputPreviewCard(
    macText: String?,
    connected: Boolean,
    hasMicPermission: Boolean,
    error: String?,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.backseatColors
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(colors.card)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Column(Modifier.fillMaxSize()) {
            Text(
                text = "电脑输入框",
                color = colors.text3,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(6.dp))
            val body = when {
                !connected -> "正在连接 Mac…"
                !hasMicPermission -> "还没有麦克风权限，点下方按钮授权后就可以说话"
                macText == null -> "这个应用读不出输入框里的字，请看电脑"
                macText.isEmpty() -> "空的"
                else -> macText
            }
            val bodyColor = when {
                !connected || !hasMicPermission || macText.isNullOrEmpty() -> colors.text2
                else -> colors.text
            }
            Text(
                text = body,
                color = bodyColor,
                fontSize = 15.sp,
                lineHeight = 21.sp,
                maxLines = 6,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (!error.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = error,
                    color = colors.dangerText,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}


/** 松手后的「正在发送…」或外部开始录音时的「正在说话…」卡片。 */
@Composable
private fun VoiceBusyPanel(
    externalRecording: Boolean,
    status: String,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.backseatColors
    VoiceFeedbackCard(containerColor = colors.card, modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (externalRecording) {
                    VoiceWaveform(
                        color = colors.accent,
                        modifier = Modifier.size(width = 56.dp, height = 36.dp),
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = if (status.contains("开麦")) "正在开麦…" else "正在录音",
                        color = colors.text,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "点击下方大按钮结束并发送",
                        color = colors.text2,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                    )
                } else {
                    CircularProgressIndicator(
                        modifier = Modifier.size(30.dp),
                        color = colors.accent,
                        strokeWidth = 3.dp,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "正在发送…",
                        color = colors.text,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "正在把这一轮语音交给 Mac",
                        color = colors.text2,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

/** 待机 / 反馈面板：错误 > 最近识别文字 > 已发送 / 已取消 / 其他状态 > 使用提示。 */
@Composable
private fun VoiceFeedbackPanel(
    connected: Boolean,
    hasMicPermission: Boolean,
    status: String,
    lastText: String?,
    error: String?,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.backseatColors
    val trimmedError = error?.trim()?.takeIf { it.isNotEmpty() }
    val trimmedText = lastText?.trim()?.takeIf { it.isNotEmpty() }
    val trimmedStatus = status.trim()

    when {
        trimmedError != null -> VoiceFeedbackCard(
            containerColor = colors.dangerBg,
            borderColor = colors.dangerText.copy(alpha = 0.35f),
            modifier = modifier,
        ) {
            FeedbackMessage(
                icon = { AlertBadge() },
                title = "出错了",
                detail = trimmedError,
                titleColor = colors.dangerText,
                detailColor = colors.dangerText,
            )
        }

        trimmedText != null -> SentCard(text = trimmedText, modifier = modifier)

        trimmedStatus == "已发送" -> VoiceFeedbackCard(
            containerColor = colors.card,
            modifier = modifier,
        ) {
            FeedbackMessage(
                icon = { CheckBadge() },
                title = "已发送",
                detail = "文字已进入电脑输入框",
                titleColor = colors.text,
                detailColor = colors.text2,
            )
        }

        trimmedStatus == "已取消" -> VoiceFeedbackCard(
            containerColor = colors.card,
            modifier = modifier,
        ) {
            FeedbackMessage(
                icon = { CancelBadge() },
                title = "已取消",
                detail = "这一轮没有发送到 Mac",
                titleColor = colors.text,
                detailColor = colors.text2,
            )
        }

        trimmedStatus.isNotEmpty() -> VoiceFeedbackCard(
            containerColor = colors.card,
            modifier = modifier,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = trimmedStatus,
                    color = colors.textSoft,
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                )
            }
        }

        else -> VoiceFeedbackCard(
            containerColor = colors.card,
            modifier = modifier,
        ) {
            IdleHint(connected = connected, hasMicPermission = hasMicPermission)
        }
    }
}

/** 「已发送」卡片：顶部勾 + 标题，下面是可滚动的识别文字（字多时只在这个框里滚动）。 */
@Composable
private fun SentCard(
    text: String,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.backseatColors
    VoiceFeedbackCard(containerColor = colors.card, modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CheckBadge()
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "已发送",
                        color = colors.text,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "文字已进入电脑输入框",
                        color = colors.text3,
                        fontSize = 12.sp,
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.sunken),
            ) {
                Text(
                    text = text,
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.text,
                )
            }
        }
    }
}

/** 待机提示：未授权 / 未连接时给出原因，其余情况给出简短操作说明。 */
@Composable
private fun IdleHint(
    connected: Boolean,
    hasMicPermission: Boolean,
) {
    val colors = MaterialTheme.backseatColors
    Box(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            when {
                !hasMicPermission -> {
                    Text(
                        text = "需要麦克风权限",
                        color = colors.textSoft,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "点击下方大按钮授权",
                        color = colors.text3,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                    )
                }

                !connected -> {
                    Text(
                        text = "未连接 Mac",
                        color = colors.textSoft,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "请确认 Mac 端 Backseat 正在运行，且手机与 Mac 在同一 Wi-Fi",
                        color = colors.text3,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                    )
                }

                else -> {
                    Text(
                        text = "准备就绪",
                        color = colors.text3,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 2.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "按住下方按钮说话，松手后文字会进入 Mac 输入框；说话时上滑可取消这一轮。",
                        color = colors.textSoft,
                        fontSize = 15.sp,
                        lineHeight = 21.sp,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

/** 居中的图标 + 标题 + 详情（错误 / 已发送 / 已取消的通用排版）。 */
@Composable
private fun FeedbackMessage(
    icon: @Composable () -> Unit,
    title: String,
    detail: String,
    titleColor: Color,
    detailColor: Color,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            icon()
            Spacer(Modifier.height(12.dp))
            Text(
                text = title,
                color = titleColor,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = detail,
                color = detailColor,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** iOS 风格 24dp 大圆角卡片容器。 */
@Composable
private fun VoiceFeedbackCard(
    containerColor: Color,
    modifier: Modifier = Modifier,
    borderColor: Color? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val shape = RoundedCornerShape(24.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(containerColor)
            .then(if (borderColor != null) Modifier.border(1.5.dp, borderColor, shape) else Modifier),
        content = content,
    )
}
