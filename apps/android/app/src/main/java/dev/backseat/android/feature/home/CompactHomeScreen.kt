package dev.backseat.android.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.backseat.android.AppUiState
import dev.backseat.android.BackseatViewModel
import dev.backseat.android.data.BackseatApi
import dev.backseat.android.feature.inbox.InboxBanner
import dev.backseat.android.feature.inbox.rememberInboxStore
import dev.backseat.android.feature.keys.PhraseEditDialog
import dev.backseat.android.feature.keys.rememberPhraseStore
import dev.backseat.android.feature.trackpad.TrackpadScreen

/**
 * compact（`< 720dp`）且非极致语音模式时主界面的页面集合。
 *
 * 只有 [HOME] 是新单页；其余都是全屏子页（由 MainActivity 用 [CompactSubpage] 套现有面板实现），
 * 这样手机普通模式不再有 5-tab 壳，同时设置 / 审批 / 收件箱 / Mac 输入框 / 全屏触控板都不丢。
 */
enum class CompactHomePage {
    HOME,
    SETTINGS,
    APPROVALS,
    INBOX,
    MAC_INPUT,
    TRACKPAD,
}

/** 主屏内嵌触控板卡片的高度：宿主显式给有界高度，内嵌触控区才能用 weight 撑满剩余空间。 */
private val EMBEDDED_TRACKPAD_HEIGHT = 364.dp

/**
 * iOS 风格的 compact 单页（对齐 `apps/Phone/MainView.swift` 的 mainLayer）：
 *
 * ```
 * header（连接胶囊 · 离开电脑 · 语音模式 / 审批 · 收件箱 · Mac 输入框 · 设置）
 *   → 状态卡（已连接 Mac / Mac 前台 / 审批 / 状态 / 错误）
 *   → [收件箱 banner（有离线条时）]
 *   → 内嵌可交互触控板卡片（右上角「全屏」）
 *   → 快捷短语卡片（有短语时；「管理」编辑）
 *   → 常用键行（， / ⌘⏎ / 换行 / 退格 / 回车）+「所有按键」弹层
 *   → 固定底部紧凑说话条（按住说话 / 上滑取消 / 状态）
 * ```
 *
 * 全部能力复用现有组件与 ViewModel：触控板 [TrackpadScreen]（`embedded = true`）、
 * [InboxBanner] / InboxPanel（子页）、MacInputSyncPanel（子页）、ApprovalsSection / 审批卡片（bottom sheet +
 * 子页）、[PhraseEditDialog]、QuickKeysBar / AllKeysPanel、[HomeTalkBar] 的 `Modifier.talkGesture`。
 * 设置 / 审批 / 收件箱 / Mac 输入框 / 全屏触控板的页面由宿主（MainActivity）通过 [onNavigate] 打开。
 *
 * @param state ViewModel 的 UI 状态。
 * @param vm 共享 ViewModel：语音、按键、短语、离开电脑模式等动作与 `vm.api` 都来自这里。
 * @param hasMicPermission 宿主已经检查 / 请求过的 RECORD_AUDIO 权限状态。
 * @param requestMicPermission 请求麦克风权限（无权限时点说话条触发）。
 * @param currentTarget 固定输入目标 App bundle（空 = 跟随 Mac 前台应用）；非空时显示在状态卡里。
 * @param onNavigate 打开 compact 全屏子页（设置 / 审批 / 收件箱 / Mac 输入框 / 全屏触控板）。
 * @param onOpenVoiceMode 进入极致语音模式（由宿主持久化 voiceMode）。
 */
@Composable
fun CompactHomeScreen(
    state: AppUiState,
    vm: BackseatViewModel,
    hasMicPermission: Boolean,
    requestMicPermission: () -> Unit,
    currentTarget: String,
    onNavigate: (CompactHomePage) -> Unit,
    onOpenVoiceMode: () -> Unit,
    modifier: Modifier = Modifier,
) {
    CompactHomeContent(
        state = state,
        api = vm.api,
        currentTarget = currentTarget,
        hasMicPermission = hasMicPermission,
        onRequestMicPermission = requestMicPermission,
        onStartTalk = vm::startTalk,
        onStopTalk = vm::stopTalk,
        onCancelTalk = vm::cancelTalk,
        onSendKey = vm::sendKey,
        onSendText = { text -> vm.sendPrompt(text) },
        onSendPhrase = vm::sendPhrase,
        onSetRemote = vm::setRemote,
        onNavigate = onNavigate,
        onOpenVoiceMode = onOpenVoiceMode,
        modifier = modifier,
    )
}

/**
 * [CompactHomeScreen] 的纯展示 / 回调版本：不直接持有 ViewModel，方便 Preview 与单测式验证。
 * 真实运行时由 [CompactHomeScreen] 把 ViewModel 的动作接进来。
 */
@Composable
internal fun CompactHomeContent(
    state: AppUiState,
    api: BackseatApi,
    currentTarget: String,
    hasMicPermission: Boolean,
    onRequestMicPermission: () -> Unit,
    onStartTalk: () -> Unit,
    onStopTalk: () -> Unit,
    onCancelTalk: () -> Unit,
    onSendKey: (String) -> Unit,
    onSendText: (String) -> Unit,
    onSendPhrase: (String) -> Unit,
    onSetRemote: (Boolean) -> Unit,
    onNavigate: (CompactHomePage) -> Unit,
    onOpenVoiceMode: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val phraseStore = rememberPhraseStore()
    val phrases by phraseStore.phrases.collectAsStateWithLifecycle()
    val inboxStore = rememberInboxStore()
    val inboxItems by inboxStore.items.collectAsStateWithLifecycle()
    var showPhraseEditor by rememberSaveable { mutableStateOf(false) }
    var showAllKeys by rememberSaveable { mutableStateOf(false) }
    val port = remember(state.port) { state.port.toIntOrNull() ?: 8787 }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .imePadding()
                .navigationBarsPadding(),
        ) {
            // 可滚动内容：header → 状态 → 触控板 → 短语 → 常用键。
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
                    inboxCount = inboxItems.size,
                    onSetRemote = onSetRemote,
                    onOpenVoiceMode = onOpenVoiceMode,
                    onOpenApprovals = { onNavigate(CompactHomePage.APPROVALS) },
                    onOpenInbox = { onNavigate(CompactHomePage.INBOX) },
                    onOpenMacInput = { onNavigate(CompactHomePage.MAC_INPUT) },
                    onOpenSettings = { onNavigate(CompactHomePage.SETTINGS) },
                )
                Spacer(Modifier.height(10.dp))
                HomeStatusCard(state = state, currentTarget = currentTarget)
                if (inboxItems.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    InboxBanner(
                        count = inboxItems.size,
                        connected = state.connected,
                        onClick = { onNavigate(CompactHomePage.INBOX) },
                    )
                }
                Spacer(Modifier.height(10.dp))

                // 内嵌可交互触控板：与全屏页共用同一套 WebSocket / 手势 / 设置；只换成紧凑卡片外观。
                TrackpadScreen(
                    api = api,
                    host = state.host,
                    port = port,
                    token = state.token,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(EMBEDDED_TRACKPAD_HEIGHT),
                    embedded = true,
                    onExpand = { onNavigate(CompactHomePage.TRACKPAD) },
                )

                if (phrases.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    HomePhraseCard(
                        phrases = phrases,
                        enabled = state.connected,
                        onPhrase = onSendPhrase,
                        onManage = { showPhraseEditor = true },
                    )
                }

                Spacer(Modifier.height(12.dp))
                HomeKeysSection(
                    enabled = state.connected,
                    onKey = onSendKey,
                    onText = onSendText,
                    onOpenAllKeys = { showAllKeys = true },
                )
                if (phrases.isEmpty()) {
                    // 对齐 iOS：没有短语时隐藏短语区，触控板更宽松；但保留一个轻量添加入口，
                    // 否则 Android 上没有可发现的地方第一次配置短语（设置页里没有短语管理）。
                    Spacer(Modifier.height(8.dp))
                    HomeActionChip(
                        text = "添加快捷短语",
                        badge = 0,
                        onClick = { showPhraseEditor = true },
                    )
                }
                Spacer(Modifier.height(16.dp))
            }

            // 固定的底部紧凑说话条：不随内容滚动，在导航栏 / IME 之上。
            HomeTalkBar(
                state = state,
                hasMicPermission = hasMicPermission,
                requestMicPermission = onRequestMicPermission,
                onStartTalk = onStartTalk,
                onStopTalk = onStopTalk,
                onCancelTalk = onCancelTalk,
            )
        }
    }

    if (showPhraseEditor) {
        PhraseEditDialog(store = phraseStore, onDismiss = { showPhraseEditor = false })
    }
    if (showAllKeys) {
        HomeAllKeysSheet(
            enabled = state.connected,
            onKey = onSendKey,
            onText = onSendText,
            onDismiss = { showAllKeys = false },
        )
    }
}
