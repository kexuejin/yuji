#!/usr/bin/env python3
"""把上游的「朝代简介」抽成 App 资源（批次 H19）。

网页版时间轴上方常驻一行：「咸阳（秦）· 洛阳（周）· 七雄都城」+ 一段大势。
数据在 `tools/vendor/jiangshan-map/js/map_data.js` 的 `window.DYNASTY_DATA`，
每个朝代带 seat / summary / phases —— 这是上游唯一写清「这一朝在干什么」的地方。

输出 `composeApp/src/commonMain/composeResources/files/atlas/dynasty_briefs.json`：
    {"version":1,"briefs":{"战国":{"seat":"…","summary":"…"}, …}}

`--check`：只比对不写盘，供 CI 用。
"""
from __future__ import annotations

import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SRC = ROOT / "tools/vendor/jiangshan-map/js/map_data.js"
OUT = ROOT / "composeApp/src/commonMain/composeResources/files/atlas/dynasty_briefs.json"


def load_dynasties() -> list[dict]:
    text = SRC.read_text(encoding="utf-8")
    m = re.search(r"window\.DYNASTY_DATA\s*=\s*(\[.*?\]);\s*\n", text, re.S)
    if not m:
        raise SystemExit("找不到 window.DYNASTY_DATA，上游结构变了")
    return json.loads(m.group(1))


def build() -> dict:
    briefs = {}
    for d in load_dynasties():
        title = (d.get("title") or d.get("badge") or "").strip()
        seat = (d.get("seat") or "").strip()
        summary = (d.get("summary") or "").strip()
        if not title or not summary:
            continue
        # 网页「民国」「清」这类标题与本地 ChronicleData 同名，直接以标题为键
        briefs[title] = {
            "seat": seat,
            "summary": summary,
            # 上游按「西汉/东汉」分条，本地书脊只有「汉」一档；
            # 带上年份区间让 App 按当前年挑到对的那一条（见 DynastyBrief.briefAt）。
            "fromYear": int(d.get("fromYear") or 0),
            "toYear": int(d.get("toYear") or 0),
        }
    return {"version": 1, "briefs": briefs}


def main() -> int:
    payload = build()
    text = json.dumps(payload, ensure_ascii=False, indent=2, sort_keys=True) + "\n"
    if "--check" in sys.argv:
        current = OUT.read_text(encoding="utf-8") if OUT.exists() else ""
        if current != text:
            print("dynasty_briefs.json 与上游不一致，请重跑本脚本", file=sys.stderr)
            return 1
        print(f"ok: {len(payload['briefs'])} 朝简介与上游一致")
        return 0
    OUT.write_text(text, encoding="utf-8")
    print(f"写入 {OUT.relative_to(ROOT)}：{len(payload['briefs'])} 朝，{OUT.stat().st_size} 字节")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
