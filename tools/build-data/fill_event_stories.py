#!/usr/bin/env python3
"""为朝代草稿的事件补「白话故事版」（events[].storyZh，80–220 字）。

与史实版（zh）并存：zh 保留纪年、地名、人物与因果的正式写法，storyZh 用
现代白话讲成一个小故事，让不熟悉文言背景的读者（包括孩子）也能读懂。

素材只给模型：事件年份、地点、史实版正文、涉及人物名。硬规则：

- 事实不得增减：年份、地名、人物、数字都必须来自素材；
- 不编对话、心理、天气与数字；
- 长度 80–220 字（validate_draft 同口径校验）；
- 故事里出现的 3–4 位数字必须是事件年份或原文已有的数字。

用法：
    python3 tools/build-data/fill_event_stories.py --draft data/drafts/sui-detail/draft.json --dry-run
    python3 tools/build-data/fill_event_stories.py --draft data/drafts/sui-detail/draft.json --apply
    python3 tools/build-data/fill_event_stories.py --all --apply --workers 4
"""
from __future__ import annotations

import argparse
import json
import os
import re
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

_LORE_INDEXES: dict | None = None


def lore_indexes() -> dict:
    """base 画像索引：写回前校验必须带上，否则人物/事件悬空检查整段跳过（假绿）。"""
    global _LORE_INDEXES
    if _LORE_INDEXES is None:
        _LORE_INDEXES = build_lore_indexes(load_lore())
    return _LORE_INDEXES


SYSTEM = "你是给孩子讲中国历史的作者，用现代白话写小故事，只输出 JSON，不解释。"
MIN_CHARS, MAX_CHARS = 80, 220


def extract_json_array(raw: str) -> list | None:
    start, end = raw.find("["), raw.rfind("]")
    if start < 0 or end <= start:
        return None
    try:
        value = json.loads(raw[start:end + 1])
    except json.JSONDecodeError:
        return None
    return value if isinstance(value, list) else None


def event_material(data: dict, event: dict) -> dict:
    key = event.get("id")
    persons = []
    by_key = {p.get("key"): p for p in data.get("persons") or []}
    for pk in event.get("persons") or []:
        p = by_key.get(pk) or {}
        persons.append(p.get("zh") or pk)
    return {
        "id": key,
        "year": event.get("year"),
        "site": event.get("site"),
        "zh": (event.get("zh") or "").strip(),
        "persons": persons[:6],
    }


def build_prompt(items: list[dict], rewrite: bool) -> str:
    blocks = []
    for it in items:
        prev = (it.get("existing") or "").strip()
        block = (
            f"事件 id={it['id']}（{it['year']} 年，{it['site']}）\n"
            f"史实版：{it['zh']}\n"
            f"人物：{'、'.join(it['persons']) or '（无）'}"
        )
        if rewrite and prev:
            block += f"\n上一版故事（{len(prev)} 字，太短或不合格，请重写并补足）：{prev}"
        blocks.append(block)
    return (
        "为下列每个历史事件写一段「白话故事版」，让孩子也能读懂。\n"
        f"1. 每段 {MIN_CHARS}–{MAX_CHARS} 字，一段到底，不分小标题；\n"
        "2. 先把人放在前面，再讲发生了什么；短句、口语，少用「标志着」「奠定了」这类套话；\n"
        "3. 只讲史实版里已有的事实：年份、地名、人物、数字一律不得新增或改动；不编对话、心理、天气；\n"
        "4. 可以解释「为什么这件事重要」，但不要下空泛的评价；\n"
        "5. 只输出 JSON 数组：[{\"id\": \"...\", \"storyZh\": \"...\"}]，不要输出其它文字。\n\n"
        + "\n\n".join(blocks)
    )


def story_problems(text: str, allowed_numbers: set[str], lo: int = MIN_CHARS, hi: int = MAX_CHARS) -> str | None:
    """故事版的硬规则检查；返回问题描述，None 表示通过。

    单独抽出来是为了能被自测直接调用：长度与「不得出现素材外的 3–4 位数字」
    这两条最容易在模型自由发挥时被破坏，而它们恰好是「不编造」的底线。
    """
    n = len(text)
    if not lo <= n <= hi:
        return f"长度 {n} 不在 {lo}–{hi}"
    invented = [x for x in re.findall(r"\d{3,4}", text) if x not in allowed_numbers]
    if invented:
        return f"出现素材没有的数字 {invented}"
    return None


def llm_stories(items: list[dict], batch: int, retries: int) -> tuple[dict, int]:
    base_url = os.environ.get("YUJI_LLM_BASE_URL", "").strip()
    api_key = os.environ.get("YUJI_LLM_API_KEY", "").strip()
    model = os.environ.get("YUJI_LLM_MODEL", "").strip()
    if not base_url or not model:
        raise SystemExit("缺少 YUJI_LLM_BASE_URL / YUJI_LLM_MODEL（API key 视网关而定）")
    got: dict[str, str] = {}
    failed = 0
    pending = list(items)
    for round_no in range(1, 3):
        if not pending:
            break
        still: list[dict] = []
        for start in range(0, len(pending), batch):
            chunk = pending[start:start + batch]
            raw = ""
            for attempt in range(1, retries + 1):
                try:
                    raw = call_llm(base_url, api_key, model, SYSTEM, build_prompt(chunk, round_no > 1))
                    break
                except Exception as exc:  # 网关断连/超时：记一次失败，继续下一批
                    print(f"  第 {round_no} 轮批次 {start // batch + 1} 第 {attempt} 次失败：{exc}", file=sys.stderr)
                    raw = ""
            rows = extract_json_array(raw) or []
            if not rows and chunk:
                failed += 1
            by_id = {it["id"]: it for it in chunk}
            for row in rows:
                if not isinstance(row, dict):
                    continue
                eid = str(row.get("id") or "").strip()
                text = str(row.get("storyZh") or "").strip()
                it = by_id.get(eid)
                if not it or not text:
                    continue
                allowed = set(re.findall(r"\d{3,4}", it["zh"])) | {str(it["year"])}
                problem = story_problems(text, allowed)
                if problem:
                    print(f"  ✗ {eid}: {problem}", file=sys.stderr)
                    it["existing"] = text
                    still.append(it)
                    continue
                got[eid] = text
        pending = still
    return got, failed


def fill_draft(path: Path, *, apply: bool, batch: int, retries: int) -> int:
    draft = json.loads(path.read_text(encoding="utf-8"))
    data = draft.get("data") or {}
    events = data.get("events") or []
    todo = [e for e in events if not (MIN_CHARS <= len(e.get("storyZh") or "") <= MAX_CHARS)]
    items = [event_material(data, e) for e in todo]
    items = [it for it in items if it["zh"]]
    print(f"{path.parent.name}: 事件 {len(events)}，待写故事 {len(items)}")
    if not items:
        return 0
    got, failed = llm_stories(items, batch, retries)
    print(f"  模型返回可用 {len(got)}/{len(items)}，失败批次 {failed}")
    if not apply or not got:
        return 0
    by_id = {e.get("id"): e for e in events}
    for eid, text in got.items():
        by_id[eid]["storyZh"] = text
    problems = validate_draft(
        data, int(draft.get("from", 0)), int(draft.get("to", 0)),
        dynasty_key=str(draft.get("dynastyKey") or ""),
        lore_indexes=lore_indexes(),
    )
    if problems:
        print(f"  ✗ 写回前校验失败：{problems[:3]}", file=sys.stderr)
        return 1
    path.write_text(json.dumps(draft, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    print(f"  已写回 {len(got)} 条故事 → {path}")
    return 0


def self_test() -> int:
    failures: list[str] = []
    allowed = {"605"}
    ok = "六年后的 605 年，隋炀帝下令开考，考生从各地赶来。" * 4
    if story_problems(ok, allowed) is not None:
        failures.append("合规故事被判错：" + str(story_problems(ok, allowed)))
    if story_problems("太短。", allowed) is None:
        failures.append("过短的故事没有拦下")
    if story_problems("这一年是 612 年，大军出发。" * 4, allowed) is None:
        failures.append("素材外年份（612）没有拦下")
    if story_problems("x" * 300, allowed) is None:
        failures.append("超长故事没有拦下")
    if extract_json_array('前言 [{"id":"a","storyZh":"b"}] 后记') is None:
        failures.append("能从噪声里提取 JSON 数组")
    if failures:
        for f in failures:
            print(f"  ✗ {f}", file=sys.stderr)
        print(f"fill_event_stories self-test FAILED（{len(failures)} 项）")
        return 1
    print("fill_event_stories self-test PASS（长度 / 数字不得编造 / JSON 提取）")
    return 0


def main() -> int:
    ap = argparse.ArgumentParser(description="给朝代草稿的事件补 80–220 字白话故事版")
    ap.add_argument("--draft", type=Path, help="单份 draft.json")
    ap.add_argument("--all", action="store_true", help="data/drafts 下所有 draft.json")
    ap.add_argument("--apply", action="store_true", help="校验通过后写回（默认只看结果）")
    ap.add_argument("--dry-run", action="store_true", help="只统计待写数量，不调模型")
    ap.add_argument("--batch", type=int, default=4, help="每次请求的事件数（默认 4）")
    ap.add_argument("--retries", type=int, default=3, help="单批最多尝试次数（默认 3）")
    ap.add_argument("--workers", type=int, default=1, help="并发处理的朝代草稿数（每份草稿只由一个线程写）")
    ap.add_argument("--self-test", action="store_true", help="运行离线自测")
    args = ap.parse_args()
    if args.self_test:
        return self_test()

    paths = sorted(DRAFTS_ROOT.glob("*/draft.json")) if args.all else ([args.draft] if args.draft else [])
    if not paths:
        ap.error("需要 --draft <file> 或 --all")
    if args.dry_run:
        for p in paths:
            data = (json.loads(p.read_text(encoding="utf-8")).get("data") or {})
            events = data.get("events") or []
            todo = [x for x in events if not (MIN_CHARS <= len(x.get("storyZh") or "") <= MAX_CHARS)]
            print(f"{p.parent.name}: 事件 {len(events)}，待写故事 {len(todo)}")
        return 0
    bad = 0
    if args.workers > 1:
        with ThreadPoolExecutor(max_workers=args.workers) as ex:
            futs = {
                ex.submit(fill_draft, p, apply=args.apply, batch=args.batch, retries=args.retries): p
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
            bad += fill_draft(p, apply=args.apply, batch=args.batch, retries=args.retries)
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
