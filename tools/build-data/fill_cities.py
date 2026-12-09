#!/usr/bin/env python3
"""给朝代草稿补 CITIES 维度（城池档案，主键 `modern`）。

为什么需要它：`CITY_LORE` 只有 base 的 87 座城，而草稿事件落在的很多城池（临淄、眉州、
儋州、赤壁、钓鱼城…）在界面上点开是空的。包能带 CITIES，但 16 份草稿一份都没有。

**实体是数据推导的，模型只写文字**：候选城池来自 base `PLACE_GAZETTEER`（古代名/别名 →
现代城市 + 坐标），只挑「本包事件真的落在这里、且 base 没有档案」的那些；模型返回的
`modern` 必须逐字等于候选里的那个，否则整条丢弃。这样编不出新城市，也编不出新坐标。

硬规则（`city_problems()` 与自测同口径）：

- `modern` 等于候选城池，且不在 base `CITY_LORE` 里（重复的就别再塞一份）；
- `coord` 必须是候选坐标（容差 0.05°），不允许模型自己给坐标；
- `tagZh` ≤ 24 字、`tagEn` ≤ 60 字符且不含汉字；
- `descZh` 120–320 字、`descEn` 35–110 词且不含汉字；
- 描述里必须出现该城名（防止写成别处的简介）。

用法：
    python3 tools/build-data/fill_cities.py --all --dry-run
    python3 tools/build-data/fill_cities.py --draft data/drafts/tang-detail/draft.json --apply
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
    build_lore_indexes,
    call_llm,
    load_lore,
)

SYSTEM = (
    "You are a historical geographer writing short city profiles for a Chinese historical atlas. "
    "Output JSON only."
)
CJK = re.compile(r"[\u3400-\u4dbf\u4e00-\u9fff\uf900-\ufaff]")
MIN_DESC, MAX_DESC = 120, 320
MIN_DESC_EN_WORDS, MAX_DESC_EN_WORDS = 35, 110
MAX_TAG, MAX_TAG_EN = 24, 60
COORD_TOLERANCE = 0.05
MIN_EVENTS = 2
# 地名解析兜底：事件 site 常是「潼关」「博浪沙」这类 base 与 gazetteer 都没有的写法，
# 但坐标是准的。此时用「坐标最近的 gazetteer 条目」反推现代地名，距离上限按纬度粗略折算
# （经度 1°≈111km·cos φ）。0.35° ≈ 30–39km，足够覆盖「城与其关隘/战场」的距离，又不会把
# 两个相邻城市并成一个。
NEAR_DEG = 0.35

# 省级前缀：gazetteer 的 modern 常写成「陕西西安」「内蒙古呼和浩特·武川」。
PROVINCE_TOKENS = (
    "维吾尔自治区", "回族自治区", "壮族自治区", "特别行政区", "自治区", "自治州", "省",
)
DIRECT_CITY = "市"
PROVINCES = (
    "北京", "天津", "上海", "重庆", "河北", "山西", "辽宁", "吉林", "黑龙江", "江苏", "浙江",
    "安徽", "福建", "江西", "山东", "河南", "湖北", "湖南", "广东", "海南", "四川", "贵州",
    "云南", "陕西", "甘肃", "青海", "台湾", "内蒙古", "广西", "西藏", "宁夏", "新疆",
)


def normalize_modern(raw: str) -> str:
    """把 gazetteer 的现代地名压成「城名」：

    「陕西西安」「江苏扬州·邗江」「江苏苏州·姑苏」→ 西安 / 扬州 / 苏州。
    先按间隔号取主城（后半是区县，写进档案会让模型以为候选是县城），再压省/直辖市前缀。
    """
    text = (raw or "").strip()
    if not text:
        return ""
    text = text.split("·")[0].strip()
    for token in PROVINCE_TOKENS:
        text = text.replace(token, "")
    for prov in PROVINCES:
        if text.startswith(prov) and len(text) > len(prov):
            text = text[len(prov):]
            break
    return text.strip()


SUFFIX = re.compile(r"(府|郡|州|城|县|关|镇|宫|殿|寺|山|水|渡|桥|台|陵|堡|寨|驿|道|路|京)$")


def site_variants(site: str) -> set[str]:
    """把一个事件地点拆成可能的规范名：「沙州（敦煌）」→ 沙州 / 敦煌 / 沙 / …"""
    text = str(site or "").strip()
    out = {text} if text else set()
    for part in re.split(r"[·（）()]", text):
        part = part.strip()
        if part:
            out.add(part)
    for item in list(out):
        stripped = SUFFIX.sub("", item)
        if stripped:
            out.add(stripped)
    return {item for item in out if item}


def city_lore_index(lore: dict) -> tuple[dict[str, dict], dict[str, dict]]:
    """返回 (base 城池档案 by modern, gazetteer 索引：名称/别名 -> 条目)。"""
    base = {str(c.get("modern", "")).strip(): c for c in lore.get("CITY_LORE") or []}
    index: dict[str, dict] = {}
    for place in lore.get("PLACE_GAZETTEER") or []:
        modern = normalize_modern(str(place.get("modern") or ""))
        if not modern:
            continue
        entry = {"modern": modern, "coord": place.get("coord"), "names": []}
        for name in [place.get("name")] + list(place.get("aliases") or []):
            name = str(name or "").strip()
            if not name:
                continue
            entry["names"].append(name)
            index.setdefault(name, entry)
    return base, index


def nearest_entry(coord, gazetteer: dict[str, dict], max_deg: float = NEAR_DEG) -> dict | None:
    """坐标最近的 gazetteer 条目（经度按纬度折算），超过上限返回 None。"""
    if not (isinstance(coord, list) and len(coord) == 2 and all(isinstance(v, (int, float)) for v in coord)):
        return None
    import math
    lon, lat = float(coord[0]), float(coord[1])
    best: dict | None = None
    best_d = max_deg
    seen: set[int] = set()
    for entry in gazetteer.values():
        if id(entry) in seen:
            continue
        seen.add(id(entry))
        c = entry.get("coord")
        if not (isinstance(c, list) and len(c) == 2 and all(isinstance(v, (int, float)) for v in c)):
            continue
        dx = (float(c[0]) - lon) * math.cos(math.radians(lat))
        dy = float(c[1]) - lat
        d = math.hypot(dx, dy)
        if d < best_d:
            best_d, best = d, entry
    return best


def pick_candidates(
    events: list[dict],
    gazetteer: dict[str, dict],
    base_moderns: set[str],
) -> list[dict]:
    """把事件按「地点 → 现代地名」归堆，返回 base 没有档案、且至少 MIN_EVENTS 条事件的候选。

    地点名常是古称或带注记（「沙州（敦煌）」「神都洛阳」），先拆别名再做后缀归一，
    能命中 gazetteer 就算解析成功；解析不出来的跳过（那些通常已被 base CITY_LORE 覆盖）。
    """
    groups: dict[str, dict] = {}
    for ev in events:
        site = str(ev.get("site") or "").strip()
        if not site:
            continue
        entry = None
        hit = ""
        for variant in site_variants(site):
            entry = gazetteer.get(variant)
            if entry:
                hit = variant
                break
        if not entry:
            # 兜底：名字对不上但坐标是准的（「潼关」「博浪沙」「临安府」），按最近条目归并。
            entry = nearest_entry(ev.get("coord"), gazetteer)
            hit = ""
        if not entry:
            continue
        modern = normalize_modern(entry["modern"])
        if any(modern == m or modern.endswith(m) or m.endswith(modern) for m in base_moderns):
            continue
        coord = entry.get("coord")
        if not (isinstance(coord, list) and len(coord) == 2 and all(isinstance(v, (int, float)) for v in coord)):
            continue
        group = groups.setdefault(modern, {"modern": modern, "coord": coord, "names": set(), "sites": set(), "events": []})
        group["names"].update(entry.get("names") or [])
        group["sites"].add(hit or site)
        group["events"].append(ev)
    picked = [g for g in groups.values() if len(g["events"]) >= MIN_EVENTS]
    picked.sort(key=lambda g: (-len(g["events"]), g["modern"]))
    return picked


def city_problems(city: dict, candidate: dict) -> list[str]:
    problems: list[str] = []
    modern = str(city.get("modern") or "").strip()
    if modern != candidate["modern"]:
        # 候选常是「扬州邗江」「西安蓝田」这类带区县的地名：允许模型写主城名（扬州/西安），
        # 但必须是候选名的前缀且至少 2 字，避免写成完全另一个地方。
        if not (len(modern) >= 2 and candidate["modern"].startswith(modern)):
            problems.append(f"modern={modern!r} 必须是候选 {candidate['modern']!r} 或它的主城名（前缀）")
    coord = city.get("coord")
    if not (isinstance(coord, list) and len(coord) == 2 and all(isinstance(v, (int, float)) for v in coord)):
        problems.append("coord 必须是 [经度, 纬度] 两个数字")
    else:
        ref = candidate["coord"]
        if abs(float(coord[0]) - float(ref[0])) > COORD_TOLERANCE or abs(float(coord[1]) - float(ref[1])) > COORD_TOLERANCE:
            problems.append(f"coord {coord} 与候选坐标 {ref} 偏差过大（模型不许自己给坐标）")
    tag = str(city.get("tagZh") or "").strip()
    if not tag:
        problems.append("tagZh 不能为空")
    elif len(tag) > MAX_TAG:
        problems.append(f"tagZh 长度 {len(tag)} 超过 {MAX_TAG}")
    tag_en = str(city.get("tagEn") or "").strip()
    if not tag_en:
        problems.append("tagEn 不能为空")
    elif len(tag_en) > MAX_TAG_EN:
        problems.append(f"tagEn 长度 {len(tag_en)} 超过 {MAX_TAG_EN}")
    elif CJK.search(tag_en):
        problems.append("tagEn 含汉字")
    desc = str(city.get("descZh") or "").strip()
    if not (MIN_DESC <= len(desc) <= MAX_DESC):
        problems.append(f"descZh 长度 {len(desc)} 超出 {MIN_DESC}–{MAX_DESC}")
    elif candidate["modern"] not in desc and not any(n in desc for n in candidate.get("names") or []):
        problems.append("descZh 里没有出现该城名，疑似写成别处")
    desc_en = str(city.get("descEn") or "").strip()
    words = len(desc_en.split())
    if not (MIN_DESC_EN_WORDS <= words <= MAX_DESC_EN_WORDS):
        problems.append(f"descEn 词数 {words} 超出 {MIN_DESC_EN_WORDS}–{MAX_DESC_EN_WORDS}")
    elif CJK.search(desc_en):
        problems.append("descEn 含汉字")
    return problems


def build_prompt(preset: dict, candidate: dict, taken: set[str]) -> str:
    lines = "\n".join(
        f"- {ev.get('year')} {str(ev.get('zh') or '')[:40]}（{ev.get('site')}）"
        for ev in sorted(candidate["events"], key=lambda e: e.get("year") or 0)[:10]
    )
    names = "、".join(sorted(candidate.get("names") or [])[:6]) or candidate["modern"]
    sites = "、".join(sorted(candidate.get("sites") or [])[:6])
    return (
        f"朝代「{preset['zh']}」（{preset['from']}..{preset['to']}）。\n"
        f"候选城池：现代名「{candidate['modern']}」，古代名/别名：{names}，事件里写作：{sites}，坐标 {candidate['coord']}。\n"
        f"该城在本朝事件里出现过 {len(candidate['events'])} 次：\n{lines}\n"
        "（若事件里写作的地名与古城名不同，可能是同一城的关隘/战场/别称，写沿革时一并交代。）\n\n"
        "请写一份城池档案，输出 JSON 对象：\n"
        '{"modern","coord":[经度,纬度],"tagZh","tagEn","descZh","descEn"}\n'
        "硬规则：\n"
        "1) modern 用这座城的主城名：候选名带区县时（如「扬州邗江」「西安蓝田」）写「扬州」「西安」；"
        "coord 必须逐字等于上面的坐标（不许自己给坐标）；\n"
        f"2) tagZh ≤ {MAX_TAG} 字（如「关中四塞 · 汉唐帝都」这种形胜/地位短语）；tagEn 同义英文，不含汉字；\n"
        f"3) descZh {MIN_DESC}–{MAX_DESC} 字：地理形胜 + 本朝在城中的关键史事 + 一句沿革，必须出现城名；\n"
        f"4) descEn {MIN_DESC_EN_WORDS}–{MAX_DESC_EN_WORDS} 词，是 descZh 的自然英文对译，不含汉字；\n"
        "5) 如果这个地点根本不是城池（山口、湖泊、战场、关隘），返回 {}（空对象）；\n"
        "6) 只输出 JSON，不要 Markdown 代码块。"
        + (f"\n已收录城池（不要重复）：{'、'.join(sorted(taken))}" if taken else "")
    )


def extract_json_object(raw: str) -> dict | None:
    start, end = raw.find("{"), raw.rfind("}")
    if start < 0 or end <= start:
        return None
    try:
        value = json.loads(raw[start:end + 1])
    except json.JSONDecodeError:
        return None
    return value if isinstance(value, dict) else None


def llm_city(mat: dict, candidate: dict, retries: int) -> dict | None:
    base_url = os.environ.get("YUJI_LLM_BASE_URL", "").strip()
    api_key = os.environ.get("YUJI_LLM_API_KEY", "").strip()
    model = os.environ.get("YUJI_LLM_MODEL", "").strip()
    if not base_url or not model:
        raise SystemExit("缺少 YUJI_LLM_BASE_URL / YUJI_LLM_MODEL（API key 视网关而定）")
    prompt = build_prompt(mat, candidate, mat["taken"])
    for attempt in range(1, retries + 1):
        try:
            raw = call_llm(base_url, api_key, model, SYSTEM, prompt)
        except Exception as exc:  # 网关断连/超时
            print(f"  请求失败（{attempt}/{retries}）：{exc}", file=sys.stderr)
            continue
        row = extract_json_object(raw or "")
        if row is None:
            print(f"  没有拿到可用 JSON（{attempt}/{retries}）", file=sys.stderr)
            continue
        if not row:
            # 空对象 = 模型判定「这不是城池」（山口/湖泊/战场/关隘）。这是合法答案，不该重试。
            return None
        city = {
            "modern": str(row.get("modern") or "").strip(),
            "coord": row.get("coord"),
            "tagZh": str(row.get("tagZh") or "").strip(),
            "tagEn": str(row.get("tagEn") or "").strip(),
            "descZh": str(row.get("descZh") or "").strip(),
            "descEn": str(row.get("descEn") or "").strip(),
        }
        problems = city_problems(city, candidate)
        if problems:
            print(f"  ✗ {candidate['modern']}: {'; '.join(problems)}", file=sys.stderr)
            continue
        return city
    return None


def self_test() -> int:
    failures: list[str] = []

    def check(name: str, cond: bool) -> None:
        if not cond:
            failures.append(name)

    check("normalize 省前缀", normalize_modern("陕西西安") == "西安")
    check("normalize 组合地名取主城", normalize_modern("内蒙古呼和浩特·武川") == "呼和浩特")
    check("site 拆别名", "敦煌" in site_variants("沙州（敦煌）"))
    check("site 去后缀", "临淄" in site_variants("临淄郡"))
    check("normalize 空值", normalize_modern("") == "")

    gazetteer = {
        "临淄": {"modern": "临淄", "coord": [118.3, 36.86], "names": ["临淄", "齐都"]},
        "泰山": {"modern": "泰山", "coord": [117.1, 36.25], "names": ["泰山"]},
    }
    events = [
        {"year": -350, "site": "临淄", "zh": "齐国改革"},
        {"year": -340, "site": "临淄", "zh": "稷下学宫"},
        {"year": -330, "site": "泰山", "zh": "封禅"},
    ]
    picked = pick_candidates(events, gazetteer, {"北京"})
    check("候选按事件数筛", [c["modern"] for c in picked] == ["临淄"])

    good = {
        "modern": "临淄", "coord": [118.3, 36.86], "tagZh": "齐都故城 · 稷下学风",
        "tagEn": "Capital of Qi", "descZh": "临淄" + "地处淄水之畔，齐国都城。" * 12,
        "descEn": "Linzi stood by the Zi River and served as the capital of the state of Qi for centuries, "
                  "where the Jixia Academy gathered scholars from every warring state and turned the city "
                  "into the intellectual center of eastern China during the fourth century BCE.",
    }
    check("合法城池通过", city_problems(good, picked[0]) == [])

    bad_modern = dict(good, modern="淄博")
    check("modern 必须等于候选", bool(city_problems(bad_modern, picked[0])))
    bad_coord = dict(good, coord=[120.0, 30.0])
    check("坐标不许模型自造", bool(city_problems(bad_coord, picked[0])))
    bad_desc = dict(good, descZh="很短")
    check("descZh 过短要拦", bool(city_problems(bad_desc, picked[0])))
    bad_en = dict(good, descEn="Linzi is a city.")
    check("descEn 词数不足要拦", bool(city_problems(bad_en, picked[0])))
    bad_cjk = dict(good, descEn=good["descEn"] + " 临淄")
    check("descEn 混汉字要拦", bool(city_problems(bad_cjk, picked[0])))

    if failures:
        for name in failures:
            print(f"FAIL {name}", file=sys.stderr)
        return 1
    print("fill_cities self-test PASS（候选推导 / 坐标不许自造 / 长度与语言）")
    return 0


def fill_draft(path: Path, *, apply: bool, retries: int, max_cities: int) -> int:
    draft = json.loads(path.read_text(encoding="utf-8"))
    data = draft.get("data") or {}
    lore = load_lore()
    base, gazetteer = city_lore_index(lore)
    base_moderns = set(base.keys())
    candidates = pick_candidates(data.get("events") or [], gazetteer, base_moderns)
    existing = {str(c.get("modern", "")).strip(): c for c in data.get("cities") or [] if isinstance(c, dict)}
    todo = [c for c in candidates if c["modern"] not in existing][:max_cities]
    print(f"{path.parent.name}: 候选城池 {len(candidates)}，已有 {len(existing)}，待写 {len(todo)}")
    if not todo:
        return 0
    mat = {"zh": str(draft.get("title") or draft.get("dynastyKey") or ""), "from": draft.get("from"), "to": draft.get("to"),
           "taken": set(existing) | base_moderns}
    preset = {"zh": draft.get("title") or draft.get("dynastyKey") or "", "from": draft.get("from"), "to": draft.get("to")}
    written: list[dict] = []
    for candidate in todo:
        city = llm_city(preset and mat, candidate, retries)
        if city:
            written.append(city)
            print(f"  ✓ {city['modern']}（{len(candidate['events'])} 条事件）")
    if not apply or not written:
        return 0
    merged = list(existing.values()) + written
    data["cities"] = merged
    draft["data"] = data
    path.write_text(json.dumps(draft, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    print(f"  已写回 {len(written)} 座城池 → {path}")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description="给朝代草稿补 CITIES 维度")
    parser.add_argument("--draft", type=Path, action="append", default=None, help="草稿路径（可多次）")
    parser.add_argument("--all", action="store_true", help="处理 data/drafts 下所有草稿")
    parser.add_argument("--apply", action="store_true", help="写回草稿（默认只打印）")
    parser.add_argument("--dry-run", action="store_true", help="只报告候选，不调用模型")
    parser.add_argument("--retries", type=int, default=3)
    parser.add_argument("--max-cities", type=int, default=6, help="每份草稿最多补多少座城")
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
        base, gazetteer = city_lore_index(lore)
        for path in drafts:
            draft = json.loads(path.read_text(encoding="utf-8"))
            data = draft.get("data") or {}
            got = pick_candidates(data.get("events") or [], gazetteer, set(base))
            print(f"{path.parent.name}: {len(got)} 个候选 → {[c['modern'] for c in got[:8]]}")
        return 0
    rc = 0
    for path in drafts:
        rc |= fill_draft(path, apply=args.apply, retries=args.retries, max_cities=args.max_cities)
    return rc


if __name__ == "__main__":
    raise SystemExit(main())
