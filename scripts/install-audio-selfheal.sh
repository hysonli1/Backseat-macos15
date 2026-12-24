#!/bin/bash
# 安装/更新 Backseat Mic 开机自愈 LaunchDaemon（需要管理员权限）
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
HELPER=/usr/local/libexec/backseat-audio-selfheal.sh
PLIST=/Library/LaunchDaemons/dev.backseat.audio-selfheal.plist

sudo install -d -o root -g wheel -m 0755 /usr/local/libexec
sudo install -o root -g wheel -m 0755 "$ROOT/scripts/audio-selfheal.sh" "$HELPER"
sudo install -o root -g wheel -m 0644 "$ROOT/scripts/dev.backseat.audio-selfheal.plist" "$PLIST"

sudo launchctl bootout system/dev.backseat.audio-selfheal >/dev/null 2>&1 || true
sudo launchctl bootstrap system "$PLIST"

echo "Installed: $PLIST"
echo "Log: /var/log/backseat-audio-selfheal.log"
