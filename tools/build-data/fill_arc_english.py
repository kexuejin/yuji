#!/usr/bin/env python3
"""为朝代草稿的兴衰脉络补英文（arcs[].policyEn / arcs[].causeEn）。

ARCS 的 `titleEn` 在起草时就有了，但「核心政策」「因果」两栏一直只有中文，
英文界面打开脉络卡片会看到半句英文标题 + 整段中文。本工具只补这两栏：

- 素材：arcs 的 titleZh/titleEn、fromYear–toYear、policyZh、causeZh，
  以及该朝人物/事件名（供专名对齐，禁止新增史实）；
- 硬规则：只能是英文（含汉字即不合格）、policyEn 15–70 词、causeEn 15–70 词。

用法：
    python3 tools/build-data/fill_arc_english.py --all --dry-run
    python3 tools/build-data/fill_arc_english.py --all --apply --workers 4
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


SYSTEM = "You translate Chinese historical summary fields into concise English. Output JSON only."
MIN_WORDS, MAX_WORDS = 15, 70
CJK = re.compile(r"[\u3400-\u4dbf\u4e00-\u9fff\uf900-\ufaff]")


def extract_json_array(raw: str) -> list | None:
    start, end = raw.find("["), raw.rfind("]")
    if start < 0 or end <= start:
        return None
    try:
        value = json.loads(raw[start:end + 1])
    except json.JSONDecodeError:
        return None
    return value if isinstance(value, list) else None


def field_problems(text: str, field: str) -> str | None:
    if CJK.search(text):
        return f"{field} 含中日韩汉字"
    words = len(text.split())
    if not MIN_WORDS <= words <= MAX_WORDS:
        return f"{field} 词数 {words} 不在 {MIN_WORDS}–{MAX_WORDS}"
    return None


def arc_material(data: dict, arc: dict) -> dict:
    return {
        "id": arc.get("id"),
        "stage": arc.get("stage"),
        "span": f"{arc.get('fromYear')}–{arc.get('toYear')}",
        "titleZh": (arc.get("titleZh") or "").strip(),
        "titleEn": (arc.get("titleEn") or "").strip(),
        "policyZh": (arc.get("policyZh") or "").strip(),
        "causeZh": (arc.get("causeZh") or "").strip(),
    }


def build_prompt(items: list[dict]) -> str:
    blocks = []
    for it in items:
        block = (
            f"arc id={it['id']} ({it['stage']}, {it['span']})\n"
            f"title (Chinese): {it['titleZh']}\n"
            f"title (English, already given): {it['titleEn']}\n"
            f"policy (Chinese): {it['policyZh']}\n"
            f"cause (Chinese): {it['causeZh']}"
        )
        blocks.append(block)
    return (
        "Translate the two Chinese fields of each dynasty arc below into English.\n"
        "policy = the concrete measures/institutions of that phase; cause = why the phase turned out that way.\n"
        f"1. policyEn and causeEn: {MIN_WORDS}-{MAX_WORDS} words each, one sentence or two, plain modern English;\n"
        "2. Keep every fact of the Chinese text: no new names, places, dates or numbers, no added evaluation;\n"
        "3. Do not repeat the title; just translate the two fields;\n"
        "4. No Chinese characters at all in the output;\n"
        '5. Output only a JSON array: [{"id": "...", "policyEn": "...", "causeEn": "..."}], nothing else.\n\n'
        + "\n\n".join(blocks)
    )


def llm_arcs(items: list[dict], batch: int, retries: int) -> tuple[dict, int]:
    base_url = os.environ.get("YUJI_LLM_BASE_URL", "").strip()
    api_key = os.environ.get("YUJI_LLM_API_KEY", "").strip()
    model = os.environ.get("YUJI_LLM_MODEL", "").strip()
    if not base_url or not model:
        raise SystemExit("缺少 YUJI_LLM_BASE_URL / YUJI_LLM_MODEL（API key 视网关而定）")
    got: dict[str, dict] = {}
    failed = 0
    pending = list(items)
    for _round in range(1, 4):
        if not pending:
            break
        still: list[dict] = []
        for start in range(0, len(pending), batch):
            chunk = pending[start:start + batch]
            raw = ""
            for attempt in range(1, retries + 1):
                try:
                    raw = call_llm(base_url, api_key, model, SYSTEM, build_prompt(chunk))
                    break
                except Exception as exc:  # 网关断连/超时：记一次失败，继续下一批
                    print(f"  批次 {start // batch + 1} 第 {attempt} 次失败：{exc}", file=sys.stderr)
                    raw = ""
            rows = extract_json_array(raw) or []
            if not rows and chunk:
                failed += 1
            by_id = {it["id"]: it for it in chunk}
            for row in rows:
                if not isinstance(row, dict):
                    continue
                aid = str(row.get("id") or "").strip()
                if aid not in by_id:
                    continue
                policy = str(row.get("policyEn") or "").strip()
                cause = str(row.get("causeEn") or "").strip()
                if not policy or not cause:
                    still.append(by_id[aid])
                    continue
                problem = field_problems(policy, "policyEn") or field_problems(cause, "causeEn")
                if problem:
                    print(f"  ✗ {aid}: {problem}", file=sys.stderr)
                    still.append(by_id[aid])
                    continue
                got[aid] = {"policyEn": policy, "causeEn": cause}
        pending = still
    return got, failed


def fill_draft(path: Path, *, apply: bool, batch: int, retries: int) -> int:
    draft = json.loads(path.read_text(encoding="utf-8"))
    data = draft.get("data") or {}
    arcs = data.get("arcs") or []
    todo = [
        a for a in arcs
        if (a.get("policyZh") or "").strip()
        and (not (a.get("policyEn") or "").strip() or not (a.get("causeEn") or "").strip())
    ]
    items = [arc_material(data, a) for a in todo]
    print(f"{path.parent.name}: 脉络 {len(arcs)}，待译 {len(items)}")
    if not items:
        return 0
    got, failed = llm_arcs(items, batch, retries)
    print(f"  模型返回可用 {len(got)}/{len(items)}，失败批次 {failed}")
    if not apply or not got:
        return 0
    by_id = {a.get("id"): a for a in arcs}
    for aid, fields in got.items():
        by_id[aid].update(fields)
    problems = validate_draft(
        data, int(draft.get("from", 0)), int(draft.get("to", 0)),
        dynasty_key=str(draft.get("dynastyKey") or ""),
        lore_indexes=lore_indexes(),
    )
    if problems:
        print(f"  ✗ 写回前校验失败：{problems[:3]}", file=sys.stderr)
        return 1
    path.write_text(json.dumps(draft, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    print(f"  已写回 {len(got)} 段脉络英文 → {path}")
    return 0


def self_test() -> int:
    failures: list[str] = []
    ok = (
        "Abolished the chancellery, set up the garrisons, compiled the land registers "
        "and revived the examinations, while Yongle moved the capital north."
    )
    if field_problems(ok, "policyEn") is not None:
        failures.append("合规译文被判错：" + str(field_problems(ok, "policyEn")))
    if field_problems("废丞相", "policyEn") is None:
        failures.append("含汉字的译文没有拦下")
    if field_problems("Too short.", "policyEn") is None:
        failures.append("词数不足没有拦下")
    if field_problems("word " * 90, "causeEn") is None:
        failures.append("超长译文没有拦下")
    if extract_json_array('x [{"id":"a","policyEn":"b","causeEn":"c"}] y') is None:
        failures.append("能从噪声里提取 JSON 数组")
    if failures:
        for f in failures:
            print(f"  ✗ {f}", file=sys.stderr)
        print(f"fill_arc_english self-test FAILED（{len(failures)} 项）")
        return 1
    print("fill_arc_english self-test PASS（禁汉字 / 词数 / JSON 提取）")
    return 0


def main() -> int:
    ap = argparse.ArgumentParser(description="给朝代草稿的兴衰脉络补 policyEn / causeEn")
    ap.add_argument("--draft", type=Path, help="单份 draft.json")
    ap.add_argument("--all", action="store_true", help="data/drafts 下所有 draft.json")
    ap.add_argument("--apply", action="store_true", help="校验通过后写回（默认只看结果）")
    ap.add_argument("--dry-run", action="store_true", help="只统计待译数量，不调模型")
    ap.add_argument("--batch", type=int, default=3, help="每次请求的脉络段数（默认 3）")
    ap.add_argument("--retries", type=int, default=3, help="单批最多尝试次数（默认 3）")
    ap.add_argument("--workers", type=int, default=1, help="并发处理的朝代草稿数（每份草稿只由一个线程写）")
    ap.add_argument("--self-test", action="store_true", help="运行离线自测")
    args = ap.parse_args()

    if args.self_test:
        return self_test()

    if not args.draft and not args.all:
        ap.error("需要 --draft 或 --all")

    targets: list[Path] = []
    if args.all:
        targets = sorted(DRAFTS_ROOT.glob("*/draft.json"))
    elif args.draft:
        targets = [args.draft]

    if args.dry_run:
        for path in targets:
            draft = json.loads(path.read_text(encoding="utf-8"))
            arcs = (draft.get("data") or {}).get("arcs") or []
            pending = [
                a for a in arcs
                if (a.get("policyZh") or "").strip()
                and (not (a.get("policyEn") or "").strip() or not (a.get("causeEn") or "").strip())
            ]
            print(f"{path.parent.name}: 脉络 {len(arcs)}，待译 {len(pending)}")
        return 0

    if args.workers <= 1:
        return max(
            (fill_draft(p, apply=args.apply, batch=args.batch, retries=args.retries) for p in targets),
            default=0,
        )

    rc = 0
    with ThreadPoolExecutor(max_workers=args.workers) as pool:
        futures = {
            pool.submit(fill_draft, p, apply=args.apply, batch=args.batch, retries=args.retries): p
            for p in targets
        }
        for future in as_completed(futures):
            try:
                rc = max(rc, future.result())
            except Exception as exc:  # 单份失败不影响其它朝代
                print(f"  ✗ {futures[future].parent.name}: {exc}", file=sys.stderr)
                rc = 1
    return rc


if __name__ == "__main__":
    raise SystemExit(main())
