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
    # 先秦/南北朝此前缺失，导致 --dynasties zhanguo,nanbei 被静默跳过。
    "zhanguo": {"packId": "zhanguo-detail", "zh": "战国", "from": -475, "to": -221},
    "qin": {"packId": "qin-unify", "zh": "秦", "from": -221, "to": -206},
    "xihan": {"packId": "xihan-wudi", "zh": "西汉", "from": -202, "to": 8},
    "donghan": {"packId": "donghan-detail", "zh": "东汉", "from": 25, "to": 220},
    "sanguo": {"packId": "sanguo-detail", "zh": "三国", "from": 220, "to": 280},
    # base 的 dynastyKey 用 xijin/dongjin（人物画像也按这两段分组），没有合并的 "jin"；
    # 写成 "jin" 会被 verify_packs 判「悬空朝代引用」，所以拆成两包各取 base 已有 segment。
    "xijin": {"packId": "xijin-detail", "zh": "西晋", "from": 266, "to": 316},
    "dongjin": {"packId": "dongjin-detail", "zh": "东晋", "from": 317, "to": 420},
    "nanbei": {"packId": "nanbei-detail", "zh": "南北朝", "from": 420, "to": 589},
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


_BASE_PERSON_KEYS: frozenset[str] | None = None


def base_person_keys() -> frozenset[str]:
    """base 已收录人物 key（`lore.PERSON_PROFILES`），供行旅 key 校验复用。

    行旅的接口契约是「journey.key == person.key」（界面用 `journeyForPerson(key)` 找行迹），
    所以包内行旅既可以指向本包人物（`own_<dynasty>_` 前缀），也可以指向 base 人物
    （key 就是 base 人物的 key，例如 `tangxuanzong`）。不带这一条时，用名人做行旅会被
    误判成「越权命名空间」。
    """
    global _BASE_PERSON_KEYS
    if _BASE_PERSON_KEYS is None:
        _BASE_PERSON_KEYS = frozenset(
            str(p.get("key") or "")
            for p in load_lore().get("PERSON_PROFILES") or []
            if isinstance(p, dict) and str(p.get("key") or "").strip()
        )
    return _BASE_PERSON_KEYS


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


def _range_budget(env: str, lo: int, hi: int) -> str:
    """提示词里的条目预算；可用 YUJI_DRAFT_* 调大（验证不设上限，只约束提示词）。"""
    raw = os.environ.get(env, "").strip()
    m = re.fullmatch(r"(\d+)\s*[-–]\s*(\d+)", raw)
    if m:
        a, b = int(m.group(1)), int(m.group(2))
        if 0 < a <= b:
            return f"{a}–{b}"
    return f"{lo}–{hi}"


def _scale_budget(rng: str, parts: int) -> str:
    a, b = (int(x) for x in re.split(r"[-–]", rng))
    a = max(3, math.ceil(a / parts))
    b = max(a, math.ceil(b / parts))
    return f"{a}–{b}"


def merge_parts(parts: list[dict[str, Any]]) -> dict[str, Any]:
    """把分段生成的结果合并成一份草稿：列表拼接，按 id/key 去重，保留首次出现。"""
    merged: dict[str, Any] = {}
    seen: dict[str, set[str]] = {}
    for parsed in parts:
        for key, value in parsed.items():
            if not isinstance(value, list):
                merged.setdefault(key, value)
                continue
            bucket = merged.setdefault(key, [])
            ids = seen.setdefault(key, set())
            for item in value:
                if not isinstance(item, dict):
                    continue
                ident = item.get("id") or item.get("key")
                if ident is not None:
                    if ident in ids:
                        continue
                    ids.add(ident)
                bucket.append(item)
    return merged


def normalize_draft(draft: dict[str, Any]) -> dict[str, Any]:
    """确定性归一：同一人物（zh+span）只保留首个 key 并重写引用；同一关系只留一条。

    模型在长文本生成里会把同一人物声明两次、同一关系写两遍；靠提示词不可靠，
    这里做机械去重，让后续门禁只处理真正的内容问题。
    """
    persons = draft.get("persons") or []
    key_map: dict[str, str] = {}
    kept: list[dict[str, Any]] = []
    seen: dict[tuple[str, tuple[int, ...]], str] = {}
    for p in persons:
        if not isinstance(p, dict):
            continue
        pk = str(p.get("key", "")).strip()
        if not pk:
            continue
        ident = (str(p.get("zh", "")).strip(), tuple(p.get("span") or []))
        if ident[0] and ident in seen:
            key_map[pk] = seen[ident]
            continue
        seen[ident] = pk
        kept.append(p)
    if key_map:
        draft["persons"] = kept
        for e in draft.get("events") or []:
            if isinstance(e.get("persons"), list):
                e["persons"] = list(dict.fromkeys(key_map.get(pp, pp) for pp in e["persons"]))
        for r in draft.get("relations") or []:
            for side in ("fromKey", "toKey"):
                if r.get(side) in key_map:
                    r[side] = key_map[r[side]]
    rels = draft.get("relations") or []
    seen_rel: set[tuple[str, str, str]] = set()
    kept_rel: list[dict[str, Any]] = []
    for r in rels:
        k = (str(r.get("fromKey", "")), str(r.get("toKey", "")), str(r.get("type", "")))
        if k in seen_rel:
            continue
        seen_rel.add(k)
        kept_rel.append(r)
    if len(kept_rel) != len(rels):
        draft["relations"] = kept_rel
    return draft


def build_prompt(
    dynasty_key: str,
    preset: dict[str, Any],
    ctx: dict[str, Any],
    part: tuple[int, int] | None = None,
    index: int = 0,
    parts: int = 1,
) -> tuple[str, str]:
    ns = f"own_{dynasty_key}_"
    ev = _range_budget("YUJI_DRAFT_EVENTS", 8, 12)
    rel = _range_budget("YUJI_DRAFT_RELATIONS", 6, 10)
    res = _range_budget("YUJI_DRAFT_RESOURCES", 5, 8)
    ws = _range_budget("YUJI_DRAFT_WORLD_SYNC", 3, 5)
    pe = _range_budget("YUJI_DRAFT_PERSONS", 0, 8)
    if parts > 1:
        ev, rel, res, ws, pe = (_scale_budget(x, parts) for x in (ev, rel, res, ws, pe))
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
        "12) 每条记录都要写厚，不能只写事件名：events.zh 80–160 个汉字，按「时间/地点/人物/起因/经过/结果」交代完整，"
        "events.en 为对应的 2–4 句英文且信息量与 zh 对齐；relations.noteZh 40–80 字说明关系由来与史实依据；"
        "events.storyZh 为同一史实的现代白话故事版（100–180 字，短句，先场景后动作，不编对话/心理，数字人名地名与 zh 完全一致）；"
        "persons.descZh 为 150–600 字小传（一句话定位→2–4 件带因果的事→结局，事实只取史源与下述事件，拿不准就省略）；"
        "resources.reasonZh 60–120 字说明作品与朝代/人物的关联；world_sync.summaryZh 与 contrastZh 各 40–80 字；"
        f"若某位关键人物确属本朝主线但表里没有，可在顶层 persons 数组声明（declare-before-use，{pe} 位）："
        f"key 必须 own_{dynasty_key}_pe_ 开头、zh/en/dynastyKey/span:[生,卒] 必填、_provenance.source 必填（如 wikidata/《史记》）、"
        "若该人物是君主另加 ruler:true；声明后本包 events/relations 才能引用该 key，未声明一律悬空报错；不得与人物表已有 key 重名；"
        "13) events.site 必须是事件实际发生地，不得一律写成都城：如仁寿宫在岐州、饥民就食在洛阳、雁门之围在雁门；同一事件涉及多地时取主发生地；"
        "14) 同一人物只声明一次（同一 zh 与 span 视为同一人），同一对人物同一关系类型只写一条，重复会被硬拦；"
    )
    user = (
        f"请为朝代「{preset['zh']}」（dynastyKey={dynasty_key}，年份范围 {preset['from']}..{preset['to']}）"
        "生成一套精选内容扩展包 JSON，包含以下 4 个数组键：\n"
        f"1. events（{ev} 条核心主线事件，避开已有重复；每条 zh 80–160 字、en 2–4 句）："
        "[{id, dynastyKey, year, coord:[lon,lat], site, siteEn, zh, en, persons:[key...]}]\n"
        f"2. relations（{rel} 条核心人物关系边；fromKey/toKey 必须逐字取自下方人物表 key 且两人必须同时代）："
        "[{id, fromKey, fromZh, toKey, toZh, type, labelZh, labelEn, noteZh}]\n"
        f"3. resources（{res} 条真实书影音/纪录片/动画/诗词/成语，只写元数据与推荐理由）："
        "[{id, kind, titleZh, titleEn, creator, reasonZh, dynastyKeys, personKeys}]\n"
        f"4. world_sync（{ws} 条同期世界史对照）："
        "[{id, fromYear, endYear(可null), region(EUROPE|MIDDLE_EAST|SOUTH_ASIA|AMERICAS|GLOBAL), titleZh, titleEn, summaryZh, contrastZh}]\n"
        f"5. persons（可选 {pe} 位，仅人物表里没有、但本朝主线必需的人物；声明后其它数组才能引用）："
        "[{key(own_" + dynasty_key + "_pe_*), zh, en, dynastyKey, span:[生,卒], aliases?, ruler?, _provenance:{source}}]\n\n"
        f"本地权威地名参考坐标（务必对齐）：{json.dumps(ctx['placeRefs'], ensure_ascii=False)}\n"
        f"本地已收录人物及生卒（严禁穿越）：{json.dumps(ctx['persons'], ensure_ascii=False)}\n"
        f"本地已有事件示例（避免重复）：{json.dumps(ctx['sampleEvents'][:12], ensure_ascii=False)}"
    )
    if part is not None:
        user += (
            f"\n\n本次只生成第 {index + 1}/{parts} 段：年份窗口 {part[0]}..{part[1]}。"
            "events 的 year 必须落在该窗口内；relations/persons 只写与这一段相关的；"
            "resources/world_sync 可正常给出。不要与其它分段重复同一史实。"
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
    关键事件年份、世界史窗口、禁入源/枚举。

    同时接受两种入参：`draft.json` 数据本体（`{"events": ...}`），或完整信封
    （`{"data": {...}}`）。之前的 fill_* 工具都传信封，导致这里的规则对它们**一条都没跑**
    ——「写回前校验通过」是假绿。
    """
    if isinstance(draft.get("data"), dict) and "events" not in draft:
        draft = draft["data"]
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
    person_identities: dict[tuple[str, tuple[int, ...]], str] = {}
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
        desc = item.get("descZh")
        if desc not in (None, ""):
            if not isinstance(desc, str):
                errors.append(f"persons[{idx}] ({pk}): descZh 必须是字符串")
            elif not 150 <= len(desc) <= 600:
                errors.append(f"persons[{idx}] ({pk}): descZh 长度 {len(desc)} 超出 150–600 字")
        ident = (str(item.get("zh", "")).strip(), tuple(item.get("span") or []))
        if ident[0] and ident in person_identities:
            errors.append(
                f"persons[{idx}] ({pk}): 与 {person_identities[ident]} 重复声明同一人物「{ident[0]}」，请合并为一条"
            )
        else:
            person_identities[ident] = pk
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
        story = ev.get("storyZh")
        if story not in (None, ""):
            if not isinstance(story, str):
                errors.append(f"events[{idx}] ({ev.get('id')}): storyZh 必须是字符串")
            elif not 80 <= len(story) <= 220:
                errors.append(f"events[{idx}] ({ev.get('id')}): storyZh 长度 {len(story)} 超出 80–220 字")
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

    seen_relations: set[tuple[str, str, str]] = set()
    for idx, rel in enumerate(draft.get("relations") or []):
        check_id(f"relations[{idx}]", rel)
        if rel.get("type") not in VALID_RELATION_TYPES:
            errors.append(f"relations[{idx}]: 非法 type={rel.get('type')}")
        fk = str(rel.get("fromKey", "")).strip()
        tk = str(rel.get("toKey", "")).strip()
        if not fk or not tk or fk == tk:
            errors.append(f"relations[{idx}]: 关系端点无效 ({fk!r} -> {tk!r})")
        rkey = (fk, tk, str(rel.get("type", "")))
        if fk and tk and rkey in seen_relations:
            errors.append(f"relations[{idx}] ({rel.get('id')}): 重复关系 {fk} -{rkey[2]}-> {tk}")
        else:
            seen_relations.add(rkey)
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

    # v1 ARCS：此前完全不校验，草稿里的 ARCS 会被 build_packs 静默丢弃。
    for idx, arc in enumerate(draft.get("arcs") or []):
        check_id(f"arcs[{idx}]", arc)
        if dynasty_key and arc.get("dynastyKey") != dynasty_key:
            errors.append(f"arcs[{idx}] ({arc.get('id')}): dynastyKey={arc.get('dynastyKey')!r} 与包朝代 {dynasty_key!r} 不一致")
        for field in ("stage", "titleZh"):
            value = arc.get(field)
            if not isinstance(value, str) or not value.strip():
                errors.append(f"arcs[{idx}] ({arc.get('id')}): {field} 必须为非空字符串")
        fy, ty = arc.get("fromYear"), arc.get("toYear")
        if not isinstance(fy, int) or not isinstance(ty, int):
            errors.append(f"arcs[{idx}] ({arc.get('id')}): fromYear/toYear 必须是整数")
        elif fy > ty:
            errors.append(f"arcs[{idx}] ({arc.get('id')}): fromYear={fy} > toYear={ty}")
        elif fy < y_from - 50 or ty > y_to + 50:
            errors.append(f"arcs[{idx}] ({arc.get('id')}): 区间 {fy}..{ty} 超出朝代窗口 {y_from}..{y_to}")

    # v1 SOURCES：逐条史源；eventId 必须指向 base 或本包事件，book 非空。
    src_ids: set[str] = set()
    for idx, src in enumerate(draft.get("sources") or []):
        if not isinstance(src, dict):
            errors.append(f"sources[{idx}]: 不是对象")
            continue
        ev_id = str(src.get("eventId", "")).strip()
        if not ev_id:
            errors.append(f"sources[{idx}]: eventId 必须为非空字符串")
            continue
        if ev_id in src_ids:
            errors.append(f"sources[{idx}] ({ev_id}): eventId 重复")
        src_ids.add(ev_id)
        if known_events and ev_id not in known_events:
            errors.append(f"sources[{idx}] ({ev_id}): 悬空事件引用（base 与本包 events 都没有）")
        entries = src.get("sources")
        if not isinstance(entries, list) or not entries:
            errors.append(f"sources[{idx}] ({ev_id}): sources 必须是非空数组")
            continue
        for j, s in enumerate(entries):
            if not isinstance(s, dict):
                errors.append(f"sources[{idx}] ({ev_id}).sources[{j}]: 不是对象")
                continue
            book = s.get("book")
            if not isinstance(book, str) or not book.strip():
                errors.append(f"sources[{idx}] ({ev_id}).sources[{j}]: book 必须为非空字符串")
            if not isinstance(s.get("loc", ""), str):
                errors.append(f"sources[{idx}] ({ev_id}).sources[{j}]: loc 必须是字符串")
            if s.get("url") is not None and not isinstance(s.get("url"), str):
                errors.append(f"sources[{idx}] ({ev_id}).sources[{j}]: url 必须是字符串或 null")

    # v1 CITIES / POLITIES / JOURNEYS：三个 RESERVED→ACTIVE 的维度。此前草稿里放了也不校验，
    # 而 build_packs 也没接 —— 数据会被静默丢弃。这里先按运行期模型的最低语义卡住。
    seen_city: set[str] = set()
    for idx, city in enumerate(draft.get("cities") or []):
        if not isinstance(city, dict):
            errors.append(f"cities[{idx}]: 不是对象")
            continue
        modern = str(city.get("modern", "")).strip()
        if not modern:
            errors.append(f"cities[{idx}]: modern（主键，现代城市名）必须非空")
        elif modern in seen_city:
            errors.append(f"cities[{idx}] ({modern}): modern 重复")
        elif len(modern) > 12 or any(ch.isspace() for ch in modern):
            errors.append(f"cities[{idx}] ({modern}): modern 必须是不含空白的短城市名（≤12 字）")
        seen_city.add(modern)
        coord = city.get("coord")
        if coord is not None and (
            not isinstance(coord, list) or len(coord) != 2
            or not all(isinstance(v, (int, float)) for v in coord)
        ):
            errors.append(f"cities[{idx}] ({modern}): coord 必须是 [经度, 纬度] 两个数字")
        tag = city.get("tagZh")
        if tag is not None and (not isinstance(tag, str) or len(tag) > 24):
            errors.append(f"cities[{idx}] ({modern}): tagZh 必须是不超过 24 字的字符串")
        desc = city.get("descZh")
        if desc is not None and (not isinstance(desc, str) or not 80 <= len(desc) <= 400):
            errors.append(f"cities[{idx}] ({modern}): descZh 长度必须在 80–400 字之间")

    seen_polity: set[str] = set()
    for idx, polity in enumerate(draft.get("polities") or []):
        if not isinstance(polity, dict):
            errors.append(f"polities[{idx}]: 不是对象")
            continue
        key = str(polity.get("key", "")).strip()
        if not key:
            errors.append(f"polities[{idx}]: key（主键）必须非空")
        elif key in seen_polity:
            errors.append(f"polities[{idx}] ({key}): key 重复")
        elif dynasty_key and not key.startswith(f"own_{dynasty_key}_"):
            errors.append(f"polities[{idx}] ({key}): 包内政权 key 必须以 own_{dynasty_key}_ 开头")
        seen_polity.add(key)
        zh = polity.get("zh")
        if not isinstance(zh, str) or not zh.strip():
            errors.append(f"polities[{idx}] ({key}): zh 必须非空")
        for field in ("from", "to"):
            if not isinstance(polity.get(field), int):
                errors.append(f"polities[{idx}] ({key}): {field} 必须是整数年")
        fy, ty = polity.get("from"), polity.get("to")
        if isinstance(fy, int) and isinstance(ty, int):
            if fy > ty:
                errors.append(f"polities[{idx}] ({key}): from={fy} > to={ty}")
            elif dynasty_key and (fy > y_to + 200 or ty < y_from - 200):
                errors.append(f"polities[{idx}] ({key}): 存续 {fy}..{ty} 与朝代窗口 {y_from}..{y_to} 相差过远")
        titles = polity.get("titles")
        if not isinstance(titles, list):
            errors.append(f"polities[{idx}] ({key}): titles 必须是字符串数组（运行期 PolityProfile.titles 是 List<String>）")
        elif not (1 <= len([t for t in titles if str(t).strip()]) <= 3):
            errors.append(f"polities[{idx}] ({key}): titles 条数必须在 1–3 之间")
        for field in ("summaryEn",):
            if field in polity and not isinstance(polity.get(field), str):
                errors.append(f"polities[{idx}] ({key}): {field} 必须是字符串")
        # 运行期 PolityProfile.rulersZh 是 String（顿号分隔），写成数组会让 App 解码失败。
        rulers_zh = polity.get("rulersZh")
        rulers_en = polity.get("rulersEn")
        if rulers_zh is not None and not isinstance(rulers_zh, str):
            errors.append(f"polities[{idx}] ({key}): rulersZh 必须是顿号分隔的字符串（运行期字段是 String）")
        if rulers_en is not None and not isinstance(rulers_en, str):
            errors.append(f"polities[{idx}] ({key}): rulersEn 必须是顿号分隔的字符串")
        if isinstance(rulers_zh, str) and isinstance(rulers_en, str):
            zh_count = len([v for v in rulers_zh.split("、") if v.strip()])
            en_count = len([v for v in rulers_en.split("、") if v.strip()])
            if zh_count != en_count:
                errors.append(f"polities[{idx}] ({key}): rulersZh({zh_count}) 与 rulersEn({en_count}) 条数必须相等")
        summary = polity.get("summaryZh")
        if summary is not None and (not isinstance(summary, str) or not 80 <= len(summary) <= 500):
            errors.append(f"polities[{idx}] ({key}): summaryZh 长度必须在 80–500 字之间")

    seen_idiom: set[str] = set()
    for idx, idiom in enumerate(draft.get("idioms") or []):
        if not isinstance(idiom, dict):
            errors.append(f"idioms[{idx}]: 不是对象")
            continue
        iid = str(idiom.get("id", "")).strip()
        if not iid:
            errors.append(f"idioms[{idx}]: id（主键）必须非空")
        elif iid in seen_idiom:
            errors.append(f"idioms[{idx}] ({iid}): id 重复")
        elif dynasty_key and not iid.startswith(f"own_{dynasty_key}_idm_"):
            errors.append(f"idioms[{idx}] ({iid}): 主键必须以 own_{dynasty_key}_idm_ 开头")
        seen_idiom.add(iid)
        idiom_zh = str(idiom.get("idiomZh", "")).strip()
        han = len([c for c in idiom_zh if "\u4e00" <= c <= "\u9fff"])
        kind = idiom.get("kind")
        if not idiom_zh:
            errors.append(f"idioms[{idx}] ({iid}): idiomZh 必须非空")
        elif kind == "CHENGYU" and han != 4:
            errors.append(f"idioms[{idx}] ({iid}): CHENGYU 必须是四字格，实际 {han} 字")
        elif kind not in ("CHENGYU", "PROVERB", "ALLUSION"):
            errors.append(f"idioms[{idx}] ({iid}): kind 必须是 CHENGYU/PROVERB/ALLUSION，实际 {kind!r}")
        pinyin = str(idiom.get("pinyin", "")).strip()
        if not pinyin:
            errors.append(f"idioms[{idx}] ({iid}): 缺 pinyin")
        elif len(pinyin.split()) != han:
            errors.append(f"idioms[{idx}] ({iid}): pinyin 音节数与汉字数不一致（{len(pinyin.split())} vs {han}）")
        if dynasty_key and idiom.get("dynastyKey") != dynasty_key:
            errors.append(f"idioms[{idx}] ({iid}): dynastyKey={idiom.get('dynastyKey')!r} 与包朝代 {dynasty_key!r} 不一致")
        year = idiom.get("year")
        if not isinstance(year, int):
            errors.append(f"idioms[{idx}] ({iid}): year 必须是整数")
        elif not (y_from - 60) <= year <= (y_to + 60):
            errors.append(f"idioms[{idx}] ({iid}): year={year} 超出朝代窗口 {y_from}..{y_to}（±60）")
        for field, lo, hi in (("meaningZh", 6, 80), ("storyZh", 60, 320)):
            val = idiom.get(field)
            if not isinstance(val, str) or not lo <= len(val.strip()) <= hi:
                errors.append(f"idioms[{idx}] ({iid}): {field} 长度须在 {lo}–{hi} 字")
        for field, lo, hi in (("meaningEn", 4, 60), ("storyEn", 40, 220)):
            val = idiom.get(field)
            if not isinstance(val, str) or not val.strip():
                errors.append(f"idioms[{idx}] ({iid}): {field} 必须非空（英文界面要读）")
            elif re.search(r"[\u4e00-\u9fff]", val):
                errors.append(f"idioms[{idx}] ({iid}): {field} 含汉字（英文侧只能英文）")
            elif not lo <= len(val.split()) <= hi:
                errors.append(f"idioms[{idx}] ({iid}): {field} 词数 {len(val.split())} 不在 {lo}–{hi}")
        for field in ("personKeys", "placeModerns", "tags"):
            if not isinstance(idiom.get(field, []), list):
                errors.append(f"idioms[{idx}] ({iid}): {field} 必须是数组")
        if not str(idiom.get("sourceBook", "")).strip():
            errors.append(f"idioms[{idx}] ({iid}): sourceBook 必须非空（可核验出处）")

    seen_journey: set[str] = set()
    for idx, journey in enumerate(draft.get("journeys") or []):
        if not isinstance(journey, dict):
            errors.append(f"journeys[{idx}]: 不是对象")
            continue
        key = str(journey.get("key", "")).strip()
        if not key:
            errors.append(f"journeys[{idx}]: key（主键）必须非空")
        elif key in seen_journey:
            errors.append(f"journeys[{idx}] ({key}): key 重复")
        elif (
            dynasty_key
            and not key.startswith(f"own_{dynasty_key}_")
            and key not in base_person_keys()
        ):
            errors.append(
                f"journeys[{idx}] ({key}): 行旅 key 必须以 own_{dynasty_key}_ 开头，或是已知 base 人物 key"
            )
        seen_journey.add(key)
        stops = journey.get("stops")
        if not isinstance(stops, list) or len(stops) < 2:
            errors.append(f"journeys[{idx}] ({key}): stops 必须是至少 2 站的数组")
            continue
        years: list[int] = []
        for j, stop in enumerate(stops):
            if not isinstance(stop, dict):
                errors.append(f"journeys[{idx}] ({key}).stops[{j}]: 不是对象")
                continue
            year = stop.get("year")
            if not isinstance(year, int):
                errors.append(f"journeys[{idx}] ({key}).stops[{j}]: year 必须是整数")
            else:
                years.append(year)
            coord = stop.get("coord")
            if not isinstance(coord, list) or len(coord) != 2 or not all(isinstance(v, (int, float)) for v in coord):
                errors.append(f"journeys[{idx}] ({key}).stops[{j}]: coord 必须是 [经度, 纬度] 两个数字")
            for field in ("ancientZh", "titleZh"):
                if not isinstance(stop.get(field), str) or not str(stop.get(field)).strip():
                    errors.append(f"journeys[{idx}] ({key}).stops[{j}]: {field} 必须非空")
        if years != sorted(years):
            errors.append(f"journeys[{idx}] ({key}): stops 必须按 year 升序（播放器按顺序走）")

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
        "arcs": [],
        "sources": [],
        "cities": [],
        "polities": [],
        "journeys": [],
        "idioms": [],
    }
    quarantined: list[dict[str, Any]] = []

    for rec in draft.get("persons") or []:
        errs = validate_draft({"persons": [rec]}, y_from, y_to, dynasty_key, lore_indexes)
        if errs:
            quarantined.append({"dimension": "persons", "item": rec, "errors": errs})
        else:
            clean["persons"].append(rec)

    for dim in ("events", "relations", "themes", "resources", "world_sync", "arcs", "sources",
                "cities", "polities", "journeys"):
        for rec in draft.get(dim) or []:
            probe = {"persons": clean["persons"], dim: [rec]}
            if dim in ("relations", "themes", "sources"):
                probe["events"] = clean["events"]
            errs = validate_draft(probe, y_from, y_to, dynasty_key, lore_indexes)
            if errs:
                quarantined.append({"dimension": dim, "item": rec, "errors": errs})
            else:
                clean[dim].append(rec)
    return clean, quarantined


ARC_STAGES = ("RISE", "PEAK", "TURNING", "DECLINE")


def build_arcs_prompt(preset: dict[str, Any], dynasty_key: str, events: list[dict[str, Any]]) -> tuple[str, str]:
    """把整朝事件压成几行，请模型归纳 3–5 段兴衰脉络（stage 用 ArcStageKind 的枚举名）。"""
    lines = "\n".join(
        f"{e.get('year')} {str(e.get('zh') or '')[:48]}"
        for e in sorted(events, key=lambda e: e.get("year") or 0)
    )
    system = "你是中国历史编辑。只输出一个 JSON 对象，不要任何解释或 Markdown。"
    user = (
        f"朝代「{preset['zh']}」（dynastyKey={dynasty_key}，{preset['from']}..{preset['to']}）。\n"
        f"已有事件（年份 摘要）：\n{lines}\n\n"
        "请把整朝的兴衰归纳为 3–5 段脉络，输出 JSON：\n"
        '{"arcs":[{id, dynastyKey, stage, fromYear, toYear, titleZh, titleEn, policyZh, causeZh}]}\n'
        "硬规则：\n"
        f"1) stage 只能取 {'|'.join(ARC_STAGES)} 之一；按时间升序、区间互不重叠，首段从 {preset['from']} 附近开始，末段到 {preset['to']} 附近结束；\n"
        f"2) dynastyKey 必须等于 {dynasty_key}；id 写成 own_{dynasty_key}_arc_<stage 小写>；\n"
        "3) titleZh 6–16 字概括该阶段；policyZh 写该阶段的核心政策/制度（20–60 字）；causeZh 写转折原因（20–60 字）；\n"
        "4) 不要与其它阶段重复同一史实。只输出 JSON。"
    )
    return system, user


def generate_arcs(base_url: str, api_key: str, model: str, preset: dict[str, Any], dynasty_key: str,
                  events: list[dict[str, Any]], args: Any) -> list[dict[str, Any]]:
    """生成 arcs；网关失败或返回不合法时返回空列表，绝不拖垮主流程。"""
    if not events:
        return []
    system, user = build_arcs_prompt(preset, dynasty_key, events)
    for _ in range(2):
        usage: dict[str, Any] = {}
        try:
            raw = call_llm(base_url, api_key, model, system, user, timeout_sec=args.timeout,
                           ollama_num_ctx=args.num_ctx, force_ollama_native=args.ollama_native,
                           usage_out=usage)
        except Exception as exc:
            print(f"  ↻ arcs 请求失败（{exc}）", file=sys.stderr)
            continue
        _print_usage(usage)
        parsed = extract_json_object(raw)
        arcs = (parsed or {}).get("arcs") or []
        arcs = [a for a in arcs if isinstance(a, dict)]
        if arcs:
            return arcs
    return []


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
    # 信封形式（draft.json 整体）必须与数据本体同口径校验：fill_* 工具传的就是信封。
    envelope = {"data": {**good, "events": [{**good["events"][0], "year": 999}]}}
    env_errs = validate_draft(envelope, -202, 8, "xihan", indexes)
    assert env_errs, "信封形式必须真的跑到校验（否则 fill_* 的写回前校验是假绿）"
    assert env_errs == validate_draft({**good, "events": [{**good["events"][0], "year": 999}]}, -202, 8, "xihan", indexes)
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
    # v1 ARCS：此前完全不校验（build_packs 也没有出口），倒置/空字段必须拦。
    good_arc = {"events": [], "relations": [], "resources": [], "world_sync": [],
                "arcs": [{"id": "own_xihan_arc_ok", "dynastyKey": "xihan", "stage": "文景之治",
                          "fromYear": -180, "toYear": -141, "titleZh": "休养生息"}]}
    assert validate_draft(good_arc, -202, 8, "xihan", indexes) == [], "合法 ARCS 应放行"
    bad_arc = {"events": [], "relations": [], "resources": [], "world_sync": [],
               "arcs": [{"id": "own_xihan_arc_bad", "dynastyKey": "xihan", "stage": "",
                         "fromYear": 10, "toYear": -10, "titleZh": "倒置"}]}
    ba_joined = "\n".join(validate_draft(bad_arc, -202, 8, "xihan", indexes))
    assert "stage 必须为非空字符串" in ba_joined, f"ARCS 空字段必须拦: {ba_joined}"
    assert "fromYear=10 > toYear=-10" in ba_joined, f"ARCS 区间倒置必须拦: {ba_joined}"
    # v1 POLITIES：运行期 PolityProfile.titles 是 List<String>，草稿写成字符串会让 App 解码失败
    good_polity = {"events": [], "relations": [], "resources": [], "world_sync": [],
                   "polities": [{"key": "own_xihan_po_xiongnu", "zh": "匈奴", "en": "Xiongnu",
                                 "titles": ["单于"], "from": -209, "to": 48,
                                 "seatZh": "头曼城", "seatEn": "Touman City",
                                 "rulersZh": "冒顿单于、老上单于", "rulersEn": "Modu Chanyu、Laoshang Chanyu",
                                 "summaryZh": "匈奴" + "控弦之士三十余万，与汉朝时战时和。" * 8}]}
    assert validate_draft(good_polity, -202, 8, "xihan", indexes) == [], "合法 POLITIES 应放行"
    bad_titles = {"events": [], "relations": [], "resources": [], "world_sync": [],
                  "polities": [dict(good_polity["polities"][0], titles="单于")]}
    bad_rulers = {"events": [], "relations": [], "resources": [], "world_sync": [],
                  "polities": [dict(good_polity["polities"][0], rulersZh=["冒顿单于"])]}
    br_joined = "\n".join(validate_draft(bad_rulers, -202, 8, "xihan", indexes))
    assert "rulersZh 必须是顿号分隔的字符串" in br_joined, f"rulersZh 写成数组必须拦: {br_joined}"
    bt_joined = "\n".join(validate_draft(bad_titles, -202, 8, "xihan", indexes))
    assert "titles 必须是字符串数组" in bt_joined, f"titles 写成字符串必须拦: {bt_joined}"
    # v1 JOURNEYS：站序倒退、少于 2 站必须拦
    good_journey = {"events": [], "relations": [], "resources": [], "world_sync": [],
                    "journeys": [{"key": "own_xihan_journey_zhangqian", "dynastyKey": "xihan",
                                  "shortZh": "张骞", "titleZh": "张骞行迹", "spanZh": "前139年 — 前126年",
                                  "stops": [
                                      {"year": -139, "coord": [108.94, 34.34], "ancientZh": "长安", "titleZh": "受命出使"},
                                      {"year": -126, "coord": [108.94, 34.34], "ancientZh": "长安", "titleZh": "归汉"},
                                  ]}]}
    assert validate_draft(good_journey, -202, 8, "xihan", indexes) == [], "合法 JOURNEYS 应放行"
    bad_journey = {"events": [], "relations": [], "resources": [], "world_sync": [],
                   "journeys": [dict(good_journey["journeys"][0],
                                     stops=list(reversed(good_journey["journeys"][0]["stops"])))]}
    bj_joined = "\n".join(validate_draft(bad_journey, -202, 8, "xihan", indexes))
    assert "stops 必须按 year 升序" in bj_joined, f"站序倒退必须拦: {bj_joined}"
    # base 人物行旅：key 就是 base 人物 key（界面 journeyForPerson 按 key 相等找行迹），必须放行
    base_journey = {"events": [], "relations": [], "resources": [], "world_sync": [],
                    "journeys": [{"key": "hanwudi", "dynastyKey": "xihan",
                                  "shortZh": "汉武帝", "titleZh": "汉武帝行迹", "spanZh": "前138年 — 前119年",
                                  "stops": [
                                      {"year": -138, "coord": [108.94, 34.34], "ancientZh": "长安", "titleZh": "遣使西域"},
                                      {"year": -119, "coord": [108.94, 34.34], "ancientZh": "长安", "titleZh": "漠北大捷"},
                                  ]}]}
    bj2 = validate_draft(base_journey, -202, 8, "xihan", indexes)
    assert bj2 == [], f"base 人物 key 的行旅应放行: {bj2}"
    ghost_journey = {"events": [], "relations": [], "resources": [], "world_sync": [],
                     "journeys": [dict(base_journey["journeys"][0], key="ghost_person")]}
    gj = "\n".join(validate_draft(ghost_journey, -202, 8, "xihan", indexes))
    assert "base 人物 key" in gj, f"既非本包前缀也非 base 人物的 key 必须拦: {gj}"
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

    # 归一：同一人物（zh+span）重复声明 → 合并 key 并重写引用；同一关系只留一条
    dup = {
        "persons": [
            {"key": "own_xihan_pe_a", "zh": "甲", "span": [1, 2]},
            {"key": "own_xihan_pe_b", "zh": "甲", "span": [1, 2]},
        ],
        "events": [{"id": "own_xihan_ev_a", "persons": ["own_xihan_pe_a", "own_xihan_pe_b"]}],
        "relations": [
            {"id": "own_xihan_rel_a", "fromKey": "own_xihan_pe_a", "toKey": "hanwudi", "type": "KIN"},
            {"id": "own_xihan_rel_b", "fromKey": "own_xihan_pe_b", "toKey": "hanwudi", "type": "KIN"},
        ],
    }
    normalize_draft(dup)
    assert [p["key"] for p in dup["persons"]] == ["own_xihan_pe_a"], dup["persons"]
    assert dup["events"][0]["persons"] == ["own_xihan_pe_a"], dup["events"]
    assert [r["id"] for r in dup["relations"]] == ["own_xihan_rel_a"], dup["relations"]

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
    ap.add_argument("--parts", type=int, default=1, help="把朝代年份窗口切成 N 段分别生成再合并（大包用）")
    ap.add_argument("--num-ctx", type=int, default=16384, help="本地 Ollama 原生上下文长度（默认 16384）")
    ap.add_argument("--ollama-native", action="store_true", help="强制走 Ollama 原生 /api/chat")
    ap.add_argument("--self-test", action="store_true", help="运行离线自测")
    ap.add_argument("--repair-tries", type=int, default=int(os.environ.get("YUJI_LLM_REPAIR_TRIES", "0")),
                    help="质检有硬错时自动回喂错误并要求模型修复的轮数（默认 0=只报错不修）")
    ap.add_argument("--repair-only", action="store_true",
                    help="不重新生成：读取 data/drafts/ 已有 draft.json，只跑修复轮（需 --repair-tries>0）")
    ap.add_argument("--arcs-only", action="store_true",
                    help="不发主生成请求：只为已有草稿补兴衰脉络（arcs），逐段校验后写回")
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

    if args.arcs_only:
        base_url = os.environ.get("YUJI_LLM_BASE_URL", "").strip()
        model = os.environ.get("YUJI_LLM_MODEL", "").strip()
        api_key = os.environ.get("YUJI_LLM_API_KEY", "").strip()
        if not base_url or not model:
            print("错误：请先设置 YUJI_LLM_BASE_URL、YUJI_LLM_MODEL", file=sys.stderr)
            return 2
        lore = load_lore()
        indexes = build_lore_indexes(lore)
        wanted = set()
        if args.all:
            wanted = {p["packId"] for p in DYNASTY_PRESETS.values()}
        elif args.dynasties:
            for k in (x.strip() for x in args.dynasties.split(",")):
                if k in DYNASTY_PRESETS:
                    wanted.add(DYNASTY_PRESETS[k]["packId"])
                else:
                    wanted.add(k)
        else:
            ap.error("--arcs-only 需要 --dynasties 或 --all")
        filled = 0
        for d in sorted(DRAFTS_ROOT.iterdir()):
            f = d / "draft.json"
            if not f.exists() or (wanted and d.name not in wanted):
                continue
            env = json.loads(f.read_text(encoding="utf-8"))
            preset = next((p for p in DYNASTY_PRESETS.values() if p["packId"] == d.name), None)
            if preset is None:
                preset = {"zh": env.get("title", d.name), "from": env.get("from", 0), "to": env.get("to", 0)}
            key = env.get("dynastyKey", "")
            data = env.get("data") or {}
            before = validate_draft(data, env.get("from", 0), env.get("to", 0), key, indexes)
            arcs = generate_arcs(base_url, api_key, model, preset, key, data.get("events") or [], args)
            if not arcs:
                print(f"{d.name}: 未取得 arcs，跳过")
                continue
            trial = dict(data); trial["arcs"] = arcs
            after = validate_draft(trial, env.get("from", 0), env.get("to", 0), key, indexes)
            if len(after) > len(before):
                print(f"{d.name}: arcs 未通过校验（{len(after)} > {len(before)}），丢弃")
                for e in after[len(before):][:3]:
                    print("  -", e)
                continue
            env["data"] = trial
            env["validationWarnings"] = after
            f.write_text(json.dumps(env, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
            filled += 1
            print(f"{d.name}: arcs {len(arcs)} 段 → {', '.join(str(a.get('stage')) for a in arcs)}")
        print(f"arcs 补全完成：{filled} 个草稿")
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

    unknown: list[str] = []
    for key in targets:
        preset = DYNASTY_PRESETS.get(key)
        if not preset:
            print(f"跳过未知朝代键：{key}（可选：{', '.join(DYNASTY_PRESETS)}）", file=sys.stderr)
            unknown.append(key)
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
                try:
                    r_raw = call_llm(
                        base_url, api_key, model, r_system, r_user,
                        timeout_sec=args.timeout,
                        ollama_num_ctx=args.num_ctx,
                        force_ollama_native=args.ollama_native,
                        usage_out=r_usage,
                    )
                except Exception as exc:
                    print(f"    ↻ 修复轮请求失败（{exc}），保留上一版", file=sys.stderr)
                    continue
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

        parts = max(1, args.parts)
        print(f"→ 正在生成 {pack_id}（{preset['zh']}，{parts} 段，超时 {args.timeout}s）…")
        generated: list[dict[str, Any]] = []
        failed = False
        for i in range(parts):
            lo = preset["from"] + (preset["to"] - preset["from"]) * i // parts
            hi = preset["to"] if i == parts - 1 else preset["from"] + (preset["to"] - preset["from"]) * (i + 1) // parts - 1
            p_system, p_user = (system, user) if parts == 1 else build_prompt(key, preset, ctx, part=(lo, hi), index=i, parts=parts)
            part_parsed = None
            for attempt in range(3):
                usage: dict[str, Any] = {}
                try:
                    raw = call_llm(
                        base_url, api_key, model, p_system, p_user,
                        timeout_sec=args.timeout,
                        ollama_num_ctx=args.num_ctx,
                        force_ollama_native=args.ollama_native,
                        usage_out=usage,
                    )
                except Exception as exc:  # 网关断连/超时不应让整轮作废，逐段重试
                    _print_usage(usage)
                    print(f"  ↻ 第 {i + 1}/{parts} 段请求失败（{exc}），重试 {attempt + 1}/2", file=sys.stderr)
                    continue
                _print_usage(usage)
                part_parsed = extract_json_object(raw)
                if part_parsed is not None:
                    break
                print(f"  ↻ 第 {i + 1}/{parts} 段解析失败（推理耗尽预算？），重试 {attempt + 1}/2", file=sys.stderr)
            if part_parsed is None:
                print(f"  ⚠ 第 {i + 1}/{parts} 段最终失败，跳过该段继续", file=sys.stderr)
                continue
            generated.append(part_parsed)
        parsed = merge_parts(generated) if generated else None
        if parsed is None:
            raw_dump = DRAFTS_ROOT / pack_id / "raw_failed.txt"
            raw_dump.parent.mkdir(parents=True, exist_ok=True)
            raw_dump.write_text(raw, encoding="utf-8")
            print(f"  ✗ {pack_id} 返回内容无法解析为 JSON，原始输出已存 {raw_dump}", file=sys.stderr)
            continue
        parsed = normalize_draft(parsed)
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
    # 未知朝代键不再静默成功：显式非零退出，避免「跑完了但什么都没生成」。
    return 2 if unknown else 0


if __name__ == "__main__":
    raise SystemExit(main())
