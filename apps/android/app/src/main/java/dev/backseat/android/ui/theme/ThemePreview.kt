package dev.backseat.android.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.backseat.android.data.AppSettingsState
import dev.backseat.android.data.MultiFingerAction
import dev.backseat.android.data.ThemeMode

/**
 * Android Studio 设计预览：浅色 / 深色下的设置卡片。
 * 仅用于对照 iOS `P` 色板检查观感，不参与运行时逻辑。
 */
@Preview(name = "设置卡片 · 浅色", showBackground = true, widthDp = 390, heightDp = 900)
@Composable
private fun SettingsSectionsLightPreview() {
    SettingsSectionsPreviewContent(dark = false)
}

@Preview(name = "设置卡片 · 深色", showBackground = true, widthDp = 390, heightDp = 900)
@Composable
private fun SettingsSectionsDarkPreview() {
    SettingsSectionsPreviewContent(dark = true)
}

@Composable
private fun SettingsSectionsPreviewContent(dark: Boolean) {
    val state = AppSettingsState(
        hapticEnabled = true,
        threeFingerAction = MultiFingerAction.SPACES,
        fourFingerAction = MultiFingerAction.OFF,
    )
    BackseatTheme(isDark = dark) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(20.dp),
        ) {
            SettingsAppearanceSection(
                themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT,
                onThemeModeChange = {},
            )
            Spacer(Modifier.height(12.dp))
            SettingsControlsSection(
                state = state,
                onHapticEnabledChange = {},
                onMouseSensitivityChange = {},
                onScrollSensitivityChange = {},
                onThreeFingerActionChange = {},
                onFourFingerActionChange = {},
            )
        }
    }
}
