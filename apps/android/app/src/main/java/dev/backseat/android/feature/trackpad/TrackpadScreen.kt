package dev.backseat.android.feature.trackpad

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.backseat.android.audio.VoiceWifiLock
import dev.backseat.android.data.AppSettingsState
import dev.backseat.android.data.BackseatApi
import dev.backseat.android.data.InputSocketClient
import dev.backseat.android.data.InputSocketProtocol
import dev.backseat.android.data.InputSocketState
import dev.backseat.android.data.rememberAppSettings
import dev.backseat.android.R
import dev.backseat.android.feature.home.CollapseGlyph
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
 * 自绘卡片底（[backseatColors] 的 card/pad）、顶部「触控板 + 全屏」小标题行、手指图标 + 四行手势速查、
 * 隐藏地址 / 当前设置 / 长说明；全屏触控板同样使用四行速查表，不再提供左右键按钮。WebSocket 通道、设置读取与手势回调复用同一套实现。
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
    headerStartPadding: Dp = 0.dp,
    headerEndPadding: Dp = 0.dp,
    onExitFullscreen: (() -> Unit)? = null,
    connectionLabel: String = "",
) {
    val scope = rememberCoroutineScope()
    val taps = remember { TapTracker() }
    val inspection = LocalInspectionMode.current
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current
    val wifiLock = remember(context) { VoiceWifiLock(context) }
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
            onStatus = {
                lastError = null
            },
            onError = { message -> lastError = message },
        )
    }

    val socketState by socket.state.collectAsStateWithLifecycle()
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
    // 触控板使用期间持有低延迟 Wi-Fi 锁，避免手机/平板进入省电休眠导致高延迟抖动。
    DisposableEffect(wifiLock, enabled, inspection) {
        if (!inspection && enabled) wifiLock.acquire()
        onDispose { wifiLock.release() }
    }

    val colors = MaterialTheme.backseatColors
    val padShape = RoundedCornerShape(22.dp)
    val socketText = remember(socketState, port, enabled) {
        compactSocketStatusText(socketState, port, enabled)
    }
    val socketColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant
        socketState is InputSocketState.Connected -> MaterialTheme.colorScheme.primary
        socketState is InputSocketState.Disconnected -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    // 单层悬浮触控板（对齐 iOS）：整块都是点阵可触摸区域，标题、全屏按钮与断开提示均轻浮在角落。
    Box(
        modifier = modifier
            .fillMaxSize()
            .heightIn(min = if (embedded) 120.dp else 240.dp)
            .clip(padShape)
            .background(colors.pad)
            .border(1.dp, colors.padLine, padShape)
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
    ) {
        val dotColor = colors.padDot
        Spacer(
            Modifier
                .matchParentSize()
                .drawWithCache {
                    val step = if (embedded) 18.dp.toPx() else 20.dp.toPx()
                    val strokeWidth = (if (embedded) 1.dp.toPx() else 1.1.dp.toPx()) * 2f
                    val points = ArrayList<Offset>()
                    var y = step / 2f
                    while (y < size.height) {
                        var x = step / 2f
                        while (x < size.width) {
                            points.add(Offset(x, y))
                            x += step
                        }
                        y += step
                    }
                    onDrawBehind {
                        drawPoints(
                            points = points,
                            pointMode = PointMode.Points,
                            color = dotColor,
                            strokeWidth = strokeWidth,
                            cap = StrokeCap.Round,
                        )
                    }
                },
        )

        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 18.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (embedded) 6.dp else 8.dp),
        ) {
            if (enabled) {
                Icon(
                    painter = painterResource(R.drawable.ic_touch_app),
                    contentDescription = null,
                    tint = colors.text3,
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
            if (enabled) {
                EmbeddedTrackpadHints(settingsState)
            }
            if (enabled && !wsReady) {
                Text(
                    text = if (embedded) "部分手势等待 WebSocket 连接后可用" else "部分手势需连接后可用",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = if (embedded) TextAlign.Start else TextAlign.Center,
                )
            }
        }

        // 左上角悬浮标题 / 全屏状态胶囊（不拦截触摸，整块角落仍可滑动）
        if (embedded) {
            Text(
                text = "触控板",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = colors.text3,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 14.dp + headerStartPadding, top = 12.dp)
                    .semantics { heading() },
            )
        } else if (onExitFullscreen != null) {
            Surface(
                shape = CircleShape,
                color = colors.card.copy(alpha = 0.90f),
                contentColor = colors.textSoft,
                border = BorderStroke(1.dp, colors.line),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 12.dp, top = 10.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(if (enabled && wsReady) colors.ok else colors.dangerText),
                    )
                    Text(
                        text = connectionLabel.ifBlank {
                            if (enabled && wsReady) "WebSocket 已连接" else "连接中…"
                        },
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textSoft,
                        maxLines = 1,
                    )
                }
            }
        } else if (showHeader) {
            Text(
                text = "触控板",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.text3,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 14.dp, top = 12.dp)
                    .semantics { heading() },
            )
        }

        // 右上角悬浮全屏 / 退出全屏按钮
        if (embedded && onExpand != null) {
            Surface(
                onClick = onExpand,
                shape = CircleShape,
                color = colors.card.copy(alpha = 0.92f),
                contentColor = colors.text,
                border = BorderStroke(1.dp, colors.line),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 10.dp + headerEndPadding, top = 8.dp)
                    .height(30.dp)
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
        } else if (onExitFullscreen != null) {
            Surface(
                onClick = onExitFullscreen,
                shape = CircleShape,
                color = colors.card.copy(alpha = 0.92f),
                contentColor = colors.text,
                border = BorderStroke(1.dp, colors.line),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 10.dp, top = 8.dp)
                    .height(34.dp)
                    .semantics { contentDescription = "退出全屏" },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    CollapseGlyph(Modifier.size(13.dp), colors.textSoft)
                    Text(
                        text = "退出全屏",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.text,
                    )
                }
            }
        }

        // 底部悬浮状态条：仅在 WS 未就绪 / 断开或操作失败时出现，正常连接零占位
        if (!wsReady || !enabled || !lastError.isNullOrBlank()) {
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (!wsReady || !enabled) {
                    Surface(
                        shape = CircleShape,
                        color = colors.card.copy(alpha = 0.94f),
                        border = BorderStroke(1.dp, colors.line),
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 12.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(socketColor),
                            )
                            Spacer(Modifier.width(7.dp))
                            Text(
                                text = socketText,
                                style = MaterialTheme.typography.bodySmall,
                                color = socketColor,
                                modifier = Modifier.weight(1f, fill = false),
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
                }
                lastError?.takeIf { it.isNotBlank() }?.let { message ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = colors.card.copy(alpha = 0.94f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f)),
                    ) {
                        Text(
                            text = "操作失败：$message",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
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

/** 触控板 WebSocket 状态一句话（只在未就绪 / 断开时显示，不抢触控区高度）。 */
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
 * 触控板手势速查表（方案 A）：按手指数四行、左对齐、固定标签列；主屏和全屏共用。
 * 手势名称用更淡的 text3，功能文字用 text2。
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
