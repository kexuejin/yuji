#!/usr/bin/env python3
"""自有源适配器（M2）：`data/own/*.geojson` → canonical 图层实体。

这是「接第二个源不需要改构建代码」的证明件：

- 只依赖 canonical 的公共契约，不知道上游 atlas 长什么样；
- id 一律 `own:<kind>:<local>`，与 `upstream:*` 永不冲突；
- 几何直接取自 GeoJSON FeatureCollection，不做坐标改写；
- 许可判断不在这里做（adapters 不管合规，registry + policy 管）。

合并策略由调用方决定（`merge()` 只做「追加 + 冲突即报错」，不猜覆盖语义）。
"""
from __future__ import annotations

import json
from pathlib import Path

from .. import canonical

SOURCE_ID = "own"


def _source_entry(reg: dict) -> dict:
    for s in reg["sources"]:
        if s["id"] == SOURCE_ID:
            return s
    raise KeyError(f"registry 里没有 {SOURCE_ID}：{sorted(s['id'] for s in reg['sources'])}")


def load(source_dir: Path) -> dict[str, list[dict]]:
    """读目录下的 `*.geojson`，返回 {局部 id(文件名去扩展): features}。

    空目录返回空 dict——「还没有自绘内容」是合法状态，不是错误。
    """
    source_dir = Path(source_dir)
    files: dict[str, list[dict]] = {}
    if not source_dir.is_dir():
        raise FileNotFoundError(f"自有源目录不存在：{source_dir}")
    for path in sorted(source_dir.glob("*.geojson")):
        data = json.loads(path.read_text(encoding="utf-8"))
        if data.get("type") != "FeatureCollection" or not isinstance(data.get("features"), list):
            raise ValueError(f"{path.name}: 不是 FeatureCollection")
        files[path.stem] = data["features"]
    return files


def canonicalize(files: dict[str, list[dict]], reg: dict) -> dict:
    """features 映射 → canonical（只含 layers；lore/snapshots 由主源提供）。"""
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
    for local_id, features in files.items():
        canon["layers"].append({
            "_id": canonical.entity_id(SOURCE_ID, canonical.KIND_LAYER, local_id),
            "name": local_id,
            "_provenance": prov,
            "features": features,
        })
    return canon


def merge(base: dict, extra: dict) -> dict:
    """把第二源并进主 canonical。

    只允许「新增」：同 `_id` 的实体说明两源撞了命名空间或重复登记，直接报错。
    覆盖语义（overlay/override/replace）由运行期 [PackResolver] 管，构建期不猜。
    """
    out = json.loads(json.dumps(base))
    seen = {ent.get("_id") for ent in out.get("layers") or []}
    for ent in extra.get("layers") or []:
        eid = ent.get("_id")
        if eid in seen:
            raise ValueError(f"canonical 合并冲突：{eid} 已存在")
        out.setdefault("layers", []).append(ent)
        seen.add(eid)
    out["sources"] = (out.get("sources") or []) + (extra.get("sources") or [])
    return out
