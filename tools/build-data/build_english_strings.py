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

import sys as _sys
_sys.path.insert(0, str(Path(__file__).resolve().parent))
from extract_strings import extract_literals  # 同一个 Kotlin 词法扫描器，避免「嵌套引号模板」下正则错位

ROOT = Path(__file__).resolve().parents[2]
SRCS = (
    ROOT / "atlasCore/src/commonMain/kotlin",
    ROOT / "composeApp/src/commonMain/kotlin",
)
# 数据常量文件：这些字面量是**数据**（地名、朝代名、政区类别、月份、年号干支），
# 不是界面文案。英文模式下它们仍以中文专名呈现（长安、秦、路、十一月），
# 要有英文得先有地名/朝代名的译名表——那是另一件事，不该混进「界面文案路由率」。
# 这里排除出分母，但下面的日志会把「数据字面量未译」单独报一行，不藏起来。
DATA_FILES = (
    "data/PlaceNames.kt", "ui/components/ChronicleData.kt", "map/RegionLayer.kt",
    "ui/components/EventGroups.kt", "ui/components/EventWhen.kt", "ui/YearFmt.kt",
    "engine/QuizEngine.kt", "engine/DeepLink.kt", "data/AtlasRepository.kt",
    "engine/MultiJourneyPlayer.kt", "ui/components/YearInput.kt", "ui/text/AppLocale.kt",
    # 朝代名是数据标签（与地名同性质），英文模式需单独译名表，不算界面文案。
    "map/PolityHistory.kt",
    # v0.3 立体内容：离线种子（事件/关系/书影音/兴衰弧）与内容分类词（关系类型、
    # 媒体类型、地理分组、弧阶段）是**内容层数据**，和 lore/事件正文同性质；英文要
    # 覆盖它们得先做内容层译名表（另一条工作流），不算「界面文案路由率」。
    "data/NarrativeSeed.kt", "model/NarrativeModels.kt",
    # 多视角关系图谱引擎生成的历史述评、共现标签与交汇标题属于**数据驱动的史料拼接文本**，
    # 同属内容层而非静态界面文案。
    "engine/RelationGraphEngine.kt",
)
# 纯内部诊断（开发者可见的契约误用提示），不属于界面文案。
DIAGNOSTIC_FILES = ("ui/AudioPlayerProvider.kt",)
# 基础设施层（core/）的中文字面量是异常/拒绝原因（校验失败、清单不一致），
# 不是界面文案；它们会出现在设置页的「被拒」列表里，但界面文案的覆盖率
# 不该被诊断信息拖低——单独打印条数，不藏。
DIAGNOSTIC_PREFIXES = ("core/",)

ROUTED = re.compile(r'(?:state\.text|tr|\.translate|translate|text)\(\s*"((?:[^"\\]|\\.)*)"')
# 叶子组件内部自己取 LocalTranslate 翻译（BookJacket / 图例 / 设置页键值行），
# 传进它们的字面量不需要在调用点再包一层，算已路由。
LEAF_CALL = re.compile(r'(?:JacketSectionTitle|JacketNumberedRow|MiniAction|LegendDot|MetaLine)\(([^)])*?"((?:[^"\\]|\\.)*)"', re.S)
# 约定式收口：字面量在定义处看不到 text() 调用，但渲染处必经收口。按命名约定认领，
# 每条都必须能人工复核（注释里写明渲染路径），不靠猜。
ROUTED_PATTERNS = (
    # AppState.ExploreTab: `Story(labelZh = "脉络故事")`，渲染处 `state.text(tab.labelZh)`。
    re.compile(r'labelZh\s*=\s*"((?:[^"\\]|\\.)*)"'),
    # TimelineWindow.WindowEntry: `WindowEntry(name = "全部")`，渲染处 Text(e.name)
    # （Sheets.kt 的朝代视窗 chips 与 ExpandedPanes.kt 的平板菜单，Text 均已收口）。
    re.compile(r'WindowEntry\(\s*(?:name\s*=\s*)?"((?:[^"\\]|\\.)*)"'),
)
# 明确接受的不译项（含理由）：技术语法示例保留原文，英文模式下不伪造译文。
GAP_ALLOWLIST = {
    "?persons=甲,乙、?event=qintongyi、?pass=hangu 或 ?probe=经度,纬度":
        "深链参数语法示例（甲乙是占位符，翻成英文会误导），保留原文",
}

ZH = ROOT / "composeApp/src/commonMain/composeResources/files/atlas/strings_zh.json"
EN = ROOT / "composeApp/src/commonMain/composeResources/files/atlas/strings_en.json"


def main() -> int:
    check = "--check" in sys.argv
    zh = json.loads(ZH.read_text(encoding="utf-8"))
    entries = zh["strings"]
    data_rows = {k: v for k, v in entries.items() if any(f in k for f in DATA_FILES)}
    diag_rows = {k: v for k, v in entries.items()
                 if any(f in k for f in DIAGNOSTIC_PREFIXES) or any(f in k for f in DIAGNOSTIC_FILES)}
    source_all = set(entries.values())
    entries = {k: v for k, v in entries.items() if k not in data_rows and k not in diag_rows}
    source = set(entries.values())
    data = json.loads(EN.read_text(encoding="utf-8"))
    strings = data.get("strings", {})

    # 含 $ 的模板 key 无法按字面核对（运行期取到的是插值结果），只计数不判错。
    template_keys = [k for k in strings if "$" in k]
    unknown = sorted(k for k in strings if k not in source_all and "$" not in k)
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
    TEMPLATE = re.compile(r"\$")
    routed: set[str] = set()
    kt_files = [p for root in SRCS if root.exists() for p in root.rglob("*.kt")]
    for path in sorted(kt_files):
        body = re.sub(r"/\*.*?\*/", "", path.read_text(encoding="utf-8"), flags=re.S)
        body = re.sub(r"//[^\n]*", "", body)
        for m in ROUTED.finditer(body):
            routed.add(m.group(1))
        for m in LEAF_CALL.finditer(body):
            routed.add(m.group(2))
        for pattern in ROUTED_PATTERNS:
            for m in pattern.finditer(body):
                routed.add(m.group(1))
        # 第三种（也是最终）收口：文件顶部 import 了我们的 Text，
        # 这个文件里所有字面量在渲染时都会经过 LocalTranslate，算已路由。
        if 'import app.yuji.atlas.ui.text.Text' in body or 'import app.jiangshan.atlas.ui.text.Text' in body:
            # 用词法扫描器而不是正则：SettingsScreen 里的嵌套引号模板会让正则从此错位，
            # 该文件 183 行之后的文案会假性「未路由」（2026-12-05 实测漏 7 条）。
            routed.update(extract_literals(path.read_text(encoding="utf-8")))
    routed = {r for r in routed if not TEMPLATE.search(r)}
    templates = sorted(s for s in (routed & source) if TEMPLATE.search(s))
    source = {s for s in source if not TEMPLATE.search(s)}
    gaps = {g for g in GAP_ALLOWLIST if g in source}
    source = {s for s in source if s not in gaps}
    routable = len(routed & source)
    routing = round(routable / len(source), 4) if source else 0.0

    translated = len(set(strings) & (routed & source))
    table = round(translated / routable, 4) if routable else 0.0
    coverage = min(table, routing)
    if "--list-unrouted" in sys.argv:
        for key in sorted(source - routed):
            print(key)
        return 0
    if "--list-missing" in sys.argv:
        for key in sorted((routed & source) - set(strings)):
            print(key)
        return 0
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
    if template_keys:
        print(f"  词表里 {len(template_keys)} 条模板译文（含 $）不参与核对与分母")
    if templates:
        print(f"  模板（含 $ 插值）{len(templates)} 条不计入分母：运行期是插值后的文本，按字面查表必然 miss")
    if diag_rows:
        print(f"  另：core/ 诊断文案 {len(diag_rows)} 条不计入分母（异常/拒绝原因，非界面文案）")
    if data_rows:
        print(f"  另：数据常量/内容数据 {len(data_rows)} 条（地名/朝名/政区/月份/立体内容种子）不在统计内，英文模式下仍显示中文")
    if gaps:
        print(f"  另：接受不译 {len(gaps)} 条（理由见 GAP_ALLOWLIST）：" + "；".join(GAP_ALLOWLIST[g] for g in sorted(gaps)))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
