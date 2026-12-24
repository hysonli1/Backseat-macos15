package dev.backseat.android.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.backseat.android.AppUiState
import dev.backseat.android.feature.keys.AllKeysPanel
import dev.backseat.android.feature.keys.Phrase
import dev.backseat.android.feature.keys.PhraseGrid
import dev.backseat.android.feature.keys.QuickKeysBar
import dev.backseat.android.feature.keys.dispatch
import dev.backseat.android.ui.theme.backseatColors

/**
 * compact 主屏状态卡（对应 iOS `StatusCard`）：连接标题 + Mac 前台 App + 等待审批 + 最近状态 / 错误。
 * "已连接 Mac / 连接断开" 用独立 Text，保证读屏与 adb 冒烟脚本能识别出连接状态。
 */
@Composable
internal fun HomeStatusCard(
    state: AppUiState,
    currentTarget: String,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.backseatColors
    val connected = state.connected
    val working = state.workingProject
    val lastKind = state.lastKind
    // 对齐 iOS StatusCard：连接时显示 Claude 空闲 / 工作中 / 完成 / 等你回复；未连接时显示正在连接。
    val title = when {
        !connected -> "正在连接 Mac"
        working != null -> "工作中"
        lastKind == "done" -> "完成"
        lastKind == "idle" -> "等你回复"
        else -> "空闲"
    }
    val project = when {
        working != null -> working
        lastKind.isNotEmpty() -> state.lastProject
        else -> ""
    }
    val subtitle = if (!connected) {
        "确认 Mac 上 backseat 在运行，且手机和 Mac 在同一网络"
    } else {
        state.lastBody.replace('\n', ' ').trim()
    }
    val dotBase = when {
        !connected -> colors.dangerText
        working != null -> colors.accent
        lastKind == "done" -> colors.okText
        lastKind == "idle" -> colors.warn
        else -> colors.text3
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = colors.card,
        contentColor = colors.text,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 带淡色光晕的状态点（对齐 iOS StatusCard 的圆点）。
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(dotBase.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(dotBase),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                if (project.isNotBlank()) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = project,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.text2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                Text(
                    text = if (connected) "已连接 Mac" else "连接断开",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.text3,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = subtitle.ifBlank { " " },
                style = MaterialTheme.typography.bodySmall,
                color = colors.text2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (currentTarget.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "输入到：$currentTarget",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.text3,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            state.error?.takeIf { it.isNotBlank() }?.let { error ->
                Spacer(Modifier.height(4.dp))
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * 快捷短语卡片（仅在有短语时显示，对齐 iOS「没有短语就不占位置」）：
 * 两列网格（复用 [PhraseGrid]）+ 右上角「管理」打开 [dev.backseat.android.feature.keys.PhraseEditDialog]。
 */
@Composable
internal fun HomePhraseCard(
    phrases: List<Phrase>,
    enabled: Boolean,
    onPhrase: (String) -> Unit,
    onManage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.backseatColors
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = colors.card,
        contentColor = colors.text,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "快捷短语",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textSoft,
                    modifier = Modifier.semantics { heading() },
                )
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = onManage,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(36.dp),
                ) {
                    Text("管理", style = MaterialTheme.typography.labelLarge)
                }
            }
            Spacer(Modifier.height(2.dp))
            PhraseGrid(
                phrases = phrases,
                onPhrase = onPhrase,
                enabled = enabled,
                columns = 2,
            )
            if (!enabled) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "连接 Mac 后才能发送短语。",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.text3,
                )
            }
        }
    }
}

/**
 * 常用键行（对齐 iOS 主屏按键行）+「所有按键」入口：
 * 复用 [QuickKeysBar]（， / ⌘⏎ / 换行 / 退格 / 回车）与完整的 [AllKeysPanel] 底部弹层。
 */
@Composable
internal fun HomeKeysSection(
    enabled: Boolean,
    onKey: (String) -> Unit,
    onText: (String) -> Unit,
    onOpenAllKeys: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.backseatColors
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "按键",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = colors.textSoft,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.weight(1f))
            Surface(
                onClick = onOpenAllKeys,
                shape = CircleShape,
                color = colors.raised,
                contentColor = colors.text,
                modifier = Modifier.height(30.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "所有按键",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
        }
        QuickKeysBar(
            onAction = { action -> action.dispatch(onKey = onKey, onText = onText) },
            enabled = enabled,
        )
        if (!enabled) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = "连接 Mac 后才能发送按键。",
                style = MaterialTheme.typography.labelSmall,
                color = colors.text3,
            )
        }
    }
}

/**
 * 「所有按键」底部弹层：完整的 [AllKeysPanel]（分组网格，全部键都走 /api/key 或 /api/prompt）。
 * 面板保持打开，可以连续点；点「完成」、下拉或点外面收起。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomeAllKeysSheet(
    enabled: Boolean,
    onKey: (String) -> Unit,
    onText: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "所有按键",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.semantics { heading() },
                )
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("完成") }
            }
            Spacer(Modifier.height(4.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            ) {
                AllKeysPanel(
                    onKey = onKey,
                    onText = onText,
                    enabled = enabled,
                    columns = 4,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (enabled) {
                        "点按即发送到 Mac；面板保持打开，可以连续按。下拉或点外面收起。"
                    } else {
                        "连接 Mac 后才能发送按键。"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
