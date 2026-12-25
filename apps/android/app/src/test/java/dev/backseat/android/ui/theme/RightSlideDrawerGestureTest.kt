package dev.backseat.android.ui.theme

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RightSlideDrawerGestureTest {
    @Test
    fun `distance past 28 percent capped at 110dp dismisses drawer`() {
        // Density = 2f -> 110dp = 220px cap; drawer = 960px (28% = 268.8px -> capped at 220px)
        assertTrue(shouldDismissSwipeDrawer(offsetPx = 220f, velocityPxPerSec = 0f, drawerWidthPx = 960f, density = 2f))
        assertFalse(shouldDismissSwipeDrawer(offsetPx = 219f, velocityPxPerSec = 0f, drawerWidthPx = 960f, density = 2f))

        // Smaller drawer = 300px, density = 2f -> 28% = 84px < 220px cap
        assertTrue(shouldDismissSwipeDrawer(offsetPx = 84f, velocityPxPerSec = 0f, drawerWidthPx = 300f, density = 2f))
        assertFalse(shouldDismissSwipeDrawer(offsetPx = 83f, velocityPxPerSec = 0f, drawerWidthPx = 300f, density = 2f))
    }

    @Test
    fun `fast rightward fling past 24dp dismisses even below distance threshold`() {
        // Density = 2f -> min 24dp = 48px, min velocity 650dp/s = 1300px/s
        assertTrue(shouldDismissSwipeDrawer(offsetPx = 50f, velocityPxPerSec = 1350f, drawerWidthPx = 960f, density = 2f))
        assertFalse(shouldDismissSwipeDrawer(offsetPx = 40f, velocityPxPerSec = 2000f, drawerWidthPx = 960f, density = 2f))
        assertFalse(shouldDismissSwipeDrawer(offsetPx = 60f, velocityPxPerSec = 800f, drawerWidthPx = 960f, density = 2f))
    }
}
