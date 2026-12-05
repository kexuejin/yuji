#!/usr/bin/env python3
"""
导出后合规后处理：从 snapshots/*.geojson 里剔除按对象身份泄漏进 region 层的
CHGIS 派生几何（郡/州/府，禁止再分发）。

为什么需要这个脚本：上游 export_geojson.js 默认只隐藏 prefectures[] 层，但同一批
CHGIS 对象还被 regions[] 引用，光看 layer 名挡不住；而 vendor/ 目录是 gitignore 的第三方，
直接改上游脚本的修复不会进版本控制。本脚本用与 build_data.py 相同的几何签名黑名单
（由 gen_chgis_signatures.js 从上游对象身份交集生成），导出后原地清理 data/raw，
让下游所有工具（打包、verify_bundle）都只看到干净数据。

用法: python3 tools/build-data/sanitize_geojson.py --raw data/raw
退出码: 0 完成（含"0 处泄漏"的合规态）/ 2 输入缺失（没验到）
"""
from __future__ import annotations
import argparse, json, sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from build_data import SIGNATURE_FILE, geo_signature, load_leak_signatures  # noqa: E402


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--raw", required=True)
    args = ap.parse_args()
    raw = Path(args.raw).resolve()
    snap_dir = raw / "geojson" / "snapshots"
    if not snap_dir.is_dir():
        print("SANITIZE NOT RUN: 快照目录不存在:", snap_dir, file=sys.stderr)
        return 2

    errors: list[str] = []
    sigs = load_leak_signatures(SIGNATURE_FILE, errors)
    if errors or not sigs:
        print("SANITIZE NOT RUN: 无法加载签名黑名单:", errors, file=sys.stderr)
        return 2

    removed = 0
    files_hit = 0
    for p in sorted(snap_dir.glob("*.geojson")):
        d = json.loads(p.read_text(encoding="utf-8"))
        kept = []
        hit_here = 0
        for ft in d.get("features", []):
            layer = (ft.get("properties", {}).get("layer") or "").lower()
            if layer == "region" and ft.get("geometry") and geo_signature(ft["geometry"]) in sigs:
                removed += 1
                hit_here += 1
            else:
                kept.append(ft)
        if hit_here:
            files_hit += 1
            d["features"] = kept
            p.write_text(json.dumps(d, ensure_ascii=False, separators=(",", ":")) + "\n", encoding="utf-8")

    print(f"SANITIZE PASS: removed {removed} CHGIS leak features across {files_hit} snapshots")
    return 0


if __name__ == "__main__":
    sys.exit(main())
