package dev.backseat.android.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackseatApiInputParseTest {

    @Test
    fun `legacy Mac response with only ok true stays backward compatible`() {
        val res = BackseatApi.parseInputWriteResult(JSONObject("""{"ok":true}"""))
        assertTrue(res.ok)
        assertTrue(res.applied)
        assertFalse(res.conflict)
        assertFalse(res.verified)
        assertNull(res.cursor)
        assertNull(res.error)
    }

    @Test
    fun `new Mac verified success parses text cursor and note`() {
        val json = JSONObject(
            """{"ok":true,"applied":true,"conflict":false,"verified":true,"readable":true,"text":"你好","cursor":2,"note":"光标在输入框"}""",
        )
        val res = BackseatApi.parseInputWriteResult(json)
        assertTrue(res.ok)
        assertTrue(res.applied)
        assertFalse(res.conflict)
        assertTrue(res.verified)
        assertTrue(res.readable)
        assertEquals("你好", res.text)
        assertEquals(2, res.cursor)
        assertEquals("光标在输入框", res.note)
        assertNull(res.error)
    }

    @Test
    fun `new Mac CAS conflict parses applied false and remote text`() {
        val json = JSONObject(
            """{"ok":true,"applied":false,"conflict":true,"verified":false,"readable":true,"text":"mac-side","cursor":4,"note":"Mac 端内容已变化"}""",
        )
        val res = BackseatApi.parseInputWriteResult(json)
        assertTrue(res.ok)
        assertFalse(res.applied)
        assertTrue(res.conflict)
        assertFalse(res.verified)
        assertTrue(res.readable)
        assertEquals("mac-side", res.text)
        assertEquals(4, res.cursor)
    }

    @Test
    fun `new Mac unapplied failure preserves error message and handles negative cursor`() {
        val json = JSONObject(
            """{"ok":true,"applied":false,"conflict":false,"verified":false,"readable":false,"cursor":-1,"error":"Mac 输入框写入未生效"}""",
        )
        val res = BackseatApi.parseInputWriteResult(json)
        assertTrue(res.ok)
        assertFalse(res.applied)
        assertFalse(res.conflict)
        assertFalse(res.readable)
        assertNull(res.cursor)
        assertEquals("Mac 输入框写入未生效", res.error)
    }
}
