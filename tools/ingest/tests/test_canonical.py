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

    def test_empty_features_is_an_error(self):
        c = new([])
        c["snapshots"].append(ent(features=[]))
        self.assertTrue(any("features 为空" in x for x in canonical.validate(c, None)))


if __name__ == "__main__":
    unittest.main()
