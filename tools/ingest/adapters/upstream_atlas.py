#!/usr/bin/env python3
"""上游源（DeanChensj/jiangshan-map）适配器：atlas.json.gz → canonical。

M1 的职责只有一个：**证明抽象可逆**。因此这里不做任何「顺手美化」：
- snapshot/layer 的字段、键序原样保留（emit 靠 `_` 前缀剥离）；
- lore 整体透传（M2 才拆成逐条实体，那一步会动到等价门，届时单独验收）；
- 只加 `_id` / `_provenance` 两样 canonical 元数据。

⚠️ 上游是 GPL-3.0，但郡/州/府层（CHGIS）与 modern provinces（DataV）不可再
分发。剔除发生在更上游（export_geojson.js + sanitize_geojson.py），这里保持
「进来什么就带什么」，并用 registry 的 forbiddenProperties 复核——适配器不
负责合规判断，policy 负责。
"""
from __future__ import annotations

import gzip
import json
from pathlib import Path

from .. import canonical

SOURCE_ID = "upstream-atlas"
SNAPSHOT = canonical.KIND_SNAPSHOT
LAYER = canonical.KIND_LAYER


def _source_entry(reg: dict) -> dict:
    for s in reg["sources"]:
        if s["id"] == SOURCE_ID:
            return s
    raise KeyError(f"registry 里没有 {SOURCE_ID}：{sorted(s['id'] for s in reg['sources'])}")


def load_atlas(path: Path) -> dict:
    if not path.is_file():
        raise FileNotFoundError(f"整包不存在：{path}")
    return json.loads(gzip.decompress(path.read_bytes()).decode("utf-8"))


def canonicalize(atlas: dict, reg: dict) -> dict:
    """整包 → canonical。纯函数，输入不被修改。"""
    src = _source_entry(reg)
    prov = canonical.provenance(
        SOURCE_ID, src["license"], str(src["ref"]), src["attribution"],
        retrieved_at=src.get("retrievedAt"),
    )
    canon = canonical.new_canonical([{
        "id": SOURCE_ID,
        "license": src["license"],
        "ref": str(src["ref"]),
        "attribution": src["attribution"],
        "url": src.get("url", ""),
    }])

    lore = dict(atlas.get("lore") or {})
    lore[canonical.META_PREFIX + "provenance"] = prov
    canon["lore"] = lore

    for s in atlas.get("snapshots") or []:
        name = s.get("name")
        ent = dict(s)
        ent["_id"] = canonical.entity_id(SOURCE_ID, SNAPSHOT, name)
        ent["_provenance"] = dict(prov)
        canon["snapshots"].append(ent)

    for lyr in atlas.get("layers") or []:
        name = lyr.get("name")
        ent = dict(lyr)
        ent["_id"] = canonical.entity_id(SOURCE_ID, LAYER, name)
        ent["_provenance"] = dict(prov)
        canon["layers"].append(ent)

    return canon


def canonicalize_file(path: Path, reg: dict) -> dict:
    return canonicalize(load_atlas(path), reg)
