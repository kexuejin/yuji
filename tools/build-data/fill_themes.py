#!/usr/bin/env python3
"""给朝代草稿补 THEMES 专题（多视角关系图谱入口，`themes[]`）。

为什么需要它：THEMES 维度运行期与门禁都已就绪，但 16 个朝代包里只有 tang-shi / xihan-wudi
带专题 —— 用户在「专题」里看不到其它朝代。本工具只做**引用拼装**：人物、事件、城池都必须
来自草稿里已有的实体，模型只负责挑角度、写标题与副标题，编不出新实体。

硬规则（`theme_problems()` 与自测同口径）：

- `id` 以 `own_<朝代>_theme_` 开头且全局唯一；
- `titleZh` 4–24 字、`subtitleZh` 10–80 字、`titleEn` 3–12 词且不含汉字；
- `yearFrom` ≤ `yearTo`，且落在朝代窗口内；
- `personKeys` ≥ 2 且全部在草稿 `persons[]`（含 base 引用）里；
- `eventIds` ≥ 2 且全部在草稿 `events[]` 里；
- `cityModerns` 可空，但给了就必须是草稿事件地点里出现过的城池。

用法：
    python3 tools/build-data/fill_themes.py --all --dry-run
    python3 tools/build-data/fill_themes.py --draft data/drafts/tang-detail/draft.json --apply --per-pack 3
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

# base 画像索引：写回前校验必须带上，否则「人物是否真的存在」无从判断
# （不带索引时 person_keys 为空，校验会整段跳过 —— 又是一次假绿）。
_LORE_INDEXES: dict | None = None


def lore_indexes() -> dict:
    global _LORE_INDEXES
    if _LORE_INDEXES is None:
        _LORE_INDEXES = build_lore_indexes(load_lore())
    return _LORE_INDEXES

SYSTEM = "You design cross-cutting historical themes for a Chinese historical atlas app. Output JSON only."
CJK = re.compile(r"[\u3400-\u4dbf\u4e00-\u9fff\uf900-\ufaff]")
THEME_PREFIX = "own_{dynasty}_theme_"
MIN_TITLE, MAX_TITLE = 4, 24
MIN_SUBTITLE, MAX_SUBTITLE = 10, 80
MIN_PERSONS, MIN_EVENTS = 2, 2


def extract_json_array(raw: str) -> list | None:
    start, end = raw.find("["), raw.rfind("]")
    if start < 0 or end <= start:
        return None
    try:
        value = json.loads(raw[start:end + 1])
    except json.JSONDecodeError:
        return None
    return value if isinstance(value, list) else None


def theme_problems(
    theme: dict,
    *,
    dynasty_key: str,
    from_year: int,
    to_year: int,
    person_keys: set[str],
    event_ids: set[str],
    city_names: set[str],
    taken_ids: set[str],
) -> list[str]:
    """专题的确定性规则；返回问题列表，空表示通过。"""
    problems: list[str] = []
    tid = str(theme.get("id") or "").strip()
    if not tid.startswith(THEME_PREFIX.format(dynasty=dynasty_key)):
        problems.append(f"id 必须以 own_{dynasty_key}_theme_ 开头：{tid!r}")
    if tid in taken_ids:
        problems.append(f"id 重复：{tid}")

    title = str(theme.get("titleZh") or "").strip()
    if not MIN_TITLE <= len(title) <= MAX_TITLE:
        problems.append(f"titleZh 长度 {len(title)} 不在 {MIN_TITLE}–{MAX_TITLE}")

    subtitle = str(theme.get("subtitleZh") or "").strip()
    if not MIN_SUBTITLE <= len(subtitle) <= MAX_SUBTITLE:
        problems.append(f"subtitleZh 长度 {len(subtitle)} 不在 {MIN_SUBTITLE}–{MAX_SUBTITLE}")

    title_en = str(theme.get("titleEn") or "").strip()
    if CJK.search(title_en):
        problems.append("titleEn 含汉字")
    elif not 3 <= len(title_en.split()) <= 14:
        problems.append(f"titleEn 词数 {len(title_en.split())} 不在 3–14")

    ty_from, ty_to = theme.get("yearFrom"), theme.get("yearTo")
    if not isinstance(ty_from, int) or not isinstance(ty_to, int):
        problems.append("yearFrom/yearTo 必须是整数")
    elif ty_from > ty_to:
        problems.append(f"yearFrom={ty_from} > yearTo={ty_to}")
    elif ty_from < from_year or ty_to > to_year:
        problems.append(f"年份 {ty_from}–{ty_to} 超出朝代窗口 {from_year}–{to_year}")

    persons = theme.get("personKeys") or []
    if len(persons) < MIN_PERSONS:
        problems.append(f"personKeys 至少 {MIN_PERSONS} 个")
    for key in persons:
        if key not in person_keys:
            problems.append(f"悬空人物引用 {key}")

    events = theme.get("eventIds") or []
    if len(events) < MIN_EVENTS:
        problems.append(f"eventIds 至少 {MIN_EVENTS} 个")
    for ev_id in events:
        if ev_id not in event_ids:
            problems.append(f"悬空事件引用 {ev_id}")

    for city in theme.get("cityModerns") or []:
        if city not in city_names:
            problems.append(f"城池 {city} 不在本包事件地点里")

    return problems


def draft_material(draft: dict) -> dict:
    data = draft.get("data") or {}
    dynasty = str(draft.get("dynastyKey") or "")
    from_year = int(draft.get("from", 0))
    to_year = int(draft.get("to", 0))
    events = data.get("events") or []
    persons = data.get("persons") or []
    return {
        "dynastyKey": dynasty,
        "from": from_year,
        "to": to_year,
        "events": events,
        "persons": persons,
        "person_keys": {str(p.get("key")) for p in persons if p.get("key")},
        "event_ids": {str(e.get("id")) for e in events if e.get("id")},
        "city_names": {str(e.get("site")) for e in events if e.get("site")},
        "taken_ids": {str(t.get("id")) for t in data.get("themes") or [] if t.get("id")},
    }


def build_prompt(mat: dict, count: int, taken_ids: set[str] | None = None) -> str:
    persons = [
        f"- {p.get('key')} {p.get('zh')} {p.get('span') or ''}".strip()
        for p in mat["persons"][:60]
    ]
    events = [
        f"- {e.get('id')} {e.get('year')} {e.get('site')} {(e.get('zh') or '')[:40]}".strip()
        for e in mat["events"][:80]
    ]
    return (
        f"朝代 {mat['dynastyKey']}（{mat['from']}–{mat['to']}）。请设计 {count} 个横切专题，"
        "每个专题要能串起不同人物与事件、回答一个普通读者会好奇的问题"
        "（例如：科举如何改变命运、漕运如何养都城、边境贸易与战争、宗教与城市生活、女性的位置）。\n"
        "硬性要求：\n"
        f"1. personKeys 只能**逐字复制**下面人物列表里的 key，至少 {MIN_PERSONS} 个；"
        "严禁自己编造 key（包括看起来像 own_xxx 的写法），列表里没有的人一律不要引用；\n"
        f"2. eventIds 只能取自下面的事件 id，至少 {MIN_EVENTS} 个；\n"
        "3. yearFrom/yearTo 必须落在朝代窗口内，且覆盖所引事件；\n"
        "4. cityModerns 可留空，给了就必须是下面事件地点里出现过的地名；\n"
        f"5. id 形如 own_{mat['dynastyKey']}_theme_<短英文名>，全局唯一；\n"
        f"6. titleZh {MIN_TITLE}–{MAX_TITLE} 字，subtitleZh {MIN_SUBTITLE}–{MAX_SUBTITLE} 字，"
        "titleEn 3–14 个英文单词；\n"
        '7. 只输出 JSON 数组：[{"id","titleZh","titleEn","subtitleZh","yearFrom","yearTo",'
        '"personKeys":[],"eventIds":[],"cityModerns":[]}]，不要解释。\n\n'
        "人物：\n" + "\n".join(persons) + "\n\n事件：\n" + "\n".join(events) + "\n\n"
        "事件地点：" + "、".join(sorted(mat["city_names"])[:40])
        + ("\n\n已被占用的专题 id（不得重复使用）：" + "、".join(sorted(taken_ids)) if taken_ids else "")
    )


def llm_themes(mat: dict, count: int, batch: int, retries: int) -> list[dict]:
    base_url = os.environ.get("YUJI_LLM_BASE_URL", "").strip()
    api_key = os.environ.get("YUJI_LLM_API_KEY", "").strip()
    model = os.environ.get("YUJI_LLM_MODEL", "").strip()
    if not base_url or not model:
        raise SystemExit("缺少 YUJI_LLM_BASE_URL / YUJI_LLM_MODEL（API key 视网关而定）")

    accepted: list[dict] = []
    remaining = count
    for round_no in range(1, 4):
        if remaining <= 0:
            break
        chunk = min(batch, remaining)
        raw = ""
        for attempt in range(1, retries + 1):
            try:
                taken_now = set(mat["taken_ids"]) | {t["id"] for t in accepted}
                raw = call_llm(base_url, api_key, model, SYSTEM, build_prompt(mat, chunk, taken_now))
                break
            except Exception as exc:  # 网关断连/超时
                print(f"  第 {round_no} 轮第 {attempt} 次请求失败：{exc}", file=sys.stderr)
                raw = ""
        rows = extract_json_array(raw) or []
        if not rows:
            print(f"  第 {round_no} 轮没有拿到可用 JSON", file=sys.stderr)
            continue
        taken = set(mat["taken_ids"]) | {t["id"] for t in accepted}
        for row in rows:
            if not isinstance(row, dict):
                continue
            theme = {
                "id": str(row.get("id") or "").strip(),
                "titleZh": str(row.get("titleZh") or "").strip(),
                "titleEn": str(row.get("titleEn") or "").strip(),
                "subtitleZh": str(row.get("subtitleZh") or "").strip(),
                "yearFrom": row.get("yearFrom"),
                "yearTo": row.get("yearTo"),
                "personKeys": [str(k) for k in (row.get("personKeys") or [])],
                "eventIds": [str(k) for k in (row.get("eventIds") or [])],
                "cityModerns": [str(c) for c in (row.get("cityModerns") or [])],
            }
            problems = theme_problems(
                theme,
                dynasty_key=mat["dynastyKey"],
                from_year=mat["from"],
                to_year=mat["to"],
                person_keys=mat["person_keys"],
                event_ids=mat["event_ids"],
                city_names=mat["city_names"],
                taken_ids=taken,
            )
            if problems:
                print(f"  ✗ {theme['id']}: {'; '.join(problems[:3])}", file=sys.stderr)
                continue
            accepted.append(theme)
            taken.add(theme["id"])
            remaining -= 1
            if remaining <= 0:
                break
    return accepted


def fill_draft(path: Path, *, apply: bool, per_pack: int, batch: int, retries: int,
               refresh: bool) -> int:
    draft = json.loads(path.read_text(encoding="utf-8"))
    data = draft.setdefault("data", {})
    existing = data.get("themes") or []
    need = per_pack if refresh else per_pack - len(existing)
    if need <= 0:
        print(f"{path.parent.name}: 已有专题 {len(existing)} 个，够 {per_pack} 个，跳过（--refresh 才重做）")
        return 0
    mat = draft_material(draft)
    print(f"{path.parent.name}: 人物 {len(mat['persons'])}，事件 {len(mat['events'])}，目标专题 {per_pack}")
    if not mat["persons"] or not mat["events"]:
        print("  素材不足，跳过")
        return 0
    got = llm_themes(mat, need, batch, retries)
    print(f"  可用专题 {len(got)}/{need}")
    if not apply or not got:
        for theme in got:
            print("   ·", theme["titleZh"], theme["yearFrom"], "–", theme["yearTo"])
        return 0
    data["themes"] = (got if refresh else existing + got)
    problems = validate_draft(
        data, int(draft.get("from", 0)), int(draft.get("to", 0)),
        dynasty_key=str(draft.get("dynastyKey") or ""),
        lore_indexes=lore_indexes(),
    )
    if problems:
        print(f"  ✗ 写回前校验失败：{problems[:3]}", file=sys.stderr)
        return 1
    path.write_text(json.dumps(draft, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    print(f"  已写回 {len(got)} 个专题 → {path}")
    return 0


def self_test() -> int:
    failures: list[str] = []
    person_keys = {"libai", "dufu", "own_tang_pe_cencan"}
    event_ids = {"e1", "e2"}
    cities = {"西安", "洛阳"}
    base = {
        "id": "own_tang_theme_poetry",
        "titleZh": "盛唐诗路",
        "titleEn": "High Tang Poetry Routes",
        "subtitleZh": "李白杜甫高适梁宋同游与入蜀交游。",
        "yearFrom": 742,
        "yearTo": 765,
        "personKeys": ["libai", "dufu"],
        "eventIds": ["e1", "e2"],
        "cityModerns": ["西安"],
    }

    def run(theme, **over):
        kw = dict(
            dynasty_key="tang", from_year=618, to_year=907,
            person_keys=person_keys, event_ids=event_ids, city_names=cities,
            taken_ids=set(),
        )
        kw.update(over)
        return theme_problems(theme, **kw)

    if run(base):
        failures.append("合规专题被判错：" + "; ".join(run(base)))
    if not run({**base, "personKeys": ["nobody", "libai"]}):
        failures.append("悬空人物没有拦下")
    if not run({**base, "eventIds": ["e1", "missing"]}):
        failures.append("悬空事件没有拦下")
    if not run({**base, "yearFrom": 1000}):
        failures.append("超出朝代窗口没有拦下")
    if not run({**base, "titleZh": "诗"}):
        failures.append("标题过短没有拦下")
    if not run({**base, "titleEn": "唐诗"}):
        failures.append("英文标题含汉字没有拦下")
    if not run(base, taken_ids={"own_tang_theme_poetry"}):
        failures.append("重复 id 没有拦下")
    if not run({**base, "personKeys": ["libai"], "eventIds": ["e1"]}):
        failures.append("人物/事件数量不足没有拦下")
    if not run({**base, "cityModerns": ["杭州"]}):
        failures.append("未知城池没有拦下")
    if extract_json_array('noise [{"id":"x"}] tail') is None:
        failures.append("能从噪声里提取 JSON 数组")
    if failures:
        for f in failures:
            print(f"  ✗ {f}", file=sys.stderr)
        print(f"fill_themes self-test FAILED（{len(failures)} 项）")
        return 1
    print("fill_themes self-test PASS（引用存在性 / 年份窗口 / 长度 / id 唯一 / JSON 提取）")
    return 0


def main() -> int:
    ap = argparse.ArgumentParser(description="给朝代草稿补 THEMES 专题（引用草稿已有实体）")
    ap.add_argument("--draft", type=Path, help="单份 draft.json")
    ap.add_argument("--all", action="store_true", help="data/drafts 下所有 draft.json")
    ap.add_argument("--apply", action="store_true", help="校验通过后写回（默认只打印）")
    ap.add_argument("--dry-run", action="store_true", help="只统计素材，不调模型")
    ap.add_argument("--per-pack", type=int, default=3, help="每份草稿补几个专题（默认 3）")
    ap.add_argument("--batch", type=int, default=2, help="每次请求生成几个（默认 2）")
    ap.add_argument("--retries", type=int, default=3, help="单次请求最多尝试次数（默认 3）")
    ap.add_argument("--workers", type=int, default=1, help="并发处理的朝代草稿数（每份草稿只由一个线程写）")
    ap.add_argument("--refresh", action="store_true", help="已有专题也重新生成（覆盖）")
    ap.add_argument("--self-test", action="store_true", help="运行离线自测")
    args = ap.parse_args()

    if args.self_test:
        return self_test()
    if not args.draft and not args.all:
        ap.error("需要 --draft 或 --all")

    targets = sorted(DRAFTS_ROOT.glob("*/draft.json")) if args.all else [args.draft]

    if args.dry_run:
        for path in targets:
            draft = json.loads(path.read_text(encoding="utf-8"))
            mat = draft_material(draft)
            have = len((draft.get("data") or {}).get("themes") or [])
            print(f"{path.parent.name}: 人物 {len(mat['persons'])}，事件 {len(mat['events'])}，现有专题 {have}")
        return 0

    kwargs = dict(apply=args.apply, per_pack=args.per_pack, batch=args.batch,
                  retries=args.retries, refresh=args.refresh)
    if args.workers <= 1:
        return max((fill_draft(p, **kwargs) for p in targets), default=0)

    rc = 0
    with ThreadPoolExecutor(max_workers=args.workers) as pool:
        futures = {pool.submit(fill_draft, p, **kwargs): p for p in targets}
        for fut in as_completed(futures):
            rc = max(rc, fut.result())
    return rc


if __name__ == "__main__":
    sys.exit(main())
