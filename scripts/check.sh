#!/usr/bin/env bash
# 本地全量闸：能跑的先跑，缺数据的门禁显式跳过（不假装绿）。
set -euo pipefail
cd "$(dirname "$0")/.."

echo "== python unit tests =="
python3 -m unittest discover -s tools/ingest/tests -q

echo "== unit tests =="
./gradlew :composeApp:jvmTest --console=plain

echo "== android build =="
./gradlew :androidApp:assembleDebug --console=plain

if [ -f composeApp/src/commonMain/composeResources/files/atlas/atlas.json.gz ]; then
  echo "== data gates =="
  python3 tools/ingest/check_equivalence.py --self-test
  python3 tools/build-data/verify_bundle.py
  python3 tools/build-data/verify_split.py
  python3 tools/build-data/test_gate.py
else
  echo "SKIP 数据门禁：未装配 bundle（先跑 bash scripts/fetch-atlas.sh）"
fi
