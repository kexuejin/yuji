#!/usr/bin/env bash
# 一键验收：每条门禁要么 PASS、要么 FAIL、要么 SKIP（并说明缺什么）。
# 用法：
#   bash scripts/accept.sh            # 本机全套
#   bash scripts/accept.sh --clone    # 额外验证干净 clone 可构建
set -uo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

PASS=0
FAIL=0
SKIP=0
WITH_CLONE=0
[ "${1:-}" = "--clone" ] && WITH_CLONE=1

run_gate() {
  local name="$1"
  shift
  local tmp
  tmp="$(mktemp)"
  if "$@" >"$tmp" 2>&1; then
    printf 'PASS  %s\n' "$name"
    PASS=$((PASS + 1))
  else
    printf 'FAIL  %s\n' "$name"
    tail -20 "$tmp" | sed 's/^/      /'
    FAIL=$((FAIL + 1))
  fi
  rm -f "$tmp"
}

# 与 run_gate 相同，但把退出码 2 当作 SKIP（脚本用 2 表示「没验到」，不是失败）。
run_gate_optional() {
  local name="$1"
  shift
  local tmp rc
  tmp="$(mktemp)"
  "$@" >"$tmp" 2>&1
  rc=$?
  if [ "$rc" -eq 0 ]; then
    printf 'PASS  %s\n' "$name"
    PASS=$((PASS + 1))
  elif [ "$rc" -eq 2 ]; then
    printf 'SKIP  %s（%s）\n' "$name" "$(tail -1 "$tmp")"
    SKIP=$((SKIP + 1))
  else
    printf 'FAIL  %s\n' "$name"
    tail -20 "$tmp" | sed 's/^/      /'
    FAIL=$((FAIL + 1))
  fi
  rm -f "$tmp"
}

skip_gate() {
  printf 'SKIP  %s（%s）\n' "$1" "$2"
  SKIP=$((SKIP + 1))
}

ATLAS="composeApp/src/commonMain/composeResources/files/atlas"

echo "== 禹迹验收 =="
echo

run_gate "jvm 单测" ./gradlew :composeApp:jvmTest --console=plain
run_gate "Android debug 构建" ./gradlew :androidApp:assembleDebug --console=plain
run_gate "ingest 单测" python3 -m unittest discover -s tools/ingest/tests -t tools -q
run_gate "发布包自测" python3 tools/release-data.py self-test
run_gate "AI 评测集" bash -c 'python3 tools/ai-evals/gen_cases.py --check && python3 tools/ai-evals/run_evals.py' 

if [ -f "data/baseline/atlas.json.gz" ] && [ -f "$ATLAS/atlas.json.gz" ]; then
  run_gate "数据分片一致性" python3 tools/build-data/verify_split.py
  run_gate "数据门禁自测" python3 tools/build-data/test_gate.py
else
  skip_gate "数据门禁" "缺 data/baseline 或整包（不提交，见 README）"
fi

if [ -f "$ATLAS/atlas.json.gz" ]; then
  run_gate "canonical 等价门" python3 tools/ingest/check_equivalence.py --self-test --shipped
else
  skip_gate "canonical 等价门" "缺整包 atlas.json.gz"
fi

run_gate "无障碍静态检查" python3 tools/gate/a11y_check.py
run_gate "文案抽取器自测" python3 tools/build-data/extract_strings.py --self-test
run_gate "界面文案抽取表" python3 tools/build-data/extract_strings.py --check
run_gate "英文覆盖门禁" python3 tools/build-data/build_english_strings.py --check
run_gate "内容包校验" bash -c 'python3 tools/build-data/verify_packs.py --self-test && python3 tools/build-data/verify_packs.py && python3 tools/build-data/build_xihan_pack.py --check && python3 tools/build-data/build_tang_shi_pack.py --check && python3 tools/build-data/build_tang_dao_pack.py --check'
run_gate "内容包打包器自测" python3 tools/build-data/build_packs.py --self-test
run_gate "包协议闭环自测" python3 tools/build-data/test_pack_pipeline.py

if adb devices 2>/dev/null | awk 'NR>1 && $2=="device"' | grep -q .; then
  run_gate "golden 截图回归" bash scripts/golden.sh verify
  run_gate "冷启动性能" bash scripts/perf.sh verify
else
  skip_gate "golden 截图回归" "没有在线的 adb 设备"
  skip_gate "冷启动性能" "没有在线的 adb 设备"
fi

# 平板 golden：基线绑定特定设备参数（1600x1000、160dpi），且 --fresh 会清应用数据，
# 所以只在显式指定 TABLET_SERIAL（测试机/模拟器）时才跑，不拿别的设备冒充验证。
if [ -n "${TABLET_SERIAL:-}" ]; then
  run_gate_optional "平板 golden 截图回归" bash scripts/golden.sh verify \
    --device "$TABLET_SERIAL" --baseline tests/golden/baselines-tablet --crop-top 24 --fresh
else
  skip_gate "平板 golden 截图回归" "未设置 TABLET_SERIAL（需指定录基线时的测试设备）"
fi

if [ "$WITH_CLONE" -eq 1 ]; then
  TMP="$(mktemp -d)"
  if git clone --quiet --no-hardlinks . "$TMP/clone" 2>/dev/null; then
    if (cd "$TMP/clone" && ./gradlew :composeApp:jvmTest --console=plain >/dev/null 2>&1); then
      printf 'PASS  %s\n' "干净 clone 构建 + 单测"
      PASS=$((PASS + 1))
    else
      printf 'FAIL  %s\n' "干净 clone 构建 + 单测"
      FAIL=$((FAIL + 1))
    fi
  else
    printf 'FAIL  %s\n' "干净 clone（git clone 失败）"
    FAIL=$((FAIL + 1))
  fi
  rm -rf "$TMP"
fi

echo
echo "结果：PASS=$PASS FAIL=$FAIL SKIP=$SKIP"
[ "$FAIL" -eq 0 ] || exit 1
