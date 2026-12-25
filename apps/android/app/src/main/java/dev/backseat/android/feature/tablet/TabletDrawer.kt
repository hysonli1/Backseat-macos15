package dev.backseat.android.feature.tablet

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.backseat.android.AppUiState
import dev.backseat.android.BackseatViewModel
import dev.backseat.android.BuildConfig
import dev.backseat.android.data.AppSettings
import dev.backseat.android.data.TabletPaneOrder
import dev.backseat.android.data.TabletTalkBarPlacement
import dev.backseat.android.data.VoiceModePaneOrder
import dev.backseat.android.data.rememberAppSettings
import dev.backseat.android.feature.approvals.ApprovalsSection
import dev.backseat.android.feature.home.BackChevronGlyph
import dev.backseat.android.feature.inbox.InboxPanel
import dev.backseat.android.feature.keys.MacInputSyncPanel
import dev.backseat.android.feature.keys.PhraseSettingsContent
import dev.backseat.android.feature.keys.rememberPhraseStore
import dev.backseat.android.feature.mictest.MicTestScreen
import dev.backseat.android.feature.target.TargetPickerMenu
import dev.backseat.android.feature.voicemode.XGlyph
import dev.backseat.android.ui.theme.IosSettingsDivider
import dev.backseat.android.ui.theme.IosSettingsRow
import dev.backseat.android.ui.theme.IosSettingsSection
import dev.backseat.android.ui.theme.IosSettingsSwitchRow
import dev.backseat.android.ui.theme.SendShortcutSelector
import dev.backseat.android.ui.theme.SettingsAppearanceSection
import dev.backseat.android.ui.theme.SettingsControlsSection
import dev.backseat.android.ui.theme.backseatColors

/** 平板右侧抽屉浮窗支持的目标视图。 */
internal enum class TabletDrawerDestination(val title: String) {
    SETTINGS("设置"),
    APPROVALS("待审批"),
    INBOX("灵感收件箱"),
    MAC_INPUT("Mac 输入框"),
    MIC_TEST("麦克风测试"),
    PHRASES("快捷短语"),
}

/**
 * 平板右侧圆角抽屉浮窗容器：
 * - 带轻遮罩（点外部空白收起），右侧滑入/滑出动画；
 * - 宽度自适应：`SETTINGS` 最宽 `680dp`（两列一屏全览），其余最宽 `480dp`；
 * - 子页（从设置进入的麦克风测试 / 快捷短语）显示 `‹ 设置` 返回胶囊，系统返回键先回设置。
 */
@Composable
internal fun TabletDrawerHost(
    destination: TabletDrawerDestination?,
    fromSettings: Boolean,
    state: AppUiState,
    vm: BackseatViewModel,
    port: Int,
    hasMicPermission: Boolean,
    requestMicPermission: () -> Unit,
    currentTarget: String,
    onTargetChanged: (String) -> Unit,
    onOpenSubpageFromSettings: (TabletDrawerDestination) -> Unit,
    onBackToSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val visible = destination != null
    val isChildOfSettings = fromSettings &&
        (destination == TabletDrawerDestination.MIC_TEST || destination == TabletDrawerDestination.PHRASES)

    BackHandler(enabled = visible) {
        if (isChildOfSettings) onBackToSettings() else onDismiss()
    }

    val colors = MaterialTheme.backseatColors

    // 保留最近一次打开的目标，退出滑出动画期间不闪空内容。
    var lastDestination by remember { mutableStateOf(TabletDrawerDestination.SETTINGS) }
    if (destination != null) {
        lastDestination = destination
    }
    val active = destination ?: lastDestination

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val screenMaxWidth = maxWidth
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(160)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.28f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss,
                    ),
            )
        }

        AnimatedVisibility(
            visible = visible,
            enter = slideInHorizontally(tween(220)) { it / 2 } + fadeIn(tween(180)),
            exit = slideOutHorizontally(tween(180)) { it / 2 } + fadeOut(tween(140)),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .padding(12.dp),
        ) {
            val desiredMax = if (active == TabletDrawerDestination.SETTINGS) 680.dp else 480.dp
            val drawerWidth = minOf(desiredMax, (screenMaxWidth - 24.dp).coerceAtLeast(280.dp))
            val shape = RoundedCornerShape(22.dp)
            Surface(
                modifier = Modifier
                    .width(drawerWidth)
                    .fillMaxHeight()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
                shape = shape,
                color = colors.bg,
                contentColor = colors.text,
                shadowElevation = 18.dp,
                border = BorderStroke(1.dp, colors.line.copy(alpha = 0.7f)),
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    TabletDrawerHeader(
                        destination = active,
                        state = state,
                        showBackToSettings = isChildOfSettings,
                        onSetRemote = vm::setRemote,
                        onBack = onBackToSettings,
                        onClose = onDismiss,
                    )

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    ) {
                        when (active) {
                            TabletDrawerDestination.SETTINGS -> TabletSettingsBody(
                                state = state,
                                vm = vm,
                                currentTarget = currentTarget,
                                onTargetChanged = onTargetChanged,
                                onOpenPhrases = { onOpenSubpageFromSettings(TabletDrawerDestination.PHRASES) },
                                onOpenMicTest = { onOpenSubpageFromSettings(TabletDrawerDestination.MIC_TEST) },
                            )

                            TabletDrawerDestination.APPROVALS -> Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                            ) {
                                Text(
                                    text = "离开电脑模式开启时，Claude Code 的审批会推送到这里；关闭则回到 Mac 对话框处理。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.text2,
                                )
                                Spacer(Modifier.height(12.dp))
                                ApprovalsSection(
                                    approvals = state.pending,
                                    onDecision = vm::decideApproval,
                                    errorMessage = state.error,
                                    showHeader = false,
                                )
                                Spacer(Modifier.height(16.dp))
                            }

                            TabletDrawerDestination.INBOX -> InboxPanel(
                                api = vm.api,
                                host = state.host,
                                port = port,
                                token = state.token,
                                connected = state.connected,
                                modifier = Modifier.fillMaxSize(),
                                showTitle = false,
                            )

                            TabletDrawerDestination.MAC_INPUT -> Column(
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
                                Spacer(Modifier.height(18.dp))
                                Text(
                                    text = "点击左侧遮罩空白区域或按系统返回键关闭抽屉。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.text3,
                                    modifier = Modifier.align(Alignment.CenterHorizontally),
                                )
                                Spacer(Modifier.height(12.dp))
                            }

                            TabletDrawerDestination.MIC_TEST -> MicTestScreen(
                                api = vm.api,
                                host = state.host,
                                port = port,
                                token = state.token,
                                hasPermission = hasMicPermission,
                                onRequestPermission = requestMicPermission,
                                showTitle = false,
                                modifier = Modifier.fillMaxSize(),
                            )

                            TabletDrawerDestination.PHRASES -> PhraseSettingsContent(
                                store = rememberPhraseStore(),
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TabletDrawerHeader(
    destination: TabletDrawerDestination,
    state: AppUiState,
    showBackToSettings: Boolean,
    onSetRemote: (Boolean) -> Unit,
    onBack: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = MaterialTheme.backseatColors
    val title = if (destination == TabletDrawerDestination.APPROVALS && state.pending.isNotEmpty()) {
        "待审批 (${state.pending.size})"
    } else {
        destination.title
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 14.dp, top = 14.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (showBackToSettings) {
            Surface(
                onClick = onBack,
                shape = CircleShape,
                color = colors.card,
                contentColor = colors.textSoft,
                border = BorderStroke(1.dp, colors.line),
                modifier = Modifier.height(32.dp),
            ) {
                Row(
                    modifier = Modifier.padding(start = 8.dp, end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    BackChevronGlyph(Modifier.size(14.dp), colors.textSoft)
                    Text("设置", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        Text(
            text = title,
            fontSize = 19.sp,
            fontWeight = FontWeight.Bold,
            color = colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (destination == TabletDrawerDestination.SETTINGS) {
            Text(
                text = "改动立即生效",
                fontSize = 12.sp,
                color = colors.text3,
            )
        }
        if (destination == TabletDrawerDestination.APPROVALS) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = if (state.remote) "遥控中" else "离开电脑",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (state.remote) colors.okText else colors.text2,
                )
                Switch(
                    checked = state.remote,
                    onCheckedChange = onSetRemote,
                    colors = SwitchDefaults.colors(
                        checkedTrackColor = colors.ok,
                        checkedThumbColor = Color.White,
                    ),
                )
            }
        }
        Surface(
            onClick = onClose,
            shape = CircleShape,
            color = colors.raised,
            contentColor = colors.textSoft,
            border = BorderStroke(1.dp, colors.line),
            modifier = Modifier
                .size(32.dp)
                .semantics {
                    contentDescription = "关闭"
                    role = Role.Button
                },
        ) {
            Box(contentAlignment = Alignment.Center) {
                XGlyph(color = colors.textSoft, modifier = Modifier.size(13.dp))
            }
        }
    }
}

/**
 * 平板设置主体：宽 ≥ 560dp 自动排成两列分组卡片（一屏看全），窄窗退回单列。
 * 底部「解除配对」带二次确认弹窗，避免误触断开。
 */
@Composable
internal fun TabletSettingsBody(
    state: AppUiState,
    vm: BackseatViewModel,
    currentTarget: String,
    onTargetChanged: (String) -> Unit,
    onOpenPhrases: () -> Unit,
    onOpenMicTest: () -> Unit,
) {
    val appSettings = rememberAppSettings()
    val appSettingsState by appSettings.state.collectAsStateWithLifecycle()
    val phraseStore = rememberPhraseStore()
    val phrases by phraseStore.phrases.collectAsStateWithLifecycle()
    var confirmDisconnect by remember { mutableStateOf(false) }
    val colors = MaterialTheme.backseatColors

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val twoColumn = maxWidth >= 560.dp

        val leftSections: @Composable () -> Unit = {
            SettingsAppearanceSection(settings = appSettings)
            SettingsTabletLayoutSection(
                order = appSettingsState.tabletPaneOrder,
                onOrderChange = appSettings::setTabletPaneOrder,
                talkPlacement = appSettingsState.tabletTalkBarPlacement,
                onTalkPlacementChange = appSettings::setTabletTalkBarPlacement,
                voiceModeOrder = appSettingsState.voiceModePaneOrder,
                onVoiceModeOrderChange = appSettings::setVoiceModePaneOrder,
            )
            IosSettingsSection(title = "快捷操作") {
                SendShortcutSelector(
                    value = appSettingsState.sendShortcut,
                    onValueChange = appSettings::setSendShortcut,
                )
                IosSettingsDivider()
                IosSettingsRow(
                    title = "快捷短语",
                    value = "${phrases.count { it.enabled && it.text.isNotBlank() }} 条显示中",
                    onClick = onOpenPhrases,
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
        }

        val rightSections: @Composable () -> Unit = {
            SettingsControlsSection(settings = appSettings)
            IosSettingsSection(title = "连接与工具") {
                IosSettingsRow(
                    title = "状态",
                    value = if (state.connected) {
                        val addr = state.host.ifBlank { "—" } +
                            state.port.takeIf { it.isNotBlank() }?.let { ":$it" }.orEmpty()
                        "已连接 · $addr"
                    } else {
                        "未连接"
                    },
                    valueColor = if (state.connected) colors.okText else colors.dangerText,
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
                IosSettingsDivider()
                IosSettingsSwitchRow(
                    title = "离开电脑模式",
                    checked = state.remote,
                    onCheckedChange = vm::setRemote,
                )
                IosSettingsDivider()
                IosSettingsRow(
                    title = "麦克风测试",
                    onClick = onOpenMicTest,
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            if (twoColumn) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(modifier = Modifier.weight(1f)) { leftSections() }
                    Column(modifier = Modifier.weight(1f)) { rightSections() }
                }
            } else {
                leftSections()
                rightSections()
            }

            Spacer(Modifier.height(16.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = colors.card,
                contentColor = colors.text,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 50.dp)
                        .clickable(role = Role.Button, onClick = { confirmDisconnect = true })
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "解除配对",
                        color = colors.dangerText,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = "局域网明文 HTTP · Backseat ${BuildConfig.VERSION_NAME}",
                        color = colors.text3,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.height(20.dp))
        }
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

/** 平板横屏双栏布局设置：左右分栏 + 录音键位置，与中缝双微柄实时同步并自动持久化。 */
@Composable
internal fun SettingsTabletLayoutSection(
    order: TabletPaneOrder,
    onOrderChange: (TabletPaneOrder) -> Unit,
    talkPlacement: TabletTalkBarPlacement,
    onTalkPlacementChange: (TabletTalkBarPlacement) -> Unit,
    voiceModeOrder: VoiceModePaneOrder,
    onVoiceModeOrderChange: (VoiceModePaneOrder) -> Unit,
    modifier: Modifier = Modifier,
) {
    IosSettingsSection(
        title = "平板布局",
        footer = "与横屏中缝微柄实时同步并自动记住。",
        modifier = modifier,
    ) {
        TabletSegmentedRow(
            label = "左右分栏",
            options = TabletPaneOrder.entries,
            selected = order,
            optionLabel = { it.label },
            onSelect = onOrderChange,
        )
        IosSettingsDivider()
        TabletSegmentedRow(
            label = "录音键",
            options = TabletTalkBarPlacement.entries,
            selected = talkPlacement,
            optionLabel = { it.label },
            onSelect = onTalkPlacementChange,
        )
        IosSettingsDivider()
        TabletSegmentedRow(
            label = "语音模式",
            options = VoiceModePaneOrder.entries,
            selected = voiceModeOrder,
            optionLabel = { it.label },
            onSelect = onVoiceModeOrderChange,
        )
    }
}

@Composable
private fun <T> TabletSegmentedRow(
    label: String,
    options: List<T>,
    selected: T,
    optionLabel: (T) -> String,
    onSelect: (T) -> Unit,
) {
    val colors = MaterialTheme.backseatColors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
            .selectableGroup(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = label,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = colors.textSoft,
            maxLines = 1,
            modifier = Modifier.width(62.dp),
        )
        options.forEach { item ->
            val isSelected = item == selected
            val shape = RoundedCornerShape(percent = 50)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 38.dp)
                    .clip(shape)
                    .background(if (isSelected) colors.accent.copy(alpha = 0.12f) else Color.Transparent)
                    .then(
                        if (isSelected) {
                            Modifier.border(1.5.dp, colors.accent, shape)
                        } else {
                            Modifier
                        },
                    )
                    .selectable(
                        selected = isSelected,
                        role = Role.RadioButton,
                        onClick = { onSelect(item) },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = optionLabel(item),
                    fontSize = 13.5.sp,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isSelected) colors.accent else colors.text2,
                    maxLines = 1,
                )
            }
        }
    }
}

/** 解除配对二次确认对话框（平板与手机设置页共用）。 */
@Composable
internal fun DisconnectConfirmDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.backseatColors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.card,
        title = { Text("解除与 Mac 的配对？", fontWeight = FontWeight.Bold) },
        text = { Text("解除后将清空本地配对信息，需要重新输入 4 位配对码连接。") },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors = ButtonDefaults.textButtonColors(contentColor = colors.dangerText),
            ) {
                Text("解除配对", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}
