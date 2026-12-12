#!/usr/bin/env bash
# 本地全量闸：能跑的先跑，缺数据的门禁显式跳过（不假装绿）。
set -euo pipefail
cd "$(dirname "$0")/.."

echo "== python unit tests =="
python3 -m unittest discover -s tools/ingest/tests -q

echo "== a11y gate =="
python3 tools/gate/a11y_check.py --self-test
python3 tools/gate/a11y_check.py

echo "== unit tests =="
./gradlew :atlasCore:jvmTest :composeApp:jvmTest --console=plain

echo "== i18n / pack gates =="
python3 tools/build-data/extract_strings.py --self-test
python3 tools/build-data/extract_strings.py --check
python3 tools/build-data/build_english_strings.py --check
python3 tools/build-data/fill_idioms.py --check
python3 tools/build-data/verify_packs.py --self-test
python3 tools/build-data/verify_packs.py
python3 tools/build-data/build_packs.py --self-test
python3 tools/build-data/build_tang_shi_pack.py --check
python3 tools/build-data/build_tang_dao_pack.py --check
python3 tools/build-data/test_pack_pipeline.py
python3 tools/build-data/fill_event_sources.py --self-test
python3 tools/build-data/fill_event_stories.py --self-test
python3 tools/build-data/fill_event_stories_en.py --self-test
python3 tools/build-data/fill_arc_english.py --self-test
python3 tools/build-data/fill_themes.py --self-test
python3 tools/build-data/fill_idioms.py --self-test
python3 tools/build-data/fill_cities.py --self-test
python3 tools/build-data/fill_polities.py --self-test
python3 tools/build-data/fill_journeys.py --self-test

echo "== terrain tiles gate =="
# 晕渲瓦片是二进制资产，没有别的门禁能发现「清单与包内不一致」；反向自测保证门禁自己会红
python3 tools/build-data/vendor_relief_tiles.py --self-test
python3 tools/build-data/vendor_relief_tiles.py --check

echo "== android build =="
./gradlew :androidApp:assembleDebug --console=plain

if [ -f composeApp/src/commonMain/composeResources/files/atlas/atlas.json.gz ]; then
  echo "== data gates =="
  python3 tools/ingest/check_equivalence.py --self-test
  python3 tools/build-data/verify_bundle.py --raw data/raw \
    --gz composeApp/src/commonMain/composeResources/files/atlas/atlas.json.gz
  python3 tools/build-data/verify_split.py
  python3 tools/build-data/test_gate.py
else
  echo "SKIP 数据门禁：未装配 bundle（先跑 bash scripts/fetch-atlas.sh）"
fi
