#!/usr/bin/env python3
"""为朝代草稿的事件白话故事补英文译文（events[].storyEn，60–170 词）。

与 `fill_event_stories.py` 配套：那边写中文白话故事（storyZh），这里只做**翻译**——
素材是 storyZh 本身（外加年份/地点/史实版英文 `en` 便于对齐专名），不允许新增史实。

硬规则（校验器与自测同口径）：

- 只能是英文：出现任何中日韩汉字即判不合格（译文里混中文等于没译）；
- 60–170 词；
- 出现的数字必须能对上素材：素材里的阿拉伯数字、事件年份，或素材中文数字（如「五十五万」= 550000）。
  中文数字换算后再比对，否则「五十五万」译成 "550,000" 会被误判成编造。

用法：
    python3 tools/build-data/fill_event_stories_en.py --all --dry-run
    python3 tools/build-data/fill_event_stories_en.py --all --apply --workers 4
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


SYSTEM = "You translate Chinese popular-history narration into natural English. Output JSON only."
MIN_WORDS, MAX_WORDS = 60, 170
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


_DIGITS = {"零": 0, "〇": 0, "一": 1, "二": 2, "两": 2, "三": 3, "四": 4,
           "五": 5, "六": 6, "七": 7, "八": 8, "九": 9}
_UNITS = {"十": 10, "百": 100, "千": 1000, "万": 10000, "亿": 100000000}
_NUMERAL_RUN = re.compile(r"[零〇一二三四五六七八九十百千万亿两]+")
# 概数「十余万」「约三千」：先把 余/约/数 抹掉再换算，数值取向上的量级（十余万 → 十万）。
_APPROX_BETWEEN = re.compile(r"(?<=[零〇一二三四五六七八九十百千万亿两])[余约数](?=[十百千万亿两])")


def chinese_number_values(text: str) -> set[str]:
    """把素材里的中文数字换算成阿拉伯数字字符串（「五十五万」→{"550000"}）。

    译文天然会把中文数字写成阿拉伯数字，用同一个值比对才谈得上「数字不得编造」；
    连续数字（如「四六二」=462）也按位拼接。
    """
    values: set[str] = set()
    for run in _NUMERAL_RUN.findall(_APPROX_BETWEEN.sub("", text)):
        total = section = number = 0
        prev_digit = False
        seen = False
        for i, ch in enumerate(run):
            if ch in _DIGITS:
                # 「两」既是数字 2，也是量词（银绢各二十万两）：只有在后面紧跟单位时才算数字，
                # 否则会把「二十万两」算成 200002。
                if ch == "两" and not (i + 1 < len(run) and run[i + 1] in _UNITS):
                    prev_digit = False
                    seen = True
                    continue
                d = _DIGITS[ch]
                number = number * 10 + d if prev_digit else d
                prev_digit = True
                seen = True
                continue
            unit = _UNITS[ch]
            if unit >= 10000:
                section = (section + number) * unit
                total += section
                section = 0
            else:
                section += max(number, 1) * unit
            number = 0
            prev_digit = False
            seen = True
        value = total + section + number
        # 「七千万两」这类带量词结尾的数值：两次 万 会互相覆盖，改用最大值兜底。
        if seen and value > 0:
            values.add(str(value))
    return values


_SCALES = {"thousand": 10 ** 3, "million": 10 ** 6, "billion": 10 ** 9, "trillion": 10 ** 12}


def english_scale_values(text: str) -> set[str]:
    """「450 million」「2.5 billion」→ {"450000000"} / {"2500000000"}。"""
    values: set[str] = set()
    for num, scale in re.findall(r"(\d+(?:\.\d+)?)\s*(thousand|million|billion|trillion)", text, re.I):
        value = int(float(num) * _SCALES[scale.lower()])
        if value:
            values.add(str(value))
    return values


def story_en_problems(text: str, allowed_numbers: set[str]) -> str | None:
    """英文译文硬规则；返回问题描述，None 表示通过。"""
    if CJK.search(text):
        return "译文含中日韩汉字"
    words = len(text.split())
    if not MIN_WORDS <= words <= MAX_WORDS:
        return f"词数 {words} 不在 {MIN_WORDS}–{MAX_WORDS}"
    # 英文惯用千分位（550,000），先去掉逗号再取整串数字，否则会被切成 550 / 000；
    # 「450 million」这类 scale 写法换算后再比对。
    plain = text.replace(",", "")
    scaled = english_scale_values(text)
    # 「450 million」里的 450 是 scale 表达式的一部分，已按 450000000 核过，不能再按裸数字判一次。
    scale_nums = set(re.findall(r"(\d+(?:\.\d+)?)\s*(?:thousand|million|billion|trillion)", text, re.I))
    invented = [x for x in re.findall(r"\d+", plain)
                if len(x) >= 3 and x not in allowed_numbers and x not in scaled and x not in scale_nums]
    if invented:
        return f"出现素材没有的数字 {invented}"
    return None


def draft_year_numbers(events: list) -> set[str]:
    """同包所有事件的年份（含绝对值）：译文把「洪武元年」写成 1368 是常识补充，不算编造。"""
    years: set[str] = set()
    for e in events:
        year = e.get("year")
        if isinstance(year, int):
            years.add(str(year))
            years.add(str(abs(year)))
    return years


def event_material(data: dict, event: dict, extra_numbers: set[str] | None = None) -> dict:
    material_zh = (event.get("storyZh") or "") + (event.get("zh") or "")
    allowed = set(re.findall(r"\d+", material_zh))
    allowed |= chinese_number_values(material_zh)
    allowed.add(str(event.get("year")))
    if isinstance(event.get("year"), int):
        year = event["year"]
        # 相邻年份也放行：素材写「次年」「前一年」时，英文译文会自己补成具体年份；
        # 只放宽 ±1 年，隔年的数字仍按编造拦下。
        for y in (year, year - 1, year + 1):
            allowed.add(str(y))
            allowed.add(str(abs(y)))
    allowed |= extra_numbers or set()
    return {
        "id": event.get("id"),
        "year": event.get("year"),
        "siteEn": (event.get("siteEn") or event.get("site") or "").strip(),
        "en": (event.get("en") or "").strip(),
        "storyZh": (event.get("storyZh") or "").strip(),
        "allowed": allowed,
    }


def build_prompt(items: list[dict]) -> str:
    blocks = []
    for it in items:
        block = f"event id={it['id']} (year {it['year']}, place {it['siteEn']})\n"
        if it["en"]:
            block += f"existing factual summary (English): {it['en']}\n"
        block += f"Chinese story to translate: {it['storyZh']}"
        blocks.append(block)
    return (
        "Translate each Chinese historical story below into English for a general audience.\n"
        f"1. {MIN_WORDS}-{MAX_WORDS} words each, one paragraph, plain modern English;\n"
        "2. Keep every fact of the source exactly: no new names, places, numbers, quotes or motives;\n"
        "3. Keep the storytelling voice of the source (concrete people first, short sentences), do not turn it into an encyclopedia entry;\n"
        "4. Use the English place names and person names from the factual summary when they are given;\n"
        "5. No Chinese characters at all in the output;\n"
        '6. Output only a JSON array: [{"id": "...", "storyEn": "..."}], nothing else.\n\n'
        + "\n\n".join(blocks)
    )


def llm_stories(items: list[dict], batch: int, retries: int) -> tuple[dict, int]:
    base_url = os.environ.get("YUJI_LLM_BASE_URL", "").strip()
    api_key = os.environ.get("YUJI_LLM_API_KEY", "").strip()
    model = os.environ.get("YUJI_LLM_MODEL", "").strip()
    if not base_url or not model:
        raise SystemExit("缺少 YUJI_LLM_BASE_URL / YUJI_LLM_MODEL（API key 视网关而定）")
    got: dict[str, str] = {}
    failed = 0
    pending = list(items)
    for round_no in range(1, 4):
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
                text = str(row.get("storyEn") or "").strip()
                it = by_id.get(eid)
                if not it or not text:
                    continue
                problem = story_en_problems(text, it["allowed"])
                if problem:
                    print(f"  ✗ {eid}: {problem}", file=sys.stderr)
                    still.append(it)
                    continue
                got[eid] = text
        pending = still
    return got, failed


def fill_draft(path: Path, *, apply: bool, batch: int, retries: int) -> int:
    draft = json.loads(path.read_text(encoding="utf-8"))
    data = draft.get("data") or {}
    events = data.get("events") or []
    todo = [
        e for e in events
        if (e.get("storyZh") or "").strip() and not (e.get("storyEn") or "").strip()
    ]
    draft_numbers = draft_year_numbers(events)
    items = [event_material(data, e, draft_numbers) for e in todo]
    print(f"{path.parent.name}: 事件 {len(events)}，待译故事 {len(items)}")
    if not items:
        return 0
    got, failed = llm_stories(items, batch, retries)
    print(f"  模型返回可用 {len(got)}/{len(items)}，失败批次 {failed}")
    if not apply or not got:
        return 0
    by_id = {e.get("id"): e for e in events}
    for eid, text in got.items():
        by_id[eid]["storyEn"] = text
    problems = validate_draft(
        data, int(draft.get("from", 0)), int(draft.get("to", 0)),
        dynasty_key=str(draft.get("dynastyKey") or ""),
        lore_indexes=lore_indexes(),
    )
    if problems:
        print(f"  ✗ 写回前校验失败：{problems[:3]}", file=sys.stderr)
        return 1
    path.write_text(json.dumps(draft, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    print(f"  已写回 {len(got)} 条英文故事 → {path}")
    return 0


def self_test() -> int:
    failures: list[str] = []
    allowed = {"605"}
    ok = ("In 605 the emperor ordered the first examinations. " * 12).strip()
    if story_en_problems(ok, allowed) is not None:
        failures.append("合规译文被判错：" + str(story_en_problems(ok, allowed)))
    if story_en_problems("太短。", allowed) is None:
        failures.append("含汉字的译文没有拦下")
    if story_en_problems("Short story about 605. " * 3, allowed) is None:
        failures.append("词数不足没有拦下")
    if story_en_problems(ok + " It lasted until 1380.", allowed) is None:
        failures.append("素材外年份（1380）没有拦下")
    # 「五十五万」这类中文数字：译成 550,000 是正确行为，不能被当成编造。
    if chinese_number_values("五十五万") != {"550000"}:
        failures.append("中文数字换算错误：" + str(chinese_number_values("五十五万")))
    if chinese_number_values("三百六十五") != {"365"}:
        failures.append("中文数字换算错误：" + str(chinese_number_values("三百六十五")))
    # 量词「两」不能当数字：银绢各二十万两 = 200000，不是 200002。
    if "200000" not in chinese_number_values("银绢各二十万两匹"):
        failures.append("量词「两」被当成数字：" + str(sorted(chinese_number_values("银绢各二十万两匹"))))
    if chinese_number_values("两万") != {"20000"}:
        failures.append("「两万」换算错误：" + str(chinese_number_values("两万")))
    if chinese_number_values("调兵十余万") != {"100000"}:
        failures.append("概数「十余万」换算错误：" + str(chinese_number_values("调兵十余万")))
    if english_scale_values("450 million taels") != {"450000000"}:
        failures.append("scale 词换算错误：" + str(english_scale_values("450 million taels")))
    allowed_approx = {"605", "100000", "450000000"}
    if story_en_problems(ok + " He marched with over 100,000 troops.", allowed_approx) is not None:
        failures.append("概数上界被误判：" + str(story_en_problems(ok + " He marched with over 100,000 troops.", allowed_approx)))
    if story_en_problems(ok + " The indemnity reached 450 million taels.", allowed_approx) is not None:
        failures.append("scale 词被误判：" + str(story_en_problems(ok + " The indemnity reached 450 million taels.", allowed_approx)))
    if chinese_number_values("七千万两") != {"70000000"}:
        failures.append("「七千万两」换算错误：" + str(chinese_number_values("七千万两")))
    allowed_qty = {"605"} | chinese_number_values("隋有户口五十五万")
    if story_en_problems(ok + " The registers listed 550,000 households.", allowed_qty) is not None:
        failures.append("千分位/中文数字换算被误判：" + str(story_en_problems(ok + " The registers listed 550,000 households.", allowed_qty)))
    if story_en_problems(ok + " The registers listed 620,000 households.", allowed_qty) is None:
        failures.append("素材外数量（620,000）没有拦下")
    # 同包事件年份属素材事实（「洪武元年」→1368），单条事件素材里没有也要放行。
    allowed_draft = {"605"} | draft_year_numbers([{"year": 1368}, {"year": -218}])
    if story_en_problems(ok + " The dynasty was founded in 1368.", allowed_draft) is not None:
        failures.append("同包年份被误判：" + str(story_en_problems(ok + " The dynasty was founded in 1368.", allowed_draft)))
    # 「次年」译成具体年份：±1 年放行，隔两年仍然拦。
    allowed_adjacent = {"605", "1130"} | {str(y) for y in (1129, 1130, 1131)}
    if story_en_problems(ok + " The fighting went on into 1129.", allowed_adjacent) is not None:
        failures.append("相邻年份被误判：" + str(story_en_problems(ok + " The fighting went on into 1129.", allowed_adjacent)))
    if story_en_problems(ok + " The fighting went on into 1127.", allowed_adjacent) is None:
        failures.append("隔年数字（1127）没有拦下")
    if story_en_problems(ok + " A battle took place in 218 BC.", allowed_draft) is not None:
        failures.append("公元前年份绝对值被误判：" + str(story_en_problems(ok + " A battle took place in 218 BC.", allowed_draft)))
    if extract_json_array('noise [{"id":"a","storyEn":"b"}] tail') is None:
        failures.append("能从噪声里提取 JSON 数组")
    if failures:
        for f in failures:
            print(f"  ✗ {f}", file=sys.stderr)
        print(f"fill_event_stories_en self-test FAILED（{len(failures)} 项）")
        return 1
    print("fill_event_stories_en self-test PASS（禁汉字 / 词数 / 中文数字换算 / 数字不得编造 / JSON 提取）")
    return 0


def main() -> int:
    ap = argparse.ArgumentParser(description="给朝代草稿的白话故事补英文译文（60–170 词）")
    ap.add_argument("--draft", type=Path, help="单份 draft.json")
    ap.add_argument("--all", action="store_true", help="data/drafts 下所有 draft.json")
    ap.add_argument("--apply", action="store_true", help="校验通过后写回（默认只看结果）")
    ap.add_argument("--dry-run", action="store_true", help="只统计待译数量，不调模型")
    ap.add_argument("--batch", type=int, default=4, help="每次请求的事件数（默认 4）")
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
            events = (draft.get("data") or {}).get("events") or []
            pending = [
                e for e in events
                if (e.get("storyZh") or "").strip() and not (e.get("storyEn") or "").strip()
            ]
            print(f"{path.parent.name}: 事件 {len(events)}，待译 {len(pending)}")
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
