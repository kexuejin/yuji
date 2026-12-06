#!/usr/bin/env python3
"""导出 Base 基准实体对齐索引（data/base-entity-index.json）。

为什么需要这份索引：
- 给 OpenCode Go / Ollama / Wikidata 抓取脚本和人工作者提供唯一的 ID 对齐表，
  避免 AI 编造不存在的人物 key（例如把 `weiqing` 写成 `wei_qing`）或重造已有事件；
- 支持 `--check` 校验当前索引文件与 `lore.json.gz` / `manifest.json` 完全一致。
"""
from __future__ import annotations

import argparse
import gzip
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ATLAS = ROOT / "composeApp/src/commonMain/composeResources/files/atlas"
LORE_PATH = ATLAS / "lore.json.gz"
BASE_MANIFEST = ATLAS / "manifest.json"
DEFAULT_OUT = ROOT / "data/base-entity-index.json"


def build_index() -> dict:
    manifest = json.loads(BASE_MANIFEST.read_text(encoding="utf-8"))
    with gzip.open(LORE_PATH, "rt", encoding="utf-8") as f:
        lore = json.load(f)

    persons = [
        {
            "key": p["key"],
            "zh": p.get("zh", ""),
            "dynastyKey": p.get("dynastyKey", ""),
            "span": p.get("span", []),
        }
        for p in lore.get("PERSON_PROFILES", [])
        if p.get("key")
    ]
    cities = [
        {
            "modern": c["modern"],
            "tagZh": c.get("tagZh", ""),
            "coord": c.get("coord", []),
        }
        for c in lore.get("CITY_LORE", [])
        if c.get("modern")
    ]
    events = [
        {
            "id": ev["id"],
            "year": ev.get("year"),
            "dynastyKey": ev.get("dynastyKey", ""),
            "site": ev.get("site", ""),
            "persons": ev.get("persons", []),
        }
        for ev in lore.get("PLACE_LANDMARK_EVENTS", [])
        if ev.get("id")
    ]
    dynasties = sorted(
        {
            *(p.get("dynastyKey", "") for p in persons),
            *(e.get("dynastyKey", "") for e in events),
        }
        - {""}
    )
    return {
        "schemaVersion": manifest.get("schemaVersion", 5),
        "protocolVersion": 1,
        "dynasties": dynasties,
        "counts": {
            "persons": len(persons),
            "cities": len(cities),
            "events": len(events),
        },
        "persons": persons,
        "cities": cities,
        "events": events,
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="导出 Base 实体对齐索引 JSON")
    parser.add_argument("--out", type=Path, default=DEFAULT_OUT, help="输出路径")
    parser.add_argument("--check", action="store_true", help="仅校验不写入")
    args = parser.parse_args(argv)

    payload = json.dumps(build_index(), ensure_ascii=False, indent=1) + "\n"
    if args.check:
        if not args.out.exists():
            print(f"❌ 索引文件不存在：{args.out}")
            return 1
        actual = args.out.read_text(encoding="utf-8")
        if actual != payload:
            print(f"❌ 索引文件与 base 数据不一致：{args.out}")
            return 1
        print(f"✓ Base 实体索引最新：{args.out}")
        return 0

    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(payload, encoding="utf-8")
    idx = json.loads(payload)
    c = idx["counts"]
    print(f"✓ 已导出 Base 实体索引 → {args.out}（人物 {c['persons']} / 城池 {c['cities']} / 事件 {c['events']}）")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
