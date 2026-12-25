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

/**
 * 基于真实宽高与横竖屏的窗口形态分档（平板适配升级版）：
 *
 * - [COMPACT]：手机竖屏 / 5:5 分屏 / 竖向小窗 / 横向矮小窗 —— 单列 `CompactHomeScreen` + 全屏子页；
 * - [TABLET_PORTRAIT]：宽 ≥ 600dp、高 ≥ 560dp（非横屏双栏）—— 平板竖屏单页工作台 + 抽屉浮窗；
 * - [TABLET_LANDSCAPE]：宽 ≥ 840dp、高 ≥ 520dp 且宽 > 高 —— 平板横屏双栏工作台 + 交接顶点 ⇄ + 右侧抽屉浮窗。
 */
enum class BackseatWindowClass {
    COMPACT,
    TABLET_PORTRAIT,
    TABLET_LANDSCAPE,
}

/** 宽度与窗口形态断点（dp）；全部为纯函数，方便在单测里直接验证边界值。 */
object BackseatBreakpoints {
    const val MEDIUM_MIN_WIDTH_DP: Int = 720
    const val EXPANDED_MIN_WIDTH_DP: Int = 1000
    const val TABLET_MIN_WIDTH_DP: Int = 600
    const val TABLET_LANDSCAPE_MIN_WIDTH_DP: Int = 840
    const val TABLET_LANDSCAPE_MIN_HEIGHT_DP: Int = 520
    const val SHORT_WINDOW_MAX_HEIGHT_DP: Int = 560

    /** 宽度恰好为 720dp 进入 MEDIUM，恰好为 1000dp 进入 EXPANDED。 */
    fun modeFor(width: Dp): BackseatLayoutMode = when {
        width >= EXPANDED_MIN_WIDTH_DP.dp -> BackseatLayoutMode.EXPANDED
        width >= MEDIUM_MIN_WIDTH_DP.dp -> BackseatLayoutMode.MEDIUM
        else -> BackseatLayoutMode.COMPACT
    }

    /** 结合宽、高与横竖屏判断当前窗口形态。 */
    fun windowClassFor(width: Dp, height: Dp): BackseatWindowClass = when {
        width >= TABLET_LANDSCAPE_MIN_WIDTH_DP.dp &&
            height >= TABLET_LANDSCAPE_MIN_HEIGHT_DP.dp &&
            width > height -> BackseatWindowClass.TABLET_LANDSCAPE
        width >= TABLET_MIN_WIDTH_DP.dp &&
            height >= SHORT_WINDOW_MAX_HEIGHT_DP.dp -> BackseatWindowClass.TABLET_PORTRAIT
        else -> BackseatWindowClass.COMPACT
    }

    /** 是否为矮窗口（如横向悬浮小窗）：需要让中间内容区可滚动、说话条仍吸底。 */
    fun isShortWindow(height: Dp): Boolean = height < SHORT_WINDOW_MAX_HEIGHT_DP.dp

    /** 极致语音模式是否启用左右双栏：仅横屏大屏启用，避免平板竖屏误入双栏。 */
    fun isVoiceModeDualPane(width: Dp, height: Dp): Boolean =
        width >= TABLET_LANDSCAPE_MIN_WIDTH_DP.dp &&
            height >= TABLET_LANDSCAPE_MIN_HEIGHT_DP.dp &&
            width > height

    /** 是否锁定竖屏：仅手机（硬件短边 < 600dp）锁竖屏，平板与展开态折叠屏保持自由旋转。 */
    fun shouldLockPhonePortrait(smallestScreenWidthDp: Int): Boolean =
        smallestScreenWidthDp in 1 until TABLET_MIN_WIDTH_DP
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
