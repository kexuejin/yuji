# 文档索引

按「你想做什么」找入口。

| 我想… | 读 |
|---|---|
| 安装、运行、看功能截图 | [README](../README.md)（[English](../README.en.md)） |
| 了解决策与验收标准 | [开发文档](DEVELOPMENT.md)：需求 R1–R18、架构、合并规则、验收矩阵 |
| 改数据、跑数据管线 | [开发文档 §3](DEVELOPMENT.md#3-架构) 与 `tools/build-data/README.md` |
| 了解数据来源与许可边界 | [DATA_PROVENANCE](../DATA_PROVENANCE.md)、[NOTICE](../NOTICE)、[第三方清单](../THIRD_PARTY_LICENSES.md) |
| 发版、打数据包 | [发布流程](RELEASE.md) |
| iOS 上架准备 | [APPSTORE](APPSTORE.md) |
| 无障碍现状与已知缺口 | [ACCESSIBILITY](ACCESSIBILITY.md) |
| 了解仓库为什么这样重建 | [MIGRATION](MIGRATION.md) |
| 报告安全问题 | [SECURITY](../SECURITY.md) |

## 约定

- 需求与验收锚点以 `DEVELOPMENT.md` 的 R 编号为准；`scripts/accept.sh` 是唯一汇总门禁，缺数据/缺设备时显式 SKIP，不冒充通过。
- 数据与代码分离：整包（49MB）与音频不入 git，经 Release 分发；base 分片（16MB）入库以保证 clone 即可构建。
