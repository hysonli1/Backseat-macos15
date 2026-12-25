package dev.backseat.android.feature.keys

import android.os.SystemClock
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.backseat.android.data.AppSettings
import dev.backseat.android.data.BackseatApi
import dev.backseat.android.data.InputSocketClient
import dev.backseat.android.data.InputSocketProtocol
import dev.backseat.android.data.InputSocketState
import dev.backseat.android.feature.sync.MacInputSyncEngine
import dev.backseat.android.feature.sync.MacInputSyncState
import dev.backseat.android.feature.sync.SyncConflictBanner
import dev.backseat.android.feature.sync.TextFieldValueSnapshot
import dev.backseat.android.ui.theme.backseatColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Mac 输入框同步面板的四个操作（GET / POST `/api/input`）。
 */
enum class MacInputAction(val label: String) {
    REFRESH("刷新"),
    WRITE("同步"),
    SEND("发送"),
    CLEAR("清空"),
}

/**
 * [MacInputSyncPanelContent] 的全部界面状态（纯数据，兼容 Preview / 测试）。
 */
data class MacInputUiState(
    val draft: String = "",
    val macText: String = "",
    val fetched: Boolean = false,
    val readable: Boolean = false,
    val loading: Boolean = false,
    val pendingAction: MacInputAction? = null,
    val error: String? = null,
    val notice: String? = null,
    val realtimePush: Boolean = false,
    val conflictRemoteText: String? = null,
    val isDirty: Boolean = false,
) {
    val busy: Boolean get() = loading || pendingAction != null
}

private fun TextFieldValue.toSnapshot(): TextFieldValueSnapshot =
    TextFieldValueSnapshot(
        text = text,
        cursor = selection.start,
        selectionEnd = selection.end,
        hasComposition = composition != null,
    )

private fun TextFieldValueSnapshot.toTextFieldValue(previous: TextFieldValue? = null): TextFieldValue {
    val keepComposition = previous != null && previous.text == text && previous.composition != null
    return TextFieldValue(
        text = text,
        selection = TextRange(cursor.coerceIn(0, text.length), selectionEnd.coerceIn(0, text.length)),
        composition = if (keepComposition) previous?.composition else null,
    )
}

/**
 * Mac 输入框双向同步面板（接入 WS `watch_input` 实时推送 + HTTP 轮询兜底 + 统一 [MacInputSyncEngine] 状态机）：
 * - 两端实时相互同步文本，本地停手 0.8s 自动同步（IME 组字态不打断）；
 * - 写入带 `baseText` CAS 冲突检测与回读验证，双方并发编辑时展示冲突提示条，绝不静默丢字；
 * - 即使手动删空全文也允许同步写回 Mac，彻底兼容旧版 Mac。
 */
@Composable
fun MacInputSyncPanel(
    api: BackseatApi,
    host: String,
    port: Int,
    token: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    autoLoad: Boolean = true,
    title: String = "Mac 输入框",
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val appSettings = remember(context.applicationContext) { AppSettings.get(context.applicationContext) }
    val configReady = host.isNotBlank() && token.isNotBlank() && port in 1..65535
    val usable = enabled && configReady

    var syncState by remember(host, port, token) { mutableStateOf(MacInputSyncState()) }
    var textFieldValue by remember(host, port, token) { mutableStateOf(TextFieldValue("")) }
    var loading by remember(host, port, token) { mutableStateOf(false) }
    var pendingAction by remember(host, port, token) { mutableStateOf<MacInputAction?>(null) }
    var wsPushActive by remember(host, port, token) { mutableStateOf(false) }
    val refreshTrigger = remember { Channel<Unit>(Channel.CONFLATED) }

    val latestHost by rememberUpdatedState(host)
    val latestPort by rememberUpdatedState(port)
    val latestToken by rememberUpdatedState(token)
    val latestUsable by rememberUpdatedState(usable)
    val latestWsPushActive by rememberUpdatedState(wsPushActive)

    fun applyEngineState(next: MacInputSyncState) {
        syncState = next
        val prev = textFieldValue
        if (prev.text != next.localValue.text ||
            prev.selection.start != next.localValue.cursor ||
            prev.selection.end != next.localValue.selectionEnd
        ) {
            textFieldValue = next.localValue.toTextFieldValue(previous = prev)
        }
    }

    fun applyRemote(ok: Boolean, rawText: String, cursor: Int?, wsRev: Long?, fromPush: Boolean) {
        if (fromPush) wsPushActive = true
        val now = SystemClock.elapsedRealtime()
        applyEngineState(
            MacInputSyncEngine.onRemoteSnapshot(
                state = syncState,
                ok = ok,
                rawText = rawText,
                cursor = cursor,
                wsRev = wsRev,
                nowMs = now,
            ),
        )
    }

    val inputSocketClient = remember(host, port, token, usable) {
        if (usable) {
            InputSocketClient(host, port, token) { raw ->
                val push = InputSocketProtocol.parseInputPush(raw) ?: return@InputSocketClient
                scope.launch {
                    applyRemote(ok = push.ok, rawText = push.text, cursor = push.cursor, wsRev = push.rev, fromPush = true)
                }
            }
        } else {
            null
        }
    }
    DisposableEffect(inputSocketClient) {
        inputSocketClient?.connect()
        onDispose {
            runCatching { inputSocketClient?.send(InputSocketProtocol.watchInput(false)) }
            inputSocketClient?.close()
        }
    }
    val socketState = inputSocketClient?.state?.collectAsStateWithLifecycle()?.value ?: InputSocketState.Idle
    val latestSocketConnected by rememberUpdatedState(socketState.isConnected)
    LaunchedEffect(socketState, inputSocketClient) {
        if (socketState is InputSocketState.Connected && inputSocketClient != null) {
            inputSocketClient.send(InputSocketProtocol.watchInput(true))
        } else if (socketState !is InputSocketState.Connected) {
            wsPushActive = false
        }
    }

    suspend fun refreshInputOnce(manual: Boolean = false) {
        if (!latestUsable) return
        if (manual) {
            loading = true
            syncState = MacInputSyncEngine.onManualRefreshAccepted(syncState)
        }
        try {
            val result = api.input(latestHost, latestPort, latestToken)
            applyRemote(ok = result.ok, rawText = result.text, cursor = result.cursor, wsRev = null, fromPush = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (manual) {
                syncState = syncState.copy(
                    lastError = "读取失败：${e.message?.takeIf { it.isNotBlank() } ?: "未知错误"}",
                )
            }
        } finally {
            if (manual) loading = false
        }
    }

    suspend fun executeWrite(
        action: MacInputAction,
        submit: Boolean,
        force: Boolean = false,
        overrideText: String? = null,
    ) {
        if (!latestUsable) return
        if (overrideText != null) {
            val snap = TextFieldValueSnapshot(text = overrideText, cursor = overrideText.length)
            textFieldValue = snap.toTextFieldValue()
            syncState = MacInputSyncEngine.onLocalValueChange(syncState, snap, SystemClock.elapsedRealtime())
        }
        var shouldForceNext = force
        var currentAction = action
        var currentSubmit = submit
        while (latestUsable) {
            val now = SystemClock.elapsedRealtime()
            val (nextState, cmd) = MacInputSyncEngine.beginWrite(
                state = syncState,
                submit = currentSubmit,
                force = shouldForceNext,
                nowMs = now,
            )
            syncState = nextState
            if (cmd == null) return
            pendingAction = currentAction
            var followUp = false
            try {
                val res = api.setInput(
                    host = latestHost,
                    port = latestPort,
                    token = latestToken,
                    text = cmd.text,
                    submit = cmd.submit,
                    sendKey = appSettings.state.value.sendShortcut.key,
                    cursor = if (cmd.submit) null else cmd.cursor,
                    baseText = cmd.baseText,
                    force = cmd.force,
                )
                val (afterState, needFollowUp) = MacInputSyncEngine.onWriteResult(
                    state = syncState,
                    cmd = cmd,
                    result = res,
                    nowMs = SystemClock.elapsedRealtime(),
                )
                applyEngineState(afterState)
                followUp = needFollowUp
            } catch (e: CancellationException) {
                syncState = MacInputSyncEngine.onWriteException(syncState, cmd, "已取消")
                throw e
            } catch (e: Exception) {
                syncState = MacInputSyncEngine.onWriteException(
                    syncState,
                    cmd,
                    e.message?.takeIf { it.isNotBlank() } ?: "未知错误",
                )
                followUp = false
            } finally {
                if (syncState.inFlightWrite == null) {
                    pendingAction = null
                }
            }
            if (!followUp) break
            currentAction = MacInputAction.WRITE
            currentSubmit = false
            shouldForceNext = false
        }
        pendingAction = null
        if (!wsPushActive) {
            refreshTrigger.trySend(Unit)
        }
    }

    // 自适应轮询：WS 推送生效时 4s 心跳兜底，否则 600ms 同步。
    LaunchedEffect(api, host, port, token, usable, autoLoad) {
        if (!usable || !autoLoad) return@LaunchedEffect
        while (isActive) {
            if (!syncState.isSaving && !loading) {
                refreshInputOnce(manual = false)
            }
            val waitMs = if (latestWsPushActive && latestSocketConnected) 4_000L else 600L
            withTimeoutOrNull(waitMs) { refreshTrigger.receive() }
        }
    }

    // 策略 A：本地停手 0.8s 自动双向同步（IME 组字态、冲突态、上次失败态均暂停）。
    LaunchedEffect(syncState.shouldAutoSave, syncState.localRevision, usable, autoLoad) {
        if (!autoLoad || !usable || !syncState.shouldAutoSave) return@LaunchedEffect
        delay(800L)
        if (syncState.shouldAutoSave) {
            executeWrite(MacInputAction.WRITE, submit = false)
        }
    }

    val state = MacInputUiState(
        draft = textFieldValue.text,
        macText = syncState.remoteText,
        fetched = syncState.fetched,
        readable = syncState.readable,
        loading = loading,
        pendingAction = pendingAction,
        error = if (enabled && !configReady) "尚未连接 Mac" else syncState.lastError,
        notice = syncState.syncNote,
        realtimePush = wsPushActive && socketState.isConnected,
        conflictRemoteText = syncState.conflict?.remoteText,
        isDirty = syncState.isDirty,
    )

    MacInputSyncPanelContent(
        state = state,
        textFieldValue = textFieldValue,
        onTextFieldValueChange = { next ->
            textFieldValue = next
            syncState = MacInputSyncEngine.onLocalValueChange(
                state = syncState,
                nextValue = next.toSnapshot(),
                nowMs = SystemClock.elapsedRealtime(),
            )
        },
        onDraftChange = { value ->
            val next = TextFieldValue(value, TextRange(value.length))
            textFieldValue = next
            syncState = MacInputSyncEngine.onLocalValueChange(
                state = syncState,
                nextValue = next.toSnapshot(),
                nowMs = SystemClock.elapsedRealtime(),
            )
        },
        onRefresh = { scope.launch { refreshInputOnce(manual = true) } },
        onWrite = { scope.launch { executeWrite(MacInputAction.WRITE, submit = false) } },
        onSend = { scope.launch { executeWrite(MacInputAction.SEND, submit = true) } },
        onClear = { scope.launch { executeWrite(MacInputAction.CLEAR, submit = false, force = true, overrideText = "") } },
        onUseRemote = { applyEngineState(MacInputSyncEngine.resolveUseRemote(syncState)) },
        onForceLocal = {
            syncState = MacInputSyncEngine.resolveForceLocal(syncState)
            scope.launch { executeWrite(MacInputAction.WRITE, submit = false, force = true) }
        },
        modifier = modifier,
        enabled = usable,
        title = title,
    )
}

/**
 * [MacInputSyncPanel] 的纯界面版本（兼容既有 Preview / 测试签名）。
 */
@Composable
fun MacInputSyncPanelContent(
    state: MacInputUiState,
    onDraftChange: (String) -> Unit,
    onRefresh: () -> Unit,
    onWrite: () -> Unit,
    onSend: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    title: String = "Mac 输入框",
    textFieldValue: TextFieldValue? = null,
    onTextFieldValueChange: ((TextFieldValue) -> Unit)? = null,
    onUseRemote: () -> Unit = {},
    onForceLocal: () -> Unit = {},
) {
    val busy = state.busy
    val canOperate = enabled && !loadingOnly(state)
    val dirty = state.isDirty || (state.fetched && state.readable && state.draft != state.macText)
    val canWrite = enabled && !busy && (dirty || !state.readable || state.error != null || state.draft.isNotEmpty())
    val colors = MaterialTheme.backseatColors

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = colors.card,
            contentColor = colors.text,
        ),
        border = BorderStroke(1.dp, colors.line.copy(alpha = 0.65f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (title.isNotBlank()) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.semantics { heading() },
                    )
                }
                Spacer(Modifier.weight(1f))
                InputStatusChip(state = state, enabled = enabled)
            }
            Spacer(Modifier.height(8.dp))

            when {
                !enabled -> HintLine("连接 Mac 后可用")
                state.fetched && !state.readable -> WarningBox(
                    "当前 App 读不到输入框，仍可起草后写入或发送",
                )
            }

            state.conflictRemoteText?.let { remoteText ->
                SyncConflictBanner(
                    remoteText = remoteText,
                    onUseRemote = onUseRemote,
                    onForceLocal = onForceLocal,
                )
                Spacer(Modifier.height(8.dp))
            }

            if (textFieldValue != null && onTextFieldValueChange != null) {
                OutlinedTextField(
                    value = textFieldValue,
                    onValueChange = onTextFieldValueChange,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = enabled,
                    label = { Text("编辑内容") },
                    placeholder = { Text("输入要写入 Mac 的文字，停手 0.8s 自动同步") },
                    minLines = 3,
                    maxLines = 8,
                    shape = RoundedCornerShape(13.dp),
                    supportingText = {
                        Text(
                            text = "${textFieldValue.text.length} 字" + when {
                                state.conflictRemoteText != null -> " · 有冲突待处理"
                                dirty -> " · 待同步"
                                state.realtimePush -> " · 实时双向同步"
                                else -> ""
                            },
                        )
                    },
                )
            } else {
                OutlinedTextField(
                    value = state.draft,
                    onValueChange = onDraftChange,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = canOperate,
                    label = { Text("编辑内容") },
                    placeholder = { Text("输入要写入 Mac 的文字") },
                    minLines = 3,
                    maxLines = 6,
                    shape = RoundedCornerShape(13.dp),
                    supportingText = {
                        Text(
                            text = "${state.draft.length} 字" + if (dirty) " · 未写入" else "",
                        )
                    },
                )
            }

            state.error?.let { message ->
                MessageBanner(
                    text = message,
                    container = colors.dangerBg,
                    content = colors.dangerText,
                )
                Spacer(Modifier.height(8.dp))
            }
            state.notice?.let { message ->
                MessageBanner(
                    text = message,
                    container = colors.ok.copy(alpha = 0.14f),
                    content = colors.okText,
                )
                Spacer(Modifier.height(8.dp))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onSend,
                    enabled = enabled && !busy && state.draft.isNotBlank(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accentFill,
                        contentColor = Color.White,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) {
                    Text("发送")
                }
                OutlinedButton(
                    onClick = onWrite,
                    enabled = canWrite,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, colors.raisedLine),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.text),
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) {
                    Text("立即同步")
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onClear,
                    enabled = enabled && !busy,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.dangerBg,
                        contentColor = colors.dangerText,
                        disabledContainerColor = colors.dangerBg.copy(alpha = 0.45f),
                        disabledContentColor = colors.dangerText.copy(alpha = 0.45f),
                    ),
                ) {
                    Text("清空")
                }
                OutlinedButton(
                    onClick = onRefresh,
                    enabled = enabled && !busy,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, colors.line),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.textSoft),
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) {
                    Text("刷新")
                }
            }
        }
    }
}

private fun loadingOnly(state: MacInputUiState): Boolean = state.loading || state.pendingAction != null

@Composable
private fun InputStatusChip(state: MacInputUiState, enabled: Boolean) {
    val colors = MaterialTheme.backseatColors
    val busy = state.busy
    val container: Color
    val content: Color
    val label: String
    when {
        !enabled -> {
            container = colors.sunken
            content = colors.text3
            label = "未连接"
        }
        state.conflictRemoteText != null -> {
            container = colors.warn.copy(alpha = 0.16f)
            content = colors.warnText
            label = "● 有冲突"
        }
        state.loading -> {
            container = colors.accent.copy(alpha = 0.14f)
            content = colors.accent
            label = "读取中…"
        }
        state.pendingAction != null -> {
            container = colors.accent.copy(alpha = 0.14f)
            content = colors.accent
            label = "${state.pendingAction.label}中…"
        }
        state.isDirty -> {
            container = colors.accent.copy(alpha = 0.13f)
            content = colors.accent
            label = "● 待同步"
        }
        state.fetched && state.readable -> {
            container = colors.ok.copy(alpha = 0.14f)
            content = colors.okText
            label = if (state.realtimePush) "✓ 实时同步" else "✓ 已同步 · ${state.macText.length} 字"
        }
        state.fetched -> {
            container = colors.sunken
            content = colors.text2
            label = "读不到输入框"
        }
        else -> {
            container = colors.sunken
            content = colors.text3
            label = "尚未读取"
        }
    }
    Surface(shape = RoundedCornerShape(50), color = container, contentColor = content) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (enabled && busy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(12.dp),
                    strokeWidth = 2.dp,
                    color = content,
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
    }
}

@Composable
private fun HintLine(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp),
    )
}

@Composable
private fun WarningBox(text: String) {
    val colors = MaterialTheme.backseatColors
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp),
        shape = RoundedCornerShape(12.dp),
        color = colors.sunken,
        contentColor = colors.text2,
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun MessageBanner(text: String, container: Color, content: Color) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = container,
        contentColor = content,
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
