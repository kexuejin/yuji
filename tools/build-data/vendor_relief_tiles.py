#!/usr/bin/env python3
"""
地形晕渲瓦片装配：把上游 assets/terrain（Web 墨卡托 XYZ，512px webp）复制进 bundle，
并写一份逐文件 sha256 清单，供离线门禁与发布校验。

为什么要这一步（而不是让 App 直接读 vendor）：
  * vendor/ 是 gitignore 的第三方检出，clone 后可能不存在；bundle 必须自带瓦片；
  * 上游 terrain 只在「陆地」切片（index.json 列出），App 靠 index 枚举可见瓦片并回退粗级，
    所以 index.json 与瓦片文件必须同源、同批、逐字节一致；
  * 整包（atlas.json.gz）走 Release，而瓦片是逐张懒加载的独立资源，只能随 bundle/APK 分发。

用法：
  python3 tools/build-data/vendor_relief_tiles.py            # vendor → bundle，重写 data/relief_tiles.manifest.json
  python3 tools/build-data/vendor_relief_tiles.py --check     # 只校验 bundle 与清单一致（不需要 vendor）
  python3 tools/build-data/vendor_relief_tiles.py --self-test # 反向自测：篡改/缺片必须判红

许可：晕渲图由上游基于 AWS Terrain Tiles（公有领域 SRTM / GMTED2010 / ETOPO1）渲染，
图片随上游以 GPL-3.0 发布；只发布渲染图，不含原始高程网格。见 DATA_PROVENANCE.md。
"""
from __future__ import annotations

import argparse
import hashlib
import json
import re
import shutil
import sys
import tempfile
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parents[2]
VENDOR = ROOT / "tools/vendor/jiangshan-map/assets/terrain"
DEST = ROOT / "composeApp/src/commonMain/composeResources/files/atlas/terrain"
MANIFEST = ROOT / "data/relief_tiles.manifest.json"
TILE = 512


def pinned_commit() -> str:
    """单一权威源：fetch_vendor.sh 里的 COMMIT（避免两处各写一个钉住版本）。"""
    text = (ROOT / "tools/build-data/fetch_vendor.sh").read_text(encoding="utf-8")
    m = re.search(r'COMMIT="([0-9a-f]{40})"', text)
    if not m:
        raise SystemExit("✗ 读不到 fetch_vendor.sh 里的 COMMIT")
    return m.group(1)


def sha256(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def load_index(path: Path) -> dict:
    """校验上游 index.json 结构：tileSize 512，levels 的键是层级、值是 x_y 列表（整数且在范围内）。"""
    try:
        idx = json.loads(path.read_text(encoding="utf-8"))
    except Exception as e:  # noqa: BLE001 - 报错信息要带路径
        raise SystemExit(f"✗ index.json 解析失败 {path}: {e}")
    if idx.get("tileSize") != TILE:
        raise SystemExit(f"✗ tileSize 期望 {TILE}，实际 {idx.get('tileSize')}")
    levels = idx.get("levels")
    if not isinstance(levels, dict) or not levels:
        raise SystemExit("✗ index.json 缺 levels")
    out: dict[int, list[tuple[int, int]]] = {}
    for zk, items in levels.items():
        z = int(zk)
        n = 2 ** z
        pairs = []
        for s in items:
            try:
                x, y = (int(v) for v in s.split("_"))
            except Exception:  # noqa: BLE001
                raise SystemExit(f"✗ 瓦片键不是 x_y：{s!r}（层级 {zk}）")
            if not (0 <= x < n and 0 <= y < n):
                raise SystemExit(f"✗ 瓦片越界：z={z} {s}")
            pairs.append((x, y))
        if len(pairs) != len(set(pairs)):
            raise SystemExit(f"✗ 层级 {z} 有重复瓦片键")
        out[z] = pairs
    return {"tileSize": TILE, "levels": out, "raw": idx}


def check_tiles(terrain: Path, index: dict) -> tuple[dict[str, dict], int]:
    """逐片校验尺寸/可解码，返回 (清单条目, 总字节)。多一片、少一片都失败（清单就是全集）。"""
    entries: dict[str, dict] = {}
    total = 0
    for z, pairs in sorted(index["levels"].items()):
        for x, y in pairs:
            f = terrain / str(z) / str(x) / f"{y}.webp"
            if not f.is_file():
                raise SystemExit(f"✗ 缺瓦片 {f.relative_to(ROOT)}")
            try:
                with Image.open(f) as im:
                    size, mode = im.size, im.mode
                if size != (TILE, TILE):
                    raise SystemExit(f"✗ 瓦片尺寸 {size}≠{(TILE, TILE)} {f.relative_to(ROOT)}")
                if mode not in ("RGB", "RGBA"):
                    raise SystemExit(f"✗ 瓦片色彩模式 {mode} {f.relative_to(ROOT)}")
            except SystemExit:
                raise
            except Exception as e:  # noqa: BLE001
                raise SystemExit(f"✗ 瓦片无法解码 {f.relative_to(ROOT)}: {e}")
            entries[f"{z}/{x}_{y}"] = {"sha256": sha256(f), "bytes": f.stat().st_size}
            total += f.stat().st_size
    shipped = {p.relative_to(terrain).as_posix() for p in terrain.rglob("*.webp")}
    want = {f"{k.split('/')[0]}/{k.split('/')[1].replace('_', '/')}.webp" for k in entries}
    extra = sorted(shipped - want)
    if extra:
        raise SystemExit(f"✗ 有 {len(extra)} 片不在 index.json 里（会白占包体）：{extra[:5]}")
    return entries, total


def install() -> None:
    if not VENDOR.is_dir():
        raise SystemExit(f"✗ 没有 vendor 地形目录 {VENDOR}（先 bash tools/build-data/fetch_vendor.sh）")
    index = load_index(VENDOR / "index.json")
    entries, total = check_tiles(VENDOR, index)

    if DEST.is_dir():
        shutil.rmtree(DEST)
    DEST.mkdir(parents=True)
    shutil.copyfile(VENDOR / "index.json", DEST / "index.json")
    for k in entries:
        z, xy = k.split("/")
        x, y = xy.split("_")
        dst = DEST / z / x / f"{y}.webp"
        dst.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(VENDOR / z / x / f"{y}.webp", dst)

    manifest = {
        "source": "DeanChensj/jiangshan-map assets/terrain（AWS Terrain Tiles 渲染的晕渲图）",
        "commit": pinned_commit(),
        "tileSize": TILE,
        "levels": {str(z): len(pairs) for z, pairs in sorted(index["levels"].items())},
        "tiles": len(entries),
        "bytes": total,
        "index": {
            "path": "index.json",
            "sha256": sha256(DEST / "index.json"),
            "bytes": (DEST / "index.json").stat().st_size,
        },
        "files": dict(sorted(entries.items())),
    }
    MANIFEST.write_text(json.dumps(manifest, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    print(f"✓ 已装配 {len(entries)} 片瓦片 / {total:,} 字节 → {DEST.relative_to(ROOT)}")
    print(f"✓ 清单 → {MANIFEST.relative_to(ROOT)}（层级 {manifest['levels']}）")


def check(dest: Path | None = None) -> None:
    dest = dest or DEST
    if not MANIFEST.is_file():
        raise SystemExit(f"✗ 缺清单 {MANIFEST.relative_to(ROOT)}")
    m = json.loads(MANIFEST.read_text(encoding="utf-8"))
    if not dest.is_dir():
        raise SystemExit(f"✗ 缺瓦片目录 {dest.relative_to(ROOT)}")
    idx = dest / "index.json"
    if not idx.is_file() or sha256(idx) != m["index"]["sha256"]:
        raise SystemExit("✗ index.json 与清单不一致（重跑 vendor_relief_tiles.py）")
    want = m["files"]
    shipped = {p.relative_to(dest).as_posix() for p in dest.rglob("*.webp")}
    expect = {f"{k.split('/')[0]}/{k.split('/')[1].replace('_', '/')}.webp" for k in want}
    missing, extra = sorted(expect - shipped), sorted(shipped - expect)
    if missing:
        raise SystemExit(f"✗ 缺 {len(missing)} 片：{missing[:5]}")
    if extra:
        raise SystemExit(f"✗ 多 {len(extra)} 片（清单外）：{extra[:5]}")
    total = 0
    for k, e in want.items():
        z, xy = k.split("/")
        x, y = xy.split("_")
        f = dest / z / x / f"{y}.webp"
        if f.stat().st_size != e["bytes"] or sha256(f) != e["sha256"]:
            raise SystemExit(f"✗ 瓦片内容与清单不符：{k}")
        total += e["bytes"]
    if total != m["bytes"]:
        raise SystemExit(f"✗ 总字节 {total} ≠ 清单 {m['bytes']}")
    print(f"✓ 瓦片一致：{len(want)} 片 / {total:,} 字节（层级 {m['levels']}，commit {m['commit'][:8]}）")


def self_test() -> None:
    """反向自测：干净树必须过；篡改一片内容、删一片、放一片清单外的，都必须判红。"""
    m = json.loads(MANIFEST.read_text(encoding="utf-8"))
    first = next(iter(m["files"]))
    z, xy = first.split("/")
    x, y = xy.split("_")

    def run_expect_fail(mutate, label: str) -> None:
        tmp = Path(tempfile.mkdtemp(prefix="relief-tiles-"))
        try:
            shutil.copytree(DEST, tmp / "terrain")
            tree = tmp / "terrain"
            mutate(tree)
            try:
                check(tree)
            except SystemExit:
                print(f"  ✓ {label} → 判红")
            else:
                raise SystemExit(f"✗ 反向自测失败：{label} 本应报错")
        finally:
            shutil.rmtree(tmp, ignore_errors=True)

    check()
    run_expect_fail(lambda d: (d / z / x / f"{y}.webp").write_bytes(b"not a webp"), "篡改瓦片内容")
    run_expect_fail(lambda d: (d / z / x / f"{y}.webp").unlink(), "删除一片瓦片")
    run_expect_fail(
        lambda d: (d / z / x / "999.webp").write_bytes((d / z / x / f"{y}.webp").read_bytes()),
        "塞入清单外瓦片",
    )
    print("✓ 反向自测 4/4")


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--check", action="store_true", help="只校验 bundle 与清单一致")
    ap.add_argument("--self-test", action="store_true", help="反向自测：篡改/缺片必须判红")
    args = ap.parse_args()
    if args.self_test:
        self_test()
    elif args.check:
        check()
    else:
        install()


if __name__ == "__main__":
    main()
