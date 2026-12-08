# 给上游的许可申请（2026-12-05）

对象：DeanChensj/jiangshan-map（GPL-3.0）
事项：GPLv3 §7 附加许可，允许含上游数据的 iOS 版本通过 App Store / TestFlight 分发
状态：已发送 2026-12-05 → https://github.com/DeanChensj/jiangshan-map/issues/709 ；2026-12-06 已获部分授权（仅限 `DeanChensj` 个人独立版权部分），答复存档见 [upstream-appstore-permission.md](upstream-appstore-permission.md)

---

你好，我是「禹迹」的作者（https://github.com/kexuejin/yuji）。这是一个用 Kotlin Multiplatform / Compose Multiplatform 做的移动端衍生作品，把「江山时序」的历史疆域与事件数据做成 Android / iOS 的原生地图应用。

## 我们用了什么

- 数据取自贵仓库（钉在提交 `0c941e83aa93cc084839550205b334055953e703`），经 `export_geojson.js` 导出后，剔除 prefecture（CHGIS）与 modern provinces（DataV）两层，只保留 polity / region 与 lore 等 GPL 数据，再重新打包为移动端格式。
- 代码与自建数据以 GPL-3.0 发布，源码公开、可复算，没有闭源依赖。

## 我们如何署名

- README 的「数据与许可」一节注明出处；
- NOTICE 写明这是第三方衍生作品、非官方、与贵项目无隶属关系、未获背书；
- DATA_PROVENANCE.md 记录固定的上游提交、剔除规则与复算命令；
- 应用内不再展示「上游 commit」这类单一来源信息（后续会支持多数据源，出处统一指向该文档）。

## 想申请的许可

GPLv3 与 App Store 存在已知冲突（FairPlay 使接收者无法安装修改版、商店条款附加设备与区域限制）。我们已经按 GPLv3 §7 为**我们自己拥有版权的部分**加了商店分发例外（`LICENSE-EXCEPTION-APPSTORE.md`），但这不能覆盖贵方数据的版权。

因此想请贵方给一份**书面附加许可**，允许由本项目（含贵方 GPL 数据）构建的 iOS 版本通过 App Store / TestFlight 分发。范围仅限商店分发所必需的最小例外，不改变 GPL 对代码和数据的授权；Android 版不受此冲突影响。

如果贵方更希望其他做法——例如 iOS 版不上架、改为侧载，或数据随包方式需要调整——也请直接说，我们照办。

## 附

- 项目：https://github.com/kexuejin/yuji
- 许可与出处：`LICENSE` / `NOTICE` / `DATA_PROVENANCE.md`
- 商店例外文本：`LICENSE-EXCEPTION-APPSTORE.md`

感谢贵项目把数据和代码开源出来。回复用 issue 或邮件都可以，我们会把书面答复存档到 `docs/legal/`。
