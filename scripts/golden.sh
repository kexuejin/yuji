#!/usr/bin/env bash
# golden 截图回归：capture 录基线，verify 采集后比对。
# 用法：
#   bash scripts/golden.sh capture [--device SERIAL]
#   bash scripts/golden.sh verify  [--device SERIAL]
# 缺设备 → 退出 2（SKIP，不是通过）。
set -uo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

MODE="${1:-}"
shift || true
DEVICE=""
while [ $# -gt 0 ]; do
  case "$1" in
    --device) DEVICE="$2"; shift 2 ;;
    *) echo "未知参数：$1" >&2; exit 1 ;;
  esac
done

if [ -z "$DEVICE" ]; then
  DEVICE="$(adb devices | awk 'NR>1 && $2=="device" {print $1; exit}')"
fi
if [ -z "$DEVICE" ]; then
  echo "SKIP 没有在线的 adb 设备（接上真机或启动模拟器再跑）"
  exit 2
fi

APP_ID="app.yuji.atlas"
ACTIVITY="$APP_ID/.MainActivity"
BASE="tests/golden/baselines"
CUR="tests/golden/current"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

adb_s() { adb -s "$DEVICE" "$@"; }

dump() {
  adb_s shell uiautomator dump /sdcard/golden-ui.xml >/dev/null 2>&1
  adb_s pull /sdcard/golden-ui.xml "$TMP/ui.xml" >/dev/null 2>&1
}

# 打印某个文本节点的中心坐标 "x y"；找不到返回空。
center_of() {
  python3 - "$TMP/ui.xml" "$1" <<'PY'
import re, sys
path, want = sys.argv[1], sys.argv[2]
try:
    x = open(path, encoding="utf-8").read()
except FileNotFoundError:
    sys.exit(0)
for m in re.finditer(r'text="([^"]*)"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x):
    if m.group(1) == want:
        x1, y1, x2, y2 = map(int, m.groups()[1:])
        print((x1 + x2) // 2, (y1 + y2) // 2)
        sys.exit(0)
PY
}

start_app() {
  adb_s shell am force-stop "$APP_ID" >/dev/null 2>&1
  adb_s shell am start -n "$ACTIVITY" >/dev/null 2>&1
  sleep 6
  dump
  local begun
  begun="$(center_of "从这里开始")"
  if [ -n "$begun" ]; then
    adb_s shell input tap $begun
    sleep 2
  fi
}

capture_one() {
  local name="$1" label="$2"
  dump
  local c
  c="$(center_of "$label")"
  if [ -z "$c" ]; then
    echo "FAIL  找不到页签「$label」（$name）"
    return 1
  fi
  adb_s shell input tap $c
  sleep 2
  adb_s exec-out screencap -p > "$TMP/$name.png" || return 1
}

capture_all() {
  local out="$1"
  mkdir -p "$out"
  start_app || { echo "FAIL  应用启动失败"; return 1; }
  local rc=0
  capture_one map 舆图      || rc=1
  capture_one persons 探索  || rc=1
  capture_one quiz 寻址     || rc=1
  capture_one settings 典藏 || rc=1
  capture_one audio 曲目    || rc=1
  [ "$rc" -eq 0 ] || return 1
  cp "$TMP"/*.png "$out/"
  if [ "$out" = "$BASE" ]; then
    local model sdk size
    model="$(adb_s shell getprop ro.product.model | tr -d '\r')"
    sdk="$(adb_s shell getprop ro.build.version.sdk | tr -d '\r')"
    size="$(adb_s shell wm size | sed 's/Physical size: //' | tr -d '\r')"
    cat > "$out/metadata.json" <<EOF
{
  "device": "$model",
  "api": $sdk,
  "size": "$size",
  "cropTop": 72,
  "capturedAt": "$(date -u +%Y-%m-%dT%H:%M:%SZ)"
}
EOF
  fi
}

case "$MODE" in
  capture)
    capture_all "$BASE" && echo "已录制基线：$(ls "$BASE"/*.png | wc -l | tr -d ' ') 张（${DEVICE}）"
    ;;
  verify)
    rm -rf "$CUR"
    capture_all "$CUR" || { echo "FAIL  截图采集失败"; exit 1; }
    python3 tools/gate/compare_screens.py --baseline "$BASE" --current "$CUR"
    rc=$?
    if [ "$rc" -eq 2 ]; then
      echo "SKIP 无法比对（缺基线或 Pillow）"
    fi
    exit "$rc"
    ;;
  *)
    echo "用法：bash scripts/golden.sh capture|verify [--device SERIAL]" >&2
    exit 1
    ;;
esac
