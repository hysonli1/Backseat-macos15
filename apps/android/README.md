# Backseat Android

Backseat 的 Android 客户端（手机 + 平板，同一 APK）。当前是 **0.1.0 原型**，用于验证与 Mac 端的最小闭环：配对 → 状态 → 按住说话 → 常用键 → 文字输入。

完整任务拆解见 [docs/android-port-task-breakdown.md](../../docs/android-port-task-breakdown.md)。

## 环境

- JDK 21
- Android SDK：`platforms;android-35`、`build-tools;35.0.0`、`platform-tools`
- Gradle 8.11.1（用仓库里的 wrapper 即可）
- 本机可直接 `source ~/tools/android-env.sh`（如果脚本存在）

```bash
cd apps/android
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell monkey -p dev.backseat.android -c android.intent.category.LAUNCHER 1
```

APK 位置：`apps/android/app/build/outputs/apk/debug/app-debug.apk`

## 小米 / HyperOS 首次安装

在手机的 **设置 → 开发者选项** 里需要打开：

- **USB 安装**（允许通过 USB 安装 APK）
- **USB 调试（安全设置）**（允许 adb 模拟输入；否则 `adb shell input` 会报 `INJECT_EVENTS` 权限错误）

只开“USB 调试”不够：`adb install` 可能报 `INSTALL_FAILED_USER_RESTRICTED: Install canceled by user`。

连接后先确认：

```bash
adb devices -l
adb shell getprop ro.product.model
adb shell getprop ro.build.version.release
```

## 使用原型

1. Mac 上运行 Backseat（菜单栏有图标），确认手机和 Mac 在同一局域网。
2. 打开 Android App，填 Mac 的局域网 IP（或 `xxx.local`）、端口 `8787`、Mac 菜单栏里显示的 4 位配对码。
   - 原型也保留了“已有 token（高级）”输入框，方便测试；正式版本会弱化或移除。
3. 点“连接 Mac”。连接成功后主页显示前台 App 和待审批数量。
4. 按住大按钮说话，松开发送；也可点常用键或输入一段文字。

## 当前原型已实现

- 手动配对（`POST /pair`）+ token 保存
- `/api/state` 轮询
- 按住说话：`AudioRecord` 16 kHz / 单声道 / PCM16 → `/api/mic/start` → `/api/mic/chunk` → `/api/mic/end`；语音输入链路排查可看 `adb logcat -s BackseatVoice`（engine / 分片 / 峰值 / Mac 返回），触控板手势看 `BackseatTrackpad`
- 常用键：回车、退格、Esc、Tab（`/api/key`）
- 文字输入：`/api/prompt`
- mDNS 发现（`_backseat._tcp`）与手动地址/配对码并存
- 手机 compact（<720dp）退出语音模式后是 **iOS 风格单页**：header（连接胶囊/离开电脑/语音模式 + 审批/收件箱/Mac 输入框/设置）→ 状态卡 → 内嵌可交互触控板 → 快捷短语 → 常用键行 → 底部紧凑说话条；子页复用设置/审批/收件箱/Mac 输入框/全屏触控板
- 手机单页对齐真实 iOS：header 用圆形图标按钮（波形=语音模式、滑杆=设置），状态卡显示 Claude 状态（空闲 / 工作中 / 完成 / 等你回复 + 项目 + 最新内容）；默认外观改为深色（已有保存偏好不受影响）
- 宽屏：720–999dp 左侧 tab 栏；≥1000dp 真正双栏（左语音、右触控板/审批/收件箱/设置）
- 触控板：单指移动、单击/双击/三击、两指滚动、两指轻点右键、左/右键按钮；v2 已加 WebSocket 低延迟、长按 0.45s 拖拽、双指捏合缩放、fling 惯性；两指滚动用净间距/净平移判定并连续两帧确认捏合（阈值 1.65），关闭会触发 Mac 约 20s 断线的客户端 ping
- 目标 App 选择器（`/api/apps`、`/api/target`）
- 审批页与高风险提示（`/api/approval`），离开电脑模式 `/api/mode`
- 设置页（iOS grouped 风格，`ui/theme/IosSettings.kt`）：外观分段、快捷短语、目标 App、触控板（鼠标灵敏度/三指/四指 + Android 额外滚动灵敏度/触觉反馈）、连接、离开电脑模式、麦克风测试、解除配对；组标题在外、说明在卡片下、行间分割线、圆形滑块
- 完整按键面板（所有按键展开）、快捷短语持久化与管理、Mac 输入框同步（读取/编辑/写入/发送/清空）
- 按住说话上滑取消手势
- 设置页内麦克风测试（实时电平、engine、耗时）
- 「收件箱」tab：本地离线队列、手动文本、系统中文语音识别、单条/全部发送
- 设置持久化：外观（跟随系统/浅色/深色）、触觉反馈、鼠标/滚动灵敏度、三指/四指动作、目标 App；iOS 风格深浅主题（珊瑚橙；深色背景/卡片/按键已整体提亮一档）
- 语音前台服务：按住说话时启动，通知「正在说话」+ 结束并发送 / 取消 / 打开 Backseat
- Mac 端 `Backseat Mic` 回环驱动已修复：`ReadInput` 读取最近已写入帧而不是按 `mInputTime` 抢占，避免微信输入法收到静音后切回内置麦克风
- 审批高优先级通知（带允许/拒绝/交回电脑动作）、快捷设置磁贴（打开 App）、POST_NOTIFICATIONS 请求
- 8 个测试类 / 70 个 JUnit 单元测试；`scripts/android-smoke.sh` 冒烟脚本（支持 `--walk-tabs`）；`TESTING.md`
- 触控板读取设置：鼠标/滚动灵敏度实时生效、触觉反馈、三/四指轻扫（SPACES/PAGES，WS 下 open/key，HTTP 按键回退）
- 极致语音模式全屏页（顶栏波形按钮进入，对齐真实 iOS）：顶栏「切换模式」+ 前台 App 胶囊；「电脑输入框」预览卡（每 2 秒读 `/api/input`，区分空/读不出/文本）；常用键行（复用 5×4 所有按键）；大按住说话区域；底部「清空 / 发送」文字按钮（`hasDraft` 或有文本时可用）；上滑取消、计时/波形、错误提示
- 默认进入极致语音模式并记住上次选择（对齐 iOS `voiceMode`）；审批 pending 时在语音页/任意非审批 tab 自动弹出底部审批卡（拒绝/允许/交回电脑）
- 审批通知深链：点击通知打开审批 tab（EXTRA_OPEN_TAB / EXTRA_APPROVAL_ID，onCreate/onNewIntent）
- 自适应应用图标：珊瑚橙底 + 白色麦克风
- 手机单页内嵌触控板（`TrackpadScreen` 新增 `embedded/onExpand/showHeader` 可选参数）、全屏触控板子页、iOS 风格 5×4 浮动「所有按键」面板（方向键倒 T，18 键全部显示；长按键盘键仍可打开完整 22 键表）、快捷短语编辑对话框
- 手机烟雾测试 `--walk-tabs` 适配单页子页，并支持图标 content-desc 与首次 tap 重试

2026-12-24 已在 Xiaomi 23078RKD5C（Android 16）真机验证：token 与 4 位配对码连接、mDNS 发现、按住说话由 Mac 微信输入法成功插入文字、上滑取消、WebSocket 触控板移动、审批拒绝真实 hook、浅/深色主题切换、说话期间前台服务通知、审批高优先级通知、快速点按无崩溃、极致语音模式（发送/取消/返回）、手机横屏 MEDIUM 侧栏与模拟宽屏双栏、手机 iOS 风格单页（内嵌触控板/子页/所有按键/短语/上滑取消/审批弹层/深链/旋转/深浅色）等已通过；其余见任务拆解。

## 还没有做 / 待完善

- 真机验收：后台/息屏按住说话（普通按住时切后台会被系统取消触摸手势；需用 TalkBack 单点开始进入外部录音后再测；通知内联按钮已在 HyperOS 长按展开后验证）
- 平板横屏 / 宽屏最新 UI（等连接平板后再做；手机不考虑横屏）
- VoiceMode「发送 →」真实点击（会向 Mac 前台应用发送回车，暂未向当前 DSH 会话发测试消息）
- 可选项：Compose / Robolectric 仪器测试、更多手势单测；触摸延迟暂不处理

当前版本：**0.2.0**（versionCode 2）。触控板与语音逐帧诊断日志只在 debug 构建输出（`BackseatTrackpad` / `BackseatVoice`）；release 构建自动关闭。

测试与冒烟：

```bash
cd apps/android
./gradlew :app:testDebugUnitTest
./scripts/android-smoke.sh --walk-tabs --skip-install
```

详情见 [TESTING.md](TESTING.md)。

## release 构建

```bash
cd apps/android
cp keystore.properties.example keystore.properties   # 填入自己的 keystore 信息（已 gitignore）
./gradlew :app:assembleRelease
```

本机已生成 `keystore.properties` 和 `backseat-release.keystore`（均被 gitignore，不提交）；现在 `assembleRelease` 会产出可安装的签名包 `app/build/outputs/apk/release/app-release.apk`。**请备份 keystore 和本地 properties 里的密码**，后续升级必须用同一把 key。没有该配置时仍会构建未签名 `app-release-unsigned.apk`。
`keystore.properties` / `*.jks` / `*.keystore` 不提交到仓库。

## 说明

- 原型阶段使用局域网明文 HTTP（Backseat Mac 的现状），只在可信局域网使用；不要在公网暴露 8787/8788。
- 代码已按 `data/`、`audio/`、`feature/` 分包；协议层统一在 `data/BackseatApi.kt`。
