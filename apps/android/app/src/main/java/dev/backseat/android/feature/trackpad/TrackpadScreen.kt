package dev.backseat.android.feature.trackpad

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.backseat.android.data.BackseatApi

/**
 * 触控板 feature（HTTP v1）：单指移动、轻点单击/连点双击、两指滚动、两指轻点右键，
 * 底部另有「左键 / 右键」大按钮兜底。
 *
 * 只依赖 [BackseatApi] 现有的 mouse / click / scroll；不持有、也不修改任何共享状态。
 *
 * 建议把它放进高度有界的容器（例如 Scaffold 内容区 + fillMaxSize）；
 * 中间触控区用 weight 撑满剩余高度，最小 240dp。
 *
 * 已知限制：HTTP 接口没有按下/抬起事件，因此不提供按住拖拽与捏合缩放；
 * 三指及以上手势不响应；触控板只支持 1px≈1.5px 的固定指针灵敏度（还不读取设置）。
 */
@Composable
fun TrackpadScreen(
    api: BackseatApi,
    host: String,
    port: Int,
    token: String,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val taps = remember { TapTracker() }

    // 连接参数变化时重置状态（旧 sender 会在 DisposableEffect 里被关闭）。
    var lastStatus by remember(api, host, port, token) { mutableStateOf("就绪") }
    var lastError by remember(api, host, port, token) { mutableStateOf<String?>(null) }

    val enabled = host.isNotBlank() && token.isNotBlank()
    val sender = remember(api, host, port, token, scope) {
        TrackpadInputSender(
            api = api,
            host = host,
            port = port,
            token = token,
            scope = scope,
            onStatus = { status ->
                lastStatus = status
                lastError = null
            },
            onError = { message -> lastError = message },
        )
    }

    // 离开界面（或切换连接）时取消待发送帧、worker 与连接中的请求。
    DisposableEffect(sender) {
        onDispose {
            taps.reset()
            sender.close()
        }
    }

    val padShape = RoundedCornerShape(24.dp)
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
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
                    text = "单指拖动移动指针 · 轻点单击 · 连点双击 · 双指滚动",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (enabled) {
                Text(
                    text = "$host:$port",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp, bottom = 2.dp),
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .heightIn(min = 240.dp)
                .clip(padShape)
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, padShape)
                .then(
                    if (enabled) {
                        Modifier.pointerInput(sender, taps) {
                            detectTrackpadGestures(sender, taps)
                        }
                    } else {
                        Modifier
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            val dotColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.20f)
            Canvas(Modifier.matchParentSize()) {
                val step = 20.dp.toPx()
                val radius = 1.1.dp.toPx()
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
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = if (enabled) "在此滑动" else "未连接 Mac",
                    style = MaterialTheme.typography.titleMedium,
                    color = if (enabled) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                )
                Text(
                    text = "单指移动指针，轻点单击\n两指滑动滚动，两指轻点右键",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    lineHeight = 22.sp,
                )
            }
        }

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
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FilledTonalButton(
                onClick = {
                    val state = taps.next(SystemClock.uptimeMillis())
                    sender.click(right = false, state = state)
                },
                enabled = enabled,
                modifier = Modifier
                    .weight(1f)
                    .height(60.dp),
            ) {
                Text("左键", fontSize = 17.sp, fontWeight = FontWeight.Medium)
            }
            OutlinedButton(
                onClick = {
                    taps.reset()
                    sender.click(right = true, state = 1)
                },
                enabled = enabled,
                modifier = Modifier
                    .weight(1f)
                    .height(60.dp),
            ) {
                Text("右键", fontSize = 17.sp)
            }
        }

        Text(
            text = "限制：HTTP 接口没有按下/抬起事件，暂不支持按住拖拽与捏合缩放；三指及以上不响应。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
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
