# 上游书面答复存档：App Store 分发的 GPLv3 §7 附加许可（部分授权）

- 来源：https://github.com/DeanChensj/jiangshan-map/issues/709#issuecomment-7450324098
- 答复人：`DeanChensj`（`DeanChensj/jiangshan-map` 仓库 OWNER）
- 答复时间：`2026-12-06T02:56:50Z`（北京时间 `2026-12-06 10:56:50`）
- 授权范围：仅覆盖 `DeanChensj` **个人独立拥有版权**的部分，面向 `kexuejin/yuji` 的 Apple App Store / TestFlight 分发授予 GPLv3 §7 最小例外。
- Android 渠道说明：按 GPL-3.0 原有条款及署名要求执行即可，无需额外书面例外。

---

## 答复原文

> 你好，感谢主动来沟通，也很认可你们在开源合规、剔除 CHGIS / DataV 图层和声明非官方方面做得很认真。
>
> 就我**个人独立拥有版权**的部分，我同意为「禹迹」（`kexuejin/yuji`）提供一份面向 Apple App Store / TestFlight 分发的 GPLv3 §7 附加许可，条件如下：
>
> 1. **遵守 GPL-3.0**：与商店分发版本一致的对应源码及数据继续以 GPL-3.0 公开提供，不改变代码与数据本身的 GPL-3.0 授权；
> 2. **保留可见署名与非官方声明**：在仓库文档、商店简介以及**应用内的「关于 / 数据来源」页面**中，保留对「江山时序 Jiangshan Atlas」（https://github.com/DeanChensj/jiangshan-map ）及上游来源的可见署名与链接，并维持“第三方衍生作品、非官方”的说明（后续即便接入多数据源，在应用内按实际来源一并列出即可）；
> 3. **不含不可再分发图层**：继续保持不包含 CHGIS / Hartwell 郡州府层与 DataV 现代省界层。
>
> **权限边界与风险提示（请自行评估）：**
> - 本许可**仅覆盖我本人独立持有版权的部分**，且仅限 App Store / TestFlight 分发所必需的最小例外，不构成我方的担保或官方背书；
> - 仓库中 `polity` 政权轮廓派生自 `aourednik/historical-basemaps`（GPL-3.0），仓内数据也包含二十余位社区贡献者在 GPL-3.0 下提交的修订（未签署 CLA）。我无权代表上游作者及其他贡献者授予额外例外，这部分在 App Store 分发涉及的合规风险需由你们自行评估和处理。
>
> 另外回应你的补充：Android 渠道按 GPL-3.0 原有条款及上述署名要求执行即可，无需额外书面例外。
>
> 祝「禹迹」开发顺利！

---

## 条件兑现与权限边界记录

### 三项生效条件

1. **遵守 GPL-3.0**：本项目全部代码与自建数据以 GPL-3.0 开源（`LICENSE`），发布 tag 附带对应源码与可复算流程（`DATA_PROVENANCE.md`）。
2. **保留可见署名与非官方声明**：
   - 仓库文档：`README.md`、`README.en.md`、`NOTICE`、`DATA_PROVENANCE.md`、`THIRD_PARTY_LICENSES.md` 均注明来源、链接与“第三方衍生作品、非官方”声明；
   - 应用内页面：「设置与说明 → 数据归属」（`composeApp/src/commonMain/kotlin/app/yuji/atlas/ui/screens/SettingsScreen.kt`）直接展示非官方衍生声明，以及「江山时序 Jiangshan Atlas」、`aourednik/historical-basemaps` 与本项目源码仓库的可点击署名链接（并动态列出已启用的扩展包来源）；
   - 商店简介：上架描述中同步保留上述署名、源码链接与非官方声明。
3. **不含不可再分发图层**：继续通过 `export_geojson.js`、`sanitize_geojson.py`、`data-sources/registry.yaml` 与门禁测试确保不含 CHGIS / Hartwell 郡州府层与 DataV 现代省界层。

### 未覆盖部分与剩余风险（App Store 分发阻塞项）

本许可**不覆盖**以下第三方版权部分：
- `polity` 政权轮廓上游：`aourednik/historical-basemaps`（GPL-3.0）；
- `DeanChensj/jiangshan-map` 仓库内二十余位未签署 CLA 的社区贡献者所提交的 GPL-3.0 修订。

在解决上述第三方 GPL-3.0 版权边界之前（例如：在 App Store 版 IPA 中剥离上游 GPL-3.0 数据包、改为仅内置自有数据并在运行时从外部公开源按需下载，或另行取得相应许可），**不得假定内含上游数据包上架 App Store 已完全合规**。
