#!/usr/bin/env bash
# 装配数据：整包与拆片不进 git，这里负责拿到它们并校验。
#
#   bash scripts/fetch-atlas.sh --from /path/to/old-bundle   # 本地目录或 zip
#   ATLAS_URL=https://.../atlas-data-v1.zip bash scripts/fetch-atlas.sh
#
# 校验锚点是 data/atlas.manifest.json 里的整包 sha256：目录、zip、下载三种来源一视同仁。
set -euo pipefail
cd "$(dirname "$0")/.."

FROM=""; URL="${ATLAS_URL:-}"
while [ $# -gt 0 ]; do
  case "$1" in
    --from) FROM="$2"; shift 2 ;;
    --url) URL="$2"; shift 2 ;;
    *) echo "unknown arg: $1" >&2; exit 2 ;;
  esac
done

TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
BUNDLE="$TMP/bundle"

if [ -n "$FROM" ]; then
  if [ -d "$FROM" ]; then
    cp -R "$FROM" "$BUNDLE"
  elif [ -f "$FROM" ]; then
    mkdir -p "$BUNDLE" && unzip -q "$FROM" -d "$BUNDLE"
  else
    echo "✗ 没验到：来源不存在 $FROM" >&2; exit 2
  fi
elif [ -n "$URL" ]; then
  echo "下载 $URL"
  curl -fL --retry 2 -o "$TMP/atlas.zip" "$URL"
  mkdir -p "$BUNDLE" && unzip -q "$TMP/atlas.zip" -d "$BUNDLE"
else
  echo "✗ 需要 --from 或 ATLAS_URL（数据不进 git，见 AGENTS.md）" >&2; exit 2
fi

# 有些 zip 会多包一层 atlas/ 目录
[ -f "$BUNDLE/atlas.json.gz" ] || { [ -d "$BUNDLE/atlas" ] && BUNDLE="$BUNDLE/atlas"; }

EXPECT_SHA=$(python3 -c 'import json;print(json.load(open("data/atlas.manifest.json"))["atlasSha256"])')
sha256_of() {
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "$1" | awk '{print $1}'
  elif command -v shasum >/dev/null 2>&1; then
    shasum -a 256 "$1" | awk '{print $1}'
  else
    python3 -c 'import hashlib,sys;print(hashlib.sha256(open(sys.argv[1],"rb").read()).hexdigest())' "$1"
  fi
}
ACTUAL_SHA=$(sha256_of "$BUNDLE/atlas.json.gz")
if [ "$EXPECT_SHA" != "$ACTUAL_SHA" ]; then
  echo "✗ 整包 sha256 不匹配" >&2
  echo "  期望 $EXPECT_SHA" >&2
  echo "  实际 $ACTUAL_SHA" >&2
  exit 1
fi

DEST="composeApp/src/commonMain/composeResources/files/atlas"
mkdir -p "$DEST"
# 只清理 Release 数据包覆盖的子目录与文件，保留 git 追踪的 packs/、terrain/、strings_*.json 等资产。
rm -rf "$DEST/snapshots" "$DEST/layers" "$DEST/audio" \
  "$DEST/atlas.json.gz" "$DEST/lore.json.gz" "$DEST/manifest.json" "$DEST/manifest_split.json"
cp -R "$BUNDLE/." "$DEST/"
# 古琴音频随数据包发布（audio/*.m4a），随 APK 内置、离线可播；删掉旧包里残留的 mp3。
rm -f "$DEST"/audio/*.mp3 2>/dev/null || true
mkdir -p data/baseline && cp "$BUNDLE/atlas.json.gz" data/baseline/atlas.json.gz

SNAPS=$(find "$DEST/snapshots" -name 's_*.json.gz' | wc -l | tr -d ' ')
LAYERS=$(find "$DEST/layers" -name '*.json.gz' | wc -l | tr -d ' ')
AUDIO=$(find "$DEST/audio" -name '*.m4a' 2>/dev/null | wc -l | tr -d ' ')
[ -f "$DEST/lore.json.gz" ] || { echo "✗ 缺 lore.json.gz" >&2; exit 1; }
[ "$SNAPS" -ge 200 ] || { echo "✗ 快照分片只有 $SNAPS 片（<200）" >&2; exit 1; }
[ "$LAYERS" -ge 7 ] || { echo "✗ 图层只有 $LAYERS 片（<7）" >&2; exit 1; }
[ "$AUDIO" -ge 5 ] || { echo "✗ 古琴音频只有 $AUDIO 首（<5）：数据包应含 audio/*.m4a" >&2; exit 1; }

if [ -f "tools/build-data/verify_split.py" ]; then
  python3 tools/build-data/verify_split.py
fi

echo "✓ 数据装配完成：$SNAPS 快照 / $LAYERS 图层 / $AUDIO 首音频 / 整包 sha256 $ACTUAL_SHA"
