package dev.backseat.android.ui.theme

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 判断右滑关闭抽屉是否达到关闭阈值（纯函数便于单测）：
 * - 拖拽距离超过抽屉宽度的 28%（封顶 110dp）；或
 * - 拖拽超过 24dp 且松手向右速度 >= 650dp/s（快速轻甩）。
 */
internal fun shouldDismissSwipeDrawer(
    offsetPx: Float,
    velocityPxPerSec: Float,
    drawerWidthPx: Float,
    density: Float,
): Boolean {
    val d = if (density.isFinite() && density > 0f) density else 1f
    val distanceThreshold = minOf((drawerWidthPx * 0.28f).coerceAtLeast(1f), 110f * d)
    if (offsetPx >= distanceThreshold) return true
    return offsetPx >= 24f * d && velocityPxPerSec >= 650f * d
}

/**
 * 可复用的右侧圆角滑出抽屉容器（供平板主屏抽屉与纯语音模式平板端灵感收件箱共用）：
 * - 支持点外部遮罩关闭、系统返回键返回/关闭；
 * - 支持抽屉内任意位置跟手**向右滑动关闭**：在 `PointerEventPass.Main` 下让子控件（Slider、
 *   输入框选字、纵向滚动列表）优先消费事件，只有未消费的明显右滑（dx > touchSlop && dx > |dy| * 1.35）
 *   才接管抽屉位移，避免误伤滑块与滚动。
 */
@Composable
fun RightSlideDrawerHost(
    visible: Boolean,
    maxDrawerWidth: Dp,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    BackHandler(enabled = visible) {
        (onBack ?: onDismiss)()
    }

    val colors = MaterialTheme.backseatColors
    val density = LocalDensity.current.density
    val scope = rememberCoroutineScope()
    val dragOffsetPx = remember { Animatable(0f) }
    var drawerWidthPx by remember { mutableFloatStateOf(1f) }
    val latestOnDismiss by rememberUpdatedState(onDismiss)

    LaunchedEffect(visible) {
        if (visible) {
            dragOffsetPx.snapTo(0f)
        }
    }

    val progress = (dragOffsetPx.value / drawerWidthPx.coerceAtLeast(1f)).coerceIn(0f, 1f)

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val screenMaxWidth = maxWidth
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(160)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.28f * (1f - progress)))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss,
                    ),
            )
        }

        AnimatedVisibility(
            visible = visible,
            enter = slideInHorizontally(tween(220)) { it / 2 } + fadeIn(tween(180)),
            exit = slideOutHorizontally(tween(180)) { it / 2 } + fadeOut(tween(140)),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .padding(12.dp),
        ) {
            val drawerWidth = minOf(maxDrawerWidth, (screenMaxWidth - 24.dp).coerceAtLeast(280.dp))
            val shape = RoundedCornerShape(22.dp)
            Surface(
                modifier = Modifier
                    .width(drawerWidth)
                    .fillMaxHeight()
                    .onSizeChanged { size ->
                        if (size.width > 0) drawerWidthPx = size.width.toFloat()
                    }
                    .pointerInput(visible, density) {
                        if (!visible) return@pointerInput
                        val touchSlop = viewConfiguration.touchSlop
                        awaitEachGesture {
                            val down = awaitFirstDown(
                                requireUnconsumed = false,
                                pass = PointerEventPass.Main,
                            )
                            var totalDx = 0f
                            var totalDy = 0f
                            var tracking = false
                            var aborted = false
                            val tracker = VelocityTracker()
                            tracker.addPosition(down.uptimeMillis, down.position)

                            while (!aborted) {
                                val event = awaitPointerEvent(PointerEventPass.Main)
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) break
                                // 子控件（如 Slider / 输入框选字 / 纵向滚动）已消费时立刻放弃接管
                                if (!tracking && change.isConsumed) {
                                    aborted = true
                                    break
                                }
                                val step = change.position - change.previousPosition
                                totalDx += step.x
                                totalDy += step.y
                                tracker.addPosition(change.uptimeMillis, change.position)

                                if (!tracking) {
                                    val absDx = abs(totalDx)
                                    val absDy = abs(totalDy)
                                    if (absDy > touchSlop && absDy >= absDx) {
                                        aborted = true
                                        break
                                    }
                                    if (totalDx < -touchSlop) {
                                        aborted = true
                                        break
                                    }
                                    if (totalDx > touchSlop && totalDx > absDy * 1.35f) {
                                        tracking = true
                                        change.consume()
                                        val initial = totalDx.coerceAtLeast(0f)
                                        scope.launch { dragOffsetPx.snapTo(initial) }
                                    }
                                } else {
                                    change.consume()
                                    val nextOffset = totalDx.coerceAtLeast(0f)
                                    scope.launch { dragOffsetPx.snapTo(nextOffset) }
                                }
                            }

                            if (tracking) {
                                val vx = tracker.calculateVelocity().x
                                val curOffset = totalDx.coerceAtLeast(0f)
                                val width = drawerWidthPx.coerceAtLeast(1f)
                                if (shouldDismissSwipeDrawer(curOffset, vx, width, density)) {
                                    scope.launch {
                                        dragOffsetPx.animateTo(width, tween(140))
                                        latestOnDismiss()
                                    }
                                } else {
                                    scope.launch {
                                        dragOffsetPx.animateTo(0f, spring(dampingRatio = 0.85f))
                                    }
                                }
                            }
                        }
                    }
                    .offset { IntOffset(dragOffsetPx.value.roundToInt().coerceAtLeast(0), 0) }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
                shape = shape,
                color = colors.bg,
                contentColor = colors.text,
                shadowElevation = 18.dp,
                border = BorderStroke(1.dp, colors.line.copy(alpha = 0.7f)),
                content = content,
            )
        }
    }
}
