# feature/keys — Android 按键 / 快捷短语 / Mac 输入框同步

Backseat Android 输入相关 feature（task-5）。只依赖仓库已有依赖（Compose Material3、BackseatApi、org.json、StateFlow），
**不改 MainActivity / BackseatViewModel / BackseatApi / build.gradle / Manifest**。全部组件只通过参数拿 host / port / token 或回调，
不写死地址、不直接发按键请求。

## 文件

| 文件 | 内容 |
|---|---|
| `KeyCatalog.kt` | `KeyAction`（`SendKey` / `InsertText`）、`dispatch`、`KeyGroup`、`KeyKind` 全按键目录（22 个键） |
| `AllKeysPanel.kt` | `AllKeysPanel`（网格 / 横向滚动）、`QuickKeysBar`、`KeysSection`（可展开卡片）、`KeysLayout` |
| `PhraseStore.kt` | `Phrase`、`encodePhrases` / `decodePhrases`、`PhraseStore`（SharedPreferences JSON，默认空） |
| `Phrases.kt` | `rememberPhraseStore`、`PhraseGrid`、`PhraseBar`、`PhraseEditDialog`、`PhraseSection` |
| `MacInputSyncPanel.kt` | `MacInputSyncPanel`（自动 GET/POST `/api/input`）、`MacInputSyncPanelContent`（纯 UI）、`MacInputUiState`、`MacInputAction` |
| `KeysPreview.kt` | Compose Preview（全按键、短语、管理对话框主体、Mac 输入框各状态） |

## 公开 API 速查

```kotlin
// 1) 按键：回调收到 KeyAction，用 dispatch 分派到 /api/key 与 /api/prompt
@Composable fun KeysSection(
    onAction: (KeyAction) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    title: String = "按键",
    initiallyExpanded: Boolean = false,
)
@Composable fun KeysSection(onKey: (String) -> Unit, onText: (String) -> Unit, ...)
@Composable fun AllKeysPanel(
    onAction: (KeyAction) -> Unit,
    modifier: Modifier = Modifier,
    keys: List<KeyKind> = KeyKind.allKeys,
    layout: KeysLayout = KeysLayout.Grid,   // Grid = 纵向网格；Row = 单行横向滚动
    columns: Int = 4,
    enabled: Boolean = true,
    showGroupHeaders: Boolean = true,
)
@Composable fun AllKeysPanel(onKey: (String) -> Unit, onText: (String) -> Unit, ...)
@Composable fun QuickKeysBar(onAction: (KeyAction) -> Unit, modifier: Modifier = Modifier,
    keys: List<KeyKind> = KeyKind.quickKeys, enabled: Boolean = true)

// 2) 快捷短语
class PhraseStore(context: Context, prefsName: String = "backseat_phrases", storageKey: String = "phrases") {
    val phrases: StateFlow<List<Phrase>>
    fun snapshot(): List<Phrase>
    fun add(text: String): Phrase?
    fun update(id: String, text: String): Boolean
    fun remove(id: String): Boolean
    fun move(fromIndex: Int, toIndex: Int): Boolean
    fun moveUp(id: String): Boolean
    fun moveDown(id: String): Boolean
    fun replaceAll(phrases: List<Phrase>)
    fun clear()
    fun reload()
}
@Composable fun rememberPhraseStore(): PhraseStore
@Composable fun PhraseGrid(phrases, onPhrase: (String) -> Unit, modifier, enabled = true, columns = 2, onLongClick = null)
@Composable fun PhraseBar(phrases, onPhrase: (String) -> Unit, modifier, enabled = true, onLongClick = null)
@Composable fun PhraseEditDialog(store: PhraseStore, onDismiss: () -> Unit) // 全屏 iOS 风格管理页
@Composable fun PhraseSection(store: PhraseStore, onPhrase: (String) -> Unit, modifier = Modifier,
    enabled: Boolean = true, title: String = "快捷短语", allowEditing: Boolean = true)

// 3) Mac 输入框同步
@Composable fun MacInputSyncPanel(
    api: BackseatApi, host: String, port: Int, token: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,       // 宿主连接断开时传 false
    autoLoad: Boolean = true,      // 首次可用自动 GET 一次
    title: String = "Mac 输入框",
)
@Composable fun MacInputSyncPanelContent(state: MacInputUiState, onDraftChange, onRefresh, onWrite, onSend, onClear,
    modifier = Modifier, enabled = true, title = "Mac 输入框")
```

## 宿主接线（Lead）

```kotlin
// —— 按键（含 cmd+enter / shift+enter / 方向键 / 1-4 / cmd+a / cmd+c / cmd+v / ctrl+c / ⇧Tab）——
KeysSection(
    onAction = { action ->
        action.dispatch(
            onKey = vm::sendKey,                       // /api/key
            onText = { text -> vm.sendPrompt(text) },  // /api/prompt，submit = false（逗号、句号）
        )
    },
    enabled = state.connected,
    initiallyExpanded = true, // 按键页可默认展开全部按键
)

// —— 快捷短语：默认空，点「管理」添加/修改/排序/删除；长按短语确认后删除 ——
val phraseStore = rememberPhraseStore()
PhraseSection(
    store = phraseStore,
    onPhrase = { text -> vm.sendPhrase(text) }, // 需要 submit = true 的发送方法，见下方说明
    enabled = state.connected,
)

// —— Mac 输入框同步：首次进入自动 GET /api/input ——
MacInputSyncPanel(
    api = vm.api,
    host = state.host,
    port = port,
    token = state.token,
    enabled = state.connected,
    modifier = Modifier.fillMaxWidth(),
)
```

把上面三块放进一个可滚动页面，并给页面加 `imePadding()`（例如
`Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 16.dp))`），
避免键盘盖住 Mac 输入框的编辑框和按钮（T6.3）。

### 接线注意

- **按键的逗号、句号**：`KeyKind.COMMA` / `KeyKind.PERIOD` 的 `action` 是 `KeyAction.InsertText("，")` / `InsertText("。")`，
  不是 `SendKey`。`KeyAction.dispatch(onKey, onText)` 会自动把它们送到 `onText`（`/api/prompt`，`submit = false`）。
  不要用只接收 `(String) -> Unit` 的单回调版本把 `，` 发给 `/api/key`（Mac 的 `Keyboard.keyCodes` 里没有它）。
- **快捷短语的发送**：iOS 里点击短语是 `sendPrompt(text, submit: true)`（会回车发送）。现有 `BackseatViewModel.sendPrompt`
  是 `submit = false`，请为短语加一个 `submit = true` 的发送方法（如 `vm.sendPhrase(text)` → `api.prompt(host, port, token, text, submit = true)`）。
- **`/api/input` 语义**（与 `mac/Sources/backseat/Bridge.swift` 一致）：
  - `GET /api/input` → `{ok, text}`；`ok = false` 表示当前 App 读不出输入框（终端等）。面板会显示红色警告条
    「读不到 Mac 当前输入框…」，但仍允许写入 / 发送 / 清空。
  - `POST /api/input {text, submit}`：先用 `text` 替换输入框内容（空则清空），`submit = true` 时 0.35 秒后回车。
  - 面板按钮：**发送** = 编辑内容 + `submit = true`；**写入编辑** = 编辑内容 + `submit = false`；**清空** = `""` + `submit = false`
    （同时清空编辑框）；**刷新** = 重新 GET（会用 Mac 当前内容覆盖编辑框）。
  - 请求失败时保留已读到的内容 / 编辑草稿，只显示错误条，可重试。

## 已知限制

- 面板本身不滚动，宿主需提供可滚动容器 + `imePadding()`。
- 「刷新」会覆盖编辑框里尚未写入的修改（按钮下方与 KDoc 有说明）；只有首次可用（或 host/port/token 变化后）会自动 GET，
  重连不会自动刷新，避免冲掉未写入的草稿。
- 发送 / 清空成功后，面板按 Mac 端语义假定输入框已清空并同步清空编辑框；若目标 App 行为不同，点「刷新」即可校正。
- 「发送」后不会自动再 GET（Mac 回车有 0.35 秒延迟，立刻读可能读到旧内容）。
- 未写入的编辑只保存在面板存活期间（旋转 / 进程重建用 `rememberSaveable` 保留）；若宿主切 tab 时销毁组合，
  未保存的草稿会丢（需要可加 `SaveableStateHolder`）。
- 整块编辑框为空白时「发送」「写入编辑」禁用，避免误发空内容；「清空」「刷新」始终可用。
- 只做了编译与纯逻辑校验，**未在真机 / 模拟器上点按验收**（本 feature 尚未接入 MainActivity）。
- 退格键对齐 iOS BackspaceKey：按下立即删 1 个，按住 400ms 后每 80ms 连删，松手 / 中断即停；主屏键行和完整按键表都支持。
- 快捷短语没有「隐藏但保留」的 enabled 开关（iOS 有），默认空列表，添加的都会显示。

## 验证

```bash
source /Users/lihaisong/tools/android-env.sh
cd apps/android && ./gradlew :app:assembleDebug   # BUILD SUCCESSFUL
```

纯逻辑用编译后的 class + JVM + org.json 跑过 26 项检查（不进仓库）：短语 JSON 往返（中文 / 引号 / 换行 / emoji）、
损坏 / 空输入 → 空列表、缺 id / 重复 id / null / 空白文字修复、22 个键的键名都落在 Mac `Keyboard.keyCodes` 支持的
基础键 + 修饰键内、必含键齐全、`dispatch` 把 20 个 SendKey 送 `onKey`、2 个 InsertText 送 `onText`、`MacInputUiState.busy`。


### 2026-12-25：对齐 iOS PhrasesSettings 操作
- `Phrase` 增加 `enabled`（旧数据默认 true）；主屏只显示 `enabled && text.isNotBlank()`。
- 管理页每行：红色减号删除 / 行内编辑 / 显示开关 / 拖动把手排序；添加短语追加空行（默认隐藏）。
- `PhraseStore.addEmpty()`、`setText()`、`setEnabled()`；空行在重启解码时会被清理。
