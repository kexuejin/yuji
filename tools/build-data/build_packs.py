#!/usr/bin/env python3
"""将人工审校通过的草稿（data/drafts/*/draft.json）一键批量打包进 packs/。

安全与质量纪律：
1. `reviewedBy` 为空直接拒绝打包（防止未经人审的 AI 草稿进入发布物）；
2. 重新执行 `validate_draft()` 质检，有错误直接拒绝；
3. 确定性 gzip（mtime=0）+ 逐文件 sha256，增量合并写入 `packs/index.json`（保留已有包）。
"""
from __future__ import annotations

import argparse
import gzip
import hashlib
import json
import sys
import tempfile
from pathlib import Path

from generate_pack_draft import DRAFTS_ROOT, ROOT, build_lore_indexes, load_lore, validate_draft

PACKS_ROOT = ROOT / "composeApp/src/commonMain/composeResources/files/atlas/packs"

DIM_MAP = [
    ("events", "EVENTS"),
    ("relations", "RELATIONS"),
    ("resources", "RESOURCES"),
    ("world_sync", "WORLD_SYNC"),
    # v0.4.0 PERSONS：declare-before-use 的包内人物画像（与事件/关系同包发布）。
    ("persons", "PERSONS"),
]


def base_schema(packs_root: Path) -> int:
    """从 base manifest 读 schemaVersion，让包声明与运行期保持一致（v0.4.0 = 4）。

    packs/ 位于 composeResources/files/atlas/packs，base manifest 在上一级。
    读不到就直接失败：静默写出错误 schema 会让新包被旧 App 整包拒绝。
    """
    manifest_path = packs_root.parent / "manifest.json"
    try:
        return int(json.loads(manifest_path.read_text(encoding="utf-8"))["schemaVersion"])
    except (OSError, KeyError, ValueError, json.JSONDecodeError) as exc:
        raise SystemExit(f"❌ 读不到 base manifest schemaVersion：{manifest_path}（{exc}）")


def write_gz(path: Path, data: object) -> dict:
    raw = json.dumps(data, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    gz = gzip.compress(raw, mtime=0)
    path.write_bytes(gz)
    return {
        "path": path.name,
        "sha256": hashlib.sha256(gz).hexdigest(),
        "bytes": len(gz),
    }


def build_one(
    draft_file: Path,
    packs_root: Path,
    lore_indexes: dict | None = None,
) -> tuple[bool, str]:
    envelope = json.loads(draft_file.read_text(encoding="utf-8"))
    pack_id = str(envelope.get("id", "")).strip()
    reviewer = envelope.get("reviewedBy")
    if not isinstance(reviewer, str) or not reviewer.strip():
        return False, f"{pack_id or draft_file}: 拒绝打包——尚未填写 reviewedBy（必须经人工审校）"

    data = envelope.get("data") or {}
    dynasty_key = str(envelope.get("dynastyKey", "")).strip()
    errors = validate_draft(data, int(envelope["from"]), int(envelope["to"]), dynasty_key, lore_indexes)
    if errors:
        return False, f"{pack_id}: 质检未通过（{len(errors)} 项）：{'; '.join(errors[:3])}"

    pack_dir = packs_root / pack_id
    pack_dir.mkdir(parents=True, exist_ok=True)
    files = []
    dims = []
    for key, dim_name in DIM_MAP:
        items = data.get(key) or []
        if items:
            files.append(write_gz(pack_dir / f"{key}.json.gz", items))
            dims.append(dim_name)
    if not files:
        return False, f"{pack_id}: 草稿内容为空"

    manifest = {
        "id": pack_id,
        "version": int(envelope.get("version", 1)),
        "kind": "CONTENT",
        "scope": {
            "dynasties": [envelope["dynastyKey"]],
            "from": int(envelope["from"]),
            "to": int(envelope["to"]),
            "dimensions": dims,
        },
        "license": envelope.get("license", "GPL-3.0"),
        "priority": int(envelope.get("priority", 20)),
        "merge": envelope.get("merge", "OVERLAY"),
        "reviewedBy": reviewer.strip(),
        "requiresBaseSchema": base_schema(packs_root),
        "files": files,
    }
    (pack_dir / "manifest.json").write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )
    return True, f"✓ {pack_id}（{len(files)} 维度，{sum(f['bytes'] for f in files)} 字节）"


def update_index(packs_root: Path, pack_ids: list[str]) -> None:
    index_path = packs_root / "index.json"
    existing: list[dict[str, str]] = []
    if index_path.is_file():
        existing = json.loads(index_path.read_text(encoding="utf-8")).get("packs", [])
    by_id = {p["id"]: p for p in existing}
    for pid in pack_ids:
        by_id[pid] = {"id": pid, "path": pid}
    merged = {"schemaVersion": 1, "packs": [by_id[k] for k in sorted(by_id)]}
    index_path.write_text(json.dumps(merged, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def self_test() -> int:
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        draft_file = root / "draft.json"
        out_packs = root / "packs"
        # 与真实布局一致：packs 的上一级放 base manifest（base_schema() 从这里读）
        (root / "manifest.json").write_text(json.dumps({"schemaVersion": 4}), encoding="utf-8")
        draft = {
            "id": "tang-detail",
            "version": 1,
            "dynastyKey": "tang",
            "from": 618,
            "to": 907,
            "reviewedBy": None,
            "data": {
                "events": [{"id": "own_tang_anshi", "dynastyKey": "tang", "year": 755, "coord": [108.94, 34.34], "site": "长安", "zh": "安史之乱"}],
                "relations": [],
                "resources": [],
                "world_sync": [],
            },
        }
        draft_file.write_text(json.dumps(draft), encoding="utf-8")
        ok, msg = build_one(draft_file, out_packs)
        assert not ok and "reviewedBy" in msg, f"unreviewed draft must fail, got: {ok} {msg}"

        draft["reviewedBy"] = "yuji-author"
        draft_file.write_text(json.dumps(draft), encoding="utf-8")
        ok, msg = build_one(draft_file, out_packs)
        assert ok, f"reviewed draft should pass, got: {msg}"
        update_index(out_packs, ["tang-detail"])
        assert (out_packs / "tang-detail/events.json.gz").is_file()
        assert (out_packs / "tang-detail/manifest.json").is_file()
        assert (out_packs / "index.json").is_file()
    print("build_packs self-test PASS")
    return 0


def main() -> int:
    ap = argparse.ArgumentParser(description="批量打包已审校的朝代扩展包草稿")
    ap.add_argument("--self-test", action="store_true", help="运行离线自测")
    args = ap.parse_args()
    if args.self_test:
        return self_test()

    drafts = sorted(DRAFTS_ROOT.glob("*/draft.json"))
    if not drafts:
        print(f"未在 {DRAFTS_ROOT} 找到任何草稿，请先运行 generate_pack_draft.py")
        return 0

    lore_indexes = build_lore_indexes(load_lore())
    built: list[str] = []
    failed = 0
    for df in drafts:
        ok, msg = build_one(df, PACKS_ROOT, lore_indexes)
        print(msg)
        if ok:
            built.append(json.loads(df.read_text(encoding="utf-8"))["id"])
        else:
            failed += 1
    if built:
        update_index(PACKS_ROOT, built)
        print(f"已更新 {PACKS_ROOT / 'index.json'}（新增/更新 {len(built)} 个包）")
    return 1 if failed else 0


if __name__ == "__main__":
    raise SystemExit(main())
