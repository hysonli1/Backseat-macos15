package dev.backseat.android.feature.tablet

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import dev.backseat.android.audio.FeedbackCue
import dev.backseat.android.audio.rememberBackseatFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.backseat.android.AppUiState
import dev.backseat.android.BackseatViewModel
import dev.backseat.android.data.TabletPaneOrder
import dev.backseat.android.data.TabletTalkBarPlacement
import dev.backseat.android.data.rememberAppSettings
import dev.backseat.android.feature.home.ConnectionCapsule
import dev.backseat.android.feature.home.HomeActionChip
import dev.backseat.android.feature.home.HomePhraseCard
import dev.backseat.android.feature.home.HomeStatusCard
import dev.backseat.android.feature.home.HomeTalkBar
import dev.backseat.android.feature.home.RemoteToggle
import dev.backseat.android.feature.home.SettingsIconButton
import dev.backseat.android.feature.home.MicGlyph
import dev.backseat.android.feature.home.SmallArrowGlyph
import dev.backseat.android.feature.home.SwapArrowsGlyph
import dev.backseat.android.feature.home.VoiceModeIconButton
import dev.backseat.android.feature.inbox.InboxBanner
import dev.backseat.android.feature.inbox.rememberInboxStore
import dev.backseat.android.feature.keys.rememberPhraseStore
import dev.backseat.android.feature.talk.RecordingOverlay
import dev.backseat.android.feature.talk.rememberTalkGestureState
import dev.backseat.android.feature.trackpad.TrackpadScreen
import dev.backseat.android.ui.theme.backseatColors

private const val TABLET_PAD_WEIGHT = 0.57f
private const val TABLET_CONTROL_WEIGHT = 0.43f
private val TABLET_SEAM_WIDTH = 34.dp

/**
 * 平板主工作台：
 * - [isLandscape] = true：横屏双栏（满高点阵触控板 + 右/左控制栏），交接顶点处悬浮 `⇄` 互换按钮；
 * - [isLandscape] = false：平板竖屏（`777×1164dp`）增强单页（单行顶栏 + 大触控板 + 短语 + 策略 2 按键 + 说话条）；
 * - 审批 / 收件箱 / Mac 输入框 / 设置 / 麦克风测试 / 短语管理均以右侧圆角抽屉浮窗打开，不切走主屏。
 */
@Composable
internal fun TabletHomeScreen(
    isLandscape: Boolean,
    state: AppUiState,
    vm: BackseatViewModel,
    hasMicPermission: Boolean,
    requestMicPermission: () -> Unit,
    currentTarget: String,
    onTargetChanged: (String) -> Unit,
    drawerDestination: TabletDrawerDestination?,
    drawerFromSettings: Boolean,
    onOpenDrawer: (TabletDrawerDestination) -> Unit,
    onOpenDrawerFromSettings: (TabletDrawerDestination) -> Unit,
    onBackToSettings: () -> Unit,
    onDismissDrawer: () -> Unit,
    onOpenVoiceMode: () -> Unit,
    onOpenFullscreenTrackpad: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val appSettings = rememberAppSettings()
    val settingsState by appSettings.state.collectAsStateWithLifecycle()
    val phraseStore = rememberPhraseStore()
    val allPhrases by phraseStore.phrases.collectAsStateWithLifecycle()
    val phrases = remember(allPhrases) {
        allPhrases.filter { it.enabled && it.text.isNotBlank() }
    }
    val inboxStore = rememberInboxStore()
    val inboxItems by inboxStore.items.collectAsStateWithLifecycle()
    val pendingInboxCount = remember(inboxItems) { inboxItems.count { it.isPending } }
    val talkGesture = rememberTalkGestureState()
    val feedback = rememberBackseatFeedback()
    val port = remember(state.port) { state.port.toIntOrNull() ?: 8787 }
    val paneOrder = settingsState.tabletPaneOrder
    val approvalCount = maxOf(state.pendingApprovals, state.pending.size)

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
                .navigationBarsPadding()
                .padding(horizontal = 16.dp),
        ) {
            Spacer(Modifier.height(8.dp))
            TabletTopBar(
                state = state,
                isLandscape = isLandscape,
                approvalCount = approvalCount,
                inboxCount = pendingInboxCount,
                onSetRemote = vm::setRemote,
                onOpenApprovals = { onOpenDrawer(TabletDrawerDestination.APPROVALS) },
                onOpenInbox = { onOpenDrawer(TabletDrawerDestination.INBOX) },
                onOpenMacInput = { onOpenDrawer(TabletDrawerDestination.MAC_INPUT) },
                onOpenVoiceMode = onOpenVoiceMode,
                onOpenSettings = { onOpenDrawer(TabletDrawerDestination.SETTINGS) },
            )
            Spacer(Modifier.height(10.dp))

            if (isLandscape) {
                val talkOnPad = settingsState.tabletTalkBarPlacement == TabletTalkBarPlacement.TRACKPAD_PANE
                val padOnLeft = paneOrder == TabletPaneOrder.PAD_LEFT
                val colors = MaterialTheme.backseatColors
                val talkBar: @Composable () -> Unit = {
                    HomeTalkBar(
                        state = state,
                        gesture = talkGesture,
                        hasMicPermission = hasMicPermission,
                        requestMicPermission = requestMicPermission,
                        onStartTalk = vm::startTalk,
                        onStopTalk = vm::stopTalk,
                        onCancelTalk = vm::cancelTalk,
                        onUndoRound = vm::undoLastVoiceRound,
                        onClearInput = vm::clearMacInput,
                        onSendInput = vm::sendMacInput,
                        modifier = Modifier.fillMaxWidth(),
                        horizontalPadding = 0.dp,
                        bottomPadding = 0.dp,
                        topPadding = 0.dp,
                    )
                }

                // 横屏双栏：独立 34dp 中缝通道承载两颗极简中性微柄；录音遮罩仅覆盖录音键所在半栏。
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val padPane: @Composable () -> Unit = {
                        Box(modifier = Modifier.fillMaxSize()) {
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                TrackpadScreen(
                                    api = vm.api,
                                    host = state.host,
                                    port = port,
                                    token = state.token,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f),
                                    embedded = true,
                                    onExpand = onOpenFullscreenTrackpad,
                                )
                                if (talkOnPad) {
                                    talkBar()
                                }
                            }
                            if (talkOnPad) {
                                RecordingOverlay(gesture = talkGesture, scoped = true)
                            }
                        }
                    }

                    val controlPane: @Composable () -> Unit = {
                        Box(modifier = Modifier.fillMaxSize()) {
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                HomeStatusCard(
                                    state = state,
                                    currentTarget = currentTarget,
                                )
                                if (pendingInboxCount > 0) {
                                    InboxBanner(
                                        count = pendingInboxCount,
                                        connected = state.connected,
                                        onClick = { onOpenDrawer(TabletDrawerDestination.INBOX) },
                                    )
                                }
                                // 单一弹性容器吸收全部剩余高度，彻底消除双 weight 导致的底边悬空不对称。
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f),
                                    contentAlignment = Alignment.TopCenter,
                                ) {
                                    if (phrases.isNotEmpty()) {
                                        HomePhraseCard(
                                            phrases = phrases,
                                            enabled = state.connected,
                                            onPhrase = vm::sendPhrase,
                                            onManage = { onOpenDrawer(TabletDrawerDestination.PHRASES) },
                                        )
                                    } else {
                                        Surface(
                                            onClick = { onOpenDrawer(TabletDrawerDestination.PHRASES) },
                                            shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
                                            color = colors.card,
                                            contentColor = colors.text,
                                            border = BorderStroke(1.dp, colors.line.copy(alpha = 0.5f)),
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Column(Modifier.weight(1f)) {
                                                    Text(
                                                        text = "快捷短语",
                                                        fontSize = 14.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = colors.textSoft,
                                                    )
                                                    Spacer(Modifier.height(2.dp))
                                                    Text(
                                                        text = "常用指令一键发送，点右侧添加",
                                                        fontSize = 12.sp,
                                                        color = colors.text3,
                                                    )
                                                }
                                                Text(
                                                    text = "管理 ›",
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = colors.accent,
                                                )
                                            }
                                        }
                                    }
                                }
                                TabletKeysCard(
                                    enabled = state.connected,
                                    onKey = vm::sendKey,
                                    onText = { text -> vm.sendPrompt(text) },
                                )
                                if (!talkOnPad) {
                                    talkBar()
                                }
                            }
                            if (!talkOnPad) {
                                RecordingOverlay(gesture = talkGesture, scoped = true)
                            }
                        }
                    }

                    // 箭头清晰指向点击后「按住说话」将要移往的一侧。
                    val talkOnLeft = (talkOnPad && padOnLeft) || (!talkOnPad && !padOnLeft)
                    val micArrowPointingLeft = !talkOnLeft
                    val seamColumn: @Composable () -> Unit = {
                        Box(
                            modifier = Modifier
                                .width(TABLET_SEAM_WIDTH)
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
                            // 上微柄：极简中性 ⇄ 互换左右栏
                            Surface(
                                onClick = {
                                    feedback.perform(FeedbackCue.KEY_TAP)
                                    appSettings.toggleTabletPaneOrder()
                                },
                                shape = androidx.compose.foundation.shape.RoundedCornerShape(13.dp),
                                color = colors.card,
                                contentColor = colors.text,
                                border = BorderStroke(1.dp, colors.line),
                                shadowElevation = 2.dp,
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(top = 12.dp)
                                    .size(width = 26.dp, height = 42.dp)
                                    .semantics {
                                        contentDescription = "互换左右两栏"
                                        stateDescription = paneOrder.label
                                        role = Role.Button
                                    },
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    SwapArrowsGlyph(modifier = Modifier.size(14.dp), color = colors.text)
                                }
                            }
                            // 下微柄：一键切换「按住说话」到控制栏下 / 触控板下
                            Surface(
                                onClick = {
                                    feedback.perform(FeedbackCue.KEY_TAP)
                                    appSettings.toggleTabletTalkBarPlacement()
                                },
                                shape = androidx.compose.foundation.shape.RoundedCornerShape(13.dp),
                                // 始终使用 100% 不透明实色 card 底，避免半透明 Surface + shadowElevation 透出灰影显脏。
                                color = colors.card,
                                contentColor = colors.text,
                                border = BorderStroke(
                                    1.dp,
                                    if (talkOnPad) colors.accent.copy(alpha = 0.55f) else colors.line,
                                ),
                                shadowElevation = 2.dp,
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(bottom = 6.dp)
                                    .size(width = 26.dp, height = 48.dp)
                                    .semantics {
                                        contentDescription = "切换按住说话位置"
                                        stateDescription = settingsState.tabletTalkBarPlacement.label
                                        role = Role.Button
                                    },
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                                ) {
                                    MicGlyph(modifier = Modifier.size(12.dp), color = colors.accent)
                                    SmallArrowGlyph(
                                        pointingLeft = micArrowPointingLeft,
                                        modifier = Modifier.size(width = 11.dp, height = 8.dp),
                                        color = colors.text,
                                    )
                                }
                            }
                        }
                    }

                    if (padOnLeft) {
                        Box(Modifier.weight(TABLET_PAD_WEIGHT).fillMaxHeight()) { padPane() }
                        seamColumn()
                        Box(Modifier.weight(TABLET_CONTROL_WEIGHT).fillMaxHeight()) { controlPane() }
                    } else {
                        Box(Modifier.weight(TABLET_CONTROL_WEIGHT).fillMaxHeight()) { controlPane() }
                        seamColumn()
                        Box(Modifier.weight(TABLET_PAD_WEIGHT).fillMaxHeight()) { padPane() }
                    }
                }
            } else {
                // 平板竖屏单页（777×1164dp）：淘汰旧左侧 5-Tab 栏，同屏触控板 + 短语 + 策略 2 按键 + 说话条。
                HomeStatusCard(state = state, currentTarget = currentTarget)
                if (pendingInboxCount > 0) {
                    Spacer(Modifier.height(8.dp))
                    InboxBanner(
                        count = pendingInboxCount,
                        connected = state.connected,
                        onClick = { onOpenDrawer(TabletDrawerDestination.INBOX) },
                    )
                }
                Spacer(Modifier.height(10.dp))
                TrackpadScreen(
                    api = vm.api,
                    host = state.host,
                    port = port,
                    token = state.token,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    embedded = true,
                    onExpand = onOpenFullscreenTrackpad,
                )
                if (phrases.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    HomePhraseCard(
                        phrases = phrases,
                        enabled = state.connected,
                        onPhrase = vm::sendPhrase,
                        onManage = { onOpenDrawer(TabletDrawerDestination.PHRASES) },
                    )
                }
                Spacer(Modifier.height(10.dp))
                TabletKeysCard(
                    enabled = state.connected,
                    onKey = vm::sendKey,
                    onText = { text -> vm.sendPrompt(text) },
                )
                Spacer(Modifier.height(8.dp))
                HomeTalkBar(
                    state = state,
                    gesture = talkGesture,
                    hasMicPermission = hasMicPermission,
                    requestMicPermission = requestMicPermission,
                    onStartTalk = vm::startTalk,
                    onStopTalk = vm::stopTalk,
                    onCancelTalk = vm::cancelTalk,
                    onUndoRound = vm::undoLastVoiceRound,
                    onClearInput = vm::clearMacInput,
                    onSendInput = vm::sendMacInput,
                )
            }
        }

        if (!isLandscape) {
            RecordingOverlay(gesture = talkGesture)
        }

        TabletDrawerHost(
            destination = drawerDestination,
            fromSettings = drawerFromSettings,
            state = state,
            vm = vm,
            port = port,
            hasMicPermission = hasMicPermission,
            requestMicPermission = requestMicPermission,
            currentTarget = currentTarget,
            onTargetChanged = onTargetChanged,
            onOpenSubpageFromSettings = onOpenDrawerFromSettings,
            onBackToSettings = onBackToSettings,
            onDismiss = onDismissDrawer,
        )
    }
}

/**
 * 平板单行顶栏：左连接胶囊，右抽屉入口（审批 / 收件箱 / Mac 输入框）+ 分隔线 + 离开电脑 + 语音模式 + 设置。
 * 不含 ⇄（横屏 ⇄ 悬浮在双栏顶部交接顶点处，竖屏单栏无需互换）。
 */
@Composable
private fun TabletTopBar(
    state: AppUiState,
    isLandscape: Boolean,
    approvalCount: Int,
    inboxCount: Int,
    onSetRemote: (Boolean) -> Unit,
    onOpenApprovals: () -> Unit,
    onOpenInbox: () -> Unit,
    onOpenMacInput: () -> Unit,
    onOpenVoiceMode: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val colors = MaterialTheme.backseatColors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ConnectionCapsule(state = state)
        Spacer(Modifier.weight(1f))
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            HomeActionChip(text = "审批", badge = approvalCount, onClick = onOpenApprovals)
            HomeActionChip(text = "收件箱", badge = inboxCount, onClick = onOpenInbox)
            HomeActionChip(
                text = if (isLandscape) "Mac 输入框" else "输入框",
                badge = 0,
                onClick = onOpenMacInput,
            )
            Box(
                modifier = Modifier
                    .padding(horizontal = 2.dp)
                    .width(1.dp)
                    .height(20.dp)
                    .background(colors.line),
            )
            RemoteToggle(state = state, onSetRemote = onSetRemote)
            VoiceModeIconButton(onClick = onOpenVoiceMode)
            SettingsIconButton(onClick = onOpenSettings)
        }
    }
}
