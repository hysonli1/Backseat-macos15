package dev.backseat.android.feature.trackpad

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.PointerInputScope
import kotlin.math.max

/** 单指位移 → 指针位移的灵敏度：手指移动 1px，Mac 指针移动约 1.5px。 */
internal const val MOUSE_GAIN = 1.5f

/** 双指位移 → 滚动的增益（与 iOS 端一致）。 */
internal const val SCROLL_GAIN = 1.6f

/** 轻点后多久内再次轻点算双击（任务要求 <350ms）。 */
internal const val DOUBLE_TAP_WINDOW_MS = 350L

/** 一次轻点从按下到抬起的最大时长，超过不算点击。 */
internal const val TAP_MAX_DURATION_MS = 350L

/** Mac 的 `click.state` 取值上限（服务端会 clamp 到 1..3）。 */
private const val MAX_CLICK_STATE = 3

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

/**
 * 触控板手势识别（Jetpack Compose pointerInput）。
 *
 * - 单指拖动：超过 touchSlop 后按 [MOUSE_GAIN] 发送 `/api/mouse`；
 * - 单指轻点：`/api/click` 左键（连点由 [taps] 决定 state=1/2/3）；
 * - 两指轻点：`/api/click` 右键 state=1；
 * - 两指拖动：超过 touchSlop 后发送 `/api/scroll`；
 *   发送值 = -手指位移 × [SCROLL_GAIN]（自然滚动：手指下滑，页面内容向下，与 iOS 端一致）；
 * - 三指及以上：整个手势忽略；
 * - HTTP v1 没有按下/抬起事件，因此不实现按住拖拽与捏合缩放。
 *
 * 一次手势从第一根手指按下开始，到所有手指抬起结束；中途增减手指不会让指针跳变：
 * 单指阶段一旦出现过第二根手指，本次手势剩余的最后一根手指也不再移动指针。
 * 事件在每个 pointer event 上消费，避免父容器（例如滚动列表）抢走手势。
 */
internal suspend fun PointerInputScope.detectTrackpadGestures(
    sender: TrackpadInputSender,
    taps: TapTracker,
) {
    awaitEachGesture {
        var event = awaitPointerEvent(PointerEventPass.Main)
        while (event.changes.none { it.changedToDown() }) {
            event = awaitPointerEvent(PointerEventPass.Main)
        }

        val touchSlop = viewConfiguration.touchSlop
        val downTime = event.changes.firstOrNull { it.changedToDown() }?.uptimeMillis ?: 0L
        var endTime = downTime
        var peakPointers = 0
        var travel = 0f
        var dragging = false
        var scrolling = false
        var pending = Offset.Zero

        while (true) {
            endTime = event.changes.maxOfOrNull { it.uptimeMillis } ?: endTime
            // 鼠标悬停 / 滚轮等非触摸事件不参与手势，也不能让当前手势误以为手指已全部抬起。
            val isTouchEvent = event.changes.any { it.pressed || it.previousPressed }
            if (isTouchEvent) {
                val pressed = event.changes.count { it.pressed }
                if (pressed > 0) {
                    peakPointers = max(peakPointers, pressed)
                    val delta = centroidDelta(event.changes)
                    if (delta != Offset.Zero) {
                        when {
                            // 单指：移动指针。peakPointers==1 保证多指手势后的最后一根手指不会带动指针。
                            peakPointers == 1 && pressed == 1 -> {
                                travel += delta.getDistance()
                                if (dragging) {
                                    sender.moveBy(delta.x * MOUSE_GAIN, delta.y * MOUSE_GAIN)
                                } else {
                                    pending += delta
                                    // 超过 slop 才发送，轻点时的轻微抖动不会移动 Mac 指针；
                                    // 一旦认定为拖动，把按下以来的位移一并补发。
                                    if (travel > touchSlop) {
                                        dragging = true
                                        sender.moveBy(pending.x * MOUSE_GAIN, pending.y * MOUSE_GAIN)
                                        pending = Offset.Zero
                                    }
                                }
                            }

                            // 两指：滚动。
                            peakPointers == 2 && pressed == 2 -> {
                                travel += delta.getDistance()
                                if (scrolling) {
                                    sender.scrollBy(-delta.x * SCROLL_GAIN, -delta.y * SCROLL_GAIN)
                                } else {
                                    pending += delta
                                    if (travel > touchSlop) {
                                        scrolling = true
                                        sender.scrollBy(-pending.x * SCROLL_GAIN, -pending.y * SCROLL_GAIN)
                                        pending = Offset.Zero
                                    }
                                }
                            }

                            else -> Unit
                        }
                    }
                }

                // 消费所有变化，防止父容器把这个区域当作滚动/点击。三指及以上也消费但不响应。
                event.changes.forEach { it.consume() }

                if (pressed == 0) break
            }
            event = awaitPointerEvent(PointerEventPass.Main)
        }

        val duration = endTime - downTime
        val isTap = duration in 0..TAP_MAX_DURATION_MS && travel <= touchSlop
        when {
            dragging || scrolling -> {
                taps.reset()
                sender.flushNow()
            }
            isTap && peakPointers == 1 -> {
                sender.click(right = false, state = taps.next(endTime))
            }
            isTap && peakPointers == 2 -> {
                taps.reset()
                sender.click(right = true, state = 1)
            }
            else -> {
                // 长按不动、三指及以上、以及抬指后超过点击时长：不算点击。
                taps.reset()
            }
        }
    }
}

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
