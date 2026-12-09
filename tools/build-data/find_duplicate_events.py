#!/usr/bin/env python3
"""跨包/包与 base 的事件近似重复扫描（口径 C）。

口径 C（用户 2026-12-08 拍板）：
- 相似度 ≥ `--threshold`（默认 0.30）：判定为明确重复，`--apply` 时自动删掉较弱的一份；
- `--review-threshold`（默认 0.12）到 0.30 之间：只出报告，不自动删，留给人工裁决。

相似度 = 中文叙述的汉字 bigram Jaccard；只比较同年事件，且不比较同一份草稿内部。

保留规则（自动删时）：
1. 一方是 base：保留 base（base 是权威底本，包只做补充），删包内重复；
2. 都是包：保留「后继朝代」那一份（事件年落在其区间、起始年更晚的包），
   同年都成立时保留叙述更长的一份。

用法：
    python3 tools/build-data/find_duplicate_events.py --report docs/plans/pack-dedupe-report.md
    python3 tools/build-data/find_duplicate_events.py --apply
"""
from __future__ import annotations

import argparse
import json
import sys
from collections import defaultdict
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from generate_pack_draft import DRAFTS_ROOT, load_lore  # noqa: E402


def bigrams(text: str) -> set[str]:
    return {text[i:i + 2] for i in range(len(text) - 1)}


def jaccard(a: str, b: str) -> float:
    ga, gb = bigrams(a), bigrams(b)
    if not ga or not gb:
        return 0.0
    return len(ga & gb) / len(ga | gb)


def collect(lore: dict) -> list[dict]:
    rows = [
        {"pack": "base", "from": None, "id": e.get("id"), "year": e.get("year"),
         "site": e.get("site"), "zh": e.get("zh") or ""}
        for e in lore.get("PLACE_LANDMARK_EVENTS") or []
    ]
    for f in sorted(DRAFTS_ROOT.glob("*/draft.json")):
        d = json.loads(f.read_text(encoding="utf-8"))
        for e in (d.get("data") or {}).get("events") or []:
            rows.append({
                "pack": d.get("id"), "from": d.get("from"), "id": e.get("id"),
                "year": e.get("year"), "site": e.get("site"), "zh": e.get("zh") or "",
                "draft": f,
            })
    return rows


def keeper(a: dict, b: dict) -> dict:
    if a["pack"] == "base":
        return a
    if b["pack"] == "base":
        return b
    fa = a["from"] if a["from"] is not None else -10**6
    fb = b["from"] if b["from"] is not None else -10**6
    if fa != fb:
        return a if fa > fb else b
    return a if len(a["zh"]) >= len(b["zh"]) else b


def main() -> int:
    ap = argparse.ArgumentParser(description="扫描并（可选）删除跨包近似重复事件")
    ap.add_argument("--threshold", type=float, default=0.30, help="自动判重的相似度下限")
    ap.add_argument("--review-threshold", type=float, default=0.12, help="报告的最低相似度")
    ap.add_argument("--apply", action="store_true", help="删除 ≥ threshold 的较弱一份")
    ap.add_argument("--report", type=Path, help="把完整报告写到该 Markdown 文件")
    args = ap.parse_args()

    lore = load_lore()
    rows = collect(lore)
    by_year: dict[int, list[dict]] = defaultdict(list)
    for r in rows:
        if isinstance(r["year"], int):
            by_year[r["year"]].append(r)

    pairs = []
    for year, group in by_year.items():
        for i in range(len(group)):
            for j in range(i + 1, len(group)):
                a, b = group[i], group[j]
                if a["pack"] == b["pack"]:
                    continue
                jac = jaccard(a["zh"], b["zh"])
                if jac >= args.review_threshold:
                    pairs.append((jac, a, b))
    pairs.sort(key=lambda p: -p[0])

    auto = [(j, a, b) for j, a, b in pairs if j >= args.threshold]
    review = [(j, a, b) for j, a, b in pairs if j < args.threshold]

    removed: list[tuple] = []
    if args.apply:
        to_drop: dict[Path, set[str]] = defaultdict(set)
        for jac, a, b in auto:
            keep = keeper(a, b)
            drop = b if keep is a else a
            if drop["pack"] == "base":
                continue
            to_drop[drop["draft"]].add(drop["id"])
            removed.append((jac, keep, drop))
        for path, ids in to_drop.items():
            d = json.loads(path.read_text(encoding="utf-8"))
            before = len((d.get("data") or {}).get("events") or [])
            d["data"]["events"] = [e for e in d["data"]["events"] if e.get("id") not in ids]
            path.write_text(json.dumps(d, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
            print(f"{path.parent.name}: 删除 {len(ids)} 条重复事件（{before} → {len(d['data']['events'])}）")

    lines = [
        "# 扩展包事件重复扫描（口径 C）",
        "",
        f"相似度 = 汉字 bigram Jaccard；自动阈值 {args.threshold}，报告阈值 {args.review_threshold}。",
        f"自动判定 {len(auto)} 对，人工待议 {len(review)} 对。",
        "",
        "## 自动判定（≥ 阈值）",
        "",
    ]
    for jac, a, b in auto:
        lines.append(f"- **{jac:.2f}** {a['year']} · {a['pack']}:{a['id']} ↔ {b['pack']}:{b['id']}")
        lines.append(f"  - {a['zh'][:80]}")
        lines.append(f"  - {b['zh'][:80]}")
    lines += ["", "## 人工待议（报告阈值 ≤ 相似度 < 自动阈值）", ""]
    for jac, a, b in review:
        lines.append(f"- {jac:.2f} {a['year']} · {a['pack']}:{a['id']} ↔ {b['pack']}:{b['id']}")
    text = "\n".join(lines) + "\n"
    if args.report:
        args.report.parent.mkdir(parents=True, exist_ok=True)
        args.report.write_text(text, encoding="utf-8")
        print(f"报告写入 {args.report}")
    else:
        print(text)
    return 0


if __name__ == "__main__":
    sys.exit(main())
