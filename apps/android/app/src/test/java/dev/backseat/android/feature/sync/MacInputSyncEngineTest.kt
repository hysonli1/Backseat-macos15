package dev.backseat.android.feature.sync

import dev.backseat.android.data.InputWriteResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MacInputSyncEngineTest {

    @Test
    fun `normalize unifies line endings strips ZWSP and collapses whitespace only`() {
        assertEquals("", MacInputSyncText.normalize(""))
        assertEquals("", MacInputSyncText.normalize("\n"))
        assertEquals("", MacInputSyncText.normalize("  \r\n\t\u200B  "))
        assertEquals("a\nb\nc", MacInputSyncText.normalize("a\r\nb\r\u200Bc"))
    }

    @Test
    fun `initial remote pull populates local editor and marks clean`() {
        val next = MacInputSyncEngine.onRemoteSnapshot(
            state = MacInputSyncState(),
            ok = true,
            rawText = "你好\r\n世界",
            cursor = 2,
            wsRev = 1L,
            nowMs = 100L,
        )
        assertTrue(next.fetched)
        assertTrue(next.readable)
        assertEquals("你好\n世界", next.remoteText)
        assertEquals("你好\n世界", next.baseText)
        assertEquals("你好\n世界", next.localValue.text)
        assertEquals(2, next.localValue.cursor)
        assertFalse(next.isDirty)
        assertNull(next.conflict)
    }

    @Test
    fun `local edit anchors baseText and enables autoSave when idle`() {
        val synced = MacInputSyncEngine.onRemoteSnapshot(MacInputSyncState(), true, "abc", 3, 1L, 100L)
        val edited = MacInputSyncEngine.onLocalValueChange(
            synced,
            TextFieldValueSnapshot(text = "abcd", cursor = 4),
            nowMs = 200L,
        )
        assertTrue(edited.isDirty)
        assertEquals("abc", edited.baseText)
        assertEquals(1L, edited.localRevision)
        assertTrue(edited.shouldAutoSave)
    }

    @Test
    fun `in-flight write typing does not lose characters and triggers follow-up write`() {
        val s0 = MacInputSyncEngine.onRemoteSnapshot(MacInputSyncState(), true, "hello", 5, 1L, 100L)
        val s1 = MacInputSyncEngine.onLocalValueChange(s0, TextFieldValueSnapshot("hello world", 11), 200L)
        val (s2, cmd) = MacInputSyncEngine.beginWrite(s1, submit = false, nowMs = 300L)
        assertNotNull(cmd)
        assertEquals("hello", cmd!!.baseText)
        assertEquals("hello world", cmd.text)
        assertTrue(s2.isSaving)

        // 写请求尚未返回时，用户又追加了 "!"
        val s3 = MacInputSyncEngine.onLocalValueChange(s2, TextFieldValueSnapshot("hello world!", 12), 350L)
        assertTrue(s3.pendingWrite)
        assertEquals(2L, s3.localRevision)

        // 即使期间到达旧快照 "hello"，也不能覆盖正在编辑的本地内容
        val s4 = MacInputSyncEngine.onRemoteSnapshot(s3, true, "hello", 5, 2L, 380L)
        assertEquals("hello world!", s4.localValue.text)

        // 第一次写入返回成功，状态机必须保持 dirty 并请求续写最新文本
        val (s5, shouldFollowUp) = MacInputSyncEngine.onWriteResult(
            state = s4,
            cmd = cmd,
            result = InputWriteResult(ok = true, applied = true, verified = true, readable = true, text = "hello world", cursor = 11),
            nowMs = 420L,
        )
        assertTrue(shouldFollowUp)
        assertTrue(s5.isDirty)
        assertEquals("hello world", s5.baseText)
        assertEquals("hello world!", s5.localValue.text)

        // 发起第二次续写，baseText 已更新为 "hello world"
        val (_, cmd2) = MacInputSyncEngine.beginWrite(s5, submit = false, nowMs = 430L)
        assertNotNull(cmd2)
        assertEquals("hello world", cmd2!!.baseText)
        assertEquals("hello world!", cmd2.text)
    }

    @Test
    fun `second beginWrite during in-flight queues pendingWrite without dropping`() {
        val s0 = MacInputSyncEngine.onRemoteSnapshot(MacInputSyncState(), true, "a", 1, 1L, 100L)
        val s1 = MacInputSyncEngine.onLocalValueChange(s0, TextFieldValueSnapshot("ab", 2), 150L)
        val (s2, cmd1) = MacInputSyncEngine.beginWrite(s1, submit = false, nowMs = 200L)
        assertNotNull(cmd1)
        val (s3, cmd2) = MacInputSyncEngine.beginWrite(s2, submit = false, nowMs = 210L)
        assertNull(cmd2)
        assertTrue(s3.pendingWrite)
    }

    @Test
    fun `echo guard drops stale previousText clears on expectedText and accepts brand new remote edit`() {
        val s0 = MacInputSyncEngine.onRemoteSnapshot(MacInputSyncState(), true, "old", 3, 1L, 100L)
        val s1 = MacInputSyncEngine.onLocalValueChange(s0, TextFieldValueSnapshot("new", 3), 200L)
        val (s2, cmd) = MacInputSyncEngine.beginWrite(s1, submit = false, nowMs = 250L)
        val (s3, followUp) = MacInputSyncEngine.onWriteResult(
            state = s2,
            cmd = cmd!!,
            result = InputWriteResult(ok = true, applied = true, verified = true, readable = true, text = "new", cursor = 3),
            nowMs = 300L,
        )
        assertFalse(followUp)
        assertFalse(s3.isDirty)
        assertNotNull(s3.echoGuard)

        // 旧文本回声到达：保护窗内必须丢弃
        val afterStale = MacInputSyncEngine.onRemoteSnapshot(s3, true, "old", 3, 2L, 500L)
        assertEquals("new", afterStale.localValue.text)
        assertEquals("new", afterStale.remoteText)

        // 确认回声到达：提前清除保护窗
        val afterAck = MacInputSyncEngine.onRemoteSnapshot(afterStale, true, "new", 3, 3L, 550L)
        assertNull(afterAck.echoGuard)
        assertEquals("new", afterAck.localValue.text)

        // 再次写完后，Mac 紧接着产生全新第三版文本 "mac-newer"：必须立刻放行同步
        val afterNew = MacInputSyncEngine.onRemoteSnapshot(s3, true, "mac-newer", 9, 4L, 500L)
        assertNull(afterNew.echoGuard)
        assertEquals("mac-newer", afterNew.localValue.text)
        assertEquals("mac-newer", afterNew.baseText)
    }

    @Test
    fun `echo guard expires after window and allows genuine rollback to old text`() {
        val s0 = MacInputSyncEngine.onRemoteSnapshot(MacInputSyncState(), true, "old", 3, 1L, 100L)
        val s1 = MacInputSyncEngine.onLocalValueChange(s0, TextFieldValueSnapshot("new", 3), 200L)
        val (s2, cmd) = MacInputSyncEngine.beginWrite(s1, submit = false, nowMs = 250L)
        val (s3, _) = MacInputSyncEngine.onWriteResult(
            s2,
            cmd!!,
            InputWriteResult(ok = true, applied = true, verified = true, readable = true, text = "new", cursor = 3),
            nowMs = 300L,
        )
        val afterExpire = MacInputSyncEngine.onRemoteSnapshot(s3, true, "old", 3, 2L, 300L + MacInputSyncEngine.ECHO_GUARD_MS)
        assertNull(afterExpire.echoGuard)
        assertEquals("old", afterExpire.localValue.text)
    }

    @Test
    fun `concurrent divergence triggers client conflict and pauses autoSave`() {
        val s0 = MacInputSyncEngine.onRemoteSnapshot(MacInputSyncState(), true, "base", 4, 1L, 100L)
        val s1 = MacInputSyncEngine.onLocalValueChange(s0, TextFieldValueSnapshot("phone", 5), 200L)
        val s2 = MacInputSyncEngine.onRemoteSnapshot(s1, true, "mac", 3, 2L, 300L)

        assertNotNull(s2.conflict)
        assertEquals("phone", s2.conflict!!.localText)
        assertEquals("mac", s2.conflict!!.remoteText)
        assertEquals("phone", s2.localValue.text)
        assertFalse(s2.shouldAutoSave)
    }

    @Test
    fun `both sides converging to same text clears dirty and conflict automatically`() {
        val s0 = MacInputSyncEngine.onRemoteSnapshot(MacInputSyncState(), true, "base", 4, 1L, 100L)
        val s1 = MacInputSyncEngine.onLocalValueChange(s0, TextFieldValueSnapshot("same", 4), 200L)
        val s2 = MacInputSyncEngine.onRemoteSnapshot(s1, true, "other", 5, 2L, 250L)
        assertNotNull(s2.conflict)

        val s3 = MacInputSyncEngine.onRemoteSnapshot(s2, true, "same", 4, 3L, 300L)
        assertNull(s3.conflict)
        assertFalse(s3.isDirty)
        assertEquals("same", s3.baseText)
    }

    @Test
    fun `server CAS conflict preserves local draft and exposes remoteText`() {
        val s0 = MacInputSyncEngine.onRemoteSnapshot(MacInputSyncState(), true, "base", 4, 1L, 100L)
        val s1 = MacInputSyncEngine.onLocalValueChange(s0, TextFieldValueSnapshot("phone", 5), 200L)
        val (s2, cmd) = MacInputSyncEngine.beginWrite(s1, submit = false, nowMs = 300L)
        val (s3, followUp) = MacInputSyncEngine.onWriteResult(
            state = s2,
            cmd = cmd!!,
            result = InputWriteResult(ok = true, applied = false, conflict = true, readable = true, text = "mac-edit", cursor = 8),
            nowMs = 350L,
        )
        assertFalse(followUp)
        assertFalse(s3.isSaving)
        assertEquals("phone", s3.localValue.text)
        assertNotNull(s3.conflict)
        assertEquals("mac-edit", s3.conflict!!.remoteText)
        assertFalse(s3.shouldAutoSave)
    }

    @Test
    fun `resolveUseRemote adopts remote and resolveForceLocal sets force flag`() {
        val conflicted = MacInputSyncEngine.onRemoteSnapshot(
            MacInputSyncEngine.onLocalValueChange(
                MacInputSyncEngine.onRemoteSnapshot(MacInputSyncState(), true, "base", 4, 1L, 100L),
                TextFieldValueSnapshot("phone", 5),
                200L,
            ),
            true,
            "mac",
            2,
            2L,
            300L,
        )
        assertNotNull(conflicted.conflict)

        val usedRemote = MacInputSyncEngine.resolveUseRemote(conflicted)
        assertNull(usedRemote.conflict)
        assertFalse(usedRemote.isDirty)
        assertEquals("mac", usedRemote.localValue.text)
        assertEquals(2, usedRemote.localValue.cursor)

        val forced = MacInputSyncEngine.resolveForceLocal(conflicted)
        assertNull(forced.conflict)
        assertTrue(forced.forceNextWrite)
        val (_, cmd) = MacInputSyncEngine.beginWrite(forced, submit = false, nowMs = 400L)
        assertTrue(cmd!!.force)
        assertNull(cmd.baseText)
    }

    @Test
    fun `unapplied write keeps local draft and pauses autoSave until user retries or edits`() {
        val s0 = MacInputSyncEngine.onRemoteSnapshot(MacInputSyncState(), true, "base", 4, 1L, 100L)
        val s1 = MacInputSyncEngine.onLocalValueChange(s0, TextFieldValueSnapshot("draft", 5), 200L)
        val (s2, cmd) = MacInputSyncEngine.beginWrite(s1, submit = false, nowMs = 250L)
        val (s3, followUp) = MacInputSyncEngine.onWriteResult(
            state = s2,
            cmd = cmd!!,
            result = InputWriteResult(ok = true, applied = false, verified = false, readable = true, text = "base", error = "写入未生效"),
            nowMs = 300L,
        )
        assertFalse(followUp)
        assertEquals("draft", s3.localValue.text)
        assertEquals("base", s3.baseText)
        assertEquals("写入未生效", s3.lastError)
        assertFalse(s3.shouldAutoSave)
    }

    @Test
    fun `write exception keeps local draft and clears inFlight`() {
        val s0 = MacInputSyncEngine.onRemoteSnapshot(MacInputSyncState(), true, "base", 4, 1L, 100L)
        val s1 = MacInputSyncEngine.onLocalValueChange(s0, TextFieldValueSnapshot("draft", 5), 200L)
        val (s2, cmd) = MacInputSyncEngine.beginWrite(s1, submit = false, nowMs = 250L)
        val s3 = MacInputSyncEngine.onWriteException(s2, cmd!!, "连接超时")
        assertFalse(s3.isSaving)
        assertEquals("draft", s3.localValue.text)
        assertTrue(s3.lastError!!.contains("连接超时"))
        assertFalse(s3.shouldAutoSave)
    }

    @Test
    fun `unreadable Mac keeps local draft and sends null baseText without CAS conflict`() {
        val s0 = MacInputSyncEngine.onLocalValueChange(MacInputSyncState(), TextFieldValueSnapshot("blind", 5), 100L)
        val s1 = MacInputSyncEngine.onRemoteSnapshot(s0, ok = false, rawText = "", cursor = null, wsRev = 1L, nowMs = 150L)
        assertFalse(s1.readable)
        assertEquals("blind", s1.localValue.text)
        assertNull(s1.conflict)
        val (_, cmd) = MacInputSyncEngine.beginWrite(s1, submit = false, nowMs = 200L)
        assertNull(cmd!!.baseText)
    }

    @Test
    fun `out-of-order websocket frame with smaller rev is ignored`() {
        val s0 = MacInputSyncEngine.onRemoteSnapshot(MacInputSyncState(), true, "v10", 3, 10L, 100L)
        val s1 = MacInputSyncEngine.onRemoteSnapshot(s0, true, "v9", 2, 9L, 150L)
        assertEquals("v10", s1.localValue.text)
        assertEquals(10L, s1.lastWsRev)
    }

    @Test
    fun `IME composition pauses autoSave and avoids clobbering composition on identical remote snapshot`() {
        val s0 = MacInputSyncEngine.onRemoteSnapshot(MacInputSyncState(), true, "你好", 2, 1L, 100L)
        val composing = MacInputSyncEngine.onLocalValueChange(
            s0,
            TextFieldValueSnapshot(text = "你好nihao", cursor = 7, hasComposition = true),
            nowMs = 200L,
        )
        assertTrue(composing.isDirty)
        assertTrue(composing.isComposing)
        assertFalse(composing.shouldAutoSave)

        // 干净态 + 组字中收到相同文本，保留 hasComposition
        val cleanComposing = s0.copy(localValue = s0.localValue.copy(hasComposition = true))
        val afterSameRemote = MacInputSyncEngine.onRemoteSnapshot(cleanComposing, true, "你好", 2, 2L, 250L)
        assertTrue(afterSameRemote.localValue.hasComposition)
    }

    @Test
    fun `empty line suspicious zero cursor is blocked while optimistic guard matches`() {
        val text = "第一行\n\n第三行"
        val emptyLineOffset = 4
        // 路径 A：远端快照把光标放到空行，后续收到假 0 必须被挡住
        val remoteAtEmpty = MacInputSyncEngine.onRemoteSnapshot(MacInputSyncState(), true, text, emptyLineOffset, 1L, 100L)
        val afterFakeZeroA = MacInputSyncEngine.onRemoteSnapshot(remoteAtEmpty, true, text, 0, 2L, 1000L)
        assertEquals(emptyLineOffset, afterFakeZeroA.localValue.cursor)

        // 路径 B：本地从 0 移到空行，超过乐观窗后收到假 0 仍必须被挡住
        val remoteAtStart = MacInputSyncEngine.onRemoteSnapshot(MacInputSyncState(), true, text, 0, 1L, 100L)
        val movedLocally = MacInputSyncEngine.onLocalValueChange(remoteAtStart, TextFieldValueSnapshot(text, emptyLineOffset), 150L)
        val afterFakeZeroB = MacInputSyncEngine.onRemoteSnapshot(movedLocally, true, text, 0, 2L, 1000L)
        assertEquals(emptyLineOffset, afterFakeZeroB.localValue.cursor)
    }

    @Test
    fun `deleting entire text marks dirty and syncs empty string cleanly`() {
        val s0 = MacInputSyncEngine.onRemoteSnapshot(MacInputSyncState(), true, "abc", 3, 1L, 100L)
        val s1 = MacInputSyncEngine.onLocalValueChange(s0, TextFieldValueSnapshot("", 0), 200L)
        assertTrue(s1.isDirty)
        assertTrue(s1.shouldAutoSave)
        val (s2, cmd) = MacInputSyncEngine.beginWrite(s1, submit = false, nowMs = 300L)
        assertEquals("", cmd!!.text)
        val (s3, _) = MacInputSyncEngine.onWriteResult(
            s2,
            cmd,
            InputWriteResult(ok = true, applied = true, verified = true, readable = true, text = "", cursor = 0),
            nowMs = 350L,
        )
        assertFalse(s3.isDirty)
        assertEquals("", s3.remoteText)
    }

    @Test
    fun `submit clears editor and suppresses stale non-empty echo`() {
        val s0 = MacInputSyncEngine.onRemoteSnapshot(MacInputSyncState(), true, "hi", 2, 1L, 100L)
        val s1 = MacInputSyncEngine.onLocalValueChange(s0, TextFieldValueSnapshot("hello", 5), 200L)
        val (s2, cmd) = MacInputSyncEngine.beginWrite(s1, submit = true, nowMs = 250L)
        val (s3, followUp) = MacInputSyncEngine.onWriteResult(
            s2,
            cmd!!,
            InputWriteResult(ok = true, applied = true, verified = true, readable = true, text = "hello", cursor = 5),
            nowMs = 300L,
        )
        assertFalse(followUp)
        assertEquals("", s3.localValue.text)
        assertEquals("已发送", s3.syncNote)

        val afterStale = MacInputSyncEngine.onRemoteSnapshot(s3, true, "hello", 5, 2L, 500L)
        assertEquals("", afterStale.localValue.text)
    }

    @Test
    fun `manual refresh discards local dirty edit and conflict`() {
        val s0 = MacInputSyncEngine.onRemoteSnapshot(MacInputSyncState(), true, "base", 4, 1L, 100L)
        val s1 = MacInputSyncEngine.onLocalValueChange(s0, TextFieldValueSnapshot("phone", 5), 200L)
        val s2 = MacInputSyncEngine.onRemoteSnapshot(s1, true, "mac", 3, 2L, 250L)
        assertNotNull(s2.conflict)
        val s3 = MacInputSyncEngine.onManualRefreshAccepted(s2)
        assertNull(s3.conflict)
        assertFalse(s3.isDirty)
        val s4 = MacInputSyncEngine.onRemoteSnapshot(s3, true, "mac", 3, 3L, 300L)
        assertEquals("mac", s4.localValue.text)
    }

    @Test
    fun `reverting local edit back to remote text clears dirty and conflict`() {
        val s0 = MacInputSyncEngine.onRemoteSnapshot(MacInputSyncState(), true, "base", 4, 1L, 100L)
        val s1 = MacInputSyncEngine.onLocalValueChange(s0, TextFieldValueSnapshot("phone", 5), 200L)
        val s2 = MacInputSyncEngine.onLocalValueChange(s1, TextFieldValueSnapshot("base", 4), 250L)
        assertFalse(s2.isDirty)
        assertNull(s2.conflict)
    }
}
