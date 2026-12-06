# 无障碍验收

## 自动检查（进 `scripts/accept.sh`）

| 门禁 | 判据 | 三态 |
|---|---|---|
| `tools/gate/a11y_check.py` | 每个 `IconButton` 调用块内必须有 `contentDescription` / `semantics` / `clearAndSetSemantics` | 0 通过 / 1 有漏标 / 2 找不到源码 |
| `UiSmokeTest` | 五个页签以文字呈现，读屏可读 | jvmTest |
| `golden` | 只保证视觉没坏，**不证明**读屏正确 | 设备 |

`a11y_check.py --self-test` 用合成片段证明判据本身有效（好片段通过、坏片段被抓）。

## 手动清单（TalkBack，发版前逐页过一遍）

- [ ] 年谱：读屏顺序为「年份 → 朝代轨 → 地图概览 → 时间轴滑轨」；滑轨读「年份滑轨」并可用上下滑动调年。
- [ ] 长按地图：卡片出现后能读到「此处 / 东经 / 北纬」与「复制链接 / 分享」。
- [ ] 人物：标题、多人并行、事件列表均可读；列表项不念出内部 id。
- [ ] 寻址：选项可聚焦，正确/错误有文字反馈（不只靠颜色）。
- [ ] 古琴：曲名读「流水 Flowing Water」，播放/下载状态可读。
- [ ] 设置：每个开关念出「名称 + 当前状态」；AI key 输入框不念出明文。
- [ ] 触控目标：可点区域 ≥ 48dp（当前已知例外见下）。

## 已知缺口（诚实记录，不装通过）

| 项 | 现状 | 计划 |
|---|---|---|
| 时间轴 `⋮` 按钮触控区 | 已在 `MapScrubber` 改为 `minimumInteractiveComponentSize()`（≥ 48dp）并保留 `contentDescription` | 已完成，随发版做真机 TalkBack 复核 |
| 对比度 | 已补齐 `ThemeContrastTest`（基于 `Color.luminance()` 校验浅/深色 WCAG AA 对比度） | 已接入 `:composeApp:jvmTest` 自动化门禁 |
| 整页读屏顺序 | 只有冒烟测试与滑轨 `stateDescription` | 真机 TalkBack 手工清单（上表）逐页签确认 |
