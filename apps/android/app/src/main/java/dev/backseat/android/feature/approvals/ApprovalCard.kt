package dev.backseat.android.feature.approvals

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.backseat.android.data.PendingApproval
import dev.backseat.android.ui.theme.backseatColors
import kotlinx.coroutines.delay

/** 卡片点击后的本地短暂锁定时长：防误触重复提交；锁满仍未消失（例如网络失败）会自动恢复。 */
private const val LOCAL_TAP_LOCK_MS: Long = 1_500L

/** 主操作按钮的最小高度（满足 48dp 触控目标）。 */
private val ACTION_MIN_HEIGHT = 48.dp

/**
 * 单张 Claude Code 审批卡片。
 *
 * 展示 project / tool / title / detail；允许、拒绝、交回电脑三个决策入口；高风险内容红色警示。
 * 详情使用等宽字体并支持长按选择复制。
 *
 * @param approval 审批条目。
 * @param onDecision 用户选择后的回调，字符串为 [ApprovalDecision.ALLOW] / [ApprovalDecision.DENY] /
 *   [ApprovalDecision.TERMINAL]。组件只回调，不发起任何网络请求。
 * @param modifier 作用于卡片。
 * @param busyDecision 外部驱动的「提交中」状态（如 "allow"）；非空时禁用按钮并显示正在提交的决策。
 * @param enabled 设为 false 可整体禁用三个操作（例如连接断开时）。
 */
@Composable
fun ApprovalCard(
    approval: PendingApproval,
    onDecision: (PendingApproval, String) -> Unit,
    modifier: Modifier = Modifier,
    busyDecision: String? = null,
    enabled: Boolean = true,
) {
    val riskHits = remember(approval.title, approval.detail) { ApprovalRisk.scanApproval(approval) }
    val risky = riskHits.isNotEmpty()

    // 本地短暂提交反馈：点击后立刻锁定按钮并显示「正在提交」，约 1.5 秒后自动解锁，
    // 让父层在成功移除条目、或失败后重试时都不会被永久卡住。
    var localPending by remember(approval.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(localPending) {
        val pending = localPending ?: return@LaunchedEffect
        delay(LOCAL_TAP_LOCK_MS)
        if (localPending == pending) localPending = null
    }

    val pendingDecision = (busyDecision ?: localPending)?.takeIf { it.isNotBlank() }
    val actionsEnabled = enabled && pendingDecision == null
    val submit: (String) -> Unit = { decision ->
        if (actionsEnabled) {
            localPending = decision
            onDecision(approval, decision)
        }
    }

    val colors = MaterialTheme.backseatColors
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = colors.card,
            contentColor = colors.text,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        border = if (risky) {
            BorderStroke(1.5.dp, colors.dangerText.copy(alpha = 0.65f))
        } else {
            BorderStroke(1.dp, colors.line.copy(alpha = 0.65f))
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
        ) {
            // 工具 + 项目
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ToolChip(tool = approval.tool, risky = risky)
                if (approval.project.isNotBlank()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = approval.project,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
            }

            Spacer(Modifier.height(10.dp))

            // 标题（如「运行命令」「修改 Bridge.swift」）
            Text(
                text = approval.title.ifBlank { "Claude Code 请求审批" },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )

            Spacer(Modifier.height(10.dp))

            // 详情（Bash 命令 / 文件路径 / 工具参数），等宽字体 + 可长按选择复制
            DetailBlock(detail = approval.detail)

            if (risky) {
                Spacer(Modifier.height(10.dp))
                RiskWarning(hits = riskHits)
            }

            Spacer(Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // 拒绝：error 色描边按钮
                Button(
                    onClick = { submit(ApprovalDecision.DENY) },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = ACTION_MIN_HEIGHT),
                    enabled = actionsEnabled,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.dangerBg,
                        contentColor = colors.dangerText,
                        disabledContainerColor = colors.dangerBg.copy(alpha = 0.45f),
                        disabledContentColor = colors.dangerText.copy(alpha = 0.45f),
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = "拒绝",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                // 允许：primary 色实心按钮
                Button(
                    onClick = { submit(ApprovalDecision.ALLOW) },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = ACTION_MIN_HEIGHT),
                    enabled = actionsEnabled,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.ok,
                        contentColor = androidx.compose.ui.graphics.Color.White,
                        disabledContainerColor = colors.raised,
                        disabledContentColor = colors.text3,
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = "允许",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            if (pendingDecision != null) {
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "正在提交：${ApprovalDecision.label(pendingDecision)}…",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(2.dp))

            // 交回电脑：次级文字按钮（decision = "terminal"，让 Claude Code 回到 Mac 上等用户处理）
            TextButton(
                onClick = { submit(ApprovalDecision.TERMINAL) },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = ACTION_MIN_HEIGHT),
                enabled = actionsEnabled,
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
            ) {
                Text(
                    text = "交回电脑",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
private fun ToolChip(tool: String, risky: Boolean, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = if (risky) {
            MaterialTheme.colorScheme.errorContainer
        } else {
            MaterialTheme.colorScheme.primaryContainer
        },
        contentColor = if (risky) {
            MaterialTheme.colorScheme.onErrorContainer
        } else {
            MaterialTheme.colorScheme.onPrimaryContainer
        },
    ) {
        Text(
            text = tool.ifBlank { "工具" },
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DetailBlock(detail: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        SelectionContainer {
            Text(
                text = detail.ifBlank { "（没有提供详细信息）" },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = FontFamily.Monospace,
                    lineHeight = 20.sp,
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun RiskWarning(hits: List<RiskHit>, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Box(
                modifier = Modifier
                    .padding(top = 1.dp)
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.error),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "!",
                    color = MaterialTheme.colorScheme.onError,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.ExtraBold,
                )
            }
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = ApprovalRisk.WARNING_TITLE,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "命中高风险规则：${hits.joinToString("、") { it.rule }}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        }
    }
}
