#!/usr/bin/env python3
"""Canonical 数据模型：所有 ingest 适配器的公共输出格式。

设计约束（详见 docs/plans/2026-12-05-data-source-abstraction.md）：

- 每条实体带 `_id` 与 `_provenance`：来源、许可、钉版本、署名。id 必须带源
  命名空间（`upstream:snapshot:春秋`、`own:layer:canals`），否则以后合并第二
  个源时必然冲突。
- canonical 只允许出现「可追溯」的字段；上游实现细节一律在适配器里丢掉。
- **emit 必须可逆**：canonical → bundle 的每个文件必须与现有 split_atlas.py
  的产出逐字节一致（M1 验收门，见 check_equivalence.py）。这条比「结构好看」
  重要——抽象一旦改变产物，后面接第二个源时你分不清是抽象坏了还是新源坏了。
- 校验只报错、不修复：坏数据必须让构建失败，不许静默清洗。

实体（schema v2）：
  lore      —— 知识层整体（人物/事件/地点/政权/关隘/曲目/沿革），按源原样透传；
                M2 才拆成逐条实体，M1 保持字节等价，不做无谓重构。
  snapshot  —— 时间切片（name/caption/note/from/to/bbox/features）。
  layer     —— 与年份无关的增强图层（rivers/lakes/hydro_labels/corridors/
               settlements/milestones/neighbors）。

`_` 前缀键是 canonical 专有元数据，emit 时剥离；因此永远不会与源字段撞名。
"""
from __future__ import annotations

import re

SCHEMA_VERSION = "2"
KIND_SNAPSHOT = "snapshot"
KIND_LAYER = "layer"
KIND_LORE = "lore"
# v0.3 立体内容维度（M8）：与几何层一样逐条带 _provenance，缺出处即构建失败。
KIND_RELATION = "relation"
KIND_RESOURCE = "resource"
KIND_WORLD_SYNC = "world_sync"

ID_RE = re.compile(r"^[a-z0-9][a-z0-9-]*:(snapshot|layer|lore|relation|resource|world_sync):.+$")
LICENSE_RE = re.compile(r"^[A-Za-z0-9.+-]+$")

META_PREFIX = "_"


def provenance(source_id: str, license_id: str, ref: str, attribution: str,
               retrieved_at: str | None = None) -> dict:
    """一条实体的来源凭据。license/ref/attribution 缺一不可。"""
    if not (source_id and license_id and ref and attribution):
        raise ValueError("provenance 不能缺字段：source_id/license/ref/attribution")
    p = {
        "source": source_id,
        "license": license_id,
        "ref": ref,
        "attribution": attribution,
    }
    if retrieved_at:
        p["retrievedAt"] = retrieved_at
    return p


def entity_id(source_id: str, kind: str, local_id: str) -> str:
    if not local_id:
        raise ValueError(f"实体缺少局部 id：{source_id}:{kind}")
    return f"{source_id}:{kind}:{local_id}"


def new_canonical(sources: list[dict]) -> dict:
    """空 canonical。sources 是信息性清单（实际以逐实体 provenance 为准）。"""
    return {
        "schemaVersion": SCHEMA_VERSION,
        "sources": sources,
        "lore": {},
        "snapshots": [],
        "layers": [],
        "relations": [],
        "resources": [],
        "world_sync": [],
    }


def strip_meta(entity: dict) -> dict:
    """剥掉 canonical 专有键，还原源实体（保持其余键的插入顺序）。"""
    return {k: v for k, v in entity.items() if not k.startswith(META_PREFIX)}


def _check_features(where: str, features, errors: list[str]) -> None:
    if not isinstance(features, list):
        errors.append(f"{where}: features 不是数组")
        return
    if not features:
        errors.append(f"{where}: features 为空")
        return
    for i, f in enumerate(features):
        if not isinstance(f, dict):
            errors.append(f"{where}[{i}]: feature 不是对象")
            continue
        if "type" not in f or "properties" not in f:
            errors.append(f"{where}[{i}]: 缺 type/properties")
        geom = f.get("geometry")
        if geom is not None and not isinstance(geom, dict):
            errors.append(f"{where}[{i}]: geometry 不是对象或 null")


def validate(canonical: dict, known_sources: set[str] | None = None) -> list[str]:
    """返回错误列表；空列表表示通过。不做任何自动修复。"""
    errors: list[str] = []

    if canonical.get("schemaVersion") != SCHEMA_VERSION:
        errors.append(f"schemaVersion 期望 {SCHEMA_VERSION}，"
                      f"实际 {canonical.get('schemaVersion')!r}")

    if not isinstance(canonical.get("lore"), dict) or not canonical["lore"]:
        errors.append("lore 缺失或为空")

    seen_ids: set[str] = set()
    seen_names: set[tuple[str, str]] = set()

    for kind, key in ((KIND_SNAPSHOT, "snapshots"), (KIND_LAYER, "layers")):
        items = canonical.get(key)
        if not isinstance(items, list) or not items:
            errors.append(f"{key} 缺失或为空")
            continue
        for idx, ent in enumerate(items):
            where = f"{key}[{idx}]"
            if not isinstance(ent, dict):
                errors.append(f"{where}: 不是对象")
                continue
            eid = ent.get("_id")
            if not isinstance(eid, str) or not ID_RE.match(eid):
                errors.append(f"{where}: _id 非法（需要 <source>:{kind}:<local>）：{eid!r}")
            elif eid in seen_ids:
                errors.append(f"{where}: _id 重复：{eid}")
            else:
                seen_ids.add(eid)

            prov = ent.get("_provenance")
            if not isinstance(prov, dict):
                errors.append(f"{where}: 缺 _provenance")
            else:
                for k in ("source", "license", "ref", "attribution"):
                    if not prov.get(k):
                        errors.append(f"{where}: _provenance 缺 {k}")
                lic = str(prov.get("license", ""))
                if lic and not LICENSE_RE.match(lic):
                    errors.append(f"{where}: license 形式可疑：{lic!r}")
                if known_sources is not None and prov.get("source") not in known_sources:
                    errors.append(f"{where}: 未在 registry 登记的源：{prov.get('source')!r}")

            name = ent.get("name")
            if not isinstance(name, str) or not name:
                errors.append(f"{where}: 缺 name")
            elif (kind, name) in seen_names:
                errors.append(f"{where}: name 重复：{name}")
            else:
                seen_names.add((kind, name))

            _check_features(f"{where}({name})", ent.get("features"), errors)

    # v0.3 内容维度：不要求几何/name，但 _id 与 _provenance 同样是硬要求。
    for kind, key in ((KIND_RELATION, "relations"),
                      (KIND_RESOURCE, "resources"),
                      (KIND_WORLD_SYNC, "world_sync")):
        items = canonical.get(key)
        if items is None:
            continue
        if not isinstance(items, list):
            errors.append(f"{key}: 不是数组")
            continue
        for idx, ent in enumerate(items):
            where = f"{key}[{idx}]"
            if not isinstance(ent, dict):
                errors.append(f"{where}: 不是对象")
                continue
            eid = ent.get("_id")
            if not isinstance(eid, str) or not ID_RE.match(eid):
                errors.append(f"{where}: _id 非法（需要 <source>:{kind}:<local>）：{eid!r}")
            else:
                if eid.split(":", 2)[1] != kind:
                    errors.append(f"{where}: _id 维度段与所在键不符（应为 {kind}）：{eid!r}")
                if eid in seen_ids:
                    errors.append(f"{where}: _id 重复：{eid}")
                else:
                    seen_ids.add(eid)
            prov = ent.get("_provenance")
            if not isinstance(prov, dict):
                errors.append(f"{where}: 缺 _provenance（内容条目没有出处就是编的）")
                continue
            for k in ("source", "license", "ref", "attribution"):
                if not prov.get(k):
                    errors.append(f"{where}: _provenance 缺 {k}")
            if known_sources is not None and prov.get("source") not in known_sources:
                errors.append(f"{where}: 未在 registry 登记的源：{prov.get('source')!r}")

    return errors


def counts(canonical: dict) -> dict:
    return {
        "snapshots": len(canonical.get("snapshots") or []),
        "layers": len(canonical.get("layers") or []),
        "loreKeys": len(canonical.get("lore") or {}),
        "features": sum(len(e.get("features") or []) for e in
                        (canonical.get("snapshots") or []) + (canonical.get("layers") or [])),
    }
