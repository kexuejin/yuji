import json
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))

from ingest import canonical  # noqa: E402
from ingest.adapters import upstream_atlas  # noqa: E402


def reg():
    return {
        "sources": [{
            "id": "upstream-atlas",
            "license": "GPL-3.0",
            "ref": "7debb31",
            "attribution": "DeanChensj/jiangshan-map",
            "enabled": True,
        }]
    }


def atlas(order=("春秋", "战国")):
    return {
        "meta": {"vendorCommit": "7debb31"},
        "lore": {"CHINESE_ERA_SPANS": []},
        "snapshots": [
            {"name": n, "features": [{"type": "Feature", "properties": {"layer": "region"}, "geometry": {"type": "Polygon", "coordinates": []}}]}
            for n in order
        ],
        "layers": [],
    }


class CanonicalStabilityTest(unittest.TestCase):
    def test_ids_do_not_depend_on_source_order(self):
        a = upstream_atlas.canonicalize(atlas(("春秋", "战国")), reg())
        b = upstream_atlas.canonicalize(atlas(("战国", "春秋")), reg())
        # 顺序会跟输入走，但 id 集合必须与顺序无关
        self.assertEqual(sorted(s["_id"] for s in a["snapshots"]), sorted(s["_id"] for s in b["snapshots"]))
        self.assertEqual(a["snapshots"][0]["_id"], "upstream-atlas:snapshot:春秋")

    def test_canonicalization_is_byte_stable(self):
        first = json.dumps(upstream_atlas.canonicalize(atlas(), reg()), ensure_ascii=False, sort_keys=True)
        second = json.dumps(upstream_atlas.canonicalize(atlas(), reg()), ensure_ascii=False, sort_keys=True)
        self.assertEqual(first, second)

    def test_entity_ids_are_namespaced_and_never_empty(self):
        with self.assertRaises(ValueError):
            canonical.entity_id("upstream-atlas", "snapshot", "")


if __name__ == "__main__":
    unittest.main()
