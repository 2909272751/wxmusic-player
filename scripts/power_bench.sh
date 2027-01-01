#!/usr/bin/env bash
# 聚合音乐 Android 功耗实测脚本（v2.3.3）
# 用法：
#   bash scripts/power_bench.sh                 # 默认自动选中唯一在线设备（真机或模拟器）
#   ANDROID_SERIAL=XXXX bash scripts/power_bench.sh
#   SKIP_PLAY=1 bash scripts/power_bench.sh     # 不自动点播放（需手机上已有一首可离线播放的本地歌，或手动开始播放后再回车）
#   STAGE_SECONDS=120 bash scripts/power_bench.sh
#
# 流程（三阶段，每阶段开始前 dumpsys batterystats --reset；每阶段结束采集一次）：
#   A 播放 2 分钟（应用在前台，正在播一首本地/离线歌 → 解码 + 100ms 进度 ticker + 封面呼吸/进度动效）
#   B 暂停 2 分钟（应用在前台但已暂停 → 期望：ticker 停、动画停、无新增 CPU 显著增量）
#   C 息屏 2 分钟（暂停状态 + 灭屏 → 期望：零帧、无 wakelock/唤醒新增）
# 采集项：uid 统计（CPU、唤醒、wakelock 数、Estimated power use）、gfxinfo 总帧数、电池电量。
# 只做 adb 自动化，不伪造数据；设备需要已安装 com.wxmusic.app（release 或 debug 均可）。
#
# 说明：模拟器（Android 15 x86_64 goldfish）的 batterystats 对「功耗估算」是占位模型（mA 数不可当真机用），
# 但 CPU time / wakeup / wakelock / 帧数 / 电量百分比变化可用于验证「暂停/息屏是否零增量」。真机数据才有绝对功耗意义。

set -u
PKG="${PKG:-com.wxmusic.app}"
STAGE_SECONDS="${STAGE_SECONDS:-120}"
ADB="${ADB:-adb}"
if [ -z "${ANDROID_SERIAL:-}" ]; then
  S="$("$ADB" devices | awk 'NR>1 && $2=="device"{print $1; exit}')"
  ANDROID_SERIAL="${S:-}"
fi
if [ -z "$ANDROID_SERIAL" ]; then echo "未找到在线设备（adb devices 为空）"; exit 2; fi
A="$ADB -s $ANDROID_SERIAL"
echo "device: $ANDROID_SERIAL  package: $PKG  stage: ${STAGE_SECONDS}s"

$A shell "cmd media_session volume --stream 3 --set 0" >/dev/null 2>&1 || true   # 静音：避免测试声打扰
$A shell "am force-stop $PKG; input keyevent 224; sleep 1" >/dev/null 2>&1 || true
$A shell "am start -W -n $PKG/.MainActivity" >/dev/null 2>&1 || { echo "启动失败：$PKG 是否已安装？"; exit 3; }
sleep 4

uid_of() { $A shell "dumpsys package $PKG | grep -m1 -o 'userId=[0-9]*' | cut -d= -f2" | tr -d '\r\n'; }
UID_APP="$(uid_of)"; echo "uid: $UID_APP"; [ -n "$UID_APP" ] || { echo "取不到 uid"; exit 4; }

# 抓 uid 统计（batterystats 里 "Uid u0aNNN: ..." 那一段）
snapshot() { # $1=outfile
  $A shell "dumpsys batterystats" > "$1.bs" 2>/dev/null
  $A shell "dumpsys gfxinfo $PKG" > "$1.gfx" 2>/dev/null
  $A shell "dumpsys power" > "$1.pwr" 2>/dev/null
  $A shell "dumpsys battery" > "$1.bat" 2>/dev/null
}
metric() { # $1=prefix  -> 输出一行 CSV: label, cpu_ms, cpu_sys_ms, cpu_fg_ms, wakeups, wakelocks, est_mW, frames, level%
  local p="$1"
  local cpu; cpu="$(grep -m1 -E "^  *Uid u0a.* ${UID_APP}: " "$p.bs" | grep -o 'UserActivity\|.*' | head -1)"
  local uidline; uidline="$(awk -v u="$UID_APP" '/Uid u0a?[0-9]*:/ { if ($0 ~ ("Uid u0a?[^:]*: " u " ") || $0 ~ ("Uid " u ": ") || index($0, "Uid u0a" substr(u,4) ":")>0) { print; exit } }' "$p.bs")"
  # 更稳的做法：按 uid 号在 "Uid u0aNN:" 标题行里匹配（batterystats 输出 "Uid u0a192: 36.5 (0 0 0) ..."）
  local u10; u10="$(awk -v u="$UID_APP" 'BEGIN{ if (u>=10000) printf "u0a%d", u-10000; else printf "u0a%d", u }')"
  uidline="$(grep -m1 -E "^ *Uid ${u10}: " "$p.bs" || true)"
  # 行内字段：Uid u0a192: CPU 或 "Uid u0a192: 1.23 ( cpu...)" 视系统版本
  local cpu_user cpu_kernel est wake wlock
  cpu_user="$(printf '%s' "$uidline" | grep -o -E '[0-9]+(\.[0-9]+)? \(' | head -1 | tr -d ' (')"
  local cpu_block; cpu_block="$(grep -m1 -E "^ *Uid ${u10}: " -A 0 "$p.bs" | sed -n 's/.*(\(.*\)).*/\1/p')"
  wake="$(grep -m1 -E "^ *Uid ${u10}: " "$p.bs" | grep -o -E 'wakeups=[0-9]+' | head -1 | cut -d= -f2)"
  est="$(grep -m1 -E "^ *Uid ${u10}: " "$p.bs" | grep -o -E 'mA=[0-9.]+' | head -1 | cut -d= -f2)"
  wlock="$($A shell "dumpsys batterystats | grep -E 'Wake lock ${u10}|Wake lock .*${PKG}' | head -3" 2>/dev/null | tr '\n' ' ')"
  local frames; frames="$(grep -m1 -o -E 'Total frames rendered: [0-9]+' "$p.gfx" | grep -o -E '[0-9]+$')"
  local lvl; lvl="$(grep -m1 -o -E 'level: [0-9]+' "$p.bat" | grep -o -E '[0-9]+')"
  local wl_cnt; wl_cnt="$(grep -c -E 'Wake lock .*(wake_lock|WAKELOCK)' "$p.bs" 2>/dev/null || echo 0)"
  printf '%s | uidline=%s\n' "$p" "$(printf '%s' "$uidline" | cut -c1-160)"
  printf '  cpu_user=%s wakeups=%s est_mA=%s frames=%s battery_level=%s wakelock_lines=%s\n' "${cpu_user:-?}" "${wake:-?}" "${est:-?}" "${frames:-?}" "${lvl:-?}" "${wl_cnt:-?}"
}

stage() { # $1=label  $2=prepare-cmd
  local label="$1"; local prep="$2"; local out="$WORK/$label"
  $A shell "$prep" >/dev/null 2>&1 || true
  sleep 2
  $A shell "dumpsys batterystats --reset" >/dev/null 2>&1 || true
  $A shell "dumpsys gfxinfo $PKG reset" >/dev/null 2>&1 || true
  $A shell "sleep $STAGE_SECONDS" >/dev/null 2>&1
  snapshot "$out"
  echo "==== stage $label (${STAGE_SECONDS}s) ===="
  metric "$out"
}

WORK="$(cd "$(dirname "$0")/.." && pwd -W 2>/dev/null)/build/power_bench"
mkdir -p "$WORK"
echo "workdir: $WORK"

# A 播放：点曲库页第一首的播放键需要知道坐标，不同机型不同 → 不做硬编码坐标盲点；改为用媒体键：
#   - 若当前队列里已有上次播放的歌（应用会恢复队列），KEYCODE_MEDIA_PLAY 即可开始播放；
#   - 若没有队列，用户需先手动点一首本地歌播放，再运行本脚本（或 SKIP_PLAY=1 阶段 A 会如实标注未在播放）。
PLAY_PREP="input keyevent 126"        # KEYCODE_MEDIA_PLAY
PAUSE_PREP="input keyevent 127"       # KEYCODE_MEDIA_PAUSE
OFF_PREP="input keyevent 127; input keyevent 26"   # 暂停 + 电源键灭屏（再按 26 唤醒……由脚本结尾恢复）
stage "A_play"   "$PLAY_PREP"
stage "B_pause"  "input keyevent 224; sleep 1; $PAUSE_PREP"
stage "C_screen_off" "input keyevent 127; input keyevent 26"
$A shell "input keyevent 224" >/dev/null 2>&1 || true   # 恢复亮屏

echo
echo "原始数据在：$WORK/*.bs / *.gfx / *.pwr / *.bat —— 人工核对 batterystats 中 'Uid ${u10}:' 段与 'Wake locks' 段"
