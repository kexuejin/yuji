#!/usr/bin/env python3
"""M1 等价门：canonical 抽象不得改变产物。

判据（这是整个重构的验收，不是附带检查）：

    canonical(整包) --emit--> bundle  ==  split_atlas.py(整包) --> bundle
                                    逐文件、解压后逐字节

oracle 是现有流水线（split_atlas.py），不是「我以为对的样子」。

三态退出（与项目其它门禁一致）：
  0  等价成立（且校验/许可全过）
  1  产物不等价，或 canonical 校验/许可失败
  2  没验到（整包缺失、registry 缺失、oracle 跑不起来）

反向自测 --self-test：故意改一个坐标，必须报出不等价；否则说明门禁本身是假的。
"""
from __future__ import annotations

import argparse
import gzip
import json
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools"))

from ingest import canonical, emit, policy  # noqa: E402
from ingest.adapters import upstream_atlas  # noqa: E402

DEFAULT_SRC = ROOT / "composeApp/src/commonMain/composeResources/files/atlas/atlas.json.gz"
DEFAULT_BUNDLE = ROOT / "composeApp/src/commonMain/composeResources/files/atlas"


def _load_gz(p: Path) -> bytes:
    return gzip.decompress(p.read_bytes())


def _content(p: Path):
    """比较用的语义内容：manifest 按 JSON、.gz 按解压字节、其余按原字节。"""
    if p.name == "manifest_split.json":
        return json.loads(p.read_text(encoding="utf-8"))
    if p.suffix == ".gz":
        return gzip.decompress(p.read_bytes())
    return p.read_bytes()


def _first_leaf(obj, mutate):
    """在嵌套结构里找到第一个数值叶子并就地修改（用于反向自测）。

    注意：Python 的 number 不可变，`node += delta` 只改局部绑定——这正是
    poemread 那个按值传参 bug 的同款。必须把新值写回父容器。
    """
    import numbers

    def walk(node):
        if isinstance(node, dict):
            for k, v in list(node.items()):
                new, changed = walk(v)
                if changed:
                    node[k] = new
                    return node, True
            return node, False
        if isinstance(node, list):
            for i, v in enumerate(node):
                new, changed = walk(v)
                if changed:
                    node[i] = new
                    return node, True
            return node, False
        if isinstance(node, numbers.Real) and not isinstance(node, bool):
            return node + mutate, True
        return node, False

    _, changed = walk(obj)
    return changed


def compare_dirs(mine: Path, ref: Path) -> tuple[list[str], list[str], int]:
    """返回 (mismatched, identical, total)。manifest_split.json 按 JSON 语义比。"""
    mine_files = {p.relative_to(mine) for p in mine.rglob("*") if p.is_file()}
    ref_files = {p.relative_to(ref) for p in ref.rglob("*") if p.is_file()}
    mismatched: list[str] = []
    identical: list[str] = []
    for rel in sorted(mine_files | ref_files):
        a, b = mine / rel, ref / rel
        if not a.is_file() or not b.is_file():
            mismatched.append(f"{rel}（文件缺失）")
            continue
        try:
            ok = _content(a) == _content(b)
        except (json.JSONDecodeError, OSError):
            ok = False
        (identical if ok else mismatched).append(str(rel))
    return mismatched, identical, len(mine_files | ref_files)


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--src", type=Path, default=DEFAULT_SRC, help="整包 atlas.json.gz")
    ap.add_argument("--shipped", action="store_true",
                    help="额外对比仓库里已提交的 bundle（只报告，不影响退出码）")
    ap.add_argument("--self-test", action="store_true",
                    help="反向自测：改一个坐标，门禁必须变红")
    ap.add_argument("--keep", action="store_true", help="保留临时目录便于排查")
    args = ap.parse_args()

    try:
        reg = policy.load_registry()
    except policy.PolicyError as e:
        print(f"✗ 没验到：{e}", file=sys.stderr)
        return 2

    if not args.src.is_file():
        print(f"✗ 没验到：整包不存在 {args.src}", file=sys.stderr)
        return 2

    canon = upstream_atlas.canonicalize_file(args.src, reg)
    print(f"canonical: {canonical.counts(canon)}")

    errors = canonical.validate(canon, known_sources={s["id"] for s in reg["sources"]})
    errors += policy.check(canon, reg)
    if errors:
        print(f"✗ canonical 校验失败 {len(errors)} 条：", file=sys.stderr)
        for e in errors[:20]:
            print(f"  - {e}", file=sys.stderr)
        return 1

    tmp = Path(tempfile.mkdtemp(prefix="ingest-eq-"))
    ref, mine = tmp / "ref", tmp / "mine"
    try:
        r = subprocess.run(
            [sys.executable, str(ROOT / "tools/build-data/split_atlas.py"),
             "--src", str(args.src), "--out", str(ref)],
            capture_output=True, text=True,
        )
        if r.returncode != 0:
            print(f"✗ 没验到：oracle 跑失败\n{r.stdout}\n{r.stderr}", file=sys.stderr)
            return 2
        emit.write_bundle(canon, mine)

        if args.self_test:
            mutated = json.loads(json.dumps(canon))
            feats = mutated["snapshots"][0]["features"]
            if not _first_leaf(feats, 0.0001):
                print("✗ 没验到：自测没找到可改的坐标", file=sys.stderr)
                return 2
            mut_dir = tmp / "mutated"
            emit.write_bundle(mutated, mut_dir)
            bad, _, _ = compare_dirs(mut_dir, ref)
            if not bad:
                print("✗ 自测失败：改了坐标门禁仍是绿的 —— 量具是假的", file=sys.stderr)
                return 1
            print(f"✓ 反向自测①：注入 0.0001 坐标偏移 → 报出 {len(bad)} 处不等价（{bad[0]}）")

            # ② 许可负例：混进一个 CHGIS 府级 feature，policy 必须拦住
            leak = json.loads(json.dumps(canon))
            leak["layers"].append({
                "_id": "upstream:layer:prefecture", "name": "prefecture",
                "features": [{"type": "Feature", "properties": {"layer": "prefecture"},
                              "geometry": None}],
                "_provenance": {"source": "upstream-atlas", "license": "GPL-3.0",
                                "ref": "x", "attribution": "x"},
            })
            if not policy.check(leak, reg):
                print("✗ 自测失败：注入禁层 CHGIS 后 policy 仍放行", file=sys.stderr)
                return 1
            print("✓ 反向自测②：注入 prefecture 层 → policy 拦住")

            # ③ 未登记源负例：validate 必须报错，而不是静默接受
            ghost = json.loads(json.dumps(canon))
            ghost["layers"][0]["_provenance"]["source"] = "unknown-src"
            if not canonical.validate(ghost, known_sources={s["id"] for s in reg["sources"]}):
                print("✗ 自测失败：未登记源被 validate 放行", file=sys.stderr)
                return 1
            print("✓ 反向自测③：未登记源 → validate 报错")

        bad, ok, total = compare_dirs(mine, ref)
        print(f"oracle 对比：{total - len(bad)}/{total} 文件逐字节一致")
        for rel in bad[:20]:
            print(f"  ✗ {rel}", file=sys.stderr)

        exit_code = 0 if not bad else 1
        if bad:
            print(f"✗ 产物不等价：{len(bad)} 个文件", file=sys.stderr)

        if args.shipped:
            shipped = DEFAULT_BUNDLE
            if not shipped.is_dir():
                print(f"（跳过）仓库 bundle 目录不存在：{shipped}")
            else:
                mine_set = {str(p.relative_to(mine)) for p in mine.rglob("*") if p.is_file()}
                ship_set = {str(p.relative_to(shipped)) for p in shipped.rglob("*") if p.is_file()}
                common = sorted(mine_set & ship_set)
                drift = []
                for rel in common:
                    try:
                        same = _content(mine / rel) == _content(shipped / rel)
                    except (json.JSONDecodeError, OSError):
                        same = False
                    if not same:
                        drift.append(rel)
                print(f"（只报告）与仓库现有 bundle 交集 {len(common)} 文件，"
                      f"内容漂移 {len(drift)} 个；仓库独有（非 emit 产物）"
                      f"{len(ship_set - mine_set)} 个、emit 独有 {len(mine_set - ship_set)} 个")
                for rel in drift[:10]:
                    print(f"  · 漂移 {rel}（已知红：见 verify_split 的 2 事件/4 人物补丁）")

        return exit_code
    finally:
        if not args.keep:
            for p in sorted(tmp.rglob("*"), reverse=True):
                if p.is_file():
                    p.unlink()
                elif p.is_dir():
                    p.rmdir()
            tmp.rmdir()
        else:
            print(f"临时目录保留：{tmp}")


if __name__ == "__main__":
    sys.exit(main())
