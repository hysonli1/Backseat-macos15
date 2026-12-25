package dev.backseat.android

import android.Manifest
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.backseat.android.data.rememberAppSettings
import dev.backseat.android.data.DiscoveredMac
import dev.backseat.android.data.DiscoveryEvent
import dev.backseat.android.data.MacDiscovery
import dev.backseat.android.feature.approvals.ApprovalsSection
import dev.backseat.android.feature.approvals.ApprovalCard
import dev.backseat.android.feature.approvals.ApprovalRisk
import dev.backseat.android.feature.inbox.InboxPanel
import dev.backseat.android.feature.keys.MacInputSyncPanel
import dev.backseat.android.feature.keys.PhraseEditDialog
import dev.backseat.android.feature.keys.rememberPhraseStore
import dev.backseat.android.feature.mictest.MicTestScreen
import dev.backseat.android.feature.notifications.BackseatNotifications
import dev.backseat.android.feature.target.TargetPickerMenu
import dev.backseat.android.feature.trackpad.TrackpadScreen
import dev.backseat.android.feature.voicemode.VoiceModeScreen
import dev.backseat.android.feature.home.CompactHomePage
import dev.backseat.android.feature.home.CompactHomeScreen
import dev.backseat.android.feature.home.CompactSubpage
import dev.backseat.android.feature.home.MicGlyph
import dev.backseat.android.feature.tablet.DisconnectConfirmDialog
import dev.backseat.android.feature.tablet.TabletDrawerDestination
import dev.backseat.android.feature.tablet.TabletHomeScreen
import dev.backseat.android.ui.responsive.BackseatBreakpoints
import dev.backseat.android.ui.responsive.BackseatWindowClass
import dev.backseat.android.ui.theme.BackseatTheme
import dev.backseat.android.ui.theme.IosSettingsDivider
import dev.backseat.android.ui.theme.IosSettingsRow
import dev.backseat.android.ui.theme.IosSettingsSection
import dev.backseat.android.ui.theme.IosSettingsSwitchRow
import dev.backseat.android.ui.theme.SendShortcutSelector
import dev.backseat.android.ui.theme.SettingsAppearanceSection
import dev.backseat.android.ui.theme.SettingsControlsSection
import dev.backseat.android.ui.theme.backseatColors
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private val viewModel: BackseatViewModel by viewModels()

    // 审批通知深链（可选）：onCreate 首次启动或 onNewIntent 时产生一次请求，由 MainScreen 消费。
    private var deepLinkRequest by mutableStateOf<MainDeepLink?>(null)
    private var nextDeepLinkRequestId = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 仅手机端（硬件短边 < 600dp）锁竖屏；平板与展开态折叠屏保持自由旋转，不修改系统设置。
        val swDp = resources.configuration.smallestScreenWidthDp
        requestedOrientation = if (BackseatBreakpoints.shouldLockPhonePortrait(swDp)) {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        // 旋转 / 进程重建走 rememberSaveable 恢复状态，不重放旧 Intent 的深链。
        if (savedInstanceState == null) {
            deepLinkRequest = parseDeepLink(intent)
        }
        enableEdgeToEdge()
        setContent {
            val appSettings = rememberAppSettings()
            val appearance by appSettings.state.collectAsStateWithLifecycle()
            BackseatTheme(themeMode = appearance.themeMode) {
                BackseatApp(
                    vm = viewModel,
                    deepLink = deepLinkRequest,
                    onDeepLinkConsumed = { requestId ->
                        if (deepLinkRequest?.requestId == requestId) {
                            deepLinkRequest = null
                        }
                    },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        parseDeepLink(intent)?.let { deepLinkRequest = it }
    }

    /**
     * 读取审批通知的点击 Intent：BackseatNotifications 会带 EXTRA_OPEN_TAB=approvals
     * 或 EXTRA_APPROVAL_ID。只负责切到「审批」tab，具体审批条目仍由 /api/state 轮询。
     */
    private fun parseDeepLink(intent: Intent?): MainDeepLink? {
        if (intent == null) return null
        val openTab = intent.getStringExtra(BackseatNotifications.EXTRA_OPEN_TAB)
        val approvalId = intent.getStringExtra(BackseatNotifications.EXTRA_APPROVAL_ID)
        if (openTab != BackseatNotifications.TAB_APPROVALS && approvalId.isNullOrBlank()) return null
        nextDeepLinkRequestId += 1
        return MainDeepLink(tab = MainTab.APPROVALS, requestId = nextDeepLinkRequestId)
    }
}

private enum class MainTab(val label: String) {
    TALK("语音"),
    TRACKPAD("触控板"),
    APPROVALS("审批"),
    INBOX("收件箱"),
    SETTINGS("设置"),
}

/** 一次待消费的界面深链请求；requestId 让 onNewIntent 重复打开审批时也能重新触发。 */
private data class MainDeepLink(val tab: MainTab, val requestId: Int)

/** 宽屏 tab → compact 普通模式页面：语音 = 单页 HOME，其余各自对应全屏子页（旋屏时同步）。 */
private fun MainTab.toCompactHomePage(): CompactHomePage = when (this) {
    MainTab.TALK -> CompactHomePage.HOME
    MainTab.TRACKPAD -> CompactHomePage.TRACKPAD
    MainTab.APPROVALS -> CompactHomePage.APPROVALS
    MainTab.INBOX -> CompactHomePage.INBOX
    MainTab.SETTINGS -> CompactHomePage.SETTINGS
}

@Composable
private fun BackseatApp(
    vm: BackseatViewModel,
    deepLink: MainDeepLink?,
    onDeepLinkConsumed: (Int) -> Unit,
) {
    val state by vm.ui.collectAsStateWithLifecycle()
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        if (state.screen == AppScreen.PAIR) {
            PairScreen(state, vm)
        } else {
            MainScreen(
                state = state,
                vm = vm,
                initialTab = deepLink?.tab ?: MainTab.TALK,
                deepLink = deepLink,
                onDeepLinkConsumed = onDeepLinkConsumed,
            )
        }
    }
}

@Composable
private fun PairScreen(state: AppUiState, vm: BackseatViewModel) {
    val context = LocalContext.current
    val discovery = remember(context) { MacDiscovery(context) }
    val colors = MaterialTheme.backseatColors
    var discovered by remember { mutableStateOf<List<DiscoveredMac>>(emptyList()) }
    var scanning by remember { mutableStateOf(false) }
    var scanMessage by remember { mutableStateOf<String?>(null) }
    var scanGeneration by remember { mutableIntStateOf(0) }

    LaunchedEffect(scanGeneration) {
        if (scanGeneration == 0) return@LaunchedEffect
        scanning = true
        discovered = emptyList()
        scanMessage = null
        try {
            discovery.discoveryEvents(timeoutMs = 8_000).collect { event ->
                when (event) {
                    is DiscoveryEvent.Found -> {
                        discovered = (discovered + event.mac).distinctBy { it.host to it.port }
                    }
                    is DiscoveryEvent.Failed -> scanMessage = event.message
                    DiscoveryEvent.Completed -> Unit
                }
            }
            if (scanMessage == null && discovered.isEmpty()) {
                scanMessage = "没有找到同一 Wi-Fi 的 Mac；也可以手动填地址"
            }
        } catch (e: Exception) {
            scanMessage = e.message ?: "搜索失败"
        } finally {
            scanning = false
        }
    }

    val leftDiscoveryPane: @Composable () -> Unit = {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.accentFill),
                    contentAlignment = Alignment.Center,
                ) {
                    MicGlyph(modifier = Modifier.size(26.dp), color = Color.White)
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(
                        text = "Backseat",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = colors.text,
                    )
                    Text(
                        text = "无线控制台 · 连接 Mac",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.text2,
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = "先在 Mac 上打开 Backseat，并保持同一局域网。点击 Mac 菜单栏图标即可查看 4 位配对码。",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.text2,
            )
            Spacer(Modifier.height(16.dp))

            if (discovery.isSupported) {
                OutlinedButton(
                    onClick = { scanGeneration++ },
                    enabled = !scanning,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, colors.raisedLine),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.text),
                    modifier = Modifier.fillMaxWidth().height(46.dp),
                ) {
                    if (scanning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = colors.accent,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("正在搜索…")
                    } else {
                        Text("搜索同一 Wi-Fi 的 Mac", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            scanMessage?.let { message ->
                Spacer(Modifier.height(8.dp))
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.text2,
                )
            }
            if (discovered.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "已发现的设备（点击自动填入）",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.text3,
                )
                Spacer(Modifier.height(6.dp))
                discovered.forEach { mac ->
                    val selected = state.host == mac.host && state.port == mac.port.toString()
                    Surface(
                        onClick = {
                            vm.updateHost(mac.host)
                            vm.updatePort(mac.port.toString())
                            scanMessage = "已选择 ${mac.name}"
                        },
                        shape = RoundedCornerShape(13.dp),
                        color = if (selected) colors.accent.copy(alpha = 0.12f) else colors.sunken,
                        border = BorderStroke(
                            1.dp,
                            if (selected) colors.accent.copy(alpha = 0.48f) else colors.line,
                        ),
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 13.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = mac.name,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.text,
                                    fontSize = 14.sp,
                                )
                                Text(
                                    text = "${mac.host}:${mac.port}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.text2,
                                )
                            }
                            Text(
                                text = if (selected) "已选 ✓" else "选择",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (selected) colors.accent else colors.text3,
                            )
                        }
                    }
                }
            }
        }
    }

    val rightFormPane: @Composable () -> Unit = {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = state.host,
                    onValueChange = vm::updateHost,
                    label = { Text("Mac 地址") },
                    placeholder = { Text("192.168.8.47") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1.6f),
                )
                OutlinedTextField(
                    value = state.port,
                    onValueChange = vm::updatePort,
                    label = { Text("端口") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(0.9f),
                )
            }
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = state.code,
                onValueChange = vm::updateCode,
                label = { Text("4 位配对码") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = state.tokenOverride,
                onValueChange = vm::updateTokenOverride,
                label = { Text("已有 token（高级，可选）") },
                supportingText = { Text("填了 token 就不需要配对码") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = vm::pair,
                enabled = !state.busy,
                shape = RoundedCornerShape(13.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.accentFill,
                    contentColor = Color.White,
                ),
                modifier = Modifier.fillMaxWidth().height(50.dp),
            ) {
                if (state.busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = Color.White,
                    )
                } else {
                    Text("连接 Mac", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            }
            state.error?.let { error ->
                Spacer(Modifier.height(10.dp))
                Text(error, color = colors.dangerText, style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = "连接后：按住说话实时上屏，也可以用触控板、常用按键和快捷短语控制 Mac。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.text3,
            )
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        val widePair = maxWidth >= BackseatBreakpoints.TABLET_LANDSCAPE_MIN_WIDTH_DP.dp && maxWidth > maxHeight
        Box(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                shape = RoundedCornerShape(26.dp),
                color = colors.card,
                border = BorderStroke(1.dp, colors.line.copy(alpha = 0.7f)),
                shadowElevation = if (widePair) 6.dp else 1.dp,
                modifier = Modifier.widthIn(max = if (widePair) 840.dp else 520.dp).fillMaxWidth(),
            ) {
                if (widePair) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 30.dp, vertical = 28.dp),
                        horizontalArrangement = Arrangement.spacedBy(28.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Box(Modifier.weight(1f)) { leftDiscoveryPane() }
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(320.dp)
                                .background(colors.line),
                        )
                        Box(Modifier.weight(1.08f)) { rightFormPane() }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 22.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        leftDiscoveryPane()
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(colors.line),
                        )
                        rightFormPane()
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainScreen(
    state: AppUiState,
    vm: BackseatViewModel,
    initialTab: MainTab,
    deepLink: MainDeepLink?,
    onDeepLinkConsumed: (Int) -> Unit,
) {
    val context = LocalContext.current
    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasMicPermission = granted
    }
    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (!hasMicPermission) permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }
    LaunchedEffect(hasMicPermission) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            hasMicPermission &&
            !BackseatNotifications.hasNotificationPermission(context)
        ) {
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val appSettings = rememberAppSettings()
    var tab by rememberSaveable { mutableStateOf(initialTab) }
    var compactPage by rememberSaveable { mutableStateOf(initialTab.toCompactHomePage()) }
    var tabletDrawer by rememberSaveable { mutableStateOf<TabletDrawerDestination?>(null) }
    var tabletDrawerFromSettings by rememberSaveable { mutableStateOf(false) }
    var tabletFullscreenPad by rememberSaveable { mutableStateOf(false) }
    var showMicTest by rememberSaveable { mutableStateOf(false) }
    var voiceMode by rememberSaveable { mutableStateOf(appSettings.snapshot().voiceMode) }
    var dismissedApprovalId by rememberSaveable { mutableStateOf<String?>(null) }
    var currentTarget by rememberSaveable { mutableStateOf(appSettings.snapshot().targetAppBundle) }
    val port = state.port.toIntOrNull() ?: 8787
    val requestMicPermission: () -> Unit = {
        permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    fun openCompactPage(page: CompactHomePage) {
        compactPage = page
        tab = when (page) {
            CompactHomePage.HOME -> MainTab.TALK
            CompactHomePage.SETTINGS -> MainTab.SETTINGS
            CompactHomePage.APPROVALS -> MainTab.APPROVALS
            CompactHomePage.INBOX -> MainTab.INBOX
            CompactHomePage.TRACKPAD -> MainTab.TRACKPAD
            CompactHomePage.MAC_INPUT -> tab
        }
    }

    fun setVoiceMode(on: Boolean) {
        voiceMode = on
        appSettings.setVoiceMode(on)
    }

    // 审批通知深链：平板直接打开审批抽屉，手机打开审批子页。
    LaunchedEffect(deepLink?.requestId) {
        val request = deepLink ?: return@LaunchedEffect
        tab = request.tab
        if (request.tab == MainTab.APPROVALS) {
            compactPage = CompactHomePage.APPROVALS
            tabletDrawer = TabletDrawerDestination.APPROVALS
            tabletDrawerFromSettings = false
        }
        onDeepLinkConsumed(request.requestId)
    }

    BackHandler(enabled = voiceMode) { setVoiceMode(false) }
    BackHandler(enabled = showMicTest) { showMicTest = false }
    BackHandler(enabled = tabletFullscreenPad) { tabletFullscreenPad = false }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val windowClass = BackseatBreakpoints.windowClassFor(maxWidth, maxHeight)
        val isTablet = windowClass != BackseatWindowClass.COMPACT
        val compact = !isTablet

        // 窗口尺寸跨断点时保持正在看的页面状态（手机 / 5:5 分屏 ↔ 平板竖/横屏）。
        LaunchedEffect(compact, tab) {
            if (compact && compactPage != CompactHomePage.MAC_INPUT) {
                val mapped = tab.toCompactHomePage()
                if (mapped != compactPage) compactPage = mapped
            }
        }

        // 有 pending 时自动浮出审批 bottom sheet；正在看审批页/审批抽屉时不重复弹。
        val approvalsPageShowing = when {
            voiceMode -> false
            compact -> compactPage == CompactHomePage.APPROVALS
            else -> tabletDrawer == TabletDrawerDestination.APPROVALS
        }
        val activeApproval = state.pending.firstOrNull()
        if (activeApproval != null &&
            activeApproval.id != dismissedApprovalId &&
            !approvalsPageShowing
        ) {
            ApprovalBottomSheet(
                approval = activeApproval,
                pendingCount = state.pending.size,
                connected = state.connected,
                errorMessage = state.error,
                onDecision = vm::decideApproval,
                onDismiss = { dismissedApprovalId = activeApproval.id },
            )
        }

        if (voiceMode) {
            VoiceModeScreen(
                connected = state.connected,
                recording = state.recording,
                frontApp = state.frontApp,
                status = state.status,
                lastText = state.lastText,
                error = state.error,
                hasMicPermission = hasMicPermission,
                remote = state.remote,
                onRequestPermission = requestMicPermission,
                onStartTalk = vm::startTalk,
                onStopTalk = vm::stopTalk,
                onCancelTalk = vm::cancelTalk,
                onExit = { setVoiceMode(false) },
                api = vm.api,
                host = state.host,
                port = port,
                token = state.token,
                hasDraft = state.hasDraft,
                onSendKey = vm::sendKey,
                onSendText = { text -> vm.sendPrompt(text) },
                onUndoRound = vm::undoLastVoiceRound,
                onClearInput = vm::clearMacInput,
                onSendInput = vm::sendMacInput,
                onObservedEmpty = vm::clearDraftIfEmpty,
                onSetRemote = vm::setRemote,
            )
            return@BoxWithConstraints
        }

        if (showMicTest) {
            CompactSubpage(
                title = "麦克风测试",
                onBack = { showMicTest = false },
            ) {
                MicTestScreen(
                    api = vm.api,
                    host = state.host,
                    port = port,
                    token = state.token,
                    hasPermission = hasMicPermission,
                    onRequestPermission = requestMicPermission,
                    showTitle = false,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            return@BoxWithConstraints
        }

        if (isTablet) {
            if (tabletFullscreenPad) {
                val label = if (state.connected) {
                    "Mac · ${state.frontApp.ifBlank { "—" }}"
                } else {
                    "连接中…"
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.backseatColors.bg)
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .padding(14.dp),
                ) {
                    TrackpadScreen(
                        api = vm.api,
                        host = state.host,
                        port = port,
                        token = state.token,
                        modifier = Modifier.fillMaxSize(),
                        embedded = false,
                        showHeader = false,
                        connectionLabel = label,
                        onExitFullscreen = { tabletFullscreenPad = false },
                    )
                }
            } else {
                TabletHomeScreen(
                    isLandscape = windowClass == BackseatWindowClass.TABLET_LANDSCAPE,
                    state = state,
                    vm = vm,
                    hasMicPermission = hasMicPermission,
                    requestMicPermission = requestMicPermission,
                    currentTarget = currentTarget,
                    onTargetChanged = { bundle ->
                        currentTarget = bundle
                        appSettings.setTargetAppBundle(bundle)
                    },
                    drawerDestination = tabletDrawer,
                    drawerFromSettings = tabletDrawerFromSettings,
                    onOpenDrawer = { dest ->
                        tabletDrawerFromSettings = false
                        tabletDrawer = dest
                    },
                    onOpenDrawerFromSettings = { dest ->
                        tabletDrawerFromSettings = true
                        tabletDrawer = dest
                    },
                    onBackToSettings = {
                        tabletDrawerFromSettings = false
                        tabletDrawer = TabletDrawerDestination.SETTINGS
                    },
                    onDismissDrawer = {
                        tabletDrawer = null
                        tabletDrawerFromSettings = false
                    },
                    onOpenVoiceMode = { setVoiceMode(true) },
                    onOpenFullscreenTrackpad = { tabletFullscreenPad = true },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            return@BoxWithConstraints
        }

        // compact（手机 / 5:5 左右分屏 / 小窗）：单页工作台与全屏子页。
        val backHome: () -> Unit = { openCompactPage(CompactHomePage.HOME) }
        if (compactPage != CompactHomePage.HOME) {
            BackHandler { backHome() }
        }
        when (compactPage) {
            CompactHomePage.HOME -> CompactHomeScreen(
                state = state,
                vm = vm,
                hasMicPermission = hasMicPermission,
                requestMicPermission = requestMicPermission,
                currentTarget = currentTarget,
                onNavigate = ::openCompactPage,
                onOpenVoiceMode = { setVoiceMode(true) },
                modifier = Modifier.fillMaxSize(),
            )
            CompactHomePage.SETTINGS -> CompactSubpage(title = "设置", onBack = backHome) {
                SettingsTab(
                    state = state,
                    vm = vm,
                    currentTarget = currentTarget,
                    onTargetChanged = { bundle ->
                        currentTarget = bundle
                        appSettings.setTargetAppBundle(bundle)
                    },
                    onShowMicTest = { showMicTest = true },
                )
            }
            CompactHomePage.APPROVALS -> CompactSubpage(title = "审批", onBack = backHome) {
                ApprovalsTab(state, vm)
            }
            CompactHomePage.INBOX -> CompactSubpage(title = "灵感收件箱", onBack = backHome) {
                InboxPanel(
                    api = vm.api,
                    host = state.host,
                    port = port,
                    token = state.token,
                    connected = state.connected,
                    modifier = Modifier.fillMaxSize(),
                    showTitle = false,
                )
            }
            CompactHomePage.MAC_INPUT -> CompactSubpage(title = "Mac 输入框", onBack = backHome) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    MacInputSyncPanel(
                        api = vm.api,
                        host = state.host,
                        port = port,
                        token = state.token,
                        enabled = state.connected,
                        modifier = Modifier.fillMaxWidth(),
                        title = "",
                    )
                    Spacer(Modifier.height(24.dp))
                }
            }
            CompactHomePage.TRACKPAD -> {
                val label = if (state.connected) {
                    "Mac · ${state.frontApp.ifBlank { "—" }}"
                } else {
                    "连接中…"
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.backseatColors.bg)
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .padding(10.dp),
                ) {
                    TrackpadScreen(
                        api = vm.api,
                        host = state.host,
                        port = port,
                        token = state.token,
                        modifier = Modifier.fillMaxSize(),
                        embedded = false,
                        showHeader = false,
                        connectionLabel = label,
                        onExitFullscreen = backHome,
                    )
                }
            }
        }
    }
}


@Composable
private fun ApprovalsTab(state: AppUiState, vm: BackseatViewModel) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 760.dp).fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "待审批${if (state.pending.isNotEmpty()) "（${state.pending.size}）" else ""}",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    if (state.remote) "离开电脑模式" else "电脑上审批",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = state.remote,
                    onCheckedChange = vm::setRemote,
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "离开电脑模式：Claude Code 的审批会推送到手机；关闭则回到 Mac 对话框处理。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            ApprovalsSection(
                approvals = state.pending,
                onDecision = vm::decideApproval,
                errorMessage = state.error,
                showHeader = false,
            )
        }
    }
}

@Composable
private fun SettingsTab(
    state: AppUiState,
    vm: BackseatViewModel,
    currentTarget: String,
    onTargetChanged: (String) -> Unit,
    onShowMicTest: () -> Unit,
) {
    val appSettings = rememberAppSettings()
    val appSettingsState by appSettings.state.collectAsStateWithLifecycle()
    val phraseStore = rememberPhraseStore()
    val phrases by phraseStore.phrases.collectAsStateWithLifecycle()
    var showPhraseEditor by rememberSaveable { mutableStateOf(false) }
    var confirmDisconnect by remember { mutableStateOf(false) }
    val colors = MaterialTheme.backseatColors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth()) {
            SettingsAppearanceSection(settings = appSettings)

            IosSettingsSection(title = "快捷操作") {
                SendShortcutSelector(
                    value = appSettingsState.sendShortcut,
                    onValueChange = appSettings::setSendShortcut,
                )
                IosSettingsDivider()
                IosSettingsRow(
                    title = "快捷短语",
                    value = "${phrases.count { it.enabled && it.text.isNotBlank() }} 条显示中",
                    onClick = { showPhraseEditor = true },
                )
            }

            IosSettingsSection(
                title = "目标应用",
                footer = "默认跟随 Mac 前台应用；选定后优先输入到该应用。",
            ) {
                TargetPickerMenu(
                    api = vm.api,
                    host = state.host,
                    port = state.port.toIntOrNull() ?: 8787,
                    token = state.token,
                    currentTarget = currentTarget,
                    onSelected = { bundle, _ -> onTargetChanged(bundle) },
                )
            }

            SettingsControlsSection(settings = appSettings)

            IosSettingsSection(title = "连接") {
                IosSettingsRow(
                    title = "状态",
                    value = if (state.connected) "已连接" else "未连接",
                    valueColor = if (state.connected) colors.okText else colors.dangerText,
                )
                IosSettingsDivider()
                IosSettingsRow(
                    title = "当前地址",
                    value = state.host.ifBlank { "—" } + state.port.takeIf { it.isNotBlank() }?.let { ":$it" }.orEmpty(),
                )
                IosSettingsDivider()
                IosSettingsRow(
                    title = "输入到",
                    value = state.frontApp.ifBlank { "—" },
                )
                if (state.pendingApprovals > 0) {
                    IosSettingsDivider()
                    IosSettingsRow(
                        title = "待审批",
                        value = "${state.pendingApprovals} 个",
                        valueColor = colors.warnText,
                    )
                }
            }

            IosSettingsSection(
                title = "离开电脑模式",
                footer = "审批推到手机；关闭则在 Mac 处理。",
            ) {
                IosSettingsSwitchRow(
                    title = "离开电脑模式",
                    checked = state.remote,
                    onCheckedChange = vm::setRemote,
                )
            }

            IosSettingsSection(
                title = "工具",
                footer = "测试会把声音写入 Mac 当前输入框。",
            ) {
                IosSettingsRow(
                    title = "麦克风测试",
                    onClick = onShowMicTest,
                )
            }

            IosSettingsSection(
                footer = "局域网明文 HTTP；仅用于可信 Wi-Fi / VPN，勿暴露公网。",
            ) {
                IosSettingsRow(
                    title = "解除配对",
                    titleColor = colors.dangerText,
                    onClick = { confirmDisconnect = true },
                    showChevron = false,
                )
            }

            Text(
                "Backseat Android 0.2.0",
                style = MaterialTheme.typography.bodySmall,
                color = colors.text3,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 18.dp, bottom = 28.dp),
            )
        }
    }

    if (showPhraseEditor) {
        PhraseEditDialog(store = phraseStore, onDismiss = { showPhraseEditor = false })
    }
    if (confirmDisconnect) {
        DisconnectConfirmDialog(
            onConfirm = {
                confirmDisconnect = false
                vm.disconnect()
            },
            onDismiss = { confirmDisconnect = false },
        )
    }
}

/**
 * iOS 风格的审批底部弹层：应用内任何主界面（包括极致语音模式）收到 pending 时自动浮出。
 * 单条审批卡由 [ApprovalCard] 负责展示/风险提示/三选一，实际提交仍走 ViewModel。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ApprovalBottomSheet(
    approval: dev.backseat.android.data.PendingApproval,
    pendingCount: Int,
    connected: Boolean,
    errorMessage: String?,
    onDecision: (dev.backseat.android.data.PendingApproval, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val colors = MaterialTheme.backseatColors
    val riskHits = remember(approval.title, approval.detail) { ApprovalRisk.scanApproval(approval) }
    val risky = riskHits.isNotEmpty()
    val red = Color(0xFFD85043)
    var localPending by remember(approval.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(localPending) {
        val selected = localPending ?: return@LaunchedEffect
        delay(1_500)
        if (localPending == selected) localPending = null
    }
    val actionsEnabled = connected && localPending == null
    val submit: (String) -> Unit = { decision ->
        if (actionsEnabled) {
            localPending = decision
            onDecision(approval, decision)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.card,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (risky) red else colors.accentFill),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = when (approval.tool) {
                            "Bash" -> ">_"
                            "Edit", "MultiEdit", "Write", "NotebookEdit" -> "✎"
                            "WebFetch", "WebSearch" -> "◎"
                            else -> "⚙"
                        },
                        color = Color.White,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "Claude 想${approval.title}",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        approval.project,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSoft,
                    )
                }
                if (pendingCount > 1) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = colors.raised,
                        contentColor = colors.textSoft,
                    ) {
                        Text(
                            "还有 ${pendingCount - 1} 个",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 130.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.sunken)
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
            ) {
                Text(
                    approval.detail,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = colors.text,
                )
            }
            if (risky) {
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("⚠", color = colors.dangerText, fontSize = 14.sp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "高风险操作，请确认后再允许",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.dangerText,
                    )
                }
            }
            if (!connected) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "当前未连接 Mac，审批暂时不能提交",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = { submit("deny") },
                    enabled = actionsEnabled,
                    modifier = Modifier.width(104.dp).height(56.dp),
                    shape = RoundedCornerShape(16.dp),
                    contentPadding = PaddingValues(0.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.dangerBg,
                        contentColor = colors.dangerText,
                        disabledContainerColor = colors.dangerBg.copy(alpha = 0.45f),
                        disabledContentColor = colors.dangerText.copy(alpha = 0.45f),
                    ),
                ) {
                    Text(
                        if (localPending == "deny") "提交中…" else "拒绝",
                        fontWeight = FontWeight.Bold,
                    )
                }
                Button(
                    onClick = { submit("allow") },
                    enabled = actionsEnabled,
                    modifier = Modifier.weight(1f).height(56.dp),
                    shape = RoundedCornerShape(16.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (risky) red else colors.ok,
                        contentColor = Color.White,
                        disabledContainerColor = colors.raised,
                        disabledContentColor = colors.text3,
                    ),
                ) {
                    Text(
                        if (localPending == "allow") "正在提交…" else "✓ 允许",
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            TextButton(
                onClick = { submit("terminal") },
                enabled = actionsEnabled,
                modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
            ) {
                Text(
                    if (localPending == "terminal") "正在交回…" else "在电脑上处理",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSoft,
                )
            }
            errorMessage?.takeIf { it.isNotBlank() }?.let { message ->
                Text(
                    message,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
