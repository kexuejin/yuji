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
    # v1 THEMES：多视角专题入口。
    ("themes", "THEMES"),
    # v1 ARCS：文化脉络（tang-shi 之前只有专用脚本产出，草稿里的 ARCS 会被静默丢弃）。
    ("arcs", "ARCS"),
    # v1 SOURCES：逐条史源（主键 eventId）。
    ("sources", "SOURCES"),
    # v1.1 CITIES / POLITIES / JOURNEYS：从 RESERVED 转 ACTIVE 的三个维度，
    # 草稿里放了却没接构建器就会静默丢弃（ARCS 当初就是这么丢的）。
    ("cities", "CITIES"),
    ("polities", "POLITIES"),
    ("journeys", "JOURNEYS"),
    # v1.2 IDIOMS：成语/典故（主键 id=own_<朝代>_idm_*，跨包唯一，见 data/registry/idioms.json）。
    ("idioms", "IDIOMS"),
]


def base_schema(packs_root: Path) -> int:
    """从 base manifest 读 schemaVersion，让包声明与运行期保持一致（v1 / schema 5）。"""
    manifest_path = packs_root.parent / "manifest.json"
    try:
        return int(json.loads(manifest_path.read_text(encoding="utf-8"))["schemaVersion"])
    except (OSError, KeyError, ValueError, json.JSONDecodeError) as exc:
        raise SystemExit(f"❌ 读不到 base manifest schemaVersion：{manifest_path}（{exc}）")


def write_gz(path: Path, data: object, dimension: str) -> dict:
    raw = json.dumps(data, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    gz = gzip.compress(raw, mtime=0)
    path.write_bytes(gz)
    return {
        "path": path.name,
        "dimension": dimension,
        "sha256": hashlib.sha256(gz).hexdigest(),
        "bytes": len(gz),
        "uncompressedBytes": len(raw),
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

    # 重建已发布包的保护：草稿不得静默丢掉已发布维度，version 不得回退。
    existing: dict = {}
    existing_manifest = pack_dir / "manifest.json"
    if existing_manifest.is_file():
        try:
            existing = json.loads(existing_manifest.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError):
            existing = {}

    planned = [(key, dim_name, data.get(key) or []) for key, dim_name in DIM_MAP]
    planned = [(key, dim_name, items) for key, dim_name, items in planned if items]
    if not planned:
        return False, f"{pack_id}: 草稿内容为空"
    dims = [dim_name for _, dim_name, _ in planned]

    if existing:
        existing_dims = {f.get("dimension") for f in existing.get("files") or [] if isinstance(f, dict)}
        missing = sorted(d for d in existing_dims - set(dims) if d)
        if missing:
            return False, (
                f"{pack_id}: 草稿缺少已发布维度 {missing}，拒绝用草稿覆盖已发布包"
                "（先补全草稿，或先停用/下线旧包）"
            )
        version = int(envelope.get("version", 1))
        old_version = existing.get("version")
        if isinstance(old_version, int) and version < old_version:
            return False, f"{pack_id}: 草稿 version={version} 低于已发布 version={old_version}（不得回退）"

    files = [write_gz(pack_dir / f"{key}.json.gz", items, dim_name) for key, dim_name, items in planned]

    # 清理不再产出的旧维度文件，避免 verify_packs 报「未声明的数据文件」。
    keep = {f["path"] for f in files}
    for stale in pack_dir.glob("*.json.gz"):
        if stale.name not in keep:
            stale.unlink()

    opt_dims = [d for d in ("THEMES",) if d in dims]
    manifest = {
        "protocolVersion": 1,
        "id": pack_id,
        "version": int(envelope.get("version", 1)),
        **({"versionName": envelope["versionName"]} if envelope.get("versionName") else {}),
        "title": envelope.get("title", "") or pack_id,
        "summary": envelope.get("summary", "") or f"{pack_id} 扩展包",
        **({"description": envelope["description"]} if envelope.get("description") else {}),
        **({"author": envelope["author"]} if envelope.get("author") else {}),
        **({"updatedAt": envelope["updatedAt"]} if envelope.get("updatedAt") else {}),
        **({"homepage": envelope["homepage"]} if envelope.get("homepage") else {}),
        "kind": envelope.get("kind", "CONTENT"),
        "scope": {
            "dynasties": [envelope["dynastyKey"]],
            "from": int(envelope["from"]),
            "to": int(envelope["to"]),
            "dimensions": dims,
            **({"optionalDimensions": opt_dims} if opt_dims else {}),
        },
        "source": envelope.get("source", "own"),
        "license": envelope.get("license", "GPL-3.0"),
        "priority": int(envelope.get("priority", 20)),
        "merge": envelope.get("merge", "OVERLAY"),
        "reviewedBy": reviewer.strip(),
        "requiresBaseSchema": base_schema(packs_root),
        "files": files,
    }
    # 目录元数据透传：verify_packs 会校验这些字段，之前 build_packs 直接丢弃。
    for key in ("guideHints", "dependencies"):
        if envelope.get(key) is not None:
            manifest[key] = envelope[key]
    (pack_dir / "manifest.json").write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )
    return True, f"✓ {pack_id}（{len(files)} 维度，{sum(f['bytes'] for f in files)} 字节）"


def emit_catalog(packs_root: Path, out_path: Path, base_url: str) -> dict:
    """扫描 packs/index.json 中的包并产出远端安装目录 packs-catalog.json（匹配 PackInstaller.PackCatalog）。"""
    index = json.loads((packs_root / "index.json").read_text(encoding="utf-8"))
    root_url = base_url.rstrip("/")
    entries = []
    for item in index.get("packs") or []:
        pid = item["id"]
        rel = item["path"]
        man_path = packs_root / rel / "manifest.json"
        man_bytes = man_path.read_bytes()
        man = json.loads(man_bytes.decode("utf-8"))
        entries.append({
            "id": pid,
            "version": int(man["version"]),
            "versionName": man.get("versionName", ""),
            "kind": man["kind"],
            "title": man.get("title") or pid,
            "summary": man.get("summary") or "",
            "description": man.get("description") or "",
            "author": man.get("author") or "",
            "updatedAt": man.get("updatedAt") or "",
            "homepage": man.get("homepage") or "",
            "license": man.get("license", "GPL-3.0"),
            "manifestUrl": f"{root_url}/{rel}/manifest.json",
            "baseUrl": f"{root_url}/{rel}",
            "manifestSha256": hashlib.sha256(man_bytes).hexdigest(),
        })
    catalog = {"schemaVersion": 1, "packs": entries}
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(catalog, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return catalog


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
        (root / "manifest.json").write_text(json.dumps({"schemaVersion": 5}), encoding="utf-8")
        draft = {
            "protocolVersion": 1,
            "id": "tang-detail",
            "version": 1,
            "versionName": "1.0.0",
            "title": "唐代详包",
            "summary": "安史之乱与诗路专题",
            "description": "唐代详包完整说明。",
            "author": "禹迹社区",
            "updatedAt": "2026-12-06",
            "source": "own",
            "dynastyKey": "tang",
            "from": 618,
            "to": 907,
            "reviewedBy": None,
            "data": {
                "events": [{"id": "own_tang_anshi", "dynastyKey": "tang", "year": 755, "coord": [108.94, 34.34], "site": "长安", "zh": "安史之乱"}],
                "relations": [],
                "resources": [],
                "world_sync": [],
                "themes": [{"id": "own_tang_theme_1", "titleZh": "安史之乱脉络", "eventIds": ["own_tang_anshi"]}],
                "arcs": [{"id": "own_tang_arc_1", "dynastyKey": "tang", "stage": "盛唐", "fromYear": 713, "toYear": 755,
                          "titleZh": "开元盛世", "policyZh": "府兵制转向募兵制"}],
            },
            "guideHints": ["先读安史之乱事件"],
        }
        draft_file.write_text(json.dumps(draft), encoding="utf-8")
        ok, msg = build_one(draft_file, out_packs)
        assert not ok and "reviewedBy" in msg, f"unreviewed draft must fail, got: {ok} {msg}"

        draft["reviewedBy"] = "yuji-author"
        draft_file.write_text(json.dumps(draft), encoding="utf-8")
        ok, msg = build_one(draft_file, out_packs)
        assert ok, f"reviewed draft should pass, got: {msg}"
        update_index(out_packs, ["tang-detail"])
        catalog_path = out_packs / "packs-catalog.json"
        cat = emit_catalog(out_packs, catalog_path, "https://example.com/packs")
        assert len(cat["packs"]) == 1 and cat["packs"][0]["manifestSha256"], "catalog emit failed"
        assert (out_packs / "tang-detail/events.json.gz").is_file()
        assert (out_packs / "tang-detail/themes.json.gz").is_file()
        assert (out_packs / "tang-detail/arcs.json.gz").is_file(), "ARCS 必须被产出（之前会被静默丢弃）"
        man = json.loads((out_packs / "tang-detail/manifest.json").read_text(encoding="utf-8"))
        assert man.get("guideHints") == ["先读安史之乱事件"], "guideHints 必须透传"
        assert (out_packs / "tang-detail/manifest.json").is_file()

        # 重建保护：草稿缺已发布维度必须拒绝，不得静默丢数据。
        draft_missing = json.loads(json.dumps(draft))
        draft_missing["data"]["themes"] = []
        draft_file.write_text(json.dumps(draft_missing), encoding="utf-8")
        ok, msg = build_one(draft_file, out_packs)
        assert not ok and "缺少已发布维度" in msg, f"缺维度必须拒绝，got: {ok} {msg}"

        # version 回退必须拒绝。
        draft_low = json.loads(json.dumps(draft))
        draft_low["version"] = 0
        draft_file.write_text(json.dumps(draft_low), encoding="utf-8")
        ok, msg = build_one(draft_file, out_packs)
        assert not ok and "不得回退" in msg, f"version 回退必须拒绝，got: {ok} {msg}"

        # 陈旧维度文件必须被清理（否则 verify_packs 报「未声明的数据文件」）。
        (out_packs / "tang-detail/stale.json.gz").write_bytes(b"[]")
        draft_file.write_text(json.dumps(draft), encoding="utf-8")
        ok, msg = build_one(draft_file, out_packs)
        assert ok, f"正常重建应成功，got: {msg}"
        assert not (out_packs / "tang-detail/stale.json.gz").exists(), "陈旧维度文件必须被清理"
        assert (out_packs / "index.json").is_file()
    print("build_packs self-test PASS")
    return 0


def main() -> int:
    ap = argparse.ArgumentParser(description="批量打包已审校的朝代扩展包草稿")
    ap.add_argument("--self-test", action="store_true", help="运行离线自测")
    ap.add_argument("--drafts-root", type=Path, default=DRAFTS_ROOT, help="草稿根目录")
    ap.add_argument("--packs-root", type=Path, default=PACKS_ROOT, help="扩展包输出根目录")
    ap.add_argument("--emit-catalog", type=Path, nargs="?", const=ROOT / "packs-catalog.json",
                    help="同时生成远端目录 packs-catalog.json（省略路径时写到仓库根目录 packs-catalog.json）")
    ap.add_argument("--base-url", default="https://github.com/kexuejin/yuji/releases/latest/download/packs",
                    help="生成 packs-catalog.json 时的基地址前缀")
    args = ap.parse_args()
    if args.self_test:
        return self_test()

    drafts = sorted(args.drafts_root.glob("*/draft.json"))
    built: list[str] = []
    failed = 0
    if not drafts:
        print(f"未在 {args.drafts_root} 找到新草稿")
    else:
        lore_indexes = build_lore_indexes(load_lore())
        for df in drafts:
            ok, msg = build_one(df, args.packs_root, lore_indexes)
            print(msg)
            if ok:
                built.append(json.loads(df.read_text(encoding="utf-8"))["id"])
            else:
                failed += 1
        if built:
            update_index(args.packs_root, built)
            print(f"已更新 {args.packs_root / 'index.json'}（新增/更新 {len(built)} 个包）")
    if args.emit_catalog:
        cat = emit_catalog(args.packs_root, args.emit_catalog, args.base_url)
        print(f"✓ 已生成远端目录 {args.emit_catalog}（共 {len(cat['packs'])} 个包）")
    return 1 if failed else 0


if __name__ == "__main__":
    raise SystemExit(main())
