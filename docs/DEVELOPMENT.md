# 禹迹（yuji）开发文档

版本：1.3 · 2026-12-05 · 状态：执行中（M0、M1、M2 完成，M3 待启动）
适用仓库：`/Volumes/Kapp/source/yuji`

---

## 0. 摘要

把「禹迹」做成一个**可开源、可扩张**的历史地图应用基座，而不是一次性产品：

1. **可复现**：clone 下来就能构建出有数据的 App；
2. **可扩张**：数据、语言、AI 都以「契约 + 包」接入，加能力不改主流程；
3. **可验证**：每条需求都有可执行的验收命令，门禁区分 PASS / FAIL / SKIP。

上游数据（DeanChensj/jiangshan-map，GPL-3.0）是**种子**，不是边界。府/州层（CHGIS）与当代省界（DataV）永不再分发。

---

## 1. 工程原则

| # | 原则 | 落地 |
|---|---|---|
| P1 | 合规优先 | `data-sources/registry.yaml` 是许可唯一权威源；CHGIS 出现在任何产物或包 → 构建失败 |
| P2 | 数据与代码分离 | base 入库可复现；扩展内容走 pack，不进 base 历史 |
| P3 | 能力走契约 | AssetSource / PackManifest / ToolRegistry / LlmProvider，业务层只依赖接口 |
| P4 | 门禁三态 | PASS / FAIL / SKIP；SKIP 必须打印原因，不得当绿 |
| P5 | 提交可检出 | 每个提交独立可构建、测试绿；不夹带后续代码 |
| P6 | 非官方措辞 | 对外一律「非官方衍生」，不称官方 |

---

## 2. 需求清单（编号即验收锚点）

### 2.1 数据与可复现

| ID | 需求 | 验收 |
|---|---|---|
| R1 | 仓库自带 base 数据（快照/图层/lore/字符串），干净 clone 可构建可运行 | `bash scripts/accept.sh --clone` PASS |
| R2 | 整包 `atlas.json.gz`、音频不進 git，走 Release + sha256 装配 | `.gitignore` 断言 + `fetch-atlas.sh` 校验 |
| R3 | 数据包（pack）可按朝代/年份/维度声明范围并叠加 | `PackResolverTest` + `verify_pack` 正反例 |
| R4 | 包合并三档：overlay 默认、override 需人审、replace 必须全覆盖 | `PackResolver.validate` 拒绝缺年/未审覆盖 |
| R5 | 多源接入：registry + adapter + composer，实体不合并、逐实体 provenance | 第二源（own）进产物且等价门仍绿 |
| R6 | 运行时可换数据源：外部目录优先、内置兜底、坏包回退 | `AssetSourceTest` + 集成测试 |
| R7 | 严格解析：`schemaVersion` 不匹配/未知字段明确失败 | `SchemaVersionTest` 红/绿双向 |
| R8 | 语言包：字段级译文 + srcHash stale 检测 + 回退中文 | `LocaleResolverTest` + 覆盖率报告 |
| R9 | 内容增长：事件 2000+、人物小传 148、城池 300、地名表 1000 | 内容门禁报告（非工程验收） |

### 2.2 能力

| ID | 需求 | 验收 |
|---|---|---|
| R10 | AI 只读工具层：5 个工具（年/地/人/近/政权），回答带可点击引用 | 工具单测 + 评测集 |
| R11 | BYO key（Keystore/Keychain），无 key 全功能可用 | 无 key 冒烟 + 密钥不落日志 |
| R12 | AI 评测集 50 题，引用命中率 ≥90% | `python3 tools/ai/eval.py` |
| R13 | 分享（系统 share sheet + 深链）、无障碍、性能基线 | 分享回跳测试 + TalkBack 清单 + 启动基线 |
| R14 | 音频按需下载 + 未下载态 + 逐首来源 | 断网空态截图 + 来源清单 |

### 2.3 工程与发布

| ID | 需求 | 验收 |
|---|---|---|
| R15 | 回归网：核心能力有测试（含 20 个旧测试迁回）、golden 可跑 | `accept.sh` + golden 脚本 |
| R16 | CI：jvm 测试、Android 构建、iOS framework 编译、数据门禁 | PR 三项全绿（无 remote 前本地等价） |
| R17 | 许可与出处完整：LICENSE/NOTICE/第三方/OFL/DATA_PROVENANCE/CLA/§7 例外 | 文件存在 + 内容审查 |
| R18 | 发布：GitHub + Release（base/packs/audio）+ tag | Release 资产可校验 |

---

## 3. 架构

```
UI (Compose)
  └─ AppState ── AtlasRepository（门面，纯读）
        └─ AssetSource 链（external → bundled）
              ├─ base bundle（snapshots / layers / lore / strings）
              └─ packs（content / geometry / translation / errata）

AI：LlmProvider（BYO key / 端侧 / 未来服务端）
      └─ ToolRegistry ── AtlasTool × 5 ── AtlasRepository
      └─ Answer(text, citations) —— 无引用不得作为事实回答
```

### 3.1 契约（`composeApp/src/commonMain/kotlin/app/yuji/atlas/core/`）

| 契约 | 文件 | 职责 |
|---|---|---|
| `AssetSource` | `core/AssetSource.kt` | 统一字节入口；`CompositeAssetSource` 先命中优先 |
| `PackManifest` / `PackScope` / `MergeMode` | `core/pack/PackManifest.kt` | 包声明与作用域 |
| `PackResolver` | `core/pack/PackResolver.kt` | 选择、冲突、校验（纯逻辑，构建期与运行期共用） |
| `ToolSpec` / `AtlasTool` / `ToolRegistry` / `Citation` | `core/ai/ToolSpec.kt` | 只读工具注册与执行 |
| `LlmProvider` | 待建 `core/ai/LlmProvider.kt` | 模型接入点（M4） |

### 3.2 包清单示例

```json
{
  "id": "tang-detail",
  "version": 1,
  "kind": "CONTENT",
  "scope": { "dynasties": ["tang"], "from": 618, "to": 907, "dimensions": ["EVENTS", "CITIES"] },
  "license": "GPL-3.0",
  "priority": 20,
  "merge": "OVERLAY",
  "files": [{ "path": "tang/events.json.gz", "sha256": "…", "bytes": 12345 }]
}
```

### 3.3 合并规则（不可协商）

1. 同一 `(朝代, 年份, 维度)` 至多一个 `REPLACE`/`OVERRIDE` 生效；
2. `OVERLAY` 可多个并行，只补空缺；
3. `REPLACE` 缺任何一年 → 拒绝整包；
4. `OVERRIDE` 无 `reviewedBy` → 拒绝；
5. 同优先级冲突未显式定序 → 拒绝并报告。

### 3.4 国际化（M3）

- canonical v3：可翻译字段 `{ "zh-Hans": "...", "en": "..." }`，附 `translation { by, srcHash, status }`；
- 缺失回退 `zh-Hans`；`srcHash` 不匹配标 `stale` 并回退；
- 语言包 = `kind=TRANSLATION` 的 pack，不另造通道；
- UI 文案键从「中文原文」改为稳定 key，加覆盖率门禁。

---

## 4. 验收

### 4.1 一键验收

```bash
bash scripts/accept.sh          # 本机全套
bash scripts/accept.sh --clone  # 额外验证干净 clone
```

门禁清单：

| # | 门禁 | 失败即 |
|---|---|---|
| 1 | `:composeApp:jvmTest` | 红 |
| 2 | `:androidApp:assembleDebug` | 红 |
| 3 | `python3 -m unittest discover tools/ingest/tests` | 红 |
| 4 | 数据三态门禁（verify_split / test_gate / 等价门） | 红；缺数据 → SKIP 并说明 |
| 5 | `tools/release-data.py --self-test` | 红 |
| 6 | 干净 clone 构建（`--clone`） | 红 |

### 4.2 诚实规则

- 没有验证到的，输出 `SKIP`，并写明缺什么；
- 反向自测必须存在（注入坏数据必须红），否则门禁视为无效；
- 测试数量下降视为回归。

---

## 5. 里程碑

| 里程碑 | 范围 | 出口标准 | 估时 |
|---|---|---|---|
| **M0 基础契约**（完成） | AssetSource / PackManifest / PackResolver / ToolRegistry + 单测 + 本文档 + accept.sh | `accept.sh` 绿；17 个新测试 | 0.5 天 |
| **M1 可复现**（完成） | base 拆片+文本入库；`.gitignore` 精确化；干净 clone 验证 | R1/R2 验收通过 | 1 天 |
| **M2 接缝** | AssetSource；PackStore；扩展包事件端到端生效；schemaVersion 与包清单严格解析 | R3–R7 测试绿 | 3 天（已完成） |
| **M3 多语言** | ✅ canonical 稳定 id；界面文案 ≥95%（实测 98.8%）；LocaleResolver + 语言包 | R8 验收 + 覆盖率报告 | 3 天 |
| **M4 AI** | 5 个只读工具；LlmProvider + BYO key；50 题评测集 | R10–R12 验收 | 4 天 |
| **M5 回归与产品化** | ✅ 测试迁回 19/19（354 tests）；golden 5 页基线；分享 share sheet；读屏门禁；冷启动基线 | R13–R15 验收通过 | 4 天（完成） |
| **M6 发布** | ✅ GitHub 仓库（private 起步）、v0.2.0 Release（数据 + 音频）、CI 绿 | R16–R18 验收 | 1 天（完成） |

### M0 已交付

- `core/AssetSource.kt`、`core/pack/PackManifest.kt`、`core/pack/PackResolver.kt`、`core/ai/ToolSpec.kt`；
- 测试：`AssetSourceTest`(5)、`PackResolverTest`(7)、`ToolRegistryTest`(5)；
- `scripts/accept.sh`、本文件。

---

## 6. 执行计划（4 周）

| 周 | 主线 | 并行 |
|---|---|---|
| W1 | M1 可复现 + M2 接缝 | 上游许可邮件 |
| W2 | M3 多语言 + 测试迁移（M5 前半） | 内容：人物小传启动 |
| W3 | M4 AI + golden/分享/无障碍 | 内容：城池/地名表 |
| W4 | M5 收尾 + M6 发布 | 上架材料 |

---

## 7. 风险与外部阻塞

| 风险 | 影响 | 应对 |
|---|---|---|
| 上游书面许可未取 | iOS 上架阻塞 | 邮件/issue；不行则只发源码 |
| 中国区审图号 | 中国区上架不可行 | 中国区不上架，明确说明 |
| 内容产能 | R9 无法速成 | 工程验收与内容验收分离；内容按批次 |
| 包复杂度失控 | 合并语义难验证 | 契约 + 正反自测；禁止隐式合并 |
| 第三语言质量 | 机器翻译误伤专名 | 术语表 + 人审 + stale 门禁 |

---

## 8. 验收矩阵（当前）

| 需求 | 状态 | 证据（可复跑） |
|---|---|---|
| R1 干净 clone 可构建 | **PASS** | `bash scripts/accept.sh --clone`：232 个 base 文件入库，clone 后 jvmTest 绿 |
| R2 整包/音频不入库 | **PASS** | `git ls-files` 无 `atlas.json.gz` 与 `audio/`；`.gitignore` 精确到文件 |
| R3/R4 包契约与合并规则 | **PASS** | `PackResolverTest` 7 + `PackStoreTest` 5（装载/拒绝/选择） |
| R5 多源 | **PASS（own 源）** | `tools/ingest/adapters/own.py` + 5 条单测；合并同 id 即报错，不猜覆盖 |
| R6 资产源 | **PASS** | `AtlasRepository` 默认走 `defaultAssetSource()`；`AssetSourceTest` 5 + `DirectoryAssetSourceTest` 2；三端 actual 编译通过 |
| R7 严格解析 | **PASS（manifest + 包清单）** | `schemaVersion=3` 不符即拒绝；包清单未知字段报错；基础数据仍宽松，M3 随 canonical v3 收紧 |
| R8 语言包 | ✅ PASS | 界面文案覆盖率 **98.8%**（译文 240/244，路由 241/244；`core/` 诊断 50 条、数据专名 179 条、含 `$` 模板 90 条不计入分母并单独打印）；canonical 实体 id 顺序无关性有测试 |
| R10 AI 工具层 | ✅ PASS | `AtlasQueryToolsTest` 8 条；`AiOrchestratorTest` 4 条（工具循环、无引用即失败、工具失败不吞、步数上限） |
| R11 BYO key | **PASS** | Android Keystore AES-GCM / iOS Keychain / JVM 内存；设置页可录入/清除；未配置时 AI 明确报「未配置」 |
| R12 评测集 | ✅ PASS | 50 条用例（事件 20/人物 15/地名 10/快照 5），检索基线 **50/50 命中、未解析引用 0**；已入 `accept.sh` |
| R13 分享/无障碍/性能 | **PASS** | 系统 share sheet（Android chooser / iOS UIActivityViewController，JVM 空实现）；`a11y_check.py` 全仓 89 文件 0 漏标 + 自测；冷启动基线 615ms/阈值 861ms；人工清单见 `docs/ACCESSIBILITY.md` |
| R14 音频分发 | **PASS（源站直下）** | 5 首按需从 Wikimedia Commons 下载（OggS 校验 + 原子落盘 + 失败提示）；逐首来源见 `DATA_PROVENANCE.md`；自建镜像可后续用 `AudioStore` 覆写 |
| R15 回归网 | **PASS** | 354 测试全绿；20 个旧测试全部迁回（19 个适配）；golden 5 页基线 + 逐像素门禁（0.002% 复采差异） |
| R16 CI | **PASS** | `.github/workflows/ci.yml` 在 push/PR 跑 jvmTest + assembleDebug + ingest 测试 + 发布自测；数据门禁由 `vars.ATLAS_URL` 启用（未配时显式 SKIP 并写明原因） |
| R17 许可与出处 | **PASS** | `NOTICE`/`THIRD_PARTY_LICENSES`/`DATA_PROVENANCE`/`LICENSE-EXCEPTION-APPSTORE` |
| R18 发布 | **PASS** | 远端 `github.com/kexuejin/yuji`（private 起步）；tag `v0.2.0`；Release 附件：`atlas-data-v1.zip`（含逐文件 sha256 清单）+ `yuji-audio-v1.zip`（5 首 public domain） |

### 8.1 本轮验收输出（2026-12-05）

| 门禁 | 结果 |
|---|---|
| jvm 单测（195） | PASS |
| Android debug 构建 | PASS |
| ingest 单测（11） | PASS |
| 发布包自测 | PASS |
| 数据分片一致性 | PASS |
| 数据门禁自测（5） | PASS |
| canonical 等价门（224/224） | PASS |
| 干净 clone 构建 | PASS |

## 9. 基线档案（Baseline Profile）

目标：把启动与首屏交互的热点方法提前 AOT 编译，降低冷启动与首次交互的解释执行开销。

材料在 `androidApp/src/main/baseline-prof.txt`（**必须放 `src/main`**；放 `src/release` 不会被 AGP 的 mergeReleaseArtProfile 合并），由 `:baselineprofile` 模块（`com.android.test` + Macrobenchmark）现场采集：

```bash
./gradlew :baselineprofile:connectedBenchmarkAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.enabledRules=BaselineProfile
```

- 采集脚本：`baselineprofile/src/main/java/app/yuji/atlas/baselineprofile/BaselineProfileGenerator.kt`（启动、关引导卡、地图平移/双指缩放/全图、时间轴拖拽、人物列表、人物卡与关系图交互）。改这些关键路径的 UI 后要重新采集，否则 profile 与真实热点漂移。
- 产物拷回：`baselineprofile/build/outputs/connected_android_test_additional_output/benchmark/connected/<设备名>/BaselineProfileGenerator_startupAndAtlasInteractions-startup-prof.txt` → 覆盖 `androidApp/src/main/baseline-prof.txt`。
- 构建期 AGP 会把它与依赖带来的 profile 合并为 APK 内 `assets/dexopt/baseline.prof`；`release.yml` 有门禁校验该资产存在（缺失说明没合并成功）。
- 生效机制：系统安装时 dexopt 用包内 profile（filter=`speed-profile`）；`adb install` 走 streaming 安装不触发 dexopt，本地验证要先启动一次让 `ProfileInstaller` 落盘，再
  `adb shell cmd package compile -m speed-profile -f app.yuji.atlas`，`dumpsys package dexopt` 应显示 `status=speed-profile`。
  注意 `cmd package compile --reset` 会连 profile 一起清掉，之后需重装应用才会再次安装 profile。
- 实测（Pixel 6 / API 35，release 包，5 次取中位）：冷启动 **161ms → 119ms（−26%）**；稳态平移 ~19ms 不变。
  「启动后第一次拖动在 ~20ms 与 ~30ms 之间二态」与 AOT 无关（两种状态下都会出现），别拿基线档案当它的解药。

## 10. 变更记录

- 2026-12-05 v1.3：M2b——扩展包事件端到端生效（按年份区间 + dynastyKey 叠加，overlay/override/replace 与运行期共用同一份 `ContentMerge`）、设置页展示已装/被拒包、own 第二源适配器、包清单严格解析；209 测试。
  包声明口径：`scope.dynasties` 写 key（`tang`），也接受中文名（`唐`）；快照名 `s_beisong_a0` 由 `DynastyKeys.of` 解析成 key，不靠中文串猜。
- 2026-12-05 v1.2：M2 运行时接缝落地——AtlasRepository 接 AssetSource（外部目录→内置兜底）、DirectoryAssetSource 三端实现、manifest schemaVersion 校验、PackStore 装载与选择；195 测试。
- 2026-12-05 v1.0：合并此前 review/审计/多源包/多语言/AI 结论，建立 M0–M6 与验收矩阵；落地 M0 契约与 `accept.sh`。
