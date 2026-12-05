#!/usr/bin/env python3
"""从当前数据包生成 50 条 AI 问答评测用例（确定性采样，可复现）。

用例只固定"问题 → 期望引用 id"。期望 id 必须能在数据里解析到——这是
引用门禁的底座：模型可以说得花哨，但每条引用都得指向真实实体。

用法：
    python3 tools/ai-evals/gen_cases.py            # 重新生成 cases.json
    python3 tools/ai-evals/gen_cases.py --check    # 校验 cases.json 与数据一致
"""

from __future__ import annotations

import gzip
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
BUNDLE = ROOT / "composeApp/src/commonMain/composeResources/files/atlas"
OUT = ROOT / "tools/ai-evals/cases.json"


def load() -> tuple[dict, list]:
    lore = json.loads(gzip.decompress((BUNDLE / "lore.json.gz").read_bytes()))
    index = json.loads(gzip.decompress((BUNDLE / "snapshots/index.json.gz").read_bytes()))
    return lore, index


def build(lore: dict, index: list) -> list[dict]:
    events = lore["PLACE_LANDMARK_EVENTS"]
    persons = lore["PERSON_PROFILES"]
    gaz = lore["PLACE_GAZETTEER"]
    cases: list[dict] = []
    for e in events[:20]:
        cases.append({"id": f"ev-{e['id']}", "kind": "events_by_year",
                      "question": f"公元 {e['year']} 年发生了什么？", "expect": [e["id"]]})
    for p in persons[:15]:
        cases.append({"id": f"person-{p['key']}", "kind": "person",
                      "question": f"{p['zh']}是谁？", "expect": [p["key"]]})
    for g in gaz[:10]:
        cases.append({"id": f"place-{g['name']}", "kind": "place",
                      "question": f"{g['name']}在哪里？", "expect": [g["name"]]})
    for s in index[:5]:
        cases.append({"id": f"snap-{s['name']}", "kind": "snapshot_for_year",
                      "question": f"{s.get('from')} 年的疆域图是哪一张？", "expect": [s["name"]]})
    return cases


def main() -> int:
    lore, index = load()
    cases = build(lore, index)
    text = json.dumps({"version": 1, "count": len(cases), "cases": cases}, ensure_ascii=False, indent=1) + "\n"
    if "--check" in sys.argv:
        if not OUT.exists() or OUT.read_text(encoding="utf-8") != text:
            print("❌ cases.json 与数据不一致，请重跑 gen_cases.py")
            return 1
        print(f"✓ cases.json 最新（{len(cases)} 条）")
        return 0
    OUT.write_text(text, encoding="utf-8")
    print(f"✓ 生成 {len(cases)} 条用例：事件 20 / 人物 15 / 地名 10 / 快照 5")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
