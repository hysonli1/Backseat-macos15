package dev.backseat.android.feature.keys

/**
 * 一次按键操作的语义。
 *
 * Mac 端 `POST /api/key` 只认 `Keyboard.keyCodes` 里的键名（enter、backspace、cmd+enter、
 * shift+enter、up…）。iOS 的 `SideKeyKind`（apps/Shared/Keys.swift）里逗号、句号不是按键，
 * 而是直接插入的全角文字 `，` / `。`（`SideKeyKind.text`），必须走 `POST /api/prompt`
 * （[dev.backseat.android.data.BackseatApi.prompt]，`submit = false`），不能把 `，` 当 key 发。
 * 这个 sealed 类型把两种通道分开，UI 层和宿主都不容易搞混。
 *
 * 宿主接线示例：
 * ```kotlin
 * KeysSection(
 *     onAction = { action ->
 *         action.dispatch(onKey = vm::sendKey, onText = { text -> vm.sendPrompt(text) })
 *     },
 * )
 * ```
 */
sealed interface KeyAction {
    /**
     * 按一次组合键：`BackseatApi.key(host, port, token, key)` → `POST /api/key`。
     *
     * [key] 是 Mac 端 `Keyboard.press` 认识的写法，例如 `"enter"`、`"cmd+enter"`、
     * `"shift+enter"`、`"up"`、`"1"`、`"cmd+a"`、`"cmd+v"`。
     */
    data class SendKey(val key: String) : KeyAction

    /**
     * 在 Mac 光标处插入一段文字：`BackseatApi.prompt(host, port, token, text, submit = false)`
     * → `POST /api/prompt`。目前只有全角逗号 `，` 和句号 `。`。
     */
    data class InsertText(val text: String) : KeyAction
}

/**
 * 把 [KeyAction] 分派给两个回调（`/api/key` 与 `/api/prompt`）。
 *
 * @param onKey 处理 [KeyAction.SendKey]。
 * @param onText 处理 [KeyAction.InsertText]（`submit = false`，只插入不回车）。
 */
fun KeyAction.dispatch(onKey: (String) -> Unit, onText: (String) -> Unit) {
    when (this) {
        is KeyAction.SendKey -> onKey(key)
        is KeyAction.InsertText -> onText(text)
    }
}

/** 全按键面板里按键的分组，只影响展示时的标题顺序。 */
enum class KeyGroup(val title: String) {
    COMMON("常用"),
    EDIT("编辑"),
    ARROWS("方向"),
    DIGITS("数字"),
}

/**
 * 全按键目录（与 iOS `SideKeyKind` 对齐并补上编辑类快捷键）。
 *
 * - [symbol]：键帽上的大图标 / 符号（如 `⏎`、`⌘⏎`、`↑`、`，`）。
 * - [caption]：键帽下方的小字说明（如 `回车`、`换行`、`全选`）。
 * - [action]：真正要发的操作；[key] / [text] 是它的便捷读取。
 * - [accessibilityLabel]：读屏用的完整描述。
 *
 * 所有 `SendKey` 的键名都在 Mac 端 `Keyboard.keyCodes` 里存在（含 `cmd+` / `shift+` /
 * `ctrl+` 修饰键组合，由 `Keyboard.press` 解析），不会出现"发了但 Mac 不认"的键。
 */
enum class KeyKind(
    val symbol: String,
    val caption: String,
    val group: KeyGroup,
    val action: KeyAction,
    val accessibilityLabel: String = caption,
) {
    ENTER(
        symbol = "⏎",
        caption = "回车",
        group = KeyGroup.COMMON,
        action = KeyAction.SendKey("enter"),
        accessibilityLabel = "回车（enter）",
    ),
    CMD_ENTER(
        symbol = "⌘⏎",
        caption = "⌘ 回车",
        group = KeyGroup.COMMON,
        action = KeyAction.SendKey("cmd+enter"),
        accessibilityLabel = "Command 加回车（cmd+enter）",
    ),
    SHIFT_ENTER(
        symbol = "⇧⏎",
        caption = "换行",
        group = KeyGroup.COMMON,
        action = KeyAction.SendKey("shift+enter"),
        accessibilityLabel = "换行（shift+enter）",
    ),
    BACKSPACE(
        symbol = "⌫",
        caption = "退格",
        group = KeyGroup.COMMON,
        action = KeyAction.SendKey("backspace"),
        accessibilityLabel = "退格（backspace）",
    ),
    DELETE(
        symbol = "Del",
        caption = "向后删",
        group = KeyGroup.COMMON,
        action = KeyAction.SendKey("delete"),
        accessibilityLabel = "向后删除（delete）",
    ),
    ESC(
        symbol = "Esc",
        caption = "取消",
        group = KeyGroup.COMMON,
        action = KeyAction.SendKey("esc"),
        accessibilityLabel = "Esc",
    ),
    TAB(
        symbol = "Tab",
        caption = "切换",
        group = KeyGroup.COMMON,
        action = KeyAction.SendKey("tab"),
        accessibilityLabel = "Tab",
    ),
    SHIFT_TAB(
        symbol = "⇧Tab",
        caption = "反向切换",
        group = KeyGroup.COMMON,
        action = KeyAction.SendKey("shift+tab"),
        accessibilityLabel = "Shift 加 Tab（shift+tab）",
    ),
    SPACE(
        symbol = "Space",
        caption = "空格",
        group = KeyGroup.COMMON,
        action = KeyAction.SendKey("space"),
        accessibilityLabel = "空格（space）",
    ),
    COMMA(
        symbol = "，",
        caption = "逗号",
        group = KeyGroup.COMMON,
        action = KeyAction.InsertText("，"),
        accessibilityLabel = "逗号，直接输入全角逗号",
    ),
    PERIOD(
        symbol = "。",
        caption = "句号",
        group = KeyGroup.COMMON,
        action = KeyAction.InsertText("。"),
        accessibilityLabel = "句号，直接输入全角句号",
    ),
    CMD_A(
        symbol = "⌘A",
        caption = "全选",
        group = KeyGroup.EDIT,
        action = KeyAction.SendKey("cmd+a"),
        accessibilityLabel = "Command 加 A，全选",
    ),
    CMD_C(
        symbol = "⌘C",
        caption = "复制",
        group = KeyGroup.EDIT,
        action = KeyAction.SendKey("cmd+c"),
        accessibilityLabel = "Command 加 C，复制",
    ),
    CMD_V(
        symbol = "⌘V",
        caption = "粘贴",
        group = KeyGroup.EDIT,
        action = KeyAction.SendKey("cmd+v"),
        accessibilityLabel = "Command 加 V，粘贴",
    ),
    CTRL_C(
        symbol = "⌃C",
        caption = "中断",
        group = KeyGroup.EDIT,
        action = KeyAction.SendKey("ctrl+c"),
        accessibilityLabel = "Control 加 C，中断",
    ),
    UP(
        symbol = "↑",
        caption = "上",
        group = KeyGroup.ARROWS,
        action = KeyAction.SendKey("up"),
        accessibilityLabel = "方向键 上",
    ),
    DOWN(
        symbol = "↓",
        caption = "下",
        group = KeyGroup.ARROWS,
        action = KeyAction.SendKey("down"),
        accessibilityLabel = "方向键 下",
    ),
    LEFT(
        symbol = "←",
        caption = "左",
        group = KeyGroup.ARROWS,
        action = KeyAction.SendKey("left"),
        accessibilityLabel = "方向键 左",
    ),
    RIGHT(
        symbol = "→",
        caption = "右",
        group = KeyGroup.ARROWS,
        action = KeyAction.SendKey("right"),
        accessibilityLabel = "方向键 右",
    ),
    ONE(
        symbol = "1",
        caption = "数字 1",
        group = KeyGroup.DIGITS,
        action = KeyAction.SendKey("1"),
        accessibilityLabel = "数字 1",
    ),
    TWO(
        symbol = "2",
        caption = "数字 2",
        group = KeyGroup.DIGITS,
        action = KeyAction.SendKey("2"),
        accessibilityLabel = "数字 2",
    ),
    THREE(
        symbol = "3",
        caption = "数字 3",
        group = KeyGroup.DIGITS,
        action = KeyAction.SendKey("3"),
        accessibilityLabel = "数字 3",
    ),
    FOUR(
        symbol = "4",
        caption = "数字 4",
        group = KeyGroup.DIGITS,
        action = KeyAction.SendKey("4"),
        accessibilityLabel = "数字 4",
    ),
    ;

    /** `/api/key` 的键名；逗号、句号为 null（它们的 [action] 是 [KeyAction.InsertText]）。 */
    val key: String?
        get() = (action as? KeyAction.SendKey)?.key

    /** `/api/prompt` 的文字；仅逗号、句号非空。 */
    val text: String?
        get() = (action as? KeyAction.InsertText)?.text

    companion object {
        /** 全按键（按「常用 → 编辑 → 方向 → 数字」分组顺序）。 */
        val allKeys: List<KeyKind> = entries

        /**
         * 常用键：对应 iOS 主屏按键行的 `，`、`⌘⏎`、`换行`、`退格`，再补一个回车。
         * 用于 [QuickKeysBar] 与 [KeysSection] 折叠时的默认行。
         */
        val quickKeys: List<KeyKind> = listOf(COMMA, CMD_ENTER, SHIFT_ENTER, BACKSPACE, ENTER)
    }
}
