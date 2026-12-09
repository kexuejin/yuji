# 禹迹 · Tracks of Yu

**指尖划过两千四百年，看山河版图在掌中起落。** 一部不用联网、不设账号的中国历史地图集——手机随时翻阅，平板展开就是一整张书桌。

[English](README.en.md) · [更新日志](CHANGELOG.md) · [文档索引](docs/README.md) · [扩展包协议](docs/PACK_PROTOCOL.md)

[![ci](https://github.com/kexuejin/yuji/actions/workflows/ci.yml/badge.svg)](https://github.com/kexuejin/yuji/actions/workflows/ci.yml)
[![license: GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-blue.svg)](LICENSE)
[![platforms](https://img.shields.io/badge/Android%208.0%2B%20%C2%B7%20iOS%2015%2B-lightgrey.svg)](#安装与构建)

| 盛唐舆图与山川底图 | 双人行迹折带并看 | 朝代兴衰脉络 | 凭山川盲猜古关隘 |
|---|---|---|---|
| <img src="docs/screenshots/map.webp" width="195" alt="手机端盛唐舆图"> | <img src="docs/screenshots/journey.webp" width="195" alt="李白与杜甫双人行迹并看"> | <img src="docs/screenshots/persons.webp" width="195" alt="探索兴衰脉络与可点实体"> | <img src="docs/screenshots/quiz.webp" width="195" alt="手机端舆图寻址"> |

## 在禹迹里，你可以这样读史

**顺着时间轴看版图呼吸。** 从公元前 403 年到 1948 年，223 个代表年份铺在 283 片分档加载的地形晕渲山河底图上。城池、关隘、水系、古道与朝代政区随时显隐；想安静看图时，一键切进「净图」模式，让所有按钮退场，只留山河与疆域。

**点一下家乡，看它的两千年。** 不必局限于名城——长按地图上任意一个坐标，就能查到那片土地此刻属于哪个政权，再展开它从战国到近代的历代归属变迁。底栏的「同期世界」还会随年份同步，看看同一时刻地球另一端正在发生什么。

**跟着古人走一程，或把两个人放进同一张图。** 看苏轼一路南迁黄州、惠州、儋州，看玄奘西行万里；或者把李白、杜甫等古人拉到同一张地图上按经度折带分色并看，对照他们各自在哪里、何时擦肩。也可以打开历史事件的「双阵营沙盘」，一站一站看攻守路线与版图易手。

**把「铁马秋风大散关」变成一道题。** 在「寻址」里，地图会藏起所有地名，只给你一句线索与山河走势——凭直觉扎下一针，按误差距离算分封官，揭晓后直接读史料出处。每日一题，或来一局十题定品级。

**在平板上，把地图摊成一张书桌。** 大屏不再只是把手机拉大：左边是极简窄轨（可随时展开地标列表），中间是整幅沉浸舆图，右边可以滑出「探索工作台」——一边拖时间轴，一边看朝代兴衰脉络、人物关系网，或直接向 AI 导游追问前因后果，拖地图也不会打断正在聊的历史。

![平板端盛唐沉浸舆图与探索工作台](docs/screenshots/tablet-map.webp)

**读图配古琴，按朝代添卷。** 《流水》《平沙落雁》《阳关三叠》《醉渔唱晚》《酒狂》五首公版古琴录音随包内置，离线可播，切页看图不打断；也可开启系统语音朗读。「典藏」内置了 **18 个扩展包**（覆盖战国至清 16 个朝代详包、「盛唐诗路」专题包与自绘「唐·贞观十道与开元十五道」几何包，共 5,300+ 条扩展史事、人物、关系与行旅），支持分类筛选、一键启停与 SHA-256 校验在线更新；填上自己的大模型 Key，还能呼出带本地史料引用的 AI 历史导游，不配 Key 时全部离线功能一样完整。

| 18 个扩展包管理 | 内置古琴五曲伴读 |
|---|---|
| <img src="docs/screenshots/settings.webp" width="215" alt="扩展包管理"> | <img src="docs/screenshots/audio.webp" width="215" alt="内置古琴五曲"> |

## 安装与构建

- **Android**：去 [Releases](https://github.com/kexuejin/yuji/releases) 下载最新 APK 安装（Android 8.0 及以上）。基础图库、18 个扩展包与古琴五曲都在包里，装好断网也能直接用。
- **iOS**：用 Xcode 26 及以上打开 `iosApp/Yuji.xcodeproj`，选模拟器或真机运行（iOS 15 及以上）。

从源码构建（需要 JDK 21 与 Android SDK 36；基础数据分片与扩展包均已随仓库提供，支持纯 Kotlin 零原生依赖构建）：

```bash
git clone https://github.com/kexuejin/yuji && cd yuji
./gradlew :atlasCore:jvmTest :composeApp:jvmTest -Pyuji.enableHearth=false
./gradlew :androidApp:installDebug -Pyuji.enableHearth=false
```

> 仓库采用 `:atlasCore`（纯 KMP 引擎/数据/协议层）+ `:composeApp`（Compose Multiplatform UI 层）双模块结构。可选的 Rust/KMP AI 会话引擎 `Hearth` 由 `-Pyuji.enableHearth=true` 控制（禁用时自动回退至 `:atlasCore` 纯 Kotlin `AiOrchestrator` + `AiSession`）。详细架构、扩展包协议与本地门禁见 [开发文档](docs/DEVELOPMENT.md) 与 [扩展包协议](docs/PACK_PROTOCOL.md)。

## 把某年某地发给朋友

在城池、人物或行迹卡片里点分享，会生成一条 `yuji://` 链接：

- 某年某地：`yuji://atlas?year=744&place=长安`
- 双人并看：`yuji://atlas?persons=libai,dufu`
- 某个坐标：`yuji://atlas?probe=108.94,34.26&year=744`

对方点开（或在「典藏 → 打开深链」粘贴），画面就会停在同一个年份、同一处山河。

## 为什么叫「禹迹」

「禹迹」取自大禹治水、踏勘九州的传说：

- 《尚书·禹贡》开篇「禹敷土，随山刊木，奠高山大川」——顺着山势开道、测定山川，是「迹」的起点。
- 《左传·襄公四年》引《虞人之箴》「芒芒禹迹，画为九州，经启九道」——「禹迹」指大禹行经之地，引申为疆域天下。
- 南宋绍兴六年（1136）刻石的《禹迹图》（现存西安碑林）用「计里画方」的方格网把山川与疆域收进同一张图，是中国现存最早的石刻地图之一。

这个名字同时指向三件事：**疆域、纪年、行迹**。图标里的朱砂方格，就是「计里画方」。

## 数据与许可

- 代码与自建数据采用 GPL-3.0（[LICENSE](LICENSE)）；iOS 商店分发的补充条款见 [LICENSE-EXCEPTION-APPSTORE.md](LICENSE-EXCEPTION-APPSTORE.md)。
- 数据改编自 [DeanChensj/jiangshan-map](https://github.com/DeanChensj/jiangshan-map)（GPL-3.0）：本项目是第三方衍生作品、**非官方**，上游归属见 [NOTICE](NOTICE)；郡/州/府层（CHGIS）与今省界（DataV）不可再分发，已在整理阶段剔除，未进入任何代码、截图或发布物。出处、剔除规则与复算方法见 [DATA_PROVENANCE.md](DATA_PROVENANCE.md)。

## 参与与致谢

发现史实疏漏、想补一段人物行迹，或想一起改代码，都欢迎提 Issue 和 PR——报数据问题时附上年份、地名与出处最有用（见 [CONTRIBUTING.md](CONTRIBUTING.md)）。安全问题请按 [SECURITY.md](SECURITY.md) 私下联系。

感谢数据与内容的上游作者，以及霞鹜文楷、Lucide、Compose Multiplatform 与各开源项目，完整清单见 [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md)。
