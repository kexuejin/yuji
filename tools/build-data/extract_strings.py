#!/usr/bin/env python3
"""把界面里的中文字面量抽成一份 draft 词表（H22d-a 的第一步）。

只做抽取，不改代码：产出一份 `strings_zh.json`，key 用「文件相对路径 + 序号」，
值是原文。第二步才是把调用点改成查表——那一步有确定判据（截图逐像素不变），
所以必须先把这张表稳定下来，翻译批次才有干净的对照点。

用法：
    python3 tools/build-data/extract_strings.py
    python3 tools/build-data/extract_strings.py --check
"""

from __future__ import annotations

import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SRC = ROOT / "composeApp/src/commonMain/kotlin"
OUT = ROOT / "composeApp/src/commonMain/composeResources/files/atlas/strings_zh.json"

LITERAL = re.compile(r'"((?:[^"\\]|\\.)*)"')
HAN = re.compile(r"[\u4e00-\u9fff]")


def strip_comments(text: str) -> str:
    text = re.sub(r"/\*.*?\*/", "", text, flags=re.S)
    return re.sub(r"//[^\n]*", "", text)


def main() -> int:
    check = "--check" in sys.argv
    entries: dict[str, str] = {}
    for path in sorted(SRC.rglob("*.kt")):
        rel = path.relative_to(SRC).as_posix()
        text = strip_comments(path.read_text(encoding="utf-8"))
        n = 0
        for m in LITERAL.finditer(text):
            value = m.group(1)
            # 资源路径与深链不是界面文案，转换/翻译都不该碰它们
            if not HAN.search(value) or value.startswith("files/") or "jiangshan://" in value:
                continue
            n += 1
            entries[f"{rel}#{n}"] = value

    payload = {
        "version": 1,
        "note": "由 tools/build-data/extract_strings.py 从源码抽出，供 H22d 抽取批次改用查表；勿手改 key",
        "count": len(entries),
        "strings": dict(sorted(entries.items())),
    }
    text = json.dumps(payload, ensure_ascii=False, indent=1) + "\n"

    if check:
        if not OUT.exists() or OUT.read_text(encoding="utf-8") != text:
            print(f"❌ {OUT.relative_to(ROOT)} 不是最新")
            return 1
        print(f"✓ strings_zh.json 最新（{len(entries)} 条）")
        return 0

    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(text, encoding="utf-8")
    print(f"✓ {OUT.relative_to(ROOT)}：{len(entries)} 条 / {OUT.stat().st_size} 字节")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
