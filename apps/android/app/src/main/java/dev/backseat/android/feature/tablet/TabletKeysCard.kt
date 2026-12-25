package dev.backseat.android.feature.tablet

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import dev.backseat.android.audio.FeedbackCue
import dev.backseat.android.audio.rememberBackseatFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import dev.backseat.android.feature.home.CompactKeyCap
import dev.backseat.android.feature.keys.KeyKind
import dev.backseat.android.feature.keys.dispatch
import dev.backseat.android.ui.theme.backseatColors
/** 完整 23 键浮层排布（按功能分组 4 行，零重复、零遗漏）。 */
internal val TABLET_FULL_23_ROWS: List<List<KeyKind>> = listOf(
    listOf(KeyKind.COMMA, KeyKind.PERIOD, KeyKind.SPACE, KeyKind.SHIFT_ENTER, KeyKind.ENTER, KeyKind.CMD_ENTER),
    listOf(KeyKind.BACKSPACE, KeyKind.DELETE, KeyKind.LEFT, KeyKind.UP, KeyKind.DOWN, KeyKind.RIGHT),
    listOf(KeyKind.ESC, KeyKind.TAB, KeyKind.SHIFT_TAB, KeyKind.CMD_A, KeyKind.CMD_C, KeyKind.CMD_V, KeyKind.CTRL_C),
    listOf(KeyKind.ONE, KeyKind.TWO, KeyKind.THREE, KeyKind.FOUR),
)

private enum class MorePopoverMode {
    NONE,
    EXTRA_10,
    FULL_23,
}

/**
 * 计算右对齐向左展开、优先置于锚点上方的浮层左上角坐标（纯函数便于单测）：
 * - 水平方向令 popup.right == anchor.right（紧贴中缝向左展开，绝不跨入右侧栏）；
 * - 垂直方向优先放在锚点上方，空间不足时回落到下方；
 * - 始终保留 [screenMarginPx] 屏幕边距。
 */
internal fun computeRightAlignedPopupOrigin(
    anchorBounds: IntRect,
    windowSize: IntSize,
    popupSize: IntSize,
    verticalGapPx: Int,
    screenMarginPx: Int,
): IntOffset {
    val desiredX = anchorBounds.right - popupSize.width
    val maxX = (windowSize.width - popupSize.width - screenMarginPx).coerceAtLeast(screenMarginPx)
    val x = desiredX.coerceIn(screenMarginPx, maxX)
    val aboveY = anchorBounds.top - popupSize.height - verticalGapPx
    val belowY = anchorBounds.bottom + verticalGapPx
    val maxY = (windowSize.height - popupSize.height - screenMarginPx).coerceAtLeast(screenMarginPx)
    val y = if (aboveY >= screenMarginPx) aboveY else belowY.coerceIn(screenMarginPx, maxY)
    return IntOffset(x, y)
}

private val TABLET_LEFT_ROW_1 = listOf(
    KeyKind.COMMA, KeyKind.CMD_ENTER, KeyKind.DELETE, KeyKind.BACKSPACE,
)

private val TABLET_LEFT_ROW_2 = listOf(
    KeyKind.ESC, KeyKind.TAB, KeyKind.SPACE, KeyKind.ENTER,
)

private val TABLET_ARROW_ROW_2 = listOf(
    KeyKind.LEFT, KeyKind.DOWN, KeyKind.RIGHT,
)

/** 其余 10 键（与主卡 13 键合计覆盖 KeyCatalog 全部 23 键，零重复、零遗漏）。 */
private val TABLET_MORE_ROW_1 = listOf(
    KeyKind.CMD_A, KeyKind.CMD_C, KeyKind.CMD_V, KeyKind.CTRL_C, KeyKind.SHIFT_TAB,
)

private val TABLET_MORE_ROW_2 = listOf(
    KeyKind.PERIOD, KeyKind.ONE, KeyKind.TWO, KeyKind.THREE, KeyKind.FOUR,
)

/**
 * 平板端策略 2 按键卡：
 * - 左栏 4×2 常驻 8 个高频键（逗号 / ⌘⏎ / 换行 / 退格连发；Esc / Tab / 空格 / ↩）；
 * - 中间细竖线；
 * - 右栏 3×2 标准倒 T 方向键 + 「更多」按钮（点击浮出其余 10 键，长按打开完整 22 键表）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TabletKeysCard(
    enabled: Boolean,
    onKey: (String) -> Unit,
    onText: (String) -> Unit,
    modifier: Modifier = Modifier,
    onInterceptKey: ((KeyKind) -> Boolean)? = null,
) {
    val dispatchKey: (KeyKind) -> Unit = { kind ->
        if (onInterceptKey?.invoke(kind) != true) {
            kind.action.dispatch(onKey = onKey, onText = onText)
        }
    }
    var popoverMode by rememberSaveable { mutableStateOf(MorePopoverMode.NONE) }
    val showMore = popoverMode != MorePopoverMode.NONE
    val density = LocalDensity.current
    val popupPositionProvider = remember(density) {
        val verticalGapPx = with(density) { 8.dp.roundToPx() }
        val screenMarginPx = with(density) { 10.dp.roundToPx() }
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize,
            ): IntOffset = computeRightAlignedPopupOrigin(
                anchorBounds = anchorBounds,
                windowSize = windowSize,
                popupSize = popupContentSize,
                verticalGapPx = verticalGapPx,
                screenMarginPx = screenMarginPx,
            )
        }
    }
    val colors = MaterialTheme.backseatColors
    val feedback = rememberBackseatFeedback()
    val shape = RoundedCornerShape(18.dp)

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = colors.card,
        contentColor = colors.text,
        border = BorderStroke(1.dp, colors.line.copy(alpha = 0.55f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 左侧 4×2 高频键
                Column(
                    modifier = Modifier.weight(1.42f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    TabletKeyRow(
                        keys = TABLET_LEFT_ROW_1,
                        enabled = enabled,
                        onPress = { kind ->
                            feedback.performForKey(kind)
                            dispatchKey(kind)
                        },
                    )
                    TabletKeyRow(
                        keys = TABLET_LEFT_ROW_2,
                        enabled = enabled,
                        onPress = { kind ->
                            feedback.performForKey(kind)
                            dispatchKey(kind)
                        },
                    )
                }

                // 中间细分隔线
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .fillMaxHeight()
                        .padding(vertical = 2.dp)
                        .background(colors.line),
                )

                // 右侧倒 T 方向键 + 「更多」
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        CompactKeyCap(
                            kind = KeyKind.SHIFT_ENTER,
                            enabled = enabled,
                            onClick = {
                                feedback.performForKey(KeyKind.SHIFT_ENTER)
                                dispatchKey(KeyKind.SHIFT_ENTER)
                            },
                            modifier = Modifier.weight(1f),
                            height = 42.dp,
                        )
                        CompactKeyCap(
                            kind = KeyKind.UP,
                            enabled = enabled,
                            onClick = {
                                feedback.performForKey(KeyKind.UP)
                                dispatchKey(KeyKind.UP)
                            },
                            modifier = Modifier.weight(1f),
                            height = 42.dp,
                        )
                        Box(modifier = Modifier.weight(1f)) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(42.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(
                                        if (showMore) colors.accentFill else colors.accent.copy(alpha = 0.14f),
                                    )
                                    .border(
                                        1.dp,
                                        if (showMore) colors.accentFill else colors.accent.copy(alpha = 0.42f),
                                        RoundedCornerShape(12.dp),
                                    )
                                    .combinedClickable(
                                        enabled = enabled,
                                        role = Role.Button,
                                        onClickLabel = "展开其余 10 键",
                                        onLongClickLabel = "打开完整 23 键表",
                                        onClick = {
                                            feedback.perform(FeedbackCue.KEY_TAP)
                                            popoverMode = if (popoverMode == MorePopoverMode.NONE) {
                                                MorePopoverMode.EXTRA_10
                                            } else {
                                                MorePopoverMode.NONE
                                            }
                                        },
                                        onLongClick = {
                                            feedback.perform(FeedbackCue.KEY_TAP)
                                            popoverMode = MorePopoverMode.FULL_23
                                        },
                                    )
                                    .semantics {
                                        contentDescription = "更多按键"
                                        stateDescription = if (showMore) "已展开" else "已收起"
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "更多",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = when {
                                        !enabled -> colors.text3
                                        showMore -> Color.White
                                        else -> colors.accent
                                    },
                                    maxLines = 1,
                                )
                            }

                            if (popoverMode != MorePopoverMode.NONE) {
                                Popup(
                                    popupPositionProvider = popupPositionProvider,
                                    onDismissRequest = { popoverMode = MorePopoverMode.NONE },
                                    properties = PopupProperties(focusable = true),
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(20.dp),
                                        color = colors.card,
                                        contentColor = colors.text,
                                        border = BorderStroke(1.dp, colors.line),
                                        shadowElevation = 10.dp,
                                    ) {
                                        if (popoverMode == MorePopoverMode.EXTRA_10) {
                                            TabletMoreKeysPopover(
                                                enabled = enabled,
                                                onPress = { kind ->
                                                    feedback.performForKey(kind)
                                                    dispatchKey(kind)
                                                },
                                                onOpenFullPopover = {
                                                    feedback.perform(FeedbackCue.KEY_TAP)
                                                    popoverMode = MorePopoverMode.FULL_23
                                                },
                                            )
                                        } else {
                                            TabletFullKeysPopover(
                                                enabled = enabled,
                                                onPress = { kind ->
                                                    feedback.performForKey(kind)
                                                    dispatchKey(kind)
                                                },
                                                onShowExtra10 = {
                                                    feedback.perform(FeedbackCue.KEY_TAP)
                                                    popoverMode = MorePopoverMode.EXTRA_10
                                                },
                                                onDismiss = {
                                                    popoverMode = MorePopoverMode.NONE
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    TabletKeyRow(
                        keys = TABLET_ARROW_ROW_2,
                        enabled = enabled,
                        onPress = { kind ->
                            feedback.performForKey(kind)
                            dispatchKey(kind)
                        },
                    )
                }
            }

            if (!enabled) {
                Text(
                    text = "连接 Mac 后才能发送按键。",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.text3,
                    modifier = Modifier.padding(start = 2.dp),
                )
            }
        }
    }

}

@Composable
private fun TabletKeyRow(
    keys: List<KeyKind>,
    enabled: Boolean,
    onPress: (KeyKind) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        keys.forEach { kind ->
            CompactKeyCap(
                kind = kind,
                enabled = enabled,
                onClick = { onPress(kind) },
                modifier = Modifier.weight(1f),
                height = 42.dp,
            )
        }
    }
}

@Composable
private fun TabletMoreKeysPopover(
    enabled: Boolean,
    onPress: (KeyKind) -> Unit,
    onOpenFullPopover: () -> Unit,
) {
    val colors = MaterialTheme.backseatColors
    val gap = 6.dp
    Column(
        modifier = Modifier
            .width(312.dp)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(gap),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "其余 10 键",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.text2,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "完整 23 键 ›",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.accent,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(role = Role.Button, onClick = onOpenFullPopover)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        TabletKeyRow(keys = TABLET_MORE_ROW_1, enabled = enabled, onPress = onPress)
        TabletKeyRow(keys = TABLET_MORE_ROW_2, enabled = enabled, onPress = onPress)
    }
}

@Composable
private fun TabletFullKeysPopover(
    enabled: Boolean,
    onPress: (KeyKind) -> Unit,
    onShowExtra10: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.backseatColors
    Column(
        modifier = Modifier
            .width(420.dp)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "完整 23 键",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.text,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "仅看 10 键",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.text2,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(role = Role.Button, onClick = onShowExtra10)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
            Text(
                text = "收起",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.accent,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(role = Role.Button, onClick = onDismiss)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        TABLET_FULL_23_ROWS.forEach { rowKeys ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                rowKeys.forEach { kind ->
                    CompactKeyCap(
                        kind = kind,
                        enabled = enabled,
                        onClick = { onPress(kind) },
                        modifier = Modifier.weight(1f),
                        height = 40.dp,
                    )
                }
            }
        }
    }
}
