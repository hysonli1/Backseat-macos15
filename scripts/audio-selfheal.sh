#!/bin/bash
# Backseat Mic 开机自愈
#
# 部分机器（尤其是黑苹果）开机时 CoreAudio 会在添加 BackseatMic HAL
# 设备时抛异常，驱动文件虽然有效，但设备不会出现在系统音频列表里。
# 本脚本在用户登录后重启一次 coreaudiod，再重开 Backseat，让虚拟声卡
# 重新被激活。
#
# 由 LaunchDaemon 以 root 身份在开机时运行；不要手动频繁运行。

set -u

LOG=/var/log/backseat-audio-selfheal.log

log() {
    /bin/echo "$(/bin/date '+%Y-%m-%d %H:%M:%S %Z') $*" >> "$LOG"
}

log "start; waiting for a GUI login"

user="root"
i=0
while [ "$i" -lt 600 ]; do
    user=$(/usr/bin/stat -f '%Su' /dev/console 2>/dev/null || /bin/echo root)
    if [ -n "$user" ] && [ "$user" != "root" ] && [ "$user" != "loginwindow" ]; then
        break
    fi
    /bin/sleep 1
    i=$((i + 1))
done

if [ "$user" = "root" ] || [ "$user" = "loginwindow" ] || [ -z "$user" ]; then
    log "no GUI login after 600s; skip"
    exit 0
fi

uid=$(/usr/bin/stat -f '%u' /dev/console 2>/dev/null || /bin/echo 0)
if [ "$uid" = "0" ] || [ -z "$uid" ]; then
    log "could not resolve console uid for $user; skip"
    exit 0
fi

# 给 coreaudiod 一点启动时间（正常情况下它开机就存在）
i=0
while [ "$i" -lt 60 ]; do
    /usr/bin/pgrep -x coreaudiod >/dev/null 2>&1 && break
    /bin/sleep 1
    i=$((i + 1))
done

log "user=$user uid=$uid; restarting coreaudiod"

restart_and_check() {
    /usr/bin/killall coreaudiod >> "$LOG" 2>&1
    /bin/sleep 3

    # Backseat 里的 VirtualMic 在启动时缓存设备 ID；重启音频服务后
    # 需要重开 App，才会重新找到 Backseat Mic。
    /usr/bin/pkill -x Backseat >> "$LOG" 2>&1
    /bin/sleep 1
    /bin/launchctl asuser "$uid" /usr/bin/open -a /Applications/Backseat.app >> "$LOG" 2>&1
    /bin/sleep 3

    i=0
    while [ "$i" -lt 5 ]; do
        if /usr/sbin/system_profiler SPAudioDataType 2>/dev/null | /usr/bin/grep -q "Backseat Mic"; then
            return 0
        fi
        /bin/sleep 1
        i=$((i + 1))
    done
    return 1
}

if restart_and_check; then
    log "Backseat Mic is present after reset"
else
    log "WARNING: Backseat Mic absent after first reset; retrying once"
    if restart_and_check; then
        log "Backseat Mic is present after retry"
    else
        log "WARNING: Backseat Mic still absent after retry"
    fi
fi

log "done"
exit 0
