package dev.backseat.android.feature.trackpad

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.backseat.android.data.AppSettingsState
import dev.backseat.android.data.BackseatApi
import dev.backseat.android.data.InputSocketClient
import dev.backseat.android.data.InputSocketProtocol
import dev.backseat.android.data.InputSocketState
import dev.backseat.android.data.rememberAppSettings
import dev.backseat.android.R
import dev.backseat.android.ui.theme.backseatColors
import java.util.Locale

/**
 * 触控板 feature（v2：WebSocket 8788 低延迟通道 + HTTP 8787 回退）：
 *
 * - 单指移动指针、轻点单击 / 连点双击三击、两指轻点右键（WS 优先，断线 HTTP 回退）；
 * - 两指滚动（自然滚动方向；灵敏度来自 AppSettings.scrollSensitivity；WS 可用时松手带 fling 惯性；断线 HTTP 回退）；
 * - 长按 0.45 秒后拖动 = 按住拖拽（down / mouse / up），断线时禁用并提示；
 * - 两指捏合 = 缩放（zoom，张开放大），断线时禁用并提示；
 * - 三/四指轻扫：读取 AppSettings.threeFingerAction / fourFingerAction，`keyFor(SwipeDirection)` 得到
 *   `app:`（WS 的 open，如 Mission Control）或 `/api/key` 键名；仅 WS 连接时支持 open，按键动作断线回退 HTTP；
 *   OFF（或该方向无映射）时消费事件但不发送任何动作；五指及以上忽略；
 * - 鼠标灵敏度、滚动灵敏度、触觉反馈实时读取 AppSettings（rememberAppSettings + collectAsStateWithLifecycle），
 *   设置页改完立即生效，不会因为设置变化而重启进行中的手势（手势协程用 rememberUpdatedState 读最新快照）。
 *
 * 只依赖 [BackseatApi] 与新建的 [InputSocketClient]；不持有、也不修改任何共享状态。
 * 进入界面时建立 WebSocket（端口 = 传入的 HTTP 端口 + 1，默认 8788），离开或切换连接时
 * 在 DisposableEffect 里取消协程、关闭 WebSocket 并尽力补发 up。
 *
 * 建议把它放进高度有界的容器（例如 Scaffold 内容区 + fillMaxSize）；
 * 中间触控区用 weight 撑满剩余高度，最小 240dp。
 *
 * 嵌入模式（[embedded] = true，供 compact 手机主屏的单页卡片使用）：只换外观与信息密度——
 * 自绘卡片底（[backseatColors] 的 card/pad）、顶部「触控板 + 全屏」小标题行、精简手势提示、
 * 隐藏地址 / 当前设置 / 长说明；WebSocket 通道、设置读取、手势与按钮回调完全复用同一套实现。
 * 宿主必须给嵌入模式一个有界高度（例如 `Modifier.fillMaxWidth().height(364.dp)`），
 * 且该高度在 `verticalScroll` 里也应显式传入，避免触控区 `weight` 拿到无限高度。
 * [showHeader] = false 仅给「全屏触控板」子页用：此时由宿主自己画返回栏 / 标题，其余与默认全屏一致。
 */
@Composable
fun TrackpadScreen(
    api: BackseatApi,
    host: String,
    port: Int,
    token: String,
    modifier: Modifier = Modifier,
    embedded: Boolean = false,
    onExpand: (() -> Unit)? = null,
    showHeader: Boolean = true,
) {
    val scope = rememberCoroutineScope()
    val taps = remember { TapTracker() }
    val inspection = LocalInspectionMode.current
    val haptic = LocalHapticFeedback.current

    // 设置读取：AppSettings.state 变化会触发重组，再通过 rememberUpdatedState 送进手势协程。
    val settingsState: AppSettingsState = rememberTrackpadSettingsState(inspection)
    val latestSettings by rememberUpdatedState(settingsState)
    val onHaptic: (TrackpadHaptic) -> Unit = remember(haptic) {
        { event ->
            when (event) {
                TrackpadHaptic.TOUCH_DOWN, TrackpadHaptic.TAP ->
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                TrackpadHaptic.LONG_PRESS, TrackpadHaptic.ACTION, TrackpadHaptic.CANCEL ->
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            }
        }
    }

    // 连接参数变化时重置状态（旧 sender/socket 会在 DisposableEffect 里被关闭）。
    var lastStatus by remember(api, host, port, token) { mutableStateOf("就绪") }
    var lastError by remember(api, host, port, token) { mutableStateOf<String?>(null) }

    val enabled = host.isNotBlank() && token.isNotBlank()
    val socket = remember(host, port, token) {
        InputSocketClient(host = host, httpPort = port, token = token)
    }
    val sender = remember(api, host, port, token, scope, socket) {
        TrackpadInputSender(
            api = api,
            host = host,
            port = port,
            token = token,
            socket = socket,
            scope = scope,
            onStatus = { status ->
                lastStatus = status
                lastError = null
            },
            onError = { message -> lastError = message },
        )
    }

    val socketState by socket.state.collectAsState()
    val wsReady = socketState is InputSocketState.Connected

    // 进入界面时连接 WebSocket；离开界面（或切换连接）时取消待发送帧、worker 与 WebSocket。
    // Preview 里不发起真实网络连接。
    DisposableEffect(sender, socket) {
        if (!inspection) socket.connect()
        onDispose {
            taps.reset()
            sender.close()
            socket.close()
        }
    }

    val colors = MaterialTheme.backseatColors
    val padShape = RoundedCornerShape(if (embedded) 16.dp else 24.dp)
    val socketText = remember(socketState, port, enabled, embedded) {
        if (embedded) {
            compactSocketStatusText(socketState, port, enabled)
        } else {
            socketStatusText(socketState, port, enabled)
        }
    }
    val socketColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant
        socketState is InputSocketState.Connected -> MaterialTheme.colorScheme.primary
        socketState is InputSocketState.Disconnected -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val cardShape = RoundedCornerShape(24.dp)
    val containerModifier = if (embedded) {
        modifier
            .fillMaxSize()
            .clip(cardShape)
            .background(colors.card)
            .border(1.dp, colors.line, cardShape)
    } else {
        modifier.fillMaxSize()
    }

    Column(
        modifier = containerModifier.padding(
            horizontal = if (embedded) 8.dp else 16.dp,
            vertical = if (embedded) 8.dp else 10.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(if (embedded) 6.dp else 10.dp),
    ) {
        if (embedded) {
            // 嵌入紧凑主屏时的卡片标题行：标题在左，「全屏」入口在右（对齐 iOS 触控板卡片）。
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(28.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "触控板",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.text3,
                    modifier = Modifier.semantics { heading() },
                )
                Spacer(Modifier.weight(1f))
                if (onExpand != null) {
                    Surface(
                        onClick = onExpand,
                        shape = CircleShape,
                        color = colors.raised,
                        contentColor = colors.text,
                        modifier = Modifier
                            .height(28.dp)
                            .semantics { contentDescription = "全屏触控板" },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            ExpandGlyph(Modifier.size(13.dp), colors.textSoft)
                            Text(
                                text = "全屏",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textSoft,
                            )
                        }
                    }
                }
            }
        } else if (showHeader) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "触控板",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "单指移动 · 轻点单击 · 长按拖拽 · 双指滚动/捏合 · 双指轻点右键 · 三/四指轻扫",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (enabled) {
                    Text(
                        text = "$host:$port · ws:${InputSocketProtocol.socketPort(port)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 8.dp, bottom = 2.dp),
                    )
                }
            }
        }

        // WebSocket 连接状态：连接中 / 已连接 / 断开（HTTP 回退，拖拽与缩放禁用）/ 重连。
        // 嵌入模式连接正常时隐藏这一行，把高度留给触控区；断开 / 回退时仍然明确提示。
        if (!embedded || !wsReady || !enabled) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(socketColor),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = socketText,
                    style = MaterialTheme.typography.bodySmall,
                    color = socketColor,
                    modifier = Modifier.weight(1f),
                )
                if (enabled && socketState is InputSocketState.Disconnected) {
                    TextButton(
                        onClick = { socket.connect() },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    ) {
                        Text("立即重连", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .heightIn(min = if (embedded) 120.dp else 240.dp)
                .clip(padShape)
                .background(if (embedded) colors.pad else MaterialTheme.colorScheme.surface)
                .border(
                    1.dp,
                    if (embedded) colors.padLine else MaterialTheme.colorScheme.outlineVariant,
                    padShape,
                )
                .then(
                    if (enabled) {
                        Modifier.pointerInput(sender, taps) {
                            detectTrackpadGestures(
                                sender = sender,
                                taps = taps,
                                settings = { latestSettings },
                                onHaptic = onHaptic,
                            )
                        }
                    } else {
                        Modifier
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            val dotColor = if (embedded) {
                colors.padDot
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.20f)
            }
            Canvas(Modifier.matchParentSize()) {
                val step = if (embedded) 18.dp.toPx() else 20.dp.toPx()
                val radius = if (embedded) 1.dp.toPx() else 1.1.dp.toPx()
                var y = step / 2f
                while (y < size.height) {
                    var x = step / 2f
                    while (x < size.width) {
                        drawCircle(color = dotColor, radius = radius, center = Offset(x, y))
                        x += step
                    }
                    y += step
                }
            }
            Column(
                modifier = Modifier.padding(if (embedded) 12.dp else 20.dp),
                horizontalAlignment = if (embedded) Alignment.Start else Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(if (embedded) 3.dp else 6.dp),
            ) {
                if (enabled) {
                    Icon(
                        painter = painterResource(R.drawable.ic_touch_app),
                        contentDescription = null,
                        tint = if (embedded) colors.text3 else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(30.dp),
                    )
                } else {
                    Text(
                        text = "未连接 Mac",
                        style = if (embedded) {
                            MaterialTheme.typography.titleSmall
                        } else {
                            MaterialTheme.typography.titleMedium
                        },
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (embedded) {
                    if (enabled) {
                        EmbeddedTrackpadHints(settingsState)
                    }
                } else {
                    val hintText = padHintText(false, enabled, wsReady, settingsState)
                    Text(
                        text = hintText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        lineHeight = 22.sp,
                    )
                }
                if (enabled && !wsReady) {
                    Text(
                        text = if (embedded) {
                            "拖拽 / 缩放 / 打开 App 等待 WebSocket 连接后可用"
                        } else {
                            "按住拖拽 / 捏合缩放 / 惯性 / 打开 App：等待 WebSocket 连接后可用\n三/四指快捷键仍可走 HTTP 回退"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = if (embedded) TextAlign.Start else TextAlign.Center,
                    )
                }
            }
        }

        if (!embedded) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = if (enabled) "最近操作：$lastStatus" else "未连接 Mac，无法操作",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                lastError?.let { message ->
                    Text(
                        text = "操作失败：$message",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Text(
                    text = "当前设置：鼠标灵敏度 ${formatSensitivity(settingsState.mouseSensitivity)}× · " +
                        "滚动灵敏度 ${formatSensitivity(settingsState.scrollSensitivity)}× · " +
                        "触觉反馈${if (settingsState.hapticEnabled) "已开启" else "已关闭"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FilledTonalButton(
                    onClick = {
                        val state = taps.next(SystemClock.uptimeMillis())
                        sender.click(right = false, state = state)
                        if (latestSettings.hapticEnabled) onHaptic(TrackpadHaptic.TAP)
                    },
                    enabled = enabled,
                    modifier = Modifier
                        .weight(1f)
                        .height(60.dp),
                ) {
                    Text(
                        text = "左键",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                OutlinedButton(
                    onClick = {
                        taps.reset()
                        sender.click(right = true, state = 1)
                        if (latestSettings.hapticEnabled) onHaptic(TrackpadHaptic.TAP)
                    },
                    enabled = enabled,
                    modifier = Modifier
                        .weight(1f)
                        .height(60.dp),
                ) {
                    Text(
                        text = "右键",
                        fontSize = 17.sp,
                    )
                }
            }

            Text(
                text = "手势：长按 0.45 秒后移动 = 拖拽；两指滑动 = 滚动（WS 下松手带惯性）；" +
                    "两指捏合 = 缩放（张开放大）；双指轻点 = 右键；三指 / 四指轻扫按上方设置触发（默认三指切换桌面，四指关闭）。" +
                    "WebSocket 断开时自动回退 HTTP（仅移动 / 滚动 / 点击 / 三、四指快捷键），拖拽、缩放、惯性、打开 App 禁用。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            // 嵌入主屏时对齐 iOS：卡片里只留标题 + 整块触控区；左右键/最近操作在全屏触控板里。
            lastError?.takeIf { it.isNotBlank() }?.let { message ->
                Text(
                    text = "操作失败：$message",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

/** 嵌入卡片右上角「全屏」入口的小图标：四个圆角括号（自绘，避免引入额外图标依赖）。 */
@Composable
private fun ExpandGlyph(modifier: Modifier = Modifier, color: androidx.compose.ui.graphics.Color) {
    Canvas(modifier) {
        val s = size.minDimension
        val stroke = (s * 0.11f).coerceAtLeast(1.2.dp.toPx())
        val inset = s * 0.17f
        val len = s * 0.28f
        val cap = androidx.compose.ui.graphics.StrokeCap.Round
        // 左上
        drawLine(color, Offset(inset, inset + len), Offset(inset, inset), stroke, cap = cap)
        drawLine(color, Offset(inset, inset), Offset(inset + len, inset), stroke, cap = cap)
        // 右上
        drawLine(color, Offset(s - inset - len, inset), Offset(s - inset, inset), stroke, cap = cap)
        drawLine(color, Offset(s - inset, inset), Offset(s - inset, inset + len), stroke, cap = cap)
        // 左下
        drawLine(color, Offset(inset, s - inset - len), Offset(inset, s - inset), stroke, cap = cap)
        drawLine(color, Offset(inset, s - inset), Offset(inset + len, s - inset), stroke, cap = cap)
        // 右下
        drawLine(color, Offset(s - inset - len, s - inset), Offset(s - inset, s - inset), stroke, cap = cap)
        drawLine(color, Offset(s - inset, s - inset), Offset(s - inset, s - inset - len), stroke, cap = cap)
    }
}

/** 嵌入模式下的 WebSocket 状态一句话（比全屏页精简，不抢触控区高度）。 */
private fun compactSocketStatusText(state: InputSocketState, httpPort: Int, enabled: Boolean): String {
    if (!enabled) return "未连接 Mac · WebSocket 不可用"
    return when (state) {
        InputSocketState.Idle -> "WebSocket 尚未连接（端口 ${InputSocketProtocol.socketPort(httpPort)}）"
        InputSocketState.Connecting -> "WebSocket 连接中…（端口 ${InputSocketProtocol.socketPort(httpPort)}）"
        is InputSocketState.Connected -> "WebSocket 已连接（端口 ${state.socketPort}）"
        is InputSocketState.Disconnected -> {
            val reason = state.reason?.let { "：$it" }.orEmpty()
            "WebSocket 未连接$reason · HTTP 回退（拖拽 / 缩放不可用）"
        }
        InputSocketState.Closed -> "WebSocket 已关闭 · HTTP 回退（拖拽 / 缩放不可用）"
    }
}


/**
 * 主屏内嵌触控板的手势速查表（方案 A）：按手指数四行、左对齐、固定标签列。
 * 手势名称用更淡的 text3，功能文字用 text2；全屏触控板仍使用 [padHintText] 的详细说明。
 */
@Composable
private fun EmbeddedTrackpadHints(
    settings: AppSettingsState,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.backseatColors
    val rows = listOf(
        "单指" to "移动 / 单击 / 长按拖动",
        "双指" to "滚动 / 捏合 / 轻点右键",
        "三指" to settings.threeFingerAction.label,
        "四指" to settings.fourFingerAction.label,
    )
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        rows.forEach { (label, action) ->
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    text = label,
                    color = colors.text3,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.width(38.dp),
                )
                Text(
                    text = action,
                    color = colors.text2,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }
        }
    }
}

/** 全屏触控板的详细手势说明（主屏嵌入卡片用 [EmbeddedTrackpadHints]）。 */
private fun padHintText(
    embedded: Boolean,
    enabled: Boolean,
    wsReady: Boolean,
    settings: AppSettingsState,
): String {
    if (!enabled) return "先配对并连接 Mac，再使用触控板"
    return if (wsReady) {
        "单指移动指针，轻点单击\n按住 0.45 秒后拖动 = 拖拽\n两指滑动滚动，捏合缩放\n两指轻点 = 右键\n" +
            "三指轻扫：${settings.threeFingerAction.label}\n四指轻扫：${settings.fourFingerAction.label}"
    } else {
        "单指移动 / 单击、双指滚动、双指轻点右键\n当前走 HTTP 回退（延迟略高）\n" +
            "三指轻扫：${settings.threeFingerAction.label}\n四指轻扫：${settings.fourFingerAction.label}"
    }
}

/** 触控板界面的设置快照：真实运行时来自 AppSettings.state（设置变化实时重组），Preview 用默认值避免依赖存储。 */
@Composable
private fun rememberTrackpadSettingsState(inspection: Boolean): AppSettingsState {
    if (inspection) return remember { AppSettingsState() }
    val appSettings = rememberAppSettings()
    val state by appSettings.state.collectAsStateWithLifecycle()
    return state
}

/** 灵敏度显示：保留一位小数（设置 Slider 为 0.1 步进）。 */
private fun formatSensitivity(value: Float): String = String.format(Locale.US, "%.1f", value)

/** 把 WebSocket 连接状态转成给用户看的一行说明。 */
private fun socketStatusText(state: InputSocketState, httpPort: Int, enabled: Boolean): String {
    if (!enabled) return "未连接 Mac · WebSocket 不可用"
    return when (state) {
        InputSocketState.Idle -> "WebSocket 尚未连接（端口 ${InputSocketProtocol.socketPort(httpPort)}）"
        InputSocketState.Connecting -> "WebSocket 连接中…（端口 ${InputSocketProtocol.socketPort(httpPort)}）"
        is InputSocketState.Connected ->
            "WebSocket 已连接（端口 ${state.socketPort}）· 低延迟通道，拖拽/缩放/惯性/三、四指可用"
        is InputSocketState.Disconnected -> {
            val reason = state.reason?.let { "：$it" }.orEmpty()
            val retry = if (state.retryInMs > 0L) {
                "，约 ${((state.retryInMs + 999L) / 1000L).coerceAtLeast(1L)} 秒后自动重连"
            } else {
                ""
            }
            "WebSocket 未连接$reason$retry · HTTP 回退中，拖拽/缩放/惯性/打开 App 暂不可用"
        }
        InputSocketState.Closed -> "WebSocket 已关闭 · HTTP 回退中，拖拽/缩放/惯性/打开 App 暂不可用"
    }
}

@Preview(name = "Trackpad", widthDp = 390, heightDp = 760, showBackground = true)
@Composable
private fun TrackpadScreenPreview() {
    MaterialTheme {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            TrackpadScreen(
                api = remember { BackseatApi() },
                host = "192.168.1.20",
                port = 8787,
                token = "preview-token",
            )
        }
    }
}

@Preview(name = "Trackpad embedded", widthDp = 360, heightDp = 380, showBackground = true)
@Composable
private fun TrackpadScreenEmbeddedPreview() {
    MaterialTheme {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            TrackpadScreen(
                api = remember { BackseatApi() },
                host = "192.168.1.20",
                port = 8787,
                token = "preview-token",
                modifier = Modifier
                    .fillMaxWidth()
                    .height(364.dp),
                embedded = true,
                onExpand = {},
            )
        }
    }
}
