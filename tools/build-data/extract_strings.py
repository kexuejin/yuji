#!/usr/bin/env python3
"""把界面里的中文字面量抽成一份 draft 词表（H22d-a 的第一步）。

只做抽取，不改代码：产出一份 `strings_zh.json`，key 用「文件相对路径 + 序号」，
值是原文。第二步才是把调用点改成查表——那一步有确定判据（截图逐像素不变），
所以必须先把这张表稳定下来，翻译批次才有干净的对照点。

为什么不用正则扫 `"..."`：Kotlin 字符串模板 `"${list.joinToString("；")}"` 里
嵌套了引号，简单正则会把内层引号当成外层结尾，从此整份文件错位——2026-12-05
v0.3 工作里就因此漏掉了 SettingsScreen 之后所有文案（`保存` 等 19 条被判「不在
源码里」）。这里改成逐字符扫描，处理注释、字符字面量、普通/原始字符串与 `${...}`
模板嵌套；抽取规则与旧版逐条一致（值保留源码里的转义写法）。

用法：
    python3 tools/build-data/extract_strings.py
    python3 tools/build-data/extract_strings.py --check
    python3 tools/build-data/extract_strings.py --self-test
"""

from __future__ import annotations

import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SRCS = (
    ROOT / "atlasCore/src/commonMain/kotlin",
    ROOT / "composeApp/src/commonMain/kotlin",
)
OUT = ROOT / "composeApp/src/commonMain/composeResources/files/atlas/strings_zh.json"

HAN = re.compile(r"[\u4e00-\u9fff]")


class _Scanner:
    """最小 Kotlin 词法扫描器：只关心字符串字面量边界，其余全部跳过。"""

    def __init__(self, text: str) -> None:
        self.text = text
        self.n = len(text)
        self.i = 0

    def literals(self) -> list[str]:
        out: list[str] = []
        while self.i < self.n:
            c = self.text[self.i]
            if c == "/" and self.i + 1 < self.n:
                if self.text[self.i + 1] == "/":
                    nl = self.text.find("\n", self.i + 2)
                    self.i = self.n if nl < 0 else nl + 1
                    continue
                if self.text[self.i + 1] == "*":
                    self._skip_block_comment()
                    continue
            if c == "'":
                self._skip_char_literal()
                continue
            if c == '"':
                out.append(self._read_string())
                continue
            self.i += 1
        return out

    def _skip_block_comment(self) -> None:
        """Kotlin 块注释可嵌套，按深度配对。"""
        depth = 0
        while self.i < self.n:
            if self.text.startswith("/*", self.i):
                depth += 1
                self.i += 2
            elif self.text.startswith("*/", self.i):
                depth -= 1
                self.i += 2
                if depth == 0:
                    return
            else:
                self.i += 1

    def _skip_char_literal(self) -> None:
        self.i += 1  # 开引号
        while self.i < self.n:
            if self.text[self.i] == "\\":
                self.i += 2
                continue
            if self.text[self.i] == "'":
                self.i += 1
                return
            if self.text[self.i] == "\n":  # 非法字符字面量：别吞掉下一行
                return
            self.i += 1

    def _read_string(self) -> str:
        raw = self.text.startswith('"""', self.i)
        self.i += 3 if raw else 1
        start = self.i
        while self.i < self.n:
            c = self.text[self.i]
            if not raw and c == "\\":
                self.i += 2
                continue
            if raw and self.text.startswith('"""', self.i):
                value = self.text[start:self.i]
                self.i += 3
                return value
            if not raw and c == '"':
                value = self.text[start:self.i]
                self.i += 1
                return value
            if c == "$" and self.i + 1 < self.n and self.text[self.i + 1] == "{":
                self._skip_template()
                continue
            self.i += 1
        return self.text[start:self.i]

    def _skip_template(self) -> None:
        """跳过 `${...}` 表达式：内部可能有字符串、字符字面量、嵌套花括号与注释。"""
        self.i += 2  # ${
        depth = 1
        while self.i < self.n and depth > 0:
            c = self.text[self.i]
            if c == "/" and self.i + 1 < self.n:
                if self.text[self.i + 1] == "/":
                    nl = self.text.find("\n", self.i + 2)
                    self.i = self.n if nl < 0 else nl + 1
                    continue
                if self.text[self.i + 1] == "*":
                    self._skip_block_comment()
                    continue
            if c == "'":
                self._skip_char_literal()
                continue
            if c == '"':
                self._read_string()
                continue
            if c == "{":
                depth += 1
            elif c == "}":
                depth -= 1
            self.i += 1


def extract_literals(source: str) -> list[str]:
    return _Scanner(source).literals()


def collect_entries() -> dict[str, str]:
    entries: dict[str, str] = {}
    for src_root in SRCS:
        if not src_root.exists():
            continue
        for path in sorted(src_root.rglob("*.kt")):
            rel = path.relative_to(src_root).as_posix()
            n = 0
            for value in extract_literals(path.read_text(encoding="utf-8")):
                # 资源路径与深链不是界面文案，转换/翻译都不该碰它们
                if not HAN.search(value) or value.startswith("files/") or "yuji://" in value:
                    continue
                n += 1
                entries[f"{rel}#{n}"] = value
    return entries


def self_test() -> int:
    cases = [
        # 嵌套引号模板：旧正则在这里错位，之后的中文全部漏抽
        ('val a = "前缀 ${list.joinToString("；")} 后缀"', ['前缀 ${list.joinToString("；")} 后缀']),
        ('val b = "开 ${if (x) "是" else "否"} 关"', ['开 ${if (x) "是" else "否"} 关']),
        # 块注释嵌套 + 注释里的引号
        ('/* 外 /* 内 "假" */ 仍注释 "假" */ val c = "真"', ["真"]),
        # 字符字面量里的引号不参与配对
        ("val d = '\"' ; val e = \"文案\"", ["文案"]),
        # 转义引号
        ('val f = "他说\\"你好\\""', ['他说\\"你好\\"']),
        # 原始字符串允许内部单个/双个引号
        ('val g = """含 " 与 "" 的原文"""', ['含 " 与 "" 的原文']),
        # 模板里再套模板
        ('val h = "A ${ "B ${x} C" } D"', ['A ${ "B ${x} C" } D']),
    ]
    failed = 0
    for src, expected in cases:
        got = extract_literals(src)
        if got != expected:
            failed += 1
            print(f"❌ 自测失败：{src!r}\n   期望 {expected!r}\n   实际 {got!r}")
    if failed:
        return 1
    print(f"✓ 抽取器自测 {len(cases)}/{len(cases)} 通过（含嵌套引号模板与嵌套注释反例）")
    return 0


def main() -> int:
    if "--self-test" in sys.argv:
        return self_test()
    check = "--check" in sys.argv
    entries = collect_entries()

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
