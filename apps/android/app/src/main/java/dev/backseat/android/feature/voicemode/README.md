# 极致语音模式（Voice Mode）

Android 版 `apps/Phone/VoiceMode.swift`：一屏只有一个核心动作「按住说话」。
顶部是「切换模式」+ 前台 App，下面是电脑输入框预览、常用键行、大按钮（底部清空 / 发送）。
状态和回调仍由宿主（ViewModel）传入；输入框预览空闲时每 2 秒、录音中每 500ms 只读 `GET /api/input`，按住说话时也保持实时可见。

## 文件

| 文件 | 内容 |
|---|---|
| `VoiceModeScreen.kt` | 公开入口 `VoiceModeScreen`；窄屏 / 宽屏布局、顶部状态、`Modifier.talkGesture` 接线、触觉与无障碍语义 |
| `VoiceModePanels.kt` | 大按钮上方内容区：发送中/外部录音中、常驻的「电脑输入框」预览卡（读取失败/空/不可读/错误提示）；`VoiceCancelZoneVisual` 仅保留给预览/历史组件 |
| `VoiceModeVisuals.kt` | 大按钮各视觉状态、自绘图标（麦克风 / ✕ / ✓ / 返回）、录音波形、徽标、虚线圆角框、`formatElapsed` |
| `VoiceModePreviews.kt` | 8 个 `@Preview`（浅色待机、深色已发送、错误、未连接、未授权、平板宽屏、深浅手势态），不访问网络 |

## 公开 API

```kotlin
@Composable
fun VoiceModeScreen(
    connected: Boolean,
    recording: Boolean,
    frontApp: String,
    status: String,
    lastText: String?,
    error: String?,
    hasMicPermission: Boolean,
    onRequestPermission: () -> Unit,
    onStartTalk: () -> Unit,
    onStopTalk: () -> Unit,
    onCancelTalk: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
    remote: Boolean = false,          // 保留兼容；新版顶部不再显示「离开电脑模式」徽标
    applySafeInsets: Boolean = true,  // 可选：页面内部处理状态栏 / 导航栏安全区
    api: BackseatApi? = null,         // 可选：传了才会轮询电脑输入框预览
    host: String = "", port: Int = 0, token: String = "",
    hasDraft: Boolean = false,        // 最近一轮语音/插入后有未发送草稿（启用清空/发送）
    onSendKey: (String) -> Unit = {}, onSendText: (String) -> Unit = {},
    onClearInput: () -> Unit = {}, onSendInput: () -> Unit = {},
)
```

其余 `internal`：`VoiceButtonVisual`、`VoiceTalkButtonVisual`、`VoiceCancelZoneVisual`、`VoiceInfoPanel`、`formatElapsed` 等仅用于本 feature 与预览。

## 接法（Lead 在 MainActivity / 新壳里接）

建议整屏替换，放在 `Scaffold` 之外（页面自己铺背景、处理安全区）：

```kotlin
// MainScreen(...) 里，permissionLauncher 与 hasMicPermission 已有：
var voiceMode by rememberSaveable { mutableStateOf(false) }

if (voiceMode) {
    VoiceModeScreen(
        connected = state.connected,
        recording = state.recording,
        frontApp = state.frontApp,
        status = state.status,
        lastText = state.lastText,
        error = state.error,
        hasMicPermission = hasMicPermission,
        remote = state.remote,
        onRequestPermission = { permissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
        onStartTalk = vm::startTalk,
        onStopTalk = vm::stopTalk,
        onCancelTalk = vm::cancelTalk,
        onExit = { voiceMode = false },
    )
    return
}
```

入口按钮（哪里展示「极致语音模式」）由宿主决定，页面本身只提供 `onExit`。

- `onCancelTalk` 必须接真正的取消：`BackseatViewModel.cancelTalk()`（`VoiceSession.cancelRound()` + `/api/mic/end cancel=true`）；不要拿 `stopTalk` 代替，否则上滑取消仍会把这一轮发到 Mac。
- 大按钮底部「清空 / 发送」是真正可点的文字按钮（iOS 原版是左右滑手势）：仅在 `hasText = hasDraft || 输入框预览非空` 时可用；分别接 `vm::clearMacInput`（POST `/api/input` 置空）和 `vm::sendMacInput`（按 Mac `enter`）。
- 输入框预览：`macText == null` 表示当前 App 读不出输入框（如终端），`""` 表示能读但为空；错误优先以红字显示在卡片底部。
- 若放进已有 `Scaffold` 的 `padding` 里：传 `applySafeInsets = false` 或
  `Modifier.padding(padding).consumeWindowInsets(padding)`，避免重复留白。
- 深色 / 浅色自动跟随外层 `BackseatTheme`（使用 `MaterialTheme.backseatColors`）。

## 手势与状态

- 全页一个 `rememberTalkGestureState()`：底部大按钮挂 `Modifier.talkGesture(state, enabled, onStart, onEnd, onCancelArmedChanged)`；
  上方内容区只读取 `gesture.pressed / cancelArmed / cancelProgress`。
- 落指：`HapticFeedbackType.LongPress` → `onStartTalk()`；进入取消区再重震一次，滑回可发送区轻震（`TextHandleMove`）。
- 上滑达到 `TalkCancelThreshold`（150dp）：大按钮本身变成红底「松开 取消」，不再在顶部遮挡输入框预览；
  大按钮同步变成「松开 取消」。滑回按钮会恢复 Holding。
- 松手：取消区 → `onCancelTalk()`；否则 → `onStopTalk()`。同一手势恰好一次（`detectTalkGesture` 的
  `started / ended` 守卫；系统取消、连接断开、Composable 销毁走 `finally` 的取消分支，也是恰好一次）。
- `enabled` 的坑：按下后 ViewModel 立刻把 `recording = true`，所以 `enabled` 不能因 `recording` 变成 false
  （否则 `pointerInput` 的 key 变化会重启手势并误走取消）。实现为
  `hasMicPermission && connected && (!recording || gesture.pressed)`：
  按住期间始终启用；手指不在按钮上且 recording / 收尾时禁用按住手势；连接中断时进行中的手势按取消安全收尾。
- 无权限：大按钮整块 `clickable` → `onRequestPermission()`。
- `recording && !pressed && status 含「收尾 / 发送中」`：显示「正在发送…」，按钮不可再按。
- `recording && !pressed` 其他情况（例如 TalkBack 语义点击开始）：按钮变「正在说话… / 点击结束并发送」，
  点击 → `onStopTalk()`；无障碍自定义动作「取消这一轮」→ `onCancelTalk()`。

反馈优先级（大按钮上方的卡片）：

1. `recording` 且 `status` 进入收尾 → 「正在发送…」
2. 外部开始录音 → 「正在说话…」
3. `error` 非空 → 红底错误卡片（错误优先）
4. `lastText` 非空 → 「已发送」+ 可滚动识别文字
5. `status == "已发送"` / `"已取消"` → 对应的结论卡片
6. 其他非空 `status` → 居中提示
7. 无内容 → 待机提示（未授权 / 未连接时说明原因，否则「准备就绪」+ 一句说明）

## 布局

- 宽 >= 600dp（平板 / 横屏）：顶部状态 + 左信息区（43%）/ 右大按钮（57%，居中，最大 420dp × 220dp）。
- 窄屏：顶部状态（退出胶囊 + 连接点 + 前台 App 胶囊[+ 离开电脑模式]）+ 中部常驻输入框预览 +
  底部大按钮，高度 = 可用高度 × **0.24**，限制在 **160..200dp**；按钮明显缩小，输入框预览实时可见。
- 内容区最大宽 1040dp 居中（很大平板不拉伸）。

## 已知限制

- 录音中只显示波形与本地计时（从落指开始计），不显示输入电平（电平在 `MicTestScreen`）。
- 不包含 iOS 版的横向快滑「清空 / 发送」与 Mac 输入框文字预览；只保留按住说话 + 上滑取消一个核心动作。
- `AppUiState.recording` 为 true 且手指不在按钮上时（例如未来前台服务的「结束 / 取消」通知动作之外的外部开始），
  本页只提供「点击结束并发送」/ 无障碍「取消这一轮」，没有自动接管计时。
- 无障碍：大按钮存在合并语义（`contentDescription` / `stateDescription` / `role=Button`）。TalkBack 下「点按大按钮 → 开始说话」、录音中再点按结束并发送，另有自定义动作「取消这一轮」可用；纯触摸的上滑取消手势对 TalkBack 用户不可用。
- 未在真机 / 模拟器上跑过（本次无连接设备），交互只用编译 + Preview 验证；上滑手感与渲染需真机验收。
- 没有为 `VoiceModeScreen` 新增单元测试（Compose 手势回调测试需 instrumented / Robolectric 环境，不在本次范围）。

## 验证

```bash
source /Users/lihaisong/tools/android-env.sh
cd apps/android
./gradlew :app:assembleDebug
```

结果：`BUILD SUCCESSFUL`（2026-12-24，与 task-11 / task-12 的 WIP 改动一起编译通过）。
