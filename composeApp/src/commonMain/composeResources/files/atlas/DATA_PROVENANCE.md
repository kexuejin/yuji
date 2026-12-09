# 数据来源与许可（DATA_PROVENANCE）

生成日期：2026-12-09　数据版本：`0c941e83aa93cc084839550205b334055953e703` 

| 层 | 来源 | 许可 | 处置 |
|---|---|---|---|
| 疆域快照（snapshots） | 江山时序 `data/atlas/*.geojson` | GPL-3.0 | 经上游 `export_geojson.js`（**不带** `--with-prefectures`）合规导出 |
| 知识层（lore） | 江山时序 `js/lore_*.js` → `ATLAS_LORE_DATA` | GPL-3.0 | Node vm 导出 |
| 郡州府边界（prefectures） | CHGIS V6 / Hartwell | 学术非商用、不得再分发 | **已排除**（合规门禁强制） |
| 动态水系（rivers/lakes/hydro_labels） | 江山时序 `data/modern/*.geojson` | GPL-3.0 | 按 appear/vanish 年份过滤 |
| 廊道（corridors：长城/运河/丝路/海路） | 江山时序 `data/corridors.geojson` | GPL-3.0 | 按 from/to 年份过滤 |
| 城邑/里程碑（settlements/milestones） | 江山时序 `data/*.geojson` | GPL-3.0 | 按年份过滤，点要素 |
| 邻国（neighbors） | 江山时序 `data/neighbors.geojson` | GPL-3.0 | 静态面要素 |
| 古琴音频 | Wikimedia Commons | public domain | 内置：上游 mp3 转码 48k 单声道 m4a（约 10.2MB），随数据包/APK 分发 |
| 地形晕渲底图 | 上游 `assets/terrain_relief_mobile.webp`（墨卡托，预翘曲成等距经纬网格） | GPL-3.0 | 内置 `relief_warped.webp`（1410×900） |
| 地形晕渲瓦片 | 上游 `assets/terrain/{z}/{x}/{y}.webp`，由 AWS Terrain Tiles（公有领域 SRTM/GMTED2010/ETOPO1）渲染的羊皮纸色调晕渲 | 图片 GPL-3.0；DEM 公有领域 | 内置 283 片（z5/6/7，512px），放大到 2× 以上按层级铺，清单见 `data/relief_tiles.manifest.json` |

边界为示意性复原，非测绘成果，不得用于精确边界论证。转载须标注「江山时序 Jiangshan Atlas」及上游来源。
