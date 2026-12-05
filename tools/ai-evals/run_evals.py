#!/usr/bin/env python3
"""评测：问题 → 期望引用，逐条检查"能不能检索到、引用能不能解析"。

这是**检索基线**，不是 LLM 生成质量评测；它守住两件事：
1. 数据里存在这条引用（模型引用不存在的 id = 编造）；
2. 用同一语义的本地检索能命中（工具层接错 = 模型拿不到正确事实）。
没有配置 LLM 时它也必须能跑——AI 是增强，不是依赖。

用法：
    python3 tools/ai-evals/run_evals.py
    python3 tools/ai-evals/run_evals.py --json   # 机器可读输出
"""

from __future__ import annotations

import gzip
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
BUNDLE = ROOT / "composeApp/src/commonMain/composeResources/files/atlas"
CASES = ROOT / "tools/ai-evals/cases.json"


def load() -> tuple[dict, list]:
    lore = json.loads(gzip.decompress((BUNDLE / "lore.json.gz").read_bytes()))
    index = json.loads(gzip.decompress((BUNDLE / "snapshots/index.json.gz").read_bytes()))
    return lore, index


def retrievers(lore: dict, index: list) -> dict:
    events = lore["PLACE_LANDMARK_EVENTS"]
    by_year: dict[int, list[str]] = {}
    for e in events:
        by_year.setdefault(e["year"], []).append(e["id"])
    persons = {p["key"]: p for p in lore["PERSON_PROFILES"]}
    person_by_zh = {p["zh"]: p["key"] for p in lore["PERSON_PROFILES"]}
    gaz = {g["name"]: g for g in lore["PLACE_GAZETTEER"]}

    def cover(year: int):
        for s in index:
            if s.get("from") is not None and s.get("to") is not None and s["from"] <= year <= s["to"]:
                return s
        return None

    return {
        "events_by_year": lambda c: by_year.get(int(c.split("公元 ")[1].split(" 年")[0]), []),
        "person": lambda c: [person_by_zh[c.split("是谁")[0]]] if c.split("是谁")[0] in person_by_zh else [],
        "place": lambda c: [c.split("在哪里")[0]] if c.split("在哪里")[0] in gaz else [],
        "snapshot_for_year": lambda c: [cover(int(c.split(" 年")[0])).get("name")] if cover(int(c.split(" 年")[0])) else [],
    }


def main() -> int:
    lore, index = load()
    data = json.loads(CASES.read_text(encoding="utf-8"))
    getters = retrievers(lore, index)
    resolved: set[str] = {e["id"] for e in lore["PLACE_LANDMARK_EVENTS"]} | \
        {p["key"] for p in lore["PERSON_PROFILES"]} | \
        {g["name"] for g in lore["PLACE_GAZETTEER"]} | \
        {s["name"] for s in index}

    results = []
    for case in data["cases"]:
        got = getters[case["kind"]](case["question"])
        hits = [x for x in case["expect"] if x in got]
        unknown = [x for x in case["expect"] if x not in resolved]
        results.append({"id": case["id"], "kind": case["kind"],
                        "hit": len(hits) == len(case["expect"]), "unknown": unknown})
    passed = sum(1 for r in results if r["hit"])
    bad_ids = [r for r in results if r["unknown"]]
    if "--json" in sys.argv:
        print(json.dumps({"passed": passed, "total": len(results), "unresolved": bad_ids}, ensure_ascii=False))
    else:
        print(f"检索基线：{passed}/{len(results)} 命中，未解析引用 {len(bad_ids)} 条")
        for r in results:
            if not r["hit"]:
                print(f"  ✗ {r['id']} ({r['kind']}) unknown={r['unknown']}")
    return 0 if passed == len(results) and not bad_ids else 1


if __name__ == "__main__":
    raise SystemExit(main())
