package dev.backseat.android.feature.talk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 按住说话手势的状态机（不依赖 Android 设备/UI）：
 * Idle → Holding → CancelArmed（上滑超过 150dp）→ Holding（滑回）/ Idle（松手或系统取消）。
 *
 * TalkGestureState 用 Compose Snapshot State 存字段，但只是内存状态，可在 JVM 单测里直接驱动。
 */
class TalkGestureStateTest {
    private val eps = 0.0001f

    @Test
    fun `default cancel threshold is 150 dp`() {
        assertEquals(150f, TalkCancelThreshold.value, 0f)
    }

    @Test
    fun `initial state is idle with zeroed fields`() {
        val state = TalkGestureState()
        assertFalse(state.pressed)
        assertFalse(state.cancelArmed)
        assertEquals(0f, state.translationY, 0f)
        assertEquals(0f, state.cancelProgress, 0f)
        assertEquals(TalkGesturePhase.Idle, state.phase)
    }

    @Test
    fun `begin enters holding`() {
        val state = TalkGestureState()
        state.begin()
        assertTrue(state.pressed)
        assertFalse(state.cancelArmed)
        assertEquals(0f, state.translationY, 0f)
        assertEquals(0f, state.cancelProgress, 0f)
        assertEquals(TalkGesturePhase.Holding, state.phase)
    }

    @Test
    fun `begin resets values left by a previous cancelled gesture`() {
        val state = TalkGestureState()
        state.begin()
        state.update(-150f, 150f)
        assertTrue(state.cancelArmed)

        state.begin()
        assertTrue(state.pressed)
        assertFalse(state.cancelArmed)
        assertEquals(0f, state.translationY, 0f)
        assertEquals(0f, state.cancelProgress, 0f)
        assertEquals(TalkGesturePhase.Holding, state.phase)
    }

    @Test
    fun `upward travel arms cancel exactly at the threshold`() {
        val state = TalkGestureState()
        state.begin()

        state.update(-74f, 150f)
        assertFalse(state.cancelArmed)
        assertEquals(74f / 150f, state.cancelProgress, eps)
        assertEquals(TalkGesturePhase.Holding, state.phase)

        state.update(-149.9f, 150f)
        assertFalse(state.cancelArmed)
        assertEquals(149.9f / 150f, state.cancelProgress, eps)

        state.update(-150f, 150f)
        assertTrue("到达阈值即进入取消区", state.cancelArmed)
        assertEquals(1f, state.cancelProgress, 0f)
        assertEquals(TalkGesturePhase.CancelArmed, state.phase)

        state.update(-300f, 150f)
        assertTrue(state.cancelArmed)
        assertEquals("进度不超过 1", 1f, state.cancelProgress, 0f)
    }

    @Test
    fun `sliding back inside the threshold returns to holding`() {
        val state = TalkGestureState()
        state.begin()
        state.update(-200f, 150f)
        assertTrue(state.cancelArmed)

        state.update(-149.9f, 150f)
        assertFalse("滑回阈值内应立即撤销取消", state.cancelArmed)
        assertEquals(149.9f / 150f, state.cancelProgress, eps)
        assertEquals(TalkGesturePhase.Holding, state.phase)

        state.update(20f, 150f)
        assertFalse(state.cancelArmed)
        assertEquals("向下位移不产生取消进度", 0f, state.cancelProgress, 0f)
        assertEquals(20f, state.translationY, 0f)
        assertEquals(TalkGesturePhase.Holding, state.phase)
    }

    @Test
    fun `reset returns to idle from cancel armed`() {
        val state = TalkGestureState()
        state.begin()
        state.update(-200f, 150f)
        assertTrue(state.cancelArmed)

        state.reset()
        assertFalse(state.pressed)
        assertFalse(state.cancelArmed)
        assertEquals(0f, state.translationY, 0f)
        assertEquals(0f, state.cancelProgress, 0f)
        assertEquals(TalkGesturePhase.Idle, state.phase)
    }

    @Test
    fun `non positive threshold cancels on any upward movement`() {
        val state = TalkGestureState()
        state.begin()

        state.update(0f, 0f)
        assertFalse(state.cancelArmed)
        assertEquals(0f, state.cancelProgress, 0f)

        state.update(-0.01f, 0f)
        assertTrue(state.cancelArmed)
        assertEquals(1f, state.cancelProgress, 0f)
        assertEquals(TalkGesturePhase.CancelArmed, state.phase)

        state.update(0f, 0f)
        assertFalse(state.cancelArmed)
        assertEquals(0f, state.cancelProgress, 0f)

        state.update(-5f, -10f)
        assertTrue(state.cancelArmed)
        assertEquals(1f, state.cancelProgress, 0f)
    }

    @Test
    fun `phase tracks pressed and cancel flags`() {
        val state = TalkGestureState()
        assertEquals(TalkGesturePhase.Idle, state.phase)

        state.begin()
        assertEquals(TalkGesturePhase.Holding, state.phase)

        state.update(-150f, 150f)
        assertEquals(TalkGesturePhase.CancelArmed, state.phase)

        state.update(-10f, 150f)
        assertEquals(TalkGesturePhase.Holding, state.phase)

        state.reset()
        assertEquals(TalkGesturePhase.Idle, state.phase)
    }
}
