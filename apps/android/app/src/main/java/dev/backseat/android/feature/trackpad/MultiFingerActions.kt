package dev.backseat.android.feature.trackpad

import dev.backseat.android.data.MultiFingerAction
import dev.backseat.android.data.SwipeDirection
import org.json.JSONObject

/** `MultiFingerAction.keyFor` 返回 `app:` 前缀时表示直接打开 Mac 上的 App（如调度中心）。 */
internal const val MULTI_FINGER_APP_PREFIX = "app:"

/**
 * 三/四指轻扫实际要执行的命令：
 * - [Key]：`/api/key` 的键名（如 `ctrl+right`、`cmd+]`），WebSocket 上对应 `{"t":"key","key":…}`；
 * - [OpenApp]：直接打开 Mac 上的系统界面（如 `Mission Control`），只能走 WebSocket。
 */
internal sealed interface MultiFingerCommand {
    data class Key(val key: String) : MultiFingerCommand
    data class OpenApp(val app: String) : MultiFingerCommand
}

/**
 * 把设置里的三/四指动作 + 轻扫方向解析成要执行的命令。
 *
 * 返回 null 表示不发送任何东西：动作是 OFF、该方向没有映射（例如 PAGES 的上下扫），
 * 或者 `app:` 后没有 App 名。设置本身只在 [AppSettingsState] 里维护，这里不引入新设置值。
 */
internal fun multiFingerCommand(
    action: MultiFingerAction,
    direction: SwipeDirection,
): MultiFingerCommand? {
    val raw = action.keyFor(direction)?.trim().orEmpty()
    if (raw.isEmpty()) return null
    if (raw.startsWith(MULTI_FINGER_APP_PREFIX)) {
        val app = raw.removePrefix(MULTI_FINGER_APP_PREFIX).trim()
        return if (app.isEmpty()) null else MultiFingerCommand.OpenApp(app)
    }
    return MultiFingerCommand.Key(raw)
}

/**
 * 三/四指动作在 WebSocket 通道上的帧，与 `mac/Sources/backseat/InputSocket.swift` 的 `handle` 对齐：
 * - `{"t":"key","key":"…"}`：键名与 `/api/key` 相同；
 * - `{"t":"open","app":"Mission Control"}`：Mac 端只允许 `Mission Control` / `Apps`，其它值会被忽略。
 *
 * `data/InputSocket.kt` 的 `InputSocketProtocol` 目前没有封装这两种消息；本任务写入范围仅限
 * `feature/trackpad/`，因此在这里构造同样的合法 JSON，不修改共享协议文件。
 */
internal object MultiFingerSocketProtocol {
    fun key(key: String): String = JSONObject()
        .put("t", "key")
        .put("key", key)
        .toString()

    fun open(app: String): String = JSONObject()
        .put("t", "open")
        .put("app", app)
        .toString()
}
