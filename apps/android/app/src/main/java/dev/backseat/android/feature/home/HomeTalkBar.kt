package dev.backseat.android.feature.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import dev.backseat.android.audio.FeedbackCue
import dev.backseat.android.audio.rememberBackseatFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.backseat.android.AppUiState
import dev.backseat.android.feature.talk.TalkGestureState
import dev.backseat.android.feature.voicemode.XGlyph
import dev.backseat.android.feature.talk.talkGesture
import dev.backseat.android.ui.theme.backseatColors

/**
 * compact 主屏底部的紧凑说话条（对应 iOS `TalkBar`）：
 *
 * - 固定在页面底部（不随内容滚动），一条 60dp 的胶囊；不再显示常驻「语音 / 状态」文字行；
 * - 交互与既有 TalkTab / 极致语音模式一致：按住说话 → 松手结束发送；上滑超过
 *   [dev.backseat.android.feature.talk.TalkCancelThreshold] 进入取消区 → 松手调用 [onCancelTalk]（真正的取消）；
 * - 录音结束有草稿时（hasDraft）左右出现 iOS 风格圆形按钮：左清空 / 右发送；
 * - 无麦克风权限时整条可点 → [requestMicPermission]；读屏用户可以用自定义点击动作开始 / 结束录音
 *   （录音期间没有手指按住时，按钮文案变成「点按结束」）。
 */
@Composable
internal fun HomeTalkBar(
    state: AppUiState,
    gesture: TalkGestureState,
    hasMicPermission: Boolean,
    requestMicPermission: () -> Unit,
    onStartTalk: () -> Unit,
    onStopTalk: () -> Unit,
    onCancelTalk: () -> Unit,
    onUndoRound: () -> Unit,
    onClearInput: () -> Unit,
    onSendInput: () -> Unit,
    modifier: Modifier = Modifier,
    horizontalPadding: androidx.compose.ui.unit.Dp = 16.dp,
    bottomPadding: androidx.compose.ui.unit.Dp = 12.dp,
    topPadding: androidx.compose.ui.unit.Dp = 4.dp,
) {
    val colors = MaterialTheme.backseatColors
    val feedback = rememberBackseatFeedback()
    var showClearConfirm by remember { mutableStateOf(false) }
    val recording = state.recording
    val holding = gesture.pressed
    val cancelArmed = gesture.cancelArmed
    val showDraftButtons = state.hasDraft && !holding && !recording
    // 「正在收尾 / 发送中」时手指已经抬起，但这一轮还在发；与「外部开始录音（读屏点按）」区分开。
    val finalizing = recording && !holding &&
        (state.status.contains("收尾") || state.status.contains("发送中"))

    val pillBackground = when {
        cancelArmed -> colors.dangerBg
        holding || recording -> colors.warn
        else -> colors.raised
    }
    val pillContent = when {
        cancelArmed -> colors.dangerText
        holding || recording -> colors.warnText
        else -> colors.text
    }
    val pillText = when {
        cancelArmed -> "松开取消"
        holding -> "松开结束"
        finalizing -> "正在发送…"
        recording -> "点按结束"
        !hasMicPermission -> "点击授权麦克风"
        !state.connected -> "连接断开"
        else -> "按住说话"
    }

    val accessibilityState = when {
        cancelArmed -> "已上滑到取消区，松手取消这一轮"
        holding || finalizing -> "正在说话，松手结束并发送"
        recording -> "正在说话，点按结束并发送"
        !hasMicPermission -> "需要麦克风权限，点按授权"
        else -> "按住说话，上滑取消；也可点按开始或结束"
    }

    val interactionModifier = if (hasMicPermission) {
        Modifier
            .talkGesture(
                state = gesture,
                onStart = {
                    feedback.perform(FeedbackCue.VOICE_START)
                    onStartTalk()
                },
                onEnd = { cancelled -> if (cancelled) onCancelTalk() else onStopTalk() },
                onCancelArmedChanged = { armed ->
                    feedback.perform(
                        if (armed) FeedbackCue.UNDO_CANCEL else FeedbackCue.LIGHT_TICK,
                    )
                },
            )
            .semantics(mergeDescendants = true) {
                role = Role.Button
                stateDescription = accessibilityState
                onClick(label = if (recording && !holding) "结束并发送" else "开始说话") {
                    when {
                        recording && !holding -> {
                            onStopTalk()
                            true
                        }
                        !recording && !holding -> {
                            onStartTalk()
                            true
                        }
                        // 手指正按着说话时，读屏的点击动作不打断当前手势。
                        else -> false
                    }
                }
            }
    } else {
        Modifier
            .clickable(onClickLabel = "授权麦克风", role = Role.Button, onClick = requestMicPermission)
            .semantics { stateDescription = accessibilityState }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding)
            .padding(top = topPadding, bottom = bottomPadding),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AnimatedVisibility(
                visible = showDraftButtons,
                enter = fadeIn(tween(140)) + expandHorizontally(tween(160)),
                exit = fadeOut(tween(120)) + shrinkHorizontally(tween(140)),
            ) {
                DraftRoundButton(
                    description = "撤回本段（长按清空全部）",
                    background = colors.accent.copy(alpha = 0.13f),
                    borderColor = colors.accent.copy(alpha = 0.34f),
                    content = colors.accent,
                    enabled = state.connected,
                    onClick = {
                        feedback.perform(FeedbackCue.UNDO_CANCEL)
                        onUndoRound()
                    },
                    onLongClick = {
                        feedback.perform(FeedbackCue.UNDO_CANCEL)
                        showClearConfirm = true
                    },
                ) {
                    UndoGlyph(color = colors.accent, modifier = Modifier.size(21.dp))
                }
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(60.dp)
                    .clip(CircleShape)
                    .background(pillBackground)
                    .border(
                        width = 1.dp,
                        color = if (cancelArmed || holding || recording) Color.Transparent else colors.raisedLine,
                        shape = CircleShape,
                    )
                    .then(interactionModifier),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MicGlyph(
                        modifier = Modifier.size(18.dp),
                        color = if (cancelArmed || holding || recording) pillContent else colors.accent,
                    )
                    Text(
                        text = pillText,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = pillContent,
                        letterSpacing = 1.sp,
                        maxLines = 1,
                    )
                }
            }
            AnimatedVisibility(
                visible = showDraftButtons,
                enter = fadeIn(tween(140)) + expandHorizontally(tween(160)),
                exit = fadeOut(tween(120)) + shrinkHorizontally(tween(140)),
            ) {
                DraftRoundButton(
                    description = "发送",
                    background = colors.ok,
                    content = Color.White,
                    enabled = state.connected,
                    onClick = {
                        feedback.perform(FeedbackCue.CONFIRM)
                        onSendInput()
                    },
                ) {
                    Text("↑", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            containerColor = colors.card,
            title = { Text("清空整个输入框？", fontWeight = FontWeight.Bold) },
            text = { Text("会清掉 Mac 当前输入框里的全部文字。如果只想撤回刚才那一段，点取消后短按 ↶ 即可。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearConfirm = false
                        feedback.perform(FeedbackCue.UNDO_CANCEL)
                        onClearInput()
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = colors.dangerText),
                ) {
                    Text("清空全部", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text("取消")
                }
            },
        )
    }
}


/** 录音结束后出现在说话条左右的 iOS 圆形按钮：撤回本段（长按清空） / 发送。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DraftRoundButton(
    description: String,
    background: Color,
    content: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    borderColor: Color = Color.Transparent,
    icon: @Composable () -> Unit,
) {
    val alpha = if (enabled) 1f else 0.42f
    Box(
        modifier = Modifier
            .size(52.dp)
            .clip(CircleShape)
            .background(background.copy(alpha = background.alpha * alpha))
            .then(
                if (borderColor != Color.Transparent) {
                    Modifier.border(1.dp, borderColor.copy(alpha = borderColor.alpha * alpha), CircleShape)
                } else {
                    Modifier
                },
            )
            .then(
                if (onLongClick != null) {
                    Modifier.combinedClickable(
                        enabled = enabled,
                        role = Role.Button,
                        onClickLabel = "撤回本段",
                        onLongClickLabel = "清空全部",
                        onClick = onClick,
                        onLongClick = onLongClick,
                    )
                } else {
                    Modifier.clickable(
                        enabled = enabled,
                        role = Role.Button,
                        onClick = onClick,
                    )
                },
            )
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        icon()
    }
}
