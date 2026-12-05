#!/usr/bin/env python3
"""从上游 zh_hant.js 提取简→繁对照表，落到 App 资源里。

为什么要有这一步：上游的转换器是 36 KB 的 JS，跑在浏览器里；移动端要同样的
结果，只能把那张表搬过来。表本身是**数据**，不是逻辑——所以它属于构建产物，
和 event_sources.json、dynasty_briefs.json 同一类，必须有脚本、有 --check。

用法：
    python3 tools/build-data/build_hant_table.py            # 生成
    python3 tools/build-data/build_hant_table.py --check    # 校验是否最新
"""

from __future__ import annotations

import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SRC = ROOT / "tools/vendor/jiangshan-map/js/zh_hant.js"
OUT = ROOT / "composeApp/src/commonMain/composeResources/files/atlas/hant_s2t.json"

# 上游用两个等长字符串存字符对照，第 i 个字对第 i 个字。
def pair_of(name: str, text: str) -> str:
    m = re.search(r"(?:const|let|var)\s+" + name + r'\s*=\s*(["\'])(.*?)\1;', text, re.S)
    if not m:
        raise SystemExit(f"找不到 {name}")
    return m.group(2)


def main() -> int:
    check = "--check" in sys.argv
    src = SRC.read_text(encoding="utf-8")
    s_chars = pair_of("S_CHARS", src)
    t_chars = pair_of("T_CHARS", src)
    if len(s_chars) != len(t_chars):
        raise SystemExit(f"字符表长度不一致：{len(s_chars)} vs {len(t_chars)}")

    m = re.search(r"PHRASES_S2T\s*=\s*(\{.*?\});", src, re.S)
    if not m:
        raise SystemExit("找不到 PHRASES_S2T")
    phrases = json.loads(m.group(1))

    # 只保留「换了字」的词。同形词留着没有意义，只会让运行时多扫一遍。
    phrases = {k: v for k, v in phrases.items() if k != v}
    # 长的先匹配：运行时按插入顺序扫，不能靠长度排序（JSON 顺序即语义）。
    ordered = dict(sorted(phrases.items(), key=lambda kv: (-len(kv[0]), kv[0])))

    payload = {
        "version": 1,
        "note": "由 tools/build-data/build_hant_table.py 从上游 zh_hant.js 生成，勿手改",
        "phrases": ordered,
        "chars": {"s": s_chars, "t": t_chars},
    }
    text = json.dumps(payload, ensure_ascii=False, separators=(",", ":")) + "\n"

    if check:
        if not OUT.exists() or OUT.read_text(encoding="utf-8") != text:
            print(f"❌ {OUT.relative_to(ROOT)} 不是最新，请重跑本脚本")
            return 1
        print(f"✓ hant_s2t.json 最新（{len(ordered)} 词 / {len(s_chars)} 字）")
        return 0

    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(text, encoding="utf-8")
    print(f"✓ {OUT.relative_to(ROOT)}：{len(ordered)} 词 / {len(s_chars)} 字 / {OUT.stat().st_size} 字节")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
