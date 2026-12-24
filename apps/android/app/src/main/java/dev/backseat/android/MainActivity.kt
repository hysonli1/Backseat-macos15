package dev.backseat.android

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.platform.LocalContext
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
import dev.backseat.android.feature.inbox.InboxPanel
import dev.backseat.android.feature.keys.KeysSection
import dev.backseat.android.feature.keys.MacInputSyncPanel
import dev.backseat.android.feature.keys.PhraseSection
import dev.backseat.android.feature.keys.rememberPhraseStore
import dev.backseat.android.feature.mictest.MicTestScreen
import dev.backseat.android.feature.notifications.BackseatNotifications
import dev.backseat.android.feature.target.TargetPickerDialog
import dev.backseat.android.feature.talk.rememberTalkGestureState
import dev.backseat.android.feature.talk.talkGesture
import dev.backseat.android.feature.trackpad.TrackpadScreen
import dev.backseat.android.ui.theme.BackseatTheme
import dev.backseat.android.ui.theme.SettingsAppearanceSection
import dev.backseat.android.ui.theme.SettingsControlsSection
import dev.backseat.android.ui.theme.backseatColors
import kotlinx.coroutines.flow.collect

class MainActivity : ComponentActivity() {
    private val viewModel: BackseatViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val appSettings = rememberAppSettings()
            val appearance by appSettings.state.collectAsStateWithLifecycle()
            BackseatTheme(themeMode = appearance.themeMode) {
                BackseatApp(viewModel)
            }
        }
    }
}

private enum class MainTab(val label: String) {
    TALK("语音"),
    TRACKPAD("触控板"),
    APPROVALS("审批"),
    INBOX("收件箱"),
    SETTINGS("设置"),
}

@Composable
private fun BackseatApp(vm: BackseatViewModel) {
    val state by vm.ui.collectAsStateWithLifecycle()
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        if (state.screen == AppScreen.PAIR) {
            PairScreen(state, vm)
        } else {
            MainScreen(state, vm)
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
private fun MainScreen(state: AppUiState, vm: BackseatViewModel) {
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
    var tab by rememberSaveable { mutableStateOf(MainTab.TALK) }
    var showTargetPicker by remember { mutableStateOf(false) }
    var showMicTest by remember { mutableStateOf(false) }
    var currentTarget by remember { mutableStateOf(appSettings.snapshot().targetAppBundle) }
    val port = state.port.toIntOrNull() ?: 8787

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
                onRequestPermission = {
                    permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                },
                modifier = Modifier.padding(padding).fillMaxSize(),
            )
        }
        return
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Backseat", fontWeight = FontWeight.Bold) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                actions = {
                    TextButton(onClick = vm::disconnect) { Text("退出") }
                },
            )
        },
    ) { padding ->
        BoxWithConstraints(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
        ) {
            val wide = maxWidth >= 720.dp
            if (wide) {
                Row(Modifier.fillMaxSize()) {
                    SideTabBar(tab, state.pendingApprovals) { tab = it }
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        MainTabContent(
                            tab = tab,
                            state = state,
                            vm = vm,
                            port = port,
                            hasMicPermission = hasMicPermission,
                            requestMicPermission = {
                                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            },
                            currentTarget = currentTarget,
                            onPickTarget = { showTargetPicker = true },
                            onShowMicTest = { showMicTest = true },
                        )
                    }
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        MainTabContent(
                            tab = tab,
                            state = state,
                            vm = vm,
                            port = port,
                            hasMicPermission = hasMicPermission,
                            requestMicPermission = {
                                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            },
                            currentTarget = currentTarget,
                            onPickTarget = { showTargetPicker = true },
                            onShowMicTest = { showMicTest = true },
                        )
                    }
                    CompactTabBar(tab, state.pendingApprovals) { tab = it }
                }
            }
        }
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

@Composable
private fun tabLabel(tab: MainTab, pending: Int): String =
    if (tab == MainTab.APPROVALS && pending > 0) "${tab.label}($pending)" else tab.label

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
                if (item == tab) {
                    FilledTonalButton(
                        onClick = { onSelect(item) },
                        modifier = Modifier.weight(1f).height(46.dp),
                        contentPadding = PaddingValues(horizontal = 2.dp),
                    ) { Text(tabLabel(item, pending), maxLines = 1) }
                } else {
                    TextButton(
                        onClick = { onSelect(item) },
                        modifier = Modifier.weight(1f).height(46.dp),
                        contentPadding = PaddingValues(horizontal = 2.dp),
                    ) { Text(tabLabel(item, pending), maxLines = 1) }
                }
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
                if (item == tab) {
                    FilledTonalButton(
                        onClick = { onSelect(item) },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp),
                    ) { Text(tabLabel(item, pending), maxLines = 1) }
                } else {
                    TextButton(
                        onClick = { onSelect(item) },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp),
                    ) { Text(tabLabel(item, pending), maxLines = 1) }
                }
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
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth()) {
            ConnectionCard(state)
            Spacer(Modifier.height(16.dp))
            SettingsAppearanceSection(settings = appSettings)
            Spacer(Modifier.height(12.dp))
            SettingsControlsSection(settings = appSettings)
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
                "Backseat Android 0.1.0 原型 · 麦克风 16 kHz PCM · 触控板第一版走 HTTP，按住拖拽/缩放待 WebSocket。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(24.dp))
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
