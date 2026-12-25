package dev.backseat.android.feature.sync

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.backseat.android.data.InputWriteResult
import dev.backseat.android.feature.voicemode.VoiceEditorOps
import dev.backseat.android.ui.theme.backseatColors

/**
 * 统一规范化 Mac / Android 输入框文本：
 * - `\r\n` / `\r` 统一为 `\n`；
 * - 去掉 Chromium/contenteditable 偶发注入的零宽空格 `\u200B`；
 * - 仅含空白/换行（如空 contenteditable 返回 `"\n"`）归一化为 `""`。
 */
object MacInputSyncText {
    fun normalize(raw: String): String {
        val unified = raw
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .replace("\u200B", "")
        return if (unified.isBlank()) "" else unified
    }
}

data class SyncConflict(
    val localText: String,
    val remoteText: String,
    val remoteCursor: Int?,
)

data class InFlightWrite(
    val writeText: String,
    val writeRevision: Long,
    val baseText: String,
    val submit: Boolean,
    val force: Boolean,
)

data class EchoGuard(
    val expectedText: String,
    val previousText: String,
    val untilMs: Long,
)

data class WriteCommand(
    val text: String,
    val cursor: Int,
    val baseText: String?,
    val force: Boolean,
    val submit: Boolean,
    val revision: Long,
    val inFlight: InFlightWrite,
)

data class MacInputSyncState(
    val remoteText: String = "",
    val remoteCursor: Int? = null,
    val lastWsRev: Long = 0L,
    val readable: Boolean = true,
    val fetched: Boolean = false,
    val localValue: TextFieldValueSnapshot = TextFieldValueSnapshot.Empty,
    val baseText: String = "",
    val localRevision: Long = 0L,
    val inFlightWrite: InFlightWrite? = null,
    val pendingWrite: Boolean = false,
    val forceNextWrite: Boolean = false,
    val conflict: SyncConflict? = null,
    val echoGuard: EchoGuard? = null,
    val optimisticCursorUntilMs: Long = 0L,
    val localEmptyLineGuard: Pair<String, Int>? = null,
    val lastError: String? = null,
    val syncNote: String? = null,
) {
    /**
     * 当前是否存在尚未同步到 Mac 的本地文本改动。
     */
    val isDirty: Boolean
        get() = MacInputSyncText.normalize(localValue.text) != MacInputSyncText.normalize(baseText)

    val isSaving: Boolean
        get() = inFlightWrite != null

    val isComposing: Boolean
        get() = localValue.hasComposition

    /**
     * 策略 A 自动保存门控：
     * - 有未保存修改；
     * - 不处于中文 IME 拼音/选词组字态；
     * - 无待处理冲突、无在途写、无未处理的上次失败（避免死循环重试）。
     */
    val shouldAutoSave: Boolean
        get() = isDirty && !isComposing && conflict == null && !isSaving && lastError == null
}

/**
 * 纯 JVM 可测的 TextFieldValue 快照（零 Compose UI 运行时依赖）。
 */
data class TextFieldValueSnapshot(
    val text: String = "",
    val cursor: Int = 0,
    val selectionEnd: Int = cursor,
    val hasComposition: Boolean = false,
) {
    companion object {
        val Empty = TextFieldValueSnapshot(text = "", cursor = 0, selectionEnd = 0, hasComposition = false)
    }
}

/**
 * Mac ↔ Android 输入框双向同步纯状态机（零 Android/Compose 依赖，便于全面确定性单测）。
 */
object MacInputSyncEngine {
    const val ECHO_GUARD_MS = 900L
    const val OPTIMISTIC_CURSOR_MS = 500L
    const val OPTIMISTIC_KEY_CURSOR_MS = 250L

    fun onLocalValueChange(
        state: MacInputSyncState,
        nextValue: TextFieldValueSnapshot,
        nowMs: Long,
    ): MacInputSyncState {
        val clampedCursor = nextValue.cursor.coerceIn(0, nextValue.text.length)
        val clampedEnd = nextValue.selectionEnd.coerceIn(0, nextValue.text.length)
        val cleanNext = nextValue.copy(cursor = clampedCursor, selectionEnd = clampedEnd)
        val textChanged = cleanNext.text != state.localValue.text
        val selChanged = cleanNext.cursor != state.localValue.cursor ||
            cleanNext.selectionEnd != state.localValue.selectionEnd

        if (textChanged) {
            val normalizedNext = MacInputSyncText.normalize(cleanNext.text)
            val normalizedRemote = MacInputSyncText.normalize(state.remoteText)
            val convergedToRemote = state.fetched && state.readable && normalizedNext == normalizedRemote
            return state.copy(
                localValue = cleanNext,
                localRevision = state.localRevision + 1L,
                baseText = if (convergedToRemote && state.inFlightWrite == null) normalizedRemote else state.baseText,
                conflict = if (convergedToRemote) null else state.conflict,
                pendingWrite = if (state.inFlightWrite != null) true else state.pendingWrite,
                forceNextWrite = if (convergedToRemote) false else state.forceNextWrite,
                lastError = null,
                syncNote = null,
                localEmptyLineGuard = null,
            )
        }

        if (selChanged) {
            val emptyGuard = if (!state.isDirty && VoiceEditorOps.isOnEmptyLine(cleanNext.text, cleanNext.cursor)) {
                MacInputSyncText.normalize(cleanNext.text) to cleanNext.cursor
            } else if (state.isDirty) {
                state.localEmptyLineGuard
            } else {
                null
            }
            return state.copy(
                localValue = cleanNext,
                optimisticCursorUntilMs = if (!state.isDirty) nowMs + OPTIMISTIC_CURSOR_MS else state.optimisticCursorUntilMs,
                localEmptyLineGuard = emptyGuard,
            )
        }

        return if (cleanNext.hasComposition != state.localValue.hasComposition) {
            state.copy(localValue = cleanNext)
        } else {
            state
        }
    }

    fun onRemoteSnapshot(
        state: MacInputSyncState,
        ok: Boolean,
        rawText: String,
        cursor: Int?,
        wsRev: Long? = null,
        nowMs: Long,
    ): MacInputSyncState {
        // 过滤乱序到达的旧 WS 帧。
        if (wsRev != null && wsRev > 0L && wsRev < state.lastWsRev) {
            return state
        }
        val nextWsRev = if (wsRev != null && wsRev > state.lastWsRev) wsRev else state.lastWsRev

        if (!ok) {
            return state.copy(
                readable = false,
                fetched = true,
                lastWsRev = nextWsRev,
            )
        }

        val normalized = MacInputSyncText.normalize(rawText)
        val guard = state.echoGuard
        var nextGuard = guard
        if (guard != null) {
            if (nowMs >= guard.untilMs) {
                nextGuard = null
            } else {
                val expectedNorm = MacInputSyncText.normalize(guard.expectedText)
                val previousNorm = MacInputSyncText.normalize(guard.previousText)
                when {
                    // 确认回声已到达：提前解除保护窗。
                    normalized == expectedNorm -> nextGuard = null
                    // 仍在保护窗内且为旧文本回声：丢弃，避免把本地刚写入的内容覆写回去。
                    normalized == previousNorm -> return state.copy(
                        readable = true,
                        fetched = true,
                        lastWsRev = nextWsRev,
                    )
                    // 收到与预期和旧值都不同的全新远端编辑：立即解除保护窗并采纳。
                    else -> nextGuard = null
                }
            }
        }

        // 在途写期间只记录最新远端快照，绝不覆写本地编辑框。
        if (state.inFlightWrite != null) {
            return state.copy(
                readable = true,
                fetched = true,
                remoteText = normalized,
                remoteCursor = cursor,
                lastWsRev = nextWsRev,
                echoGuard = nextGuard,
            )
        }

        // 本地有未保存修改：检测双端是否同时偏离 baseText。
        if (state.isDirty) {
            val localNorm = MacInputSyncText.normalize(state.localValue.text)
            val baseNorm = MacInputSyncText.normalize(state.baseText)
            return when {
                // 两端自然收敛到同一文本：消除脏态与冲突。
                normalized == localNorm -> state.copy(
                    readable = true,
                    fetched = true,
                    remoteText = normalized,
                    remoteCursor = cursor,
                    baseText = normalized,
                    conflict = null,
                    forceNextWrite = false,
                    lastWsRev = nextWsRev,
                    echoGuard = nextGuard,
                )
                // 首次拉取且远端已发生变化（或编辑期间 Mac 端偏离了 baseText）：标冲突但不丢草稿。
                normalized != baseNorm -> state.copy(
                    readable = true,
                    fetched = true,
                    remoteText = normalized,
                    remoteCursor = cursor,
                    conflict = SyncConflict(
                        localText = state.localValue.text,
                        remoteText = normalized,
                        remoteCursor = cursor,
                    ),
                    lastWsRev = nextWsRev,
                    echoGuard = nextGuard,
                )
                else -> state.copy(
                    readable = true,
                    fetched = true,
                    remoteText = normalized,
                    remoteCursor = cursor,
                    lastWsRev = nextWsRev,
                    echoGuard = nextGuard,
                )
            }
        }

        // 本地干净：若正在拼音组字且文本没变化，不打断 IME 组合态。
        val currentTextNorm = MacInputSyncText.normalize(state.localValue.text)
        if (state.localValue.hasComposition && currentTextNorm == normalized) {
            return state.copy(
                readable = true,
                fetched = true,
                remoteText = normalized,
                remoteCursor = cursor,
                baseText = normalized,
                lastWsRev = nextWsRev,
                echoGuard = nextGuard,
            )
        }

        val prevCursor = state.localValue.cursor
        val sameText = currentTextNorm == normalized
        val keepOptimistic = nowMs < state.optimisticCursorUntilMs && sameText
        val suspiciousZeroOnEmptyLine = cursor == 0 &&
            sameText &&
            prevCursor > 0 &&
            VoiceEditorOps.isOnEmptyLine(normalized, prevCursor) &&
            state.localEmptyLineGuard == (normalized to prevCursor)
        val targetCursor = when {
            keepOptimistic || suspiciousZeroOnEmptyLine -> prevCursor.coerceIn(0, normalized.length)
            cursor != null -> cursor.coerceIn(0, normalized.length)
            sameText -> prevCursor.coerceIn(0, normalized.length)
            else -> normalized.length
        }
        val nextEmptyGuard = when {
            targetCursor > 0 && VoiceEditorOps.isOnEmptyLine(normalized, targetCursor) -> normalized to targetCursor
            !sameText || (cursor != null && cursor > 0) -> null
            else -> state.localEmptyLineGuard
        }

        val nextLocal = if (sameText && state.localValue.text == normalized && prevCursor == targetCursor && state.localValue.selectionEnd == targetCursor) {
            state.localValue
        } else {
            TextFieldValueSnapshot(
                text = normalized,
                cursor = targetCursor,
                selectionEnd = targetCursor,
                hasComposition = false,
            )
        }

        return state.copy(
            readable = true,
            fetched = true,
            remoteText = normalized,
            remoteCursor = cursor,
            baseText = normalized,
            localValue = nextLocal,
            conflict = null,
            lastWsRev = nextWsRev,
            echoGuard = nextGuard,
            localEmptyLineGuard = nextEmptyGuard,
        )
    }

    fun beginWrite(
        state: MacInputSyncState,
        submit: Boolean,
        force: Boolean = false,
        nowMs: Long,
    ): Pair<MacInputSyncState, WriteCommand?> {
        if (state.inFlightWrite != null) {
            return state.copy(
                pendingWrite = true,
                forceNextWrite = state.forceNextWrite || force,
            ) to null
        }
        val effectiveForce = force || state.forceNextWrite
        val text = state.localValue.text
        val cursor = state.localValue.cursor.coerceIn(0, text.length)
        val baseForCas = if (state.readable && !effectiveForce && !submit) state.baseText else null
        val inFlight = InFlightWrite(
            writeText = text,
            writeRevision = state.localRevision,
            baseText = state.baseText,
            submit = submit,
            force = effectiveForce,
        )
        val cmd = WriteCommand(
            text = text,
            cursor = cursor,
            baseText = baseForCas,
            force = effectiveForce,
            submit = submit,
            revision = state.localRevision,
            inFlight = inFlight,
        )
        val next = state.copy(
            inFlightWrite = inFlight,
            pendingWrite = false,
            forceNextWrite = false,
            lastError = null,
        )
        return next to cmd
    }

    fun onWriteResult(
        state: MacInputSyncState,
        cmd: WriteCommand,
        result: InputWriteResult,
        nowMs: Long,
    ): Pair<MacInputSyncState, Boolean> {
        if (result.conflict) {
            val remoteNorm = MacInputSyncText.normalize(result.text)
            return state.copy(
                inFlightWrite = null,
                pendingWrite = false,
                readable = true,
                fetched = true,
                remoteText = remoteNorm,
                remoteCursor = result.cursor,
                conflict = SyncConflict(
                    localText = state.localValue.text,
                    remoteText = remoteNorm,
                    remoteCursor = result.cursor,
                ),
                lastError = null,
                syncNote = "Mac 端内容已变化，请处理冲突",
            ) to false
        }

        if (!result.applied) {
            return state.copy(
                inFlightWrite = null,
                pendingWrite = false,
                readable = if (result.readable) true else state.readable,
                lastError = result.error?.takeIf { it.isNotBlank() } ?: "写入 Mac 输入框未生效，请检查焦点后重试",
                syncNote = null,
            ) to false
        }

        if (cmd.submit) {
            val hadNewEdit = state.localRevision > cmd.revision
            val guard = EchoGuard(
                expectedText = "",
                previousText = cmd.writeTextOrNormalized(),
                untilMs = nowMs + ECHO_GUARD_MS,
            )
            return state.copy(
                inFlightWrite = null,
                pendingWrite = hadNewEdit,
                remoteText = "",
                remoteCursor = 0,
                baseText = "",
                localValue = if (hadNewEdit) state.localValue else TextFieldValueSnapshot.Empty,
                conflict = null,
                echoGuard = guard,
                localEmptyLineGuard = null,
                lastError = null,
                syncNote = "已发送",
            ) to hadNewEdit
        }

        val writtenNorm = MacInputSyncText.normalize(cmd.text)
        val hasNewerLocalEdit = state.localRevision > cmd.revision || state.pendingWrite
        val echoPrev = cmd.inFlight.baseText
        val guard = EchoGuard(
            expectedText = writtenNorm,
            previousText = echoPrev,
            untilMs = nowMs + ECHO_GUARD_MS,
        )
        val nextBase = if (result.readable) MacInputSyncText.normalize(result.text) else writtenNorm
        val nextState = state.copy(
            inFlightWrite = null,
            pendingWrite = false,
            readable = if (result.readable) true else state.readable,
            remoteText = nextBase,
            remoteCursor = result.cursor ?: state.remoteCursor,
            baseText = if (hasNewerLocalEdit) writtenNorm else nextBase,
            conflict = null,
            echoGuard = guard,
            lastError = null,
            syncNote = if (hasNewerLocalEdit) "正在继续同步…" else if (result.verified) "✓ 已同步并校验" else "✓ 已同步",
        )
        val shouldFollowUp = hasNewerLocalEdit && nextState.isDirty && !nextState.isComposing
        return nextState to shouldFollowUp
    }

    fun onWriteException(
        state: MacInputSyncState,
        cmd: WriteCommand,
        message: String,
    ): MacInputSyncState {
        return state.copy(
            inFlightWrite = null,
            pendingWrite = false,
            lastError = "${if (cmd.submit) "发送" else "保存"}失败：${message.ifBlank { "网络错误" }}",
            syncNote = null,
        )
    }

    fun resolveUseRemote(state: MacInputSyncState): MacInputSyncState {
        val remoteNorm = state.conflict?.remoteText ?: state.remoteText
        val targetCursor = (state.conflict?.remoteCursor ?: state.remoteCursor ?: remoteNorm.length)
            .coerceIn(0, remoteNorm.length)
        return state.copy(
            remoteText = remoteNorm,
            baseText = remoteNorm,
            localValue = TextFieldValueSnapshot(text = remoteNorm, cursor = targetCursor, selectionEnd = targetCursor),
            conflict = null,
            pendingWrite = false,
            forceNextWrite = false,
            lastError = null,
            syncNote = "已采用电脑内容",
            localEmptyLineGuard = null,
        )
    }

    fun resolveForceLocal(state: MacInputSyncState): MacInputSyncState =
        state.copy(
            conflict = null,
            forceNextWrite = true,
            lastError = null,
            syncNote = "正在覆盖电脑内容…",
        )

    fun onManualRefreshAccepted(state: MacInputSyncState): MacInputSyncState {
        val targetCursor = (state.remoteCursor ?: state.remoteText.length).coerceIn(0, state.remoteText.length)
        return state.copy(
            baseText = state.remoteText,
            localValue = TextFieldValueSnapshot(
                text = state.remoteText,
                cursor = targetCursor,
                selectionEnd = targetCursor,
            ),
            conflict = null,
            pendingWrite = false,
            forceNextWrite = false,
            echoGuard = null,
            lastError = null,
            syncNote = null,
            localEmptyLineGuard = null,
        )
    }

    fun onLocalOptimisticKey(
        state: MacInputSyncState,
        nextValue: TextFieldValueSnapshot,
        updateText: Boolean,
        nowMs: Long,
        echoPrevText: String = state.remoteText,
    ): MacInputSyncState {
        val normNext = MacInputSyncText.normalize(nextValue.text)
        val emptyGuard = if (VoiceEditorOps.isOnEmptyLine(normNext, nextValue.cursor)) {
            normNext to nextValue.cursor.coerceIn(0, normNext.length)
        } else {
            null
        }
        return if (updateText) {
            state.copy(
                localValue = nextValue,
                remoteText = normNext,
                baseText = normNext,
                optimisticCursorUntilMs = nowMs + OPTIMISTIC_KEY_CURSOR_MS,
                echoGuard = EchoGuard(
                    expectedText = normNext,
                    previousText = echoPrevText,
                    untilMs = nowMs + 350L,
                ),
                localEmptyLineGuard = emptyGuard,
            )
        } else {
            state.copy(
                localValue = nextValue,
                optimisticCursorUntilMs = nowMs + 220L,
                localEmptyLineGuard = emptyGuard,
            )
        }
    }

    private fun WriteCommand.writeTextOrNormalized(): String = MacInputSyncText.normalize(text)
}

/**
 * 双端冲突提示条（复用在纯语音模式自由编辑卡与 Mac 输入框抽屉/子页）：
 * 横向并排两颗按钮「采用电脑」「用本地覆盖」，不堆成长列。
 */
@Composable
fun SyncConflictBanner(
    remoteText: String,
    onUseRemote: () -> Unit,
    onForceLocal: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.backseatColors
    val preview = remoteText.replace('\n', ' ').trim().ifEmpty { "（已清空）" }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = colors.warn.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, colors.warn.copy(alpha = 0.45f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "电脑端内容已变化，已暂停自动保存以保护双方改动",
                color = colors.warnText,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "电脑当前：$preview",
                color = colors.text2,
                fontSize = 11.5.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onUseRemote,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, colors.line),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.text),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(34.dp),
                ) {
                    Text("采用电脑", fontSize = 12.sp, maxLines = 1)
                }
                Button(
                    onClick = onForceLocal,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accentFill,
                        contentColor = Color.White,
                    ),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(34.dp),
                ) {
                    Text("用本地覆盖", fontSize = 12.sp, maxLines = 1)
                }
            }
        }
    }
}
