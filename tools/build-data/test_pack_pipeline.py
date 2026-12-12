#!/usr/bin/env python3
"""Pack Protocol v1 端到端闭环自测：
导出基准实体索引 → 草稿校验与单条隔离（模拟 OpenCode Go 产出后置门禁）→ 批量打包 + catalog → verify_packs 全量验收。
"""
from __future__ import annotations

import hashlib
import json
import subprocess
import sys
import tempfile
from pathlib import Path

BUILD_DATA = Path(__file__).resolve().parent
ROOT = BUILD_DATA.parents[1]
ATLAS = ROOT / "composeApp/src/commonMain/composeResources/files/atlas"

sys.path.insert(0, str(BUILD_DATA))
import export_entity_index  # noqa: E402
import verify_packs  # noqa: E402


def main() -> int:
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        idx_path = root / "base-entity-index.json"
        rc = export_entity_index.main(["--out", str(idx_path)])
        assert rc == 0 and idx_path.is_file(), "export_entity_index failed"
        entity_index = json.loads(idx_path.read_text(encoding="utf-8"))
        person_keys = {p["key"] for p in entity_index["persons"]}
        assert {"hanwudi", "weiqing", "huoqubing"} <= person_keys, "base-entity-index missing core persons"

        # 构造模拟 OpenCode Go 产出的混合草稿：含有效数据 + 两条幻觉坏条目
        drafts_root = root / "drafts"
        draft_dir = drafts_root / "xihan-batch-demo"
        draft_dir.mkdir(parents=True)
        draft_file = draft_dir / "draft.json"
        draft = {
            "protocolVersion": 1,
            "id": "xihan-batch-demo",
            "version": 1,
            "versionName": "1.0.0",
            "title": "西汉·批产测试包",
            "summary": "端到端自动产包与隔离闭环验证包。",
            "description": "通过 OpenCode Go 草稿隔离、build_packs 打包并校验元数据透传的测试包。",
            "author": "禹迹测试",
            "updatedAt": "2026-12-06",
            "source": "own",
            "dynastyKey": "xihan",
            "from": -202,
            "to": 8,
            "license": "GPL-3.0",
            "priority": 22,
            "merge": "OVERLAY",
            "reviewedBy": None,
            "data": {
                "persons": [
                    {
                        "key": "own_xihan_pe_sanghongyang",
                        "zh": "桑弘羊",
                        "dynastyKey": "xihan",
                        "span": [-152, -80],
                        "_provenance": {"source": "《汉书》"},
                    }
                ],
                "events": [
                    {
                        "id": "own_xihan_ev_yantie",
                        "dynastyKey": "xihan",
                        "year": -119,
                        "coord": [108.94, 34.34],
                        "site": "长安",
                        "zh": "桑弘羊推算缗钱与盐铁专卖以充军用",
                        "persons": ["hanwudi", "own_xihan_pe_sanghongyang"],
                    },
                    {
                        "id": "bad_unscoped_ev",
                        "dynastyKey": "xihan",
                        "year": -999,
                        "coord": [108.94, 34.34],
                        "site": "长安",
                        "zh": "幻觉越界事件",
                    },
                ],
                "relations": [
                    {
                        "id": "own_xihan_rel_hwd_shy",
                        "fromKey": "hanwudi",
                        "fromZh": "汉武帝",
                        "toKey": "own_xihan_pe_sanghongyang",
                        "toZh": "桑弘羊",
                        "type": "MONARCH",
                        "labelZh": "理财能臣",
                        "fromYear": -119,
                        "toYear": -87,
                        "evidenceKind": "HISTORY",
                        "anchorEventId": "own_xihan_ev_yantie",
                        "noteZh": "桑弘羊主政盐铁专卖以充军需。",
                    },
                    {
                        "id": "own_xihan_rel_ghost",
                        "fromKey": "hanwudi",
                        "fromZh": "汉武帝",
                        "toKey": "own_xihan_pe_nonexistent",
                        "toZh": "不存在",
                        "type": "MONARCH",
                        "labelZh": "幻觉关系",
                    },
                ],
                "themes": [
                    {
                        "id": "own_xihan_theme_fiscal",
                        "titleZh": "汉武财政与边政",
                        "dynastyKey": "xihan",
                        "yearFrom": -119,
                        "yearTo": -87,
                        "personKeys": ["hanwudi", "own_xihan_pe_sanghongyang"],
                        "eventIds": ["own_xihan_ev_yantie"],
                    }
                ],
                "resources": [],
                "world_sync": [],
            },
        }
        draft_file.write_text(json.dumps(draft, ensure_ascii=False, indent=2), encoding="utf-8")

        # Step 1: 独立门禁 + 单条隔离
        proc = subprocess.run(
            [sys.executable, str(BUILD_DATA / "generate_pack_draft.py"),
             "--validate-only", str(draft_file), "--quarantine"],
            check=False, text=True, capture_output=True,
        )
        assert proc.returncode == 0, f"validate-only + quarantine failed: {proc.stdout}\n{proc.stderr}"
        cleaned = json.loads(draft_file.read_text(encoding="utf-8"))
        assert len(cleaned.get("quarantined") or []) == 2, f"expected 2 quarantined items, got {cleaned.get('quarantined')}"
        assert len(cleaned["data"]["events"]) == 1 and len(cleaned["data"]["relations"]) == 1

        # Step 2: 模拟人审签名 + 批量打包 + 生成 packs-catalog.json
        cleaned["reviewedBy"] = "pipeline-reviewer"
        draft_file.write_text(json.dumps(cleaned, ensure_ascii=False, indent=2), encoding="utf-8")

        atlas_dir = root / "atlas"
        packs_dir = atlas_dir / "packs"
        packs_dir.mkdir(parents=True)
        (atlas_dir / "manifest.json").write_text(
            (ATLAS / "manifest.json").read_text(encoding="utf-8"),
            encoding="utf-8",
        )
        catalog_file = root / "packs-catalog.json"
        proc2 = subprocess.run(
            [sys.executable, str(BUILD_DATA / "build_packs.py"),
             "--drafts-root", str(drafts_root),
             "--packs-root", str(packs_dir),
             "--emit-catalog", str(catalog_file),
             "--base-url", "https://example.com/releases/packs"],
            check=False, text=True, capture_output=True,
        )
        assert proc2.returncode == 0, f"build_packs failed: {proc2.stdout}\n{proc2.stderr}"

        # Step 3: verify_packs 全量验收打包结果 & 核对 catalog manifestSha256
        # 成语登记表是跨包权威表：这个临时包里没有 idioms 维度，
        # 不隔离的话全局门禁会拿真实登记表的 156 条去核对临时包（必然报「没有 idioms 维度」）。
        temp_idiom_registry = root / "idioms-registry.json"
        temp_idiom_registry.write_text(
            json.dumps({"schemaVersion": 1, "idioms": {}}, ensure_ascii=False),
            encoding="utf-8",
        )
        v_errors = verify_packs.verify(
            packs_root=packs_dir,
            base_manifest=atlas_dir / "manifest.json",
            base_lore=ATLAS / "lore.json.gz",
            registry_path=ROOT / "data-sources/registry.yaml",
            idioms_registry_path=temp_idiom_registry,
        )
        assert not v_errors, f"verify_packs rejected generated pack: {v_errors}"

        cat = json.loads(catalog_file.read_text(encoding="utf-8"))
        assert cat["schemaVersion"] == 1 and len(cat["packs"]) == 1
        entry = cat["packs"][0]
        actual_sha = hashlib.sha256((packs_dir / "xihan-batch-demo/manifest.json").read_bytes()).hexdigest()
        assert entry["manifestSha256"] == actual_sha
        assert entry["title"] == "西汉·批产测试包"
        assert entry["versionName"] == "1.0.0"
        assert entry["author"] == "禹迹测试"
        assert entry["description"].startswith("通过 OpenCode Go")
        assert entry["updatedAt"] == "2026-12-06"
        assert (packs_dir / "xihan-batch-demo/themes.json.gz").is_file()

    print("✓ Pack Protocol v1 闭环管线测试通过（导出索引 → 幻觉隔离 → 批量打包 → 目录签发 → verify_packs 验收）")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
