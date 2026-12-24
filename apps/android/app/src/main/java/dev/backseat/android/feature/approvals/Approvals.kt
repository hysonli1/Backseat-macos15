package dev.backseat.android.feature.approvals

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.backseat.android.data.PendingApproval

/**
 * `/api/approval` 的 decision 取值（与 Mac 端 Bridge.swift、BackseatApi.approval 一致）。
 * 集中成常量，避免手写字符串出错。
 */
object ApprovalDecision {
    const val ALLOW: String = "allow"
    const val DENY: String = "deny"
    const val TERMINAL: String = "terminal"

    /** 界面展示用的中文名；未知值原样返回，方便排查协议新增的决策。 */
    fun label(decision: String): String = when (decision) {
        ALLOW -> "允许"
        DENY -> "拒绝"
        TERMINAL -> "交回电脑"
        else -> decision
    }
}

/**
 * Claude Code 待审批列表：纯展示 + 回调，不轮询、不持有网络地址 / token。
 *
 * 典型用法（数据与网络请求都留在外层）：
 * ```kotlin
 * ApprovalsSection(
 *     approvals = state.pending,
 *     onDecision = { approval, decision -> vm.decideApproval(approval, decision) },
 * )
 * ```
 *
 * @param approvals 待审批条目，由外部状态（例如 `/api/state` 轮询结果）传入与更新。
 * @param onDecision 用户点「拒绝 / 允许 / 交回电脑」时回调，decision 为
 *   [ApprovalDecision.DENY] / [ApprovalDecision.ALLOW] / [ApprovalDecision.TERMINAL]。
 *   实际网络请求由调用方完成；调用方成功后把该条目从 [approvals] 中移除，卡片会随之消失。
 * @param modifier 作用于整个区域（标题 + 内容）。
 * @param busyDecisions 可选：正在提交的审批，key 为审批 id，value 为决策字符串（如 `id to "allow"`）。
 *   对应卡片的按钮会禁用并显示「正在提交：…」。即使不传，卡片也会在点击后短暂锁定约 1.5 秒，
 *   防止误触重复提交。
 * @param errorMessage 可选：最近一次审批操作失败的错误文案，原样显示在标题下方。
 * @param showHeader 是否显示「待审批」标题与数量徽标（默认显示）；宿主已有自己的标题时可设为 false。
 *
 * 本区域自身不滚动，适合嵌入已有的垂直滚动容器（例如主页面）；若外层不能滚动，可以给 [modifier]
 * 传 `Modifier.verticalScroll(rememberScrollState())`。
 */
@Composable
fun ApprovalsSection(
    approvals: List<PendingApproval>,
    onDecision: (PendingApproval, String) -> Unit,
    modifier: Modifier = Modifier,
    busyDecisions: Map<String, String> = emptyMap(),
    errorMessage: String? = null,
    showHeader: Boolean = true,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        if (showHeader) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "待审批",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.semantics { heading() },
                )
                if (approvals.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    ApprovalBadge(count = approvals.size)
                }
            }
            Spacer(Modifier.height(10.dp))
        }

        if (!errorMessage.isNullOrBlank()) {
            ApprovalErrorBanner(message = errorMessage)
            Spacer(Modifier.height(10.dp))
        }

        if (approvals.isEmpty()) {
            ApprovalEmptyState()
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                approvals.forEachIndexed { index, approval ->
                    // 用 id + 下标做 key：正常情况 id 唯一；即使上游数据出现重复 id 也不会因重复 key 崩溃。
                    key(approval.id, index) {
                        ApprovalCard(
                            approval = approval,
                            onDecision = onDecision,
                            modifier = Modifier.fillMaxWidth(),
                            busyDecision = busyDecisions[approval.id],
                        )
                    }
                }
            }
        }
    }
}

/**
 * 顶部计数徽标：`count <= 0` 时什么都不画，`count > 99` 时显示 `99+`。
 * 错误色小圆徽标，适合放在 TopAppBar / 导航项的标题旁。
 */
@Composable
fun ApprovalBadge(count: Int, modifier: Modifier = Modifier) {
    if (count <= 0) return
    val text = if (count > 99) "99+" else count.toString()
    Surface(
        modifier = modifier
            .defaultMinSize(minWidth = 22.dp, minHeight = 22.dp)
            .clearAndSetSemantics { contentDescription = "待审批 $count 项" },
        shape = CircleShape,
        color = MaterialTheme.colorScheme.error,
        contentColor = MaterialTheme.colorScheme.onError,
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * 空状态卡片：没有待审批时显示「暂无待审批」。
 */
@Composable
fun ApprovalEmptyState(modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "✓",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = "暂无待审批",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "Claude Code 请求使用工具时，会在这里等你确认。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun ApprovalErrorBanner(message: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Text(
            text = message,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onErrorContainer,
        )
    }
}
