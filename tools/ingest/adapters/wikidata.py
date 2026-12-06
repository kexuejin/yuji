#!/usr/bin/env python3
"""Wikidata（CC0-1.0）离线骨架抽取适配器（WP-25）。

职责：
1. 生成标准化的 Wikidata SPARQL 查询，用于按 QID 批量拉取人物亲属/师徒关系边与同期世界史节点；
2. 将拉取到的原始绑定结果归一化为 `yuji` 的 `PersonRelation` / `WorldSyncEvent` 草稿 JSON，
   每条记录强制写入 `_provenance: { source: "wikidata", license: "CC0-1.0", ref: <snapshot> }`；
3. 自带 `--self-test` 离线自测（不联网即可验证映射与出处字段完整性）。
"""
from __future__ import annotations

import argparse
import json
import sys
from typing import Any

WIKIDATA_LICENSE = "CC0-1.0"
WIKIDATA_SOURCE_ID = "wikidata"

# 仅映射公开结构化关系属性（Wikidata CC0）
RELATION_PROPERTY_MAP: dict[str, tuple[str, str, str]] = {
    "P22": ("KIN", "父子", "Father"),
    "P25": ("KIN", "母子", "Mother"),
    "P26": ("KIN", "夫妻", "Spouse"),
    "P40": ("KIN", "子女", "Child"),
    "P1066": ("MENTOR", "师徒", "Student of"),
    "P802": ("MENTOR", "弟子", "Student"),
}


def build_relation_sparql(qids: list[str]) -> str:
    """生成批量查询指定 QID 关系边的 SPARQL 语句。"""
    values = " ".join(f"wd:{q.strip()}" for q in qids if q.strip().startswith("Q"))
    props = " ".join(f"wdt:{p}" for p in RELATION_PROPERTY_MAP)
    return (
        "SELECT ?from ?fromLabel ?prop ?to ?toLabel WHERE {\n"
        f"  VALUES ?from {{ {values} }}\n"
        f"  VALUES ?prop {{ {props} }}\n"
        "  ?from ?prop ?to .\n"
        "  SERVICE wikibase:label { bd:serviceParam wikibase:language \"zh-hans,zh,en\". }\n"
        "}\n"
    )


def normalize_relation_rows(
    rows: list[dict[str, Any]],
    qid_to_key: dict[str, str],
    snapshot_ref: str,
) -> list[dict[str, Any]]:
    """将 Wikidata 绑定行归一为 PersonRelation 草稿结构并附加 _provenance。"""
    out: list[dict[str, Any]] = []
    seen: set[str] = set()
    for row in rows:
        from_qid = str(row.get("fromQid", "")).strip()
        to_qid = str(row.get("toQid", "")).strip()
        prop = str(row.get("prop", "")).strip()
        if prop not in RELATION_PROPERTY_MAP or not from_qid or not to_qid:
            continue
        rel_type, label_zh, label_en = RELATION_PROPERTY_MAP[prop]
        from_key = qid_to_key.get(from_qid, from_qid.lower())
        to_key = qid_to_key.get(to_qid, to_qid.lower())
        rid = f"wd_{from_key}_{prop.lower()}_{to_key}"
        if rid in seen:
            continue
        seen.add(rid)
        out.append(
            {
                "id": rid,
                "fromKey": from_key,
                "fromZh": str(row.get("fromZh") or from_key),
                "toKey": to_key,
                "toZh": str(row.get("toZh") or to_key),
                "type": rel_type,
                "labelZh": label_zh,
                "labelEn": label_en,
                "noteZh": "",
                "_provenance": {
                    "source": WIKIDATA_SOURCE_ID,
                    "license": WIKIDATA_LICENSE,
                    "ref": snapshot_ref,
                },
            }
        )
    return out


def self_test() -> int:
    sparql = build_relation_sparql(["Q7071", "Q33772"])
    assert "wd:Q7071" in sparql and "wdt:P1066" in sparql
    sample = [
        {"fromQid": "Q7071", "fromZh": "李白", "prop": "P1066", "toQid": "Q33772", "toZh": "杜甫"},
        {"fromQid": "Q7071", "fromZh": "李白", "prop": "P9999", "toQid": "Q1", "toZh": "忽略"},
    ]
    rows = normalize_relation_rows(sample, {"Q7071": "libai", "Q33772": "dufu"}, "2026-12-05")
    assert len(rows) == 1, f"expected 1 row, got {len(rows)}"
    assert rows[0]["_provenance"]["source"] == "wikidata"
    assert rows[0]["_provenance"]["license"] == "CC0-1.0"
    print("wikidata adapter self-test PASS")
    return 0


def main() -> int:
    ap = argparse.ArgumentParser(description="Wikidata CC0 skeleton adapter")
    ap.add_argument("--self-test", action="store_true", help="运行离线自测")
    args = ap.parse_args()
    if args.self_test:
        return self_test()
    print(json.dumps({"source": WIKIDATA_SOURCE_ID, "license": WIKIDATA_LICENSE}, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
