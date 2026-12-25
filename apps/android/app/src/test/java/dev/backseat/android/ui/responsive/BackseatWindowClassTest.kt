package dev.backseat.android.ui.responsive

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.backseat.android.data.TabletPaneOrder
import dev.backseat.android.data.TabletTalkBarPlacement
import dev.backseat.android.data.VoiceModePaneOrder
import dev.backseat.android.feature.keys.KeyKind
import dev.backseat.android.feature.tablet.TABLET_FULL_23_ROWS
import dev.backseat.android.feature.tablet.computeRightAlignedPopupOrigin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackseatWindowClassTest {

    @Test
    fun `xiaomi pad 8 pro landscape uses dual pane`() {
        assertEquals(
            BackseatWindowClass.TABLET_LANDSCAPE,
            BackseatBreakpoints.windowClassFor(1164.dp, 777.dp),
        )
        assertTrue(BackseatBreakpoints.isVoiceModeDualPane(1164.dp, 777.dp))
        assertFalse(BackseatBreakpoints.isShortWindow(777.dp))
    }

    @Test
    fun `xiaomi pad 8 pro portrait uses tablet portrait and single column voice mode`() {
        assertEquals(
            BackseatWindowClass.TABLET_PORTRAIT,
            BackseatBreakpoints.windowClassFor(777.dp, 1164.dp),
        )
        assertFalse(BackseatBreakpoints.isVoiceModeDualPane(777.dp, 1164.dp))
        assertFalse(BackseatBreakpoints.isShortWindow(1164.dp))
    }

    @Test
    fun `split screen ratios fall back smoothly`() {
        // 6:4 宽分屏 -> 平板竖屏单页
        assertEquals(
            BackseatWindowClass.TABLET_PORTRAIT,
            BackseatBreakpoints.windowClassFor(690.dp, 777.dp),
        )
        assertFalse(BackseatBreakpoints.isVoiceModeDualPane(690.dp, 777.dp))

        // 5:5 左右分屏 -> 手机单页 CompactHomeScreen
        assertEquals(
            BackseatWindowClass.COMPACT,
            BackseatBreakpoints.windowClassFor(576.dp, 777.dp),
        )
        assertFalse(BackseatBreakpoints.isVoiceModeDualPane(576.dp, 777.dp))
    }

    @Test
    fun `floating and short windows use compact with short flag`() {
        // 竖向小窗
        assertEquals(
            BackseatWindowClass.COMPACT,
            BackseatBreakpoints.windowClassFor(390.dp, 680.dp),
        )
        assertFalse(BackseatBreakpoints.isShortWindow(680.dp))

        // 横向矮小窗
        assertEquals(
            BackseatWindowClass.COMPACT,
            BackseatBreakpoints.windowClassFor(640.dp, 420.dp),
        )
        assertTrue(BackseatBreakpoints.isShortWindow(420.dp))
        assertFalse(BackseatBreakpoints.isVoiceModeDualPane(640.dp, 420.dp))
    }

    @Test
    fun `phone portrait and landscape stay out of tablet landscape`() {
        assertEquals(
            BackseatWindowClass.COMPACT,
            BackseatBreakpoints.windowClassFor(390.dp, 844.dp),
        )
        // 手机横屏高 390dp < 520dp
        assertEquals(
            BackseatWindowClass.COMPACT,
            BackseatBreakpoints.windowClassFor(844.dp, 390.dp),
        )
        assertTrue(BackseatBreakpoints.isShortWindow(390.dp))
        assertFalse(BackseatBreakpoints.isVoiceModeDualPane(844.dp, 390.dp))
    }

    @Test
    fun `orientation lock targets phones only`() {
        assertTrue(BackseatBreakpoints.shouldLockPhonePortrait(360))
        assertTrue(BackseatBreakpoints.shouldLockPhonePortrait(411))
        assertTrue(BackseatBreakpoints.shouldLockPhonePortrait(599))
        assertFalse(BackseatBreakpoints.shouldLockPhonePortrait(600))
        assertFalse(BackseatBreakpoints.shouldLockPhonePortrait(777))
        assertFalse(BackseatBreakpoints.shouldLockPhonePortrait(0))
    }

    @Test
    fun `tablet pane order labels and toggle cover both states`() {
        assertEquals("左控右板", TabletPaneOrder.CONTROL_LEFT.label)
        assertEquals("左板右控", TabletPaneOrder.PAD_LEFT.label)
        assertEquals(TabletPaneOrder.CONTROL_LEFT, TabletPaneOrder.PAD_LEFT.swapped())
        assertEquals(TabletPaneOrder.PAD_LEFT, TabletPaneOrder.CONTROL_LEFT.swapped())
    }

    @Test
    fun `tablet talk bar placement labels and toggle cover both states`() {
        assertEquals("控制栏下", TabletTalkBarPlacement.CONTROL_PANE.label)
        assertEquals("触控板下", TabletTalkBarPlacement.TRACKPAD_PANE.label)
        assertEquals(TabletTalkBarPlacement.TRACKPAD_PANE, TabletTalkBarPlacement.CONTROL_PANE.toggled())
        assertEquals(TabletTalkBarPlacement.CONTROL_PANE, TabletTalkBarPlacement.TRACKPAD_PANE.toggled())
    }

    @Test
    fun `voice mode pane order labels and swap cover both states`() {
        assertEquals("左框右说", VoiceModePaneOrder.INPUT_LEFT.label)
        assertEquals("左说右框", VoiceModePaneOrder.TALK_LEFT.label)
        assertEquals(VoiceModePaneOrder.TALK_LEFT, VoiceModePaneOrder.INPUT_LEFT.swapped())
        assertEquals(VoiceModePaneOrder.INPUT_LEFT, VoiceModePaneOrder.TALK_LEFT.swapped())
    }

    @Test
    fun `more key popup aligns flush right expanding leftward and clamps safely`() {
        val win = IntSize(3200, 2136)
        val popup = IntSize(860, 340)
        // 锚点紧贴左栏右侧中缝，应右对齐中缝向左展开且位于锚点上方
        val origin = computeRightAlignedPopupOrigin(
            anchorBounds = IntRect(left = 1620, top = 1750, right = 1885, bottom = 1865),
            windowSize = win,
            popupSize = popup,
            verticalGapPx = 24,
            screenMarginPx = 24,
        )
        assertEquals(IntOffset(1025, 1386), origin)

        // 顶部空间不足时自动落到锚点下方
        val below = computeRightAlignedPopupOrigin(
            anchorBounds = IntRect(left = 1620, top = 100, right = 1885, bottom = 215),
            windowSize = win,
            popupSize = popup,
            verticalGapPx = 24,
            screenMarginPx = 24,
        )
        assertEquals(IntOffset(1025, 239), below)

        // 锚点靠左边界时钳制 x 到 screenMarginPx
        val clamped = computeRightAlignedPopupOrigin(
            anchorBounds = IntRect(left = 100, top = 1750, right = 300, bottom = 1865),
            windowSize = win,
            popupSize = popup,
            verticalGapPx = 24,
            screenMarginPx = 24,
        )
        assertEquals(IntOffset(24, 1386), clamped)
    }

    @Test
    fun `tablet full 23-key popover covers all KeyKind entries with no duplicates`() {
        val flat = TABLET_FULL_23_ROWS.flatten()
        assertEquals(23, flat.size)
        assertEquals(KeyKind.entries.toSet(), flat.toSet())
    }
}
