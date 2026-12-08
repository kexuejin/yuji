#!/usr/bin/env bash
# 可复制数据管线的第 0 步：拉取上游 GPL 数据的固定 commit（sparse clone，省空间）。
# 用法: bash tools/build-data/fetch_vendor.sh
# review P0-4 修复：COMMIT 真正生效，保证 provenance 记录的 commit = 实际拉取的源码。
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
VENDOR="$ROOT/tools/vendor/jiangshan-map"
COMMIT="0c941e83aa93cc084839550205b334055953e703"

if [ -d "$VENDOR/.git" ]; then
  echo "vendor 已存在: $VENDOR"
else
  mkdir -p "$(dirname "$VENDOR")"
  git clone --filter=blob:none --no-checkout https://github.com/DeanChensj/jiangshan-map.git "$VENDOR"
  cd "$VENDOR"
  # 关键：固定到 provenance 记录的 commit，而不是默认分支 HEAD
  git fetch --depth 1 origin "$COMMIT"
  git checkout --detach "$COMMIT"
  git sparse-checkout set data js scripts assets
  echo "vendor checked out at $(git rev-parse HEAD)"
fi

ACTUAL="$(cd "$VENDOR" && git rev-parse HEAD)"
if [ "$ACTUAL" != "$COMMIT" ]; then
  echo "⚠ vendor commit 不一致: 期望 $COMMIT，实际 $ACTUAL" >&2
  exit 1
fi

echo ""
echo "下一步（逐行可执行，见 tools/build-data/README.md）："
echo "  node tools/vendor/jiangshan-map/scripts/export_geojson.js \"\$ROOT/data/raw/geojson\""
echo "  python3 tools/build-data/sanitize_geojson.py --raw data/raw   # 按几何签名剔除 CHGIS 泄漏（幂等）"
echo "  node tools/build-data/export_lore.js tools/vendor/jiangshan-map data/raw/lore"
echo "  mkdir -p data/raw/audio && cp tools/vendor/jiangshan-map/assets/audio/*.mp3 data/raw/audio/"
echo "  python3 tools/build-data/build_data.py --raw data/raw --out composeApp/src/commonMain/composeResources/files/atlas --vendor-commit $COMMIT"
