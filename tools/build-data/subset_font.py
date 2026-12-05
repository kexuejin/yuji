#!/usr/bin/env python3
"""
字体子集化：把开源字体（霞鹜文楷 LXGW WenKai, OFL-1.1）按 App 实际用到的汉字裁剪，
生成小体积 ttf 供 Compose Multiplatform 双端内置。

用法：
  python3 tools/build-data/subset_font.py --font /path/to/LXGWWenKai-Regular.ttf

输入字体来源（OFL-1.1 授权，可商用/可再分发子集）：
  https://github.com/lxgw/LxgwWenKai/releases/download/v1.520/LXGWWenKai-Regular.ttf

字符来源（保证覆盖 App 所有可见文本）：
  1) composeResources/files/atlas/*.json.gz 里的汉字
  2) commonMain/kotlin 源码里硬编码的中文文案
  3) 额外内置常用标点/数字/拉丁（UI 里的时间、年份、深链等）

输出：
  composeApp/src/commonMain/composeResources/font/lxgw_subset.ttf

要求 fonttools（pip install fonttools brotli）。可重复运行：字符集变化会重新生成。
"""
import argparse
import gzip
import json
import os
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
UI_KOTLIN_DIR = ROOT / "composeApp/src/commonMain/kotlin"
ATLAS_DIR = ROOT / "composeApp/src/commonMain/composeResources/files/atlas"
OUT = ROOT / "composeApp/src/commonMain/composeResources/font/lxgw_subset.ttf"

# 常用 ASCII / 标点 / 全角标点，保证 UI 里的数字、年份、深链、破折号都能显示
EXTRA = (
    "".join(chr(c) for c in range(0x20, 0x7F))
    + "·—…「」『』（），。！？：；、～￥￥°′″《》【】◈◎♪🔗📄▲▼•"
    + "①②③④⑤⑥⑦⑧⑨⑩"
)


def collect_chars() -> set[str]:
    chars: set[str] = set(EXTRA)
    for p in ATLAS_DIR.rglob("*.gz"):
        try:
            text = gzip.open(p, "rt", encoding="utf-8").read()
        except (OSError, UnicodeDecodeError):
            continue
        chars.update(c for c in text if "\u4e00" <= c <= "\u9fff")
    for p in UI_KOTLIN_DIR.rglob("*.kt"):
        text = p.read_text(encoding="utf-8", errors="replace")
        chars.update(c for c in text if "\u4e00" <= c <= "\u9fff")
    return chars


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--font", required=True, help="源字体 ttf 路径")
    args = ap.parse_args()
    src = Path(args.font)
    if not src.is_file():
        print(f"ERROR: 字体不存在: {src}", file=sys.stderr)
        return 2
    try:
        from fontTools import subset
        from fontTools.ttLib import TTFont
    except ImportError:
        print("ERROR: 需要 fonttools (pip install fonttools brotli)", file=sys.stderr)
        return 2

    chars = collect_chars()
    print(f"字符集大小: {len(chars)}")

    font = TTFont(src)
    cmap = font.getBestCmap()
    missing = sorted(c for c in chars if ord(c) in range(0x3400, 0x9FFF) and ord(c) not in cmap)
    if missing:
        print(f"WARN: 源字体缺 {len(missing)} 字: {''.join(missing[:40])}", file=sys.stderr)

    opts = subset.Options()
    opts.flavor = None  # 保持 ttf
    opts.notdef_outline = True
    opts.layout_features = ["*"]  # 保留 GPOS/GSUB 排版特性
    sub = subset.Subsetter(options=opts)
    sub.populate(text="".join(sorted(chars)))
    sub.subset(font)

    OUT.parent.mkdir(parents=True, exist_ok=True)
    font.save(OUT)
    size = OUT.stat().st_size
    print(f"子集字体已生成: {OUT.relative_to(ROOT)} ({size:,} bytes / {size/1024/1024:.2f} MB)")
    if size > 8 * 1024 * 1024:
        print("WARN: 子集 >8MB，检查字符集是否异常", file=sys.stderr)
    # 反向自测：子集必须含「江山时序苏轼黄州」
    check = TTFont(OUT).getBestCmap()
    for ch in "江山时序苏轼黄州":
        if ord(ch) not in check:
            print(f"FATAL: 子集缺关键汉字「{ch}」", file=sys.stderr)
            return 1
    print("REVERSE SELF-TEST PASS: 关键汉字齐全")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
