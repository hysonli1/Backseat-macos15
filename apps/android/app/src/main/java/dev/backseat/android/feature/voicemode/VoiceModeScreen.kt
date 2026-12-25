package dev.backseat.android.feature.voicemode

import android.os.SystemClock
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.IntOffset
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.backseat.android.data.ApiException
import dev.backseat.android.data.InputSocketClient
import dev.backseat.android.data.InputSocketProtocol
import dev.backseat.android.data.InputSocketState
import dev.backseat.android.data.VoiceModePaneOrder
import dev.backseat.android.data.rememberAppSettings
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import dev.backseat.android.ui.theme.RightSlideDrawerHost
import dev.backseat.android.feature.inbox.InboxPanel
import dev.backseat.android.feature.inbox.rememberInboxStore
import dev.backseat.android.feature.sync.EchoGuard
import dev.backseat.android.feature.sync.MacInputSyncEngine
import dev.backseat.android.feature.sync.MacInputSyncState
import dev.backseat.android.feature.sync.TextFieldValueSnapshot
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import dev.backseat.android.feature.home.HomeKeysSection
import dev.backseat.android.feature.home.SwapArrowsGlyph
import dev.backseat.android.feature.home.UndoGlyph
import dev.backseat.android.feature.keys.KeyKind
import dev.backseat.android.feature.tablet.TabletKeysCard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import dev.backseat.android.data.BackseatApi
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material3.TextButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import dev.backseat.android.audio.FeedbackCue
import dev.backseat.android.audio.rememberBackseatFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.backseat.android.feature.home.RemoteToggle
import dev.backseat.android.feature.home.WalkGlyph
import dev.backseat.android.feature.talk.TalkGestureState
import dev.backseat.android.feature.talk.rememberTalkGestureState
import dev.backseat.android.feature.talk.talkGesture
import dev.backseat.android.ui.responsive.BackseatBreakpoints
import dev.backseat.android.ui.theme.backseatColors
import kotlinx.coroutines.delay

/** 手机窄屏下大按钮高度比例与边界。 */
private const val CompactButtonHeightFraction = 0.21f
private val CompactButtonMaxHeight = 186.dp
private val CompactButtonMinHeight = 148.dp

/** 平板竖屏下大按钮高度边界（更饱满）。 */
private val TabletPortraitButtonMinHeight = 200.dp
private val TabletPortraitButtonMaxHeight = 260.dp

/**
 * Backseat「极致语音模式」全屏页面（Android 版 iOS `apps/Phone/VoiceMode.swift`）。
 *
 * 一屏只有一个核心动作：**按住大按钮说话**。
 * - 按住：麦克风开始收音，下方大按钮变成录音面板（波形 +「松开 结束」+ 计时）；上方输入框预览保持可见并实时刷新；
 * - 上滑超过 `TalkCancelThreshold`（150dp）：大按钮本身变成红色「松开 取消」；滑回按钮会恢复；不再用顶部取消区遮挡输入框；
 * - 松手：在取消区 → `onCancelTalk()`；否则 → `onStopTalk()`；同一手势只会回调一次
 *   （由 `Modifier.talkGesture` / `detectTalkGesture` 的 `finish` 守卫保证）；
 * - 松手后 `recording == true` 且 status 进入「收尾 / 发送中」→ 显示「正在发送…」；
 * - 结果通过 [status]、[lastText]、[error] 展示（已发送文字可滚动、错误红底、已取消灰底）；
 * - 没有麦克风权限时整块按钮是授权入口，点它调用 [onRequestPermission]；
 * - 未连接 Mac / 正在收尾 / 外部开始录音时按住手势禁用（不会误开麦）；外部录音时点击按钮结束并发送。
 *
 * 布局：
 * - 宽 >= 600dp：顶部状态栏 + 左信息区 / 右大按钮（按钮居中，最大 420dp × 300dp）；
 * - 窄屏：顶部状态栏 + 中部输入框预览 + 底部大按钮（高 = 可用高度 × 0.24，160..200dp）。
 *
 * 主题：全部取 `MaterialTheme.backseatColors` / `MaterialTheme.colorScheme`，深色浅色都可读；
 * 不直接调用网络 / ViewModel，状态与回调全部由外部传入。
 *
 * 接法（在 `MainScreen` 的 `Scaffold` 之外整屏替换，或放在自己的全屏容器里）：
 * ```kotlin
 * var voiceMode by rememberSaveable { mutableStateOf(false) }
 * if (voiceMode) {
 *     VoiceModeScreen(
 *         connected = state.connected,
 *         recording = state.recording,
 *         frontApp = state.frontApp,
 *         status = state.status,
 *         lastText = state.lastText,
 *         error = state.error,
 *         hasMicPermission = hasMicPermission,
 *         remote = state.remote,
 *         onRequestPermission = { permissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
 *         onStartTalk = vm::startTalk,
 *         onStopTalk = vm::stopTalk,
 *         onCancelTalk = vm::cancelTalk,   // 必须接真正的取消：VoiceSession.cancelRound + /api/mic/end cancel=true
 *         onExit = { voiceMode = false },
 *     )
 *     return
 * }
 * ```
 * 注意：
 * 1. 默认 [applySafeInsets] = true，页面自己处理状态栏 / 导航栏安全区。若宿主已经用 Scaffold 的
 *    padding 包了一层，请把 `applySafeInsets` 设为 false，或传
 *    `Modifier.padding(padding).consumeWindowInsets(padding)` 避免重复留白。
 * 2. 页面默认铺满整个屏幕（`fillMaxSize` + 主题背景色）；建议放在 `Scaffold` 之外，避免底栏 / 顶栏残留。
 * 3. [onStartTalk] / [onStopTalk] / [onCancelTalk] 必须接到真正操作语音会话的方法：
 *    `BackseatViewModel.startTalk()` / `stopTalk()` / `cancelTalk()`。
 *
 * @param connected Mac 是否已连接（未连接时不允许按住说话，顶部连接点变红）。
 * @param recording `AppUiState.recording`：开麦 / 录音 / 收尾期间为 true。
 * @param frontApp Mac 当前前台 App 名（`AppUiState.frontApp`，空串显示「跟随前台应用」）。
 * @param status `AppUiState.status`：如「正在开麦…」「正在收尾…」「已发送」「已取消」「识别结果：…」。
 * @param lastText `AppUiState.lastText`：最近一次成功发送的文字（为 null 时只显示「已发送」）。
 * @param error `AppUiState.error`：最近一次错误（非空时优先展示）。
 * @param hasMicPermission 是否已有 RECORD_AUDIO 权限（无权限时大按钮点击调用 [onRequestPermission]）。
 * @param onRequestPermission 申请麦克风权限。
 * @param onStartTalk 手指按下（或无障碍点击）开始说话 → `vm.startTalk()`。
 * @param onStopTalk 在非取消区松手 / 点击结束 → `vm.stopTalk()`。
 * @param onCancelTalk 在取消区松手 / 手势被系统中断 / 外部录音时点「取消这一轮」→ `vm.cancelTalk()`。
 * @param onExit 点击左上角「切换模式」回到普通模式。
 * @param modifier 外层修饰符（放在最前面，例如宿主的外边距）。
 * @param remote 是否处于「离开电脑」模式（顶部显示对应徽标）。
 * @param applySafeInsets 是否在页面内部处理 safeDrawing（状态栏 / 导航栏）内边距，默认 true。
 */
@Composable
fun VoiceModeScreen(
    connected: Boolean,
    recording: Boolean,
    frontApp: String,
    status: String,
    lastText: String?,
    error: String?,
    hasMicPermission: Boolean,
    onRequestPermission: () -> Unit,
    onStartTalk: () -> Unit,
    onStopTalk: () -> Unit,
    onCancelTalk: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
    remote: Boolean = false,
    applySafeInsets: Boolean = true,
    api: BackseatApi? = null,
    host: String = "",
    port: Int = 0,
    token: String = "",
    hasDraft: Boolean = false,
    onSendKey: (String) -> Unit = {},
    onSendText: (String) -> Unit = {},
    onUndoRound: () -> Unit = {},
    onClearInput: () -> Unit = {},
    onSendInput: () -> Unit = {},
    onObservedEmpty: () -> Unit = {},
    onSetRemote: ((Boolean) -> Unit)? = null,
) {
    val colors = MaterialTheme.backseatColors
    val feedback = rememberBackseatFeedback()
    val appSettings = rememberAppSettings()
    val settingsState by appSettings.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val editorFocusRequester = remember { FocusRequester() }

    // 自由编辑状态（策略 A：编辑立刻暂停刷新；停手 0.8s / 收起键盘 / 保存 / 开麦 / 发送前自动写回 Mac）。
    val inboxStore = rememberInboxStore()
    val inboxItems by inboxStore.items.collectAsStateWithLifecycle()
    val pendingInboxCount = remember(inboxItems) { inboxItems.count { it.isPending } }
    var showInboxOverlay by remember { mutableStateOf(false) }

    var syncState by remember(host, port, token) { mutableStateOf(MacInputSyncState()) }
    var editorValue by remember(host, port, token) { mutableStateOf(TextFieldValue("")) }
    var editorTextLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var editorFocused by remember(host, port, token) { mutableStateOf(false) }
    var cursorSyncTick by remember { mutableIntStateOf(0) }
    val refreshTrigger = remember { Channel<Unit>(Channel.CONFLATED) }
    val writeMutex = remember(host, port, token) { Mutex() }
    var wsPushActive by remember(host, port, token) { mutableStateOf(false) }
    var fastPollUntilMs by remember { mutableLongStateOf(0L) }
    var lastInteractionAtMs by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var wasRecording by remember { mutableStateOf(false) }

    val macInputReadable = syncState.readable
    val macText: String? = if (syncState.readable) syncState.remoteText else null
    val isDirty = syncState.isDirty
    val saving = syncState.isSaving
    val editorError = syncState.lastError
    val syncNote = syncState.syncNote

    val latestHost by rememberUpdatedState(host)
    val latestPort by rememberUpdatedState(port)
    val latestToken by rememberUpdatedState(token)
    val latestOnObservedEmpty by rememberUpdatedState(onObservedEmpty)
    val latestIsDirty by rememberUpdatedState(isDirty)
    val latestSaving by rememberUpdatedState(saving)
    val latestRecording by rememberUpdatedState(recording)
    val latestWsPushActive by rememberUpdatedState(wsPushActive)

    fun TextFieldValue.toSnapshot(): TextFieldValueSnapshot =
        TextFieldValueSnapshot(
            text = text,
            cursor = selection.start,
            selectionEnd = selection.end,
            hasComposition = composition != null,
        )

    fun applySyncState(next: MacInputSyncState) {
        syncState = next
        val prev = editorValue
        val snap = next.localValue
        val keepComp = prev.text == snap.text && prev.composition != null
        val targetStart = snap.cursor.coerceIn(0, snap.text.length)
        val targetEnd = snap.selectionEnd.coerceIn(0, snap.text.length)
        if (prev.text != snap.text || prev.selection.start != targetStart || prev.selection.end != targetEnd) {
            editorValue = TextFieldValue(
                text = snap.text,
                selection = TextRange(targetStart, targetEnd),
                composition = if (keepComp) prev.composition else null,
            )
        }
    }

    fun applyRemoteInput(ok: Boolean, rawText: String, cursor: Int?, wsRev: Long? = null, fromPush: Boolean) {
        if (fromPush) {
            wsPushActive = true
        }
        val now = SystemClock.elapsedRealtime()
        val prevRemote = syncState.remoteText
        val next = MacInputSyncEngine.onRemoteSnapshot(
            state = syncState,
            ok = ok,
            rawText = rawText,
            cursor = cursor,
            wsRev = wsRev,
            nowMs = now,
        )
        applySyncState(next)
        if (ok && next.remoteText.isEmpty() && prevRemote != next.remoteText) {
            latestOnObservedEmpty()
        } else if (ok && next.remoteText.isEmpty() && next.echoGuard == null) {
            latestOnObservedEmpty()
        }
    }

    // WebSocket 实时推送通道（端口 = HTTP + 1）：新版本 Mac ~30–100ms 主动推送；旧版 Mac 不回 frame 时自动降级高速轮询。
    val inputSocketClient = remember(host, port, token) {
        if (host.isNotBlank() && port > 0 && token.isNotBlank()) {
            InputSocketClient(host, port, token) { raw ->
                val push = InputSocketProtocol.parseInputPush(raw) ?: return@InputSocketClient
                scope.launch {
                    applyRemoteInput(ok = push.ok, rawText = push.text, cursor = push.cursor, wsRev = push.rev, fromPush = true)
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

    fun sendFastKey(key: String, focus: Boolean = true) {
        val sentWs = inputSocketClient?.send(InputSocketProtocol.key(key, focus = focus)) == true
        if (!sentWs) {
            onSendKey(key)
        }
    }

    fun sendFastText(text: String) {
        val sentWs = inputSocketClient?.send(InputSocketProtocol.text(text)) == true
        if (!sentWs) {
            onSendText(text)
        }
    }

    fun scheduleConfirmRefresh(delayMs: Long) {
        scope.launch {
            delay(delayMs)
            if (!latestIsDirty && !latestSaving) {
                refreshTrigger.trySend(Unit)
            }
        }
    }

    suspend fun saveEditorToMac(
        submit: Boolean = false,
        sendKeyOverride: String? = null,
        force: Boolean = false,
    ): Boolean {
        val client = api ?: return false
        if (!connected || latestToken.isBlank()) return false
        return writeMutex.withLock {
            var currentSubmit = submit
            var currentForce = force
            var allOk = true
            while (connected && latestToken.isNotBlank()) {
                val now = SystemClock.elapsedRealtime()
                val (nextState, cmd) = MacInputSyncEngine.beginWrite(
                    state = syncState,
                    submit = currentSubmit,
                    force = currentForce,
                    nowMs = now,
                )
                syncState = nextState
                if (cmd == null) break
                var followUp = false
                try {
                    val result = client.setInput(
                        host = latestHost,
                        port = latestPort,
                        token = latestToken,
                        text = cmd.text,
                        submit = cmd.submit,
                        sendKey = sendKeyOverride ?: appSettings.state.value.sendShortcut.key,
                        cursor = if (cmd.submit) null else cmd.cursor,
                        baseText = cmd.baseText,
                        force = cmd.force,
                    )
                    val (afterState, needFollowUp) = MacInputSyncEngine.onWriteResult(
                        state = syncState,
                        cmd = cmd,
                        result = result,
                        nowMs = SystemClock.elapsedRealtime(),
                    )
                    applySyncState(afterState)
                    if (result.conflict || !result.applied) {
                        allOk = false
                        followUp = false
                    } else if (cmd.submit) {
                        fastPollUntilMs = SystemClock.elapsedRealtime() + 2_500L
                        latestOnObservedEmpty()
                        scheduleConfirmRefresh(650L)
                        followUp = needFollowUp
                    } else {
                        fastPollUntilMs = SystemClock.elapsedRealtime() + 1_500L
                        if (!wsPushActive) {
                            scheduleConfirmRefresh(250L)
                        }
                        followUp = needFollowUp
                    }
                } catch (e: CancellationException) {
                    syncState = MacInputSyncEngine.onWriteException(syncState, cmd, "已取消")
                    throw e
                } catch (e: Exception) {
                    syncState = MacInputSyncEngine.onWriteException(
                        syncState,
                        cmd,
                        e.message?.takeIf { it.isNotBlank() } ?: "网络错误",
                    )
                    allOk = false
                    followUp = false
                }
                if (!followUp) break
                currentSubmit = false
                currentForce = false
            }
            allOk
        }
    }

    suspend fun refreshInputOnce() {
        val client = api ?: return
        if (!connected || latestToken.isBlank()) return
        try {
            val r = client.input(latestHost, latestPort, latestToken)
            applyRemoteInput(ok = r.ok, rawText = r.text, cursor = r.cursor, wsRev = null, fromPush = false)
        } catch (_: Exception) {
            // 请求失败不算「读不出来」，保留上一次读到的内容。
        }
    }

    // 录音刚松手时拉长高速轮询窗，捕获微信输入法 0.3s–1.2s 的延迟上屏。
    LaunchedEffect(recording) {
        val now = SystemClock.elapsedRealtime()
        if (recording) {
            wasRecording = true
            lastInteractionAtMs = now
            fastPollUntilMs = now + 2_000L
        } else if (wasRecording) {
            wasRecording = false
            lastInteractionAtMs = now
            fastPollUntilMs = now + 3_500L
            if (!latestWsPushActive) {
                refreshTrigger.trySend(Unit)
            }
        }
    }

    // 自适应轮询：WS 实时推送生效时 4s 心跳兜底；旧版 Mac 或重连期 200ms / 400ms / 1000ms 动态切换。
    LaunchedEffect(api, host, port, token, connected) {
        val client = api
        if (client == null || !connected || token.isBlank()) return@LaunchedEffect
        while (isActive) {
            if (!latestIsDirty && !latestSaving) {
                refreshInputOnce()
            }
            val now = SystemClock.elapsedRealtime()
            val waitMs = when {
                latestWsPushActive && latestSocketConnected -> 4_000L
                latestRecording || now < fastPollUntilMs -> 200L
                now - lastInteractionAtMs < 10_000L -> 400L
                else -> 1_000L
            }
            withTimeoutOrNull(waitMs) { refreshTrigger.receive() }
        }
    }

    // 策略 A：停手 0.8s 自动保存（仅在有改动、无 IME 组字、无冲突、无在途写、无未处理错误时触发）。
    LaunchedEffect(syncState.shouldAutoSave, syncState.localRevision, connected) {
        if (!syncState.shouldAutoSave || !connected) return@LaunchedEffect
        delay(800L)
        if (syncState.shouldAutoSave) {
            saveEditorToMac(submit = false)
        }
    }

    // 手动点选正文移动光标：180ms 防抖单独调 /api/input/cursor；旧版 Mac 404 时给出明确提示。
    LaunchedEffect(cursorSyncTick, connected) {
        if (cursorSyncTick == 0 || !connected || isDirty || saving || !macInputReadable) return@LaunchedEffect
        val client = api ?: return@LaunchedEffect
        delay(180L)
        val offset = editorValue.selection.start.coerceIn(0, editorValue.text.length)
        try {
            client.setInputCursor(
                host = latestHost,
                port = latestPort,
                token = latestToken,
                offset = offset,
                length = editorValue.text.length,
            )
            syncState = syncState.copy(syncNote = "光标已同步 ($offset)")
        } catch (e: ApiException) {
            if (e.statusCode == 404) {
                syncState = syncState.copy(syncNote = "旧版 Mac 暂不支持点选定位光标")
            }
        } catch (_: Exception) {
        }
    }

    // DSH NEXT 清空后 contenteditable 仍可能返回一个换行；把纯空白视为空输入框。
    val previewText = if (macInputReadable) {
        macText.orEmpty().let { if (it.isBlank()) "" else it }
    } else {
        null
    }

    // 整个页面共用一个手势状态：大按钮驱动它，上方取消区读取它。
    val gesture = rememberTalkGestureState()

    // 松手后、结果回来之前的短暂「收尾 / 发送中」；此时大按钮不能再次按住。
    val finishing = recording && !gesture.pressed && isFinishingStatus(status)
    // recording 由外部触发（例如 TalkBack 点击开始）：手指不在按钮上，点击按钮结束并发送。
    val externalRecording = recording && !gesture.pressed && !finishing

    val handleEditorKey: (KeyKind) -> Boolean = intercept@{ kind ->
        val now = SystemClock.elapsedRealtime()
        lastInteractionAtMs = now
        fastPollUntilMs = now + 2_000L

        if (!isDirty && !saving) {
            // 无本地未保存改动：直接把真实按键经 WS（<5ms）发往 Mac，并同步更新本地可见光标。
            when (kind) {
                KeyKind.LEFT -> {
                    kind.key?.let { sendFastKey(it, focus = true) }
                    if (macInputReadable) {
                        val nextVal = VoiceEditorOps.moveLeft(editorValue)
                        applySyncState(MacInputSyncEngine.onLocalOptimisticKey(syncState, nextVal.toSnapshot(), updateText = false, nowMs = now))
                    }
                    return@intercept true
                }
                KeyKind.RIGHT -> {
                    kind.key?.let { sendFastKey(it, focus = true) }
                    if (macInputReadable) {
                        val nextVal = VoiceEditorOps.moveRight(editorValue)
                        applySyncState(MacInputSyncEngine.onLocalOptimisticKey(syncState, nextVal.toSnapshot(), updateText = false, nowMs = now))
                    }
                    return@intercept true
                }
                KeyKind.UP -> {
                    kind.key?.let { sendFastKey(it, focus = true) }
                    if (macInputReadable) {
                        val nextVal = VoiceEditorOps.moveVerticallyVisual(editorValue, editorTextLayout, down = false)
                        applySyncState(MacInputSyncEngine.onLocalOptimisticKey(syncState, nextVal.toSnapshot(), updateText = false, nowMs = now))
                    }
                    return@intercept true
                }
                KeyKind.DOWN -> {
                    kind.key?.let { sendFastKey(it, focus = true) }
                    if (macInputReadable) {
                        val nextVal = VoiceEditorOps.moveVerticallyVisual(editorValue, editorTextLayout, down = true)
                        applySyncState(MacInputSyncEngine.onLocalOptimisticKey(syncState, nextVal.toSnapshot(), updateText = false, nowMs = now))
                    }
                    return@intercept true
                }
                KeyKind.BACKSPACE -> {
                    kind.key?.let { sendFastKey(it, focus = true) }
                    if (macInputReadable) {
                        val nextVal = VoiceEditorOps.backspace(editorValue)
                        applySyncState(MacInputSyncEngine.onLocalOptimisticKey(syncState, nextVal.toSnapshot(), updateText = true, nowMs = now))
                    }
                    return@intercept true
                }
                KeyKind.DELETE -> {
                    kind.key?.let { sendFastKey(it, focus = true) }
                    if (macInputReadable) {
                        val nextVal = VoiceEditorOps.forwardDelete(editorValue)
                        applySyncState(MacInputSyncEngine.onLocalOptimisticKey(syncState, nextVal.toSnapshot(), updateText = true, nowMs = now))
                    }
                    return@intercept true
                }
                KeyKind.SHIFT_ENTER -> {
                    kind.key?.let { sendFastKey(it, focus = true) }
                    if (macInputReadable) {
                        val nextVal = VoiceEditorOps.insertText(editorValue, "\n")
                        applySyncState(MacInputSyncEngine.onLocalOptimisticKey(syncState, nextVal.toSnapshot(), updateText = true, nowMs = now))
                    }
                    return@intercept true
                }
                KeyKind.COMMA -> {
                    sendFastText("，")
                    if (macInputReadable) {
                        val nextVal = VoiceEditorOps.insertText(editorValue, "，")
                        applySyncState(MacInputSyncEngine.onLocalOptimisticKey(syncState, nextVal.toSnapshot(), updateText = true, nowMs = now))
                    }
                    return@intercept true
                }
                KeyKind.PERIOD -> {
                    sendFastText("。")
                    if (macInputReadable) {
                        val nextVal = VoiceEditorOps.insertText(editorValue, "。")
                        applySyncState(MacInputSyncEngine.onLocalOptimisticKey(syncState, nextVal.toSnapshot(), updateText = true, nowMs = now))
                    }
                    return@intercept true
                }
                KeyKind.SPACE -> {
                    kind.key?.let { sendFastKey(it, focus = true) }
                    if (macInputReadable) {
                        val nextVal = VoiceEditorOps.insertText(editorValue, " ")
                        applySyncState(MacInputSyncEngine.onLocalOptimisticKey(syncState, nextVal.toSnapshot(), updateText = true, nowMs = now))
                    }
                    return@intercept true
                }
                KeyKind.ENTER, KeyKind.CMD_ENTER -> {
                    val prevRemote = syncState.remoteText
                    kind.key?.let(onSendKey)
                    applySyncState(
                        syncState.copy(
                            remoteText = "",
                            remoteCursor = 0,
                            baseText = "",
                            localValue = TextFieldValueSnapshot.Empty,
                            conflict = null,
                            echoGuard = EchoGuard(expectedText = "", previousText = prevRemote, untilMs = now + 900L),
                            localEmptyLineGuard = null,
                            lastError = null,
                            syncNote = "已发送",
                        ),
                    )
                    fastPollUntilMs = now + 2_500L
                    latestOnObservedEmpty()
                    scheduleConfirmRefresh(600L)
                    return@intercept true
                }
                else -> {
                    val key = kind.key
                    if (key != null) {
                        sendFastKey(key, focus = true)
                    } else {
                        kind.text?.let(::sendFastText)
                    }
                    return@intercept true
                }
            }
        }

        // 本地有未保存打字草稿或在途保存：先在本地编辑/移光标，按提交/控制键时先 flush 再发键。
        when (kind) {
            KeyKind.LEFT -> {
                val nextVal = VoiceEditorOps.moveLeft(editorValue)
                applySyncState(MacInputSyncEngine.onLocalValueChange(syncState, nextVal.toSnapshot(), now))
                true
            }
            KeyKind.RIGHT -> {
                val nextVal = VoiceEditorOps.moveRight(editorValue)
                applySyncState(MacInputSyncEngine.onLocalValueChange(syncState, nextVal.toSnapshot(), now))
                true
            }
            KeyKind.UP -> {
                val nextVal = VoiceEditorOps.moveVerticallyVisual(editorValue, editorTextLayout, down = false)
                applySyncState(MacInputSyncEngine.onLocalValueChange(syncState, nextVal.toSnapshot(), now))
                true
            }
            KeyKind.DOWN -> {
                val nextVal = VoiceEditorOps.moveVerticallyVisual(editorValue, editorTextLayout, down = true)
                applySyncState(MacInputSyncEngine.onLocalValueChange(syncState, nextVal.toSnapshot(), now))
                true
            }
            KeyKind.BACKSPACE -> {
                val nextVal = VoiceEditorOps.backspace(editorValue)
                applySyncState(MacInputSyncEngine.onLocalValueChange(syncState, nextVal.toSnapshot(), now))
                true
            }
            KeyKind.DELETE -> {
                val nextVal = VoiceEditorOps.forwardDelete(editorValue)
                applySyncState(MacInputSyncEngine.onLocalValueChange(syncState, nextVal.toSnapshot(), now))
                true
            }
            KeyKind.SHIFT_ENTER -> {
                val nextVal = VoiceEditorOps.insertText(editorValue, "\n")
                applySyncState(MacInputSyncEngine.onLocalValueChange(syncState, nextVal.toSnapshot(), now))
                true
            }
            KeyKind.COMMA -> {
                val nextVal = VoiceEditorOps.insertText(editorValue, "，")
                applySyncState(MacInputSyncEngine.onLocalValueChange(syncState, nextVal.toSnapshot(), now))
                true
            }
            KeyKind.PERIOD -> {
                val nextVal = VoiceEditorOps.insertText(editorValue, "。")
                applySyncState(MacInputSyncEngine.onLocalValueChange(syncState, nextVal.toSnapshot(), now))
                true
            }
            KeyKind.SPACE -> {
                val nextVal = VoiceEditorOps.insertText(editorValue, " ")
                applySyncState(MacInputSyncEngine.onLocalValueChange(syncState, nextVal.toSnapshot(), now))
                true
            }
            KeyKind.ENTER, KeyKind.CMD_ENTER -> {
                scope.launch {
                    saveEditorToMac(submit = true, sendKeyOverride = kind.key)
                }
                true
            }
            else -> {
                scope.launch {
                    if (saveEditorToMac(submit = false)) {
                        val key = kind.key
                        if (key != null) {
                            sendFastKey(key, focus = true)
                        } else {
                            kind.text?.let(::sendFastText)
                        }
                    }
                }
                true
            }
        }
    }

    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    var wasImeVisible by remember { mutableStateOf(false) }
    LaunchedEffect(imeVisible) {
        if (imeVisible) {
            wasImeVisible = true
        } else if (wasImeVisible) {
            wasImeVisible = false
            focusManager.clearFocus()
            if (isDirty) {
                saveEditorToMac(submit = false)
            }
        }
    }
    // 先按不受软键盘压缩的窗口总尺寸判断双栏/竖屏，避免弹出输入法导致双栏被卸载、焦点丢失瞬间收起键盘。
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bg),
        contentAlignment = Alignment.Center,
    ) {
        val wide = BackseatBreakpoints.isVoiceModeDualPane(maxWidth, maxHeight)
        val tabletPortrait = !wide && maxWidth >= BackseatBreakpoints.TABLET_MIN_WIDTH_DP.dp
        val currentDisplayText = editorValue.text
        // 输入框可读时以输入框真实文字为唯一真源，杜绝滞后的 hasDraft 让发送/撤回按钮常亮。
        val hasText = if (macInputReadable) {
            currentDisplayText.isNotBlank()
        } else {
            hasDraft || currentDisplayText.isNotBlank()
        }
        val contentModifier = Modifier
            .widthIn(max = 1280.dp)
            .fillMaxSize()
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (applySafeInsets) {
                        Modifier.systemBarsPadding().displayCutoutPadding()
                    } else {
                        Modifier
                    },
                )
                .imePadding(),
            contentAlignment = Alignment.Center,
        ) {

        val handleEditorValueChange: (TextFieldValue) -> Unit = { next ->
            val now = SystemClock.elapsedRealtime()
            lastInteractionAtMs = now
            val textChanged = next.text != editorValue.text
            val selChanged = next.selection != editorValue.selection
            editorValue = next
            syncState = MacInputSyncEngine.onLocalValueChange(syncState, next.toSnapshot(), now)
            if (!textChanged && selChanged && !syncState.isDirty) {
                cursorSyncTick++
            }
        }
        val handleEditorRefresh: () -> Unit = {
            lastInteractionAtMs = SystemClock.elapsedRealtime()
            applySyncState(MacInputSyncEngine.onManualRefreshAccepted(syncState))
            scope.launch { refreshInputOnce() }
        }
        val handleEditorDismissKeyboard: () -> Unit = {
            keyboardController?.hide()
            focusManager.clearFocus()
            if (isDirty) {
                scope.launch { saveEditorToMac(submit = false) }
            }
        }
        val handleStartTalkWithCursorSync: () -> Unit = {
            if (isDirty || saving) {
                scope.launch {
                    val ok = saveEditorToMac(submit = false)
                    if (ok && gesture.pressed && !recording) {
                        onStartTalk()
                    }
                }
            } else {
                if (macInputReadable && editorValue.selection.start < editorValue.text.length) {
                    val client = api
                    if (client != null && connected && latestToken.isNotBlank()) {
                        val offset = editorValue.selection.start
                        val len = editorValue.text.length
                        scope.launch {
                            runCatching {
                                client.setInputCursor(latestHost, latestPort, latestToken, offset, len)
                            }
                        }
                    }
                }
                onStartTalk()
            }
        }
        val handleUndoRoundAction: () -> Unit = {
            val now = SystemClock.elapsedRealtime()
            lastInteractionAtMs = now
            fastPollUntilMs = now + 2_000L
            onUndoRound()
            syncState = syncState.copy(
                conflict = null,
                pendingWrite = false,
                echoGuard = null,
                lastError = null,
                syncNote = null,
                localEmptyLineGuard = null,
            )
            scheduleConfirmRefresh(350L)
        }
        val handleClearInputAction: () -> Unit = {
            val now = SystemClock.elapsedRealtime()
            val prevRemote = syncState.remoteText
            lastInteractionAtMs = now
            fastPollUntilMs = now + 2_000L
            onClearInput()
            applySyncState(
                syncState.copy(
                    remoteText = "",
                    remoteCursor = 0,
                    baseText = "",
                    localValue = TextFieldValueSnapshot.Empty,
                    conflict = null,
                    pendingWrite = false,
                    echoGuard = EchoGuard(expectedText = "", previousText = prevRemote, untilMs = now + 900L),
                    localEmptyLineGuard = null,
                    lastError = null,
                    syncNote = "已清空",
                ),
            )
            latestOnObservedEmpty()
            scheduleConfirmRefresh(450L)
        }
        val handleSendInputAction: () -> Unit = {
            val now = SystemClock.elapsedRealtime()
            lastInteractionAtMs = now
            fastPollUntilMs = now + 2_500L
            if (isDirty || saving) {
                scope.launch { saveEditorToMac(submit = true) }
            } else {
                val prevRemote = syncState.remoteText
                onSendInput()
                applySyncState(
                    syncState.copy(
                        remoteText = "",
                        remoteCursor = 0,
                        baseText = "",
                        localValue = TextFieldValueSnapshot.Empty,
                        conflict = null,
                        pendingWrite = false,
                        echoGuard = EchoGuard(expectedText = "", previousText = prevRemote, untilMs = now + 900L),
                        localEmptyLineGuard = null,
                        lastError = null,
                        syncNote = "已发送",
                    ),
                )
                latestOnObservedEmpty()
                scheduleConfirmRefresh(600L)
            }
        }
        val editorBusyBadge: String? = when {
            finishing -> "收尾中…"
            externalRecording -> "录音中…"
            else -> null
        }


        if (wide) {
            val inputOnLeft = settingsState.voiceModePaneOrder == VoiceModePaneOrder.INPUT_LEFT
            Column(
                modifier = contentModifier.padding(horizontal = 20.dp, vertical = 14.dp),
            ) {
                VoiceHeader(
                    connected = connected,
                    frontApp = frontApp,
                    remote = remote,
                    onExit = onExit,
                    onSetRemote = onSetRemote,
                    wide = true,
                    inboxCount = pendingInboxCount,
                    onOpenInbox = { showInboxOverlay = true },
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val editorPane: @Composable () -> Unit = {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                            ) {
                                VoiceEditableInputCard(
                                    value = editorValue,
                                    onValueChange = handleEditorValueChange,
                                    connected = connected,
                                    hasMicPermission = hasMicPermission,
                                    readable = macInputReadable,
                                    isDirty = isDirty,
                                    saving = saving,
                                    isFocused = editorFocused,
                                    error = editorError ?: error,
                                    syncNote = syncNote,
                                    conflictRemoteText = syncState.conflict?.remoteText,
                                    onUseRemote = { applySyncState(MacInputSyncEngine.resolveUseRemote(syncState)) },
                                    onForceLocal = {
                                        syncState = MacInputSyncEngine.resolveForceLocal(syncState)
                                        scope.launch { saveEditorToMac(submit = false, force = true) }
                                    },
                                    onFocusChange = { editorFocused = it },
                                    onRefresh = handleEditorRefresh,
                                    onSaveNow = {
                                        scope.launch { saveEditorToMac(submit = false) }
                                    },
                                    onDismissKeyboard = handleEditorDismissKeyboard,
                                    focusRequester = editorFocusRequester,
                                    imeVisible = imeVisible,
                                    realtimePush = wsPushActive && socketState.isConnected,
                                    busyBadge = editorBusyBadge,
                                    onTextLayoutResult = { editorTextLayout = it },
                                    syncNoteIsError = editorError != null,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            if (!imeVisible) {
                                TabletKeysCard(
                                    enabled = connected,
                                    onKey = onSendKey,
                                    onText = onSendText,
                                    onInterceptKey = handleEditorKey,
                                )
                            }
                        }
                    }

                    val seamColumn: @Composable () -> Unit = {
                        Box(
                            modifier = Modifier
                                .width(34.dp)
                                .fillMaxHeight(),
                        ) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .padding(vertical = 10.dp)
                                    .width(1.dp)
                                    .fillMaxHeight()
                                    .background(colors.line.copy(alpha = 0.55f)),
                            )
                            Surface(
                                onClick = {
                                    feedback.perform(FeedbackCue.KEY_TAP)
                                    appSettings.toggleVoiceModePaneOrder()
                                },
                                shape = RoundedCornerShape(13.dp),
                                color = colors.card,
                                contentColor = colors.text,
                                border = BorderStroke(1.dp, colors.line),
                                shadowElevation = 2.dp,
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .size(width = 26.dp, height = 46.dp)
                                    .semantics {
                                        contentDescription = "互换语音模式左右两栏"
                                        stateDescription = settingsState.voiceModePaneOrder.label
                                        role = Role.Button
                                    },
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    SwapArrowsGlyph(modifier = Modifier.size(14.dp), color = colors.text)
                                }
                            }
                        }
                    }

                    val talkPane: @Composable () -> Unit = {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            VoiceTalkArea(
                                gesture = gesture,
                                hasMicPermission = hasMicPermission,
                                connected = connected,
                                recording = recording,
                                finishing = finishing,
                                externalRecording = externalRecording,
                                status = status,
                                onRequestPermission = onRequestPermission,
                                onStartTalk = handleStartTalkWithCursorSync,
                                onStopTalk = onStopTalk,
                                onCancelTalk = onCancelTalk,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                            )
                            VoiceActionPair(
                                enabled = hasText && connected && !gesture.pressed && !recording,
                                resetKey = Triple(recording, editorValue.text, hasText),
                                onUndoRound = handleUndoRoundAction,
                                onClear = handleClearInputAction,
                                onSend = handleSendInputAction,
                                height = 54.dp,
                            )
                        }
                    }

                    if (inputOnLeft) {
                        Box(Modifier.weight(0.62f).fillMaxHeight()) { editorPane() }
                        seamColumn()
                        Box(Modifier.weight(0.38f).fillMaxHeight()) { talkPane() }
                    } else {
                        Box(Modifier.weight(0.38f).fillMaxHeight()) { talkPane() }
                        seamColumn()
                        Box(Modifier.weight(0.62f).fillMaxHeight()) { editorPane() }
                    }
                }
            }
        } else {
            // 窄屏：大按钮占可用高度 36%，并限制在 220..300dp；其余给顶部状态、输入框预览和取消 / 反馈区。
            val minH = if (tabletPortrait) TabletPortraitButtonMinHeight else CompactButtonMinHeight
            val maxH = if (tabletPortrait) TabletPortraitButtonMaxHeight else CompactButtonMaxHeight
            val buttonHeight = if (this@BoxWithConstraints.maxHeight.value.isFinite()) {
                (this@BoxWithConstraints.maxHeight * CompactButtonHeightFraction).coerceIn(minH, maxH)
            } else {
                280.dp
            }
            Column(
                modifier = contentModifier.padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                VoiceHeader(
                    connected = connected,
                    frontApp = frontApp,
                    remote = remote,
                    onExit = onExit,
                    onSetRemote = onSetRemote,
                    wide = false,
                    inboxCount = pendingInboxCount,
                    onOpenInbox = { showInboxOverlay = true },
                )
                Spacer(Modifier.height(10.dp))
                VoiceEditableInputCard(
                    value = editorValue,
                    onValueChange = handleEditorValueChange,
                    connected = connected,
                    hasMicPermission = hasMicPermission,
                    readable = macInputReadable,
                    isDirty = isDirty,
                    saving = saving,
                    isFocused = editorFocused,
                    error = editorError ?: error,
                    syncNote = syncNote,
                    conflictRemoteText = syncState.conflict?.remoteText,
                    onUseRemote = { applySyncState(MacInputSyncEngine.resolveUseRemote(syncState)) },
                    onForceLocal = {
                        syncState = MacInputSyncEngine.resolveForceLocal(syncState)
                        scope.launch { saveEditorToMac(submit = false, force = true) }
                    },
                    onFocusChange = { editorFocused = it },
                    onRefresh = handleEditorRefresh,
                    onSaveNow = {
                        scope.launch { saveEditorToMac(submit = false) }
                    },
                    onDismissKeyboard = handleEditorDismissKeyboard,
                    focusRequester = editorFocusRequester,
                    imeVisible = imeVisible,
                    realtimePush = wsPushActive && socketState.isConnected,
                    busyBadge = editorBusyBadge,
                    onTextLayoutResult = { editorTextLayout = it },
                    syncNoteIsError = editorError != null,
                    compact = !tabletPortrait,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                )
                if (!imeVisible) {
                    Spacer(Modifier.height(10.dp))
                    if (tabletPortrait) {
                        TabletKeysCard(
                            enabled = connected,
                            onKey = onSendKey,
                            onText = onSendText,
                            onInterceptKey = handleEditorKey,
                        )
                    } else {
                        HomeKeysSection(
                            enabled = connected,
                            onKey = onSendKey,
                            onText = onSendText,
                            onInterceptKey = handleEditorKey,
                            twoRowVoiceLayout = true,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    VoiceTalkArea(
                        gesture = gesture,
                        hasMicPermission = hasMicPermission,
                        connected = connected,
                        recording = recording,
                        finishing = finishing,
                        externalRecording = externalRecording,
                        status = status,
                        onRequestPermission = onRequestPermission,
                        onStartTalk = handleStartTalkWithCursorSync,
                        onStopTalk = onStopTalk,
                        onCancelTalk = onCancelTalk,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(buttonHeight),
                    )
                    Spacer(Modifier.height(10.dp))
                    VoiceActionPair(
                        enabled = hasText && connected && !gesture.pressed && !recording,
                        resetKey = Triple(recording, editorValue.text, hasText),
                        onUndoRound = handleUndoRoundAction,
                        onClear = handleClearInputAction,
                        onSend = handleSendInputAction,
                        height = if (tabletPortrait) 52.dp else 46.dp,
                    )
                }
            }
        }
        }

        val isTabletVoice = wide || tabletPortrait
        val safeInboxApi = api ?: remember { BackseatApi() }
        if (isTabletVoice) {
            RightSlideDrawerHost(
                visible = showInboxOverlay,
                maxDrawerWidth = 480.dp,
                onDismiss = { showInboxOverlay = false },
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "灵感收件箱",
                            color = colors.text,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                        )
                        Surface(
                            onClick = { showInboxOverlay = false },
                            shape = CircleShape,
                            color = colors.card,
                            contentColor = colors.textSoft,
                            border = BorderStroke(1.dp, colors.line),
                            modifier = Modifier
                                .size(34.dp)
                                .semantics {
                                    contentDescription = "关闭"
                                    role = Role.Button
                                },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                XGlyph(color = colors.textSoft, modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(colors.line.copy(alpha = 0.6f)),
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    ) {
                        InboxPanel(
                            api = safeInboxApi,
                            host = host,
                            port = port,
                            token = token,
                            connected = connected,
                            showTitle = false,
                            quickDraftText = editorValue.text.takeIf { it.isNotBlank() },
                            onSaveQuickDraft = {
                                val text = editorValue.text.trim()
                                if (text.isNotEmpty()) {
                                    inboxStore.add(text)
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        } else if (showInboxOverlay) {
            PhoneInboxBottomSheet(
                maxHeight = this@BoxWithConstraints.maxHeight * 0.86f,
                api = safeInboxApi,
                host = host,
                port = port,
                token = token,
                connected = connected,
                quickDraftText = editorValue.text.takeIf { it.isNotBlank() },
                onSaveQuickDraft = {
                    val text = editorValue.text.trim()
                    if (text.isNotEmpty()) {
                        inboxStore.add(text)
                    }
                },
                onDismiss = { showInboxOverlay = false },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PhoneInboxBottomSheet(
    maxHeight: androidx.compose.ui.unit.Dp,
    api: BackseatApi,
    host: String,
    port: Int,
    token: String,
    connected: Boolean,
    quickDraftText: String?,
    onSaveQuickDraft: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.backseatColors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.bg,
        contentColor = colors.text,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = maxHeight)
                .navigationBarsPadding()
                .imePadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "灵感收件箱",
                    color = colors.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = onDismiss,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.height(34.dp),
                ) {
                    Text("完成", color = colors.accent, fontWeight = FontWeight.SemiBold)
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(colors.line.copy(alpha = 0.6f)),
            )
            InboxPanel(
                api = api,
                host = host,
                port = port,
                token = token,
                connected = connected,
                showTitle = false,
                quickDraftText = quickDraftText,
                onSaveQuickDraft = onSaveQuickDraft,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** 窄屏下大按钮是否已进入「收尾 / 发送中」——ViewModel 在 stopTalk 里会先把 status 置为「正在收尾…」。 */
private fun isFinishingStatus(status: String): Boolean =
    status.contains("收尾") || status.contains("发送中")

/**
 * 大按钮：把 `TalkGestureState` 映射成 [VoiceButtonVisual]，挂上 `Modifier.talkGesture`、
 * 触觉反馈与无障碍语义。
 *
 * 回调约定：
 * - `Modifier.talkGesture` 内部保证每个手势只在结束时回调一次 `onEnd(cancelled)`；
 * - `cancelled == true` → [onCancelTalk]，否则 → [onStopTalk]；
 * - 手指离开 / 系统取消 / 组合被销毁时由 `detectTalkGesture` 的 `finally` 走取消分支，同样只一次；
 * - 没有权限时不是 talkGesture 而是 clickable → [onRequestPermission]；
 * - 外部录音时（手指不在按钮上）不是 talkGesture 而是 clickable → [onStopTalk]。
 */
@Composable
private fun VoiceTalkArea(
    gesture: TalkGestureState,
    hasMicPermission: Boolean,
    connected: Boolean,
    recording: Boolean,
    finishing: Boolean,
    externalRecording: Boolean,
    status: String,
    onRequestPermission: () -> Unit,
    onStartTalk: () -> Unit,
    onStopTalk: () -> Unit,
    onCancelTalk: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.backseatColors
    val feedback = rememberBackseatFeedback()
    val currentOnRequestPermission by rememberUpdatedState(onRequestPermission)
    val currentOnStartTalk by rememberUpdatedState(onStartTalk)
    val currentOnStopTalk by rememberUpdatedState(onStopTalk)
    val currentOnCancelTalk by rememberUpdatedState(onCancelTalk)

    // 只在「按住」期间计时；松手 / 取消后自动归零。
    val elapsedSeconds = rememberElapsedSeconds(active = gesture.pressed)

    val visual = when {
        // 取消区优先于一切：手指在取消区时，就算还没真正开麦，松手也是取消。
        gesture.pressed && gesture.cancelArmed -> VoiceButtonVisual.CancelArmed
        gesture.pressed && !recording -> VoiceButtonVisual.Preparing
        gesture.pressed -> VoiceButtonVisual.Holding
        finishing -> VoiceButtonVisual.Finishing
        externalRecording -> VoiceButtonVisual.ExternalRecording
        !hasMicPermission -> VoiceButtonVisual.NeedsPermission
        !connected -> VoiceButtonVisual.Disconnected
        else -> VoiceButtonVisual.Idle
    }

    // 关键：按下后 ViewModel 会立刻把 recording 置为 true，enabled 不能因此变成 false，
    // 否则 talkGesture 的 pointerInput 会重启并把这一轮当成「取消」收尾。
    // 所以按住期间（gesture.pressed）始终让手势保持启用；只有手指不在按钮上时，
    // recording / 收尾中才禁用按住手势（外部录音改由点击结束）。
    // 连接断开时 enabled 变 false，进行中的手势会被安全地按取消收尾（onCancelTalk）。
    val gestureEnabled = hasMicPermission && connected && (!recording || gesture.pressed)

    val gestureModifier = if (hasMicPermission) {
        Modifier.talkGesture(
            state = gesture,
            enabled = gestureEnabled,
            onStart = {
                // 落指反馈：仅震动不播提示音，避免被平板麦克风录入。
                feedback.perform(FeedbackCue.VOICE_START)
                currentOnStartTalk()
            },
            onEnd = { cancelled ->
                if (cancelled) currentOnCancelTalk() else currentOnStopTalk()
            },
            onCancelArmedChanged = { armed ->
                // 进入取消区：重震 + 低音提示；滑回可发送区：轻震 + 轻滴答。
                feedback.perform(
                    if (armed) FeedbackCue.UNDO_CANCEL else FeedbackCue.LIGHT_TICK,
                )
            },
        )
    } else {
        Modifier.clickable(
            role = Role.Button,
            onClickLabel = "授予麦克风权限",
            onClick = { currentOnRequestPermission() },
        )
    }

    val stopModifier = if (visual == VoiceButtonVisual.ExternalRecording) {
        Modifier.clickable(
            role = Role.Button,
            onClickLabel = "结束并发送",
            onClick = { currentOnStopTalk() },
        )
    } else {
        Modifier
    }

    val description = when (visual) {
        VoiceButtonVisual.NeedsPermission -> "需要麦克风权限，点击授权"
        VoiceButtonVisual.Disconnected -> "未连接 Mac"
        VoiceButtonVisual.Finishing -> "正在发送"
        VoiceButtonVisual.Preparing -> "正在开麦"
        VoiceButtonVisual.ExternalRecording -> "正在录音，点击结束并发送"
        VoiceButtonVisual.Holding, VoiceButtonVisual.CancelArmed, VoiceButtonVisual.Idle -> "按住说话"
    }
    val stateText = when (visual) {
        VoiceButtonVisual.Idle -> "按住开始说话，上滑取消"
        VoiceButtonVisual.NeedsPermission -> "未授予麦克风权限"
        VoiceButtonVisual.Disconnected -> "未连接 Mac，暂时不能说话"
        VoiceButtonVisual.Preparing -> "正在开麦"
        VoiceButtonVisual.Holding -> "正在录音，松开结束，上滑取消"
        VoiceButtonVisual.CancelArmed -> "已进入取消区，松开取消"
        VoiceButtonVisual.Finishing -> "正在发送"
        VoiceButtonVisual.ExternalRecording -> "正在录音"
    }

    val shape = RoundedCornerShape(32.dp)
    Box(modifier = modifier.clip(shape)) {
        VoiceTalkButtonVisual(
            visual = visual,
            elapsedSeconds = elapsedSeconds,
            status = status,
            modifier = Modifier.fillMaxSize(),
        )
        // 单独一层处理按住说话 / 外部录音点击；玻璃层在下面画背景和内容。
        Box(
            modifier = Modifier
                .matchParentSize()
                .then(gestureModifier)
                .then(stopModifier)
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                    contentDescription = description
                    stateDescription = stateText
                    // 触摸时由 talkGesture 处理；这一条是给 TalkBack / 开关控制用的点击开始。
                    if (visual == VoiceButtonVisual.Idle) {
                        onClick(label = "开始说话") {
                            currentOnStartTalk()
                            true
                        }
                    }
                    if (visual == VoiceButtonVisual.ExternalRecording) {
                        customActions = listOf(
                            CustomAccessibilityAction("取消这一轮") {
                                currentOnCancelTalk()
                                true
                            },
                        )
                    }
                },
        )
    }
}

/**
 * 录音时长（秒）：仅在 `active == true` 时计时，切回 false 立刻归零。
 */
@Composable
private fun rememberElapsedSeconds(active: Boolean): Int {
    var seconds by remember { mutableIntStateOf(0) }
    LaunchedEffect(active) {
        seconds = 0
        if (!active) return@LaunchedEffect
        while (true) {
            delay(1_000)
            seconds += 1
        }
    }
    return if (active) seconds else 0
}

// ---------------------------------------------------------------------------
// 顶部极简状态
// ---------------------------------------------------------------------------

/**
 * 顶部栏（对齐 iOS VoiceModeView）：
 * 左边「切换模式」胶囊（双箭头图标）；右边是 Mac 连接点 + 前台 App / 连接中。
 * 不再单独占一行放「前台」「Mac 已连接」「离开电脑模式」。
 */
@Composable
private fun VoiceHeader(
    connected: Boolean,
    frontApp: String,
    remote: Boolean,
    onExit: () -> Unit,
    onSetRemote: ((Boolean) -> Unit)?,
    wide: Boolean,
    inboxCount: Int = 0,
    onOpenInbox: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.backseatColors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (wide) 10.dp else 6.dp),
    ) {
        if (wide) {
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(colors.card)
                    .border(1.dp, colors.line, CircleShape)
                    .heightIn(min = 38.dp)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (connected) colors.ok else colors.dangerText),
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    text = if (connected) "Mac · ${frontApp.trim().ifBlank { "—" }}" else "连接中…",
                    color = colors.textSoft,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 220.dp),
                )
            }
            if (onSetRemote != null) {
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (remote) colors.ok.copy(alpha = 0.14f) else colors.card)
                        .border(
                            1.dp,
                            if (remote) colors.ok.copy(alpha = 0.55f) else colors.line,
                            CircleShape,
                        )
                        .clickable(enabled = connected, role = Role.Switch) { onSetRemote(!remote) }
                        .heightIn(min = 38.dp)
                        .padding(horizontal = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    val tint = when {
                        !connected -> colors.text3
                        remote -> colors.okText
                        else -> colors.text
                    }
                    WalkGlyph(Modifier.size(14.dp), tint)
                    Text(
                        text = if (remote) "遥控中" else "离开电脑",
                        color = tint,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            if (onOpenInbox != null) {
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(colors.card)
                        .border(1.dp, if (inboxCount > 0) colors.accent.copy(alpha = 0.45f) else colors.line, CircleShape)
                        .clickable(role = Role.Button, onClickLabel = "打开灵感收件箱", onClick = onOpenInbox)
                        .heightIn(min = 38.dp)
                        .padding(horizontal = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(
                        text = if (inboxCount > 0) "灵感 $inboxCount" else "灵感",
                        color = if (inboxCount > 0) colors.accent else colors.text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(colors.card)
                    .border(1.dp, colors.line, CircleShape)
                    .clickable(role = Role.Button, onClickLabel = "退出语音模式", onClick = onExit)
                    .heightIn(min = 38.dp)
                    .padding(horizontal = 15.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "退出语音模式",
                    color = colors.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        } else {
            val feedback = rememberBackseatFeedback()
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(colors.card)
                    .border(1.dp, colors.line, CircleShape)
                    .clickable(role = Role.Button, onClickLabel = "切换到普通模式", onClick = onExit)
                    .heightIn(min = 38.dp)
                    .padding(horizontal = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "⇄",
                    color = colors.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = "模式",
                    color = colors.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.weight(1f))
            if (onSetRemote != null) {
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (remote) colors.ok.copy(alpha = 0.14f) else colors.card)
                        .border(
                            1.dp,
                            if (remote) colors.ok.copy(alpha = 0.55f) else colors.line,
                            CircleShape,
                        )
                        .clickable(enabled = connected, role = Role.Switch) {
                            feedback.perform(FeedbackCue.KEY_TAP)
                            onSetRemote(!remote)
                        }
                        .heightIn(min = 36.dp)
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val tint = when {
                        !connected -> colors.text3
                        remote -> colors.okText
                        else -> colors.text
                    }
                    WalkGlyph(Modifier.size(13.dp), tint)
                    Text(
                        text = if (remote) "遥控中" else "离开电脑",
                        color = tint,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
            if (onOpenInbox != null) {
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(colors.card)
                        .border(1.dp, if (inboxCount > 0) colors.accent.copy(alpha = 0.45f) else colors.line, CircleShape)
                        .clickable(role = Role.Button, onClickLabel = "打开灵感收件箱", onClick = onOpenInbox)
                        .heightIn(min = 36.dp)
                        .padding(horizontal = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (inboxCount > 0) "灵感$inboxCount" else "灵感",
                        color = if (inboxCount > 0) colors.accent else colors.text,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(colors.card)
                    .heightIn(min = 36.dp)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (connected) colors.ok else colors.dangerText),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (connected) frontApp.trim().ifBlank { "Mac" } else "连接中…",
                    color = colors.textSoft,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 96.dp),
                )
            }
        }
    }
}

/**
 * 语音模式防误触双胶囊操作栏：
 * - 轻点一次进入 2.8s 待确认态（文案提示「再点/上滑撤回」或「再点/上滑发送」），再点一次执行；
 * - 按住直接上滑 ≥ 44dp 松手直接执行（滑回取消）；
 * - 长按左侧「撤回上段」原地 ≥ 550ms 未上滑时弹出确认框，确认后才清空全部。
 */
@Composable
private fun VoiceActionPair(
    enabled: Boolean,
    resetKey: Any,
    onUndoRound: () -> Unit,
    onClear: () -> Unit,
    onSend: () -> Unit,
    height: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.backseatColors
    val feedback = rememberBackseatFeedback()
    var showClearConfirm by remember { mutableStateOf(false) }
    var armedUndo by remember { mutableStateOf(false) }
    var armedSend by remember { mutableStateOf(false) }

    LaunchedEffect(enabled, resetKey) {
        armedUndo = false
        armedSend = false
    }
    LaunchedEffect(armedUndo) {
        if (armedUndo) {
            delay(2_800L)
            armedUndo = false
        }
    }
    LaunchedEffect(armedSend) {
        if (armedSend) {
            delay(2_800L)
            armedSend = false
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(height),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        GuardedVoiceActionButton(
            label = "撤回上段",
            armedLabel = "再点/上滑撤回",
            swipeLabel = "松手撤回 ↶",
            enabled = enabled,
            armed = armedUndo,
            baseBg = colors.accent.copy(alpha = if (enabled) 0.12f else 0.06f),
            armedBg = colors.accent.copy(alpha = 0.24f),
            borderColor = colors.accent.copy(alpha = if (armedUndo) 0.72f else if (enabled) 0.36f else 0.15f),
            contentColor = colors.accent,
            leadingIcon = { tint ->
                UndoGlyph(color = tint, modifier = Modifier.size(16.dp))
            },
            onArmToggle = {
                armedSend = false
                armedUndo = true
            },
            onExecute = {
                armedUndo = false
                onUndoRound()
            },
            onLongPress = {
                armedUndo = false
                armedSend = false
                feedback.perform(FeedbackCue.UNDO_CANCEL)
                showClearConfirm = true
            },
            executeCue = FeedbackCue.UNDO_CANCEL,
            contentDesc = "撤回上段（再点或上滑确认，长按清空全部）",
            modifier = Modifier
                .weight(0.95f)
                .fillMaxHeight(),
        )
        GuardedVoiceActionButton(
            label = "↑ 发送",
            armedLabel = "再点/上滑发送",
            swipeLabel = "松手发送 ↑",
            enabled = enabled,
            armed = armedSend,
            baseBg = colors.ok.copy(alpha = if (enabled) 1f else 0.38f),
            armedBg = colors.ok,
            borderColor = if (armedSend) Color.White.copy(alpha = 0.78f) else Color.Transparent,
            contentColor = Color.White,
            leadingIcon = null,
            onArmToggle = {
                armedUndo = false
                armedSend = true
            },
            onExecute = {
                armedSend = false
                onSend()
            },
            onLongPress = null,
            executeCue = FeedbackCue.CONFIRM,
            contentDesc = "发送（再点或上滑确认）",
            modifier = Modifier
                .weight(1.05f)
                .fillMaxHeight(),
        )
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            containerColor = colors.card,
            title = { Text("清空整个输入框？", fontWeight = FontWeight.Bold) },
            text = { Text("会清掉 Mac 当前输入框里的全部文字。如果只想撤回刚才那一段，点取消后确认「撤回上段」即可。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearConfirm = false
                        feedback.perform(FeedbackCue.UNDO_CANCEL)
                        onClear()
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = colors.dangerText),
                ) {
                    Text("清空全部", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun GuardedVoiceActionButton(
    label: String,
    armedLabel: String,
    swipeLabel: String,
    enabled: Boolean,
    armed: Boolean,
    baseBg: Color,
    armedBg: Color,
    borderColor: Color,
    contentColor: Color,
    leadingIcon: (@Composable (Color) -> Unit)?,
    onArmToggle: () -> Unit,
    onExecute: () -> Unit,
    onLongPress: (() -> Unit)?,
    executeCue: FeedbackCue,
    contentDesc: String,
    modifier: Modifier = Modifier,
) {
    val feedback = rememberBackseatFeedback()
    val swipeThresholdPx = with(LocalDensity.current) { 44.dp.toPx() }
    var dragOffsetY by remember { mutableIntStateOf(0) }
    var swipeReady by remember { mutableStateOf(false) }

    val latestEnabled by rememberUpdatedState(enabled)
    val latestArmed by rememberUpdatedState(armed)
    val latestOnArmToggle by rememberUpdatedState(onArmToggle)
    val latestOnExecute by rememberUpdatedState(onExecute)
    val latestOnLongPress by rememberUpdatedState(onLongPress)

    val textColor = when {
        !enabled && contentColor == Color.White -> Color.White.copy(alpha = 0.72f)
        !enabled -> contentColor.copy(alpha = 0.40f)
        else -> contentColor
    }
    val displayLabel = when {
        swipeReady -> swipeLabel
        armed -> armedLabel
        else -> label
    }

    Box(
        modifier = modifier
            .offset { IntOffset(0, dragOffsetY) }
            .clip(CircleShape)
            .background(if (armed || swipeReady) armedBg else baseBg)
            .then(
                if (borderColor != Color.Transparent) {
                    Modifier.border(if (armed || swipeReady) 1.5.dp else 1.dp, borderColor, CircleShape)
                } else {
                    Modifier
                },
            )
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitPointerEventScope {
                    while (true) {
                        val downEvent = awaitPointerEvent(PointerEventPass.Main)
                        val down = downEvent.changes.firstOrNull { it.pressed && !it.previousPressed } ?: continue
                        val pointerId = down.id
                        val startY = down.position.y
                        val startedAt = System.currentTimeMillis()
                        var firedLongPress = false
                        var localSwipeReady = false

                        while (true) {
                            val remainingMs = (580L - (System.currentTimeMillis() - startedAt)).coerceAtLeast(0L)
                            val event = if (!firedLongPress && !localSwipeReady && latestOnLongPress != null && remainingMs > 0L) {
                                withTimeoutOrNull(remainingMs) {
                                    awaitPointerEvent(PointerEventPass.Main)
                                }
                            } else {
                                awaitPointerEvent(PointerEventPass.Main)
                            }
                            if (event == null) {
                                // 手指静止按满 580ms，无需挪动即可触发清空确认框。
                                if (!firedLongPress && !localSwipeReady && latestOnLongPress != null) {
                                    firedLongPress = true
                                    dragOffsetY = 0
                                    swipeReady = false
                                    latestOnLongPress?.invoke()
                                }
                                continue
                            }
                            val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                            if (!change.pressed) {
                                dragOffsetY = 0
                                swipeReady = false
                                if (!firedLongPress && latestEnabled) {
                                    if (localSwipeReady) {
                                        feedback.perform(executeCue)
                                        latestOnExecute()
                                    } else if (latestArmed) {
                                        feedback.perform(executeCue)
                                        latestOnExecute()
                                    } else {
                                        feedback.perform(FeedbackCue.LIGHT_TICK)
                                        latestOnArmToggle()
                                    }
                                }
                                break
                            }
                            val dy = startY - change.position.y
                            if (dy > 6f) {
                                val visualShift = -(dy * 0.28f).coerceAtMost(14f).roundToInt()
                                dragOffsetY = visualShift
                            } else {
                                dragOffsetY = 0
                            }
                            val nowReady = dy >= swipeThresholdPx
                            if (nowReady != localSwipeReady) {
                                localSwipeReady = nowReady
                                swipeReady = nowReady
                                feedback.perform(
                                    if (nowReady) executeCue else FeedbackCue.LIGHT_TICK,
                                )
                            }
                            if (!firedLongPress && !localSwipeReady && dy < 16f &&
                                latestOnLongPress != null &&
                                System.currentTimeMillis() - startedAt >= 580L
                            ) {
                                firedLongPress = true
                                dragOffsetY = 0
                                swipeReady = false
                                latestOnLongPress?.invoke()
                            }
                            change.consume()
                        }
                    }
                }
            }
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = contentDesc
                onClick(label = displayLabel) {
                    if (!enabled) return@onClick false
                    if (armed) onExecute() else onArmToggle()
                    true
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (!armed && !swipeReady && leadingIcon != null) {
                leadingIcon(textColor)
            }
            Text(
                text = displayLabel,
                color = textColor,
                fontSize = if (armed || swipeReady) 13.5.sp else 14.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
    }
}
