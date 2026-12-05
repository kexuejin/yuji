#!/usr/bin/env python3
"""
往返完整性门禁：验证 atlas.json.gz 解压后与源 GeoJSON 逐坐标一致。
（替代原计划的 VLQ 门禁——见 docs/notes/deviations.md D1）

用法: python3 verify_bundle.py --raw data/raw --gz <atlas.json.gz 路径>
"""
from __future__ import annotations
import argparse, gzip, json, sys
from pathlib import Path


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--raw", required=True)
    ap.add_argument("--gz", required=True)
    args = ap.parse_args()
    raw, gz = Path(args.raw), Path(args.gz)

    try:
        data = json.loads(gzip.decompress(gz.read_bytes()).decode("utf-8"))
    except Exception as e:
        print("GATE FAILED: cannot decompress/parse:", e, file=sys.stderr)
        return 1

    bundle_snaps = {s["name"]: s for s in data.get("snapshots", [])}
    errors = []
    checked_points = 0

    # 空目录/缺源 = 没验到（exit 2），不能因为 0 次迭代、0 坐标就报 GATE PASS。
    src_dir = raw / "geojson" / "snapshots"
    src_files = sorted(src_dir.glob("*.geojson")) if src_dir.is_dir() else []
    if not gz.is_file():
        print("GATE NOT RUN: gz 文件不存在:", gz, file=sys.stderr)
        return 2
    if not src_files:
        print("GATE NOT RUN: 源 GeoJSON 目录为空/不存在:", src_dir, file=sys.stderr)
        return 2
    if len(src_files) < 200:
        print(f"GATE NOT RUN: 源快照仅 {len(src_files)} 个（<200），数据不完整", file=sys.stderr)
        return 2

    verified_names = set()
    for p in src_files:
        src = json.loads(p.read_text(encoding="utf-8"))
        name = src.get("name", p.stem)
        verified_names.add(name)
        if name not in bundle_snaps:
            errors.append(f"missing snapshot in bundle: {name}")
            continue
        bs = bundle_snaps[name]
        if bs.get("from") != src.get("from") or bs.get("to") != src.get("to"):
            errors.append(f"year mismatch: {name}")
        # 逐要素逐坐标比对
        sf = src.get("features", [])
        bf = bs.get("features", [])
        if len(sf) != len(bf):
            errors.append(f"feature count mismatch {name}: {len(sf)} vs {len(bf)}")
            continue
        for i, (a, b) in enumerate(zip(sf, bf)):
            if a.get("geometry") != b.get("geometry"):
                errors.append(f"geometry mismatch {name}#{i}")
            if a.get("properties", {}).get("title") != b.get("properties", {}).get("title"):
                errors.append(f"title mismatch {name}#{i}")
            coords = a.get("geometry", {}).get("coordinates")
            if coords:
                checked_points += _count_points(coords)

    # 双向完整性：bundle 里有、但源里没有的快照也要报错（只查单向会漏多塞的数据）
    extra = set(bundle_snaps) - verified_names
    if extra:
        errors.append(f"extra snapshots in bundle not in source: {sorted(extra)[:10]}")

    # 坐标总量下限：真实数据 3,697,563 点，低于 100 万说明比对退化成空转
    MIN_POINTS = 1_000_000
    if checked_points < MIN_POINTS:
        errors.append(f"verified only {checked_points} points (<{MIN_POINTS}); comparison likely no-op")

    if errors:
        print("GATE FAILED:", file=sys.stderr)
        for e in errors[:20]:
            print("  -", e, file=sys.stderr)
        return 1
    print(f"GATE PASS: {len(bundle_snaps)} snapshots, {checked_points} coordinate points verified byte-equal")
    return 0


def _count_points(c):
    if isinstance(c, (list, tuple)):
        if len(c) >= 2 and all(isinstance(x, (int, float)) for x in c[:2]):
            return 1
        return sum(_count_points(x) for x in c)
    return 0


if __name__ == "__main__":
    sys.exit(main())
