# 参与贡献

## 先读

1. `AGENTS.md`：硬约束（不依赖 kapp-lib、不引闭源 SDK、CHGIS/DataV 数据红线、数据不进 git）。
2. `docs/APPSTORE.md`：本项目要上 App Store，所以外部贡献必须允许「§7 商店例外」。

## 提交前

```bash
./gradlew :composeApp:jvmTest :androidApp:assembleDebug
bash scripts/check.sh          # 有数据包时才会跑数据门禁
```

- 一个小而完整的改动一个提交；测试跟代码一起提交。
- 提交信息：`type(scope): 一句话中文`，body 写「为什么」与「怎么验收」。
- 不要提交 `data/`、`composeApp/.../files/atlas/`、`tools/vendor/`、证书与任何 key。

## 许可与 CLA

- 代码按 GPL-3.0 贡献（inbound = outbound）。
- **非平凡贡献**（超过 20 行，或新增文件）需要签 `CONTRIBUTOR-LICENSE-AGREEMENT.md`：
  它只做一件事——允许维护者为 App Store 分发**增加 §7 附加许可**（源码仍 GPL），
  否则将来无法把含你代码的版本上架。签法：在 PR 描述里写
  `I have read and agree to the CLA`，并在提交里加 `Signed-off-by: 你的名字 <邮箱>`。
- 发现安全问题：不要开公开 issue，见 `SECURITY.md`（待补）。
