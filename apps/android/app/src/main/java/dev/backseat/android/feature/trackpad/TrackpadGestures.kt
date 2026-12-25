package dev.backseat.android.feature.trackpad

import android.os.SystemClock
import android.util.Log
import dev.backseat.android.BuildConfig
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.unit.dp
import dev.backseat.android.data.AppSettingsState
import dev.backseat.android.data.InputSocketProtocol
import dev.backseat.android.data.SwipeDirection
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** 触控板调试日志（仅 debug 构建）：`adb logcat -s BackseatTrackpad` 可查看。 */
internal const val TRACKPAD_LOG_TAG = "BackseatTrackpad"

internal fun trackpadLog(message: String) {
    if (BuildConfig.DEBUG) Log.d(TRACKPAD_LOG_TAG, message)
}

/** 双指捏合 → 缩放的增益（与 iOS 端一致）：两指距离增大 1px，zoom 量约 1.2。 */
internal const val ZOOM_GAIN = 1.2f

/** 轻点后多久内再次轻点算双击（任务要求 <350ms）。 */
internal const val DOUBLE_TAP_WINDOW_MS = 350L

/** 一次轻点从按下到抬起的最大时长，超过不算点击。 */
internal const val TAP_MAX_DURATION_MS = 350L

/** 单指按住多久（不发生移动）进入拖拽（iOS 端为 0.45 秒，与系统长按时长接近）。 */
internal const val LONG_PRESS_DRAG_MS = 450L

/**
 * 松手惯性：取手指速度的 30%（与 iOS 端一致），再乘滚动灵敏度换向。
 * Mac 端收到 fling 后用约 90ms 时间常数平滑减速。
 */
internal const val FLING_VELOCITY_FACTOR = 0.3f

/** 松手前多久内还有移动才算“还在动”，停住再抬手不产生惯性。 */
internal const val FLING_LIVE_WINDOW_MS = 80L

/** 三/四指轻扫的触发距离（指心累计位移，单位 dp）：超过它才触发一次动作。 */
internal const val MULTI_FINGER_SWIPE_THRESHOLD_DP = 40f

/**
 * 捏合 / 滚动判定系数：两指「净间距变化」必须明显大于整体平移才算捏合。
 * 用净间距（相对两指刚落下时）而不是逐帧 abs(dd) 累加，避免两指异步移动/采样抖动
 * 把正常的两指滚动误判成捏合；再要求连续两帧成立，真实捏合才触发。
 * 门槛 1.65：用户试过 2.0 / 1.8 / 1.7 / 1.6 后选定的折中值。
 */
private const val PINCH_DOMINANCE = 1.65f

/** Mac 的 `click.state` 取值上限（服务端会 clamp 到 1..3）。 */
private const val MAX_CLICK_STATE = 3

/** 触觉反馈的语义事件；是否真正触发由 `AppSettingsState.hapticEnabled` 实时决定。 */
internal enum class TrackpadHaptic { TOUCH_DOWN, TAP, LONG_PRESS, CANCEL, ACTION }

/**
 * 左键连击计数：单击 state=1；350ms 内的第二下 state=2（Mac 视为双击的第二下），
 * 第三下 state=3（三击）。第一下立即发 state=1，第二下直接发 state=2，不会发两次 state=1。
 * 只在主线程使用。
 */
internal class TapTracker(
    private val windowMs: Long = DOUBLE_TAP_WINDOW_MS,
) {
    private var lastTapAt: Long = -1L
    private var lastState: Int = 0

    fun next(now: Long): Int {
        val elapsed = now - lastTapAt
        lastState = if (lastState > 0 && elapsed in 0 until windowMs) {
            (lastState + 1).coerceAtMost(MAX_CLICK_STATE)
        } else {
            1
        }
        lastTapAt = now
        return lastState
    }

    fun reset() {
        lastTapAt = -1L
        lastState = 0
    }
}

/** 本次两指手势已经判定出的模式；判定后直到所有手指抬起都不再改变。 */
private enum class TwoFingerMode { UNDECIDED, SCROLL, PINCH }

/**
 * 触控板手势识别（Jetpack Compose pointerInput）。所有输入都经 [TrackpadInputSender] 发送：
 * WebSocket 可用时走低延迟常连接，断开时基础动作回退 HTTP；仅 WS 支持的动作会禁用。
 *
 * - 单指拖动：超过 touchSlop 后按设置里的 `mouseSensitivity` 发送 mouse（浏览器/桌面端即移动指针）；
 * - 单指轻点：click 左键（连点由 [taps] 决定 state=1/2/3）；
 * - 单指按住不动 [LONG_PRESS_DRAG_MS]：发送 down，之后移动同样按 `mouseSensitivity` 发送 mouse，抬起发送 up；
 *   仅 WebSocket 可用时生效，断开时不发送 down（UI 已明示禁用）；拖拽中途断线会立刻结束拖拽，
 *   重连后由 [TrackpadInputSender] 自动补发 up，避免 Mac 左键卡住；
 * - 两指轻点：click 右键 state=1；
 * - 两指拖动：先判定是滚动还是捏合（看间距变化 vs 整体平移，超过 touchSlop 才判定，整次手势不变）：
 *   * 滚动：发送 scroll，发送值 = -手指位移 × 设置里的 `scrollSensitivity`（自然滚动：与 iOS 端一致）；
 *     松手时若还在移动，发 fling 惯性（-速度 × 0.3 × `scrollSensitivity`）；停住再松手发 0,0 结束 Mac 侧滚动手势；
 *   * 捏合：发送 zoom（两指张开 dd>0 = 放大，dd × [ZOOM_GAIN]），仅 WebSocket 可用；断开时判定为滚动。
 * - 三/四指轻扫：按设置里的 `threeFingerAction` / `fourFingerAction` 在超过 [MULTI_FINGER_SWIPE_THRESHOLD_DP]
 *   时触发一次 [MultiFingerCommand]（`app:` 走 WebSocket 的 open，其余为按键）；动作是 OFF 或该方向没有映射时
 *   完全不发送但消费事件。三/四指必须从手势开始就没有产生过单指/双指动作，五指及以上忽略；
 * - 一次手势从第一根手指按下开始，到所有手指抬起结束；中途增减手指不会让指针跳变：
 *   单指阶段一旦出现过第二根手指，本次手势剩余的最后一根手指也不再移动指针；
 * - 进入拖拽后，其它手指不参与手势；拖拽手指抬起即结束拖拽（与 iOS 一致）。
 *
 * 灵敏度与触觉开关每帧从 [settings] 读取（Compose 侧用 rememberUpdatedState 提供最新快照），
 * 因此设置变化立即生效，且不会因为设置变化而重启进行中的手势。
 *
 * 事件在每个 pointer event 上消费，避免父容器（例如滚动列表）抢走手势。
 */
internal suspend fun PointerInputScope.detectTrackpadGestures(
    sender: TrackpadInputSender,
    taps: TapTracker,
    settings: () -> AppSettingsState = { AppSettingsState() },
    onHaptic: (TrackpadHaptic) -> Unit = {},
) {
    awaitEachGesture {
        var event = awaitPointerEvent(PointerEventPass.Main)
        while (event.changes.none { it.changedToDown() }) {
            event = awaitPointerEvent(PointerEventPass.Main)
        }

        // 触觉反馈开关实时读取；关闭后落指/点击/拖拽/轻扫都不再震动。
        val feedback: (TrackpadHaptic) -> Unit = { kind ->
            if (settings().hapticEnabled) onHaptic(kind)
        }
        feedback(TrackpadHaptic.TOUCH_DOWN)

        val touchSlop = viewConfiguration.touchSlop
        val multiSwipeThreshold = MULTI_FINGER_SWIPE_THRESHOLD_DP.dp.toPx()
        val downTime = event.changes.firstOrNull { it.changedToDown() }?.uptimeMillis ?: 0L
        var endTime = downTime
        var peakPointers = 0
        var prevPressed = 0
        var travel = 0f
        var moving = false
        var pending = Offset.Zero

        var twoMode = TwoFingerMode.UNDECIDED
        var pinchAccum = 0f
        var panAccum = 0f
        var lastDistance = -1f
        var twoStartDistance = -1f
        var twoStartCentroid = Offset.Zero
        var pinchEvidence = 0
        var velocity = Offset.Zero
        var lastMoveTime = downTime
        var scrollSent = false
        var zoomSent = false
        var scrollFrames = 0

        // 三/四指轻扫：从首次出现 3 指起累计指心位移，整次手势最多触发一次。
        var multiTravel = Offset.Zero
        var multiSwiped = false

        // 长按拖拽状态。
        var holdPending = true
        var dragDown = false
        var dragCanceled = false
        var dragPointerId: PointerId? = null
        var solePointerId: PointerId? = null

        /** 到达长按时间：只有 WS 可用时才真正按下；否则本次按住不再重试。 */
        val beginDrag = {
            val pointerId = solePointerId
            if (sender.socketReady && pointerId != null) {
                pending = Offset.Zero
                dragDown = true
                dragCanceled = false
                dragPointerId = pointerId
                taps.reset()
                sender.mouseDown()
                feedback(TrackpadHaptic.LONG_PRESS)
            }
        }

        try {
            while (true) {
                endTime = event.changes.maxOfOrNull { it.uptimeMillis } ?: endTime
                // 鼠标悬停 / 滚轮等非触摸事件不参与手势，也不能让当前手势误以为手指已全部抬起。
                val isTouchEvent = event.changes.any { it.pressed || it.previousPressed }
                if (!isTouchEvent) {
                    event = awaitPointerEvent(PointerEventPass.Main)
                    continue
                }

                val pressed = event.changes.count { it.pressed }
                val now = event.changes.maxOfOrNull { it.uptimeMillis } ?: endTime
                if (pressed != prevPressed) {
                    trackpadLog("gesture pointers=$pressed peak=$peakPointers mode=$twoMode scrollSent=$scrollSent dragDown=$dragDown t=$now")
                }

                if (pressed > 0) {
                    peakPointers = max(peakPointers, pressed)
                    val delta = centroidDelta(event.changes)
                    // 灵敏度跟随 AppSettings 实时变化（默认 1.5 / 1.6 由 AppSettingsState 提供）。
                    val mouseGain = settings().mouseSensitivity
                    val scrollGain = settings().scrollSensitivity

                    if (dragDown) {
                        // 拖拽中：只用按下时那根手指的位移；其它手指不参与，也不会触发滚动/缩放/右键。
                        val dragChange = event.changes.firstOrNull { it.id == dragPointerId }
                        when {
                            dragChange == null || !dragChange.pressed -> {
                                // 拖拽手指抬起（或丢失）：松手，本次手势不再响应其它手指。
                                sender.mouseUp()
                                dragDown = false
                                dragCanceled = true
                                taps.reset()
                            }
                            !sender.socketReady -> {
                                // 拖拽中途 WS 断开：立刻结束拖拽；重连后 sender 会自动补发 up。
                                sender.mouseUp()
                                dragDown = false
                                dragCanceled = true
                                taps.reset()
                                feedback(TrackpadHaptic.CANCEL)
                            }
                            dragChange.previousPressed -> {
                                val dx = dragChange.position.x - dragChange.previousPosition.x
                                val dy = dragChange.position.y - dragChange.previousPosition.y
                                if (dx != 0f || dy != 0f) {
                                    sender.moveBy(dx * mouseGain, dy * mouseGain)
                                }
                            }
                        }
                    } else if (!dragCanceled) {
                        when {
                            peakPointers >= 3 -> {
                                // 三指及以上：不再产生单指/双指动作。只有整次手势从开始到现在都没有
                                // 触发过单指移动/双指滚动/缩放、峰值恰为 3 或 4 且手指仍全按下时，
                                // 才把指心累计位移当作三/四指轻扫；OFF 或无映射时只消费、不发送。
                                holdPending = false
                                val eligible = peakPointers in 3..4 && pressed == peakPointers &&
                                    !moving && !scrollSent && !zoomSent
                                if (eligible && !multiSwiped) {
                                    multiTravel += delta
                                    if (multiTravel.getDistance() > multiSwipeThreshold) {
                                        multiSwiped = true
                                        val direction = swipeDirection(multiTravel)
                                        val action = if (peakPointers == 3) {
                                            settings().threeFingerAction
                                        } else {
                                            settings().fourFingerAction
                                        }
                                        val command = multiFingerCommand(action, direction)
                                        if (command != null) {
                                            sender.multiFinger(command)
                                            feedback(TrackpadHaptic.ACTION)
                                        }
                                    }
                                }
                            }

                            peakPointers == 2 && pressed == 2 -> {
                                holdPending = false
                                val d = twoFingerDistance(event.changes)
                                if (prevPressed != 2) {
                                    // 两指组合刚形成（或换了一根手指）：重新取基准，避免距离跳变。
                                    lastDistance = d
                                    twoStartDistance = d
                                    twoStartCentroid = centroidPosition(event.changes)
                                    pinchAccum = 0f
                                    panAccum = 0f
                                    pinchEvidence = 0
                                }
                                val dd = if (lastDistance >= 0f) d - lastDistance else 0f
                                lastDistance = d
                                // 间距变化与整体平移都计入 travel：捏合/滚动不会在松手时被误判成两指轻点。
                                travel += delta.getDistance() + abs(dd)

                                when (twoMode) {
                                    TwoFingerMode.UNDECIDED -> {
                                        // 用相对两指落下的净位移判定：真实捏合会让净间距持续增大/缩小，
                                        // 两指滚动的异步采样抖动会在一两帧内互相抵消。
                                        pinchAccum = abs(d - twoStartDistance)
                                        panAccum = (centroidPosition(event.changes) - twoStartCentroid).getDistance()
                                        val pinchCandidate = pinchAccum > touchSlop &&
                                            pinchAccum > panAccum * PINCH_DOMINANCE
                                        if (pinchCandidate) pinchEvidence += 1 else pinchEvidence = 0
                                        if (panAccum > touchSlop || (sender.socketReady && pinchCandidate && pinchEvidence >= 2)) {
                                            twoMode = if (
                                                sender.socketReady && pinchCandidate && pinchEvidence >= 2
                                            ) {
                                                TwoFingerMode.PINCH
                                            } else {
                                                // WS 未连接时不进入捏合（缩放被禁用），两指动作只做滚动。
                                                TwoFingerMode.SCROLL
                                            }
                                            trackpadLog(
                                                "twoMode=$twoMode pinch=$pinchAccum pan=$panAccum slop=$touchSlop " +
                                                    "evidence=$pinchEvidence ws=${sender.socketReady} t=$now",
                                            )
                                            velocity = Offset.Zero
                                            lastMoveTime = now
                                        }
                                    }

                                    TwoFingerMode.PINCH -> {
                                        if (sender.socketReady && dd != 0f) {
                                            // 两指张开（dd>0）= 放大。
                                            sender.zoomBy(dd * ZOOM_GAIN)
                                            zoomSent = true
                                        }
                                    }

                                    TwoFingerMode.SCROLL -> {
                                        if (delta != Offset.Zero) {
                                            val dt = (now - lastMoveTime).coerceAtLeast(1L)
                                            scrollFrames += 1
                                            trackpadLog(
                                                "scroll#$scrollFrames t=$now dt=$dt delta=(${delta.x},${delta.y}) " +
                                                    "gain=$scrollGain ws=${sender.socketReady} pressed=$pressed",
                                            )
                                            sender.scrollBy(-delta.x * scrollGain, -delta.y * scrollGain)
                                            scrollSent = true
                                            lastMoveTime = now
                                            // 平滑后的手指速度（px/s），方向与手指位移一致。
                                            val instX = delta.x / dt * 1000f
                                            val instY = delta.y / dt * 1000f
                                            velocity = Offset(
                                                velocity.x * 0.6f + instX * 0.4f,
                                                velocity.y * 0.6f + instY * 0.4f,
                                            )
                                        }
                                    }
                                }
                            }

                            peakPointers == 1 && pressed == 1 -> {
                                solePointerId = event.changes.firstOrNull { it.pressed }?.id
                                travel += delta.getDistance()
                                if (moving) {
                                    if (delta != Offset.Zero) {
                                        sender.moveBy(delta.x * mouseGain, delta.y * mouseGain)
                                    }
                                } else {
                                    pending += delta
                                    // 超过 slop 才发送，轻点时的轻微抖动不会移动 Mac 指针；
                                    // 一旦认定为拖动，把按下以来的位移一并补发；同时取消长按。
                                    if (travel > touchSlop) {
                                        moving = true
                                        holdPending = false
                                        val initial = pending
                                        pending = Offset.Zero
                                        sender.moveBy(initial.x * mouseGain, initial.y * mouseGain)
                                    }
                                }
                            }
                        }
                    }
                }

                // 消费所有变化，防止父容器把这个区域当作滚动/点击。三指及以上也消费但不响应。
                event.changes.forEach { it.consume() }
                if (pressed == 0) break
                prevPressed = pressed

                // 长按判定：只对“单指按住且还没移动”的静止阶段计时。
                if (
                    holdPending && !dragDown && !dragCanceled && !moving &&
                    peakPointers == 1 && pressed == 1
                ) {
                    val remaining = LONG_PRESS_DRAG_MS - (SystemClock.uptimeMillis() - downTime)
                    if (remaining <= 0) {
                        holdPending = false
                        beginDrag()
                    } else {
                        val next = withTimeoutOrNull(remaining) {
                            awaitPointerEvent(PointerEventPass.Main)
                        }
                        if (next == null) {
                            holdPending = false
                            beginDrag()
                            event = awaitPointerEvent(PointerEventPass.Main)
                        } else {
                            event = next
                        }
                        continue
                    }
                }

                event = awaitPointerEvent(PointerEventPass.Main)
            }
        } finally {
            // 手势被取消（离开界面、协程取消）：如果按下过，尽量补 up；正常抬起路径已在上面发送过。
            if (dragDown) {
                dragDown = false
                sender.mouseUp()
            }
        }

        val duration = endTime - downTime
        trackpadLog(
            "gesture end dur=$duration peak=$peakPointers travel=$travel scrollFrames=$scrollFrames " +
                "scrollSent=$scrollSent mode=$twoMode ws=${sender.socketReady} dragCanceled=$dragCanceled",
        )
        val isTap = duration in 0..TAP_MAX_DURATION_MS && travel <= touchSlop &&
            !dragDown && !dragCanceled

        when {
            dragCanceled -> {
                // 拖拽已结束/中断；本次手势不再产生点击。
                taps.reset()
            }

            peakPointers == 2 && twoMode == TwoFingerMode.SCROLL && scrollSent -> {
                taps.reset()
                sender.flushNow()
                if (sender.socketReady) {
                    // 松手时还在动才有惯性；停住再抬手不产生惯性，但仍发一次 0,0 让 Mac 结束滚动手势。
                    val live = SystemClock.uptimeMillis() - lastMoveTime < FLING_LIVE_WINDOW_MS
                    val scrollGain = settings().scrollSensitivity
                    val fling = if (live) {
                        Offset(
                            -velocity.x * (FLING_VELOCITY_FACTOR * scrollGain),
                            -velocity.y * (FLING_VELOCITY_FACTOR * scrollGain),
                        )
                    } else {
                        Offset.Zero
                    }
                    trackpadLog(
                        "scroll release live=$live velocity=(${velocity.x},${velocity.y}) " +
                            "fling=(${clampDelta(fling.x)},${clampDelta(fling.y)}) t=${SystemClock.uptimeMillis()}",
                    )
                    sender.fling(clampDelta(fling.x), clampDelta(fling.y))
                }
            }

            peakPointers == 2 && twoMode == TwoFingerMode.PINCH && zoomSent -> {
                taps.reset()
                sender.flushNow()
            }

            isTap && peakPointers == 1 -> {
                sender.click(right = false, state = taps.next(endTime))
                feedback(TrackpadHaptic.TAP)
            }

            isTap && peakPointers == 2 -> {
                taps.reset()
                sender.click(right = true, state = 1)
                feedback(TrackpadHaptic.TAP)
            }

            else -> {
                // 长按未进入拖拽、移动未超过 slop 后松手、三指及以上、抬指后超过点击时长：不算点击。
                taps.reset()
                sender.flushNow()
            }
        }
    }
}

/** 把累计的指心位移换算成轻扫方向（手指移动方向）；调用前已超过阈值，不会是零向量。 */
internal fun swipeDirection(travel: Offset): SwipeDirection = when {
    abs(travel.x) >= abs(travel.y) ->
        if (travel.x < 0f) SwipeDirection.LEFT else SwipeDirection.RIGHT
    travel.y < 0f -> SwipeDirection.UP
    else -> SwipeDirection.DOWN
}

/** 把惯性位移转成整数并 clamp 到 Mac 端单个 fling 消息的上限（±3000）。 */
private fun clampDelta(value: Float): Int =
    value.roundToInt().coerceIn(-InputSocketProtocol.MAX_DELTA, InputSocketProtocol.MAX_DELTA)

/**
 * 当前仍按下的各指的“平均位移”。
 * 只统计上一帧也按下、这一帧仍按下的手指（新落下的手指位移按 0 计），
 * 因此增加/抬起手指时不会产生质心跳变；事件里没有按下的手指时返回 Zero。
 */
private fun centroidDelta(changes: List<PointerInputChange>): Offset {
    var sum = Offset.Zero
    var pressed = 0
    for (change in changes) {
        if (change.pressed) {
            pressed += 1
            if (change.previousPressed) {
                sum += change.position - change.previousPosition
            }
        }
    }
    if (pressed == 0) return Offset.Zero
    return Offset(sum.x / pressed, sum.y / pressed)
}

/** 当前仍按下的各指的质心位置（px）；用于两指捏合/滚动的净平移判定。 */
private fun centroidPosition(changes: List<PointerInputChange>): Offset {
    var sum = Offset.Zero
    var pressed = 0
    for (change in changes) {
        if (change.pressed) {
            sum += change.position
            pressed += 1
        }
    }
    return if (pressed == 0) Offset.Zero else sum / pressed.toFloat()
}

/** 当前两指间距（px）；不是正好两指按下时返回 0。 */
private fun twoFingerDistance(changes: List<PointerInputChange>): Float {
    var first: PointerInputChange? = null
    var second: PointerInputChange? = null
    for (change in changes) {
        if (!change.pressed) continue
        if (first == null) {
            first = change
        } else if (second == null) {
            second = change
        }
    }
    val a = first ?: return 0f
    val b = second ?: return 0f
    return (a.position - b.position).getDistance()
}
