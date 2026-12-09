#!/usr/bin/env python3
"""把装配好的数据目录打成可发布的 Release 资产，并生成/校验 manifest。

为什么单独一个脚本：数据不能进 git（49MB 整包 + 214 片），分发走 GitHub Releases；
发布前后必须能回答两个问题——「这个 zip 里是什么」和「客户端拿到的字节对不对」。

用法：
  python3 tools/release-data.py pack --bundle composeApp/src/commonMain/composeResources/files/atlas \
      --version data-v1 --out dist
  python3 tools/release-data.py verify --zip dist/atlas-data-v1.zip \
      --manifest dist/atlas-data-v1.manifest.json
  python3 tools/release-data.py self-test     # 合成小包，正反两面自测

退出码：0 通过；1 校验失败；2 没验到（缺文件/参数）。
"""
from __future__ import annotations

import argparse
import hashlib
import json
import shutil
import sys
import tempfile
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
REQUIRED = ["atlas.json.gz", "lore.json.gz", "snapshots/index.json.gz"]
RUNTIME_REQUIRED = ["lore.json.gz", "snapshots/index.json.gz"]
MIN_SHARDS = 200
MIN_LAYERS = 7


def digest(p: Path) -> str:
    h = hashlib.sha256()
    with p.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


MIN_AUDIO = 5  # 古琴五曲随数据包发布、随 APK 内置，缺一首即装配漏了


def collect(bundle: Path, runtime: bool = False) -> list[Path]:
    files = sorted(p for p in bundle.rglob("*") if p.is_file())
    rel = [p.relative_to(bundle) for p in files]
    for need in (RUNTIME_REQUIRED if runtime else REQUIRED):
        if Path(need) not in rel:
            raise SystemExit(f"数据目录缺 {need}：{bundle}")
    shards = [p for p in rel if p.parent.name == "snapshots" and p.name.endswith(".json.gz")]
    layers = [p for p in rel if p.parent.name == "layers" and p.name.endswith(".json.gz")]
    if len(shards) < MIN_SHARDS:
        raise SystemExit(f"快照分片只有 {len(shards)} 个（应 ≥{MIN_SHARDS}）")
    if len(layers) < MIN_LAYERS:
        raise SystemExit(f"图层只有 {len(layers)} 个（应 ≥{MIN_LAYERS}）")
    audio = [p for p in rel if p.parent.name == "audio" and p.name.endswith(".m4a")]
    if len(audio) < MIN_AUDIO:
        raise SystemExit(f"古琴音频只有 {len(audio)} 首（应 ≥{MIN_AUDIO}）：先跑 tools/build-data/transcode-audio.sh 装配 audio/*.m4a")
    return files


def pack(bundle: Path, version: str, out: Path, runtime: bool = False) -> tuple[Path, Path]:
    """runtime=True 时不带整包 atlas.json.gz（App 运行期只读分片，整包仅门禁用）。"""
    files = collect(bundle, runtime)
    if runtime:
        files = [f for f in files if f.name not in ("atlas.json.gz",)]
    out.mkdir(parents=True, exist_ok=True)
    zip_path = out / f"atlas-{version}.zip"
    manifest_path = out / f"atlas-{version}.manifest.json"

    entries = []
    with zipfile.ZipFile(zip_path, "w", zipfile.ZIP_DEFLATED, compresslevel=6) as zf:
        for f in files:
            rel = str(f.relative_to(bundle))
            zf.write(f, arcname=rel)
            entries.append({"path": rel, "sha256": digest(f), "bytes": f.stat().st_size})

    manifest = {
        "version": version,
        "runtimeOnly": runtime,
        "snapshotCount": sum(1 for e in entries if e["path"].startswith("snapshots/s_")),
        "files": entries,
    }
    if not runtime:
        manifest["atlasSha256"] = next(e["sha256"] for e in entries if e["path"] == "atlas.json.gz")
        manifest["atlasBytes"] = next(e["bytes"] for e in entries if e["path"] == "atlas.json.gz")
    manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"✓ {zip_path}（{zip_path.stat().st_size:,} 字节，{len(entries)} 个文件）")
    print(f"✓ {manifest_path}")
    print("\n发布：")
    print(f"  gh release create {version} {zip_path} {manifest_path} \\")
    print("     --title \"数据 " + version + "\" --notes \"见 DATA_PROVENANCE.md\"")
    if runtime:
        print("\n这是运行期包（不含整包）。构建期门禁仍需整包，由维护者本地 fetch-atlas.sh 装配。")
    else:
        print("\n发布后把 manifest 里的 atlasSha256/atlasBytes/snapshotCount 同步到 data/atlas.manifest.json")
    return zip_path, manifest_path


def verify(zip_path: Path, manifest_path: Path) -> int:
    if not zip_path.is_file() or not manifest_path.is_file():
        print("⚠ 缺 zip 或 manifest — NOT verified", file=sys.stderr)
        return 2
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    want = {e["path"]: e for e in manifest.get("files", [])}
    if not want:
        print("⚠ manifest 无 files — NOT verified", file=sys.stderr)
        return 2
    bad = []
    with zipfile.ZipFile(zip_path) as zf:
        names = set(zf.namelist())
        missing = sorted(set(want) - names)
        extra = sorted(names - set(want))
        for path, meta in want.items():
            if path not in names:
                continue
            data = zf.read(path)
            if len(data) != meta["bytes"]:
                bad.append(f"{path}: 字节数 {len(data)} != {meta['bytes']}")
            if hashlib.sha256(data).hexdigest() != meta["sha256"]:
                bad.append(f"{path}: sha256 不符")
    if missing or extra or bad:
        print(f"✗ 校验失败：缺 {len(missing)}、多 {len(extra)}、内容不符 {len(bad)}", file=sys.stderr)
        for line in (bad + [f"缺 {p}" for p in missing] + [f"多 {p}" for p in extra])[:10]:
            print("  " + line, file=sys.stderr)
        return 1
    print(f"✓ 校验通过：{len(want)} 个文件与 manifest 一致")
    return 0


def self_test() -> int:
    with tempfile.TemporaryDirectory() as tmp:
        base = Path(tmp) / "bundle"
        (base / "snapshots").mkdir(parents=True)
        (base / "layers").mkdir()
        (base / "atlas.json.gz").write_bytes(b"atlas")
        (base / "lore.json.gz").write_bytes(b"lore")
        (base / "snapshots" / "index.json.gz").write_bytes(b"index")
        for i in range(MIN_SHARDS):
            (base / "snapshots" / f"s_{i:03d}.json.gz").write_bytes(f"snap{i}".encode())
        for i in range(MIN_LAYERS):
            (base / "layers" / f"l{i}.json.gz").write_bytes(f"layer{i}".encode())
        z, m = pack(base, "data-test", Path(tmp) / "dist")

        # 正面：自测包必须通过校验
        if verify(z, m) != 0:
            print("✗ 自测失败：正常包应通过", file=sys.stderr)
            return 1

        # 运行期包：不带整包也必须能打、能校验
        rz, rm = pack(base, "data-test-runtime", Path(tmp) / "dist", runtime=True)
        man = json.loads(rm.read_text(encoding="utf-8"))
        if man.get("runtimeOnly") is not True or "atlasSha256" in man:
            print("✗ 自测失败：运行期包 manifest 不应包含整包信息", file=sys.stderr)
            return 1
        with zipfile.ZipFile(rz) as zf:
            if "atlas.json.gz" in zf.namelist():
                print("✗ 自测失败：运行期包不应包含整包", file=sys.stderr)
                return 1
        if verify(rz, rm) != 0:
            print("✗ 自测失败：运行期包应通过校验", file=sys.stderr)
            return 1
        # 反面：重写一个条目，校验必须红
        with zipfile.ZipFile(z) as src:
            items = {n: src.read(n) for n in src.namelist()}
        items["snapshots/s_000.json.gz"] = b"tampered!"
        with zipfile.ZipFile(z, "w", zipfile.ZIP_DEFLATED) as dst:
            for name, data in items.items():
                dst.writestr(name, data)
        if verify(z, m) != 1:
            print("✗ 自测失败：篡改后仍通过（假绿）", file=sys.stderr)
            return 1
    print("✓ self-test：正常通过 / 篡改判红")
    return 0


def main() -> int:
    ap = argparse.ArgumentParser()
    sub = ap.add_subparsers(dest="cmd", required=True)
    p = sub.add_parser("pack"); p.add_argument("--bundle", required=True); p.add_argument("--version", default="data-v1"); p.add_argument("--out", default="dist")
    p.add_argument("--runtime", action="store_true", help="不带整包 atlas.json.gz（App 运行期用）")
    v = sub.add_parser("verify"); v.add_argument("--zip", required=True); v.add_argument("--manifest", required=True)
    sub.add_parser("self-test")
    a = ap.parse_args()
    if a.cmd == "pack":
        pack(Path(a.bundle), a.version, Path(a.out), runtime=a.runtime); return 0
    if a.cmd == "verify":
        return verify(Path(a.zip), Path(a.manifest))
    return self_test()


if __name__ == "__main__":
    sys.exit(main())
