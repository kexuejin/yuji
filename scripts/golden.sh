#!/usr/bin/env bash
# golden 截图回归：capture 录基线，verify 采集后比对。
# 用法：
#   bash scripts/golden.sh capture [--device SERIAL] [--baseline DIR] [--crop-top N] [--fresh]
#   bash scripts/golden.sh verify  [--device SERIAL] [--baseline DIR] [--crop-top N] [--fresh]
# 默认基线 tests/golden/baselines（手机）；平板等其它形态用 --baseline 分套，互不覆盖。
# --fresh 先 pm clear 应用数据，保证基线/回归都从同一冷启动状态开始。
# 缺设备 → 退出 2（SKIP，不是通过）。
#
# 确定性约定（review P2）：不用固定 sleep 等界面，而是轮询无障碍树直到出现目标文案、
# 且连续两次 dump 一致；中英文候选文案都要能命中（en-US 设备上曾只找中文「从这里开始」）。
# 采集环境（尺寸/密度/locale）写进 metadata，比对时不一致记 SKIP 而不是 FAIL。
set -uo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

MODE="${1:-}"
shift || true
DEVICE=""
BASE="tests/golden/baselines"
CROP_TOP=""
FRESH=0
while [ $# -gt 0 ]; do
  case "$1" in
    --device) DEVICE="$2"; shift 2 ;;
    --baseline) BASE="$2"; shift 2 ;;
    --crop-top) CROP_TOP="$2"; shift 2 ;;
    --fresh) FRESH=1; shift ;;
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
# 每套基线各自一份 current：手机与平板交替跑时不会互相覆盖。
CUR="tests/golden/current/$(basename "$BASE")"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

adb_s() { adb -s "$DEVICE" "$@"; }

dump() {
  adb_s shell uiautomator dump /sdcard/golden-ui.xml >/dev/null 2>&1
  adb_s pull /sdcard/golden-ui.xml "$TMP/ui.xml" >/dev/null 2>&1
}

# 打印某个节点的中心坐标 "x y"；找不到返回空。
# 先按可见文本匹配，再退回 content-desc：英文机器上部分页签只有 content-desc（如 Guqin）。
center_of() {
  python3 - "$TMP/ui.xml" "$1" <<'PY'
import re, sys
import xml.etree.ElementTree as ET
path, want = sys.argv[1], sys.argv[2]
try:
    root = ET.parse(path).getroot()
except Exception:
    sys.exit(0)
nodes = []
for node in root.iter("node"):
    m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds", ""))
    if not m:
        continue
    x1, y1, x2, y2 = map(int, m.groups())
    nodes.append((node.get("text") or "", node.get("content-desc") or "", x1, y1, x2, y2))
for idx in (0, 1):  # 先文本，再 content-desc
    for n in nodes:
        if n[idx] == want:
            print((n[2] + n[4]) // 2, (n[3] + n[5]) // 2)
            sys.exit(0)
PY
}

# $1 可写多个候选文案，用 | 分隔；命中第一个就点，找不到返回 1。
tap_text() {
  local labels="$1" label c
  dump
  local IFS='|'
  for label in $labels; do
    c="$(center_of "$label")"
    [ -n "$c" ] && break
  done
  unset IFS
  [ -z "$c" ] && return 1
  adb_s shell input tap $c
  return 0
}

ui_fingerprint() { cksum "$TMP/ui.xml" 2>/dev/null | awk '{print $1"-"$2}'; }

# 等界面稳定：连续两次无障碍树一致（最多 8 秒）。
wait_stable() {
  local prev="" cur="" i
  for i in $(seq 1 20); do
    dump
    cur="$(ui_fingerprint)"
    if [ -n "$prev" ] && [ "$cur" = "$prev" ]; then return 0; fi
    prev="$cur"
    sleep 0.4
  done
  return 0
}

# $1 候选文案，$2 超时秒数。
wait_for_text() {
  local labels="$1" limit="${2:-30}" label c
  local deadline=$((SECONDS + limit))
  while [ "$SECONDS" -lt "$deadline" ]; do
    dump
    local IFS='|'
    for label in $labels; do
      c="$(center_of "$label")"
      [ -n "$c" ] && { unset IFS; return 0; }
    done
    unset IFS
    sleep 0.5
  done
  return 1
}

start_app() {
  if [ "$FRESH" -eq 1 ]; then
    adb_s shell pm clear "$APP_ID" >/dev/null 2>&1
  fi
  adb_s shell am force-stop "$APP_ID" >/dev/null 2>&1
  adb_s shell am start -n "$ACTIVITY" >/dev/null 2>&1
  # 首启引导：中英文都要点，否则 --fresh + en-US 设备会一直停在引导页。
  if wait_for_text "从这里开始|Start here" 25; then
    tap_text "从这里开始|Start here"
  fi
  wait_for_text "舆图|Atlas|探索|Explore" 30 || { echo "FAIL  应用主界面未出现"; return 1; }
  wait_stable
}

shoot() {
  local name="$1" prev="" cur="" i
  wait_stable
  # 无障碍树看不到 canvas 上的地图动画，所以要等「连续两帧截图像素一致」再定稿。
  for i in $(seq 1 12); do
    adb_s exec-out screencap -p > "$TMP/$name.tmp.png" || return 1
    cur="$(cksum "$TMP/$name.tmp.png" | awk '{print $1"-"$2}')"
    if [ -n "$prev" ] && [ "$cur" = "$prev" ]; then
      mv "$TMP/$name.tmp.png" "$TMP/$name.png"
      return 0
    fi
    prev="$cur"
    sleep 0.5
  done
  mv "$TMP/$name.tmp.png" "$TMP/$name.png"
}

# 目标文案在首屏之外时向下滑动直到可见（手机「曲目」入口在典藏页下半部）。
# 滑动距离按当前屏幕比例算，手机与平板通用。
scroll_to_text() {
  local labels="$1" tries="${2:-6}" i label c
  local w h
  read -r w h <<<"$(adb_s shell wm size | sed -E 's/^(Physical|Override) size: //' | tr -d '\r' | tail -1 | tr 'x' ' ')"
  for i in $(seq 1 "$tries"); do
    dump
    local IFS='|'
    for label in $labels; do
      c="$(center_of "$label")"
      [ -n "$c" ] && { unset IFS; return 0; }
    done
    unset IFS
    adb_s shell input swipe $((w / 2)) $((h * 3 / 4)) $((w / 2)) $((h / 3)) 300 >/dev/null 2>&1
    sleep 0.6
  done
  return 1
}

# 先点页签再截图。
capture_one() {
  local name="$1" labels="$2"
  if ! tap_text "$labels"; then
    echo "FAIL  找不到页签「${labels}」（${name}）"
    return 1
  fi
  shoot "$name"
}

# 平板专属状态（手机没有这些侧轨入口）：节点不存在就不产出该图，不判失败。
capture_optional() {
  local name="$1" labels="$2"
  if tap_text "$labels"; then
    shoot "$name"
  else
    echo "SKIP  当前形态没有「${labels}」，跳过 $name"
  fi
}

write_metadata() {
  local out="$1" model sdk size density locale top
  model="$(adb_s shell getprop ro.product.model | tr -d '\r')"
  sdk="$(adb_s shell getprop ro.build.version.sdk | tr -d '\r')"
  # Override（平板模拟器的 wm size/density 覆盖）在最后一行，必须取它而不是 Physical。
  size="$(adb_s shell wm size | sed -E 's/^(Physical|Override) size: //' | tr -d '\r' | tail -1)"
  density="$(adb_s shell wm density | sed -E 's/^(Physical|Override) density: //' | tr -d '\r' | tail -1)"
  locale="$(adb_s shell getprop persist.sys.locale | tr -d '\r')"
  [ -n "$locale" ] || locale="$(adb_s shell getprop ro.product.locale | tr -d '\r')"
  top="${CROP_TOP:-72}"
  cat > "$out/metadata.json" <<EOF
{
  "device": "$model",
  "api": $sdk,
  "size": "$size",
  "density": $density,
  "locale": "${locale:-unknown}",
  "cropTop": $top
}
EOF
}

capture_all() {
  local out="$1"
  mkdir -p "$out"
  start_app || { echo "FAIL  应用启动失败"; return 1; }
  local rc=0
  capture_one map "舆图|Atlas"       || rc=1
  capture_one persons "探索|Explore" || rc=1
  capture_one quiz "寻址|Locate"     || rc=1
  capture_one settings "典藏|Archive" || rc=1
  # 手机上「曲目」入口在典藏页下半部，先滚动到可见再点；平板侧轨本来就有 Guqin 入口。
  if scroll_to_text "曲目|Guqin" 6 && capture_one audio "曲目|Guqin"; then
    :
  else
    echo "FAIL  找不到古琴入口（audio）"
    rc=1
  fi
  adb_s shell input keyevent 4 >/dev/null 2>&1  # 返回上一页，后面回舆图录音
  wait_stable
  # 回到舆图再录两个「非默认态」：只录默认首屏时，左列表/净图的回归永远是绿的。
  tap_text "舆图|Atlas" >/dev/null 2>&1
  wait_stable
  capture_optional map-list "列表|List"
  capture_optional map-bare "净图|Bare map"
  [ "$rc" -eq 0 ] || return 1
  cp "$TMP"/*.png "$out/"
  write_metadata "$out"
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
      echo "SKIP 无法比对（缺基线、采集环境不一致或 Pillow 不可用）"
    fi
    exit "$rc"
    ;;
  *)
    echo "用法：bash scripts/golden.sh capture|verify [--device SERIAL] [--baseline DIR] [--crop-top N] [--fresh]" >&2
    exit 1
    ;;
esac
