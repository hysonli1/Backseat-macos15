# compact iOS 风格主界面（feature/home）

把手机（`< 720dp`）退出极致语音模式后的普通主界面，从 5-tab 原型改成 iOS 单页
（对齐 `apps/Phone/MainView.swift` 的 `mainLayer`）。默认语音模式、`voiceMode` 持久化、
宽屏（`>= 720dp`）tab 壳 / 双栏、审批 bottom sheet、通知深链都保持原有行为。

## 文件

| 文件 | 内容 |
|---|---|
| `CompactHomeScreen.kt` | `CompactHomePage` 枚举；`CompactHomeScreen(state, vm, …)`（接 ViewModel）；`internal CompactHomeContent(…)` 纯展示 / 回调版本（给 Preview 用） |
| `HomeHeader.kt` | header：连接胶囊（`Mac · 前台 App` / `连接中…`）、离开电脑 ↔ 遥控中开关、语音模式胶囊、审批 / 收件箱 / Mac 输入框 / 设置 胶囊入口（审批、收件箱带角标）；`HomeActionChip` 也复用于「添加快捷短语」 |
| `HomeSections.kt` | `HomeStatusCard`（已连接 Mac / 连接断开、Mac 前台、固定输入目标、等待审批、状态、错误）、`HomePhraseCard`（仅非空时显示，两列 `PhraseGrid` +「管理」）、`HomeKeysSection`（`QuickKeysBar` +「所有按键」）、`HomeAllKeysSheet`（`AllKeysPanel` 底部弹层） |
| `HomeTalkBar.kt` | 固定底部紧凑说话条：60dp 胶囊，录音结束有草稿时左右出现清空 / 发送圆形按钮；`Modifier.talkGesture` 按住说话 / 上滑取消；手势状态由 `CompactHomeContent` 提升传入；无权限整条点按授权；读屏可用自定义点击动作开始 / 结束录音 |
| `../talk/RecordingOverlay.kt` | 普通说话条按住时的全屏遮罩（对应 iOS `RecordingOverlay`）：波形 + 计时卡片、上滑进度环与取消圈、底部「松开 结束 / 手指在上方」面板；不消费触摸，滑回仍可继续说话 |
| `CompactSubpage.kt` | compact 全屏子页外壳：左上返回圆钮 + 居中标题，自己处理状态栏 / 导航栏 / IME 安全区；内容填满剩余高度 |
| `HomeIcons.kt` | Canvas 自绘图标（波形 / 收件箱 / 滑杆 / 麦克风 / 行走的人 / 返回），不引入 `material-icons-extended` |
| `HomePreviews.kt` | 3 个 `@Preview`（浅色有短语并等待审批 / 深色 / 离线 + 无短语），不读写 SharedPreferences、不联网 |

## 页面结构（compact 且非语音模式）

```
header（连接胶囊 · 离开电脑/遥控中 · 语音模式 ｜ 审批 · 收件箱 · Mac 输入框 · 设置）
  → 状态卡（已连接 Mac / 连接断开 · Mac 前台 · 审批数 · 最近状态 / 错误）
  → [InboxBanner（收件箱非空时）]
  → 内嵌可交互触控板卡片：标题「触控板」+「全屏」；触控区 / WebSocket 状态 / 最近操作 / 左键·右键
  → [快捷短语卡（有短语时）：「管理」→ PhraseEditDialog]
  → 常用键行（， / ⌘⏎ / 换行 / 退格 / 回车）+「所有按键」→ AllKeysPanel 底部弹层
  → [「添加快捷短语」（无短语时）→ PhraseEditDialog]
固定底部：紧凑说话条（按住说话 / 松开结束 / 松开取消 / 正在发送…；有草稿时左右清空 / 发送圆钮）
按住时：全屏 RecordingOverlay（暗色遮罩 + 波形/计时 + 上滑取消圈 + 底部提示；上滑过 150dp 进入「松开 取消」）
```

整个内容区在 `verticalScroll` 里；底部说话条不随内容滚动，根容器 `statusBarsPadding() +
imePadding() + navigationBarsPadding()`，不会被状态栏 / 导航栏 / IME 遮挡。内嵌触控板卡片高度固定
364dp（`TrackpadScreen` 嵌入模式需要有界高度）；触控区消费自己的手势，页面其余区域可滑动。

## 入口映射（不丢已有能力）

| 能力 | 入口 | 复用组件 |
|---|---|---|
| 极致语音模式 | header「语音模式」胶囊 → `setVoiceMode(true)`（持久化） | 原有 `VoiceModeScreen`（默认仍直接显示） |
| 审批 | 自动 bottom sheet；header「审批」胶囊 → `CompactHomePage.APPROVALS` 子页（含离开电脑模式开关、待审批卡片、空态） | 原有 `ApprovalsTab` / `ApprovalCard` / `ApprovalBottomSheet` |
| 收件箱 | header「收件箱」胶囊（角标 = 队列数）、`InboxBanner` → `CompactHomePage.INBOX` 子页 | 原有 `InboxPanel`、`InboxBanner`、`rememberInboxStore` |
| Mac 输入框同步 | header「Mac 输入框」胶囊 → `CompactHomePage.MAC_INPUT` 子页（滚动 + IME） | 原有 `MacInputSyncPanel` |
| 设置（外观 / 灵敏度 / 触觉 / 三四指 / 目标 App / 离开电脑 / 麦克风测试 / 解除配对） | header「设置」胶囊 → `CompactHomePage.SETTINGS` 子页；目标 App 走 iOS Picker 菜单，麦克风测试走 iOS 风格页面 | 原有 `SettingsTab`、`TargetPickerMenu`、`MicTestScreen` |
| 快捷短语管理 / 编辑 | 短语卡「管理」或空态「添加快捷短语」→ `PhraseEditDialog`（全屏 iOS 风格管理页：行内编辑 / ↑↓ 排序 / 删除 / 添加） | 原有 `PhraseStore`、`PhraseGrid`、`PhraseEditDialog` |
| 所有按键 | 常用键行右上方「所有按键」→ 底部弹层 `AllKeysPanel`（分组网格，可连续点） | 原有 `AllKeysPanel`、`QuickKeysBar`、`KeyCatalog` |
| 内嵌 / 全屏触控板 | 首页卡片（可交互，含左 / 右键兜底）；卡片右上角「全屏」→ `CompactHomePage.TRACKPAD` 子页 | 原有 `TrackpadScreen`（`embedded = true` / `showHeader = false`） |
| 按住说话 / 上滑取消 | 底部紧凑说话条 | 原有 `Modifier.talkGesture`、`TalkGestureState`、`rememberTalkGestureState`、`BackseatViewModel.startTalk/stopTalk/cancelTalk` |

## 复用与 compact 改动

- **`TrackpadScreen` 新增可选项（默认值保持原样，现有调用不受影响）**：
  - `embedded: Boolean = false`：卡片外观（`backseatColors.card` 底 + 细线、`pad` 色触控区、自绘点阵）、
    标题行「触控板 + 全屏」、精简 WebSocket 状态与手势提示、隐藏地址 / 当前设置 / 长说明、按钮 44dp、触控区最小 180dp；
    `onExpand` 非空时显示「全屏」入口。WebSocket、设置读取、手势检测与按钮回调完全同一套实现。
  - `onExpand: (() -> Unit)? = null`：嵌入模式的全屏入口回调。
  - `showHeader: Boolean = true`：只有「全屏触控板」子页传 `false`（标题由 `CompactSubpage` 提供），其余与默认全屏一致。
- **`MainActivity`**：
  - `MainScreen` 外层 `BoxWithConstraints`，用 `BackseatBreakpoints.modeFor(maxWidth)` 复用同一套断点；
    `COMPACT` 且 !voiceMode 走 `CompactHomeScreen` / `CompactSubpage`，否则走原 `Scaffold + BackseatAdaptiveLayout`（宽屏代码未改）。
  - `compactPage`（`rememberSaveable`）与宽屏 `tab` 双向同步：`openCompactPage` 同步 tab；
    `LaunchedEffect(compact, tab)` 在旋到 compact 时按 tab 反推页面（`MAC_INPUT` 无对应 tab，保持）。
  - 审批 sheet 条件改为 `!approvalsPageShowing`：compact 普通模式看审批子页时不重复弹；语音模式、其他页仍自动浮出。
  - 深链 `EXTRA_OPEN_TAB=approvals`：compact 普通模式直接进审批子页；`voiceMode=true` 时保留语音页 + 审批 sheet，
    退出语音后落在审批子页。
  - 新增 `BackHandler(enabled = showMicTest)` 关闭麦克风测试页；compact 子页 `BackHandler` 返回首页并 `tab=TALK`。

## 与现有冒烟脚本（`scripts/android-smoke.sh`）

首屏保留了基础冒烟脚本的文本锚点（独立文本节点）：`语音`（底部状态行标签）、`触控板`（卡片标题）、
`审批` / `收件箱` / `设置`（header 胶囊）、`按住说话`（说话条）、`已连接 Mac`（状态卡）、`语音模式`（header 入口，结束后恢复语音模式用）。
因此基础 `android-smoke.sh`（自动退出语音 → 检查 → 恢复）在新单页上仍可过；但 `--walk-tabs` 依赖点击 5 个 tab，
新单页没有 tab，需由 Lead 更新脚本（`scripts/` 不在本 feature 的写入范围）。

## 已知限制

- 子页（设置 / 审批 / 收件箱 / Mac 输入框 / 全屏触控板）用 `when` 切换，离开视口的首页内部状态
  （滚动位置、短语编辑等等）不保留；`compactPage`、`tab`、`rightTab` 与 VM 数据保留。
- 触控板卡片的「全屏」是独立的紧凑子页（`TrackpadScreen(showHeader=false)`），不是 iOS 的浮层全屏。
- 内嵌触控板在首页离开组合（切到子页 / 语音模式 / 宽屏）时会关闭 WebSocket，返回时重连（与全屏页离开重建一致）。
- 未新增单元测试（布局 / 手势属 instrumented 范畴，沿用现有 70 个 JVM 单测与真机手工验证）。

## 验证（2026-12-24，Xiaomi 23078RKD5C / Android 16 / 1220×2712 / 已配对 Mac `192.168.8.47:8787`）

- `./gradlew :app:assembleDebug :app:testDebugUnitTest` → **BUILD SUCCESSFUL**；8 个测试类 70 用例全过。
- `scripts/android-smoke.sh --skip-install`：在主界面（`voiceMode=false`）→ **exit 0**；
  先点 header「语音模式」进入语音页再跑 → 自动退出语音 → 检查五锚点 + 按住说话 + 已连接 Mac → 恢复语音模式 → **exit 0**。
- 真机核对：退出语音后新单页；header / 状态卡 / 内嵌触控板（WebSocket 8788 已连接）/ 常用键 / 添加快捷短语 / 底部说话条；
  「审批」（待审批 · 离开电脑模式 · 暂无待审批）、「收件箱」（灵感收件箱 · InboxPanel）、「设置」（外观 / 触控与反馈 / …）、
  「Mac 输入框」（Mac 输入框同步面板）、「全屏」（全屏触控板 + WebSocket 状态）、「所有按键」底部弹层（23 键）、
  「添加快捷短语」对话框（取消不写数据）；底部说话条上滑取消 → 状态「已取消」（状态卡 + 说话条）。
- 深链：compact 普通模式 `--es dev.backseat.android.extra.OPEN_TAB approvals` + `FLAG_ACTIVITY_SINGLE_TOP`
  → 审批子页；语音模式收到深链保持语音页，退出语音后落审批子页（PendingIntent 用 NEW_TASK|CLEAR_TOP|SINGLE_TOP，与此一致）。
- 审批 bottom sheet：本机 loopback `POST http://127.0.0.1:8787/hook/PermissionRequest` 模拟一条 pending
  （Bash `echo backseat-home-sheet-check`，遥控模式已开）→ compact 首页自动浮出「Claude Code 审批 / 待审批 1」弹层
  （拒绝 / 允许 / 交回电脑）→ 真机点「拒绝」→ 弹层消失、首页状态「已拒绝：运行命令」、hook 返回 `behavior=deny`。
- 旋转：竖屏新单页 ↔ 横屏（904dp → MEDIUM）原侧栏 + Voice tab；在「设置」子页旋转 → 宽屏设置 tab / 旋回仍是 compact 设置子页。
- 深浅主题：设置里切深色后首页 / 触控板 / 图标配色正常，已切回「跟随系统」；旋转系统设置、`voice_mode=false`、`theme_mode=SYSTEM` 已还原。
