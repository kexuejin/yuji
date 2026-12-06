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

    # ---- v0.3 立体内容维度（WP-23）：cbdb 拦截 + 出处自测 ----

    def dim_ent(self, kind, local_id, source="wikidata", license_id="CC0-1.0",
                attribution="Wikidata Contributors (CC0 1.0)", prov=True):
        e = {
            "_id": canonical.entity_id(source, kind, local_id),
            "name": local_id,
        }
        if prov:
            e["_provenance"] = canonical.provenance(source, license_id, "2026-12-05", attribution)
        return e

    def test_cbdb_relation_is_blocked(self):
        # cbdb（CC-BY-NC-SA）只能本地考据：人物关系边进了产物就必须失败。
        c = new([])
        c["relations"].append(self.dim_ent("relation", "li-bai-dufu", source="cbdb",
                                           license_id="CC-BY-NC-SA-4.0",
                                           attribution="CBDB"))
        errors = policy.check(c, self.reg)
        self.assertTrue(any(e.startswith("relations/") and "不可再分发" in e for e in errors), errors)

    def test_cbdb_world_sync_is_blocked(self):
        c = new([])
        c["world_sync"].append(self.dim_ent("world_sync", "1453-constantinople", source="cbdb",
                                            license_id="CC-BY-NC-SA-4.0", attribution="CBDB"))
        self.assertTrue(any("world_sync/" in e and "不可再分发" in e
                            for e in policy.check(c, self.reg)))

    def test_resource_without_provenance_is_blocked(self):
        c = new([])
        c["resources"].append(self.dim_ent("resource", "book-sanguozhi", prov=False))
        errors = policy.check(c, self.reg)
        self.assertTrue(any(e.startswith("resources/") and "缺 _provenance.source" in e
                            for e in errors), errors)

    def test_wikidata_content_dimensions_pass(self):
        c = new([])
        c["relations"].append(self.dim_ent("relation", "li-bai-dufu"))
        c["resources"].append(self.dim_ent("resource", "book-sanguozhi"))
        c["world_sync"].append(self.dim_ent("world_sync", "1453-constantinople"))
        self.assertEqual(policy.check(c, self.reg), [])

    def test_notice_lists_attribution(self):
        text = policy.notice_text(self.reg)
        self.assertIn("DeanChensj/jiangshan-map", text)
        self.assertIn("禁止再分发", text)


if __name__ == "__main__":
    unittest.main()
