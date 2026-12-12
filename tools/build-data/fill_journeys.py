#!/usr/bin/env python3
"""给朝代草稿补 JOURNEYS 维度（行旅路线，主键 `key`）。

为什么需要它：base `HISTORICAL_JOURNEYS` 只有 6 条（张骞、诸葛亮、玄奘、李白、苏轼、王阳明），
而界面「探索 · 行旅」页的入口就是这些路线。包能带 JOURNEYS，但 16 份草稿一份都没有。

**这一维完全确定性派生，不调用模型**：行旅 = 「某个人的事件序列按年连线」。站点直接取他自己的
事件（年份、事件地点、坐标、标题、正文），所以坐标、年份、地点不可能编错；模型参与只会引入
不一致。筛选规则：

- 人物在本包事件里至少出现 `MIN_STOPS=4` 次，且带坐标；
- 首末站跨年 ≥ `MIN_SPAN_YEARS=3`；
- 同一 (年, 地点) 只留一站（同年同地多条事件合成一站，取更长的正文）；
- 最多 `MAX_STOPS=8` 站（均匀抽样保首末，避免路线糊成一团）；
- `key` 直接用人物的 key（与 base 6 条行旅一致）。这一点是硬要求：界面按
  `repo.journeyForPerson(personKey)`（键相等）判断「这个人有没有行迹」，用别的命名方式会让
  行旅数据在包里、人物页永远不显示入口。

用法：
    python3 tools/build-data/fill_journeys.py --all --dry-run
    python3 tools/build-data/fill_journeys.py --draft data/drafts/tang-detail/draft.json --apply
"""
from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

# 英文侧校验：出现汉字说明把中文塞进了 En 字段（与 verify_packs 的 _CJK 同口径）。
CJK = re.compile(r"[\u3400-\u4dbf\u4e00-\u9fff\uf900-\ufaff]")
from generate_pack_draft import DRAFTS_ROOT, load_lore  # noqa: E402

MIN_STOPS = 4
MAX_STOPS = 8
MIN_SPAN_YEARS = 3
MAX_JOURNEYS = 3
DEFAULT_COLOR = "#a83b24"


def year_label(year: int) -> str:
    return f"前{-year}年" if year < 0 else f"{year}年"


def valid_coord(coord) -> bool:
    return (
        isinstance(coord, list)
        and len(coord) == 2
        and all(isinstance(v, (int, float)) for v in coord)
        and -180 <= float(coord[0]) <= 180
        and -90 <= float(coord[1]) <= 90
    )


def person_stops(events: list[dict], person_key: str) -> list[dict]:
    """按年排序、同年同地合并，返回该人物的行旅站点。"""
    rows = [
        ev for ev in events
        if person_key in (ev.get("persons") or []) and valid_coord(ev.get("coord")) and isinstance(ev.get("year"), int)
    ]
    rows.sort(key=lambda ev: (ev["year"], str(ev.get("site") or "")))
    merged: dict[tuple[int, str], dict] = {}
    for ev in rows:
        site = str(ev.get("site") or "").strip()
        slot = (int(ev["year"]), site)
        body = str(ev.get("storyZh") or ev.get("zh") or "").strip()
        body_en = str(ev.get("storyEn") or ev.get("en") or "").strip()
        if slot in merged:
            if len(body) > len(merged[slot]["descZh"]):
                merged[slot]["descZh"] = body
                merged[slot]["descEn"] = body_en[:420]
            continue
        merged[slot] = {
            "year": int(ev["year"]),
            "eraZh": "",
            "coord": [float(ev["coord"][0]), float(ev["coord"][1])],
            "ancientZh": site,
            "modernZh": "",
            "titleZh": str(ev.get("zh") or "").strip()[:28],
            "descZh": body[:160],
            "quoteZh": "",
            "ancientEn": str(ev.get("siteEn") or "").strip(),
            "modernEn": "",
            "titleEn": _first_sentence(body_en),
            "descEn": body_en[:420],
            "quoteEn": "",
            "via": [],
            "persons": [person_key],
        }
    return list(merged.values())


def year_en(year: int) -> str:
    """英文年份：221 BCE / 1948 CE（与 UI 层 yearText 同口径）。"""
    return f"{-year} BCE" if year < 0 else f"{year} CE"


def _first_sentence(text: str, limit: int = 90) -> str:
    """取英文首句做站点标题：到句号/分号/逗号截断，再兜底按词数截断。"""
    body = str(text or "").strip()
    if not body:
        return ""
    for mark in (". ", "; ", ", "):
        cut = body.find(mark)
        if 20 <= cut <= limit:
            body = body[:cut]
            break
    words = body.split()
    if len(words) > 14:
        body = " ".join(words[:14])
    return body.strip().rstrip(".,;:")


def sample_stops(stops: list[dict]) -> list[dict]:
    if len(stops) <= MAX_STOPS:
        return stops
    step = (len(stops) - 1) / (MAX_STOPS - 1)
    picked = [stops[round(i * step)] for i in range(MAX_STOPS)]
    return picked


def build_journeys(
    draft: dict,
    base_journey_keys: set[str],
    base_persons: dict[str, dict] | None = None,
) -> list[dict]:
    data = draft.get("data") or {}
    dynasty_key = str(draft.get("dynastyKey") or "").strip()
    events = data.get("events") or []
    persons = [p for p in data.get("persons") or [] if isinstance(p, dict)]
    by_key = {str(p.get("key") or "").strip(): p for p in persons}
    counts: dict[str, int] = {}
    for ev in events:
        for key in ev.get("persons") or []:
            counts[str(key)] = counts.get(str(key), 0) + 1
    ranked = sorted(counts.items(), key=lambda kv: (-kv[1], kv[0]))
    journeys: list[dict] = []
    for person_key, count in ranked:
        if len(journeys) >= MAX_JOURNEYS:
            break
        person_meta = by_key.get(person_key) or (base_persons or {}).get(person_key)
        if person_meta is None:
            continue
        key = person_key
        if key in base_journey_keys or any(j["key"] == key for j in journeys):
            continue
        stops = sample_stops(person_stops(events, person_key))
        if len(stops) < MIN_STOPS:
            continue
        if stops[-1]["year"] - stops[0]["year"] < MIN_SPAN_YEARS:
            continue
        person = person_meta
        zh = str(person.get("zh") or person_key).strip()
        en = str(person.get("en") or "").strip()
        journeys.append({
            "key": key,
            "dynastyKey": dynasty_key,
            "color": DEFAULT_COLOR,
            "shortZh": zh,
            "shortEn": en,
            "titleZh": f"{zh}行迹",
            "titleEn": f"Itinerary of {en}" if en else "",
            "spanZh": f"{year_label(stops[0]['year'])} — {year_label(stops[-1]['year'])}",
            "spanEn": f"{year_en(stops[0]['year'])} — {year_en(stops[-1]['year'])}",
            "stops": stops,
        })
    return journeys


def journey_problems(
    journey: dict,
    dynasty_key: str,
    base_person_keys: frozenset[str] = frozenset(),
) -> list[str]:
    problems: list[str] = []
    key = str(journey.get("key") or "").strip()
    # 行旅 key 必须等于人物 key：包内人物沿 own_<dynasty>_ 前缀，base 人物沿用其自身 key。
    if not key.startswith(f"own_{dynasty_key}_") and key not in base_person_keys:
        problems.append(f"key={key!r} 必须以 own_{dynasty_key}_ 开头，或是已知 base 人物 key（行旅 key = 人物 key）")
    if str(journey.get("dynastyKey") or "") != dynasty_key:
        problems.append("dynastyKey 与草稿不一致")
    for field in ("shortZh", "titleZh", "spanZh"):
        if not str(journey.get(field) or "").strip():
            problems.append(f"{field} 不能为空")
    for field in ("shortEn", "titleEn", "spanEn"):
        value = str(journey.get(field) or "").strip()
        if value and CJK.search(value):
            problems.append(f"{field} 含汉字（英文侧只能用英文）")
    stops = journey.get("stops") or []
    if len(stops) < 2:
        problems.append(f"stops 只有 {len(stops)} 站（至少 2）")
    last_year = None
    for index, stop in enumerate(stops):
        if not isinstance(stop.get("year"), int):
            problems.append(f"stops[{index}].year 不是整数")
            continue
        if last_year is not None and stop["year"] < last_year:
            problems.append(f"stops[{index}] 年份倒退（{last_year} → {stop['year']}）")
        last_year = stop["year"]
        if not valid_coord(stop.get("coord")):
            problems.append(f"stops[{index}].coord 不是合法坐标")
        for field in ("ancientZh", "titleZh"):
            if not str(stop.get(field) or "").strip():
                problems.append(f"stops[{index}].{field} 不能为空")
        for field in ("ancientEn", "titleEn", "descEn"):
            value = str(stop.get(field) or "").strip()
            if value and CJK.search(value):
                problems.append(f"stops[{index}].{field} 含汉字（英文侧只能用英文）")
    return problems


def self_test() -> int:
    failures: list[str] = []

    def check(name: str, cond: bool) -> None:
        if not cond:
            failures.append(name)

    draft = {
        "dynastyKey": "tang",
        "data": {
            "persons": [{"key": "own_tang_p_li", "zh": "李某人"}],
            "events": [
                {"year": 755, "site": "长安", "coord": [108.9, 34.3], "zh": "出长安", "persons": ["own_tang_p_li"]},
                {"year": 756, "site": "马嵬", "coord": [108.35, 34.28], "zh": "马嵬之变", "storyZh": "故事" * 40,
                 "persons": ["own_tang_p_li"]},
                {"year": 756, "site": "马嵬", "coord": [108.35, 34.28], "zh": "同日再记", "persons": ["own_tang_p_li"]},
                {"year": 758, "site": "成都", "coord": [104.06, 30.67], "zh": "入蜀", "persons": ["own_tang_p_li"]},
                {"year": 759, "site": "江陵", "coord": [112.24, 30.33], "zh": "东下", "persons": ["own_tang_p_li"]},
            ],
        },
    }
    got = build_journeys(draft, set())
    check("产出 1 条行旅", len(got) == 1)
    journey = got[0]
    check("同年同地合并成一站", len(journey["stops"]) == 4)
    check("站序按年", [s["year"] for s in journey["stops"]] == [755, 756, 758, 759])
    check("标题含人名", journey["titleZh"] == "李某人行迹")
    check("key 必须等于人物 key", journey["key"] == "own_tang_p_li")
    check("合法行旅通过校验", journey_problems(journey, "tang") == [])

    too_few = {"dynastyKey": "tang", "data": {"persons": [{"key": "a", "zh": "甲"}], "events": [
        {"year": 700, "site": "长安", "coord": [108.9, 34.3], "zh": "一", "persons": ["a"]},
        {"year": 701, "site": "洛阳", "coord": [112.45, 34.62], "zh": "二", "persons": ["a"]},
    ]}}
    check("少于 4 站不出行旅", build_journeys(too_few, set()) == [])

    short_span = {"dynastyKey": "tang", "data": {"persons": [{"key": "b", "zh": "乙"}], "events": [
        {"year": 700, "site": "长安", "coord": [108.9, 34.3], "zh": "一", "persons": ["b"]},
        {"year": 701, "site": "洛阳", "coord": [112.45, 34.62], "zh": "二", "persons": ["b"]},
        {"year": 701, "site": "汴州", "coord": [114.35, 34.79], "zh": "三", "persons": ["b"]},
        {"year": 701, "site": "宋州", "coord": [115.65, 34.41], "zh": "四", "persons": ["b"]},
    ]}}
    check("跨度不足不出行旅", build_journeys(short_span, set()) == [])

    bad = dict(journey, stops=list(reversed(journey["stops"])))
    check("站序倒退要拦", bool(journey_problems(bad, "tang")))
    check("dynastyKey 不一致要拦", bool(journey_problems(journey, "song")))

    # base 人物：默认不派生（人物不在本包 persons 里）；--include-base 时按 base 人物 key 派生。
    base_subject = {"dynastyKey": "sui", "data": {"persons": [], "events": [
        {"year": 581, "site": "长安", "coord": [108.9, 34.3], "zh": "受禅", "persons": ["yangjian"]},
        {"year": 583, "site": "洛阳", "coord": [112.45, 34.62], "zh": "营洛", "persons": ["yangjian"]},
        {"year": 589, "site": "建康", "coord": [118.8, 32.06], "zh": "平陈", "persons": ["yangjian"]},
        {"year": 592, "site": "长安", "coord": [108.9, 34.3], "zh": "还京", "persons": ["yangjian"]},
    ]}}
    check("默认不给 base 人物派生行旅", build_journeys(base_subject, set()) == [])
    base_people = {"yangjian": {"key": "yangjian", "zh": "杨坚", "en": "Yang Jian"}}
    base_got = build_journeys(base_subject, set(), base_people)
    check("include-base 后派生 base 人物行旅", len(base_got) == 1 and base_got[0]["key"] == "yangjian")
    check("base 人物行旅通过校验", journey_problems(base_got[0], "sui", frozenset({"yangjian"})) == [])
    check("未知 base key 仍要拦", bool(journey_problems(base_got[0], "sui")))

    if failures:
        for name in failures:
            print(f"FAIL {name}", file=sys.stderr)
        return 1
    print("fill_journeys self-test PASS（同年同地合并 / 站序 / 最少站数 / 跨度 / base 人物 / 校验）")
    return 0


def fill_draft(path: Path, *, apply: bool, refresh: bool = False, include_base: bool = False) -> int:
    draft = json.loads(path.read_text(encoding="utf-8"))
    dynasty_key = str(draft.get("dynastyKey") or path.parent.name)
    lore = load_lore()
    base_journey_keys = {str(j.get("key") or "") for j in lore.get("HISTORICAL_JOURNEYS") or []}
    base_persons = {
        str(p.get("key") or ""): p
        for p in lore.get("PERSON_PROFILES") or []
        if isinstance(p, dict) and str(p.get("key") or "").strip()
    } if include_base else None
    base_person_keys = frozenset(base_persons or ())
    data = draft.setdefault("data", {})
    existing = {str(j.get("key") or ""): j for j in data.get("journeys") or [] if isinstance(j, dict)}
    # --refresh：已有行旅整条重建（派生规则改了，比如这次给站点补英文侧）。
    # 派生是确定性的，重建不会丢人工内容——本维从来没有人手写字段。
    if refresh:
        existing = {}
    fresh = [
        j for j in build_journeys(draft, base_journey_keys, base_persons)
        if j["key"] not in existing
    ]
    print(f"{path.parent.name}: 已有 {len(existing)}，新派生 {len(fresh)} → {[j['titleZh'] for j in fresh]}")
    if not apply or not fresh:
        return 0
    for journey in fresh:
        problems = journey_problems(journey, dynasty_key, base_person_keys)
        if problems:
            print(f"  ✗ {journey.get('key')}: {'; '.join(problems)}", file=sys.stderr)
            continue
        existing[journey["key"]] = journey
    data["journeys"] = list(existing.values())
    path.write_text(json.dumps(draft, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    print(f"  已写回 {len(data['journeys'])} 条行旅 → {path}")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description="给朝代草稿补 JOURNEYS 维度（确定性派生）")
    parser.add_argument("--draft", type=Path, action="append", default=None)
    parser.add_argument("--all", action="store_true")
    parser.add_argument("--apply", action="store_true")
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--refresh", action="store_true", help="重建已有行旅（派生规则变更后补齐字段）")
    parser.add_argument(
        "--include-base",
        action="store_true",
        help="允许把 base 人物（杨坚、柴荣等不在本包 persons 里的人物）也派生为行旅；key 沿用 base 人物 key",
    )
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args()

    if args.self_test:
        return self_test()
    drafts: list[Path] = list(args.draft or [])
    if args.all:
        drafts = sorted(DRAFTS_ROOT.glob("*/draft.json"))
    if not drafts:
        parser.error("需要 --draft 或 --all")
    if args.dry_run:
        lore = load_lore()
        base_keys = {str(j.get("key") or "") for j in lore.get("HISTORICAL_JOURNEYS") or []}
        base_persons = {
            str(p.get("key") or ""): p
            for p in lore.get("PERSON_PROFILES") or []
            if isinstance(p, dict) and str(p.get("key") or "").strip()
        } if args.include_base else None
        for path in drafts:
            draft = json.loads(path.read_text(encoding="utf-8"))
            got = build_journeys(draft, base_keys, base_persons)
            print(f"{path.parent.name}: {len(got)} 条 → {[(j['titleZh'], len(j['stops'])) for j in got]}")
        return 0
    rc = 0
    for path in drafts:
        rc |= fill_draft(path, apply=args.apply, refresh=args.refresh, include_base=args.include_base)
    return rc


if __name__ == "__main__":
    raise SystemExit(main())
