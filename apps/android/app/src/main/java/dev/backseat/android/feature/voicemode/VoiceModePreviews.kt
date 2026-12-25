package dev.backseat.android.feature.voicemode

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.backseat.android.ui.theme.BackseatTheme

// 所有预览都不访问网络、不依赖 ViewModel / Activity；回调都是空操作。

private val previewNoop: () -> Unit = {}

/**
 * 浅色 · 待机：已连接、有权限、没有可显示的反馈。
 * 检查顶部「退出 / Mac 已连接 / 前台 App」、中间准备就绪提示、底部 36% 高（上限 300dp）的大按钮。
 */
@Preview(name = "语音模式 · 浅色待机", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun VoiceModeIdleLightPreview() {
    BackseatTheme(isDark = false) {
        VoiceModeScreen(
            connected = true,
            recording = false,
            frontApp = "微信",
            status = "",
            lastText = null,
            error = null,
            hasMicPermission = true,
            onRequestPermission = previewNoop,
            onStartTalk = previewNoop,
            onStopTalk = previewNoop,
            onCancelTalk = previewNoop,
            onExit = previewNoop,
            applySafeInsets = false,
        )
    }
}

/**
 * 深色 · 已发送：中间是勾 + 已发送 + 可滚动的识别文字；顶部多一个「离开电脑模式」徽标。
 */
@Preview(name = "语音模式 · 深色已发送", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun VoiceModeSentDarkPreview() {
    BackseatTheme(isDark = true) {
        VoiceModeScreen(
            connected = true,
            recording = false,
            frontApp = "Cursor",
            status = "识别结果：把今天的会议纪要整理一下发到项目群里",
            lastText = "把今天的会议纪要整理一下发到项目群里",
            error = null,
            hasMicPermission = true,
            onRequestPermission = previewNoop,
            onStartTalk = previewNoop,
            onStopTalk = previewNoop,
            onCancelTalk = previewNoop,
            onExit = previewNoop,
            remote = true,
            applySafeInsets = false,
        )
    }
}

/** 浅色 · 出错：红底错误卡片（错误优先于其他状态）。 */
@Preview(name = "语音模式 · 浅色错误", showBackground = true, widthDp = 360, heightDp = 760)
@Composable
private fun VoiceModeErrorLightPreview() {
    BackseatTheme(isDark = false) {
        VoiceModeScreen(
            connected = true,
            recording = false,
            frontApp = "终端",
            status = "",
            lastText = null,
            error = "开麦失败：连接 Mac 超时，请确认 Mac 端 Backseat 仍在运行",
            hasMicPermission = true,
            onRequestPermission = previewNoop,
            onStartTalk = previewNoop,
            onStopTalk = previewNoop,
            onCancelTalk = previewNoop,
            onExit = previewNoop,
            applySafeInsets = false,
        )
    }
}

/** 深色 · 未连接：连接点变红、大按钮禁用并显示「未连接 Mac」，信息区解释原因。 */
@Preview(name = "语音模式 · 深色未连接", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun VoiceModeDisconnectedDarkPreview() {
    BackseatTheme(isDark = true) {
        VoiceModeScreen(
            connected = false,
            recording = false,
            frontApp = "",
            status = "",
            lastText = null,
            error = null,
            hasMicPermission = true,
            onRequestPermission = previewNoop,
            onStartTalk = previewNoop,
            onStopTalk = previewNoop,
            onCancelTalk = previewNoop,
            onExit = previewNoop,
            applySafeInsets = false,
        )
    }
}

/** 浅色 · 未授权麦克风：大按钮整块变成授权入口。 */
@Preview(name = "语音模式 · 未授权麦克风", showBackground = true, widthDp = 360, heightDp = 760)
@Composable
private fun VoiceModeNeedsPermissionPreview() {
    BackseatTheme(isDark = false) {
        VoiceModeScreen(
            connected = true,
            recording = false,
            frontApp = "备忘录",
            status = "",
            lastText = null,
            error = null,
            hasMicPermission = false,
            onRequestPermission = previewNoop,
            onStartTalk = previewNoop,
            onStopTalk = previewNoop,
            onCancelTalk = previewNoop,
            onExit = previewNoop,
            applySafeInsets = false,
        )
    }
}

/** 平板宽屏：左信息区 + 右大按钮两栏；按钮最大 420dp × 300dp 并居中。 */
@Preview(name = "语音模式 · 平板宽屏", showBackground = true, widthDp = 1100, heightDp = 720)
@Composable
private fun VoiceModeWidePreview() {
    BackseatTheme(isDark = false) {
        VoiceModeScreen(
            connected = true,
            recording = false,
            frontApp = "Xcode",
            status = "已发送",
            lastText = "帮我把这个函数的返回值改成可空类型，并补上注释",
            error = null,
            hasMicPermission = true,
            onRequestPermission = previewNoop,
            onStartTalk = previewNoop,
            onStopTalk = previewNoop,
            onCancelTalk = previewNoop,
            onExit = previewNoop,
            remote = true,
            applySafeInsets = false,
        )
    }
}

/**
 * 手势进行中的视觉（不经过真实触摸，直接组合纯视觉组件）：
 * 从上到下是 上滑进度 62% 的取消区 → 录音中的大按钮（计时 0:07）→ 已进入取消区的取消区 → 取消态大按钮。
 */
@Preview(name = "语音手势态 · 深色", showBackground = true, widthDp = 390, heightDp = 860)
@Composable
private fun VoiceModeGestureVisualsDarkPreview() {
    VoiceModeGestureVisuals(dark = true)
}

/** 同上，浅色。 */
@Preview(name = "语音手势态 · 浅色", showBackground = true, widthDp = 390, heightDp = 860)
@Composable
private fun VoiceModeGestureVisualsLightPreview() {
    VoiceModeGestureVisuals(dark = false)
}

@Composable
private fun VoiceModeGestureVisuals(dark: Boolean) {
    BackseatTheme(isDark = dark) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            VoiceCancelZoneVisual(
                armed = false,
                progress = 0.62f,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(0.85f),
            )
            VoiceTalkButtonVisual(
                visual = VoiceButtonVisual.Holding,
                elapsedSeconds = 7,
                status = "",
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1.3f),
            )
            VoiceCancelZoneVisual(
                armed = true,
                progress = 1f,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(0.85f),
            )
            VoiceTalkButtonVisual(
                visual = VoiceButtonVisual.CancelArmed,
                elapsedSeconds = 0,
                status = "",
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1.2f),
            )
        }
    }
}
