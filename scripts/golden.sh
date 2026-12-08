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
#
# 采集器的两条来由（2026-12 手机基线重录时踩出来的，删掉注释就会重犯）：
# 1. uiautomator 在设备侧是单例：连续 dump 太快会 FATAL（UiAutomationService already registered），
#    并且 Compose 重组未定型时返回**残缺树**（节点数 13/40/69 一路长，实测 12 次 dump 只有 4 次全），
#    此时远端 xml 还是上一棵旧树。所以每次 dump 先删远端文件、校验 <hierarchy>、失败重试；
#    判定「找不到文案」必须等树长全（dump_with），不能拿第一棵树就下结论。
# 2. 残缺树里命中节点的 bounds 会退化成一整屏，取中心就是屏幕正中——map-bare 曾被这样
#    点出一张「此处 -403 年」探询卡录进基线。center_of 因此丢弃占屏 >=60% 的节点。
# 另外两次点歪：pm clear 与 am start 抢时序（前台停在桌面）、列表惯性未停（坐标每拍在变）。
# 相应的兜底是 start_app 重试、tap_text 等坐标收敛、capture_one 用 landed marker 校验落点。
# 判定文案按**子串**匹配（tree_has）：古琴页标题是「流水知音 · 五曲」，整串相等永远等不到。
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

# uiautomator 是设备侧单例：连续 dump 太快会撞上「UiAutomationService already registered」
# 而直接崩掉（logcat 里 FATAL EXCEPTION: java.lang.IllegalStateException），此时远端文件还是上一棵
# 旧树——单拍看起来「标签找不到」、多点就会点歪。所以先删远端文件、校验树能解析，失败重试。
dump() {
  local i
  for i in 1 2 3 4; do
    adb_s shell rm -f /sdcard/golden-ui.xml >/dev/null 2>&1
    if adb_s shell uiautomator dump /sdcard/golden-ui.xml >/dev/null 2>&1; then
      adb_s pull /sdcard/golden-ui.xml "$TMP/ui.xml" >/dev/null 2>&1
      if [ -s "$TMP/ui.xml" ] && grep -q "<hierarchy" "$TMP/ui.xml"; then
        return 0
      fi
    fi
    sleep 0.6
  done
  return 1
}

# 树里是否出现 $1 里的任一文案（| 分隔）——按**子串**匹配 text/content-desc。
# 必须按子串：古琴页标题是「流水知音 · 五曲」，要求整串相等就永远等不到，会把录好的页判成没进去。
tree_has() {
  local label
  local IFS='|'
  for label in $1; do
    if grep -oE '(text|content-desc)="[^"]*"' "$TMP/ui.xml" 2>/dev/null | grep -qF -- "$label"; then
      unset IFS
      return 0
    fi
  done
  unset IFS
  return 1
}

# 反复 dump 直到树里出现 $1 里的任一文案（| 分隔），最多 $2 秒。
# 这台机器上 uiautomator 常在 Compose 重组未定型时返回残缺树（节点数 13/40/69 一路长），
# 单次 dump 只有约三分之一是全树，所以「找页签」必须等树长全，不能拿第一棵树就判定找不到。
dump_with() {
  local labels="$1" deadline=$((SECONDS + ${2:-10})) label
  while [ "$SECONDS" -lt "$deadline" ]; do
    dump
    if tree_has "$labels"; then return 0; fi
    sleep 0.35
  done
  return 1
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
# uiautomator 偶尔返回残缺/合并的树：命中节点的 bounds 会退化成整屏容器，
# 点它的中心就会打在地图正中（曾经因此录进一张「此处」探询卡）。这类节点不是控件，丢掉。
sw = max((n[4] for n in nodes), default=0)
sh = max((n[5] for n in nodes), default=0)
for idx in (0, 1):  # 先文本，再 content-desc
    for n in nodes:
        if n[idx] != want:
            continue
        w, h = n[4] - n[2], n[5] - n[3]
        if sw and sh and w >= sw * 0.6 and h >= sh * 0.6:
            continue
        print((n[2] + n[4]) // 2, (n[3] + n[5]) // 2)
        sys.exit(0)
PY
}

# $1 可写多个候选文案，用 | 分隔；命中第一个就点，找不到返回 1。
# 在最近一次 dump 的树里找 $1（| 分隔）的第一个可点节点，打印 "x y"。
find_center() {
  local labels="$1" label c
  local IFS='|'
  for label in $labels; do
    c="$(center_of "$label")"
    [ -n "$c" ] && break
  done
  unset IFS
  printf '%s' "$c"
}

tap_text() {
  local labels="$1" c c2 i
  # 等树长全再判定「找不到」：残缺树里页签是缺的，直接判会偶发把整套基线录崩。
  dump_with "$labels" 10
  c="$(find_center "$labels")"
  [ -z "$c" ] && return 1
  # 列表还在平滑滚动时，坐标每一拍都在变；等连续两次一致再点，否则会点在隔壁一行。
  for i in 1 2 3 4 5 6; do
    sleep 0.3
    dump
    c2="$(find_center "$labels")"
    [ -z "$c2" ] && break
    [ "$c2" = "$c" ] && break
    c="$c2"
  done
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
  local labels="$1" limit="${2:-30}"
  local deadline=$((SECONDS + limit))
  while [ "$SECONDS" -lt "$deadline" ]; do
    dump
    if tree_has "$labels"; then return 0; fi
    sleep 0.5
  done
  return 1
}

start_app() {
  local try
  for try in 1 2; do
    # pm clear 与紧随其后的 am start 抢时序时，启动会被吞掉、前台停在桌面；
    # 清完等一拍再起，起完 40 秒还没主界面就整轮重来一次（--fresh 只在第一轮清数据）。
    if [ "$FRESH" -eq 1 ] && [ "$try" -eq 1 ]; then
      adb_s shell pm clear "$APP_ID" >/dev/null 2>&1
      sleep 2
    fi
    adb_s shell am force-stop "$APP_ID" >/dev/null 2>&1
    adb_s shell am start -n "$ACTIVITY" >/dev/null 2>&1
    # 首启引导：中英文都要点，否则 --fresh + en-US 设备会一直停在引导页。
    if wait_for_text "从这里开始|Start here" 25; then
      tap_text "从这里开始|Start here"
    fi
    if wait_for_text "舆图|Atlas|探索|Explore" 40; then
      wait_stable
      return 0
    fi
    sleep 1
  done
  echo "FAIL  应用主界面未出现"
  return 1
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
    dump_with "$labels" 3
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

# 先点页签再截图。第三参数是该页的「落地标志」文案：点完必须先看到它，再截图。
# 没有它的时候，一次点歪（或点空）会安静地录下另一个页面——基线被换成错的画面，
# 而 verify 只会报「差异很大」，看不出门禁自己坏了。
capture_one() {
  local name="$1" labels="$2" marker="$3"
  if ! tap_text "$labels"; then
    echo "FAIL  找不到页签「${labels}」（${name}）"
    return 1
  fi
  if [ -n "$marker" ] && ! wait_for_text "$marker" 8; then
    # 再点一次：偶尔第一次点在动画中间被吞掉。
    tap_text "$labels" >/dev/null 2>&1
    if ! wait_for_text "$marker" 8; then
      echo "FAIL  点了「${labels}」但没看到「${marker}」（${name}）"
      return 1
    fi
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
  capture_one map "舆图|Atlas" "同期世界"                 || rc=1
  capture_one persons "探索|Explore" "兴衰脉络"           || rc=1
  capture_one quiz "寻址|Locate" "今日一题"               || rc=1
  capture_one settings "典藏|Archive" "扩展包管理"        || rc=1
  # 手机上「曲目」入口在典藏页下半部，先滚动到可见再点；平板侧轨本来就有 Guqin 入口。
  # 注意舆图右轨那个「古琴」不是本页入口，它只开关全局伴读微播条（guqinBarVisible）。
  if scroll_to_text "曲目|Guqin" 6 && capture_one audio "曲目|Guqin" "流水知音"; then
    :
  else
    echo "FAIL  找不到古琴入口（audio）"
    rc=1
  fi
  adb_s shell input keyevent 4 >/dev/null 2>&1  # 返回上一页，后面回舆图录音
  wait_stable
  # 回到舆图再录两个「非默认态」：只录默认首屏时，左列表/净图的回归永远是绿的。
  tap_text "舆图|Atlas" >/dev/null 2>&1
  if ! wait_for_text "同期世界" 8; then
    tap_text "舆图|Atlas" >/dev/null 2>&1
    wait_for_text "同期世界" 8 || { echo "FAIL  回不到舆图（map-list/map-bare 未录）"; rc=1; }
  fi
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
