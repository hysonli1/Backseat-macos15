# Backseat Android 移植任务拆解

> 基线日期：2026-12-24  
> 目标：把 Backseat 的 iPhone 端能力尽量移植到 Android 手机 + 平板（同一 APK，自适应布局），连接现有的 Mac 端 Backseat。

## 0. 当前状态

### 已跑通（原型 `/apps/android`）

- Kotlin + Jetpack Compose 单 Activity 工程；AGP 8.7.3、Kotlin 2.0.21、Gradle 8.11.1、JDK 21。
- `minSdk 26`，`targetSdk/compileSdk 35`。
- 手动填 Mac 地址 + 端口 + 4 位配对码；也支持“已有 token”直接连接（原型里方便测试）。
- 配对成功后保存 host/port/token；`/api/state` 每 2 秒轮询，显示连接状态、Mac 前台 App、待审批数量。
- 按住说话：`AudioRecord` 16kHz / mono / PCM16 → `/api/mic/start` → `/api/mic/chunk?seq=` → `/api/mic/end`。
- 常用键：回车、退格、Esc、Tab（`/api/key`）。
- 文字输入：把文本发送到 Mac 当前输入框（`/api/prompt`）。
- 已编译出 debug APK：`apps/android/app/build/outputs/apk/debug/app-debug.apk`。

### 真机验证（2026-12-24，Xiaomi 23078RKD5C / Android 16 / API 36）

- 安装成功；小米需在开发者选项打开 **USB 安装**，并确认 `USB 安装管理` 的“已禁止…”列表里没有 Backseat。
- 用已有 token 连接 `192.168.8.47:8787` 成功，主页正确显示 Mac 前台 App。
- 清除 App 数据后，用 Mac 菜单里的 4 位配对码重新配对成功，token 正常保存。
- **按住说话验证通过**：手机麦克风采集 → 16 kHz PCM 分片 → Mac 微信输入法，在 TextEdit 中识别出“语音测试：请把这段话变成文字，这是安卓手机语音”。
- 回车、退格按键在 Mac TextEdit 生效；`/api/prompt` 把手机输入的 `hello android` 输入到 TextEdit。
- （第一版验证时）mDNS 发现还没做；随后在第一波并行中完成，见下。

### 第一波并行/集成（2026-12-24 晚）

- **P0 完成**：`data/BackseatApi.kt`、`data/Models.kt`、`audio/VoiceSession.kt` 已分包；`BackseatApi` 已覆盖 HTTP 8787 的全部现有接口（含审批、目标 App、输入框、鼠标/滚动/点击、离开电脑模式）；WebSocket 8788 仍待 T3.7。
- **触控板 v1**：`feature/trackpad/`（trackpad 子代理）提供 `TrackpadScreen`，支持单指移动、单击/双击/三击、两指滚动、两指轻点右键、左/右键兜底按钮；HTTP 无 down/up，拖拽/缩放未做。已接入「触控板」页；真机单指滑动显示了「最近操作：移动指针」；点击/多指手势尚未在真机逐项验收。
- **发现与目标 App**：`data/Discovery.kt` + `feature/target/TargetPicker.kt`（discovery 子代理）；已接入配对页「搜索同一 Wi-Fi 的 Mac」，测试成功发现 `lihaisongdeMacBook-Pro` → `192.168.8.47:8787`；目标 App 对话框能加载 Mac 应用列表；选择 App 尚未在真机切换验证。
- **审批 UI**：`feature/approvals/`（approvals 子代理）提供 `ApprovalsSection`、高风险警示、允许/拒绝/交回电脑；已接入「审批」页；真实 pending 卡片与拒绝流程在第二波补齐验证（见下）。
- **主界面**：新增「语音 / 触控板 / 审批 / 设置」四个 tab，第二波再加入「收件箱」；手机为底部 tab，宽度 ≥ 720dp 时显示左侧 tab 栏；设置页包含目标 App、离开电脑模式、解除配对；配对页调用了 mDNS 发现。

### 第二波并行/集成（2026-12-24 晚）

- **触控板 v2**：`data/InputSocket.kt` + `feature/trackpad/`（ws-input 子代理）已接入 WebSocket 8788（hello 鉴权、退避重连、HTTP 回退），新增长按 0.45s 拖拽（down/up）、双指捏合 zoom、松手 fling。真机确认 `WebSocket 已连接（端口 8788）`，单指滑动显示「最近操作：移动指针」；拖拽/缩放/惯性尚未在真机逐项验收。
- **按键/短语/输入框**：`feature/keys/`（keys-input 子代理）已接入 TalkTab：`KeysSection`（常用键 + 所有按键展开）、`PhraseSection`（SharedPreferences 持久化、管理对话框）、`MacInputSyncPanel`（`/api/input` 读取、编辑、写入、发送、清空）。真机看到完整常用键和「Mac 输入框」已读取；逐键/输入框写回/短语发送尚未逐项验收。
- **语音增强**：`feature/talk/TalkGesture` 上滑取消已接到 TalkTab；真机「按住说话 → 上滑松手」显示「已取消」，不发送；普通按住松手仍显示「已发送」。`MicTestScreen` 接到设置页「打开麦克风测试」；页面能打开并显示权限/电平/完整说明，实际录音测试尚未点。
- **收件箱**：`feature/inbox/`（inbox 子代理）已接入「收件箱」tab；真机手动添加 `hello inbox` 成功持久化，随后删除并清空队列。系统语音识别 `SpeechRecognizer` 尚未真机录音验证。
- **真实审批验证**：从本机发一个模拟 `PermissionRequest`（Bash / `git push origin main`），手机收到 1 条 pending，显示高风险红色卡片；点「拒绝」后 Mac hook 收到 `decision.behavior = deny`，手机队列清空，Mac pending 归 0。
- 当前共有 tab：语音 / 触控板 / 审批 / 收件箱 / 设置（手机底部 5 个 tab）；宽屏仍为左侧栏。

### 第三波并行/集成（2026-12-24 晚）

- **设置与主题**：`data/AppSettings.kt` + `ui/theme/`（settings 子代理）已接根主题和设置页：外观（跟随系统/浅色/深色）、触觉反馈、鼠标/滚动灵敏度、三指/四指动作、目标 App 都持久化到 `backseat_settings`。真机已切换浅色 → 深色，深色（近黑背景 + 珊瑚橙）生效。当前只有 `themeMode` 被 UI 消费；灵敏度、三/四指、触觉开关、目标 App 存储值尚未接入触控板/Talk/目标切换（目标 App 选择同时写这个存储）。
- **后台语音前台服务**：`service/VoiceForegroundService.kt` + Manifest 权限；按住说话真正开始采集后启动前台服务，通知含「结束并发送 / 取消 / 打开 Backseat」；真机按住说话中验证服务 `isForeground=true`、`types=0x80`（microphone）、通知 ID 1001、3 个动作；松手后服务停止。修复了快速点按导致 `ForegroundServiceDidNotStartInTimeException` 的 race：服务改为在录音开始后启动，并用 `startService` 取代 `startForegroundService`。快速点按后 PID 不变、未再崩溃。
- **审批通知/磁贴**：`feature/notifications/` 已接轮询：真实 pending `git push origin main` 时生成高优先级「⚠ 高风险审批 · chat」通知，带 允许/拒绝/交回电脑 动作；通知内点按动作尚未真机点过（App 内审批拒绝已验证）。点击通知深链切 tab 还没接。快捷设置磁贴（打开 App）已编译，尚未在设置面板实际添加测试。
- **自动化测试**：`app/src/test` 8 个测试类、70 个 JUnit 用例全部通过（`./gradlew :app:testDebugUnitTest`）；`scripts/android-smoke.sh` 支持安装/冷启动/关键文本/tab 遍历，QA 子代理已在真机跑通默认和 `--walk-tabs`。新增 `TESTING.md`。
- 深色主题切换测试后手机 USB 暂时掉线，主题模式可能仍停在「深色」；可在设置 → 外观改回「跟随系统」。

### 第四波并行/集成（2026-12-24 晚）

- **平板/宽屏**：`ui/responsive/BackseatResponsiveLayout.kt` + MainActivity 重构（tablet-ui 子代理）：`<720dp` 手机底部 5 tab；`720–999dp` 左侧 5 tab 栏 + 单内容；`>=1000dp` 真正双栏——左栏固定语音/状态/说话/按键/短语/Mac 输入框，右栏为触控板/审批/收件箱/设置次级 tab（当前 tab 为语音时默认触控板），各栏独立滚动；`rememberSaveable` 保留 tab 状态。通知点击深链（`EXTRA_OPEN_TAB == approvals` / `EXTRA_APPROVAL_ID`）切审批 tab 已接入 `onCreate`/`onNewIntent`。**未真机/平板验证**（手机 USB 未连接），仅编译通过。
- **设置接入触控板**：`feature/trackpad/`（settings-wire 子代理）读取 `AppSettings`：鼠标/滚动灵敏度实时作用于手势，触觉开关作用于落指/点击/拖拽中断/三指四指反馈；新增三/四指轻扫：`MultiFingerAction` SPACES/PAGES 通过 WS `open`（仅 Mission Control/Apps）或 key/`/api/key`，OFF 不动作；WS 断开时 key 回退 HTTP、open 报可读错误。保留 v2 单/双指、拖拽、缩放、fling。未真机验证多指。
- **极致语音模式**：`feature/voicemode/`（voice-mode 子代理）提供 `VoiceModeScreen`：极简顶部连接/前台 App/退出，底部 52% 高度大按住说话按钮，上滑取消区（进度/取消确认）、录音计时/波形、已发送/错误卡；宽屏双栏式排版；复用 `Modifier.talkGesture` 与 `onCancelTalk`。MainActivity 顶栏新增「语音模式」入口；系统返回键退出语音页。**未真机验证**。
- **应用图标**：新增珊瑚橙底 + 白色麦克风 adaptive launcher icon（`res/mipmap-anydpi-v26/ic_launcher.xml`、`res/drawable/ic_launcher_foreground.xml`、`res/values/colors.xml`），Manifest 设置 `android:icon/roundIcon`。
- 测试：`./gradlew :app:assembleDebug :app:testDebugUnitTest` 通过（8 类 70 用例）。
- **第四波真机验证（Xiaomi 23078RKD5C / Android 16）**：顶栏「语音模式」进入全屏页成功；按住说话显示「已发送」，上滑松手显示「已取消 / 这一轮没有发送到 Mac」，系统返回退出语音模式；手机横屏（904dp）显示 MEDIUM 左侧 tab 栏；临时 `wm density 320` 模拟宽屏（约 1356dp）时出现真正双栏——左语音/按键、右触控板 tab，验证后已恢复 density 480 与竖屏。真机平板、三/四指触控、灵敏度/触觉效果、通知深链、图标外观仍待验收。
- **第四波手机补充验证（同机）**：
  - 应用图标：应用信息页显示珊瑚橙底白色麦克风 adaptive 图标。
  - 快捷设置磁贴：`cmd statusbar add-tile` 添加后出现在首格「Backseat」；`click-tile` 打开 MainActivity；随后 `remove-tile` 恢复原磁贴列表。
  - 通知深链：创建 `ls -la` 审批，通知点击后 App 落在「审批」tab（待审批 1），带卡片；随后拒绝并清空。
  - 通知内联动作：用 app UID 向 `ApprovalActionReceiver` 发送与通知 PendingIntent 相同的显式广播（`--user 0`），日志 `已通过通知提交审批：decision=deny`，Mac hook 返回 `behavior: deny`（未直接点通知展开按钮）。
  - 鼠标灵敏度：滑块设 2.4 后相同滑动使 Mac 指针增量由约 166×127 px 增至 361×289 px；恢复 1.5 并核对 prefs。
  - 触觉反馈：开启时点击触控板，`dumpsys vibrator_manager` 出现 dev.backseat.android 的 TOUCH HEAVY_CLICK 记录。
  - 仍未真机验证：三/四指轻扫与双指滚动（adb 单指注入无法覆盖）、真实平板、通知按钮的直接点击、后台/息屏说话。

### 第五波 iOS 流程对齐（2026-12-24 晚）

- **默认进入极致语音模式**：`AppSettingsState.voiceMode`（`voice_mode`，默认 `true`）对齐 iOS `@AppStorage("voiceMode")`；进入/退出极致语音模式分别持久化，`onExit` 与系统返回键都会记住普通模式。真机验证：冷启动直接进入语音页 → 返回退出后杀掉重开仍是 5-tab 主界面 → 点顶栏「语音模式」后杀掉重开又回到语音页。
- **审批底部弹层**：`ApprovalBottomSheet` 在存在 pending 时自动浮在语音页或任意非「审批」tab 上（对齐 iOS `.sheet`），含待审批数量、工具/项目/命令、高风险提示、拒绝/允许/交回电脑、错误提示；下拉可暂收起（`dismissedApprovalId`），在「审批」tab 内不重复弹出。真机 `rm -rf /tmp/demo-only` pending 时语音页上弹出，点拒绝后 Mac hook 返回 `deny`、弹层消失、语音页显示「已拒绝」。
- **通知点击与语音页**：点击审批通知不再退出语音模式，直接显示底部审批弹层（新深链行为已在语音页验证）。
- **冒烟脚本**：`android-smoke.sh` 现在会识别「退出语音模式」→ 检查 5-tab → 结束时点「语音模式」恢复；`--skip-install --walk-tabs` 真机 exit 0。
- 说明：退出语音后的普通主界面仍是 5-tab 原型，还没有改成 iOS 的单页（header + 内嵌触控板）；本轮只完成了默认进入语音模式与审批弹层。

### 第六波 compact iOS 风格单页（2026-12-24 晚）

- **手机普通模式单页**（`<720dp` 且非极致语音模式）：新增 `feature/home/`，MainActivity 用 `compactPage` 路由。5 个底部 tab 消失，改为：header（连接胶囊 `Mac · 前台 App`、离开电脑/遥控中、语音模式；审批/收件箱/Mac 输入框/设置胶囊）→ 状态卡 → 收件箱 banner → **内嵌可交互触控板卡片**（`TrackpadScreen(embedded=true, onExpand=...)`，含全屏入口、WS 状态、最近操作、左右键）→ 快捷短语卡（非空时，两列 + 管理；空时「添加快捷短语」）→ 常用键行 +「所有按键」底部弹层 → 固定底部紧凑说话条（按住说话/上滑取消/状态）。各子页用 `CompactSubpage`（返回圆钮 + 居中标题）复用现有面板：审批、收件箱、Mac 输入框同步、设置、全屏触控板。语序与 iPhone 主屏基本一致；设置/短语/输入框等 Android 额外能力保留入口。
- **响应式/回归**：宽屏 `720–999dp` 侧栏与 `>=1000dp` 双栏仍走原 Scaffold；compact 与宽屏 tab 双向同步。深链在 compact 普通模式直接进审批子页；语音模式仍保留语音页 + 审批 sheet，退出后落审批子页。默认语音模式、voiceMode 持久化、审批 bottom sheet、应用图标保留。`TrackpadScreen` 新增 `embedded/onExpand/showHeader` 可选参数，默认行为不变。
- **真机验证（Xiaomi 23078RKD5C / Android 16）**：新单页外观（浅/深色）、内嵌触控板可交互、WS 8788 已连接；审批/收件箱/设置/Mac 输入框/全屏触控板子页与返回、所有按键弹层、添加快捷短语对话框、底部说话条上滑取消「已取消」；审批 pending 自动浮层拒绝 → hook deny；竖屏 ↔ 横屏 904dp 侧栏互转保留子页；通知深链（compact → 审批子页；语音页 → 语音 + 审批 sheet）；`./gradlew :app:assembleDebug :app:testDebugUnitTest` 通过（70 用例）。
- **冒烟脚本**：`--walk-tabs` 在 compact 新单页改为依次进入审批/收件箱/Mac 输入框/设置/全屏触控板子页并返回；宽屏仍走 5 tab。基础 `--skip-install --walk-tabs` 与语音模式自动退出/恢复均真机通过。
- 说明：设置页本身仍是旧的 Material 卡片布局（复用在子页内），内嵌触控板离开首页会关 WS 回来重连；子页切回首页滚动位置不保留；真实平板仍待验证。

### 第七波设置页小步对齐（2026-12-24 晚）

- 设置页新增 iOS「快捷操作」对应的 **快捷短语** 卡片：显示短语数量/空态，右侧「管理」打开现有 `PhraseEditDialog`（增删改/排序）；与手机单页的「管理」共用同一套 PhraseStore 偏好。手机真机验证：设置子页能看到「快捷短语 / 还没有快捷短语，添加后会在主屏显示 / 管理」，点开「管理快捷短语」对话框，取消后返回单页。
- 设置页底部过时说明「触控板第一版走 HTTP，按住拖拽/缩放待 WebSocket」改为「触控板 WebSocket 8788（断线自动回退 HTTP）」。
- iPhone 实机参考：USB 能识别 `idevice_id`，但 `idevicescreenshot` 报缺少 Developer Disk Image（screenshotr Invalid service），iPhone 镜像不可用；桌面 Computer Use 也缺 Accessibility/Screen Recording 权限，因此未能截取 iOS 实机界面，继续按 `apps/Phone/*.swift` 源码对齐。
- **release 构建准备**：`app/build.gradle.kts` 增加可选的 `keystore.properties` 读取（有则创建 release signingConfig，没有仍可生成 unsigned APK）；新增 [keystore.properties.example](apps/android/keystore.properties.example)，`.gitignore` 忽略 `keystore.properties` / `*.jks` / `*.keystore`。`./gradlew :app:assembleRelease` 已构建成功，产出 7.0MB `app-release-unsigned.apk`（尚未配置正式签名密钥；`versionName` 仍 0.1.0-prototype）。
- **iOS 模拟器准备（进行中）**：安装本地 XcodeGen 2.49.1（/private/tmp，不污染系统），生成 `apps/Backseat.xcodeproj`；`xcodebuild -downloadPlatform iOS` 正在下载 iOS 18.6 Simulator runtime（8.86GB，约 18%）；下载完成后创建模拟器、编译 iOS App、用临时预览副本（自动配对）跑起来并用 `simctl` 截图。
- **设置页顺序对齐 iOS**：参考 `SettingsPage` 把设置页重排为：外观 → 快捷短语 → 目标 App → 触控与反馈 → 连接状态卡 → 离开电脑 → 麦克风测试 → 连接/解除配对 → 版本说明；真机确认首屏现在是外观 / 快捷短语 / 目标 App / 触控与反馈。单元测试 8 类 70 用例通过。
- **审批 bottom sheet 继续 iOS 化**：不再复用 Material `ApprovalCard` 作为弹层内容，改为 iOS `ApprovalSheet` 样式——44dp 工具图标块（Bash `>_` / 编辑 / 网页 / 其他）、`Claude 想${title}` + project、>1 条时「还有 N 个」胶囊、等宽字体命令框（最高 130dp 可滚）、高风险警示、104dp「拒绝」+ 全宽「✓ 允许」+「在电脑上处理」、1.5 秒本地提交锁、断网/错误提示。审批页/子页仍用原 `ApprovalCard`。编译与 70 单测通过；**因手机 USB 在安装前后掉线，新的弹层样式尚未真机复验**。

### 第八波 iOS 模拟器实机对照（2026-12-25 凌晨）

- **iOS 模拟器终于可用**：Xcode 16.4 的 `xcodebuild -downloadPlatform iOS` 下载 iOS 18.6（22G86）到 99.9% 后报 `not having an extractor`，未注册 runtime。后用 `ipsw ota extract --key-val <ArchiveDecryptionKey>` 解包用户下载的 `.aar`，再 `xcrun simctl runtime add .../043-18670-100.dmg` 成功；`simctl list runtimes` 显示 `iOS 18.6 (22G86) Ready`。
- **预览构建**：临时副本 `/Users/lihaisong/Downloads/backseat-ios-preview`（不修改仓库 iOS 源码）：跳过配对页、用 `BACKSEAT_PREVIEW_TOKEN` 自动 adopt 当前 Mac token；去掉 Watch 依赖（本机无 watchOS runtime）；将依赖 iOS 26 `SpeechTranscriber/SpeechAnalyzer` 的 `PhoneTranscriber` 在临时副本中替换为 unavailable 桩（Xcode 16.4 SDK 无该 API）。`xcodebuild` 对 iPhone 16 / iOS 18.6 模拟器构建成功，`simctl install/launch` 运行正常。
- **模拟器**：iPhone 16（`467A7525-1E3C-40E0-BCC6-9FAE35D8140B`）headless 启动，未打开 Simulator 窗口，未改 Mac 桌面布局。截图文件：`/private/tmp/ios-home2.png`（主屏）、`/private/tmp/ios-settings.png`（设置）、`/private/tmp/ios-voice.png`（语音模式）。
- **实际 iOS UI 与 Android 的主要差异**（对照 SwiftUI 源码）：
  - iOS 默认 **Dark**（Info.plist `UIUserInterfaceStyle=Dark`），Android 默认跟随系统（当前平板/手机为浅色）；iOS 主页状态卡显示 Claude 状态「空闲 / 工作中 / 完成 / 等你回复」+ body，Android 目前只显示「已连接 Mac / 地址 / 前台 App」（`/api/state` 的 `sessions/events` 尚未被 Android ViewModel 消费）。
  - iOS header 是连接胶囊 + 离开电脑/遥控中 + 两个圆形图标按钮（波形=语音模式、滑杆=设置）；Android 是语音模式文字胶囊 + 第二行 审批/收件箱/Mac 输入框/设置 胶囊（Android 额外能力入口，功能未丢）。
  - iOS 语音模式是「切换模式」+ 电脑输入框预览卡 + 常用键行 + 大按钮 + 底部清空/发送；Android VoiceModeScreen 更极简，暂无输入框预览/键行/清空发送（Android 额外保留了「离开电脑模式」徽标）。
  - 设置页顺序已基本对齐；iOS 使用系统 grouped Form（纯黑背景、分组行），Android 仍是圆角卡片（内容一致：外观 / 快捷短语 / 目标 App / 鼠标灵敏度 / 三指 / 四指 / 连接）。
  - iOS 主页内嵌触控板无左右键与「最近操作」行；Android 为兼顾旧功能保留。
- **未动**：Android 平板系统设置/桌面布局（仅 APK 测试，旋转测试已恢复原 `user_rotation=1`、`accelerometer_rotation=1`）；iOS 源码仓库未改；预览副本与下载文件留在 Downloads。

### 第九波按真实 iOS UI 调 Android 手机

- **Claude 状态卡**：`AppUiState` 新增 `workingProject / workingSince / lastKind / lastProject / lastBody`；`BackseatViewModel` 在两个 `/api/state` 成功分支里解析 `sessions`（working 项目/since）与 `events` 最后一条 done/idle；`HomeStatusCard` 改为 iOS `StatusCard` 语义：未连接「正在连接 Mac」、working「工作中」、done「完成」、idle「等你回复」、否则「空闲」+ 项目名 + 最新 body（有当前固定目标 App 时保留「输入到」）。为了兼容旧冒烟脚本，卡片右上角仍保留小字「已连接 Mac / 连接断开」。真机标题显示「空闲」。
- **Header 对齐 iOS**：手机单页 header 第一行改为连接胶囊 + 离开电脑/遥控中 + **两个圆形图标按钮**（波形=语音模式、滑杆=设置），带 `contentDescription`；第二行只剩 Android 额外的 审批 / 收件箱 / Mac 输入框 胶囊。`android-smoke.sh` 的 `find_tab_node` 同步支持 `content-desc`，并为 compact 子页入口增加首次 tap 丢失后的重试；`--skip-launch --walk-tabs` 真机通过。
- **默认外观改深色**：`AppSettings.DEFAULT_THEME_MODE` 从 `SYSTEM` 改为 `DARK`（对齐 iOS Info.plist 强制 Dark），已有用户保存的偏好不受影响；当前手机已通过设置切到 DARK，真机查看深色单页与 iOS 主屏一致度明显提高（仍是 Android 多出的审批/收件箱/Mac 输入框入口）。
- 验证：`./gradlew :app:testDebugUnitTest` 通过（8 类 70 用例）；真机 smoke 通过；手机截图 `/private/tmp/phone-home-dark.png`。
- 仍待对齐：iOS VoiceMode 有「电脑输入框」预览、常用键行、底部清空/发送；Android 更极简；iOS header 没有第二行额外入口；iOS 内嵌触控板无左右键/最近操作行（Android 保留）；iOS 设置是纯黑 grouped Form（Android 为圆角卡片）。

### 第十波「所有按键」展开态对齐（方案 B）

- **真实 iOS 参考**：截取 `/private/tmp/ios-allkeys.png`。iOS `AllKeysPanel` 不是全高 bottom sheet，而是浮在触控板上方、右下角的 4×3 小网格（回车/esc/tab/空格、方向键、句号、1/2/3），无标题/无分组/无「完成」；触发键是常用键行第 5 个键盘图标按钮（展开时橙色填充），点外面收起，面板可连续点。
- **Android 方案 B**：`HomeKeysSection` 移除「按键」标题行与小胶囊，常用键行改为 5 个紧凑键帽：`， / ⌘⏎ / 换行 / 退格 / 键盘图标（所有按键）`。最后一键用 `DropdownMenu` 弹出浮动面板（圆角 26dp、阴影、无标题）：前 3 行 = iOS 12 键；分隔线后两行保留 Android 额外 6 键（Shift+Tab、⌘A、⌘C、⌘V、⌃C、4）。去掉了全高 `ModalBottomSheet`/`HomeAllKeysSheet` 路径。
- **验证（Xiaomi 23078RKD5C / Android 16，深色）**：旧构建 307f81b 已先确认工作树干净并推送；新构建安装后截图 `/private/tmp/phone-allkeys-open.png` 显示 5 键行、橙色高亮键盘键、浮动 4 列面板 + 额外两行；点外面收起（首次 tap 偶发丢失是设备/ADB 渲染问题，第二次生效）；`./gradlew :app:testDebugUnitTest` 70 用例通过；手机 smoke `--skip-install --walk-tabs` 通过。
- 说明：为让小屏容纳 18 键，面板比 iOS 的 12 键高两行（用户选择的方案 B）；`shift-tab` 用 `⇧⇥` 文本；安全起见没有在 DSH 当前前台窗口实际发送按键。

### 尚未开始 / 下一步

- 真机待验收：第四波平板双栏/旋转、极致语音模式入口与手势、三/四指触控、灵敏度/触觉实际效果、通知点击深链、应用图标；以及前几波待验收项（拖拽/缩放/惯性、逐键、输入框写回、短语发送、离线语音、麦克风测试录音、目标 App 切换、后台/息屏说话、通知内联动作、磁贴）。
- iOS 视觉对齐：手机普通模式已改单页；设置页 / 审批弹层 / 触控板样式还可以继续向 iOS 靠拢（目前仍复用 Material 卡片）。
- 断线重连细节、通知内联动作、快捷设置磁贴真机添加、发布签名配置、更多 Robolectric/Compose 仪器测试还没做。

## 1. 移植边界

**可以直接移植/对齐 iPhone 端：**

| iPhone 功能 | Android 对应 |
|---|---|
| 手动填 Mac 地址 + 4 位配对码、token 鉴权 | 同一 HTTP 协议，手动地址 + NsdManager mDNS 发现 |
| 按住说话、上滑取消、松手结束 | 触屏按压手势 + AudioRecord 流式上传 |
| 输入法模式（Mac 微信输入法） / Mac 内置识别 | 完全沿用 Mac 端 `/api/mic/*` 协议，Android 不做识别 |
| 常用键、全按键面板、清空/发送、快捷短语 | Compose 按键区 + `/api/key`、`/api/prompt`、`/api/input` |
| 触控板移动、单击/双击/右键、拖拽、滚动、缩放 | `/api/mouse`、`/api/click`、`/api/scroll`；低延迟优先走 WebSocket 8788 |
| Claude Code 审批、高风险提示、离开电脑模式 | `/api/state` 的 pending + `/api/approval` + `/api/mode` |
| 目标 App 选择（跟随前台 / 固定 App） | `/api/apps` + `/api/target` |
| 灵感收件箱（离线说话，连上后发送） | Android `SpeechRecognizer`（以设备支持为准）+ 本地队列 |
| 极简语音模式、深浅外观、快捷短语、震动反馈、麦克风测试 | Compose 页面 + DataStore/SharedPreferences + 触觉反馈 |
| 手机侧键/控制中心/锁屏/灵动岛 | Android 通知动作、常驻通知、快捷设置磁贴、桌面快捷方式、前台服务（能力不完全等价） |

**不能直接等价移植：**

- Apple Watch、iPhone 侧键、Dynamic Island、iOS 控制中心/锁屏小组件、iOS 快捷指令、iOS 键盘扩展。
- Android 上以**快捷设置磁贴、通知动作、桌面快捷方式、桌面小组件**作为替代；后台持续麦克风还受 Android 版本和厂商限制（Android 14+ 需 `FOREGROUND_SERVICE_MICROPHONE`，小米还需额外后台限制处理）。

**协议不在 Android 侧重做：**

- Mac 端仍是 HTTP 8787、WebSocket 8788；Android 只作为客户端。
- 明文 HTTP 只在局域网/可信 VPN 使用，不在公网暴露；后续在设置/文档中明确提示。

## 2. 目标架构与目录约定

原型暂时保持 4 个文件；开始并行开发前，拆为：

```text
apps/android/app/src/main/java/dev/backseat/android/
  MainActivity.kt
  App.kt                    # 导航 / 应用壳 / 生命周期
  data/
    BackseatApi.kt          # HTTP + WebSocket 客户端（唯一协议入口）
    Models.kt               # State / PendingApproval / MacApp / PairResult ...
    ConnectionStore.kt      # host/port/token、DataStore 或 SharedPreferences
    Discovery.kt            # NsdManager mDNS 发现
    MockBackseatApi.kt      # 测试替身
  audio/
    VoiceSession.kt         # AudioRecord → PCM 分片
    VoiceController.kt      # 状态机：idle / starting / recording / ending
    SpeechRecognizer.kt     # 离线收件箱用，可选
  feature/
    connect/                # 配对 / 发现 / 手动地址
    talk/                   # 按住说话 / 极简语音模式
    keys/                   # 常用键 / 全按键面板 / 快捷短语
    trackpad/               # 触控板 / 手势 / 灵敏度
    approvals/              # 审批队列 / 高风险 / 离开电脑
    target/                 # 目标 App 列表
    inbox/                  # 离线灵感收件箱
    settings/               # 设置 / 外观 / 关于 / 日志
    notifications/          # 前台服务、通知动作、快捷设置磁贴
  ui/
    theme/                  # 颜色、字号、间距、形状
    components/             # 共用按钮/卡片/状态条
    responsive/             # WindowSizeClass、单栏/双栏
```

**共享文件约定：**

- `BackseatApi`、`Models`、`ConnectionStore`、`App.kt`、`MainActivity.kt` 是高层共享文件；每个阶段只由 Lead 或指定 owner 修改，其他人通过接口/回调接入。
- 每个功能包由各自 owner 负责；需要跨包改动时先发消息协调，不直接改别人目录。
- 所有功能模块必须能在没有真机时用 fake API / Compose preview 跑起来。

## 3. 任务清单

状态标记：`[x]` 原型已有、`[ ]` 待做、`~` 需要重构/完善。

### P0 基线与契约（Lead 先完成，其他子代理等待）

| ID | 任务 | 输出 / 文件 | 验收 |
|---|---|---|---|
| T0.1 `[x]` | 固定工程配置、wrapper、忽略 `local.properties/build` | `apps/android/**` | `./gradlew :app:assembleDebug` 在 JDK 21 + SDK 35 可复现 |
| T0.2 `~` | 收敛协议契约：所有 HTTP 方法、JSON 字段、错误、超时；补充 WebSocket | `data/BackseatApi.kt`, `data/Models.kt` | 对 Mac 当前版本跑通配对/state/key/mic/prompt；单测使用 MockWebServer |
| T0.3 `~` | 应用壳与 Navigation：Pair → Main；底部/侧边导航占位 | `App.kt`, `MainActivity.kt`, `ui/` | 手机上单栏可运行；平板断点留接口 |
| T0.4 `[x]` | 设备测试说明（小米特殊设置、adb、权限） | `apps/android/README.md` | 新同事/代理按文档可安装并连接 |
| T0.5 `[x]` | 把原型 4 文件移到目录结构，保留现有行为 | 全工程 | 原型功能回归通过；便于后续并行 |

### P1 连接、发现、基础状态

| ID | 任务 | 依赖 | 验收 |
|---|---|---|---|
| T1.1 `~` | 配对页完善：host/port 校验、配对错误码、重试、加载态；token 安全存储；退出/重配 | T0.2 | 填 4 位码配对成功；token 重启保留；错误可读 |
| T1.2 `[ ]` | NsdManager mDNS 发现 `_backseat._tcp`，列出局域网 Mac；手输地址兜底 | T1.1 | 手机同一 Wi-Fi 能发现 Mac 名；失败不阻塞手动连接 |
| T1.3 `~` | 状态轮询改成健壮的长轮询/退避/取消；连接断开提示；前后台暂停恢复；显示 frontApp/pending/remote | T0.2 | 断网自动重连；不泄漏请求；切后台不频繁轮询 |
| T1.4 `[ ]` | 目标 App：`/api/apps` 列表、搜索、跟随前台、`/api/target` | T1.3 | 切换目标后 Mac 固定目标生效/恢复跟随 |
| T1.5 `[ ]` | 设备信息/诊断：Mac 名、端口、token 状态；`/api/log` 可选上报 | T1.1 | 设置页可看到连接信息；不显示 token 明文 |

### P2 语音（核心）

| ID | 任务 | 依赖 | 验收 |
|---|---|---|---|
| T2.1 `~` | 按住说话状态机：idle → starting → recording → ending → delivered/failed；上滑取消、权限拒绝、重复按压、快速松手 | T0.2 | 快速点/按住/滑出都不卡死；每次只发一轮 |
| T2.2 `~` | 音频流稳定性：保持 16 kHz；分片 64ms；seq 连续；网络失败；`lastSeq` 正确；麦克风测试页 | T2.1 | 真机说 3–10 秒可被 Mac 微信输入法识别；无丢字/重复 |
| T2.3 `[ ]` | Mac engine 回显：ime / apple；apple 模式显示识别结果；ime 模式不显示空结果，只显示“已发送” | T2.1 | 两种模式 UI 行为区分正确 |
| T2.4 `[ ]` | 极简语音模式：大按钮、极少控件、上滑取消、震动/声音反馈 | T2.1 | 一屏只有一个核心按钮；手机/平板都可用 |
| T2.5 `[ ]` | 前台服务/后台说话：前台服务通知、息屏/切后台、通知“结束/取消”动作、Android 14+ 麦克风类型 | T2.1, T4.2 | 锁屏/切后台短时间可用（按系统限制）；无权限不崩溃 |
| T2.6 `[ ]` | 麦克风测试页：显示输入电平、权限状态、Mac engine、最近一轮耗时 | T2.2 | 用户能判断手机是否在收音、Mac 是否在收 |

### P3 输入与触控板

| ID | 任务 | 依赖 | 验收 |
|---|---|---|---|
| T3.1 `~` | 常用键：回车、⌘回车、换行、退格、Esc、Tab、空格、方向键、1/2/3、逗号/句号 | T0.2 | 与 iOS 常用键对齐；/api/key 测试 |
| T3.2 `[ ]` | 全按键面板与快捷短语（增删/排序、长按删除） | T3.1 | 可滚动、手机小屏不遮挡；重启保留 |
| T3.3 `[ ]` | 输入框同步：`GET /api/input` 预览、`POST /api/input` 修改/提交/清空 | T0.2 | 松手后能看到 Mac 输入框，并可改字/发送/清空 |
| T3.4 `[ ]` | 触控板基础：单指移动 `/api/mouse`、单击/双击/右键 `/api/click` | T0.2 | 手机端指针移动平滑；灵敏度可调 |
| T3.5 `[ ]` | 触控板进阶：按住拖拽、双指滚动、双指轻点右键、捏合缩放、fling/惯性 | T3.4 | 手势不互相抢；滚动/缩放与 iOS 体验接近 |
| T3.6 `[ ]` | 三指/四指手势（可配置） | T3.5 | 动作可设置；不触发系统返回冲突 |
| T3.7 `[ ]` | WebSocket 8788 低延迟通道 + HTTP 回退 | T3.4 | 高频鼠标事件延迟明显低于纯 HTTP；断线回退 |
| T3.8 `[ ]` | “离开电脑” remote 模式与触控板/审批联动 | T1.3 | `/api/mode` 状态同步；通知/审批行为符合 Mac 端 |

### P4 审批与离线能力

| ID | 任务 | 依赖 | 验收 |
|---|---|---|---|
| T4.1 `[ ]` | 审批列表/卡片：工具、命令、风险高亮、pending 计数；`/api/approval` approve/deny | T1.3 | Claude Code 的 hook 推送可在手机审批；超时/离开电脑按 Mac 规则 |
| T4.2 `[ ]` | 审批通知：前台/后台通知、操作按钮、权限 POST_NOTIFICATIONS 引导 | T4.1 | 收到审批有通知；点通知回到对应卡片 |
| T4.3 `[ ]` | 灵感收件箱：离线说话（系统 SpeechRecognizer）→ 本地存储 → 重连发送；编辑/删除/重试 | T2.1 | 断网说话不丢；重连后可逐条发送到 Mac |
| T4.4 `[ ]` | 离线队列持久化、容量限制、失败重试、清空确认 | T4.3 | 杀进程恢复队列；磁盘/隐私说明 |
| T4.5 `[ ]` | 分享/接收文本到 Backseat（Android share intent，可选） | T3.2 | 从其他 App 分享文字可输入/排队 |

### P5 平板与响应式（和 P1–P4 并行）

| ID | 任务 | 依赖 | 验收 |
|---|---|---|---|
| T5.1 | WindowSizeClass 接入；compact / medium / expanded 断点 | T0.3 | 手机竖屏单栏；平板横屏切换布局不重启丢状态 |
| T5.2 | 平板双栏：左侧连接/语音/触控板，右侧状态/审批/目标/设置（具体以可用性测试为准） | T5.1 | 平板横屏无超宽文本；两栏可独立滚动 |
| T5.3 | 大屏触控板：按可用空间扩展、手势区域与侧边栏不冲突 | T3.4, T5.2 | 平板触控板尺寸合理；旋转后重算 |
| T5.4 | 横竖屏、分屏、折叠屏状态保持；导航/返回处理 | T5.1 | 旋转不改布局状态；系统返回不退出正在录音 |
| T5.5 | 手机/平板截图矩阵与间距/字号验证 | T5.1 | 5.5–7" 手机、10–12" 平板、横竖屏人工检查 |
| T5.6 | 大屏键盘快捷键/外接键盘（可选） | T5.1 | 外接键盘 Tab/回车可用 |

### P6 设置、外观与质量

| ID | 任务 | 依赖 | 验收 |
|---|---|---|---|
| T6.1 `[ ]` | 设置页：外观（跟随系统/浅/深）、震动、灵敏度、三/四指动作、快捷短语、目标 App、清空数据、关于 | T0.3 | 设置持久化；立即生效 |
| T6.2 `[ ]` | 主题与品牌：浅色/深色、动态色可选、防误触间距、按钮至少 48dp | T6.1 | 深浅模式对比足够；不刺眼 |
| T6.3 `[ ]` | 键盘/输入法细节：数字键盘、IME 遮挡、返回键、状态恢复 | T1.1 | 输入框不被键盘盖住；提交不丢字 |
| T6.4 `[ ]` | 单元测试：协议 JSON、序列化、状态机、语音状态机 | T0.2 | CI 可跑；核心逻辑覆盖率合理 |
| T6.5 `[ ]` | 仪器/冒烟测试：`adb` 启动、配对、状态、键、录音开始/结束 | T6.4 | 至少一条真机/模拟器冒烟脚本 |
| T6.6 `[ ]` | 真机矩阵：小米 HyperOS 3（现有手机）、Android 12/14/16、平板设备 | 设备 | 记录已知厂商限制；权限/后台行为有结论 |
| T6.7 `[ ]` | 稳定性：断网/切 Wi-Fi/切后台/杀 Mac 端/重连/长按 60 秒/重复连接 | T2.2, T1.3 | 不出崩溃；有错误提示和重试 |
| T6.8 `[ ]` | 电量/内存/网络流量粗测 | T2.2 | 空闲轮询合理；录音时无内存增长 |
| T6.9 `[ ]` | 发布：应用图标/自适应图标、release 签名配置（私下）、版本号、构建说明、隐私/明文 HTTP 提示、无密钥入库 | T6.6 | release APK 可安装；仓库无签名密码 |

### P7 文档与协作

| ID | 任务 | 验收 |
|---|---|---|
| T7.1 | `apps/android/README.md`：构建、安装、连接 Mac、小米权限、平板布局、已知问题 | 新人 5 分钟能跑起来 |
| T7.2 | 协议文档/接口测试（HTTP + WebSocket） | Android 改动有据可查 |
| T7.3 | 后续子代理任务卡（下节）与共享文件边界 | 可直接派活 |

## 4. 子代理并行建议

**先由 Lead 做 P0：** 将原型整理成目录、冻结 `BackseatApi` / `Models` / `ConnectionStore` / `AppUiState` 契约，再开始并行。否则多个子代理同时改 4 个原型文件会冲突。

并行波次建议（同一时间最多 4 个子代理，先做接口再合入）：

| 子代理 | 负责范围（只改自己的目录） | 任务 | 依赖 |
|---|---|---|---|
| A `network` | `data/network/`、`data/discovery/`、`feature/connect/`、`feature/target/` | T1.1–T1.5、T4.5 | T0.2 |
| B `audio` | `audio/`、`feature/talk/`、`feature/inbox/`、`feature/notifications/`（语音部分） | T2.1–T2.6、T4.3–T4.4、T5.3 的语音区域 | T0.2 |
| C `input` | `feature/keys/`、`feature/trackpad/`、`data/websocket/` | T3.1–T3.8 | T0.2 |
| D `large-screen-ui` | `ui/theme/`、`ui/components/`、`ui/responsive/`、`feature/settings/`、`MainActivity.kt` 的壳（仅由 Lead 合入） | T5.1–T5.6、T6.1–T6.3 | T0.3 |
| E `approvals` | `feature/approvals/`、`data/` 中审批模型、通知部分 | T4.1–T4.2 | T1.3 |
| F `qa` | `app/src/test/`、`app/src/androidTest/`、`scripts/android-smoke.sh`、`docs/` | T6.4–T6.8、T7.1–T7.2 | 随各功能合入 |

**协作规则：**

1. 每个子代理开工前先读本文件与 `apps/android` 现有代码；不要改别人的目录。
2. 共享文件（`BackseatApi.kt`、`Models.kt`、`App.kt`、`MainActivity.kt`、`BackseatViewModel.kt`）默认由 Lead/指定 owner 修改；其他代理通过接口或回调接入，必要时先发消息说明。
3. 每个任务完成后给 Lead：改的文件、验收方式、是否需要真机、已知问题。
4. 合并顺序：`P0 契约` → `network` → `audio` / `input` / `large-screen-ui` 并行 → `approvals` → `qa` 回归。
5. 原型当前在 `android` 分支；合并前先跑 `./gradlew :app:assembleDebug`，再跑 `qa` 的冒烟检查。

## 5. 原型验收与下一步（先交付）

- [x] 工程可构建（debug APK）。
- [x] 安装到小米手机（开发者选项 USB 安装 / USB 调试安全设置）。
- [x] 手机连接 Mac，主页显示“已连接 Mac”。（token 与 4 位配对码均验证）
- [x] 长按说话并松手，Mac 微信输入法能出字。
- [x] 常用键在 Mac 生效。
- [x] 文字输入在 Mac 当前输入框生效。
- [ ] 平板/手机截图矩阵（后续响应式阶段）。


### 第十一波 手机主屏自适应与审美调整（2026-12-25 01:25）

- **用户反馈**：拉伸宽高能否自适应；当前 UI 审美不好；展开功能键排版别扭；触摸板太小且有一大块空白。
- **主屏改为自适应**：`CompactHomeContent` 不再用固定 `EMBEDDED_TRACKPAD_HEIGHT=364dp` 和 `verticalScroll`；header/状态/短语固定，`TrackpadScreen` 用 `Modifier.weight(1f)` 占满剩余高度，常用键、说话条固定在底部；屏幕变高时触摸板同步变高，不再留空白。移除了空短语时下方的「添加快捷短语」胶囊（改从设置里的快捷短语进入，iOS 也没有这一行）。
- **内嵌触控板简化**：`TrackpadScreen(embedded=true)` 去掉「最近操作」、左右键大按钮和手势说明；只保留标题行 + 整个触控区，风格对齐 iOS 卡片。全屏触控板的左右键/最近操作/设置说明全部保留。触控区 min height 从 180dp 降到 120dp，极端高度下自适应。
- **所有按键展开态（修正方案 B）**：4×3 浮动面板不再硬塞 Android 额外 6 键（上一版分隔线+两行导致最后一行只有 2 键、整体 5 行，用户反馈别扭）。现在浮动面板严格 4×3 的 iOS 12 键（回车/esc/⇥/空格、方向、句号、1/2/3），截图 `/private/tmp/phone-final-allkeys.png`；Android 额外 6 键（Shift+Tab、⌘A/C/V、⌃C、4）通过**长按键盘键**打开完整 `AllKeysPanel` 底部表，真机长按验证出现「常用/编辑/方向/数字」完整 22 键。
- **细节**：紧凑键高 56→52dp；浮动面板 224→208dp、键 48→44dp；esc/空格用更清楚的文本；`.combinedClickable` 需要 `@OptIn(ExperimentalFoundationApi::class)`；键盘键用 `combinedClickable` + `DropdownMenu`，面板保持打开、点外面收起。第一次 tap 偶发丢失仍存在（第二次生效）。
- **验证**：手机（Xiaomi 23078RKD5C / Android 16 / 深色）新截图 `/private/tmp/phone-final-home.png`（大触控板、无底部空白）、`/private/tmp/phone-final-allkeys.png`（4×3 浮动面板）；长按弹完整键盘验证；`./gradlew :app:testDebugUnitTest` 70 用例通过；`android-smoke.sh --skip-install --walk-tabs` 通过（子页/全屏触控板正常）。
- **注**：为让触摸板占满，手机单页去掉了内嵌左右键/最近操作；需要左右键可点「全屏」进入全屏触控板。平板/宽屏布局未动。


### 第十二波 所有按键：18 键放回展开面板（6×3 均衡布局）

- **用户反馈**：之前添加的额外按键也可以合适地加回来，不必删除/藏到长按里。
- **新布局**：浮动面板改为 **6 列 × 3 行**，共 18 键：
  - 左侧 4 列仍严格是 iOS 的 12 键（回车/esc/tab/空格、↑↓←→、。1 2 3）；
  - 中间 1dp 竖分隔线；
  - 右侧 2 列放 Android 额外 6 键，三行与左侧对齐：第 1 行 `⇧⇥ / ⌃C`，第 2 行 `⌘A / ⌘C`，第 3 行 `4 / ⌘V`；不再出现只有 2 键的孤立尾行。
  - 面板宽度随屏宽自适应：`(screenWidth - 48dp).coerceIn(296dp, 340dp)`，按 6 等分计算键宽；手机当前宽度约 340dp。
- **长按完整键盘表仍保留**（22 键底部表），作为可选入口；不是唯一入口。
- **验证**：真机安装并展开（当前为浅色主题，用户切换了外观）：截图 `/private/tmp/phone-allkeys-6x3.png` 显示 6×3 面板、左侧 iOS 12 键 + 右侧 6 额外键、分隔线；18 个 text 节点全部在 UI 树中。单元测试 70 通过；手机 smoke `--skip-install --walk-tabs` 通过。


### 第十三波 所有按键：5×4 方向键倒 T 布局（定稿）

- **用户拍板**：不用 6×3 / 分隔线布局，改用已验证框图思路的 **5×4**；方向键按标准倒 T 排布，18 个键全部可见。
- **落地布局**（`FLOATING_KEY_ROWS`）：
  - 第 1 行：`↩  esc  ⇥  空格  ⇧⇥`
  - 第 2 行：`⌃C  [留白]  ↑  [留白]  ⌘A`
  - 第 3 行：`⌘V  ←  ↓  →  ⌘C`
  - 第 4 行：`。  1  2  3  4`
  - 第 2 行的两个空位是方向键区留白（不是缺键）；所有 22 键中的额外 6 键都已放回展开面板：`⇧⇥ / ⌃C / ⌘A / ⌘C / ⌘V / 4`。
  - 面板宽度自适应：`(screenWidth - 56dp).coerceIn(252dp, 280dp)`；键宽按 5 列计算（常规手机约 48.8dp × 44dp）；顶部/底部圆角 26dp；无标题/无分组，点外面/Back 收起；长按键盘键仍可打开完整 22 键表。
- **验证**：手机（Xiaomi 23078RKD5C / Android 16 / 当前浅色主题）截图 `/private/tmp/phone-allkeys-5x4.png`：18 键全部显示，方向键倒 T 清晰，面板未遮挡常用键行；当前工程 70 单测通过；`android-smoke.sh --skip-install --walk-tabs` 通过。
- 说明：方向键 `↑` 居中，`← ↓ →` 下一行；其余键环绕；本轮只改 UI 布局，没有改变按键的发送行为。


### 第十四波 VoiceMode 完整形态 + 设置页 iOS 分组样式（2026-12-25 02:20）

- **VoiceMode（对齐 `/private/tmp/ios-voice.png` 的真实 iOS 截图）**
  - 顶栏改为：左「切换模式」胶囊（双箭头，`onExit`），右「前台 App / 连接中」胶囊（绿色/红色圆点）；去掉原来的「退出语音模式」「Mac 已连接」「前台」「离开电脑模式」多行。
  - 顶部内容区在待机时显示「电脑输入框」预览卡（`VoiceModeScreen` 新增可选 `api/host/port/token`，传了之后只读 `GET /api/input`，进入后立刻读一次、每 2 秒刷新、说话时暂停；失败保留上次值；null=读不出，`""`=空，文本=原文）。取消区 / 发送中 / 外部录音保留原样；错误显示在预览卡底部。
  - 预览卡下面新增常用键行（复用 `HomeKeysSection`：，/⌘⏎/换行/退格/键盘图标，5×4 所有按键）。
  - 大按钮待机去掉「松手发送 · 上滑取消」副标题，保留麦克风 +「按住说话」；底部加「← 清空」「发送 →」按钮（`TextButton`）。iOS 原版底边是左右滑提示；Android 做成真正可点的按钮：`VoiceTalkArea` 重构成背景视觉 + 独立手势层 + 底部按钮层；有文本/草稿时着色（红/绿），无文本时灰色禁用。
  - `AppUiState.hasDraft`：语音结束成功、`sendPrompt`、未提交插入后置 true；`sendKey("enter")`、`clearMacInput`、`sendMacInput` 置 false；新增 `BackseatViewModel.clearMacInput()`（POST `/api/input` text="" submit=false）与 `sendMacInput()`（POST `/api/key` enter，和 iOS `sendInput` 的 press enter 一致）。MainActivity 把 API、host/port/token、hasDraft、onSendKey/onSendText/onClearInput/onSendInput 传入。
  - **未测（为了保护用户未发送草稿）**：截图中 Mac 输入框里有一份用户正在写的草稿，所以没有真机点击「清空」/「发送」，避免误清空/误发送；输入框预览、按钮显隐、切换模式退出已验证。后续可在安全空输入框上补测这两个按钮及按住手势。
  - 真机截图：`/private/tmp/phone-voice-new.png`（读到真实 Mac 输入文字，按钮着色）、`/private/tmp/phone-voice-final.png`（不可读状态，与 iOS 截图相同提示）；`切换模式` 能返回普通单页。
  - 确认「按住说话」的 `talkGesture` 仍保持在独立手势层；`describe` 新底部按钮在 UI 树中可作为普通按钮访问（未点击）。冒烟脚本「退出语音模式」改为「切换模式」，`TESTING.md` 同步。

- **设置页（对齐 `/private/tmp/ios-settings.png`）**
  - 新增 `ui/theme/IosSettings.kt`：`IosSettingsSection`（组标题在外、圆角卡片、说明在卡片下）、`IosSettingsRow`（标题左/值右/chevron）、`IosSettingsDivider`、`IosSettingsSwitchRow`。
  - `SettingsTab` 重写为分组：外观 → 快捷操作（快捷短语 `${count} 条显示中` → 对话框）→ 目标应用（输入到 → 目标选择器 + iOS 说明）→ 触控板 → 连接（状态/当前地址/输入到，待审批仅 >0 显示）→ 离开电脑模式 → 工具（麦克风测试）→ 解除配对（红色 destructive 行）→ 版本小字；安全说明作组 footer。
  - `SettingsAppearanceSection`：外观标题移到卡片外的组标题；三段胶囊非选中项无边框、选中珊瑚橙 1.5dp 描边 + 12% 底；高度 42dp。
  - `SettingsControlsSection`：iOS 顺序先鼠标灵敏度、三指轻扫、四指轻扫；Android 额外滚动灵敏度、触觉反馈放同卡片下面用分隔线隔开；鼠标/滚动灵敏度改为标题+值行+细 Slider（左「慢」右「快」，自定义圆形 thumb，深浅色下都可读）；三指/四指由大下拉框改为整行选择器（标题 + 当前值 + ▾，点击整行弹 `DropdownMenu`）；新增底部 iOS 手势说明 footer。
  - 真机验证（Xiaomi 23078RKD5C / Android 16 / 深色）：`/private/tmp/phone-settings-new2.png`（外观/快捷短语/目标应用/触控板顶部）、`/private/tmp/phone-settings-bottom.png`（连接/离开电脑模式/工具/解除配对/安全说明）。70 个单测通过；手机 smoke `--skip-install --walk-tabs` 通过（新设置页仍包含外观 / 解除配对锚点）。
  - 说明：旧 `SettingsControlsSection` 的说明文案被收敛到 footer；设置项语义和回调不变；表盘/宽度重新使用分组布局。


### 第十六波 深色提亮 + 触控板两指滚动卡顿定位（2026-12-25 12:57）

- **深色模式提亮一档**（`BackseatDarkColors` / `BackseatDarkColorScheme`）：背景 `#0B0B0C→#101012`、卡片 `#1C1C1E→#222225`、按键 `#26262A→#2E2E33`、raised `#2B2B2B→#333338`、raisedLine `#3D3D3D→#48484E`、sunken `#0E0E0E→#151518`、line `#2A2A2F→#34343A`、pad `#131315→#19191C`、padLine `#212121→#2D2D32`、padDot `#262626→#3A3A3F`，textSoft/text2/text3 也略提亮；surfaceBright / surfaceContainer 系列同步。真机截图 `/private/tmp/phone-dark-lighter.png`，用户已确认使用。
- **抓日志**：`TrackpadGestures.kt` / `TrackpadInputSender.kt` 加 `BackseatTrackpad` debug 日志（指针数、twoMode 判定与证据、每帧 delta、WS/HTTP 发送、fling、socket 状态）。日志保存 `/private/tmp/trackpad-logcat-2.txt`（修复前）、`-4.txt`（1.6 修复后）、`-5.txt`（1.65）。
- **原因 1：WebSocket 每约 20 秒断开**。修复前日志 `12:40:51.007` / `12:41:11.543` / `12:41:32.187` 三次 `EOFException`，间隔约 20.5s，与 OkHttp `pingInterval=20s` 一致；断线期间滚动退到 HTTP 并出现 30fps 卡顿（12:41:11.79 一次滚动正好撞上）。修复：`InputSocketClient` 去掉客户端 ping，保留自动重连。验证：页面静置 25s 连接保持 ESTABLISHED；后续 28 次手势期间无 socket 事件；滚动帧全部走 WS。
- **原因 2：两指滚动误判为捏合**。修复前 25 次两指手势 11 次 PINCH、无滚动帧（如 `pinch=33.5 pan=19.7`）。修复：判定从「逐帧 abs(dd) 累加」改为「相对两指落下的净间距变化 + 净质心平移」，并要求连续两帧满足捏合候选才进入 PINCH；`PINCH_DOMINANCE` 先设 1.6，再按用户试用依次试 2.0 / 1.8 / 1.7 / 1.6，最终采用 **1.65**。1.65 版日志（`-5.txt`）：28 次手势，24 次 twoMode 判定中 22 SCROLL / 2 PINCH，无 socket 断开；用户确认使用 1.65。
- 说明：`ZOOM_GAIN` 未改（仍是 1.2，仅调捏合识别门槛）；`trackpadLog` 仍是逐帧 debug 日志，发布前可关闭。手机当前安装 1.65 版本。单元测试 70 通过。


### 第十七波 手机语音输入 Mac 端无内容（2026-12-25 13:24）

- **现象**：Android 按住说话后 UI 显示「已发送」，但 Mac 输入框没有识别内容。
- **Android 诊断日志（新增 `BackseatVoice` tag）**：`BackseatViewModel` 在 `mic/start` 记 engine/targetHost，`stopTalk` 记 chunks/bytes/peak/chunkError/readError，`mic/end` 用 `stopDetailed()` 记 Mac 返回的 engine/target/textLen。实测 engine=ime、163 分片 / 333,824 字节、峰值 0.515，Mac 返回 `engine=ime target=DSH NEXT textLen=0`（ime 模式 textLen 0 正常）；说明 Android 采集、发送、HTTP 接口均正常。
- **Mac 侧**：原 Backseat 进程 stdout 是 /dev/null，改为 `open -g -a Backseat --stdout /private/tmp/backseat.log --stderr ...` 重启后拿到日志；Mac 日志显示 `开始说话（微信输入法）→ DSH NEXT，光标在输入框`，且 `MicStream` 的 audioNote 报收到 90 段 5.7 秒、最大音量 -19 dB。
- **微信输入法麦克风设置**：WeType 3.0.5 可以单独选择麦克风；一开始选的是 `AppleHDAEngineInput`（内置麦）。在微信输入法 → 语音输入 → 麦克风 里改为「自动（跟随系统默认输入设备）」或 `Backseat Mic` 后，日志确认 WeType 开始使用 `BackseatMic_UID`。注意 Backseat 说话期间会把系统默认输入临时切到 Backseat Mic，说完还原。
- **真正根因：BackseatMic HAL 驱动回环读时序**。`mac/Driver/BackseatMic.c` 的 `ReadInput` 按 `mInputTime` 去环形缓冲区读取；独立输入/输出 IO 客户端同一周期里输入可能先于输出执行，此时读取位置尚未写入，WeType 收到约 5 秒静音后切回内置麦克风，因此没有文字。修复：`ReadInput` 改为读取 `gWriteEnd` 之前最近 `frames` 帧（已经完成的写入块）；这样读端最多晚一个缓冲区，不依赖输入/输出线程调度顺序。
- **安装与验证**：`bash scripts/build-driver.sh` 编译，管理员权限安装到 `/Library/Audio/Plug-Ins/HAL/BackseatMic.driver`（旧驱动备份 `/private/tmp/BackseatMic.driver.bak`），`killall coreaudiod` 后重启 Backseat（日志重定向到 `/private/tmp/backseat.log`）。用户 13:23 按住说话后确认「现在好像能识别了」；Mac 日志 `[13:23:44] 开始说话（微信输入法）→ DSH NEXT`、`[13:23:50] 微信输入法上屏 → DSH NEXT；收到 90 段 5.7 秒，最大音量 -19 dB`，Android 日志 engine=ime、89 分片、峰值 0.529、无错误。
- **备注**：独立 Swift 回环测试因终端没有麦克风权限（CoreAudio 日志 `Client is not granted access`）测到的全 0 不可信，最终以真实微信输入法 + 用户确认为准。后续可继续精简 `BackseatVoice` / `BackseatTrackpad` 的 debug 日志。


### 第十八波 普通说话条按住录音的全屏取消 UI（2026-12-25 13:32）

- **用户反馈**：手机主屏按住说话时没有 macOS 那种全屏 UI，上滑取消没有明显取消区。
- **实现**：新增 `feature/talk/RecordingOverlay.kt`，对齐 iOS `RecordingOverlay`：暗色全屏遮罩、顶部波形 + 计时卡片、提示文案、上滑进度环 + 取消圈（未到阈值「上滑到这里取消」，进入后变红放大并显示「松开 取消」）、底部圆角面板（「松开 结束 / 文字进电脑输入框，点 ↑ 才发送」；取消态变「手指在上方 / 滑回来继续说」）。根节点无 `pointerInput`，不消费触摸，下面说话条继续持有手势；`clearAndSetSemantics {}` 避免读屏重复。
- **接线**：`HomeTalkBar` 的 `gesture` 从内部 `rememberTalkGestureState()` 提升到 `CompactHomeContent`，由根 `Box` 最后绘制 `RecordingOverlay(gesture = talkGesture)`；宽屏 `TalkTab` 同样把 `gesture` 提升到外层 `Box` 并绘制遮罩。`HomePreviews` 传入自己的 `rememberTalkGestureState()`。
- **真机验证**：手机 1220×2712 / 480dpi，ADB `input swipe` 长按 3s：遮罩出现，计时正常；上滑超过 150dp（450px）进入红色取消态（截图 `/private/tmp/overlay-armed.png`）；松手后状态「已取消」，没有向 Mac 发送；普通长按松手仍「已发送」。未处理的外部录音（读屏点按）不显示遮罩。
- 备注：遮罩计时使用 `SystemClock.elapsedRealtime()`；波形为循环动画，未接入真实音频电平（与现有 VoiceMode 的 `VoiceWaveform` 一致）。


### 第十九波 VoiceMode 按住按钮缩小（2026-12-25 13:43）

- **用户真机反馈**：VoiceMode 按住按钮占的区域太大；触控板正常、设置页可以；通知和宽屏/平板尚未测试。
- **调整**（`feature/voicemode/VoiceModeScreen.kt`）：窄屏大按钮高度比例从 `0.52` 降到 `0.36`，并限制在 `220..300dp`（高屏手机封顶 300dp）；宽屏按钮从「占满右列高、宽上限 560dp」改为居中、最大 `420dp × 300dp`。按钮内容、上滑取消区、清空/发送按钮、手势逻辑不变。
- **真机验证**：手机 1220×2712 / 480dpi，VoiceMode 按钮 bounds `[48,1776][1172,2676]`（900px = 300dp）；按住截图 `/private/tmp/voice-resized-hold.png` 正常显示波形、计时、上滑取消区；上滑 150dp 后进入红色取消态 `/private/tmp/voice-resized-cancel.png`，松手回到 idle（content-desc「按住说话」），未向 Mac 发送。普通按住松手也正常回到 idle。
- **备注**：预览卡片用 `weight(1f)` 吃掉按钮缩小后多出的高度，空输入框时显得较大；本次未改。未验证通知动作、宽屏/平板最新 UI；Mac 输入框「清空/发送」仍未真机点击验证（当前输入为空）。


### 第二十波 VoiceMode 清空实测 + 录音遮罩高度自适应（2026-12-25 13:52）

- **VoiceMode「清空」实测**：通过 Mac `/api/prompt`（submit=false）插入「清空按钮测试」→ VoiceMode 预览卡显示；点「← 清空」（ADB 第一次 tap 丢失，第二次生效）→ Mac 日志 `同步输入框（0 字），光标在输入框`，预览卡恢复「空的」。发现 DSH NEXT contenteditable 清空后 `/api/input` 会返回一个换行 `\n`；`VoiceModeScreen` 的 `previewText` 现在把纯空白归一为空串，避免清空后「清空 / 发送」一直可用、预览不显示「空的」。
- **横屏发现的问题**：在手机横屏（仅用于宽屏回归）测试宽屏 `TalkTab` 时，录音遮罩内容高度不足，取消圈和提示重叠。`RecordingOverlay` 改为 `BoxWithConstraints` 自适应：`maxHeight < 520dp` 使用紧凑尺寸（176dp 卡片、56/68dp 取消圈、较小字体和间距），竖屏保持原大布局。竖屏复测截图 `/private/tmp/portrait-overlay-final.png` 正常。
- **用户决定**：手机不考虑横屏，横屏/平板适配等连接平板后再做。手机已恢复原旋转设置（accelerometer_rotation=0, user_rotation=0），竖屏 compact 主屏正常。
- **仍未验证**：通知内联动作真实点击、后台/息屏按住说话、平板横屏/宽屏、VoiceMode「发送 →」（会向 Mac 前台 DSH NEXT 真正回车，暂未向当前会话发测试消息）。


### 第二十一波 发布前清理（2026-12-25 13:54）

- **调试日志**：`trackpadLog` 与 `BackseatViewModel.voiceLog` 改为只在 `BuildConfig.DEBUG` 输出；为此在 `app/build.gradle.kts` 的 `buildFeatures` 打开 `buildConfig = true`（AGP 默认不再生成 BuildConfig，release 编译曾因此失败）。错误级 `Log.w` 保留。
- **版本**：`versionCode = 2`，`versionName = "0.2.0"`；已把新 debug APK 安装到手机并确认 `dumpsys package` 显示 0.2.0 / versionCode 2，debug 下 `BackseatVoice` 日志仍可见。
- **Android 构建**：`./gradlew :app:assembleDebug :app:testDebugUnitTest :app:assembleRelease` 成功（约 1 分钟）；release 产物 `apps/android/app/build/outputs/apk/release/app-release-unsigned.apk`（7.1M，无 `keystore.properties`，未签名）。
- **Mac 安装包**：`bash scripts/build-pkg.sh` 成功，重新生成 `build/Backseat.pkg`（960K），内含修复后的 `Backseat Mic` 驱动（构建产物与系统已安装驱动 SHA-256 一致：`af93b35d…`）；未重新安装系统包，当前系统驱动已是修复版。
- **文档**：更新 `apps/android/README.md` 的「还没有做 / 待完善」为当前真实待办（通知/后台、平板、VoiceMode 发送、审批/收件箱 UI、签名等）。
- **仍未验证**：通知内联动作、后台/息屏语音、平板横屏/宽屏、VoiceMode 发送按钮真实点击；release 未签名，暂不能直接安装。


### 第二十二波 设置页选项展开形式对齐 iOS（2026-12-25 14:04）

- **目标**：用户反馈设置页里各个选项的展开 UI 形式要和 iOS 对齐。对照 `apps/Phone/Panels.swift` 的 `SettingsPage` / `PhrasesSettings`：
  - `输入到`、`三指轻扫`、`四指轻扫` 是 iOS Picker，行尾应为上下双箭头，点开是锚定菜单 + 当前项打勾；
  - `快捷短语` 是 NavigationLink，点开是带返回圆钮的全屏管理页，而不是 Material 对话框。
- **实现**：
  - `ui/theme/IosSettings.kt` 新增 `IosRowChevron`、`IosPickerChevron`（Canvas 自绘上下双箭头）、`IosPickerOption`、`IosPickerMenu`（圆角 14dp 菜单、当前项 accent + ✓、加载/错误/重试）。
  - `ActionSelector` 改用 `IosSettingsRow(chevron=Picker)` + `IosPickerMenu`，三/四指轻扫菜单统一为 iOS 形式。
  - 新增 `feature/target/TargetPickerMenu.kt`：`输入到` 改为锚定 Picker 菜单，加载 Mac `/api/apps`，选择后调用 `/api/target`，保留「跟随 Mac 前台应用」；不再打开旧的 `TargetPickerDialog`（旧组件保留）。
  - 新增 `feature/keys/PhraseSettingsPage.kt`：iOS 风格全屏页（`CompactSubpage` 返回圆钮 + 标题、`IosSettingsSection` 分组、行内 `BasicTextField` 编辑、↑↓ 排序、删除、添加短语）。`PhraseEditDialog` 改为全屏 `Dialog` 承载该页面，设置页与主屏「管理」共用。
  - `SettingsTab` 的目标 App 回调改为 `onTargetChanged`，由 `MainActivity` 同步 `currentTarget` 和 `AppSettings.targetAppBundle`；移除旧的 `showTargetPicker` 状态/弹窗路径。
- **真机验证**（手机竖屏，Xiaomi 23078RKD5C / 480dpi）：
  - 设置首屏截图 `/private/tmp/settings-ios-menu-top.png`：输入到/三指/四指右侧均为上下双箭头。
  - 输入到菜单 `/private/tmp/settings-target-menu.png`：11 项（跟随 + 10 个 App），当前项 accent + ✓；选择 `DSH NEXT` 后 `/api/apps.target` 变为 `ai.deepseek.dsh.desktop.next`、行内显示 DSH NEXT；再选回「跟随 Mac 前台应用」后 target 恢复为空。
  - 三指菜单 `/private/tmp/settings-3finger-menu.png`：关闭 / 切换桌面与调度中心（✓）/ 前进后退，锚定在行下。
  - 快捷短语页 `/private/tmp/settings-phrases-page.png`：空态与「＋ 添加短语」；添加临时「新短语」后出现行内编辑/↑↓/删除，点删除恢复空态，返回设置正常。未留下测试短语。
- **限制**：Android `Phrase` 暂无 iOS 的 enabled 字段，短语页先对齐全屏/行内编辑形式，尚未加「显示」开关；旧 `PhraseEditBody` 仍保留给预览/其他宿主。


### 第二十三波 设置页逐项展开 UI 与相对位置检查（2026-12-25 14:11）

- **逐项检查**（手机竖屏，Xiaomi 23078RKD5C / 480dpi）：外观三段胶囊（浅色/深色切换后已恢复深色）、快捷短语全屏页（新增/行内编辑/排序/删除/返回）、输入到 Picker、三指/四指 Picker、鼠标/滚动灵敏度滑杆、触觉反馈开关、连接状态、离开电脑模式开关、麦克风测试页、解除配对/安全说明/版本 footer。解除配对和离开电脑模式未实际点击（避免改用户连接/remote 状态）；外观切到浅色再切回深色。
- **菜单相对位置修复**：`IosPickerMenu` 增加 `menuWidth`（默认 280dp）、`menuMaxHeight`（默认 360dp）和 `offsetX`；`ActionSelector` 与 `TargetPickerMenu` 通过 `onSizeChanged` 测量整行宽度，把菜单右缘对齐到行右缘（之前从行左边弹出并盖住标题栏）。`输入到` 菜单现在在行下方弹出、右对齐、最大高度 360dp 可滚动（11 项不再翻到屏幕顶部）。截图 `/private/tmp/settings-target-menu2.png`、`/private/tmp/settings-3finger-menu2.png`；四指菜单 `/private/tmp/settings-4finger-menu.png`。
- **麦克风测试页**：从 Material Scaffold + 左上「返回」文本改为 `CompactSubpage(title="麦克风测试", onBack=...)`（iOS 风格返回圆钮 + 居中标题），`MicTestScreen`/`MicTestContent` 新增 `showTitle` 参数并在宿主传 `false`，去掉重复标题。截图 `/private/tmp/settings-mictest-page2.png`。内容卡片仍保留 Android 工具页的 Material 卡片样式（iOS 没有对应页面）。
- **版本 footer**：设置页底部由 `Backseat Android 0.1.0 原型` 更新为 `Backseat Android 0.2.0`。
- **数据**：快捷短语页中有一条既有 `236206`（14:05 左右写入，不是本轮创建），未删除；本轮新增的临时「新短语」已删除。主题最终恢复为 DARK，target 恢复为空（跟随前台）。


### 第二十四波 快捷短语操作方式对齐 iOS（2026-12-25 14:19）

- **用户反馈**：添加短语里的操作方式与 iOS 不一致。对照 `PhrasesSettings`：iOS 一直处于编辑模式，每行是红色减号删除 + 行内 TextField + 隐藏 label 的「显示」开关 + 右侧拖动把手；底部「添加短语」追加空行；开关关闭的短语不出现在主屏。
- **数据模型**：`Phrase` 新增 `enabled: Boolean = true`（旧 JSON 缺失时默认 true，保持已有短语可见）；`encodePhrases` 写 `enabled`，`decodePhrases` 读取默认 true；`PhraseCodecTest` 更新键集合并新增 legacy/enabled 往返测试。新增 `PhraseStore.addEmpty()`（空文字、默认 enabled=false 的编辑草稿）、`setText()`（允许编辑中空串）、`setEnabled()`；`replaceAll` 保留 enabled。
- **页面操作**（`PhraseSettingsPage.kt` 重写）：行首红色减号删除；`BasicTextField` 行内实时写回；右侧 `Switch` 控制「显示」；最右 `≡` 拖动把手用 `detectDragGestures` 拖动，结束后按 56dp 行高计算目标索引并 `store.move(from,to)`；底部「＋ 添加短语」调用 `addEmpty()` 追加空行（不再插入「新短语」占位）。footer 对齐 iOS 文案。
- **主屏过滤**：`CompactHomeContent`、`PhraseSection` 只展示 `enabled && text.isNotBlank()` 的短语；设置页「快捷短语」的「N 条显示中」只统计可见短语。
- **真机验证**（手机竖屏）：空行新增截图 `/private/tmp/phrases-add-empty.png`；在空行输入 `testphrase`，store 显示 enabled=false；开关打开后 enabled=true；拖把手从第 2 行拖到第 1 行，store 顺序变为 testphrase/236206；红色减号删除临时短语，恢复只剩既有 236206；关闭 236206 显示后设置显示「0 条显示中」，重新打开后「1 条显示中」且主屏出现 236206。临时短语已删除，既有 236206 保持 enabled=true。
- **说明**：空行草稿在内存/当前会话可编辑；重启时 `decodePhrases` 仍会跳过空文字，因此未填内容的空行不会长期保留（与旧解码清理策略一致）。iOS 的「恢复默认」未加（Android 没有默认短语集合）。


### 第二十五波 通知/前台服务验收 + release 签名（2026-12-25 14:32）

- **真实审批通知验收**：临时 `POST /api/mode {"remote":true}` + 本机 `/hook/PermissionRequest`（Bash `echo notification-test`，挂起 curl 保持审批），Android 收到「需要审批 · tmp / Bash：运行命令」通知；点通知成功深链到「审批」页（`待审批（1）`），点页面「交回电脑」后 hook 返回、pending 清空、Mac 日志 `转到电脑`。测试结束已恢复 `remote=false`，临时请求已结束；未执行真实命令。
- **通知内联按钮限制**：MIUI 通知栏里该审批通知折叠显示，adb 多次下滑/点击均未展开出「允许 / 拒绝 / 交回电脑」按钮；`dumpsys notification` 确认 3 个 PendingIntent 动作存在。因此“真实通知栏内联按钮点击”仍未验收，需要原生 Android / 能展开动作的 ROM 或后续单独验证。
- **语音前台服务**：按住说话期间 `dumpsys activity services` 确认 `VoiceForegroundService` `isForeground=true foregroundId=1001 types=0x80`，通知 `正在说话` 带 3 个 actions（结束并发送 / 取消 / 打开）；松手后服务退出。未做后台/息屏实际按住录音验收。
- **Release 签名**：生成 `apps/android/backseat-release.keystore`（PKCS12，alias `backseat`，随机强密码，均被 `.gitignore` 忽略）和 `apps/android/keystore.properties`（0600）；`./gradlew :app:assembleRelease` 成功产出 `apps/android/app/build/outputs/apk/release/app-release.apk`（7.1MB）；`apksigner verify` 通过 v2 签名。密码只存在本地 properties，**需要备份**；未在手机安装（与已装 debug 签名冲突，不能覆盖安装且不想清用户数据）。
- **清理**：移除 MainActivity 未使用的 `TargetPickerDialog` import；修正 home README 目标 App 入口说明和 BackseatNotifications 关于深链的过期注释；README 待办列表更新。
- **范围决定（用户）**：基本功能对齐 iOS 即可，不新增功能；不再做 Mac 地址设置、短语恢复默认、VoiceMode 左右滑、目标 App 菜单搜索/刷新、真实波形等。


### 第二十六波 通知内联按钮真机验证 + 后台语音测试边界（2026-12-25 14:38）

- **MIUI/HyperOS 通知展开方式**：不是下滑，而是**长按通知卡片**（长按后出现「关闭通知 / 更多设置」和展开的 BigText + 三个动作按钮）。之前下滑未展开的结论已更正。
- **真实审批通知内联按钮验证**：再次临时 `remote=true` + `/hook/PermissionRequest`（`echo notification-inline-test`）→ 手机通知栏长按「需要审批 · tmp」展开 → 点击「拒绝」→ hook 返回 `{"behavior":"deny","message":"用户在手表上拒绝了这个操作"}`，pending 清空，通知记录消失，Mac 日志 `已拒绝`；随后恢复 `remote=false`。**通知内联按钮真实点击已通过**，未执行真实命令。
- **后台/息屏语音测试**：按住说话时 `VoiceForegroundService` 进入前台且通知 `正在说话` 带 3 个动作，松手后服务退出；但普通按住期间按 Home 会被系统取消触摸手势，服务随之停止。这是外部触摸被取消的正常行为，不代表前台服务失效；要验证真正的后台/息屏语音，需要让 App 进入「外部录音」（TalkBack 单点开始）后按 Home / 息屏，再通过通知动作结束或取消。
- **用户范围**：release 暂时不需要（开源项目、当前 debug 构建即可）；本地 keystore/properties 保留在机器上且被 gitignore，不入库。


### 第二十七波 后台/息屏语音范围确认（2026-12-25 14:41）

- 用户确认：平时解锁后使用，手机不开息屏显示；**后台/息屏语音不测试**。
- 设计澄清：当前没有「锁屏音乐条」式的从锁屏启动录音入口；`VoiceForegroundService` 只在 App 内按住说话后保护已开始的一轮录音，通知动作是结束并发送 / 取消 / 打开。iOS 也没有锁屏按住说话入口。若要做锁屏快捷录音，属于新功能，超出本次「基本功能对齐、不加新功能」范围。
- 文档：README 待办移除后台/息屏语音验收，标记为不做；通知内联按钮已完成验证。


### 第二十八波 按住开始震动 + 清理冗余文字（2026-12-25 14:45）

- **开始录音震动**：`HomeTalkBar` 的 `talkGesture.onStart` 和宽屏 `TalkTab` 的 `onStart` 增加 `HapticFeedbackType.LongPress`（VoiceMode 原来已有）；保留进入取消区/滑回时原有震动。
- **主屏文字**：`HomeTalkBar` 去掉常驻「语音」标签和空闲时的「上滑取消 · 松手发送」，只在有状态/错误/结果时显示状态行；`HomeStatusCard` 等未动。
- **内嵌触控板**：`TrackpadScreen` 嵌入模式移除三行手势说明（`padHintText` 返回空），只保留「在此滑动」；全屏触控板说明保留。
- **录音遮罩**：非取消态去掉重复的「正在听，文字会进入电脑输入框」；底部文案改为「松手后文字进入电脑输入框」（原来错误地写「点 ↑ 才发送」，普通主屏没有该按钮）。取消态保留「松开手指，取消并删掉这一轮的字 / 松开取消 / 滑回来继续说」。
- **VoiceMode**：录音按钮副标题缩短为「上滑取消」；取消区去掉「已上滑 xx%」百分比（保留进度条），按钮取消态提示缩短为「滑回来继续说话」。
- **设置页 footer**：目标应用、触控板、离开电脑、工具、安全说明、版本号均缩短；快捷短语 footer 缩短为「打开开关才显示在主屏；拖右侧把手排序」。
- **麦克风测试页**：顶部说明、底部说明、权限重复「已授权」、最近一轮空态和开始提示均缩短。
- **验证**：`./gradlew :app:assembleDebug :app:testDebugUnitTest` 通过；安装/截图时手机 USB 断开，真机视觉与震动尚待重连后复测。


### 第二十九波 震动修复 + 按钮舒适度 + 文字排版（2026-12-25 14:51）

- **震动不生效根因**：AndroidManifest 缺少 `android.permission.VIBRATE`，`LocalHapticFeedback.performHapticFeedback` 实际没有执行。补权限后真机 `dumpsys vibrator_manager` 在落指时出现新的 `dev.backseat.android` 触摸震动记录（effectId=0 / CLICK MEDIUM，约 80ms）；主屏与宽屏 TalkTab 的 onStart 均已调用 `HapticFeedbackType.LongPress`，VoiceMode 原有。注：ADB 第一次注入的触摸偶尔会丢，需重试。
- **按住按钮高度**：`HomeTalkBar` 胶囊 54dp → **60dp**（手机竖屏主屏），VoiceMode 300dp 上限不变。
- **触控板提示**：内嵌主屏触控板恢复说明，但每个功能单独一行：单指移动 / 轻点单击 / 双指滚动·捏合缩放 / 双指轻点右键 / 长按拖动 / 三指轻扫：… / 四指轻扫：…；颜色改为 `text3`（更淡），全屏触控板详细说明不变。
- **设置页文字**：`IosSettingsSection` footer 颜色从 `text2` 降到 `text3`、字号 13→12sp；上一波已缩短的 footer 保留，整体更不抢主体。
- **按钮文字加粗**：按键键帽的 caption 增加 SemiBold；快捷短语「管理」、短语页「＋ 添加短语」加粗为 SemiBold；其他原本已 SemiBold/Bold 的按钮（切换模式、全屏、按住说话）保持不变。
- **真机截图**：主屏 `/private/tmp/home-text-trim2.png`（按钮变高、触控板一行一项、无底部空闲提示）；设置页 `/private/tmp/settings-footer-trim.png`（footer 更淡更小）；震动记录见 `dumpsys vibrator_manager`（14:50:22.553 设备时钟，约等于主机 14:50:17.5 落指时刻）。


### 第三十波 主屏触控板提示改方案 A（2026-12-25 14:56）

- 用户从三方案中选择 **方案 A：按手指数四行、左对齐、固定标签列**。
- `TrackpadScreen` 嵌入模式：新增 `EmbeddedTrackpadHints`；内嵌 Box 内容对齐从 `Center` 改为 `TopStart`；提示块位于触控区左上角，标题「在此滑动」+ 四行：
  - 单指  移动 / 单击 / 长按拖动
  - 双指  滚动 / 捏合 / 轻点右键
  - 三指  切换桌面与调度中心
  - 四指  关闭
- 标签 `text3` 12sp Medium，动作 `text2` 12sp；行间距 3dp；三/四指动作仍读取当前设置。全屏触控板详细说明保留。
- 真机截图 `/private/tmp/home-trackpad-optionA2.png`；`assembleDebug` 通过。


### 第三十一波 主屏说话条上移 + 工具键缩小 + 清空/发送圆钮 + 触控板居中（2026-12-25 15:02）

- **主屏说话条**：去掉 `HomeTalkBar` 常驻状态文字行（不再显示「已发送 / 上滑取消 · 松手发送 / 语音」）；无权限时胶囊文案变「点击授权麦克风」，断开时「连接断开」；底部 padding 8→16dp，整体上移；胶囊 60dp 保持。
- **工具键缩小约 15%**：`CompactKeyCap` 默认高度 52→44dp，键盘图标键 52→44dp、图标 24→20dp，字号 21/14→19/13sp，圆角 12→10dp，行间距 8→7dp。
- **iOS 清空/发送圆钮**：`HomeTalkBar` 在 `hasDraft && !holding && !recording` 时显示左清空（红底 X）和右发送（绿底 ↑），52dp 圆形；`CompactHomeContent` 接 `vm.clearMacInput` / `vm.sendMacInput`；`HomePreviews` 传空回调。清空按钮真机点击后按钮消失、Mac 日志 `同步输入框（0 字）`；发送按钮未点（会向 DSH 当前输入框回车）。
- **触控板提示**：方案 A 的提示块放回触控区中间（`contentAlignment = Center`），块内四行保持左对齐、固定标签列。
- **真机截图**：空闲 `/private/tmp/home-buttons-idle.png`，草稿 `/private/tmp/home-buttons-draft2.png`；单测通过。


### 第三十二波 说话条继续上移 + 快捷短语卡片压缩（2026-12-25 15:05）

- `HomeTalkBar` 底部 padding 16→28dp；真机 idle 胶囊 bounds `[48,2448][1172,2628]`，下方留白更大。
- `HomePhraseCard` 压缩：卡片 padding top 4→2 / bottom 12→8dp；标题行「管理」按钮高度 36→32dp；去掉标题下 2dp spacer。
- `PhraseGrid` / `PhraseChip` 增加 `compact` 选项（默认 false，主屏卡片传 true）：行/列间距 8→6dp、短语按钮最小高度 48→44dp、内边距 12/8→10/6dp、圆角 12→10dp；其他调用保持原尺寸。
- 真机截图 `/private/tmp/home-raised-compact.png`；单测通过。


### 第三十三波 触控板提示标题改为手指图标（2026-12-25 15:08）

- 对齐 iOS `hand.point.up.left`：移除触控区「在此滑动」文字，连接时显示 30dp 手指点击图标；新增 `res/drawable/ic_touch_app.xml`（Material touch_app 矢量，Compose Icon 用 text3 / onSurfaceVariant tint）。
- 未连接 Mac 时仍显示「未连接 Mac」文字；四行手势速查表保留，居中块内左对齐。
- 真机截图 `/private/tmp/home-touch-icon.png`；`assembleDebug` + 单测通过。


### 第三十四波 工具栏震动 / 橙色高亮 / 全屏触控板精简 / 设置值右对齐 / VoiceMode 重排（2026-12-25 15:19）

- **工具键震动**：`HomeKeysSection` 的 4 个键 + 所有按键（更多）按钮点击加 `HapticFeedbackType.LongPress`；主屏清空/发送圆钮也加。最初用 `TextHandleMove` 在真机未记录到震动，改用 LongPress 后 `dumpsys vibrator_manager` 出现 15:16:35 / 15:17:10 的 `dev.backseat.android` 触摸震动。
- **“更多”橙色高亮**：修正键盘按钮选中态圆角（12→10dp）和边框颜色（选中时同 accentFill，不再留灰色描边），真机截图 `/private/tmp/more-toolbar-fixed2.png`。
- **全屏触控板**：移除左右键按钮、最近操作 / 当前设置 / 长手势说明 / 顶部说明和 host 技术文字；WebSocket 状态仅未就绪或断开时显示（compact 文案）；主屏与全屏统一使用手指图标 + 四行速查表。真机截图 `/private/tmp/trackpad-fullscreen-clean.png`。
- **设置值右对齐**：`IosSettingsRow` 的 value `weight(1.35f, fill=false)` 改为 `weight(1.35f)`，值文本 `TextAlign.End` 真正贴到 chevron 前；真机截图 `/private/tmp/settings-right-aligned.png`。
- **VoiceMode 重排**：
  - 大按钮：窄屏 36% / 220..300dp → **24% / 160..200dp**；宽屏最大高 300→220dp。
  - 顶部 `VoiceInfoPanel` 不再在按住时切换为取消区；输入框预览常驻。
  - 输入框轮询去掉 `recording` 跳过，录音中 500ms 刷新（空闲 2s）；真机按住时通过 Mac POST `/api/input` 写入「实时预览测试」，预览卡在按住状态下实时显示，截图 `/private/tmp/voicemode-live-preview.png`。
  - 取消提示改由大按钮自身状态显示（「上滑取消」→ 红底「松开 取消」），不再挡住顶部输入文字。
- 单测通过。


### 第三十五波 发送快捷键设置（2026-12-25 15:37）

- **设置**：新增 `SendShortcut`（Enter / Shift+Enter / Ctrl+Enter / Alt+Enter / ⌘+Enter），默认 Enter；持久化在 `backseat_settings` 的 `send_shortcut`。设置 → 快捷操作 新增「发送快捷键」iOS Picker 行，值右对齐；真机验证 5 个选项、选择 Ctrl+Enter 重启后仍保持，测试后已恢复默认 Enter。
- **生效范围**：主屏/语音模式发送圆钮（`sendMacInput` → `/api/key`）、快捷短语（`sendPhrase` → `/api/prompt`）、收件箱单条/全部（`InboxSender`）、Mac 输入框发送（`MacInputSyncPanel`）全部读取当前设置。
- **协议**：Android `BackseatApi.prompt/setInput` 增加 `sendKey`；Mac `/api/prompt`、`/api/input` 读取可选 `sendKey`（缺省 `enter`，兼容 iOS），`Keyboard.paste` 支持指定发送组合键；`/api/key` 与 WebSocket 的 ensureInput 列表补 `ctrl+enter` / `alt+enter`。Mac app 已重建并替换 `/Applications/Backseat.app`、重启连接。
- **截图**：设置行 `/private/tmp/settings-send-shortcut.png`，选项 `/private/tmp/settings-send-options.png`。
- **未做**：长按退格连删 + 审批/收件箱/Mac 输入框文案精简仍待用户确认；审批页目前只接 Claude Code PermissionRequest hook，DSH 原生工具审批尚未接入。


### 第三十六波 退格长按连删 + 收件箱/Mac 输入框文案精简（2026-12-25 15:51）

- **长按退格连删**：新增 `feature/keys/KeyRepeat.kt` 的 `Modifier.repeatableKeyPress`：按下立即触发一次，400ms 后每 80ms 触发，松手/取消/禁用/离开立即停；主屏 `CompactKeyCap`（退格）和完整按键表 `KeyCapButton` 都接入；读屏保留「删除一个字符」onClick。`HomeKeysSection` 每次触发带震动。
- 真机验证（Mac 已恢复辅助功能）：先经 Mac `/api/input` 写入 `abcdef`，长按退格约 1.5s 后输入框只剩换行；`abcd` 上连续点两次退格剩 `ab`；长按期间 Android 每 80ms 有震动记录。测试后已清空 Mac 输入框。
- **收件箱精简**：删除标题副标题、已连接提示、输入框 placeholder、空态长句、全部发送说明、隐私长段落、语音引擎说明、单条未连接提示；离线提示改「离线，连上 Mac 后发送」，label 改「记一条灵感」，空态「暂无内容」，权限提示「需要麦克风权限」；成功提示缩短。紧凑子页隐藏重复的「灵感收件箱」标题。
- **Mac 输入框精简**：删除空输入/未写入/刷新/连接说明提示、底部整段操作说明（含 MainActivity 里的版本）、重复读取 notice；只保留不可读警告「当前 App 读不到输入框，仍可写入或发送」和连接不可用短提示；placeholder 改「输入要写入 Mac 的文字」，支持文本「N 字 · 未写入」，按钮「写入编辑」→「仅写入」；紧凑子页传 `title=""` 隐藏重复标题。
- 真机截图：`/private/tmp/inbox-clean2.png`、`/private/tmp/mac-input-clean3.png`；单测通过。


### 第三十七波 Android 收尾清理（2026-12-25 15:56）

- 清理死代码：移除已被替换的 `VoiceCancelZoneVisual` 及其预览、`TrackpadScreen` 的 `socketStatusText` / `lastStatus` 与未使用按钮 imports、`MacInputSyncPanel` 的重复读取 notice / 多余提示；修正「所有按键」选中态的边框颜色/圆角（accentFill + 10dp）。
- 修复 lint 错误：`QuickSettingsTileService` 在 API 34+ 使用 PendingIntent 重载，旧 Intent 分支已有 API guard，加 `@SuppressLint("StartActivityAndCollapseDeprecated")` 说明；`./gradlew :app:lintDebug` 通过（仅剩非阻塞 warning）。
- 修复冒烟脚本：`main_ready` 支持紧凑手机单页（`compact_home_ready`）；全屏触控板步骤改为点击 `content-desc="全屏触控板"`、等待返回按钮出现，匹配精简后的全屏页。`--skip-install --walk-tabs` 通过。
- 最终验证：`:app:assembleDebug`、`:app:testDebugUnitTest`、`:app:lintDebug`、smoke 全通过；测试后已清空 Mac 输入框。
- 剪贴板说明（非 bug）：Mac `Keyboard.paste` 为可靠输入中文/多行文字临时使用剪贴板 + Cmd+V，约 1 秒后恢复原内容；用户若在 1 秒内复制新内容，不会覆盖新内容。
