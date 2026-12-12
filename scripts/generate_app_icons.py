#!/usr/bin/env python3
"""Generate Yuji (禹迹) app icons for iOS and Android from a single vector master.

Palette strictly follows composeApp/.../ui/theme/Theme.kt (AtlasColors):
  Paper     #EDE3CF   (xuan paper background)
  PaperHi   #F5EEDC   (warm center highlight)
  Ink       #2A2622   (mountain crags)
  Jade      #4A7C59   (mountain slopes)
  Water     #5B7F96   (winding river)
  Gold      #B08D3F   (jili huafang grid, ridge veins, dashed trails)
  Cinnabar  #A83B24   (journey waypoint & active trail)

Outputs:
  - iosApp/Assets.xcassets/AppIcon.appiconset/AppIcon-1024.png (1024x1024 opaque PNG)
  - androidApp/src/main/res/drawable/ic_launcher_background.xml
  - androidApp/src/main/res/drawable/ic_launcher_foreground.xml
  - androidApp/src/main/res/drawable/ic_launcher_monochrome.xml
  - androidApp/src/main/res/mipmap-anydpi-v26/ic_launcher.xml
  - androidApp/src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml
  - androidApp/src/main/res/mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher.png
  - androidApp/src/main/res/mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher_round.png
"""

from __future__ import annotations

import os
import shutil
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
IOS_ICON = ROOT / "iosApp/Assets.xcassets/AppIcon.appiconset/AppIcon-1024.png"
ANDROID_RES = ROOT / "androidApp/src/main/res"

# Exact brand palette from AtlasColors (Theme.kt)
PAPER = "#EDE3CF"
PAPER_HI = "#F5EEDC"
PAPER_LO = "#E6DAC2"
INK = "#2A2622"
JADE = "#4A7C59"
WATER = "#5B7F96"
GOLD = "#B08D3F"
GOLD_GRID = "#C5AE78"
CINNABAR = "#A83B24"

# Medallion clip circle on 1024x1024 canvas
CX, CY, CR = 512.0, 520.0, 338.0

# Grid positions (6x6 jili huafang)
GRID_POS = [170.67, 341.33, 512.0, 682.67, 853.33]
CROSSHAIRS = [
    (170.67, 170.67),
    (853.33, 170.67),
    (170.67, 853.33),
    (853.33, 853.33),
]

# Vector paths on 1024x1024 canvas
# 1. Top central back peak (unclipped at top so summit breaks above circle)
CENTRAL_PEAK_FILL = (
    "M 384,368 L 424,284 L 460,256 L 502,210 L 544,258 L 578,314 "
    "L 552,364 L 496,424 L 444,424 Z"
)
CENTRAL_PEAK_VEINS = [
    "M 502,212 L 498,290 L 456,326 L 410,378",
    "M 498,290 L 538,312 L 558,354",
]

# 2. Clipped landscape paths inside medallion circle (CX, CY, CR)
UPPER_RIGHT_JADE = (
    "M 484,436 L 564,344 L 626,286 L 680,348 L 738,318 L 806,368 "
    "L 864,472 L 864,544 L 540,468 Z"
)
UPPER_RIGHT_JADE_VEINS = [
    "M 624,376 L 664,398 L 726,342",
    "M 556,456 L 616,392 L 658,414 L 716,364",
    "M 596,456 L 656,426 L 688,402",
]

UPPER_LEFT_JADE = (
    "M 314,292 L 372,336 L 420,398 L 480,458 L 516,504 L 424,504 "
    "L 380,464 L 336,368 Z"
)
UPPER_LEFT_JADE_VEINS = [
    "M 364,370 L 388,414 L 430,446 L 454,478",
]

UPPER_LEFT_INK = (
    "M 158,496 L 184,410 L 246,366 L 314,292 L 338,368 L 382,464 "
    "L 404,528 L 348,528 L 284,476 Z"
)
UPPER_LEFT_INK_VEINS = [
    "M 168,490 L 272,404 L 322,458 L 366,470 L 392,522",
]

MID_RIGHT_JADE = (
    "M 508,588 L 576,536 L 654,486 L 710,490 L 656,558 L 614,618 Z"
)
MID_RIGHT_INK = (
    "M 584,618 L 632,544 L 688,494 L 722,410 L 790,444 L 864,522 "
    "L 864,622 L 666,618 Z"
)
MID_RIGHT_INK_VEINS = [
    "M 722,484 L 774,512 L 814,562",
    "M 624,614 L 678,566 L 724,524",
]
LOWER_RIGHT_JADE = (
    "M 666,638 L 748,584 L 844,570 L 850,636 L 722,658 Z"
)

LOWER_LEFT_JADE = (
    "M 158,572 L 242,502 L 288,484 L 350,528 L 398,608 L 468,658 "
    "L 504,714 L 398,714 L 310,628 Z"
)
LOWER_LEFT_JADE_VEINS = [
    "M 266,552 L 318,588 L 362,636",
]

LOWER_LEFT_INK = (
    "M 164,626 L 254,554 L 304,604 L 338,668 L 402,730 L 274,778 "
    "L 172,706 Z"
)
LOWER_LEFT_INK_VEINS = [
    "M 192,664 L 244,628 L 294,674 L 344,688",
]

LOWER_RIGHT_INK = (
    "M 530,864 L 594,772 L 668,712 L 746,646 L 848,608 L 842,726 "
    "L 724,830 Z"
)
LOWER_RIGHT_INK_VEINS = [
    "M 604,852 L 660,766 L 730,706 L 814,690",
]

# Winding slate-blue river (S-curve through valley)
RIVER_PATH = (
    "M 468,454 "
    "C 540,464 552,494 504,518 "
    "C 444,544 382,562 382,602 "
    "C 382,644 468,664 520,694 "
    "C 556,716 544,756 462,792 "
    "C 414,812 370,834 344,862 "
    "L 542,862 "
    "C 602,820 670,768 670,708 "
    "C 670,648 580,624 522,608 "
    "C 472,594 462,570 502,548 "
    "C 546,524 584,504 574,480 "
    "C 566,462 528,452 484,450 Z"
)

# Dashed trails (sampled as individual short dashes for 100% compatibility
# across both SVG and Android VectorDrawable, which does not support stroke-dasharray)
TRAIL_UPPER_GOLD_DASHES = [
    "M 494,562 Q 504,552 516,545",
    "M 532,537 Q 544,531 556,523",
    "M 570,512 Q 581,502 586,490",
    "M 586,474 Q 581,464 568,460",
    "M 552,456 Q 538,454 526,454",
]
TRAIL_LOWER_GOLD_DASHES = [
    "M 508,674 Q 522,684 530,696",
    "M 533,713 Q 528,726 516,734",
    "M 500,742 Q 486,746 472,749",
    "M 454,752 Q 440,755 426,759",
    "M 408,764 Q 394,768 381,774",
    "M 364,782 Q 351,788 340,797",
]
TRAIL_CINNABAR_DASHES = [
    "M 498,596 Q 508,606 522,611",
    "M 538,615 Q 552,618 566,621",
    "M 584,625 Q 598,628 612,633",
    "M 629,639 Q 643,645 654,654",
    "M 668,666 Q 678,676 682,686",
]

DOT_X, DOT_Y = 482.0, 582.0


def build_master_svg() -> str:
    grid_lines = []
    for p in GRID_POS:
        grid_lines.append(
            f'  <line x1="{p:.2f}" y1="0" x2="{p:.2f}" y2="1024" '
            f'stroke="{GOLD}" stroke-opacity="0.36" stroke-width="2.2"/>'
        )
        grid_lines.append(
            f'  <line x1="0" y1="{p:.2f}" x2="1024" y2="{p:.2f}" '
            f'stroke="{GOLD}" stroke-opacity="0.36" stroke-width="2.2"/>'
        )
    crosshair_lines = []
    arm = 28.0
    for x, y in CROSSHAIRS:
        crosshair_lines.append(
            f'  <line x1="{x - arm:.2f}" y1="{y:.2f}" x2="{x + arm:.2f}" y2="{y:.2f}" '
            f'stroke="{GOLD}" stroke-width="4.5"/>'
        )
        crosshair_lines.append(
            f'  <line x1="{x:.2f}" y1="{y - arm:.2f}" x2="{x:.2f}" y2="{y + arm:.2f}" '
            f'stroke="{GOLD}" stroke-width="4.5"/>'
        )

    def stroke_paths(paths: list[str], color: str, width: float, cap: str = "round") -> str:
        return "\n".join(
            f'    <path d="{d}" fill="none" stroke="{color}" stroke-width="{width}" '
            f'stroke-linecap="{cap}" stroke-linejoin="round"/>'
            for d in paths
        )

    return f"""<?xml version="1.0" encoding="UTF-8"?>
<svg xmlns="http://www.w3.org/2000/svg" width="1024" height="1024" viewBox="0 0 1024 1024">
  <defs>
    <radialGradient id="paperBg" cx="50%" cy="46%" r="68%">
      <stop offset="0%" stop-color="{PAPER_HI}"/>
      <stop offset="65%" stop-color="{PAPER}"/>
      <stop offset="100%" stop-color="{PAPER_LO}"/>
    </radialGradient>
    <clipPath id="medallionClip">
      <circle cx="{CX}" cy="{CY}" r="{CR}"/>
    </clipPath>
  </defs>

  <!-- Xuan paper background -->
  <rect width="1024" height="1024" fill="url(#paperBg)"/>

  <!-- Jili huafang cartographic grid -->
{chr(10).join(grid_lines)}
{chr(10).join(crosshair_lines)}

  <!-- Central back peak rising slightly above medallion top -->
  <path d="{CENTRAL_PEAK_FILL}" fill="{INK}"/>
{stroke_paths(CENTRAL_PEAK_VEINS, GOLD, 3.2)}

  <!-- Clipped circular landscape medallion -->
  <g clip-path="url(#medallionClip)">
    <!-- Subtle inner paper clearing behind river -->
    <circle cx="{CX}" cy="{CY}" r="{CR}" fill="{PAPER_HI}" fill-opacity="0.35"/>

    <!-- Upper-right jade mountains -->
    <path d="{UPPER_RIGHT_JADE}" fill="{JADE}"/>
{stroke_paths(UPPER_RIGHT_JADE_VEINS, GOLD, 3.0)}

    <!-- Upper-left jade + ink mountains -->
    <path d="{UPPER_LEFT_JADE}" fill="{JADE}"/>
{stroke_paths(UPPER_LEFT_JADE_VEINS, GOLD, 3.0)}
    <path d="{UPPER_LEFT_INK}" fill="{INK}"/>
{stroke_paths(UPPER_LEFT_INK_VEINS, GOLD, 3.0)}

    <!-- Mid-right jade + ink mountains -->
    <path d="{MID_RIGHT_JADE}" fill="{JADE}"/>
    <path d="{MID_RIGHT_INK}" fill="{INK}"/>
{stroke_paths(MID_RIGHT_INK_VEINS, GOLD, 3.0)}
    <path d="{LOWER_RIGHT_JADE}" fill="{JADE}"/>

    <!-- Winding slate-blue river -->
    <path d="{RIVER_PATH}" fill="{WATER}"/>

    <!-- Lower-left jade + ink foreground mountains -->
    <path d="{LOWER_LEFT_JADE}" fill="{JADE}"/>
{stroke_paths(LOWER_LEFT_JADE_VEINS, GOLD, 3.0)}
    <path d="{LOWER_LEFT_INK}" fill="{INK}"/>
{stroke_paths(LOWER_LEFT_INK_VEINS, GOLD, 3.0)}

    <!-- Lower-right ink foreground mountain -->
    <path d="{LOWER_RIGHT_INK}" fill="{INK}"/>
{stroke_paths(LOWER_RIGHT_INK_VEINS, GOLD, 3.0)}

    <!-- Historical dashed journey trails -->
{stroke_paths(TRAIL_UPPER_GOLD_DASHES, GOLD, 5.5)}
{stroke_paths(TRAIL_LOWER_GOLD_DASHES, GOLD, 5.5)}
{stroke_paths(TRAIL_CINNABAR_DASHES, CINNABAR, 5.5)}

    <!-- Cinnabar waypoint dot with crisp paper halo -->
    <circle cx="{DOT_X}" cy="{DOT_Y}" r="22.5" fill="{PAPER_HI}"/>
    <circle cx="{DOT_X}" cy="{DOT_Y}" r="16.5" fill="{CINNABAR}"/>
  </g>
</svg>
"""


def circle_clip_path(cx: float, cy: float, r: float) -> str:
    return (
        f"M {cx - r:.2f},{cy:.2f} "
        f"A {r:.2f},{r:.2f} 0 1,0 {cx + r:.2f},{cy:.2f} "
        f"A {r:.2f},{r:.2f} 0 1,0 {cx - r:.2f},{cy:.2f} Z"
    )


def build_android_background_xml() -> str:
    # Adaptive icon canvas is 108x108; center 72x72 is visible viewport.
    # Map 1024px grid onto 72dp visible area (scale = 72/1024, offset = 18dp),
    # and extend grid lines to full 0..108 bleed so parallax never exposes edges.
    s = 72.0 / 1024.0
    off = 18.0
    lines = []
    # Extend grid one step beyond 0..1024 so bleed area has matching grid
    step = 1024.0 / 6.0
    for i in range(-1, 8):
        p = off + i * step * s
        if -2 <= p <= 110:
            lines.append(
                f'    <path android:pathData="M {p:.2f},0 L {p:.2f},108" '
                f'android:strokeColor="{GOLD}" android:strokeAlpha="0.36" android:strokeWidth="0.22"/>'
            )
            lines.append(
                f'    <path android:pathData="M 0,{p:.2f} L 108,{p:.2f}" '
                f'android:strokeColor="{GOLD}" android:strokeAlpha="0.36" android:strokeWidth="0.22"/>'
            )
    arm = 28.0 * s
    for x, y in CROSSHAIRS:
        gx, gy = off + x * s, off + y * s
        lines.append(
            f'    <path android:pathData="M {gx - arm:.2f},{gy:.2f} L {gx + arm:.2f},{gy:.2f} '
            f'M {gx:.2f},{gy - arm:.2f} L {gx:.2f},{gy + arm:.2f}" '
            f'android:strokeColor="{GOLD}" android:strokeWidth="0.45"/>'
        )

    return f"""<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <path
        android:fillColor="{PAPER}"
        android:pathData="M 0,0 L 108,0 L 108,108 L 0,108 Z" />
{chr(10).join(lines)}
</vector>
"""


def build_android_foreground_xml() -> str:
    # Scale 1024x1024 medallion into 68dp centered inside 108dp adaptive canvas
    # (safe zone is 66dp diameter, visible viewport is 72dp).
    # Medallion diameter is 676/1024 = 0.66 of 1024; at scale = 86/1024,
    # medallion diameter is 56.8dp (comfortably inside the 66dp circular safe zone!).
    scale = 86.0 / 1024.0
    tx = (108.0 - 1024.0 * scale) / 2.0
    ty = (108.0 - 1024.0 * scale) / 2.0

    def v_stroke(paths: list[str], color: str, width: float) -> str:
        return "\n".join(
            f'            <path android:pathData="{d}" android:strokeColor="{color}" '
            f'android:strokeWidth="{width}" android:strokeLineCap="round" android:strokeLineJoin="round" />'
            for d in paths
        )

    clip_d = circle_clip_path(CX, CY, CR)
    dot_halo_d = circle_clip_path(DOT_X, DOT_Y, 22.5)
    dot_d = circle_clip_path(DOT_X, DOT_Y, 16.5)

    return f"""<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <group
        android:translateX="{tx:.3f}"
        android:translateY="{ty:.3f}"
        android:scaleX="{scale:.6f}"
        android:scaleY="{scale:.6f}">
        <path android:fillColor="{INK}" android:pathData="{CENTRAL_PEAK_FILL}" />
{v_stroke(CENTRAL_PEAK_VEINS, GOLD, 3.2)}
        <group>
            <clip-path android:pathData="{clip_d}" />
            <path android:fillColor="{JADE}" android:pathData="{UPPER_RIGHT_JADE}" />
{v_stroke(UPPER_RIGHT_JADE_VEINS, GOLD, 3.0)}
            <path android:fillColor="{JADE}" android:pathData="{UPPER_LEFT_JADE}" />
{v_stroke(UPPER_LEFT_JADE_VEINS, GOLD, 3.0)}
            <path android:fillColor="{INK}" android:pathData="{UPPER_LEFT_INK}" />
{v_stroke(UPPER_LEFT_INK_VEINS, GOLD, 3.0)}
            <path android:fillColor="{JADE}" android:pathData="{MID_RIGHT_JADE}" />
            <path android:fillColor="{INK}" android:pathData="{MID_RIGHT_INK}" />
{v_stroke(MID_RIGHT_INK_VEINS, GOLD, 3.0)}
            <path android:fillColor="{JADE}" android:pathData="{LOWER_RIGHT_JADE}" />
            <path android:fillColor="{WATER}" android:pathData="{RIVER_PATH}" />
            <path android:fillColor="{JADE}" android:pathData="{LOWER_LEFT_JADE}" />
{v_stroke(LOWER_LEFT_JADE_VEINS, GOLD, 3.0)}
            <path android:fillColor="{INK}" android:pathData="{LOWER_LEFT_INK}" />
{v_stroke(LOWER_LEFT_INK_VEINS, GOLD, 3.0)}
            <path android:fillColor="{INK}" android:pathData="{LOWER_RIGHT_INK}" />
{v_stroke(LOWER_RIGHT_INK_VEINS, GOLD, 3.0)}
{v_stroke(TRAIL_UPPER_GOLD_DASHES, GOLD, 5.5)}
{v_stroke(TRAIL_LOWER_GOLD_DASHES, GOLD, 5.5)}
{v_stroke(TRAIL_CINNABAR_DASHES, CINNABAR, 5.5)}
            <path android:fillColor="{PAPER_HI}" android:pathData="{dot_halo_d}" />
            <path android:fillColor="{CINNABAR}" android:pathData="{dot_d}" />
        </group>
    </group>
</vector>
"""


def build_android_monochrome_xml() -> str:
    # Clean single-color silhouette for Android 13+ Material You themed icons
    scale = 86.0 / 1024.0
    tx = (108.0 - 1024.0 * scale) / 2.0
    ty = (108.0 - 1024.0 * scale) / 2.0
    clip_d = circle_clip_path(CX, CY, CR)
    dot_d = circle_clip_path(DOT_X, DOT_Y, 20.0)
    return f"""<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <group
        android:translateX="{tx:.3f}"
        android:translateY="{ty:.3f}"
        android:scaleX="{scale:.6f}"
        android:scaleY="{scale:.6f}">
        <path android:fillColor="#FF000000" android:pathData="{CENTRAL_PEAK_FILL}" />
        <group>
            <clip-path android:pathData="{clip_d}" />
            <path android:fillColor="#FF000000" android:fillAlpha="0.65" android:pathData="{UPPER_RIGHT_JADE}" />
            <path android:fillColor="#FF000000" android:fillAlpha="0.65" android:pathData="{UPPER_LEFT_JADE}" />
            <path android:fillColor="#FF000000" android:pathData="{UPPER_LEFT_INK}" />
            <path android:fillColor="#FF000000" android:fillAlpha="0.65" android:pathData="{MID_RIGHT_JADE}" />
            <path android:fillColor="#FF000000" android:pathData="{MID_RIGHT_INK}" />
            <path android:fillColor="#FF000000" android:fillAlpha="0.65" android:pathData="{LOWER_RIGHT_JADE}" />
            <path android:fillColor="#FF000000" android:fillAlpha="0.35" android:pathData="{RIVER_PATH}" />
            <path android:fillColor="#FF000000" android:fillAlpha="0.65" android:pathData="{LOWER_LEFT_JADE}" />
            <path android:fillColor="#FF000000" android:pathData="{LOWER_LEFT_INK}" />
            <path android:fillColor="#FF000000" android:pathData="{LOWER_RIGHT_INK}" />
            <path android:fillColor="#FF000000" android:pathData="{dot_d}" />
        </group>
    </group>
</vector>
"""


ADAPTIVE_ICON_XML = """<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_launcher_background" />
    <foreground android:drawable="@drawable/ic_launcher_foreground" />
    <monochrome android:drawable="@drawable/ic_launcher_monochrome" />
</adaptive-icon>
"""


def find_magick() -> str:
    for candidate in ("/opt/homebrew/bin/magick", "/usr/local/bin/magick", shutil.which("magick")):
        if candidate and os.path.exists(candidate):
            return candidate
    raise RuntimeError("ImageMagick 'magick' not found")


def render_via_swift_coregraphics(out_png: Path, size: int = 2048) -> None:
    """Render the exact vector master in-process via macOS CoreGraphics (no daemon IPC)."""
    import json

    spec = {
        "size": size,
        "paper": PAPER,
        "paperHi": PAPER_HI,
        "paperLo": PAPER_LO,
        "ink": INK,
        "jade": JADE,
        "water": WATER,
        "gold": GOLD,
        "cinnabar": CINNABAR,
        "cx": CX,
        "cy": CY,
        "cr": CR,
        "gridPos": GRID_POS,
        "crosshairs": CROSSHAIRS,
        "centralPeak": CENTRAL_PEAK_FILL,
        "centralPeakVeins": CENTRAL_PEAK_VEINS,
        "layers": [
            {"type": "fill", "d": UPPER_RIGHT_JADE, "color": JADE},
            *[{"type": "stroke", "d": d, "color": GOLD, "w": 3.0} for d in UPPER_RIGHT_JADE_VEINS],
            {"type": "fill", "d": UPPER_LEFT_JADE, "color": JADE},
            *[{"type": "stroke", "d": d, "color": GOLD, "w": 3.0} for d in UPPER_LEFT_JADE_VEINS],
            {"type": "fill", "d": UPPER_LEFT_INK, "color": INK},
            *[{"type": "stroke", "d": d, "color": GOLD, "w": 3.0} for d in UPPER_LEFT_INK_VEINS],
            {"type": "fill", "d": MID_RIGHT_JADE, "color": JADE},
            {"type": "fill", "d": MID_RIGHT_INK, "color": INK},
            *[{"type": "stroke", "d": d, "color": GOLD, "w": 3.0} for d in MID_RIGHT_INK_VEINS],
            {"type": "fill", "d": LOWER_RIGHT_JADE, "color": JADE},
            {"type": "fill", "d": RIVER_PATH, "color": WATER},
            {"type": "fill", "d": LOWER_LEFT_JADE, "color": JADE},
            *[{"type": "stroke", "d": d, "color": GOLD, "w": 3.0} for d in LOWER_LEFT_JADE_VEINS],
            {"type": "fill", "d": LOWER_LEFT_INK, "color": INK},
            *[{"type": "stroke", "d": d, "color": GOLD, "w": 3.0} for d in LOWER_LEFT_INK_VEINS],
            {"type": "fill", "d": LOWER_RIGHT_INK, "color": INK},
            *[{"type": "stroke", "d": d, "color": GOLD, "w": 3.0} for d in LOWER_RIGHT_INK_VEINS],
            *[{"type": "stroke", "d": d, "color": GOLD, "w": 5.5} for d in TRAIL_UPPER_GOLD_DASHES],
            *[{"type": "stroke", "d": d, "color": GOLD, "w": 5.5} for d in TRAIL_LOWER_GOLD_DASHES],
            *[{"type": "stroke", "d": d, "color": CINNABAR, "w": 5.5} for d in TRAIL_CINNABAR_DASHES],
        ],
        "dotX": DOT_X,
        "dotY": DOT_Y,
    }

    swift_code = r"""
import Foundation
import CoreGraphics
import ImageIO
import UniformTypeIdentifiers

let args = CommandLine.arguments
let specData = try Data(contentsOf: URL(fileURLWithPath: args[1]))
let spec = try JSONSerialization.jsonObject(with: specData) as! [String: Any]
let outUrl = URL(fileURLWithPath: args[2])

let size = spec["size"] as! Int
let s = CGFloat(size) / 1024.0
let cs = CGColorSpaceCreateDeviceRGB()
let ctx = CGContext(
    data: nil, width: size, height: size, bitsPerComponent: 8, bytesPerRow: 0,
    space: cs, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
)!
ctx.setAllowsAntialiasing(true)
ctx.setShouldAntialias(true)
// Flip to SVG top-left coordinate system
ctx.translateBy(x: 0, y: CGFloat(size))
ctx.scaleBy(x: s, y: -s)

func cgColor(_ hex: String, alpha: CGFloat = 1.0) -> CGColor {
    let h = hex.hasPrefix("#") ? String(hex.dropFirst()) : hex
    let v = UInt32(h, radix: 16)!
    return CGColor(
        colorSpace: cs,
        components: [
            CGFloat((v >> 16) & 0xFF) / 255.0,
            CGFloat((v >> 8) & 0xFF) / 255.0,
            CGFloat(v & 0xFF) / 255.0,
            alpha,
        ]
    )!
}

func parsePath(_ d: String) -> CGPath {
    let path = CGMutablePath()
    let tokens = d.replacingOccurrences(of: ",", with: " ").split(whereSeparator: { $0.isWhitespace }).map(String.init)
    var i = 0
    var cmd = ""
    while i < tokens.count {
        let t = tokens[i]
        if t.count == 1 && "MLCQZ".contains(t) {
            cmd = t
            i += 1
            if cmd == "Z" { path.closeSubpath() }
            continue
        }
        switch cmd {
        case "M":
            path.move(to: CGPoint(x: Double(tokens[i])!, y: Double(tokens[i+1])!))
            i += 2
            cmd = "L"
        case "L":
            path.addLine(to: CGPoint(x: Double(tokens[i])!, y: Double(tokens[i+1])!))
            i += 2
        case "Q":
            path.addQuadCurve(
                to: CGPoint(x: Double(tokens[i+2])!, y: Double(tokens[i+3])!),
                control: CGPoint(x: Double(tokens[i])!, y: Double(tokens[i+1])!)
            )
            i += 4
        case "C":
            path.addCurve(
                to: CGPoint(x: Double(tokens[i+4])!, y: Double(tokens[i+5])!),
                control1: CGPoint(x: Double(tokens[i])!, y: Double(tokens[i+1])!),
                control2: CGPoint(x: Double(tokens[i+2])!, y: Double(tokens[i+3])!)
            )
            i += 6
        default:
            i += 1
        }
    }
    return path
}

// 1. Paper radial gradient background
let grad = CGGradient(
    colorsSpace: cs,
    colors: [
        cgColor(spec["paperHi"] as! String),
        cgColor(spec["paper"] as! String),
        cgColor(spec["paperLo"] as! String),
    ] as CFArray,
    locations: [0.0, 0.65, 1.0]
)!
ctx.drawRadialGradient(
    grad,
    startCenter: CGPoint(x: 512, y: 470), startRadius: 0,
    endCenter: CGPoint(x: 512, y: 512), endRadius: 720,
    options: [.drawsBeforeStartLocation, .drawsAfterEndLocation]
)

// 2. Jili huafang grid + corner crosshairs
let gold = spec["gold"] as! String
ctx.setStrokeColor(cgColor(gold, alpha: 0.36))
ctx.setLineWidth(2.2)
for p in (spec["gridPos"] as! [Double]) {
    let gp = CGFloat(p)
    ctx.move(to: CGPoint(x: gp, y: 0)); ctx.addLine(to: CGPoint(x: gp, y: 1024))
    ctx.move(to: CGPoint(x: 0, y: gp)); ctx.addLine(to: CGPoint(x: 1024, y: gp))
}
ctx.strokePath()

ctx.setStrokeColor(cgColor(gold, alpha: 0.95))
ctx.setLineWidth(4.5)
for pt in (spec["crosshairs"] as! [[Double]]) {
    let x = CGFloat(pt[0]), y = CGFloat(pt[1]), arm: CGFloat = 28.0
    ctx.move(to: CGPoint(x: x - arm, y: y)); ctx.addLine(to: CGPoint(x: x + arm, y: y))
    ctx.move(to: CGPoint(x: x, y: y - arm)); ctx.addLine(to: CGPoint(x: x, y: y + arm))
}
ctx.strokePath()

// 3. Central back peak (unclipped above circle)
ctx.setFillColor(cgColor(spec["ink"] as! String))
ctx.addPath(parsePath(spec["centralPeak"] as! String))
ctx.fillPath()

ctx.setStrokeColor(cgColor(gold))
ctx.setLineWidth(3.2)
ctx.setLineCap(.round)
ctx.setLineJoin(.round)
for d in (spec["centralPeakVeins"] as! [String]) {
    ctx.addPath(parsePath(d))
    ctx.strokePath()
}

// 4. Clipped circular landscape medallion
let cx = CGFloat(spec["cx"] as! Double)
let cy = CGFloat(spec["cy"] as! Double)
let cr = CGFloat(spec["cr"] as! Double)
ctx.saveGState()
ctx.addEllipse(in: CGRect(x: cx - cr, y: cy - cr, width: cr * 2, height: cr * 2))
ctx.clip()

for item in (spec["layers"] as! [[String: Any]]) {
    let t = item["type"] as! String
    let d = item["d"] as! String
    let c = item["color"] as! String
    if t == "fill" {
        ctx.setFillColor(cgColor(c))
        ctx.addPath(parsePath(d))
        ctx.fillPath()
    } else {
        ctx.setStrokeColor(cgColor(c))
        ctx.setLineWidth(CGFloat(item["w"] as! Double))
        ctx.setLineCap(.round)
        ctx.setLineJoin(.round)
        ctx.addPath(parsePath(d))
        ctx.strokePath()
    }
}

let dx = CGFloat(spec["dotX"] as! Double)
let dy = CGFloat(spec["dotY"] as! Double)
ctx.setFillColor(cgColor(spec["paperHi"] as! String))
ctx.fillEllipse(in: CGRect(x: dx - 22.5, y: dy - 22.5, width: 45, height: 45))
ctx.setFillColor(cgColor(spec["cinnabar"] as! String))
ctx.fillEllipse(in: CGRect(x: dx - 16.5, y: dy - 16.5, width: 33, height: 33))
ctx.restoreGState()

let img = ctx.makeImage()!
let dest = CGImageDestinationCreateWithURL(outUrl as CFURL, UTType.png.identifier as CFString, 1, nil)!
CGImageDestinationAddImage(dest, img, nil)
CGImageDestinationFinalize(dest)
"""

    with tempfile.TemporaryDirectory() as tmp:
        tmp_dir = Path(tmp)
        spec_path = tmp_dir / "spec.json"
        swift_path = tmp_dir / "render.swift"
        spec_path.write_text(json.dumps(spec), encoding="utf-8")
        swift_path.write_text(swift_code, encoding="utf-8")
        subprocess.run(["swift", str(swift_path), str(spec_path), str(out_png)], check=True)


def main() -> None:
    magick = find_magick()

    # 1. Write Android VectorDrawables & adaptive-icon XMLs
    drawable_dir = ANDROID_RES / "drawable"
    anydpi_dir = ANDROID_RES / "mipmap-anydpi-v26"
    drawable_dir.mkdir(parents=True, exist_ok=True)
    anydpi_dir.mkdir(parents=True, exist_ok=True)

    (drawable_dir / "ic_launcher_background.xml").write_text(build_android_background_xml(), encoding="utf-8")
    (drawable_dir / "ic_launcher_foreground.xml").write_text(build_android_foreground_xml(), encoding="utf-8")
    (drawable_dir / "ic_launcher_monochrome.xml").write_text(build_android_monochrome_xml(), encoding="utf-8")
    (anydpi_dir / "ic_launcher.xml").write_text(ADAPTIVE_ICON_XML, encoding="utf-8")
    (anydpi_dir / "ic_launcher_round.xml").write_text(ADAPTIVE_ICON_XML, encoding="utf-8")

    # 2. Render master via CoreGraphics -> iOS & Android legacy PNGs
    with tempfile.TemporaryDirectory() as tmp:
        tmp_dir = Path(tmp)
        hi_png = tmp_dir / "yuji_2048.png"
        render_via_swift_coregraphics(hi_png, size=2048)

        # iOS 1024x1024 opaque RGB PNG (no alpha channel for App Store compliance)
        IOS_ICON.parent.mkdir(parents=True, exist_ok=True)
        subprocess.run(
            [
                magick,
                str(hi_png),
                "-resize", "1024x1024!",
                "-background", PAPER,
                "-alpha", "remove",
                "-alpha", "off",
                "-strip",
                f"PNG24:{IOS_ICON}",
            ],
            check=True,
        )

        # Android legacy mipmap PNGs (square + round)
        densities = {
            "mipmap-mdpi": 48,
            "mipmap-hdpi": 72,
            "mipmap-xhdpi": 96,
            "mipmap-xxhdpi": 144,
            "mipmap-xxxhdpi": 192,
        }
        for folder, px in densities.items():
            out_dir = ANDROID_RES / folder
            out_dir.mkdir(parents=True, exist_ok=True)

            sq_out = out_dir / "ic_launcher.png"
            subprocess.run(
                [
                    magick,
                    str(hi_png),
                    "-resize", f"{px}x{px}!",
                    "-alpha", "remove",
                    "-alpha", "off",
                    "-strip",
                    f"PNG24:{sq_out}",
                ],
                check=True,
            )

            rnd_out = out_dir / "ic_launcher_round.png"
            r = px / 2.0
            subprocess.run(
                [
                    magick,
                    str(hi_png),
                    "-resize", f"{px}x{px}!",
                    "-alpha", "set",
                    "(",
                    "-size", f"{px}x{px}",
                    "xc:none",
                    "-fill", "white",
                    "-draw", f"circle {r},{r} {r},0.5",
                    ")",
                    "-compose", "DstIn",
                    "-composite",
                    "-strip",
                    f"PNG32:{rnd_out}",
                ],
                check=True,
            )

    print("Generated iOS AppIcon and Android adaptive + legacy mipmap icons successfully.")


if __name__ == "__main__":
    main()
