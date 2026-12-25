package dev.backseat.android.feature.voicemode

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceEditorOpsTest {

    @Test
    fun `move left and right handle boundaries and selection collapse`() {
        val start = TextFieldValue("你好世界", TextRange(0))
        assertEquals(TextRange(0), VoiceEditorOps.moveLeft(start).selection)
        assertEquals(TextRange(1), VoiceEditorOps.moveRight(start).selection)

        val selected = TextFieldValue("你好世界", TextRange(1, 3))
        assertEquals(TextRange(1), VoiceEditorOps.moveLeft(selected).selection)
        assertEquals(TextRange(3), VoiceEditorOps.moveRight(selected).selection)

        val end = TextFieldValue("你好世界", TextRange(4))
        assertEquals(TextRange(4), VoiceEditorOps.moveRight(end).selection)
    }

    @Test
    fun `move vertically preserves column and clamps to line length`() {
        val text = "第一行很长\n短\n第三行较长内容"
        // 在第 1 行第 4 列 ('长' 前)
        val row1 = TextFieldValue(text, TextRange(4))
        // 下移到第 2 行 "短"，长度 1，应 clamp 到 6+1 = 7
        val row2 = VoiceEditorOps.moveVertically(row1, down = true)
        assertEquals(TextRange(7), row2.selection)
        // 从第 2 行末尾 (col=1) 下移到第 3 行 col=1 -> 8+1 = 9
        val row3 = VoiceEditorOps.moveVertically(row2, down = true)
        assertEquals(TextRange(9), row3.selection)
        // 从第 3 行再下移应停在文末
        val end = VoiceEditorOps.moveVertically(row3, down = true)
        assertEquals(TextRange(text.length), end.selection)
        // 从第 1 行上移应停在文首
        val top = VoiceEditorOps.moveVertically(row1, down = false)
        assertEquals(TextRange(0), top.selection)
    }

    @Test
    fun `insert backspace and forward delete edit at cursor cleanly`() {
        val base = TextFieldValue("甲乙丙", TextRange(1))
        val inserted = VoiceEditorOps.insertText(base, "，")
        assertEquals("甲，乙丙", inserted.text)
        assertEquals(TextRange(2), inserted.selection)

        val back = VoiceEditorOps.backspace(inserted)
        assertEquals("甲乙丙", back.text)
        assertEquals(TextRange(1), back.selection)

        val fwd = VoiceEditorOps.forwardDelete(back)
        assertEquals("甲丙", fwd.text)
        assertEquals(TextRange(1), fwd.selection)

        val sel = TextFieldValue("甲乙丙丁", TextRange(1, 3))
        val cleared = VoiceEditorOps.forwardDelete(sel)
        assertEquals("甲丁", cleared.text)
        assertEquals(TextRange(1), cleared.selection)
    }

    @Test
    fun `move vertically visual falls back to hard newlines when layout is null`() {
        val base = TextFieldValue("第一行\n第二行", TextRange(2))
        assertEquals(
            VoiceEditorOps.moveVertically(base, down = true),
            VoiceEditorOps.moveVerticallyVisual(base, layout = null, down = true),
        )
        assertEquals(
            VoiceEditorOps.moveVertically(base, down = false),
            VoiceEditorOps.moveVerticallyVisual(base, layout = null, down = false),
        )
    }

    @Test
    fun `isOnEmptyLine detects blank lines including trailing newline and zero-width space`() {
        val midEmpty = "第一行\n\n第三行"
        assertTrue(VoiceEditorOps.isOnEmptyLine(midEmpty, 4))
        assertFalse(VoiceEditorOps.isOnEmptyLine(midEmpty, 0))
        assertFalse(VoiceEditorOps.isOnEmptyLine(midEmpty, 2))
        assertFalse(VoiceEditorOps.isOnEmptyLine(midEmpty, 5))

        val trailingEmpty = "第一行\n"
        assertTrue(VoiceEditorOps.isOnEmptyLine(trailingEmpty, 4))

        val zwspEmpty = "第一行\n\u200b\n第三行"
        assertTrue(VoiceEditorOps.isOnEmptyLine(zwspEmpty, 4))
        assertTrue(VoiceEditorOps.isOnEmptyLine(zwspEmpty, 5))

        val firstLineEmpty = "\n第二行"
        assertFalse(VoiceEditorOps.isOnEmptyLine(firstLineEmpty, 0))
    }
}
