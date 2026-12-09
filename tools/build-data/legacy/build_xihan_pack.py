#!/usr/bin/env python3
"""构建 1 号真实示范内容扩展包：xihan-wudi（西汉·文景至武帝）。

产出位置：composeApp/src/commonMain/composeResources/files/atlas/packs/
- index.json
- xihan-wudi/manifest.json（严格对齐 PackManifest，ignoreUnknownKeys=false）
- xihan-wudi/{events,relations,resources,world_sync,persons}.json.gz（逐文件计算 sha256 与 bytes）

v0.4.0：新增 persons 维度（declare-before-use）。示范包把 base 人物表里没有、但主线
必需的 5 位西汉人物（汉景帝/周亚夫/李广/董仲舒/平阳公主）声明为 own_xihan_pe_*，
事件与关系据此引用，不再靠「只写正文不挂 key」回避死链。

许可：own 源 · GPL-3.0（零 CHGIS / DataV / CBDB / 版权教材原文）。
"""
from __future__ import annotations

import argparse
import gzip
import hashlib
import json
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
PACKS_ROOT = ROOT / "composeApp/src/commonMain/composeResources/files/atlas/packs"
PACK_ID = "xihan-wudi"

EVENTS = [
    {
        "id": "own_xh_wenjing_167bce",
        "dynastyKey": "xihan",
        "year": -167,
        "coord": [108.94, 34.34],
        "site": "长安",
        "siteEn": "Chang'an",
        "zh": "汉文帝废除肉刑、免除全国田租，文景之治休养生息进入高峰。",
        "en": "Emperor Wen abolishes mutilating punishments and land tax, anchoring the Rule of Wen and Jing.",
        "persons": ["hanwendi"],
    },
    {
        "id": "own_xh_qiguo_154bce",
        "dynastyKey": "xihan",
        "year": -154,
        "coord": [115.65, 34.41],
        "site": "睢阳",
        "siteEn": "Suiyang",
        "zh": "周亚夫三月平定吴楚七国之乱，诸侯王割据威胁大幅削弱。",
        "en": "Zhou Yafu crushes the Rebellion of the Seven States in three months, curbing princely autonomy.",
        # v0.4.0：包内声明了这两位（persons 维度），可以安全引用
        "persons": ["own_xihan_pe_jingdi", "own_xihan_pe_zhouyafu"],
    },
    {
        "id": "own_xh_zhangqian_138bce",
        "dynastyKey": "xihan",
        "year": -138,
        "coord": [108.94, 34.34],
        "site": "长安",
        "siteEn": "Chang'an",
        "zh": "张骞奉汉武帝之命首次出使西域，历时十三年凿空丝绸之路。",
        "en": "Zhang Qian departs Chang'an on his first diplomatic mission to the Western Regions, opening the Silk Road.",
        "persons": ["zhangqian", "hanwudi"],
    },
    {
        "id": "own_xh_mayi_133bce",
        "dynastyKey": "xihan",
        "year": -133,
        "coord": [112.43, 39.33],
        "site": "马邑",
        "siteEn": "Mayi",
        "zh": "马邑之谋虽未成伏击，却标志着西汉结束七十年和亲、正式对匈奴由守转攻。",
        "en": "The Mayi ambush marks Han's strategic pivot from marriage-alliance defense to offensive war against the Xiongnu.",
        "persons": ["hanwudi", "own_xihan_pe_liguang"],
    },
    {
        "id": "own_xh_henan_127bce",
        "dynastyKey": "xihan",
        "year": -127,
        "coord": [109.84, 40.66],
        "site": "朔方（河套）",
        "siteEn": "Shuofang (Ordos)",
        "zh": "卫青率军收复河套地区，汉廷设朔方郡并迁民十万屯垦，解除长安北翼近患。",
        "en": "Wei Qing retakes the Ordos Loop; Han establishes Shuofang Commandery to shield Chang'an's northern flank.",
        "persons": ["weiqing", "hanwudi"],
    },
    {
        "id": "own_xh_tuien_127bce",
        "dynastyKey": "xihan",
        "year": -127,
        "coord": [108.94, 34.34],
        "site": "长安",
        "siteEn": "Chang'an",
        "zh": "汉武帝采纳主父偃建议颁布「推恩令」，不费一兵一卒和平瓦解王国势力。",
        "en": "Emperor Wu issues the Edict of Extending Grace, peacefully fragmenting feudal kingdoms without war.",
        "persons": ["hanwudi"],
    },
    {
        "id": "own_xh_hexi_121bce",
        "dynastyKey": "xihan",
        "year": -121,
        "coord": [102.64, 37.93],
        "site": "河西走廊",
        "siteEn": "Hexi Corridor",
        "zh": "霍去病两征河西大破浑邪王、休屠王，西汉相继置武威、张掖、酒泉、敦煌四郡。",
        "en": "Huo Qubing sweeps the Hexi Corridor, leading to the Four Commanderies linking China to Central Asia.",
        "persons": ["huoqubing", "hanwudi"],
    },
    {
        "id": "own_xh_mobei_119bce",
        "dynastyKey": "xihan",
        "year": -119,
        "coord": [106.91, 47.92],
        "site": "漠北·狼居胥山",
        "siteEn": "Mobei (Mount Langjuxu)",
        "zh": "卫青、霍去病分兵深入漠北决战，霍去病封狼居胥、禅姑衍，从此漠南无王庭。",
        "en": "Wei Qing and Huo Qubing strike deep across the Gobi; Huo performs the Feng sacrifice at Mount Langjuxu.",
        "persons": ["weiqing", "huoqubing", "hanwudi"],
    },
    {
        "id": "own_xh_yantie_119bce",
        "dynastyKey": "xihan",
        "year": -119,
        "coord": [108.94, 34.34],
        "site": "长安",
        "siteEn": "Chang'an",
        "zh": "桑弘羊推行盐铁官营、均输平准与五铢钱，为汉武帝连年北伐筹措巨额军费。",
        "en": "Sang Hongyang institutes state salt-and-iron monopolies and Wuzhu coinage to finance Han's frontier campaigns.",
        "persons": ["hanwudi"],
    },
    {
        "id": "own_xh_luntai_89bce",
        "dynastyKey": "xihan",
        "year": -89,
        "coord": [108.94, 34.34],
        "site": "长安",
        "siteEn": "Chang'an",
        "zh": "汉武帝颁布《轮台罪己诏》，反思连年用兵耗民之失，宣布转向务农息民。",
        "en": "Emperor Wu issues the Repentant Edict of Luntai, halting expansionist wars to restore agrarian livelihoods.",
        "persons": ["hanwudi"],
    },
]

RELATIONS = [
    {
        "id": "pack_xh_hwd_wq",
        "fromKey": "hanwudi",
        "fromZh": "汉武帝",
        "toKey": "weiqing",
        "toZh": "卫青",
        "type": "MONARCH",
        "labelZh": "大将军",
        "labelEn": "Emperor / Grand General",
        "anchorEventId": "own_xh_henan_127bce",
        "noteZh": "卫青从平阳府骑奴成长为汉军统帅，七战七捷收复河套，是汉武帝对匈战略的核心执行者。",
    },
    {
        "id": "pack_xh_hwd_smq",
        "fromKey": "hanwudi",
        "fromZh": "汉武帝",
        "toKey": "simaqian",
        "toZh": "司马迁",
        "type": "MONARCH",
        "labelZh": "太史令",
        "labelEn": "Emperor / Grand Historian",
        "anchorEventId": "xihan:-91b",
        "noteZh": "司马迁因替李陵辩护获罪受宫刑，忍辱完成《史记》，为后世留下最鲜活的西汉人物群像。",
    },
    {
        "id": "pack_xh_hwd_hqb",
        "fromKey": "hanwudi",
        "fromZh": "汉武帝",
        "toKey": "huoqubing",
        "toZh": "霍去病",
        "type": "MONARCH",
        "labelZh": "冠军侯",
        "labelEn": "Emperor / Champion Marquess",
        "anchorEventId": "own_xh_hexi_121bce",
        "noteZh": "霍去病十八岁从军、二十二岁封狼居胥，汉武帝为他专设冠军侯，是西汉骑兵长途奔袭的极致代表。",
    },
    {
        "id": "pack_xh_wq_hqb",
        "fromKey": "weiqing",
        "fromZh": "卫青",
        "toKey": "huoqubing",
        "toZh": "霍去病",
        "type": "KIN",
        "labelZh": "舅甥同袍",
        "labelEn": "Uncle / Nephew in Arms",
        "fromYear": -123,
        "toYear": -117,
        "anchorEventId": "own_xh_mobei_119bce",
        "noteZh": "卫青是霍去病舅父，二人同出平阳府、同掌汉军主力，漠北之战分道出塞，合围单于与左贤王。",
    },
    {
        "id": "pack_xh_hwd_zq",
        "fromKey": "hanwudi",
        "fromZh": "汉武帝",
        "toKey": "zhangqian",
        "toZh": "张骞",
        "type": "MONARCH",
        "labelZh": "凿空使臣",
        "labelEn": "Emperor / Envoy to the West",
        "anchorEventId": "own_xh_zhangqian_138bce",
        "noteZh": "张骞两度出使西域，虽未达成联合大月氏夹击匈奴的初衷，却为汉朝带回中亚诸国情报并打通丝路。",
    },
    {
        "id": "pack_xh_jd_zyf",
        "fromKey": "own_xihan_pe_jingdi",
        "fromZh": "汉景帝",
        "toKey": "own_xihan_pe_zhouyafu",
        "toZh": "周亚夫",
        "type": "MONARCH",
        "labelZh": "平乱统帅",
        "labelEn": "Emperor / Commander",
        "fromYear": -157,
        "toYear": -143,
        "anchorEventId": "own_xh_qiguo_154bce",
        "noteZh": "七国之乱时景帝起用周亚夫为太尉；周亚夫坚壁昌邑、断叛军粮道，三月平定吴楚。",
    },
    {
        "id": "pack_xh_jd_hwd",
        "fromKey": "own_xihan_pe_jingdi",
        "fromZh": "汉景帝",
        "toKey": "hanwudi",
        "toZh": "汉武帝",
        "type": "KIN",
        "labelZh": "父子",
        "labelEn": "Father / Son",
        "noteZh": "汉武帝刘彻为景帝中子，四岁立为胶东王、七岁立为太子，十六岁即位。",
    },
    {
        "id": "pack_xh_jd_py",
        "fromKey": "own_xihan_pe_jingdi",
        "fromZh": "汉景帝",
        "toKey": "own_xihan_pe_pingyang",
        "toZh": "平阳公主",
        "type": "KIN",
        "labelZh": "父女",
        "labelEn": "Father / Daughter",
        "noteZh": "平阳公主为景帝之女、武帝之姊，其府邸是卫子夫、卫青进入汉廷的起点。",
    },
    {
        "id": "pack_xh_hwd_dzs",
        "fromKey": "hanwudi",
        "fromZh": "汉武帝",
        "toKey": "own_xihan_pe_dongzhongshu",
        "toZh": "董仲舒",
        "type": "MONARCH",
        "labelZh": "天人三策",
        "labelEn": "Emperor / Confucian Scholar",
        "noteZh": "武帝举贤良文学，董仲舒三对策论，提出大一统与独尊儒术，儒学自此成为国家意识形态。",
    },
    {
        "id": "pack_xh_hwd_lg",
        "fromKey": "hanwudi",
        "fromZh": "汉武帝",
        "toKey": "own_xihan_pe_liguang",
        "toZh": "李广",
        "type": "MONARCH",
        "labelZh": "飞将军",
        "labelEn": "Emperor / General",
        "anchorEventId": "own_xh_mayi_133bce",
        "noteZh": "李广历仕三朝却终身未侯；漠北之战任前将军，因失道误期自刎，武帝朝边将命运的写照。",
    },
    {
        "id": "pack_xh_wq_py",
        "fromKey": "weiqing",
        "fromZh": "卫青",
        "toKey": "own_xihan_pe_pingyang",
        "toZh": "平阳公主",
        "type": "KIN",
        "labelZh": "尚主",
        "labelEn": "Marriage",
        "anchorEventId": "own_xh_henan_127bce",
        "noteZh": "卫青原为平阳侯府骑奴，后以大将军功尚平阳公主，是西汉寒微崛起与皇室联姻的合流。",
    },
]

THEMES = [
    {
        "id": "own_xihan_theme_hexi",
        "titleZh": "经略河西走廊",
        "titleEn": "Opening the Hexi Corridor",
        "subtitleZh": "张骞凿空、卫霍北击与河西四郡设立，打通东西陆路大动脉。",
        "dynastyKey": "xihan",
        "yearFrom": -138,
        "yearTo": -111,
        "personKeys": ["hanwudi", "zhangqian", "weiqing", "huoqubing"],
        "eventIds": ["own_xh_zhangqian_138bce", "own_xh_hexi_121bce", "own_xh_mobei_119bce"],
        "cityModerns": ["西安", "武威", "张掖", "酒泉", "敦煌"],
    },
    {
        "id": "own_xihan_theme_court",
        "titleZh": "七国平定与盛汉朝堂",
        "titleEn": "Seven Kingdoms & Han Court",
        "subtitleZh": "从汉景帝平定七国到武帝独尊儒术、司马迁著《史记》的文武气象。",
        "dynastyKey": "xihan",
        "yearFrom": -154,
        "yearTo": -91,
        "personKeys": [
            "own_xihan_pe_jingdi",
            "own_xihan_pe_zhouyafu",
            "hanwudi",
            "simaqian",
            "own_xihan_pe_dongzhongshu",
        ],
        "eventIds": ["own_xh_qiguo_154bce", "xihan:-91b"],
        "cityModerns": ["西安"],
    },
]

RESOURCES = [
    {
        "id": "pack_xh_res_zaokong",
        "kind": "IDIOM",
        "titleZh": "凿空西域",
        "titleEn": "Opening the Western Regions",
        "creator": "《史记·大宛列传》",
        "reasonZh": "司马迁用「凿空」（开通大道）形容张骞出使西域的开创意义，从此中原与中亚、地中海世界相连。",
        "dynastyKeys": ["xihan"],
        "personKeys": ["zhangqian", "hanwudi"],
    },
    {
        "id": "pack_xh_res_dayuan",
        "kind": "BOOK",
        "titleZh": "《史记·大宛列传》",
        "titleEn": "Shiji: Account of Dayuan",
        "creator": "司马迁（公版古籍）",
        "reasonZh": "第一手记录张骞西行十三年所见的大宛、康居、大月氏与安息风物，是古代中西交通史开山文献。",
        "dynastyKeys": ["xihan"],
        "personKeys": ["zhangqian", "simaqian"],
    },
    {
        "id": "pack_xh_res_hanwudadi",
        "kind": "DRAMA",
        "titleZh": "《汉武大帝》",
        "titleEn": "The Emperor in Han Dynasty",
        "creator": "胡玫导演（2005）",
        "reasonZh": "完整呈现文景之治、平阳府起家、卫青霍去病北击匈奴与晚年轮台罪己的宏大叙事。",
        "dynastyKeys": ["xihan"],
        "personKeys": ["hanwudi", "weiqing", "huoqubing"],
    },
    {
        "id": "pack_xh_res_zhanchengnan",
        "kind": "POETRY",
        "titleZh": "汉乐府《战城南》",
        "titleEn": "Fighting South of the Ramparts",
        "creator": "汉代乐府（公版）",
        "reasonZh": "从普通士卒视角写边塞征战之苦，与「封狼居胥」的豪情形成对照，读懂汉武帝为何最终颁布轮台罪己诏。",
        "dynastyKeys": ["xihan"],
        "personKeys": ["hanwudi"],
    },
]

WORLD_SYNC = [
    {
        "id": "pack_xh_ws_rosetta",
        "fromYear": -196,
        "endYear": None,
        "region": "MIDDLE_EAST",
        "titleZh": "埃及刻立罗塞塔石碑",
        "titleEn": "Rosetta Stone Inscribed",
        "summaryZh": "托勒密王朝以古埃及象形文、世俗体与古希腊文三种文字刻碑，成为近代破译古埃及文明的钥匙。",
        "contrastZh": "西汉初立正与民休息，地中海东岸正处于希腊化托勒密王朝的多语文化交汇期。",
    },
    {
        "id": "pack_xh_ws_gracchi",
        "fromYear": -133,
        "endYear": -121,
        "region": "EUROPE",
        "titleZh": "罗马格拉古兄弟土地改革",
        "titleEn": "Gracchi Land Reforms in Rome",
        "summaryZh": "罗马保民官格拉古兄弟试图限制贵族兼并土地、分配给无地公民，改革遇阻引发共和危机。",
        "contrastZh": "同一年（前 133 年）汉武帝开启马邑之谋、随后颁推恩令削弱豪强诸侯，东西两大帝国同步直面土地与集权难题。",
    },
    {
        "id": "pack_xh_ws_parthia",
        "fromYear": -141,
        "endYear": -129,
        "region": "MIDDLE_EAST",
        "titleZh": "安息（帕提亚）帝国夺取两河流域",
        "titleEn": "Parthian Conquest of Mesopotamia",
        "summaryZh": "伊朗高原崛起的安息帝国击败塞琉古王朝，控制了连接波斯湾与中亚的核心商道。",
        "contrastZh": "张骞出使西域时笔下的「安息国」正处鼎盛，它很快成为汉朝丝绸转运至罗马的必经中转站。",
    },
]


PERSONS = [
    {
        "key": "own_xihan_pe_jingdi",
        "zh": "汉景帝",
        "en": "Emperor Jing of Han",
        "dynastyKey": "xihan",
        "span": [-188, -141],
        "aliases": ["刘启"],
        "descZh": "汉文帝之子。即位后采纳晁错削藩策，引发吴楚七国之乱，三月平定；延续与民休息，与其父并称文景之治，为汉武帝的对外扩张攒下国力。",
        # 君主标记：MONARCH 方向白名单据此判断（base POLITY_PROFILES.rulersZh 没收录到文景）
        "ruler": True,
        "_provenance": {"source": "wikidata", "note": "生卒据《史记·孝景本纪》、中华书局点校本"},
    },
    {
        "key": "own_xihan_pe_zhouyafu",
        "zh": "周亚夫",
        "en": "Zhou Yafu",
        "dynastyKey": "xihan",
        "span": [],  # 生年不详（卒于前 143 年），空 span → 不参与事件年份穿越校验
        "aliases": ["条侯"],
        "descZh": "周勃之子。文帝时以细柳营治军闻名；景帝时以太尉平吴楚七国之乱，坚壁昌邑、断叛军粮道，三月而定；后因得罪景帝下狱绝食死。",
        "_provenance": {"source": "《史记·绛侯周勃世家》"},
    },
    {
        "key": "own_xihan_pe_liguang",
        "zh": "李广",
        "en": "Li Guang",
        "dynastyKey": "xihan",
        "span": [],  # 生年不详（前 119 年漠北之战失道自刎），空 span 同上
        "aliases": ["飞将军"],
        "descZh": "陇西成纪人。历仕文、景、武三朝，与匈奴大小七十余战，以善射与随机应变著称，匈奴称「飞将军」；终身未得封侯，漠北之战失道自刎。",
        "_provenance": {"source": "《史记·李将军列传》"},
    },
    {
        "key": "own_xihan_pe_dongzhongshu",
        "zh": "董仲舒",
        "en": "Dong Zhongshu",
        "dynastyKey": "xihan",
        "span": [-179, -104],
        "aliases": ["董子"],
        "descZh": "广川人。汉武帝举贤良对策，献「天人三策」，提出罢黜百家、独尊儒术与大一统，奠定此后两千年官方意识形态基调。",
        "_provenance": {"source": "《汉书·董仲舒传》"},
    },
    {
        "key": "own_xihan_pe_pingyang",
        "zh": "平阳公主",
        "en": "Princess Pingyang",
        "dynastyKey": "xihan",
        "span": [],  # 生卒不详
        "aliases": ["阳信公主"],
        "descZh": "汉景帝之女、汉武帝之姊。初封阳信公主，嫁平阳侯曹寿，故称平阳公主；府中歌女卫子夫入宫为后、骑奴卫青后为大将军，后改嫁卫青。",
        "_provenance": {"source": "《史记·外戚世家》"},
    },
]

def generate(packs_root: Path) -> dict[str, bytes]:
    """在 packs_root 下生成示范包并返回 {相对路径: 字节}，便于 --check 逐字节比对。"""
    pack_dir = packs_root / PACK_ID
    pack_dir.mkdir(parents=True, exist_ok=True)

    outputs: dict[str, bytes] = {}
    files = []
    for stem, dim_name, data in (
        ("events", "EVENTS", EVENTS),
        ("relations", "RELATIONS", RELATIONS),
        ("resources", "RESOURCES", RESOURCES),
        ("world_sync", "WORLD_SYNC", WORLD_SYNC),
        ("persons", "PERSONS", PERSONS),
        ("themes", "THEMES", THEMES),
    ):
        blob, raw_len = _gz_pair(data)
        path = pack_dir / f"{stem}.json.gz"
        path.write_bytes(blob)
        outputs[f"{PACK_ID}/{path.name}"] = blob
        files.append({
            "path": path.name,
            "dimension": dim_name,
            "sha256": hashlib.sha256(blob).hexdigest(),
            "bytes": len(blob),
            "uncompressedBytes": raw_len,
        })

    manifest = {
        "protocolVersion": 1,
        "id": PACK_ID,
        "version": 1,
        "versionName": "1.0.0",
        "title": "西汉·武帝雄图详包",
        "summary": "涵盖平定七国、张骞凿空、卫霍北伐与汉武朝廷核心人物关系网络。",
        "description": "以《史记》《汉书》为据，补充汉景帝至汉武帝时期的关键人物画像、北伐与出使事件、君臣/亲属关系网、河西走廊专题脉络与延伸典故。",
        "author": "禹迹社区",
        "updatedAt": "2026-12-06",
        "kind": "CONTENT",
        "scope": {
            "dynasties": ["xihan"],
            "from": -202,
            "to": 8,
            "dimensions": ["EVENTS", "RELATIONS", "RESOURCES", "WORLD_SYNC", "PERSONS", "THEMES"],
            "optionalDimensions": ["THEMES"],
        },
        "source": "own",
        "license": "GPL-3.0",
        "priority": 20,
        "merge": "OVERLAY",
        "reviewedBy": "yuji-author",
        "requiresBaseSchema": 5,
        "files": files,
    }
    manifest_text = json.dumps(manifest, ensure_ascii=False, indent=2) + "\n"
    (pack_dir / "manifest.json").write_text(manifest_text, encoding="utf-8")
    outputs[f"{PACK_ID}/manifest.json"] = manifest_text.encode("utf-8")

    # 增量合并 index.json：保留其它已登记的包，避免重跑示范包构建把别的包挤掉
    index_path = packs_root / "index.json"
    entries: dict[str, str] = {}
    if index_path.is_file():
        try:
            for entry in json.loads(index_path.read_text(encoding="utf-8")).get("packs") or []:
                if isinstance(entry, dict) and entry.get("id"):
                    entries[str(entry["id"])] = str(entry.get("path", entry["id"]))
        except json.JSONDecodeError:
            entries = {}
    entries[PACK_ID] = PACK_ID
    index_text = json.dumps(
        {"schemaVersion": 1, "packs": [{"id": pid, "path": path} for pid, path in sorted(entries.items())]},
        ensure_ascii=False,
        indent=2,
    ) + "\n"
    index_path.write_text(index_text, encoding="utf-8")
    outputs["index.json"] = index_text.encode("utf-8")
    return outputs


def _gz_pair(data: object) -> tuple[bytes, int]:
    raw = json.dumps(data, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    return gzip.compress(raw, mtime=0), len(raw)


def _gz_bytes(data: object) -> bytes:
    return _gz_pair(data)[0]


def main() -> int:
    ap = argparse.ArgumentParser(description="重建 1 号示范内容包 xihan-wudi（确定性）")
    ap.add_argument("--check", action="store_true", help="只校验仓库里的包与脚本产物逐字节一致（可复现门禁）")
    args = ap.parse_args()

    if args.check:
        with tempfile.TemporaryDirectory() as tmp:
            expected = generate(Path(tmp) / "packs")
        actual_files = {
            f"{PACK_ID}/{p.name}": p.read_bytes() for p in (PACKS_ROOT / PACK_ID).glob("*") if p.is_file()
        }
        problems = []
        for rel, blob in expected.items():
            if rel == "index.json":
                continue
            if actual_files.get(rel) != blob:
                problems.append(f"{rel} 与构建脚本产物不一致（改了内容/清单但没重跑脚本？）")
        for rel in actual_files:
            if rel not in expected:
                problems.append(f"{rel} 是仓库里多出来的文件，脚本不会产出")
        index_entries = json.loads((PACKS_ROOT / "index.json").read_text(encoding="utf-8")).get("packs") or []
        if not any(e.get("id") == PACK_ID and e.get("path") == PACK_ID for e in index_entries):
            problems.append(f"index.json 缺少 {PACK_ID} 登记项")
        if problems:
            print("❌ 示范包不可复现：")
            for item in problems:
                print(f"   - {item}")
            return 1
        print(f"✓ 示范包可复现（{len(expected) - 1} 个包内文件逐字节一致 + index.json 已登记）")
        return 0

    outputs = generate(PACKS_ROOT)
    total_bytes = sum(len(v) for k, v in outputs.items() if k.endswith(".json.gz"))
    print(f"✓ 已生成 1 号真实扩展包 {PACK_ID}：{len(outputs) - 2} 个压缩分片，共 {total_bytes} 字节")
    print(
        f"  - 事件 {len(EVENTS)} 条 · 人物关系 {len(RELATIONS)} 条 · "
        f"书影音/成语 {len(RESOURCES)} 条 · 同期世界史 {len(WORLD_SYNC)} 条 · "
        f"包内新人物 {len(PERSONS)} 位"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
