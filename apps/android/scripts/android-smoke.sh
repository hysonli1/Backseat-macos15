#!/usr/bin/env bash
# Backseat Android adb 冒烟脚本（T6.5）。
#
# 做什么：覆盖安装（adb install -r，保留应用数据）→ 冷启动 MainActivity →
#         确认前台 Activity 是 dev.backseat.android/.MainActivity →
#         用 uiautomator dump 检查关键文本（主界面 5 个 tab + 按住说话/连接状态，或配对页的「连接 Mac」）→
#         可选（--walk-tabs）宽屏/旧布局依次点击 5 个 tab；手机紧凑新单页则依次进入 header 子页（审批/收件箱/
#         Mac 输入框/设置/全屏触控板）并返回。最后回到「语音」。
# 不做什么：不 adb uninstall、不 pm clear、不 run-as、不删除任何 SharedPreferences/收件箱/短语/token。
#         唯二写入：安装 APK（-r 覆盖安装）和 /data/local/tmp/backseat-smoke-ui.xml 临时 UI dump（退出时删除）。
#
# 需要 bash 3.2+（macOS 自带即可）、adb、一台已授权且解锁的 Android 设备。

set -euo pipefail

PACKAGE="dev.backseat.android"
MAIN_ACTIVITY="${PACKAGE}/.MainActivity"
REMOTE_UI="/data/local/tmp/backseat-smoke-ui.xml"

APP_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
APP_OUTPUT_DIR="$APP_DIR/app/build/outputs/apk"

ADB_BIN=""
ADB_SERIAL="${ANDROID_SERIAL:-}"
APK_PATH="${BACKSEAT_APK:-}"
SKIP_INSTALL=0
SKIP_LAUNCH=0
WALK_TABS=0
UI_TIMEOUT=15
SCREEN=""

TMP_ROOT="${TMPDIR:-/tmp}"
TMP_ROOT="${TMP_ROOT%/}"
TMP_DIR=""
UI_FILE=""
UI_DUMP_OK=0
UI_LAST_ERROR=""
VOICE_MODE_AUTO_EXITED=0

usage() {
    cat <<'EOF'
Backseat Android adb 冒烟脚本（不改应用数据）

用法:
  apps/android/scripts/android-smoke.sh [选项]
  # 也可以在 apps/android 目录里: scripts/android-smoke.sh

示例:
  scripts/android-smoke.sh
  scripts/android-smoke.sh --apk app/build/outputs/apk/debug/app-debug.apk
  scripts/android-smoke.sh --walk-tabs
  scripts/android-smoke.sh --skip-install --skip-launch

选项:
  --apk PATH        指定 APK 路径；缺省自动取 app/build/outputs/apk/*/*.apk 里
                    最新修改的 .apk（排除 *androidTest*）。APK 不存在时不会自动构建。
  --serial SERIAL   指定 adb 设备；缺省用 ANDROID_SERIAL，或唯一在线的 state=device 设备。
  --skip-install    跳过安装，验证设备上当前已安装的版本。
  --skip-launch     跳过冷启动，检查当前已在前台的 Backseat（此时任意 tab 均可，只校验 tab 结构）。
  --walk-tabs       宽屏/旧布局：依次点击 语音 → 触控板 → 审批 → 收件箱 → 设置 → 语音；
                    手机紧凑新单页：依次点 header「审批」/「收件箱」/「Mac 输入框」/「设置」/
                    触控板「全屏」，每一步检查关键文本再按返回键回首页。
                    配对页没有可遍历入口，会跳过此步。
                    （小米/HyperOS 需要打开开发者选项里的「USB 调试（安全设置）」，否则 input 被拦截。）
  --timeout SEC     等待前台 / 界面出现 / 每次 tab 切换的超时秒数（默认 15）。
  -h, --help        显示本帮助。

环境变量:
  ANDROID_SERIAL    设备序列号（--serial 优先）。
  BACKSEAT_ADB      指定 adb 可执行文件；未设置时依次查找 $ADB、$ANDROID_HOME/platform-tools/adb、
                    $ANDROID_SDK_ROOT/platform-tools/adb、~/Library/Android/sdk/platform-tools/adb、
                    ~/Android/Sdk/platform-tools/adb、PATH，最后尝试 ~/tools/android-env.sh。
  BACKSEAT_APK      默认 APK 路径（--apk 优先）。

不会做的事（数据安全）:
  不执行 adb uninstall / pm clear / run-as，不删除 SharedPreferences，不碰 token、短语、收件箱。
  只执行 adb install -r（保留数据的覆盖安装）、am force-stop/am start、dumpsys / uiautomator 读取、
  以及 --walk-tabs 时的 input tap（仅切换 tab）。临时 UI dump 写到 /data/local/tmp/backseat-smoke-ui.xml，
  退出时删除（只删这一个脚本自己的临时文件）。
  首次启动如果系统弹出麦克风/通知权限或其他对话框，脚本不会替你点；请先在手机上处理。

退出码:
  0 通过
  2 用法 / 环境 / 设备错误（无 adb、无在线设备、多设备未指定等）
  3 安装失败，或 --skip-install 时设备上未安装该包
  4 am start 失败
  5 超时后前台仍不是 dev.backseat.android/.MainActivity
  6 界面关键文本不符，或 --walk-tabs 任一步骤失败
  7 uiautomator dump 一直失败（锁屏、界面不空闲等）
EOF
}

step() { printf '\n== %s ==\n' "$*"; }
ok() { printf '  [ OK ] %s\n' "$*"; }
warn() { printf '  [WARN] %s\n' "$*"; }
err() { printf '  [FAIL] %s\n' "$*" >&2; }

die() {
    local code="$1"
    shift
    err "$*"
    exit "$code"
}

cleanup() {
    if [[ -n "$ADB_BIN" && -n "$ADB_SERIAL" ]]; then
        "$ADB_BIN" -s "$ADB_SERIAL" shell rm -f "$REMOTE_UI" >/dev/null 2>&1 || true
    fi
    if [[ -n "$TMP_DIR" && -d "$TMP_DIR" ]]; then
        case "$TMP_DIR" in
            "$TMP_ROOT"/backseat-smoke.*) rm -rf "$TMP_DIR" ;;
            *) : ;;
        esac
    fi
}

parse_args() {
    while [[ $# -gt 0 ]]; do
        case "$1" in
            --apk)
                [[ $# -ge 2 ]] || die 2 "--apk 需要一个路径"
                APK_PATH="$2"
                shift 2
                ;;
            --apk=*)
                APK_PATH="${1#*=}"
                shift
                ;;
            --serial)
                [[ $# -ge 2 ]] || die 2 "--serial 需要一个设备序列号"
                ADB_SERIAL="$2"
                shift 2
                ;;
            --serial=*)
                ADB_SERIAL="${1#*=}"
                shift
                ;;
            --skip-install)
                SKIP_INSTALL=1
                shift
                ;;
            --skip-launch)
                SKIP_LAUNCH=1
                shift
                ;;
            --walk-tabs)
                WALK_TABS=1
                shift
                ;;
            --timeout)
                [[ $# -ge 2 ]] || die 2 "--timeout 需要秒数"
                UI_TIMEOUT="$2"
                shift 2
                ;;
            --timeout=*)
                UI_TIMEOUT="${1#*=}"
                shift
                ;;
            -h|--help)
                usage
                exit 0
                ;;
            *)
                err "未知参数：$1"
                printf '\n' >&2
                usage >&2
                exit 2
                ;;
        esac
    done

    case "$UI_TIMEOUT" in
        ''|*[!0-9]*) die 2 "--timeout 必须是正整数（当前：${UI_TIMEOUT}）" ;;
    esac
    if [[ "$UI_TIMEOUT" -lt 1 ]]; then
        die 2 "--timeout 必须 >= 1（当前：${UI_TIMEOUT}）"
    fi
}

resolve_adb() {
    local candidates=()
    if [[ -n "${BACKSEAT_ADB:-}" ]]; then candidates+=("$BACKSEAT_ADB"); fi
    if [[ -n "${ADB:-}" ]]; then candidates+=("$ADB"); fi
    if [[ -n "${ANDROID_HOME:-}" ]]; then candidates+=("$ANDROID_HOME/platform-tools/adb"); fi
    if [[ -n "${ANDROID_SDK_ROOT:-}" ]]; then candidates+=("$ANDROID_SDK_ROOT/platform-tools/adb"); fi
    if [[ -n "${HOME:-}" ]]; then
        candidates+=("$HOME/Library/Android/sdk/platform-tools/adb")
        candidates+=("$HOME/Android/Sdk/platform-tools/adb")
    fi
    candidates+=("/opt/homebrew/bin/adb" "/usr/local/bin/adb" "/usr/bin/adb")

    local candidate
    for candidate in "${candidates[@]}"; do
        if [[ -n "$candidate" && -x "$candidate" ]]; then
            ADB_BIN="$candidate"
            return 0
        fi
    done

    if command -v adb >/dev/null 2>&1; then
        ADB_BIN="$(command -v adb)"
        return 0
    fi

    # 最后尝试本机常见的 Android 环境脚本（只在其已存在时、于子 shell 里取 adb 路径）。
    if [[ -n "${HOME:-}" && -f "$HOME/tools/android-env.sh" ]]; then
        local detected=""
        detected="$(
            set +u
            source "$HOME/tools/android-env.sh" >/dev/null 2>&1 && command -v adb 2>/dev/null || true
        )"
        if [[ -n "$detected" && -x "$detected" ]]; then
            ADB_BIN="$detected"
            return 0
        fi
    fi
    return 1
}

select_device() {
    local requested="$ADB_SERIAL"
    if [[ -n "$requested" ]]; then
        local state
        state="$("$ADB_BIN" -s "$requested" get-state 2>/dev/null || true)"
        if [[ "$state" != "device" ]]; then
            "$ADB_BIN" devices -l >&2 || true
            die 2 "设备 '$requested' 不可用（get-state=${state:-unknown}）。请确认 USB 调试已授权且设备在线。"
        fi
        ADB_SERIAL="$requested"
        return 0
    fi

    local devices count
    devices="$("$ADB_BIN" devices | awk 'NR>1 && NF>=2 && $2=="device" {print $1}')"
    count="$(printf '%s\n' "$devices" | awk 'NF {n++} END {print n+0}')"
    if [[ "$count" -eq 0 ]]; then
        "$ADB_BIN" devices -l >&2 || true
        die 2 "没有在线的 Android 设备（state=device）。连接并解锁手机、允许 USB 调试后再试（unauthorized 需要在手机上点允许）。"
    fi
    if [[ "$count" -gt 1 ]]; then
        "$ADB_BIN" devices -l >&2 || true
        die 2 "检测到多个在线设备（$count 台）。请用 --serial <serial> 或环境变量 ANDROID_SERIAL 指定一个。"
    fi
    ADB_SERIAL="$devices"
}

adb_cmd() { "$ADB_BIN" -s "$ADB_SERIAL" "$@"; }

device_prop() {
    adb_cmd shell getprop "$1" 2>/dev/null | tr -d '\r' || true
}

file_mtime() {
    case "$(uname -s)" in
        Darwin) stat -f '%m' "$1" 2>/dev/null || echo 0 ;;
        *) stat -c '%Y' "$1" 2>/dev/null || echo 0 ;;
    esac
}

resolve_apk() {
    if [[ -z "$APK_PATH" ]]; then
        local candidate best="" best_m=-1 m
        for candidate in "$APP_OUTPUT_DIR"/*/*.apk; do
            [[ -f "$candidate" ]] || continue
            case "$candidate" in
                *androidTest*) continue ;;
            esac
            m="$(file_mtime "$candidate")"
            case "$m" in
                ''|*[!0-9]*) m=0 ;;
            esac
            if [[ "$m" -gt "$best_m" ]]; then
                best_m="$m"
                best="$candidate"
            fi
        done
        if [[ -z "$best" ]]; then
            die 2 "找不到 APK（$APP_OUTPUT_DIR/*/*.apk）。先运行 (cd \"$APP_DIR\" && ./gradlew :app:assembleDebug)，或用 --apk 指定。"
        fi
        APK_PATH="$best"
    fi

    case "$APK_PATH" in
        /*) : ;;
        *) APK_PATH="$(pwd)/$APK_PATH" ;;
    esac
    if [[ ! -f "$APK_PATH" ]]; then
        die 2 "APK 不存在：$APK_PATH"
    fi
    if [[ ! -r "$APK_PATH" ]]; then
        die 2 "APK 不可读：$APK_PATH"
    fi
}

install_apk() {
    step "安装 APK（覆盖安装，保留应用数据）"
    printf '  APK: %s\n' "$APK_PATH"
    local out rc=0
    out="$(adb_cmd install -r "$APK_PATH" 2>&1)" || rc=$?
    printf '%s\n' "$out" | sed 's/^/  /'
    if [[ "$rc" -ne 0 ]] || ! printf '%s\n' "$out" | grep -q 'Success'; then
        if printf '%s\n' "$out" | grep -q 'INSTALL_FAILED_UPDATE_INCOMPATIBLE'; then
            err "安装失败：APK 签名与设备上已安装的版本不一致。请用同一签名构建；脚本不会卸载旧版（卸载会清数据）。"
        else
            err "安装失败（adb exit ${rc}）。小米/HyperOS 请打开开发者选项的「USB 安装」；其他错误见上方 adb 输出。"
        fi
        exit 3
    fi
    ok "安装成功（adb install -r：未卸载、未清除数据）"
}

check_installed() {
    local pm_out
    pm_out="$(adb_cmd shell pm path "$PACKAGE" 2>/dev/null | tr -d '\r' || true)"
    if [[ "$pm_out" != package:* ]]; then
        die 3 "设备上没有安装 ${PACKAGE}。请先构建并去掉 --skip-install 再试。"
    fi
    ok "设备已安装 $PACKAGE"
}

launch_app() {
    step "冷启动 MainActivity"
    if ! adb_cmd shell am force-stop "$PACKAGE" >/dev/null 2>&1; then
        warn "am force-stop 返回非零（忽略；只结束进程，不动数据）"
    fi
    local out rc=0
    out="$(adb_cmd shell am start -W -n "$MAIN_ACTIVITY" 2>&1)" || rc=$?
    printf '%s\n' "$out" | sed 's/^/  /'
    if [[ "$rc" -ne 0 ]] || printf '%s\n' "$out" | grep -Eq 'Error:|Exception|does not exist'; then
        die 4 "am start 失败（exit ${rc}），无法启动 $MAIN_ACTIVITY"
    fi
    ok "已启动 $MAIN_ACTIVITY"
}

foreground_snapshot() {
    {
        adb_cmd shell dumpsys window 2>/dev/null | grep -E 'mCurrentFocus|mFocusedApp' || true
        adb_cmd shell dumpsys activity activities 2>/dev/null | grep -E 'ResumedActivity|topResumedActivity' || true
    } | sed 's/^[[:space:]]*//' | awk 'NF && !seen[$0]++'
}

focus_matches() {
    local snap="$1"
    printf '%s\n' "$snap" | grep -F "$PACKAGE/$PACKAGE.MainActivity" >/dev/null 2>&1 && return 0
    printf '%s\n' "$snap" | grep -F "$PACKAGE/.MainActivity" >/dev/null 2>&1 && return 0
    return 1
}

wait_for_foreground() {
    step "检查前台 Activity"
    local deadline=$(( $(date +%s) + UI_TIMEOUT ))
    local snap=""
    while :; do
        snap="$(foreground_snapshot)"
        if focus_matches "$snap"; then
            printf '%s\n' "$snap" | sed 's/^/  /'
            ok "前台是 $PACKAGE/.MainActivity"
            return 0
        fi
        if [[ "$(date +%s)" -ge "$deadline" ]]; then
            break
        fi
        sleep 1
    done
    printf '%s\n' "$snap" | sed 's/^/  /'
    err "等待 ${UI_TIMEOUT}s 后前台仍不是 $PACKAGE/.MainActivity。"
    err "请确认屏幕已解锁；首次启动若弹出麦克风/通知权限或系统对话框，会盖住 App（脚本不会替你点权限）。"
    err "小米/HyperOS 若启动或模拟输入被拦截，请打开开发者选项里的「USB 调试（安全设置）」。"
    exit 5
}

refresh_ui() {
    local out rc=0
    out="$(adb_cmd shell uiautomator dump "$REMOTE_UI" 2>&1)" || rc=$?
    if [[ "$rc" -ne 0 ]]; then
        UI_LAST_ERROR="uiautomator exit $rc: $out"
        return 1
    fi
    if printf '%s\n' "$out" | grep -q 'ERROR'; then
        UI_LAST_ERROR="$out"
        return 1
    fi
    if ! adb_cmd exec-out cat "$REMOTE_UI" > "$UI_FILE" 2>/dev/null; then
        UI_LAST_ERROR="无法读取 $REMOTE_UI"
        return 1
    fi
    if [[ ! -s "$UI_FILE" ]] || ! grep -q '<hierarchy' "$UI_FILE"; then
        UI_LAST_ERROR="UI dump 为空或不是 hierarchy XML"
        return 1
    fi
    UI_DUMP_OK=1
    UI_LAST_ERROR=""
    return 0
}

ui_has_text() {
    grep -F -q "text=\"$1\"" "$UI_FILE" && return 0
    grep -F -q "content-desc=\"$1\"" "$UI_FILE" && return 0
    return 1
}

ui_has_approval_tab() {
    grep -F -q 'text="审批"' "$UI_FILE" && return 0
    grep -F -q 'text="审批(' "$UI_FILE" && return 0
    grep -F -q 'text="审批（' "$UI_FILE" && return 0
    return 1
}

has_all_tabs() {
    local tab
    for tab in "语音" "触控板" "收件箱" "设置"; do
        if ! ui_has_text "$tab"; then
            return 1
        fi
    done
    ui_has_approval_tab || return 1
    return 0
}

compact_home_ready() {
    # 手机新单页（<720dp）：没有 5 个 tab，但有内嵌触控板「全屏」、常用键「所有按键」和 header「语音模式」。
    ui_has_text "全屏" && ui_has_text "所有按键" && ui_has_text "语音模式" && return 0
    return 1
}

talk_anchor_present() {
    ui_has_text "按住说话" && return 0
    ui_has_text "需要麦克风权限，点这里授权" && return 0
    ui_has_text "松开结束" && return 0
    ui_has_text "松开取消" && return 0
    return 1
}

connection_status_present() {
    ui_has_text "已连接 Mac" && return 0
    ui_has_text "连接断开" && return 0
    ui_has_text "已连接" && return 0
    return 1
}

main_ready() {
    if ! has_all_tabs && ! compact_home_ready; then
        return 1
    fi
    if [[ "$SKIP_LAUNCH" -eq 1 ]]; then
        # 不重启时 App 可能停在任意 tab，只要求主导航结构完整。
        return 0
    fi
    talk_anchor_present || return 1
    connection_status_present || return 1
    return 0
}

pair_ready() {
    ui_has_text "连接 Mac"
}

wait_for_ui_ready() {
    step "读取界面（uiautomator dump）并检查关键文本"
    local deadline=$(( $(date +%s) + UI_TIMEOUT ))
    while :; do
        if refresh_ui; then
            # 默认进入极致语音模式（对齐 iOS）：先点「切换模式」进入主界面再检查。
            if ! has_all_tabs && ui_has_text "切换模式"; then
                if tap_tab "切换模式"; then
                    VOICE_MODE_AUTO_EXITED=1
                    sleep 1
                    continue
                fi
            fi
            if main_ready; then
                SCREEN="main"
                return 0
            fi
            if pair_ready; then
                SCREEN="pair"
                return 0
            fi
        fi
        if [[ "$(date +%s)" -ge "$deadline" ]]; then
            break
        fi
        sleep 1
    done
    return 1
}

extract_texts() {
    { grep -o 'text="[^"]*"' "$1" 2>/dev/null || true; } |
        sed 's/^text="//; s/"$//' |
        awk 'NF && !seen[$0]++'
}

print_visible_texts() {
    if [[ -n "$UI_FILE" && -s "$UI_FILE" ]]; then
        printf '  当前界面可见文本（最多 30 条）：\n'
        extract_texts "$UI_FILE" | awk 'NR<=30 { print "    " $0 }'
    fi
}

print_ui_checks() {
    if [[ "$SCREEN" == "pair" ]]; then
        ok "检测到配对页（当前未配对；脚本不会写入任何配对信息）"
        ok "关键文本：连接 Mac"
        local label
        for label in "Mac 地址" "端口" "4 位配对码" "已有 token（高级，可选）"; do
            if ui_has_text "$label"; then
                ok "配对表单文本：$label"
            fi
        done
        if ! connection_status_present && ! talk_anchor_present; then
            warn "配对页没有主界面 tab；--walk-tabs 会被跳过。"
        fi
        return 0
    fi

    ok "检测到主界面：$PACKAGE/.MainActivity"
    ok "关键文本：语音 / 触控板 / 审批 / 收件箱 / 设置"
    if talk_anchor_present; then
        ok "关键文本：按住说话（或录音中/上滑取消/麦克风权限提示）"
    elif [[ "$SKIP_LAUNCH" -eq 1 ]]; then
        warn "使用了 --skip-launch：当前不在「语音」tab，因此未要求「按住说话」；tab 结构已通过。"
    fi
    if ui_has_text "已连接 Mac" || ui_has_text "已连接"; then
        ok "连接状态：已连接 Mac"
    elif ui_has_text "连接断开"; then
        warn "连接状态：连接断开（App 本身正常；当前未连上 Mac，或 token 已失效）"
    elif [[ "$SKIP_LAUNCH" -eq 1 ]]; then
        warn "使用了 --skip-launch：当前 tab 不显示连接状态，跳过连接文案检查。"
    fi
}

find_tab_node() {
    local label="$1"
    { grep -o '<node[^>]*>' "$UI_FILE" || true; } > "$TMP_DIR/nodes.txt"
    if [[ "$label" == "审批" ]]; then
        awk 'index($0, "text=\"审批\"") || index($0, "text=\"审批(") || index($0, "text=\"审批（") { print; exit }' "$TMP_DIR/nodes.txt"
    else
        awk -v t="text=\"$label\"" -v d="content-desc=\"$label\"" \
            'index($0, t) || index($0, d) { print; exit }' "$TMP_DIR/nodes.txt"
    fi
}

tap_tab() {
    local label="$1" node coords x1 y1 x2 y2
    node="$(find_tab_node "$label")"
    if [[ -z "$node" ]]; then
        err "当前界面找不到 tab「${label}」"
        return 1
    fi
    coords="$(printf '%s\n' "$node" | sed -n 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]".*/\1 \2 \3 \4/p')"
    if [[ -z "$coords" ]]; then
        err "tab「${label}」没有可解析的 bounds"
        return 1
    fi
    read -r x1 y1 x2 y2 <<< "$coords"
    if [[ "$x2" -le "$x1" || "$y2" -le "$y1" ]]; then
        err "tab「${label}」的 bounds 无效：$coords"
        return 1
    fi
    local cx=$(( (x1 + x2) / 2 ))
    local cy=$(( (y1 + y2) / 2 ))
    if ! adb_cmd shell input tap "$cx" "$cy" >/dev/null 2>&1; then
        err "adb shell input tap $cx $cy 失败（小米请打开「USB 调试（安全设置）」）"
        return 1
    fi
    return 0
}

wait_for_pattern() {
    local pattern="$1"
    local deadline=$(( $(date +%s) + UI_TIMEOUT ))
    while :; do
        if refresh_ui && grep -Eq "$pattern" "$UI_FILE"; then
            return 0
        fi
        if [[ "$(date +%s)" -ge "$deadline" ]]; then
            break
        fi
        sleep 1
    done
    return 1
}

walk_one_tab() {
    local label="$1" pattern="$2"
    if ! refresh_ui; then
        err "uiautomator dump 失败，无法点击 tab「${label}」"
        return 1
    fi
    tap_tab "$label" || return 1
    if wait_for_pattern "$pattern"; then
        ok "点击「${label}」→ 看到该页关键文本"
        return 0
    fi
    err "点击「${label}」后 ${UI_TIMEOUT}s 内未看到预期内容（pattern: ${pattern}）"
    print_visible_texts
    return 1
}

walk_tabs() {
    if [[ "$SCREEN" != "main" ]]; then
        warn "当前是配对页，没有 tab 可遍历；跳过 --walk-tabs。"
        return 0
    fi
    step "只读遍历 tab（仅 input tap 切换界面，不写入数据）"
    local failures=0

    if compact_home_ready; then
        walk_compact_home
        return $?
    fi

    walk_one_tab "语音" 'text="(按住说话|需要麦克风权限，点这里授权|松开结束|松开取消)"' || failures=$((failures + 1))
    walk_one_tab "触控板" 'text="(左键|单指移动)' || failures=$((failures + 1))
    walk_one_tab "审批" 'text="(离开电脑模式|待审批)' || failures=$((failures + 1))
    walk_one_tab "收件箱" 'text="灵感收件箱"' || failures=$((failures + 1))
    walk_one_tab "设置" 'text="(外观|触控与反馈|目标 App|解除配对)"' || failures=$((failures + 1))
    walk_one_tab "语音" 'text="(按住说话|需要麦克风权限，点这里授权|松开结束|松开取消)"' || failures=$((failures + 1))

    if [[ "$failures" -ne 0 ]]; then
        err "tab 遍历有 $failures 个步骤失败。"
        return 1
    fi
    return 0
}

walk_compact_page() {
    local label="$1" pattern="$2"
    if ! refresh_ui; then
        err "uiautomator dump 失败，无法点击「${label}」"
        return 1
    fi
    tap_tab "$label" || return 1
    if ! wait_for_pattern "$pattern"; then
        # 少数设备首次注入的 tap 会丢；重新 dump 后再点一次（若已进入子页则 tap 失败被忽略）。
        refresh_ui || true
        tap_tab "$label" || true
        wait_for_pattern "$pattern" || {
            err "点击「${label}」后 ${UI_TIMEOUT}s 内未看到预期内容（pattern: ${pattern}）"
            print_visible_texts
            return 1
        }
    fi
    ok "点击「${label}」→ 看到该页关键文本"
    # 子页左上角返回圆钮由 BackHandler 处理；用系统返回键回首页。
    adb_cmd shell input keyevent KEYCODE_BACK >/dev/null 2>&1 || true
    if ! wait_for_pattern 'text="(所有按键|按住说话|语音模式)"'; then
        err "从「${label}」返回后未回到手机单页"
        print_visible_texts
        return 1
    fi
    ok "「${label}」返回 → 回到手机单页"
    return 0
}

walk_compact_home() {
    step "只读遍历手机单页入口（header 子页 / 全屏触控板，Android 子页用返回键回首页）"
    local failures=0
    walk_compact_page "审批" 'text="(离开电脑模式|待审批|暂无待审批)"' || failures=$((failures + 1))
    walk_compact_page "收件箱" 'text="(灵感收件箱|添加文本|发送全部)"' || failures=$((failures + 1))
    walk_compact_page "Mac 输入框" 'text="(写入编辑|刷新|清空)"' || failures=$((failures + 1))
    walk_compact_page "设置" 'text="(外观|触控与反馈|目标 App|解除配对)"' || failures=$((failures + 1))
    walk_compact_page "全屏触控板" 'content-desc="返回"' || failures=$((failures + 1))
    if [[ "$failures" -ne 0 ]]; then
        err "手机单页入口遍历有 $failures 个步骤失败。"
        return 1
    fi
    return 0
}

main() {
    parse_args "$@"

    if ! resolve_adb; then
        die 2 "找不到 adb。请先 source ~/tools/android-env.sh，或设置 ANDROID_HOME / BACKSEAT_ADB。"
    fi
    select_device

    if ! TMP_DIR="$(mktemp -d "$TMP_ROOT/backseat-smoke.XXXXXX")"; then
        die 2 "无法在 $TMP_ROOT 下创建临时目录"
    fi
    UI_FILE="$TMP_DIR/window.xml"

    printf 'Backseat Android 冒烟脚本\n'
    printf '  数据安全：不卸载、不清数据（无 pm clear / uninstall）；仅 adb install -r 覆盖安装。\n'
    printf '  adb: %s\n' "$ADB_BIN"
    printf '  serial: %s\n' "$ADB_SERIAL"
    printf '  设备: %s / Android %s\n' "$(device_prop ro.product.model)" "$(device_prop ro.build.version.release)"
    printf '  包: %s   Activity: %s\n' "$PACKAGE" "$MAIN_ACTIVITY"

    if [[ "$SKIP_INSTALL" -eq 0 ]]; then
        resolve_apk
        install_apk
    else
        step "跳过安装（--skip-install）"
    fi
    check_installed

    if [[ "$SKIP_LAUNCH" -eq 0 ]]; then
        launch_app
    else
        step "跳过启动（--skip-launch）：验证当前前台界面"
    fi

    wait_for_foreground

    if ! wait_for_ui_ready; then
        if [[ "$UI_DUMP_OK" -eq 0 ]]; then
            if [[ -n "$UI_LAST_ERROR" ]]; then
                err "最后一次 uiautomator 输出：$(printf '%s' "$UI_LAST_ERROR" | tr '\n' ' ' | cut -c1-240)"
            fi
            die 7 "uiautomator dump 在 ${UI_TIMEOUT}s 内一直失败（可能锁屏、界面持续动画或系统不支持）。"
        fi
        print_visible_texts
        die 6 "未找到预期的界面关键文本（主界面 5 个 tab + 按住说话/连接状态，或配对页的「连接 Mac」）。"
    fi

    print_ui_checks

    if [[ "$WALK_TABS" -eq 1 ]]; then
        if ! walk_tabs; then
            err "冒烟失败：tab 遍历未通过。"
            exit 6
        fi
    fi

    if [[ "$VOICE_MODE_AUTO_EXITED" -eq 1 && "$SCREEN" == "main" ]]; then
        # 脚本临时退出了语音模式；若仍回到主界面则重新进入，避免改变用户上次的模式选择。
        if refresh_ui && tap_tab "语音模式"; then
            step "已恢复极致语音模式"
            sleep 1
        fi
    fi

    step "结果"
    ok "冒烟通过（未修改应用数据）"
    exit 0
}

trap cleanup EXIT
main "$@"
