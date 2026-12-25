package dev.backseat.android.feature.voicemode

import kotlinx.coroutines.isActive
import dev.backseat.android.feature.home.HomeKeysSection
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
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
import dev.backseat.android.feature.talk.TalkGestureState
import dev.backseat.android.feature.talk.rememberTalkGestureState
import dev.backseat.android.feature.talk.talkGesture
import dev.backseat.android.ui.theme.backseatColors
import kotlinx.coroutines.delay

/** 宽屏（平板 / 横屏）断点：左信息区 + 右大按钮两栏；窄屏仍是一列。 */
private val VoiceModeWideBreakpoint = 600.dp

/**
 * 窄屏下大按钮占可用高度的比例。
 *
 * 之前 0.52 会让按钮在手机上接近半屏，按住时过于压迫、也容易误触底部「清空 / 发送」；
 * 降到 0.36，并配合 [CompactButtonMaxHeight] 给输入框预览和取消区留出空间。
 */
private const val CompactButtonHeightFraction = 0.36f

/** 窄屏大按钮的最大高度：高屏手机上不再继续长成半屏。 */
private val CompactButtonMaxHeight = 300.dp

/** 窄屏大按钮的最小高度：矮屏手机仍保证按住区域。 */
private val CompactButtonMinHeight = 220.dp

/** 宽屏下按钮最大尺寸（再大就居中留白，避免平板上出现巨型按钮）。 */
private val WideButtonMaxWidth = 420.dp
private val WideButtonMaxHeight = 300.dp

/**
 * Backseat「极致语音模式」全屏页面（Android 版 iOS `apps/Phone/VoiceMode.swift`）。
 *
 * 一屏只有一个核心动作：**按住大按钮说话**。
 * - 按住：麦克风开始收音，下方大按钮变成录音面板（波形 +「松开 结束」+ 计时）；
 * - 上滑超过 `TalkCancelThreshold`（150dp）：上方内容区变成红色「松开 取消」；滑回按钮会恢复；
 * - 松手：在取消区 → `onCancelTalk()`；否则 → `onStopTalk()`；同一手势只会回调一次
 *   （由 `Modifier.talkGesture` / `detectTalkGesture` 的 `finish` 守卫保证）；
 * - 松手后 `recording == true` 且 status 进入「收尾 / 发送中」→ 显示「正在发送…」；
 * - 结果通过 [status]、[lastText]、[error] 展示（已发送文字可滚动、错误红底、已取消灰底）；
 * - 没有麦克风权限时整块按钮是授权入口，点它调用 [onRequestPermission]；
 * - 未连接 Mac / 正在收尾 / 外部开始录音时按住手势禁用（不会误开麦）；外部录音时点击按钮结束并发送。
 *
 * 布局：
 * - 宽 >= 600dp：顶部状态栏 + 左信息区 / 右大按钮（按钮居中，最大 420dp × 300dp）；
 * - 窄屏：顶部状态栏 + 中部信息/取消区 + 底部大按钮（高 = 可用高度 × 0.36，220..300dp）。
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
    onClearInput: () -> Unit = {},
    onSendInput: () -> Unit = {},
) {
    val colors = MaterialTheme.backseatColors

    // 电脑输入框预览：和 iOS VoiceModeView 一样，进入/空闲时读一次，之后每 2 秒刷新；说话时不读。
    // null = 当前 App 读不出输入框（终端等）；空串 = 空的输入框。
    var macText by remember(host, port, token) { mutableStateOf<String?>("") }
    var macInputReadable by remember(host, port, token) { mutableStateOf(true) }
    var inputRefreshTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(api, host, port, token, connected, recording, inputRefreshTick) {
        val client = api
        if (client == null || !connected || recording || token.isBlank()) return@LaunchedEffect
        while (isActive) {
            try {
                val r = client.input(host, port, token)
                macInputReadable = r.ok
                macText = if (r.ok) r.text else null
            } catch (_: Exception) {
                // 请求失败不算「读不出来」，保留上一次读到的内容。
            }
            delay(2_000)
        }
    }
    // DSH NEXT 清空后 contenteditable 仍可能返回一个换行；把纯空白视为空输入框，
    // 否则「清空 / 发送」会一直可用，预览也不会显示「空的」。
    val previewText = if (macInputReadable) {
        macText.orEmpty().let { if (it.isBlank()) "" else it }
    } else {
        null
    }
    val hasText = hasDraft || !(previewText ?: "").isEmpty()

    // 整个页面共用一个手势状态：大按钮驱动它，上方取消区读取它。
    val gesture = rememberTalkGestureState()

    // 松手后、结果回来之前的短暂「收尾 / 发送中」；此时大按钮不能再次按住。
    val finishing = recording && !gesture.pressed && isFinishingStatus(status)
    // recording 由外部触发（例如 TalkBack 点击开始）：手指不在按钮上，点击按钮结束并发送。
    val externalRecording = recording && !gesture.pressed && !finishing

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(colors.bg)
            .then(if (applySafeInsets) Modifier.safeDrawingPadding() else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        val wide = maxWidth >= VoiceModeWideBreakpoint
        val contentModifier = Modifier
            .widthIn(max = 1040.dp)
            .fillMaxSize()

        if (wide) {
            Column(
                modifier = contentModifier.padding(horizontal = 24.dp, vertical = 16.dp),
            ) {
                VoiceHeader(
                    connected = connected,
                    frontApp = frontApp,
                    remote = remote,
                    onExit = onExit,
                )
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) {
                    Column(
                        modifier = Modifier
                            .weight(0.43f)
                            .fillMaxHeight()
                            .padding(end = 10.dp),
                    ) {
                        VoiceInfoPanel(
                            gesture = gesture,
                            finishing = finishing,
                            externalRecording = externalRecording,
                            connected = connected,
                            hasMicPermission = hasMicPermission,
                            status = status,
                            lastText = lastText,
                            error = error,
                            macText = previewText,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                        )
                        Spacer(Modifier.height(10.dp))
                        HomeKeysSection(
                            enabled = connected,
                            onKey = onSendKey,
                            onText = onSendText,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(0.57f)
                            .fillMaxHeight()
                            .padding(start = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        VoiceTalkArea(
                            gesture = gesture,
                            hasMicPermission = hasMicPermission,
                            connected = connected,
                            recording = recording,
                            finishing = finishing,
                            externalRecording = externalRecording,
                            status = status,
                            hasText = hasText,
                            onRequestPermission = onRequestPermission,
                            onStartTalk = onStartTalk,
                            onStopTalk = onStopTalk,
                            onCancelTalk = onCancelTalk,
                            onSendInput = { onSendInput(); inputRefreshTick++ },
                            onClearInput = { onClearInput(); inputRefreshTick++ },
                            modifier = Modifier
                                .widthIn(max = WideButtonMaxWidth)
                                .heightIn(max = WideButtonMaxHeight),
                        )
                    }
                }
            }
        } else {
            // 窄屏：大按钮占可用高度 36%，并限制在 220..300dp；其余给顶部状态、输入框预览和取消 / 反馈区。
            val buttonHeight = if (maxHeight.value.isFinite()) {
                (maxHeight * CompactButtonHeightFraction).coerceIn(
                    CompactButtonMinHeight,
                    CompactButtonMaxHeight,
                )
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
                )
                Spacer(Modifier.height(10.dp))
                VoiceInfoPanel(
                    gesture = gesture,
                    finishing = finishing,
                    externalRecording = externalRecording,
                    connected = connected,
                    hasMicPermission = hasMicPermission,
                    status = status,
                    lastText = lastText,
                    error = error,
                    macText = previewText,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                )
                Spacer(Modifier.height(10.dp))
                HomeKeysSection(
                    enabled = connected,
                    onKey = onSendKey,
                    onText = onSendText,
                )
                Spacer(Modifier.height(12.dp))
                VoiceTalkArea(
                    gesture = gesture,
                    hasMicPermission = hasMicPermission,
                    connected = connected,
                    recording = recording,
                    finishing = finishing,
                    externalRecording = externalRecording,
                    status = status,
                    hasText = hasText,
                    onRequestPermission = onRequestPermission,
                    onStartTalk = onStartTalk,
                    onStopTalk = onStopTalk,
                    onCancelTalk = onCancelTalk,
                    onSendInput = { onSendInput(); inputRefreshTick++ },
                    onClearInput = { onClearInput(); inputRefreshTick++ },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(buttonHeight),
                )
            }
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
    hasText: Boolean,
    onRequestPermission: () -> Unit,
    onStartTalk: () -> Unit,
    onStopTalk: () -> Unit,
    onCancelTalk: () -> Unit,
    onSendInput: () -> Unit,
    onClearInput: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.backseatColors
    val haptic = LocalHapticFeedback.current
    val currentOnRequestPermission by rememberUpdatedState(onRequestPermission)
    val currentOnStartTalk by rememberUpdatedState(onStartTalk)
    val currentOnStopTalk by rememberUpdatedState(onStopTalk)
    val currentOnCancelTalk by rememberUpdatedState(onCancelTalk)
    val currentOnSendInput by rememberUpdatedState(onSendInput)
    val currentOnClearInput by rememberUpdatedState(onClearInput)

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
                // 落指反馈：一次明确的震动，不用看屏幕也知道已经开始录音。
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                currentOnStartTalk()
            },
            onEnd = { cancelled ->
                if (cancelled) currentOnCancelTalk() else currentOnStopTalk()
            },
            onCancelArmedChanged = { armed ->
                // 进入取消区：重震一下；滑回可发送区：轻震提示。
                haptic.performHapticFeedback(
                    if (armed) HapticFeedbackType.LongPress else HapticFeedbackType.TextHandleMove,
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
        // iOS 大按钮底部有「清空 / 发送」；Android 做成真正可点的两个文字按钮（按住大按钮仍说话）。
        if (visual == VoiceButtonVisual.Idle) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(52.dp)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                TextButton(
                    onClick = { if (hasText) currentOnClearInput() },
                    enabled = hasText,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = colors.dangerText,
                        disabledContentColor = colors.text3,
                    ),
                    modifier = Modifier.heightIn(min = 44.dp),
                ) {
                    Text("← 清空", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
                TextButton(
                    onClick = { if (hasText) currentOnSendInput() },
                    enabled = hasText,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = colors.okText,
                        disabledContentColor = colors.text3,
                    ),
                    modifier = Modifier.heightIn(min = 44.dp),
                ) {
                    Text("发送 →", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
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
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.backseatColors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .clip(CircleShape)
                .background(colors.card)
                .border(1.dp, colors.line, CircleShape)
                .clickable(role = Role.Button, onClickLabel = "切换到普通模式", onClick = onExit)
                .heightIn(min = 44.dp)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "⇄",
                color = colors.text,
                fontSize = 19.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "切换模式",
                color = colors.text,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
        Spacer(Modifier.weight(1f))
        Row(
            modifier = Modifier
                .clip(CircleShape)
                .background(colors.card)
                .heightIn(min = 36.dp)
                .padding(horizontal = 12.dp),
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
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 150.dp),
            )
        }
    }
}
