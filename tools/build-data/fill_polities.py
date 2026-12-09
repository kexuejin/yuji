#!/usr/bin/env python3
"""给朝代草稿补 POLITIES 维度（政权档案，主键 `key`）。

为什么需要它：base `POLITY_PROFILES` 有 112 个政权，但外族与草原/西域/东北政权缺口明显
—— 匈奴、突厥、回鹘、高句丽、渤海、契丹早期、瓦剌、鞑靼、钦察/察合台/伊利汗国、准噶尔
在界面上点开是空的，而它们恰恰是这些朝代最有对照价值的「他者」。

**候选是手工表（朝代 → 缺的政权名），模型只写档案字段**。为什么不像 CITIES/JOURNEYS 那样
全自动：从现有数据推不出「哪些政权缺失」—— 缺的那个东西本来就不在数据里。所以候选表按
朝代列已知缺口，脚本再用 base 档案去重（base 已有的政权绝不重复生成），模型负责补
称号/起止/都城/君主/关键词/双语概述。

硬规则（`polity_problems()` 与自测同口径）：

- `key` 必须是 `own_<dynastyKey>_po_<slug>`（运行期主键），且不与 base 政权 key 冲突；
- `zh` 等于候选名，`en` 非空且不含汉字；
- `from`/`to` 整数且 from ≤ to，必须与朝代窗口有交集（允差 `WINDOW_SLACK=200` 年）；
- `seatZh`/`seatEn` 非空；`rulersZh`/`rulersEn` 是「顿号分隔的字符串」（运行期
  `PolityProfile.rulersZh` 就是 String，写成数组会让 App 解码失败），两语条目数相等且 1–4 条；
  `keywords` 是 3–6 条中文数组；
- `summaryZh` 120–400 字（必须出现政权名）、`summaryEn` 60–180 词且不含汉字。

用法：
    python3 tools/build-data/fill_polities.py --all --dry-run
    python3 tools/build-data/fill_polities.py --draft data/drafts/tang-detail/draft.json --apply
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
    "You are a historian writing concise profiles of states and peoples for a Chinese historical atlas. "
    "Output JSON only."
)
CJK = re.compile(r"[\u3400-\u4dbf\u4e00-\u9fff\uf900-\ufaff\u3000-\u303f\uff00-\uffef]")
MIN_SUMMARY, MAX_SUMMARY = 120, 400
MIN_SUMMARY_EN, MAX_SUMMARY_EN = 60, 180
MIN_KEYWORD_WORDS, MAX_KEYWORD_WORDS = 3, 6
MIN_RULERS, MAX_RULERS = 1, 4
WINDOW_SLACK = 200

# 朝代 → 已知缺口（base 没有的代表性政权/部族）。只放真正有对照价值的。
CANDIDATE_TABLE: dict[str, list[dict]] = {
    "zhanguo": [
        {"zh": "匈奴", "en": "Xiongnu", "slug": "xiongnu", "seat": "头曼城", "seatEn": "Touman City"},
        {"zh": "东胡", "en": "Donghu", "slug": "donghu", "seat": "西拉木伦河流域", "seatEn": "Xar Moron basin"},
        {"zh": "林胡", "en": "Linhu", "slug": "linhu", "seat": "晋北", "seatEn": "Northern Shanxi"},
        {"zh": "楼烦", "en": "Loufan", "slug": "loufan", "seat": "晋西北", "seatEn": "northwestern Shanxi"},
        {"zh": "义渠", "en": "Yiqu", "slug": "yiqu", "seat": "陇东", "seatEn": "eastern Gansu"},
    ],
    "qin": [
        {"zh": "匈奴", "en": "Xiongnu", "slug": "xiongnu", "seat": "头曼城", "seatEn": "Touman City"},
        {"zh": "百越", "en": "Baiyue", "slug": "baiyue", "seat": "岭南", "seatEn": "Lingnan"},
    ],
    "xihan": [
        {"zh": "匈奴", "en": "Xiongnu", "slug": "xiongnu", "seat": "头曼城", "seatEn": "Touman City"},
        {"zh": "大月氏", "en": "Dayuezhi", "slug": "dayuezhi", "seat": "阿姆河北岸", "seatEn": "north bank of the Amu Darya"},
        {"zh": "乌孙", "en": "Wusun", "slug": "wusun", "seat": "伊犁河谷", "seatEn": "Ili valley"},
        {"zh": "羌", "en": "Qiang", "slug": "qiang", "seat": "河湟谷地", "seatEn": "Huangzhong valley"},
        {"zh": "南越国", "en": "Nanyue", "slug": "nanyue", "seat": "番禺", "seatEn": "Panyu"},
        {"zh": "卫氏朝鲜", "en": "Wiman Joseon", "slug": "wiman_joseon", "seat": "王险城", "seatEn": "Wanggeom"},
    ],
    "donghan": [
        {"zh": "北匈奴", "en": "Northern Xiongnu", "slug": "northern_xiongnu", "seat": "漠北", "seatEn": "Mongolian steppe"},
        {"zh": "鲜卑", "en": "Xianbei", "slug": "xianbei", "seat": "弹汗山", "seatEn": "Tanhan Mountains"},
        {"zh": "乌桓", "en": "Wuhuan", "slug": "wuhuan", "seat": "辽西", "seatEn": "western Liaoning"},
        {"zh": "南匈奴", "en": "Southern Xiongnu", "slug": "southern_xiongnu", "seat": "美稷", "seatEn": "Meiji"},
        {"zh": "西羌", "en": "Western Qiang", "slug": "western_qiang", "seat": "河湟", "seatEn": "Huangzhong"},
        {"zh": "哀牢", "en": "Ailao", "slug": "ailao", "seat": "永昌", "seatEn": "Yongchang"},
    ],
    "sanguo": [
        {"zh": "乌桓", "en": "Wuhuan", "slug": "wuhuan", "seat": "柳城", "seatEn": "Liucheng"},
        {"zh": "山越", "en": "Shanyue", "slug": "shanyue", "seat": "丹阳山地", "seatEn": "Danyang highlands"},
        {"zh": "高句丽", "en": "Goguryeo", "slug": "goguryeo", "seat": "丸都", "seatEn": "Hwando"},
    ],
    "xijin": [
        {"zh": "羯", "en": "Jie", "slug": "jie", "seat": "上党武乡", "seatEn": "Wuxiang, Shangdang"},
        {"zh": "氐", "en": "Di", "slug": "di", "seat": "略阳", "seatEn": "Lueyang"},
        {"zh": "高句丽", "en": "Goguryeo", "slug": "goguryeo", "seat": "丸都", "seatEn": "Hwando"},
    ],
    "dongjin": [
        {"zh": "高句丽", "en": "Goguryeo", "slug": "goguryeo", "seat": "丸都", "seatEn": "Hwando"},
        {"zh": "丁零", "en": "Dingling", "slug": "dingling", "seat": "漠北贝加尔湖以南", "seatEn": "south of Lake Baikal"},
    ],
    "nanbei": [
        {"zh": "柔然", "en": "Rouran", "slug": "rouran", "seat": "漠北可汗庭", "seatEn": "Mongolian steppe"},
        {"zh": "高车", "en": "Gaoche", "slug": "gaoche", "seat": "漠北", "seatEn": "Mongolian steppe"},
        {"zh": "高句丽", "en": "Goguryeo", "slug": "goguryeo", "seat": "平壤", "seatEn": "Pyongyang"},
    ],
    "sui": [
        {"zh": "突厥汗国", "en": "Turkic Khaganate", "slug": "turkic_khaganate", "seat": "于都斤山", "seatEn": "Otukan"},
        {"zh": "高句丽", "en": "Goguryeo", "slug": "goguryeo", "seat": "平壤", "seatEn": "Pyongyang"},
        {"zh": "契丹", "en": "Khitan", "slug": "khitan", "seat": "西拉木伦河", "seatEn": "Xar Moron"},
    ],
    "tang": [
        {"zh": "东突厥", "en": "Eastern Turks", "slug": "eastern_turks", "seat": "于都斤山", "seatEn": "Otukan"},
        {"zh": "西突厥", "en": "Western Turks", "slug": "western_turks", "seat": "千泉", "seatEn": "Mingbulak"},
        {"zh": "回鹘", "en": "Uyghur Khaganate", "slug": "uyghur", "seat": "斡耳朵八里", "seatEn": "Ordu-Baliq"},
        {"zh": "渤海国", "en": "Balhae", "slug": "balhae", "seat": "上京龙泉府", "seatEn": "Shangjing Longquan"},
        {"zh": "薛延陀", "en": "Xueyantuo", "slug": "xueyantuo", "seat": "郁督军山", "seatEn": "Otuken"},
        {"zh": "吐谷浑", "en": "Tuyuhun", "slug": "tuyuhun", "seat": "伏俟城", "seatEn": "Fuqi"},
        {"zh": "葛逻禄", "en": "Karluks", "slug": "karluks", "seat": "碎叶川", "seatEn": "Suyab valley"},
        {"zh": "黠戛斯", "en": "Kyrgyz", "slug": "kyrgyz", "seat": "叶尼塞河上游", "seatEn": "upper Yenisei"},
        {"zh": "南诏", "en": "Nanzhao", "slug": "nanzhao", "seat": "太和城", "seatEn": "Taihe"},
        {"zh": "吐蕃", "en": "Tubo", "slug": "tubo", "seat": "逻些", "seatEn": "Lhasa"},
    ],
    "wudai": [
        {"zh": "契丹", "en": "Khitan", "slug": "khitan", "seat": "上京临潢府", "seatEn": "Shangjing Linhuang"},
        {"zh": "党项", "en": "Tangut", "slug": "tangut", "seat": "夏州", "seatEn": "Xiazhou"},
        {"zh": "甘州回鹘", "en": "Ganzhou Uyghurs", "slug": "ganzhou_uyghur", "seat": "甘州", "seatEn": "Ganzhou"},
        {"zh": "于阗", "en": "Khotan", "slug": "khotan", "seat": "于阗", "seatEn": "Khotan"},
        {"zh": "高昌回鹘", "en": "Qocho Uyghurs", "slug": "qocho_uyghur", "seat": "高昌", "seatEn": "Qocho"},
        {"zh": "大理", "en": "Dali", "slug": "dali", "seat": "羊苴咩城", "seatEn": "Yangjumie"},
    ],
    "beisong": [
        {"zh": "唃厮啰", "en": "Gusiluo", "slug": "gusiluo", "seat": "青唐城", "seatEn": "Qingtang"},
        {"zh": "交趾", "en": "Dai Viet", "slug": "daiviet", "seat": "升龙", "seatEn": "Thang Long"},
        {"zh": "高丽", "en": "Goryeo", "slug": "goryeo", "seat": "开京", "seatEn": "Kaesong"},
        {"zh": "西夏", "en": "Western Xia", "slug": "western_xia", "seat": "兴庆府", "seatEn": "Xingqing"},
        {"zh": "大理", "en": "Dali", "slug": "dali", "seat": "羊苴咩城", "seatEn": "Yangjumie"},
        {"zh": "西州回鹘", "en": "Qocho Uyghurs", "slug": "qocho_uyghur", "seat": "高昌", "seatEn": "Qocho"},
    ],
    "nansong": [
        {"zh": "蒙古", "en": "Mongols", "slug": "mongols", "seat": "三河源头", "seatEn": "Onon-Kherlen source"},
        {"zh": "金", "en": "Jin", "slug": "jin", "seat": "会宁府", "seatEn": "Huining"},
        {"zh": "西夏", "en": "Western Xia", "slug": "western_xia", "seat": "兴庆府", "seatEn": "Xingqing"},
        {"zh": "大理", "en": "Dali", "slug": "dali", "seat": "羊苴咩城", "seatEn": "Yangjumie"},
        {"zh": "高丽", "en": "Goryeo", "slug": "goryeo", "seat": "开京", "seatEn": "Kaesong"},
        {"zh": "吐蕃诸部", "en": "Tibetan chiefdoms", "slug": "tibetan_chiefdoms", "seat": "逻些", "seatEn": "Lhasa"},
    ],
    "yuan": [
        {"zh": "钦察汗国", "en": "Golden Horde", "slug": "golden_horde", "seat": "萨莱", "seatEn": "Sarai"},
        {"zh": "察合台汗国", "en": "Chagatai Khanate", "slug": "chagatai", "seat": "阿力麻里", "seatEn": "Almaliq"},
        {"zh": "伊利汗国", "en": "Ilkhanate", "slug": "ilkhanate", "seat": "大不里士", "seatEn": "Tabriz"},
        {"zh": "窝阔台汗国", "en": "Ogedeid Khanate", "slug": "ogedeid", "seat": "叶密立", "seatEn": "Emil"},
        {"zh": "德里苏丹国", "en": "Delhi Sultanate", "slug": "delhi", "seat": "德里", "seatEn": "Delhi"},
        {"zh": "镰仓日本", "en": "Kamakura Japan", "slug": "kamakura", "seat": "镰仓", "seatEn": "Kamakura"},
        {"zh": "越南陈朝", "en": "Tran dynasty", "slug": "tran", "seat": "升龙", "seatEn": "Thang Long"},
    ],
    "ming": [
        {"zh": "瓦剌", "en": "Oirat", "slug": "oirat", "seat": "科布多", "seatEn": "Khovd"},
        {"zh": "鞑靼", "en": "Eastern Mongols", "slug": "tatars", "seat": "哈拉和林", "seatEn": "Karakorum"},
        {"zh": "建州女真", "en": "Jianzhou Jurchen", "slug": "jianzhou", "seat": "赫图阿拉", "seatEn": "Hetu Ala"},
        {"zh": "吐鲁番汗国", "en": "Turpan Khanate", "slug": "turpan", "seat": "吐鲁番", "seatEn": "Turpan"},
        {"zh": "帖木儿帝国", "en": "Timurid Empire", "slug": "timurid", "seat": "撒马尔罕", "seatEn": "Samarkand"},
        {"zh": "朝鲜", "en": "Joseon", "slug": "joseon", "seat": "汉城", "seatEn": "Hanseong"},
        {"zh": "日本（战国）", "en": "Sengoku Japan", "slug": "sengoku_japan", "seat": "京都", "seatEn": "Kyoto"},
        {"zh": "缅甸东吁", "en": "Toungoo Burma", "slug": "toungoo", "seat": "勃固", "seatEn": "Pegu"},
    ],
    "qing": [
        {"zh": "准噶尔汗国", "en": "Dzungar Khanate", "slug": "dzungar", "seat": "伊犁", "seatEn": "Ili"},
        {"zh": "大小和卓", "en": "Khoja rebellion", "slug": "khoja", "seat": "喀什噶尔", "seatEn": "Kashgar"},
        {"zh": "廓尔喀", "en": "Gorkha", "slug": "gorkha", "seat": "加德满都", "seatEn": "Kathmandu"},
        {"zh": "浩罕汗国", "en": "Kokand Khanate", "slug": "kokand", "seat": "浩罕", "seatEn": "Kokand"},
        {"zh": "缅甸贡榜", "en": "Konbaung Burma", "slug": "konbaung", "seat": "阿瓦", "seatEn": "Ava"},
        {"zh": "阮朝越南", "en": "Nguyen Vietnam", "slug": "nguyen_vietnam", "seat": "顺化", "seatEn": "Hue"},
        {"zh": "沙俄", "en": "Tsardom of Russia", "slug": "russia", "seat": "圣彼得堡", "seatEn": "Saint Petersburg"},
    ],
}


def _joined(raw) -> str:
    """模型常把 rulers 写成数组；运行期字段是字符串，这里统一成顿号分隔。"""
    if isinstance(raw, list):
        return "、".join(str(v).strip() for v in raw if str(v).strip())
    return str(raw or "").strip()


def _titles_list(raw) -> list[str]:
    """模型常把 titles 写成「可汗、天可汗」，统一成数组。"""
    if isinstance(raw, list):
        return [str(v).strip() for v in raw if str(v).strip()][:3]
    text = str(raw or "").strip()
    if not text:
        return []
    return [part.strip() for part in re.split(r"[、，,;；/]", text) if part.strip()][:3]


def build_prompt(preset: dict, candidate: dict, taken: set[str]) -> str:
    return (
        f"朝代「{preset['zh']}」（{preset['from']}..{preset['to']}）。\n"
        f"要写的政权：{candidate['zh']}（{candidate['en']}），代表性都城/驻地：{candidate['seat']}（{candidate['seatEn']}）。\n"
        "请写一份政权档案，输出 JSON 对象：\n"
        '{"key","zh","en","titles","from","to","seatZh","seatEn","aliases":[],"rulersZh":[],"rulersEn":[],"keywords":[],"summaryZh","summaryEn"}\n'
        "硬规则：\n"
        f"1) key 必须是 `own_{preset['dynastyKey']}_po_{candidate['slug']}`；zh 逐字等于「{candidate['zh']}」，en 逐字等于「{candidate['en']}」；\n"
        "2) from/to 是该政权与本朝并存的起止年（整数，公元前用负数），必须与本朝窗口有交集；\n"
        f"3) titles 是 1–3 个称号/自称的**数组**（如 [\"可汗\"]）；\n"
        f"4) rulersZh/rulersEn 1–4 条、两条数组等长（君主或领袖名，rulersEn 用拉丁转写）；\n"
        f"5) keywords 3–6 个中文短语；seatZh/seatEn 非空；\n"
        f"6) summaryZh {MIN_SUMMARY}–{MAX_SUMMARY} 字（方位/族属 + 与本朝的和战关系 + 结局），必须出现政权名；\n"
        f"7) summaryEn {MIN_SUMMARY_EN}–{MAX_SUMMARY_EN} 词，自然英文对译，不含汉字；\n"
        "8) 只输出 JSON，不要 Markdown 代码块。"
        + (
            f"\n已收录政权（不要重复）：{'、'.join(sorted(taken))}"
            if taken
            else ""
        )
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


def polity_problems(profile: dict, candidate: dict, dynasty_key: str, window: tuple[int, int]) -> list[str]:
    problems: list[str] = []
    key = str(profile.get("key") or "").strip()
    expected = f"own_{dynasty_key}_po_{candidate['slug']}"
    if key != expected:
        problems.append(f"key={key!r} 必须等于 {expected!r}")
    zh = str(profile.get("zh") or "").strip()
    if zh != candidate["zh"]:
        problems.append(f"zh={zh!r} 必须等于候选 {candidate['zh']!r}")
    en = str(profile.get("en") or "").strip()
    if not en:
        problems.append("en 不能为空")
    elif CJK.search(en):
        problems.append("en 含汉字")
    start, end = profile.get("from"), profile.get("to")
    if not isinstance(start, int) or not isinstance(end, int):
        problems.append("from/to 必须是整数年份")
    elif start > end:
        problems.append(f"from({start}) 大于 to({end})")
    else:
        lo, hi = window[0] - WINDOW_SLACK, window[1] + WINDOW_SLACK
        if end < lo or start > hi:
            problems.append(f"存在期 {start}..{end} 与本朝窗口 {window[0]}..{window[1]} 无交集（允差 {WINDOW_SLACK} 年）")
    titles = profile.get("titles")
    if not isinstance(titles, list):
        problems.append("titles 必须是字符串数组（不是单个字符串）")
    elif not (1 <= len([t for t in titles if str(t).strip()]) <= 3):
        problems.append(f"titles 条数 {len(titles)} 超出 1–3")
    for field in ("seatZh", "seatEn"):
        if not str(profile.get(field) or "").strip():
            problems.append(f"{field} 不能为空")
    seat_en = str(profile.get("seatEn") or "").strip()
    if seat_en and CJK.search(seat_en):
        problems.append("seatEn 含汉字")
    rulers_zh = [part for part in str(profile.get("rulersZh") or "").split("、") if part.strip()]
    rulers_en = [part for part in str(profile.get("rulersEn") or "").split("、") if part.strip()]
    if not (MIN_RULERS <= len(rulers_zh) <= MAX_RULERS):
        problems.append(f"rulersZh 条数 {len(rulers_zh)} 超出 {MIN_RULERS}–{MAX_RULERS}（顿号分隔的字符串）")
    if len(rulers_zh) != len(rulers_en):
        problems.append(f"rulersZh({len(rulers_zh)}) 与 rulersEn({len(rulers_en)}) 条数不等")
    for name in rulers_en:
        if CJK.search(name):
            problems.append("rulersEn 含汉字")
            break
    keywords = [str(v).strip() for v in (profile.get("keywords") or []) if str(v).strip()]
    if not (MIN_KEYWORD_WORDS <= len(keywords) <= MAX_KEYWORD_WORDS):
        problems.append(f"keywords 条数 {len(keywords)} 超出 {MIN_KEYWORD_WORDS}–{MAX_KEYWORD_WORDS}")
    summary = str(profile.get("summaryZh") or "").strip()
    if not (MIN_SUMMARY <= len(summary) <= MAX_SUMMARY):
        problems.append(f"summaryZh 长度 {len(summary)} 超出 {MIN_SUMMARY}–{MAX_SUMMARY}")
    elif candidate["zh"] not in summary:
        problems.append("summaryZh 里没有出现政权名")
    summary_en = str(profile.get("summaryEn") or "").strip()
    words = len(summary_en.split())
    if not (MIN_SUMMARY_EN <= words <= MAX_SUMMARY_EN):
        problems.append(f"summaryEn 词数 {words} 超出 {MIN_SUMMARY_EN}–{MAX_SUMMARY_EN}")
    elif CJK.search(summary_en):
        problems.append("summaryEn 含汉字")
    return problems


def self_test() -> int:
    failures: list[str] = []

    def check(name: str, cond: bool) -> None:
        if not cond:
            failures.append(name)

    candidate = {"zh": "回鹘", "en": "Uyghur Khaganate", "slug": "uyghur", "seat": "斡耳朵八里", "seatEn": "Ordu-Baliq"}
    good = {
        "key": "own_tang_po_uyghur",
        "zh": "回鹘",
        "en": "Uyghur Khaganate",
        "titles": ["可汗", "天可汗"],
        "from": 744,
        "to": 840,
        "seatZh": "斡耳朵八里",
        "seatEn": "Ordu-Baliq",
        "aliases": ["回纥"],
        "rulersZh": "骨力裴罗、牟羽可汗",
        "rulersEn": "Kutlugh Bilge Köl、Bögü Qaghan",
        "keywords": ["漠北", "助唐平乱", "绢马贸易"],
        "summaryZh": "回鹘" + "兴起于漠北，与唐朝以绢马贸易相始终，安史之乱后两次出兵助唐收复两京。" * 5,
        "summaryEn": (
            "The Uyghur Khaganate rose on the Mongolian steppe in the middle of the eighth century and bound "
            "itself to Tang China through the silk-and-horse trade that kept the Tang court supplied with "
            "cavalry mounts. Its horsemen twice helped the Tang recover their capitals after the An Lushan "
            "rebellion, and its khagans married Tang princesses while garrisons of Uyghur troops camped "
            "inside the imperial city. The relationship soured as the khaganate taxed the trade and "
            "interfered in Tang politics, and in 840 a rival steppe people, the Yenisei Kyrgyz, destroyed "
            "the khaganate, sending its scattered tribes westward toward the Tarim basin and the Hexi "
            "corridor where they would later found small kingdoms of their own."
        ),
    }
    window = (618, 907)
    check("合法政权通过", polity_problems(good, candidate, "tang", window) == [])

    bad_titles = dict(good, titles="可汗")
    check("titles 必须是数组", bool(polity_problems(bad_titles, candidate, "tang", window)))
    bad_key = dict(good, key="uyghur")
    check("key 前缀必须规范", bool(polity_problems(bad_key, candidate, "tang", window)))
    bad_zh = dict(good, zh="回纥")
    check("zh 必须等于候选", bool(polity_problems(bad_zh, candidate, "tang", window)))
    bad_window = dict(good, **{"from": 1500, "to": 1600})
    check("存在期必须与本朝有交集", bool(polity_problems(bad_window, candidate, "tang", window)))
    bad_rev = dict(good, **{"from": 900, "to": 800})
    check("from 不得大于 to", bool(polity_problems(bad_rev, candidate, "tang", window)))
    bad_rulers = dict(good, rulersEn="Kutlugh Bilge Köl")
    check("rulers 双语条数必须相等", bool(polity_problems(bad_rulers, candidate, "tang", window)))
    bad_keywords = dict(good, keywords=["漠北"])
    check("keywords 至少 3 条", bool(polity_problems(bad_keywords, candidate, "tang", window)))
    bad_summary = dict(good, summaryZh="太短")
    check("summaryZh 过短要拦", bool(polity_problems(bad_summary, candidate, "tang", window)))
    bad_en = dict(good, summaryEn="Short.")
    check("summaryEn 词数不足要拦", bool(polity_problems(bad_en, candidate, "tang", window)))
    bad_cjk = dict(good, summaryEn=good["summaryEn"] + " 回鹘")
    check("summaryEn 混汉字要拦", bool(polity_problems(bad_cjk, candidate, "tang", window)))

    if failures:
        for name in failures:
            print(f"FAIL {name}", file=sys.stderr)
        return 1
    print("fill_polities self-test PASS（key 规范 / 年份交集 / 双语等长 / 长度与语言）")
    return 0


def existing_polities(lore: dict) -> tuple[set[str], set[str]]:
    keys, names = set(), set()
    for profile in lore.get("POLITY_PROFILES") or []:
        keys.add(str(profile.get("key") or "").strip())
        names.add(str(profile.get("zh") or "").strip())
        for alias in profile.get("aliases") or []:
            names.add(str(alias).strip())
    return keys, names


def fill_draft(path: Path, *, apply: bool, retries: int, max_polities: int) -> int:
    draft = json.loads(path.read_text(encoding="utf-8"))
    data = draft.get("data") or {}
    dynasty_key = str(draft.get("dynastyKey") or path.parent.name)
    table = CANDIDATE_TABLE.get(dynasty_key, [])
    lore = load_lore()
    base_keys, base_names = existing_polities(lore)
    existing = {str(p.get("key", "")).strip(): p for p in data.get("polities") or [] if isinstance(p, dict)}
    taken_keys = set(existing) | base_keys
    taken_names = {str(p.get("zh", "")).strip() for p in existing.values()} | base_names
    todo = [
        c for c in table
        if c["zh"] not in taken_names and f"own_{dynasty_key}_po_{c['slug']}" not in taken_keys
    ][:max_polities]
    print(f"{path.parent.name}: 候选 {len(table)}，已有 {len(existing)}，待写 {len(todo)}")
    if not todo:
        return 0
    preset = {
        "zh": str(draft.get("title") or dynasty_key),
        "from": int(draft.get("from") or 0),
        "to": int(draft.get("to") or 0),
        "dynastyKey": dynasty_key,
    }
    base_url = os.environ.get("YUJI_LLM_BASE_URL", "").strip()
    api_key = os.environ.get("YUJI_LLM_API_KEY", "").strip()
    model = os.environ.get("YUJI_LLM_MODEL", "").strip()
    if not base_url or not model:
        raise SystemExit("缺少 YUJI_LLM_BASE_URL / YUJI_LLM_MODEL（API key 视网关而定）")
    written: list[dict] = []
    for candidate in todo:
        prompt = build_prompt(preset, candidate, taken_names)
        profile = None
        for attempt in range(1, retries + 1):
            try:
                raw = call_llm(base_url, api_key, model, SYSTEM, prompt)
            except Exception as exc:  # 网关断连/超时
                print(f"  请求失败（{attempt}/{retries}）：{exc}", file=sys.stderr)
                continue
            row = extract_json_object(raw or "")
            if not row:
                print(f"  没有拿到可用 JSON（{attempt}/{retries}）", file=sys.stderr)
                continue
            row.setdefault("key", f"own_{dynasty_key}_po_{candidate['slug']}")
            problems = polity_problems(row, candidate, dynasty_key, (preset["from"], preset["to"]))
            if problems:
                print(f"  ✗ {candidate['zh']}: {'; '.join(problems)}", file=sys.stderr)
                continue
            profile = {
                "key": str(row["key"]).strip(),
                "zh": str(row["zh"]).strip(),
                "en": str(row["en"]).strip(),
                "titles": _titles_list(row.get("titles")),
                "from": int(row["from"]),
                "to": int(row["to"]),
                "seatZh": str(row["seatZh"]).strip(),
                "seatEn": str(row["seatEn"]).strip(),
                "aliases": [str(v).strip() for v in (row.get("aliases") or []) if str(v).strip()],
                "rulersZh": _joined(row.get("rulersZh")),
                "rulersEn": _joined(row.get("rulersEn")),
                "keywords": [str(v).strip() for v in (row.get("keywords") or []) if str(v).strip()],
                "summaryZh": str(row["summaryZh"]).strip(),
                "summaryEn": str(row["summaryEn"]).strip(),
            }
            break
        if profile:
            written.append(profile)
            taken_names.add(profile["zh"])
            print(f"  ✓ {profile['zh']}（{profile['from']}..{profile['to']}）")
    if not apply or not written:
        return 0
    data["polities"] = list(existing.values()) + written
    draft["data"] = data
    path.write_text(json.dumps(draft, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    print(f"  已写回 {len(written)} 个政权 → {path}")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description="给朝代草稿补 POLITIES 维度")
    parser.add_argument("--draft", type=Path, action="append", default=None)
    parser.add_argument("--all", action="store_true")
    parser.add_argument("--apply", action="store_true")
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--retries", type=int, default=3)
    parser.add_argument("--max-polities", type=int, default=4)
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
        base_keys, base_names = existing_polities(lore)
        for path in drafts:
            draft = json.loads(path.read_text(encoding="utf-8"))
            data = draft.get("data") or {}
            key = str(draft.get("dynastyKey") or path.parent.name)
            existing = {str(p.get("zh", "")).strip() for p in data.get("polities") or []}
            rows = [c["zh"] for c in CANDIDATE_TABLE.get(key, []) if c["zh"] not in base_names | existing]
            print(f"{path.parent.name}: {rows}")
        return 0
    rc = 0
    for path in drafts:
        rc |= fill_draft(path, apply=args.apply, retries=args.retries, max_polities=args.max_polities)
    return rc


if __name__ == "__main__":
    raise SystemExit(main())
