import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))

from ingest import canonical  # noqa: E402


def ent(name="春秋", kind="snapshot", source="upstream-atlas", features=None):
    return {
        "_id": canonical.entity_id(source, kind, name),
        "name": name,
        "_provenance": canonical.provenance(source, "GPL-3.0", "7debb31", "DeanChensj/jiangshan-map"),
        "features": features if features is not None else [
            {"type": "Feature", "properties": {"layer": "region"}, "geometry": {"type": "Polygon", "coordinates": []}},
        ],
    }


def new(sources):
    c = canonical.new_canonical(sources)
    c["lore"] = {"CHINESE_ERA_SPANS": []}
    return c


class CanonicalTest(unittest.TestCase):
    def test_entity_id_is_namespaced(self):
        self.assertEqual(canonical.entity_id("chgis", "snapshot", "秦"), "chgis:snapshot:秦")

    def test_valid_canonical_passes(self):
        c = new([{"id": "upstream-atlas", "license": "GPL-3.0", "ref": "x", "attribution": "a"}])
        c["snapshots"].append(ent())
        c["layers"].append(ent("rivers", kind="layer"))
        self.assertEqual(canonical.validate(c, {"upstream-atlas"}), [])

    def test_missing_provenance_is_an_error(self):
        c = new([])
        e = ent()
        del e["_provenance"]
        c["snapshots"].append(e)
        errors = canonical.validate(c, {"upstream-atlas"})
        self.assertTrue(any("_provenance" in x for x in errors), errors)

    def test_unregistered_source_is_an_error(self):
        c = new([])
        c["snapshots"].append(ent(source="unknown-src"))
        errors = canonical.validate(c, {"upstream-atlas"})
        self.assertTrue(any("未在 registry 登记" in x for x in errors), errors)

    # ---- v0.3 内容维度的出处硬要求（WP-23）----

    def dim_ent(self, kind, local_id, prov=True):
        e = {
            "_id": canonical.entity_id("wikidata", kind, local_id),
            "id": local_id,
        }
        if prov:
            e["_provenance"] = canonical.provenance(
                "wikidata", "CC0-1.0", "2026-12-05", "Wikidata Contributors (CC0 1.0)")
        return e

    def test_content_dimension_with_provenance_passes(self):
        c = new([])
        c["snapshots"].append(ent())
        c["layers"].append(ent("rivers", kind="layer"))
        c["relations"].append(self.dim_ent("relation", "li-bai-dufu"))
        c["resources"].append(self.dim_ent("resource", "book-sanguozhi"))
        c["world_sync"].append(self.dim_ent("world_sync", "1453-constantinople"))
        self.assertEqual(canonical.validate(c, {"upstream-atlas", "wikidata"}), [])

    def test_content_dimension_without_provenance_is_an_error(self):
        c = new([])
        c["relations"].append(self.dim_ent("relation", "li-bai-dufu", prov=False))
        errors = canonical.validate(c, {"wikidata"})
        self.assertTrue(any("relations[0]" in x and "_provenance" in x for x in errors), errors)

    def test_content_dimension_bad_id_kind_is_an_error(self):
        c = new([])
        c["snapshots"].append(ent())
        c["layers"].append(ent("rivers", kind="layer"))
        e = self.dim_ent("relation", "x")
        e["_id"] = "wikidata:snapshot:x"  # 维度与 id 段不一致
        c["relations"].append(e)
        errors = canonical.validate(c, {"wikidata"})
        self.assertTrue(any("relations[0]" in x and "维度段与所在键不符" in x for x in errors), errors)

    def test_empty_features_is_an_error(self):
        c = new([])
        c["snapshots"].append(ent(features=[]))
        self.assertTrue(any("features 为空" in x for x in canonical.validate(c, None)))


if __name__ == "__main__":
    unittest.main()
