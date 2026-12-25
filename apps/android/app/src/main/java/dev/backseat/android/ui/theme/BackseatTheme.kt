package dev.backseat.android.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import dev.backseat.android.data.ThemeMode

/**
 * iOS 端 `P` 色板（`apps/Phone/BackseatApp.swift`）在 Android 的对应物。
 *
 * Material3 的 [ColorScheme] 只覆盖语义色（primary / surface / error…）；键帽、触控板、线条、
 * 成功 / 警告 / 危险底色这些 iOS 风格的扩展色不在其中，放在 [LocalBackseatColors]，
 * 用 `MaterialTheme.backseatColors` 读取。字段名与 iOS 的 `P` 一一对应，方便对照移植。
 *
 * @property isDark 当前是否深色色板。
 * @property bg 页面底色（浅色 #F2F2F7 / 深色近黑 #0B0B0C）。
 * @property card 卡片表面（浅色白 / 深色 #1C1C1E）。
 * @property key 按键 / 输入框等填充块。
 * @property raised 卡片上再浮起一层的按键。
 * @property raisedLine 浮起按键的描边。
 * @property sunken 卡片里凹下去的区域。
 * @property line 细分隔线 / 描边。
 * @property pad 触控板底色。
 * @property padLine 触控板描边。
 * @property padDot 触控板点阵。
 * @property text 主要文字 / 图标。
 * @property textSoft 主要文字与次要文字之间的柔和文字。
 * @property text2 次要文字。
 * @property text3 更淡的说明文字。
 * @property accent 文字 / 图标用的强调色（珊瑚橙；深色下更亮以保证对比）。
 * @property accentFill 白字用的珊瑚橙填充色（#C8603F）。
 * @property ok 成功 / 在线状态圆点。
 * @property okText 成功文字。
 * @property warn 警告圆点 / 填充。
 * @property warnText 警告文字。
 * @property dangerBg 危险区域 / 高风险提示底色。
 * @property dangerText 危险文字 / 图标。
 */
@Immutable
data class BackseatColors(
    val isDark: Boolean,
    val bg: Color,
    val card: Color,
    val key: Color,
    val raised: Color,
    val raisedLine: Color,
    val sunken: Color,
    val line: Color,
    val pad: Color,
    val padLine: Color,
    val padDot: Color,
    val text: Color,
    val textSoft: Color,
    val text2: Color,
    val text3: Color,
    val accent: Color,
    val accentFill: Color,
    val ok: Color,
    val okText: Color,
    val warn: Color,
    val warnText: Color,
    val dangerBg: Color,
    val dangerText: Color,
)

/** 浅色色板：白底 / 白卡片 / 珊瑚橙（数值取 iOS `P` 浅色列并换算成 8 位十六进制）。 */
val BackseatLightColors: BackseatColors = BackseatColors(
    isDark = false,
    bg = Color(0xFFF2F2F7),
    card = Color(0xFFFFFFFF),
    key = Color(0xFFE2E2E8),
    raised = Color(0xFFE8E8ED),
    raisedLine = Color(0xFFCCCCD1),
    sunken = Color(0xFFF3F3F6),
    line = Color(0xFFD6D6DB),
    pad = Color(0xFFFBFBFD),
    padLine = Color(0xFFDBDBE0),
    padDot = Color(0xFFD6D6DB),
    text = Color(0xFF1C1C1E),
    textSoft = Color(0xFF4D4D52),
    text2 = Color(0xFF66666B),
    text3 = Color(0xFF737378),
    accent = Color(0xFFB8502F),
    accentFill = Color(0xFFC8603F),
    ok = Color(0xFF34A85E),
    okText = Color(0xFF1C7D40),
    warn = Color(0xFFCC8C0D),
    warnText = Color(0xFF8F6105),
    dangerBg = Color(0xFFFCE2DF),
    dangerText = Color(0xFFC22E26),
)

/**
 * 深色色板：在 iOS 深色列基础上整体抬亮一档（背景 #101012 / 卡片 #222225 / 按键 #2E2E33），
 * 让对比度偏弱的 Android 屏幕也能看清层级；文字强调色保持明亮珊瑚橙。
 */
val BackseatDarkColors: BackseatColors = BackseatColors(
    isDark = true,
    bg = Color(0xFF101012),
    card = Color(0xFF222225),
    key = Color(0xFF2E2E33),
    raised = Color(0xFF333338),
    raisedLine = Color(0xFF48484E),
    sunken = Color(0xFF151518),
    line = Color(0xFF34343A),
    pad = Color(0xFF19191C),
    padLine = Color(0xFF2D2D32),
    padDot = Color(0xFF3A3A3F),
    text = Color(0xFFFFFFFF),
    textSoft = Color(0xFFD1D1D4),
    text2 = Color(0xFFA8A8AE),
    text3 = Color(0xFF96969C),
    accent = Color(0xFFE08A6D),
    accentFill = Color(0xFFC8603F),
    ok = Color(0xFF34A85E),
    okText = Color(0xFF4CD27A),
    warn = Color(0xFFF5C247),
    warnText = Color(0xFFF5D68A),
    dangerBg = Color(0xFF3A2523),
    dangerText = Color(0xFFFF8A80),
)

/**
 * 浅色 Material3 语义色：映射 iOS 色板 —— primary 珊瑚橙、背景 #F2F2F7、卡片纯白。
 *
 * - `primary` = 珊瑚橙填充色 #C8603F，白字 `onPrimary`；文字 / 图标强调色用扩展色板 `accent`。
 * - `secondaryContainer` = 淡珊瑚色，选中态（如 FilledTonalButton 的 tab）呈现 iOS 的 accent 底。
 * - `surface` = 卡片白；`background` = 页面淡灰；`surfaceContainerHighest` 也设为白，
 *   这样不显式指定颜色、走 `CardDefaults.cardColors()` 的卡片同样是 iOS 白卡片。
 * - `surfaceTint` = surface，避免 Material3 的高度染色把白卡片染成别的颜色。
 * - `error` / `errorContainer` 用 iOS 危险色（#C22E26 / #FCE2DF）。
 */
val BackseatLightColorScheme: ColorScheme = lightColorScheme(
    primary = BackseatLightColors.accentFill,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFF8E2D9),
    onPrimaryContainer = Color(0xFF6B2C16),
    inversePrimary = Color(0xFFE08A6D),
    secondary = Color(0xFF9A5B45),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFF8E6DF),
    onSecondaryContainer = Color(0xFF6B2C16),
    tertiary = Color(0xFF2E8B52),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFD9F2E2),
    onTertiaryContainer = Color(0xFF0E3D21),
    background = BackseatLightColors.bg,
    onBackground = BackseatLightColors.text,
    surface = BackseatLightColors.card,
    onSurface = BackseatLightColors.text,
    surfaceVariant = Color(0xFFE9E9EE),
    onSurfaceVariant = BackseatLightColors.text2,
    surfaceTint = BackseatLightColors.card,
    inverseSurface = Color(0xFF2C2C2E),
    inverseOnSurface = Color(0xFFF2F2F7),
    error = BackseatLightColors.dangerText,
    onError = Color.White,
    errorContainer = BackseatLightColors.dangerBg,
    onErrorContainer = Color(0xFF8A1C17),
    outline = BackseatLightColors.line,
    outlineVariant = BackseatLightColors.key,
    scrim = Color.Black,
    surfaceBright = Color(0xFFFFFFFF),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFF7F7FA),
    surfaceContainerHigh = Color(0xFFFFFFFF),
    surfaceContainerHighest = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFE5E5EA),
)

/**
 * 深色 Material3 语义色：抬亮后的深色背景 #101012、#222225 卡片、亮珊瑚橙 primary。
 *
 * - 深色下 primary 用更亮的 #E08A6D 并配深色 `onPrimary`，让文字强调和按钮对比都足够。
 * - `secondaryContainer` = 暗珊瑚色，选中态仍带 iOS 的珊瑚调。
 * - `surfaceContainerHighest` 设为卡片色 #222225，不显式指定颜色的 Card 也是 iOS 深色卡片；
 *   对话框 / 菜单这类 `surfaceContainerHigh` 保持稍亮的 #2E2E33。
 * - `outline` 比 iOS 的 line 略亮（#5A5A61），保证 OutlinedButton / 输入框描边在深色下可见。
 */
val BackseatDarkColorScheme: ColorScheme = darkColorScheme(
    primary = BackseatDarkColors.accent,
    onPrimary = Color(0xFF3A1408),
    primaryContainer = Color(0xFF3A241D),
    onPrimaryContainer = Color(0xFFFFD9CA),
    inversePrimary = Color(0xFFB8502F),
    secondary = Color(0xFFD8A28F),
    onSecondary = Color(0xFF42210F),
    secondaryContainer = Color(0xFF3B2923),
    onSecondaryContainer = Color(0xFFFFD9CA),
    tertiary = Color(0xFF6FD394),
    onTertiary = Color(0xFF0B3D21),
    tertiaryContainer = Color(0xFF1B3D29),
    onTertiaryContainer = Color(0xFFB9F5CD),
    background = BackseatDarkColors.bg,
    onBackground = BackseatDarkColors.text,
    surface = BackseatDarkColors.card,
    onSurface = BackseatDarkColors.text,
    surfaceVariant = BackseatDarkColors.key,
    onSurfaceVariant = BackseatDarkColors.text2,
    surfaceTint = BackseatDarkColors.card,
    inverseSurface = Color(0xFFF2F2F7),
    inverseOnSurface = Color(0xFF1C1C1E),
    error = BackseatDarkColors.dangerText,
    onError = Color(0xFF5C0F0A),
    errorContainer = BackseatDarkColors.dangerBg,
    onErrorContainer = Color(0xFFFFDAD6),
    outline = Color(0xFF5A5A61),
    outlineVariant = BackseatDarkColors.raisedLine,
    scrim = Color.Black,
    surfaceBright = Color(0xFF3A3A3F),
    surfaceContainerLowest = Color(0xFF18181B),
    surfaceContainerLow = Color(0xFF222225),
    surfaceContainer = Color(0xFF252528),
    surfaceContainerHigh = Color(0xFF2E2E33),
    surfaceContainerHighest = Color(0xFF222225),
    surfaceDim = Color(0xFF101012),
)

/** iOS 风格的大圆角（连续圆角的近似）：卡片 16dp、对话框 / 大面板 22dp、超大 28dp。 */
val BackseatShapes: Shapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/**
 * 当前主题的扩展色板；在 [BackseatTheme] 里用 `MaterialTheme.backseatColors` 读取。
 * 默认（未包在 BackseatTheme 里）给浅色色板，避免预览 / 测试直接崩。
 */
val LocalBackseatColors: ProvidableCompositionLocal<BackseatColors> =
    staticCompositionLocalOf { BackseatLightColors }

/** 像用 `MaterialTheme.colorScheme` 一样读取 iOS 风格扩展色板。 */
val MaterialTheme.backseatColors: BackseatColors
    @Composable
    @ReadOnlyComposable
    get() = LocalBackseatColors.current

/**
 * Backseat 主题（iOS 风格配色基础）。宿主只需替换 MainActivity 里私有的绿色主题：
 *
 * ```kotlin
 * val appSettings = rememberAppSettings()
 * val settings by appSettings.state.collectAsStateWithLifecycle()
 * setContent {
 *     BackseatTheme(themeMode = settings.themeMode) {
 *         BackseatApp(viewModel)
 *     }
 * }
 * ```
 *
 * 外观模式：[ThemeMode.SYSTEM] 跟随系统深浅色，[ThemeMode.LIGHT] / [ThemeMode.DARK] 强制指定。
 * 同时会把状态栏 / 导航栏图标调成当前背景上可读的深浅（找到 Activity window 时）。
 * 只提供 Material3 的 [MaterialTheme]（colorScheme + shapes + 默认 Typography），不改其它代码。
 *
 * @param themeMode 外观模式，默认跟随系统。
 * @param content 主题内的内容。
 */
@Composable
fun BackseatTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit,
) {
    BackseatTheme(
        isDark = themeMode.resolveDark(systemInDark = isSystemInDarkTheme()),
        content = content,
    )
}

/**
 * Backseat 主题（直接指定深浅）。适合预览、截图测试，或已经自己解析好深浅的调用方。
 *
 * @param isDark true = 深色色板，false = 浅色色板。
 * @param content 主题内的内容。
 */
@Composable
fun BackseatTheme(
    isDark: Boolean,
    content: @Composable () -> Unit,
) {
    val colors = if (isDark) BackseatDarkColors else BackseatLightColors
    val colorScheme = if (isDark) BackseatDarkColorScheme else BackseatLightColorScheme

    // 强制浅 / 深色时，状态栏与导航栏图标要跟着当前背景换深浅（enableEdgeToEdge 默认只看系统深色）。
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = view.context.findActivity()?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !isDark
                isAppearanceLightNavigationBars = !isDark
            }
        }
    }

    CompositionLocalProvider(LocalBackseatColors provides colors) {
        MaterialTheme(
            colorScheme = colorScheme,
            shapes = BackseatShapes,
            typography = Typography(),
            content = content,
        )
    }
}

/** 从 Compose 的 View context 往上找 Activity（可能是 ContextThemeWrapper 包了一层）。 */
private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
