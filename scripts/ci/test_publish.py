import hashlib
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
spec = importlib.util.spec_from_file_location("publish", ROOT / "scripts/places/publish.py")
publish = importlib.util.module_from_spec(spec)
spec.loader.exec_module(publish)


class PublishPlacesTest(unittest.TestCase):
    def test_build_entries_validates_all_repo_cities_and_sheets(self):
        cities, city_uploads = publish.build_city_entries(ROOT / "app/src/main/assets/cities")
        sheets, sheet_uploads = publish.build_sheet_entries(ROOT / "app/src/main/assets/sheets")
        self.assertGreaterEqual(len(cities), 8)
        self.assertGreaterEqual(len(sheets), 11)
        city_keys = {k for k, _ in city_uploads}
        sheet_keys = {k for k, _ in sheet_uploads}
        self.assertTrue(any(k.startswith("cities/door.") and k.endswith(".pack") for k in city_keys))
        self.assertTrue(any(k.startswith("cities/door.") and k.endswith(".quick") for k in city_keys))
        self.assertTrue(any(k.startswith("sheets/rockies.") and k.endswith(".sheets") for k in sheet_keys))

    def test_register_region_adds_new_region_with_bounds(self):
        with tempfile.TemporaryDirectory() as tmp:
            d = Path(tmp)
            (d / "catalogue.json").write_text('{"format": 2, "sheets": []}\n', encoding="utf-8")
            raw = b"test-alaska-sheet-bytes"
            src = d / "alaska.sheets"
            src.write_bytes(raw)
            land = publish.register_region(src, [54.0, -170.0, 72.0, -130.0], sheets_dir=d)
            self.assertEqual(land, "alaska")
            cat = json.loads((d / "catalogue.json").read_text(encoding="utf-8"))
            self.assertEqual(len(cat["sheets"]), 1)
            entry = cat["sheets"][0]
            self.assertEqual(entry["land"], "alaska")
            self.assertEqual(entry["bytes"], len(raw))
            self.assertEqual(entry["sha256"], hashlib.sha256(raw).hexdigest())
            self.assertEqual(entry["bounds"], [54.0, -170.0, 72.0, -130.0])

    def test_manifest_includes_urls_for_all_cities_and_sheets(self):
        cities, _ = publish.build_city_entries(ROOT / "app/src/main/assets/cities")
        sheets, _ = publish.build_sheet_entries(ROOT / "app/src/main/assets/sheets")
        manifest = json.loads(publish.format_manifest("https://packs.disinfo.zone", cities, sheets))
        self.assertEqual(manifest["origin"], "https://packs.disinfo.zone")
        self.assertTrue(all(c["url"].startswith("https://packs.disinfo.zone/cities/") for c in manifest["cities"]))
        self.assertTrue(all(s["url"].startswith("https://packs.disinfo.zone/sheets/") for s in manifest["sheets"]))


if __name__ == "__main__":
    unittest.main()
