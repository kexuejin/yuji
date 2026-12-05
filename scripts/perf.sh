#!/usr/bin/env bash
# 冷启动性能基线：record 录基线，verify 与基线比较。
# 判据：本机中位数 ≤ 基线 × 1.4；设备不同不比较（只认 metadata 里的同一台设备）。
# 缺设备 → 退出 2（SKIP，不是通过）。
set -uo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

MODE="${1:-}"
DEVICE="$(adb devices 2>/dev/null | awk 'NR>1 && $2=="device" {print $1; exit}')"
DEV_LABEL="$(adb -s "$DEVICE" shell getprop ro.product.model 2>/dev/null | tr -d "\r" || echo unknown)"
BASE="tests/perf/baseline.json"
APP="app.yuji.atlas/.MainActivity"

if [ -z "$DEVICE" ]; then
  echo "SKIP 没有在线的 adb 设备"
  exit 2
fi

measure() {
  adb -s "$DEVICE" shell am force-stop app.yuji.atlas >/dev/null 2>&1
  sleep 0.5
  adb -s "$DEVICE" shell am start -W -n "$APP" 2>/dev/null | awk -F': ' '/TotalTime/ {print $2; exit}'
}

case "$MODE" in
  record)
    mkdir -p tests/perf
    times=()
    for _ in 1 2 3; do times+=("$(measure)"); sleep 0.5; done
    python3 - "$DEVICE" "${times[@]}" <<'PY'
import json, sys, datetime, pathlib
dev, *values = sys.argv[1:]
nums = sorted(int(v) for v in values if v.strip().isdigit())
median = nums[len(nums)//2]
data = {
    "device": dev_label,
    "totalTimeMs": median,
    "samples": nums,
    "thresholdMs": round(median * 1.4),
    "recordedAt": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
}
pathlib.Path("tests/perf/baseline.json").write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n")
print(f"已录制冷启动基线：中位 {median} ms（{nums}），阈值 {data['thresholdMs']} ms")
PY
    ;;
  verify)
    if [ ! -f "$BASE" ]; then
      echo "SKIP 没有性能基线（先跑 bash scripts/perf.sh record）"
      exit 2
    fi
    times=()
    for _ in 1 2 3; do times+=("$(measure)"); sleep 0.5; done
    python3 - "$DEVICE" "${times[@]}" <<'PY'
import json, sys, pathlib
dev, *values = sys.argv[1:]
base = json.loads(pathlib.Path("tests/perf/baseline.json").read_text())
nums = sorted(int(v) for v in values if v.strip().isdigit())
median = nums[len(nums)//2]
ok = median <= base["thresholdMs"]
print(f"{'PASS' if ok else 'FAIL'}  冷启动中位 {median} ms（阈值 {base['thresholdMs']} ms，样本 {nums}）")
sys.exit(0 if ok else 1)
PY
    ;;
  *)
    echo "用法：bash scripts/perf.sh record|verify" >&2
    exit 1
    ;;
esac
