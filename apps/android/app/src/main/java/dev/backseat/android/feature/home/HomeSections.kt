package dev.backseat.android.feature.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import dev.backseat.android.feature.keys.KeyKind
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.platform.LocalConfiguration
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
 * 常用键行 + iOS 风格的「所有按键」浮动展开面板（方案 B）。
 *
 * 对齐 iOS：
 * - 这一行是 5 个键：逗号、⌘回车、换行、退格、键盘图标（所有按键）；展开时最后一键变成橙色填充；
 * - 点击最后一键，弹出浮动的 4 列网格（不是全高 bottom sheet），没有标题/分组，点外面或再点一次收起；
 * - 面板 6 列 × 3 行：左侧 4 列保持 iOS 的 12 个隐藏键（回车/esc/tab/空格、方向、句号、1/2/3）；
 * - 竖分隔线右侧 2 列放 Android 额外 6 键（⇧Tab、⌃C、⌘A、⌘C、4、⌘V），18 键三行对齐、无孤立尾行；
 * - 长按键盘键仍可打开完整 22 键表。
 */
private val IOS_FLOATING_KEYS = listOf(
    KeyKind.ENTER, KeyKind.ESC, KeyKind.TAB, KeyKind.SPACE,
    KeyKind.UP, KeyKind.DOWN, KeyKind.LEFT, KeyKind.RIGHT,
    KeyKind.PERIOD, KeyKind.ONE, KeyKind.TWO, KeyKind.THREE,
)

/** Android 额外 6 键：放在 iOS 12 键右边两列，3 行对齐，不产生孤立尾行。 */
private val ANDROID_EXTRA_KEYS = listOf(
    KeyKind.SHIFT_TAB, KeyKind.CTRL_C,
    KeyKind.CMD_A, KeyKind.CMD_C,
    KeyKind.FOUR, KeyKind.CMD_V,
)

private val QUICK_KEYS_WITH_MORE = listOf(
    KeyKind.COMMA, KeyKind.CMD_ENTER, KeyKind.SHIFT_ENTER, KeyKind.BACKSPACE,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HomeKeysSection(
    enabled: Boolean,
    onKey: (String) -> Unit,
    onText: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var showAllKeys by rememberSaveable { mutableStateOf(false) }
    var showFullKeys by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.backseatColors
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            QUICK_KEYS_WITH_MORE.forEach { kind ->
                CompactKeyCap(
                    kind = kind,
                    enabled = enabled,
                    onClick = { kind.action.dispatch(onKey = onKey, onText = onText) },
                    modifier = Modifier.weight(1f),
                )
            }
            Box(modifier = Modifier.weight(1f)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (showAllKeys) colors.accentFill else colors.key)
                        .border(1.dp, colors.raisedLine, RoundedCornerShape(12.dp))
                        .combinedClickable(
                            enabled = enabled,
                            role = Role.Button,
                            onClickLabel = "展开所有按键",
                            onLongClickLabel = "打开完整按键表",
                            onClick = { showAllKeys = !showAllKeys },
                            onLongClick = {
                                showAllKeys = false
                                showFullKeys = true
                            },
                        )
                        .semantics {
                            contentDescription = "所有按键"
                            stateDescription = if (showAllKeys) "已展开" else "已收起"
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    KeyboardGlyph(
                        modifier = Modifier.size(24.dp),
                        color = if (showAllKeys) Color.White else colors.text,
                    )
                }
                DropdownMenu(
                    expanded = showAllKeys,
                    onDismissRequest = { showAllKeys = false },
                    offset = DpOffset(0.dp, (-6).dp),
                    shape = RoundedCornerShape(26.dp),
                    containerColor = colors.card,
                    border = BorderStroke(0.5.dp, colors.line),
                    shadowElevation = 8.dp,
                    tonalElevation = 0.dp,
                ) {
                    CompactAllKeysGrid(enabled = enabled, onKey = onKey, onText = onText)
                }
            }
        }
        if (!enabled) {
            Text(
                text = "连接 Mac 后才能发送按键。",
                style = MaterialTheme.typography.labelSmall,
                color = colors.text3,
            )
        }
    }
    if (showFullKeys) {
        FullAllKeysSheet(
            enabled = enabled,
            onKey = onKey,
            onText = onText,
            onDismiss = { showFullKeys = false },
        )
    }
}

/** 浮动面板内容：4 列网格；前 12 键对齐 iOS，分隔线后是 Android 额外 6 键。 */
@Composable
private fun CompactAllKeysGrid(
    enabled: Boolean,
    onKey: (String) -> Unit,
    onText: (String) -> Unit,
) {
    val colors = MaterialTheme.backseatColors
    // 随屏宽自适应：手机约 340dp；窄屏收缩，最少 296dp（每键约 41dp，仍可点）。
    val panelWidth = (LocalConfiguration.current.screenWidthDp - 48).coerceIn(296, 340).dp
    val cellWidth = (panelWidth - 49.dp) / 6f
    val rowHeight = 44.dp
    val gridHeight = rowHeight * 3 + 6.dp * 2
    Row(
        modifier = Modifier
            .width(panelWidth)
            .padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.Top,
    ) {
        // 左 4 列：iOS 原生 4×3。
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            IOS_FLOATING_KEYS.chunked(4).forEach { keys ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    keys.forEach { kind ->
                        CompactKeyCap(
                            kind = kind,
                            enabled = enabled,
                            onClick = { kind.action.dispatch(onKey = onKey, onText = onText) },
                            modifier = Modifier.width(cellWidth),
                            height = rowHeight,
                        )
                    }
                }
            }
        }
        Box(
            modifier = Modifier
                .width(1.dp)
                .height(gridHeight)
                .background(colors.line),
        )
        // 右 2 列：Android 额外 6 键，与左侧三行对齐。
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ANDROID_EXTRA_KEYS.chunked(2).forEach { keys ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    keys.forEach { kind ->
                        CompactKeyCap(
                            kind = kind,
                            enabled = enabled,
                            onClick = { kind.action.dispatch(onKey = onKey, onText = onText) },
                            modifier = Modifier.width(cellWidth),
                            height = rowHeight,
                        )
                    }
                }
            }
        }
    }
}

/** 紧凑键帽：无说明小字，与 iOS 所有按键面板一致；用 symbol 来展示。 */
@Composable
private fun CompactKeyCap(
    kind: KeyKind,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    height: androidx.compose.ui.unit.Dp = 52.dp,
) {
    val colors = MaterialTheme.backseatColors
    val label = compactKeyLabel(kind)
    val fontSize = when {
        label == "esc" -> 15.sp
        label == "换行" || label == "空格" || label == "⌘⏎" -> 14.sp
        label.length <= 1 -> 21.sp
        label.length == 2 -> 14.sp
        else -> 13.sp
    }
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(12.dp),
        color = colors.key,
        contentColor = colors.text,
        border = BorderStroke(1.dp, colors.raisedLine),
        modifier = modifier
            .height(height)
            .semantics {
                contentDescription = kind.accessibilityLabel
                role = Role.Button
            },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                fontSize = fontSize,
                fontWeight = FontWeight.SemiBold,
                color = if (enabled) colors.text else colors.text3,
                maxLines = 1,
            )
        }
    }
}

private fun compactKeyLabel(kind: KeyKind): String = when (kind) {
    KeyKind.ENTER -> "↩"
    KeyKind.CMD_ENTER -> "⌘⏎"
    KeyKind.SHIFT_ENTER -> "换行"
    KeyKind.TAB -> "⇥"
    KeyKind.SHIFT_TAB -> "⇧⇥"
    KeyKind.ESC -> "esc"
    KeyKind.SPACE -> "空格"
    else -> kind.symbol
}


/** 长按键盘键打开的完整按键表（保留 Android 额外快捷键；不是主展开面板）。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FullAllKeysSheet(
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

@Composable
private fun KeyboardGlyph(modifier: Modifier = Modifier, color: Color) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.085f, cap = StrokeCap.Round)
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.08f, h * 0.22f),
            size = Size(w * 0.84f, h * 0.56f),
            cornerRadius = CornerRadius(w * 0.11f, w * 0.11f),
            style = stroke,
        )
        val dotR = w * 0.045f
        for (i in 0..2) {
            drawCircle(color, dotR, Offset(w * (0.29f + i * 0.21f), h * 0.42f))
        }
        drawLine(
            color = color,
            start = Offset(w * 0.32f, h * 0.63f),
            end = Offset(w * 0.68f, h * 0.63f),
            strokeWidth = stroke.width,
            cap = StrokeCap.Round,
        )
    }
}
