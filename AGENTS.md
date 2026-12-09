# AGENTS.md — 给在这个仓库里干活的人（和 agent）

## 这是什么

禹迹（Tracks of Yu）：Compose Multiplatform 写的历史地图 App。按年份看疆域变迁，
点地名看沿革，人物与事件跟着年份走。Android / iOS 共用一套 Kotlin（commonMain），
两个薄壳只做平台接线。

## 硬约束（违反即拒收）

1. **禁止依赖 `kapp-lib`**。这是开源前提：仓库必须只依赖公开可获取、许可兼容的库。
2. **不引入闭源 SDK**。新增依赖必须是开源且 GPL-3.0 兼容；不确定就问，别先加。
3. **数据许可红线**：上游 `prefecture`（CHGIS V6 + Hartwell）与 `modern provinces`（DataV）
   两层的几何**不得**进入本仓库或产物；任何截图/导出同样受限。打包门禁会拦。
4. **数据分层**：base 拆片（`snapshots/`、`layers/`）与文本（`lore.json.gz`、`event_sources.json` 等）
   入库，保证 clone 即可构建；整包 `atlas.json.gz`、音频、`data/raw/`、`data/baseline/` 不进 git，
   走 Release 资产，由 `scripts/fetch-atlas.sh` 按 sha256 装配。
5. **不提交**：设备序列号、机器路径、签名证书、任何 key。
6. 对外自称「第三方/非官方」，不得写成上游官方项目；上游归属写在 `NOTICE`。

## 目录

```
atlasCore/src/commonMain/kotlin/app/yuji/atlas/
  model/     纯数据契约（快照、事件、人物、沿革）
  data/      AtlasRepository（读 bundle、分片懒加载）、NarrativeStore
  engine/    时间轴、行旅播放器、寻址判分、关系图、提及索引
  core/      AssetSource、Gzip、Pack 协议、AI 工具与编排
  map/       投影、碰撞标注、探测、地形瓦片规划（纯算法）
composeApp/src/commonMain/kotlin/app/yuji/atlas/
  map/       地图 Canvas 绘制、位图缓存、相机手势
  ui/        主题 token、组件、页面、控制器
  voice/     TTS 接口与平台实现
  core/      平台目录/密钥/音频/Pack 存储与 Hearth 桥接
tools/build-data/   上游数据 → bundle（fetch_vendor → export → sanitize → build → split）
tools/ingest/       数据源注册表、canonical、许可策略、等价门
data-sources/       数据源清单（许可、ref、adapter）
tests/golden/       视觉基准与三态门禁
```

## 常用命令

```bash
./gradlew :androidApp:assembleDebug          # Android
./gradlew :atlasCore:jvmTest :composeApp:jvmTest # 引擎与 UI 单测（含真实数据用例）
./gradlew :composeApp:linkDebugFrameworkIosSimulatorArm64
bash scripts/check.sh                        # 本地全量闸
bash scripts/fetch-atlas.sh                  # 装配数据（需网络）
python3 tools/ingest/check_equivalence.py --self-test
python3 tools/build-data/verify_split.py
```

## 提交规范

- `type(scope): 一句话中文标题`，body 写「为什么」与「怎么验收」。
- 一个提交只做一件事；测试跟代码同提交；门禁跟它守护的东西同提交。
- 改 UI 必须重录 golden 基准并在提交里说明；改引擎必须有单测。
- 不允许 `--no-verify` 绕过；不允许把 `.gitignore` 里的东西硬加进来。
