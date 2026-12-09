#!/usr/bin/env python3
"""为朝代草稿补逐条史源（SOURCES 维度）。

做法分两段，尽量少让模型「自由发挥」：

1. 确定性复用：草稿事件若与 base 事件同年同地，直接继承 base 已有的史源；
2. 模型补缺：其余事件分批交给 LLM，要求只在有把握时给出 `book` + `loc`，
   不确定就省略。书名必须落在正史/通鉴等白名单里，卷次格式也要过校验。

写回 draft.data.sources（`[{eventId, sources:[{book, loc}]}]`），随后可用
`generate_pack_draft.py --validate-only` 复核。

用法：
    python3 tools/build-data/fill_event_sources.py --draft data/drafts/sui-detail/draft.json --dry-run
    python3 tools/build-data/fill_event_sources.py --draft data/drafts/sui-detail/draft.json --apply
    python3 tools/build-data/fill_event_sources.py --all --apply
"""
from __future__ import annotations

import argparse
import json
import os
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from generate_pack_draft import (  # noqa: E402
    DRAFTS_ROOT,
    ROOT,
    build_lore_indexes,
    call_llm,
    load_lore,
    validate_draft,
)

ATLAS = ROOT / "composeApp/src/commonMain/composeResources/files/atlas"
EVENT_SOURCES_FILE = ATLAS / "event_sources.json"

# 除 base 已用过的书名外，再放行常见正史。模型只能从中选，避免编出冷门书名。
EXTRA_BOOKS = {
    "史记", "汉书", "后汉书", "三国志", "晋书", "宋书", "南齐书", "梁书", "陈书",
    "魏书", "北齐书", "周书", "隋书", "南史", "北史", "旧唐书", "新唐书",
    "旧五代史", "新五代史", "宋史", "辽史", "金史", "元史", "明史", "清史稿",
    "资治通鉴", "左传", "国语", "战国策", "通典", "文献通考", "全唐诗", "全唐文",
}

SYSTEM = "你是严谨的中国历史文献编辑，只输出 JSON，不解释。"


def load_base() -> tuple[dict, dict]:
    lore = load_lore()
    sources: dict = {}
    if EVENT_SOURCES_FILE.is_file():
        sources = json.loads(EVENT_SOURCES_FILE.read_text(encoding="utf-8")).get("sources") or {}
    return lore, sources


def canonical_books(base_sources: dict) -> set[str]:
    books = set(EXTRA_BOOKS)
    for entries in base_sources.values():
        for s in entries:
            book = str(s.get("book") or "").strip()
            if book and re.fullmatch(r"[\u4e00-\u9fff《》·A-Za-z0-9]+", book):
                books.add(book)
    return books


def extract_json_array(raw: str) -> list | None:
    start, end = raw.find("["), raw.rfind("]")
    if start < 0 or end <= start:
        return None
    try:
        value = json.loads(raw[start:end + 1])
    except json.JSONDecodeError:
        return None
    return value if isinstance(value, list) else None


def build_prompt(events: list[dict], books: set[str]) -> str:
    lines = []
    for e in events:
        lines.append(
            f"- eventId={e.get('id')} | {e.get('year')}年 | {e.get('site')} | {e.get('zh')}"
        )
    return (
        "下面是一组中国历史事件。请为每个事件给出最可能记载它的史源。\n\n"
        + "\n".join(lines)
        + "\n\n输出严格 JSON 数组："
        '[{"eventId":"...","book":"资治通鉴","loc":"卷181 隋纪五"}]\n\n'
        "硬规则：\n"
        "1. 只在有把握时给出；不确定就整条省略。宁可少写，绝不允许编书名或卷次。\n"
        f"2. book 只能取：{'、'.join(sorted(books))}。\n"
        "3. loc 写「卷次 + 篇目/纪」，如「卷181 隋纪五」「《隋书》卷三 炀帝纪上」；"
        "不知道卷次就只写篇名，不要编数字。\n"
        "4. 不要输出 URL，不要输出解释。\n"
        "5. eventId 必须逐字取自上面的事件。"
    )


def llm_sources(events: list[dict], books: set[str], batch: int, retries: int) -> tuple[dict, int]:
    base_url = os.environ.get("YUJI_LLM_BASE_URL", "").strip()
    api_key = os.environ.get("YUJI_LLM_API_KEY", "").strip()
    model = os.environ.get("YUJI_LLM_MODEL", "").strip()
    if not base_url or not model:
        raise SystemExit("缺少 YUJI_LLM_BASE_URL / YUJI_LLM_MODEL（API key 视网关而定）")
    got: dict[str, list[dict]] = {}
    failed = 0
    for start in range(0, len(events), batch):
        chunk = events[start:start + batch]
        raw = ""
        for attempt in range(1, retries + 1):
            try:
                raw = call_llm(base_url, api_key, model, SYSTEM, build_prompt(chunk, books))
                break
            except Exception as exc:  # 网关断连/超时：记一次失败，继续下一批
                print(f"  批次 {start // batch + 1} 第 {attempt} 次失败：{exc}", file=sys.stderr)
                raw = ""
        rows = extract_json_array(raw) or []
        if not rows and chunk:
            failed += 1
        for row in rows:
            if not isinstance(row, dict):
                continue
            ev_id = str(row.get("eventId") or "").strip()
            book = str(row.get("book") or "").strip()
            loc = str(row.get("loc") or "").strip()
            if ev_id and book in books:
                got.setdefault(ev_id, []).append({"book": book, "loc": loc})
    return got, failed


def merge_sources(existing: dict, reused: dict, generated: dict) -> dict:
    """合并史源：以已有为底，复用/新生成的覆盖同名 eventId；book 相同的重复项去掉。

    这个函数存在的理由是一个真实回归：早期实现从零拼 merged，只写「本轮拿到
    的」，导致一次部分失败的补跑把上一轮已补好的史源整片丢掉（实测某包缺口
    2→4 反向恶化）。现在默认只补缺（--refresh 才重做），且合并以已有为底。
    """
    merged: dict[str, list[dict]] = {k: list(v) for k, v in existing.items()}
    for ev_id, entries in {**reused, **generated}.items():
        seen, uniq = set(), []
        for item in entries or []:
            key = (item.get("book"), item.get("loc"))
            if key not in seen and item.get("book"):
                seen.add(key)
                uniq.append(item)
        if uniq:
            merged[ev_id] = uniq
    return merged


def fill_draft(path: Path, *, apply: bool, batch: int, retries: int, dry_run: bool, refresh: bool = False) -> int:
    draft = json.loads(path.read_text(encoding="utf-8"))
    data = draft.get("data") or {}
    events = [e for e in data.get("events") or [] if isinstance(e, dict) and e.get("id")]
    lore, base_sources = load_base()
    base_by_gap = {
        (e.get("year"), e.get("site")): e.get("id")
        for e in lore.get("PLACE_LANDMARK_EVENTS") or []
    }
    books = canonical_books(base_sources)

    # 已有史源必须先读进来：本工具只做「补缺」，不是「重建」。早前版本从零拼
    # merged，导致一次部分失败的补跑会把上一轮已补好的史源整片丢掉（实测某包
    # 缺口 2→4 反向恶化）。
    existing: dict[str, list[dict]] = {}
    for row in data.get("sources") or []:
        if isinstance(row, dict) and row.get("eventId") and row.get("sources"):
            existing[str(row["eventId"])] = [
                {"book": x.get("book", ""), "loc": x.get("loc", "")}
                for x in row["sources"] if isinstance(x, dict)
            ]

    reused: dict[str, list[dict]] = {}
    pending: list[dict] = []
    for e in events:
        ev_id = str(e["id"])
        if existing.get(ev_id) and not refresh:
            continue  # 已有史源，默认不重做
        base_id = base_by_gap.get((e.get("year"), e.get("site")))
        entries = base_sources.get(base_id) if base_id else None
        if entries:
            reused[ev_id] = [{"book": s.get("book", ""), "loc": s.get("loc", "")} for s in entries]
        else:
            pending.append(e)

    print(f"{path.parent.name}: 事件 {len(events)}，可复用 base 史源 {len(reused)}，待补 {len(pending)}")
    if dry_run:
        return 0

    generated: dict[str, list[dict]] = {}
    failed = 0
    if pending:
        generated, failed = llm_sources(pending, books, batch, retries)

    merged = merge_sources(existing, reused, generated)
    live = {str(e["id"]) for e in events}
    merged = {k: v for k, v in merged.items() if k in live}
    data["sources"] = [{"eventId": k, "sources": v} for k, v in sorted(merged.items())]
    draft["data"] = data
    errors = validate_draft(
        data, int(draft.get("from", 0)), int(draft.get("to", 0)),
        str(draft.get("dynastyKey") or ""), build_lore_indexes(lore),
    )
    print(f"  史源 {len(merged)} 条（模型补 {len(generated)}，失败批次 {failed}）；校验错误 {len(errors)}")
    for err in errors[:10]:
        print(f"  ! {err}")
    if apply and not errors:
        path.write_text(json.dumps(draft, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
        print(f"  已写回 {path}")
    return 1 if errors else 0


def self_test() -> int:
    """回归自测：合并必须保留已有史源，且不产生悬空 eventId 之外的重复。"""
    failures: list[str] = []
    existing = {"e1": [{"book": "《隋书》", "loc": "卷一"}]}
    # 本轮只补 e2 且 e3 生成失败：e1 必须原样保留（这正是历史 bug 丢数据的场景）。
    merged = merge_sources(existing, {"e2": [{"book": "《隋书》", "loc": "卷二"}]}, {})
    if merged.get("e1") != existing["e1"]:
        failures.append("已有史源被丢掉（幂等回归）")
    if "e2" not in merged:
        failures.append("本轮补出的史源没进结果")
    if merge_sources({}, {}, {}) != {}:
        failures.append("空输入应得空结果")
    dup = merge_sources({}, {"e1": [{"book": "《唐书》", "loc": "卷三"}, {"book": "《唐书》", "loc": "卷三"}]}, {})
    if len(dup.get("e1") or []) != 1:
        failures.append("同一书同一卷没有去重")
    blank = merge_sources({}, {"e1": [{"book": "", "loc": ""}]}, {})
    if blank:
        failures.append("空书名不该写入史源")
    if failures:
        for f in failures:
            print(f"  ✗ {f}", file=sys.stderr)
        print(f"fill_event_sources self-test FAILED（{len(failures)} 项）")
        return 1
    print("fill_event_sources self-test PASS（幂等合并 / 去重 / 空书名拦截）")
    return 0


def main() -> int:
    ap = argparse.ArgumentParser(description="给朝代草稿补逐条史源（SOURCES 维度）")
    ap.add_argument("--draft", type=Path, help="单份 draft.json")
    ap.add_argument("--all", action="store_true", help="data/drafts 下所有 draft.json")
    ap.add_argument("--apply", action="store_true", help="校验通过后写回（默认只看结果）")
    ap.add_argument("--dry-run", action="store_true", help="只统计可复用 base 的数量，不调模型")
    ap.add_argument("--batch", type=int, default=8, help="每次请求的事件条数（默认 8）")
    ap.add_argument("--retries", type=int, default=3, help="单批最多尝试次数（默认 3）")
    ap.add_argument("--refresh", action="store_true", help="重做已有史源（默认只补缺，幂等）")
    ap.add_argument("--self-test", action="store_true", help="运行离线自测（含幂等回归）")
    args = ap.parse_args()
    if args.self_test:
        return self_test()

    paths = sorted(DRAFTS_ROOT.glob("*/draft.json")) if args.all else ([args.draft] if args.draft else [])
    if not paths:
        ap.error("需要 --draft <file> 或 --all")
    bad = 0
    for p in paths:
        bad += fill_draft(p, apply=args.apply, batch=args.batch, retries=args.retries,
                          dry_run=args.dry_run, refresh=args.refresh)
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
