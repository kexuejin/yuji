#!/usr/bin/env python3
"""校验英文词表并重算覆盖率。

键是**中文原文**（与 `AppState.text()` 收口一致），值是英文。
每条 key 必须真的出现在源码的界面文案里——否则就是翻了一句不存在的字，
或者源码改了而词表没跟，两种都是 silent drift。

用法：
    python3 tools/build-data/build_english_strings.py            # 重算 coverage 并写回
    python3 tools/build-data/build_english_strings.py --check    # 只校验，不写
"""

from __future__ import annotations

import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SRC = ROOT / "composeApp/src/commonMain/kotlin"
# 数据常量文件：这些字面量是**数据**（地名、朝代名、政区类别、月份、年号干支），
# 不是界面文案。英文模式下它们仍以中文专名呈现（长安、秦、路、十一月），
# 要有英文得先有地名/朝代名的译名表——那是另一件事，不该混进「界面文案路由率」。
# 这里排除出分母，但下面的日志会把「数据字面量未译」单独报一行，不藏起来。
DATA_FILES = (
    "data/PlaceNames.kt", "ui/components/ChronicleData.kt", "map/RegionLayer.kt",
    "ui/components/EventGroups.kt", "ui/components/EventWhen.kt", "ui/YearFmt.kt",
    "engine/QuizEngine.kt", "engine/DeepLink.kt", "data/AtlasRepository.kt",
    "engine/MultiJourneyPlayer.kt", "ui/components/YearInput.kt", "ui/text/AppLocale.kt",
)

ROUTED = re.compile(r'(?:state\.text|tr|\.translate|translate|text)\(\s*"((?:[^"\\]|\\.)*)"')
# 叶子组件内部自己取 LocalTranslate 翻译（BookJacket / 图例 / 设置页键值行），
# 传进它们的字面量不需要在调用点再包一层，算已路由。
LEAF_CALL = re.compile(r'(?:JacketSectionTitle|JacketNumberedRow|MiniAction|LegendDot|MetaLine)\(([^)])*?"((?:[^"\\]|\\.)*)"', re.S)

ZH = ROOT / "composeApp/src/commonMain/composeResources/files/atlas/strings_zh.json"
EN = ROOT / "composeApp/src/commonMain/composeResources/files/atlas/strings_en.json"


def main() -> int:
    check = "--check" in sys.argv
    zh = json.loads(ZH.read_text(encoding="utf-8"))
    entries = zh["strings"]
    data_rows = {k: v for k, v in entries.items() if any(f in k for f in DATA_FILES)}
    source_all = set(entries.values())
    entries = {k: v for k, v in entries.items() if k not in data_rows}
    source = set(entries.values())
    data = json.loads(EN.read_text(encoding="utf-8"))
    strings = data.get("strings", {})

    unknown = sorted(k for k in strings if k not in source_all)
    if unknown:
        print(f"❌ {len(unknown)} 条 key 不在源码文案里：" + "、".join(unknown[:5]))
        return 1
    empty = sorted(k for k, v in strings.items() if not v.strip())
    if empty:
        print(f"❌ {len(empty)} 条译文为空：" + "、".join(empty[:5]))
        return 1

    # 路由率：有多少条文案真的经过 AppState.text() 这个收口。
    # 词表翻得再好，没接进收口也只会是「设置页英文、抽屉中文」的半吊子，
    # 所以两个比例一起卡：取较小者。
    routed: set[str] = set()
    for path in sorted(SRC.rglob("*.kt")):
        body = re.sub(r"/\*.*?\*/", "", path.read_text(encoding="utf-8"), flags=re.S)
        body = re.sub(r"//[^\n]*", "", body)
        for m in ROUTED.finditer(body):
            routed.add(m.group(1))
        for m in LEAF_CALL.finditer(body):
            routed.add(m.group(2))
        # 第三种（也是最终）收口：文件顶部 import 了我们的 Text，
        # 这个文件里所有字面量在渲染时都会经过 LocalTranslate，算已路由。
        if 'import app.jiangshan.atlas.ui.text.Text' in body:
            for m in re.finditer(r'"((?:[^"\\]|\\.)*)"', body):
                routed.add(m.group(1))
    routable = len(routed & source)
    routing = round(routable / len(source), 4) if source else 0.0

    translated = len(set(strings) & source)
    table = round(translated / len(source), 4) if source else 0.0
    coverage = min(table, routing)
    data["coverage"] = coverage
    data["table"] = table
    data["routing"] = routing
    text = json.dumps(data, ensure_ascii=False, indent=1, sort_keys=True) + "\n"

    if check:
        if EN.read_text(encoding="utf-8") != text:
            print(f"❌ coverage 未更新（应为 {coverage}）")
            return 1
        print(f"✓ strings_en.json 最新：译文 {table:.1%} / 路由 {routing:.1%} → 生效 {coverage:.1%}")
        return 0

    EN.write_text(text, encoding="utf-8")
    print(f"✓ 译文 {translated}/{len(source)} = {table:.1%}，路由 {routable}/{len(source)} = {routing:.1%} → 生效 {coverage:.1%}")
    if data_rows:
        print(f"  另：数据常量 {len(data_rows)} 条（地名/朝名/政区/月份等专名）不在统计内，英文模式下仍显示中文专名")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
