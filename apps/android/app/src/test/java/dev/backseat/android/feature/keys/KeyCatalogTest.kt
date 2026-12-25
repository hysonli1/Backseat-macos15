package dev.backseat.android.feature.keys

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * KeyCatalog 与 Mac 端按键支持的契约测试。
 *
 * Mac 的权威来源是 mac/Sources/backseat/Keyboard.swift 的 Keyboard.keyCodes + press()：
 * 基础键名必须存在于 keyCodes；修饰键只识别 shift / ctrl / cmd / alt / opt。
 * 这里复制一份「Mac 支持的基础键名」，KeyCatalog 一旦加了 Mac 不认识的键就会失败。
 */
class KeyCatalogTest {
    /** 复制自 Keyboard.keyCodes（mac/Sources/backseat/Keyboard.swift）。 */
    private val macBaseKeys = setOf(
        "enter", "esc", "tab", "space", "backspace", "delete",
        "up", "down", "left", "right",
        "1", "2", "3", "4", "y", "n", "a", "c", "v", "z", "[", "]", "d", "f11",
    )

    /** 复制自 Keyboard.press() 的 switch。 */
    private val macModifiers = setOf("shift", "ctrl", "cmd", "alt", "opt")

    @Test
    fun `every SendKey key is a Mac supported key or modifier combination`() {
        val sendKeys = KeyKind.entries.mapNotNull { (it.action as? KeyAction.SendKey)?.key }
        assertTrue("应覆盖主要按键（当前 ${sendKeys.size} 个 SendKey）", sendKeys.size >= 15)

        KeyKind.entries.forEach { kind ->
            val action = kind.action
            if (action is KeyAction.SendKey) {
                assertEquals("${kind.name} 的便捷 key 应与 action 一致", action.key, kind.key)
                assertNull("${kind.name} 不应有 prompt 文字", kind.text)
                assertTrue("${kind.name} 的键名不应为空", action.key.isNotBlank())
                assertEquals("${kind.name} 的键名应小写", action.key, action.key.lowercase())

                val parts = action.key.split("+")
                val base = parts.last()
                assertTrue("${kind.name}：Mac Keyboard.keyCodes 不支持基础键 '$base'", base in macBaseKeys)
                parts.dropLast(1).forEach { modifier ->
                    assertTrue("${kind.name}：Mac press() 不识别修饰键 '$modifier'", modifier in macModifiers)
                }
            }
        }
    }

    @Test
    fun `comma and period are prompt text rather than key codes`() {
        val inserts = KeyKind.entries.filter { it.action is KeyAction.InsertText }
        assertEquals(listOf(KeyKind.COMMA, KeyKind.PERIOD), inserts)
        assertEquals(KeyAction.InsertText("，"), KeyKind.COMMA.action)
        assertEquals(KeyAction.InsertText("。"), KeyKind.PERIOD.action)
        assertEquals("，", KeyKind.COMMA.text)
        assertEquals("。", KeyKind.PERIOD.text)
        assertNull("逗号不能当 /api/key 发送", KeyKind.COMMA.key)
        assertNull("句号不能当 /api/key 发送", KeyKind.PERIOD.key)

        // 每个键至少有一条可执行的通道：要么 key，要么 text。
        KeyKind.entries.forEach { kind ->
            assertTrue("${kind.name} 既没有 key 也没有 text", kind.key != null || kind.text != null)
        }
    }

    @Test
    fun `key names stay aligned with iOS SideKeyKind`() {
        val iosKeys = mapOf(
            KeyKind.CMD_ENTER to "cmd+enter",
            KeyKind.BACKSPACE to "backspace",
            KeyKind.DELETE to "delete",
            KeyKind.ENTER to "enter",
            KeyKind.ESC to "esc",
            KeyKind.TAB to "tab",
            KeyKind.SPACE to "space",
            KeyKind.UP to "up",
            KeyKind.DOWN to "down",
            KeyKind.LEFT to "left",
            KeyKind.RIGHT to "right",
            KeyKind.ONE to "1",
            KeyKind.TWO to "2",
            KeyKind.THREE to "3",
            KeyKind.SHIFT_ENTER to "shift+enter",
        )
        iosKeys.forEach { (kind, expected) ->
            assertEquals("${kind.name} 对应 iOS 的按键名", expected, kind.key)
        }

        // Android 全按键面板补充的编辑类快捷键也必须是合法组合。
        assertEquals("cmd+a", KeyKind.CMD_A.key)
        assertEquals("cmd+c", KeyKind.CMD_C.key)
        assertEquals("cmd+v", KeyKind.CMD_V.key)
        assertEquals("ctrl+c", KeyKind.CTRL_C.key)
        assertEquals("shift+tab", KeyKind.SHIFT_TAB.key)
        assertEquals("4", KeyKind.FOUR.key)
    }

    @Test
    fun `catalog entries are unique and structurally valid`() {
        val payloads = KeyKind.entries.map { it.key ?: it.text }
        assertEquals("每个键的 key/text 应唯一", payloads.size, payloads.toSet().size)
        assertTrue(payloads.none { it.isNullOrBlank() })

        assertTrue(
            "符号、说明与无障碍文案都不能为空",
            KeyKind.entries.none { it.symbol.isBlank() || it.caption.isBlank() || it.accessibilityLabel.isBlank() },
        )
        assertEquals("allKeys 应为全部 entry", KeyKind.entries, KeyKind.allKeys)
        assertEquals("四个分组都应有按键", KeyGroup.entries.toSet(), KeyKind.entries.map { it.group }.toSet())
        assertEquals("quickKeys 不应有重复", KeyKind.quickKeys.size, KeyKind.quickKeys.toSet().size)
        assertTrue("quickKeys 必须是目录子集", KeyKind.quickKeys.all { it in KeyKind.entries })
        assertTrue(
            "quickKeys 应保留 iOS 主屏的逗号/⌘⏎/换行/退格",
            KeyKind.quickKeys.containsAll(
                listOf(KeyKind.COMMA, KeyKind.CMD_ENTER, KeyKind.SHIFT_ENTER, KeyKind.BACKSPACE),
            ),
        )
    }

    @Test
    fun `dispatch routes SendKey and InsertText to different callbacks`() {
        val keyCalls = mutableListOf<String>()
        val textCalls = mutableListOf<String>()

        KeyKind.CMD_ENTER.action.dispatch({ keyCalls += it }, { textCalls += it })
        KeyKind.COMMA.action.dispatch({ keyCalls += it }, { textCalls += it })
        KeyKind.PERIOD.action.dispatch({ keyCalls += it }, { textCalls += it })
        KeyKind.CMD_A.action.dispatch({ keyCalls += it }, { textCalls += it })

        assertEquals(listOf("cmd+enter", "cmd+a"), keyCalls)
        assertEquals(listOf("，", "。"), textCalls)
    }

    @Test
    fun `every key dispatches through exactly one channel`() {
        KeyKind.entries.forEach { kind ->
            val keys = mutableListOf<String>()
            val texts = mutableListOf<String>()
            kind.action.dispatch({ keys += it }, { texts += it })
            when (kind.action) {
                is KeyAction.SendKey -> {
                    assertEquals("${kind.name} 应走 /api/key", listOf(kind.action.key), keys)
                    assertTrue("${kind.name} 不应走 /api/prompt", texts.isEmpty())
                }

                is KeyAction.InsertText -> {
                    assertTrue("${kind.name} 不应走 /api/key", keys.isEmpty())
                    assertEquals("${kind.name} 应走 /api/prompt", listOf(kind.action.text), texts)
                }
            }
        }
    }
}
