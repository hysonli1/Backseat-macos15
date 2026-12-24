package dev.backseat.android.ui.responsive

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Backseat 主界面的窗口宽度分档（P5 T5.1）：
 *
 * - [COMPACT]：`< 720dp`，手机竖屏 —— 底部 5 个 tab + 单内容；
 * - [MEDIUM]：`720–999dp`，平板竖屏 / 手机横屏 —— 左侧 tab 栏 + 单内容；
 * - [EXPANDED]：`>= 1000dp`，平板横屏 / 大屏 —— 固定语音左栏 + 右栏次级 tab 双栏。
 */
enum class BackseatLayoutMode {
    COMPACT,
    MEDIUM,
    EXPANDED,
}

/** 宽度断点（dp）；[modeFor] 是纯函数，方便在预览或测试里直接验证边界值。 */
object BackseatBreakpoints {
    const val MEDIUM_MIN_WIDTH_DP: Int = 720
    const val EXPANDED_MIN_WIDTH_DP: Int = 1000

    /** 宽度恰好为 720dp 进入 MEDIUM，恰好为 1000dp 进入 EXPANDED。 */
    fun modeFor(width: Dp): BackseatLayoutMode = when {
        width >= EXPANDED_MIN_WIDTH_DP.dp -> BackseatLayoutMode.EXPANDED
        width >= MEDIUM_MIN_WIDTH_DP.dp -> BackseatLayoutMode.MEDIUM
        else -> BackseatLayoutMode.COMPACT
    }
}

/** EXPANDED 时左栏（固定语音）和右栏（次级 tab 内容）的宽度比例：约 44% / 56%。 */
private const val EXPANDED_TALK_PANE_WEIGHT = 0.44f
private const val EXPANDED_SECONDARY_PANE_WEIGHT = 0.56f

/**
 * Backseat 的自适应主壳：只负责按宽度选择单栏 / 侧栏 / 双栏结构，不关心具体业务状态。
 *
 * - COMPACT：`Column` 底部 [compactBottomBar] + 上方 [singlePane]；
 * - MEDIUM：`Row` 左侧 [sideTabBar] + 右侧 [singlePane]；
 * - EXPANDED：`Row` 左栏固定 [talkPane]（占 44%），右栏上方 [secondaryTabBar]、
 *   下方 [secondaryPane]（占 56%）。左右内容各自填满自己的有界高度并各自滚动，
 *   所以两栏互不抢占滚动 / 手势事件。
 *
 * 宽度分档在应用 [contentPadding] 之前计算：Scaffold 的 topBar / 系统栏 padding 不会
 * 把窗口宽度“吃掉”，1000dp 宽、带侧边导航条的设备仍会正确进入 EXPANDED。
 *
 * [singlePane] 在 COMPACT 与 MEDIUM 两种分档里调用自同一处源码位置（只是父容器里的
 * 底栏 / 侧栏按需出现），这样窗口跨过 720dp 时 Compose 不会把整棵内容树销毁重建，
 * 内部的 `rememberSaveable`、按键展开状态、输入草稿与滚动位置都能保留。
 *
 * 调用方另行用 `SaveableStateHolder` 按 tab 键包住各面板时，切走再切回同一个 tab
 * 可恢复该 tab 的 `rememberSaveable` 状态。语音 / 触控板等
 * 带 `DisposableEffect` 的资源在离开组合时会按既有逻辑正常清理。
 *
 * @param modifier 作用于最外层 `BoxWithConstraints`；通常传 `Modifier.fillMaxSize()`。
 * @param contentPadding 内容内边距（通常传 Scaffold 的 padding）；只缩进内容，不影响宽度分档。
 * @param compactBottomBar COMPACT 底部 5 tab 栏。
 * @param sideTabBar MEDIUM 左侧 5 tab 栏。
 * @param singlePane COMPACT / MEDIUM 的单内容区。
 * @param talkPane EXPANDED 左栏固定语音内容。
 * @param secondaryTabBar EXPANDED 右栏顶部的次级 tab（触控板 / 审批 / 收件箱 / 设置）。
 * @param secondaryPane EXPANDED 右栏当前次级 tab 内容。
 */
@Composable
fun BackseatAdaptiveLayout(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    compactBottomBar: @Composable () -> Unit,
    sideTabBar: @Composable () -> Unit,
    singlePane: @Composable () -> Unit,
    talkPane: @Composable () -> Unit,
    secondaryTabBar: @Composable () -> Unit,
    secondaryPane: @Composable () -> Unit,
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val mode = BackseatBreakpoints.modeFor(maxWidth)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding),
        ) {
            when (mode) {
                BackseatLayoutMode.EXPANDED -> {
                    Row(Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .weight(EXPANDED_TALK_PANE_WEIGHT)
                                .fillMaxHeight(),
                        ) {
                            talkPane()
                        }
                        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Column(
                            modifier = Modifier
                                .weight(EXPANDED_SECONDARY_PANE_WEIGHT)
                                .fillMaxHeight(),
                        ) {
                            secondaryTabBar()
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                            ) {
                                secondaryPane()
                            }
                        }
                    }
                }

                BackseatLayoutMode.COMPACT, BackseatLayoutMode.MEDIUM -> {
                    val compact = mode == BackseatLayoutMode.COMPACT
                    Row(Modifier.fillMaxSize()) {
                        if (!compact) {
                            sideTabBar()
                        }
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                            ) {
                                singlePane()
                            }
                            if (compact) {
                                compactBottomBar()
                            }
                        }
                    }
                }
            }
        }
    }
}
