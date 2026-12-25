package dev.backseat.android.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.backseat.android.AppScreen
import dev.backseat.android.AppUiState
import dev.backseat.android.feature.keys.Phrase
import dev.backseat.android.feature.talk.rememberTalkGestureState
import dev.backseat.android.ui.theme.BackseatTheme
import dev.backseat.android.ui.theme.backseatColors

/**
 * compact 单页的 Compose Preview（不访问网络 / 不读写 SharedPreferences）：
 * 用真实的分区组件 + 一块占位的触控板卡片拼出首屏；内嵌触控板的真实预览见
 * `TrackpadScreen.kt` 的 `TrackpadScreenEmbeddedPreview`（两者都靠 LocalInspectionMode 避免联网）。
 */

private val previewConnectedState = AppUiState(
    screen = AppScreen.MAIN,
    host = "192.168.1.20",
    port = "8787",
    token = "preview-token",
    frontApp = "Claude",
    pendingApprovals = 1,
    remote = true,
    connected = true,
    status = "",
)

private val previewOfflineState = AppUiState(
    screen = AppScreen.MAIN,
    host = "192.168.1.20",
    port = "8787",
    token = "preview-token",
    connected = false,
)

private val previewPhrases = listOf(
    Phrase(id = "p1", text = "收到，马上处理"),
    Phrase(id = "p2", text = "继续"),
    Phrase(id = "p3", text = "先跑一遍测试"),
)

@Composable
private fun HomePreviewFrame(state: AppUiState, phrases: List<Phrase>, isDark: Boolean) {
    BackseatTheme(isDark = isDark) {
        val colors = MaterialTheme.backseatColors
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding(),
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                ) {
                    Spacer(Modifier.height(8.dp))
                    HomeHeader(
                        state = state,
                        inboxCount = 2,
                        onSetRemote = {},
                        onOpenVoiceMode = {},
                        onOpenApprovals = {},
                        onOpenInbox = {},
                        onOpenMacInput = {},
                        onOpenSettings = {},
                    )
                    Spacer(Modifier.height(10.dp))
                    HomeStatusCard(state = state, currentTarget = "")
                    Spacer(Modifier.height(10.dp))
                    // 占位触控板卡片（真实页面这里嵌入 TrackpadScreen(embedded = true)）。
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(364.dp),
                        shape = RoundedCornerShape(24.dp),
                        color = colors.card,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = "触控板",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.text3,
                                modifier = Modifier.align(Alignment.Start),
                            )
                            Spacer(Modifier.weight(1f))
                            Text("在此滑动", style = MaterialTheme.typography.titleSmall, color = colors.text)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Preview 占位：真实页面嵌入可交互触控板",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.weight(1f))
                        }
                    }
                    if (phrases.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        HomePhraseCard(
                            phrases = phrases,
                            enabled = state.connected,
                            onPhrase = {},
                            onManage = {},
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    HomeKeysSection(enabled = state.connected, onKey = {}, onText = {})
                    Spacer(Modifier.height(16.dp))
                }
                HomeTalkBar(
                    state = state,
                    gesture = rememberTalkGestureState(),
                    hasMicPermission = true,
                    requestMicPermission = {},
                    onStartTalk = {},
                    onStopTalk = {},
                    onCancelTalk = {},
                    onUndoRound = {},
                    onClearInput = {},
                    onSendInput = {},
                )
            }
        }
    }
}

@Preview(name = "Compact home · connected (light)", widthDp = 393, heightDp = 852, showBackground = true)
@Composable
private fun CompactHomeConnectedLightPreview() {
    HomePreviewFrame(state = previewConnectedState, phrases = previewPhrases, isDark = false)
}

@Preview(name = "Compact home · connected (dark)", widthDp = 393, heightDp = 852, showBackground = true)
@Composable
private fun CompactHomeConnectedDarkPreview() {
    HomePreviewFrame(state = previewConnectedState, phrases = emptyList(), isDark = true)
}

@Preview(name = "Compact home · offline", widthDp = 360, heightDp = 640, showBackground = true)
@Composable
private fun CompactHomeOfflinePreview() {
    HomePreviewFrame(state = previewOfflineState, phrases = emptyList(), isDark = false)
}
