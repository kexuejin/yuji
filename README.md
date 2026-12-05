# 禹迹 · Tracks of Yu

**在手机上，按年份看中国疆域的变化。** 一部离线的历史地图：拖动时间轴，版图随之改换；点开一座城，读它两千多年里的名字、归属与大事。

[English](README.en.md) · [更新日志](CHANGELOG.md) · [文档](docs/README.md)

[![ci](https://github.com/kexuejin/yuji/actions/workflows/ci.yml/badge.svg)](https://github.com/kexuejin/yuji/actions/workflows/ci.yml)
[![license: GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-blue.svg)](LICENSE)
[![platforms](https://img.shields.io/badge/Android%208.0%2B%20%C2%B7%20iOS%2015%2B-lightgrey.svg)](#装到手机上)

![年谱：公元前 403 年，战国初期](docs/screenshots/map.webp)

## 它是什么

一部可以带在身上的历史地图集。从公元前 403 年到 1948 年，两百多个年份的疆域、城池、关隘、山川都收在一张图上；下方一条时间轴，往前拖是战国，往后拖是民国。

它不要求联网，也不会在打开时向你要账号。装上就能用。

## 可以做什么

**顺着时间轴看版图。** 从战国七雄到列国并立，疆域一块块变过去。城市、关隘、山川可以按需显隐，也可以双指缩放看细节。

**点开一座城，读它的两千年。** 长安、洛阳、广州……每个地方都有一张「沿革」：它先后属于谁、改过哪些名字、发生过什么。

**跟着一个人走。** 苏轼被贬黄州、惠州、儋州，杜甫从剑外回到洛阳——选一条行迹，地图会把路线和年份一起标出来。

**把「某年某地」变成一道题。** 「寻址」页随机给出一个年份和一件事，让你在地图上找它发生在哪里；答完给出事件与出处。

**听五首古琴。** 《流水》《平沙落雁》《阳关三叠》《醉渔唱晚》《酒狂》，公版录音，点开即听。

| 人物 | 寻址 |
|---|---|
| <img src="docs/screenshots/persons.webp" width="200" alt="人物"> | <img src="docs/screenshots/quiz.webp" width="200" alt="寻址"> |
| 按年份找历史人物，看他们那一年在哪里、做了什么 | 把地理变成题目，答完看事件与出处 |

## 装到手机上

**Android**：到 [Releases](https://github.com/kexuejin/yuji/releases) 下载 `yuji-0.3.0.apk`（约 45 MB），安装即可，需要 Android 8.0 及以上。首次打开不需要联网。

**iOS**：用 Xcode 打开 `iosApp/Yuji.xcodeproj`，选模拟器或真机运行（需要 Xcode 26 及以上）。

**自己构建**（开发者）：

```bash
git clone https://github.com/kexuejin/yuji && cd yuji
./gradlew :androidApp:installDebug
```

构建要求 JDK 21、Android SDK 36。数据已随仓库提供，clone 后可直接构建；完整说明见 [开发文档](docs/DEVELOPMENT.md)。

## 分享一个地方

装上禹迹后，`yuji://` 开头的链接可以直接打开对应画面：

- 某年某地：`yuji://atlas?year=1000&place=长安`
- 某个坐标：`yuji://atlas?probe=116.4,39.9&year=1000`

App 里的卡片和行迹都能生成这样的链接，发给别人，对方点开就能看到同一处。

## 名字

「禹迹」取自大禹治水、踏勘九州的传说：

- 《尚书·禹贡》开篇「禹敷土，随山刊木，奠高山大川」——顺着山势开道、测定山川，是「迹」的起点。
- 《左传·襄公四年》引《虞人之箴》「芒芒禹迹，画为九州，经启九道」——「禹迹」指大禹行经之地，引申为疆域天下；「画为九州」就是按地理划界。
- 南宋绍兴六年（1136）刻石的《禹迹图》（现存西安碑林）用「计里画方」的方格网，把山川与疆域收进同一张图，是中国现存最早的石刻地图之一。

所以这个名字同时指向三件事：**疆域、纪年、行迹**。图标里的朱砂方格，就是「计里画方」。

## 数据与许可

- 代码与自建数据采用 GPL-3.0（[LICENSE](LICENSE)）；iOS 商店分发的补充条款见 [LICENSE-EXCEPTION-APPSTORE.md](LICENSE-EXCEPTION-APPSTORE.md)。
- 疆域与事件数据改编自 [DeanChensj/jiangshan-map](https://github.com/DeanChensj/jiangshan-map)（GPL-3.0），出处与处理方式见 [DATA_PROVENANCE.md](DATA_PROVENANCE.md)。
- 上游的郡/州/府图层（CHGIS）与今省界（DataV）不允许再分发，本项目在整理阶段已剔除，未进入任何发布物。

本项目是第三方衍生作品，**非官方**，与上游项目无隶属关系。

## 参与

发现问题、想补数据、想改代码，都欢迎。报告数据错误时，附上年份、地名与出处最有用；具体约定见 [CONTRIBUTING.md](CONTRIBUTING.md)。安全问题请按 [SECURITY.md](SECURITY.md) 私下报告。

## 路线图

- [x] 0.1.0：地图、时间轴与五个页面
- [x] 0.2.0：数据包、语言包、AI 问答、质量门禁与自动发布
- [x] 0.3.0：发布流程搬进 CI
- [ ] 数据包管理界面与在线更新（校验签名后原子替换）
- [ ] 「唐·详」数据包：自绘区域面，不依赖不可再分发的地图数据
- [ ] 平板、折叠屏与无障碍的细化

## 致谢

上游作者 DeanChensj 与 [jiangshan-map](https://github.com/DeanChensj/jiangshan-map)；霞鹜文楷、Lucide、Compose Multiplatform 及各开源依赖，清单见 [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md)。
