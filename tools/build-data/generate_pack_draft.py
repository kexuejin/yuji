#!/usr/bin/env python3
"""离线批量生成朝代扩展包草稿（WP-26 · 零第三方依赖，仅用 Python 标准库）。

结合本地 Ollama（gemma4）实测经验强化四项护栏：
1. 本地 Ollama 自动走原生 `/api/chat` + `options.num_ctx=16384` + `num_predict=8192`（避免 `/v1` 4096 截断）；
2. 默认超时提升至 600s（可通过 --timeout 或 YUJI_LLM_TIMEOUT_SEC 调整）；
3. Prompt 强约束 ID 命名空间（own_<dynasty>_<slug>）、地名参考坐标、枚举白名单与禁虚构作品；
4. validate_draft 引入本地 lore.json.gz 确定性交叉校验：
   - ID 命名空间与类型检查（防跨朝代 OVERLAY 撞车）；
   - 坐标 Haversine 半径检查（命中 CITY_LORE / PLACE_GAZETTEER 且偏差 > 120 km 判硬错；
     「应天府（南京）」这类括号消歧取括号内专名，避免把同名地的不同朝坐标误判为漂移）；
   - 人物生卒年穿越检查（事件年份超出人物 span、或关系两人生命区间无交叠均判硬错）；
   - 虚构作品/占位 creator 拦截（「虚拟」「仿古」以及「（历史纪录片）」这类括号占位）；
   - 关系方向白名单：MONARCH 必须「君主→臣属」（君主集合从 POLITY_PROFILES.rulersZh
     与 CHINESE_ERA_SPANS 纪年表反查）；MENTOR 若 from 比 to 晚出生超过 15 年判方向可疑
     （帝师场景不误伤：只按出生差，不按端点身份）；
   - 关键事件年份表：示范包朝代的核心事件（如「王莽篡汉」=8..10）年份越界即硬错；
   - 世界史窗口：world_sync 年份区间必须与朝代窗口重叠（不能整段早于/晚于该朝）。
"""
from __future__ import annotations

import argparse
import gzip
import json
import math
import os
import re
import sys
import urllib.error
import urllib.request
from datetime import date
from pathlib import Path
from typing import Any

ROOT = Path(__file__).resolve().parents[2]
LORE_PATH = ROOT / "composeApp/src/commonMain/composeResources/files/atlas/lore.json.gz"
DRAFTS_ROOT = ROOT / "data/drafts"

DYNASTY_PRESETS: dict[str, dict[str, Any]] = {
    "qin": {"packId": "qin-unify", "zh": "秦", "from": -221, "to": -206},
    "xihan": {"packId": "xihan-wudi", "zh": "西汉", "from": -202, "to": 8},
    "donghan": {"packId": "donghan-detail", "zh": "东汉", "from": 25, "to": 220},
    "sanguo": {"packId": "sanguo-detail", "zh": "三国", "from": 220, "to": 280},
    # base 的 dynastyKey 用 xijin/dongjin（人物画像也按这两段分组），没有合并的 "jin"；
    # 写成 "jin" 会被 verify_packs 判「悬空朝代引用」，所以拆成两包各取 base 已有 segment。
    "xijin": {"packId": "xijin-detail", "zh": "西晋", "from": 266, "to": 316},
    "dongjin": {"packId": "dongjin-detail", "zh": "东晋", "from": 317, "to": 420},
    "sui": {"packId": "sui-detail", "zh": "隋", "from": 581, "to": 618},
    "tang": {"packId": "tang-detail", "zh": "唐", "from": 618, "to": 907},
    "wudai": {"packId": "wudai-detail", "zh": "五代十国", "from": 907, "to": 960},
    "beisong": {"packId": "beisong-detail", "zh": "北宋", "from": 960, "to": 1127},
    "nansong": {"packId": "nansong-detail", "zh": "南宋", "from": 1127, "to": 1279},
    "yuan": {"packId": "yuan-detail", "zh": "元", "from": 1271, "to": 1368},
    "ming": {"packId": "ming-detail", "zh": "明", "from": 1368, "to": 1644},
    "qing": {"packId": "qing-detail", "zh": "清", "from": 1644, "to": 1912},
}

VALID_RELATION_TYPES = {"KIN", "MONARCH", "MENTOR", "ALLY", "RIVAL"}
VALID_MEDIA_KINDS = {"BOOK", "DOCUMENTARY", "DRAMA", "ANIME", "POETRY", "IDIOM"}
VALID_WORLD_REGIONS = {"EUROPE", "MIDDLE_EAST", "SOUTH_ASIA", "AMERICAS", "GLOBAL"}
FORBIDDEN_SOURCES = {"chgis", "datav", "cbdb"}
FAKE_CREATOR_KEYWORDS = ("虚拟", "虚构", "仿古", "待定", "示例", "未知作者", "tbd", "fictional", "placeholder")
# 括号占位署名（实测 gemma4 会写「（历史纪录片）」「（历史典故）」「（民间歌谣）」当 creator）
PLACEHOLDER_CREATOR_KEYWORDS = (
    "（历史", "(历史", "（民间", "(民间", "（传说", "（故事", "（典籍",
    "佚名", "不详", "无名氏", "集体创作", "群像", "（无）", "(无)",
)
# 关键事件年份表：示范包朝代的核心事件锚点。键=朝代，值=(事件关键词, 最早, 最晚)。
# 只收录有确凿年份、且模型实测踩过坑的事件；每年份区间给 ±1 年容差以容纳纪年换算差异。
KEY_EVENT_YEARS: dict[str, tuple[tuple[str, int, int], ...]] = {
    "xihan": (
        ("篡汉", 8, 10),          # 王莽建新 9 CE；23 是覆灭年，常被错写
        ("张骞", -139, -114),      # 首次出使 -138/-139，归汉 -126，二次 -119..-115
        ("卫青", -130, -119),      # 河南之战 -127 至漠北之战 -119
        ("霍去病", -123, -117),    # 河西之战 -121、漠北之战 -119
        ("垓下", -203, -202),      # 垓下之战 / 项羽自刎 -202
        ("韩信", -206, -196),      # -206 拜将，-196 败亡
        ("汉文帝", -180, -157),    # 在位期间事件
        ("汉武帝", -141, -87),     # 在位期间事件
        ("昭君", -33, -33),        # 竟宁元年出塞
    ),
}
MENTOR_MAX_YOUNGER_YEARS = 15  # 师长比学生晚出生超过此年数视为方向可疑
MAX_COORD_DRIFT_KM = 120.0


def haversine_km(lon1: float, lat1: float, lon2: float, lat2: float) -> float:
    r = 6371.0
    phi1, phi2 = math.radians(lat1), math.radians(lat2)
    dphi = math.radians(lat2 - lat1)
    dlam = math.radians(lon2 - lon1)
    a = math.sin(dphi / 2) ** 2 + math.cos(phi1) * math.cos(phi2) * math.sin(dlam / 2) ** 2
    return 2 * r * math.atan2(math.sqrt(a), math.sqrt(1 - a))


def load_lore() -> dict[str, Any]:
    if not LORE_PATH.is_file():
        return {}
    return json.loads(gzip.decompress(LORE_PATH.read_bytes()).decode("utf-8"))


def build_ruler_keys(lore: dict[str, Any]) -> set[str]:
    """认出哪些已收录人物是君主/皇帝，供 MONARCH 方向校验与 prompt 提示使用。

    两个来源：① POLITY_PROFILES.rulersZh（割据政权是「高帝刘邦 → 惠帝刘盈 → …」）；
    ② CHINESE_ERA_SPANS 的 rulerZh/rulerEn（大一统朝代没有 polity 条目，汉武帝/汉高帝
    只出现在纪年表里）。人物名用 zh / aliases / courtesyZh 首段三路匹配，
    避免漏掉「刘邦 alias=汉高帝」「汉文帝 vs 西汉文帝」这类写法差异。
    """
    ruler_texts: list[str] = []
    for p in lore.get("POLITY_PROFILES", []):
        ruler_texts.append(str(p.get("rulersZh", "")))
    for span in lore.get("CHINESE_ERA_SPANS", []):
        if isinstance(span, (list, tuple)) and len(span) >= 5:
            ruler_texts.extend(str(x) for x in span[3:5])
    ruler_text = "\n".join(ruler_texts)
    ruler_keys: set[str] = set()
    for prof in lore.get("PERSON_PROFILES", []):
        key = str(prof.get("key", "")).strip()
        if not key:
            continue
        names = [str(prof.get("zh", "")).strip()]
        names.extend(str(a).strip() for a in (prof.get("aliases") or []))
        courtesy = str(prof.get("courtesyZh", "") or "")
        for sep in ("·", " "):
            if sep in courtesy:
                courtesy = courtesy.split(sep, 1)[0]
                break
        names.append(courtesy.strip())
        if any(len(n) >= 2 and n in ruler_text for n in names):
            ruler_keys.add(key)
    return ruler_keys


def build_lore_indexes(lore: dict[str, Any]) -> dict[str, Any]:
    """构建地名坐标表与人物生卒表，供坐标偏差与跨世穿越硬校验使用。"""
    places: dict[str, tuple[float, float]] = {}
    for g in lore.get("PLACE_GAZETTEER", []):
        coord = g.get("coord")
        if isinstance(coord, list) and len(coord) >= 2:
            pt = (float(coord[0]), float(coord[1]))
            for name in [g.get("name"), g.get("modern"), *(g.get("aliases") or [])]:
                if isinstance(name, str) and name.strip():
                    places[name.strip()] = pt
    for c in lore.get("CITY_LORE", []):
        coord = c.get("coord")
        if isinstance(coord, list) and len(coord) >= 2:
            pt = (float(coord[0]), float(coord[1]))
            if isinstance(c.get("modern"), str) and c["modern"].strip():
                places[c["modern"].strip()] = pt
    for p in lore.get("STRATEGIC_PASSES", []):
        coord = p.get("coord")
        if isinstance(coord, list) and len(coord) >= 2:
            pt = (float(coord[0]), float(coord[1]))
            for name in (p.get("ancientZh"), p.get("modernZh")):
                if isinstance(name, str) and name.strip():
                    places[name.strip()] = pt

    person_spans: dict[str, tuple[int, int]] = {}
    person_keys: set[str] = set()
    for p in lore.get("PERSON_PROFILES", []):
        if p.get("isStory"):
            continue
        k = str(p.get("key", "")).strip()
        if not k:
            continue
        person_keys.add(k)
        span = p.get("span")
        if isinstance(span, list) and len(span) >= 2 and all(isinstance(x, int) for x in span[:2]):
            person_spans[k] = (span[0], span[1])

    # 朝代 key 集合与 verify_packs._load_base_refs 保持同一口径（人物画像 + 政体画像），
    # 避免「草稿期放过、打包期才报悬空朝代」的两套标准。
    dynasty_keys: set[str] = set()
    for group in ("PERSON_PROFILES", "POLITY_PROFILES"):
        for p in lore.get(group, []):
            if isinstance(p, dict) and p.get("dynastyKey"):
                dynasty_keys.add(str(p["dynastyKey"]))

    ruler_keys = build_ruler_keys(lore)
    event_ids = {
        str(e["id"]).strip()
        for e in lore.get("PLACE_LANDMARK_EVENTS", [])
        if isinstance(e, dict) and e.get("id")
    }

    return {
        "places": places,
        "person_keys": person_keys,
        "person_spans": person_spans,
        "ruler_keys": ruler_keys,
        "dynasty_keys": dynasty_keys,
        "event_ids": event_ids,
    }


def lookup_known_place(site: str, places: dict[str, tuple[float, float]]) -> tuple[str, tuple[float, float]] | None:
    raw = site.strip()
    if not raw:
        return None
    if raw in places:
        return raw, places[raw]
    # 括号内是消歧专名时优先用它：历代同名地很多（「应天府」北宋=商丘、明=南京），
    # 模型写「应天府（南京）」是正确消歧，不能拿商丘坐标把南京判成漂移（实测 ming 3 条误报）。
    m = re.search(r"[（(]([^）)]+)[）)]", raw)
    if m:
        alias = m.group(1).strip()
        for cand in (alias, re.split(r"[·・、/\s]", alias)[0].strip()):
            if cand and cand in places:
                return cand, places[cand]
    # 剥离「长安·未央宫」「朔方（河套）」中的后缀或括号再匹配
    base = re.split(r"[·・（(、/\s]", raw)[0].strip()
    if base and base in places:
        return base, places[base]
    return None


def load_lore_context(dynasty_key: str, y_from: int, y_to: int, lore: dict[str, Any]) -> dict[str, Any]:
    events = [
        e for e in lore.get("PLACE_LANDMARK_EVENTS", [])
        if e.get("dynastyKey") == dynasty_key or (y_from <= int(e.get("year", 9999)) <= y_to)
    ]
    rulers = build_ruler_keys(lore)
    persons = [
        {"key": p.get("key", ""), "zh": p.get("zh", ""), "span": p.get("span", []), "ruler": p.get("key") in rulers}
        for p in lore.get("PERSON_PROFILES", [])
        if not p.get("isStory") and (p.get("dynastyKey") == dynasty_key)
    ]
    # 提取该朝事件出现过的权威地名坐标，直接喂给模型防飘移
    place_refs: dict[str, list[float]] = {}
    for e in events:
        site = str(e.get("site", "")).strip()
        coord = e.get("coord")
        if site and isinstance(coord, list) and len(coord) >= 2 and site not in place_refs:
            place_refs[site] = [round(float(coord[0]), 2), round(float(coord[1]), 2)]
        if len(place_refs) >= 20:
            break
    return {
        "existingEventCount": len(events),
        "sampleEvents": [f"{e.get('year')} {e.get('site')}: {e.get('zh')}" for e in events[:20]],
        "persons": persons[:30],
        "placeRefs": place_refs,
    }


def build_prompt(dynasty_key: str, preset: dict[str, Any], ctx: dict[str, Any]) -> tuple[str, str]:
    ns = f"own_{dynasty_key}_"
    system = (
        "你是历史数据策展编辑，负责为开源历史地图应用「禹迹」编写高密度、符合正史、无版权争议的结构化扩展包草稿。\n"
        "严格遵守以下硬规则：\n"
        "1) 仅输出合法 JSON 对象，不加任何前后解释；\n"
        f"2) 所有记录的 id 必须以 `{ns}` 开头（如 `{ns}ev_mobei_119bce`），禁止使用 e001 等无命名空间短 id；\n"
        "3) 坐标必须严格对齐下方提供的本地权威地名坐标，不得把长安写成洛阳或随意编造；公元前用负数，禁止 0 年；\n"
        "4) 人物关联必须核对生卒年，严禁把未出生或已去世的人物挂进事件或构成关系；\n"
        "5) relations.type 只能是 KIN|MONARCH|MENTOR|ALLY|RIVAL；resources.kind 只能是 BOOK|DOCUMENTARY|DRAMA|ANIME|POETRY|IDIOM；\n"
        "6) resources 严禁虚构作品或写「（虚拟）」「仿古」等假创作者，只填真实公开作品或公版古籍；\n"
        "7) relations 方向白名单：MONARCH 必须从君主指向臣属（臣属→君主算方向反了），君主见下方人物表 ruler=true；MENTOR 从师长指向学生、师长须早于学生出生；君主与臣属之间用 MONARCH，不要用 MENTOR；\n"
        "8) resources.creator 必须是真实人名或机构（如「司马迁」「班固」「央视」），禁止「（历史纪录片）」「（民间歌谣）」「（历史典故）」「佚名」这类括号占位；\n"
        "9) world_sync 的年份区间必须与朝代窗口重叠，不得整段早于或晚于该朝；\n"
        f"10) 关键事件年份必须落在以下史实区间（越界即被硬拦）：{json.dumps({kw: [lo, hi] for kw, lo, hi in (KEY_EVENT_YEARS.get(dynasty_key) or ())}, ensure_ascii=False)}；\n"
        "11) 人物引用白名单与声明：events.persons 与 relations.fromKey/toKey 默认只能取下方人物表 key（宁缺勿错，关系宁可少写）；"
        f"若某位关键人物确属本朝主线但表里没有，可在顶层 persons 数组声明（declare-before-use，0–8 位）："
        f"key 必须 own_{dynasty_key}_pe_ 开头、zh/en/dynastyKey/span:[生,卒] 必填、_provenance.source 必填（如 wikidata/《史记》）、"
        "若该人物是君主另加 ruler:true；声明后本包 events/relations 才能引用该 key，未声明一律悬空报错；不得与人物表已有 key 重名"
    )
    user = (
        f"请为朝代「{preset['zh']}」（dynastyKey={dynasty_key}，年份范围 {preset['from']}..{preset['to']}）"
        "生成一套精选内容扩展包 JSON，包含以下 4 个数组键：\n"
        "1. events（8–12 条核心主线事件，避开已有重复）："
        "[{id, dynastyKey, year, coord:[lon,lat], site, siteEn, zh, en, persons:[key...]}]\n"
        "2. relations（6–10 条核心人物关系边；fromKey/toKey 必须逐字取自下方人物表 key 且两人必须同时代）："
        "[{id, fromKey, fromZh, toKey, toZh, type, labelZh, labelEn, noteZh}]\n"
        "3. resources（5–8 条真实书影音/纪录片/动画/诗词/成语，只写元数据与推荐理由）："
        "[{id, kind, titleZh, titleEn, creator, reasonZh, dynastyKeys, personKeys}]\n"
        "4. world_sync（3–5 条同期世界史对照）："
        "[{id, fromYear, endYear(可null), region(EUROPE|MIDDLE_EAST|SOUTH_ASIA|AMERICAS|GLOBAL), titleZh, titleEn, summaryZh, contrastZh}]\n"
        "5. persons（可选 0–8 位，仅人物表里没有、但本朝主线必需的人物；声明后其它数组才能引用）："
        "[{key(own_" + dynasty_key + "_pe_*), zh, en, dynastyKey, span:[生,卒], aliases?, ruler?, _provenance:{source}}]\n\n"
        f"本地权威地名参考坐标（务必对齐）：{json.dumps(ctx['placeRefs'], ensure_ascii=False)}\n"
        f"本地已收录人物及生卒（严禁穿越）：{json.dumps(ctx['persons'], ensure_ascii=False)}\n"
        f"本地已有事件示例（避免重复）：{json.dumps(ctx['sampleEvents'][:12], ensure_ascii=False)}"
    )
    return system, user


def extract_json_object(raw: str) -> dict[str, Any] | None:
    text = raw.strip()
    try:
        parsed = json.loads(text)
        return parsed if isinstance(parsed, dict) else None
    except json.JSONDecodeError:
        pass
    m = re.search(r"```(?:json)?\s*([\s\S]*?)```", text, re.IGNORECASE)
    if m:
        try:
            parsed = json.loads(m.group(1).strip())
            return parsed if isinstance(parsed, dict) else None
        except json.JSONDecodeError:
            pass
    start, end = text.find("{"), text.rfind("}")
    if start >= 0 and end > start:
        try:
            parsed = json.loads(text[start : end + 1])
            return parsed if isinstance(parsed, dict) else None
        except json.JSONDecodeError:
            return None
    return None


def validate_draft(
    draft: dict[str, Any],
    y_from: int,
    y_to: int,
    dynasty_key: str = "",
    lore_indexes: dict[str, Any] | None = None,
) -> list[str]:
    """八道确定性质检：命名空间与类型、坐标半径、人物生卒穿越、关系方向、占位署名、
    关键事件年份、世界史窗口、禁入源/枚举。"""
    errors: list[str] = []
    seen_ids: set[str] = set()
    places = (lore_indexes or {}).get("places") or {}
    person_spans = (lore_indexes or {}).get("person_spans") or {}
    person_keys = (lore_indexes or {}).get("person_keys") or set()
    dynasty_keys = (lore_indexes or {}).get("dynasty_keys") or set()
    allowed_prefixes = (f"own_{dynasty_key}_", f"pack_{dynasty_key}_") if dynasty_key else ()
    # v0.4.0 PERSONS：包可以声明自有新人物（declare-before-use）。先处理声明，再让
    # 后面的 events/relations 校验看到「base ∪ 本包」的人物全集。
    declared_persons: dict[str, dict[str, Any]] = {}
    for idx, item in enumerate(draft.get("persons") or []):
        if not isinstance(item, dict):
            errors.append(f"persons[{idx}]: 不是对象")
            continue
        pk = str(item.get("key", "")).strip()
        if not pk:
            errors.append(f"persons[{idx}]: key 必须为非空字符串")
            continue
        if pk in declared_persons:
            errors.append(f"persons[{idx}]: 重复声明人物 key={pk}")
            continue
        declared_persons[pk] = item
        if pk in person_keys:
            errors.append(f"persons[{idx}] ({pk}): 与 base 人物 key 重名（新增人物必须自命名 own_ 前缀）")
        elif dynasty_key and not pk.startswith(f"own_{dynasty_key}_"):
            errors.append(
                f"persons[{idx}] ({pk}): 新增人物 key 必须以 own_{dynasty_key}_ 开头"
                f"（如 own_{dynasty_key}_pe_new）"
            )
        prov = item.get("_provenance") or {}
        src = str(prov.get("source", "")).strip()
        if not src:
            errors.append(f"persons[{idx}] ({pk}): 新增人物必须带 _provenance.source（出处可核，别凭空造人）")
        elif src.lower() in FORBIDDEN_SOURCES:
            errors.append(f"persons[{idx}] ({pk}): 出现禁入源 {src.lower()}")
        zh = item.get("zh")
        if not isinstance(zh, str) or not zh.strip():
            errors.append(f"persons[{idx}] ({pk}): zh 必须为非空字符串")
        if dynasty_key and item.get("dynastyKey") != dynasty_key:
            errors.append(
                f"persons[{idx}] ({pk}): dynastyKey={item.get('dynastyKey')!r} 与包朝代 {dynasty_key!r} 不一致"
            )
        span = item.get("span")
        # 空 span = 生卒不详（如周亚夫/李广生年无载），允许但要求写入 descZh 说明。
        if span == []:
            pass
        elif not isinstance(span, list) or len(span) < 2 or not all(isinstance(x, int) for x in span[:2]):
            errors.append(f"persons[{idx}] ({pk}): span 必须是 [] 或 [生年, 卒年] 两个整数")
        elif span[0] > span[1]:
            errors.append(f"persons[{idx}] ({pk}): span 生年 {span[0]} 晚于卒年 {span[1]}")

    if declared_persons:
        person_keys = set(person_keys) | set(declared_persons)
        merged_spans = dict(person_spans)
        for pk, item in declared_persons.items():
            span = item.get("span")
            if isinstance(span, list) and len(span) >= 2 and all(isinstance(x, int) for x in span[:2]):
                merged_spans[pk] = span[:2]
        person_spans = merged_spans
    if dynasty_key and dynasty_keys and dynasty_key not in dynasty_keys:
        errors.append(
            f"pack 朝代 key={dynasty_key!r} 不在 base 已收录朝代里（包不能新增朝代，可选：{', '.join(sorted(dynasty_keys))}）"
        )

    def check_id(prefix: str, item: dict[str, Any]) -> None:
        raw_id = item.get("id")
        if not isinstance(raw_id, str) or not raw_id.strip():
            errors.append(f"{prefix}: id 必须为非空字符串")
            return
        item_id = raw_id.strip()
        if allowed_prefixes and not item_id.startswith(allowed_prefixes):
            errors.append(f"{prefix}: id={item_id!r} 缺少命名空间前缀 {allowed_prefixes[0]}")
        if item_id in seen_ids:
            errors.append(f"{prefix}: 重复 id={item_id}")
        else:
            seen_ids.add(item_id)
        prov = item.get("_provenance") or {}
        src = str(prov.get("source", "")).lower()
        if src in FORBIDDEN_SOURCES:
            errors.append(f"{prefix}/{item_id}: 出现禁入源 {src}")

    for idx, ev in enumerate(draft.get("events") or []):
        check_id(f"events[{idx}]", ev)
        year = ev.get("year")
        if not isinstance(year, int) or year == 0 or not (y_from - 30 <= year <= y_to + 30):
            errors.append(f"events[{idx}] ({ev.get('id')}): year={year} 超出朝代范围 {y_from}..{y_to}")
        coord = ev.get("coord")
        if not isinstance(coord, list) or len(coord) < 2:
            errors.append(f"events[{idx}] ({ev.get('id')}): 缺少合法 coord")
        else:
            lon, lat = float(coord[0]), float(coord[1])
            if not (70.0 <= lon <= 138.0 and 15.0 <= lat <= 56.0):
                errors.append(f"events[{idx}] ({ev.get('id')}): 坐标越界 ({lon}, {lat})")
            else:
                site = str(ev.get("site", "")).strip()
                hit = lookup_known_place(site, places)
                if hit is not None:
                    matched_name, (ref_lon, ref_lat) = hit
                    dist = haversine_km(lon, lat, ref_lon, ref_lat)
                    if dist > MAX_COORD_DRIFT_KM:
                        errors.append(
                            f"events[{idx}] ({ev.get('id')}): 地名「{site}」坐标 ({lon},{lat}) "
                            f"距本地「{matched_name}」({ref_lon},{ref_lat}) 偏差 {dist:.0f} km > {MAX_COORD_DRIFT_KM:.0f} km"
                        )
        for pkey in ev.get("persons") or []:
            if person_keys and str(pkey) not in person_keys:
                errors.append(
                    f"events[{idx}] ({ev.get('id')}): 悬空人物引用 {pkey}（base 画像无此 key，包不能新增人物）"
                )
        if isinstance(year, int):
            for pkey in ev.get("persons") or []:
                span = person_spans.get(str(pkey))
                if span and (year < span[0] - 5 or year > span[1] + 5):
                    errors.append(
                        f"events[{idx}] ({ev.get('id')}): 人物 {pkey} 生卒 {span[0]}..{span[1]} 与事件年份 {year} 冲突"
                    )
            # 关键事件年份表（rule 6）：模型实测把王莽篡汉写成 23（新朝覆灭年）等
            event_text = f"{ev.get('zh', '')}{ev.get('site', '')}"
            for kw, lo, hi in KEY_EVENT_YEARS.get(dynasty_key, ()):
                if kw in event_text and not (lo <= year <= hi):
                    errors.append(
                        f"events[{idx}] ({ev.get('id')}): 事件「{kw}」年份 {year} 与史实区间 {lo}..{hi} 不符"
                    )

    for idx, rel in enumerate(draft.get("relations") or []):
        check_id(f"relations[{idx}]", rel)
        if rel.get("type") not in VALID_RELATION_TYPES:
            errors.append(f"relations[{idx}]: 非法 type={rel.get('type')}")
        fk = str(rel.get("fromKey", "")).strip()
        tk = str(rel.get("toKey", "")).strip()
        if not fk or not tk or fk == tk:
            errors.append(f"relations[{idx}]: 关系端点无效 ({fk!r} -> {tk!r})")
        for side, pkey in (("fromKey", fk), ("toKey", tk)):
            if pkey and person_keys and pkey not in person_keys:
                errors.append(f"relations[{idx}] ({rel.get('id')}): {side}={pkey!r} 悬空（base 画像无此 key，包不能新增人物）")
        f_span, t_span = person_spans.get(fk), person_spans.get(tk)
        if f_span and t_span:
            overlap_lo = max(f_span[0], t_span[0])
            overlap_hi = min(f_span[1], t_span[1])
            if overlap_lo > overlap_hi:
                errors.append(
                    f"relations[{idx}] ({rel.get('id')}): 跨世穿越关系 {fk}({f_span[0]}..{f_span[1]}) "
                    f"↔ {tk}({t_span[0]}..{t_span[1]}) 生命无交集"
                )
        # 关系方向白名单（rule 5）：君主集合来自 base POLITY_PROFILES.rulersZh 的反查。
        rulers = (lore_indexes or {}).get("ruler_keys") or set()
        rel_type = rel.get("type")

        def is_ruler(pkey: str) -> bool:
            """base 君主集合，或包内声明时标了 ruler=true 的人物。"""
            return pkey in rulers or bool((declared_persons.get(pkey) or {}).get("ruler"))

        if (rulers or declared_persons) and fk and tk:
            f_ruler, t_ruler = is_ruler(fk), is_ruler(tk)
            if rel_type == "MONARCH":
                if t_ruler and not f_ruler:
                    errors.append(
                        f"relations[{idx}] ({rel.get('id')}): MONARCH 方向反了——应从君主 {tk} 指向臣属 {fk}"
                    )
                elif not f_ruler and not t_ruler:
                    errors.append(
                        f"relations[{idx}] ({rel.get('id')}): MONARCH 两端都不是本地已收录君主（{fk} / {tk}）"
                    )
        if rel_type == "MENTOR" and f_span and t_span:
            gap = f_span[0] - t_span[0]
            if gap > MENTOR_MAX_YOUNGER_YEARS:
                errors.append(
                    f"relations[{idx}] ({rel.get('id')}): MENTOR 方向可疑——from {fk} 比 to {tk} 晚出生 {gap} 年（师长应早于学生）"
                )
        fy, ty = rel.get("fromYear"), rel.get("toYear")
        if fy is not None and ty is not None and (not isinstance(fy, int) or not isinstance(ty, int) or fy > ty):
            errors.append(f"relations[{idx}] ({rel.get('id')}): 时态区间非法 fromYear={fy!r} > toYear={ty!r}")
        ek = rel.get("evidenceKind")
        if ek is not None and ek not in {"HISTORY", "STRUCTURED_KB", "LITERATURE"}:
            errors.append(f"relations[{idx}] ({rel.get('id')}): 非法 evidenceKind={ek!r}")
        anchor_ev = rel.get("anchorEventId")
        draft_event_ids = {str(e.get("id", "")).strip() for e in (draft.get("events") or []) if isinstance(e, dict) and e.get("id")}
        known_events = ((lore_indexes or {}).get("event_ids") or set()) | draft_event_ids
        if anchor_ev and known_events and anchor_ev not in known_events:
            errors.append(f"relations[{idx}] ({rel.get('id')}): 悬空 anchorEventId={anchor_ev!r}")

    for idx, res in enumerate(draft.get("resources") or []):
        check_id(f"resources[{idx}]", res)
        if res.get("kind") not in VALID_MEDIA_KINDS:
            errors.append(f"resources[{idx}]: 非法 kind={res.get('kind')}")
        creator_low = f"{res.get('creator', '')} {res.get('titleZh', '')}".lower()
        for bad_kw in FAKE_CREATOR_KEYWORDS:
            if bad_kw in creator_low:
                errors.append(f"resources[{idx}] ({res.get('id')}): 疑似虚构/占位作品（命中 {bad_kw!r}）")
                break
        creator_raw = str(res.get("creator") or "").strip()
        if creator_raw and re.fullmatch(r"[（(][^（()）]*[）)]", creator_raw):
            errors.append(f"resources[{idx}] ({res.get('id')}): creator={creator_raw!r} 是整段括号占位，必须写真实人名/机构")
        else:
            for bad_kw in PLACEHOLDER_CREATOR_KEYWORDS:
                if bad_kw in creator_raw:
                    errors.append(f"resources[{idx}] ({res.get('id')}): creator={creator_raw!r} 是占位/虚构署名（命中 {bad_kw!r}）")
                    break

    for idx, ws in enumerate(draft.get("world_sync") or []):
        check_id(f"world_sync[{idx}]", ws)
        if ws.get("region") not in VALID_WORLD_REGIONS:
            errors.append(f"world_sync[{idx}]: 非法 region={ws.get('region')}")
        fy = ws.get("fromYear")
        if not isinstance(fy, int) or fy == 0:
            errors.append(f"world_sync[{idx}]: 非法 fromYear={fy}")
        else:
            ey = ws.get("endYear")
            if ey is not None and (not isinstance(ey, int) or ey == 0):
                errors.append(f"world_sync[{idx}]: 非法 endYear={ey}")
            else:
                end_eff = ey if isinstance(ey, int) else fy
                if end_eff < fy:
                    errors.append(f"world_sync[{idx}] ({ws.get('id')}): endYear {ey} 早于 fromYear {fy}")
                elif max(fy, y_from) > min(end_eff, y_to):
                    errors.append(
                        f"world_sync[{idx}] ({ws.get('id')}): 同期世界史 {fy}..{end_eff} 与朝代窗口 {y_from}..{y_to} 无重叠"
                    )

    draft_event_ids = {str(e.get("id", "")).strip() for e in (draft.get("events") or []) if isinstance(e, dict) and e.get("id")}
    known_events = ((lore_indexes or {}).get("event_ids") or set()) | draft_event_ids
    for idx, th in enumerate(draft.get("themes") or []):
        check_id(f"themes[{idx}]", th)
        if not isinstance(th.get("titleZh"), str) or not th["titleZh"].strip():
            errors.append(f"themes[{idx}] ({th.get('id')}): titleZh 必须非空")
        for pkey in th.get("personKeys") or []:
            if person_keys and str(pkey) not in person_keys:
                errors.append(f"themes[{idx}] ({th.get('id')}): 悬空人物引用 {pkey}")
        for ev_id in th.get("eventIds") or []:
            if known_events and str(ev_id) not in known_events:
                errors.append(f"themes[{idx}] ({th.get('id')}): 悬空事件引用 {ev_id}")
        ty_from, ty_to = th.get("yearFrom"), th.get("yearTo")
        if ty_from is not None and ty_to is not None and (not isinstance(ty_from, int) or not isinstance(ty_to, int) or ty_from > ty_to):
            errors.append(f"themes[{idx}] ({th.get('id')}): yearFrom={ty_from!r} > yearTo={ty_to!r}")

    return errors


def quarantine_draft(
    draft: dict[str, Any],
    y_from: int,
    y_to: int,
    dynasty_key: str,
    lore_indexes: dict[str, Any] | None = None,
) -> tuple[dict[str, Any], list[dict[str, Any]]]:
    """逐条复用 validate_draft() 分离未通过质检的坏记录，保住同一批中所有合规数据。"""
    clean: dict[str, Any] = {
        "persons": [],
        "events": [],
        "relations": [],
        "themes": [],
        "resources": [],
        "world_sync": [],
    }
    quarantined: list[dict[str, Any]] = []

    for rec in draft.get("persons") or []:
        errs = validate_draft({"persons": [rec]}, y_from, y_to, dynasty_key, lore_indexes)
        if errs:
            quarantined.append({"dimension": "persons", "item": rec, "errors": errs})
        else:
            clean["persons"].append(rec)

    for dim in ("events", "relations", "themes", "resources", "world_sync"):
        for rec in draft.get(dim) or []:
            probe = {"persons": clean["persons"], dim: [rec]}
            if dim in ("relations", "themes"):
                probe["events"] = clean["events"]
            errs = validate_draft(probe, y_from, y_to, dynasty_key, lore_indexes)
            if errs:
                quarantined.append({"dimension": dim, "item": rec, "errors": errs})
            else:
                clean[dim].append(rec)
    return clean, quarantined


def call_llm(
    base_url: str,
    api_key: str,
    model: str,
    system: str,
    user: str,
    timeout_sec: int = 600,
    ollama_num_ctx: int = 16384,
    force_ollama_native: bool = False,
    usage_out: dict[str, Any] | None = None,
) -> str:
    """支持 OpenAI `/v1/chat/completions` 与本地 Ollama 原生 `/api/chat`（自动传 num_ctx 防截断）。

    线上网关兼容性（如 OpenCode Go：`https://opencode.ai/inference/go/openai/v1`）：
    - `YUJI_LLM_SESSION_ID` → 发 `x-opencode-session`（Go 要求每次会话稳定 ID 以便路由/缓存）；
    - `YUJI_LLM_MAX_TOKENS` → 线上请求带 `max_tokens`（默认 8192，避免默认值截断长 JSON）；
    - `YUJI_LLM_USER_AGENT` → 覆盖默认 UA（Go 要求客户端标识自己，而非通用 SDK 名）；
    - `YUJI_LLM_EXTRA_HEADERS`（JSON 对象）→ 额外请求头，供其它网关透传；
    - `YUJI_LLM_REASONING_EFFORT` → 线上请求带 `reasoning_effort`（DeepSeek V4.1 实测：
      默认推理会把 16K 输出预算烧掉 12–15K 导致 JSON 被截断；设 `none` 可 0 推理输出，）
    `usage_out` 非空时回填服务端返回的 usage（含 reasoning/cost），用于核对 token 账单。
    """
    clean_base = base_url.rstrip("/")
    is_ollama = force_ollama_native or (":11434" in clean_base)

    if is_ollama:
        # 剥掉末尾 /v1，直连原生 /api/chat 以生效 options.num_ctx & num_predict
        native_base = clean_base[:-3] if clean_base.endswith("/v1") else clean_base
        endpoint = f"{native_base}/api/chat"
        body_obj: dict[str, Any] = {
            "model": model,
            "stream": False,
            "format": "json",
            "options": {
                "num_ctx": ollama_num_ctx,
                "num_predict": 8192,
                "temperature": 0.3,
            },
            "messages": [
                {"role": "system", "content": system},
                {"role": "user", "content": user},
            ],
        }
    else:
        endpoint = f"{clean_base}/chat/completions"
        body_obj = {
            "model": model,
            "temperature": 0.4,
            "max_tokens": int(os.environ.get("YUJI_LLM_MAX_TOKENS", "8192")),
            "messages": [
                {"role": "system", "content": system},
                {"role": "user", "content": user},
            ],
        }
        effort = os.environ.get("YUJI_LLM_REASONING_EFFORT", "").strip()
        if effort:
            body_obj["reasoning_effort"] = effort

    body = json.dumps(body_obj, ensure_ascii=False).encode("utf-8")
    headers = {
        "Content-Type": "application/json",
        "Accept": "application/json",
        "User-Agent": os.environ.get("YUJI_LLM_USER_AGENT", "yuji-pack-generator/1.0"),
    }
    if api_key:
        headers["Authorization"] = f"Bearer {api_key}"
    session_id = os.environ.get("YUJI_LLM_SESSION_ID", "").strip()
    if session_id:
        headers["x-opencode-session"] = session_id
    extra = os.environ.get("YUJI_LLM_EXTRA_HEADERS", "").strip()
    if extra:
        headers.update(json.loads(extra))
    req = urllib.request.Request(endpoint, data=body, headers=headers, method="POST")
    try:
        with urllib.request.urlopen(req, timeout=timeout_sec) as resp:
            payload = json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        detail = e.read().decode("utf-8", errors="replace")[:300]
        raise RuntimeError(f"HTTP {e.code}: {detail}") from e

    if usage_out is not None:
        usage_out.clear()
        usage_out.update(payload.get("usage") or {})
        usage_out["_model"] = payload.get("model", model)
    if is_ollama and "message" in payload:
        return payload["message"].get("content", "")
    return payload["choices"][0]["message"]["content"]


def self_test() -> int:
    indexes = {
        # 「应天府」两朝同名的典型：北宋应天府=商丘(115.65,34.44)，明应天府=南京(118.78,32.06)
        "places": {"长安": (108.94, 34.34), "玉门关": (93.86, 40.35),
                   "应天府": (115.65, 34.44), "南京": (118.78, 32.06)},
        "person_keys": {"huoqubing", "hanwudi", "wangmang", "liubang"},
        "person_spans": {
            "huoqubing": (-140, -117),
            "hanwudi": (-156, -87),
            "wangmang": (-45, 23),
            "liubang": (-256, -195),
        },
        "ruler_keys": {"hanwudi", "liubang"},
        # 与 verify_packs._load_base_refs 同口径：两晋在 base 里是 xijin/dongjin，没有合并的 "jin"
        "dynasty_keys": {"xihan", "qin", "ming", "xijin", "dongjin"},
    }
    good = {
        "events": [{"id": "own_xihan_mobei", "dynastyKey": "xihan", "year": -119, "coord": [108.94, 34.34], "site": "长安", "zh": "漠北之战", "persons": ["huoqubing", "hanwudi"]}],
        "relations": [{"id": "own_xihan_rel1", "fromKey": "hanwudi", "fromZh": "汉武帝", "toKey": "huoqubing", "toZh": "霍去病", "type": "MONARCH", "labelZh": "君臣"}],
        "resources": [{"id": "own_xihan_res1", "kind": "DOCUMENTARY", "titleZh": "河西走廊", "creator": "央视"}],
        "world_sync": [{"id": "own_xihan_ws1", "fromYear": -119, "endYear": None, "region": "EUROPE", "titleZh": "罗马扩张"}],
    }
    assert validate_draft(good, -202, 8, "xihan", indexes) == []
    # v0.4.0 正例：包内声明新人物，events/relations 引用 declared key 必须放行（declare-before-use）
    with_person = {
        "events": [{"id": "own_xihan_qiguo", "dynastyKey": "xihan", "year": -154,
                    "coord": [108.94, 34.34], "site": "长安", "zh": "七国之乱",
                    "persons": ["own_xihan_pe_jingdi"]}],
        "persons": [{"key": "own_xihan_pe_jingdi", "zh": "汉景帝", "en": "Emperor Jing",
                     "dynastyKey": "xihan", "span": [-188, -141], "ruler": True,
                     "_provenance": {"source": "wikidata"}}],
        "relations": [{"id": "own_xihan_rel_jd", "fromKey": "own_xihan_pe_jingdi", "fromZh": "汉景帝",
                       "toKey": "hanwudi", "toZh": "汉武帝", "type": "KIN", "labelZh": "父子"}],
        "resources": [], "world_sync": [],
    }
    person_errs = validate_draft(with_person, -202, 8, "xihan", indexes)
    assert person_errs == [], f"声明后引用必须放行: {person_errs}"
    # 声明君主（ruler:true）参与 MONARCH 时不能误判「两端都不是君主」
    ruler_draft = {
        "events": [], "resources": [], "world_sync": [],
        "persons": [{"key": "own_xihan_pe_jingdi", "zh": "汉景帝", "dynastyKey": "xihan",
                     "span": [-188, -141], "ruler": True,
                     "_provenance": {"source": "wikidata"}}],
        "relations": [{"id": "own_xihan_mon", "fromKey": "own_xihan_pe_jingdi", "fromZh": "汉景帝",
                       "toKey": "hanwudi", "toZh": "汉武帝", "type": "MONARCH", "labelZh": "君臣"}],
    }
    ruler_errs = validate_draft(ruler_draft, -202, 8, "xihan", indexes)
    assert ruler_errs == [], f"声明君主方向应放行: {ruler_errs}"
    # 反向：声明不合规必须拦（坏前缀、缺出处、span 倒置、与 base 重名、重复声明）
    bad_persons = {
        "events": [], "relations": [], "resources": [], "world_sync": [],
        "persons": [
            {"key": "xihan_jingdi", "zh": "汉景帝", "dynastyKey": "xihan", "span": [-188, -141],
             "_provenance": {"source": "wikidata"}},
            {"key": "own_xihan_pe_noprov", "zh": "无出处", "dynastyKey": "xihan", "span": [-100, -90]},
            {"key": "own_xihan_pe_span", "zh": "倒置", "dynastyKey": "xihan", "span": [10, -10],
             "_provenance": {"source": "wikidata"}},
            {"key": "hanwudi", "zh": "冒名", "dynastyKey": "xihan", "span": [-156, -87],
             "_provenance": {"source": "wikidata"}},
            {"key": "own_xihan_pe_dup", "zh": "重复", "dynastyKey": "xihan", "span": [-100, -90],
             "_provenance": {"source": "wikidata"}},
            {"key": "own_xihan_pe_dup", "zh": "重复2", "dynastyKey": "xihan", "span": [-100, -90],
             "_provenance": {"source": "wikidata"}},
        ],
    }
    bp_errs = validate_draft(bad_persons, -202, 8, "xihan", indexes)
    bp_joined = "\n".join(bp_errs)
    assert "own_xihan_ 开头" in bp_joined, f"坏前缀必须拦: {bp_errs}"
    assert "_provenance.source" in bp_joined, f"缺出处必须拦: {bp_errs}"
    assert "span 生年 10 晚于卒年 -10" in bp_joined, f"span 倒置必须拦: {bp_errs}"
    assert "与 base 人物 key 重名" in bp_joined, f"与 base 重名必须拦: {bp_errs}"
    assert "重复声明人物 key=own_xihan_pe_dup" in bp_joined, f"重复声明必须拦: {bp_errs}"
    # 括号消歧：应天府（南京）用南京坐标必须放行（历史同名的正确写法）
    disambig = {
        "events": [{"id": "own_ming_nanjing", "dynastyKey": "ming", "year": 1405,
                    "coord": [118.78, 32.06], "site": "应天府（南京）", "zh": "郑和自南京下西洋"}],
        "relations": [], "resources": [], "world_sync": [],
    }
    assert validate_draft(disambig, 1368, 1644, "ming", indexes) == [], "括号消歧应放行"
    # 反向：同样写应天府（南京）却给商丘坐标，仍须报漂移（不能把消歧当免检）
    wrong = {"events": [dict(disambig["events"][0], coord=[115.65, 34.44])],
             "relations": [], "resources": [], "world_sync": []}
    wrong_errs = validate_draft(wrong, 1368, 1644, "ming", indexes)
    assert any("偏差" in e for e in wrong_errs), f"消歧后仍须查坐标漂移: {wrong_errs}"

    # 复现实测中 gemma4 踩中的全部 5 类硬伤，必须全部拦截！
    bad = {
        "events": [
            # 1) 无命名空间 + 长安写到洛阳 (114.0, 34.0) 偏差 > 400km + -74 年霍去病已去世
            {"id": "e001", "dynastyKey": "xihan", "year": -74, "coord": [114.0, 34.0], "site": "长安·未央宫", "persons": ["huoqubing"]},
        ],
        "relations": [
            # 2) 王莽(-45..23) ↔ 刘邦(-256..-195) 跨世穿越 + 非法枚举 SUCCESSOR
            {"id": "own_xihan_r1", "fromKey": "wangmang", "toKey": "liubang", "type": "SUCCESSOR"},
            # 3) MONARCH 方向反了（臣属→君主）
            {"id": "own_xihan_r2", "fromKey": "huoqubing", "toKey": "hanwudi", "type": "MONARCH"},
            # 4) MENTOR 方向可疑（师长比学生晚出生 16 年）
            {"id": "own_xihan_r3", "fromKey": "huoqubing", "toKey": "hanwudi", "type": "MENTOR"},
        ],
        "resources": [
            # 5) 虚构 creator「（虚拟）」
            {"id": "own_xihan_m1", "kind": "BOOK", "titleZh": "假书", "creator": "张三（虚拟）"},
            # 6) 括号占位 creator（实测 gemma4 的「（历史纪录片）」）
            {"id": "own_xihan_m2", "kind": "DOCUMENTARY", "titleZh": "丝路", "creator": "（历史纪录片）"},
        ],
        "world_sync": [
            # 7) 同期世界史整段早于朝代窗口
            {"id": "own_xihan_ws2", "fromYear": -268, "endYear": -232, "region": "SOUTH_ASIA", "titleZh": "孔雀王朝"},
        ],
    }
    # 8) 关键事件年份错位（王莽建新 9 CE，23 是覆灭年）
    bad["events"].append(
        {"id": "own_xihan_mang", "dynastyKey": "xihan", "year": 23, "coord": [108.94, 34.26], "site": "长安", "zh": "王莽篡汉", "persons": []}
    )
    # 反向：悬空人物引用（模型给 sparse 朝代编 own_xxx_pe_* 之类的新人物 key）
    dangling = {
        "events": [{"id": "own_xihan_dang1", "dynastyKey": "xihan", "year": -119,
                    "coord": [108.94, 34.34], "site": "长安", "zh": "漠北之战",
                    "persons": ["own_xihan_pe_fake"]}],
        "relations": [{"id": "own_xihan_dang2", "fromKey": "hanwudi", "fromZh": "汉武帝",
                       "toKey": "own_xihan_pe_fake", "toZh": "假人物", "type": "MONARCH", "labelZh": "君臣"}],
        "resources": [], "world_sync": [],
    }
    dang_errs = validate_draft(dangling, -202, 8, "xihan", indexes)
    assert sum("悬空" in e for e in dang_errs) >= 2, f"悬空人物引用必须硬拦: {dang_errs}"
    # 反向：包不能新增朝代 key（实测两晋写成 "jin" 会被 verify_packs 判悬空朝代）
    jin_errs = validate_draft(good, 266, 420, "jin", indexes)
    assert any("不在 base" in e for e in jin_errs), f"未知朝代 key 必须硬拦: {jin_errs}"

    errs = validate_draft(bad, -202, 8, "xihan", indexes)
    joined = "\n".join(errs)
    assert "命名空间" in joined, f"missing namespace check: {errs}"
    assert "偏差" in joined, f"missing coord drift check: {errs}"
    assert "冲突" in joined, f"missing person span check: {errs}"
    assert "跨世穿越" in joined, f"missing relation overlap check: {errs}"
    assert "虚构" in joined, f"missing fake creator check: {errs}"
    assert "MONARCH 方向反了" in joined, f"missing monarch direction check: {errs}"
    assert "MENTOR 方向可疑" in joined, f"missing mentor direction check: {errs}"
    assert "占位" in joined, f"missing placeholder creator check: {errs}"
    assert "篡汉" in joined and "史实区间" in joined, f"missing key-event year check: {errs}"
    assert "无重叠" in joined, f"missing world-sync window check: {errs}"
    print(
        f"generate_pack_draft self-test PASS（拦截 {len(errs)} 条 / 10 类典型幻觉；"
        "PERSONS declare-before-use 正反例通过）"
    )
    return 0


def _print_usage(usage: dict[str, Any]) -> None:
    if not usage:
        return
    pt = usage.get("prompt_tokens", "?")
    ct = usage.get("completion_tokens", "?")
    rt = (usage.get("completion_tokens_details") or {}).get("reasoning_tokens", 0)
    cached = (usage.get("prompt_tokens_details") or {}).get("cached_tokens", 0)
    cost = usage.get("cost")
    cost_txt = f"，费用 ${cost}" if isinstance(cost, (int, float)) and cost else ""
    print(f"  token 用量：输入 {pt}（缓存命中 {cached}）/ 输出 {ct}（其中推理 {rt}）{cost_txt}")


def build_repair_prompt(
    dynasty_key: str,
    preset: dict[str, Any],
    ctx: dict[str, Any],
    draft: dict[str, Any],
    errors: list[str],
) -> tuple[str, str]:
    """修复轮：把草稿与质检器硬错一起回喂模型，只要求定点修复，降低人工改动量。

    系统规则直接复用生成轮的规则块（避免两套规则漂移），再追加一条「这是修复轮」。
    """
    system, _ = build_prompt(dynasty_key, preset, ctx)
    system += "\n11) 这是修复轮：只修复下方列出的确定性硬错，其余内容尽量保持；仍然只输出完整 JSON 对象。"
    person_keys = [p.get("key", "") for p in ctx.get("persons") or [] if p.get("key")]
    user = (
        f"朝代「{preset['zh']}」（dynastyKey={dynasty_key}，年份 {preset['from']}..{preset['to']}）当前草稿：\n"
        f"{json.dumps(draft, ensure_ascii=False)}\n\n"
        "质检器发现以下硬错，请逐条修复（修完仍须满足系统硬规则）：\n"
        + "\n".join(f"- {e}" for e in errors)
        + f"\n\n修复要点：\n"
        f"- events.persons 与 relations 的 fromKey/toKey 都只能使用本地人物表 key（表里没有的人物一律不要引用，宁缺勿错）：{json.dumps(person_keys, ensure_ascii=False)}\n"
        "- 关系两人生命区间必须有交集（跨世关系直接删掉或改成同时代人物）；\n"
        "- 关系方向：MONARCH=君主→臣属，MENTOR=师长→学生（师长早出生）；\n"
        "- 事件年份必须落在朝代窗口内，且与人物生卒不冲突；world_sync 区间必须与朝代窗口重叠；\n"
        "- 地名坐标必须与本地权威地名表一致（同名地按「参考名（现代地名）」消歧时，坐标用现代地名的那份）；\n"
        "- 只输出修复后的 JSON，不要任何解释。"
    )
    return system, user


def main() -> int:
    ap = argparse.ArgumentParser(description="批量生成朝代扩展包草稿（落盘到 data/drafts/）")
    ap.add_argument("--dynasties", help="逗号分隔朝代键，如 tang,beisong,ming")
    ap.add_argument("--all", action="store_true", help="批量跑全部预设朝代")
    ap.add_argument("--dry-run", action="store_true", help="只打印提示词与统计，不发网络请求")
    ap.add_argument("--force", action="store_true", help="覆盖已存在的草稿")
    ap.add_argument("--timeout", type=int, default=int(os.environ.get("YUJI_LLM_TIMEOUT_SEC", "600")), help="请求超时秒数（默认 600）")
    ap.add_argument("--num-ctx", type=int, default=16384, help="本地 Ollama 原生上下文长度（默认 16384）")
    ap.add_argument("--ollama-native", action="store_true", help="强制走 Ollama 原生 /api/chat")
    ap.add_argument("--self-test", action="store_true", help="运行离线自测")
    ap.add_argument("--repair-tries", type=int, default=int(os.environ.get("YUJI_LLM_REPAIR_TRIES", "0")),
                    help="质检有硬错时自动回喂错误并要求模型修复的轮数（默认 0=只报错不修）")
    ap.add_argument("--repair-only", action="store_true",
                    help="不重新生成：读取 data/drafts/ 已有 draft.json，只跑修复轮（需 --repair-tries>0）")
    ap.add_argument("--revalidate", action="store_true",
                    help="不发请求：用当前校验器重新校验 data/drafts/ 下所有草稿并刷新 validationWarnings")
    ap.add_argument("--validate-only", type=Path,
                    help="校验指定的单个 draft.json 文件（配合 --quarantine 可自动隔离坏条目）")
    ap.add_argument("--quarantine", action="store_true",
                    help="修复轮之后或 --validate-only 时，将仍未通过的单条隔离到 draft.quarantined，保住有效条目")
    args = ap.parse_args()

    if args.self_test:
        return self_test()

    if args.validate_only:
        df: Path = args.validate_only
        if not df.is_file():
            print(f"❌ 找不到草稿文件：{df}", file=sys.stderr)
            return 1
        lore = load_lore()
        indexes = build_lore_indexes(lore)
        env = json.loads(df.read_text(encoding="utf-8"))
        y_from, y_to = int(env.get("from", 0)), int(env.get("to", 0))
        dkey = str(env.get("dynastyKey", "")).strip()
        if args.quarantine:
            clean, quarantined = quarantine_draft(env.get("data") or {}, y_from, y_to, dkey, indexes)
            env["data"] = clean
            if quarantined:
                env["quarantined"] = (env.get("quarantined") or []) + quarantined
            errs = validate_draft(clean, y_from, y_to, dkey, indexes)
            env["validationWarnings"] = errs
            df.write_text(json.dumps(env, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
            print(f"✓ {df.name}：保留合规数据，隔离 {len(quarantined)} 条问题记录，剩余硬错 {len(errs)} 条")
            return 1 if errs else 0
        errs = validate_draft(env.get("data") or {}, y_from, y_to, dkey, indexes)
        env["validationWarnings"] = errs
        df.write_text(json.dumps(env, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        if errs:
            print(f"❌ {df} 校验未通过（{len(errs)} 条）：")
            for e in errs[:8]:
                print(f"  - {e}")
            return 1
        print(f"✓ {df} 校验通过")
        return 0

    if args.revalidate:
        lore = load_lore()
        indexes = build_lore_indexes(lore)
        clean = bad = 0
        for d in sorted(DRAFTS_ROOT.iterdir()):
            f = d / "draft.json"
            if not f.exists():
                continue
            env = json.loads(f.read_text(encoding="utf-8"))
            errs = validate_draft(env.get("data") or {}, env.get("from", 0), env.get("to", 0),
                                  env.get("dynastyKey", ""), indexes)
            if env.get("validationWarnings") != errs:
                env["validationWarnings"] = errs
                f.write_text(json.dumps(env, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
            if errs:
                bad += 1
                print(f"{d.name}: {len(errs)} 条硬错")
                for e in errs[:6]:
                    print(f"  - {e}")
            else:
                clean += 1
        print(f"重新校验完成：{clean} 个通过 / {bad} 个待修")
        return 0

    if args.all:
        targets = list(DYNASTY_PRESETS.keys())
    elif args.dynasties:
        targets = [x.strip() for x in args.dynasties.split(",") if x.strip()]
    else:
        ap.error("请指定 --dynasties 或 --all（或运行 --self-test）")

    base_url = os.environ.get("YUJI_LLM_BASE_URL", "").strip()
    model = os.environ.get("YUJI_LLM_MODEL", "").strip()
    api_key = os.environ.get("YUJI_LLM_API_KEY", "").strip()
    if not args.dry_run and (not base_url or not model):
        print("错误：请先设置环境变量 YUJI_LLM_BASE_URL、YUJI_LLM_MODEL（及 YUJI_LLM_API_KEY）", file=sys.stderr)
        return 2

    lore = load_lore()
    indexes = build_lore_indexes(lore)

    for key in targets:
        preset = DYNASTY_PRESETS.get(key)
        if not preset:
            print(f"跳过未知朝代键：{key}（可选：{', '.join(DYNASTY_PRESETS)}）", file=sys.stderr)
            continue
        pack_id = preset["packId"]
        out_file = DRAFTS_ROOT / pack_id / "draft.json"
        if out_file.exists() and not args.force and not args.dry_run and not args.repair_only:
            print(f"· 跳过已存在草稿：{out_file}（加 --force 可覆盖）")
            continue

        ctx = load_lore_context(key, preset["from"], preset["to"], lore)
        system, user = build_prompt(key, preset, ctx)
        if args.repair_only:
            ex_file = DRAFTS_ROOT / pack_id / "draft.json"
            if not ex_file.exists():
                print(f"  ✗ {pack_id} 没有已生成的 draft.json，跳过", file=sys.stderr)
                continue
            env = json.loads(ex_file.read_text(encoding="utf-8"))
            parsed = env.get("data") or {}
            errors = validate_draft(parsed, env.get("from", preset["from"]), env.get("to", preset["to"]), key, indexes)
            print(f"→ 修复 {pack_id}（当前 {len(errors)} 条硬错，最多 {args.repair_tries} 轮）…")
            for attempt in range(1, max(1, args.repair_tries) + 1):
                if not errors:
                    break
                r_system, r_user = build_repair_prompt(key, preset, ctx, parsed, errors)
                r_usage: dict[str, Any] = {}
                r_raw = call_llm(
                    base_url, api_key, model, r_system, r_user,
                    timeout_sec=args.timeout,
                    ollama_num_ctx=args.num_ctx,
                    force_ollama_native=args.ollama_native,
                    usage_out=r_usage,
                )
                _print_usage(r_usage)
                r_parsed = extract_json_object(r_raw)
                if r_parsed is None:
                    print("    ✗ 修复轮返回无法解析为 JSON，保留上一版", file=sys.stderr)
                    continue
                r_errors = validate_draft(r_parsed, env.get("from", preset["from"]), env.get("to", preset["to"]), key, indexes)
                if len(r_errors) < len(errors):
                    parsed, errors = r_parsed, r_errors
                    print(f"    修复后硬错 {len(errors)} 条")
                else:
                    print(f"    修复无改善（{len(r_errors)} 条），停止")
                    break
            env["data"] = parsed
            env["validationWarnings"] = errors
            ex_file.write_text(json.dumps(env, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
            status = "✓ 质检通过" if not errors else f"⚠ 仍有 {len(errors)} 条硬错"
            print(f"  {status} → {ex_file}")
            for err in errors[:8]:
                print(f"    - {err}")
            continue

        if args.dry_run:
            print(f"=== DRY-RUN {pack_id} ({preset['zh']} {preset['from']}..{preset['to']}) ===")
            print(f"本地已有事件 {ctx['existingEventCount']} 条，人物 {len(ctx['persons'])} 位，权威坐标 {len(ctx['placeRefs'])} 处")
            continue

        print(f"→ 正在生成 {pack_id}（{preset['zh']}，超时 {args.timeout}s）…")
        usage: dict[str, Any] = {}
        raw = call_llm(
            base_url, api_key, model, system, user,
            timeout_sec=args.timeout,
            ollama_num_ctx=args.num_ctx,
            force_ollama_native=args.ollama_native,
            usage_out=usage,
        )
        _print_usage(usage)
        parsed = extract_json_object(raw)
        if parsed is None:
            raw_dump = DRAFTS_ROOT / pack_id / "raw_failed.txt"
            raw_dump.parent.mkdir(parents=True, exist_ok=True)
            raw_dump.write_text(raw, encoding="utf-8")
            print(f"  ✗ {pack_id} 返回内容无法解析为 JSON，原始输出已存 {raw_dump}", file=sys.stderr)
            continue
        errors = validate_draft(parsed, preset["from"], preset["to"], key, indexes)

        # 修复轮：有硬错时把草稿+错误清单回喂模型（只接受错误数下降的结果，避免改坏）
        tries = max(0, args.repair_tries)
        for attempt in range(1, tries + 1):
            if not errors:
                break
            print(f"  ↻ 修复轮 {attempt}/{tries}（当前 {len(errors)} 条硬错）…")
            r_system, r_user = build_repair_prompt(key, preset, ctx, parsed, errors)
            r_usage: dict[str, Any] = {}
            r_raw = call_llm(
                base_url, api_key, model, r_system, r_user,
                timeout_sec=args.timeout,
                ollama_num_ctx=args.num_ctx,
                force_ollama_native=args.ollama_native,
                usage_out=r_usage,
            )
            _print_usage(r_usage)
            r_parsed = extract_json_object(r_raw)
            if r_parsed is None:
                print("    ✗ 修复轮返回无法解析为 JSON，保留上一版", file=sys.stderr)
                continue
            r_errors = validate_draft(r_parsed, preset["from"], preset["to"], key, indexes)
            if len(r_errors) < len(errors):
                parsed, errors = r_parsed, r_errors
                print(f"    修复后硬错 {len(errors)} 条")
            else:
                print(f"    修复无改善（{len(r_errors)} 条），保留上一版")
                break

        if args.quarantine and errors:
            parsed, quarantined = quarantine_draft(parsed, preset["from"], preset["to"], key, indexes)
            errors = validate_draft(parsed, preset["from"], preset["to"], key, indexes)
        else:
            quarantined = []

        envelope = {
            "protocolVersion": 1,
            "id": pack_id,
            "version": 1,
            "versionName": "1.0.0",
            "title": f"{preset['zh']}·史事与人物扩展包",
            "summary": f"涵盖 {preset['zh']}（{preset['from']}..{preset['to']}）扩展事件、人物关系与专题脉络。",
            "description": (
                f"由自动化草稿与确定性门禁构建的「{preset['zh']}」专题内容包"
                f"（{preset['from']}..{preset['to']}），包含扩展事件、人物关系与专题脉络。"
            ),
            "author": os.environ.get("YUJI_PACK_AUTHOR", "禹迹社区"),
            "updatedAt": date.today().isoformat(),
            "source": "own",
            "dynastyKey": key,
            "from": preset["from"],
            "to": preset["to"],
            "license": "GPL-3.0",
            "priority": 20,
            "merge": "OVERLAY",
            "reviewedBy": None,  # 人工审校完成后填署名，build_packs.py 才放行
            "validationWarnings": errors,
            "data": parsed,
        }
        if quarantined:
            envelope["quarantined"] = quarantined
        out_file.parent.mkdir(parents=True, exist_ok=True)
        out_file.write_text(json.dumps(envelope, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        status = "✓ 质检通过" if not errors else f"⚠ 拦截 {len(errors)} 条硬错（请先人工修正）"
        print(f"  {status} → {out_file}")
        for err in errors[:8]:
            print(f"    - {err}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
