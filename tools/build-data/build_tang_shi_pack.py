#!/usr/bin/env python3
"""构建 2 号真实示范内容扩展包：tang-shi（盛唐诗路·文化视角包）。

与 1 号包 `xihan-wudi`（军事/大一统兴衰视角）形成横向对照，验证「多维度历史视角包」
并存、PERSONS（含 sameAs Wikidata QID 跨包去重锚点）、ARCS 文化脉络与 guideHints。

产出位置：composeApp/src/commonMain/composeResources/files/atlas/packs/
- index.json（增量合并，不覆盖已有包）
- tang-shi/manifest.json
- tang-shi/{events,relations,resources,world_sync,persons,arcs}.json.gz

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
PACK_ID = "tang-shi"

EVENTS = [
    {
        "id": "own_ts_huanghelou_730",
        "dynastyKey": "tang",
        "year": 730,
        "coord": [114.31, 30.59],
        "site": "江夏（黄鹤楼）",
        "siteEn": "Jiangxia (Yellow Crane Tower)",
        "zh": "李白于江夏黄鹤楼送孟浩然东下扬州，留下「孤帆远影碧空尽，唯见长江天际流」，开启盛唐长江诗路。",
        "en": "Li Bai bids farewell to Meng Haoran at Yellow Crane Tower bound for Yangzhou, marking the Yangtze poetry route.",
        "persons": ["libai", "own_tang_pe_menghaoran"],
    },
    {
        "id": "own_ts_shisai_737",
        "dynastyKey": "tang",
        "year": 737,
        "coord": [102.64, 37.93],
        "site": "凉州（武威）",
        "siteEn": "Liangzhou (Wuwei)",
        "zh": "王维奉命赴河西节度使幕府慰边，写出「大漠孤烟直，长河落日圆」，将河西走廊定格为盛唐边塞诗意象。",
        "en": "Wang Wei travels to the Hexi frontier as imperial envoy, composing classic desert-frontier verses.",
        "persons": ["wangwei"],
    },
    {
        "id": "own_ts_changan_hezhizhang_742",
        "dynastyKey": "tang",
        "year": 742,
        "coord": [108.94, 34.26],
        "site": "长安",
        "siteEn": "Chang'an",
        "zh": "贺知章于长安读李白《蜀道难》，惊叹其为「谪仙人」并解金龟换酒，引荐李白供奉翰林。",
        "en": "He Zhizhang hails Li Bai as a 'Banished Immortal' in Chang'an and recommends him to the Hanlin Academy.",
        "persons": ["libai", "own_tang_pe_hezhizhang", "tangxuanzong"],
    },
    {
        "id": "own_ts_luoyang_meet_744",
        "dynastyKey": "tang",
        "year": 744,
        "coord": [112.45, 34.62],
        "site": "洛阳",
        "siteEn": "Luoyang",
        "zh": "李白赐金放还后与杜甫初遇于洛阳，旋即同游梁宋、结识高适，成为中国文学史上最著名的诗人相会。",
        "en": "After leaving court, Li Bai meets Du Fu in Luoyang and journeys with Gao Shi across Liang-Song.",
        "persons": ["libai", "dufu", "gaoshi"],
    },
    {
        "id": "own_ts_liangsong_744",
        "dynastyKey": "tang",
        "year": 744,
        "coord": [114.35, 34.79],
        "site": "汴州（开封）",
        "siteEn": "Bianzhou (Kaifeng)",
        "zh": "李白、杜甫、高适同登吹台怀古饮酒赋诗，三人此后命运在安史之乱中彻底分岔。",
        "en": "Li Bai, Du Fu, and Gao Shi ascend the Chuitai terrace in Bianzhou, before the An Lushan Rebellion splits their fates.",
        "persons": ["libai", "dufu", "gaoshi"],
    },
    {
        "id": "own_ts_longbiao_748",
        "dynastyKey": "tang",
        "year": 748,
        "coord": [118.80, 32.06],
        "site": "金陵（南京）",
        "siteEn": "Jinling (Nanjing)",
        "zh": "王昌龄贬官龙标，李白闻讯写下「我寄愁心与明月，随风直到夜郎西」，盛唐七绝至此炉火纯青。",
        "en": "Upon Wang Changling's exile to Longbiao, Li Bai composes one of the Tang's most celebrated quatrains.",
        "persons": ["libai", "own_tang_pe_wangchangling"],
    },
    {
        "id": "own_ts_beiting_754",
        "dynastyKey": "tang",
        "year": 754,
        "coord": [102.64, 37.93],
        "site": "河西至北庭",
        "siteEn": "Hexi to Beiting",
        "zh": "岑参二度出塞赴安西、北庭幕府，写就《白雪歌送武判官归京》，以奇丽风雪刻画丝路北道军旅气象。",
        "en": "Cen Shen serves on the northwestern frontier, penning 'Song of White Snow' along the northern Silk Road.",
        "persons": ["own_tang_pe_cencan"],
    },
    {
        "id": "own_ts_chengdu_caotang_760",
        "dynastyKey": "tang",
        "year": 760,
        "coord": [104.07, 30.57],
        "site": "成都",
        "siteEn": "Chengdu",
        "zh": "杜甫避安史之乱入蜀，在成都浣花溪畔营建草堂，写下《茅屋为秋风所破歌》等两百余首「诗史」名篇。",
        "en": "Fleeing the An Lushan Rebellion, Du Fu builds his Thatched Cottage in Chengdu and writes over 200 'poetic history' works.",
        "persons": ["dufu", "gaoshi"],
    },
]

RELATIONS = [
    {
        "id": "pack_ts_lb_mhr",
        "fromKey": "libai",
        "fromZh": "李白",
        "toKey": "own_tang_pe_menghaoran",
        "toZh": "孟浩然",
        "type": "MENTOR",
        "labelZh": "忘年诗友",
        "labelEn": "Poetic Admirers",
        "anchorEventId": "own_ts_huanghelou_730",
        "noteZh": "李白敬仰年长十二岁的孟浩然「红颜弃轩冕，白首卧松云」，二人襄阳、江夏唱和成就盛唐山水名篇。",
    },
    {
        "id": "pack_ts_lb_hzz",
        "fromKey": "own_tang_pe_hezhizhang",
        "fromZh": "贺知章",
        "toKey": "libai",
        "toZh": "李白",
        "type": "MENTOR",
        "labelZh": "金龟换酒",
        "labelEn": "Patron & Poet",
        "anchorEventId": "own_ts_changan_hezhizhang_742",
        "noteZh": "贺知章称李白为「谪仙人」，并向唐玄宗举荐，是李白一生唯一一次进入长安权力中枢的引路人。",
    },
    {
        "id": "pack_ts_lb_wcl",
        "fromKey": "libai",
        "fromZh": "李白",
        "toKey": "own_tang_pe_wangchangling",
        "toZh": "王昌龄",
        "type": "MENTOR",
        "labelZh": "七绝双璧",
        "labelEn": "Quatrain Peers",
        "anchorEventId": "own_ts_longbiao_748",
        "noteZh": "王昌龄有「诗家夫子」之称，与李白并列唐代七绝高峰；二人以《闻王昌龄左迁龙标遥有此寄》名垂诗史。",
    },
    {
        "id": "pack_ts_df_gs",
        "fromKey": "dufu",
        "fromZh": "杜甫",
        "toKey": "gaoshi",
        "toZh": "高适",
        "type": "MENTOR",
        "labelZh": "梁宋故交",
        "labelEn": "Lifelong Friends",
        "fromYear": 744,
        "toYear": 765,
        "anchorEventId": "own_ts_chengdu_caotang_760",
        "noteZh": "二人自 744 年梁宋同游结交，安史之乱后高适任蜀州、彭州刺史，多次接济落魄入蜀的杜甫。",
    },
    {
        "id": "pack_ts_df_cc",
        "fromKey": "dufu",
        "fromZh": "杜甫",
        "toKey": "own_tang_pe_cencan",
        "toZh": "岑参",
        "type": "MENTOR",
        "labelZh": "同朝诗友",
        "labelEn": "Court & Frontier Peers",
        "noteZh": "乾元年间杜甫任左拾遗、岑参任右补阙，二人长安同朝赠答；杜甫赞岑参诗作「意惬关飞动」。",
    },
    {
        "id": "pack_ts_ww_mhr",
        "fromKey": "wangwei",
        "fromZh": "王维",
        "toKey": "own_tang_pe_menghaoran",
        "toZh": "孟浩然",
        "type": "MENTOR",
        "labelZh": "王孟并称",
        "labelEn": "Landscape Poetry Pair",
        "noteZh": "王维与孟浩然同为盛唐山水田园诗派双璧，长安唱和甚密，孟浩然卒后王维过郢州仍作诗追悼。",
    },
    {
        "id": "pack_ts_gs_cc",
        "fromKey": "gaoshi",
        "fromZh": "高适",
        "toKey": "own_tang_pe_cencan",
        "toZh": "岑参",
        "type": "ALLY",
        "labelZh": "高岑并称",
        "labelEn": "Frontier Poetry Pair",
        "anchorEventId": "own_ts_beiting_754",
        "noteZh": "高适与岑参同为盛唐边塞诗派代表：高适苍凉沉雄、岑参奇丽瑰伟，二人均曾亲历河西与西北军幕。",
    },
    {
        "id": "pack_ts_txz_lb",
        "fromKey": "tangxuanzong",
        "fromZh": "唐玄宗",
        "toKey": "libai",
        "toZh": "李白",
        "type": "MONARCH",
        "labelZh": "供奉翰林",
        "labelEn": "Emperor / Court Poet",
        "fromYear": 742,
        "toYear": 744,
        "anchorEventId": "own_ts_changan_hezhizhang_742",
        "noteZh": "天宝初年玄宗召李白供奉翰林、谱写《清平调》，但仅视其为文学侍从；三年后赐金放还，留下盛唐气象与文人失意的双面镜像。",
    },
]

THEMES = [
    {
        "id": "own_tang_theme_liangsong",
        "titleZh": "盛唐诗路·梁宋至蜀道",
        "titleEn": "High Tang Poetry Network",
        "subtitleZh": "李白、杜甫、高适梁宋同游与安史乱后入蜀交游的诗史交汇。",
        "dynastyKey": "tang",
        "yearFrom": 742,
        "yearTo": 765,
        "personKeys": ["libai", "dufu", "gaoshi", "wangwei", "own_tang_pe_cencan"],
        "eventIds": ["own_ts_changan_hezhizhang_742", "own_ts_chengdu_caotang_760", "own_ts_beiting_754"],
        "cityModerns": ["西安", "洛阳", "成都"],
    },
]

RESOURCES = [
    {
        "id": "pack_ts_res_changan3w",
        "kind": "ANIME",
        "titleZh": "《长安三万里》",
        "titleEn": "Chang An",
        "creator": "追光动画（2023）",
        "reasonZh": "以高适晚年回忆串起李白、杜甫、王维、岑参的盛唐诗路与安史之乱后的时代转折，与本包地图坐标一一对应。",
        "dynastyKeys": ["tang"],
        "personKeys": ["libai", "dufu", "gaoshi", "wangwei", "own_tang_pe_cencan"],
    },
    {
        "id": "pack_ts_res_shidaonan",
        "kind": "POETRY",
        "titleZh": "《蜀道难》",
        "titleEn": "Hard Is the Road to Shu",
        "creator": "李白（公版古籍）",
        "reasonZh": "贺知章读罢惊呼「谪仙人」的代表作，借秦岭蜀道地理险阻抒发盛唐浪漫想象。",
        "dynastyKeys": ["tang"],
        "personKeys": ["libai", "own_tang_pe_hezhizhang"],
    },
    {
        "id": "pack_ts_res_baixuege",
        "kind": "POETRY",
        "titleZh": "《白雪歌送武判官归京》",
        "titleEn": "Song of White Snow",
        "creator": "岑参（公版古籍）",
        "reasonZh": "「忽如一夜春风来，千树万树梨花开」，记录盛唐驻守轮台、北庭的丝路边塞风物。",
        "dynastyKeys": ["tang"],
        "personKeys": ["own_tang_pe_cencan"],
    },
    {
        "id": "pack_ts_res_tangshi300",
        "kind": "BOOK",
        "titleZh": "《唐诗三百首》",
        "titleEn": "Three Hundred Tang Poems",
        "creator": "蘅塘退士编（清代公版）",
        "reasonZh": "按五七言古近体编排的经典选本，收录本包全部核心诗人代表作，适合对照行迹逐首重读。",
        "dynastyKeys": ["tang"],
        "personKeys": ["libai", "dufu", "wangwei", "own_tang_pe_menghaoran", "own_tang_pe_wangchangling"],
    },
    {
        "id": "pack_ts_res_hexi_doc",
        "kind": "DOCUMENTARY",
        "titleZh": "《河西走廊》",
        "titleEn": "The Hexi Corridor",
        "creator": "中央电视台（2015）",
        "reasonZh": "实地呈现凉州、敦煌与边塞烽燧地理，帮助理解王维、高适、岑参笔下的西北实景。",
        "dynastyKeys": ["tang"],
        "personKeys": ["wangwei", "gaoshi", "own_tang_pe_cencan"],
    },
]

WORLD_SYNC = [
    {
        "id": "pack_ts_ws_tours",
        "fromYear": 732,
        "endYear": None,
        "region": "EUROPE",
        "titleZh": "法兰克王国图尔战役",
        "titleEn": "Battle of Tours",
        "summaryZh": "查理·马特率法兰克军队在普瓦捷附近阻挡倭马亚哈里发军北进，重塑西欧中世纪格局。",
        "contrastZh": "同一时期大唐正处开元盛世巅峰，长安与扬州商旅诗会繁盛，欧亚大陆东西两端呈现截然不同的社会气象。",
    },
    {
        "id": "pack_ts_ws_abbasid",
        "fromYear": 750,
        "endYear": 762,
        "region": "MIDDLE_EAST",
        "titleZh": "阿拔斯王朝建立与巴格达建城",
        "titleEn": "Abbasid Caliphate & Founding of Baghdad",
        "summaryZh": "黑衣大食阿拔斯王朝取代倭马亚王朝，并于 762 年营建圆形都城巴格达，开启伊斯兰黄金时代。",
        "contrastZh": "762 年恰逢李白去世、安史之乱尾声；长安与巴格达分别成为丝路东端与西端的两座百万级国际都会。",
    },
    {
        "id": "pack_ts_ws_talas",
        "fromYear": 751,
        "endYear": None,
        "region": "GLOBAL",
        "titleZh": "怛罗斯之战与造纸术西传",
        "titleEn": "Battle of Talas & Westward Spread of Paper",
        "summaryZh": "唐朝安西军与阿拔斯军队在中亚怛罗斯河交锋；战后撒马尔罕建立造纸作坊，加速中国造纸术传入阿拉伯与欧洲。",
        "contrastZh": "就在岑参写下边塞雪景的前三年，中亚战事意外推动了人类书写载体的一次跨文明扩散。",
    },
]

PERSONS = [
    {
        "key": "own_tang_pe_menghaoran",
        "zh": "孟浩然",
        "en": "Meng Haoran",
        "dynastyKey": "tang",
        "span": [689, 740],
        "aliases": ["孟襄阳"],
        "sameAs": ["wikidata:Q468674"],
        "descZh": "襄阳人，盛唐山水田园诗派开创者之一。终身布衣，以清淡自然见长，与王维并称「王孟」，深受李白敬仰。",
        "_provenance": {"source": "wikidata", "note": "生卒据《旧唐书·文苑传》及中华书局《孟浩然诗集校注》"},
    },
    {
        "key": "own_tang_pe_wangchangling",
        "zh": "王昌龄",
        "en": "Wang Changling",
        "dynastyKey": "tang",
        "span": [698, 756],
        "aliases": ["王江宁", "诗家夫子"],
        "sameAs": ["wikidata:Q702101"],
        "descZh": "盛唐七言绝句圣手，以边塞诗与宫怨诗闻名，「秦时明月汉时关」传诵千古；晚年贬官龙标，安史之乱中遇害。",
        "_provenance": {"source": "wikidata", "note": "生卒据《旧唐书·文苑传》与傅璇琮《唐代诗人丛考》"},
    },
    {
        "key": "own_tang_pe_cencan",
        "zh": "岑参",
        "en": "Cen Shen",
        "dynastyKey": "tang",
        "span": [715, 770],
        "aliases": ["岑嘉州"],
        "sameAs": ["wikidata:Q1280316"],
        "descZh": "盛唐边塞诗派代表人物，两度出塞任职安西、北庭幕府，以奇瑰笔法写西北风雪与丝路军旅，与高适并称「高岑」。",
        "_provenance": {"source": "wikidata", "note": "生卒据陈铁民《岑参集校注》"},
    },
    {
        "key": "own_tang_pe_hezhizhang",
        "zh": "贺知章",
        "en": "He Zhizhang",
        "dynastyKey": "tang",
        "span": [659, 744],
        "aliases": ["四明狂客"],
        "sameAs": ["wikidata:Q709638"],
        "descZh": "越州永兴人，开元天宝间文坛前辈，「饮中八仙」之首；写有《咏柳》《回乡偶书》，晚年力荐李白入翰林。",
        "_provenance": {"source": "wikidata", "note": "生卒据《旧唐书·文苑传》"},
    },
]

ARCS = [
    {
        "id": "own_ts_arc_early",
        "dynastyKey": "tang",
        "stage": "RISE",
        "fromYear": 618,
        "toYear": 712,
        "titleZh": "初唐格律定型与诗风革新",
        "titleEn": "Early Tang: Poetic Forms Mature",
        "policyZh": "科举以诗赋取士，五七言近体格律定型，诗歌走出宫廷台阁转向江山塞漠。",
        "causeZh": "政局开放与科举制度让寒门文人得以凭诗文入仕，孕育盛唐群星。",
        "policyEn": "Poetry became a path into office under the examination system, and the rules of regulated verse hardened, carrying poetry out of the court and into frontier and landscape.",
        "causeEn": "An open political order let talented men of modest birth rise through verse, setting the stage for the great High Tang poets.",
        "eventIds": [],
    },
    {
        "id": "own_ts_arc_high",
        "dynastyKey": "tang",
        "stage": "PEAK",
        "fromYear": 713,
        "toYear": 754,
        "titleZh": "盛唐诗路：长安·长江·河西三线交汇",
        "titleEn": "High Tang: Chang'an, Yangtze & Hexi Routes",
        "policyZh": "长安诗酒唱和、江南山水漫游与西北节度幕府三条通道并行，山水与边塞诗同臻巅峰。",
        "causeZh": "疆域通达与交通驿道畅通，使李白、王维、高适、岑参得以万里行旅、以地理入诗。",
        "policyEn": "Three routes ran in parallel: poetic gatherings in Chang'an, journeys through the southern landscapes, and service in the northwestern frontier commands, lifting both landscape and frontier poetry to their height.",
        "causeEn": "Open territory and good roads let Li Bai, Wang Wei, Gao Shi and Cen Shen travel thousands of miles and turn real geography into poetry.",
        "eventIds": ["own_ts_huanghelou_730", "own_ts_shisai_737", "own_ts_luoyang_meet_744"],
    },
    {
        "id": "own_ts_arc_turn",
        "dynastyKey": "tang",
        "stage": "TURNING",
        "fromYear": 755,
        "toYear": 770,
        "titleZh": "安史之乱与「诗史」转向",
        "titleEn": "An Lushan Rebellion & Poetic History",
        "policyZh": "战乱迫使文人南迁入蜀或流亡江南，诗风由浪漫豪迈转向沉郁顿挫的纪实书写。",
        "causeZh": "杜甫流寓长安与成都草堂，以诗记录民生疾苦，奠定现实主义「诗史」传统。",
        "policyEn": "War drove writers south into Sichuan or into exile in the Jiangnan region, and the poetic voice shifted from romantic boldness to grave, detailed witness.",
        "causeEn": "Du Fu lived through the fall of Chang'an and his thatched hut in Chengdu, recording ordinary suffering in verse and founding the realistic tradition of poetry as history.",
        "eventIds": ["own_ts_chengdu_caotang_760"],
    },
    {
        "id": "own_ts_arc_late",
        "dynastyKey": "tang",
        "stage": "DECLINE",
        "fromYear": 771,
        "toYear": 907,
        "titleZh": "中晚唐新乐府与咏史怀古",
        "titleEn": "Mid-to-Late Tang: Satire & Nostalgia",
        "policyZh": "白居易、韩愈、柳宗元推动新乐府与古文运动，晚唐诗人借六朝与盛唐旧迹寄托沧桑。",
        "causeZh": "藩镇割据与国势下行催生讽谕与内省，将唐诗版图延伸至社会批判与细腻抒情。",
        "policyEn": "Bai Juyi, Han Yu and Liu Zongyuan pushed the New Yuefu and Classical Prose movements, while late Tang poets mused on the ruins of the Six Dynasties and the High Tang.",
        "causeEn": "Warlord rule and national decline bred satire and introspection, widening Tang poetry into social criticism and delicate personal feeling.",
        "eventIds": [],
    },
]

GUIDE_HINTS = [
    "讲解盛唐人物与事件时，优先串联长安、洛阳/梁宋、长江（黄鹤楼—扬州）与河西/北庭四条真实诗路地理",
    "对比浪漫派（李白）、山水派（王维/孟浩然）、边塞派（高适/岑参）与现实主义诗史（杜甫）在安史之乱前后的命运分岔",
]


def generate(packs_root: Path) -> dict[str, bytes]:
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
        ("arcs", "ARCS", ARCS),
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
        "title": "盛唐诗路专题包",
        "summary": "以长安、洛阳、凉州与蜀道为主轴，补足盛唐诗人行旅、交游关系与时代兴衰。",
        "description": "围绕李白、杜甫、高适、王维、岑参等盛唐诗人，收录梁宋同游、边塞入幕与安史乱后入蜀诗路事件、诗友关系网、兴衰弧及《长安三万里》等跨媒介资源。",
        "author": "禹迹社区",
        "updatedAt": "2026-12-06",
        "kind": "CONTENT",
        "scope": {
            "dynasties": ["tang"],
            "from": 618,
            "to": 907,
            "dimensions": ["EVENTS", "RELATIONS", "RESOURCES", "WORLD_SYNC", "PERSONS", "ARCS", "THEMES"],
            "optionalDimensions": ["THEMES"],
        },
        "source": "own",
        "license": "GPL-3.0",
        "priority": 25,
        "merge": "OVERLAY",
        "reviewedBy": "yuji-author",
        "requiresBaseSchema": 5,
        "guideHints": GUIDE_HINTS,
        "files": files,
    }
    manifest_text = json.dumps(manifest, ensure_ascii=False, indent=2) + "\n"
    (pack_dir / "manifest.json").write_text(manifest_text, encoding="utf-8")
    outputs[f"{PACK_ID}/manifest.json"] = manifest_text.encode("utf-8")

    # 增量合并 index.json，保留已登记的其它视角包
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
    ap = argparse.ArgumentParser(description="重建 2 号示范内容包 tang-shi（确定性）")
    ap.add_argument("--check", action="store_true", help="只校验仓库里的包与脚本产物逐字节一致")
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
                problems.append(f"{rel} 与构建脚本产物不一致")
        for rel in actual_files:
            if rel not in expected:
                problems.append(f"{rel} 是仓库里多出来的文件")
        if problems:
            print("❌ 盛唐诗路包不可复现：")
            for item in problems:
                print(f"   - {item}")
            return 1
        print(f"✓ 盛唐诗路包可复现（{len(expected) - 1} 个包内文件逐字节一致）")
        return 0

    outputs = generate(PACKS_ROOT)
    total_bytes = sum(len(v) for k, v in outputs.items() if k.endswith(".json.gz"))
    print(f"✓ 已生成 2 号真实扩展包 {PACK_ID}：{len(outputs) - 2} 个压缩分片，共 {total_bytes} 字节")
    print(
        f"  - 事件 {len(EVENTS)} 条 · 人物关系 {len(RELATIONS)} 条 · "
        f"书影音/诗词 {len(RESOURCES)} 条 · 同期世界史 {len(WORLD_SYNC)} 条 · "
        f"包内新人物 {len(PERSONS)} 位（含 sameAs） · 脉络 {len(ARCS)} 段"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
