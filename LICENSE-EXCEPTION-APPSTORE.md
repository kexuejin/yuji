# 附加许可（GNU GPL 第 3 版第 7 节）

本文件是对本仓库**本项目贡献者所持版权部分**的附加许可，不改变 GPL-3.0 本身；
不适用于任何第三方组件（见 `THIRD_PARTY_LICENSES.md` 与 `NOTICE`）。

## 许可文本

> **Additional permission under GNU GPL version 3 section 7**
>
> 若你通过 Apple App Store（及其后续分发系统）分发本程序或其衍生作品，
> 本项目的版权持有人额外允许你这样做，条件是：
>
> 1. 你所分发的**对应源码**（与商店里那一版完全一致的文件与提交）继续以
>    GPL-3.0 提供，且可公开获取；
> 2. 你不因商店分发而降低接收者依 GPL-3.0 享有的权利（源码、修改、再分发）；
> 3. 你在商店页面的应用描述中给出源码获取地址，并保留 `NOTICE`、
>    `DATA_PROVENANCE.md` 与许可文本。
>
> 本许可仅覆盖本项目贡献者的版权。凡属第三方（尤其是上游
> `DeanChensj/jiangshan-map` 及其上游 `aourednik/historical-basemaps` 与社区贡献者）
> 的 GPL-3.0 数据，需取得对应权利人许可，或从商店分发包中剥离；本许可不代为授予。
> 其中 `DeanChensj` **个人独立持有版权部分**的书面例外已于 2026-12-06 取得并存档于
> `docs/legal/upstream-appstore-permission.md`。

## 为什么需要它

GPL-3.0 与 App Store 条款存在结构性冲突：FairPlay 使接收者无法安装修改版
（违反第 6 节「安装信息」精神）、商店条款对设备数量/区域/再分发施加额外限制
（违反第 10 节）。第 7 节允许版权人「增加许可」——把商店分发从「违反」变成
「经授权」。这不是给 App 换许可，用户拿到的仍是 GPL-3.0；只是版权人放弃
就「经商店分发」这一件事追究。

## 边界

- 只对 App Store 分发有效；其他渠道本来就无需此例外，仍按 GPL-3.0。
- 撤回此许可只对**之后**的分发有效，已发出的版本权利不回溯。
- 上游数据在 App Store 版里是否可用，取决于**全部相关权利人**的授权范围：
  目前仅取得 `DeanChensj` 个人独立版权部分的书面例外（见
  `docs/legal/upstream-appstore-permission.md`），**不包含**
  `aourednik/historical-basemaps`（`polity` 轮廓上游）及 `jiangshan-map`
  其余二十余位未签 CLA 的社区贡献者。若未完成上述第三方边界处理（例如在 App Store
  分发包中剥离上游 GPL 数据改为按需下载），直接打包上游数据上架仍存在未授权风险。
