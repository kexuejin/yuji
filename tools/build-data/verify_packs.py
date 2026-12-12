#!/usr/bin/env python3
"""内容扩展包门禁（Pack Protocol v1 / Base Schema v5）：
packs/index.json + 每包 manifest + 逐文件 sha256/bytes/uncompressedBytes + 许可登记表 + 数据引用合法性。

遵循单一契约原则：
- 构建期严格拒绝 manifest.json 未知字段（防拼写错误）；
- 校验 protocolVersion=1、requiresBaseSchema ≤ base、source 在 data-sources/registry.yaml 中登记且允许再分发；
- 校验安全单段文件名、解压体积 ≤ 8 MiB、单压缩文件 ≤ 32 MiB、整包 ≤ 64 MiB；
- 校验跨包 dependencies 完整性，以及 EVENTS / RELATIONS / RESOURCES / WORLD_SYNC / PERSONS / ARCS / THEMES / JOURNEYS / GEOMETRY 引用与时空合法性。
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
    "JOURNEYS": "journeys.json.gz",
    "SOURCES": "sources.json.gz",
    "IDIOMS": "idioms.json.gz",
}

ALLOWED_MANIFEST_KEYS = {
    "protocolVersion", "id", "version", "versionName", "title", "summary",
    "description", "author", "updatedAt", "homepage", "kind", "scope",
    "source", "license", "priority", "merge", "reviewedBy", "requiresBaseSchema",
    "dependencies", "guideHints", "files",
}
ALLOWED_SCOPE_KEYS = {"dynasties", "from", "to", "dimensions", "optionalDimensions"}
ALLOWED_FILE_KEYS = {"path", "dimension", "sha256", "bytes", "uncompressedBytes"}

# TEXT 维度当前只支持这些 locale：运行期 TranslationPack 只接受 en，
# 构建期放行其它语言会造成「CI 绿、设备上必被拒」。
SUPPORTED_LOCALES = {"en"}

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
    "CITIES": ("modern",),
    "POLITIES": ("zh",),
    "JOURNEYS": ("titleZh",),
    "SOURCES": ("eventId", "sources"),
    "IDIOMS": ("idiomZh", "pinyin", "kind", "meaningZh", "meaningEn", "storyZh", "storyEn", "dynastyKey", "year", "sourceBook"),
}

# 维度主键必须与 docs/PACK_PROTOCOL.md 一致；缺省为 id。
# 之前对所有非 PERSONS 维度一律用 id，导致合法的 CITIES(modern)/POLITIES(key) 记录被判「缺 id」。
RECORD_ID_FIELDS = {"PERSONS": "key", "CITIES": "modern", "POLITIES": "key", "JOURNEYS": "key", "SOURCES": "eventId"}


class VerifyInputError(RuntimeError):
    """输入缺失或损坏。必须上抛为错误，不能退化成空集合被当成「通过」。"""

PERSON_KEY_PREFIX = "own_"

# 成语/典故维度（IDIOMS）的内容红线。
# 为什么这几条是硬门禁而不是风格建议：
#  - 四字格必须真是四个字、拼音音节数与字数对齐，否则「成语」条目本身就是假数据；
#  - 英文侧禁汉字（英文界面出现半句中文等于没译，和 TEXT/ARCS 同一口径）；
#  - 出处必须在正史/先秦典籍白名单内，网络段子手编的「典故」会把整包可信度拖下水。
IDIOM_KINDS = {"CHENGYU", "PROVERB", "ALLUSION"}
IDIOM_SOURCE_BOOKS = {
    "史记", "汉书", "后汉书", "三国志", "晋书", "宋书", "南齐书", "梁书", "陈书",
    "魏书", "北齐书", "周书", "隋书", "南史", "北史", "旧唐书", "新唐书",
    "旧五代史", "新五代史", "宋史", "辽史", "金史", "元史", "明史", "清史稿",
    "资治通鉴", "续资治通鉴", "左传", "春秋", "国语", "战国策", "竹书纪年",
    "逸周书", "山海经", "世说新语", "说苑", "新序", "韩非子", "吕氏春秋",
    "晏子春秋", "荀子", "孟子", "庄子", "墨子", "管子", "商君书", "吴越春秋",
    "越绝书", "华阳国志", "水经注", "洛阳伽蓝记", "东京梦华录", "梦溪笔谈",
    "容斋随笔", "本草纲目", "徐霞客游记", "马可·波罗行纪", "汉藏史集",
    "蒙古秘史", "敦煌文书",
    # 文集 / 笔记 / 近代著作：晚近朝代的正史不载民间典故与诗文出处，
    # 但「出处可核验」不能靠放一个 wikisource 占位符——那等于宣称有出处却什么都没说。
    "欧阳文忠公集", "苏轼文集", "诚意伯文集", "红楼梦", "圆圆曲", "己亥杂诗",
    "郑板桥集", "日知录", "扬州十日记", "天演论", "劝学篇", "本事诗", "海国图志",
    "清世祖实录", "台温处树旗谣",
}
IDIOM_HAN = re.compile(r"[\u3400-\u4dbf\u4e00-\u9fff\uf900-\ufaff]")
IDIOM_PINYIN_TOKEN = re.compile(r"[a-züê]+[1-5]?")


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
    idioms_registry_path: Path | None = None,
) -> list[str]:
    errors: list[str] = []
    if not base_manifest.is_file():
        return [f"缺 base manifest：{base_manifest}"]
    base_schema = json.loads(base_manifest.read_text(encoding="utf-8")).get("schemaVersion")
    if not isinstance(base_schema, int):
        return [f"base manifest schemaVersion 非法：{base_schema!r}"]

    try:
        persons, dynasties, base_events, base_spans = _load_base_refs(base_lore)
    except VerifyInputError as exc:
        return [str(exc)]
    registry = _load_registry_sources(registry_path)
    if not registry:
        # 拿不到登记表 = 失败（exit 2 语义），不是「跳过许可检查」。
        return [f"缺数据源登记表或登记表为空：{registry_path}"]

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

    errors.extend(
        _verify_idioms_global(
            packs_root,
            parsed_packs,
            idioms_registry_path or (ROOT / "data" / "registry" / "idioms.json"),
        )
    )

    # 禁止在 composeResources/files/atlas/packs/ 内残留 packs-catalog.json（客户端不读内置目录，易导致 SHA-256 漂移）
    stale_embedded_catalog = packs_root / "packs-catalog.json"
    if stale_embedded_catalog.is_file():
        errors.append(
            f"检测到冗余的内置目录文件 {stale_embedded_catalog.name}；请删除它并统一维护仓库根目录 packs-catalog.json"
        )

    # 若仓库根目录存在 packs-catalog.json，校验每个包的 manifestSha256 与磁盘 manifest.json 逐字节一致
    root_catalog = ROOT / "packs-catalog.json"
    if packs_root == PACKS and root_catalog.is_file():
        errors.extend(_verify_catalog(root_catalog, parsed_packs))
    return errors


def _verify_catalog(catalog_path: Path, parsed_packs: list[tuple[str, Path]]) -> list[str]:
    errors: list[str] = []
    try:
        cat = json.loads(catalog_path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        return [f"{catalog_path.name}: 读取或解析失败：{exc}"]
    entries = cat.get("packs")
    if not isinstance(entries, list):
        return [f"{catalog_path.name}: packs 必须是数组"]
    by_id = {e.get("id"): e for e in entries if isinstance(e, dict) and isinstance(e.get("id"), str)}
    pack_dirs = dict(parsed_packs)
    for pid, pack_dir in parsed_packs:
        entry = by_id.get(pid)
        if entry is None:
            errors.append(f"{catalog_path.name}: 缺少包 {pid}")
            continue
        man_path = pack_dir / "manifest.json"
        if man_path.is_file():
            actual_sha = _sha256(man_path.read_bytes())
            if entry.get("manifestSha256") != actual_sha:
                errors.append(f"{catalog_path.name}({pid}): manifestSha256 与当前 manifest.json 不一致（请重跑 build_packs.py --emit-catalog）")
    extra = sorted(set(by_id) - set(pack_dirs))
    if extra:
        errors.append(f"{catalog_path.name}: 包含未在 index.json 中登记的多余包 {extra}")
    return errors


def _load_base_refs(base_lore: Path) -> tuple[set[str], set[str], dict[str, int], dict[str, list[int]]]:
    if not base_lore.is_file():
        raise VerifyInputError(f"缺 base lore：{base_lore}")
    try:
        lore, _ = _load_gz_json(base_lore)
    except (OSError, gzip.BadGzipFile, json.JSONDecodeError) as exc:
        raise VerifyInputError(f"base lore 不可读：{base_lore}（{exc}）") from exc
    if not isinstance(lore, dict):
        raise VerifyInputError(f"base lore 结构非法（不是 JSON 对象）：{base_lore}")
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
    if kind == "ERRATA" and merge != "OVERRIDE":
        errors.append(f"{expect_id}: ERRATA 包必须声明 merge=OVERRIDE（纠错层要覆盖同 id 记录，OVERLAY 只会补缺）")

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
    if kind == "CONTENT":
        # 内容包会直接出现在读者面前：元数据缺一项都不许上线（此前 OVERLAY 包无审校人也能过）。
        for meta_field in ("title", "summary", "description", "author", "updatedAt", "reviewedBy"):
            val = m.get(meta_field)
            if not isinstance(val, str) or not val.strip():
                errors.append(f"{expect_id}: CONTENT 包必须声明非空 {meta_field}")
    hints = m.get("guideHints")
    if hints is not None and (
        not isinstance(hints, list) or any(not isinstance(h, str) or not h.strip() for h in hints)
    ):
        errors.append(f"{expect_id}: guideHints 必须是非空字符串组成的数组，实际 {hints!r}")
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
            elif tdata["locale"] not in SUPPORTED_LOCALES:
                errors.append(
                    f"{expect_id}({rel}): locale={tdata['locale']!r} 运行期不支持（当前仅 {sorted(SUPPORTED_LOCALES)}）"
                )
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


def _verify_journey(rec: dict, rid: str, where: str) -> list[str]:
    """行旅路线的最低语义：有站、站年可排、坐标可画。坏数据宁可构建期红。"""
    errors: list[str] = []
    stops = rec.get("stops")
    if not isinstance(stops, list) or not stops:
        errors.append(f"{where}({rid}): stops 必须是非空数组")
        return errors
    years: list[int] = []
    for j, stop in enumerate(stops):
        if not isinstance(stop, dict):
            errors.append(f"{where}({rid}).stops[{j}]: 不是对象")
            continue
        year = stop.get("year")
        if not isinstance(year, int):
            errors.append(f"{where}({rid}).stops[{j}]: year 必须是整数")
        else:
            years.append(year)
        coord = stop.get("coord")
        if coord is not None and (
            not isinstance(coord, list)
            or len(coord) != 2
            or not all(isinstance(v, (int, float)) for v in coord)
        ):
            errors.append(f"{where}({rid}).stops[{j}]: coord 必须是 [经度, 纬度] 两个数字")
    if years != sorted(years):
        errors.append(f"{where}({rid}): stops 必须按 year 升序（播放器按顺序走）")
    # 英文侧（可选，但一旦给了就不许混中文——半句英文配半句中文比整句中文更难读）。
    for field in ("shortEn", "titleEn", "spanEn"):
        value = rec.get(field)
        if value is None:
            continue
        if not isinstance(value, str) or not value.strip():
            errors.append(f"{where}({rid}): {field} 必须是非空字符串")
        elif _CJK.search(value):
            errors.append(f"{where}({rid}): {field} 含汉字（英文侧只能用英文）")
    for j, stop in enumerate(stops):
        if not isinstance(stop, dict):
            continue
        for field in ("ancientEn", "titleEn", "descEn"):
            value = stop.get(field)
            if value is None:
                continue
            if not isinstance(value, str):
                errors.append(f"{where}({rid}).stops[{j}]: {field} 必须是字符串")
            elif value.strip() and _CJK.search(value):
                errors.append(f"{where}({rid}).stops[{j}]: {field} 含汉字（英文侧只能用英文）")
    return errors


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
    id_field = RECORD_ID_FIELDS.get(dim, "id")
    seen: set[str] = set()
    seen_person_zh: dict[str, str] = {}
    for i, rec in enumerate(data):
        where = f"{where_id}.{rel}[{i}]"
        if not isinstance(rec, dict):
            errors.append(f"{where}: 不是对象")
            continue
        rid = rec.get(id_field)
        if not isinstance(rid, str) or not rid:
            errors.append(f"{where}: 缺 {id_field}" + ("（人物主键）" if dim == "PERSONS" else ""))
            continue
        if rid in seen:
            errors.append(f"{where}: 主键重复：{rid}")
        seen.add(rid)
        for key in fields:
            if rec.get(key) is None:
                errors.append(f"{where}({rid}): 缺字段 {key}")

        if dim == "PERSONS":
            zh_name = str(rec.get("zh") or "").strip()
            if zh_name:
                prev_key = seen_person_zh.get(zh_name)
                if prev_key is not None and prev_key != rid:
                    errors.append(f"{where}({rid}): 同包内人物中文名重名 {zh_name!r}（已由 {prev_key} 声明，请合并为单一人物）")
                else:
                    seen_person_zh[zh_name] = rid
            errors.extend(_verify_person(rec, rid, where, merge, base_persons, dynasties))
            continue
        if dim == "JOURNEYS":
            errors.extend(_verify_journey(rec, rid, where))
        elif dim == "SOURCES":
            errors.extend(_verify_sources(rec, rid, where, allowed_events))
        elif dim == "IDIOMS":
            errors.extend(_verify_idiom(rec, rid, where, allowed_persons, allowed_events, dynasties))
        if dim == "EVENTS":
            story = rec.get("storyZh")
            if story is not None:
                if not isinstance(story, str) or not story.strip():
                    errors.append(f"{where}({rid}): storyZh 必须是非空字符串")
                elif not 80 <= len(story) <= 220:
                    errors.append(f"{where}({rid}): storyZh 长度 {len(story)} 超出 80–220 字（故事版要短）")
            story_en = rec.get("storyEn")
            if story_en is not None:
                errors.extend(
                    f"{where}({rid}): {msg}" for msg in _english_problems(story_en, "storyEn", 60, 170)
                )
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
        elif dim == "ARCS":
            # ARCS 的英文标题在起草时就有，政策/因果两栏此前只有中文：现在必须是英文，
            # 否则英文界面会「英文标题 + 中文正文」。缺失也报（不是可选字段）。
            for zh_key, en_key, lo, hi in (
                ("policyZh", "policyEn", 15, 70),
                ("causeZh", "causeEn", 15, 70),
            ):
                if not str(rec.get(zh_key) or "").strip():
                    errors.append(f"{where}({rid}): 缺 {zh_key}")
                errors.extend(
                    f"{where}({rid}): {msg}" for msg in _english_problems(rec.get(en_key), en_key, lo, hi)
                )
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


_CJK = re.compile(r"[\u3400-\u4dbf\u4e00-\u9fff\uf900-\ufaff]")


def _english_problems(text: object, field: str, lo: int, hi: int) -> list[str]:
    """英文译文字段校验：禁汉字 + 词数区间。

    译文混中文等于没译（英文界面会出现半句中文），这是内容门禁而不是风格检查；
    词数区间防止「只译了半句」或「把中文整段塞进英文栏」。
    """
    if not isinstance(text, str) or not text.strip():
        return [f"{field} 必须是非空字符串"]
    if _CJK.search(text):
        return [f"{field} 含中日韩汉字：{text[:24]}…"]
    words = len(text.split())
    if not lo <= words <= hi:
        return [f"{field} 词数 {words} 不在 {lo}–{hi}"]
    return []


def _han_count(text: str) -> int:
    return len(IDIOM_HAN.findall(text))


def _verify_idiom(
    rec: dict,
    rid: str,
    where: str,
    allowed_persons: set[str],
    allowed_events: dict[str, int] | None,
    dynasties: set[str],
) -> list[str]:
    """IDIOMS：一条成语/典故必须「四要素齐」——写法对、释义能读、故事可讲、出处可查、实体可跳。

    只校验结构不校验文采；但结构松了，界面会出现「四字格七个字」「英文栏中文」「出处写抖音」这类
    把资料包可信度一次性败光的条目，所以这里按硬门禁处理。
    """
    errors: list[str] = []
    if not rid.startswith(PERSON_KEY_PREFIX):
        errors.append(f"{where}({rid}): 主键必须以 {PERSON_KEY_PREFIX} 开头（包内自有 id，避免与 base 撞键）")

    idiom = rec.get("idiomZh")
    kind = rec.get("kind")
    if not isinstance(idiom, str) or not idiom.strip():
        return errors + [f"{where}({rid}): idiomZh 必须是非空字符串"]
    idiom = idiom.strip()
    if kind not in IDIOM_KINDS:
        errors.append(f"{where}({rid}): kind 非法（{sorted(IDIOM_KINDS)}），实际 {kind!r}")
    han = _han_count(idiom)
    if not IDIOM_HAN.search(idiom):
        errors.append(f"{where}({rid}): idiomZh 必须含汉字：{idiom!r}")
    elif IDIOM_HAN.sub("", idiom).strip("，。·、 "):
        errors.append(f"{where}({rid}): idiomZh 只应含汉字（故事/释义请放 meaningZh/storyZh）：{idiom!r}")
    if kind == "CHENGYU":
        if han != 4:
            errors.append(f"{where}({rid}): CHENGYU 必须是四字格，实际 {han} 字：{idiom!r}")
        if IDIOM_HAN.sub("", idiom):
            errors.append(f"{where}({rid}): CHENGYU 不应含标点：{idiom!r}")
    elif kind == "ALLUSION" and not 3 <= han <= 20:
        # 三字典故是真实存在的（鸿门宴、逐客令、空城计），四字是「成语」的门槛而不是「典故」的
        errors.append(f"{where}({rid}): ALLUSION 长度 {han} 字，期望 3–20")
    elif kind == "PROVERB" and not 4 <= han <= 20:
        errors.append(f"{where}({rid}): PROVERB 长度 {han} 字，期望 4–20")

    pinyin = rec.get("pinyin")
    if not isinstance(pinyin, str) or not pinyin.strip():
        errors.append(f"{where}({rid}): 缺 pinyin（成语按音节索引、英文界面靠它读）")
    else:
        tokens = pinyin.split()
        if not tokens or any(not IDIOM_PINYIN_TOKEN.fullmatch(t) for t in tokens):
            errors.append(f"{where}({rid}): pinyin 含非法音节（小写字母+声调数字）：{pinyin!r}")
        elif len(tokens) != han:
            errors.append(f"{where}({rid}): pinyin 音节数 {len(tokens)} 与汉字数 {han} 不一致：{pinyin!r}")

    meaning_zh = rec.get("meaningZh")
    if not isinstance(meaning_zh, str) or not 6 <= len(meaning_zh.strip()) <= 80:
        errors.append(f"{where}({rid}): meaningZh 长度须在 6–80 字")
    errors.extend(f"{where}({rid}): {msg}" for msg in _english_problems(rec.get("meaningEn"), "meaningEn", 4, 60))
    story_zh = rec.get("storyZh")
    if not isinstance(story_zh, str) or not 60 <= len(story_zh.strip()) <= 320:
        errors.append(f"{where}({rid}): storyZh 长度须在 60–320 字（要有可读的故事，不是词典释义）")
    errors.extend(f"{where}({rid}): {msg}" for msg in _english_problems(rec.get("storyEn"), "storyEn", 40, 220))

    year = rec.get("year")
    if not isinstance(year, int):
        errors.append(f"{where}({rid}): year 必须是整数（事迹年份，界面上要能跳年）")
    elif not -3000 <= year <= 2100:
        errors.append(f"{where}({rid}): year={year} 越界")
    dynasty = rec.get("dynastyKey")
    if dynasty not in dynasties:
        errors.append(f"{where}({rid}): 悬空朝代引用 {dynasty!r}")

    for key in rec.get("personKeys") or []:
        if not isinstance(key, str) or key not in allowed_persons:
            errors.append(f"{where}({rid}): 悬空人物引用 {key!r}")
    event_id = rec.get("eventId")
    if event_id:
        if not isinstance(event_id, str):
            errors.append(f"{where}({rid}): eventId 必须是字符串或 null")
        elif allowed_events is not None and event_id not in allowed_events:
            errors.append(f"{where}({rid}): 悬空事件引用 {event_id}")
        elif allowed_events is not None and isinstance(year, int):
            # 必须同年。曾经的 ±2 年窗口会把「请君入瓮(690)」挂到 688 年武则天毁乾元殿、
            # 「笑里藏刀(656)」挂到 655 年立后——差一年，语义已经是另一件事。
            # 出处事件是成语卡底部「同一年的大事」那一行，差一年就是错行。
            ev_year = allowed_events[event_id]
            if ev_year != year:
                errors.append(
                    f"{where}({rid}): 年份与所挂事件冲突（成语 {year} vs 事件 {event_id}={ev_year}）"
                )

    places = rec.get("placeModerns")
    if not isinstance(places, list):
        errors.append(f"{where}({rid}): placeModerns 必须是数组（可为空）")
    else:
        for m in places:
            if not isinstance(m, str) or not m.strip():
                errors.append(f"{where}({rid}): placeModerns 含空值")

    book = rec.get("sourceBook")
    if not isinstance(book, str) or not book.strip():
        errors.append(f"{where}({rid}): sourceBook 必须是非空字符串")
    elif book.strip() not in IDIOM_SOURCE_BOOKS:
        errors.append(
            f"{where}({rid}): sourceBook={book!r} 不在正史/典籍白名单；请给出可核验出处（网络来源不算）"
        )
    if not isinstance(rec.get("sourceLoc"), str) or not rec.get("sourceLoc").strip():
        errors.append(f"{where}({rid}): 缺 sourceLoc（卷次/篇目；只有书名等于没给出处）")
    for tag in rec.get("tags") or []:
        if not isinstance(tag, str) or not tag.strip() or len(tag) > 8:
            errors.append(f"{where}({rid}): tags 含非法项 {tag!r}")
    return errors


def _verify_idioms_global(packs_root: Path, parsed_packs: list[tuple[str, Path]], registry_path: Path | None = None) -> list[str]:
    """跨包成语唯一性 + 与登记表一致。

    同一条成语只能进一个包：两个朝代包都收「破釜沉舟」，用户装两个包就会在列表里看到两条
    （卡片上的实体互链还各指自己那份事件），且卸包后另一份的引用会变死链。所以权威源是
    data/registry/idioms.json：谁登记归谁，包内多收、少收都算错。
    """
    errors: list[str] = []
    owner: dict[str, str] = {}
    packed: dict[str, set[str]] = {}
    for pid, pack_dir in parsed_packs:
        f = pack_dir / "idioms.json.gz"
        if not f.is_file():
            continue
        try:
            data = json.loads(gzip.decompress(f.read_bytes()).decode("utf-8"))
        except (OSError, UnicodeDecodeError, json.JSONDecodeError) as exc:
            errors.append(f"{pid}: idioms.json.gz 无法解析：{exc}")
            continue
        if not isinstance(data, list):
            errors.append(f"{pid}: idioms.json.gz 顶层必须是数组")
            continue
        names: set[str] = set()
        for i, rec in enumerate(data):
            if not isinstance(rec, dict):
                continue
            name = rec.get("idiomZh")
            if not isinstance(name, str) or not name.strip():
                continue
            name = name.strip()
            names.add(name)
            prev = owner.get(name)
            if prev is not None and prev != pid:
                errors.append(f"成语 {name!r} 同时被 {prev} 与 {pid} 收录；只能归属一个包（见 data/registry/idioms.json）")
            owner.setdefault(name, pid)
        packed[pid] = names

    if registry_path is None or not registry_path.is_file():
        return errors
    try:
        reg = json.loads(registry_path.read_text(encoding="utf-8"))
    except json.JSONDecodeError as exc:
        errors.append(f"成语登记表 {registry_path} 不是合法 JSON：{exc}")
        return errors
    declared = reg.get("idioms")
    if not isinstance(declared, dict):
        errors.append(f"成语登记表 {registry_path} 缺 idioms 映射（成语→包 id）")
        return errors
    reg_owner: dict[str, str] = {}
    for name, pack_id in declared.items():
        if not isinstance(name, str) or not name.strip():
            errors.append(f"成语登记表含非法成语名：{name!r}")
            continue
        if not isinstance(pack_id, str) or not pack_id.strip():
            errors.append(f"成语登记表 {name!r} 的归属包非法：{pack_id!r}")
            continue
        reg_owner[name.strip()] = pack_id
    for name, pid in reg_owner.items():
        if pid not in packed:
            errors.append(f"成语登记表把 {name!r} 登记给 {pid}，但该包没有 idioms 维度（或未装载）")
        elif name not in packed[pid]:
            errors.append(f"成语登记表把 {name!r} 登记给 {pid}，但包内没有这条成语")
    for pid, names in packed.items():
        for name in sorted(names):
            if name not in reg_owner:
                errors.append(f"{pid}: 成语 {name!r} 未在 data/registry/idioms.json 登记（新增成语要先登记归属）")
            elif reg_owner[name] != pid:
                errors.append(f"{pid}: 成语 {name!r} 登记归属 {reg_owner[name]}，不能收进 {pid}")
    return errors


def _verify_sources(rec: dict, rid: str, where: str, allowed_events: dict[str, int] | None) -> list[str]:
    """SOURCES：每条史源必须可读（book 非空），且 eventId 必须能指到真实事件。"""
    errors: list[str] = []
    if allowed_events is not None and rid not in allowed_events:
        errors.append(f"{where}({rid}): 悬空事件引用 {rid}（base 与本包 EVENTS 都没有）")
    srcs = rec.get("sources")
    if not isinstance(srcs, list) or not srcs:
        errors.append(f"{where}({rid}): sources 必须是非空数组")
        return errors
    for j, s in enumerate(srcs):
        if not isinstance(s, dict):
            errors.append(f"{where}({rid}).sources[{j}]: 不是对象")
            continue
        if not isinstance(s.get("book"), str) or not s["book"].strip():
            errors.append(f"{where}({rid}).sources[{j}]: book 必须是非空字符串")
        if not isinstance(s.get("loc", ""), str):
            errors.append(f"{where}({rid}).sources[{j}]: loc 必须是字符串")
        if s.get("url") is not None and not isinstance(s.get("url"), str):
            errors.append(f"{where}({rid}).sources[{j}]: url 必须是字符串或 null")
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
    desc = rec.get("descZh")
    if desc not in (None, ""):
        if not isinstance(desc, str):
            errors.append(f"{where}({key}): descZh 必须是字符串")
        elif len(desc) > 600:
            # 下限 150 字是起草质量要求（generate_pack_draft 管），已发布的老包允许更短。
            errors.append(f"{where}({key}): descZh 长度 {len(desc)} 超出上限 600 字")
    return errors


# ---------------------------------------------------------------- self-test

IDIOM_STORY_ZH = (
    "战国时楚国有个贵族，祭祀完祖宗以后，把一壶祭酒赏给帮忙办事的门客。"
    "门客们人多酒少，于是约定在地上画蛇，谁先画好谁就喝这壶酒。"
    "一个人最先画完，却多此一举给蛇添上脚，结果被别人抢先画完夺走了酒。"
)
IDIOM_STORY_EN = (
    "During the Warring States period a nobleman in Chu gave a pot of sacrificial wine to his retainers. "
    "There was not enough for everyone, so they agreed to draw a snake on the ground: whoever finished first "
    "would drink. One man finished first, but he decided to add feet to his snake. Another man finished and "
    "snatched the wine, saying that a snake has no feet at all."
)


def _valid_idiom() -> dict:
    return {
        "id": "own_xihan_idm_huashetianzu",
        "idiomZh": "画蛇添足",
        "pinyin": "hua4 she2 tian1 zu3",
        "kind": "CHENGYU",
        "meaningZh": "比喻做了多余的事，反而把事情弄坏。",
        "meaningEn": "To spoil something by adding what is unnecessary.",
        "storyZh": IDIOM_STORY_ZH,
        "storyEn": IDIOM_STORY_EN,
        "year": -100,
        "dynastyKey": "xihan",
        "personKeys": ["a"],
        "eventId": "e1",
        "placeModerns": ["荆州"],
        "sourceBook": "战国策",
        "sourceLoc": "齐策二",
        "tags": ["起源", "战争"],
    }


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
        ("idioms.json.gz", "IDIOMS", [_valid_idiom()]),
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
        "description": "自测用内容包",
        "author": "tester",
        "updatedAt": "2026-12-07",
        "kind": "CONTENT",
        "scope": {
            "dynasties": ["xihan"],
            "from": -202,
            "to": 8,
            "dimensions": ["EVENTS", "RELATIONS", "RESOURCES", "WORLD_SYNC", "PERSONS", "THEMES", "IDIOMS"],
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
    (root / "idioms-registry.json").write_text(
        json.dumps({"schemaVersion": 1, "idioms": {"画蛇添足": "demo-pack"}}, ensure_ascii=False),
        encoding="utf-8",
    )
    (packs / "index.json").write_text(
        json.dumps({"schemaVersion": 1, "packs": [{"id": "demo-pack", "path": "demo-pack"}]},
                   ensure_ascii=False, indent=1),
        encoding="utf-8",
    )
    return packs


def self_test() -> int:
    failures = 0
    total_cases = 0

    def _read_dim(pack: Path, name: str) -> list:
        return json.loads(gzip.open(pack / name, "rb").read().decode("utf-8"))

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

    def case(name: str, mutate, expect: str, registry_rel: str | None = None) -> None:
        nonlocal failures, total_cases
        total_cases += 1
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            packs = _build_valid_pack(root)
            mutate(packs)
            registry = (root / registry_rel) if registry_rel else REGISTRY_FILE
            errors = verify(
                packs,
                root / "atlas" / "manifest.json",
                root / "atlas" / "lore.json.gz",
                registry,
                idioms_registry_path=root / "idioms-registry.json",
            )
            hit = any(expect in e for e in errors)
            if not hit:
                failures += 1
                print(f"❌ 自测失败：{name}（期望报「{expect}」，实际 {errors}）")

    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        packs = _build_valid_pack(root)
        errors = verify(
            packs,
            root / "atlas" / "manifest.json",
            root / "atlas" / "lore.json.gz",
            idioms_registry_path=root / "idioms-registry.json",
        )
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

    def mutate_sources_dangling(packs: Path) -> None:
        pack = packs / "demo-pack"
        raw = json.dumps(
            [{"eventId": "missing_ev_999", "sources": [{"book": "资治通鉴", "loc": "卷1"}]}],
            ensure_ascii=False,
        ).encode("utf-8")
        blob = gzip.compress(raw, mtime=0)
        (pack / "sources.json.gz").write_bytes(blob)
        man = json.loads((pack / "manifest.json").read_text(encoding="utf-8"))
        man["scope"]["dimensions"].append("SOURCES")
        man["files"].append({
            "path": "sources.json.gz", "dimension": "SOURCES", "sha256": _sha256(blob),
            "bytes": len(blob), "uncompressedBytes": len(raw),
        })
        (pack / "manifest.json").write_text(json.dumps(man, ensure_ascii=False), encoding="utf-8")
    case("SOURCES 事件悬空", mutate_sources_dangling, "悬空事件引用 missing_ev_999")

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


    def _add_arcs_pack(packs: Path, *, policy_en: str, cause_en: str) -> None:
        """给示范包加 ARCS 维度，用来钉死「脉络必须有英文」这条内容门禁。"""
        pack = packs / "demo-pack"
        rows = [{
            "id": "own_xihan_arc_rise", "dynastyKey": "xihan", "stage": "RISE",
            "fromYear": -202, "toYear": -180,
            "titleZh": "休养生息", "titleEn": "Recovery and Consolidation",
            "policyZh": "郡国并行、轻徭薄赋", "causeZh": "战后人口凋敝，只能以无为积蓄元气。",
            "policyEn": policy_en, "causeEn": cause_en,
        }]
        raw = json.dumps(rows, ensure_ascii=False).encode("utf-8")
        blob = gzip.compress(raw, mtime=0)
        (pack / "arcs.json.gz").write_bytes(blob)
        man = json.loads((pack / "manifest.json").read_text(encoding="utf-8"))
        scope = man.setdefault("scope", {})
        if "ARCS" not in (scope.get("dimensions") or []):
            scope["dimensions"] = list(scope.get("dimensions") or []) + ["ARCS"]
        man["files"].append({
            "path": "arcs.json.gz", "dimension": "ARCS",
            "sha256": _sha256(blob), "bytes": len(blob), "uncompressedBytes": len(raw),
        })
        (pack / "manifest.json").write_text(json.dumps(man, ensure_ascii=False), encoding="utf-8")

    case(
        "ARCS 政策栏缺英文",
        lambda packs: _add_arcs_pack(packs, policy_en="", cause_en="y" * 0 or "After the civil war the population collapsed."),
        "policyEn 必须是非空字符串",
    )
    case(
        "ARCS 政策栏英文混中文",
        lambda packs: _add_arcs_pack(
            packs,
            policy_en="郡国并行 keep the commanderies and the kingdoms",
            cause_en="After the civil war the population collapsed.",
        ),
        "policyEn 含中日韩汉字",
    )

    def mutate_story_en(packs: Path) -> None:
        events = _read_dim(packs / "demo-pack", "events.json.gz")
        events[0]["storyEn"] = "这一年他下令开河。"
        rewrite_dim(packs, "events.json.gz", events)

    case("EVENTS 故事英文混中文", mutate_story_en, "storyEn 含中日韩汉字")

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

    def mutate_missing_reviewed(packs: Path) -> None:
        man = json.loads((packs / "demo-pack/manifest.json").read_text(encoding="utf-8"))
        man.pop("reviewedBy", None)
        (packs / "demo-pack/manifest.json").write_text(json.dumps(man), encoding="utf-8")
    case("CONTENT 包缺审校人", mutate_missing_reviewed, "CONTENT 包必须声明非空 reviewedBy")

    def mutate_bad_hints(packs: Path) -> None:
        man = json.loads((packs / "demo-pack/manifest.json").read_text(encoding="utf-8"))
        man["guideHints"] = "不是数组"
        (packs / "demo-pack/manifest.json").write_text(json.dumps(man), encoding="utf-8")
    case("guideHints 类型非法", mutate_bad_hints, "guideHints 必须是非空字符串组成的数组")

    def mutate_errata_overlay(packs: Path) -> None:
        man = json.loads((packs / "demo-pack/manifest.json").read_text(encoding="utf-8"))
        man["kind"] = "ERRATA"
        man["merge"] = "OVERLAY"
        (packs / "demo-pack/manifest.json").write_text(json.dumps(man), encoding="utf-8")
    case("ERRATA 包必须 OVERRIDE", mutate_errata_overlay, "ERRATA 包必须声明 merge=OVERRIDE")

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

    def mutate_ja_text_pack(packs: Path) -> None:
        tp = packs / "ja-pack"
        tp.mkdir()
        raw = json.dumps({"schemaVersion": 1, "locale": "ja", "entries": {"a": "b"}}, ensure_ascii=False).encode("utf-8")
        (tp / "translations.json").write_bytes(raw)
        man = {
            "protocolVersion": PROTOCOL_VERSION, "id": "ja-pack", "version": 1, "kind": "TRANSLATION",
            "scope": {"dimensions": ["TEXT"]}, "source": "own", "license": "GPL-3.0",
            "requiresBaseSchema": 5,
            "files": [{"path": "translations.json", "dimension": "TEXT", "sha256": _sha256(raw), "bytes": len(raw), "uncompressedBytes": len(raw)}],
        }
        (tp / "manifest.json").write_text(json.dumps(man, ensure_ascii=False), encoding="utf-8")
        idx = json.loads((packs / "index.json").read_text(encoding="utf-8"))
        idx["packs"].append({"id": "ja-pack", "path": "ja-pack"})
        (packs / "index.json").write_text(json.dumps(idx, ensure_ascii=False), encoding="utf-8")
    case("TRANSLATION 包 locale 运行期不支持", mutate_ja_text_pack, "运行期不支持")

    # 假绿修复的反向自测：缺输入必须报错，不能当成「通过」。
    def mutate_no_lore(packs: Path) -> None:
        (packs.parent / "atlas" / "lore.json.gz").unlink()
    case("base lore 缺失必须报错（不得假绿）", mutate_no_lore, "缺 base lore")

    def noop(_packs: Path) -> None:
        pass
    case("registry 缺失必须报错（不得跳过许可检查）", noop, "缺数据源登记表", registry_rel="no-such-registry.yaml")

    # JOURNEYS：空站/乱序/坏坐标必须在构建期被拦住。
    total_cases += 1
    errs = _verify_records("JOURNEYS", "journeys.json.gz",
                           [{"key": "j1", "titleZh": "行旅", "stops": []}],
                           "t.journeys", set(), set(), "OVERLAY", set())
    if not any("stops 必须是非空数组" in e for e in errs):
        failures += 1
        print(f"❌ 自测失败：JOURNEYS 空站未被拦 {errs}")

    total_cases += 1
    errs = _verify_records("JOURNEYS", "journeys.json.gz",
                           [{"key": "j1", "titleZh": "行旅", "stops": [{"year": 2}, {"year": 1}]}],
                           "t.journeys", set(), set(), "OVERLAY", set())
    if not any("按 year 升序" in e for e in errs):
        failures += 1
        print(f"❌ 自测失败：JOURNEYS 乱序站点未被拦 {errs}")

    # 维度主键：CITIES=modern、POLITIES=key（与 PACK_PROTOCOL 一致）。
    total_cases += 1
    errs = _verify_records("CITIES", "cities.json.gz", [{"modern": "长安", "zh": "长安"}],
                           "t.cities", set(), set(), "OVERLAY", set())
    if any("缺 id" in e for e in errs):
        failures += 1
        print(f"❌ 自测失败：CITIES 合法记录（modern 主键）被误判 {errs}")

    total_cases += 1
    errs = _verify_records("POLITIES", "polities.json.gz", [{"id": "只有 id"}],
                           "t.polities", set(), set(), "OVERLAY", set())
    if not any("缺 key" in e for e in errs):
        failures += 1
        print(f"❌ 自测失败：POLITIES 缺 key 未被拦（说明主键映射失效）{errs}")

    def mutate_same_pack_dup_person_zh(packs: Path) -> None:
        rewrite_dim(packs, "persons.json.gz", [
            {"key": "own_xihan_pe_c", "zh": "包内人物", "dynastyKey": "xihan", "span": [-130, -50]},
            {"key": "own_xihan_pe_c2", "zh": "包内人物", "dynastyKey": "xihan", "span": [-130, -50]},
        ])
    case("同包内人物中文名重复", mutate_same_pack_dup_person_zh, "同包内人物中文名重名")

    def mutate_embedded_catalog(packs: Path) -> None:
        (packs / "packs-catalog.json").write_text("{\"schemaVersion\": 1, \"packs\": []}", encoding="utf-8")
    case("禁止内置 packs-catalog.json 残留", mutate_embedded_catalog, "冗余的内置目录文件")

    def mutate_idiom_three_han(packs: Path) -> None:
        bad = _valid_idiom()
        bad["idiomZh"] = "画蛇足"
        bad["pinyin"] = "hua4 she2 zu3"
        rewrite_dim(packs, "idioms.json.gz", [bad])
    case("CHENGYU 三字成语", mutate_idiom_three_han, "CHENGYU 必须是四字格")

    def mutate_idiom_bad_source(packs: Path) -> None:
        bad = _valid_idiom()
        bad["sourceBook"] = "某百科网页"
        rewrite_dim(packs, "idioms.json.gz", [bad])
    case("成语出处不在典籍白名单", mutate_idiom_bad_source, "不在正史/典籍白名单")

    def mutate_idiom_unregistered(packs: Path) -> None:
        (packs.parent / "idioms-registry.json").write_text(
            json.dumps({"schemaVersion": 1, "idioms": {}}, ensure_ascii=False), encoding="utf-8"
        )
    case("成语未登记归属", mutate_idiom_unregistered, "未在 data/registry/idioms.json 登记")

    def mutate_idiom_wrong_owner(packs: Path) -> None:
        (packs.parent / "idioms-registry.json").write_text(
            json.dumps({"schemaVersion": 1, "idioms": {"画蛇添足": "other-pack"}}, ensure_ascii=False),
            encoding="utf-8",
        )
    case("成语登记归属与包不一致", mutate_idiom_wrong_owner, "登记归属")

    def mutate_idiom_dangling_person(packs: Path) -> None:
        bad = _valid_idiom()
        bad["personKeys"] = ["ghost"]
        rewrite_dim(packs, "idioms.json.gz", [bad])
    case("成语引用悬空人物", mutate_idiom_dangling_person, "悬空人物引用 'ghost'")

    def mutate_idiom_event_year_gap(packs: Path) -> None:
        bad = _valid_idiom()
        bad["year"] = -60
        rewrite_dim(packs, "idioms.json.gz", [bad])
    case("成语年份与所挂事件相差过大", mutate_idiom_event_year_gap, "年份与所挂事件冲突")

    def mutate_idiom_placeholder_source(packs: Path) -> None:
        bad = _valid_idiom()
        bad["sourceBook"] = "wikisource"
        rewrite_dim(packs, "idioms.json.gz", [bad])
    case("成语出处用 wikisource 占位", mutate_idiom_placeholder_source, "不在正史/典籍白名单")

    def mutate_idiom_missing_loc(packs: Path) -> None:
        bad = _valid_idiom()
        bad["sourceLoc"] = ""
        rewrite_dim(packs, "idioms.json.gz", [bad])
    case("成语只有书名没有卷次篇目", mutate_idiom_missing_loc, "缺 sourceLoc")

    # 正向护栏：文集/笔记类出处必须被接受（晚近朝代的正史不载诗文典故）
    total_cases += 1
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        packs = _build_valid_pack(root)
        ok = _valid_idiom()
        ok["sourceBook"] = "日知录"
        ok["sourceLoc"] = "卷十三 正始"
        rewrite_dim(packs, "idioms.json.gz", [ok])
        errors = verify(
            packs,
            root / "atlas" / "manifest.json",
            root / "atlas" / "lore.json.gz",
            idioms_registry_path=root / "idioms-registry.json",
        )
        if errors:
            failures += 1
            print(f"❌ 自测失败：文集出处应通过，实际 {errors}")

    def mutate_idiom_han_in_english(packs: Path) -> None:
        bad = _valid_idiom()
        bad["storyEn"] = IDIOM_STORY_EN + " 画蛇添足"
        rewrite_dim(packs, "idioms.json.gz", [bad])
    case("成语英文含汉字", mutate_idiom_han_in_english, "storyEn 含中日韩汉字")

    # _verify_catalog 反向自测：manifestSha256 过期必被拦
    total_cases += 1
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        packs = _build_valid_pack(root)
        cat_path = root / "packs-catalog.json"
        cat_path.write_text(json.dumps({"schemaVersion": 1, "packs": [{"id": "demo-pack", "manifestSha256": "0" * 64}]}), encoding="utf-8")
        cat_errs = _verify_catalog(cat_path, [("demo-pack", packs / "demo-pack")])
        if not any("manifestSha256" in e for e in cat_errs):
            failures += 1
            print(f"❌ 自测失败：catalog manifestSha256 过期未被拦 {cat_errs}")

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
