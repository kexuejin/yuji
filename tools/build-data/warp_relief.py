#!/usr/bin/env python3
"""
晕渲图离线预翘曲：把上游墨卡托投影的地形晕渲图重采样成「等距经纬网格」位图，
使 App 的等比经纬投影可以直接 drawImage 而不用运行时逐像素反算墨卡托。

上游图 assets/terrain_relief_mobile.webp（1160×780）用墨卡托投影 + bbox
[66,142]E/[14,55]N，图像素 (u,v) 落在 SVG rect(-80,-40,1160,780)。A p p 用
等比经纬投影 + bbox [58,2,152,62]。两者投影不同，直接铺会错位（朴素仿射
洛阳差 74px）。

本脚本生成目标位图：像素(i,j) 线性对应经纬度 lon=minLon+i/W*spanLon、
lat=maxLat-j/H*spanLat（y 向下纬度递减）；对每个目标像素用严格的
墨卡托逆映射求上游图像素 (u,v) 并双线性采样。App 端把整张图 drawImage 到
vp.toScreen(minLon,maxLat)~vp.toScreen(maxLon,minLat) 矩形即可随相机同步。

可逆性自检：(u,v)->(lon,lat)->(u,v) 误差 <0.5px 才出图（防配准公式退化）。

用法: python3 tools/build-data/warp_relief.py \
        --src design-demos/assets/terrain_relief_mobile.webp \
        --out composeApp/src/commonMain/composeResources/files/atlas/relief_warped.webp
换产品只需改 --bbox / --size / 上游投影常量（WEST/EAST/SOUTH/NORTH）。
"""
from __future__ import annotations
import argparse, math, sys
from pathlib import Path
import numpy as np
from PIL import Image

# 上游 build_terrain_tiles.py:110 的投影常量（墨卡托）
WEST, EAST, SOUTH, NORTH = 66.0, 142.0, 14.0, 55.0
PROJ_W, PROJ_H = 1000.0, 700.0
IMG_RECT = (-80.0, -40.0, 1160.0, 780.0)  # SVG image x,y,w,h → 图像素 u,v 从 (0,0) 起


def merc(lat: float) -> float:
    return math.log(math.tan(math.pi / 4 + math.radians(lat) / 2))


def proj_constants():
    scale = min(PROJ_W / (EAST - WEST), PROJ_H / math.degrees(merc(NORTH) - merc(SOUTH)))
    pad_x = (PROJ_W - (EAST - WEST) * scale) / 2
    pad_y = (PROJ_H - math.degrees(merc(NORTH) - merc(SOUTH)) * scale) / 2
    return scale, pad_x, pad_y


def geo_to_img(lon: float, lat: float, scale, pad_x, pad_y) -> tuple[float, float]:
    """经纬度 → 上游图像素 (u,v)。src geo_to_svg 的逆，再加 IMG_RECT 的 +80/+40 偏移。"""
    x = (lon - WEST) * scale + pad_x
    y = pad_y + (merc(NORTH) - merc(lat)) * scale * math.degrees(1)
    return x - IMG_RECT[0], y - IMG_RECT[1]


def img_to_geo(u: float, v: float, scale, pad_x, pad_y) -> tuple[float, float]:
    """上游图像素 (u,v) → 经纬度（= svg_to_geo，src build_terrain_tiles.py:129-132）。"""
    x = u + IMG_RECT[0]
    y = v + IMG_RECT[1]
    lon = (x - pad_x) / scale + WEST
    m = merc(NORTH) - (y - pad_y) / (scale * math.degrees(1))
    return lon, math.degrees(2 * math.atan(math.exp(m)) - math.pi / 2)


def self_test(scale, pad_x, pad_y) -> float:
    """(u,v)->(lon,lat)->(u,v) 往返最大误差（px）。"""
    maxerr = 0.0
    for u in range(0, 1161, 80):
        for v in range(0, 781, 60):
            lon, lat = img_to_geo(float(u), float(v), scale, pad_x, pad_y)
            u2, v2 = geo_to_img(lon, lat, scale, pad_x, pad_y)
            maxerr = max(maxerr, abs(u - u2), abs(v - v2))
    return maxerr


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument('--src', required=True)
    ap.add_argument('--out', required=True)
    ap.add_argument('--bbox', default='58,2,152,62', help='app 等距经纬 bbox minLon,minLat,maxLon,maxLat')
    ap.add_argument('--size', default='1410,900', help='目标位图像素宽,高')
    args = ap.parse_args()

    scale, pad_x, pad_y = proj_constants()
    err = self_test(scale, pad_x, pad_y)
    print(f'配准往返最大误差: {err:.6f}px')
    if err >= 0.5:
        print('WARP FAILED: 配准公式往返误差 >=0.5px，拒绝出图（避免错位底图）', file=sys.stderr)
        return 1

    min_lon, min_lat, max_lon, max_lat = map(float, args.bbox.split(','))
    W, H = map(int, args.size.split(','))
    src = Image.open(args.src).convert('RGBA')
    sw, sh = src.size
    src_arr = np.asarray(src).astype(np.float32)

    # 目标每个像素中心的经纬度（等距经纬，y 向下纬度递减）
    i = np.arange(W, dtype=np.float64) + 0.5
    j = np.arange(H, dtype=np.float64) + 0.5
    lon_grid = min_lon + i / W * (max_lon - min_lon)
    lat_grid = max_lat - j / H * (max_lat - min_lat)

    # 严格墨卡托逆映射：经纬度 → 上游图像素 (u,v)
    x = (lon_grid[None, :] - WEST) * scale + pad_x
    m = merc(NORTH) - (lat_grid[:, None] - pad_y) / (scale * math.degrees(1))  # 占位，下面用正确式
    # 用与 img_to_geo 一致的 geo_to_img（逐点向量化）
    U = x - IMG_RECT[0]                                    # (1,W)
    V = pad_y + (merc(NORTH) - np.array([merc(float(a)) for a in lat_grid])) * scale * math.degrees(1)
    V = V[:, None] - IMG_RECT[1]                           # (H,1)
    U = np.broadcast_to(U, (H, W))
    V = np.broadcast_to(V, (H, W))

    # 双线性采样（越界填透明）
    u0 = np.floor(U).astype(np.int32); v0 = np.floor(V).astype(np.int32)
    fu = (U - u0)[..., None]; fv = (V - v0)[..., None]
    valid = (u0 >= 0) & (u0 < sw - 1) & (v0 >= 0) & (v0 < sh - 1)
    u0c = np.clip(u0, 0, sw - 2); v0c = np.clip(v0, 0, sh - 2)
    c00 = src_arr[v0c, u0c]; c10 = src_arr[v0c, u0c + 1]
    c01 = src_arr[v0c + 1, u0c]; c11 = src_arr[v0c + 1, u0c + 1]
    out = (c00 * (1 - fu) * (1 - fv) + c10 * fu * (1 - fv) +
           c01 * (1 - fu) * fv + c11 * fu * fv)
    out[~valid] = 0  # bbox 超出原图 coverage 的部分透明，App 端先铺纸底再叠晕渲

    dst = Image.fromarray(np.clip(out, 0, 255).astype(np.uint8), 'RGBA')
    dst_path = Path(args.out)
    dst_path.parent.mkdir(parents=True, exist_ok=True)
    dst.save(dst_path, 'WEBP', quality=80, method=6)
    cov = float(valid.mean())
    print(f'WARP PASS: {sw}x{sh} -> {W}x{H}, bbox={args.bbox}, 覆盖率={cov:.1%}, '
          f'out={dst_path} ({dst_path.stat().st_size}B)')
    return 0


if __name__ == '__main__':
    sys.exit(main())
