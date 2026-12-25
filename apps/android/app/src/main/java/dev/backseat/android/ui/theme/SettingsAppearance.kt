package dev.backseat.android.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.backseat.android.audio.FeedbackCue
import dev.backseat.android.audio.KeySoundPlayer
import dev.backseat.android.data.AppSettings
import dev.backseat.android.data.AppSettingsState
import dev.backseat.android.data.MultiFingerAction
import dev.backseat.android.data.SendShortcut
import dev.backseat.android.data.SoundFeedbackMode
import dev.backseat.android.data.ThemeMode
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 设置页「外观」分组：iOS 风格分组卡片里的三段胶囊（跟随系统 / 浅色 / 深色）。
 * 选中项用珊瑚橙描边 + 淡珊瑚底，非选中项没有边框。
 */
@Composable
fun SettingsAppearanceSection(
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    IosSettingsSection(title = "外观", modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 6.dp)
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            ThemeMode.entries.forEach { mode ->
                AppearancePill(
                    label = mode.label,
                    glyph = mode.glyph,
                    selected = mode == themeMode,
                    onClick = { onThemeModeChange(mode) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** 绑定 [AppSettings] 的一行接法版本：自动收集 state，点选即持久化。 */
@Composable
fun SettingsAppearanceSection(
    settings: AppSettings,
    modifier: Modifier = Modifier,
) {
    val state by settings.state.collectAsStateWithLifecycle()
    SettingsAppearanceSection(
        themeMode = state.themeMode,
        onThemeModeChange = settings::setThemeMode,
        modifier = modifier,
    )
}

/**
 * 设置页「触控板」分组：按 iOS 的顺序先放鼠标灵敏度和三指/四指轻扫；
 * Android 额外的滚动灵敏度、触觉反馈放在同一卡片下方，用分隔线区分。
 * 所有改动立即通过回调写进 [AppSettings]。
 */
@Composable
fun SettingsControlsSection(
    state: AppSettingsState,
    onHapticEnabledChange: (Boolean) -> Unit,
    onSoundFeedbackModeChange: (SoundFeedbackMode) -> Unit = {},
    onMouseSensitivityChange: (Float) -> Unit,
    onScrollSensitivityChange: (Float) -> Unit,
    onThreeFingerActionChange: (MultiFingerAction) -> Unit,
    onFourFingerActionChange: (MultiFingerAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    IosSettingsSection(
        title = "触控板",
        footer = "三指切换桌面与调度中心，四指默认关闭；可改为前进/后退。",
        modifier = modifier,
    ) {
        SensitivityRow(
            title = "鼠标灵敏度",
            value = state.mouseSensitivity,
            range = AppSettings.MIN_MOUSE_SENSITIVITY..AppSettings.MAX_MOUSE_SENSITIVITY,
            steps = ((AppSettings.MAX_MOUSE_SENSITIVITY - AppSettings.MIN_MOUSE_SENSITIVITY) / 0.1f).roundToInt() - 1,
            onValueChange = onMouseSensitivityChange,
        )
        IosSettingsDivider()
        ActionSelector(
            title = "三指轻扫",
            value = state.threeFingerAction,
            onValueChange = onThreeFingerActionChange,
        )
        IosSettingsDivider()
        ActionSelector(
            title = "四指轻扫",
            value = state.fourFingerAction,
            onValueChange = onFourFingerActionChange,
        )
        IosSettingsDivider()
        SensitivityRow(
            title = "滚动灵敏度",
            value = state.scrollSensitivity,
            range = AppSettings.MIN_SCROLL_SENSITIVITY..AppSettings.MAX_SCROLL_SENSITIVITY,
            steps = ((AppSettings.MAX_SCROLL_SENSITIVITY - AppSettings.MIN_SCROLL_SENSITIVITY) / 0.1f).roundToInt() - 1,
            onValueChange = onScrollSensitivityChange,
        )
        IosSettingsDivider()
        IosSettingsSwitchRow(
            title = "触觉反馈",
            checked = state.hapticEnabled,
            onCheckedChange = onHapticEnabledChange,
        )
        IosSettingsDivider()
        val context = LocalContext.current
        SoundFeedbackSelector(
            value = state.soundFeedbackMode,
            onValueChange = { mode ->
                onSoundFeedbackModeChange(mode)
                val player = KeySoundPlayer.get(context)
                if (mode.isActive(player.hasVibrator)) {
                    player.preload()
                    player.play(FeedbackCue.KEY_TAP)
                }
            },
        )
    }
}

/** 绑定 [AppSettings] 的一行接法版本。 */
@Composable
fun SettingsControlsSection(
    settings: AppSettings,
    modifier: Modifier = Modifier,
) {
    val state by settings.state.collectAsStateWithLifecycle()
    SettingsControlsSection(
        state = state,
        onHapticEnabledChange = settings::setHapticEnabled,
        onSoundFeedbackModeChange = settings::setSoundFeedbackMode,
        onMouseSensitivityChange = settings::setMouseSensitivity,
        onScrollSensitivityChange = settings::setScrollSensitivity,
        onThreeFingerActionChange = settings::setThreeFingerAction,
        onFourFingerActionChange = settings::setFourFingerAction,
        modifier = modifier,
    )
}

private val ThemeMode.glyph: String
    get() = when (this) {
        ThemeMode.SYSTEM -> "◐"
        ThemeMode.LIGHT -> "☀"
        ThemeMode.DARK -> "☾"
    }

/** 外观胶囊选项：选中时淡珊瑚底 + 1.5dp 珊瑚描边 + SemiBold；未选中无边框。 */
@Composable
private fun AppearancePill(
    label: String,
    glyph: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.backseatColors
    val shape = RoundedCornerShape(percent = 50)
    val contentColor = if (selected) colors.accent else colors.text2
    Row(
        modifier = modifier
            .heightIn(min = 42.dp)
            .clip(shape)
            .background(if (selected) colors.accent.copy(alpha = 0.12f) else Color.Transparent)
            .then(
                if (selected) {
                    Modifier.border(width = 1.5.dp, color = colors.accent, shape = shape)
                } else {
                    Modifier
                },
            )
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 6.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = glyph,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = contentColor,
            maxLines = 1,
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = label,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** iOS 设置行式灵敏度滑杆：标题 + 右侧数值；下面细滑杆，左「慢」右「快」。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SensitivityRow(
    title: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChange: (Float) -> Unit,
) {
    val colors = MaterialTheme.backseatColors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                color = colors.text,
                fontSize = 17.sp,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = String.format(Locale.US, "%.1f×", value),
                color = colors.text2,
                fontSize = 17.sp,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("慢", color = colors.text3, fontSize = 11.sp)
            Slider(
                value = value.coerceIn(range.start, range.endInclusive),
                onValueChange = onValueChange,
                valueRange = range,
                steps = steps.coerceAtLeast(0),
                modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                colors = SliderDefaults.colors(
                    thumbColor = colors.accentFill,
                    activeTrackColor = colors.accentFill,
                    inactiveTrackColor = colors.key,
                    activeTickColor = Color.Transparent,
                    inactiveTickColor = Color.Transparent,
                ),
                thumb = {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(if (colors.isDark) Color.White else colors.accentFill),
                    )
                },
            )
            Text("快", color = colors.text3, fontSize = 11.sp)
        }
    }
}

/** iOS 设置行式下拉选择：左边标题，右边当前值 + 上下双箭头；点击整行弹出选择菜单。 */
@Composable
private fun ActionSelector(
    title: String,
    value: MultiFingerAction,
    onValueChange: (MultiFingerAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.backseatColors
    var expanded by remember { mutableStateOf(false) }
    var rowWidthPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val menuWidth = 280.dp
    val offsetX = with(density) { maxOf(0.dp, rowWidthPx.toDp() - menuWidth) }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .onSizeChanged { rowWidthPx = it.width },
    ) {
        IosSettingsRow(
            title = title,
            value = value.label,
            onClick = { expanded = true },
            chevron = IosRowChevron.Picker,
        )
        IosPickerMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            options = MultiFingerAction.entries.map { IosPickerOption(it.name, it.label) },
            selectedKey = value.name,
            onSelect = { key ->
                expanded = false
                MultiFingerAction.entries.firstOrNull { it.name == key }?.let(onValueChange)
            },
            menuWidth = menuWidth,
            offsetX = offsetX,
        )
    }
}


/** iOS 设置行式发送快捷键选择器：Enter / Shift+Enter / Ctrl+Enter / Alt+Enter / ⌘+Enter。 */
@Composable
fun SendShortcutSelector(
    value: SendShortcut,
    onValueChange: (SendShortcut) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    var rowWidthPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val menuWidth = 280.dp
    val offsetX = with(density) { maxOf(0.dp, rowWidthPx.toDp() - menuWidth) }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .onSizeChanged { rowWidthPx = it.width },
    ) {
        IosSettingsRow(
            title = "发送快捷键",
            value = value.label,
            onClick = { expanded = true },
            chevron = IosRowChevron.Picker,
        )
        IosPickerMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            options = SendShortcut.entries.map { IosPickerOption(it.name, it.label) },
            selectedKey = value.name,
            onSelect = { key ->
                expanded = false
                SendShortcut.entries.firstOrNull { it.name == key }?.let(onValueChange)
            },
            menuWidth = menuWidth,
            offsetX = offsetX,
        )
    }
}

/** iOS 设置行式按键提示音选择器：无马达时自动 / 始终开启 / 关闭。 */
@Composable
private fun SoundFeedbackSelector(
    value: SoundFeedbackMode,
    onValueChange: (SoundFeedbackMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    var rowWidthPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val menuWidth = 280.dp
    val offsetX = with(density) { maxOf(0.dp, rowWidthPx.toDp() - menuWidth) }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .onSizeChanged { rowWidthPx = it.width },
    ) {
        IosSettingsRow(
            title = "按键提示音",
            value = value.label,
            onClick = { expanded = true },
            chevron = IosRowChevron.Picker,
        )
        IosPickerMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            options = SoundFeedbackMode.entries.map { IosPickerOption(it.name, it.label) },
            selectedKey = value.name,
            onSelect = { key ->
                expanded = false
                SoundFeedbackMode.entries.firstOrNull { it.name == key }?.let(onValueChange)
            },
            menuWidth = menuWidth,
            offsetX = offsetX,
        )
    }
}
