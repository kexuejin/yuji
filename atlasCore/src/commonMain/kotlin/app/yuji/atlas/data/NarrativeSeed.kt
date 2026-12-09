package app.yuji.atlas.data

import app.yuji.atlas.model.*
import kotlin.math.abs

/**
 * v0.3.0 第一版离线立体内容种子（归属 `own` 源 · GPL-3.0）。
 *
 * 定位：先以“6 大核心朝代兴衰 + 3 个高辨识度人物关系圈 + 精选书影音/成语 + 24 条同期世界史”
 * 跑通完全离线、无 Key 也好逛的探索闭环；后续同结构扩展包通过 `PackStore` 增量叠加。
 */
object NarrativeSeed {

    val dynastyArcs: Map<String, List<ArcStage>> = mapOf(
        "qin" to listOf(
            ArcStage(ArcStageKind.RISE, -356, -230, "商鞅变法与积蓄", policyZh = "废井田、奖军功、行县制", causeZh = "秦由西陲弱邦跃升为战国最强战争机器。", policyEn = "Abolished the old field system, rewarded military merit and set up counties.", causeEn = "Qin rose from a weak western frontier state to the strongest war machine of the Warring States."),
            ArcStage(ArcStageKind.PEAK, -230, -210, "横扫六合与大一统", policyZh = "郡县制、书同文、车同轨、筑驰道长城", causeZh = "终结五百年分裂，奠定两千年中央集权骨架。", policyEn = "Commanderies and counties, one script, one axle width, highways and long walls.", causeEn = "Ended five centuries of division and laid the framework of two millennia of centralized rule."),
            ArcStage(ArcStageKind.TURNING, -210, -209, "始皇崩逝与沙丘之变", policyZh = "严刑峻法、大兴土木", causeZh = "长期高强度徭役耗尽民力，胡亥即位后矛盾骤爆。", policyEn = "Harsh laws and massive construction projects.", causeEn = "Years of heavy corvée drained the people, and after Huhai took the throne the tensions exploded."),
            ArcStage(ArcStageKind.DECLINE, -209, -206, "陈胜吴广起义与秦亡", policyZh = "大泽乡揭竿、巨鹿之战", causeZh = "秦军主力覆灭，刘邦入关中，秦二世而亡。", policyEn = "The Dazexiang uprising and the battle of Julu.", causeEn = "The Qin field armies were destroyed, Liu Bang entered the passes, and the dynasty fell in its second reign."),
        ),
        "xihan" to listOf(
            ArcStage(ArcStageKind.RISE, -202, -180, "汉承秦制与休养生息", policyZh = "郡国并行、轻徭薄赋、对匈奴和亲", causeZh = "楚汉战后人口凋敝，只能以黄老无为积蓄元气。", policyEn = "Commanderies and kingdoms side by side, light taxes and corvée, marriage alliances with the Xiongnu.", causeEn = "After the Chu-Han war the population was exhausted, so the court could only recover through Daoist non-interference."),
            ArcStage(ArcStageKind.PEAK, -180, -87, "文景之治到汉武盛世", policyZh = "推恩令、盐铁官营、卫青霍去病北击匈奴、张骞通西域", causeZh = "七十年积蓄撑起战略由守转攻，河西四郡与丝路贯通。", policyEn = "The Tui'en decree, state monopolies on salt and iron, Wei Qing and Huo Qubing striking the Xiongnu, Zhang Qian opening the Western Regions.", causeEn = "Seventy years of accumulation let strategy shift from defence to attack, linking the Hexi commanderies with the Silk Road."),
            ArcStage(ArcStageKind.TURNING, -87, -49, "轮台罪己与昭宣中兴", policyZh = "止战息民、设西域都护府", causeZh = "连年用兵致财政紧张，昭宣及时收缩使国势回稳。", policyEn = "Halting the wars to rest the people and establishing the Protectorate of the Western Regions.", causeEn = "Constant warfare strained the treasury, and Zhaodi and Xuandi's timely retrenchment steadied the state."),
            ArcStage(ArcStageKind.DECLINE, -49, 8, "土地兼并与外戚专权", policyZh = "王氏外戚掌权、王莽改制", causeZh = "豪强兼并失控、流民四起，王莽代汉建新。", policyEn = "The Wang clan consorts in power and Wang Mang's reforms.", causeEn = "Runaway land concentration and mass displacement let Wang Mang usurp the Han and found the Xin."),
        ),
        "tang" to listOf(
            ArcStage(ArcStageKind.RISE, 618, 649, "太原起兵与贞观之治", policyZh = "三省六部、科举取士、均田租庸调", causeZh = "吸取隋亡教训，轻徭纳谏，迅速平定东突厥获尊天可汗。", policyEn = "The Three Departments and Six Ministries, recruitment by examination, the equal-field system and the zu-yong-diao tax.", causeEn = "Learning from Sui's collapse, the court taxed lightly and welcomed criticism, quickly defeating the Eastern Turks and earning the title Heavenly Khan."),
            ArcStage(ArcStageKind.PEAK, 649, 755, "武周延续与开元盛世", policyZh = "设安西/北庭都护府、开放胡汉交融", causeZh = "经济文化与诗歌达中古顶峰，长安成欧亚国际都会。", policyEn = "Protectorates at Anxi and Beiting, and open exchange between nomadic and Chinese society.", causeEn = "Economy, culture and poetry reached a medieval peak, and Chang'an became a Eurasian metropolis."),
            ArcStage(ArcStageKind.TURNING, 755, 763, "安史之乱", policyZh = "府兵制瓦解、边镇节度使坐大", causeZh = "外重内轻格局爆发内战，北方残破，盛唐戛然而止。", policyEn = "Collapse of the militia system and the rise of border commandery governors.", causeEn = "A structure heavy on the frontier and light at the centre erupted into civil war, devastating the north and ending the high Tang."),
            ArcStage(ArcStageKind.DECLINE, 763, 907, "藩镇割据与黄巢起义", policyZh = "两税法、宦官专权与牛李党争", causeZh = "中央财政与军权尽失，朱温篡唐开启五代十国。", policyEn = "The two-tax system, eunuch domination and the Niu-Li factional strife.", causeEn = "The centre lost both revenue and military power, and Zhu Wen's usurpation opened the Five Dynasties."),
        ),
        "beisong" to listOf(
            ArcStage(ArcStageKind.RISE, 960, 997, "陈桥兵变与收权息武", policyZh = "杯酒释兵权、重文轻武、强干弱枝", causeZh = "彻底根治唐末五代武将篡权痼疾，但埋下冗兵冗官伏笔。", policyEn = "The cup of wine that retired the generals, civil officials over soldiers, a strong centre with weak regions.", causeEn = "It cured the late Tang habit of generals seizing power, but planted the seeds of bloated armies and offices."),
            ArcStage(ArcStageKind.PEAK, 997, 1068, "澶渊之盟与仁宗盛治", policyZh = "岁币换百年和平、商税与市舶繁荣", causeZh = "科技、活字印刷、词学与城市商业空前繁荣。", policyEn = "Annual payments buying a century of peace, and booming commercial and maritime taxes.", causeEn = "Technology, movable-type printing, ci poetry and urban commerce flourished as never before."),
            ArcStage(ArcStageKind.TURNING, 1069, 1100, "王安石变法与新旧党争", policyZh = "青苗法、募役法、保甲法", causeZh = "改革意在富国强兵，却演变为激烈党争消耗朝政。", policyEn = "The green shoots loans, hired service and the baojia militia.", causeEn = "Reform aimed at wealth and military strength but turned into bitter factional strife that consumed the court."),
            ArcStage(ArcStageKind.DECLINE, 1100, 1127, "联金灭辽与靖康之变", policyZh = "花石纲、海陆盟约失算", causeZh = "金军南下破汴京，徽钦二帝被俘，北宋终结。", policyEn = "The Flower and Rock Network and a miscalculated alliance with the Jin.", causeEn = "Jin armies broke Kaifeng and carried off Huizong and Qinzong, ending the Northern Song."),
        ),
        "ming" to listOf(
            ArcStage(ArcStageKind.RISE, 1368, 1402, "驱逐蒙元与洪武建制", policyZh = "废丞相、设卫所与鱼鳞图册", causeZh = "恢复中原农耕秩序，皇权高度集中。", policyEn = "Abolishing the chancellery, establishing the guard system and compiling the fish-scale land registers.", causeEn = "It restored agrarian order in the Central Plains and concentrated imperial power."),
            ArcStage(ArcStageKind.PEAK, 1402, 1449, "永乐迁都与仁宣之治", policyZh = "郑和下西洋、修《永乐大典》、迁都北京", causeZh = "国力鼎盛、海上声威远播，内阁制度成型。", policyEn = "Zheng He's voyages, compiling the Yongle Encyclopedia, and moving the capital to Beijing.", causeEn = "National power peaked, maritime prestige spread far, and the Grand Secretariat took shape."),
            ArcStage(ArcStageKind.TURNING, 1449, 1582, "土木堡之变与张居正改革", policyZh = "一条鞭法、隆庆开关", causeZh = "北虏南倭交困，白银流入虽活络江南经济却难挽财政结构。", policyEn = "The single-whip tax reform and the opening of Longqing's maritime trade.", causeEn = "Beset by northern raiders and southern pirates, silver inflows revived the Jiangnan economy but could not fix the fiscal structure."),
            ArcStage(ArcStageKind.DECLINE, 1582, 1644, "党争、小冰期与内外交困", policyZh = "辽饷加派、萨尔浒之败", causeZh = "关外后金崛起叠加陕西大旱民变，李自成入京明亡。", policyEn = "Surcharges for the Liaodong campaigns and the defeat at Sarhu.", causeEn = "The rise of the Later Jin beyond the passes coincided with drought and revolt in Shaanxi; Li Zicheng took Beijing and the Ming fell."),
        ),
        "qing" to listOf(
            ArcStage(ArcStageKind.RISE, 1644, 1683, "入关定鼎与平定三藩", policyZh = "满汉并治、统一台湾", causeZh = "迅速稳定中原并接管明代行政体系。", policyEn = "Rule shared by Manchus and Chinese, and the unification of Taiwan.", causeEn = "It quickly stabilized the Central Plains and took over the Ming administrative system."),
            ArcStage(ArcStageKind.PEAK, 1683, 1796, "康乾盛世与疆域定型", policyZh = "摊丁入亩、改土归流、平定准噶尔与大小和卓", causeZh = "奠定现代中国基本版图，人口突破三亿。", policyEn = "Fixing the head tax into the land tax, replacing native chieftains with officials, and subduing the Dzungars.", causeEn = "It fixed the basic territory of modern China and the population passed three hundred million."),
            ArcStage(ArcStageKind.TURNING, 1796, 1840, "白莲教起义与闭关锁国", policyZh = "广州一口通商、文字狱", causeZh = "内部人地矛盾激化，外部恰逢西方工业革命，代差骤然拉开。", policyEn = "The single port at Guangzhou and literary inquisitions.", causeEn = "Population pressure on land intensified at home while the West industrialized, and the gap opened suddenly."),
            ArcStage(ArcStageKind.DECLINE, 1840, 1912, "鸦片战争到辛亥革命", policyZh = "洋务运动、戊戌变法、清末新政", causeZh = "列强冲击与制度改革滞后，清帝退位终结两千年帝制。", policyEn = "The Self-Strengthening Movement, the Hundred Days Reform and the late Qing New Policies.", causeEn = "Foreign pressure and lagging institutional reform ended with the abdication of the emperor and two thousand years of imperial rule."),
        ),
    )

    val relations: List<PersonRelation> = listOf(
        // 西汉武帝圈（对话高频案例）
        PersonRelation("rel_wq_hqb", "weiqing", "卫青", "huoqubing", "霍去病", RelationType.KIN, "舅甥", "Uncle / Nephew", "霍去病是卫青外甥，二人一稳一锐并称西汉帝国双璧。", anchorEventId = "xihan:-119"),
        PersonRelation("rel_wq_hwd", "weiqing", "卫青", "hanwudi", "汉武帝", RelationType.MONARCH, "君臣", "Emperor / General", "汉武帝破格提拔骑奴出身的卫青，开启战略反攻匈奴。", anchorEventId = "xihan:-127"),
        PersonRelation("rel_hwd_hqb", "hanwudi", "汉武帝", "huoqubing", "霍去病", RelationType.MENTOR, "亲手培养", "Mentor", "霍去病自幼长在武帝身边，接受最高规格皇室军事培养，21 岁封狼居胥。", anchorEventId = "xihan:-119"),
        PersonRelation("rel_wq_py", "weiqing", "卫青", "pingyang", "平阳公主", RelationType.KIN, "旧主/夫妻", "Patron / Spouse", "卫青早年在平阳公主府为骑奴，功成名就后尚平阳公主。", anchorEventId = "xihan:-127"),
        PersonRelation("rel_wq_wzf", "weiqing", "卫青", "weizifu", "卫子夫", RelationType.KIN, "姐弟", "Siblings", "卫子夫入宫为后，为卫青进入汉武帝视野打开关键大门。", anchorEventId = "xihan:-127"),
        PersonRelation("rel_wq_zq", "weiqing", "卫青", "zhangqian", "张骞", RelationType.ALLY, "同征匈奴", "Comrades", "张骞通西域归来后随卫青出征以军功封博望侯，军事与外交共同贯通丝路。", anchorEventId = "xihan:-127"),
        // 盛唐诗坛与安史圈
        PersonRelation("rel_lb_df", "libai", "李白", "dufu", "杜甫", RelationType.MENTOR, "忘年挚友", "Close Friends", "744 年洛阳初会，携手同游梁宋，成中国文学史最著名的双星相遇。", anchorEventId = "tang:744"),
        PersonRelation("rel_lb_gs", "libai", "李白", "gaoshi", "高适", RelationType.ALLY, "梁宋同游", "Friends", "与杜甫三人同游梁宋；安史之乱后政治立场分道，映照盛唐转折。", anchorEventId = "tang:744b"),
        PersonRelation("rel_df_gs", "dufu", "杜甫", "gaoshi", "高适", RelationType.ALLY, "患难旧交", "Friends", "安史乱后高适镇蜀，多次接济流寓成都草堂的杜甫。", anchorEventId = "tang:760"),
        PersonRelation("rel_lb_xz", "libai", "李白", "tangxuanzong", "唐玄宗", RelationType.MONARCH, "翰林供奉", "Emperor / Poet", "天宝初年李白供奉翰林，很快赐金放还，见证盛唐宫廷繁华与隐忧。"),
        PersonRelation("rel_xz_als", "tangxuanzong", "唐玄宗", "anlushan", "安禄山", RelationType.RIVAL, "宠臣反叛", "Rebellion", "玄宗兼任三镇节度使的过度放权，最终引爆 755 年安史之乱。", anchorEventId = "tang:755"),
        // 三国群雄圈
        PersonRelation("rel_lb_zgl", "liubei", "刘备", "zhugeliang", "诸葛亮", RelationType.MONARCH, "三顾茅庐", "Lord / Strategist", "隆中对定三分天下之策，托孤白帝城成君臣典范。", anchorEventId = "donghan:207"),
        PersonRelation("rel_lb_gy", "liubei", "刘备", "guanyu", "关羽", RelationType.ALLY, "生死结义", "Sworn Brothers", "追随刘备起兵镇守荆州，失荆州成蜀汉由盛转衰转折点。", anchorEventId = "donghan:219"),
        PersonRelation("rel_lb_cc", "liubei", "刘备", "caocao", "曹操", RelationType.RIVAL, "煮酒论英雄", "Rivals", "汉末乱世最大政治与军事对手，赤壁与汉中两战定鼎格局。", anchorEventId = "donghan:208"),
        PersonRelation("rel_zgl_zy", "zhugeliang", "诸葛亮", "zhouyu", "周瑜", RelationType.ALLY, "孙刘联军", "Allies / Rivals", "208 年联手促成赤壁大捷，奠定魏蜀吴三国鼎立基础。", anchorEventId = "donghan:208"),
    )

    val resources: List<MediaResource> = listOf(
        MediaResource("res_hexi", MediaKind.DOCUMENTARY, "《河西走廊》", "Hexi Corridor", "央视纪录频道", "第 1–2 集生动还原张骞出使与霍去病打通河西四郡，最适合配西汉疆域图观看。", dynastyKeys = listOf("xihan"), personKeys = listOf("huoqubing", "weiqing", "zhangqian", "hanwudi")),
        MediaResource("res_fljx", MediaKind.IDIOM, "封狼居胥", "Feng Langjuxu", "《史记》", "前 119 年霍去病漠北筑坛祭天，成为中国古代武将的最高荣誉象征。", dynastyKeys = listOf("xihan"), personKeys = listOf("huoqubing", "weiqing")),
        MediaResource("res_shiji_wq", MediaKind.BOOK, "《史记·卫将军骠骑列传》", "Shiji: Biographies of Wei Qing & Huo Qubing", "司马迁（公版古籍）", "司马迁亲历时代写就，把卫青的沉稳与霍去病的凌厉对比得淋漓尽致。", dynastyKeys = listOf("xihan"), personKeys = listOf("weiqing", "huoqubing", "hanwudi")),
        MediaResource("res_chang_an", MediaKind.ANIME, "《长安三万里》", "Chang'an", "追光动画", "以高适视角串联李白、杜甫与盛唐由极盛滑向安史之乱的命运洪流。", dynastyKeys = listOf("tang"), personKeys = listOf("libai", "dufu", "gaoshi", "tangxuanzong")),
        MediaResource("res_tang_poem", MediaKind.POETRY, "《行路难》《春望》对照读", "Li Bai & Du Fu Poems", "李白 / 杜甫（公版）", "一首写盛唐豪情与受挫，一首写安史之乱国破家亡，对照读尽盛衰落差。", dynastyKeys = listOf("tang"), personKeys = listOf("libai", "dufu")),
        MediaResource("res_zgtongshi", MediaKind.DOCUMENTARY, "《中国通史》百集纪录片", "General History of China", "CCTV-6 / 社科院", "按朝代梳理政治制度与兴衰逻辑，适合快速建立整体历史框架。", dynastyKeys = listOf("qin", "xihan", "tang", "beisong", "ming", "qing")),
        MediaResource("res_sanguozhi", MediaKind.BOOK, "《三国志》与《三国演义》对读", "Records of the Three Kingdoms", "陈寿 / 罗贯中（公版）", "对照正史与演义，看赤壁之战与荆州争夺背后的真实地理与战略考量。", dynastyKeys = listOf("sanguo"), personKeys = listOf("liubei", "zhugeliang", "caocao", "zhouyu", "guanyu")),
        MediaResource("res_sushi", MediaKind.DOCUMENTARY, "《苏东坡》纪录片", "Su Dongpo", "央视纪录频道", "顺着黄州、惠州、儋州贬谪行迹读懂北宋党争与士大夫精神世界。", dynastyKeys = listOf("beisong"), personKeys = listOf("sushi")),
    )

    val worldSyncEvents: List<WorldSyncEvent> = listOf(
        WorldSyncEvent("ws_334bce", -334, -323, WorldRegion.EUROPE, "亚历山大东征", "Conquests of Alexander the Great", "马其顿亚历山大横扫波斯帝国直抵印度河。", "战国商鞅变法后秦国正蓄势东出，欧亚西端已率先出现跨洲帝国。"),
        WorldSyncEvent("ws_218bce", -218, -201, WorldRegion.EUROPE, "第二次布匿战争", "Second Punic War", "汉尼拔翻越阿尔卑斯山，罗马最终击败迦太基称霸西地中海。", "中国正值秦亡与楚汉之争，欧亚两端同时经历决定格局的大决战。"),
        WorldSyncEvent("ws_119bce", -146, -100, WorldRegion.EUROPE, "罗马共和国控制地中海", "Roman Mediterranean Expansion", "罗马灭迦太基并吞希腊，由城邦迈向跨海帝国。", "西汉卫青霍去病打通河西走廊，东西两大帝国首次具备丝路贯通基础。"),
        WorldSyncEvent("ws_27bce", -27, 14, WorldRegion.EUROPE, "屋大维建立罗马帝国", "Founding of the Roman Empire", "罗马由共和制转入元首制，开启近两百年罗马和平。", "西汉进入衰落与王莽改制前夜，欧亚两大帝国进入不同周期。"),
        WorldSyncEvent("ws_220", 235, 284, WorldRegion.EUROPE, "罗马帝国三世纪危机", "Crisis of the Third Century", "罗马陷入内战、瘟疫与蛮族入侵，帝国一度分裂。", "中国恰逢三国鼎立与西晋短暂统一，欧亚同步面临大帝国分裂潮。"),
        WorldSyncEvent("ws_476", 476, null, WorldRegion.EUROPE, "西罗马帝国灭亡", "Fall of the Western Roman Empire", "西欧进入长达千年的封建割据中世纪。", "中国处于南北朝分裂期，但百年后隋唐即重归大一统，路径截然不同。"),
        WorldSyncEvent("ws_632", 632, 661, WorldRegion.MIDDLE_EAST, "阿拉伯帝国迅速扩张", "Early Muslim Conquests", "阿拉伯骑兵灭波斯萨珊王朝、夺取东罗马叙利亚与埃及。", "唐太宗贞观之治平定东突厥，欧亚大陆东西两端同时崛起两大超级帝国。"),
        WorldSyncEvent("ws_750", 750, 751, WorldRegion.MIDDLE_EAST, "阿拔斯王朝建立与怛罗斯之战", "Abbasid Caliphate & Talas", "巴格达黄金时代开启，中国造纸术经中亚西传。", "盛唐繁华顶点之际，四年后安史之乱爆发，世界重心开始微妙东移西转。"),
        WorldSyncEvent("ws_1095", 1095, 1099, WorldRegion.MIDDLE_EAST, "第一次十字军东征", "First Crusade", "西欧骑士东征耶路撒冷，重新打通地中海贸易与知识交流。", "北宋正值新旧党争尾声，商业与城市规模远超同期西欧。"),
        WorldSyncEvent("ws_1215", 1215, null, WorldRegion.EUROPE, "英国《大宪章》签署", "Magna Carta", "英王被迫承认王权受法律与贵族议会限制。", "蒙古铁骑正横扫金国中都，欧亚政治演进分出两条截然不同的路线。"),
        WorldSyncEvent("ws_1347", 1347, 1353, WorldRegion.EUROPE, "欧洲黑死病大流行", "The Black Death", "欧洲人口锐减近三分之一，反而加速农奴制瓦解与文艺复兴萌芽。", "元末红巾军起义爆发，十余年后朱元璋建立明朝。"),
        WorldSyncEvent("ws_1453", 1453, null, WorldRegion.MIDDLE_EAST, "君士坦丁堡陷落", "Fall of Constantinople", "奥斯曼帝国灭拜占庭并阻断传统陆上商路，倒逼欧洲寻找新航路。", "明朝刚历土木堡之变由攻转守，此后逐步海禁收缩。"),
        WorldSyncEvent("ws_1492", 1492, null, WorldRegion.AMERICAS, "哥伦布抵达美洲", "Columbus Reaches the Americas", "大航海与全球白银、作物（玉米/番薯）大交换正式开启。", "明孝宗弘治中兴正稳守内陆，大航海带来的白银与高产作物将深刻改变明清。"),
        WorldSyncEvent("ws_1517", 1517, null, WorldRegion.EUROPE, "马丁·路德宗教改革", "Protestant Reformation", "打破教会思想垄断，印刷术推动欧洲近代民族国家与科学兴起。", "明武宗正德年间，王阳明心学正在江南兴起。"),
        WorldSyncEvent("ws_1642", 1642, 1688, WorldRegion.EUROPE, "英国资产阶级革命与《权利法案》", "English Revolution & Bill of Rights", "确立君主立宪与议会主权，牛顿发表《自然哲学的数学原理》。", "明清易代、康熙平三藩收台湾，中国皇权走向顶峰而英国走向宪政与科学革命。"),
        WorldSyncEvent("ws_1776", 1776, null, WorldRegion.GLOBAL, "瓦特蒸汽机商用 & 美国《独立宣言》", "Watt Steam Engine & US Independence", "英国第一次工业革命全面提速，亚当·斯密发表《国富论》，美国宣告独立。", "清朝乾隆盛世疆域极盛却实行闭关一口通商，中西百年大分流由此拉开。"),
        WorldSyncEvent("ws_1789", 1789, null, WorldRegion.EUROPE, "法国大革命爆发", "French Revolution", "《人权宣言》震撼欧洲旧封建秩序。", "乾隆八旬万寿盛典刚过，白莲教起义已近在眼前。"),
        WorldSyncEvent("ws_1848", 1848, null, WorldRegion.EUROPE, "欧洲 1848 年革命与《共产党宣言》", "Revolutions of 1848", "工业化与民族主义浪潮席卷欧洲大陆。", "清廷鸦片战争战败不久，太平天国运动即将席卷半壁江山。"),
        WorldSyncEvent("ws_1868", 1868, null, WorldRegion.GLOBAL, "日本明治维新", "Meiji Restoration", "日本全面推行殖产兴业、废藩置县与近代宪政改革。", "清廷同治年间洋务运动起步，中日改革深度差异在二十余年后甲午一战见分晓。"),
        WorldSyncEvent("ws_1914", 1914, 1918, WorldRegion.GLOBAL, "第一次世界大战", "World War I", "欧洲列强元气大伤，俄国十月革命爆发，全球旧帝国体系瓦解。", "民国初年军阀混战，巴黎和会外交失利直接引爆 1919 年五四运动。"),
        WorldSyncEvent("ws_1939", 1939, 1945, WorldRegion.GLOBAL, "第二次世界大战", "World War II", "世界反法西斯同盟最终胜利，联合国成立。", "中国历经十四年艰苦抗战赢得胜利，成为战后国际秩序重要缔造国。"),
    )
}

/** 外部扩展包叠加到 [NarrativeStore] 的立体内容层（携带包优先级、合并语义与声明式导游提示）。 */
data class NarrativeOverlay(
    val relations: List<PersonRelation> = emptyList(),
    val resources: List<MediaResource> = emptyList(),
    val worldSync: List<WorldSyncEvent> = emptyList(),
    val arcs: List<PackArcEntry> = emptyList(),
    val themes: List<PackTheme> = emptyList(),
    val guideHints: Map<String, List<String>> = emptyMap(),
    val mergeMode: app.yuji.atlas.core.pack.MergeMode = app.yuji.atlas.core.pack.MergeMode.OVERLAY,
    val priority: Int = 20,
    /** ERRATA 是最终纠错层：无论 priority 多低都必须最后合并。 */
    val errata: Boolean = false,
)

/**
 * 实例化的离线立体内容检索索引（由 [AtlasRepository.narrative] 持有，避免多实例/测试间串状态）。
 * 统一复用 `ContentMerge.mergeById`，与事件层合并语义完全一致。
 */
class NarrativeStore {
    private var installedOverlays: List<NarrativeOverlay> = emptyList()

    /** 每次装卸扩展包递增，供 UI 感知变更。 */
    var revision: Int = 0
        private set

    fun installPackOverlays(overlays: List<NarrativeOverlay>) {
        // 先按 priority，再把 ERRATA 整体挪到最后：协议里 ERRATA=10 < CONTENT=20，
        // 只按 priority 排序会让纠错层先被内容层覆盖掉。
        installedOverlays = overlays.sortedWith(compareBy({ if (it.errata) 1 else 0 }, { it.priority }))
        revision++
    }

    fun clearPackOverlays() {
        installedOverlays = emptyList()
        revision++
    }

    fun allRelations(): List<PersonRelation> =
        installedOverlays.fold(NarrativeSeed.relations) { acc, ov ->
            if (ov.relations.isEmpty()) acc
            else app.yuji.atlas.core.pack.ContentMerge.mergeById(acc, ov.relations, ov.mergeMode) { it.id }
        }

    /** 获取全部已装扩展包的专题视角入口（THEMES 维度）。 */
    fun themes(): List<PackTheme> =
        installedOverlays.fold(emptyList()) { acc, ov ->
            if (ov.themes.isEmpty()) acc
            else app.yuji.atlas.core.pack.ContentMerge.mergeById(acc, ov.themes, ov.mergeMode) { it.id }
        }

    private fun allResources(): List<MediaResource> =
        installedOverlays.fold(NarrativeSeed.resources) { acc, ov ->
            if (ov.resources.isEmpty()) acc
            else app.yuji.atlas.core.pack.ContentMerge.mergeById(acc, ov.resources, ov.mergeMode) { it.id }
        }

    private fun allWorldSync(): List<WorldSyncEvent> =
        installedOverlays.fold(NarrativeSeed.worldSyncEvents) { acc, ov ->
            if (ov.worldSync.isEmpty()) acc
            else app.yuji.atlas.core.pack.ContentMerge.mergeById(acc, ov.worldSync, ov.mergeMode) { it.id }
        }

    /** 收集所有已装包对指定朝代（含全域 `*` 专题包）注入的声明式导游提示。 */
    fun guideHintsFor(dynastyKey: String): List<String> {
        val key = dynastyKey.lowercase()
        val out = mutableListOf<String>()
        for (ov in installedOverlays) {
            ov.guideHints["*"]?.let { out += it }
            if (key.isNotBlank()) {
                ov.guideHints.entries
                    .filter { it.key.equals(key, ignoreCase = true) }
                    .forEach { out += it.value }
            }
        }
        return out.distinct()
    }

    fun arcForPolity(polityKey: String, polityZh: String = ""): List<ArcStage> {
        val norm = polityKey.lowercase()
        val canonicalKey = when {
            norm in NarrativeSeed.dynastyArcs -> norm
            norm == "qin" || polityZh == "秦" || polityZh == "秦朝" -> "qin"
            norm == "xihan" || norm == "han" || polityZh.contains("西汉") || polityZh == "汉" || polityZh == "汉朝" -> "xihan"
            norm == "tang" || polityZh == "唐" || polityZh == "唐朝" || polityZh == "大唐" -> "tang"
            norm == "beisong" || norm == "song" || polityZh.contains("北宋") || polityZh == "宋" || polityZh == "宋朝" -> "beisong"
            norm == "ming" || polityZh == "明" || polityZh == "明朝" || polityZh == "大明" -> "ming"
            norm == "qing" || polityZh == "清" || polityZh == "清朝" || polityZh == "大清" -> "qing"
            else -> norm
        }
        val base = NarrativeSeed.dynastyArcs[canonicalKey].orEmpty().mapIndexed { i, stage ->
            PackArcEntry(
                id = "seed_${canonicalKey}_${stage.stage.name.lowercase()}_$i",
                dynastyKey = canonicalKey,
                stage = stage.stage,
                fromYear = stage.fromYear,
                toYear = stage.toYear,
                titleZh = stage.titleZh,
                titleEn = stage.titleEn,
                policyZh = stage.policyZh,
                policyEn = stage.policyEn,
                causeZh = stage.causeZh,
                causeEn = stage.causeEn,
                eventIds = stage.eventIds,
            )
        }
        val merged = installedOverlays.fold(base) { acc, ov ->
            val extra = ov.arcs.filter {
                it.dynastyKey.equals(canonicalKey, ignoreCase = true) ||
                    it.dynastyKey.equals(norm, ignoreCase = true)
            }
            if (extra.isEmpty()) acc else extra
        }
        return merged.sortedBy { it.stage.ordinal }.map { it.toArcStage() }
    }

    /**
     * 获取与某人物直接相连的关系边（最多返回 [maxNodes] 个唯一节点，防止手机窄屏拥挤）。
     */
    fun relationsForPerson(personKey: String, personZh: String = "", maxNodes: Int = 8): List<PersonRelation> {
        val key = personKey.lowercase()
        val pool = allRelations()
        val direct = pool.filter {
            it.fromKey.equals(key, ignoreCase = true) ||
                it.toKey.equals(key, ignoreCase = true) ||
                (personZh.isNotBlank() && (it.fromZh == personZh || it.toZh == personZh))
        }
        if (direct.isEmpty()) return emptyList()

        val directKeys = direct.flatMap { listOf(it.fromKey, it.toKey) }.toSet()
        val expanded = pool.filter { it.fromKey in directKeys || it.toKey in directKeys }
        val keptNodes = mutableSetOf<String>()
        val result = mutableListOf<PersonRelation>()
        for (edge in (direct + expanded).distinctBy { it.id }) {
            val nextNodes = keptNodes + edge.fromKey + edge.toKey
            if (nextNodes.size <= maxNodes) {
                keptNodes.addAll(listOf(edge.fromKey, edge.toKey))
                result += edge
            }
        }
        return result
    }

    fun resourcesFor(dynastyKey: String = "", personKey: String = ""): List<MediaResource> {
        val d = dynastyKey.lowercase()
        val p = personKey.lowercase()
        return allResources().filter { r ->
            (p.isNotBlank() && r.personKeys.any { it.equals(p, ignoreCase = true) }) ||
                (d.isNotBlank() && r.dynastyKeys.any { d.contains(it) || it.contains(d) })
        }
    }

    /**
     * 查找当前年份的同期世界史节点：
     * 先匹配 ±25 年内（或落在 `[fromYear, endYear]` 区间内）；无命中自动放宽至 ±50 年；
     * 仍无命中返回空列表，由 UI 隐藏胶囊而非展示空壳。
     */
    fun worldSyncForYear(year: Int, maxCount: Int = 2): List<WorldSyncEvent> {
        fun distance(e: WorldSyncEvent): Int {
            val end = e.endYear ?: e.fromYear
            return when {
                year in e.fromYear..end -> 0
                year < e.fromYear -> e.fromYear - year
                else -> year - end
            }
        }
        val sorted = allWorldSync()
            .map { it to distance(it) }
            .sortedBy { it.second }

        val tight = sorted.filter { it.second <= 25 }.take(maxCount).map { it.first }
        if (tight.isNotEmpty()) return tight
        return sorted.filter { it.second <= 50 }.take(maxCount).map { it.first }
    }
}


