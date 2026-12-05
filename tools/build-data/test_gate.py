#!/usr/bin/env python3
"""
数据合规门禁的反向自测（自包含，不依赖 data/raw）。

review P0-4 修复：旧版硬依赖被 gitignore 的 data/raw，干净克隆上直接 FileNotFoundError，
既不能证绿也不能证红。现在用 tempfile 合成最小 raw 数据集：
  - 基线：合成好数据 → build_data.py 必须 exit 0（绿）
  - 反向1：注入 prefecture 层 → 必须 exit 1（红）
  - 反向2：删减人物数量 → 必须 exit 1（红）
  - 三态：data/raw 缺失时给明确 SKIP 提示，不影响合成自测结论（不把"没验到"说成"验坏了"）

若 data/raw 存在，额外跑真实数据 integration 检查（可选，缺失不算失败）。
"""
import subprocess, sys, tempfile, json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
BUILDER = ROOT / 'tools/build-data/build_data.py'


BASE = {
    "snapshots": [
        {"name": f"s{i}", "from": i, "to": i + 1, "caption": "示意", "features": [
            {"type": "Feature", "properties": {"layer": "polity", "title": "秦"},
             "geometry": {"type": "Polygon", "coordinates": [[[100, 30], [101, 30], [101, 31], [100, 30]]]}}
        ]}
        for i in range(210)  # 满足 MIN_SNAPSHOTS=200
    ],
    "lore": {
        "PERSON_PROFILES": (
            [{"key": f"p{i}", "zh": f"人{i}"} for i in range(105)]  # >=100
            + [{"key": k, "zh": k} for k in ("wangjian", "wangben", "jingke", "xiangyan", "neishiteng")]
        ),
        # 事件补丁引用的 4 个 id 必须在：zhanguo:-227/-226/-225、qin:-221b
        "PLACE_LANDMARK_EVENTS": [
            {"id": f"e{i}", "year": i, "site": "长安"} for i in range(706)
        ] + [
            {"id": "zhanguo:-227", "year": -227, "site": "易水"},
            {"id": "zhanguo:-226", "year": -226, "site": "蓟"},
            {"id": "zhanguo:-225", "year": -225, "site": "大梁"},
            {"id": "qin:-221b", "year": -221, "site": "临淄"},
        ],  # >=700
    },
}

# 合成图层：数量必须过 expectedMinCount，否则基线会「假红」
LAYERS = [
    ("modern/rivers.geojson", "LineString", 150),
    ("modern/lakes.geojson", "Polygon", 50),
    ("modern/hydro_labels.geojson", "Point", 50),
    ("corridors.geojson", "LineString", 12),
    ("settlements.geojson", "Point", 1000),
    ("milestones.geojson", "Point", 400),
    ("neighbors.geojson", "Polygon", 20),
]


def make_raw(dest: Path, mutate=None) -> Path:
    """在 dest 下合成 data/raw 结构，返回路径。"""
    (dest / 'geojson/snapshots').mkdir(parents=True, exist_ok=True)
    (dest / 'lore').mkdir(parents=True, exist_ok=True)
    (dest / 'geojson/modern').mkdir(parents=True, exist_ok=True)
    coords = {
        "LineString": [[[100, 30], [101, 31]]],
        "Polygon": [[[100, 30], [101, 30], [101, 31], [100, 30]]],
        "Point": [110, 34],
    }
    for rel, geom_type, count in LAYERS:
        features = [
            {"type": "Feature", "properties": {"title": f"f{i}"}, "geometry": {"type": geom_type, "coordinates": coords[geom_type]}}
            for i in range(count)
        ]
        (dest / 'geojson' / rel).write_text(
            json.dumps({"type": "FeatureCollection", "features": features}, ensure_ascii=False), encoding='utf-8')
    data = json.loads(json.dumps(BASE))  # deep copy
    if mutate:
        mutate(data)
    for snap in data['snapshots']:
        (dest / 'geojson/snapshots' / f"{snap['name']}.geojson").write_text(
            json.dumps({"type": "FeatureCollection", **snap}, ensure_ascii=False), encoding='utf-8')
    (dest / 'lore/lore.json').write_text(json.dumps(data['lore'], ensure_ascii=False), encoding='utf-8')
    return dest


def run_build(raw: Path, out: Path) -> int:
    return subprocess.run([sys.executable, str(BUILDER), '--raw', str(raw), '--out', str(out),
                           '--vendor-commit', 'synthetic'], capture_output=True).returncode


def main() -> int:
    passed = failed = 0

    # 基线：合成好数据必须绿
    with tempfile.TemporaryDirectory() as td:
        raw = make_raw(Path(td) / 'raw')
        rc = run_build(raw, Path(td) / 'out')
        if rc == 0: passed += 1; print('PASS baseline (synthetic) green')
        else: failed += 1; print('FAIL baseline should be green, got', rc)

    # 反向1：注入 prefecture 层 → 必须红
    def inject_prefecture(d):
        d['snapshots'][0]['features'].append({
            'type': 'Feature', 'properties': {'layer': 'prefecture', 'title': 'CHGIS测试'},
            'geometry': {'type': 'Point', 'coordinates': [110, 34]}})
    with tempfile.TemporaryDirectory() as td:
        raw = make_raw(Path(td) / 'raw', inject_prefecture)
        rc = run_build(raw, Path(td) / 'out')
        if rc == 1: passed += 1; print('PASS inject prefecture -> red')
        else: failed += 1; print('FAIL inject prefecture should be red, got', rc)

    # 反向2：截断人物数 → 必须红
    def truncate_persons(d):
        d['lore']['PERSON_PROFILES'] = d['lore']['PERSON_PROFILES'][:5]
    with tempfile.TemporaryDirectory() as td:
        raw = make_raw(Path(td) / 'raw', truncate_persons)
        rc = run_build(raw, Path(td) / 'out')
        if rc == 1: passed += 1; print('PASS truncate persons -> red')
        else: failed += 1; print('FAIL truncate persons should be red, got', rc)

    # 反向3：注入真实 CHGIS 泄漏几何（layer 仍是合法的 'region'），
    # 只有几何签名门禁能抓住 → 必须红。这是对 review P0 那条「只注入
    # layer:prefecture 触发不到真实泄漏路径」假绿的针对性修复。
    sample_path = Path(__file__).resolve().parent / 'chgis_leak_sample.json'
    if sample_path.is_file():
        sample = json.loads(sample_path.read_text(encoding='utf-8'))
        def inject_chgis_leak(d, sample=sample):
            d['snapshots'][0]['features'].append({
                'type': 'Feature',
                'properties': {'layer': 'region', 'category': sample['category'], 'title': sample['title']},
                'geometry': sample['geometry'],
            })
        with tempfile.TemporaryDirectory() as td:
            raw = make_raw(Path(td) / 'raw', inject_chgis_leak)
            rc = run_build(raw, Path(td) / 'out')
            if rc == 1: passed += 1; print('PASS inject CHGIS leak geometry (layer:region) -> red')
            else: failed += 1; print('FAIL inject CHGIS leak geometry should be red, got', rc)
    else:
        failed += 1; print('FAIL chgis_leak_sample.json missing (reverse self-test unavailable)')

    # 可选：真实数据 integration（缺失时 SKIP，不把没验到说成验坏了）
    real = ROOT / 'data/raw'
    if real.is_dir() and any(real.rglob('*.geojson')):
        import shutil, tempfile as tf
        with tf.TemporaryDirectory() as td:
            raw = Path(td) / 'raw'
            shutil.copytree(real, raw)
            rc = run_build(raw, Path(td) / 'out')
            if rc == 0: passed += 1; print('PASS real data integration green')
            else: failed += 1; print('FAIL real data integration, got', rc)
    else:
        print('SKIP real data integration — data/raw 不存在（合成自测已覆盖门禁逻辑）')

    print(f'\n{passed} passed, {failed} failed')
    return 0 if failed == 0 else 1


if __name__ == '__main__':
    sys.exit(main())
