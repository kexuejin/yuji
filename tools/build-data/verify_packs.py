#!/usr/bin/env python3
"""内容扩展包门禁：packs/index.json + 每包 manifest + 逐文件 sha256/bytes + 数据合法性。

为什么要有这道门禁：v0.3 起内容包（`packs/xihan-wudi`）由 `tools/build-data/
build_xihan_pack.py` 生成，manifest 被 App 端的 `PackManifest` 以
`ignoreUnknownKeys = false` 严格解析——手改一条事件却忘了更新 sha256，运行期
会整包拒绝，且现场只看到「包没生效」。这里在构建前把这类错拦掉，规则尽量与
`app.yuji.atlas.core.pack.PackResolver.validate` 对齐（Kotlin 那份是运行期权威，
这里是构建期镜像；两边规则若漂移，先改 Kotlin 再回来同步注释）。

校验项：
1. index.json：schemaVersion=1、packs 非空、id 唯一、path 是包内相对目录且不含
   `..`/绝对路径；
2. manifest：id 与 index 一致、version≥1、kind/merge/dimensions 在枚举内、
   license 在可再分发白名单、REPLACE 必须有完整年份区间、OVERRIDE 必须人审、
   requiresBaseSchema 不得高于 base manifest 的 schemaVersion（旧包 ≤ 放行，
   与运行期 PackResolver 同规则）；
3. 文件：声明文件必须位于包目录内、路径唯一、sha256 与 bytes 逐项吻合、gzip 可
   解压、JSON 必须是对象数组、每条记录带主键、维度声明的文件必须存在、包目录里
   不允许出现未声明的 `*.json.gz`（防止「改了内容没进 manifest」）；
4. 内容结构：按维度检查关键字段（events 要 dynastyKey/year，relations 要
   fromKey/toKey/type，resources 要 kind/titleZh，world_sync 要 titleZh/fromYear，
   persons 要 key/zh/dynastyKey/span）；
5. PERSONS 维度（v0.4.0）：包可以声明式新增人物画像（declare-before-use）——
   本包 events/relations/resources 引用的 key 允许取 base ∪ 本包 persons.json.gz，
   新增人物 key 必须 `own_` 前缀、朝代必须在 base 已收录、span 必须 [生,卒] 且
   生≤卒；与 base 重名必须 merge=OVERRIDE（人审），否则 App 会静默忽略；
   同一个人物 key 不允许被两个包同时声明（跨包引用会随卸包变成死链）。

用法：
    python3 tools/build-data/verify_packs.py             # 校验仓库内全部包
    python3 tools/build-data/verify_packs.py --self-test  # 反向自测：篡改必须报错
"""

from __future__ import annotations

import gzip
import hashlib
import json
import shutil
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ATLAS = ROOT / "composeApp/src/commonMain/composeResources/files/atlas"
PACKS = ATLAS / "packs"
INDEX = PACKS / "index.json"
BASE_MANIFEST = ATLAS / "manifest.json"
BASE_LORE = ATLAS / "lore.json.gz"

INDEX_SCHEMA = 1
KINDS = {"CONTENT", "GEOMETRY", "TRANSLATION", "ERRATA"}
MERGES = {"OVERLAY", "OVERRIDE", "REPLACE"}
DIMENSIONS = {
    "EVENTS": "events.json.gz",
    "CITIES": "cities.json.gz",
    "PERSONS": "persons.json.gz",
    "POLITIES": "polities.json.gz",
    "GEOMETRY": "geometry.json.gz",
    "TEXT": "text.json.gz",
    "RELATIONS": "relations.json.gz",
    "RESOURCES": "resources.json.gz",
    "WORLD_SYNC": "world_sync.json.gz",
    "ARCS": "arcs.json.gz",
}

# 只有明确允许再分发的许可才准进包；新增条目必须先在 NOTICE 里写清归属。
REDISTRIBUTABLE_LICENSES = {"GPL-3.0", "CC0-1.0", "CC-BY-4.0", "MIT", "Apache-2.0"}

# 维度 → 每条记录的关键字段（缺一个就是 App 端解析失败或空卡）。
RECORD_FIELDS = {
    "EVENTS": ("dynastyKey", "year", "zh"),
    "RELATIONS": ("fromKey", "toKey", "type"),
    "RESOURCES": ("kind", "titleZh"),
    "WORLD_SYNC": ("titleZh", "fromYear"),
    # v0.4.0 PERSONS：一条记录就是 PersonProfile，主键是 key（不是 id）。
    "PERSONS": ("key", "zh", "dynastyKey", "span"),
    "ARCS": ("dynastyKey", "stage", "fromYear", "toYear", "titleZh"),
}

# 扩展包自有实体命名空间；与 base/上游 key 撞车会表现为「包没生效」或错误画像。
PERSON_KEY_PREFIX = "own_"


def _safe_rel(path: str) -> bool:
    if not path or path.startswith("/") or "\\" in path:
        return False
    parts = Path(path).parts
    return all(p not in ("..", "") for p in parts)


def _sha256(blob: bytes) -> str:
    return hashlib.sha256(blob).hexdigest()


def _load_gz_json(path: Path) -> object:
    with gzip.open(path, "rt", encoding="utf-8") as f:
        return json.load(f)


def verify(
    packs_root: Path = PACKS,
    base_manifest: Path = BASE_MANIFEST,
    base_lore: Path = BASE_LORE,
) -> list[str]:
    """返回错误列表；空表示通过。只报错，不修。"""
    errors: list[str] = []
    index_path = packs_root / "index.json"
    if not index_path.is_file():
        return [f"缺 {index_path.relative_to(ROOT) if index_path.is_relative_to(ROOT) else index_path}"]

    base_schema = 3
    if base_manifest.is_file():
        base = json.loads(base_manifest.read_text(encoding="utf-8"))
        if isinstance(base.get("schemaVersion"), int):
            base_schema = base["schemaVersion"]

    # 悬空引用红线（WP-26）：包里引用的 person/dynasty 必须在 base 里真实存在，
    # 否则装包后点人物/朝代是死链。base lore 缺失时直接失败——不能因为「读不到」就跳过校验。
    persons, dynasties = _load_base_refs(base_lore)
    if not persons:
        return [f"缺 base 人物索引 {base_lore.relative_to(ROOT) if base_lore.is_relative_to(ROOT) else base_lore}，无法校验悬空引用"]

    try:
        index = json.loads(index_path.read_text(encoding="utf-8"))
    except json.JSONDecodeError as exc:
        return [f"index.json 不是合法 JSON：{exc}"]

    if not isinstance(index, dict):
        return ["index.json 顶层必须是对象"]
    if index.get("schemaVersion") != INDEX_SCHEMA:
        errors.append(f"packs/index.json schemaVersion 期望 {INDEX_SCHEMA}，实际 {index.get('schemaVersion')!r}")
    packs = index.get("packs")
    if not isinstance(packs, list) or not packs:
        errors.append("packs/index.json 的 packs 缺失或为空")
        return errors

    seen_ids: set[str] = set()
    declared_by_pack: dict[str, dict[str, int]] = {}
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
        pack_errors, declared_persons = _verify_pack(pack_dir, pid, base_schema, persons, dynasties)
        errors.extend(pack_errors)
        declared_by_pack[pid] = declared_persons

    # 同一个人物 key 被两个包声明：App 端按 priority 静默覆盖，用户看到的人物卡来源
    # 不确定，且卸掉其中一个包时另一个包的引用会变死链——必须只让一个包声明。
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


def _load_base_refs(base_lore: Path) -> tuple[set[str], set[str]]:
    """从 base lore 收集人物 key 与朝代 key（人物画像 + 政体画像两处）。"""
    if not base_lore.is_file():
        return set(), set()
    try:
        lore = _load_gz_json(base_lore)
    except (OSError, gzip.BadGzipFile, json.JSONDecodeError):
        return set(), set()
    if not isinstance(lore, dict):
        return set(), set()
    persons = {p.get("key") for p in lore.get("PERSON_PROFILES") or [] if isinstance(p, dict) and p.get("key")}
    dynasties = {
        p.get("dynastyKey")
        for group in ("PERSON_PROFILES", "POLITY_PROFILES")
        for p in lore.get(group) or []
        if isinstance(p, dict) and p.get("dynastyKey")
    }
    return persons, dynasties


def _verify_pack(
    pack_dir: Path,
    expect_id: str,
    base_schema: int,
    persons: set[str],
    dynasties: set[str],
) -> tuple[list[str], dict[str, int]]:
    """校验单个包；返回 (错误列表, 本包声明的人物 key→priority)。

    分两阶段：先验 manifest/files，再把数据载入内存，得出「base ∪ 本包声明」的
    人物全集，最后逐条记录查引用（declare-before-use，v0.4.0 PERSONS 维度）。
    """
    errors: list[str] = []
    declared_persons: dict[str, int] = {}
    manifest_path = pack_dir / "manifest.json"
    if not manifest_path.is_file():
        return [f"{expect_id}: 缺 manifest.json"], declared_persons
    try:
        m = json.loads(manifest_path.read_text(encoding="utf-8"))
    except json.JSONDecodeError as exc:
        return [f"{expect_id}: manifest.json 不是合法 JSON：{exc}"], declared_persons
    if not isinstance(m, dict):
        return [f"{expect_id}: manifest.json 顶层必须是对象"], declared_persons

    if m.get("id") != expect_id:
        errors.append(f"{expect_id}: manifest.id={m.get('id')!r} 与 index 不一致")
    version = m.get("version")
    if not isinstance(version, int) or version < 1:
        errors.append(f"{expect_id}: version 必须是 ≥1 的整数，实际 {version!r}")
    kind = m.get("kind")
    if kind not in KINDS:
        errors.append(f"{expect_id}: kind 非法（{sorted(KINDS)}），实际 {kind!r}")
    merge = m.get("merge", "OVERLAY")
    if merge not in MERGES:
        errors.append(f"{expect_id}: merge 非法（{sorted(MERGES)}），实际 {merge!r}")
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
            f"schemaVersion={base_schema}；旧包放行、新包由 App 明确拒绝）"
        )

    scope = m.get("scope")
    if not isinstance(scope, dict):
        errors.append(f"{expect_id}: 缺 scope")
        scope = {}
    dims = scope.get("dimensions") or []
    if not isinstance(dims, list) or any(d not in DIMENSIONS for d in dims):
        errors.append(f"{expect_id}: scope.dimensions 含非法维度：{dims!r}")
        dims = [d for d in dims if d in DIMENSIONS] if isinstance(dims, list) else []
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
    for i, f in enumerate(files):
        where = f"{expect_id}.files[{i}]"
        if not isinstance(f, dict):
            errors.append(f"{where}: 不是对象")
            continue
        rel = f.get("path")
        if not isinstance(rel, str) or not _safe_rel(rel):
            errors.append(f"{where}: path 非法：{rel!r}")
            continue
        if rel in declared:
            errors.append(f"{where}: 重复声明 {rel}")
            continue
        declared.add(rel)
        target = pack_dir / rel
        if not target.is_file():
            errors.append(f"{where}: 声明了但文件不存在：{rel}")
            continue
        blob = target.read_bytes()
        if _sha256(blob) != f.get("sha256"):
            errors.append(f"{where}({rel}): sha256 不匹配（内容改了忘更新 manifest？）")
        if len(blob) != f.get("bytes"):
            errors.append(f"{where}({rel}): bytes 不匹配，manifest={f.get('bytes')} 实际={len(blob)}")
        files_by_rel[rel] = target

    # 维度声明与文件存在性对齐；包目录里不允许有未声明的数据文件。
    for d in dims:
        rel = DIMENSIONS[d]
        if rel not in declared:
            errors.append(f"{expect_id}: scope 声明了 {d}，但 manifest.files 里没有 {rel}")
    on_disk = sorted(p.name for p in pack_dir.glob("*.json.gz"))
    undeclared = [name for name in on_disk if name not in declared]
    if undeclared:
        errors.append(f"{expect_id}: 包目录里有未声明的数据文件：{undeclared}（重新生成 manifest 或删除）")

    # 第二阶段：载入数据。先收集本包 PERSONS 声明，再校验所有维度引用。
    dim_data: dict[str, list] = {}
    for d in dims:
        target = files_by_rel.get(DIMENSIONS[d])
        if target is None:
            continue  # 上面已报错
        try:
            data = _load_gz_json(target)
        except (OSError, gzip.BadGzipFile) as exc:
            errors.append(f"{expect_id}({DIMENSIONS[d]}): gzip 解压失败：{exc}")
            continue
        except json.JSONDecodeError as exc:
            errors.append(f"{expect_id}({DIMENSIONS[d]}): 解压后不是合法 JSON：{exc}")
            continue
        if not isinstance(data, list) or not data:
            errors.append(f"{expect_id}({DIMENSIONS[d]}): 必须是非空对象数组")
            continue
        dim_data[d] = data

    for rec in dim_data.get("PERSONS", []):
        if isinstance(rec, dict) and isinstance(rec.get("key"), str) and rec["key"]:
            declared_persons.setdefault(rec["key"], priority)
    allowed_persons = persons | set(declared_persons)

    for d, data in dim_data.items():
        errors.extend(
            _verify_records(d, DIMENSIONS[d], data, expect_id, allowed_persons, dynasties, merge, persons)
        )
    return errors, declared_persons


def _verify_records(
    dim: str,
    rel: str,
    data: list,
    where_id: str,
    allowed_persons: set[str],
    dynasties: set[str],
    merge: str,
    base_persons: set[str],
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
        # 悬空引用：只查真正会被 UI 拿去跳转的 key
        if dim == "EVENTS":
            for person in rec.get("persons") or []:
                if person not in allowed_persons:
                    errors.append(
                        f"{where}({rid}): 悬空人物引用 {person}（base 与本包 PERSONS 都没有）"
                    )
            dynasty = rec.get("dynastyKey")
            if dynasty and dynasty not in dynasties:
                errors.append(f"{where}({rid}): 悬空朝代引用 {dynasty}")
        elif dim == "RELATIONS":
            for key in (rec.get("fromKey"), rec.get("toKey")):
                if key not in allowed_persons:
                    errors.append(
                        f"{where}({rid}): 悬空人物引用 {key}（关系端点；base 与本包 PERSONS 都没有）"
                    )
        elif dim == "RESOURCES":
            for person in rec.get("personKeys") or []:
                if person not in allowed_persons:
                    errors.append(f"{where}({rid}): 悬空人物引用 {person}")
            for dynasty in rec.get("dynastyKeys") or []:
                if dynasty not in dynasties:
                    errors.append(f"{where}({rid}): 悬空朝代引用 {dynasty}")
    return errors


def _verify_person(
    rec: dict,
    key: str,
    where: str,
    merge: str,
    base_persons: set[str],
    dynasties: set[str],
) -> list[str]:
    """PERSONS 记录 = 一条 PersonProfile。扩展包新增人物必须进 own_ 命名空间。"""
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
    # 空 span = 生卒不详（只做关系/势力图，不参与事件年份校验），与 PersonProfile 默认值一致。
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
    base.write_text(json.dumps({"schemaVersion": 4}), encoding="utf-8")
    lore = {
        "PERSON_PROFILES": [
            {"key": "a", "dynastyKey": "xihan"},
            {"key": "b", "dynastyKey": "xihan"},
        ],
        "POLITY_PROFILES": [{"dynastyKey": "xihan"}],
    }
    (root / "atlas" / "lore.json.gz").write_bytes(
        gzip.compress(json.dumps(lore, ensure_ascii=False).encode("utf-8"), compresslevel=9)
    )

    records = {
        "events.json.gz": [{"id": "e1", "dynastyKey": "xihan", "year": -100, "zh": "事件", "persons": ["a", "own_xihan_pe_c"]}],
        "relations.json.gz": [{"id": "r1", "fromKey": "a", "toKey": "b", "type": "KIN"}],
        "resources.json.gz": [{"id": "s1", "kind": "IDIOM", "titleZh": "成语", "personKeys": ["b"], "dynastyKeys": ["xihan"]}],
        "world_sync.json.gz": [{"id": "w1", "titleZh": "石碑", "fromYear": -196}],
        # v0.4.0 正例：包内声明 own_ 人物，再由同包 events 引用（declare-before-use）。
        "persons.json.gz": [{"key": "own_xihan_pe_c", "zh": "包内人物", "dynastyKey": "xihan", "span": [-100, -50]}],
    }
    files = []
    for name, rows in records.items():
        blob = gzip.compress(json.dumps(rows, ensure_ascii=False).encode("utf-8"), compresslevel=9)
        (pack / name).write_bytes(blob)
        files.append({"path": name, "sha256": _sha256(blob), "bytes": len(blob)})
    manifest = {
        "id": "demo-pack",
        "version": 1,
        "kind": "CONTENT",
        "scope": {"dynasties": ["xihan"], "from": -202, "to": 8,
                  "dimensions": ["EVENTS", "RELATIONS", "RESOURCES", "WORLD_SYNC", "PERSONS"]},
        "license": "GPL-3.0",
        "priority": 20,
        "merge": "OVERLAY",
        "reviewedBy": "tester",
        "requiresBaseSchema": 4,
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

    def rewrite_dim(packs: Path, name: str, rows: list) -> None:
        """改写包内某个维度文件并同步 manifest 里的 sha256/bytes（模拟「内容改了」）。"""
        pack = packs / "demo-pack"
        blob = gzip.compress(json.dumps(rows, ensure_ascii=False).encode("utf-8"), compresslevel=9)
        (pack / name).write_bytes(blob)
        man = json.loads((pack / "manifest.json").read_text(encoding="utf-8"))
        for f in man["files"]:
            if f["path"] == name:
                f["sha256"] = _sha256(blob)
                f["bytes"] = len(blob)
        (pack / "manifest.json").write_text(json.dumps(man, ensure_ascii=False), encoding="utf-8")

    def case(name: str, mutate, expect: str) -> None:
        nonlocal failures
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
        man["requiresBaseSchema"] = 5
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
        blob = (src / "persons.json.gz").read_bytes()
        (dup / "persons.json.gz").write_bytes(blob)
        man = {
            "id": "demo2", "version": 1, "kind": "CONTENT",
            "scope": {"dynasties": ["xihan"], "from": -202, "to": 8, "dimensions": ["PERSONS"]},
            "license": "GPL-3.0", "priority": 21, "merge": "OVERLAY", "reviewedBy": "tester",
            "requiresBaseSchema": 4,
            "files": [{"path": "persons.json.gz", "sha256": _sha256(blob), "bytes": len(blob)}],
        }
        (dup / "manifest.json").write_text(json.dumps(man, ensure_ascii=False), encoding="utf-8")
        idx = json.loads((packs / "index.json").read_text(encoding="utf-8"))
        idx["packs"].append({"id": "demo2", "path": "demo2"})
        (packs / "index.json").write_text(json.dumps(idx, ensure_ascii=False), encoding="utf-8")
    case("跨包重复声明同一人物", mutate_cross_pack_dup, "同时被")

    def mutate_record(packs: Path) -> None:
        blob = gzip.compress(json.dumps([{"id": "e1"}]).encode("utf-8"))
        (packs / "demo-pack/events.json.gz").write_bytes(blob)
        man = json.loads((packs / "demo-pack/manifest.json").read_text(encoding="utf-8"))
        for f in man["files"]:
            if f["path"] == "events.json.gz":
                f["sha256"] = _sha256(blob)
                f["bytes"] = len(blob)
        (packs / "demo-pack/manifest.json").write_text(json.dumps(man), encoding="utf-8")
    case("记录缺关键字段", mutate_record, "缺字段 dynastyKey")

    def mutate_dangling_person(packs: Path) -> None:
        # WP-26 红线：事件引用 base 不存在的人物 → 装包后点人物是死链
        blob = gzip.compress(json.dumps(
            [{"id": "e1", "dynastyKey": "xihan", "year": -100, "zh": "事件", "persons": ["ghost"]}],
            ensure_ascii=False,
        ).encode("utf-8"))
        (packs / "demo-pack/events.json.gz").write_bytes(blob)
        man = json.loads((packs / "demo-pack/manifest.json").read_text(encoding="utf-8"))
        for f in man["files"]:
            if f["path"] == "events.json.gz":
                f["sha256"] = _sha256(blob)
                f["bytes"] = len(blob)
        (packs / "demo-pack/manifest.json").write_text(json.dumps(man), encoding="utf-8")
    case("事件引用悬空人物", mutate_dangling_person, "悬空人物引用 ghost")

    def mutate_dangling_relation(packs: Path) -> None:
        blob = gzip.compress(json.dumps(
            [{"id": "r1", "fromKey": "a", "toKey": "ghost", "type": "KIN"}],
            ensure_ascii=False,
        ).encode("utf-8"))
        (packs / "demo-pack/relations.json.gz").write_bytes(blob)
        man = json.loads((packs / "demo-pack/manifest.json").read_text(encoding="utf-8"))
        for f in man["files"]:
            if f["path"] == "relations.json.gz":
                f["sha256"] = _sha256(blob)
                f["bytes"] = len(blob)
        (packs / "demo-pack/manifest.json").write_text(json.dumps(man), encoding="utf-8")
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

    if failures:
        print(f"❌ 反向自测失败 {failures} 例")
        return 1
    print(
        "✓ 反向自测 16/16 通过（篡改 sha256/bytes/许可/多余文件/维度/年份/字段/id/path/"
        "schema/PERSONS 悬空/重名/span/跨包重复 必被拦）"
    )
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
