package dev.backseat.android.feature.keys

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 全按键的排列方式：纵向网格（[Grid]）或单行横向滚动（[Row]）。 */
enum class KeysLayout {
    /** 多列网格，从上到下按组换行（默认，适合放进可滚动的页面）。 */
    Grid,

    /** 单行，从左到右横向滚动（适合贴在一排常用键下面）。 */
    Row,
}

/** 横向滚动布局下每个键的宽度。 */
private val ROW_KEY_WIDTH = 76.dp

/** [QuickKeysBar] 一行最多放几个等宽键；再多就改为横向滚动。 */
private const val QUICK_FIXED_MAX = 5

/**
 * 全按键面板（Material3）：把 [KeyKind.allKeys] 的 22 个键按「常用 / 编辑 / 方向 / 数字」分组排列。
 *
 * 含 enter、cmd+enter、shift+enter（换行）、backspace、esc、tab、shift+tab、space、
 * 逗号、句号、up/down/left/right、1/2/3/4、cmd+a、cmd+c、cmd+v、ctrl+c。
 * 本组件只回调 [KeyAction]，不发起任何网络请求；宿主的接线方式见 [KeyAction.dispatch]。
 *
 * ```kotlin
 * AllKeysPanel(
 *     onAction = { action -> action.dispatch(onKey = vm::sendKey, onText = { vm.sendPrompt(it) }) },
 *     modifier = Modifier.fillMaxWidth(),
 * )
 * ```
 *
 * @param onAction 点击任意键时回调：[KeyAction.SendKey] 走 `/api/key`，
 *   [KeyAction.InsertText]（逗号、句号）走 `/api/prompt`（`submit = false`）。
 * @param modifier 作用于整个按键布局（不含外框 / 卡片；需要卡片可用 [KeysSection] 或在外面包 Card）。
 * @param keys 要展示的键，默认全部；可传子集（如 `KeyKind.allKeys - KeyKind.quickKeys`）。
 * @param layout 纵向网格或横向滚动行，见 [KeysLayout]。
 * @param columns [KeysLayout.Grid] 下的列数（1..6，默认 4）。
 * @param enabled 传 false 整体禁用（例如未连接 Mac 时）。
 * @param showGroupHeaders 仅 [KeysLayout.Grid] 生效：是否显示「常用 / 编辑 / 方向 / 数字」小标题。
 */
@Composable
fun AllKeysPanel(
    onAction: (KeyAction) -> Unit,
    modifier: Modifier = Modifier,
    keys: List<KeyKind> = KeyKind.allKeys,
    layout: KeysLayout = KeysLayout.Grid,
    columns: Int = 4,
    enabled: Boolean = true,
    showGroupHeaders: Boolean = true,
) {
    if (keys.isEmpty()) return
    when (layout) {
        KeysLayout.Grid -> {
            val safeColumns = columns.coerceIn(1, 6)
            Column(
                modifier = modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (showGroupHeaders) {
                    // groupBy 保留键在 keys 里的先后顺序；默认目录是「常用 → 编辑 → 方向 → 数字」。
                    keys.groupBy { it.group }.forEach { (group, groupKeys) ->
                        Text(
                            text = group.title,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 2.dp, top = 2.dp),
                        )
                        KeyGridRows(
                            keys = groupKeys,
                            columns = safeColumns,
                            enabled = enabled,
                            onAction = onAction,
                        )
                    }
                } else {
                    KeyGridRows(keys = keys, columns = safeColumns, enabled = enabled, onAction = onAction)
                }
            }
        }

        KeysLayout.Row -> {
            Row(
                modifier = modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                keys.forEach { kind ->
                    KeyCapButton(
                        kind = kind,
                        onClick = { onAction(kind.action) },
                        modifier = Modifier.width(ROW_KEY_WIDTH),
                        enabled = enabled,
                    )
                }
            }
        }
    }
}

/**
 * [AllKeysPanel] 的便捷重载：直接传 `/api/key` 与 `/api/prompt` 两个回调，不必自己处理 [KeyAction]。
 *
 * 注意 [onText] 是必填的：逗号、句号不是按键，必须走文字通道（`/api/prompt`，`submit = false`）。
 * 例如 `AllKeysPanel(onKey = vm::sendKey, onText = { vm.sendPrompt(it) })`。
 */
@Composable
fun AllKeysPanel(
    onKey: (String) -> Unit,
    onText: (String) -> Unit,
    modifier: Modifier = Modifier,
    keys: List<KeyKind> = KeyKind.allKeys,
    layout: KeysLayout = KeysLayout.Grid,
    columns: Int = 4,
    enabled: Boolean = true,
    showGroupHeaders: Boolean = true,
) {
    AllKeysPanel(
        onAction = { action -> action.dispatch(onKey = onKey, onText = onText) },
        modifier = modifier,
        keys = keys,
        layout = layout,
        columns = columns,
        enabled = enabled,
        showGroupHeaders = showGroupHeaders,
    )
}

/**
 * 常用键一行（Material3）：默认是 `，`、`⌘⏎`、`换行`、`退格`、`回车` 五个等宽键，手机上一排刚好放下。
 *
 * 传入超过 5 个键时自动改为横向滚动，每个键 76dp 宽。
 * 只回调 [KeyAction]，不发起网络请求。
 *
 * @param keys 要展示的键，默认 [KeyKind.quickKeys]。
 */
@Composable
fun QuickKeysBar(
    onAction: (KeyAction) -> Unit,
    modifier: Modifier = Modifier,
    keys: List<KeyKind> = KeyKind.quickKeys,
    enabled: Boolean = true,
) {
    if (keys.isEmpty()) return
    if (keys.size <= QUICK_FIXED_MAX) {
        Row(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            keys.forEach { kind ->
                KeyCapButton(
                    kind = kind,
                    onClick = { onAction(kind.action) },
                    modifier = Modifier.weight(1f),
                    enabled = enabled,
                    minHeight = 60.dp,
                )
            }
        }
    } else {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            keys.forEach { kind ->
                KeyCapButton(
                    kind = kind,
                    onClick = { onAction(kind.action) },
                    modifier = Modifier.width(ROW_KEY_WIDTH),
                    enabled = enabled,
                    minHeight = 60.dp,
                )
            }
        }
    }
}

/**
 * 可嵌入的「按键」区（Material3 卡片）：标题 + 常用键一行；点「所有按键」展开为完整网格（[AllKeysPanel]），
 * 再点「收起」回到常用键。展开状态用 `rememberSaveable` 保存，旋转 / 分屏不丢。
 *
 * 最省事的接入方式（传 [onAction]，或直接用带 `onKey` / `onText` 的重载）：
 * ```kotlin
 * KeysSection(
 *     onAction = { action -> action.dispatch(onKey = vm::sendKey, onText = { vm.sendPrompt(it) }) },
 *     initiallyExpanded = true,
 * )
 * ```
 *
 * @param modifier 作用于整张卡片。
 * @param enabled 传 false 整体禁用（例如未连接 Mac 时）。
 * @param title 卡片标题，默认「按键」。
 * @param initiallyExpanded 初始是否展开全部按键（默认 false，只显示常用键；按键页可直接传 true）。
 */
@Composable
fun KeysSection(
    onAction: (KeyAction) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    title: String = "按键",
    initiallyExpanded: Boolean = false,
) {
    var expanded by rememberSaveable { mutableStateOf(initiallyExpanded) }
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.semantics { heading() },
                )
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = { expanded = !expanded },
                    contentPadding = PaddingValues(horizontal = 10.dp),
                ) {
                    Text(if (expanded) "收起" else "所有按键")
                }
            }
            Spacer(Modifier.height(4.dp))
            if (expanded) {
                AllKeysPanel(
                    onAction = onAction,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = enabled,
                )
            } else {
                QuickKeysBar(
                    onAction = onAction,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = enabled,
                )
            }
            if (!enabled) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "连接 Mac 后才能发送按键。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * [KeysSection] 的便捷重载：直接传 `/api/key` 与 `/api/prompt` 两个回调。
 */
@Composable
fun KeysSection(
    onKey: (String) -> Unit,
    onText: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    title: String = "按键",
    initiallyExpanded: Boolean = false,
) {
    KeysSection(
        onAction = { action -> action.dispatch(onKey = onKey, onText = onText) },
        modifier = modifier,
        enabled = enabled,
        title = title,
        initiallyExpanded = initiallyExpanded,
    )
}

/** 网格的一行行按键：[keys] 按 [columns] 分块，每块一行，最后一行的空位用等宽 Spacer 补齐。 */
@Composable
private fun KeyGridRows(
    keys: List<KeyKind>,
    columns: Int,
    enabled: Boolean,
    onAction: (KeyAction) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        keys.chunked(columns).forEach { rowKeys ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rowKeys.forEach { kind ->
                    KeyCapButton(
                        kind = kind,
                        onClick = { onAction(kind.action) },
                        modifier = Modifier.weight(1f),
                        enabled = enabled,
                    )
                }
                repeat(columns - rowKeys.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * 单个键帽：上面大符号（[KeyKind.symbol]），下面小字说明（[KeyKind.caption]），
 * 白底 + 细描边、圆角 12dp、最小高度 56dp（满足 48dp 触控目标）。
 */
@Composable
internal fun KeyCapButton(
    kind: KeyKind,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    minHeight: Dp = 56.dp,
) {
    val alpha = if (enabled) 1f else 0.38f
    val baseModifier = modifier
        .heightIn(min = minHeight)
        .semantics {
            contentDescription = kind.accessibilityLabel
            if (kind == KeyKind.BACKSPACE || kind == KeyKind.DELETE) {
                onClick(label = if (kind == KeyKind.DELETE) "向后删除一个字符" else "删除一个字符") {
                    if (enabled) {
                        onClick()
                        true
                    } else {
                        false
                    }
                }
            }
        }
    if (kind == KeyKind.BACKSPACE || kind == KeyKind.DELETE) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = baseModifier.repeatableKeyPress(enabled = enabled, onPress = onClick),
        ) {
            KeyCapContent(kind = kind, alpha = alpha)
        }
    } else {
        Surface(
            onClick = onClick,
            enabled = enabled,
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = baseModifier,
        ) {
            KeyCapContent(kind = kind, alpha = alpha)
        }
    }
}

@Composable
private fun KeyCapContent(kind: KeyKind, alpha: Float) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = kind.symbol,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha),
            maxLines = 1,
            overflow = TextOverflow.Clip,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = kind.caption,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
