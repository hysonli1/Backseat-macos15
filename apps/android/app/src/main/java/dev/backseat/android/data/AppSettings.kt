package dev.backseat.android.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 外观模式：跟随系统 / 浅色 / 深色。
 *
 * 默认 [SYSTEM]；[resolveDark] 用来把模式 + 系统当前是否深色解析成最终是否使用深色主题。
 */
enum class ThemeMode(val label: String) {
    SYSTEM("跟随系统"),
    LIGHT("浅色"),
    DARK("深色");

    /** 结合系统当前是否处于深色，算出最终是否应使用深色主题。 */
    fun resolveDark(systemInDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemInDark
        LIGHT -> false
        DARK -> true
    }
}

/** 发送按钮使用的快捷键（与 Mac `/api/key` 的组合键写法一致）。 */
enum class SendShortcut(val label: String, val key: String) {
    ENTER("Enter", "enter"),
    SHIFT_ENTER("Shift+Enter", "shift+enter"),
    CTRL_ENTER("Ctrl+Enter", "ctrl+enter"),
    ALT_ENTER("Alt+Enter", "alt+enter"),
    CMD_ENTER("⌘+Enter", "cmd+enter"),
}

/** 三指 / 四指轻扫的方向（手指移动的方向，不是页面滚动的方向）。 */
enum class SwipeDirection { LEFT, RIGHT, UP, DOWN }

/**
 * 三指 / 四指轻扫动作，对齐 iOS 的 `SwipeAction`（`apps/Phone/Trackpad.swift`）：
 *
 * - [SPACES]：切换桌面与调度中心 —— 左右切换桌面 / 全屏应用，上扫打开调度中心，下扫显示当前 App 的窗口；
 * - [PAGES]：前进 / 后退（左右轻扫）；
 * - [OFF]：不使用。
 *
 * 由触控板读取并实时生效；[keyFor] 给出与 iOS 一致的方向 → Mac 指令映射，
 * 其中 `app:` 前缀表示直接打开 Mac 上的 App（如调度中心），其余是 `/api/key` 的组合键。
 */
enum class MultiFingerAction(val label: String) {
    OFF("关闭"),
    SPACES("切换桌面与调度中心"),
    PAGES("前进 / 后退");

    /** 该动作在某个轻扫方向下对应的 Mac 指令；没有映射（例如关闭、上下扫的翻页）返回 null。 */
    fun keyFor(direction: SwipeDirection): String? = when (this) {
        OFF -> null
        PAGES -> when (direction) {
            SwipeDirection.RIGHT -> "cmd+["
            SwipeDirection.LEFT -> "cmd+]"
            else -> null
        }
        SPACES -> when (direction) {
            SwipeDirection.LEFT -> "ctrl+right"
            SwipeDirection.RIGHT -> "ctrl+left"
            SwipeDirection.UP -> "app:Mission Control"
            SwipeDirection.DOWN -> "ctrl+down"
        }
    }
}

/**
 * 一份完整的设置快照（不可变）。默认值见 [AppSettings] 的常量。
 *
 * @property themeMode 外观模式，默认深色（对齐 iOS Info.plist 的 UIUserInterfaceStyle=Dark）。
 * @property hapticEnabled 触觉反馈开关，默认开。
 * @property mouseSensitivity 鼠标灵敏度，0.5..2.5，默认 1.5（与当前触控板 `MOUSE_GAIN` 一致）。
 * @property scrollSensitivity 滚动灵敏度，0.5..3.0，默认 1.6（与当前触控板 `SCROLL_GAIN` 一致）。
 * @property threeFingerAction 三指轻扫动作，默认 [MultiFingerAction.SPACES]（对齐 iOS）。
 * @property fourFingerAction 四指轻扫动作，默认 [MultiFingerAction.OFF]（对齐 iOS）。
 * @property targetAppBundle 固定目标 App 的 bundle id；空串 = 跟随 Mac 前台应用（`/api/target` 语义）。
 * @property voiceMode 是否进入极致语音模式；默认开（对齐 iOS），退出/进入时记住上次选择。
 * @property sendShortcut 所有「发送」按钮使用的快捷键，默认 Enter。
 */
data class AppSettingsState(
    val themeMode: ThemeMode = AppSettings.DEFAULT_THEME_MODE,
    val hapticEnabled: Boolean = AppSettings.DEFAULT_HAPTIC_ENABLED,
    val mouseSensitivity: Float = AppSettings.DEFAULT_MOUSE_SENSITIVITY,
    val scrollSensitivity: Float = AppSettings.DEFAULT_SCROLL_SENSITIVITY,
    val threeFingerAction: MultiFingerAction = AppSettings.DEFAULT_THREE_FINGER_ACTION,
    val fourFingerAction: MultiFingerAction = AppSettings.DEFAULT_FOUR_FINGER_ACTION,
    val targetAppBundle: String = AppSettings.DEFAULT_TARGET_APP_BUNDLE,
    val voiceMode: Boolean = AppSettings.DEFAULT_VOICE_MODE,
    val sendShortcut: SendShortcut = AppSettings.DEFAULT_SEND_SHORTCUT,
) {
    /** 是否跟随 Mac 前台应用（没有固定目标 App）。 */
    val followFrontmostApp: Boolean get() = targetAppBundle.isBlank()
}

/**
 * Backseat 的本地设置存储：SharedPreferences + [StateFlow]。
 *
 * - 存储文件独立于连接配置的 `"backseat"`（[DEFAULT_PREFS_NAME] = `backseat_settings`），
 *   不碰 host / port / token，也不写死任何地址或密钥。
 * - 写入立刻（`apply()`）落盘并更新 [state]；读出来的值会做范围 / 类型校验，损坏或旧版本数据回退默认值，
 *   不会因为类型不对而崩。
 * - 可观察：[state] 是 [StateFlow]，Compose 里用 `collectAsStateWithLifecycle()`；
 *   整个 App 推荐共用 [get]（或 `rememberAppSettings()`）这一份实例。
 * - 线程安全：所有读改写都在内部锁里完成。
 * - [state] 会通过 SharedPreferences 监听器跟外部修改（多个实例、测试）保持同步。
 *
 * 典型接法（宿主接线用）：
 * ```kotlin
 * val appSettings = rememberAppSettings()
 * val settings by appSettings.state.collectAsStateWithLifecycle()
 * BackseatTheme(themeMode = settings.themeMode) { ... }
 * appSettings.setMouseSensitivity(1.8f) // 立刻保存并通知所有观察者
 * ```
 *
 * @param context 任意 Context，内部只保留 applicationContext。
 * @param prefsName SharedPreferences 文件名，默认 [DEFAULT_PREFS_NAME]。
 */
class AppSettings(
    context: Context,
    prefsName: String = DEFAULT_PREFS_NAME,
) {
    private val prefs: SharedPreferences =
        (context.applicationContext ?: context).getSharedPreferences(prefsName, Context.MODE_PRIVATE)
    private val lock = Any()
    private val _state = MutableStateFlow(readFromPrefs())

    /** 当前设置的实时状态；观察它即可跟着设置改主题 / 灵敏度。 */
    val state: StateFlow<AppSettingsState> = _state.asStateFlow()

    // SharedPreferences 只弱引用监听器：必须由本实例强引用住，否则会被回收而收不到外部修改。
    private val preferenceListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            synchronized(lock) { _state.value = readFromPrefs() }
        }

    init {
        prefs.registerOnSharedPreferenceChangeListener(preferenceListener)
    }

    /** 当前设置的同步快照（等同 `state.value`）。 */
    fun snapshot(): AppSettingsState = _state.value

    /** 设置外观模式并持久化。 */
    fun setThemeMode(mode: ThemeMode) = mutate { it.copy(themeMode = mode) }

    /** 设置是否启用触觉反馈并持久化。 */
    fun setHapticEnabled(enabled: Boolean) = mutate { it.copy(hapticEnabled = enabled) }

    /** 设置鼠标灵敏度（自动 clamp 到 0.5..2.5；NaN 回退默认 1.5）并持久化。 */
    fun setMouseSensitivity(value: Float) = mutate {
        it.copy(
            mouseSensitivity = normalizeSensitivity(
                value,
                MIN_MOUSE_SENSITIVITY,
                MAX_MOUSE_SENSITIVITY,
                DEFAULT_MOUSE_SENSITIVITY,
            ),
        )
    }

    /** 设置滚动灵敏度（自动 clamp 到 0.5..3.0；NaN 回退默认 1.6）并持久化。 */
    fun setScrollSensitivity(value: Float) = mutate {
        it.copy(
            scrollSensitivity = normalizeSensitivity(
                value,
                MIN_SCROLL_SENSITIVITY,
                MAX_SCROLL_SENSITIVITY,
                DEFAULT_SCROLL_SENSITIVITY,
            ),
        )
    }

    /** 设置三指轻扫动作并持久化（触控板实时读取）。 */
    fun setThreeFingerAction(action: MultiFingerAction) = mutate { it.copy(threeFingerAction = action) }

    /** 设置四指轻扫动作并持久化（触控板实时读取）。 */
    fun setFourFingerAction(action: MultiFingerAction) = mutate { it.copy(fourFingerAction = action) }

    /** 固定目标 App 的 bundle id；传空串或纯空白 = 跟随 Mac 前台应用。自动去掉首尾空白。 */
    fun setTargetAppBundle(bundle: String) = mutate { it.copy(targetAppBundle = bundle.trim()) }

    /** 记住是否使用极致语音模式（默认开）。 */
    fun setVoiceMode(enabled: Boolean) = mutate { it.copy(voiceMode = enabled) }

    /** 设置发送按钮的快捷键并持久化。 */
    fun setSendShortcut(shortcut: SendShortcut) = mutate { it.copy(sendShortcut = shortcut) }

    /** 所有设置恢复默认值并立即持久化。 */
    fun resetToDefaults() = mutate { AppSettingsState() }

    /** 重新从 SharedPreferences 读取（外部修改 / 多实例后手动同步用）。 */
    fun reload() {
        synchronized(lock) { _state.value = readFromPrefs() }
    }

    /**
     * 取消监听 SharedPreferences 的变更。只对自己 `AppSettings(context)` 创建的实例调用；
     * [get] / `rememberAppSettings()` 返回的共享实例随进程存活，不要关闭。
     */
    fun close() {
        prefs.unregisterOnSharedPreferenceChangeListener(preferenceListener)
    }

    private fun mutate(transform: (AppSettingsState) -> AppSettingsState) {
        synchronized(lock) {
            val current = _state.value
            val next = transform(current)
            if (next == current) return
            writeToPrefs(next)
            _state.value = next
        }
    }

    private fun writeToPrefs(next: AppSettingsState) {
        prefs.edit()
            .putString(KEY_THEME_MODE, next.themeMode.name)
            .putBoolean(KEY_HAPTIC_ENABLED, next.hapticEnabled)
            .putFloat(KEY_MOUSE_SENSITIVITY, next.mouseSensitivity)
            .putFloat(KEY_SCROLL_SENSITIVITY, next.scrollSensitivity)
            .putString(KEY_THREE_FINGER_ACTION, next.threeFingerAction.name)
            .putString(KEY_FOUR_FINGER_ACTION, next.fourFingerAction.name)
            .putString(KEY_TARGET_APP_BUNDLE, next.targetAppBundle)
            .putBoolean(KEY_VOICE_MODE, next.voiceMode)
            .putString(KEY_SEND_SHORTCUT, next.sendShortcut.name)
            .apply()
    }

    private fun readFromPrefs(): AppSettingsState {
        val all = prefs.all
        return AppSettingsState(
            themeMode = enumOrDefault(all[KEY_THEME_MODE], DEFAULT_THEME_MODE),
            hapticEnabled = (all[KEY_HAPTIC_ENABLED] as? Boolean) ?: DEFAULT_HAPTIC_ENABLED,
            mouseSensitivity = readSensitivity(
                all[KEY_MOUSE_SENSITIVITY],
                MIN_MOUSE_SENSITIVITY,
                MAX_MOUSE_SENSITIVITY,
                DEFAULT_MOUSE_SENSITIVITY,
            ),
            scrollSensitivity = readSensitivity(
                all[KEY_SCROLL_SENSITIVITY],
                MIN_SCROLL_SENSITIVITY,
                MAX_SCROLL_SENSITIVITY,
                DEFAULT_SCROLL_SENSITIVITY,
            ),
            threeFingerAction = enumOrDefault(all[KEY_THREE_FINGER_ACTION], DEFAULT_THREE_FINGER_ACTION),
            fourFingerAction = enumOrDefault(all[KEY_FOUR_FINGER_ACTION], DEFAULT_FOUR_FINGER_ACTION),
            targetAppBundle = (all[KEY_TARGET_APP_BUNDLE] as? String)?.trim().orEmpty(),
            voiceMode = (all[KEY_VOICE_MODE] as? Boolean) ?: DEFAULT_VOICE_MODE,
            sendShortcut = enumOrDefault(all[KEY_SEND_SHORTCUT], DEFAULT_SEND_SHORTCUT),
        )
    }

    companion object {
        /** 设置用的 SharedPreferences 文件名（独立于连接配置的 `"backseat"`）。 */
        const val DEFAULT_PREFS_NAME: String = "backseat_settings"

        const val KEY_THEME_MODE: String = "theme_mode"
        const val KEY_HAPTIC_ENABLED: String = "haptic_enabled"
        const val KEY_MOUSE_SENSITIVITY: String = "mouse_sensitivity"
        const val KEY_SCROLL_SENSITIVITY: String = "scroll_sensitivity"
        const val KEY_THREE_FINGER_ACTION: String = "three_finger_action"
        const val KEY_FOUR_FINGER_ACTION: String = "four_finger_action"
        const val KEY_TARGET_APP_BUNDLE: String = "target_app_bundle"
        const val KEY_VOICE_MODE: String = "voice_mode"
        const val KEY_SEND_SHORTCUT: String = "send_shortcut"

        /** 默认外观模式：深色（对齐 iOS 实际默认界面）。已保存用户偏好的设备不受影响。 */
        val DEFAULT_THEME_MODE: ThemeMode = ThemeMode.DARK

        /** 默认开启触觉反馈。 */
        const val DEFAULT_HAPTIC_ENABLED: Boolean = true

        /** 鼠标灵敏度范围 / 默认值（默认 1.5 与当前触控板 `MOUSE_GAIN` 一致）。 */
        const val MIN_MOUSE_SENSITIVITY: Float = 0.5f
        const val MAX_MOUSE_SENSITIVITY: Float = 2.5f
        const val DEFAULT_MOUSE_SENSITIVITY: Float = 1.5f

        /** 滚动灵敏度范围 / 默认值（默认 1.6 与当前触控板 `SCROLL_GAIN` 一致）。 */
        const val MIN_SCROLL_SENSITIVITY: Float = 0.5f
        const val MAX_SCROLL_SENSITIVITY: Float = 3.0f
        const val DEFAULT_SCROLL_SENSITIVITY: Float = 1.6f

        /** 三指 / 四指默认动作，对齐 iOS：三指切换桌面与调度中心，四指关闭。 */
        val DEFAULT_THREE_FINGER_ACTION: MultiFingerAction = MultiFingerAction.SPACES
        val DEFAULT_FOUR_FINGER_ACTION: MultiFingerAction = MultiFingerAction.OFF

        /** 默认目标 App：空串 = 跟随 Mac 前台应用。 */
        const val DEFAULT_TARGET_APP_BUNDLE: String = ""

        /** 默认进入极致语音模式；退出/进入时记住上次选择（对齐 iOS @AppStorage("voiceMode")）。 */
        const val DEFAULT_VOICE_MODE: Boolean = true

        /** 默认发送快捷键：Enter（保持原有行为）。 */
        val DEFAULT_SEND_SHORTCUT: SendShortcut = SendShortcut.ENTER

        @Volatile
        private var instance: AppSettings? = null

        /**
         * 全 App 共享的 [AppSettings]（默认 SharedPreferences 文件），首次调用时用 applicationContext 创建。
         * 进程内保持同一个实例，监听器不会重复注册，所有观察者看到同一份 [state]。
         */
        fun get(context: Context): AppSettings =
            instance ?: synchronized(this) {
                instance ?: AppSettings(context).also { instance = it }
            }
    }
}

/** 读枚举：未知名字 / 非字符串都回退 [default]，不会因旧版本或手工改坏的存储而崩。 */
private inline fun <reified T : Enum<T>> enumOrDefault(raw: Any?, default: T): T {
    val name = raw as? String ?: return default
    return enumValues<T>().firstOrNull { it.name == name } ?: default
}

/** 读灵敏度：兼容数字 / 数字字符串，再 clamp；类型不认识或为空则回退默认值。 */
private fun readSensitivity(raw: Any?, min: Float, max: Float, default: Float): Float {
    val value = when (raw) {
        is Number -> raw.toFloat()
        is String -> raw.toFloatOrNull()
        else -> null
    }
    return normalizeSensitivity(value ?: default, min, max, default)
}

/** NaN 回退默认值，其余 clamp 到 [min]..[max]（±Infinity 分别落到 max / min）。 */
private fun normalizeSensitivity(value: Float, min: Float, max: Float, default: Float): Float =
    if (value.isNaN()) default else value.coerceIn(min, max)

/**
 * Compose 里取共享的 [AppSettings]；直接 `rememberAppSettings()` 即可。
 * 返回的是 App 级单例，不需要 `DisposableEffect` 清理。
 */
@Composable
fun rememberAppSettings(context: Context = LocalContext.current): AppSettings {
    val appContext = context.applicationContext ?: context
    return remember(appContext) { AppSettings.get(appContext) }
}
