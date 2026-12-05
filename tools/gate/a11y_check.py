#!/usr/bin/env python3
"""无障碍静态门禁：图标按钮必须给读屏用户一个名字。

判据：`IconButton(` 之后同一调用块内必须出现 `contentDescription =`、`semantics {`
或 `clearAndSetSemantics`。这是最低限度——它挡不住「对比度不够」「点击区太小」，
但能挡住「TalkBack 读到一堆没有名字的按钮」这种最常见的漏。

三态：0 通过 / 1 有漏标 / 2 没验到（源码目录不存在）。
`--self-test` 用合成片段证明判据本身有效（好片段通过、坏片段被抓）。
"""
import argparse
import re
import sys
from pathlib import Path

BUTTON = re.compile(r"IconButton\s*\(")
LABEL = re.compile(r"contentDescription\s*=|semantics\s*\{|clearAndSetSemantics")


def scan(source: str) -> list[int]:
    """返回漏标的 IconButton 所在行号（1 起）。"""
    bad = []
    for m in BUTTON.finditer(source):
        # 取到配对右括号为止（简单括号计数，够用于 Compose 调用）
        depth = 0
        i = m.end() - 1
        body_start = m.end()
        while i < len(source):
            ch = source[i]
            if ch == "(":
                depth += 1
            elif ch == ")":
                depth -= 1
                if depth == 0:
                    break
            i += 1
        end = i
        # 尾随 lambda 的 { ... } 也是调用的一部分（按钮内容通常在这里）
        j = end + 1
        while j < len(source) and source[j] in " \n\t":
            j += 1
        if j < len(source) and source[j] == "{":
            depth = 0
            while j < len(source):
                if source[j] == "{":
                    depth += 1
                elif source[j] == "}":
                    depth -= 1
                    if depth == 0:
                        end = j
                        break
                j += 1
        block = source[body_start:end + 1]
        if not LABEL.search(block):
            bad.append(source[:m.start()].count("\n") + 1)
    return bad


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--self-test", action="store_true")
    args = ap.parse_args()

    good = 'IconButton(onClick = {}) { Icon(Icons.Default.Add, contentDescription = "放大") }'
    bad = 'IconButton(onClick = {}) { Text("⋮") }'
    if args.self_test:
        assert scan(good) == [], "好片段不该被抓"
        assert scan(bad) == [1], "坏片段必须被抓"
        print("a11y 门禁自测：好片段通过、坏片段被抓 ✓")
        return 0

    root = Path("composeApp/src/commonMain/kotlin")
    if not root.exists():
        print("SKIP 找不到 commonMain 源码目录")
        return 2
    offenders = []
    for path in sorted(root.rglob("*.kt")):
        for line in scan(path.read_text(encoding="utf-8")):
            offenders.append(f"{path}:{line}")
    if offenders:
        print("FAIL 以下图标按钮没有读屏名称：")
        for o in offenders:
            print("  " + o)
        return 1
    print(f"PASS 图标按钮均有无障碍名称（{len(list(root.rglob('*.kt')))} 个源文件）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
