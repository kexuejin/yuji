#!/usr/bin/env bash
# 古琴五曲转码：上游 mp3 → 48k 单声道 AAC（m4a），供数据包与 APK 内置。
#
# 为什么转码而不是直接内置 mp3：
#   1. 单声道 48k 把 5 首从 19.9MB 压到约 10.2MB，APK 只多 ≈10MB；
#   2. m4a/AAC 在 Android Media3 与 iOS AVPlayer 上都原生支持，Ogg/Opus 在 iOS 不可靠。
#
# 用法：
#   bash tools/build-data/transcode-audio.sh          # 读 data/raw/audio/*.mp3，产出同名 .m4a
#   bash tools/build-data/transcode-audio.sh --check  # 只校验已有 m4a（不依赖 ffmpeg）
#
# 产物由 build_data.py 拷进 bundle 的 audio/；bundle 里的音频不进 git（AGENTS.md 第 4 条）。
set -euo pipefail
cd "$(dirname "$0")/../.."

SRC="data/raw/audio"
CHECK=0
while [ $# -gt 0 ]; do
  case "$1" in
    --check) CHECK=1; shift ;;
    --src) SRC="$2"; shift 2 ;;
    *) echo "unknown arg: $1" >&2; exit 2 ;;
  esac
done

if [ ! -d "$SRC" ]; then
  echo "✗ 没验到：音频源目录不存在 $SRC（先跑 tools/build-data/fetch_vendor.sh 或手动放 mp3）" >&2
  exit 2
fi

if [ "$CHECK" -eq 0 ]; then
  command -v ffmpeg >/dev/null || { echo "✗ 没验到：缺 ffmpeg（brew install ffmpeg）" >&2; exit 2; }
  shopt -s nullglob
  mp3s=("$SRC"/*.mp3)
  [ "${#mp3s[@]}" -gt 0 ] || { echo "✗ 没验到：$SRC 下没有 *.mp3" >&2; exit 2; }
  for mp3 in "${mp3s[@]}"; do
    out="${mp3%.mp3}.m4a"
    # -b:a 48k 单声道实测 49.8kbps；+faststart 让播放器不必等整个文件才开播。
    ffmpeg -hide_banner -loglevel error -y -i "$mp3" -vn \
      -c:a aac -b:a 48k -ac 1 -ar 48000 -movflags +faststart "$out"
    echo "转码 $(basename "$mp3") → $(basename "$out")"
  done
fi

python3 - "$SRC" <<'PY'
import pathlib, sys
src = pathlib.Path(sys.argv[1])
files = sorted(src.glob("*.m4a"))
if not files:
    sys.exit(f"✗ 没验到：{src} 下没有 m4a")
bad = []
total = 0
for p in files:
    data = p.read_bytes()
    total += len(data)
    if len(data) <= 100_000 or data[4:8] != b"ftyp":
        bad.append(f"{p.name}（{len(data)} 字节，头部 {data[4:8]!r}）")
    else:
        print(f"  ✓ {p.name}  {len(data):,} B")
if bad:
    sys.exit("✗ 音频校验失败：" + "；".join(bad))
print(f"✓ 音频就绪：{len(files)} 首 / {total:,} B")
PY
