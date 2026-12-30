#!/usr/bin/env bash
# 仅包裹 instrumentation。后续 NavHost 消费者需要系统的真实过渡动画。
set -euo pipefail
if [ "$#" -lt 2 ] || [ -z "$1" ]; then
  echo "Usage: bash $0 SERIAL COMMAND [ARG...]" >&2
  exit 2
fi
serial=$1
shift
keys=(window_animation_scale transition_animation_scale animator_duration_scale)
original=()

read_scale() {
  local value
  value=$(adb -s "$serial" shell settings get global "$1" | tr -d '\r') || return 1
  if [[ $value != null && ! $value =~ ^[0-9]+([.][0-9]+)?$ ]]; then
    echo "Invalid animation setting for $1" >&2
    return 1
  fi
  printf '%s' "$value"
}

write_scale() {
  local key=$1 value=$2 actual
  if [ "$value" = null ]; then
    adb -s "$serial" shell settings delete global "$key" || return 1
  else
    adb -s "$serial" shell settings put global "$key" "$value" || return 1
  fi
  actual=$(read_scale "$key") || return 1
  if [ "$actual" != "$value" ]; then
    echo "Animation setting $key expected $value, got $actual" >&2
    return 1
  fi
}

restore_scales() {
  local result=$? index
  for index in "${!keys[@]}"; do
    if ! write_scale "${keys[$index]}" "${original[$index]}"; then
      echo "Failed to restore ${keys[$index]} on $serial" >&2
      if [ "$result" -eq 0 ]; then result=1; fi
    fi
  done
  exit "$result"
}

# 包含设备时间戳，只比较最近一条系统界面 ANR，避免清空日志或误判旧记录。
last_system_ui_anr() {
  adb -s "$serial" logcat -b events -d -v threadtime -s am_anr |
    awk '/am_anr/ && /,com[.]android[.]systemui,/ { last=$0 } END { print last }'
}

# 读取完整快照后才允许任何写入，部分关闭失败时也必须恢复。
before_anr=$(last_system_ui_anr)
for key in "${keys[@]}"; do
  value=$(read_scale "$key")
  original+=("$value")
done
trap restore_scales EXIT
for key in "${keys[@]}"; do write_scale "$key" 0; done
# sys.boot_completed 可能早于 SystemUI 就绪。只读检查，不关闭系统弹窗或放宽 Espresso 断言。
ready=0
for attempt in {1..30}; do
  window=$(adb -s "$serial" shell dumpsys window)
  focus=$(printf '%s' "$window" | grep 'mCurrentFocus=' || true)
  if [[ $focus == *"Application Not Responding: com.android.systemui"* ]]; then
    echo "SystemUI ANR before instrumentation on $serial: $focus" >&2
    exit 1
  fi
  if [[ $focus == *"mCurrentFocus=Window{"* ]]; then
    ready=$((ready + 1))
    if [ "$ready" -eq 2 ]; then break; fi
  else
    ready=0
  fi
  sleep 1
done
if [ "$ready" -ne 2 ]; then
  echo "No focused window before instrumentation on $serial: $focus" >&2
  exit 1
fi
"$@"
# 即使弹窗已消失且 runner 成功，也不能把发生过新 ANR 的这次执行当作稳定性证据。
after_anr=$(last_system_ui_anr)
if [[ -n "$after_anr" && "$after_anr" != "$before_anr" ]]; then
  echo "SystemUI ANR during instrumentation on $serial" >&2
  exit 1
fi
