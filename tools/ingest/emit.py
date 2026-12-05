#!/usr/bin/env python3
"""canonical → app bundle（与 tools/build-data/split_atlas.py 逐字节等价）。

这是 M1 的核心：emit 只认 canonical，不认上游格式。等价门（check_equivalence.py）
拿 split_atlas.py 的产出当 oracle，逐文件比解压后的字节——所以「字段级 diff=0」
是可机器判定的，不靠人看。

gzip 头在 Python 3.13 下是确定性的（mtime=0），因此连压缩字节也能比；
但判据用的是解压字节，避免把「容器差异」误报成「内容回归」。
"""
from __future__ import annotations

import gzip
import hashlib
import io
import json
from pathlib import Path

from . import canonical

SPLIT_LIKE = ("lore.json.gz", "snapshots/index.json.gz")


def gz_bytes(obj) -> bytes:
    raw = json.dumps(obj, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    return gzip.compress(raw, compresslevel=9)


def _part(blob: bytes) -> dict:
    with gzip.GzipFile(fileobj=io.BytesIO(blob)) as f:
        raw = f.read()
    return {"bytes": len(blob), "uncompressed": len(raw),
            "sha256": "sha256:" + hashlib.sha256(raw).hexdigest()}


def build_parts(canon: dict) -> tuple[dict[str, bytes], dict]:
    """返回 (相对路径 → gz 字节, manifest_split 对象)。不写盘，便于自测。"""
    out: dict[str, bytes] = {}
    manifest: dict = {"generated_from": "atlas.json.gz", "snapshots": {}, "parts": {}}

    lore = canonical.strip_meta(canon.get("lore") or {})
    out["lore.json.gz"] = gz_bytes(lore)
    manifest["parts"]["lore.json.gz"] = _part(out["lore.json.gz"])

    index = []
    for s in canon.get("snapshots") or []:
        name = s.get("name")
        feats = s.get("features")
        rel = f"snapshots/{name}.json.gz"
        out[rel] = gz_bytes(feats)
        index.append({
            "name": name,
            "caption": s.get("caption", ""),
            "note": s.get("note", ""),
            "from": s.get("from"),
            "to": s.get("to"),
            "bbox": s.get("bbox"),
            "featureCount": len(feats or []),
        })
        manifest["snapshots"][name] = {"featureCount": len(feats or [])}

    out["snapshots/index.json.gz"] = gz_bytes(index)
    manifest["parts"]["snapshots/index.json.gz"] = _part(out["snapshots/index.json.gz"])
    manifest["snapshotCount"] = len(index)

    layers_meta = {}
    for lyr in canon.get("layers") or []:
        name = lyr.get("name")
        feats = lyr.get("features")
        rel = f"layers/{name}.json.gz"
        out[rel] = gz_bytes(feats)
        layers_meta[name] = {
            "featureCount": len(feats or []),
            "kind": lyr.get("kind"),
            "yearFields": lyr.get("yearFields", []),
        }
        manifest["parts"][rel] = _part(out[rel])
    manifest["layers"] = layers_meta
    return out, manifest


def write_bundle(canon: dict, out_dir: Path) -> list[Path]:
    out_dir.mkdir(parents=True, exist_ok=True)
    parts, manifest = build_parts(canon)
    written: list[Path] = []
    for rel, blob in parts.items():
        p = out_dir / rel
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_bytes(blob)
        written.append(p)
    mp = out_dir / "manifest_split.json"
    mp.write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")
    written.append(mp)
    return written
