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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.backseat.android.data.AppSettings
import dev.backseat.android.data.AppSettingsState
import dev.backseat.android.data.MultiFingerAction
import dev.backseat.android.data.ThemeMode
import java.util.Locale

/**
 * 设置页「外观」卡片：跟随系统 / 浅色 / 深色 三选一（iOS 的胶囊分段样式，选中用珊瑚橙描边 + 淡珊瑚底）。
 *
 * 自包含 Material3 + [BackseatColors]，可放进 [BackseatTheme] 的 Scaffold / 滚动 Column 里直接使用。
 * 不持有状态：当前值由 [themeMode] 传入，点选时回调 [onThemeModeChange]；通常直接接
 * `settings::setThemeMode`，外层用 `settings.state` 的 `themeMode` 重新组合即可立即换肤。
 *
 * ```kotlin
 * SettingsAppearanceSection(
 *     themeMode = settings.themeMode,
 *     onThemeModeChange = appSettings::setThemeMode,
 * )
 * ```
 *
 * 每个选项最小高度 48dp（T6.2 防误触要求），语义上是单选组（Role.RadioButton）。
 *
 * @param themeMode 当前外观模式。
 * @param onThemeModeChange 用户选择了新的外观模式。
 * @param modifier 外层 Modifier（例如设置卡片间距）。
 */
@Composable
fun SettingsAppearanceSection(
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text("外观", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                "跟随系统会随手机的深浅色自动切换；也可以固定为浅色或深色。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth().selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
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
}

/**
 * 绑定 [AppSettings] 的一行接法版本：自动收集 `state`，选中即调用 `setThemeMode` 持久化。
 * 设置页只需要：
 *
 * ```kotlin
 * SettingsAppearanceSection(settings = appSettings)
 * ```
 */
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
 * 设置页「触控与反馈」卡片：触觉反馈开关、鼠标灵敏度、滚动灵敏度、三指 / 四指轻扫动作。
 *
 * 不持有设置状态，所有值从 [state] 读、改动通过回调交给调用方持久化
 * （最省事的是 [SettingsControlsSection] 的 `settings: AppSettings` 重载）。
 * 灵敏度数值会在 [AppSettings] 里再次 clamp，UI 的 Slider 只负责 0.1 步进。
 *
 * 说明：三指 / 四指动作与灵敏度目前只存进 [AppSettings]（触控板读取后生效）；
 * 本卡片只负责编辑与展示，不发任何网络请求。
 *
 * ```kotlin
 * SettingsControlsSection(
 *     state = settings,
 *     onHapticEnabledChange = appSettings::setHapticEnabled,
 *     onMouseSensitivityChange = appSettings::setMouseSensitivity,
 *     onScrollSensitivityChange = appSettings::setScrollSensitivity,
 *     onThreeFingerActionChange = appSettings::setThreeFingerAction,
 *     onFourFingerActionChange = appSettings::setFourFingerAction,
 * )
 * ```
 */
@Composable
fun SettingsControlsSection(
    state: AppSettingsState,
    onHapticEnabledChange: (Boolean) -> Unit,
    onMouseSensitivityChange: (Float) -> Unit,
    onScrollSensitivityChange: (Float) -> Unit,
    onThreeFingerActionChange: (MultiFingerAction) -> Unit,
    onFourFingerActionChange: (MultiFingerAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.backseatColors
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text("触控与反馈", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                "触觉反馈、鼠标与滚动灵敏度，以及三指 / 四指轻扫动作。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))

            // 触觉反馈：整行可点（48dp 高），Switch 只负责显示。
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .toggleable(
                        value = state.hapticEnabled,
                        role = Role.Switch,
                        onValueChange = onHapticEnabledChange,
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "触觉反馈",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        "按钮、手势与状态反馈时轻微震动。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(
                    checked = state.hapticEnabled,
                    onCheckedChange = null,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = colors.accentFill,
                        checkedBorderColor = colors.accentFill,
                        uncheckedThumbColor = Color.White,
                        uncheckedTrackColor = colors.key,
                        uncheckedBorderColor = Color.Transparent,
                    ),
                )
            }

            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = colors.line)
            Spacer(Modifier.height(14.dp))

            SensitivitySlider(
                title = "鼠标灵敏度",
                description = "手指移动 1 像素时，Mac 指针移动的距离。",
                value = state.mouseSensitivity,
                range = AppSettings.MIN_MOUSE_SENSITIVITY..AppSettings.MAX_MOUSE_SENSITIVITY,
                steps = 19,
                onValueChange = onMouseSensitivityChange,
            )
            Spacer(Modifier.height(16.dp))
            SensitivitySlider(
                title = "滚动灵敏度",
                description = "双指滚动时，手指位移换算成滚动距离的倍数。",
                value = state.scrollSensitivity,
                range = AppSettings.MIN_SCROLL_SENSITIVITY..AppSettings.MAX_SCROLL_SENSITIVITY,
                steps = 24,
                onValueChange = onScrollSensitivityChange,
            )

            Spacer(Modifier.height(16.dp))
            HorizontalDivider(color = colors.line)
            Spacer(Modifier.height(14.dp))

            ActionSelector(
                title = "三指轻扫",
                value = state.threeFingerAction,
                onValueChange = onThreeFingerActionChange,
            )
            Spacer(Modifier.height(12.dp))
            ActionSelector(
                title = "四指轻扫",
                value = state.fourFingerAction,
                onValueChange = onFourFingerActionChange,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                "默认和 MacBook 一样：三指左右切换桌面和全屏应用，上扫打开调度中心，下扫显示当前应用的窗口；" +
                    "四指默认不使用。也可以改成「前进 / 后退」（左右轻扫）。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * 绑定 [AppSettings] 的一行接法版本：自动收集 `state`，所有改动立即写进 SharedPreferences。
 * 设置页只需要：
 *
 * ```kotlin
 * SettingsControlsSection(settings = appSettings)
 * ```
 */
@Composable
fun SettingsControlsSection(
    settings: AppSettings,
    modifier: Modifier = Modifier,
) {
    val state by settings.state.collectAsStateWithLifecycle()
    SettingsControlsSection(
        state = state,
        onHapticEnabledChange = settings::setHapticEnabled,
        onMouseSensitivityChange = settings::setMouseSensitivity,
        onScrollSensitivityChange = settings::setScrollSensitivity,
        onThreeFingerActionChange = settings::setThreeFingerAction,
        onFourFingerActionChange = settings::setFourFingerAction,
        modifier = modifier,
    )
}

/** 外观模式的小图标（字体里常见的几何 / 天体符号，避免为了 3 个图标引入 material-icons-extended）。 */
private val ThemeMode.glyph: String
    get() = when (this) {
        ThemeMode.SYSTEM -> "◐"
        ThemeMode.LIGHT -> "☀"
        ThemeMode.DARK -> "☾"
    }

/** 外观胶囊选项：选中时淡珊瑚底 + 1.5dp 珊瑚描边 + SemiBold，对齐 iOS 设置页的外观分段。 */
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
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(if (selected) colors.accent.copy(alpha = 0.12f) else Color.Transparent)
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) colors.accent else colors.line,
                shape = shape,
            )
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 6.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = glyph,
            fontSize = 13.sp,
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

/** 灵敏度滑块：标题 + 说明 + 当前倍数（如 1.5×）+ 0.1 步进的 Slider。 */
@Composable
private fun SensitivitySlider(
    title: String,
    description: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChange: (Float) -> Unit,
) {
    val colors = MaterialTheme.backseatColors
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = String.format(Locale.US, "%.1f×", value),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.accent,
            )
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            steps = steps,
            modifier = Modifier.fillMaxWidth(),
            colors = SliderDefaults.colors(
                thumbColor = colors.accentFill,
                activeTrackColor = colors.accentFill,
                inactiveTrackColor = colors.key,
                // 离散档位不画刻度点，外观更接近 iOS 的连续滑杆。
                activeTickColor = Color.Transparent,
                inactiveTickColor = Color.Transparent,
            ),
        )
    }
}

/** 三指 / 四指轻扫动作下拉选择：48dp 高的 iOS 风格填充按钮 + Material3 [DropdownMenu]。 */
@Composable
private fun ActionSelector(
    title: String,
    value: MultiFingerAction,
    onValueChange: (MultiFingerAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.backseatColors
    var expanded by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)

    Column(modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.height(6.dp))
        Box {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(shape)
                    .background(colors.key)
                    .border(1.dp, colors.raisedLine, shape)
                    .clickable { expanded = true }
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = value.label,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(8.dp))
                Text("▾", fontSize = 12.sp, color = colors.text2)
            }
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
            ) {
                MultiFingerAction.entries.forEach { action ->
                    val selected = action == value
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = action.label,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (selected) colors.accent else Color.Unspecified,
                            )
                        },
                        onClick = {
                            expanded = false
                            onValueChange(action)
                        },
                        trailingIcon = if (selected) {
                            { Text("✓", color = colors.accent, fontWeight = FontWeight.Bold) }
                        } else {
                            null
                        },
                    )
                }
            }
        }
    }
}
