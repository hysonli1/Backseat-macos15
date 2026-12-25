package dev.backseat.android.feature.mictest

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.backseat.android.data.BackseatApi
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 独立麦克风测试页（自管权限版本）：自己检查/申请 RECORD_AUDIO，并在回到前台时重新检查。
 *
 * - 自带垂直滚动并填满可用高度：请放在有界容器里（例如 Scaffold 内容区 + `Modifier.fillMaxSize()`），
 *   不要再套一层 `verticalScroll`。如果外层已经有滚动容器，请改用无状态的 [MicTestContent] 或
 *   带 `hasPermission` / `onRequestPermission` 的重载。
 * - 离开组合（切 Tab、退出、参数变化）时通过 DisposableEffect 调 [MicTestController.dispose]：
 *   取消进行中的一轮、通知 Mac 丢弃（best effort）、释放麦克风。
 *
 * @param api 现有 BackseatApi；测试会真的调用 /api/mic/start、chunk、end。
 * @param host Mac 地址（不写死）。
 * @param port Mac HTTP 端口。
 * @param token 配对 token。
 */
@Composable
fun MicTestScreen(
    api: BackseatApi,
    host: String,
    port: Int,
    token: String,
    modifier: Modifier = Modifier,
    showTitle: Boolean = true,
) {
    val context = LocalContext.current
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasPermission = granted
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasPermission = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    MicTestScreen(
        api = api,
        host = host,
        port = port,
        token = token,
        hasPermission = hasPermission,
        onRequestPermission = { permissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
        modifier = modifier,
        showTitle = showTitle,
    )
}

/**
 * 独立麦克风测试页（权限由调用方管理）：和 MainActivity 里 TalkTab 的 `hasMicPermission` /
 * `requestMicPermission` 接法一致。
 *
 * @param hasPermission 是否已有 RECORD_AUDIO 权限。为 false 时主按钮变成「授予麦克风权限」并调用
 *   [onRequestPermission]；如果测试进行中权限被收回，会自动取消当前一轮。
 * @param onRequestPermission 申请录音权限（通常来自 rememberLauncherForActivityResult）。
 *
 * 其他行为见 [MicTestScreen] 的自管权限重载与 [MicTestController]。
 */
@Composable
fun MicTestScreen(
    api: BackseatApi,
    host: String,
    port: Int,
    token: String,
    hasPermission: Boolean,
    onRequestPermission: () -> Unit,
    modifier: Modifier = Modifier,
    showTitle: Boolean = true,
) {
    val controller = remember(api, host, port, token) { MicTestController(api, host, port, token) }
    DisposableEffect(controller) {
        onDispose { controller.dispose() }
    }
    LaunchedEffect(hasPermission) {
        if (!hasPermission) controller.cancel()
    }
    val state by controller.state.collectAsStateWithLifecycle()

    MicTestContent(
        state = state,
        hasPermission = hasPermission,
        onRequestPermission = onRequestPermission,
        onStart = controller::start,
        onStop = controller::stop,
        onCancel = controller::cancel,
        showTitle = showTitle,
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()),
    )
}

/**
 * 无状态页面内容（不带滚动、不持有 controller），方便放进已有滚动容器、测试或 Preview。
 * 通常直接用 [MicTestScreen] 即可。
 */
@Composable
fun MicTestContent(
    state: MicTestState,
    hasPermission: Boolean,
    onRequestPermission: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    showTitle: Boolean = true,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 560.dp).fillMaxWidth()) {
            if (showTitle) {
                Text(
                    "麦克风测试",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(4.dp))
            }
            Text(
                "检查手机是否在收音、Mac 是否在收。测试和「按住说话」走同一套 /api/mic 接口，会真的把声音写进 Mac 当前输入框。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))

            PermissionCard(hasPermission = hasPermission)
            Spacer(Modifier.height(12.dp))

            LevelCard(state = state)
            Spacer(Modifier.height(12.dp))

            ControlButtons(
                state = state,
                hasPermission = hasPermission,
                onRequestPermission = onRequestPermission,
                onStart = onStart,
                onStop = onStop,
                onCancel = onCancel,
            )
            Spacer(Modifier.height(8.dp))
            StatusLine(state = state)
            Spacer(Modifier.height(12.dp))

            LastResultCard(state = state)
            Spacer(Modifier.height(16.dp))

            Text(
                "说明：本页复用 VoiceSession 的 16 kHz 单声道 PCM、64ms 分片上传；ime 模式由 Mac 语音输入法直接上屏、不回传文字（显示「已完成」即已发送），apple 模式显示 Mac 识别结果。离开本页会自动取消正在进行的测试。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun PermissionCard(hasPermission: Boolean) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("麦克风权限", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        if (hasPermission) "已授权（RECORD_AUDIO）" else "未授权：需要录音权限才能测试",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (hasPermission) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Text(
                    if (hasPermission) "已授权" else "未授权",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (hasPermission) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
            }
            if (!hasPermission) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "点下面的「授予麦克风权限」后允许录音。如果系统不再弹窗，请到系统设置 → 应用 → Backseat → 权限里打开麦克风。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun LevelCard(state: MicTestState) {
    val recording = state.phase == MicTestPhase.Recording
    val active = recording && state.streamActive
    val streamError = state.streamError
    val shownLevel = if (active) state.level.coerceIn(0f, 1f) else 0f

    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text("实时输入电平", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                Text(
                    "${(shownLevel * 100).roundToInt()}%",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    color = if (streamError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(Modifier.height(8.dp))
            LevelMeter(level = shownLevel, active = active, error = streamError != null)
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "峰值 ${(state.peakLevel.coerceIn(0f, 1f) * 100).roundToInt()}%",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = when {
                        recording && state.streamActive -> "正在采集并发送分片"
                        recording && streamError != null -> "采集中断"
                        state.phase == MicTestPhase.Starting -> "正在准备麦克风"
                        state.phase == MicTestPhase.Stopping -> "已停麦，等待 Mac 结果"
                        else -> "未在采集"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (streamError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (streamError != null) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "传输/采集错误：$streamError",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                StatTile("已录时长", formatDuration(state.elapsedMs), Modifier.weight(1f))
                StatTile("已发分片", "${state.chunksSent} 片", Modifier.weight(1f))
                StatTile("已发数据", formatBytes(state.bytesSent), Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun LevelMeter(level: Float, active: Boolean, error: Boolean) {
    val fraction = if (active) level.coerceIn(0f, 1f) else 0f
    val fillColor = when {
        error -> MaterialTheme.colorScheme.error
        active -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outline
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(16.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        if (fraction > 0f) {
            Box(
                Modifier
                    .fillMaxWidth(fraction)
                    .height(16.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(fillColor),
            )
        }
    }
}

@Composable
private fun StatTile(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            value,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
        )
    }
}

@Composable
private fun ControlButtons(
    state: MicTestState,
    hasPermission: Boolean,
    onRequestPermission: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onCancel: () -> Unit,
) {
    when (state.phase) {
        MicTestPhase.Starting -> {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {},
                    enabled = false,
                    modifier = Modifier.weight(1f).height(54.dp),
                ) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("正在启动…", maxLines = 1)
                }
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier.height(54.dp),
                ) { Text("取消", maxLines = 1) }
            }
        }

        MicTestPhase.Recording -> {
            Button(
                onClick = onStop,
                modifier = Modifier.fillMaxWidth().height(54.dp),
            ) { Text("停止并发送", fontSize = 16.sp) }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier.fillMaxWidth().height(46.dp),
            ) { Text("取消这一轮（不发送）", maxLines = 1) }
        }

        MicTestPhase.Stopping -> {
            Button(
                onClick = {},
                enabled = false,
                modifier = Modifier.fillMaxWidth().height(54.dp),
            ) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("正在等待 Mac 返回结果…", maxLines = 1)
            }
        }

        else -> {
            if (hasPermission) {
                Button(
                    onClick = onStart,
                    enabled = state.canStart,
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                ) {
                    Text(
                        if (state.lastResult == null) "开始测试" else "再测一次",
                        fontSize = 16.sp,
                    )
                }
            } else {
                OutlinedButton(
                    onClick = onRequestPermission,
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                ) { Text("授予麦克风权限", fontSize = 16.sp) }
            }
        }
    }
}

@Composable
private fun StatusLine(state: MicTestState) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (state.phase == MicTestPhase.Starting || state.phase == MicTestPhase.Stopping) {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = state.status,
                style = MaterialTheme.typography.bodyMedium,
                color = when (state.phase) {
                    MicTestPhase.Failed -> MaterialTheme.colorScheme.error
                    MicTestPhase.Completed -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        state.error?.let { error ->
            Spacer(Modifier.height(6.dp))
            Text(
                text = error,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun LastResultCard(state: MicTestState) {
    val last = state.lastResult
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("最近一轮", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                if (last != null) {
                    val (label, color) = when {
                        last.cancelled -> "已取消" to MaterialTheme.colorScheme.onSurfaceVariant
                        last.error != null -> "失败" to MaterialTheme.colorScheme.error
                        last.chunksSent == 0 -> "未发送" to MaterialTheme.colorScheme.error
                        else -> "完成" to MaterialTheme.colorScheme.primary
                    }
                    Text(label, style = MaterialTheme.typography.labelLarge, color = color, fontWeight = FontWeight.SemiBold)
                }
            }
            if (last == null) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "还没有测试记录。点「开始测试」后，这里会显示 Mac 使用的 engine、识别文字（apple 模式）、耗时和错误。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                return@Column
            }
            Spacer(Modifier.height(10.dp))
            ResultRow("引擎", if (last.engine.isBlank()) "—（未开麦）" else micTestEngineLabel(last.engine))
            ResultRow("总耗时", formatDuration(last.durationMs))
            ResultRow("录音时长", formatDuration(last.recordingMs))
            ResultRow(
                "发送",
                buildString {
                    append("${last.chunksSent} 片 · ${formatBytes(last.bytesSent)}")
                    if (last.target.isNotBlank()) append(" → ${last.target}")
                },
            )
            last.error?.let { error ->
                ResultRow("错误", error, valueColor = MaterialTheme.colorScheme.error)
            }
            Spacer(Modifier.height(10.dp))
            when {
                last.cancelled -> Text(
                    if (last.error == null) {
                        "这一轮已取消，Mac 已丢弃（ime 模式下不会保留这一轮上屏的文字）。"
                    } else {
                        "这一轮已取消，但取消请求没有送达 Mac；请留意 Mac 输入框。"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                last.error != null -> Text(
                    "错误：${last.error}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )

                last.text.isNotBlank() -> {
                    Text(
                        "识别文字",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(last.text, style = MaterialTheme.typography.bodyLarge)
                }

                last.chunksSent == 0 -> Text(
                    "这一轮没有成功发出任何音频分片（已发送 0 片），Mac 很可能没有收到声音。请检查手机与 Mac 的连接后重试。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )

                last.engine == "ime" -> Text(
                    "ime 模式：文字由 Mac 语音输入法直接上屏，Mac 不回传识别文字（显示「完成」即已发送）。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                else -> Text(
                    "Mac 没有返回识别文字。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ResultRow(
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(72.dp),
        )
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            color = valueColor,
            modifier = Modifier.weight(1f),
        )
    }
}

private fun formatDuration(ms: Long): String {
    val totalTenths = ms.coerceAtLeast(0L) / 100L
    val minutes = totalTenths / 600L
    val seconds = (totalTenths / 10L) % 60L
    val tenths = totalTenths % 10L
    return String.format(Locale.US, "%02d:%02d.%d", minutes, seconds, tenths)
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}

@Preview(showBackground = true, widthDp = 400, heightDp = 1100)
@Composable
private fun MicTestPreview() {
    MaterialTheme {
        Surface(color = MaterialTheme.colorScheme.background) {
            MicTestContent(
                state = MicTestState(
                    phase = MicTestPhase.Recording,
                    engine = "ime",
                    level = 0.58f,
                    peakLevel = 0.84f,
                    elapsedMs = 3_200L,
                    chunksSent = 50,
                    bytesSent = 102_400L,
                    streamActive = true,
                    status = "Mac 语音输入法（ime） · 正在录音，说完点「停止并发送」",
                    roundId = "preview",
                    lastResult = MicTestResult(
                        engine = "apple",
                        text = "语音测试：请把这段话变成文字，这是安卓手机语音",
                        target = "TextEdit",
                        durationMs = 6_450L,
                        recordingMs = 4_100L,
                        chunksSent = 64,
                        bytesSent = 131_072L,
                        finishedAtMillis = 0L,
                    ),
                ),
                hasPermission = true,
                onRequestPermission = {},
                onStart = {},
                onStop = {},
                onCancel = {},
            )
        }
    }
}
