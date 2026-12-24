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
- 按住说话：`AudioRecord` 16 kHz / 单声道 / PCM16 → `/api/mic/start` → `/api/mic/chunk` → `/api/mic/end`
- 常用键：回车、退格、Esc、Tab（`/api/key`）
- 文字输入：`/api/prompt`
- mDNS 发现（`_backseat._tcp`）与手动地址/配对码并存
- 「语音 / 触控板 / 审批 / 设置」四个 tab；手机底部 tab，宽屏左侧 tab 栏
- 触控板 HTTP v1：单指移动、单击/双击/三击、两指滚动、两指轻点右键、左/右键按钮（暂不支持按住拖拽/缩放）
- 目标 App 选择器（`/api/apps`、`/api/target`）
- 审批页与高风险提示（`/api/approval`），离开电脑模式 `/api/mode`
- 设置页：目标 App、离开电脑模式、解除配对

2026-12-24 已在 Xiaomi 23078RKD5C（Android 16）真机验证：通过已有 token 连接 Mac，按住说话由 Mac 微信输入法成功插入文字，回车/退格和 `/api/prompt` 文字输入生效。4 位配对码路径尚未真机验证。

## 还没有做 / 待完善

- WebSocket 8788 低延迟通道、触控板按住拖拽/捏合缩放、三/四指手势与灵敏度设置
- 真正平板双栏布局、大屏触控板专项布局、分屏/折叠屏验证
- 极简语音模式、完整按键面板、输入框同步、快捷短语、麦克风测试、上滑取消
- 离线灵感收件箱与本地语音识别
- 后台/通知、快捷设置磁贴、通知动作、Android 14+ 麦克风前台服务
- 健壮的断线重连/长轮询、设置持久化、审批真实 pending 与真机多指验证
- 单元/UI 测试、发布签名、应用图标

## 说明

- 原型阶段使用局域网明文 HTTP（Backseat Mac 的现状），只在可信局域网使用；不要在公网暴露 8787/8788。
- 原型代码目前是 4 个 Kotlin 文件：`MainActivity.kt`、`BackseatViewModel.kt`、`BackseatApi.kt`、`VoiceSession.kt`。并行开发前会按任务拆解里的目录约定整理。
