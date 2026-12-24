package dev.backseat.android.feature.inbox

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * InboxStore 的磁盘编解码是纯函数（internal companion，不碰 SharedPreferences）：
 * 锁定字段、状态复位（SENDING → READY）和“损坏数据必须抛异常以触发备份”的契约。
 */
class InboxStoreCodecTest {
    @Test
    fun `round trip keeps every field`() {
        val items = listOf(
            InboxItem(id = "a", text = "first\nline 😀", createdAt = 1_700_000_000_000L),
            InboxItem(
                id = "b",
                text = "failed one",
                createdAt = 42L,
                status = InboxStatus.FAILED,
                lastError = "timeout",
            ),
            InboxItem(id = "c", text = "ready", createdAt = 0L, status = InboxStatus.READY),
        )
        assertEquals(items, InboxStore.decode(InboxStore.encode(items)))
    }

    @Test
    fun `encoded wire format uses stable field names and status strings`() {
        val array = JSONArray(
            InboxStore.encode(
                listOf(
                    InboxItem(id = "i", text = "t", createdAt = 1L, status = InboxStatus.SENDING, lastError = "e"),
                    InboxItem(id = "j", text = "u", createdAt = 2L, status = InboxStatus.READY),
                ),
            ),
        )
        assertEquals(2, array.length())

        val sending = array.getJSONObject(0)
        assertEquals(setOf("id", "text", "createdAt", "status", "lastError"), sending.keys().asSequence().toSet())
        assertEquals("i", sending.getString("id"))
        assertEquals("t", sending.getString("text"))
        assertEquals(1L, sending.getLong("createdAt"))
        assertEquals("sending", sending.getString("status"))
        assertEquals("e", sending.getString("lastError"))

        val ready = array.getJSONObject(1)
        assertEquals(setOf("id", "text", "createdAt", "status"), ready.keys().asSequence().toSet())
        assertEquals("ready", ready.getString("status"))
    }

    @Test
    fun `sending items are reset to ready on load so a killed process can retry`() {
        val encoded = InboxStore.encode(
            listOf(
                InboxItem(id = "s", text = "mid-flight", createdAt = 1L, status = InboxStatus.SENDING),
                InboxItem(id = "f", text = "failed", createdAt = 2L, status = InboxStatus.FAILED, lastError = "boom"),
            ),
        )
        val decoded = InboxStore.decode(encoded)
        assertEquals(listOf(InboxStatus.READY, InboxStatus.FAILED), decoded.map { it.status })
        assertEquals("mid-flight", decoded[0].text)
        assertNull(decoded[0].lastError)
        assertEquals("boom", decoded[1].lastError)
    }

    @Test
    fun `missing ids are regenerated and unknown status falls back to ready`() {
        val raw = JSONArray()
            .put(JSONObject().put("id", "x").put("text", "legacy").put("createdAt", 7).put("status", "weird"))
            .put(JSONObject().put("text", "no id").put("status", "failed").put("lastError", "boom"))
            .put(JSONObject().put("id", "  ").put("text", "blank id"))
            .put("garbage")
            .put(JSONObject().put("id", "nulls").put("text", "word").put("lastError", JSONObject.NULL))
            .put(JSONObject().put("id", "no-status").put("text", "defaults"))
            .toString()

        val decoded = InboxStore.decode(raw)
        assertEquals(5, decoded.size)
        assertEquals(listOf("legacy", "no id", "blank id", "word", "defaults"), decoded.map { it.text })

        assertEquals("x", decoded[0].id)
        assertEquals(InboxStatus.READY, decoded[0].status)
        assertEquals(7L, decoded[0].createdAt)

        assertTrue(decoded[1].id.isNotBlank())
        assertEquals(InboxStatus.FAILED, decoded[1].status)
        assertEquals("boom", decoded[1].lastError)
        assertEquals(0L, decoded[1].createdAt)

        assertTrue(decoded[2].id.isNotBlank())
        assertNotEquals("  ", decoded[2].id)

        assertEquals("nulls", decoded[3].id)
        assertNull(decoded[3].lastError)
        assertEquals(0L, decoded[3].createdAt)
        assertEquals(InboxStatus.READY, decoded[3].status)

        assertEquals(InboxStatus.READY, decoded[4].status)
        assertEquals(5, decoded.map { it.id }.toSet().size)
    }

    @Test
    fun `invalid status wire values map to ready`() {
        assertEquals(InboxStatus.READY, InboxStatus.fromWire("ready"))
        assertEquals(InboxStatus.SENDING, InboxStatus.fromWire("sending"))
        assertEquals(InboxStatus.FAILED, InboxStatus.fromWire("failed"))
        assertEquals(InboxStatus.READY, InboxStatus.fromWire(null))
        assertEquals(InboxStatus.READY, InboxStatus.fromWire(""))
        assertEquals(InboxStatus.READY, InboxStatus.fromWire("bogus"))
        assertEquals(InboxStatus.READY, InboxStatus.fromWire("READY"))
    }

    @Test
    fun `only non blank items that are not sending can be sent`() {
        assertTrue(InboxItem("a", "x", 0L).isSendable)
        assertTrue(InboxItem("a", "x", 0L, InboxStatus.READY).isSendable)
        assertTrue(InboxItem("a", "x", 0L, InboxStatus.FAILED, "err").isSendable)
        assertFalse(InboxItem("a", "x", 0L, InboxStatus.SENDING).isSendable)
        assertFalse(InboxItem("a", "   ", 0L).isSendable)
        assertFalse(InboxItem("a", "", 0L).isSendable)
    }

    @Test
    fun `corrupt json throws so the store can back it up instead of wiping it`() {
        listOf("", "not json", "{", "{}", "[{\"id\":\"x\"}", "null").forEach { raw ->
            try {
                InboxStore.decode(raw)
                fail("损坏的收件箱 JSON 应抛 JSONException：$raw")
            } catch (_: JSONException) {
                // 期望：InboxStore.load() 捕获后把原文备份到 KEY_CORRUPT_BACKUP。
            }
        }
    }

    @Test
    fun `empty JSON array decodes to an empty list`() {
        assertTrue(InboxStore.decode("[]").isEmpty())
        assertEquals("[]", InboxStore.encode(emptyList()))
    }
}
