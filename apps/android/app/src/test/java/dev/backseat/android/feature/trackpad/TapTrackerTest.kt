package dev.backseat.android.feature.trackpad

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * TapTracker 是触控板点击状态机：
 * 第一下 state=1，窗口内第二下 state=2，第三下 state=3（Mac 只支持 1..3），
 * 超出窗口先归零再到 1；reset() 用于拖拽/多指/手势被取消后清空连击。
 */
class TapTrackerTest {
    @Test
    fun `first tap is state 1 and default window matches gesture constants`() {
        assertEquals(350L, DOUBLE_TAP_WINDOW_MS)
        assertEquals(350L, TAP_MAX_DURATION_MS)

        val tracker = TapTracker()
        assertEquals(1, tracker.next(10_000))
    }

    @Test
    fun `second and third taps within the window escalate to state 2 and 3`() {
        val tracker = TapTracker()
        assertEquals(1, tracker.next(1_000))
        assertEquals(2, tracker.next(1_100))
        assertEquals(3, tracker.next(1_200))
    }

    @Test
    fun `state is capped at 3 while taps keep coming within the window`() {
        val tracker = TapTracker()
        assertEquals(1, tracker.next(0))
        assertEquals(2, tracker.next(100))
        assertEquals(3, tracker.next(200))
        assertEquals(3, tracker.next(300))
        assertEquals(3, tracker.next(649)) // 300 + 349，仍在窗口内

        assertEquals(1, tracker.next(999)) // 649 + 350，窗口刚好结束
        assertEquals(2, tracker.next(1_100)) // 999 + 101
    }

    @Test
    fun `window is measured from the previous tap`() {
        val tracker = TapTracker(windowMs = 350)
        assertEquals(1, tracker.next(0))
        assertEquals(2, tracker.next(349)) // 0 + 349
        assertEquals(3, tracker.next(698)) // 349 + 349
        assertEquals(1, tracker.next(1_048)) // 698 + 350，刚好到窗口边界
    }

    @Test
    fun `elapsed equal to the window starts a new sequence`() {
        val tracker = TapTracker(windowMs = 350)
        assertEquals(1, tracker.next(1_000))
        assertEquals(1, tracker.next(1_350))
        assertEquals(2, tracker.next(1_699))
        assertEquals(1, tracker.next(2_049))

        val oneMsShort = TapTracker(windowMs = 350)
        assertEquals(1, oneMsShort.next(1_000))
        assertEquals(2, oneMsShort.next(1_349))
        assertEquals(3, oneMsShort.next(1_698))
    }

    @Test
    fun `a custom window is honoured`() {
        val tracker = TapTracker(windowMs = 100)
        assertEquals(1, tracker.next(0))
        assertEquals(2, tracker.next(99))
        assertEquals(1, tracker.next(199)) // 99 + 100 = 199
        assertEquals(1, tracker.next(299))
    }

    @Test
    fun `reset clears an in progress multi tap sequence`() {
        val tracker = TapTracker()
        assertEquals(1, tracker.next(1_000))
        assertEquals(2, tracker.next(1_100))
        tracker.reset()
        assertEquals(1, tracker.next(1_150))

        // 连续 reset 也安全，下一次仍从 1 开始。
        tracker.reset()
        tracker.reset()
        assertEquals(1, tracker.next(1_160))
        assertEquals(2, tracker.next(1_200))
    }

    @Test
    fun `same millisecond taps count as repeated taps`() {
        val tracker = TapTracker()
        assertEquals(1, tracker.next(500))
        assertEquals(2, tracker.next(500))
        assertEquals(3, tracker.next(500))
    }

    @Test
    fun `a backwards clock starts a new sequence instead of extending it`() {
        val tracker = TapTracker()
        assertEquals(1, tracker.next(1_000))
        assertEquals(1, tracker.next(900)) // 负 elapsed 不在 [0, window) 内
        assertEquals(2, tracker.next(950))
    }

    @Test
    fun `once a sequence ends the next tap restarts at 1 regardless of previous state`() {
        val tracker = TapTracker()
        assertEquals(1, tracker.next(0))
        assertEquals(2, tracker.next(10))
        assertEquals(3, tracker.next(20))
        assertEquals(1, tracker.next(20 + DOUBLE_TAP_WINDOW_MS))
        assertEquals(2, tracker.next(20 + DOUBLE_TAP_WINDOW_MS + 10))
    }
}
