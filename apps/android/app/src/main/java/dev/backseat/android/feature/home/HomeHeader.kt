package dev.backseat.android.feature.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.backseat.android.AppUiState
import dev.backseat.android.ui.theme.backseatColors

/**
 * compact 主屏顶部 header（对齐 iOS MainView.mainLayer 的 header + 功能入口）：
 *
 * - 第一行：连接胶囊（Mac · 前台 App / 连接中…）+ 离开电脑开关 + 语音模式入口；
 * - 第二行：审批 / 收件箱 / Mac 输入框 / 设置 的胶囊入口（收件箱、审批带队列数角标）。
 *
 * 第二行把审批与 Mac 输入框同步也放进了 header：iOS 没有这两个独立入口，但 Android 需要保留，
 * 放在首屏最容易找到的位置；两行都在页面顶部，随页面一起滚动。
 */
@Composable
internal fun HomeHeader(
    state: AppUiState,
    inboxCount: Int,
    onSetRemote: (Boolean) -> Unit,
    onOpenVoiceMode: () -> Unit,
    onOpenApprovals: () -> Unit,
    onOpenInbox: () -> Unit,
    onOpenMacInput: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val approvalCount = maxOf(state.pendingApprovals, state.pending.size)
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ConnectionCapsule(state = state, modifier = Modifier.weight(1f))
            RemoteToggle(state = state, onSetRemote = onSetRemote)
            // 对齐 iOS header：语音模式与设置是圆形图标按钮。
            VoiceModeIconButton(onClick = onOpenVoiceMode)
            SettingsIconButton(onClick = onOpenSettings)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HomeActionChip(text = "审批", badge = approvalCount, onClick = onOpenApprovals)
            HomeActionChip(text = "收件箱", badge = inboxCount, onClick = onOpenInbox)
            HomeActionChip(text = "Mac 输入框", badge = 0, onClick = onOpenMacInput)
        }
    }
}

/** 连接胶囊：连接后显示 `Mac · 前台 App`（对应 iOS header），未连接时显示「连接中…」。 */
@Composable
private fun ConnectionCapsule(state: AppUiState, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.backseatColors
    val connected = state.connected
    Surface(modifier = modifier.height(40.dp), shape = CircleShape, color = colors.card) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (connected) colors.ok else colors.dangerText),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = if (connected) "Mac · ${state.frontApp.ifBlank { "—" }}" else "连接中…",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.textSoft,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 离开电脑 / 遥控中开关（对齐 iOS 的「离开电脑 ↔ 遥控中」胶囊按钮）。
 * 用 Switch 语义 + stateDescription，读屏会说「离开电脑，开关，已开启 / 已关闭」；未连接时禁用。
 */
@Composable
private fun RemoteToggle(state: AppUiState, onSetRemote: (Boolean) -> Unit) {
    val colors = MaterialTheme.backseatColors
    val enabled = state.connected
    val active = state.remote
    val content = when {
        !enabled -> colors.text3
        active -> colors.okText
        else -> colors.text
    }
    Surface(
        onClick = { onSetRemote(!active) },
        enabled = enabled,
        shape = CircleShape,
        color = if (active) colors.ok.copy(alpha = 0.14f) else colors.card,
        border = BorderStroke(1.dp, if (active) colors.ok.copy(alpha = 0.55f) else colors.line),
        modifier = Modifier
            .height(40.dp)
            .semantics {
                role = Role.Switch
                stateDescription = when {
                    !enabled -> "未连接"
                    active -> "已开启"
                    else -> "已关闭"
                }
            },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            WalkGlyph(Modifier.size(15.dp), content)
            Text(
                text = if (active) "遥控中" else "离开电脑",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = content,
                maxLines = 1,
            )
        }
    }
}

/** 极致语音模式圆形图标按钮（对齐 iOS header 的 waveform 按钮）。 */
@Composable
private fun VoiceModeIconButton(onClick: () -> Unit) {
    val colors = MaterialTheme.backseatColors
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = colors.card,
        contentColor = colors.text,
        border = BorderStroke(1.dp, colors.line),
        modifier = Modifier
            .size(40.dp)
            .semantics {
                contentDescription = "语音模式"
                role = Role.Button
            },
    ) {
        Box(contentAlignment = Alignment.Center) {
            WaveformGlyph(Modifier.size(18.dp), colors.text)
        }
    }
}

/** 设置圆形图标按钮（对齐 iOS header 的 sliders 按钮）。 */
@Composable
private fun SettingsIconButton(onClick: () -> Unit) {
    val colors = MaterialTheme.backseatColors
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = colors.card,
        contentColor = colors.text,
        border = BorderStroke(1.dp, colors.line),
        modifier = Modifier
            .size(40.dp)
            .semantics {
                contentDescription = "设置"
                role = Role.Button
            },
    ) {
        Box(contentAlignment = Alignment.Center) {
            SlidersGlyph(Modifier.size(18.dp), colors.text, colors.card)
        }
    }
}

/**
 * 入口胶囊（审批 / 收件箱 / Mac 输入框 / 设置 / 添加快捷短语）。
 *
 * [badge] > 0 时在胶囊右侧画一个独立的小角标（单独的节点，可以按自己的语义读出来，
 * 也避免把「审批」和数量拼成一个文本节点）。
 */
@Composable
internal fun HomeActionChip(
    text: String,
    badge: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.backseatColors
    Box(modifier = modifier, contentAlignment = Alignment.CenterStart) {
        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = colors.card,
            border = BorderStroke(1.dp, colors.line),
            modifier = Modifier.height(34.dp),
        ) {
            Row(
                modifier = Modifier
                    .height(34.dp)
                    .padding(start = 12.dp, end = if (badge > 0) 32.dp else 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textSoft,
                    maxLines = 1,
                )
            }
        }
        if (badge > 0) {
            Surface(
                shape = RoundedCornerShape(50),
                color = colors.accentFill,
                contentColor = Color.White,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 7.dp)
                    .height(18.dp)
                    .widthIn(min = 18.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = if (badge > 99) "99+" else badge.toString(),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
