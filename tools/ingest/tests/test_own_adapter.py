import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))

from ingest import canonical, policy  # noqa: E402
from ingest.adapters import own  # noqa: E402


def feature(region: str) -> dict:
    return {
        "type": "Feature",
        "properties": {"layer": "region", "name": region},
        "geometry": {"type": "Polygon", "coordinates": [[[0, 0], [1, 0], [1, 1], [0, 0]]]},
    }


class OwnAdapterTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.reg = policy.load_registry()

    def test_loads_feature_collections(self):
        with tempfile.TemporaryDirectory() as td:
            d = Path(td)
            (d / "canals.geojson").write_text(json.dumps(
                {"type": "FeatureCollection", "features": [feature("邗沟")]}), encoding="utf-8")
            (d / "roads.geojson").write_text(json.dumps(
                {"type": "FeatureCollection", "features": []}), encoding="utf-8")
            files = own.load(d)
        self.assertEqual({"canals", "roads"}, set(files))
        self.assertEqual("邗沟", files["canals"][0]["properties"]["name"])

    def test_ids_are_namespaced_and_provenanced(self):
        canon = own.canonicalize({"canals": [feature("邗沟")]}, self.reg)
        ent = canon["layers"][0]
        self.assertEqual("own:layer:canals", ent["_id"])
        self.assertEqual("own", ent["_provenance"]["source"])
        self.assertEqual("GPL-3.0", ent["_provenance"]["license"])

    def test_policy_accepts_own_layers(self):
        canon = own.canonicalize({"canals": [feature("邗沟")]}, self.reg)
        self.assertEqual([], policy.check(canon, self.reg))

    def test_merge_rejects_duplicate_ids(self):
        base = own.canonicalize({"canals": [feature("邗沟")]}, self.reg)
        extra = own.canonicalize({"canals": [feature("鸿沟")]}, self.reg)
        with self.assertRaises(ValueError):
            own.merge(base, extra)
        other = own.canonicalize({"roads": [feature("驰道")]}, self.reg)
        merged = own.merge(base, other)
        self.assertEqual(
            ["own:layer:canals", "own:layer:roads"],
            [e["_id"] for e in merged["layers"]],
        )

    def test_empty_dir_is_a_valid_state(self):
        with tempfile.TemporaryDirectory() as td:
            self.assertEqual({}, own.load(Path(td)))


if __name__ == "__main__":
    unittest.main()
