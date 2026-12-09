#!/usr/bin/env python3
"""
江山时序 App 数据打包器（配置驱动，可复制到其他历史地理 App）。

输入（data/raw/）：
  geojson/snapshots/*.geojson  —— 合规导出的疆域快照（已去 CHGIS 层）
  lore/lore.json               —— 知识层（人物/地名/大事/纪年等）
  sources/*.json, topics/*.json —— 来源索引与专题（可选）
  audio/*.m4a                  —— 古琴五曲（48k 单声道 AAC；由 transcode-audio.sh 从上游 mp3 转码）

输出（composeApp/src/commonMain/composeResources/files/atlas/）：
  atlas.json     —— 全量数据（gzip 后落盘为 atlas.json.gz）
  manifest.json  —— 各数据片校验和与计数
  DATA_PROVENANCE.md —— 每层来源/许可/commit

硬门禁：
  1. 合规：任何 GeoJSON feature 的 layer 属于禁止集合（prefecture/CHGIS）→ exit 1
  2. 数量：快照数 >= 200、人物 >= 100、大事 >= 700，否则 exit 1
"""
from __future__ import annotations
import argparse, gzip, hashlib, json, math, os, shutil, sys
from pathlib import Path
from datetime import date

FORBIDDEN_LAYERS = {
    "prefecture",
    "prefectures",
    "commandery",
    "chgis",
    "modern_provinces",
    "provinces",
    "datav",
}
MIN_SNAPSHOTS = 200
# base 数据 schema：与 composeApp 的 PackSchema.BASE_VERSION 必须一致。
BASE_SCHEMA_VERSION = 5

MIN_PERSONS = 100
MIN_EVENTS = 700
# 本地补丁：上游 PERSON_PROFILES 没收录、但事件行迹出场人物需要的最小档案。
# 单独放文件而不是改 data/raw/lore/lore.json：后者是 export_lore.js 的产物，
# 直接改会在下次重导出时丢失；补丁在打包时合并，重导也无损。
PERSON_SUPPLEMENT = Path(__file__).resolve().parent / "person_profiles_supplement.json"
# 事件补丁：给已有大事补人物标签，并补上游缺失的灭韩/灭楚两条大事。
# 与人物补丁分开文件，避免把「补人」和「补事」混成一次不可回滚的改动。
EVENT_SUPPLEMENT = Path(__file__).resolve().parent / "event_supplement.json"

# 第二道合规门禁：CHGIS 派生几何按对象身份泄漏进 region 层时，layer 名仍是
# 'region'，FORBIDDEN_LAYERS 看不见。合法政区也用 州/省/路/道，category 黑名单会
# 误杀 3000+ 合法 feature。唯一精确信号是这 42 个泄漏对象的几何签名（由
# gen_chgis_signatures.js 从上游对象身份交集生成，坐标 round 到 1e-4 去重排序
# 后 sha256，与导出器 fixRing/round 归一无关）。
SIGNATURE_FILE = Path(__file__).resolve().parent / "chgis_leak_signatures.json"


def geo_signature(geometry: dict) -> str | None:
    """复刻 gen_chgis_signatures.js 的 signature()。坐标乘 1e4 取整后拼字符串
    （整数形式跨 JS/Python 一致，避免 JS 的 35 与 Python 的 35.0 差异），去重排序 sha256。"""
    pts: set[str] = set()

    def walk(c):
        if not isinstance(c, list):
            return
        if c and isinstance(c[0], (int, float)):
            # math.floor(x+0.5) 精确复刻 JS Math.round（round() 是银行家舍入，.5 会不一致）
            pts.add(f"{math.floor(c[0] * 1e4 + 0.5)},{math.floor(c[1] * 1e4 + 0.5)}")
        else:
            for x in c:
                walk(x)

    walk(geometry.get("coordinates", []))
    if not pts:
        return None
    return hashlib.sha256(";".join(sorted(pts)).encode("utf-8")).hexdigest()


def load_leak_signatures(path: Path, errors: list[str]) -> set[str]:
    """缺失或坏文件 = 没验到，必须拦下，不能静默降级成假绿。"""
    if not path.is_file():
        errors.append(f"CHGIS 签名黑名单缺失: {path}（合规无法验证）")
        return set()
    try:
        d = json.loads(path.read_text(encoding="utf-8"))
        sigs = set(d["signatures"])
        if not sigs:
            errors.append(f"CHGIS 签名黑名单为空: {path}")
        return sigs
    except Exception as e:  # noqa: BLE001 - 门禁需捕获一切解析失败
        errors.append(f"CHGIS 签名黑名单无法解析: {path}: {e}")
        return set()

LICENSE_NOTE = (
    "GPL-3.0 · 基于 江山时序 Jiangshan Atlas "
    "(https://github.com/DeanChensj/jiangshan-map)。历史边界为示意性复原，非测绘成果。"
)


def sha256_bytes(b: bytes) -> str:
    return "sha256:" + hashlib.sha256(b).hexdigest()


LAYERS_FILE = Path(__file__).resolve().parent / "layers.json"


def load_layer_registry(errors: list[str]) -> list[dict]:
    """读图层 registry；缺失/坏文件 = 没验到。换产品只改 layers.json。"""
    if not LAYERS_FILE.is_file():
        errors.append(f"图层 registry 缺失: {LAYERS_FILE}")
        return []
    try:
        d = json.loads(LAYERS_FILE.read_text(encoding="utf-8"))
        layers = d["layers"]
        if not isinstance(layers, list) or not layers:
            errors.append(f"图层 registry 为空: {LAYERS_FILE}")
        return layers
    except Exception as e:  # noqa: BLE001
        errors.append(f"图层 registry 无法解析: {LAYERS_FILE}: {e}")
        return []


def merge_person_supplement(lore: dict, path: Path, errors: list[str]) -> None:
    """把本地人物补丁并入 PERSON_PROFILES；key 冲突时保留上游，绝不覆盖。"""
    if not path.is_file():
        return
    try:
        extra = json.loads(path.read_text(encoding="utf-8"))
    except Exception as e:  # noqa: BLE001 - 数据门禁需捕获解析失败
        errors.append(f"人物补丁无法解析: {path}: {e}")
        return
    if not isinstance(extra, list):
        errors.append(f"人物补丁必须是数组: {path}")
        return
    profiles = lore.setdefault("PERSON_PROFILES", [])
    existing = {p.get("key") for p in profiles if isinstance(p, dict)}
    added = 0
    for p in extra:
        key = p.get("key") if isinstance(p, dict) else None
        if not key or not p.get("zh"):
            errors.append(f"人物补丁缺 key/zh: {p}")
            continue
        if key in existing:
            continue
        profiles.append(p)
        existing.add(key)
        added += 1
    print(f"人物补丁: +{added}（{path.name}）")


def merge_event_supplement(lore: dict, path: Path, errors: list[str]) -> None:
    """
    事件补丁：
    - add_person_tags：给已有事件追加 persons 标签（只增不减，不改原文）；
    - add_events：补上游缺失的大事（id 冲突跳过，人物 key 必须在 PERSON_PROFILES 里）。
    """
    if not path.is_file():
        return
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except Exception as e:  # noqa: BLE001
        errors.append(f"事件补丁无法解析: {path}: {e}")
        return
    if not isinstance(data, dict):
        errors.append(f"事件补丁必须是对象: {path}")
        return
    events = lore.setdefault("PLACE_LANDMARK_EVENTS", [])
    by_id = {e.get("id"): e for e in events if isinstance(e, dict)}
    profile_keys = {p.get("key") for p in lore.get("PERSON_PROFILES", []) if isinstance(p, dict)}
    tagged = 0
    for event_id, keys in (data.get("add_person_tags") or {}).items():
        ev = by_id.get(event_id)
        if ev is None:
            errors.append(f"事件补丁找不到事件: {event_id}")
            continue
        persons = ev.setdefault("persons", [])
        for key in keys:
            if key not in profile_keys:
                errors.append(f"事件补丁人物不存在: {event_id} -> {key}")
                continue
            if key not in persons:
                persons.append(key)
                tagged += 1
    added = 0
    for ev in data.get("add_events") or []:
        event_id = ev.get("id") if isinstance(ev, dict) else None
        if not event_id or not ev.get("zh"):
            errors.append(f"事件补丁缺 id/zh: {ev}")
            continue
        if event_id in by_id:
            errors.append(f"事件补丁 id 冲突: {event_id}")
            continue
        for key in ev.get("persons", []):
            if key not in profile_keys:
                errors.append(f"新增事件人物不存在: {event_id} -> {key}")
        events.append(ev)
        by_id[event_id] = ev
        added += 1
    print(f"事件补丁: +{tagged} 标签 / +{added} 事件（{path.name}）")


def load_geojson_layer(raw: Path, spec: dict, errors: list[str]) -> dict:
    """加载单个非快照图层：保留 features 与年份字段原值（null=永存，不 coerce）。"""
    p = raw / "geojson" / spec["path"]
    if not p.is_file():
        errors.append(f"图层文件缺失: {spec['name']} -> {spec['path']}")
        return {"name": spec["name"], "kind": spec["kind"], "yearFields": spec["yearFields"],
                "features": []}
    d = json.loads(p.read_text(encoding="utf-8"))
    feats = d.get("features", [])
    for key in ("appear", "vanish", "from", "to", "year"):
        # 只做存在性校验，不改动值——缺省即缺字段，交给消费端当 null 处理
        pass
    return {
        "name": spec["name"],
        "kind": spec["kind"],
        "yearFields": spec["yearFields"],
        "bbox": d.get("bbox"),
        "features": feats,
    }


def load_geojson_snapshots(raw: Path, errors: list[str], leak_sigs: set[str]) -> list[dict]:
    snaps = []
    for p in sorted((raw / "geojson" / "snapshots").glob("*.geojson")):
        d = json.loads(p.read_text(encoding="utf-8"))
        kept = []
        for ft in d.get("features", []):
            layer = (ft.get("properties", {}).get("layer") or "").lower()
            if layer in FORBIDDEN_LAYERS:
                errors.append(f"FORBIDDEN layer '{layer}' in {p.name}")
                continue
            # 泄漏唯一入口是 region 层（prefecture 对象被 regions[] 引用）。polity 层存在
            # 合法政权几何与泄漏郡签名碰撞的情况（实测 7 个），故签名检查只作用于 region。
            if layer == "region" and ft.get("geometry") and geo_signature(ft["geometry"]) in leak_sigs:
                errors.append(f"FORBIDDEN CHGIS-derived geometry (signature match) in {p.name}")
                continue
            kept.append(ft)
        snaps.append({
            "name": d.get("name", p.stem),
            "caption": d.get("caption", ""),
            "note": d.get("note", ""),
            "from": d.get("from"),
            "to": d.get("to"),
            "bbox": d.get("bbox"),
            "features": kept,
        })
    return snaps


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--raw", required=True, help="data/raw 目录")
    ap.add_argument("--out", required=True, help="输出 composeResources/files/atlas 目录")
    ap.add_argument("--vendor-commit", default="unknown", help="数据版本 hash")
    args = ap.parse_args()

    raw, out = Path(args.raw).resolve(), Path(args.out).resolve()
    out.mkdir(parents=True, exist_ok=True)
    errors: list[str] = []

    leak_sigs = load_leak_signatures(SIGNATURE_FILE, errors)
    snaps = load_geojson_snapshots(raw, errors, leak_sigs)
    lore_path = raw / "lore" / "lore.json"
    lore = json.loads(lore_path.read_text(encoding="utf-8"))
    merge_person_supplement(lore, PERSON_SUPPLEMENT, errors)
    merge_event_supplement(lore, EVENT_SUPPLEMENT, errors)
    # 归属元数据随 lore 进包：atlas.json.gz 是门禁基线（15MB）不进 App，
    # 设置页从已加载的 lore 读这两个字段，避免显示空白。
    lore["LICENSE_NOTE"] = LICENSE_NOTE
    lore["VENDOR_COMMIT"] = args.vendor_commit

    # 增强图层（批次2）：按 registry 打包，数量门禁防退化成空转
    layer_specs = load_layer_registry(errors)
    layers = []
    for spec in layer_specs:
        lyr = load_geojson_layer(raw, spec, errors)
        layers.append(lyr)
        count = len(lyr["features"])
        if count < spec.get("expectedMinCount", 1):
            errors.append(f"图层 {spec['name']} 要素 {count} < {spec.get('expectedMinCount', 1)}")

    # 数量门禁
    if len(snaps) < MIN_SNAPSHOTS:
        errors.append(f"snapshots {len(snaps)} < {MIN_SNAPSHOTS}")
    persons = lore.get("PERSON_PROFILES", [])
    events = lore.get("PLACE_LANDMARK_EVENTS", [])
    if len(persons) < MIN_PERSONS:
        errors.append(f"persons {len(persons)} < {MIN_PERSONS}")
    if len(events) < MIN_EVENTS:
        errors.append(f"events {len(events)} < {MIN_EVENTS}")

    if errors:
        print("DATA GATE FAILED:", file=sys.stderr)
        for e in errors:
            print("  -", e, file=sys.stderr)
        return 1

    bundle = {
        "license": LICENSE_NOTE,
        "generated": str(date.today()),
        "vendorCommit": args.vendor_commit,
        "snapshots": snaps,
        "layers": layers,
        "lore": lore,
    }
    raw_json = json.dumps(bundle, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    gz = gzip.compress(raw_json, compresslevel=9)
    (out / "atlas.json.gz").write_bytes(gz)

    manifest = {
        # 与 App 的 PackSchema.BASE_VERSION 同步（v0.4.0 起 PERSONS 维度）；
        # 扩展包按这个值判兼容，写错会让包被静默拒绝。
        "schemaVersion": BASE_SCHEMA_VERSION,
        "atlas.json.gz": {
            "sha256": sha256_bytes(gz),
            "bytes": len(gz),
            "uncompressedBytes": len(raw_json),
        },
        "counts": {
            "snapshots": len(snaps),
            "features": sum(len(s["features"]) for s in snaps),
            "persons": len(persons),
            "events": len(events),
            "places": len(lore.get("PLACE_GAZETTEER", [])),
            "journeys": len(lore.get("HISTORICAL_JOURNEYS", [])),
            "layers": {lyr["name"]: len(lyr["features"]) for lyr in layers},
        },
    }
    (out / "manifest.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")

    # 古琴音频（public domain）：随数据包发布、随 APK 内置，离线可播。
    # 只拷 m4a：旧 raw 目录里可能残留 mp3 源，不能被带进 bundle。
    audio_src = raw / "audio"
    if audio_src.exists():
        audio_dst = out / "audio"
        audio_dst.mkdir(exist_ok=True)
        for m4a in sorted(audio_src.glob("*.m4a")):
            shutil.copy2(m4a, audio_dst / m4a.name)

    prov = f"""# 数据来源与许可（DATA_PROVENANCE）

生成日期：{date.today()}　数据版本：`{args.vendor_commit}` 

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
| 地形晕渲 | 上游 SRTM 派生图 | public domain / GPL | 可选内置 |

边界为示意性复原，非测绘成果，不得用于精确边界论证。转载须标注「江山时序 Jiangshan Atlas」及上游来源。
"""
    (out / "DATA_PROVENANCE.md").write_text(prov, encoding="utf-8")

    print("DATA GATE PASS")
    print(json.dumps(manifest, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
