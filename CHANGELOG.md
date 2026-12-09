# 更新日志

格式参考 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/)，版本号遵循语义化版本。

## [Unreleased]

### 变更

- **古琴音频随包内置**：五首公版曲目转码 48k 单声道 AAC（m4a，合计约 10.2MB）进数据包与 APK，
  离线可播；点播时校验体积与 MP4 `ftyp` 盒标记后落盘，不再运行时下载
  （`tools/build-data/transcode-audio.sh` 转码，`AudioStore.ensure` 读内置资产）。
- **安装包瘦身**：去掉 APK 内重复的 compose resources 副本（APK 根那份）与运行时下载链路，
  debug APK 124 MB → 73 MB（已含内置音频；同一构建不含音频为 62 MB）；数据包约 56.7 MB（549 文件）。

## [0.3.1] - 2026-12-05

收敛数据来源表述：应用内不再展示上游提交号，数据归属只指向 DATA_PROVENANCE.md；README 只保留一处出处说明。历史提交中的旧表述一并清理。

## [0.3.0] - 2026-12-05

发布链条搬进 CI，本机不再需要手动打包。

### 新增

- **GitHub Actions 自动发布**：推送 `v*` tag 后自动跑单测、用仓库 Secret 签名、构建 APK、打运行期数据包（不含 56MB 整包）、生成 `SHA256SUMS` 并上传 Release；缺任一 Secret 时 fail closed，不产出未签名包。
- **签名密钥入库脚本** `scripts/set-signing-secrets.sh`：本机读取 keystore 并写入 4 个 Secret，值只走 stdin，可在任意目录运行；顺带生成本地 `signing.properties`。

### 变更

- dry-run 不触发签名，产物以 `-unsigned-dryrun` 后缀区分。

### 修复

- `GeoJsonDecodeTest` 不再依赖未入库的整包，改读已提交的数据分片，CI 恢复绿。

## [0.2.0] - 2026-12-05

首个对外发布版本。

### 新增

- **数据包契约**：内容/几何/翻译/勘误四类包（`PackManifest`），按朝代、年份、维度声明适用范围；`PackResolver` 在装载期校验（几何必须整层替换、替换必须覆盖全部年份、覆盖必须有人审），运行期按优先级决胜；`PackStore` 从 `packs/index.json` 装载并记录被拒原因。
- **AI 工具层**：五个只读查询工具（按年、按地、按人、附近、快照），返回必带 `Citation`；`AiOrchestrator` 强制引用、限制步数；自带 Key 接入（Android Keystore / iOS Keychain / JVM 内存）。
- **多语言**：翻译语言包（`TranslationPack`）与运行时语言解析（显式设置 > 系统语言 > 简体）；英文覆盖率门禁，当前 98.8%。
- **古琴音频按需下载**：五首公版曲目不随包，点击时下载并校验 Ogg 魔数后原子落盘。
- **系统分享**：卡片长按可分享深链（Android chooser / iOS 分享面板）。
- **质量门禁**：golden 五页截图逐像素比对、读屏名称检查（89 文件）、冷启动基线，全部接入 `scripts/accept.sh`。

### 变更

- 数据 schema 升到 3，应用拒绝装载 schema 不符的数据包。
- 英文界面文案键与源码对齐，数据专名（地名、朝名）不参与机翻统计。

### 修复

- 首启欢迎页残留旧项目名「江山时序」。
- CI 上的 `GeoJsonDecodeTest` 依赖未入库的整包，改为读已提交的分片。

## [0.1.0] - 2026-12-05

### 新增

- 从零重建的 26 个可检出提交：工程骨架、AGENTS/门禁、数据管线与整包复算、数据契约、投影/相机/图层、时间轴与行旅引擎、寻址、五页签（年谱/人物/寻址/古琴/设置）、深链、许可与出处、发布工具。
- `scripts/fetch-atlas.sh`：按 sha256 装配并校验整包。
- `tools/release-data.py`：打包 zip + 逐文件 sha256 清单，自带篡改自测。
