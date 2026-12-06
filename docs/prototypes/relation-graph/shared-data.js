/* 禹迹 · 人物关系卡三方向原型共享真实数据与宣纸主题（零外部依赖，file:// 直接可用） */
window.YUJI_PROTO = (function () {
  const TYPE_META = {
    KIN:     { label: "亲属", color: "#A83B24", bg: "rgba(168, 59, 36, 0.10)", dash: "" },
    MONARCH: { label: "君臣", color: "#B08D3F", bg: "rgba(176, 141, 63, 0.14)", dash: "" },
    MENTOR:  { label: "师友", color: "#4A7C59", bg: "rgba(74, 124, 89, 0.12)", dash: "" },
    ALLY:    { label: "同盟", color: "#5B7F96", bg: "rgba(91, 127, 150, 0.12)", dash: "" },
    RIVAL:   { label: "对手", color: "#6B6155", bg: "rgba(107, 97, 85, 0.14)", dash: "5,4" },
    DERIVED: { label: "同历史事（派生）", color: "#8A7E6C", bg: "rgba(138, 126, 108, 0.14)", dash: "2,4", isDerived: true },
  };

  function fmtYear(y) {
    return y < 0 ? `前 ${-y} 年` : `${y} 年`;
  }

  const CIRCLES = {
    weiqing: {
      id: "weiqing",
      tabLabel: "西汉 · 卫青",
      dynasty: "西汉 · 元朔至元狩年间",
      center: "weiqing",
      yearRange: [-145, -100],
      persons: {
        hanwudi: {
          key: "hanwudi", name: "汉武帝", courtesy: "刘彻", span: [-156, -87], role: "汉武大帝", tier: 0,
          bio: "西汉第七位皇帝，破格提拔卫青、霍去病，派遣张骞出使西域，开启帝国反击匈奴与贯通丝路的大时代。",
          stops: ["前 141 长安即位", "前 127 收复河套", "前 119 漠北决战"],
        },
        weizifu: {
          key: "weizifu", name: "卫子夫", courtesy: "孝武卫皇后", span: [-155, -91], role: "皇后", tier: 0,
          bio: "平阳公主府歌者入宫，立为皇后三十八年。卫氏一门因此走入西汉权力核心，与卫青姐弟相互扶持。",
          stops: ["前 139 入建章宫", "前 128 册立皇后"],
        },
        weiqing: {
          key: "weiqing", name: "卫青", courtesy: "仲卿", span: [-150, -106], role: "大司马大将军", tier: 1,
          bio: "出身平阳公主府骑奴，七出匈奴未尝败绩，与外甥霍去病并称帝国双璧，治军严整而谦退。",
          stops: ["前 129 奇袭龙城", "前 127 收复河套", "前 119 漠北破单于"],
        },
        pingyang: {
          key: "pingyang", name: "平阳公主", courtesy: "阳信长公主", span: [-154, -105], role: "长公主", tier: 1,
          bio: "汉景帝长女、汉武帝之姐。早年举荐卫子夫入宫，卫青为大将军后二人结为连理，旧主终成夫妻。",
          stops: ["前 139 荐卫子夫", "前 120 尚大将军卫青"],
        },
        huoqubing: {
          key: "huoqubing", name: "霍去病", courtesy: "冠军侯", span: [-140, -117], role: "骠骑将军", tier: 2,
          bio: "卫青外甥，十八岁率八百轻骑千里奔袭，二十一岁封狼居胥，以闪电战彻底打穿河西走廊。",
          stops: ["前 123 封冠军侯", "前 121 河西大捷", "前 119 封狼居胥"],
        },
        zhangqian: {
          key: "zhangqian", name: "张骞", courtesy: "博望侯", span: [-164, -114], role: "丝路凿空者", tier: 2,
          bio: "两度奉汉武帝命出使西域，归来后随卫青出征匈奴，以熟悉水草地形之功封博望侯。",
          stops: ["前 138 出使西域", "前 126 归抵长安", "前 123 随卫青出塞"],
        },
      },
      events: {
        ev_hexizoulang: {
          id: "ev_hexizoulang", year: -121, title: "河西之战与置四郡", place: "凉州（今甘肃武威）", coord: "102.6°E, 37.9°N",
          summary: "霍去病两出陇西与居延，大破浑邪、休屠王，西汉由此打通河西走廊并陆续设武威、张掖、酒泉、敦煌四郡。",
          source: "《史记·卫将军骠骑列传》",
        },
        ev_mobei: {
          id: "ev_mobei", year: -119, title: "漠北决战 · 封狼居胥", place: "漠北（今蒙古杭爱山以东）", coord: "105.0°E, 46.8°N",
          summary: "卫青、霍去病分兵十万深入漠北两千余里，卫青击败伊稚斜单于，霍去病封狼居胥山、禅于姑衍，匈奴远遁。",
          source: "《汉书·武帝纪》",
        },
        ev_hetao: {
          id: "ev_hetao", year: -127, title: "收复河套 · 筑朔方城", place: "朔方（今内蒙古杭锦旗）", coord: "108.7°E, 39.8°N",
          summary: "卫青出云中横扫陇西，收复河南地（河套），汉武帝建朔方郡，解除匈奴直逼长安的近郊威胁。",
          source: "《史记·匈奴列传》",
        },
        ev_xiyu: {
          id: "ev_xiyu", year: -138, title: "张骞凿空西域与随军出塞", place: "长安 → 河西 → 大月氏", coord: "108.9°E, 34.3°N",
          summary: "张骞十三年持节不屈归汉，后以校尉随卫青大军出定襄，辨识西域与漠北水草地理，获封博望侯。",
          source: "《史记·大宛列传》",
        },
      },
      relations: [
        { id: "rel_wq_hqb", from: "weiqing", to: "huoqubing", type: "KIN", label: "舅甥", anchorEventId: "ev_mobei", note: "霍去病是卫青外甥，二人一稳一锐并称西汉帝国双璧，于前 119 年分路出击漠北。" },
        { id: "rel_wq_hwd", from: "hanwudi", to: "weiqing", type: "MONARCH", label: "君臣", anchorEventId: "ev_hetao", note: "汉武帝破格提拔骑奴出身的卫青为主帅，前 127 年收复河套开启战略反攻。" },
        { id: "rel_hwd_hqb", from: "hanwudi", to: "huoqubing", type: "MENTOR", label: "亲手培养", anchorEventId: "ev_hexizoulang", note: "霍去病自幼长在武帝身边，接受最高规格军事培养，21 岁封狼居胥。" },
        { id: "rel_wq_py", from: "pingyang", to: "weiqing", type: "KIN", label: "旧主/夫妻", anchorEventId: "ev_hetao", note: "卫青早年在平阳公主府为骑奴，功成名就后尚平阳公主，成为汉代少见的佳话。" },
        { id: "rel_wq_wzf", from: "weizifu", to: "weiqing", type: "KIN", label: "姐弟", anchorEventId: "ev_hetao", note: "卫子夫入宫为后，为卫青进入汉武帝视野打开关键大门，卫青亦以战功稳固外戚声望。" },
        { id: "rel_wq_zq", from: "weiqing", to: "zhangqian", type: "ALLY", label: "同征匈奴", anchorEventId: "ev_xiyu", note: "张骞通西域归来后随卫青出征以军功封博望侯，军事与外交共同贯通丝路。" },
      ],
      derivedRelations: [
        { id: "der_hwd_zq", from: "hanwudi", to: "zhangqian", type: "DERIVED", isDerived: true, label: "同历·凿空西域", anchorEventId: "ev_xiyu", note: "派生自史料共现：前 138 年汉武帝派遣张骞出使西域，十三年后归报长安。" },
        { id: "der_wzf_py", from: "weizifu", to: "pingyang", type: "DERIVED", isDerived: true, label: "同历·平阳荐入宫", anchorEventId: "ev_hetao", note: "派生自史料共现：卫子夫出自平阳公主府歌者，举荐入宫后共维卫氏门庭。" },
      ],
      storylines: [
        { key: "hanwudi", y: 0, points: [[-145, 0], [-138, 0.3], [-127, 0.2], [-119, 0.2], [-100, 0]] },
        { key: "weizifu", y: 1, points: [[-145, 1], [-138, 1], [-127, 1], [-119, 1.3], [-100, 1]] },
        { key: "weiqing", y: 2, points: [[-145, 2], [-138, 2.2], [-127, 1.8], [-119, 1.8], [-100, 2]] },
        { key: "pingyang", y: 3, points: [[-145, 3], [-138, 3], [-127, 2.7], [-119, 3], [-100, 3]] },
        { key: "huoqubing", y: 4, points: [[-140, 4], [-127, 4], [-121, 3.2], [-119, 2.5], [-117, 4]] },
        { key: "zhangqian", y: 5, points: [[-145, 5], [-138, 2.8], [-127, 4.5], [-119, 5], [-114, 5]] },
      ],
      intersections: [
        { eventId: "ev_xiyu", year: -138, yRatio: 0.45, persons: ["hanwudi", "zhangqian", "weiqing"], label: "凿空西域 · 同塞并进" },
        { eventId: "ev_hetao", year: -127, yRatio: 0.30, persons: ["hanwudi", "weiqing", "weizifu", "pingyang"], label: "收复河套 · 卫氏鼎盛" },
        { eventId: "ev_hexizoulang", year: -121, yRatio: 0.65, persons: ["hanwudi", "huoqubing"], label: "河西大捷 · 贯通走廊" },
        { eventId: "ev_mobei", year: -119, yRatio: 0.42, persons: ["hanwudi", "weiqing", "huoqubing"], label: "漠北决战 · 封狼居胥" },
      ],
      narrative: [
        { type: "text", text: "建元初年，平阳侯府歌者" },
        { type: "person", key: "weizifu" },
        { type: "text", text: "蒙" },
        { type: "person", key: "hanwudi" },
        { type: "text", text: "宠幸入宫，其弟" },
        { type: "person", key: "weiqing" },
        { type: "text", text: "亦自" },
        { type: "person", key: "pingyang" },
        { type: "text", text: "府骑奴破格拜将。元朔二年（前 127 年）" },
        { type: "event", id: "ev_hetao", relId: "rel_wq_hwd" },
        { type: "text", text: "一役奠定反攻之基；同年归汉的" },
        { type: "person", key: "zhangqian" },
        { type: "text", text: "曾随大军出塞，与" },
        { type: "person", key: "weiqing" },
        { type: "text", text: "配合打通" },
        { type: "event", id: "ev_xiyu", relId: "rel_wq_zq" },
        { type: "text", text: "。随后外甥" },
        { type: "person", key: "huoqubing" },
        { type: "text", text: "崛起，经" },
        { type: "event", id: "ev_hexizoulang", relId: "rel_hwd_hqb" },
        { type: "text", text: "后再与舅父于" },
        { type: "event", id: "ev_mobei", relId: "rel_wq_hqb" },
        { type: "text", text: "分兵破敌，成就大汉双璧。" },
      ],
    },

    libai: {
      id: "libai",
      tabLabel: "盛唐 · 李白",
      dynasty: "唐 · 开元至宝应年间",
      center: "libai",
      yearRange: [738, 765],
      persons: {
        tangxuanzong: {
          key: "tangxuanzong", name: "唐玄宗", courtesy: "李隆基", span: [685, 762], role: "开元天子", tier: 0,
          bio: "开创开元盛世，天宝初召李白入翰林；晚年深居倦政、兼授安禄山三镇节度使，终致渔阳鼙鼓。",
          stops: ["713 开元之治", "742 召李白入翰林", "756 马嵬幸蜀"],
        },
        anlushan: {
          key: "anlushan", name: "安禄山", courtesy: "燕帝", span: [703, 757], role: "三镇节度使", tier: 0,
          bio: "深得玄宗恩宠而手握范阳、平卢、河东重兵，755 年起兵反叛，直接将盛唐拖入八年战火。",
          stops: ["751 兼领三镇", "755 范阳起兵", "756 攻入长安"],
        },
        libai: {
          key: "libai", name: "李白", courtesy: "太白 · 诗仙", span: [701, 762], role: "翰林供奉", tier: 1,
          bio: "盛唐浪漫主义高峰。742 年奉诏入京供奉翰林，赐金放还后在洛阳遇杜甫、高适，乱后因永王幕府获罪流放夜郎。",
          stops: ["742 供奉翰林", "744 洛阳初遇杜甫", "757 流放夜郎"],
        },
        dufu: {
          key: "dufu", name: "杜甫", courtesy: "子美 · 诗圣", span: [712, 770], role: "左拾遗", tier: 2,
          bio: "青年漫游齐赵，与李白、高适梁宋同游成为一生高光；安史之乱后流寓成都草堂，以沉郁诗史记录盛衰。",
          stops: ["744 洛阳遇李白", "755 赴长安", "760 筑成都草堂"],
        },
        gaoshi: {
          key: "gaoshi", name: "高适", courtesy: "达夫", span: [704, 765], role: "剑南西川节度使", tier: 2,
          bio: "盛唐边塞诗人中罕见跻身封疆大吏者。乱前与李白、杜甫梁宋醉酒登台，乱后镇蜀多次接济落魄杜甫。",
          stops: ["744 梁宋同游", "756 拜淮南节度", "760 镇蜀助杜甫"],
        },
      },
      events: {
        ev_hanlin: {
          id: "ev_hanlin", year: 742, title: "李白奉诏供奉翰林", place: "长安（今西安）", coord: "108.9°E, 34.3°N",
          summary: "贺知章荐李白于唐玄宗，沉香亭写《清平调》，然终因不谐权贵而赐金放还。",
          source: "《旧唐书·李白传》",
        },
        ev_luoyang_meet: {
          id: "ev_luoyang_meet", year: 744, title: "洛阳初遇与梁宋同游", place: "洛阳 → 汴州（开封）", coord: "112.5°E, 34.6°N",
          summary: "李白、杜甫、高适三人在洛阳与梁宋登吹台饮酒怀古，留下盛唐诗坛最璀璨的一次聚首。",
          source: "《新唐书·文艺传》",
        },
        ev_anshi: {
          id: "ev_anshi", year: 755, title: "安史之乱爆发", place: "范阳（今北京）→ 洛阳 → 长安", coord: "116.4°E, 39.9°N",
          summary: "安禄山兼领三镇起兵反唐，两京先后陷落，玄宗奔蜀，三位诗人的命运从此彻底分岔。",
          source: "《资治通鉴·唐纪》",
        },
        ev_caotang: {
          id: "ev_caotang", year: 760, title: "高适镇蜀 · 成都草堂相济", place: "成都（今四川成都）", coord: "104.1°E, 30.7°N",
          summary: "战乱流离中，时任彭州、蜀州刺史的高适屡次资助杜甫建浣花草堂，续写患难旧交。",
          source: "杜甫《酬高使君相赠》",
        },
      },
      relations: [
        { id: "rel_lb_df", from: "libai", to: "dufu", type: "MENTOR", label: "忘年挚友", anchorEventId: "ev_luoyang_meet", note: "744 年洛阳初会，携手同游梁宋，杜甫终生怀念「醉眠秋共被，携手日同行」。" },
        { id: "rel_lb_gs", from: "libai", to: "gaoshi", type: "ALLY", label: "梁宋同游", anchorEventId: "ev_luoyang_meet", note: "与杜甫三人同登吹台；安史之乱后李白入永王幕，高适效忠肃宗，立场一度分道。" },
        { id: "rel_df_gs", from: "dufu", to: "gaoshi", type: "ALLY", label: "患难旧交", anchorEventId: "ev_caotang", note: "安史乱后高适镇蜀，多次以俸禄与诗书接济流寓成都草堂的杜甫。" },
        { id: "rel_lb_xz", from: "tangxuanzong", to: "libai", type: "MONARCH", label: "翰林供奉", anchorEventId: "ev_hanlin", note: "天宝初年玄宗召李白供奉翰林，很快赐金放还，见证盛唐宫廷繁华与隐忧。" },
        { id: "rel_xz_als", from: "tangxuanzong", to: "anlushan", type: "RIVAL", label: "宠臣反叛", anchorEventId: "ev_anshi", note: "玄宗兼授安禄山三镇节度使的过度放权，终在 755 年引爆安史之乱。" },
      ],
      derivedRelations: [
        { id: "der_df_als", from: "dufu", to: "anlushan", type: "DERIVED", isDerived: true, label: "同历·安史陷两京", anchorEventId: "ev_anshi", note: "派生自史料共现：755 年安史之乱爆发后杜甫陷贼中长安，写下《春望》《哀江头》。" },
      ],
      storylines: [
        { key: "tangxuanzong", y: 0, points: [[738, 0], [742, 0.3], [744, 0], [755, 0.2], [762, 0]] },
        { key: "anlushan", y: 1, points: [[738, 1], [744, 1], [755, 0.7], [757, 1]] },
        { key: "libai", y: 2, points: [[738, 2], [742, 1.2], [744, 2.2], [755, 2.5], [762, 2.8]] },
        { key: "dufu", y: 3, points: [[738, 3], [744, 2.6], [755, 3.0], [760, 3.3], [765, 3.2]] },
        { key: "gaoshi", y: 4, points: [[738, 4], [744, 3.0], [755, 3.8], [760, 3.7], [765, 4]] },
      ],
      intersections: [
        { eventId: "ev_hanlin", year: 742, yRatio: 0.22, persons: ["tangxuanzong", "libai"], label: "供奉翰林 · 赐金放还" },
        { eventId: "ev_luoyang_meet", year: 744, yRatio: 0.56, persons: ["libai", "dufu", "gaoshi"], label: "洛阳梁宋 · 诗坛双星会" },
        { eventId: "ev_anshi", year: 755, yRatio: 0.16, persons: ["tangxuanzong", "anlushan"], label: "安史之乱 · 盛唐转折" },
        { eventId: "ev_caotang", year: 760, yRatio: 0.78, persons: ["dufu", "gaoshi"], label: "成都草堂 · 患难相济" },
      ],
      narrative: [
        { type: "text", text: "天宝元年，" },
        { type: "person", key: "tangxuanzong" },
        { type: "text", text: "召" },
        { type: "person", key: "libai" },
        { type: "text", text: "入京，" },
        { type: "event", id: "ev_hanlin", relId: "rel_lb_xz" },
        { type: "text", text: "却终难施抱负。放还之后，他在" },
        { type: "event", id: "ev_luoyang_meet", relId: "rel_lb_df" },
        { type: "text", text: "与" },
        { type: "person", key: "dufu" },
        { type: "text", text: "、" },
        { type: "person", key: "gaoshi" },
        { type: "text", text: "醉酒论诗，成为盛唐绝唱。然天宝十四载" },
        { type: "person", key: "anlushan" },
        { type: "text", text: "发动" },
        { type: "event", id: "ev_anshi", relId: "rel_xz_als" },
        { type: "text", text: "，三人从此各奔东西；直至乱中" },
        { type: "person", key: "gaoshi" },
        { type: "text", text: "镇蜀，仍于" },
        { type: "event", id: "ev_caotang", relId: "rel_df_gs" },
        { type: "text", text: "屡屡相救" },
        { type: "person", key: "dufu" },
        { type: "text", text: "。" },
      ],
    },

    liubei: {
      id: "liubei",
      tabLabel: "三国 · 刘备",
      dynasty: "汉末三国 · 建安至章武年间",
      center: "liubei",
      yearRange: [200, 226],
      persons: {
        caocao: {
          key: "caocao", name: "曹操", courtesy: "孟德", span: [155, 220], role: "魏武帝", tier: 0,
          bio: "统一北方、挟天子以令诸侯的军事家与政治家，既是刘备生平最大对手，亦曾「青梅煮酒」叹其英雄。",
          stops: ["200 官渡之战", "208 南下赤壁", "219 汉中失利"],
        },
        liubei: {
          key: "liubei", name: "刘备", courtesy: "玄德 · 蜀汉昭烈帝", span: [161, 223], role: "汉室宗亲", tier: 1,
          bio: "半生颠沛仍以「弘毅宽厚」收揽人心，三顾茅庐得诸葛亮、联合孙权破曹于赤壁，终成巴蜀帝业。",
          stops: ["207 三顾茅庐", "208 赤壁联孙", "223 白帝城托孤"],
        },
        guanyu: {
          key: "guanyu", name: "关羽", courtesy: "云长", span: [160, 220], role: "前将军 · 镇守荆州", tier: 1,
          bio: "追随刘备三十余年恩若兄弟，219 年威震华夏却因荆州失守败走麦城，成为蜀汉国运转折点。",
          stops: ["208 随军赤壁", "214 镇守荆州", "219 威震华夏"],
        },
        zhugeliang: {
          key: "zhugeliang", name: "诸葛亮", courtesy: "孔明 · 武侯", span: [181, 234], role: "丞相", tier: 2,
          bio: "隆中对擘画「跨有荆益、联吴抗曹」蓝图，白帝城受托后鞠躬尽瘁，撑起蜀汉半壁山河。",
          stops: ["207 隆中对", "208 出使江东", "223 白帝受诏"],
        },
        zhouyu: {
          key: "zhouyu", name: "周瑜", courtesy: "公瑾", span: [175, 210], role: "东吴大都督", tier: 2,
          bio: "东吴战略统帅，力排众议联合刘备于赤壁火烧曹军，确立天下三分大势。",
          stops: ["208 赤壁火攻", "209 攻克南郡"],
        },
      },
      events: {
        ev_longzhong: {
          id: "ev_longzhong", year: 207, title: "三顾茅庐 · 隆中对", place: "襄阳隆中（今湖北襄阳）", coord: "112.0°E, 32.0°N",
          summary: "刘备三访诸葛亮于隆中，定下联吴抗曹、先取荆益而后图中原的三分大策。",
          source: "《三国志·诸葛亮传》",
        },
        ev_chibi: {
          id: "ev_chibi", year: 208, title: "赤壁之战 · 孙刘破曹", place: "赤壁（今湖北赤壁）", coord: "113.9°E, 29.9°N",
          summary: "诸葛亮出使东吴促成孙刘联军，周瑜用黄盖火攻大破曹操二十余万众，魏蜀吴鼎立由此奠基。",
          source: "《三国志·周瑜传》",
        },
        ev_jingzhou: {
          id: "ev_jingzhou", year: 219, title: "襄樊之战与失荆州", place: "樊城 · 荆州（今湖北襄阳/荆州）", coord: "112.2°E, 30.3°N",
          summary: "关羽水淹七军威震华夏，吕蒙白衣渡江袭取荆州，蜀汉失去《隆中对》双翼。",
          source: "《三国志·关羽传》",
        },
        ev_baidi: {
          id: "ev_baidi", year: 223, title: "白帝城托孤", place: "永安白帝城（今重庆奉节）", coord: "109.6°E, 31.0°N",
          summary: "夷陵战败后刘备病笃永安宫，托孤于诸葛亮「君才十倍曹丕，必能安国」，成为千古君臣典范。",
          source: "《三国志·先主传》",
        },
      },
      relations: [
        { id: "rel_lb_zgl", from: "liubei", to: "zhugeliang", type: "MONARCH", label: "三顾茅庐", anchorEventId: "ev_longzhong", note: "隆中对定三分天下之策，223 年托孤白帝城成千古君臣典范。" },
        { id: "rel_lb_gy", from: "liubei", to: "guanyu", type: "ALLY", label: "生死结义", anchorEventId: "ev_jingzhou", note: "追随刘备起兵三十余年、镇守荆州，219 年失荆州成为蜀汉转折点。" },
        { id: "rel_lb_cc", from: "caocao", to: "liubei", type: "RIVAL", label: "煮酒论英雄", anchorEventId: "ev_chibi", note: "汉末乱世最大政治与军事对手，赤壁与汉中两战定鼎格局。" },
        { id: "rel_zgl_zy", from: "zhugeliang", to: "zhouyu", type: "ALLY", label: "孙刘联军", anchorEventId: "ev_chibi", note: "208 年联手促成赤壁大捷，既有合作抗曹亦暗含荆州博弈。" },
      ],
      derivedRelations: [
        { id: "der_cc_zy", from: "caocao", to: "zhouyu", type: "DERIVED", isDerived: true, label: "同历·赤壁火攻", anchorEventId: "ev_chibi", note: "派生自史料共现：208 年赤壁之战中周瑜以火攻正面击退曹操主力。" },
      ],
      storylines: [
        { key: "caocao", y: 0, points: [[200, 0], [208, 0.5], [219, 0], [220, 0]] },
        { key: "liubei", y: 1, points: [[200, 1], [207, 1.3], [208, 1.2], [219, 1.2], [223, 1.5]] },
        { key: "guanyu", y: 2, points: [[200, 2], [208, 1.8], [219, 1.8], [220, 2]] },
        { key: "zhugeliang", y: 3, points: [[200, 3], [207, 1.8], [208, 2.4], [219, 3], [223, 2.0], [226, 3]] },
        { key: "zhouyu", y: 4, points: [[200, 4], [208, 3.0], [210, 4]] },
      ],
      intersections: [
        { eventId: "ev_longzhong", year: 207, yRatio: 0.36, persons: ["liubei", "zhugeliang"], label: "三顾茅庐 · 隆中对" },
        { eventId: "ev_chibi", year: 208, yRatio: 0.48, persons: ["caocao", "liubei", "zhugeliang", "zhouyu"], label: "赤壁之战 · 三分奠基" },
        { eventId: "ev_jingzhou", year: 219, yRatio: 0.36, persons: ["liubei", "guanyu"], label: "襄樊之战 · 荆州之失" },
        { eventId: "ev_baidi", year: 223, yRatio: 0.42, persons: ["liubei", "zhugeliang"], label: "白帝城托孤" },
      ],
      narrative: [
        { type: "text", text: "建安十二年，" },
        { type: "person", key: "liubei" },
        { type: "text", text: "经" },
        { type: "event", id: "ev_longzhong", relId: "rel_lb_zgl" },
        { type: "text", text: "得" },
        { type: "person", key: "zhugeliang" },
        { type: "text", text: "出山辅佐。次年" },
        { type: "person", key: "caocao" },
        { type: "text", text: "大军南下，诸葛亮与东吴" },
        { type: "person", key: "zhouyu" },
        { type: "text", text: "结成抗曹联盟，会师于" },
        { type: "event", id: "ev_chibi", relId: "rel_zgl_zy" },
        { type: "text", text: "。此后结义兄弟" },
        { type: "person", key: "guanyu" },
        { type: "text", text: "独镇荆州，却在" },
        { type: "event", id: "ev_jingzhou", relId: "rel_lb_gy" },
        { type: "text", text: "失利；刘备东征败退后，于" },
        { type: "event", id: "ev_baidi", relId: "rel_lb_zgl" },
        { type: "text", text: "将蜀汉大业托付武侯。" },
      ],
    },
  };

  const PLACES = {
    changan: {
      id: "changan",
      name: "长安",
      modern: "今陕西西安",
      circleId: "weiqing",
      coord: "108.9°E, 34.3°N",
      summary: "西汉建未央、长乐宫，盛唐立大明宫。帝国中枢的每一次用人、出使与放还，都在这座城串起几代将相与诗人的命运。",
      persons: ["hanwudi", "weiqing", "zhangqian", "weizifu"],
      crossCirclePersons: [
        { circleId: "libai", key: "tangxuanzong", note: "盛唐玄宗于长安大明宫召见李白" },
        { circleId: "libai", key: "libai", note: "742 年李白长安供奉翰林" },
      ],
      events: ["ev_xiyu", "ev_hetao"],
    },
    luoyang: {
      id: "luoyang",
      name: "洛阳",
      modern: "今河南洛阳",
      circleId: "libai",
      coord: "112.5°E, 34.6°N",
      summary: "唐之东都、武周神都。744 年李白、杜甫、高适在此相遇饮诗；十一年后安禄山兵锋直指洛阳，盛唐气象由此转折。",
      persons: ["libai", "dufu", "gaoshi", "tangxuanzong", "anlushan"],
      events: ["ev_luoyang_meet", "ev_anshi"],
    },
  };

  const MULTI_PRESETS = {
    tang_trio: {
      id: "tang_trio",
      label: "李白 × 杜甫 × 高适",
      circleId: "libai",
      personKeys: ["libai", "dufu", "gaoshi"],
      summary: "盛唐诗坛三人行：744 年洛阳与梁宋同游为峰巅，755 年安史之乱后政治站队与流寓路径彻底分岔，760 年高适镇蜀再接济杜甫。",
    },
    han_twins: {
      id: "han_twins",
      label: "卫青 × 霍去病",
      circleId: "weiqing",
      personKeys: ["weiqing", "huoqubing"],
      summary: "西汉帝国双璧：甥舅二人一稳一锐，与汉武帝构成西汉反击匈奴的核心指挥三角。",
    },
  };

  return { TYPE_META, CIRCLES, PLACES, MULTI_PRESETS, fmtYear };
})();
