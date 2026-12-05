#!/usr/bin/env python3
"""
把上游「史源索引」抽成 App 可直接读的小文件（批次 H18）。

背景
----
网页版在每条大事下写「据《资治通鉴》卷217」——数据在
`tools/vendor/jiangshan-map/data/sources/*.json`，键是 `event:<事件 id>`，
与 App 内 `PLACE_LANDMARK_EVENTS[].id`（如 `qin:-206`、`tang:755`）一一对应。
这批索引只覆盖 757 条大事里的 199 条，其余六成以上上游没给出处，如实留空。

做法
----
1. 只读 vendor，不改上游任何文件；输出 `event_sources.json`（约 40KB），
   不走 lore.json.gz：lore 是 8MB 的大对象，为了几百条索引重打一次包，
   风险远大于收益，而且这个文件可以独立重生成。
2. 书名以 wikisource URL 里的书名页为准（`/wiki/資治通鑑/卷010` → 資治通鑑），
   比维护一张 37 条缩写表可靠；没有 URL 的少数条目退回 `w` 缩写。
3. 统一转简体（App 文案是简体），用 opencc `t2s`；未安装则原样保留并告警。
4. 每条只留「书名 + 卷次/篇目（loc 前两段）+ 链接」，不抄整段摘要。

用法
----
    python3 tools/build-data/build_event_sources.py            # 生成
    python3 tools/build-data/build_event_sources.py --check    # 只校验是否最新
"""
from __future__ import annotations

import argparse
import glob
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
VENDOR_SOURCES = ROOT / "tools/vendor/jiangshan-map/data/sources"
LORE = ROOT / "composeApp/src/commonMain/composeResources/files/atlas/lore.json.gz"
OUT = ROOT / "composeApp/src/commonMain/composeResources/files/atlas/event_sources.json"

# 少数条目没有 wikisource 链接，只能退回上游缩写。
ABBREV = {
    "zztj": "资治通鉴", "shiji": "史记", "sgz": "三国志", "jinshu": "晋书",
    "jiutangshu": "旧唐书", "xintangshu": "新唐书", "mingshi": "明史",
    "hanshu": "汉书", "houhanshu": "后汉书", "songshi": "宋史", "suishu": "隋书",
    "weishu": "魏书", "beiqishu": "北齐书", "liangshu": "梁书", "zhoushu": "周书",
    "songshu": "宋书", "nanshi": "南史", "qingshigao": "清史稿",
    "tanghuiyao": "唐会要", "tongdian": "通典", "wenxiantongkao": "文献通考",
    "quantangwen": "全唐文", "quantangshi": "全唐诗",
}


def load_cc():
    try:
        import opencc  # type: ignore
    except Exception:
        print("warning: 未安装 opencc，书名与篇目保留繁体", file=sys.stderr)
        return lambda s: s
    cc = opencc.OpenCC("t2s")
    return cc.convert


def book_of(item: dict, conv) -> str:
    url = item.get("url") or ""
    if "/wiki/" in url:
        page = url.split("/wiki/", 1)[1].split("/", 1)[0]
        page = page.split("#", 1)[0]
        if page:
            return conv(page).replace("_", " ")
    ab = (item.get("w") or "").strip()
    return ABBREV.get(ab, ab)


def loc_of(item: dict, conv) -> str:
    """卷次/篇目只取前两段：`卷10 汉纪二 高帝四年 …` → `卷10 汉纪二`。"""
    loc = conv((item.get("loc") or "").strip())
    parts = [p for p in loc.replace("　", " ").split(" ") if p]
    return " ".join(parts[:2]) if parts else ""


def build(conv) -> dict:
    import gzip

    lore = json.loads(gzip.decompress(LORE.read_bytes()).decode("utf-8"))
    known = {e.get("id") for e in lore.get("PLACE_LANDMARK_EVENTS", [])}

    out: dict[str, list[dict]] = {}
    missing = 0
    for path in sorted(glob.glob(str(VENDOR_SOURCES / "*.json"))):
        data = json.loads(Path(path).read_text(encoding="utf-8"))
        if not isinstance(data, dict):
            continue
        for key, items in data.items():
            if not key.startswith("event:") or not isinstance(items, list):
                continue
            eid = key[len("event:"):]
            if eid not in known:
                missing += 1
                continue
            rows = []
            for item in items:
                if not isinstance(item, dict):
                    continue
                book = book_of(item, conv)
                if not book:
                    continue
                row = {"book": book, "loc": loc_of(item, conv)}
                if item.get("url"):
                    row["url"] = item["url"]
                if row not in rows:
                    rows.append(row)
            if rows:
                out[eid] = rows

    if missing:
        print(f"note: {missing} 条索引的事件 id 不在 lore 里（上游有、App 未收），已跳过", file=sys.stderr)
    return {
        "version": 1,
        "note": "上游史源索引；仅覆盖 757 条大事里的一部分，缺的如实没有出处。",
        "sources": dict(sorted(out.items())),
    }


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--check", action="store_true", help="只比对输出是否与仓库内文件一致")
    args = ap.parse_args()

    payload = build(load_cc())
    text = json.dumps(payload, ensure_ascii=False, separators=(",", ":"), sort_keys=True) + "\n"

    if args.check:
        current = OUT.read_text(encoding="utf-8") if OUT.exists() else ""
        if current != text:
            print(f"stale: {OUT.relative_to(ROOT)} 与上游不一致，请重跑本脚本", file=sys.stderr)
            return 1
        print(f"ok: {OUT.relative_to(ROOT)} 是最新的")
        return 0

    OUT.write_text(text, encoding="utf-8")
    n = len(payload["sources"])
    print(f"wrote {OUT.relative_to(ROOT)}: {n} 条事件、{OUT.stat().st_size} 字节")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
