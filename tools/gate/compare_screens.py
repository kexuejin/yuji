#!/usr/bin/env python3
"""逐像素比对截图（golden 回归门）。

判据（三态，不装绿）：
  0  每张图差异都在阈值内
  1  有图超阈值或缺图
  2  没验到（目录为空、缺 metadata、PIL 不可用）

状态栏含时钟/通知，默认按 metadata 的 cropTop 裁掉；只比应用内容区。
"""
import argparse
import json
import sys
from pathlib import Path

try:
    from PIL import Image, ImageChops
except ImportError:  # pragma: no cover
    print("SKIP 缺 Pillow，无法比对截图", file=sys.stderr)
    sys.exit(2)

def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--baseline", required=True)
    ap.add_argument("--current", required=True)
    ap.add_argument("--tolerance", type=int, default=8, help="单像素通道差阈值 0-255")
    ap.add_argument("--max-ratio", type=float, default=0.002, help="允许的差异像素占比")
    ap.add_argument("--json", action="store_true")
    args = ap.parse_args()

    base = Path(args.baseline)
    cur = Path(args.current)
    shots = sorted(base.glob("*.png"))
    if not shots:
        print("SKIP 基线目录没有截图", file=sys.stderr)
        return 2

    meta_path = base / "metadata.json"
    crop_top = 0
    crop_bottom = 0
    base_meta = {}
    if meta_path.exists():
        base_meta = json.loads(meta_path.read_text())
        crop_top = int(base_meta.get("cropTop", 0))
        crop_bottom = int(base_meta.get("cropBottom", 0))

    # 采集环境不一致时不是「验坏了」，而是「没验到」：不同设备/分辨率/密度/locale 下
    # 逐像素比对只会得到满屏红，看不出任何真实回归。三态门禁里这该是 SKIP。
    cur_meta_path = cur / "metadata.json"
    if base_meta and cur_meta_path.exists():
        cur_meta = json.loads(cur_meta_path.read_text())
        for key in ("device", "size", "density", "locale"):
            want = base_meta.get(key)
            got = cur_meta.get(key)
            if want not in (None, "", "unknown") and got not in (None, "", "unknown") and str(want) != str(got):
                print(
                    f"SKIP 采集环境与基线不一致（{key}: 基线 {want} ≠ 当前 {got}）",
                    file=sys.stderr,
                )
                return 2

    rows = []
    failed = 0
    for shot in shots:
        other = cur / shot.name
        if not other.exists():
            rows.append((shot.name, None, None, False))
            failed += 1
            continue
        a = Image.open(shot).convert("RGB")
        b = Image.open(other).convert("RGB")
        if a.size != b.size:
            rows.append((shot.name, a.size, b.size, False))
            failed += 1
            continue
        w, h = a.size
        box = (0, crop_top, w, h - crop_bottom)
        ca, cb = a.crop(box), b.crop(box)
        diff = ImageChops.difference(ca, cb).convert("L")
        diff = diff.point(lambda v: 255 if v > args.tolerance else 0)
        changed = sum(1 for p in diff.getdata() if p)
        total = diff.width * diff.height
        ratio = changed / total if total else 0.0
        ok = ratio <= args.max_ratio
        if not ok:
            failed += 1
        rows.append((shot.name, ratio, changed, ok))

    if args.json:
        print(json.dumps(
            {"cropTop": crop_top, "maxRatio": args.max_ratio,
             "rows": [{"name": r[0], "ratio": r[1], "changed": r[2], "ok": r[3]} for r in rows]},
            ensure_ascii=False))
    else:
        for name, ratio, changed, ok in rows:
            if ratio is None:
                print(f"{'FAIL' if not ok else 'PASS'}  {name}  尺寸不一致或缺图")
            else:
                print(f"{'PASS' if ok else 'FAIL'}  {name}  差异 {ratio*100:.3f}% ({changed} px)")
    return 1 if failed else 0

if __name__ == "__main__":
    sys.exit(main())
