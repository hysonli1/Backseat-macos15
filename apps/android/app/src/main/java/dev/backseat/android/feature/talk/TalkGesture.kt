package dev.backseat.android.feature.talk

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 默认上滑取消阈值（和 iOS 端的 150pt 对齐）。 */
val TalkCancelThreshold: Dp = 150.dp

/** 按住说话手势的阶段。 */
enum class TalkGesturePhase {
    /** 没有手指按下。 */
    Idle,

    /** 按住了，正在说话；松手 = 正常结束。 */
    Holding,

    /** 手指上滑超过阈值，处在取消区；松手 = 取消这一轮。滑回阈值以内会回到 [Holding]。 */
    CancelArmed,
}

/**
 * 按住说话手势的可见状态，由 [rememberTalkGestureState] 创建、由 [Modifier.talkGesture] /
 * [detectTalkGesture] 驱动。UI 可以直接读这些字段画取消区/进度（Compose Snapshot State，会自动重组）。
 *
 * 公开属性全部只读；写方法为 internal，只允许手势辅助本身修改。
 */
@Stable
class TalkGestureState internal constructor() {
    /** 手指是否正按在按钮上（手势被系统取消时也会复位为 false）。 */
    var pressed by mutableStateOf(false)
        private set

    /** 是否已进入取消区（向上位移达到阈值）。 */
    var cancelArmed by mutableStateOf(false)
        private set

    /** 相对按下位置的手势位移（单位 px，向上为负；只用于画动效，判定阈值请用 [cancelProgress]）。 */
    var translationY by mutableFloatStateOf(0f)
        private set

    /** 向取消区滑动的进度 0..1；到 1 时 [cancelArmed] 为 true。 */
    var cancelProgress by mutableFloatStateOf(0f)
        private set

    val phase: TalkGesturePhase
        get() = when {
            !pressed -> TalkGesturePhase.Idle
            cancelArmed -> TalkGesturePhase.CancelArmed
            else -> TalkGesturePhase.Holding
        }

    internal fun begin() {
        pressed = true
        cancelArmed = false
        translationY = 0f
        cancelProgress = 0f
    }

    internal fun update(translationY: Float, thresholdPx: Float) {
        this.translationY = translationY
        val progress = if (thresholdPx <= 0f) {
            if (translationY < 0f) 1f else 0f
        } else {
            (-translationY / thresholdPx).coerceIn(0f, 1f)
        }
        cancelProgress = progress
        cancelArmed = if (thresholdPx <= 0f) translationY < 0f else -translationY >= thresholdPx
    }

    internal fun reset() {
        pressed = false
        cancelArmed = false
        translationY = 0f
        cancelProgress = 0f
    }
}

/** 记住一个 [TalkGestureState]。用在持有手势的 Composable 里。 */
@Composable
fun rememberTalkGestureState(): TalkGestureState = remember { TalkGestureState() }

/**
 * 按住说话手势的底层实现，可直接在现有 `pointerInput` 里调用：
 *
 * ```kotlin
 * val state = rememberTalkGestureState()
 * Box(
 *     Modifier.pointerInput(state) {
 *         detectTalkGesture(
 *             state = state,
 *             cancelThresholdPx = 150.dp.toPx(),   // 在 PointerInputScope（Density）里可直接 toPx()
 *             onStart = { vm.startTalk() },
 *             onEnd = { cancelled -> if (cancelled) cancelTalk() else vm.stopTalk() },
 *         )
 *     }
 * )
 * ```
 *
 * 行为：
 * - 第一根手指按下 → 状态进入 Holding，调用 [onStart]（每个手势只调用一次）；
 * - 按住移动：实时更新 [TalkGestureState.translationY] / [cancelProgress] / [cancelArmed]，
 *   越过阈值/滑回阈值内时调用 [onCancelArmedChanged]；
 * - 抬手：若松手瞬间在取消区 → `onEnd(cancelled = true)`，否则 `onEnd(cancelled = false)`；
 * - 多指：只跟踪第一根按下的手指，其他手指不参与；
 * - 位移事件会被 consume，所以放在外层 `verticalScroll` 里上滑不会被当成列表滚动；
 * - 手势被系统取消、或 Composable 离开组合导致 pointerInput 协程被取消：按“取消”收尾
 *   （`onEnd(cancelled = true)`），保证麦克风不会停在录音状态；[onEnd] 每个手势恰好调用一次。
 *
 * 注意：现有 `BackseatViewModel` 只有 `startTalk()` / `stopTalk()`，没有取消入口。接线时
 * 请为 `cancelled = true` 准备真正的取消动作（例如新增 `cancelTalk()`：`voice?.abort()` 并调用
 * `/api/mic/end cancel=true`，或复用 `VoiceSession.cancelRound()`）。如果暂时复用 `stopTalk()`，
 * 上滑后这一轮仍会发到 Mac，只是 UI 显示取消了。
 */
suspend fun PointerInputScope.detectTalkGesture(
    state: TalkGestureState,
    cancelThresholdPx: Float,
    onStart: () -> Unit,
    onEnd: (cancelled: Boolean) -> Unit,
    onCancelArmedChanged: (Boolean) -> Unit = {},
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val pointerId = down.id
        var armed = false
        var started = false
        var ended = false

        fun finish(cancelled: Boolean) {
            if (ended) return
            ended = true
            state.reset()
            if (started) onEnd(cancelled)
        }

        state.begin()
        try {
            started = true
            onStart()
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == pointerId }
                if (change == null) {
                    // 跟踪的手指无声消失（指针被移除/系统取消）：按取消收尾最安全。
                    finish(true)
                    break
                }
                if (!change.pressed) {
                    finish(armed)
                    break
                }
                state.update(
                    translationY = change.position.y - down.position.y,
                    thresholdPx = cancelThresholdPx,
                )
                val nowArmed = state.cancelArmed
                if (nowArmed != armed) {
                    armed = nowArmed
                    onCancelArmedChanged(armed)
                }
                if (change.position != change.previousPosition) {
                    // 消费位移，避免父级 verticalScroll 把上滑取消抢成滚动。
                    change.consume()
                }
            }
        } finally {
            // 协程被取消（Composable 离开组合等）时也一定通知调用方收尾。
            finish(true)
        }
    }
}

/**
 * 一行注入的按住说话手势 Modifier（内部使用 `pointerInput` + [detectTalkGesture]）。
 *
 * 典型用法（替换 MainActivity 里 TalkTab 现有的 `Modifier.pointerInput(Unit) { awaitEachGesture { ... } }`）：
 *
 * ```kotlin
 * val gesture = rememberTalkGestureState()
 * val talkModifier = Modifier.talkGesture(
 *     state = gesture,
 *     enabled = hasMicPermission,
 *     onStart = vm::startTalk,
 *     onEnd = { cancelled ->
 *         if (cancelled) cancelTalk() else vm.stopTalk()
 *     },
 * )
 * Box(Modifier.fillMaxWidth().height(220.dp).then(talkModifier)) {
 *     Text(if (gesture.cancelArmed) "松开取消" else if (gesture.pressed) "松开结束" else "按住说话")
 * }
 * ```
 *
 * [enabled] 为 false 时不响应手势（例如没有麦克风权限时，由外层改成点击授权）。
 * [onStart] / [onEnd] / [onCancelArmedChanged] 总是调用最新传入的 lambda，不会因为重组而重启手势。
 */
@Composable
fun Modifier.talkGesture(
    state: TalkGestureState,
    onStart: () -> Unit,
    onEnd: (cancelled: Boolean) -> Unit,
    enabled: Boolean = true,
    cancelThreshold: Dp = TalkCancelThreshold,
    onCancelArmedChanged: (Boolean) -> Unit = {},
): Modifier {
    val thresholdPx = with(LocalDensity.current) { cancelThreshold.toPx() }
    val currentOnStart by rememberUpdatedState(onStart)
    val currentOnEnd by rememberUpdatedState(onEnd)
    val currentOnCancelArmedChanged by rememberUpdatedState(onCancelArmedChanged)
    return pointerInput(state, enabled, thresholdPx) {
        if (!enabled) return@pointerInput
        detectTalkGesture(
            state = state,
            cancelThresholdPx = thresholdPx,
            onStart = { currentOnStart() },
            onEnd = { cancelled -> currentOnEnd(cancelled) },
            onCancelArmedChanged = { currentOnCancelArmedChanged(it) },
        )
    }
}

/**
 * 现成的一行状态提示，可以放在说话按钮下面：
 * Idle → “按住说话 · 上滑取消 · 松手结束”，Holding → “松手结束 · 继续上滑可取消”，
 * CancelArmed → 红色“松开手指，取消这一轮”。
 */
@Composable
fun TalkGestureHint(
    state: TalkGestureState,
    modifier: Modifier = Modifier,
) {
    val text = when (state.phase) {
        TalkGesturePhase.Idle -> "按住说话 · 上滑取消 · 松手结束"
        TalkGesturePhase.Holding -> "松手结束 · 继续上滑可取消"
        TalkGesturePhase.CancelArmed -> "松开手指，取消这一轮"
    }
    Text(
        text = text,
        color = if (state.cancelArmed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = if (state.cancelArmed) FontWeight.SemiBold else FontWeight.Normal,
        textAlign = TextAlign.Center,
        modifier = modifier,
    )
}

/**
 * 可运行的演示/参考实现（不需要网络）：按住 → 上滑到阈值以上 → 松手。
 * 用 [TalkGestureHint] 或直接读 [TalkGestureState] 都能画取消态；haptic 在进入取消区时触发一次。
 *
 * 正式接线时把 onStart / onEnd 里的状态文字换成 ViewModel 的 startTalk / stopTalk / cancelTalk 即可。
 */
@Composable
fun TalkGestureDemo(modifier: Modifier = Modifier) {
    val state = rememberTalkGestureState()
    val haptic = LocalHapticFeedback.current
    var status by remember { mutableStateOf("按住下面的区域试试：上滑取消，松手结束") }

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(200.dp)
                .clip(RoundedCornerShape(32.dp))
                .background(
                    when {
                        state.cancelArmed -> MaterialTheme.colorScheme.errorContainer
                        state.pressed -> Color(0xFFF7D58B)
                        else -> MaterialTheme.colorScheme.primaryContainer
                    },
                )
                .talkGesture(
                    state = state,
                    onStart = { status = "开始录音（这里调用 startTalk）" },
                    onEnd = { cancelled ->
                        status = if (cancelled) {
                            "已取消（这里应调用 cancelTalk 丢弃这一轮）"
                        } else {
                            "松手结束（这里调用 stopTalk 发送）"
                        }
                    },
                    onCancelArmedChanged = { armed ->
                        if (armed) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        status = if (armed) "已进入取消区：松手即取消" else "回到按钮区域：松手会正常发送"
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = when (state.phase) {
                        TalkGesturePhase.Idle -> "按住说话"
                        TalkGesturePhase.Holding -> "松开结束"
                        TalkGesturePhase.CancelArmed -> "松开取消"
                    },
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = when (state.phase) {
                        TalkGesturePhase.Idle -> "上滑超过 ${TalkCancelThreshold.value.toInt()}dp 取消"
                        TalkGesturePhase.Holding -> "继续上滑可取消"
                        TalkGesturePhase.CancelArmed -> "手指在上方，滑回来可继续"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = status,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Preview(showBackground = true, widthDp = 360, heightDp = 400)
@Composable
private fun TalkGestureDemoPreview() {
    MaterialTheme {
        TalkGestureDemo(Modifier.padding(20.dp))
    }
}
