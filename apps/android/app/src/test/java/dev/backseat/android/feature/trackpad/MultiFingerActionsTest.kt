package dev.backseat.android.feature.trackpad

import dev.backseat.android.data.MultiFingerAction
import dev.backseat.android.data.SwipeDirection
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MultiFingerActionsTest {

    @Test
    fun offNeverSendsAnything() {
        SwipeDirection.entries.forEach { direction ->
            assertNull(multiFingerCommand(MultiFingerAction.OFF, direction))
        }
    }

    @Test
    fun spacesMapsToIosCommands() {
        assertEquals(
            MultiFingerCommand.Key("ctrl+right"),
            multiFingerCommand(MultiFingerAction.SPACES, SwipeDirection.LEFT),
        )
        assertEquals(
            MultiFingerCommand.Key("ctrl+left"),
            multiFingerCommand(MultiFingerAction.SPACES, SwipeDirection.RIGHT),
        )
        assertEquals(
            MultiFingerCommand.OpenApp("Mission Control"),
            multiFingerCommand(MultiFingerAction.SPACES, SwipeDirection.UP),
        )
        assertEquals(
            MultiFingerCommand.Key("ctrl+down"),
            multiFingerCommand(MultiFingerAction.SPACES, SwipeDirection.DOWN),
        )
    }

    @Test
    fun pagesOnlyMapsHorizontalSwipes() {
        assertEquals(MultiFingerCommand.Key("cmd+]"), multiFingerCommand(MultiFingerAction.PAGES, SwipeDirection.LEFT))
        assertEquals(MultiFingerCommand.Key("cmd+["), multiFingerCommand(MultiFingerAction.PAGES, SwipeDirection.RIGHT))
        assertNull(multiFingerCommand(MultiFingerAction.PAGES, SwipeDirection.UP))
        assertNull(multiFingerCommand(MultiFingerAction.PAGES, SwipeDirection.DOWN))
    }

    @Test
    fun socketProtocolBuildsMacCompatibleJson() {
        val key = JSONObject(MultiFingerSocketProtocol.key("ctrl+right"))
        assertEquals("key", key.getString("t"))
        assertEquals("ctrl+right", key.getString("key"))
        assertTrue(key.length() == 2)

        val open = JSONObject(MultiFingerSocketProtocol.open("Mission Control"))
        assertEquals("open", open.getString("t"))
        assertEquals("Mission Control", open.getString("app"))
        assertTrue(open.length() == 2)
    }
}
