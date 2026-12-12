#!/usr/bin/env python3
"""为朝代详包补「成语 / 典故」维度（IDIOMS）。

为什么要有这个工具：成语天然挂在「事件、人物、城池、年份」四个实体上，
手写一条要同时保证四字格写法、拼音音节、白话故事、正史出处、实体可跳；
让模型起草、让确定性校验把关，人工只审「这条该不该算这个朝代的」。

三条权威规则（都由本工具执行，不靠模型自觉）：
1. **跨包唯一**：`data/registry/idioms.json` 是唯一权威源，一条成语只归一个包。
   已登记的成语不会再让模型写，模型再犯就按「已被 <包> 收录」丢弃。
2. **可核验出处**：`sourceBook` 必须命中正史/典籍/文集笔记白名单（见 verify_packs.IDIOM_SOURCE_BOOKS），`sourceLoc` 写卷次/篇目，
   网络来源不算出处。
3. **实体必须能跳**：personKeys / eventId 必须能解析到 base 或本包实体，年份与所挂事件相差 ≤2 年
   （界面上「跳到这一年」不能跳到错的地方）。

用法：
  python3 tools/build-data/fill_idioms.py --check                    # 只校验现有草稿与登记表
  python3 tools/build-data/fill_idioms.py --packs tang-detail --target 10 --apply
  python3 tools/build-data/fill_idioms.py --dynasties zhanguo,qin --target 8 --apply
  python3 tools/build-data/fill_idioms.py --packs tang-detail --dry-run   # 只打印模型输出不落盘

环境变量（与 generate_pack_draft.py 同口径）：YUJI_LLM_BASE_URL / YUJI_LLM_API_KEY / YUJI_LLM_MODEL，
可选 YUJI_LLM_MAX_TOKENS / YUJI_LLM_REASONING_EFFORT / YUJI_LLM_SESSION_ID / YUJI_LLM_TIMEOUT_SEC。
"""

from __future__ import annotations

import argparse
import concurrent.futures
import fcntl
import json
import os
import re
import sys
from pathlib import Path
from typing import Any

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(Path(__file__).resolve().parent))

from generate_pack_draft import DYNASTY_PRESETS, call_llm  # noqa: E402
from verify_packs import IDIOM_SOURCE_BOOKS, IDIOM_KINDS  # noqa: E402

DRAFTS_ROOT = ROOT / "data" / "drafts"
LORE_PATH = ROOT / "composeApp/src/commonMain/composeResources/files/atlas/lore.json.gz"
REGISTRY_PATH = ROOT / "data" / "registry" / "idioms.json"
HAN = re.compile(r"[\u3400-\u4dbf\u4e00-\u9fff\uf900-\ufaff]")

SYSTEM = (
    "你是中国历史普及编辑，为一部历史地图 App 写「成语/典故」条目。"
    "你只输出 JSON，不要解释。事实必须可核验，宁可少写一条，也不要编造出处。"
)


def load_registry(path: Path) -> dict[str, Any]:
    if not path.is_file():
        return {"schemaVersion": 1, "idioms": {}}
    data = json.loads(path.read_text(encoding="utf-8"))
    data.setdefault("idioms", {})
    return data


def save_registry(path: Path, reg: dict[str, Any]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(reg, ensure_ascii=False, indent=2, sort_keys=True) + "\n", encoding="utf-8")


def merge_save_registry(path: Path, entries: dict[str, str]) -> None:
    """多进程并发写登记表：文件锁 + 写入前重读，后到者只补自己的键。

    为什么要锁：4 条流水线各自跑一个 fill_idioms 进程，结束时都整文件覆盖写，
    谁后写谁赢，会丢掉别人的成语归属（表现为 check_all 里「未登记」）。
    """
    path.parent.mkdir(parents=True, exist_ok=True)
    lock_path = path.with_suffix(path.suffix + ".lock")
    with lock_path.open("w") as lock:
        fcntl.flock(lock.fileno(), fcntl.LOCK_EX)
        current = load_registry(path)
        for name, owner in entries.items():
            current["idioms"].setdefault(name, owner)
        path.write_text(json.dumps(current, ensure_ascii=False, indent=2, sort_keys=True) + "\n", encoding="utf-8")
        fcntl.flock(lock.fileno(), fcntl.LOCK_UN)


def draft_payload(draft: dict[str, Any]) -> dict[str, Any]:
    """草稿正文容器。build_packs 读 `envelope["data"]`，所以维度必须写在这里。

    早期版本把 idioms 写在 envelope 顶层，构建器看不见（包能过门禁但没有该维度）；
    `--sync-registry` 之前先跑 `migrate_legacy()` 把它们搬进 data。
    """
    payload = draft.get("data")
    if not isinstance(payload, dict):
        payload = {}
        draft["data"] = payload
    return payload


def payload_idioms(draft: dict[str, Any]) -> list[dict[str, Any]]:
    payload = draft.get("data") if isinstance(draft.get("data"), dict) else {}
    rows = payload.get("idioms") if isinstance(payload, dict) else None
    if not rows:
        rows = draft.get("idioms")
    return [r for r in rows or [] if isinstance(r, dict)]


def migrate_legacy(draft: dict[str, Any]) -> bool:
    """把顶层 idioms 搬进 data.idioms；返回是否发生了迁移。"""
    top = draft.pop("idioms", None)
    if not isinstance(top, list):
        return False
    payload = draft_payload(draft)
    merged = [r for r in (payload.get("idioms") or []) if isinstance(r, dict)]
    seen = {str(r.get("idiomZh") or "").strip() for r in merged}
    for row in top:
        if isinstance(row, dict) and str(row.get("idiomZh") or "").strip() not in seen:
            merged.append(row)
    payload["idioms"] = merged
    return True


def dynasty_of(folder: str) -> str | None:
    for key, preset in DYNASTY_PRESETS.items():
        if preset["packId"] == folder:
            return key
    return None


def slugify_pinyin(pinyin: str) -> str:
    """拼音带声调数字 → 稳定 id 片段（po4fu3chen2zhou1 → pofuchenzhou）。"""
    tokens = [re.sub(r"[0-5]", "", t) for t in pinyin.split()]
    slug = "".join(tokens)
    return re.sub(r"[^a-z]", "", slug.lower())[:40] or "idiom"


def plan_items(draft: dict[str, Any], limit: int) -> tuple[list[dict[str, Any]], list[dict[str, Any]]]:
    """给模型看的「本朝代素材」：挑事件与人物，控制 prompt 体积。"""
    events = [e for e in draft.get("events") or [] if isinstance(e, dict)][:limit]
    persons = [p for p in draft.get("persons") or [] if isinstance(p, dict)][: max(6, limit // 3)]
    return [
        {
            "id": str(e.get("id", "")),
            "year": e.get("year"),
            "site": str(e.get("site") or ""),
            "title": str(e.get("zh") or "")[:24],
            "persons": (e.get("persons") or [])[:4],
        }
        for e in events
    ], [
        {"key": str(p.get("key", "")), "zh": str(p.get("zh") or ""), "span": p.get("span")}
        for p in persons
    ]


def build_prompt(
    dynasty_key: str,
    preset: dict[str, Any],
    events: list[dict[str, Any]],
    persons: list[dict[str, Any]],
    forbidden: list[str],
    target: int,
) -> str:
    book_list = "、".join(sorted(IDIOM_SOURCE_BOOKS)[:40])
    ev_lines = "\n".join(
        f"- {e['year']} {e['title']} @{e['site']} id={e['id']}" for e in events
    )
    person_lines = "\n".join(f"- {p['key']} {p['zh']} span={p['span']}" for p in persons)
    return f"""为朝代「{preset['zh']}」（dynastyKey={dynasty_key}，{preset['from']}…{preset['to']}）
写 {target} 条成语/典故。要求：

1. 必须是这一朝代（或更早）形成、且与这一朝代人物/事件/地点有关的成语、典故或俗语。
   不要写汉代以后才出现的成语安到先秦；不确定形成年代就换一条。
2. kind 三选一：CHENGYU（四字格，必须恰好 4 个汉字）/ PROVERB（谚语俗语，4–20 字）/ ALLUSION（典故，4–20 字）。
3. pinyin：逐字拼音，小写 + 声调数字（例：po4 fu3 chen2 zhou1），音节数必须等于汉字数。
4. meaningZh：6–80 字，直白解释这个成语现在怎么用。
5. storyZh：60–320 字的白话故事——谁、什么时候、做了什么、为什么成了这个成语。要有画面感，写成给中学生看的故事，不要抄词典。
6. meaningEn / storyEn：英文释义与英文故事（英文界面直接显示，不许出现汉字）。
   meaningEn 4–60 词，storyEn 40–220 词。
7. sourceBook：出处古籍，只能从这份白名单里选：{book_list}；`sourceLoc` 必须写卷次/篇目（如「卷七 项羽本纪」「第五回」）。正史不载的诗文典故，选对应的文集/笔记（如 苏轼文集、日知录、己亥杂诗），不要写 wikisource。
   sourceLoc 写卷次/篇目（如「卷七 项羽本纪」）。出处必须真实存在；记不清就换一条你确定的故事。
8. year：典故发生的年份（负数为公元前）；dynastyKey 必须写 "{dynasty_key}"。
9. personKeys：主角人物，必须从下面人物列表里选 key（可为空数组）。
10. eventId：若能对应到下面某条事件，填它的 id；对应不上填 null。
11. placeModerns：相关现代地名，可为空数组。
12. tags：2–4 个标签，如「起源」「战争」「外交」。
13. id：写成 own_{dynasty_key}_idm_<拼音连写>，例 own_{dynasty_key}_idm_pofuchenzhou。

本朝代事件（可挂 eventId）：
{ev_lines}

本朝代人物（可挂 personKeys）：
{person_lines}

以下成语已被其它朝代包收录，禁止重复（也不要写同义变体来绕过）：
{("、".join(forbidden) if forbidden else "（无）")}

只输出 JSON：{{"idioms":[{{
  "id": "...", "idiomZh": "...", "pinyin": "...", "kind": "CHENGYU",
  "meaningZh": "...", "meaningEn": "...", "storyZh": "...", "storyEn": "...",
  "year": -206, "dynastyKey": "{dynasty_key}",
  "personKeys": ["..."], "eventId": null, "placeModerns": ["..."],
  "sourceBook": "史记", "sourceLoc": "卷七 项羽本纪", "tags": ["战争"]
}}]}}"""


def _salvage_objects(text: str) -> list[dict[str, Any]]:
    """从语法坏掉的输出里逐个抢救完整对象（模型偶尔把引号/逗号写坏）。

    用 JSONDecoder.raw_decode 在每个 `{` 位置尝试解码：成功就跳过该对象继续往后，
    失败就右移一个字符。这样「数组里第 3 条坏了」不会连累第 1、2 条。
    """
    decoder = json.JSONDecoder()
    found: list[dict[str, Any]] = []
    i = 0
    while i < len(text):
        j = text.find("{", i)
        if j < 0:
            break
        try:
            obj, end = decoder.raw_decode(text[j:])
        except json.JSONDecodeError:
            i = j + 1
            continue
        if isinstance(obj, dict):
            found.append(obj)
        i = j + max(1, end)
    return found


def extract_json(text: str) -> dict[str, Any]:
    start = text.find("{")
    end = text.rfind("}")
    if start >= 0 and end > start:
        blob = text[start : end + 1]
        try:
            data = json.loads(blob)
            if isinstance(data, dict):
                return data
        except json.JSONDecodeError:
            pass
        # 常见小毛病：尾随逗号。修一次再试。
        try:
            data = json.loads(re.sub(r",\s*([}\]])", r"\1", blob))
            if isinstance(data, dict):
                return data
        except json.JSONDecodeError:
            pass
    # 兜底：逐个抢救完整对象。顶层可能是 idioms 数组，也可能是一串散落对象。
    salvaged = _salvage_objects(text)
    if salvaged:
        direct = [o for o in salvaged if "idiomZh" in o]
        if direct:
            return {"idioms": direct}
        for o in salvaged:
            if isinstance(o.get("idioms"), list):
                return o
    raise ValueError("模型输出里找不到可用 JSON 对象")


def load_base_persons() -> dict[str, str]:
    """base 人物 中文名/别名 → key。用于把故事里出现的真实人物自动挂上互链。"""
    if not LORE_PATH.is_file():
        return {}
    import gzip

    data = json.loads(gzip.open(LORE_PATH, "rb").read().decode("utf-8"))
    mapping: dict[str, str] = {}
    for person in data.get("PERSON_PROFILES") or []:
        if not isinstance(person, dict) or not person.get("key"):
            continue
        key = str(person["key"])
        for name in [person.get("zh"), *(person.get("aliases") or [])]:
            if isinstance(name, str) and len(name.strip()) >= 2:
                mapping.setdefault(name.strip(), key)
    return mapping


def enrich_candidate(
    rec: Any,
    person_key_by_zh: dict[str, str],
    events: list[dict[str, Any]],
) -> Any:
    """把成语挂到真实实体上：故事里提到的人物 → personKeys；同年前后的事件 → eventId。

    成语如果不挂事件/人物，在界面上就只是一条词典条目——「跳到这一年」「出自这条大事」
    「相关人物」三个入口全是空的，和地图没有关系。模型经常留空，这里用确定性规则补。
    """
    if not isinstance(rec, dict):
        return rec
    fixed = dict(rec)
    year = fixed.get("year")
    text = f"{fixed.get('storyZh') or ''}{fixed.get('meaningZh') or ''}"
    persons: list[str] = [str(k) for k in fixed.get("personKeys") or []]
    # 长名优先，避免「李靖」把「李靖」之外的短名重复计入
    matched = [
        (name, key)
        for name, key in person_key_by_zh.items()
        if name and name in text
    ]
    matched.sort(key=lambda pair: -len(pair[0]))
    for _, key in matched:
        if key not in persons:
            persons.append(key)
        if len(persons) >= 5:
            break
    fixed["personKeys"] = persons
    if not fixed.get("eventId") and isinstance(year, int) and persons:
        # 只挂「同年 + 人物有交集」的事件。界面上这一栏是「同年大事」（不是「出处」），
        # 所以宁可少挂也不能挂错：请君入瓮（690）曾被挂到 688 年武则天毁乾元殿。
        person_set = set(persons)
        near = [
            e
            for e in events
            if isinstance(e.get("year"), int)
            and e["year"] == year
            and person_set & {str(k) for k in e.get("persons") or []}
        ]
        if near:
            near.sort(key=lambda e: abs(e["year"] - year))
            fixed["eventId"] = str(near[0]["id"])
    return fixed


def _match_book(raw: str) -> str | None:
    """出处写成「史记·项羽本纪」也算史记：取白名单里最长的前缀匹配。"""
    text = str(raw or "").strip()
    if not text:
        return None
    if text in IDIOM_SOURCE_BOOKS:
        return text
    for book in sorted(IDIOM_SOURCE_BOOKS, key=len, reverse=True):
        if text.startswith(book) or book in text:
            return book
    return None


def normalize_candidate(
    rec: Any,
    person_keys: set[str],
    person_key_by_zh: dict[str, str],
    event_years: dict[str, int],
) -> Any:
    """把模型输出的「可修复偏差」就地归一，而不是整条丢弃。

    三类实测偏差（zhanguo/qin 首轮整包被拒的原因）：
    - sourceBook 写成「史记·项羽本纪」「《战国策》」，白名单只存书名；
    - personKeys 写成人物中文名而不是 key；
    - eventId 编了一个不存在的事件 id。
    归一后仍不合法的才进 rejected，报告里能看到原因。
    """
    if not isinstance(rec, dict):
        return rec
    fixed = dict(rec)
    book = _match_book(fixed.get("sourceBook"))
    if book:
        fixed["sourceBook"] = book
    keys: list[str] = []
    for raw in fixed.get("personKeys") or []:
        key = str(raw)
        if key in person_keys:
            keys.append(key)
        elif key in person_key_by_zh:
            keys.append(person_key_by_zh[key])
    fixed["personKeys"] = keys
    event_id = fixed.get("eventId")
    if event_id is not None and str(event_id) not in event_years:
        fixed["eventId"] = None
    return fixed


def validate_one(rec: Any, dynasty_key: str, preset: dict[str, Any], person_keys: set[str], event_years: dict[str, int]) -> list[str]:
    """复用门禁的硬规则 + 本工具额外的实体解析检查（不重复实现结构校验）。"""
    errors: list[str] = []
    if not isinstance(rec, dict):
        return ["不是对象"]
    iid = str(rec.get("id", "")).strip()
    if not iid.startswith(f"own_{dynasty_key}_idm_"):
        errors.append(f"id 必须以 own_{dynasty_key}_idm_ 开头：{iid!r}")
    idiom = str(rec.get("idiomZh", "")).strip()
    han = len(HAN.findall(idiom))
    if rec.get("kind") == "CHENGYU" and han != 4:
        errors.append(f"CHENGYU 必须四字格，实际 {han} 字")
    if rec.get("kind") == "ALLUSION" and not 3 <= han <= 20:
        errors.append(f"ALLUSION 长度 {han} 字，期望 3–20")
    if rec.get("kind") == "PROVERB" and not 4 <= han <= 20:
        errors.append(f"PROVERB 长度 {han} 字，期望 4–20")
    if rec.get("kind") not in IDIOM_KINDS:
        errors.append(f"kind 非法：{rec.get('kind')!r}")
    tokens = str(rec.get("pinyin", "")).split()
    if len(tokens) != han:
        errors.append(f"pinyin 音节数 {len(tokens)} ≠ 汉字数 {han}")
    if str(rec.get("dynastyKey")) != dynasty_key:
        errors.append(f"dynastyKey 必须是 {dynasty_key}")
    year = rec.get("year")
    if not isinstance(year, int):
        errors.append("year 必须是整数")
    elif not (preset["from"] - 60) <= year <= (preset["to"] + 60):
        errors.append(f"year={year} 超出朝代窗口 ±60")
    for field, lo, hi in (("meaningZh", 6, 80), ("storyZh", 60, 320)):
        val = str(rec.get(field) or "").strip()
        if not lo <= len(val) <= hi:
            errors.append(f"{field} 长度 {len(val)} 不在 {lo}–{hi}")
    for field, lo, hi in (("meaningEn", 4, 60), ("storyEn", 40, 220)):
        val = str(rec.get(field) or "").strip()
        if HAN.search(val):
            errors.append(f"{field} 含汉字")
        elif not lo <= len(val.split()) <= hi:
            errors.append(f"{field} 词数 {len(val.split())} 不在 {lo}–{hi}")
    if str(rec.get("sourceBook") or "").strip() not in IDIOM_SOURCE_BOOKS:
        errors.append(f"sourceBook 不在白名单：{rec.get('sourceBook')!r}")
    for key in rec.get("personKeys") or []:
        if key not in person_keys:
            errors.append(f"悬空人物 key：{key!r}")
    event_id = rec.get("eventId")
    if event_id:
        if event_id not in event_years:
            errors.append(f"悬空事件 id：{event_id!r}")
        elif isinstance(year, int) and abs(event_years[event_id] - year) > 2:
            errors.append(f"year={year} 与事件 {event_id}={event_years[event_id]} 相差超过 2 年")
    if not isinstance(rec.get("placeModerns", []), list):
        errors.append("placeModerns 必须是数组")
    return errors


def fill_pack(
    folder: str,
    target: int,
    batch: int,
    registry: dict[str, Any],
    drafts_root: Path,
    *,
    base_url: str,
    api_key: str,
    model: str,
    timeout: int,
    dry_run: bool,
) -> dict[str, Any]:
    dynasty_key = dynasty_of(folder)
    if dynasty_key is None:
        return {"pack": folder, "error": "未知朝代目录（不在 DYNASTY_PRESETS）"}
    preset = DYNASTY_PRESETS[dynasty_key]
    draft_path = drafts_root / folder / "draft.json"
    if not draft_path.is_file():
        return {"pack": folder, "error": f"缺草稿 {draft_path}"}
    draft = json.loads(draft_path.read_text(encoding="utf-8"))
    migrate_legacy(draft)
    existing = payload_idioms(draft)
    existing_names = {str(i.get("idiomZh") or "").strip() for i in existing}
    reg_names = set(registry["idioms"].keys())

    person_records = [p for p in draft.get("persons") or [] if isinstance(p, dict) and p.get("key")]
    person_keys = {str(p.get("key")) for p in person_records}
    person_key_by_zh: dict[str, str] = load_base_persons()
    for p in person_records:
        for name in [p.get("zh"), *(p.get("aliases") or [])]:
            if isinstance(name, str) and name.strip():
                person_key_by_zh.setdefault(name.strip(), str(p["key"]))
    event_years = {
        str(e.get("id")): int(e["year"])
        for e in draft.get("events") or []
        if isinstance(e, dict) and e.get("id") and isinstance(e.get("year"), int)
    }
    events, persons = plan_items(draft, limit=24)
    # 门禁口径：allowed_persons = base 人物 ∪ 本包声明人物（verify_packs.py:623）。
    # 这里跟着放宽，否则「故事里提到白起/项羽」这类 base 人物会被当成悬空 key 整条丢掉。
    allowed_person_keys = person_keys | set(person_key_by_zh.values())

    forbidden = sorted(reg_names - existing_names)
    prompt = build_prompt(dynasty_key, preset, events, persons, forbidden, target)

    accepted: list[dict[str, Any]] = []
    rejected: list[dict[str, Any]] = []
    usage: dict[str, Any] = {}
    last_err = ""
    have_names = set(existing_names)
    batch = max(1, min(batch, target))
    # target 是「本包最终条数」而不是「本次新增条数」：草稿里已有的要先扣掉，
    # 否则 top-up 重跑会 7 + 8 = 15 条，包间条数就没法预期了。
    remaining = max(0, target - len(existing))
    if remaining == 0:
        # 目标已达成不是失败：top-up 批量里常混着「本来就够」的包，别把 rc 拉成 1。
        return {"pack": folder, "skipped": True, "total": len(existing), "rejected": []}

    while len(accepted) < remaining:
        want = min(batch, remaining - len(accepted))
        if want <= 0:
            break
        prompt = build_prompt(dynasty_key, preset, events, persons, sorted((reg_names | have_names) - {str(a.get("idiomZh") or "").strip() for a in accepted}), want)
        got = 0
        for attempt in range(1, 4):
            try:
                raw = call_llm(base_url, api_key, model, SYSTEM, prompt, timeout_sec=timeout, usage_out=usage)
                data = extract_json(raw)
            except Exception as exc:  # 网关抖动 / JSON 截断都重试
                last_err = f"{type(exc).__name__}: {exc}"
                continue
            candidates = data.get("idioms")
            if not isinstance(candidates, list):
                last_err = "输出缺 idioms 数组"
                continue
            for raw_rec in candidates:
                rec = enrich_candidate(
                    normalize_candidate(raw_rec, person_keys, person_key_by_zh, event_years),
                    person_key_by_zh,
                    events,
                )
                errs = validate_one(rec, dynasty_key, preset, allowed_person_keys, event_years)
                name = str(rec.get("idiomZh") or "").strip() if isinstance(rec, dict) else ""
                if not errs and name in reg_names:
                    owner = registry["idioms"].get(name) or "其他包"
                    errs = [f"已被 {owner} 收录（跨包唯一）"]
                if not errs and name in have_names:
                    errs = ["本包草稿里已有同名成语"]
                if not errs and str(rec.get("id") or "") in {str(r.get("id") or "") for r in existing} | {
                    str(a.get("id") or "") for a in accepted
                }:
                    errs = ["本包草稿里已有同 id 成语（换个 pinyin 或换一条）"]
                if errs:
                    rejected.append({"item": rec, "errors": errs})
                    continue
                accepted.append(rec)
                reg_names.add(name)
                have_names.add(name)
                got += 1
            if got:
                break
            last_err = "输出里没有一条通过校验（见 rejected 原因）"
        if not got:
            break  # 这一批彻底失败就收工，保留已拿到的，报告里能看见原因

    if not accepted:
        return {"pack": folder, "error": last_err or "没有产出", "rejected": rejected}
    if dry_run:
        return {"pack": folder, "dryRun": True, "accepted": accepted, "rejected": rejected, "usage": usage}

    # 落盘：先登记（权威源），再写草稿（同一成语在草稿里按 idiomZh 去重，重跑幂等）
    for rec in accepted:
        registry["idioms"][str(rec["idiomZh"]).strip()] = preset["packId"]
    by_name = {str(i.get("idiomZh") or "").strip(): i for i in existing}
    for rec in accepted:
        by_name[str(rec["idiomZh"]).strip()] = rec
    draft_payload(draft)["idioms"] = list(by_name.values())
    draft_path.write_text(json.dumps(draft, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    merge_save_registry(REGISTRY_PATH, {str(r["idiomZh"]).strip(): preset["packId"] for r in accepted})
    return {"pack": folder, "added": len(accepted), "rejected": rejected, "total": len(draft_payload(draft)["idioms"]), "usage": usage}


def sync_registry(registry: dict[str, Any], drafts_root: Path) -> list[str]:
    """把草稿里真实存在的成语登记到权威表（重跑/中断/手工去重后的修复入口）。

    归属判定：先看登记表里的旧归属是否仍然持有这条成语（仍然持有就保留，避免抖动），
    否则取字母序第一个持有者；一条成语同时被两个包持有时报冲突、不猜归属。
    """
    owners: dict[str, list[str]] = {}
    for folder in sorted(p.name for p in drafts_root.iterdir() if p.is_dir()):
        draft_path = drafts_root / folder / "draft.json"
        if not draft_path.is_file():
            continue
        draft = json.loads(draft_path.read_text(encoding="utf-8"))
        for rec in payload_idioms(draft):
            if not isinstance(rec, dict):
                continue
            name = str(rec.get("idiomZh") or "").strip()
            if name:
                owners.setdefault(name, []).append(folder)

    conflicts: list[str] = []
    resolved: dict[str, str] = {}
    for name, folders in owners.items():
        unique = sorted(set(folders))
        if len(unique) > 1:
            previous = registry["idioms"].get(name)
            keep = previous if previous in unique else unique[0]
            resolved[name] = keep
            conflicts.append(f"成语 {name} 同时属于 {' 与 '.join(unique)}（保留 {keep}）")
        else:
            resolved[name] = unique[0]
    # 登记表里指向「已不再持有」的条目要删掉，否则 check_all 会一直红
    registry["idioms"] = resolved
    return conflicts


def check_all(registry: dict[str, Any], drafts_root: Path) -> list[str]:
    """只读校验：草稿里的成语必须结构合法、登记表与草稿双向一致、跨包不重复。"""
    errors: list[str] = []
    owner: dict[str, str] = {}
    for folder in sorted(p.name for p in drafts_root.iterdir() if p.is_dir()):
        draft_path = drafts_root / folder / "draft.json"
        if not draft_path.is_file():
            continue
        draft = json.loads(draft_path.read_text(encoding="utf-8"))
        dynasty_key = dynasty_of(folder)
        for i, rec in enumerate(payload_idioms(draft)):
            if not isinstance(rec, dict):
                errors.append(f"{folder}.idioms[{i}]: 不是对象")
                continue
            name = str(rec.get("idiomZh") or "").strip()
            if not name:
                errors.append(f"{folder}.idioms[{i}]: 缺 idiomZh")
                continue
            prev = owner.get(name)
            if prev and prev != folder:
                errors.append(f"成语 {name} 同时出现在 {prev} 与 {folder}")
            owner.setdefault(name, folder)
            pid = str(rec.get("idiomZh") and registry["idioms"].get(name) or "")
            if not pid:
                errors.append(f"{folder}: 成语 {name} 未在 data/registry/idioms.json 登记")
            elif pid != folder:
                errors.append(f"{folder}: 成语 {name} 登记归属 {pid}，不一致")
            if dynasty_key and str(rec.get("dynastyKey")) != dynasty_key:
                errors.append(f"{folder}: 成语 {name} dynastyKey={rec.get('dynastyKey')!r} 应为 {dynasty_key}")
    for name, pid in registry["idioms"].items():
        if name not in owner:
            errors.append(f"登记表里的成语 {name}（归属 {pid}）在草稿中不存在")
    return errors


def self_test() -> int:
    """反向自测：合法样本必须过、每类典型幻觉必须被拦。

    这里测的是「模型写坏的那几种方式」——三字成语、拼音对不上、出处编造、
    英文里混汉字、人物/事件挂到不存在的东西上。门禁自己坏了要能当场发现。
    """
    failures = 0
    total = 0
    preset = DYNASTY_PRESETS["zhanguo"]
    person_keys = {"a", "b"}
    person_by_zh = {"甲": "a"}
    event_years = {"e1": -260}

    def ok(name: str, rec: Any, expect: str | None) -> None:
        nonlocal failures, total
        total += 1
        errs = validate_one(rec, "zhanguo", preset, person_keys, event_years)
        if expect is None:
            if errs:
                failures += 1
                print(f"❌ 自测失败：{name} 应通过，实际 {errs}")
            return
        if not any(expect in e for e in errs):
            failures += 1
            print(f"❌ 自测失败：{name} 期望「{expect}」，实际 {errs}")

    def good() -> dict[str, Any]:
        return {
            "id": "own_zhanguo_idm_huashetianzu",
            "idiomZh": "画蛇添足",
            "pinyin": "hua4 she2 tian1 zu3",
            "kind": "CHENGYU",
            "meaningZh": "比喻做了多余的事，反而把事情弄坏。",
            "meaningEn": "To spoil something by adding what is unnecessary.",
            "storyZh": "楚国有个人祭祀后把一壶酒赏给门客，人多酒少，约定画蛇，先画好的人喝。"
                      "他最先画完，却给蛇添上脚，结果被别人抢先画完夺走了酒。",
            "storyEn": "In the state of Chu, a nobleman once gave a pot of sacrificial wine to the "
                      "retainers who had helped him during a ceremony. There were many men and only one "
                      "pot, so they agreed on a contest: each would draw a snake on the ground, and the "
                      "first to finish would drink the wine. One man finished his snake very quickly, and "
                      "he felt so confident that he decided to add feet to it while the others were still "
                      "drawing. Another man finished his own snake and snatched the pot, pointing out that "
                      "a snake has no feet at all. The first man lost the wine and became a laughingstock.",
            "year": -260,
            "dynastyKey": "zhanguo",
            "personKeys": ["a"],
            "eventId": "e1",
            "placeModerns": ["荆州"],
            "sourceBook": "战国策",
            "sourceLoc": "齐策二",
            "tags": ["起源"],
        }

    ok("合法成语", good(), None)

    three = good(); three["idiomZh"] = "画蛇足"; three["pinyin"] = "hua4 she2 zu3"
    ok("三字 CHENGYU", three, "四字格")

    pinyin = good(); pinyin["pinyin"] = "hua4 she2 tian1"
    ok("拼音音节数不符", pinyin, "pinyin 音节数")

    book = good(); book["sourceBook"] = "某百科"
    ok("出处不在白名单", book, "白名单")

    han = good(); han["storyEn"] += " 画蛇添足"
    ok("英文混汉字", han, "含汉字")

    person = good(); person["personKeys"] = ["ghost"]
    ok("人物 key 悬空", person, "悬空人物 key")

    event = good(); event["year"] = -200
    ok("年份与事件相差过大", event, "相差超过 2 年")

    dynasty = good(); dynasty["dynastyKey"] = "qin"
    ok("朝代 key 不符", dynasty, "dynastyKey")

    missing_book = good(); missing_book["sourceBook"] = ""
    ok("出处为空", missing_book, "白名单")

    # 归一化：模型写成「史记·项羽本纪」「人物中文名」「编造的事件 id」都应被修好而不是整条丢弃
    total += 1
    fixed = normalize_candidate(
        {"sourceBook": "史记·项羽本纪", "personKeys": ["甲", "ghost"], "eventId": "nope", "idiomZh": "破釜沉舟"},
        person_keys,
        person_by_zh,
        event_years,
    )
    if fixed["sourceBook"] != "史记" or fixed["personKeys"] != ["a"] or fixed["eventId"] is not None:
        failures += 1
        print(f"❌ 自测失败：normalize_candidate 未修好：{fixed}")

    # 坏 JSON 抢救：数组里第 2 条语法崩了，第 1、3 条仍要救出来
    total += 1
    broken = '{"idioms": [{"idiomZh": "破釜沉舟", "year": -207}, {"idiomZh": "指鹿为马" "year": -210}, {"idiomZh": "完璧归赵", "year": -283}]}'
    salvaged = extract_json(broken).get("idioms") or []
    names = {o.get("idiomZh") for o in salvaged if isinstance(o, dict)}
    if not {"破釜沉舟", "完璧归赵"} <= names:
        failures += 1
        print(f"❌ 自测失败：坏 JSON 抢救失败：{names}")

    if failures:
        print(f"❌ 自测失败 {failures}/{total} 例")
        return 1
    # 实体补链：只按年份就近会挂错（请君入瓮 690 曾被挂到 688），必须是「同年 + 人物有交集」。
    events = [
        {"id": "e_same", "year": -260, "persons": ["a"]},
        {"id": "e_near", "year": -262, "persons": ["a"]},
        {"id": "e_other", "year": -260, "persons": ["b"]},
    ]
    enriched = enrich_candidate(
        {"year": -260, "storyZh": "甲与乙争于朝", "personKeys": []},
        {"甲": "a", "乙": "b"},
        events,
    )
    total += 1
    if enriched.get("eventId") != "e_same":
        failures += 1
        print(f"❌ 自测失败：同一年 + 人物交集应挂 e_same，实际 {enriched.get('eventId')!r}")
    total += 1
    if enriched.get("personKeys") != ["a", "b"]:
        failures += 1
        print(f"❌ 自测失败：文本里出现的人物应全部挂上，实际 {enriched.get('personKeys')!r}")
    total += 1
    lonely = enrich_candidate({"year": -260, "storyZh": "无人物文本", "personKeys": []}, {"甲": "a"}, events)
    if lonely.get("eventId") is not None:
        failures += 1
        print(f"❌ 自测失败：没有人物交集时不应挂事件，实际 {lonely.get('eventId')!r}")

    print(f"✓ 自测 {total}/{total} 通过（成语结构 / 出处白名单 / 实体解析 / 补链规则 / 坏 JSON 抢救）")
    return 0


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description="为朝代详包补成语/典故维度")
    ap.add_argument("--drafts", default=str(DRAFTS_ROOT))
    ap.add_argument("--registry", default=str(REGISTRY_PATH))
    ap.add_argument("--packs", default="", help="逗号分隔的草稿目录名，如 tang-detail,sui-detail")
    ap.add_argument("--dynasties", default="", help="逗号分隔的 dynastyKey，如 zhanguo,qin")
    ap.add_argument("--all", action="store_true", help="所有草稿")
    ap.add_argument("--target", type=int, default=8, help="每包目标条数（默认 8）")
    ap.add_argument("--batch", type=int, default=4, help="单次请求条数（默认 4；越大越容易 JSON 截断）")
    ap.add_argument("--workers", type=int, default=2)
    ap.add_argument("--retries", type=int, default=0)
    ap.add_argument("--timeout", type=int, default=int(os.environ.get("YUJI_LLM_TIMEOUT_SEC", "600")))
    ap.add_argument("--self-test", action="store_true", help="只跑内置反向自测（不读草稿、不联网）")
    ap.add_argument("--check", action="store_true", help="只校验，不调用模型")
    ap.add_argument("--sync-registry", action="store_true", help="把草稿里已有的成语补登记到权威表")
    ap.add_argument("--enrich-only", action="store_true", help="只做实体补链（人物/事件），不调用模型")
    ap.add_argument("--dry-run", action="store_true", help="打印模型结果但不写盘")
    ap.add_argument("--apply", action="store_true", help="写回草稿与登记表")
    args = ap.parse_args(argv)

    if args.self_test:
        return self_test()

    registry_path = Path(args.registry)
    registry = load_registry(registry_path)

    if args.enrich_only:
        base_persons = load_base_persons()
        touched = 0
        total_rows = 0
        for folder in sorted(p.name for p in Path(args.drafts).iterdir() if p.is_dir()):
            draft_path = Path(args.drafts) / folder / "draft.json"
            if not draft_path.is_file():
                continue
            draft = json.loads(draft_path.read_text(encoding="utf-8"))
            migrated = migrate_legacy(draft)
            payload = draft_payload(draft)
            rows = payload_idioms(draft)
            if not rows:
                continue
            person_map = dict(base_persons)
            for person in draft.get("persons") or []:
                if isinstance(person, dict) and person.get("key"):
                    for name in [person.get("zh"), *(person.get("aliases") or [])]:
                        if isinstance(name, str) and name.strip():
                            person_map[name.strip()] = str(person["key"])
            events = [e for e in payload.get("events") or [] if isinstance(e, dict)]
            person_keys = set(person_map.values())
            event_years = {
                str(e["id"]): int(e["year"])
                for e in events
                if e.get("id") and isinstance(e.get("year"), int)
            }
            preset = DYNASTY_PRESETS.get(dynasty_of(folder) or "", {})
            before = json.dumps(rows, ensure_ascii=False, sort_keys=True)
            enriched = [
                enrich_candidate(row, person_map, events) for row in rows
            ]
            after = json.dumps(enriched, ensure_ascii=False, sort_keys=True)
            payload["idioms"] = enriched
            total_rows += len(enriched)
            if enriched != rows or migrated or before != after:
                draft_path.write_text(json.dumps(draft, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
                touched += 1
            if preset:
                bad = sum(
                    1
                    for row in enriched
                    if validate_one(row, dynasty_of(folder) or "", preset, person_keys, event_years)
                )
                if bad:
                    print(f"⚠ {folder}: {bad} 条在补链后仍不合校验")
        print(f"✓ 实体补链完成：{total_rows} 条，{touched}/16 包有变化")
        return 0

    if args.sync_registry and args.apply:
        # 顺手把历史上写在 envelope 顶层的 idioms 搬进 data（构建器只读 data）
        migrated = 0
        for folder in sorted(p.name for p in Path(args.drafts).iterdir() if p.is_dir()):
            draft_path = Path(args.drafts) / folder / "draft.json"
            if not draft_path.is_file():
                continue
            draft = json.loads(draft_path.read_text(encoding="utf-8"))
            if migrate_legacy(draft):
                draft_path.write_text(json.dumps(draft, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
                migrated += 1
        if migrated:
            print(f"✓ 已把 {migrated} 份草稿里的顶层 idioms 迁进 data.idioms")
        conflicts = sync_registry(registry, Path(args.drafts))
        save_registry(registry_path, registry)
        for c in conflicts:
            print(f"⚠ {c}")
        print(f"✓ 已同步登记表（{len(registry['idioms'])} 条）")
        if not (args.packs or args.dynasties or args.all):
            return 0
    if args.check:
        errors = check_all(registry, Path(args.drafts))
        for e in errors:
            print(f"✗ {e}")
        print(f"{'✓ 校验通过' if not errors else f'✗ {len(errors)} 条错误'}（{len(registry['idioms'])} 条已登记）")
        return 0 if not errors else 1

    if args.all:
        folders = sorted(p.name for p in Path(args.drafts).iterdir() if p.is_dir())
    elif args.packs:
        folders = [f.strip() for f in args.packs.split(",") if f.strip()]
    elif args.dynasties:
        wanted = {d.strip() for d in args.dynasties.split(",") if d.strip()}
        folders = [DYNASTY_PRESETS[d]["packId"] for d in wanted if d in DYNASTY_PRESETS]
    else:
        ap.error("需要 --packs / --dynasties / --all 之一，或 --check")

    base_url = os.environ.get("YUJI_LLM_BASE_URL", "").strip()
    api_key = os.environ.get("YUJI_LLM_API_KEY", "").strip()
    model = os.environ.get("YUJI_LLM_MODEL", "").strip()
    if not (base_url and model):
        if not args.check:
            print("✗ 缺 YUJI_LLM_BASE_URL / YUJI_LLM_MODEL", file=sys.stderr)
            return 2
    if not args.apply and not args.dry_run:
        print("（演练模式：加 --apply 才会写回草稿与登记表）")

    results: list[dict[str, Any]] = []
    with concurrent.futures.ThreadPoolExecutor(max_workers=max(1, args.workers)) as pool:
        futures = {
            pool.submit(
                fill_pack,
                folder,
                args.target,
                args.batch,
                registry,
                Path(args.drafts),
                base_url=base_url,
                api_key=api_key,
                model=model,
                timeout=args.timeout,
                dry_run=not args.apply,
            ): folder
            for folder in folders
        }
        for fut in concurrent.futures.as_completed(futures):
            folder = futures[fut]
            try:
                res = fut.result()
            except Exception as exc:
                res = {"pack": folder, "error": f"{type(exc).__name__}: {exc}"}
            results.append(res)
            if res.get("skipped"):
                print(f"· {folder}: 已有 {res['total']} 条 ≥ 目标，跳过")
            elif "error" in res:
                print(f"✗ {folder}: {res['error']}")
            elif res.get("dryRun"):
                print(f"· {folder}: 拟新增 {len(res['accepted'])} 条，丢弃 {len(res['rejected'])} 条")
                for rec in res["accepted"]:
                    print(f"    + {rec.get('idiomZh')}（{rec.get('kind')}）")
            else:
                print(f"✓ {folder}: 新增 {res['added']} 条，现有 {res['total']} 条，丢弃 {len(res['rejected'])} 条")
                reasons: dict[str, int] = {}
                for rej in res.get("rejected") or []:
                    for err in rej.get("errors") or []:
                        head = err.split("：")[0]
                        reasons[head] = reasons.get(head, 0) + 1
                for head, cnt in sorted(reasons.items(), key=lambda kv: -kv[1])[:4]:
                    print(f"    · 丢弃原因×{cnt}: {head}")

    if args.apply:
        merge_save_registry(registry_path, registry["idioms"])
        print(f"登记表：{registry_path}（{len(load_registry(registry_path)['idioms'])} 条）")
    failed = [r for r in results if "error" in r]
    return 1 if failed else 0


if __name__ == "__main__":
    raise SystemExit(main())
