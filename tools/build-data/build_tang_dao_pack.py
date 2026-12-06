#!/usr/bin/env python3
"""构建 3 号示范内容/几何包：tang-dao（唐·详：贞观十道与开元十五道自绘政区几何包）。

完全原创自绘唐代贞观十道（627–732，10 道）与开元十五道（733–755，15 道：增分京畿、
都畿、山南东/西、江南东/西、黔中）示意区域面，仅保留 1 位小数简化顶点，绝不使用任何
CHGIS 或 DataV 几何数据。

产出位置：composeApp/src/commonMain/composeResources/files/atlas/packs/
- index.json（增量合并，保留已有扩展包）
- tang-dao/manifest.json
- tang-dao/geometry.json.gz

许可：own 源 · GPL-3.0。
"""
from __future__ import annotations

import argparse
import gzip
import hashlib
import json
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
PACKS_ROOT = ROOT / "composeApp/src/commonMain/composeResources/files/atlas/packs"
PACK_ID = "tang-dao"


def _feature(name: str, anchor: list[float], ring: list[list[float]]) -> dict:
    closed = list(ring)
    if closed[0] != closed[-1]:
        closed.append(closed[0])
    return {
        "type": "Feature",
        "properties": {
            "name": name,
            "title": name,
            "category": "道",
            "layer": "region",
            "anchor": anchor,
            "kind": "own",
        },
        "geometry": {
            "type": "Polygon",
            "coordinates": [closed],
        },
    }


ZHENGUAN_TEN_CIRCUITS = [
    _feature(
        "关内道",
        [108.9, 35.8],
        [
            [105.2, 34.4], [105.8, 37.6], [107.2, 40.2], [110.8, 40.6],
            [111.2, 37.2], [110.3, 34.5], [108.9, 33.8], [106.4, 33.9],
        ],
    ),
    _feature(
        "河南道",
        [115.4, 34.8],
        [
            [110.4, 34.6], [112.5, 35.2], [115.6, 36.2], [119.5, 37.6],
            [122.4, 37.4], [120.2, 34.8], [118.2, 33.2], [114.8, 32.8],
            [111.4, 33.4],
        ],
    ),
    _feature(
        "河东道",
        [112.4, 37.8],
        [
            [110.3, 34.8], [111.2, 37.3], [111.5, 40.3], [114.2, 40.2],
            [114.0, 36.8], [113.1, 35.1], [111.2, 34.6],
        ],
    ),
    _feature(
        "河北道",
        [115.8, 39.2],
        [
            [113.8, 35.8], [114.2, 40.2], [116.5, 41.2], [120.6, 40.8],
            [121.2, 39.2], [118.2, 38.6], [116.8, 36.6], [115.0, 35.7],
        ],
    ),
    _feature(
        "山南道",
        [111.0, 31.8],
        [
            [106.2, 33.8], [109.2, 33.8], [111.8, 33.3], [114.6, 32.5],
            [114.5, 29.8], [111.6, 29.5], [108.4, 30.2], [106.0, 31.6],
        ],
    ),
    _feature(
        "陇右道",
        [100.8, 37.2],
        [
            [94.2, 40.4], [98.8, 41.2], [103.8, 39.6], [105.6, 37.4],
            [105.2, 34.4], [102.4, 33.6], [98.2, 34.8], [94.6, 37.4],
        ],
    ),
    _feature(
        "淮南道",
        [117.6, 32.0],
        [
            [114.7, 32.7], [118.2, 33.2], [120.8, 32.8], [121.2, 31.6],
            [118.6, 31.1], [115.9, 30.2], [114.6, 30.6],
        ],
    ),
    _feature(
        "江南道",
        [116.2, 27.6],
        [
            [109.2, 29.4], [112.8, 29.8], [116.2, 30.1], [119.5, 31.2],
            [121.8, 30.8], [121.2, 27.6], [119.2, 25.0], [114.6, 25.2],
            [110.2, 25.8], [108.4, 27.2],
        ],
    ),
    _feature(
        "剑南道",
        [103.8, 30.2],
        [
            [101.2, 33.2], [105.2, 33.6], [106.6, 31.5], [107.8, 29.6],
            [105.4, 26.8], [101.8, 26.4], [100.2, 29.2], [100.4, 31.8],
        ],
    ),
    _feature(
        "岭南道",
        [111.6, 22.8],
        [
            [106.4, 25.2], [110.8, 25.6], [115.4, 25.0], [117.2, 23.6],
            [114.6, 21.8], [110.4, 20.2], [108.8, 18.8], [106.2, 21.6],
        ],
    ),
]

KAIYUAN_FIFTEEN_CIRCUITS = [
    _feature(
        "京畿道",
        [108.9, 34.4],
        [
            [107.2, 34.9], [108.6, 35.4], [110.2, 35.1], [110.3, 34.3],
            [109.1, 33.8], [107.4, 34.0],
        ],
    ),
    _feature(
        "都畿道",
        [112.4, 34.6],
        [
            [110.4, 34.6], [111.8, 35.2], [113.8, 35.0], [113.6, 33.8],
            [111.4, 33.6], [110.5, 34.0],
        ],
    ),
    _feature(
        "关内道",
        [108.4, 37.6],
        [
            [105.2, 35.0], [105.8, 37.8], [107.2, 40.2], [110.8, 40.6],
            [111.2, 37.2], [110.2, 35.2], [107.2, 34.9], [106.0, 34.6],
        ],
    ),
    _feature(
        "河南道",
        [116.4, 34.8],
        [
            [113.8, 35.0], [115.8, 36.2], [119.5, 37.6], [122.4, 37.4],
            [120.2, 34.8], [118.2, 33.2], [114.8, 32.8], [113.6, 33.8],
        ],
    ),
    _feature(
        "河东道",
        [112.4, 37.8],
        [
            [110.3, 34.8], [111.2, 37.3], [111.5, 40.3], [114.2, 40.2],
            [114.0, 36.8], [113.1, 35.1], [111.2, 34.6],
        ],
    ),
    _feature(
        "河北道",
        [115.8, 39.2],
        [
            [113.8, 35.8], [114.2, 40.2], [116.5, 41.2], [120.6, 40.8],
            [121.2, 39.2], [118.2, 38.6], [116.8, 36.6], [115.0, 35.7],
        ],
    ),
    _feature(
        "山南东道",
        [112.2, 31.6],
        [
            [110.0, 33.6], [112.4, 33.4], [114.6, 32.5], [114.5, 29.8],
            [111.6, 29.6], [110.0, 30.8],
        ],
    ),
    _feature(
        "山南西道",
        [107.8, 32.2],
        [
            [106.2, 33.8], [108.8, 33.8], [110.0, 33.6], [110.0, 30.8],
            [108.2, 30.4], [106.0, 31.6],
        ],
    ),
    _feature(
        "陇右道",
        [100.8, 37.2],
        [
            [94.2, 40.4], [98.8, 41.2], [103.8, 39.6], [105.6, 37.4],
            [105.2, 34.4], [102.4, 33.6], [98.2, 34.8], [94.6, 37.4],
        ],
    ),
    _feature(
        "淮南道",
        [117.6, 32.0],
        [
            [114.7, 32.7], [118.2, 33.2], [120.8, 32.8], [121.2, 31.6],
            [118.6, 31.1], [115.9, 30.2], [114.6, 30.6],
        ],
    ),
    _feature(
        "江南东道",
        [119.8, 28.4],
        [
            [117.2, 30.2], [119.5, 31.2], [121.8, 30.8], [121.2, 27.6],
            [119.4, 25.2], [117.2, 25.4], [116.8, 28.2],
        ],
    ),
    _feature(
        "江南西道",
        [114.2, 27.6],
        [
            [111.4, 29.4], [114.2, 29.8], [117.2, 30.2], [116.8, 28.2],
            [117.2, 25.4], [114.2, 25.2], [111.2, 25.8],
        ],
    ),
    _feature(
        "黔中道",
        [108.6, 27.4],
        [
            [106.8, 29.2], [109.4, 29.6], [111.4, 29.4], [111.2, 25.8],
            [108.4, 25.6], [106.6, 26.8],
        ],
    ),
    _feature(
        "剑南道",
        [103.8, 30.2],
        [
            [101.2, 33.2], [105.2, 33.6], [106.6, 31.5], [107.8, 29.6],
            [105.4, 26.8], [101.8, 26.4], [100.2, 29.2], [100.4, 31.8],
        ],
    ),
    _feature(
        "岭南道",
        [111.6, 22.8],
        [
            [106.4, 25.2], [110.8, 25.6], [115.4, 25.0], [117.2, 23.6],
            [114.6, 21.8], [110.4, 20.2], [108.8, 18.8], [106.2, 21.6],
        ],
    ),
]

SLICES = [
    {
        "yearFrom": 627,
        "yearTo": 732,
        "features": ZHENGUAN_TEN_CIRCUITS,
    },
    {
        "yearFrom": 733,
        "yearTo": 755,
        "features": KAIYUAN_FIFTEEN_CIRCUITS,
    },
]


def _gz_pair(data: object) -> tuple[bytes, int]:
    raw = json.dumps(data, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    return gzip.compress(raw, mtime=0), len(raw)


def _gz_bytes(data: object) -> bytes:
    return _gz_pair(data)[0]


def generate(packs_root: Path) -> dict[str, bytes]:
    pack_dir = packs_root / PACK_ID
    pack_dir.mkdir(parents=True, exist_ok=True)
    outputs: dict[str, bytes] = {}

    blob, raw_len = _gz_pair(SLICES)
    (pack_dir / "geometry.json.gz").write_bytes(blob)
    outputs[f"{PACK_ID}/geometry.json.gz"] = blob

    manifest = {
        "protocolVersion": 1,
        "id": PACK_ID,
        "version": 1,
        "versionName": "1.0.0",
        "title": "唐·贞观十道与开元十五道几何包",
        "summary": "627–755 年唐代道级区划自绘几何替代层（按协议 GEOMETRY + REPLACE）。",
        "description": "依据正史地理志自绘贞观十道与开元十五道示意几何，按 GEOMETRY + REPLACE 规则整层替换唐代 627–755 年政区底图，不含任何 CHGIS/DataV 受限几何。",
        "author": "禹迹社区",
        "updatedAt": "2026-12-06",
        "kind": "GEOMETRY",
        "scope": {
            "dynasties": ["tang"],
            "from": 627,
            "to": 755,
            "dimensions": ["GEOMETRY"],
        },
        "source": "own",
        "license": "GPL-3.0",
        "priority": 30,
        "merge": "REPLACE",
        "reviewedBy": "yuji-maintainers",
        "requiresBaseSchema": 5,
        "files": [
            {
                "path": "geometry.json.gz",
                "dimension": "GEOMETRY",
                "sha256": hashlib.sha256(blob).hexdigest(),
                "bytes": len(blob),
                "uncompressedBytes": raw_len,
            }
        ],
    }
    manifest_text = json.dumps(manifest, ensure_ascii=False, indent=2) + "\n"
    (pack_dir / "manifest.json").write_text(manifest_text, encoding="utf-8")
    outputs[f"{PACK_ID}/manifest.json"] = manifest_text.encode("utf-8")

    index_path = packs_root / "index.json"
    entries: dict[str, str] = {}
    if index_path.is_file():
        try:
            for entry in json.loads(index_path.read_text(encoding="utf-8")).get("packs") or []:
                if isinstance(entry, dict) and entry.get("id"):
                    entries[str(entry["id"])] = str(entry.get("path", entry["id"]))
        except json.JSONDecodeError:
            entries = {}
    entries[PACK_ID] = PACK_ID
    index_text = json.dumps(
        {"schemaVersion": 1, "packs": [{"id": pid, "path": path} for pid, path in sorted(entries.items())]},
        ensure_ascii=False,
        indent=2,
    ) + "\n"
    index_path.write_text(index_text, encoding="utf-8")
    outputs["index.json"] = index_text.encode("utf-8")
    return outputs


def main() -> int:
    ap = argparse.ArgumentParser(description="重建「唐·详」自绘政区几何包 tang-dao（确定性）")
    ap.add_argument("--check", action="store_true", help="只校验仓库里的包与脚本产物逐字节一致")
    args = ap.parse_args()

    if args.check:
        with tempfile.TemporaryDirectory() as tmp:
            expected = generate(Path(tmp) / "packs")
        actual_files = {
            f"{PACK_ID}/{p.name}": p.read_bytes() for p in (PACKS_ROOT / PACK_ID).glob("*") if p.is_file()
        }
        problems = []
        for rel, blob in expected.items():
            if rel == "index.json":
                continue
            if actual_files.get(rel) != blob:
                problems.append(f"{rel} 与构建脚本产物不一致")
        for rel in actual_files:
            if rel not in expected:
                problems.append(f"{rel} 是仓库里多出来的文件")
        if problems:
            print("❌ 唐·详几何包不可复现：")
            for item in problems:
                print(f"   - {item}")
            return 1
        print(f"✓ 唐·详几何包可复现（{len(expected) - 1} 个包内文件逐字节一致）")
        return 0

    outputs = generate(PACKS_ROOT)
    gz_size = len(outputs[f"{PACK_ID}/geometry.json.gz"])
    print(
        f"✓ 已生成「唐·详」自绘政区几何包 {PACK_ID}："
        f"贞观 {len(ZHENGUAN_TEN_CIRCUITS)} 道 + 开元 {len(KAIYUAN_FIFTEEN_CIRCUITS)} 道，{gz_size} 字节"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
