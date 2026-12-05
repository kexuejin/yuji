#!/usr/bin/env python3
"""
把已入库的整包 atlas.json.gz 拆成「知识层 + 快照索引 + 每快照独立 gz」，
解决 Android 真机 OOM（56MB 一次性 decodeFromString 峰值 >256MB 堆）。

输入:  composeApp/.../files/atlas/atlas.json.gz  （整包，已入库）
输出:  同目录下
  lore.json.gz            —— 知识层（小，启动加载）
  snapshots/index.json.gz —— 快照元信息（name/caption/from/to/bbox/featureCount）
  snapshots/<name>.json.gz —— 每快照完整几何（按需懒加载）
  atlas.json.gz           —— 保留（兼容旧代码 / 门禁校验源）

可重复执行、幂等。拆完不要删 atlas.json.gz——verify_bundle 门禁依赖它做逐坐标校验。
"""
from __future__ import annotations
import argparse, gzip, json, hashlib
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
DEFAULT_ATLAS = ROOT / 'composeApp/src/commonMain/composeResources/files/atlas'

def gz_write(p: Path, obj) -> dict:
    b = json.dumps(obj, ensure_ascii=False, separators=(',', ':')).encode('utf-8')
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_bytes(gzip.compress(b, compresslevel=9))
    return {'bytes': len(gzip.compress(b, compresslevel=9)), 'uncompressed': len(b),
            'sha256': 'sha256:' + hashlib.sha256(b).hexdigest()}

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--src', default=None, help='整包 atlas.json.gz 路径（默认项目内）')
    ap.add_argument('--out', default=None, help='输出目录（默认项目内 atlas 目录；反向自测可指临时目录）')
    args = ap.parse_args()

    atlas = Path(args.out).resolve() if args.out else DEFAULT_ATLAS
    src = Path(args.src).resolve() if args.src else atlas / 'atlas.json.gz'
    if not src.is_file():
        raise SystemExit(f'整包不存在: {src}')
    d = json.loads(gzip.decompress(src.read_bytes()).decode('utf-8'))
    print(f'整包 {len(d["snapshots"])} 快照, {len(d.get("layers", []))} 图层, '
          f'lore keys={list(d["lore"].keys())[:3]}...')

    manifest = {'generated_from': 'atlas.json.gz', 'snapshots': {}, 'parts': {}}

    # 1) 知识层
    manifest['parts']['lore.json.gz'] = gz_write(atlas / 'lore.json.gz', d['lore'])

    # 2) 每快照独立 gz + 索引
    index = []
    for s in d['snapshots']:
        name = s['name']
        gz_write(atlas / 'snapshots' / f'{name}.json.gz', s['features'])
        index.append({
            'name': name, 'caption': s.get('caption', ''), 'note': s.get('note', ''),
            'from': s.get('from'), 'to': s.get('to'), 'bbox': s.get('bbox'),
            'featureCount': len(s['features']),
        })
        manifest['snapshots'][name] = {'featureCount': len(s['features'])}
    manifest['parts']['snapshots/index.json.gz'] = gz_write(atlas / 'snapshots/index.json.gz', index)
    manifest['snapshotCount'] = len(index)

    # 3) 增强图层（批次2）：每层独立 gz，manifest 登记 featureCount/yearFields
    layers_meta = {}
    for lyr in d.get('layers', []):
        name = lyr['name']
        part = gz_write(atlas / 'layers' / f'{name}.json.gz', lyr['features'])
        layers_meta[name] = {
            'featureCount': len(lyr['features']),
            'kind': lyr.get('kind'),
            'yearFields': lyr.get('yearFields', []),
        }
        manifest['parts'][f'layers/{name}.json.gz'] = part
    manifest['layers'] = layers_meta

    (atlas / 'manifest_split.json').write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding='utf-8')

    print(f'拆片完成: {len(index)} 快照, {len(layers_meta)} 图层, '
          f'lore={manifest["parts"]["lore.json.gz"]["bytes"]}B, '
          f'index={manifest["parts"]["snapshots/index.json.gz"]["bytes"]}B')

if __name__ == '__main__':
    main()
