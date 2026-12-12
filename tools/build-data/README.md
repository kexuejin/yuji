# 数据管线（可复制）

这套管线的目标：把「江山时序」的上游 GPL 数据，变成 App 可内置、可验证、可追溯的数据包。
设计成**配置驱动、数据无关**——换一个历史地理项目，只需改数据源和清单，管线脚本不动。

## 五个步骤

```bash
# 0. 拉上游（sparse shallow clone，只取 data/js/scripts/assets）
bash tools/build-data/fetch_vendor.sh

# 1. 合规导出疆域 GeoJSON（关键：不带 --with-prefectures，排除 CHGIS）
#    用绝对路径：上游脚本旧版把相对路径锚在脚本目录，会写到 vendor 内部
ROOT="$(pwd)"
node tools/vendor/jiangshan-map/scripts/export_geojson.js "$ROOT/data/raw/geojson"
#   产物默认也排除 1949+（PRC + 现代省界），见偏差台账 D2
#   注意：上游导出仍可能把 CHGIS 郡/州几何经 regions[] 泄漏进 region 层（身份交集，
#   光看 layer 挡不住）。vendor/ 是 gitignore 第三方，改上游脚本不进版本控制，
#   所以用本项目自带的后处理按几何签名剔除（幂等）：
python3 tools/build-data/sanitize_geojson.py --raw data/raw

# 2. 导出知识层（人物/行迹/城市/大事/纪年）
node tools/build-data/export_lore.js tools/vendor/jiangshan-map data/raw/lore

# 3. 古琴音频（public domain）：上游 mp3 → 48k 单声道 AAC(m4a，5 首共约 10.2MB)。
#    转码需要 ffmpeg；--check 只做 体积/ftyp 盒校验，不依赖 ffmpeg。
bash tools/build-data/transcode-audio.sh
bash tools/build-data/transcode-audio.sh --check
#    产物 data/raw/audio/*.m4a 由 build_data.py 拷进 bundle 的 audio/，随 APK 内置。

# 3b. 地形晕渲瓦片（283 片 z5/6/7 webp → bundle，逐片校验尺寸/格式并写清单）
python3 tools/build-data/vendor_relief_tiles.py
#   门禁（不需要 vendor）：逐片 sha+字节、缺失/多余、总字节；--self-test 反向自测 4 例
python3 tools/build-data/vendor_relief_tiles.py --check
python3 tools/build-data/vendor_relief_tiles.py --self-test

# 4. 打包 + 门禁（gzip 压缩、计数校验、来源标注；含 7 个增强图层）
python3 tools/build-data/build_data.py \
  --raw data/raw \
  --out composeApp/src/commonMain/composeResources/files/atlas \
  --vendor-commit 0c941e83aa93cc084839550205b334055953e703

# 5. 拆分片（知识层 + 快照索引 + 每快照 gz + layers/*.json.gz），避免真机 OOM
python3 tools/build-data/split_atlas.py
```

## 门禁（都要反向自测，量具坏了要能发现）

```bash
# 合规门禁反向自测：注入 CHGIS/prefecture 层 → 必须 exit 1
python3 tools/build-data/test_gate.py

# 往返完整性门禁：解压后与源 GeoJSON 逐坐标比对（360万点）；篡改一个坐标 → 必须 exit 1
python3 tools/build-data/verify_bundle.py --raw data/raw \
  --gz composeApp/src/commonMain/composeResources/files/atlas/atlas.json.gz

# 分片门禁：快照 + 7 图层分片与 baseline 逐坐标一致；篡改分片 → 必须 exit 1
python3 tools/build-data/verify_split.py
```

> 重录 baseline 的纪律：合规修复删掉 CHGIS 泄漏后，整包与旧 baseline 必然不一致——这是
> **正当变化**。重录前必须证明「唯一差异就是泄漏要素」（批次2 已做：21 快照、456 泄漏、
> 其他差异 0），否则会把丢数据误当成修复。证明后 `cp atlas.json.gz data/baseline/atlas.json.gz`。

## 内容扩展包（v0.3+）

界面文案与「朝代精编包」走独立管线，与 base 数据（第 1–5 步）分开：

- **起草（离线、可选）**：先 `python3 tools/build-data/generate_pack_draft.py --dynasties tang --dry-run`
  看本地已有史料统计（不耗 token）；配置 `YUJI_LLM_BASE_URL` / `YUJI_LLM_MODEL` / `YUJI_LLM_API_KEY`
  （或本地 Ollama 的 `http://127.0.0.1:11434/v1`）后批量产出草稿到 `data/drafts/<id>/draft.json`。
  草稿**不入库**（`.gitignore` 已挡），必须人工逐条审校：年份、地名、人物 ID 要对得上 base，
  文案不得抄版权教材或现代论著——`_provenance` 与许可门禁会拦 AI 直出。
  可选环境变量：`YUJI_LLM_SESSION_ID`（OpenCode Go 必需 `x-opencode-session`）、`YUJI_LLM_MAX_TOKENS`
  （默认 8192，思考型模型建议 16384）、`YUJI_LLM_REASONING_EFFORT`（如 `none`；默认思考会烧掉
  12–15K 输出预算导致 JSON 截断）、`YUJI_LLM_REPAIR_TRIES`（质检有硬错时自动回喂错误让模型修，
  默认 0）、`YUJI_LLM_EXTRA_HEADERS` / `YUJI_LLM_USER_AGENT`（网关要求自定义 UA 时用）。
  常用参数：`--repair-only`（只修已有草稿不重新生成）、`--repair-tries N`、`--revalidate`
  （不发请求，用当前校验器重刷全部草稿的 `validationWarnings`）。
  两条硬约束：① 包默认**不能裸引用人物**——`events.persons` 与关系端点只能取 base 已收录 key
  或本包 `persons` 声明（v0.4.0 declare-before-use，见下）；② 包不能新增朝代 key，两晋要拆成
  `xijin`/`dongjin` 两个包（base 没有合并的 `jin`）。
- **新增人物（v0.4.0，PERSONS 维度）**：base 人物表（206 人）不是全史人物库，稀疏朝代必然
  缺主线人物。包可在顶层 `persons` 数组声明自有画像（0–8 位），声明后本包 events/relations
  才能引用，否则按悬空硬拦：
  `{key: "own_<dynasty>_pe_*", zh, en, dynastyKey, span: [生, 卒] 或 []（生卒不详）, aliases?, ruler?(君主填 true), _provenance: {source}}`。
  规则：key 必须 `own_` 前缀且不得与 base 重名（重名需整包 `merge: OVERRIDE` 走人审）；
  `_provenance.source` 必填；同一人物 key 只允许一个包声明（跨包引用会随卸包变死链）。
  base schema 已升到 4，旧包（`requiresBaseSchema ≤ 4`）继续放行，旧 App 会明确拒绝新包。
- **打包**：`python3 tools/build-data/build_packs.py`（可加 `--pack`）。三条纪律：`reviewedBy` 为空直接拒绝、
  重跑 `validate_draft()` 质检、确定性 gzip（mtime=0）+ 逐文件 sha256 后增量写 `packs/index.json`。
- **校验**：`python3 tools/build-data/verify_packs.py [--self-test]` 检查结构/许可白名单/sha256/维度声明/
  base schema 兼容，以及**悬空引用**（事件/关系/资源引用的人物、朝代 key 必须在 base lore 里真实存在，
  否则装包后点人物是死链）。每次改包都要跑；反向自测会注入篡改与悬空引用验证它能红。
- **示范包**：`xihan-wudi`（西汉文景至武帝）现在与其它朝代包同一条流水线：草稿在
  `data/drafts/xihan-wudi/draft.json`，由 `build_packs.py` 重建（7 维度：事件 / 关系 / 资源 /
  世界史 / 人物 / 专题 / 史源）。旧的手写生成脚本已退役到 `tools/build-data/legacy/`，仅作历史参考。
- **内容补全工具**（都走同一套「模型起草 → 确定性校验 → 写回草稿」，重跑幂等）：
  `fill_event_sources.py`（逐条史源）、`fill_person_bios.py`（人物小传，按素材量分档 150–500 字）、
  `fill_cities.py` / `fill_polities.py`（城池与政权，坐标/年份就近归并）、
  `fill_journeys.py --refresh`（行旅整条重建 + 英文侧派生；`--include-base` 允许把杨坚、唐玄宗这类 base 名人派生成行旅，key 用 base 人物 key）、`fill_arc_english.py` / `fill_event_stories_en.py`（英文长文）。
  口诀：**模型只负责写，工具负责判**——每条都要过 `validate_draft()` 或对应门禁，
  过不了的进 `validationWarnings` 而不是静默丢弃。
- **成语 / 典故（v0.5，IDIOMS 维度）**：`tools/build-data/fill_idioms.py` 起草，一条成语同时挂
  事件（`eventId`）、人物（`personKeys`）、地名（`placeModerns`）与年份（`year`），界面在事件卡 /
  人物卡 / 城池卡三处显示 chips。三条硬规则：①`CHENGYU` 必须恰好四字且拼音音节数等于汉字数；
  ②`sourceBook` 必须命中正史/先秦典籍白名单（网络来源不算出处）；③**跨包唯一**——
  `data/registry/idioms.json` 是权威归属表，同一成语只归一个包（`--sync-registry --apply` 可修表，
  `--check` 双向核对）。多进程并发写登记表用文件锁合并，不会互相覆盖。
- 门禁已接入 `scripts/check.sh` 与 `scripts/accept.sh`（verify_packs 反向自测 + 真实校验 + build_packs 自测）。

## 复制到其他项目

1. `fetch_vendor.sh` 改 `VENDOR` URL / `COMMIT` / sparse-checkout 目录。
2. `export_lore.js` 的 `KEYS` 数组改目标项目导出的知识键。
3. `build_data.py` 的 `FORBIDDEN_LAYERS` / `MIN_*` 计数阈值改目标约束。
4. 增强图层：改 `layers.json`（每层的 path/kind/yearFields/expectedMinCount）；Kotlin 侧
   `GeoProperties` 的年份字段与 `AtlasRepository.loadLayer` 无需改。
4. CHGIS 合规三件套：换上游后重跑 `node tools/build-data/gen_chgis_signatures.js`
   从新上游的对象身份交集重新生成 `chgis_leak_signatures.json` + `chgis_leak_sample.json`；
   `sanitize_geojson.py` 与 `build_data.py` 复用同一签名文件，无需改代码。若目标数据无此
   泄漏，签名文件为空数组即可（门禁自动跳过）。
5. 其余（gzip 打包、manifest、provenance、门禁）原样复用。

## 为什么不用上游的 VLQ bundle

见 [偏差台账 D1](../../docs/notes/deviations.md)：上游 `export_geojson.js` 是官方合规导出（默认去 CHGIS），复用它比自己解码 VLQ bundle 更稳；gzip 是标准方案，App 端用 KFlate 即可。
