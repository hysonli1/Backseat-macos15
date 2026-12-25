package dev.backseat.android.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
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
    onClearInput: () -> Unit,
    onSendInput: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.backseatColors
    val haptic = LocalHapticFeedback.current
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
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onStartTalk()
                },
                onEnd = { cancelled -> if (cancelled) onCancelTalk() else onStopTalk() },
                onCancelArmedChanged = { armed ->
                    haptic.performHapticFeedback(
                        if (armed) HapticFeedbackType.LongPress else HapticFeedbackType.TextHandleMove,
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
            .padding(horizontal = 16.dp)
            .padding(top = 4.dp, bottom = 28.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (showDraftButtons) {
                DraftRoundButton(
                    description = "清空输入框",
                    background = colors.dangerBg,
                    content = colors.dangerText,
                    enabled = state.connected,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onClearInput()
                    },
                ) {
                    XGlyph(color = colors.dangerText, modifier = Modifier.size(22.dp))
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
            if (showDraftButtons) {
                DraftRoundButton(
                    description = "发送",
                    background = colors.ok,
                    content = Color.White,
                    enabled = state.connected,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onSendInput()
                    },
                ) {
                    Text("↑", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}


/** 录音结束后出现在说话条左右的 iOS 圆形按钮：清空 / 发送。 */
@Composable
private fun DraftRoundButton(
    description: String,
    background: Color,
    content: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = background,
        contentColor = content,
        modifier = Modifier
            .size(52.dp)
            .semantics { contentDescription = description },
    ) {
        Box(contentAlignment = Alignment.Center) {
            icon()
        }
    }
}
