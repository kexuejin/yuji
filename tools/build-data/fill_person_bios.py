#!/usr/bin/env python3
"""为朝代草稿里的人物补 300–500 字小传（persons[].descZh）。

素材只给模型三类：人物自身的登记信息（名字/生卒/别名/朝代/出处）、
本包里引用他的事件、涉及他的关系。要求不编对话、心理和数字，
拿不准就只写能确定的部分。模型返回后逐条过门禁：

- 长度必须在 [--min-chars, --max-chars]（默认 300–500）；
- 小传里必须出现人物本名或别名（防止张冠李戴）；
- 整份草稿再跑一次 validate_draft，失败则不写回。

用法：
    python3 tools/build-data/fill_person_bios.py --draft data/drafts/sui-detail/draft.json --dry-run
    python3 tools/build-data/fill_person_bios.py --draft data/drafts/sui-detail/draft.json --apply
    python3 tools/build-data/fill_person_bios.py --all --apply
"""
from __future__ import annotations

import argparse
import json
import os
import sys
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from generate_pack_draft import (  # noqa: E402
    DRAFTS_ROOT,
    build_lore_indexes,
    call_llm,
    load_lore,
    validate_draft,
)


def extract_json_array(raw: str) -> list | None:
    start, end = raw.find("["), raw.rfind("]")
    if start < 0 or end <= start:
        return None
    try:
        value = json.loads(raw[start:end + 1])
    except json.JSONDecodeError:
        return None
    return value if isinstance(value, list) else None

_LORE_INDEXES: dict | None = None


def lore_indexes() -> dict:
    """base 画像索引：写回前校验必须带上，否则人物/事件悬空检查整段跳过（假绿）。"""
    global _LORE_INDEXES
    if _LORE_INDEXES is None:
        _LORE_INDEXES = build_lore_indexes(load_lore())
    return _LORE_INDEXES


SYSTEM = "你是严谨的中国历史编辑，用现代白话写人物小传，只输出 JSON，不解释。"

MAX_EVENTS = 8
MAX_RELATIONS = 8


def person_material(data: dict, person: dict) -> dict:
    key = person.get("key")
    events = [e for e in data.get("events") or [] if key in (e.get("persons") or [])]
    if len(events) > MAX_EVENTS:
        step = len(events) / MAX_EVENTS
        events = [events[int(i * step)] for i in range(MAX_EVENTS)]
    rels = [r for r in data.get("relations") or [] if key in (r.get("fromKey"), r.get("toKey"))][:MAX_RELATIONS]
    return {
        "person": {
            "key": key,
            "zh": person.get("zh"),
            "en": person.get("en"),
            "span": person.get("span"),
            "aliases": person.get("aliases") or [],
            "dynastyKey": person.get("dynastyKey"),
            "ruler": bool(person.get("ruler")),
            "source": (person.get("_provenance") or {}).get("source"),
            "existing": (person.get("descZh") or "").strip(),
        },
        "events": [
            {"year": e.get("year"), "site": e.get("site"), "zh": (e.get("zh") or "")[:160]}
            for e in events
        ],
        "relations": [
            {
                "type": r.get("type"),
                "from": r.get("fromKey"),
                "to": r.get("toKey"),
                "note": (r.get("noteZh") or "")[:80],
            }
            for r in rels
        ],
    }


def tier_bounds(material: dict) -> tuple[int, int]:
    """按素材量分档：材料少的写短，别为了凑 300 字编内容。"""
    n_ev, n_rel = len(material["events"]), len(material["relations"])
    if n_ev >= 4 or n_rel >= 5:
        return 300, 500
    if n_ev >= 2 or n_rel >= 3:
        return 200, 350
    return 150, 220


def build_prompt(items: list[dict], min_chars: int, max_chars: int, rewrite: bool = False) -> str:
    blocks = []
    for it in items:
        p = it["person"]
        lines = [
            f"### {p['key']}｜{p['zh']}（{p.get('dynastyKey') or ''}）",
            f"生卒：{p.get('span')}｜别名：{'、'.join(p.get('aliases') or []) or '无'}｜君主：{'是' if p.get('ruler') else '否'}",
            f"出处：{p.get('source') or '未注'}｜目标字数：{it.get('min', min_chars)}–{it.get('max', max_chars)}",
        ]
        if p.get("existing"):
            lines.append(f"现有短版（请扩写，不得新增史实）：{p['existing']}")
        if rewrite and p.get("_short"):
            lo, hi = it.get("min", min_chars), it.get("max", max_chars)
            lines.append(
                f"上一版只有 {len(p['_short'])} 字，不合格。请重写到 {lo}–{hi} 字："
                "补足事件之间的因果、时代背景与结局影响，只能使用上面材料里的事实。"
            )
            lines.append(f"上一版：{p['_short']}")
        if it.get("thin"):
            lines.append(
                "本包没有该人物的关联事件或关系。只写你确知的正史事实（生卒、身份、关键事迹的公认结论），"
                "不确定的细节一律省略；不要编造具体对话、数字或本包之外的年份。"
            )
        if it["events"]:
            lines.append("本包事件：")
            lines += [f"- {e['year']} {e.get('site') or ''}：{e['zh']}" for e in it["events"]]
        if it["relations"]:
            lines.append("人物关系：")
            lines += [f"- {r['type']} {r['from']} → {r['to']}：{r['note']}" for r in it["relations"]]
        blocks.append("\n".join(lines))
    return (
        "为下列人物各写一篇中文小传。\n"
        "1. 每篇字数按下方各人标注的区间（材料多的人写长，材料少的人写短，不得为凑字数编内容），一段，不分小标题；\n"
        "   宁可多写一句可核的因果，也不要为了凑字数加形容词；\n"
        "2. 结构：一句话定位（身份/时代）→ 2–4 件带因果的事 → 结局或影响；\n"
        "3. 只用上面给出的材料和你确知的正史事实；不确定的细节直接省略，绝不编造对话、心理、天气、数字；\n"
        "4. 现代白话，短句，少用「标志着」「奠定了」这类套话；\n"
        "5. 事件可以概括，但年份、地名、人名必须与材料一致；\n"
        "6. 只输出 JSON 数组：[{\"key\": \"...\", \"descZh\": \"...\"}]，不要输出其它文字。\n\n"
        + "\n\n".join(blocks)
    )


def llm_bios(items: list[dict], batch: int, retries: int, min_chars: int, max_chars: int) -> tuple[dict, int]:
    base_url = os.environ.get("YUJI_LLM_BASE_URL", "").strip()
    api_key = os.environ.get("YUJI_LLM_API_KEY", "").strip()
    model = os.environ.get("YUJI_LLM_MODEL", "").strip()
    if not base_url or not model:
        raise SystemExit("缺少 YUJI_LLM_BASE_URL / YUJI_LLM_MODEL（API key 视网关而定）")
    got: dict[str, str] = {}
    failed = 0
    pending = list(items)
    # 模型对小传长度普遍低估：第一轮不达标就带着「上一版 + 字数差」重写，最多 3 轮。
    for round_no in range(1, 4):
        if not pending:
            break
        still: list[dict] = []
        for start in range(0, len(pending), batch):
            chunk = pending[start:start + batch]
            raw = ""
            for attempt in range(1, retries + 1):
                try:
                    raw = call_llm(base_url, api_key, model, SYSTEM,
                                   build_prompt(chunk, min_chars, max_chars, round_no > 1))
                    break
                except Exception as exc:  # 网关断连/超时：记一次失败，继续下一批
                    print(f"  第 {round_no} 轮批次 {start // batch + 1} 第 {attempt} 次失败：{exc}", file=sys.stderr)
                    raw = ""
            rows = extract_json_array(raw) or []
            if not rows and chunk:
                failed += 1
            by_key = {it["person"]["key"]: it["person"] for it in chunk}
            bounds = {it["person"]["key"]: (it.get("min", min_chars), it.get("max", max_chars)) for it in chunk}
            for row in rows:
                if not isinstance(row, dict):
                    continue
                key = str(row.get("key") or "").strip()
                text = str(row.get("descZh") or "").strip()
                person = by_key.get(key)
                if not person or not text:
                    continue
                lo, hi = bounds.get(key, (min_chars, max_chars))
                if not lo <= len(text) <= hi:
                    print(f"  ✗ {key}: 长度 {len(text)} 不在 {lo}–{hi}", file=sys.stderr)
                    person["_short"] = text
                    still.append({"person": person, "events": [], "relations": []})
                    continue
                names = [person.get("zh") or ""] + list(person.get("aliases") or [])
                if not any(n and n in text for n in names):
                    print(f"  ✗ {key}: 正文没有出现本名或别名，疑似张冠李戴", file=sys.stderr)
                    person["_short"] = text
                    still.append({"person": person, "events": [], "relations": []})
                    continue
                got[key] = text
        # 重写轮仍需要事件/关系素材：按 key 从原始 items 里找回
        by_key = {it["person"]["key"]: it for it in items}
        pending = [by_key.get(it["person"]["key"], it) for it in still]
    return got, failed


def fill_draft(
    path: Path,
    *,
    apply: bool,
    batch: int,
    retries: int,
    min_chars: int,
    max_chars: int,
    allow_no_material: bool = False,
) -> int:
    draft = json.loads(path.read_text(encoding="utf-8"))
    data = draft.get("data") or {}
    persons = data.get("persons") or []
    todo = [p for p in persons if not (min_chars <= len(p.get("descZh") or "") <= max_chars)]
    items, idle = [], 0
    for p in todo:
        m = person_material(data, p)
        if not m["events"] and not m["relations"]:
            if not allow_no_material:
                idle += 1
                continue
            # 无素材人物只写「确知事实」的短传，宁短勿编
            m["thin"] = True
            m["min"], m["max"] = 150, 260
            items.append(m)
            continue
        m["min"], m["max"] = tier_bounds(m)
        items.append(m)
    todo = [it["person"] for it in items]
    print(f"{path.parent.name}: 人物 {len(persons)}，待写 {len(todo)}，无素材跳过 {idle}")
    if not todo:
        return 0
    got, failed = llm_bios(items, batch, retries, min_chars, max_chars)
    print(f"  模型返回可用 {len(got)}/{len(todo)}，失败批次 {failed}")
    if not apply or not got:
        return 0
    by_key = {p["key"]: p for p in persons}
    for key, text in got.items():
        by_key[key]["descZh"] = text
    problems = validate_draft(
        data, int(draft.get("from", 0)), int(draft.get("to", 0)),
        dynasty_key=str(draft.get("dynastyKey") or ""),
        lore_indexes=lore_indexes(),
    )
    if problems:
        print(f"  ✗ 写回前校验失败：{problems[:3]}", file=sys.stderr)
        return 1
    path.write_text(json.dumps(draft, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    print(f"  已写回 {len(got)} 条小传 → {path}")
    return 0


def main() -> int:
    ap = argparse.ArgumentParser(description="给朝代草稿的人物补 300–500 字小传")
    ap.add_argument("--draft", type=Path, help="单份 draft.json")
    ap.add_argument("--all", action="store_true", help="data/drafts 下所有 draft.json")
    ap.add_argument("--apply", action="store_true", help="校验通过后写回（默认只看结果）")
    ap.add_argument("--dry-run", action="store_true", help="只统计待写数量，不调模型")
    ap.add_argument("--batch", type=int, default=4, help="每次请求的人物数（默认 4）")
    ap.add_argument("--retries", type=int, default=3, help="单批最多尝试次数（默认 3）")
    ap.add_argument("--workers", type=int, default=1, help="并发处理的朝代草稿数（每份草稿只由一个线程写）")
    ap.add_argument(
        "--allow-no-material",
        action="store_true",
        help="没有关联事件/关系的人物也写短传（150–260 字，只用确知事实）",
    )
    ap.add_argument("--min-chars", type=int, default=300)
    ap.add_argument("--max-chars", type=int, default=500)
    args = ap.parse_args()

    paths = sorted(DRAFTS_ROOT.glob("*/draft.json")) if args.all else ([args.draft] if args.draft else [])
    if not paths:
        ap.error("需要 --draft <file> 或 --all")
    if args.dry_run:
        for p in paths:
            data = (json.loads(p.read_text(encoding="utf-8")).get("data") or {})
            persons = data.get("persons") or []
            todo = [x for x in persons if not (args.min_chars <= len(x.get("descZh") or "") <= args.max_chars)]
            print(f"{p.parent.name}: 人物 {len(persons)}，待写 {len(todo)}")
        return 0
    bad = 0
    if args.workers > 1:
        with ThreadPoolExecutor(max_workers=args.workers) as ex:
            futs = {
                ex.submit(fill_draft, p, apply=args.apply, batch=args.batch, retries=args.retries,
                          min_chars=args.min_chars, max_chars=args.max_chars,
                          allow_no_material=args.allow_no_material): p
                for p in paths
            }
            for f in as_completed(futs):
                try:
                    bad += f.result()
                except Exception as exc:  # 单份草稿失败不拖垮整批
                    print(f"  ✗ {futs[f].parent.name}: {exc}", file=sys.stderr)
                    bad += 1
    else:
        for p in paths:
            bad += fill_draft(p, apply=args.apply, batch=args.batch, retries=args.retries,
                              min_chars=args.min_chars, max_chars=args.max_chars,
                              allow_no_material=args.allow_no_material)
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
