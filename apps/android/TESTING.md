# Backseat Android 测试指南

本文档说明 Android 端自动化测试的覆盖范围、运行方式，以及真机/模拟器 adb 冒烟脚本的用法与边界。
对应任务拆解：**T6.4 单元测试** 与 **T6.5 仪器/冒烟测试**（见 [docs/android-port-task-breakdown.md](../../docs/android-port-task-breakdown.md)）。

- 单元测试：JVM 上的 JUnit 4，不需要设备/模拟器。
- 冒烟脚本：[`scripts/android-smoke.sh`](scripts/android-smoke.sh)，需要一台已授权且解锁的 Android 设备（或模拟器）。
- 本次**没有**修改生产逻辑，也没有新增 `androidTest/` 仪器测试；触控板/语音等依赖真实多点触控和麦克风的行为仍需真机手工验收（见「未覆盖项」）。

## 1. 快速开始

```bash
source ~/tools/android-env.sh        # 本机环境脚本；按需设置 JAVA_HOME / ANDROID_HOME / PATH
cd apps/android

./gradlew :app:testDebugUnitTest     # JUnit 单元测试（JVM，不需要手机）
./gradlew :app:assembleDebug         # 构建 debug APK
./scripts/android-smoke.sh           # 安装（-r 覆盖，保留数据）→ 启动 → 检查前台与关键文本
./scripts/android-smoke.sh --walk-tabs   # 宽屏走 5 个 tab；手机新单页走 header 子页 + 返回
```

测试报告：

- HTML：`app/build/reports/tests/testDebugUnitTest/index.html`
- XML：`app/build/test-results/testDebugUnitTest/TEST-*.xml`

### 本次验证结果（2026-12-24）

环境：macOS，JDK 21，Android SDK 35；真机 Xiaomi 23078RKD5C（`corot`）/ Android 16 / USB（序列号 `VSGMNBZ5HQOV8XWO`），App 已配对（全程未清除应用数据）。

| 命令 | 结果 |
|---|---|
| `./gradlew :app:testDebugUnitTest` | **BUILD SUCCESSFUL**，8 个测试类共 **70** 个用例，0 failures / 0 errors / 0 skipped |
| `./gradlew :app:assembleDebug` | **BUILD SUCCESSFUL** |
| `./scripts/android-smoke.sh` | **exit 0**：`adb install -r` 输出 `Success`，`LaunchState: COLD`，前台为 `dev.backseat.android/.MainActivity`，检测到 5 个 tab、`按住说话`、`已连接 Mac`（配对数据保留） |
| `./scripts/android-smoke.sh --skip-install --walk-tabs` | **exit 0**：语音 → 触控板 → 审批 → 收件箱 → 设置 → 语音 全部看到预期文本 |
| `./scripts/android-smoke.sh --skip-install --skip-launch --walk-tabs` | **exit 0** |
| 非法参数 / 不存在的 `--serial` | **exit 2**，错误信息清晰；运行后本地与 `/data/local/tmp` 临时文件均已清理 |

> 该次运行在真机上只走了「已配对主界面」路径；配对页分支代码存在但未在真机执行（需未配对设备，本次为避免破坏已有配对数据未做）。脚本尚未在 Android 12/14、平板、横屏上实测，见 T6.6 矩阵。

> 同日集成后的设置页顶部改为「外观 / 触控与反馈」（目标 App 移到下方）：`--walk-tabs` 对「设置」的期望已更新为 `外观|触控与反馈|目标 App|解除配对`，并在最新构建上复跑通过。

> 默认进入极致语音模式（对齐 iOS）后，脚本会先点界面上的「退出语音模式」进入 5-tab 主界面做检查；全部完成后若仍在主界面，会点「语音模式」恢复。因此脚本现在会通过 UI 临时改变 `voice_mode`（上次模式）偏好，正常跑完会恢复；若中途失败可能停在普通模式，可在 App 里再点一次「语音模式」。

> 手机 compact（<720dp）退出语音模式后已改为 **iOS 风格单页**（无 5 个底部 tab）：header「审批/收件箱/Mac 输入框/设置」都是子页入口，触控板「全屏」进入全屏触控板。`--walk-tabs` 会自动识别该单页，改为依次进入这 5 个子页、检查关键文本、按返回键回首页；宽屏（≥720dp）仍走原来的 5-tab 遍历。基础锚点（`语音/触控板/审批/收件箱/设置`、`按住说话`、`已连接 Mac`）在新单页上保留，所以基础冒烟兼容。

## 2. 单元测试（JVM）

### 2.1 依赖与位置

在 [`app/build.gradle.kts`](app/build.gradle.kts) 只新增了两条测试依赖：

```kotlin
testImplementation("junit:junit:4.13.2")
testImplementation("org.json:json:20240303")
```

- `org.json`：`android.jar` 里的 `org.json` 是运行时抛 `RuntimeException("Stub!")` 的 stub；单测必须用真实实现。
- 不依赖 Robolectric / coroutines-test；测试的代码都是纯 Kotlin（或用 Compose Snapshot State 的内存状态机），可在普通 JVM 上运行。
- 测试位于 `app/src/test/java/dev/backseat/android/...`，与生产代码包名一致；同模块测试可访问 `internal` 类/函数（`TapTracker`、`TalkGestureState`、`InputSocketProtocol`、`InboxStore.encode/decode` 等）。

### 2.2 用例清单（70 个）

| 测试类 | 用例数 | 覆盖内容 |
|---|---:|---|
| [`ApprovalRiskTest`](app/src/test/java/dev/backseat/android/feature/approvals/ApprovalRiskTest.kt) | 13 | 高风险命中：`rm -rf`/`rm -fr`/`rm -Rf`/`rm -v -rf`/`rm -r -f`/`rm --recursive --force`、`git push`、`--force`、`reset --hard`、`drop table/database`、`sudo`、`git clean`、`chmod -R`、`mkfs`、`> /dev/sda`、`kubectl delete`、`terraform apply/destroy`；大小写不敏感、跨换行；不误报：普通开发命令、`rm -r`/`rm -f` 单独出现、`confirm -rf`、`legit push`、`sudoers`、`drop tablespace`、`mke2fs`（不是 `mkfs`）等；`> /dev/null|stdout|stderr|tty|stdin|zero|fd/2` 无害重定向不触发；按 label 去重、顺序与 `matchedText`；`scanApproval` 合并且不跨 title/detail 拼接；空文本不触发 |
| [`PhraseCodecTest`](app/src/test/java/dev/backseat/android/feature/keys/PhraseCodecTest.kt) | 9 | `encodePhrases`/`decodePhrases` 正常往返（id、顺序、中文、emoji、引号、反斜杠、换行、空格）；空列表 `[]`；JSON 数组/字段形状；decode 会 trim id/text；损坏/非数组/未闭合输入返回空列表且不抛异常；混合数组中跳过非对象、空文字、`null`/缺失 text；缺 id/空白 id/重复 id 补成唯一 UUID；20 条同 id 全部恢复；重复编解码稳定 |
| [`InputSocketProtocolTest`](app/src/test/java/dev/backseat/android/data/InputSocketProtocolTest.kt) | 11 | 协议常量（HTTP 8787、偏移 1、±3000、±400、click 1..3）；`socketPort(8787)=8788`；`hello` 只有 `t`/`token` 且特殊字符可转义、单行；`mouse`/`scroll`/`fling` 的 `t`+`dx`+`dy` 与 ±3000 clamp（含 `Int.MIN/MAX`）；`zoom` 的 `t`+`d` 与 ±400 clamp；`click` 的 `right` 布尔与 `state` clamp 1..3；`DOWN`/`UP` 为固定无字段帧；所有消息为单行可解析 JSON |
| [`KeyCatalogTest`](app/src/test/java/dev/backseat/android/feature/keys/KeyCatalogTest.kt) | 6 | 所有 `KeyAction.SendKey` 的基础键名都在 Mac `Keyboard.keyCodes`（复制自 `mac/Sources/backseat/Keyboard.swift`）、修饰键仅 `shift/ctrl/cmd/alt/opt`、键名小写；逗号/句号必须走 `InsertText("，")`/`InsertText("。")`、`key == null`；与 iOS `SideKeyKind` 对齐的键名（`cmd+enter`、`shift+enter`、`enter`、`esc`、`tab`、`space`、方向键、`1/2/3` 等）；`cmd+a/c/v`、`ctrl+c`、`shift+tab`、`4`；目录唯一性、四个分组、quickKeys；`dispatch` 只路由到 `onKey` 或 `onText` |
| [`TapTrackerTest`](app/src/test/java/dev/backseat/android/feature/trackpad/TapTrackerTest.kt) | 10 | 首击 state=1；窗口内第二/三击 2/3；第四击及之后封顶 3；350ms 窗口从**上一次**点击起算；`elapsed == window` 重新从 1 开始、`window-1` 仍连击；自定义窗口；`reset()` 清空连击、连续 reset 安全；同毫秒连点计入连击；时钟回退按新序列处理；超时后下一击从 1 开始；默认常量 350ms |
| [`TalkGestureStateTest`](app/src/test/java/dev/backseat/android/feature/talk/TalkGestureStateTest.kt) | 9 | 取消阈值为 150dp；初始 Idle；`begin()` 进入 Holding 并清掉上次取消状态；上滑进度 0..1、`-150px` 恰好进入 CancelArmed、超过阈值仍为 1；滑回阈值内立即回到 Holding、向下位移进度为 0；`reset()` 从 CancelArmed 回 Idle；非正阈值时任何上滑都取消；`phase` 与 `pressed`/`cancelArmed` 一致 |
| [`InboxStoreCodecTest`](app/src/test/java/dev/backseat/android/feature/inbox/InboxStoreCodecTest.kt) | 8 | 收件箱 `encode`/`decode` 全字段往返（含 emoji/换行/失败原因）；wire 字段名与 `status` 字符串稳定（`sending`/`ready`）；**加载时 `SENDING → READY`** 便于进程被杀后重试、`FAILED` 保留错误；缺 id 重新生成；未知/缺失状态回退 READY；`lastError: null`；非对象条目跳过；`isSendable`（非空且非 SENDING）；损坏 JSON 抛 `JSONException`（供 `InboxStore.load()` 捕获后备份原文，不静默覆盖） |
| [`MultiFingerActionsTest`](app/src/test/java/dev/backseat/android/feature/trackpad/MultiFingerActionsTest.kt) | 4 | `OFF` 全方向不发命令；`SPACES` 映射为 ctrl+right / ctrl+left / open Mission Control / ctrl+down；`PAGES` 仅左右映射；WS `key`/`open` JSON 帧与 Mac 协议一致 |

### 2.3 只跑某一个类

```bash
./gradlew :app:testDebugUnitTest --tests 'dev.backseat.android.feature.approvals.ApprovalRiskTest'
./gradlew :app:testDebugUnitTest --tests 'dev.backseat.android.feature.keys.*'
./gradlew :app:testDebugUnitTest --rerun-tasks
```

Gradle 偶尔打印 `Detected multiple Kotlin daemon sessions` 之类的 warning，不影响结果。

### 2.4 未覆盖项（单元测试边界）

- **Compose UI / 渲染 / 手势识别器**：没有 Robolectric 或 `androidTest`。`detectTrackpadGestures` 的 `pointerInput`、`detectTalkGesture` 的手势循环、Material3 布局、平板双栏/横屏、状态恢复、截图对比均未自动化。
- **SharedPreferences 存储方法**：`PhraseStore` 的 `add/update/remove/move/replaceAll/clear/reload`、`InboxStore.add/.../clear` 与损坏自动备份逻辑、`AppSettings` 的读写/默认值需要 Android `SharedPreferences`，本批只测了纯编解码函数，未做 Robolectric/fake 测试。
- **网络与 Android 运行时**：`BackseatApi` 的 HTTP 请求/错误映射、`/pair`、轮询、`MacDiscovery`（NsdManager）、`InputSocketClient` 的 OkHttp WebSocket 握手/hello 鉴权/重连退避/close、`InboxSender` 的发送状态机；`VoiceSession`/`AudioRecord`、麦克风测试、SpeechRecognizer、通知/快捷设置磁贴/前台服务。这些未在本批新增单测。
- **Mac 端 Swift**：不在本仓库 Android 测试范围。`KeyCatalogTest`/`InputSocketProtocolTest` 复制了 Mac 端常量作为契约；**Mac 端改动 `Keyboard.keyCodes` 或 `InputSocket.swift` 上限/字段时，要同步更新测试里的常量**，否则只会显示旧契约仍“通过”。
- **ApprovalRisk 是静态正则提示，不是 shell 解析器**：变量/别名/编码绕过、`dd if=... of=/dev/sda` 或 `tee /dev/sdb` 之类不走 `>` 的写入不会命中；反过来，正文/说明里字面出现 `rm -rf`、`--force-with-lease`（含 `--force`）也会被标红。它只影响 UI 警示，不改变 `/api/approval` 决策与权限，这是现状而非测试缺陷。
- **`org.json` 的宽松解析**：它对一些不合法的无引号 token 也会当作字符串接受；「损坏输入」用例只断言会抛异常的畸形 JSON（生产 `decodePhrases` 用 try/catch 兜底），不要把宽松解析当作生产 bug。
- **真机矩阵 / 稳定性**（T6.6–T6.8）：多指触控手势、自然滚动方向与灵敏度、长按拖拽、捏合、fling、三指忽略；按住说话/上滑取消与真实录音；Android 12/14/16；小米 HyperOS 权限与后台；平板/折叠屏；断网/切 Wi-Fi/切后台/杀 Mac/重连/长按 60 秒。这些仍需按任务拆解手工验收。

## 3. adb 冒烟脚本

文件：[`scripts/android-smoke.sh`](scripts/android-smoke.sh)（可执行，bash 3.2+）。

### 3.1 运行前提

- 一台已通过 `adb devices` 显示为 `device` 的 Android 设备/模拟器，屏幕已解锁。
- 已打开 USB 调试；小米/HyperOS 还需要开发者选项里的 **USB 安装** 与 **USB 调试（安全设置）**（否则 `adb install` 或 `input tap` 会被拦截）。
- 设备上已能 `adb` 找到：脚本依次检查 `BACKSEAT_ADB`、`ADB`、`ANDROID_HOME/platform-tools/adb`、`ANDROID_SDK_ROOT/platform-tools/adb`、`~/Library/Android/sdk/platform-tools/adb`、`~/Android/Sdk/platform-tools/adb`、`/opt/homebrew/bin/adb`、`/usr/local/bin/adb`、`/usr/bin/adb`、`PATH`，最后尝试 `~/tools/android-env.sh`。
- 首次启动若出现麦克风/通知权限等**系统对话框**，脚本不会替你点击（会以退出码 5 报前台不对），请先在手机上处理。
- Android 13+ 集成版的 MainActivity 在已有麦克风权限但尚未授予通知权限时，会请求 `POST_NOTIFICATIONS`；首次启动可能弹出通知权限框，脚本不会自动处理。可先在手机上允许一次，或由测试者手动 `adb shell pm grant dev.backseat.android android.permission.POST_NOTIFICATIONS`（这是改权限、不是清数据；脚本自身不执行）。
- APK：`--apk PATH`，或环境变量 `BACKSEAT_APK`；都不给时自动取 `app/build/outputs/apk/*/*.apk` 下**修改时间最新**的 `.apk`（排除 `*androidTest*`）。脚本**不会自动构建**；先 `./gradlew :app:assembleDebug`。

### 3.2 选项

| 选项 | 说明 |
|---|---|
| `--apk PATH` | 指定 APK 路径；相对路径按当前 shell 目录解析。 |
| `--serial SERIAL` | 指定设备；缺省用 `ANDROID_SERIAL`，再缺省用唯一在线的 `device`。多台在线且未指定时报错退出 2。 |
| `--skip-install` | 跳过 `adb install -r`，验证设备上已安装的版本（没安装则退出 3）。 |
| `--skip-launch` | 跳过 force-stop/am start，检查**当前前台**的 Backseat；此时任意 tab 均可，只校验 5 个 tab 结构。 |
| `--walk-tabs` | 宽屏/旧布局：依次点击 语音 → 触控板 → 审批 → 收件箱 → 设置 → 语音；手机 compact 单页：依次进入审批 / 收件箱 / Mac 输入框 / 设置 / 全屏触控板子页并返回。每步重取 uiautomator dump，校验该页关键文本；配对页自动跳过并提示。 |
| `--timeout SEC` | 等待前台、首次界面、每次 tab 切换的超时秒数（默认 15，必须 ≥1 的整数）。 |
| `-h`, `--help` | 打印帮助。 |

环境变量：`ANDROID_SERIAL`、`BACKSEAT_ADB`、`BACKSEAT_APK`（命令行参数优先）。

### 3.3 脚本做了什么

1. 解析参数 → 找 adb → 选唯一设备（打印型号/Android 版本）。
2. 未 `--skip-install`：解析 APK → `adb install -r <apk>`（输出 `Success` 才通过）→ `pm path` 确认已安装。
3. 未 `--skip-launch`：`am force-stop dev.backseat.android`（只结束进程）→ `am start -W -n dev.backseat.android/.MainActivity`（冷启动；`am start` 明确报错则退出 4）。
4. 轮询 `dumpsys window`（`mCurrentFocus`/`mFocusedApp`）与 `dumpsys activity activities`（`topResumedActivity`/`ResumedActivity`），直到匹配 `dev.backseat.android/.MainActivity`（超时退出 5）。
5. 轮询 `uiautomator dump /data/local/tmp/backseat-smoke-ui.xml` 并用 `adb exec-out cat` 读回本地临时目录；检查：
   - **已配对主界面**（非 `--skip-launch`）：5 个 tab（`语音`、`触控板`、`审批`（可带 `(N)`）、`收件箱`、`设置`）+ `按住说话`（或录音中的 `松开结束`/`松开取消`、无权限时的 `需要麦克风权限，点这里授权`）+ 连接状态（`已连接 Mac` / `连接断开`）。
   - **配对页**：`连接 Mac`（存在时还列出 `Mac 地址`/`端口`/`4 位配对码`/`已有 token（高级，可选）`）。
   - `--skip-launch` 主界面：只要求 5 个 tab；`按住说话`/连接状态存在则报告，不存在则警告而不失败。
6. 可选 `--walk-tabs`：仅点击 tab 的文本节点中心（`adb shell input tap x y`），期望文本：

   | Tab | 期望看到（任一） |
   |---|---|
   | 语音 | `按住说话` / `需要麦克风权限，点这里授权` / `松开结束` / `松开取消` |
   | 触控板 | `左键` / `单指移动` |
   | 审批 | `离开电脑模式` / `待审批` |
   | 收件箱 | `灵感收件箱` |
   | 设置 | `外观` / `触控与反馈` / `目标 App` / `解除配对` |

   最后回到「语音」，保证设备停在初始 tab。

### 3.4 数据安全约定

- 脚本**不执行** `adb uninstall`、`pm clear`、`run-as`，不直接读写、更不删除 SharedPreferences/应用数据库/token/短语/收件箱/配对信息。为检查 5-tab 主界面，它会通过 UI 点击「退出语音模式」并在结束时点击「语音模式」，这会临时改动 `voice_mode`（上次模式）这一个偏好；正常结束会恢复，中途失败可能停在普通模式。
- 只调用：`adb install -r`（覆盖安装、保留数据）、`am force-stop`、`am start`、`dumpsys`、`uiautomator dump`、`exec-out cat`、可选的 `input tap`（tab 标签中心，以及「退出语音模式」/「语音模式」入口中心）。
- 唯一写到设备上的临时文件：`/data/local/tmp/backseat-smoke-ui.xml`，`trap cleanup EXIT` 在退出时 `rm -f` 这个精确路径；本地 `mktemp -d` 临时目录（`${TMPDIR:-/tmp}/backseat-smoke.*`）也只清理自己创建的那个。
- 不点「按住说话」大按钮、不点按键/短语/发送/审批按钮——避免向 Mac 发送真实输入或做出审批决定。因此它验证的是**安装、冷启动、前台、关键文本、tab 导航**，不是完整功能验收。

### 3.5 退出码

| 退出码 | 含义 |
|---:|---|
| 0 | 通过 |
| 2 | 用法 / 环境 / 设备错误（无 adb、无在线设备、多设备未指定、非法参数等） |
| 3 | 安装失败，或 `--skip-install` 时设备上未安装该包 |
| 4 | `am start` 失败 |
| 5 | 超时后前台仍不是 `dev.backseat.android/.MainActivity` |
| 6 | 界面关键文本不符，或 `--walk-tabs` 任一步骤失败（会打印当前界面可见文本，最多 30 条） |
| 7 | `uiautomator dump` 在超时内一直失败（锁屏、界面持续动画、系统不支持） |

### 3.6 排错提示

- **退出 5，前台是 PermissionController 等**：手机上弹出的权限/系统对话框盖住了 App；先在手机上点完，再重跑 `--skip-install --skip-launch`。
- **`am start`/`adb install` 被小米拦截**：开发者选项打开「USB 安装」与「USB 调试（安全设置）」；只读诊断可先 `--skip-install --skip-launch`（App 已在前台时）。
- **脚本选了旧 APK**：`ls -lt app/build/outputs/apk/*/*.apk` 看最新；用 `--apk` 明确指定。
- **`--walk-tabs` 找不到 tab / 点击无效**：确认没有对话框/输入法遮挡；若 UI 文案改了，同步更新脚本里 `walk_tabs` 的期望 pattern 和 `usage` 说明。
- **以后若要测试配对页**：用一台未配对设备/模拟器，或先备份 token（不要直接 `pm clear` 现有真机——那会丢配对数据）。

## 4. 后续可补的自动化（建议）

1. `androidTest/` 或 Robolectric：Compose UI 测试（tab 切换、审批高风险警示颜色/文案、短语增删、输入框同步的加载/错误/空态）。
2. 网络层：MockWebServer 测 `BackseatApi` 的错误映射、`/pair`、`/api/state`、`/api/approval`、`/api/mic/*`；WebSocket 测试服务器测 `InputSocketClient` 的 hello/重连/close。
3. SharedPreferences/Store：Robolectric 或 fake prefs 测 `PhraseStore`/`InboxStore` 的增删改、排序、100 条上限、损坏备份；`InboxSender` 用假 `BackseatApi` 测失败保留/取消复位/全部发送。
4. 真机/模拟器矩阵：至少 Android 12/14/16 各一台，加平板/横屏；把 `scripts/android-smoke.sh --walk-tabs` 接入 CI 的 connected 阶段（注意 CI 设备不要有配对数据）。
5. 维护契约：Mac 端 `Keyboard.swift`/`InputSocket.swift` 修改时，同步改 `KeyCatalogTest`/`InputSocketProtocolTest` 里的常量与字段；tab/关键文案修改时同步改冒烟脚本。
