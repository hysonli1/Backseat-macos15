package dev.backseat.android.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 对齐 Mac 端 InputSocket.swift：
 * - hello 的字段是 t=hello + token；
 * - mouse/scroll/fling 用 dx/dy（clamp ±3000），zoom 用 d（clamp ±400），
 *   click 用 right/state（clamp 1..3），down/up 是无字段的固定消息。
 * 这些用例直接解析生成的 JSON，防止字段名/类型/上限漂移。
 */
class InputSocketProtocolTest {
    private fun parse(text: String): JSONObject = JSONObject(text)

    private fun assertVector(text: String, type: String, dx: Int, dy: Int) {
        val json = parse(text)
        assertEquals(setOf("t", "dx", "dy"), json.keys().asSequence().toSet())
        assertEquals(type, json.getString("t"))
        assertEquals(dx, json.getInt("dx"))
        assertEquals(dy, json.getInt("dy"))
        assertTrue("dx 应为 JSON 数字", json.get("dx") is Number)
        assertTrue("dy 应为 JSON 数字", json.get("dy") is Number)
    }

    @Test
    fun `contract constants match the Mac InputSocket limits`() {
        assertEquals(8787, InputSocketProtocol.DEFAULT_HTTP_PORT)
        assertEquals(1, InputSocketProtocol.SOCKET_PORT_OFFSET)
        assertEquals(3000, InputSocketProtocol.MAX_DELTA)
        assertEquals(400, InputSocketProtocol.MAX_ZOOM)
        assertEquals(3, InputSocketProtocol.MAX_CLICK_STATE)
    }

    @Test
    fun `websocket port is HTTP port plus one`() {
        assertEquals(8788, InputSocketProtocol.socketPort(InputSocketProtocol.DEFAULT_HTTP_PORT))
        assertEquals(8788, InputSocketProtocol.socketPort(8787))
        assertEquals(8789, InputSocketProtocol.socketPort(8788))
        assertEquals(1, InputSocketProtocol.socketPort(0))
    }

    @Test
    fun `hello carries only t and token and escapes special characters`() {
        val token = "tok\"en\\with\nnewline/tab\t中文😀"
        val json = parse(InputSocketProtocol.hello(token))
        assertEquals(setOf("t", "token"), json.keys().asSequence().toSet())
        assertEquals("hello", json.getString("t"))
        assertEquals(token, json.getString("token"))
        assertFalse("hello 必须是单行文本帧", InputSocketProtocol.hello(token).contains('\n'))
    }

    @Test
    fun `mouse scroll and fling map dx dy without changing in range values`() {
        assertVector(InputSocketProtocol.mouse(12, -34), "mouse", 12, -34)
        assertVector(InputSocketProtocol.scroll(-1, 250), "scroll", -1, 250)
        assertVector(InputSocketProtocol.fling(3000, -3000), "fling", 3000, -3000)
        assertVector(InputSocketProtocol.mouse(0, 0), "mouse", 0, 0)
        assertVector(InputSocketProtocol.scroll(-2999, 1), "scroll", -2999, 1)
        assertVector(InputSocketProtocol.fling(-1, 2999), "fling", -1, 2999)
    }

    @Test
    fun `mouse scroll and fling clamp dx dy to plus minus 3000`() {
        assertVector(InputSocketProtocol.mouse(3001, -3001), "mouse", 3000, -3000)
        assertVector(InputSocketProtocol.scroll(Int.MAX_VALUE, Int.MIN_VALUE), "scroll", 3000, -3000)
        assertVector(InputSocketProtocol.fling(-99999, 99999), "fling", -3000, 3000)
        assertVector(InputSocketProtocol.mouse(-3000, 3000), "mouse", -3000, 3000)
    }

    @Test
    fun `zoom maps d and only d`() {
        val zoom = parse(InputSocketProtocol.zoom(12))
        assertEquals(setOf("t", "d"), zoom.keys().asSequence().toSet())
        assertEquals("zoom", zoom.getString("t"))
        assertEquals(12, zoom.getInt("d"))
        assertTrue(zoom.get("d") is Number)

        assertEquals(0, parse(InputSocketProtocol.zoom(0)).getInt("d"))
        assertEquals(400, parse(InputSocketProtocol.zoom(400)).getInt("d"))
        assertEquals(-400, parse(InputSocketProtocol.zoom(-400)).getInt("d"))
    }

    @Test
    fun `zoom clamps d to plus minus 400`() {
        assertEquals(400, parse(InputSocketProtocol.zoom(401)).getInt("d"))
        assertEquals(-400, parse(InputSocketProtocol.zoom(-401)).getInt("d"))
        assertEquals(400, parse(InputSocketProtocol.zoom(Int.MAX_VALUE)).getInt("d"))
        assertEquals(-400, parse(InputSocketProtocol.zoom(Int.MIN_VALUE)).getInt("d"))
    }

    @Test
    fun `click maps right as boolean and state as clamp 1 to 3`() {
        val left = parse(InputSocketProtocol.click(right = false, state = 1))
        assertEquals(setOf("t", "right", "state"), left.keys().asSequence().toSet())
        assertEquals("click", left.getString("t"))
        assertTrue("right 应为 JSON 布尔值", left.get("right") is Boolean)
        assertFalse(left.getBoolean("right"))
        assertEquals(1, left.getInt("state"))

        val right = parse(InputSocketProtocol.click(right = true, state = 2))
        assertTrue(right.getBoolean("right"))
        assertEquals(2, right.getInt("state"))
        assertEquals(3, parse(InputSocketProtocol.click(right = false, state = 3)).getInt("state"))
    }

    @Test
    fun `click state is clamped to 1 through 3`() {
        assertEquals(1, parse(InputSocketProtocol.click(right = false, state = 0)).getInt("state"))
        assertEquals(1, parse(InputSocketProtocol.click(right = false, state = -99)).getInt("state"))
        assertEquals(1, parse(InputSocketProtocol.click(right = false, state = Int.MIN_VALUE)).getInt("state"))
        assertEquals(3, parse(InputSocketProtocol.click(right = true, state = 4)).getInt("state"))
        assertEquals(3, parse(InputSocketProtocol.click(right = true, state = Int.MAX_VALUE)).getInt("state"))
    }

    @Test
    fun `down and up are fieldless fixed frames`() {
        assertEquals("""{"t":"down"}""", InputSocketProtocol.DOWN)
        assertEquals("""{"t":"up"}""", InputSocketProtocol.UP)
        assertEquals("down", parse(InputSocketProtocol.DOWN).getString("t"))
        assertEquals("up", parse(InputSocketProtocol.UP).getString("t"))
        assertEquals(1, parse(InputSocketProtocol.DOWN).length())
        assertEquals(1, parse(InputSocketProtocol.UP).length())
    }

    @Test
    fun `all message builders produce single line parseable JSON`() {
        val messages = listOf(
            InputSocketProtocol.hello("token"),
            InputSocketProtocol.mouse(1, 2),
            InputSocketProtocol.scroll(-3, 4),
            InputSocketProtocol.fling(5, -6),
            InputSocketProtocol.zoom(7),
            InputSocketProtocol.click(right = true, state = 3),
            InputSocketProtocol.DOWN,
            InputSocketProtocol.UP,
        )
        messages.forEach { text ->
            assertFalse("不应包含换行：$text", text.contains('\n'))
            assertTrue("顶层应为 JSON 对象：$text", text.trim().startsWith("{") && text.trim().endsWith("}"))
            assertTrue("t 应为非空字符串：$text", parse(text).optString("t").isNotBlank())
        }
    }

    @Test
    fun `watch input key and text frames match Mac InputSocket protocol`() {
        val watchOn = parse(InputSocketProtocol.watchInput(true))
        assertEquals("watch_input", watchOn.getString("t"))
        assertTrue(watchOn.getBoolean("on"))
        val watchOff = parse(InputSocketProtocol.watchInput(false))
        assertEquals("watch_input", watchOff.getString("t"))
        assertFalse(watchOff.getBoolean("on"))

        val plainKey = parse(InputSocketProtocol.key("left"))
        assertEquals(setOf("t", "key"), plainKey.keys().asSequence().toSet())
        assertEquals("key", plainKey.getString("t"))
        assertEquals("left", plainKey.getString("key"))

        val focusedKey = parse(InputSocketProtocol.key("right", focus = true))
        assertEquals(setOf("t", "key", "focus"), focusedKey.keys().asSequence().toSet())
        assertTrue(focusedKey.getBoolean("focus"))

        val textMsg = parse(InputSocketProtocol.text("，"))
        assertEquals(setOf("t", "text"), textMsg.keys().asSequence().toSet())
        assertEquals("text", textMsg.getString("t"))
        assertEquals("，", textMsg.getString("text"))
    }

    @Test
    fun `parseInputPush validates type cursor and ignores malformed frames`() {
        val valid = InputSocketProtocol.parseInputPush("""{"t":"input","ok":true,"text":"你好","cursor":1,"rev":7}""")
        assertEquals(InputPushEvent(ok = true, text = "你好", cursor = 1, rev = 7L), valid)

        val noCursor = InputSocketProtocol.parseInputPush("""{"t":"input","ok":true,"text":"abc","cursor":-1,"rev":8}""")
        assertEquals(InputPushEvent(ok = true, text = "abc", cursor = null, rev = 8L), noCursor)

        assertNull(InputSocketProtocol.parseInputPush("""{"t":"pong"}"""))
        assertNull(InputSocketProtocol.parseInputPush("not-json"))
    }
}
