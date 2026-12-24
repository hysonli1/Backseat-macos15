package dev.backseat.android.feature.approvals

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.backseat.android.data.PendingApproval

private val previewApprovals: List<PendingApproval> = listOf(
    PendingApproval(
        id = "preview-1",
        tool = "Bash",
        title = "运行命令",
        detail = "git status\ngit diff --stat",
        project = "Backseat",
        ts = "2026-12-24T10:00:00Z",
    ),
    PendingApproval(
        id = "preview-2",
        tool = "Bash",
        title = "运行命令",
        detail = "rm -rf build && git push --force origin android",
        project = "Backseat",
        ts = "2026-12-24T10:00:05Z",
    ),
    PendingApproval(
        id = "preview-3",
        tool = "Edit",
        title = "修改 Bridge.swift",
        detail = "/Users/lihaisong/Desktop/work/Backseat-macos15/mac/Sources/backseat/Bridge.swift",
        project = "Backseat-macos15",
        ts = "2026-12-24T10:00:09Z",
    ),
)

/** 与 MainActivity 里的 BackseatTheme 对齐，仅用于 Compose Preview。 */
@Composable
private fun PreviewTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Color(0xFF0B7A5A),
            onPrimary = Color.White,
            primaryContainer = Color(0xFFD2F4E5),
            onPrimaryContainer = Color(0xFF002117),
            secondary = Color(0xFF4E6357),
            background = Color(0xFFF6F8F6),
            surface = Color.White,
            error = Color(0xFFB3261E),
        ),
        content = content,
    )
}

@Preview(name = "审批列表（含高风险 / 提交中）", showBackground = true, widthDp = 390, heightDp = 1000)
@Composable
private fun ApprovalsSectionPreview() {
    PreviewTheme {
        Surface(color = MaterialTheme.colorScheme.background) {
            ApprovalsSection(
                approvals = previewApprovals,
                onDecision = { _, _ -> },
                busyDecisions = mapOf("preview-3" to ApprovalDecision.DENY),
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
            )
        }
    }
}

@Preview(name = "审批列表（含错误提示）", showBackground = true, widthDp = 390, heightDp = 420)
@Composable
private fun ApprovalsErrorPreview() {
    PreviewTheme {
        Surface(color = MaterialTheme.colorScheme.background) {
            ApprovalsSection(
                approvals = listOf(previewApprovals[1]),
                onDecision = { _, _ -> },
                errorMessage = "审批失败：已处理或已过期",
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
            )
        }
    }
}

@Preview(name = "空状态", showBackground = true, widthDp = 390, heightDp = 320)
@Composable
private fun ApprovalsEmptyPreview() {
    PreviewTheme {
        Surface(color = MaterialTheme.colorScheme.background) {
            ApprovalsSection(
                approvals = emptyList(),
                onDecision = { _, _ -> },
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
            )
        }
    }
}

@Preview(name = "待审批徽标", showBackground = true, widthDp = 240, heightDp = 110)
@Composable
private fun ApprovalBadgePreview() {
    PreviewTheme {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("待审批", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.width(8.dp))
                    ApprovalBadge(count = 3)
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("待审批", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.width(8.dp))
                    ApprovalBadge(count = 128)
                }
            }
        }
    }
}
