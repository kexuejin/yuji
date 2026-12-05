import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))

from ingest import canonical, policy  # noqa: E402


def ent(layer_name, source="upstream-atlas", feature_layer="region"):
    return {
        "_id": canonical.entity_id(source, "layer", layer_name),
        "name": layer_name,
        "_provenance": canonical.provenance(source, "GPL-3.0", "7debb31", "DeanChensj/jiangshan-map"),
        "features": [{"type": "Feature", "properties": {"layer": feature_layer}, "geometry": None}],
    }


def new(sources):
    c = canonical.new_canonical(sources)
    c["lore"] = {"CHINESE_ERA_SPANS": []}
    return c


class PolicyTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.reg = policy.load_registry()

    def test_registry_loads_main_source(self):
        ids = {s["id"] for s in self.reg["sources"]}
        self.assertIn("upstream-atlas", ids)

    def test_chgis_is_not_redistributable(self):
        self.assertNotIn("chgis", policy.redistributable_sources(self.reg))

    def test_forbidden_layer_is_blocked(self):
        c = new([])
        c["layers"].append(ent("prefecture"))
        errors = policy.check(c, self.reg)
        self.assertTrue(any("prefecture" in e for e in errors), errors)

    def test_chgis_feature_hidden_inside_region_is_blocked(self):
        # 关键回归：CHGIS 对象混在 region 图层里，只看图层名会漏
        c = new([])
        c["snapshots"].append({
            "_id": canonical.entity_id("upstream-atlas", "snapshot", "秦"),
            "name": "秦",
            "_provenance": canonical.provenance("upstream-atlas", "GPL-3.0", "7debb31", "a"),
            "features": [{"type": "Feature", "properties": {"layer": "region", "source": "CHGIS"}, "geometry": None}],
        })
        self.assertTrue(any("受限内容" in e for e in policy.check(c, self.reg)))

    def test_unredistributable_source_is_blocked(self):
        c = new([])
        c["layers"].append(ent("chgis-layer", source="chgis"))
        self.assertTrue(any("不可再分发" in e for e in policy.check(c, self.reg)))

    def test_notice_lists_attribution(self):
        text = policy.notice_text(self.reg)
        self.assertIn("DeanChensj/jiangshan-map", text)
        self.assertIn("禁止再分发", text)


if __name__ == "__main__":
    unittest.main()
