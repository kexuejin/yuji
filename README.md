# 禹迹 · Tracks of Yu

**在手机上按年份看中国疆域变迁。** 离线可用的历史地图，加一条时间轴：拖动年份，疆域随之变化；点任意地名，查看它的沿革。

[English](README.en.md) · [更新日志](CHANGELOG.md) · [文档索引](docs/README.md)

[![ci](https://github.com/kexuejin/yuji/actions/workflows/ci.yml/badge.svg)](https://github.com/kexuejin/yuji/actions/workflows/ci.yml)
[![license: GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-blue.svg)](LICENSE)
[![Kotlin Multiplatform](https://img.shields.io/badge/Kotlin-Multiplatform-7F52FF.svg)](https://kotlinlang.org/docs/multiplatform.html)
[![platforms](https://img.shields.io/badge/Android%208.0%2B%20%C2%B7%20iOS%2015%2B-lightgrey.svg)](#安装)

![年谱：公元前 403 年，战国初期](docs/screenshots/map.webp)

## 功能

| 年谱 | 人物 |
|---|---|
| <img src="docs/screenshots/map.webp" width="200" alt="年谱"> | <img src="docs/screenshots/persons.webp" width="200" alt="人物"> |
| 214 段疆域覆盖公元前 403 年到 1948 年，拖动时间轴或双指缩放；城市、关隘、地标、图层可单独开关 | 按年份检索历史人物与行迹，点开看他们那一年在哪里、做了什么 |

| 寻址 | 古琴 / 设置 |
|---|---|
| <img src="docs/screenshots/quiz.webp" width="200" alt="寻址"> | <img src="docs/screenshots/settings.webp" width="200" alt="设置"> |
| 把「某年某地」变成一道地理题，答完给出对应事件与出处 | 五首公版古琴曲按需下载；设置里可切换语言、查看数据版本与许可，接入自己的 AI Key |

- **离线可用**：数据随包，首启不需要网络；古琴音频与整包数据按需下载。
- **可深链**：`yuji://atlas?lon=116.4&lat=39.9&year=1000` 直接定位到某年某地（Android 与 iOS 均已接通）。
- **可扩展的数据包**：内容、几何、翻译、勘误四类包，按朝代/年份/维度生效，合并规则见 [开发文档](docs/DEVELOPMENT.md#33-合并规则不可协商)。
- **AI 接入（自带 Key）**：设置里填入兼容 OpenAI 接口的 Key 后，可用自然语言提问；每条结论必须回指本地事件/人物/地点，不能只给一段无出处的文字。未配置 Key 时全部功能照常可用。

## 安装

**要求**：JDK 21、Android SDK 36（`compileSdk`）、Xcode 26+（iOS）。

```bash
git clone https://github.com/kexuejin/yuji && cd yuji
./gradlew :androidApp:installDebug      # Android 真机/模拟器
open iosApp/Yuji.xcodeproj              # iOS：选模拟器或真机运行
```

基础数据（214 个分片、7 个图层、文本）已在仓库内，clone 后可直接构建。
整包 `atlas.json.gz`（49MB 解压）与古琴音频不入库，由 `scripts/fetch-atlas.sh` 与 App 内按需下载获取。

预编译 APK 见 [Releases](https://github.com/kexuejin/yuji/releases)（`yuji-0.3.0.apk`，约 45 MB，含数据分片，不含整包；签名与打包见 [docs/RELEASE.md](docs/RELEASE.md)）。

## 使用

- 拖动底部时间轴，或双指缩放地图；点地名看沿革，点事件标记看事件。
- 搜索框支持年份、地名、人物；`yuji://` 链接可从浏览器或其他 App 直接打开。
- 设置 → 语言：简体 / 繁體 / English；语言包可从数据包加载，不必发版。

## 名字

「禹迹」取自大禹治水、踏勘九州的传说，三处文献把它串成一条线：

- 《尚书·禹贡》开篇「禹敷土，随山刊木，奠高山大川」——顺着山势开道、测定山川，是「迹」的起点。
- 《左传·襄公四年》引《虞人之箴》「芒芒禹迹，画为九州，经启九道」——「禹迹」指大禹行经之地，引申为疆域天下；「画为九州」就是按地理划界。
- 南宋绍兴六年（1136）刻石的《禹迹图》（现存西安碑林）用「计里画方」的方格网，把山川与疆域收进同一张图，是中国现存最早的石刻地图之一。

所以这个名字同时指向本项目的三件事：**疆域、纪年、行迹**。图标里的朱砂方格，就是「计里画方」。英文名 *Tracks of Yu* 取「禹的足迹」。

## 架构

```
Android App ─┐                    ┌─ composeResources（base 分片）
             ├─ Compose Multiplatform ─ AtlasRepository ─ AssetSource（外置目录优先，内置兜底）
iOS App ─────┘         │                    │
                       ├─ 地图渲染（投影/相机/图层）├─ PackStore（内容/几何/翻译/勘误包）
                       ├─ 引擎（时间轴/行旅/寻址）└─ AI 工具层（5 个只读工具 + Citation）
                       └─ 界面（年谱/人物/寻址/古琴/设置）
```

- 代码在 `composeApp/`（KMP：android / ios / jvm 三个目标），Android 壳在 `androidApp/`，iOS 工程在 `iosApp/`。
- 数据管线在 `tools/build-data/`（上游数据 → 清洗 → 整包 → 分片）；数据源抽象与许可策略在 `tools/ingest/`。
- 门禁：`scripts/check.sh`（单测 + 构建 + 数据一致性）、`scripts/accept.sh`（全量验收，含 golden 截图与冷启动基线）。

## 数据与许可

- **代码与自建数据**：GPL-3.0（[LICENSE](LICENSE)）。iOS 商店分发另见 [LICENSE-EXCEPTION-APPSTORE.md](LICENSE-EXCEPTION-APPSTORE.md)。
- **上游**：疆域与事件数据派生自 [DeanChensj/jiangshan-map](https://github.com/DeanChensj/jiangshan-map)（GPL-3.0），详见 [NOTICE](NOTICE) 与 [DATA_PROVENANCE.md](DATA_PROVENANCE.md)。
- 上游郡/州/府层（CHGIS）与今省界（DataV）**不可再分发**，本项目在清洗阶段剔除，未进入任何发布物。
- 本项目是第三方衍生作品，**非官方**；名称与上游无隶属关系。

## 贡献

欢迎 issue 与 PR：报告数据错误时附上年份、地名与出处最有用。提交前请读 [CONTRIBUTING.md](CONTRIBUTING.md) 与 [AGENTS.md](AGENTS.md)；安全问题请按 [SECURITY.md](SECURITY.md) 私下报告。

## 路线图

- [x] v0.1.0：可构建、可运行的核心地图与五页签
- [x] v0.2.0：数据包契约、AI 工具层、语言包、golden/性能门禁、CI 与 Release
- [ ] 数据包管理界面与在线检查更新（签名校验 + 原子替换）
- [ ] 「唐·详」数据包（自绘区域面，不依赖 CHGIS）
- [ ] 无障碍与平板/折叠屏细化

## 致谢

上游作者 DeanChensj 与 [jiangshan-map](https://github.com/DeanChensj/jiangshan-map)；霞鹜文楷、Lucide、Compose Multiplatform 及各开源依赖，清单见 [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md)。
