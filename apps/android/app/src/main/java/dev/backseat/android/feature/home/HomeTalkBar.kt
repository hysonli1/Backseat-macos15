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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.backseat.android.AppUiState
import dev.backseat.android.feature.talk.rememberTalkGestureState
import dev.backseat.android.feature.talk.talkGesture
import dev.backseat.android.ui.theme.backseatColors
import kotlin.math.roundToInt

/**
 * compact 主屏底部的紧凑说话条（对应 iOS `TalkBar`）：
 *
 * - 固定在页面底部（不随内容滚动），上方一行「语音 + 状态」，下面一条 54dp 的胶囊；
 * - 交互与既有 TalkTab / 极致语音模式一致：按住说话 → 松手结束发送；上滑超过
 *   [dev.backseat.android.feature.talk.TalkCancelThreshold] 进入取消区 → 松手调用 [onCancelTalk]（真正的取消）；
 * - 状态行显示「正在说话… / 已上滑 xx% / 已发送：… / 错误 / 需要麦克风权限 / 连接断开」；
 * - 无麦克风权限时整条可点 → [requestMicPermission]；读屏用户可以用自定义点击动作开始 / 结束录音
 *   （录音期间没有手指按住时，按钮文案变成「点按结束」）。
 */
@Composable
internal fun HomeTalkBar(
    state: AppUiState,
    hasMicPermission: Boolean,
    requestMicPermission: () -> Unit,
    onStartTalk: () -> Unit,
    onStopTalk: () -> Unit,
    onCancelTalk: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.backseatColors
    val gesture = rememberTalkGestureState()
    val haptic = LocalHapticFeedback.current
    val recording = state.recording
    val holding = gesture.pressed
    val cancelArmed = gesture.cancelArmed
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
        else -> "按住说话"
    }

    val statusText: String
    val statusColor: Color
    when {
        cancelArmed -> {
            statusText = "已上滑 ${(gesture.cancelProgress * 100).roundToInt()}% · 松手取消这一轮"
            statusColor = colors.dangerText
        }
        holding || recording -> {
            val base = state.status.ifBlank { if (finalizing) "正在发送…" else "正在说话…" }
            statusText = if (holding) "$base · 松手发送，上滑取消" else base
            statusColor = if (finalizing) colors.textSoft else colors.accent
        }
        !hasMicPermission -> {
            statusText = "需要麦克风权限，点这里授权"
            statusColor = colors.warnText
        }
        !state.connected -> {
            statusText = "连接断开，无法说话"
            statusColor = MaterialTheme.colorScheme.error
        }
        state.error != null -> {
            statusText = state.error
            statusColor = MaterialTheme.colorScheme.error
        }
        state.lastText != null -> {
            statusText = "已发送：${state.lastText}"
            statusColor = colors.okText
        }
        state.status.isNotBlank() -> {
            statusText = state.status
            statusColor = colors.textSoft
        }
        else -> {
            statusText = "上滑取消 · 松手发送"
            statusColor = colors.text2
        }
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
                onStart = onStartTalk,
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
            .padding(top = 4.dp, bottom = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "语音",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.text2,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = statusText,
                style = MaterialTheme.typography.bodySmall,
                color = statusColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        Spacer(Modifier.height(5.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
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
    }
}
