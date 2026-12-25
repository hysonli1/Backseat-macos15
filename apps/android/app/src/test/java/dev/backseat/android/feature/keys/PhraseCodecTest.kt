package dev.backseat.android.feature.keys

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * encodePhrases / decodePhrases 是纯函数（org.json 由 testImplementation 提供真实实现），
 * 覆盖正常往返、损坏数据、缺失/重复 id 与乱序/未知条目。
 */
class PhraseCodecTest {
    @Test
    fun `round trip keeps ids, text and order`() {
        val phrases = listOf(
            Phrase("id-1", "好的"),
            Phrase("id-2", "Summary:\nline 1\nline 2"),
            Phrase("id-3", "隧道、emoji 😀、\"quotes\"、\\backslash、tab\there"),
            Phrase("id-4", "inner  spaces  are kept"),
        )
        assertEquals(phrases, decodePhrases(encodePhrases(phrases)))
    }

    @Test
    fun `empty list round trips as an empty JSON array`() {
        assertEquals("[]", encodePhrases(emptyList()))
        assertTrue(decodePhrases("[]").isEmpty())
        assertTrue(decodePhrases(encodePhrases(emptyList())).isEmpty())
    }

    @Test
    fun `encoded value is a JSON array of id and text objects`() {
        val encoded = encodePhrases(listOf(Phrase("a", "first"), Phrase("b", "second")))
        val array = JSONArray(encoded)
        assertEquals(2, array.length())
        for (i in 0 until array.length()) {
            val obj = array.getJSONObject(i)
            assertEquals(setOf("id", "text", "enabled"), obj.keys().asSequence().toSet())
        }
        assertEquals("a", array.getJSONObject(0).getString("id"))
        assertEquals("first", array.getJSONObject(0).getString("text"))
        assertEquals("b", array.getJSONObject(1).getString("id"))
        assertEquals("second", array.getJSONObject(1).getString("text"))
    }

    @Test
    fun `enabled defaults to true for legacy data and round trips`() {
        val legacy = decodePhrases("""[{"id":"old","text":"旧短语"}]""")
        assertEquals(true, legacy.single().enabled)

        val phrases = listOf(Phrase("on", "显示", enabled = true), Phrase("off", "隐藏", enabled = false))
        assertEquals(phrases, decodePhrases(encodePhrases(phrases)))
    }

    @Test
    fun `decode trims text and id just like store writes them`() {
        val raw = JSONArray()
            .put(JSONObject().put("id", "  keep-me  ").put("text", "  hello  "))
            .put(JSONObject().put("id", "padded").put("text", "  line 1\nline 2  "))
            .toString()
        val decoded = decodePhrases(raw)
        assertEquals(listOf("hello", "line 1\nline 2"), decoded.map { it.text })
        assertEquals("keep-me", decoded[0].id)
        assertEquals("padded", decoded[1].id)
    }

    @Test
    fun `decode survives corrupt or non array input without throwing`() {
        val corrupt = listOf(
            null,
            "",
            "   ",
            "\n\t",
            "not json",
            "{",
            "[",
            "{}",
            "null",
            "\"just a string\"",
            "123",
            "[{\"id\":\"x\",\"text\":\"unterminated\"}",
            "[{\"id\":\"x\",\"text\":\"unterminated}",
        )
        corrupt.forEach { raw ->
            val decoded = decodePhrases(raw)
            assertTrue("损坏输入应返回空列表：${raw?.take(60)}", decoded.isEmpty())
        }
    }

    @Test
    fun `mixed array skips non objects and empty text and recovers missing or duplicate ids`() {
        val raw = """
            [
              {"id":"  keep  ","text":"  hello  ","extra":"ignored"},
              {"text":"no id"},
              {"id":"dup","text":"first"},
              {"id":"dup","text":"second"},
              {"id":"","text":"blank id"},
              {"id":"  dup  ","text":"dup after trim"},
              {"id":"null-text","text":null},
              {"id":"empty","text":"   "},
              {"id":"missing-text"},
              "not-an-object",
              42,
              null
            ]
        """.trimIndent()

        val decoded = decodePhrases(raw)
        assertEquals(
            listOf("hello", "no id", "first", "second", "blank id", "dup after trim"),
            decoded.map { it.text },
        )
        assertEquals("keep", decoded[0].id)
        assertEquals("dup", decoded[2].id)

        // 缺失 / 空白 / 重复的 id 都补成非空 UUID；最终 id 必须唯一。
        listOf(1, 3, 4, 5).forEach { index ->
            assertTrue("index $index 应生成非空 id", decoded[index].id.isNotBlank())
            assertEquals(36, decoded[index].id.length)
            assertEquals(decoded[index].id, UUID.fromString(decoded[index].id).toString())
        }
        assertNotEquals("dup", decoded[3].id)
        assertNotEquals("keep", decoded[1].id)
        assertEquals(decoded.size, decoded.map { it.id }.toSet().size)
    }

    @Test
    fun `every generated id is unique even when all inputs collide`() {
        val array = JSONArray()
        repeat(20) { array.put(JSONObject().put("id", "same").put("text", "item $it")) }
        val decoded = decodePhrases(array.toString())
        assertEquals(20, decoded.size)
        assertEquals("same", decoded.first().id)
        assertEquals(20, decoded.map { it.id }.toSet().size)
        assertEquals((0 until 20).map { "item $it" }, decoded.map { it.text })
    }

    @Test
    fun `array of primitives only decodes to an empty list`() {
        assertEquals(0, decodePhrases("[1, 2, \"three\", true, null]").size)
    }

    @Test
    fun `repeated encode decode is stable`() {
        val original = listOf(
            Phrase(UUID.randomUUID().toString(), "第一条"),
            Phrase(UUID.randomUUID().toString(), "second \"quoted\" phrase\\path"),
        )
        val first = decodePhrases(encodePhrases(original))
        val second = decodePhrases(encodePhrases(first))
        assertEquals(original, first)
        assertEquals(first, second)
    }
}
