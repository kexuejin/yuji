#!/usr/bin/env python3
"""内容扩展包门禁（Pack Protocol v1 / Base Schema v5）：
packs/index.json + 每包 manifest + 逐文件 sha256/bytes/uncompressedBytes + 许可登记表 + 数据引用合法性。

遵循单一契约原则：
- 构建期严格拒绝 manifest.json 未知字段（防拼写错误）；
- 校验 protocolVersion=1、requiresBaseSchema ≤ base、source 在 data-sources/registry.yaml 中登记且允许再分发；
- 校验安全单段文件名、解压体积 ≤ 8 MiB、单压缩文件 ≤ 32 MiB、整包 ≤ 64 MiB；
- 校验跨包 dependencies 完整性，以及 EVENTS / RELATIONS / RESOURCES / WORLD_SYNC / PERSONS / ARCS / THEMES / GEOMETRY 引用与时空合法性。
"""

from __future__ import annotations

import gzip
import hashlib
import json
import math
import re
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ATLAS = ROOT / "composeApp/src/commonMain/composeResources/files/atlas"
PACKS = ATLAS / "packs"
INDEX = PACKS / "index.json"
BASE_MANIFEST = ATLAS / "manifest.json"
BASE_LORE = ATLAS / "lore.json.gz"
LEAK_SIG_FILE = Path(__file__).resolve().parent / "chgis_leak_signatures.json"
REGISTRY_FILE = ROOT / "data-sources/registry.yaml"

PROTOCOL_VERSION = 1
INDEX_SCHEMA = 1
MAX_UNCOMPRESSED_BYTES = 8 * 1024 * 1024
MAX_FILE_BYTES = 32 * 1024 * 1024
MAX_PACK_BYTES = 64 * 1024 * 1024

KINDS = {"CONTENT", "GEOMETRY", "TRANSLATION", "ERRATA"}
MERGES = {"OVERLAY", "OVERRIDE", "REPLACE"}
EVIDENCE_KINDS = {"HISTORY", "STRUCTURED_KB", "LITERATURE"}
DIMENSIONS = {
    "EVENTS": "events.json.gz",
    "CITIES": "cities.json.gz",
    "PERSONS": "persons.json.gz",
    "POLITIES": "polities.json.gz",
    "GEOMETRY": "geometry.json.gz",
    "TEXT": "translations.json",
    "RELATIONS": "relations.json.gz",
    "RESOURCES": "resources.json.gz",
    "WORLD_SYNC": "world_sync.json.gz",
    "ARCS": "arcs.json.gz",
    "THEMES": "themes.json.gz",
}

ALLOWED_MANIFEST_KEYS = {
    "protocolVersion", "id", "version", "versionName", "title", "summary",
    "description", "author", "updatedAt", "homepage", "kind", "scope",
    "source", "license", "priority", "merge", "reviewedBy", "requiresBaseSchema",
    "dependencies", "guideHints", "files",
}
ALLOWED_SCOPE_KEYS = {"dynasties", "from", "to", "dimensions", "optionalDimensions"}
ALLOWED_FILE_KEYS = {"path", "dimension", "sha256", "bytes", "uncompressedBytes"}

# 只有明确允许再分发的许可才准进包；新增条目必须先在 NOTICE 里写清归属。
REDISTRIBUTABLE_LICENSES = {"GPL-3.0", "CC0-1.0", "CC-BY-4.0", "MIT", "Apache-2.0"}

RECORD_FIELDS = {
    "EVENTS": ("dynastyKey", "year", "zh"),
    "RELATIONS": ("fromKey", "toKey", "type"),
    "RESOURCES": ("kind", "titleZh"),
    "WORLD_SYNC": ("titleZh", "fromYear"),
    "PERSONS": ("key", "zh", "dynastyKey", "span"),
    "ARCS": ("dynastyKey", "stage", "fromYear", "toYear", "titleZh"),
    "THEMES": ("titleZh",),
}

PERSON_KEY_PREFIX = "own_"


def _safe_rel(path: str) -> bool:
    if not path or path.startswith("/") or "\\" in path:
        return False
    parts = Path(path).parts
    return all(p not in ("..", "") for p in parts)


def _safe_file_name(path: str) -> bool:
    return bool(path) and "/" not in path and "\\" not in path and ".." not in path and path != "."


def _sha256(blob: bytes) -> str:
    return hashlib.sha256(blob).hexdigest()


def _load_gz_json(path: Path) -> tuple[object, int]:
    raw = gzip.decompress(path.read_bytes())
    return json.loads(raw.decode("utf-8")), len(raw)


def _load_registry_sources(registry_path: Path) -> dict[str, dict]:
    """零第三方依赖解析 data-sources/registry.yaml 的 sources id -> {redistribute, license}。"""
    if not registry_path.is_file():
        return {}
    sources: dict[str, dict] = {}
    cur_id: str | None = None
    in_sources = False
    for raw_line in registry_path.read_text(encoding="utf-8").splitlines():
        line = raw_line.split("#", 1)[0].rstrip()
        if not line.strip():
            continue
        if line.startswith("sources:"):
            in_sources = True
            continue
        if not in_sources:
            continue
        if not line.startswith(" "):
            in_sources = False
            continue
        m_id = re.match(r"^\s*-\s*id:\s*([^\s]+)\s*$", line)
        if m_id:
            cur_id = m_id.group(1).strip("'\"")
            sources[cur_id] = {"redistribute": False, "license": ""}
            continue
        if cur_id:
            m_red = re.match(r"^\s*redistribute:\s*(true|false)\s*$", line)
            if m_red:
                sources[cur_id]["redistribute"] = m_red.group(1) == "true"
            m_lic = re.match(r"^\s*license:\s*([^\s]+)\s*$", line)
            if m_lic:
                sources[cur_id]["license"] = m_lic.group(1).strip("'\"")
    return sources


def _geo_signature(geometry: dict) -> str | None:
    pts: set[str] = set()

    def walk(c):
        if not isinstance(c, list):
            return
        if c and isinstance(c[0], (int, float)):
            pts.add(f"{math.floor(c[0] * 1e4 + 0.5)},{math.floor(c[1] * 1e4 + 0.5)}")
            return
        for x in c:
            walk(x)

    walk(geometry.get("coordinates"))
    if not pts:
        return None
    return hashlib.sha256(";".join(sorted(pts)).encode("utf-8")).hexdigest()


def _load_leak_signatures(errors: list[str]) -> set[str]:
    if not LEAK_SIG_FILE.is_file():
        errors.append(f"缺失 CHGIS 泄漏签名库：{LEAK_SIG_FILE}")
        return set()
    try:
        sigs = json.loads(LEAK_SIG_FILE.read_text(encoding="utf-8")).get("signatures")
        if isinstance(sigs, (list, dict)) and sigs:
            return set(sigs.keys() if isinstance(sigs, dict) else sigs)
    except (OSError, json.JSONDecodeError) as exc:
        errors.append(f"读取 CHGIS 签名库失败：{exc}")
        return set()
    errors.append(f"CHGIS 签名库无效或为空：{LEAK_SIG_FILE}")
    return set()


def verify(
    packs_root: Path = PACKS,
    base_manifest: Path = BASE_MANIFEST,
    base_lore: Path = BASE_LORE,
    registry_path: Path = REGISTRY_FILE,
) -> list[str]:
    errors: list[str] = []
    if not base_manifest.is_file():
        return [f"缺 base manifest：{base_manifest}"]
    base_schema = json.loads(base_manifest.read_text(encoding="utf-8")).get("schemaVersion")
    if not isinstance(base_schema, int):
        return [f"base manifest schemaVersion 非法：{base_schema!r}"]

    persons, dynasties, base_events, base_spans = _load_base_refs(base_lore)
    registry = _load_registry_sources(registry_path)

    index_path = packs_root / "index.json"
    if not index_path.is_file():
        return [f"缺包索引：{index_path}"]
    try:
        index = json.loads(index_path.read_text(encoding="utf-8"))
    except json.JSONDecodeError as exc:
        return [f"packs/index.json 不是合法 JSON：{exc}"]
    if index.get("schemaVersion") != INDEX_SCHEMA:
        errors.append(f"packs/index.json schemaVersion 期望 {INDEX_SCHEMA}，实际 {index.get('schemaVersion')!r}")
    packs = index.get("packs")
    if not isinstance(packs, list) or not packs:
        errors.append("packs/index.json 的 packs 缺失或为空")
        return errors

    seen_ids: set[str] = set()
    declared_by_pack: dict[str, dict[str, int]] = {}
    manifests_by_id: dict[str, dict] = {}
    pack_allowed_events: dict[str, int] = dict(base_events)
    pack_allowed_persons: set[str] = set(persons)

    parsed_packs: list[tuple[str, Path]] = []
    for i, entry in enumerate(packs):
        where = f"index.packs[{i}]"
        if not isinstance(entry, dict):
            errors.append(f"{where}: 不是对象")
            continue
        pid = entry.get("id")
        rel = entry.get("path")
        if not isinstance(pid, str) or not pid.strip():
            errors.append(f"{where}: 缺 id")
            continue
        if pid in seen_ids:
            errors.append(f"{where}: id 重复：{pid}")
            continue
        seen_ids.add(pid)
        if not isinstance(rel, str) or not _safe_rel(rel):
            errors.append(f"{where}({pid}): path 非法（必须是包内相对目录）：{rel!r}")
            continue
        pack_dir = (packs_root / rel).resolve()
        if packs_root.resolve() not in pack_dir.parents and pack_dir != packs_root.resolve():
            errors.append(f"{where}({pid}): path 越出 packs/ 目录：{rel!r}")
            continue
        parsed_packs.append((pid, pack_dir))

    for pid, pack_dir in parsed_packs:
        pack_errors, declared_persons, manifest_obj = _verify_pack(
            pack_dir, pid, base_schema, persons, dynasties, base_events, base_spans, registry
        )
        errors.extend(pack_errors)
        declared_by_pack[pid] = declared_persons
        if isinstance(manifest_obj, dict):
            manifests_by_id[pid] = manifest_obj

    # 校验跨包 dependencies
    for pid, man in manifests_by_id.items():
        deps = man.get("dependencies")
        if deps is None:
            continue
        if not isinstance(deps, list):
            errors.append(f"{pid}: dependencies 必须是数组")
            continue
        for dep in deps:
            if not isinstance(dep, dict) or not isinstance(dep.get("id"), str):
                errors.append(f"{pid}: dependencies 项格式非法：{dep!r}")
                continue
            dep_id = dep["id"]
            min_ver = dep.get("minVersion", 1)
            target = manifests_by_id.get(dep_id)
            if target is None:
                errors.append(f"{pid}: 缺少前置依赖包 {dep_id}（要求 version ≥ {min_ver}）")
            elif int(target.get("version", 0)) < int(min_ver):
                errors.append(
                    f"{pid}: 前置依赖包 {dep_id} 版本过低（当前 {target.get('version')}，要求 ≥ {min_ver}）"
                )

    owner: dict[str, str] = {}
    for pid in sorted(declared_by_pack):
        for key in declared_by_pack[pid]:
            if key in owner and owner[key] != pid:
                errors.append(
                    f"人物 key {key!r} 同时被 {owner[key]} 与 {pid} 声明；"
                    "只应有一个包声明该人物（跨包引用会随卸包变成死链）"
                )
            owner.setdefault(key, pid)
    return errors


def _load_base_refs(base_lore: Path) -> tuple[set[str], set[str], dict[str, int], dict[str, list[int]]]:
    if not base_lore.is_file():
        return set(), set(), {}, {}
    try:
        lore, _ = _load_gz_json(base_lore)
    except (OSError, gzip.BadGzipFile, json.JSONDecodeError):
        return set(), set(), {}, {}
    if not isinstance(lore, dict):
        return set(), set(), {}, {}
    persons = {p.get("key") for p in lore.get("PERSON_PROFILES") or [] if isinstance(p, dict) and p.get("key")}
    dynasties = {
        p.get("dynastyKey")
        for group in ("PERSON_PROFILES", "POLITY_PROFILES")
        for p in lore.get(group) or []
        if isinstance(p, dict) and p.get("dynastyKey")
    }
    events = {
        e["id"]: int(e["year"])
        for e in lore.get("PLACE_LANDMARK_EVENTS") or []
        if isinstance(e, dict) and isinstance(e.get("id"), str) and isinstance(e.get("year"), int)
    }
    spans = {
        p["key"]: p["span"]
        for p in lore.get("PERSON_PROFILES") or []
        if isinstance(p, dict) and isinstance(p.get("key"), str) and isinstance(p.get("span"), list) and len(p["span"]) >= 2
    }
    return persons, dynasties, events, spans


def _verify_pack(
    pack_dir: Path,
    expect_id: str,
    base_schema: int,
    persons: set[str],
    dynasties: set[str],
    base_events: dict[str, int] | None = None,
    base_spans: dict[str, list[int]] | None = None,
    registry: dict[str, dict] | None = None,
) -> tuple[list[str], dict[str, int], dict | None]:
    errors: list[str] = []
    declared_persons: dict[str, int] = {}
    manifest_path = pack_dir / "manifest.json"
    if not manifest_path.is_file():
        return [f"{expect_id}: 缺 manifest.json"], declared_persons, None
    try:
        m = json.loads(manifest_path.read_text(encoding="utf-8"))
    except json.JSONDecodeError as exc:
        return [f"{expect_id}: manifest.json 不是合法 JSON：{exc}"], declared_persons, None
    if not isinstance(m, dict):
        return [f"{expect_id}: manifest.json 顶层必须是对象"], declared_persons, None

    unknown_keys = sorted(set(m.keys()) - ALLOWED_MANIFEST_KEYS)
    if unknown_keys:
        errors.append(f"{expect_id}: manifest 含未定义字段：{unknown_keys}")

    if m.get("protocolVersion") != PROTOCOL_VERSION:
        errors.append(f"{expect_id}: protocolVersion 必须为 {PROTOCOL_VERSION}，实际 {m.get('protocolVersion')!r}")
    if m.get("id") != expect_id:
        errors.append(f"{expect_id}: manifest.id={m.get('id')!r} 与 index 不一致")
    version = m.get("version")
    if not isinstance(version, int) or version < 1:
        errors.append(f"{expect_id}: version 必须是 ≥1 的整数，实际 {version!r}")
    for meta_field in ("versionName", "author", "description", "title", "summary"):
        val = m.get(meta_field)
        if val is not None and (not isinstance(val, str) or not val.strip()):
            errors.append(f"{expect_id}: {meta_field} 若声明则必须为非空字符串")
    updated_at = m.get("updatedAt")
    if updated_at is not None and (
        not isinstance(updated_at, str) or not re.fullmatch(r"\d{4}-\d{2}-\d{2}", updated_at)
    ):
        errors.append(f"{expect_id}: updatedAt 格式非法（期望 YYYY-MM-DD），实际 {updated_at!r}")
    kind = m.get("kind")
    if kind not in KINDS:
        errors.append(f"{expect_id}: kind 非法（{sorted(KINDS)}），实际 {kind!r}")
    merge = m.get("merge", "OVERLAY")
    if merge not in MERGES:
        errors.append(f"{expect_id}: merge 非法（{sorted(MERGES)}），实际 {merge!r}")
    if kind == "GEOMETRY" and merge != "REPLACE":
        errors.append(f"{expect_id}: GEOMETRY 包必须声明 merge=REPLACE")

    source_id = m.get("source")
    if not isinstance(source_id, str) or not source_id.strip():
        errors.append(f"{expect_id}: 缺少 source 声明（必须在 data-sources/registry.yaml 中登记）")
    elif registry:
        reg = registry.get(source_id)
        if reg is None:
            errors.append(f"{expect_id}: source={source_id!r} 未在 data-sources/registry.yaml 中登记")
        elif not reg.get("redistribute"):
            errors.append(f"{expect_id}: source={source_id!r} 在 registry.yaml 标记为 redistribute:false，严禁入包")

    license_id = m.get("license")
    if license_id not in REDISTRIBUTABLE_LICENSES:
        errors.append(f"{expect_id}: license={license_id!r} 不在可再分发白名单 {sorted(REDISTRIBUTABLE_LICENSES)}")
    priority = m.get("priority", 20)
    if not isinstance(priority, int) or priority < 0:
        errors.append(f"{expect_id}: priority 必须是非负整数")
        priority = 20
    reviewed = m.get("reviewedBy")
    if merge == "OVERRIDE" and (not isinstance(reviewed, str) or not reviewed.strip()):
        errors.append(f"{expect_id}: merge=OVERRIDE 必须经人审（reviewedBy 非空）")
    requires = m.get("requiresBaseSchema")
    if not isinstance(requires, int) or requires < 1 or requires > base_schema:
        errors.append(
            f"{expect_id}: requiresBaseSchema={requires!r} 不合法（必须 ≥1 且 ≤ base 数据 "
            f"schemaVersion={base_schema}）"
        )

    scope = m.get("scope")
    if not isinstance(scope, dict):
        errors.append(f"{expect_id}: 缺 scope")
        scope = {}
    else:
        bad_scope = sorted(set(scope.keys()) - ALLOWED_SCOPE_KEYS)
        if bad_scope:
            errors.append(f"{expect_id}: scope 含未定义字段：{bad_scope}")
    dims = scope.get("dimensions") or []
    if not isinstance(dims, list) or any(d not in DIMENSIONS for d in dims):
        errors.append(f"{expect_id}: scope.dimensions 含非法维度：{dims!r}")
        dims = [d for d in dims if d in DIMENSIONS] if isinstance(dims, list) else []
    opt_dims = scope.get("optionalDimensions")
    if opt_dims is not None and (not isinstance(opt_dims, list) or any(not isinstance(x, str) for x in opt_dims)):
        errors.append(f"{expect_id}: scope.optionalDimensions 必须是字符串列表")

    frm, to = scope.get("from"), scope.get("to")
    if frm is not None and to is not None and (not isinstance(frm, int) or not isinstance(to, int)):
        errors.append(f"{expect_id}: scope.from/to 必须是整数或 null")
    elif isinstance(frm, int) and isinstance(to, int) and frm > to:
        errors.append(f"{expect_id}: scope.from({frm}) > scope.to({to})")
    if merge == "REPLACE" and not (isinstance(frm, int) and isinstance(to, int)):
        errors.append(f"{expect_id}: merge=REPLACE 必须声明完整 from/to 年份区间")

    files = m.get("files")
    if not isinstance(files, list) or not files:
        errors.append(f"{expect_id}: files 缺失或为空")
        files = []

    declared: set[str] = set()
    files_by_rel: dict[str, Path] = {}
    raw_sizes_by_rel: dict[str, int] = {}
    total_bytes = 0
    for i, f in enumerate(files):
        where = f"{expect_id}.files[{i}]"
        if not isinstance(f, dict):
            errors.append(f"{where}: 不是对象")
            continue
        bad_fk = sorted(set(f.keys()) - ALLOWED_FILE_KEYS)
        if bad_fk:
            errors.append(f"{where}: 含未定义字段：{bad_fk}")
        rel = f.get("path")
        if not isinstance(rel, str) or not _safe_file_name(rel):
            errors.append(f"{where}: path 非法（仅允许单段安全文件名）：{rel!r}")
            continue
        if rel in declared:
            errors.append(f"{where}: 重复声明 {rel}")
            continue
        declared.add(rel)

        fdim = f.get("dimension")
        if fdim not in DIMENSIONS:
            errors.append(f"{where}({rel}): 缺少或非法 dimension：{fdim!r}")
        uncomp = f.get("uncompressedBytes")
        if not isinstance(uncomp, int) or uncomp < 0 or uncomp > MAX_UNCOMPRESSED_BYTES:
            errors.append(
                f"{where}({rel}): uncompressedBytes={uncomp!r} 非法或超出上限 {MAX_UNCOMPRESSED_BYTES} 字节"
            )
        else:
            raw_sizes_by_rel[rel] = uncomp

        target = pack_dir / rel
        if not target.is_file():
            errors.append(f"{where}: 声明了但文件不存在：{rel}")
            continue
        blob = target.read_bytes()
        if len(blob) > MAX_FILE_BYTES:
            errors.append(f"{where}({rel}): 压缩体积 {len(blob)} 超出单文件上限 {MAX_FILE_BYTES}")
        total_bytes += len(blob)
        if total_bytes > MAX_PACK_BYTES:
            errors.append(f"{expect_id}: 包总压缩体积超出上限 {MAX_PACK_BYTES}")
        if _sha256(blob) != f.get("sha256"):
            errors.append(f"{where}({rel}): sha256 不匹配（内容改了忘更新 manifest？）")
        if len(blob) != f.get("bytes"):
            errors.append(f"{where}({rel}): bytes 不匹配，manifest={f.get('bytes')} 实际={len(blob)}")
        files_by_rel[rel] = target

    for d in dims:
        rel = DIMENSIONS[d]
        if rel not in declared:
            errors.append(f"{expect_id}: scope 声明了 {d}，但 manifest.files 里没有 {rel}")
    on_disk = sorted(p.name for p in pack_dir.glob("*.json.gz"))
    undeclared = [name for name in on_disk if name not in declared]
    if undeclared:
        errors.append(f"{expect_id}: 包目录里有未声明的数据文件：{undeclared}（重新生成 manifest 或删除）")

    dim_data: dict[str, list] = {}
    for d in dims:
        rel = DIMENSIONS[d]
        target = files_by_rel.get(rel)
        if target is None:
            continue
        if d == "TEXT":
            raw_bytes = target.read_bytes()
            actual_raw_len = len(raw_bytes)
            if actual_raw_len > MAX_UNCOMPRESSED_BYTES:
                errors.append(f"{expect_id}({rel}): 体积 {actual_raw_len} 超出 {MAX_UNCOMPRESSED_BYTES} 字节上限")
            if rel in raw_sizes_by_rel and raw_sizes_by_rel[rel] != actual_raw_len:
                errors.append(
                    f"{expect_id}({rel}): uncompressedBytes 不匹配，manifest={raw_sizes_by_rel[rel]} 实际={actual_raw_len}"
                )
            try:
                tdata = json.loads(raw_bytes.decode("utf-8"))
            except (UnicodeDecodeError, json.JSONDecodeError) as exc:
                errors.append(f"{expect_id}({rel}): 不是合法 UTF-8 JSON：{exc}")
                continue
            if not isinstance(tdata, dict) or tdata.get("schemaVersion") != 1:
                errors.append(f"{expect_id}({rel}): 必须是 schemaVersion=1 的 JSON 对象")
            elif not isinstance(tdata.get("locale"), str) or not tdata["locale"].strip():
                errors.append(f"{expect_id}({rel}): 缺少合法 locale")
            elif not isinstance(tdata.get("entries"), dict) or not tdata["entries"]:
                errors.append(f"{expect_id}({rel}): entries 必须为非空映射")
            continue
        try:
            data, actual_raw_len = _load_gz_json(target)
        except (OSError, gzip.BadGzipFile) as exc:
            errors.append(f"{expect_id}({rel}): gzip 解压失败：{exc}")
            continue
        except json.JSONDecodeError as exc:
            errors.append(f"{expect_id}({rel}): 解压后不是合法 JSON：{exc}")
            continue
        if actual_raw_len > MAX_UNCOMPRESSED_BYTES:
            errors.append(f"{expect_id}({rel}): 解压后体积 {actual_raw_len} 超出 {MAX_UNCOMPRESSED_BYTES} 字节上限")
        if rel in raw_sizes_by_rel and raw_sizes_by_rel[rel] != actual_raw_len:
            errors.append(
                f"{expect_id}({rel}): uncompressedBytes 不匹配，manifest={raw_sizes_by_rel[rel]} 实际={actual_raw_len}"
            )
        if not isinstance(data, list) or not data:
            errors.append(f"{expect_id}({rel}): 必须是非空对象数组")
            continue
        dim_data[d] = data

    for rec in dim_data.get("PERSONS", []):
        if isinstance(rec, dict) and isinstance(rec.get("key"), str) and rec["key"]:
            declared_persons.setdefault(rec["key"], priority)
    allowed_persons = persons | set(declared_persons)

    allowed_events: dict[str, int] = dict(base_events or {})
    for rec in dim_data.get("EVENTS", []):
        if isinstance(rec, dict) and isinstance(rec.get("id"), str) and isinstance(rec.get("year"), int):
            allowed_events[rec["id"]] = rec["year"]
    allowed_spans: dict[str, list[int]] = dict(base_spans or {})
    for rec in dim_data.get("PERSONS", []):
        if isinstance(rec, dict) and isinstance(rec.get("key"), str) and isinstance(rec.get("span"), list) and len(rec["span"]) >= 2:
            allowed_spans[rec["key"]] = rec["span"]

    leak_sigs = _load_leak_signatures(errors) if "GEOMETRY" in dim_data else set()
    for d, data in dim_data.items():
        if d == "GEOMETRY":
            errors.extend(_verify_geometry_slices(data, expect_id, frm, to, leak_sigs))
        else:
            errors.extend(
                _verify_records(
                    d, DIMENSIONS[d], data, expect_id, allowed_persons, dynasties, merge, persons,
                    allowed_events, allowed_spans,
                )
            )
    return errors, declared_persons, m


def _verify_records(
    dim: str,
    rel: str,
    data: list,
    where_id: str,
    allowed_persons: set[str],
    dynasties: set[str],
    merge: str,
    base_persons: set[str],
    allowed_events: dict[str, int] | None = None,
    allowed_spans: dict[str, list[int]] | None = None,
) -> list[str]:
    errors: list[str] = []
    fields = RECORD_FIELDS.get(dim, ())
    seen: set[str] = set()
    for i, rec in enumerate(data):
        where = f"{where_id}.{rel}[{i}]"
        if not isinstance(rec, dict):
            errors.append(f"{where}: 不是对象")
            continue
        rid = rec.get("key") if dim == "PERSONS" else rec.get("id")
        if not isinstance(rid, str) or not rid:
            errors.append(f"{where}: 缺 {'key（人物主键）' if dim == 'PERSONS' else 'id'}")
            continue
        if rid in seen:
            errors.append(f"{where}: 主键重复：{rid}")
        seen.add(rid)
        for key in fields:
            if rec.get(key) is None:
                errors.append(f"{where}({rid}): 缺字段 {key}")

        if dim == "PERSONS":
            errors.extend(_verify_person(rec, rid, where, merge, base_persons, dynasties))
            continue
        if dim == "EVENTS":
            for person in rec.get("persons") or []:
                if person not in allowed_persons:
                    errors.append(f"{where}({rid}): 悬空人物引用 {person}（base 与本包 PERSONS 都没有）")
            dynasty = rec.get("dynastyKey")
            if dynasty and dynasty not in dynasties:
                errors.append(f"{where}({rid}): 悬空朝代引用 {dynasty}")
        elif dim == "RELATIONS":
            for key in (rec.get("fromKey"), rec.get("toKey")):
                if key not in allowed_persons:
                    errors.append(f"{where}({rid}): 悬空人物引用 {key}（关系端点；base 与本包 PERSONS 都没有）")
            fy, ty = rec.get("fromYear"), rec.get("toYear")
            if fy is not None and ty is not None and (not isinstance(fy, int) or not isinstance(ty, int) or fy > ty):
                errors.append(f"{where}({rid}): 关系时态区间非法 fromYear={fy!r} > toYear={ty!r}")
            ek = rec.get("evidenceKind")
            if ek is not None and ek not in EVIDENCE_KINDS:
                errors.append(f"{where}({rid}): 非法 evidenceKind={ek!r}")
            anchor_ev = rec.get("anchorEventId")
            if anchor_ev:
                if allowed_events is not None and anchor_ev not in allowed_events:
                    errors.append(f"{where}({rid}): 悬空事件引用 {anchor_ev}（base 与本包 EVENTS 都没有）")
                elif allowed_events is not None and allowed_spans is not None:
                    ev_year = allowed_events[anchor_ev]
                    for key in (rec.get("fromKey"), rec.get("toKey")):
                        sp = allowed_spans.get(key)
                        if isinstance(sp, list) and len(sp) >= 2 and all(isinstance(x, int) for x in sp[:2]):
                            if ev_year < sp[0] - 20 or ev_year > sp[1] + 20:
                                errors.append(
                                    f"{where}({rid}): 关系事件 {anchor_ev}({ev_year}) 与 {key} 生卒 {sp[:2]} 时空冲突"
                                )
        elif dim == "RESOURCES":
            for person in rec.get("personKeys") or []:
                if person not in allowed_persons:
                    errors.append(f"{where}({rid}): 悬空人物引用 {person}")
            for dynasty in rec.get("dynastyKeys") or []:
                if dynasty not in dynasties:
                    errors.append(f"{where}({rid}): 悬空朝代引用 {dynasty}")
        elif dim == "THEMES":
            for person in rec.get("personKeys") or []:
                if person not in allowed_persons:
                    errors.append(f"{where}({rid}): 悬空人物引用 {person}（THEMES）")
            for ev_id in rec.get("eventIds") or []:
                if allowed_events is not None and ev_id not in allowed_events:
                    errors.append(f"{where}({rid}): 悬空事件引用 {ev_id}（THEMES）")
            dynasty = rec.get("dynastyKey")
            if dynasty and dynasty not in dynasties:
                errors.append(f"{where}({rid}): 悬空朝代引用 {dynasty}")
            yf, yt = rec.get("yearFrom"), rec.get("yearTo")
            if yf is not None and yt is not None and (not isinstance(yf, int) or not isinstance(yt, int) or yf > yt):
                errors.append(f"{where}({rid}): THEMES yearFrom={yf!r} > yearTo={yt!r}")
    return errors


def _verify_geometry_slices(
    data: list,
    where_id: str,
    scope_from: int | None,
    scope_to: int | None,
    leak_sigs: set[str],
) -> list[str]:
    errors: list[str] = []
    covered_years: set[int] = set()
    for i, sl in enumerate(data):
        where = f"{where_id}.geometry.json.gz[{i}]"
        if not isinstance(sl, dict):
            errors.append(f"{where}: 切片必须是对象")
            continue
        yf, yt = sl.get("yearFrom"), sl.get("yearTo")
        if not isinstance(yf, int) or not isinstance(yt, int) or yf > yt:
            errors.append(f"{where}: yearFrom/yearTo 非法（{yf!r}..{yt!r}）")
            continue
        covered_years.update(range(yf, yt + 1))
        features = sl.get("features")
        if not isinstance(features, list) or not features:
            errors.append(f"{where}: features 必须是非空数组")
            continue
        for j, ft in enumerate(features):
            fw = f"{where}.features[{j}]"
            if not isinstance(ft, dict):
                errors.append(f"{fw}: feature 必须是对象")
                continue
            props = ft.get("properties")
            if not isinstance(props, dict):
                errors.append(f"{fw}: 缺 properties")
                continue
            if props.get("layer") != "region":
                errors.append(f"{fw}: GEOMETRY 包 feature 的 properties.layer 必须为 'region'")
            if not isinstance(props.get("title"), str) or not props["title"].strip():
                errors.append(f"{fw}: properties.title 不能为空")
            if not isinstance(props.get("category"), str) or not props["category"].strip():
                errors.append(f"{fw}: properties.category 不能为空")
            anchor = props.get("anchor")
            if (
                not isinstance(anchor, list)
                or len(anchor) != 2
                or not all(isinstance(v, (int, float)) for v in anchor)
                or not (60.0 <= anchor[0] <= 150.0 and 0.0 <= anchor[1] <= 60.0)
            ):
                errors.append(f"{fw}: anchor 非法：{anchor!r}")
            geom = ft.get("geometry")
            if not isinstance(geom, dict) or geom.get("type") not in ("Polygon", "MultiPolygon"):
                errors.append(f"{fw}: geometry.type 必须是 Polygon 或 MultiPolygon")
                continue
            rings = geom.get("coordinates") or []
            if geom["type"] == "MultiPolygon":
                rings = [r for poly in rings if isinstance(poly, list) for r in poly]
            if not isinstance(rings, list) or not rings:
                errors.append(f"{fw}: geometry.coordinates 为空")
                continue
            for ring in rings:
                if not isinstance(ring, list) or len(ring) < 4 or ring[0] != ring[-1]:
                    errors.append(f"{fw}: 多边形环必须闭合且至少 4 个顶点")
                    break
                for pt in ring:
                    if (
                        not isinstance(pt, list)
                        or len(pt) < 2
                        or not (60.0 <= pt[0] <= 150.0 and 0.0 <= pt[1] <= 60.0)
                    ):
                        errors.append(f"{fw}: 顶点坐标越界 {pt!r}")
                        break
            if leak_sigs:
                sig = _geo_signature(geom)
                if sig and sig in leak_sigs:
                    errors.append(f"{fw}: 命中 CHGIS 泄漏签名黑名单（禁止再分发）")
    if isinstance(scope_from, int) and isinstance(scope_to, int):
        missing = sorted(y for y in range(scope_from, scope_to + 1) if y not in covered_years)
        if missing:
            errors.append(f"{where_id}: GEOMETRY 切片未完整覆盖 scope 年份区间（缺 {missing[0]} 等 {len(missing)} 年）")
    return errors


def _verify_person(
    rec: dict,
    key: str,
    where: str,
    merge: str,
    base_persons: set[str],
    dynasties: set[str],
) -> list[str]:
    errors: list[str] = []
    if key in base_persons:
        if merge != "OVERRIDE":
            errors.append(
                f"{where}({key}): 人物 key 与 base 重名；OVERLAY 会静默忽略本包画像，"
                "请改 own_ 自命名，或整包 merge=OVERRIDE 走人审覆盖"
            )
    elif not key.startswith(PERSON_KEY_PREFIX):
        errors.append(
            f"{where}({key}): 扩展包新增人物 key 必须以 {PERSON_KEY_PREFIX!r} 开头（避免撞车）"
        )
    zh = rec.get("zh")
    if not isinstance(zh, str) or not zh.strip():
        errors.append(f"{where}({key}): zh 必须为非空字符串")
    dynasty = rec.get("dynastyKey")
    if not isinstance(dynasty, str) or dynasty not in dynasties:
        errors.append(f"{where}({key}): 悬空朝代引用 {dynasty!r}（base 无此朝代）")
    span = rec.get("span")
    if span == []:
        pass
    elif not isinstance(span, list) or len(span) < 2 or not all(isinstance(x, int) for x in span[:2]):
        errors.append(f"{where}({key}): span 必须是 [] 或 [生年, 卒年] 两个整数")
    elif span[0] > span[1]:
        errors.append(f"{where}({key}): span 生年 {span[0]} 晚于卒年 {span[1]}")
    return errors


# ---------------------------------------------------------------- self-test

def _build_valid_pack(root: Path) -> Path:
    packs = root / "packs"
    pack = packs / "demo-pack"
    pack.mkdir(parents=True)
    base = root / "atlas" / "manifest.json"
    base.parent.mkdir(parents=True, exist_ok=True)
    base.write_text(json.dumps({"schemaVersion": 5}), encoding="utf-8")
    lore = {
        "PERSON_PROFILES": [
            {"key": "a", "dynastyKey": "xihan"},
            {"key": "b", "dynastyKey": "xihan"},
        ],
        "POLITY_PROFILES": [{"dynastyKey": "xihan"}],
        "PLACE_LANDMARK_EVENTS": [{"id": "base_e1", "year": -120}],
    }
    (root / "atlas" / "lore.json.gz").write_bytes(
        gzip.compress(json.dumps(lore, ensure_ascii=False).encode("utf-8"), mtime=0)
    )

    records = [
        ("events.json.gz", "EVENTS", [{"id": "e1", "dynastyKey": "xihan", "year": -100, "zh": "事件", "persons": ["a", "own_xihan_pe_c"]}]),
        ("relations.json.gz", "RELATIONS", [{"id": "r1", "fromKey": "a", "toKey": "b", "type": "KIN", "fromYear": -130, "toYear": -100, "anchorEventId": "base_e1"}]),
        ("resources.json.gz", "RESOURCES", [{"id": "s1", "kind": "IDIOM", "titleZh": "成语", "personKeys": ["b"], "dynastyKeys": ["xihan"]}]),
        ("world_sync.json.gz", "WORLD_SYNC", [{"id": "w1", "titleZh": "石碑", "fromYear": -196}]),
        ("persons.json.gz", "PERSONS", [{"key": "own_xihan_pe_c", "zh": "包内人物", "dynastyKey": "xihan", "span": [-130, -50]}]),
        ("themes.json.gz", "THEMES", [{"id": "t1", "titleZh": "专题", "personKeys": ["a", "own_xihan_pe_c"], "eventIds": ["e1"]}]),
    ]
    files = []
    for name, dim_name, rows in records:
        raw = json.dumps(rows, ensure_ascii=False).encode("utf-8")
        blob = gzip.compress(raw, mtime=0)
        (pack / name).write_bytes(blob)
        files.append({
            "path": name,
            "dimension": dim_name,
            "sha256": _sha256(blob),
            "bytes": len(blob),
            "uncompressedBytes": len(raw),
        })
    manifest = {
        "protocolVersion": PROTOCOL_VERSION,
        "id": "demo-pack",
        "version": 1,
        "title": "示范测试包",
        "summary": "自测用包",
        "kind": "CONTENT",
        "scope": {
            "dynasties": ["xihan"],
            "from": -202,
            "to": 8,
            "dimensions": ["EVENTS", "RELATIONS", "RESOURCES", "WORLD_SYNC", "PERSONS", "THEMES"],
            "optionalDimensions": ["THEMES"],
        },
        "source": "own",
        "license": "GPL-3.0",
        "priority": 20,
        "merge": "OVERLAY",
        "reviewedBy": "tester",
        "requiresBaseSchema": 5,
        "files": files,
    }
    (pack / "manifest.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=1), encoding="utf-8")
    (packs / "index.json").write_text(
        json.dumps({"schemaVersion": 1, "packs": [{"id": "demo-pack", "path": "demo-pack"}]},
                   ensure_ascii=False, indent=1),
        encoding="utf-8",
    )
    return packs


def self_test() -> int:
    failures = 0
    total_cases = 0

    def rewrite_dim(packs: Path, name: str, rows: list) -> None:
        pack = packs / "demo-pack"
        raw = json.dumps(rows, ensure_ascii=False).encode("utf-8")
        blob = gzip.compress(raw, mtime=0)
        (pack / name).write_bytes(blob)
        man = json.loads((pack / "manifest.json").read_text(encoding="utf-8"))
        for f in man["files"]:
            if f["path"] == name:
                f["sha256"] = _sha256(blob)
                f["bytes"] = len(blob)
                f["uncompressedBytes"] = len(raw)
        (pack / "manifest.json").write_text(json.dumps(man, ensure_ascii=False), encoding="utf-8")

    def case(name: str, mutate, expect: str) -> None:
        nonlocal failures, total_cases
        total_cases += 1
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            packs = _build_valid_pack(root)
            mutate(packs)
            errors = verify(packs, root / "atlas" / "manifest.json", root / "atlas" / "lore.json.gz")
            hit = any(expect in e for e in errors)
            if not hit:
                failures += 1
                print(f"❌ 自测失败：{name}（期望报「{expect}」，实际 {errors}）")

    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        packs = _build_valid_pack(root)
        errors = verify(packs, root / "atlas" / "manifest.json", root / "atlas" / "lore.json.gz")
        if errors:
            failures += 1
            print(f"❌ 自测失败：合法包被误报 {errors}")

    def mutate_sha(packs: Path) -> None:
        man = json.loads((packs / "demo-pack/manifest.json").read_text(encoding="utf-8"))
        man["files"][0]["sha256"] = "0" * 64
        (packs / "demo-pack/manifest.json").write_text(json.dumps(man), encoding="utf-8")
    case("sha256 篡改", mutate_sha, "sha256 不匹配")

    def mutate_bytes(packs: Path) -> None:
        man = json.loads((packs / "demo-pack/manifest.json").read_text(encoding="utf-8"))
        man["files"][0]["bytes"] = 1
        (packs / "demo-pack/manifest.json").write_text(json.dumps(man), encoding="utf-8")
    case("bytes 篡改", mutate_bytes, "bytes 不匹配")

    def mutate_license(packs: Path) -> None:
        man = json.loads((packs / "demo-pack/manifest.json").read_text(encoding="utf-8"))
        man["license"] = "CHGIS-NC"
        (packs / "demo-pack/manifest.json").write_text(json.dumps(man), encoding="utf-8")
    case("禁止再分发的许可", mutate_license, "不在可再分发白名单")

    def mutate_extra(packs: Path) -> None:
        (packs / "demo-pack/stale.json.gz").write_bytes(gzip.compress(b"[]"))
    case("未声明的数据文件", mutate_extra, "未声明的数据文件")

    def mutate_dim(packs: Path) -> None:
        man = json.loads((packs / "demo-pack/manifest.json").read_text(encoding="utf-8"))
        man["scope"]["dimensions"] = ["EVENTS", "MAGIC"]
        (packs / "demo-pack/manifest.json").write_text(json.dumps(man), encoding="utf-8")
    case("非法维度", mutate_dim, "含非法维度")

    def mutate_range(packs: Path) -> None:
        man = json.loads((packs / "demo-pack/manifest.json").read_text(encoding="utf-8"))
        man["scope"]["from"], man["scope"]["to"] = 10, -10
        (packs / "demo-pack/manifest.json").write_text(json.dumps(man), encoding="utf-8")
    case("年份区间倒置", mutate_range, "scope.from(10) > scope.to(-10)")

    def mutate_schema(packs: Path) -> None:
        man = json.loads((packs / "demo-pack/manifest.json").read_text(encoding="utf-8"))
        man["requiresBaseSchema"] = 6
        (packs / "demo-pack/manifest.json").write_text(json.dumps(man), encoding="utf-8")
    case("requiresBaseSchema 高于 base", mutate_schema, "≤ base 数据 schemaVersion")

    def mutate_person_dangling(packs: Path) -> None:
        rewrite_dim(packs, "events.json.gz", [
            {"id": "e1", "dynastyKey": "xihan", "year": -100, "zh": "事件",
             "persons": ["own_xihan_pe_ghost"]},
        ])
    case("引用未声明的人物", mutate_person_dangling, "悬空人物引用 own_xihan_pe_ghost")

    def mutate_person_collision(packs: Path) -> None:
        rewrite_dim(packs, "persons.json.gz", [
            {"key": "a", "zh": "与 base 重名", "dynastyKey": "xihan", "span": [-100, -50]},
        ])
    case("人物 key 与 base 重名", mutate_person_collision, "与 base 重名")

    def mutate_person_span(packs: Path) -> None:
        rewrite_dim(packs, "persons.json.gz", [
            {"key": "own_xihan_pe_c", "zh": "包内人物", "dynastyKey": "xihan", "span": [10, -10]},
        ])
    case("人物 span 倒置", mutate_person_span, "span 生年 10 晚于卒年 -10")

    def mutate_cross_pack_dup(packs: Path) -> None:
        src = packs / "demo-pack"
        dup = packs / "demo2"
        dup.mkdir()
        raw_bytes = gzip.decompress((src / "persons.json.gz").read_bytes())
        blob = (src / "persons.json.gz").read_bytes()
        (dup / "persons.json.gz").write_bytes(blob)
        man = {
            "protocolVersion": PROTOCOL_VERSION, "id": "demo2", "version": 1, "kind": "CONTENT",
            "scope": {"dynasties": ["xihan"], "from": -202, "to": 8, "dimensions": ["PERSONS"]},
            "source": "own", "license": "GPL-3.0", "priority": 21, "merge": "OVERLAY", "reviewedBy": "tester",
            "requiresBaseSchema": 5,
            "files": [{"path": "persons.json.gz", "dimension": "PERSONS", "sha256": _sha256(blob), "bytes": len(blob), "uncompressedBytes": len(raw_bytes)}],
        }
        (dup / "manifest.json").write_text(json.dumps(man, ensure_ascii=False), encoding="utf-8")
        idx = json.loads((packs / "index.json").read_text(encoding="utf-8"))
        idx["packs"].append({"id": "demo2", "path": "demo2"})
        (packs / "index.json").write_text(json.dumps(idx, ensure_ascii=False), encoding="utf-8")
    case("跨包重复声明同一人物", mutate_cross_pack_dup, "同时被")

    def mutate_record(packs: Path) -> None:
        rewrite_dim(packs, "events.json.gz", [{"id": "e1"}])
    case("记录缺关键字段", mutate_record, "缺字段 dynastyKey")

    def mutate_dangling_person(packs: Path) -> None:
        rewrite_dim(packs, "events.json.gz", [{"id": "e1", "dynastyKey": "xihan", "year": -100, "zh": "事件", "persons": ["ghost"]}])
    case("事件引用悬空人物", mutate_dangling_person, "悬空人物引用 ghost")

    def mutate_dangling_relation(packs: Path) -> None:
        rewrite_dim(packs, "relations.json.gz", [{"id": "r1", "fromKey": "a", "toKey": "ghost", "type": "KIN"}])
    case("关系端点悬空", mutate_dangling_relation, "悬空人物引用 ghost（关系端点")

    def mutate_index_id(packs: Path) -> None:
        idx = json.loads((packs / "index.json").read_text(encoding="utf-8"))
        idx["packs"][0]["id"] = "other-id"
        (packs / "index.json").write_text(json.dumps(idx), encoding="utf-8")
    case("index 与 manifest id 不一致", mutate_index_id, "与 index 不一致")

    def mutate_escape(packs: Path) -> None:
        idx = json.loads((packs / "index.json").read_text(encoding="utf-8"))
        idx["packs"][0]["path"] = "../../evil"
        (packs / "index.json").write_text(json.dumps(idx), encoding="utf-8")
    case("path 越界", mutate_escape, "path 非法")

    def _add_geometry_pack(packs: Path, layer_name: str = "region", year_to: int = 755) -> None:
        gp = packs / "geo-demo"
        gp.mkdir()
        slices = [{
            "yearFrom": 627,
            "yearTo": year_to,
            "features": [{
                "type": "Feature",
                "properties": {"name": "关内道", "title": "关内道", "category": "道", "layer": layer_name, "anchor": [108.9, 35.8]},
                "geometry": {"type": "Polygon", "coordinates": [[[106.0, 34.0], [110.0, 34.0], [110.0, 38.0], [106.0, 34.0]]]},
            }],
        }]
        raw = json.dumps(slices, ensure_ascii=False).encode("utf-8")
        blob = gzip.compress(raw, mtime=0)
        (gp / "geometry.json.gz").write_bytes(blob)
        man = {
            "protocolVersion": PROTOCOL_VERSION, "id": "geo-demo", "version": 1, "kind": "GEOMETRY",
            "scope": {"dynasties": ["xihan"], "from": 627, "to": 755, "dimensions": ["GEOMETRY"]},
            "source": "own", "license": "GPL-3.0", "priority": 30, "merge": "REPLACE", "reviewedBy": "tester",
            "requiresBaseSchema": 5,
            "files": [{"path": "geometry.json.gz", "dimension": "GEOMETRY", "sha256": _sha256(blob), "bytes": len(blob), "uncompressedBytes": len(raw)}],
        }
        (gp / "manifest.json").write_text(json.dumps(man, ensure_ascii=False), encoding="utf-8")
        idx = json.loads((packs / "index.json").read_text(encoding="utf-8"))
        idx["packs"].append({"id": "geo-demo", "path": "geo-demo"})
        (packs / "index.json").write_text(json.dumps(idx, ensure_ascii=False), encoding="utf-8")

    case("GEOMETRY 缺少 layer=region", lambda packs: _add_geometry_pack(packs, layer_name="polity"), "layer 必须为 'region'")
    case("GEOMETRY 年份缺口", lambda packs: _add_geometry_pack(packs, year_to=700), "未完整覆盖 scope 年份区间")

    def mutate_dangling_anchor_event(packs: Path) -> None:
        rewrite_dim(packs, "relations.json.gz", [
            {"id": "r1", "fromKey": "a", "toKey": "b", "type": "KIN", "anchorEventId": "missing_ev_999"},
        ])
    case("关系 anchorEventId 悬空", mutate_dangling_anchor_event, "悬空事件引用 missing_ev_999")

    # Pack Protocol v1 新增反向门禁：未知字段、禁 source、8MiB 超限、THEMES 悬空人物、缺依赖
    def mutate_unknown_key(packs: Path) -> None:
        man = json.loads((packs / "demo-pack/manifest.json").read_text(encoding="utf-8"))
        man["mystery"] = 1
        (packs / "demo-pack/manifest.json").write_text(json.dumps(man), encoding="utf-8")
    case("manifest 含未定义字段", mutate_unknown_key, "含未定义字段")

    def mutate_forbidden_source(packs: Path) -> None:
        man = json.loads((packs / "demo-pack/manifest.json").read_text(encoding="utf-8"))
        man["source"] = "cbdb"
        (packs / "demo-pack/manifest.json").write_text(json.dumps(man), encoding="utf-8")
    case("禁止再分发数据源 source=cbdb", mutate_forbidden_source, "redistribute:false")

    def mutate_uncompressed_limit(packs: Path) -> None:
        man = json.loads((packs / "demo-pack/manifest.json").read_text(encoding="utf-8"))
        man["files"][0]["uncompressedBytes"] = MAX_UNCOMPRESSED_BYTES + 1
        (packs / "demo-pack/manifest.json").write_text(json.dumps(man), encoding="utf-8")
    case("解压体积超 8 MiB 上限", mutate_uncompressed_limit, "超出上限")

    def mutate_dangling_theme_person(packs: Path) -> None:
        rewrite_dim(packs, "themes.json.gz", [
            {"id": "t1", "titleZh": "专题", "personKeys": ["a", "ghost_theme_person"]},
        ])
    case("THEMES 引用悬空人物", mutate_dangling_theme_person, "悬空人物引用 ghost_theme_person")

    def mutate_missing_dep(packs: Path) -> None:
        man = json.loads((packs / "demo-pack/manifest.json").read_text(encoding="utf-8"))
        man["dependencies"] = [{"id": "nonexistent-pack", "minVersion": 1}]
        (packs / "demo-pack/manifest.json").write_text(json.dumps(man), encoding="utf-8")
    case("缺少前置依赖包", mutate_missing_dep, "缺少前置依赖包 nonexistent-pack")

    def mutate_bad_updated_at(packs: Path) -> None:
        man = json.loads((packs / "demo-pack/manifest.json").read_text(encoding="utf-8"))
        man["updatedAt"] = "2026/12/06"
        (packs / "demo-pack/manifest.json").write_text(json.dumps(man), encoding="utf-8")
    case("updatedAt 日期格式非法", mutate_bad_updated_at, "updatedAt 格式非法")

    def mutate_bad_text_pack(packs: Path) -> None:
        tp = packs / "en-bad"
        tp.mkdir()
        raw = json.dumps({"schemaVersion": 1, "locale": "en", "entries": {}}, ensure_ascii=False).encode("utf-8")
        (tp / "translations.json").write_bytes(raw)
        man = {
            "protocolVersion": PROTOCOL_VERSION, "id": "en-bad", "version": 1, "kind": "TRANSLATION",
            "scope": {"dimensions": ["TEXT"]}, "source": "own", "license": "GPL-3.0",
            "requiresBaseSchema": 5,
            "files": [{"path": "translations.json", "dimension": "TEXT", "sha256": _sha256(raw), "bytes": len(raw), "uncompressedBytes": len(raw)}],
        }
        (tp / "manifest.json").write_text(json.dumps(man, ensure_ascii=False), encoding="utf-8")
        idx = json.loads((packs / "index.json").read_text(encoding="utf-8"))
        idx["packs"].append({"id": "en-bad", "path": "en-bad"})
        (packs / "index.json").write_text(json.dumps(idx, ensure_ascii=False), encoding="utf-8")
    case("TRANSLATION 包 entries 为空", mutate_bad_text_pack, "entries 必须为非空映射")

    if failures:
        print(f"❌ 反向自测失败 {failures}/{total_cases} 例")
        return 1
    print(f"✓ 反向自测 {total_cases}/{total_cases} 通过（Pack Protocol v1 全维度 + 安全/体积/依赖/许可门禁必被拦）")
    return 0


def main() -> int:
    if "--self-test" in sys.argv:
        return self_test()
    errors = verify()
    if errors:
        print("❌ 内容包校验失败：")
        for e in errors:
            print(f"   - {e}")
        return 1
    index = json.loads(INDEX.read_text(encoding="utf-8"))
    print(f"✓ 内容包校验通过（{len(index['packs'])} 个包）")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
