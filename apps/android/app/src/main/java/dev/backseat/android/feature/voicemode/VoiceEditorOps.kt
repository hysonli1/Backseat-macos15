package dev.backseat.android.feature.voicemode

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

/**
 * 纯语音模式自由编辑器的本地按键与光标移动纯函数（无 Android 依赖，便于 JVM 单测）。
 */
internal object VoiceEditorOps {

    /** 向左移动光标 1 个字符（若有选区则折叠到选区开头）。 */
    fun moveLeft(value: TextFieldValue): TextFieldValue {
        val sel = value.selection
        val target = if (!sel.collapsed) {
            sel.min
        } else {
            (sel.start - 1).coerceAtLeast(0)
        }
        return value.copy(selection = TextRange(target))
    }

    /** 向右移动光标 1 个字符（若有选区则折叠到选区末尾）。 */
    fun moveRight(value: TextFieldValue): TextFieldValue {
        val len = value.text.length
        val sel = value.selection
        val target = if (!sel.collapsed) {
            sel.max
        } else {
            (sel.start + 1).coerceAtMost(len)
        }
        return value.copy(selection = TextRange(target))
    }

    /** 在多行文本中向上/向下移动一行，尽量保持同一列偏移。 */
    fun moveVertically(value: TextFieldValue, down: Boolean): TextFieldValue {
        val text = value.text
        val pos = (if (down) value.selection.max else value.selection.min).coerceIn(0, text.length)
        val lineStart = text.lastIndexOf('\n', (pos - 1).coerceAtLeast(0))
            .let { if (pos == 0 || it == -1) 0 else it + 1 }
        val col = (pos - lineStart).coerceAtLeast(0)

        if (!down) {
            if (lineStart == 0) return value.copy(selection = TextRange(0))
            val prevLineEnd = lineStart - 1
            val prevLineStart = text.lastIndexOf('\n', (prevLineEnd - 1).coerceAtLeast(0))
                .let { if (prevLineEnd == 0 || it == -1) 0 else it + 1 }
            val prevLen = (prevLineEnd - prevLineStart).coerceAtLeast(0)
            return value.copy(selection = TextRange(prevLineStart + col.coerceAtMost(prevLen)))
        } else {
            val lineEnd = text.indexOf('\n', pos).let { if (it == -1) text.length else it }
            if (lineEnd >= text.length) return value.copy(selection = TextRange(text.length))
            val nextLineStart = lineEnd + 1
            val nextLineEnd = text.indexOf('\n', nextLineStart).let { if (it == -1) text.length else it }
            val nextLen = (nextLineEnd - nextLineStart).coerceAtLeast(0)
            return value.copy(selection = TextRange(nextLineStart + col.coerceAtMost(nextLen)))
        }
    }

    /** 基于真实 TextLayoutResult 的视觉行上下移（无软折行信息时自动退化为硬换行 moveVertically）。 */
    fun moveVerticallyVisual(
        value: TextFieldValue,
        layout: TextLayoutResult?,
        down: Boolean,
    ): TextFieldValue {
        if (layout == null || value.text.isEmpty()) return moveVertically(value, down)
        val len = value.text.length
        val pos = (if (down) value.selection.max else value.selection.min).coerceIn(0, len)
        val currentLine = layout.getLineForOffset(pos)
        val targetLine = if (down) currentLine + 1 else currentLine - 1
        if (targetLine < 0) return value.copy(selection = TextRange(0))
        if (targetLine >= layout.lineCount) return value.copy(selection = TextRange(len))
        val x = layout.getCursorRect(pos).left
        val y = (layout.getLineTop(targetLine) + layout.getLineBottom(targetLine)) / 2f
        val nextOffset = layout.getOffsetForPosition(Offset(x, y)).coerceIn(0, len)
        return value.copy(selection = TextRange(nextOffset))
    }

    /** 在当前光标/选区处插入一段文字，并把光标放到插入文字末尾。 */
    fun insertText(value: TextFieldValue, insert: String): TextFieldValue {
        val text = value.text
        val start = value.selection.min.coerceIn(0, text.length)
        val end = value.selection.max.coerceIn(0, text.length)
        val nextText = buildString(text.length - (end - start) + insert.length) {
            append(text, 0, start)
            append(insert)
            append(text, end, text.length)
        }
        val nextCursor = start + insert.length
        return TextFieldValue(text = nextText, selection = TextRange(nextCursor))
    }

    /** 向前删除（Backspace）。 */
    fun backspace(value: TextFieldValue): TextFieldValue {
        val text = value.text
        val start = value.selection.min.coerceIn(0, text.length)
        val end = value.selection.max.coerceIn(0, text.length)
        if (start != end) {
            return TextFieldValue(
                text = text.removeRange(start, end),
                selection = TextRange(start),
            )
        }
        if (start == 0) return value
        val nextText = text.removeRange(start - 1, start)
        return TextFieldValue(text = nextText, selection = TextRange(start - 1))
    }

    /** 向后删除（Forward Delete）。 */
    fun forwardDelete(value: TextFieldValue): TextFieldValue {
        val text = value.text
        val start = value.selection.min.coerceIn(0, text.length)
        val end = value.selection.max.coerceIn(0, text.length)
        if (start != end) {
            return TextFieldValue(
                text = text.removeRange(start, end),
                selection = TextRange(start),
            )
        }
        if (end >= text.length) return value
        val nextText = text.removeRange(end, end + 1)
        return TextFieldValue(text = nextText, selection = TextRange(end))
    }

    /**
     * 判断偏移 [offset] 是否落在非首行的空行上（例如连续换行 `\n\n`、文末 `\n` 后，或仅含零宽空格 `\u200b` 的空行）。
     * 用于防御 Electron/Chromium 光标落到空行时 AX 误报 `cursor == 0` 把平板光标拉回第一行开头。
     */
    fun isOnEmptyLine(text: String, offset: Int): Boolean {
        if (text.isEmpty()) return false
        val pos = offset.coerceIn(0, text.length)
        if (pos == 0) return false
        val lineStart = text.lastIndexOf('\n', pos - 1).let { if (it == -1) 0 else it + 1 }
        if (lineStart == 0) return false
        val lineEnd = text.indexOf('\n', lineStart).let { if (it == -1) text.length else it }
        val lineContent = text.substring(lineStart, lineEnd)
        return lineContent.all { it == '\u200b' || it == '\r' }
    }
}
