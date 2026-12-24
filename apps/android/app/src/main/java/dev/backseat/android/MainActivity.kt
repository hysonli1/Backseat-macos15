package dev.backseat.android

import android.Manifest
import android.content.Intent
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
import androidx.compose.foundation.layout.padding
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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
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
import dev.backseat.android.feature.keys.KeysSection
import dev.backseat.android.feature.keys.MacInputSyncPanel
import dev.backseat.android.feature.keys.PhraseEditDialog
import dev.backseat.android.feature.keys.PhraseSection
import dev.backseat.android.feature.keys.rememberPhraseStore
import dev.backseat.android.feature.mictest.MicTestScreen
import dev.backseat.android.feature.notifications.BackseatNotifications
import dev.backseat.android.feature.target.TargetPickerDialog
import dev.backseat.android.feature.talk.rememberTalkGestureState
import dev.backseat.android.feature.talk.talkGesture
import dev.backseat.android.feature.trackpad.TrackpadScreen
import dev.backseat.android.feature.voicemode.VoiceModeScreen
import dev.backseat.android.feature.home.CompactHomePage
import dev.backseat.android.feature.home.CompactHomeScreen
import dev.backseat.android.feature.home.CompactSubpage
import dev.backseat.android.ui.responsive.BackseatAdaptiveLayout
import dev.backseat.android.ui.responsive.BackseatBreakpoints
import dev.backseat.android.ui.responsive.BackseatLayoutMode
import dev.backseat.android.ui.theme.BackseatTheme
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
        // 旋转 / 进程重建走 rememberSaveable 恢复已选 tab，不重放旧 Intent 的深链。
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

/** EXPANDED 双栏右侧可选的次级 tab（语音固定在左栏，不在此列）。 */
private val secondaryTabs: List<MainTab> = listOf(
    MainTab.TRACKPAD,
    MainTab.APPROVALS,
    MainTab.INBOX,
    MainTab.SETTINGS,
)

private const val TALK_PANE_STATE_KEY = "pane:talk"

/** 语音 pane 与右栏 / 单栏的次级 pane 使用同一套 SaveableStateHolder 键，互不重复。 */
private fun tabPaneStateKey(tab: MainTab): String =
    if (tab == MainTab.TALK) TALK_PANE_STATE_KEY else "pane:${tab.name}"

/** 单栏 / 侧栏选到「语音」时右栏默认触控板；次级 tab 永远不是语音。 */
private fun MainTab.asSecondaryTab(): MainTab =
    if (this == MainTab.TALK) MainTab.TRACKPAD else this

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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 520.dp).fillMaxWidth()) {
            Text("Backseat", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(
                "安卓原型 · 连接 Mac",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(24.dp))
            Text(
                "先在 Mac 上打开 Backseat。手机和 Mac 需要在同一个局域网；Mac 的菜单栏图标里可以查看 4 位配对码。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))

            if (discovery.isSupported) {
                OutlinedButton(
                    onClick = { scanGeneration++ },
                    enabled = !scanning,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) {
                    if (scanning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("正在搜索…")
                    } else {
                        Text("搜索同一 Wi-Fi 的 Mac")
                    }
                }
            }
            scanMessage?.let { message ->
                Spacer(Modifier.height(8.dp))
                Text(
                    message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (discovered.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                discovered.forEach { mac ->
                    OutlinedButton(
                        onClick = {
                            vm.updateHost(mac.host)
                            vm.updatePort(mac.port.toString())
                            scanMessage = "已选择 ${mac.name}"
                        },
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(mac.name)
                            Text(
                                "${mac.host}:${mac.port}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
            Spacer(Modifier.height(16.dp))

            OutlinedTextField(
                value = state.host,
                onValueChange = vm::updateHost,
                label = { Text("Mac 地址") },
                placeholder = { Text("例如 192.168.8.47 或 mac.local") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = state.port,
                onValueChange = vm::updatePort,
                label = { Text("端口") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = state.code,
                onValueChange = vm::updateCode,
                label = { Text("4 位配对码") },
                singleLine = true,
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
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(16.dp))

            Button(
                onClick = vm::pair,
                enabled = !state.busy,
                modifier = Modifier.fillMaxWidth().height(54.dp),
            ) {
                if (state.busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                } else {
                    Text("连接 Mac", fontSize = 16.sp)
                }
            }
            state.error?.let { error ->
                Spacer(Modifier.height(12.dp))
                Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(Modifier.height(20.dp))
            Text(
                "连接后：长按大按钮说话，松开发送到 Mac 当前输入框；也可以发送按键和文字。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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
    // EXPANDED 时右栏当前次级 tab；与 tab 分开保存，默认值来自首次 tab（语音 → 触控板）。
    var rightTab by rememberSaveable { mutableStateOf(initialTab.asSecondaryTab()) }
    // compact 普通模式的当前页（HOME = iOS 风格单页；其余为复用现有面板的全屏子页）。
    // 与 tab 同步：旋屏到宽屏 / 旋回 compact 时停在同一页。
    var compactPage by rememberSaveable { mutableStateOf(initialTab.toCompactHomePage()) }
    // 每个 tab 面板按固定 key 交给 SaveableStateHolder，切走再切回时恢复内部 rememberSaveable 状态。
    val paneStateHolder = rememberSaveableStateHolder()
    var showTargetPicker by rememberSaveable { mutableStateOf(false) }
    var showMicTest by rememberSaveable { mutableStateOf(false) }
    var voiceMode by rememberSaveable { mutableStateOf(appSettings.snapshot().voiceMode) }
    var dismissedApprovalId by rememberSaveable { mutableStateOf<String?>(null) }
    var currentTarget by rememberSaveable { mutableStateOf(appSettings.snapshot().targetAppBundle) }
    val port = state.port.toIntOrNull() ?: 8787
    val requestMicPermission: () -> Unit = {
        permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    fun selectTab(next: MainTab) {
        tab = next
        rightTab = next.asSecondaryTab()
    }

    // 双栏右栏只能选次级 tab；同时同步单 tab 状态，旋回竖屏 / 手机时仍停留在正在看的页。
    fun selectSecondaryTab(next: MainTab) {
        if (next == MainTab.TALK) return
        tab = next
        rightTab = next
    }

    // compact 普通模式下切换页面：同步 tab（旋到宽屏停留在同一页）；返回 HOME 时 tab 回到语音。
    fun openCompactPage(page: CompactHomePage) {
        compactPage = page
        when (page) {
            CompactHomePage.HOME -> selectTab(MainTab.TALK)
            CompactHomePage.SETTINGS -> selectTab(MainTab.SETTINGS)
            CompactHomePage.APPROVALS -> selectTab(MainTab.APPROVALS)
            CompactHomePage.INBOX -> selectTab(MainTab.INBOX)
            CompactHomePage.TRACKPAD -> selectTab(MainTab.TRACKPAD)
            CompactHomePage.MAC_INPUT -> Unit
        }
    }

    // 对齐 iOS：默认进入极致语音模式，进入/退出会记住上次选择。
    fun setVoiceMode(on: Boolean) {
        voiceMode = on
        appSettings.setVoiceMode(on)
    }

    // 审批通知深链：首次启动直接以审批为初始 tab；运行中 onNewIntent 通过 requestId 再触发。
    LaunchedEffect(deepLink?.requestId) {
        val request = deepLink ?: return@LaunchedEffect
        tab = request.tab
        // compact 普通模式没有审批 tab：深链直接打开审批子页（voiceMode 时仍留在语音页 + 审批 sheet）。
        if (request.tab == MainTab.APPROVALS) {
            compactPage = CompactHomePage.APPROVALS
        }
        rightTab = request.tab.asSecondaryTab()
        onDeepLinkConsumed(request.requestId)
    }

    BackHandler(enabled = voiceMode) { setVoiceMode(false) }
    // 麦克风测试页是临时页面：系统返回先关掉它（仍回到原来的宽屏 tab 或 compact 子页）。
    BackHandler(enabled = showMicTest) { showMicTest = false }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val compact = BackseatBreakpoints.modeFor(maxWidth) == BackseatLayoutMode.COMPACT

        // 宽屏 tab ↔ compact 页面同步：旋屏 / 折叠屏 / 分屏切换时保持「正在看的页」。
        // MAC_INPUT 没有对应的宽屏 tab：切到宽屏时不用它覆盖 tab，旋回 compact 仍停在 Mac 输入框。
        LaunchedEffect(compact, tab) {
            if (compact && compactPage != CompactHomePage.MAC_INPUT) {
                val mapped = tab.toCompactHomePage()
                if (mapped != compactPage) compactPage = mapped
            }
        }

        // 对齐 iOS 的审批 bottom sheet：有 pending 时浮在语音页 / 任意页面上；正在看审批页时不重复弹出。
        // compact 普通模式的「审批页」是 compactPage == APPROVALS 的全屏子页；其它情况（含 voiceMode）自动浮层。
        val approvalsPageShowing = when {
            voiceMode -> false
            compact -> compactPage == CompactHomePage.APPROVALS
            else -> tab == MainTab.APPROVALS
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
            )
            return@BoxWithConstraints
        }

        if (showTargetPicker) {
            TargetPickerDialog(
                api = vm.api,
                host = state.host,
                port = port,
                token = state.token,
                currentTarget = currentTarget,
                onSelected = { bundle, _ ->
                    currentTarget = bundle
                    appSettings.setTargetAppBundle(bundle)
                    showTargetPicker = false
                },
                onDismiss = { showTargetPicker = false },
            )
        }

        if (showMicTest) {
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                containerColor = MaterialTheme.colorScheme.background,
                topBar = {
                    TopAppBar(
                        title = { Text("麦克风测试", fontWeight = FontWeight.Bold) },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                        navigationIcon = {
                            TextButton(onClick = { showMicTest = false }) { Text("返回") }
                        },
                    )
                },
            ) { padding ->
                MicTestScreen(
                    api = vm.api,
                    host = state.host,
                    port = port,
                    token = state.token,
                    hasPermission = hasMicPermission,
                    onRequestPermission = requestMicPermission,
                    modifier = Modifier.padding(padding).fillMaxSize(),
                )
            }
            return@BoxWithConstraints
        }

        if (compact) {
            // compact（< 720dp）退出极致语音模式后：iOS 风格单页 / 复用现有面板的全屏子页，不再有 5-tab 壳。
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
                        onPickTarget = { showTargetPicker = true },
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
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "「刷新」读取 Mac 当前输入框；「写入编辑」只替换输入框内容；「发送」会输入并回车；「清空」清空 Mac 输入框。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(24.dp))
                    }
                }
                CompactHomePage.TRACKPAD -> CompactSubpage(title = "触控板", onBack = backHome) {
                    TrackpadScreen(
                        api = vm.api,
                        host = state.host,
                        port = port,
                        token = state.token,
                        modifier = Modifier.fillMaxSize(),
                        showHeader = false,
                    )
                }
            }
            return@BoxWithConstraints
        }

        // 宽屏 / 平板布局（>= 720dp）保持原样：Scaffold + 左 tab 栏 / 双栏。
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    title = { Text("Backseat", fontWeight = FontWeight.Bold) },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                    actions = {
                        TextButton(onClick = { setVoiceMode(true) }) { Text("语音模式") }
                        TextButton(onClick = vm::disconnect) { Text("退出") }
                    },
                )
            },
        ) { padding ->
            // 单栏 / 右栏共用的 tab 内容 lambda，避免手机与平板各维护一份参数接线。
            val tabContent: @Composable (MainTab) -> Unit = { selectedTab ->
                MainTabContent(
                    tab = selectedTab,
                    state = state,
                    vm = vm,
                    port = port,
                    hasMicPermission = hasMicPermission,
                    requestMicPermission = requestMicPermission,
                    currentTarget = currentTarget,
                    onPickTarget = { showTargetPicker = true },
                    onShowMicTest = { showMicTest = true },
                )
            }
            BackseatAdaptiveLayout(
                modifier = Modifier.fillMaxSize(),
                contentPadding = padding,
                compactBottomBar = {
                    CompactTabBar(
                        tab = tab,
                        pending = state.pendingApprovals,
                        onSelect = { next -> selectTab(next) },
                    )
                },
                sideTabBar = {
                    SideTabBar(
                        tab = tab,
                        pending = state.pendingApprovals,
                        onSelect = { next -> selectTab(next) },
                    )
                },
                singlePane = {
                    SavedPane(paneStateHolder, tabPaneStateKey(tab)) {
                        tabContent(tab)
                    }
                },
                talkPane = {
                    SavedPane(paneStateHolder, TALK_PANE_STATE_KEY) {
                        TalkTab(
                            state = state,
                            vm = vm,
                            hasMicPermission = hasMicPermission,
                            requestMicPermission = requestMicPermission,
                        )
                    }
                },
                secondaryTabBar = {
                    SecondaryTabBar(
                        selected = rightTab.asSecondaryTab(),
                        pending = state.pendingApprovals,
                        onSelect = { next -> selectSecondaryTab(next) },
                    )
                },
                secondaryPane = {
                    val activeRightTab = rightTab.asSecondaryTab()
                    SavedPane(paneStateHolder, tabPaneStateKey(activeRightTab)) {
                        tabContent(activeRightTab)
                    }
                },
            )
        }
    }
}

/** 用 [SaveableStateHolder] 包住一个 tab 面板，切走再切回时恢复其内部 rememberSaveable 状态。 */
@Composable
private fun SavedPane(
    holder: SaveableStateHolder,
    key: String,
    content: @Composable () -> Unit,
) {
    holder.SaveableStateProvider(key = key) {
        content()
    }
}

@Composable
private fun MainTabContent(
    tab: MainTab,
    state: AppUiState,
    vm: BackseatViewModel,
    port: Int,
    hasMicPermission: Boolean,
    requestMicPermission: () -> Unit,
    currentTarget: String,
    onPickTarget: () -> Unit,
    onShowMicTest: () -> Unit,
) {
    when (tab) {
        MainTab.TALK -> TalkTab(state, vm, hasMicPermission, requestMicPermission)
        MainTab.TRACKPAD -> TrackpadScreen(
            api = vm.api,
            host = state.host,
            port = port,
            token = state.token,
            modifier = Modifier.fillMaxSize(),
        )
        MainTab.APPROVALS -> ApprovalsTab(state, vm)
        MainTab.INBOX -> InboxPanel(
            api = vm.api,
            host = state.host,
            port = port,
            token = state.token,
            connected = state.connected,
            modifier = Modifier.fillMaxSize(),
        )
        MainTab.SETTINGS -> SettingsTab(state, vm, currentTarget, onPickTarget, onShowMicTest)
    }
}

private fun tabLabel(tab: MainTab, pending: Int): String =
    if (tab == MainTab.APPROVALS && pending > 0) "${tab.label}($pending)" else tab.label

/** 三种 tab 栏共用的按钮样式：选中用 tonal 填充，未选中用文字按钮。 */
@Composable
private fun TabBarButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(horizontal = 4.dp),
) {
    if (selected) {
        FilledTonalButton(
            onClick = onClick,
            modifier = modifier,
            contentPadding = contentPadding,
        ) { Text(label, maxLines = 1) }
    } else {
        TextButton(
            onClick = onClick,
            modifier = modifier,
            contentPadding = contentPadding,
        ) { Text(label, maxLines = 1) }
    }
}

@Composable
private fun CompactTabBar(tab: MainTab, pending: Int, onSelect: (MainTab) -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 3.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            MainTab.values().forEach { item ->
                TabBarButton(
                    label = tabLabel(item, pending),
                    selected = item == tab,
                    onClick = { onSelect(item) },
                    modifier = Modifier.weight(1f).height(46.dp),
                    contentPadding = PaddingValues(horizontal = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun SideTabBar(tab: MainTab, pending: Int, onSelect: (MainTab) -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
    ) {
        Column(
            modifier = Modifier
                .width(112.dp)
                .fillMaxHeight()
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MainTab.values().forEach { item ->
                TabBarButton(
                    label = tabLabel(item, pending),
                    selected = item == tab,
                    onClick = { onSelect(item) },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp),
                )
            }
        }
    }
}

/**
 * EXPANDED 双栏右栏的次级 tab 栏（触控板 / 审批 / 收件箱 / 设置，不含语音）。
 * 竖屏旋回 720–999dp 时，右侧所选 tab 直接变成单栏 tab 的当前选择。
 */
@Composable
private fun SecondaryTabBar(selected: MainTab, pending: Int, onSelect: (MainTab) -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            secondaryTabs.forEach { item ->
                TabBarButton(
                    label = tabLabel(item, pending),
                    selected = item == selected,
                    onClick = { onSelect(item) },
                    modifier = Modifier.weight(1f).height(46.dp),
                    contentPadding = PaddingValues(horizontal = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun TalkTab(
    state: AppUiState,
    vm: BackseatViewModel,
    hasMicPermission: Boolean,
    requestMicPermission: () -> Unit,
) {
    val phraseStore = rememberPhraseStore()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .imePadding()
            .padding(horizontal = 20.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 560.dp).fillMaxWidth()) {
            ConnectionCard(state)
            Spacer(Modifier.height(16.dp))

            val gesture = rememberTalkGestureState()
            val talkModifier = if (hasMicPermission) {
                Modifier.talkGesture(
                    state = gesture,
                    onStart = vm::startTalk,
                    onEnd = { cancelled ->
                        if (cancelled) vm.cancelTalk() else vm.stopTalk()
                    },
                )
            } else {
                Modifier.clickable { requestMicPermission() }
            }
            val backseatColors = MaterialTheme.backseatColors
            val talkBackground = when {
                gesture.cancelArmed -> backseatColors.dangerBg
                state.recording -> backseatColors.warn
                else -> MaterialTheme.colorScheme.primaryContainer
            }
            val talkTextColor = when {
                gesture.cancelArmed -> backseatColors.dangerText
                state.recording -> backseatColors.warnText
                else -> MaterialTheme.colorScheme.onPrimaryContainer
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .clip(RoundedCornerShape(32.dp))
                    .background(talkBackground)
                    .then(talkModifier),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        if (gesture.cancelArmed) "松开取消"
                        else if (state.recording) "松开结束"
                        else "按住说话",
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold,
                        color = talkTextColor,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (!hasMicPermission) "需要麦克风权限，点这里授权"
                        else if (gesture.cancelArmed) "已上滑，松手取消这一轮"
                        else if (state.recording) "正在把手机声音传给 Mac…"
                        else "手机当无线麦克风 · 上滑取消",
                        style = MaterialTheme.typography.bodyMedium,
                        color = talkTextColor.copy(alpha = 0.75f),
                        textAlign = TextAlign.Center,
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            if (state.status.isNotBlank()) {
                Text(
                    state.status,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                )
            }
            state.lastText?.let { text ->
                Spacer(Modifier.height(8.dp))
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Text(
                        text,
                        modifier = Modifier.padding(14.dp),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
            state.error?.let { error ->
                Spacer(Modifier.height(8.dp))
                Text(
                    error,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                )
            }

            Spacer(Modifier.height(18.dp))
            KeysSection(
                onKey = vm::sendKey,
                onText = { text -> vm.sendPrompt(text) },
                enabled = state.connected,
                title = "按键",
            )

            Spacer(Modifier.height(12.dp))
            PhraseSection(
                store = phraseStore,
                onPhrase = vm::sendPhrase,
                enabled = state.connected,
            )

            Spacer(Modifier.height(12.dp))
            MacInputSyncPanel(
                api = vm.api,
                host = state.host,
                port = state.port.toIntOrNull() ?: 8787,
                token = state.token,
                enabled = state.connected,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(24.dp))
            Text(
                "配对、状态、按住说话、完整按键、快捷短语、Mac 输入框同步、触控板和审批均已接入；收件箱、麦克风测试在设置里。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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
    onPickTarget: () -> Unit,
    onShowMicTest: () -> Unit,
) {
    val appSettings = rememberAppSettings()
    val phraseStore = rememberPhraseStore()
    val phrases by phraseStore.phrases.collectAsStateWithLifecycle()
    var showPhraseEditor by rememberSaveable { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth()) {
            SettingsAppearanceSection(settings = appSettings)
            Spacer(Modifier.height(12.dp))

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("快捷短语", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (phrases.isEmpty()) "还没有快捷短语，添加后会在主屏显示"
                            else "${phrases.size} 条显示中 · 点一下就会发送到 Mac",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = { showPhraseEditor = true }) { Text("管理") }
                }
            }
            Spacer(Modifier.height(12.dp))

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text("目标 App", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "默认跟随 Mac 前台应用；也可以固定到一个 App，Backseat 会先把焦点切过去。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = onPickTarget,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (currentTarget.isBlank()) "跟随前台应用" else currentTarget)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))

            SettingsControlsSection(settings = appSettings)
            Spacer(Modifier.height(12.dp))

            ConnectionCard(state)
            Spacer(Modifier.height(12.dp))

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("离开电脑模式", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(
                                "把 Claude Code 审批推到手机；关闭交给 Mac。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = state.remote, onCheckedChange = vm::setRemote)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text("麦克风测试", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "检查手机输入电平、Mac 走的识别引擎和最近一轮耗时。注意：测试也会真的把结果输入 Mac。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = onShowMicTest,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("打开麦克风测试") }
                }
            }
            Spacer(Modifier.height(12.dp))

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text("连接", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text("${state.host}:${state.port}", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "局域网明文 HTTP；只在家里的 Wi-Fi 或可信 VPN 使用，不要把 8787/8788 暴露到公网。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = vm::disconnect,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("解除配对")
                    }
                }
            }
            Spacer(Modifier.height(12.dp))

            Text(
                "Backseat Android 0.1.0 原型 · 麦克风 16 kHz PCM · 触控板 WebSocket 8788（断线自动回退 HTTP）",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(24.dp))
        }
    }

    if (showPhraseEditor) {
        PhraseEditDialog(store = phraseStore, onDismiss = { showPhraseEditor = false })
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

@Composable
private fun ConnectionCard(state: AppUiState) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(
                            if (state.connected) MaterialTheme.backseatColors.ok
                            else MaterialTheme.backseatColors.text3,
                        ),
                )
                Spacer(Modifier.size(8.dp))
                Text(
                    if (state.connected) "已连接 Mac" else "连接断开",
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    "${state.host}:${state.port}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "Mac 前台 App：${state.frontApp.ifBlank { "（暂无）" }}",
                style = MaterialTheme.typography.bodyMedium,
            )
            if (state.pendingApprovals > 0) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "有 ${state.pendingApprovals} 个 Claude Code 审批等待处理",
                    color = MaterialTheme.backseatColors.warnText,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}
