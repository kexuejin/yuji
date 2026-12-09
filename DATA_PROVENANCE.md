# 数据来源与复算

## 上游

- 主仓库：https://github.com/DeanChensj/jiangshan-map （江山时序 Jiangshan Atlas）
- 钉住的提交：`0c941e83aa93cc084839550205b334055953e703`（`tools/build-data/fetch_vendor.sh` 校验）
- 政权轮廓上游：`polity` 轮廓派生自 https://github.com/aourednik/historical-basemaps （GPL-3.0）
- 许可：整仓 GPL-3.0；**例外两层不可再分发**（见 NOTICE）。App Store / TestFlight 的 GPLv3 §7 附加许可答复（仅覆盖 `DeanChensj` 个人独立版权部分）存档见 `docs/legal/upstream-appstore-permission.md`。

## 当前产物

| 项 | 值 |
|---|---|
| 整包 | `atlas.json.gz`，16,809,270 字节 |
| sha256 | `a2dbfd559f50202238b194fcbb675ce0ca20891bab43344c25ea27ff9c91e78a` |
| 快照 | 223（战国 → 当代代表年份） |
| 图层 | 7（河流/湖泊/水系标注/廊道/城邑/里程碑/邻国） |
| 附属 | settlements 1368、milestones 566、neighbors 27、地点 200、行旅 10、事件 899、人物档案 206 |
| 地形晕渲瓦片 | 283 片（z5/6/7，512px webp），12,476,504 字节，清单 `data/relief_tiles.manifest.json` |

基础拆片（`snapshots/`、`layers/`）与文本层入库以保证克隆即可构建；
整包 `atlas.json.gz` 与音频不进 git，`scripts/fetch-atlas.sh` 按 `data/atlas.manifest.json`
校验装配，发布时作为 Release 资产（`data-v1`）分发。

## 复算路径

```bash
bash tools/build-data/fetch_vendor.sh              # 拉上游并校验提交号
node tools/vendor/jiangshan-map/scripts/export_geojson.js data/raw/geojson
python3 tools/build-data/sanitize_geojson.py --raw data/raw/geojson
node tools/build-data/export_lore.js tools/vendor/jiangshan-map data/raw/lore
python3 tools/build-data/build_data.py \
    --raw data/raw --out composeApp/src/commonMain/composeResources/files/atlas \
    --vendor-commit 0c941e83aa93cc084839550205b334055953e703
python3 tools/build-data/split_atlas.py --src <out>/atlas.json.gz --out <out>
# 地形晕渲瓦片（上游 assets/terrain → bundle，写清单）
python3 tools/build-data/vendor_relief_tiles.py
```

## 剔除规则（为什么没有 CHGIS / DataV 层）

- `export_geojson.js` 不传 `--with-prefectures`，从源头不导出郡州府层；
- `sanitize_geojson.py` 用几何签名复核：同一批对象可能被 `regions[]` 引用，
  仅按图层名过滤会漏；
- `tools/build-data/chgis_layer_signatures.json` 是签名样本，
  `test_gate.py` 里有「CHGIS 几何伪装成 region 层」的反例，必须判红；
- `data-sources/registry.yaml` 里 `chgis`、`datav` 标 `redistribute: false`，
  `tools/ingest/policy.py` 在产物级再拦一次。

## 已知偏差

- 事件与人物补丁（灭韩/灭楚、4 条人物标签、4 份小传）在本地
  `tools/build-data/data/supplements/`，已在 2026-12-05 的回灌中并入整包；
  复算时若不含补丁，整包 sha 会不同，`verify_split.py` 会判红。
- 古琴音频随数据包发布、随 APK 内置（离线可播）：上游 5 首 public domain mp3 由
  `tools/build-data/transcode-audio.sh` 转码为 48k 单声道 AAC（m4a，合计约 10.2MB），
  `build_data.py` 拷进 bundle 的 `audio/`；音频本身不进 git（AGENTS.md 第 4 条），
  由 `atlas-data-v1.zip` 分发、`fetch-atlas.sh` 装配。首次点播时 `AudioStore` 把它落到
  外部数据目录再播，校验体积下限与 MP4 `ftyp` 盒标记。来源见上游 `lore` 的
  `GuqinTrack.ogg`（Wikimedia Commons，public domain）。
