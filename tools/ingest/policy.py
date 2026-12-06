#!/usr/bin/env python3
"""数据源登记表 + 许可政策。

原来的 `FORBIDDEN_LAYERS` 是一条写死在 build_data.py 里的政策：CHGIS 府级层
「不许再分发」。写死的问题不是它错，而是它不可扩展——以后接自绘层或学术授权
层时，只能改代码。

这里把政策变成数据（data-sources/registry.yaml）：

- 每个源声明 license / redistribute / commercial / attribution；
- 构建时逐条判断：产物里出现「不可再分发」的实体就让构建失败；
- NOTICE 将来从这里 + provenance 自动汇总，不再手写。

判据纪律：拿不到登记表 = 失败（exit 2 语义），不是「跳过」。
"""
from __future__ import annotations

import json
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parents[2]
DEFAULT_REGISTRY = ROOT / "data-sources" / "registry.yaml"


class PolicyError(RuntimeError):
    pass


def load_registry(path: Path | None = None) -> dict:
    p = Path(path) if path else DEFAULT_REGISTRY
    if not p.is_file():
        raise PolicyError(f"数据源登记表不存在：{p}")
    reg = yaml.safe_load(p.read_text(encoding="utf-8"))
    if not isinstance(reg, dict) or not reg.get("sources"):
        raise PolicyError(f"登记表格式不对（缺 sources）：{p}")
    seen = set()
    for src in reg["sources"]:
        for k in ("id", "license", "redistribute", "attribution", "adapter"):
            if k not in src:
                raise PolicyError(f"源 {src.get('id')!r} 缺字段 {k}")
        if src["id"] in seen:
            raise PolicyError(f"源 id 重复：{src['id']}")
        seen.add(src["id"])
    return reg


def redistributable_sources(reg: dict) -> dict:
    return {s["id"]: s for s in reg["sources"] if s.get("redistribute") is True}


def check(canonical: dict, reg: dict) -> list[str]:
    """产物级许可检查：只报错，不改数据。"""
    errors: list[str] = []
    allowed = redistributable_sources(reg)
    forbidden_layers = set(reg.get("forbiddenLayers") or [])
    forbidden_props = reg.get("forbiddenProperties") or {}

    for key in ("snapshots", "layers", "relations", "resources", "world_sync"):
        for ent in canonical.get(key) or []:
            prov = ent.get("_provenance") or {}
            sid = prov.get("source")
            name = ent.get("name") or ent.get("id")
            if not sid:
                # 缺出处 = 不可追溯，和「源不可再分发」同等级拦截（不静默放过）。
                errors.append(f"{key}/{name}: 缺 _provenance.source（内容条目必须有出处）")
            elif sid not in allowed:
                errors.append(f"{key}/{name}: 源 {sid!r} 不可再分发，产物里不该出现")

    # 许可层内容泄漏：按 feature.properties 判定，而不是只看图层名——
    # 上游把 CHGIS 对象混在 region 里，靠几何签名剔除（sanitize_geojson.py）。
    for key in ("snapshots", "layers"):
        for ent in canonical.get(key) or []:
            for feat in ent.get("features") or []:
                props = feat.get("properties") or {}
                for prop_key, bad_values in forbidden_props.items():
                    if props.get(prop_key) in bad_values:
                        errors.append(
                            f"{key}/{ent.get('name')}: 出现受限内容 "
                            f"{prop_key}={props.get(prop_key)!r}")
                        break
            # 只要该图层本身是被禁层，直接报（防止空 properties 的漏网）
            if ent.get("name") in forbidden_layers:
                errors.append(f"{key}/{ent.get('name')}: 整层被登记为禁层")

    return errors


def notice_text(reg: dict) -> str:
    """由登记表生成 NOTICE 草稿（最终版还应并入逐条 provenance）。"""
    lines = ["# 第三方数据与素材", ""]
    for src in reg["sources"]:
        mark = "可再分发" if src.get("redistribute") else "仅本地研究/校验，禁止再分发"
        lines.append(f"- **{src['id']}** — {src['license']}（{mark}）")
        lines.append(f"  - 署名：{src['attribution']}")
        if src.get("url"):
            lines.append(f"  - 来源：{src['url']}")
    return "\n".join(lines) + "\n"


if __name__ == "__main__":
    import sys
    reg = load_registry()
    if len(sys.argv) > 1 and sys.argv[1] == "notice":
        sys.stdout.write(notice_text(reg))
    else:
        print(json.dumps(reg, ensure_ascii=False, indent=2))
