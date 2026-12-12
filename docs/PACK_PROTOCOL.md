# 禹迹扩展包协议规范（Pack Protocol v1 / Base Schema v5）

本规范是「禹迹」扩展包体系的**单一权威契约**：既约束客户端运行期装载与在线安装，也约束 AI（如 OpenCode Go / Ollama）与自动化管线的批量产包和门禁验收。

---

## 一、双层协议全景

```text
[1. 生产协议：给 AI / Wikidata / 人工批量写]
  data/base-entity-index.json + data/drafts/<id>/draft.json
    ──▶ generate_pack_draft.py（校验 → 自动回修 → 单条隔离）
    ──▶ build_packs.py --emit-catalog（确定性 gzip + 产出 v1 包 + packs-catalog.json）

[2. 分发协议：给 App 端离线内置与在线安装]
  packs/index.json（内置）/ packs/installed.json（已装）/ packs-catalog.json（远端目录）
    ──▶ packs/<id>/manifest.json（v1 严格契约）+ <dimension>.json.gz
    ──▶ verify_packs.py（构建前） + PackStore / PackResolver / PackInstaller（运行期）
```

---

## 二、分发协议 v1（Runtime Distribution Contract）

### 2.1 目录与索引文件
- **内置索引**：`composeApp/src/commonMain/composeResources/files/atlas/packs/index.json`（`schemaVersion: 1`，声明 `{ "id", "path" }`）
- **本地安装索引**：`files/atlas/packs/installed.json`（同 `id` 覆盖内置索引）
- **远端发布目录**：`packs-catalog.json`（`schemaVersion: 1`，每项含 `id`, `version`, `versionName`, `kind`, `title`, `summary`, `description`, `author`, `updatedAt`, `homepage`, `license`, `manifestUrl`, `baseUrl`, `manifestSha256`）

### 2.2 `manifest.json`（v1 字段定义）
| 字段 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- |
| `protocolVersion` | 是 | `Int` | 固定为 `1`；客户端拒绝高于支持的协议版本 |
| `id` | 是 | `String` | 小写字母/数字/连字符（如 `xihan-wudi`、`tang-shi`） |
| `version` | 是 | `Int` | 整数构建/升级序号（`≥ 1`，用于单调比较升级） |
| `versionName` | 建议 | `String` | 语义化展示版本号（如 `1.0.0`、`2026.12.1`） |
| `title` | 建议 | `String` | 展示标题 |
| `summary` | 建议 | `String` | 一句话内容摘要 |
| `description` | 建议 | `String` | 扩展包详细说明（范围、史料取舍与适用场景） |
| `author` | 建议 | `String` | 作者或维护团队名称（如 `禹迹社区`） |
| `updatedAt` | 建议 | `String` | 最近更新 ISO 日期（`YYYY-MM-DD`，如 `2026-12-06`） |
| `homepage` | 否 | `String` | 可选主页、仓库或专题出处链接 |
| `kind` | 是 | `PackKind` | `CONTENT` / `GEOMETRY` / `TRANSLATION` / `ERRATA` |
| `merge` | 是 | `MergeMode` | `OVERLAY` / `OVERRIDE` / `REPLACE` |
| `priority` | 是 | `Int` | 优先级（`base=0`, `ERRATA=10`, `CONTENT=20`, `GEOMETRY=30`） |
| `source` | 是 | `String` | 必须在 `data-sources/registry.yaml` 登记且 `redistribute: true`（如 `own`, `upstream-atlas`, `wikidata`） |
| `license` | 是 | `String` | 白名单：`GPL-3.0`, `CC0-1.0`, `CC-BY-4.0`, `MIT`, `Apache-2.0` |
| `reviewedBy` | 条件 | `String?` | `merge=OVERRIDE` 时必填，否则拒绝 |
| `requiresBaseSchema` | 是 | `Int` | 当前对齐 `BASE_VERSION = 5`（包要求大于 App 版本则拒装） |
| `dependencies` | 否 | `PackDependency[]` | `[{ "id": "<pack-id>", "minVersion": 1 }]`，缺依赖则整包拒绝并报缺口 |
| `scope` | 是 | `PackScope` | `{ dynasties, from, to, dimensions, optionalDimensions }` |
| `files` | 是 | `PackFile[]` | `[{ path, dimension, sha256, bytes, uncompressedBytes }]` |
| `guideHints` | 否 | `String[]` | 装包后自动注入 AI 导游的视角提示 |

### 2.3 安全与体积硬上限（构建期 & 运行期双卡）
1. **单段安全文件名**：`files[].path` 只允许单段相对文件名（如 `relations.json.gz`），禁止 `/`、`\`、`..`。
2. **体积硬限**：
   - `uncompressedBytes ≤ 8 MiB`（`8 * 1024 * 1024` 字节，与 `KFlate maxOutputSize` 一致）；
   - 单压缩文件 `bytes ≤ 32 MiB`；单包总压缩体积 `≤ 64 MiB`。
3. **确定性 gzip**：必须用 `gzip(..., mtime=0)` 压制，`sha256` 与 `bytes` 逐字节对齐。
4. **许可红线**：严禁 `CHGIS`、`prefecture`、`DataV`、`cbdb`（`redistribute: false`）进入任何扩展包。

### 2.4 合并与向前兼容语义
- **合并语义（`atlasCore/.../core/pack/PackResolver.kt` & `PackOverlay.kt` 唯一口径）**：
  - `REPLACE`：同 `(dynasty, year, dimension)` 仅最高优先级生效；同优先级并列 `REPLACE/OVERRIDE` 判冲突拒绝。
  - `OVERLAY`：按 `(priority 升序, id 升序)` 逐层全部叠加，不因低优先级被丢弃。
- **向前兼容（优雅降级）**：
  - 运行期清单解码开启 `ignoreUnknownKeys = true`（构建期 `verify_packs.py` 仍严格拦截未定义字段防拼写错误）；
  - `scope.dimensions` 中的未知维度名会解码为 `Dimension.UNKNOWN`：若同时存在于 `scope.optionalDimensions` 则平滑跳过该维度并保留其余维度；否则整包拒绝并明确报错。

---

## 三、维度注册表（ACTIVE vs RESERVED）

> 原则：只有**运行期已接入加载渲染 + 构建门禁已覆盖**的维度才列入 `ACTIVE`；仅预留枚举名而不空画饼。

| 状态 | 维度 | 文件名 | 主键 | 核心字段与扩展点 |
| --- | --- | --- | --- | --- |
| `ACTIVE` | `PERSONS` | `persons.json.gz` | `key` | `key`（`own_` 前缀）, `zh`, `en`, `dynastyKey`, `span` (`[生, 卒]`), `aliases[]`, `descZh`（小传 150–600 字） |
| `ACTIVE` | `EVENTS` | `events.json.gz` | `id` | `id`, `dynastyKey`, `year`, `zh`, `en`, `site`, `siteEn`, `persons[]`, `coord`，可选 `storyZh`（80–220 字白话故事）/`storyEn`（60–170 词英文译文） |
| `ACTIVE` | `RELATIONS` | `relations.json.gz` | `id` | `fromKey`, `toKey`, `type`, `labelZh`, `noteZh`, `anchorEventId`, 可选 `fromYear`/`toYear`/`directed`/`evidenceKind`(`HISTORY`/`STRUCTURED_KB`/`LITERATURE`)/`externalId`/`sourceIds` |
| `ACTIVE` | `THEMES` | `themes.json.gz` | `id` | `id`, `titleZh`, `subtitleZh`, `dynastyKey`, `yearFrom`, `yearTo`, `personKeys[]`, `eventIds[]`, `cityModerns[]`（多视角关系图谱专题入口） |
| `ACTIVE` | `ARCS` | `arcs.json.gz` | `id` | `id`, `dynastyKey`, `stage`, `fromYear`, `toYear`, `titleZh`, `policyZh`, `causeZh`，可选 `titleEn`/`policyEn`/`causeEn`（英文界面用，缺失回退中文） |
| `ACTIVE` | `RESOURCES` | `resources.json.gz` | `id` | `id`, `kind`, `titleZh`, `creator`, `dynastyKeys[]`, `personKeys[]`, `eventIds[]` |
| `ACTIVE` | `WORLD_SYNC` | `world_sync.json.gz` | `id` | `id`, `fromYear`, `endYear`, `region`, `titleZh` |
| `ACTIVE` | `GEOMETRY` | `geometry.json.gz` | `(yearFrom, yearTo)` | `yearFrom`, `yearTo`, `features[]`（仅支持 `GEOMETRY` + `REPLACE`） |
| `ACTIVE` | `TEXT` | `translations.json` | `entries` | 界面文案翻译包（`schemaVersion`, `locale`, `entries`）；当前运行期仅支持 `locale=en`，构建期同样只放行 `en` |
| `ACTIVE` | `CITIES` | `cities.json.gz` | `modern` | `modern`, `coord`, `tagZh`, `descZh`, `tagEn`, `descEn`（城池/古今地名沿革补丁；`OVERLAY` 补缺、`OVERRIDE` 同 `modern` 替换）。门禁：`descZh` 120–320 字且含城名、`tagZh` ≤24、`tagEn` ≤60 无汉字、`descEn` 35–110 词无汉字；`coord` 必须与 base 地名坐标一致（±0.05），不许模型自造 |
| `ACTIVE` | `POLITIES` | `polities.json.gz` | `key` | `key`, `zh`, `en`, `titles[]`（字符串数组）, `from`, `to`, `seatZh`, `seatEn`, `aliases[]`, `rulersZh`（顿号分隔的**字符串**）, `rulersEn`, `keywords[]`, `summaryZh`, `summaryEn`（政权与年号表扩展）。门禁：`key` 必须 `own_<dynastyKey>_po_` 前缀、`summaryZh` 120–400 字且含政权名、`summaryEn` 60–180 词无汉字、`titles` 必须是数组 1–3 条、`rulersZh`/`rulersEn` 必须是顿号字符串且条目数相等（这两个字段类型与数组极易混淆，`verify_packs` 之前拦不住，已由 `generate_pack_draft.validate_draft` 加校验） |
| `ACTIVE` | `JOURNEYS` | `journeys.json.gz` | `key` | `key`, `titleZh`, `dynastyKey`, `shortZh`, `spanZh`, `color`, `stops[]`（`year` 必填且升序，`coord` 为 `[经度, 纬度]`），可选英文侧 `shortEn`/`titleEn`/`spanEn` 与站点级 `ancientEn`/`modernEn`/`titleEn`/`descEn`/`quoteEn`（给了就必须是英文，不许混汉字；缺译文时界面按字段回退中文）。**`key` 必须等于人物 key**：界面用 `journeyForPerson(personKey)`（键相等）判断某人有不有行迹，自造 `own_<朝>_journey_...` 会让数据在包里、人物页没有入口。人物可以是本包新增人物（`own_<dynastyKey>_` 前缀，如 `own_tang_pe_...`），也可以是 base 已收录人物（直接用其 base key，如 `tangxuanzong`／`hanwudi`）——名人行迹就是后一种，`fill_journeys.py --include-base` 会这么派生 |
| `ACTIVE` | `SOURCES` | `sources.json.gz` | `eventId` | `eventId`, `sources[]`（每条 `book` 必填，`loc`/`url` 可选；`eventId` 必须指向 base 或本包 EVENTS；`OVERLAY` 只补缺、`OVERRIDE` 同 id 替换） |
| `ACTIVE` | `IDIOMS` | `idioms.json.gz` | `id` | `id`（`own_<dynastyKey>_idm_` 前缀）, `idiomZh`, `pinyin`（小写+声调数字，音节数=汉字数）, `kind`(`CHENGYU`/`PROVERB`/`ALLUSION`), `meaningZh`(6–80 字), `meaningEn`(4–60 词), `storyZh`(60–320 字白话故事), `storyEn`(40–220 词), `year`, `dynastyKey`, `personKeys[]`, `eventId`, `placeModerns[]`, `sourceBook`, `sourceLoc`, `tags[]`。门禁：`CHENGYU` 必须恰好 4 个汉字；英文侧禁汉字；`sourceBook` 必须命中正史/典籍/文集笔记白名单（`verify_packs.IDIOM_SOURCE_BOOKS`），且 `sourceLoc` 必须写卷次/篇目（只有书名等于没给出处），网络来源与 `wikisource` 占位符不算出处；`personKeys`/`eventId` 必须可解析，且 `year` 与所挂事件必须**同年**（±2 年窗口会让「请君入瓮(690)」错挂到 688 年毁乾元殿这类语义漂移）。**跨包唯一**：`data/registry/idioms.json`（成语→包 id）是唯一权威源，同一条成语只能归一个包，包内多收/少收/登记缺失都会让 `verify_packs` 红 |

> 目前没有 `RESERVED` 维度：`SOURCES`/`IDIOMS` 均已接入运行期（`AtlasRepository.sourcesFor` / `idiomsForEvent` 等）与构建门禁。

---

## 四、AI 批量生产与验收闭环协议（Authoring Contract）

1. **导出基准实体索引**：
   ```bash
   python3 tools/build-data/export_entity_index.py
   ```
   输出 `data/base-entity-index.json`（含全量 base 人物 `key/zh/span`、城池 `modern/coord`、事件 `id/year`、朝代 key），AI 与外部脚本**优先复用既有 `key/id`**，仅缺少时才在 `PERSONS` 中新声明 `own_*` 人物。

2. **通过 OpenCode Go / Ollama 生成或校验 `draft.json`**：
   - 支持维度：`PERSONS` / `EVENTS` / `RELATIONS` / `THEMES` / `ARCS` / `RESOURCES` / `WORLD_SYNC`；
   - 运行模式：
     ```bash
     export YUJI_LLM_BASE_URL="https://opencode.ai/inference/go/openai/v1"
     export YUJI_LLM_API_KEY="..."
     export YUJI_LLM_MODEL="..."
     export YUJI_LLM_SESSION_ID="yuji-pack-batch-1"
     python3 tools/build-data/generate_pack_draft.py --dynasty tang --quarantine
     ```
   - 也支持外部产出的草稿直接过独立校验与隔离门禁：
     ```bash
     python3 tools/build-data/generate_pack_draft.py --validate-only data/drafts/<id>/draft.json --quarantine
     ```
   - 经确定性校验（生卒年穿越、坐标 120km、关系方向、`anchorEventId` 存在性、禁虚构作品）与回修仍失败的条目，开启 `--quarantine` 后自动移入 `draft["quarined"]` 并记录报错原因，不污染有效记录。

3. **补英文侧（可选但推荐，英文界面用）**：
   ```bash
   python3 tools/build-data/fill_arc_english.py --all --apply --workers 4
   python3 tools/build-data/fill_event_stories_en.py --all --apply --workers 4
   ```
   `policyEn`/`causeEn` 各 15–70 词；`storyEn` 60–170 词、不得含汉字、出现的数字必须能对上素材
   （素材里的阿拉伯数字、事件年份，或素材中文数字换算值，如「五十五万」= 550000）。
   两个工具都幂等：只补缺失项，重复跑不会覆盖人工改写。

4. **补三个「非模型自由发挥」维度（城池 / 政权 / 行旅）**：
   ```bash
   python3 tools/build-data/fill_cities.py   --all --apply   # 候选从事件 site 推导，坐标不许模型自造
   python3 tools/build-data/fill_polities.py --all --apply   # 候选是手工表（缺失的外族/割据政权）
   python3 tools/build-data/fill_journeys.py --all --apply   # 完全确定性派生，不调模型
   python3 tools/build-data/fill_journeys.py --all --apply --refresh  # 派生规则变更后整条重建
   ```
   三个工具都幂等（只补缺失）。关键约束：`CITIES.modern` 必须是 gazetteer 里的现代地名、`coord`
   与之差 ≤0.05；`POLITIES.key` 必须 `own_<dynastyKey>_po_` 前缀且 `titles` 是字符串数组、
   `rulersZh/rulersEn` 是顿号字符串；`JOURNEYS.key` **必须等于人物 key**（界面按人物 key 取行迹）。
   `JOURNEYS` 的英文侧是**派生**的，不是翻的：`titleEn`/`shortEn`/`spanEn` 与站点 `ancientEn`/
   `titleEn`/`descEn`/`quoteEn` 分别取自人物 `en`、事件 `siteEn`、`storyEn`，所以可以要求覆盖率
   100%（`AllShippedPacksTest` 正在断言这一点）；缺字段老包能解码，但一旦写了就不能是空串或混入汉字。

   > 派生规则改了以后必须跑一次 `--refresh`：`fill_journeys.py` 默认只补缺失，
   > 不加参数会让「数据里已有行旅但缺英文」的包永久停在旧形状。

5. **批量编译出包 + 远端目录 + 全量验包**：
   ```bash
   python3 tools/build-data/build_packs.py --emit-catalog packs-catalog.json
   python3 tools/build-data/verify_packs.py --self-test && python3 tools/build-data/verify_packs.py
   python3 tools/build-data/test_pack_pipeline.py
   ```
