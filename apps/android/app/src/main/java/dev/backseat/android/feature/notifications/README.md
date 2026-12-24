# Android 通知 / 后台语音 / 快捷设置磁贴（task-8, notify）

当前状态：代码已实现，`./gradlew :app:assembleDebug` 通过；**未做真机验证**，App 侧接线由 Lead 完成。
本模块只改了 `feature/notifications/`、`service/` 和 `AndroidManifest.xml`，未改 MainActivity / ViewModel /
BackseatApi / audio / build.gradle。

## 文件

| 文件 | 说明 |
|---|---|
| `service/VoiceForegroundService.kt` | 按住说话的麦克风前台服务、渠道「语音输入」、通知动作、错误回读 |
| `feature/notifications/BackseatNotifications.kt` | 审批通知 helper：渠道、权限判断、同 id 更新/取消、点击与内联动作 |
| `feature/notifications/ApprovalActionReceiver.kt` | 通知按钮「允许 / 拒绝 / 交回电脑」→ `BackseatApi.approval` |
| `feature/notifications/QuickSettingsTileService.kt` | 快捷设置磁贴：打开 Backseat |
| `app/src/main/AndroidManifest.xml` | 新增权限、2 个 service、1 个 receiver |

## Manifest 变更摘要

- 权限：`POST_NOTIFICATIONS`、`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_MICROPHONE`（`RECORD_AUDIO` 已有）。
- `.service.VoiceForegroundService`：`exported="false"`、`foregroundServiceType="microphone"`、`stopWithTask="false"`。
- `.feature.notifications.ApprovalActionReceiver`：`exported="false"`，无 intent-filter（只接受本 App 显式 PendingIntent）。
- `.feature.notifications.QuickSettingsTileService`：`exported="true"`、`android:permission="android.permission.BIND_QUICK_SETTINGS_TILE"`、
  `QS_TILE` intent-filter、label/icon。
- **没有改** Activity 的 launchMode；点击通知/磁贴通过 Intent flags 复用现有 `MainActivity`。

---

## 1. 语音前台服务

### 公开 API

```kotlin
class VoiceForegroundService : Service() {
    interface TalkActionListener {
        fun onStopRequested()      // 通知「结束并发送」→ 请调 stopTalk()
        fun onCancelRequested()    // 通知「取消」→ 请调 cancelTalk()
    }

    companion object {
        const val CHANNEL_ID_VOICE = "backseat_voice"
        const val NOTIFICATION_ID_VOICE = 1001

        @JvmStatic @JvmOverloads
        fun start(context: Context, onError: ((String) -> Unit)? = null): Boolean
        @JvmStatic fun stop(context: Context)
        @JvmStatic fun setTalkActionListener(listener: TalkActionListener?)
        @JvmStatic fun isRunning(): Boolean
        @JvmStatic fun ensureVoiceChannel(context: Context)
    }
}
```

行为：

- `start()`：预检 `RECORD_AUDIO`，然后 `ContextCompat.startForegroundService`。任何同步失败（API 31+ 后台启动限制
  `ForegroundServiceStartNotAllowedException`、`SecurityException` 等）被捕获，调用 `onError(中文原因)` 并返回 `false`，
  不会崩溃。`true` 只代表已把请求交给系统，不代表 `startForeground()` 已成功。
- 服务内 `startForeground()`：**API 29+** 用带 `ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE` 的三参版本；
  API 26–28 用两参版本。若这里失败（如权限被中途撤销 / 系统拒绝），服务自动 `stopSelf()` 并通过最近一次
  `onError` 回调上报，不会崩溃。
- `stop()`：`stopService` + 移除通知；幂等，可在任何线程、`onCleared()` 中调用。不会自己结束 ViewModel 的录音轮次。
- 通知（渠道「语音输入」，`IMPORTANCE_LOW`，静音、无振动、常驻）：
  - 标题「正在说话」，正文「Backseat 正在使用麦克风 · 点按返回」；
  - 动作按钮：**结束并发送**、**取消**、**打开 Backseat**；点通知正文也打开 `MainActivity`；
  - `onlyAlertOnce`、`setSilent`、`CATEGORY_SERVICE`、`FOREGROUND_SERVICE_IMMEDIATE`；
  - 通知正文**不含 token / host / port**；
  - 渠道/通知 ID 与审批通知不冲突（语音 1001，审批 2000+，失败提示 1090）。
- API 33+ 未授予 `POST_NOTIFICATIONS` 时仍可启动前台服务（系统限制为不在通知栏显示；任务管理器里可见），
  所以 `start()` 不把通知权限作为前提。`RECORD_AUDIO` 是前提。
- 服务不监听 Activity 生命周期，切后台/息屏不会停。用户在最近任务划掉 App 时，`onTaskRemoved()` 会派发取消
  （调用已注册 listener 的 `onCancelRequested()`）并停止服务与通知。
- 通知动作依赖 ViewModel 注册的 listener；未注册时动作只会关闭服务/通知，**不会**结束或取消 ViewModel 的
  录音轮次（会打 `Log.w`）。

### Lead 接线步骤（ViewModel / MainActivity）

1）ViewModel `init` 注册通知动作；`onCleared()` 反注册并停止服务：

```kotlin
init {
    if (_ui.value.token.isNotBlank()) startPolling()
    VoiceForegroundService.setTalkActionListener(object : VoiceForegroundService.TalkActionListener {
        override fun onStopRequested() = stopTalk()
        override fun onCancelRequested() = cancelTalk()
    })
}

override fun onCleared() {
    VoiceForegroundService.setTalkActionListener(null)
    VoiceForegroundService.stop(getApplication())
    // ...原有清理（cancel jobs、voice?.abort()、super.onCleared()）
}
```

2）`startTalk()`：通过 `held` / `token` / `host` / `port` 校验后调用一次：

```kotlin
VoiceForegroundService.start(getApplication()) { message ->
    _ui.update { it.copy(error = message) }
}
```

建议：FGS 启动失败**不要**中止本轮——App 仍在前台时 `AudioRecord` 照常可用，把 `onError` 写进 `state.error`
即可。注意别让后续 `_ui.update` 立刻把该错误清掉（`startTalk` 成功分支的 update 不要带 `error = null`，或
等状态更新后再调用 start）。回调可能在主线程或调用线程触发，不要做阻塞操作，也不要捕获 Activity。

3）所有结束/取消路径都调用 `VoiceForegroundService.stop(getApplication())`：

- `stopTalk()`：`if (!held) return` 之后、`held = false`（含 `session == null` 的早退分支）处；
- `cancelTalk()`：`held = false` 处；
- `disconnect()`、`onCleared()`；
- `startTalk()` 的 `catch` 和 `!held || generation != talkGeneration` 的失效轮次分支；
- 其它任何使这一轮不再录音的地方。

例如：

```kotlin
fun stopTalk() {
    if (!held) return
    held = false
    VoiceForegroundService.stop(getApplication())
    // ...原有 endMic / stop() 收尾
}

fun cancelTalk() {
    if (!held) return
    held = false
    VoiceForegroundService.stop(getApplication())
    // ...原有 cancelRound() 收尾
}
```

先 `stop()` 再继续网络收尾即可：通知立即消失，`endMic` / `cancelRound` 在 `viewModelScope` 里继续完成。
（若想「收尾中」仍保留通知，可把 `stop()` 移到所有分支末尾，但务必覆盖全部分支。）

4）**不要**在 `MainActivity.onPause/onStop/onDestroy` 调 `stop()`，否则切后台/息屏时前台服务立刻消失；
`onCleared()` / `stopTalk` / `cancelTalk` 已覆盖用户离开场景。

5）Android 13+ 的运行时通知权限（MainActivity；建议主界面进入时，与麦克风权限分开/顺序请求）：

```kotlin
val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
    // 可选：刷新 UI / 提示
}
LaunchedEffect(Unit) {
    if (Build.VERSION.SDK_INT >= 33 &&
        !BackseatNotifications.hasNotificationPermission(context)
    ) {
        notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}
```

拒绝通知权限**不要**阻止按住说话；前台服务仍可运行，只是不显示通知与动作按钮。

### 系统限制

- 前台服务必须在 App 仍处于前台时发起（用户按住按钮那一刻），这同时满足 Android 14+ 对
  `while-in-use` 权限 + `FOREGROUND_SERVICE_TYPE_MICROPHONE` 的要求；在后台/息屏状态下不能新发起一轮
  说话。若从后台误调 `start()`，会被捕获并通过 `onError` 返回可读原因。
- 已发起后切后台/息屏可继续；小米 HyperOS 等厂商可能额外要求「后台运行 / 无限制省电 / 自启动」，且
  被系统杀进程后录音必然停止（无解）。Android 15/16 的更多行为需真机验证。
- 未授权 `POST_NOTIFICATIONS` 时用户看不到通知动作，只能回到 App 用顶部「取消」/松手结束。
- 用户强行停止应用时服务与录音会被系统终止。

---

## 2. 审批通知

### 公开 API

```kotlin
object BackseatNotifications {
    const val CHANNEL_ID_APPROVALS = "backseat_approvals"   // IMPORTANCE_HIGH
    const val CHANNEL_ID_STATUS = "backseat_status"         // IMPORTANCE_DEFAULT
    const val EXTRA_APPROVAL_ID = "dev.backseat.android.extra.APPROVAL_ID"
    const val EXTRA_OPEN_TAB = "dev.backseat.android.extra.OPEN_TAB"
    const val TAB_APPROVALS = "approvals"

    fun hasNotificationPermission(context: Context): Boolean
    fun canPostNotifications(context: Context): Boolean
    fun ensureChannels(context: Context)
    fun approvalNotificationId(approvalId: String): Int

    @JvmOverloads
    fun showApproval(
        context: Context, approval: PendingApproval,
        host: String? = null, port: Int? = null, token: String? = null,
    ): Int

    @JvmOverloads
    fun syncApprovals(
        context: Context, approvals: List<PendingApproval>,
        host: String? = null, port: Int? = null, token: String? = null,
    )

    fun cancelApproval(context: Context, approvalId: String)
    fun cancelAllApprovals(context: Context)
}
```

- 两个渠道自动创建（幂等）：**审批提醒** `IMPORTANCE_HIGH`（横幅/响铃/振动，可带锁屏隐藏内容）与
  **审批结果与提醒** `IMPORTANCE_DEFAULT`（内联动作失败提示）。渠道创建后重要性由用户控制，本模块不覆盖。
- 展示内容：
  - 标题「需要审批 · 项目」；命中高风险规则时「⚠ 高风险审批 · 项目」+ 红色强调 + BigText 中列出规则名；
  - 正文「工具：操作」/「操作」；BigText：项目、工具、操作、详情（最多 600 字）、高风险规则；
  - `VISIBILITY_PRIVATE`（锁屏不显示明文）、`PRIORITY_HIGH`、`onlyAlertOnce=true`、`autoCancel=false`；
  - 高风险规则只读复用 `feature/approvals/ApprovalRisk.scanApproval`（仅提示，不放宽任何权限）。
- 通知 ID：`2000 + abs(approval.id.hashCode()) % 100000`，同 id 始终映射同一通知 → `notify` 原地更新；
  与语音 1001、失败提示 1090 不冲突。不同审批 id 理论哈希碰撞概率约 1/100000。
- 点击通知：打开 `MainActivity`（`NEW_TASK | CLEAR_TOP | SINGLE_TOP`）。Intent extras：
  `EXTRA_APPROVAL_ID = 审批 id`、`EXTRA_OPEN_TAB = "approvals"`。**当前 MainActivity 未读取**；Lead 可选在
  onCreate/onNewIntent 中读取后切到「审批」tab，不读也能正常打开 App。
- 内联动作（仅当 host 非空、port ∈ 1..65535、token 非空时显示）：**允许 / 拒绝 / 交回电脑** →
  decision `allow / deny / terminal`。按钮 PendingIntent 为**显式 + `FLAG_IMMUTABLE`**，指向
  `exported="false"` 的 `ApprovalActionReceiver`；Receiver `goAsync()` + `Dispatchers.IO` 协程调用
  `BackseatApi().approval(host, port, token, id, decision)`（超时 8s）。
  - 成功：取消该审批通知；把 id 加入本类私有 prefs 的 decided 集合，滞后的 `/api/state` 轮询不会重弹；
    等该 id 从 pending 消失后自动清理。
  - 失败：**保留原审批通知**，另发普通优先级提示「审批操作未提交：… 点按打开 Backseat 重试」；
    若通知全被关闭，手动打开 App 即可回退处理。
  - 参数不完整（例如系统恢复旧通知）：不崩溃，发失败提示。
  - 回调只发 POST，不直接改 ViewModel 的 StateFlow；UI 由下一次 2s 轮询更新。
- **敏感数据**：host / port / token 只出现在 PendingIntent extras（显式、不可变，由系统 PendingIntent 记录持有），
  **不进入通知标题/正文/subText/日志**，也不写入本类的 `backseat_notifications` SharedPreferences
  （只存审批 id 集合与审批内容+动作参数的 SHA-256 摘要，用于判断内容是否变化）。token 仍会经过系统
  `system_server` 的 PendingIntent 记录。
- **无通知权限 / 用户关闭通知**：`showApproval`/`syncApprovals` 安静跳过（仍清理过期记录），不崩溃；
  授权后下一次成功 `syncApprovals` 自动补发仍 pending 的审批（已被用户划掉但内容未变的，用 `onlyAlertOnce` 防打扰）。
  `cancel*` 不需要通知权限。
- **同步语义**（`syncApprovals`）：
  - 新审批 → 高优先级通知；
  - 仍 pending 且内容/动作参数未变、通知仍在通知栏 → 不重复 `notify`；
  - 内容变化，或通知被清掉/权限恢复但仍 pending → 同 id 更新/补发；
  - 不再 pending → 取消通知、清理记录；
  - 通过通知动作成功处理但轮询滞后 → 不重弹，等它消失；
  - 没有通知权限 → 只清理过期记录后返回。
- **`syncApprovals` 只在成功获取 `/api/state` 之后调用**，传入完整 `mac.pending`。断网时**不要**用空列表调用
  （空列表 = 确实没有待审批，会取消所有审批通知）；解除配对/退出用 `cancelAllApprovals`。
- `cancelApproval(context, id)`：取消单条通知，并把该 id 本地屏蔽到它从 pending 消失（避免 App 内处理成功后
  的滞后轮询重弹）。`showApproval` 会解除屏蔽；`cancelAllApprovals` 清空全部记录、所有审批通知与失败提示。
- 用户手动划掉一条仍 pending 的通知：下一次成功轮询会重新弹出（若不想重新弹，请在 App 内处理或
  `cancelApproval`）。
- 无推送（FCM）：审批通知依赖 ViewModel 进程存活时轮询 `/api/state`；进程被杀/深度休眠时收不到新审批，
  后台 Doze / OEM 省电也可能延迟。本模块不提供常驻轮询前台服务。

### Lead 接线步骤（ViewModel / MainActivity）

- `pair()` 成功拿到 `mac` 后：

```kotlin
BackseatNotifications.syncApprovals(getApplication(), mac.pending, host, port, token)
```

- `startPolling()` 中每次 `api.state(...)` 成功之后：

```kotlin
BackseatNotifications.syncApprovals(getApplication(), mac.pending, s.host, port, s.token)
```

  （`port` 是解析后的 Int；`catch` 分支/断网时不要调用。）

- `disconnect()`：`BackseatNotifications.cancelAllApprovals(getApplication())`。
- `decideApproval()` 成功后可立即 `BackseatNotifications.cancelApproval(getApplication(), approval.id)`，
  让通知马上消失；不加的话下一次成功轮询也会自动取消。该函数自带屏蔽，不会因滞后轮询重弹。
- 可选深链：`MainActivity` 初始 Intent / `onNewIntent` 读取 `BackseatNotifications.EXTRA_OPEN_TAB` 等于
  `TAB_APPROVALS` 时切到「审批」tab（需要 Lead 小幅改 MainActivity；不改不影响通知展示与打开 App）。
- 运行时 `POST_NOTIFICATIONS` 引导见上面语音部分第 5 点。

### 安全 / 明文 HTTP 说明

- 审批动作走局域网**明文 HTTP**（Mac 端 Backseat 的现状）；仅应在可信 Wi-Fi / VPN 使用，不要把 8787 暴露到公网。
- 审批通知的内联按钮让用户无需打开 App 即可允许/拒绝；锁屏上是否显示按钮取决于系统锁屏设置与通知可见性
  （本通知设 `VISIBILITY_PRIVATE`）。如果想更保守，可以调用 `syncApprovals` 时不传 token（只显示通知，点开
  App 处理）。
- Receiver `exported="false"`，PendingIntent 显式 + `FLAG_IMMUTABLE`；不会暴露可被第三方 App 触发的隐式广播。
- 审批 id 与 content 的 SHA-256 摘要存在 App 私有 prefs 中（`MODE_PRIVATE`），不写外部存储；token 不落盘。

---

## 3. 快捷设置磁贴

- `QuickSettingsTileService`：用户在系统「快捷设置 → 编辑」里手动添加「Backseat」磁贴（固定
  `STATE_INACTIVE`，不是开关；副标题「打开 App」）。
- 点击：未锁屏直接打开；锁屏时 `unlockAndRun { ... }` 解锁后打开。API 34+ 用
  `startActivityAndCollapse(PendingIntent)`，API 26–33 回退到（已废弃的）Intent 重载。
- 打开失败时 Toast「无法打开 Backseat，请从桌面启动」，不崩溃。无需运行时权限。
- Manifest 已含 `BIND_QUICK_SETTINGS_TILE` 与 `QS_TILE` intent-filter，无需 Lead 再接线。

---

## 4. 已知限制 / 未做

- **未真机验证**；本次只完成编译验证（见下）。锁屏/后台录音、通知动作、内联审批、磁贴在真机上均待验收。
- 无 FCM 推送；没有审批时没有常驻轮询前台服务。若要「App 退到后台仍持续收审批通知」，当前依赖
  ViewModel 存活期间的 2s 轮询；进程被杀/深度休眠则收不到。
- 通知内联动作成功后不主动更新 ViewModel 的 StateFlow（下一次轮询同步 UI）；是否即时更新由 Lead 决定。
- 通知小图标 / 磁贴图标使用系统 `android.R.drawable.*`（本任务不写 `res/`）；发布前建议换应用自有单色图标。
- 审批通知 ID 由审批 id 的 32 位哈希派生，理论上可能碰撞。
- 前台服务的 `onError` 回调是进程内静态保存（只存到启动成功/失败或 `stop()`），不跨进程；`isRunning()`
  是尽力而为的状态（请求刚发出、还没进 `onStartCommand` 时可能短暂为 false）。
- 高风险文案复用 `ApprovalRisk`，仅展示警示；不改变任何允许/拒绝权限。
- 未改 `build.gradle.kts`、未新增依赖/资源；构建时 `build.gradle.kts` 有 QA 子代理并发添加的测试依赖
  （`junit` / `org.json`），与本次改动无关，最终以 Lead 合并为准。

---

## 5. 真机验收建议

1. 安装 debug APK；Android 13+ 进入主界面时授予或拒绝 `POST_NOTIFICATIONS`，两种都验证不崩溃。
2. 按住说话：通知栏出现「正在说话」（渠道「语音输入」）；切后台/锁屏后短时间继续说话，松手或点通知
   「结束并发送」应结束并发送，通知消失；点正文/「打开 Backseat」回到 App。
3. 按住说话时点通知「取消」：等价于上滑取消（Mac 不插入文字）；确认 `TalkActionListener` 已接线。
4. 在 Mac 触发一条模拟审批，≤2s 出现高优先级通知；点「允许 / 拒绝 / 交回电脑」，Mac hook 收到对应
   decision，通知消失；断网后点按钮出现「审批操作未提交」提示。
5. 在 App 内处理审批：通知在下一次轮询后消失；退出配对后全部审批通知消失且不再重弹。
6. 关闭通知权限或关闭「审批提醒」渠道后重复 2、4：不崩溃；重新授权后下一次轮询补发待审批。
7. 快捷设置里添加 Backseat 磁贴，点按打开 App（锁屏下先解锁）。
8. 按住说话时从最近任务划掉 App：录音取消、服务和通知消失。

## 6. 验证结果

- 命令：`source /Users/lihaisong/tools/android-env.sh && cd apps/android && ./gradlew :app:assembleDebug --console=plain`
- 结果：`BUILD SUCCESSFUL`；APK：`apps/android/app/build/outputs/apk/debug/app-debug.apk`。
- 编译后确认新类进入 `app/build/tmp/kotlin-classes/debug/dev/backseat/android/{service,feature/notifications}/`，
  APK 合并后的 Manifest 含以上权限/组件（`aapt2 dump xmltree` 核对：`FOREGROUND_SERVICE`、
  `FOREGROUND_SERVICE_MICROPHONE`、`POST_NOTIFICATIONS`、`foregroundServiceType=0x80`（microphone）、
  `BIND_QUICK_SETTINGS_TILE`、`QS_TILE`）。
- 未在设备/模拟器上安装测试。
