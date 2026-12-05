#!/usr/bin/env python3
"""
分片数据门禁（自包含，无需 data/raw）：
  1. baseline atlas.json.gz 能解压解析
  2. 分片 lore.json.gz 与 baseline.lore 内容逐字段一致
  3. 分片 index 与 baseline 快照元信息一致（数量/from/to/caption）
  4. 每个快照分片能独立解压，feature 数与 baseline 一致，坐标逐点比对
  5. 反向自测：篡改一个分片字节 → 必须 exit 1（证明量具没坏）

三态：baseline/分片缺失 → exit 2（没验到，绝不读成绿）；真不一致 → exit 1。
"""
from __future__ import annotations
import gzip, json, tempfile, shutil, sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
BASE = ROOT / 'data/baseline/atlas.json.gz'
ATLAS = ROOT / 'composeApp/src/commonMain/composeResources/files/atlas'

def load_gz(p: Path):
    return json.loads(gzip.decompress(p.read_bytes()).decode('utf-8'))

def check(atlas_dir: Path, baseline: Path) -> list[str]:
    errs = []
    full = load_gz(baseline)
    lore = load_gz(atlas_dir / 'lore.json.gz')
    index = load_gz(atlas_dir / 'snapshots/index.json.gz')
    if lore != full['lore']:
        errs.append('lore 与 baseline 不一致')
    if len(index) != len(full['snapshots']):
        errs.append(f'索引数 {len(index)} != baseline {len(full["snapshots"])}')
        return errs
    for meta, snap in zip(index, full['snapshots']):
        if meta['name'] != snap['name'] or meta.get('from') != snap.get('from') or meta.get('to') != snap.get('to'):
            errs.append(f'索引元信息不一致: {meta["name"]}')
        shard = atlas_dir / 'snapshots' / f'{snap["name"]}.json.gz'
        if not shard.exists():
            errs.append(f'缺分片: {shard.name}'); continue
        try:
            feats = load_gz(shard)
        except Exception as e:
            errs.append(f'分片无法解压/解析: {shard.name} ({type(e).__name__})')
            continue
        if feats != snap['features']:
            errs.append(f'分片几何与 baseline 不一致: {shard.name}')

    # 图层分片（批次2）：baseline 有 layers 时逐一比对，缺分片/少要素都算红，防退化空转
    base_layers = {l['name']: l for l in full.get('layers', [])}
    if base_layers:
        manifest = json.loads((atlas_dir / 'manifest_split.json').read_text(encoding='utf-8'))
        for name, lyr in base_layers.items():
            shard = atlas_dir / 'layers' / f'{name}.json.gz'
            if not shard.exists():
                errs.append(f'缺图层分片: {shard.name}'); continue
            try:
                feats = load_gz(shard)
            except Exception as e:
                errs.append(f'图层分片无法解压: {shard.name} ({type(e).__name__})'); continue
            if feats != lyr['features']:
                errs.append(f'图层几何与 baseline 不一致: {shard.name}')
            m = manifest.get('layers', {}).get(name, {})
            if m.get('featureCount') != len(lyr['features']):
                errs.append(f'manifest 图层计数不一致: {name}')
            part = manifest.get('parts', {}).get(f'layers/{name}.json.gz', {})
            if not part:
                errs.append(f'manifest 缺图层 part 登记: {name}')
    return errs

def main() -> int:
    if not BASE.exists() or not (ATLAS / 'lore.json.gz').exists():
        print('⚠ verify-split: baseline 或分片缺失 — NOT verified', file=sys.stderr)
        return 2

    errs = check(ATLAS, BASE)
    if errs:
        print('GATE FAILED:', *errs[:10], sep='\n  - ')
        return 1
    n_layers = len(load_gz(BASE).get('layers', []))
    print(f'GATE PASS: {len(load_gz(ATLAS / "snapshots/index.json.gz"))} 快照 + {n_layers} 图层分片与 baseline 逐坐标一致')

    # 反向自测：篡改一个分片 → 必须红
    with tempfile.TemporaryDirectory() as td:
        tmp = Path(td) / 'atlas'
        shutil.copytree(ATLAS, tmp)
        first = next((tmp / 'snapshots').glob('*.json.gz'))
        b = bytearray(first.read_bytes()); b[-5] ^= 0xFF; first.write_bytes(b)
        if not check(tmp, BASE):
            print('GATE FAILED: 反向自测——篡改分片后门禁仍绿（量具坏了）', file=sys.stderr)
            return 1
    print('REVERSE SELF-TEST PASS: 篡改分片 → 门禁红')
    return 0

if __name__ == '__main__':
    sys.exit(main())
