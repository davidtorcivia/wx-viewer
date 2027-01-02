import contextlib
import hashlib
import importlib.util
import io
import json
from pathlib import Path
import shlex
import tempfile
import unittest
from unittest import mock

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
            raw = b"test-faraway-sheet-bytes"
            src = d / "faraway.sheets"
            src.write_bytes(raw)
            land = publish.register_region(src, [54.0, -170.0, 72.0, -130.0], sheets_dir=d)
            self.assertEqual(land, "faraway")
            cat = json.loads((d / "catalogue.json").read_text(encoding="utf-8"))
            self.assertEqual(len(cat["sheets"]), 1)
            entry = cat["sheets"][0]
            self.assertEqual(entry["land"], "faraway")
            self.assertEqual(entry["bytes"], len(raw))
            self.assertEqual(entry["sha256"], hashlib.sha256(raw).hexdigest())
            self.assertEqual(entry["bounds"], [54.0, -170.0, 72.0, -130.0])
            # A newer file of it keeps its version and its bounds.
            entry["version"] = 4
            (d / "catalogue.json").write_text(publish.format_sheet_catalogue([entry]), encoding="utf-8")
            src.write_bytes(raw + b"!")
            publish.register_region(src, None, sheets_dir=d)
            now = json.loads((d / "catalogue.json").read_text(encoding="utf-8"))["sheets"][0]
            self.assertEqual({**entry, "bytes": len(raw) + 1, "sha256": hashlib.sha256(raw + b"!").hexdigest()}, now)

    def test_manifest_includes_urls_for_all_cities_and_sheets(self):
        cities, _ = publish.build_city_entries(ROOT / "app/src/main/assets/cities")
        sheets, _ = publish.build_sheet_entries(ROOT / "app/src/main/assets/sheets")
        manifest = json.loads(publish.format_manifest("https://packs.disinfo.zone", cities, sheets))
        self.assertEqual(manifest["origin"], "https://packs.disinfo.zone")
        self.assertTrue(all(c["url"].startswith("https://packs.disinfo.zone/cities/") for c in manifest["cities"]))
        self.assertTrue(all(s["url"].startswith("https://packs.disinfo.zone/sheets/") for s in manifest["sheets"]))

    def test_the_names_on_the_host_are_those_that_the_app_asks_for(self):
        sha = "0123456789ab" + "0" * 52
        self.assertEqual("sheets/plains.0123456789ab.sheets", publish.hosted_sheet_key({"land": "plains", "sha256": sha}))
        self.assertEqual("sheets/plains.0123456789ab.sheets", publish.hosted_sheet_key({"land": "plains", "sha256": sha, "version": 1}))
        self.assertEqual("sheets/plains.2.0123456789ab.sheets", publish.hosted_sheet_key({"land": "plains", "sha256": sha, "version": 2}))
        kotlin = (ROOT / "app/src/main/java/zone/disinfo/wx/sheet/SheetCatalogue.kt").read_text()
        self.assertIn('if (version > 1) "$land.$version.${sha256.take(12)}.sheets" else "$land.${sha256.take(12)}.sheets"', kotlin)


class PublishRunTest(unittest.TestCase):
    """Whole runs over a small repository: two cities of the kit, the river and two regions. Neither the network nor wrangler is asked."""

    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.cities, self.sheets = self.root / "cities", self.root / "sheets"
        self.cities.mkdir()
        self.sheets.mkdir()
        lines = []
        for city, kind in (("aaa", "kit"), ("bbb", "kit"), ("river", None)):
            data = f"pack of {city}".encode()
            (self.cities / f"{city}.pack").write_bytes(data)
            line = {"city": city, "name": city.upper(), "version": 1, "engine": 1, "format": 1, "bytes": len(data), "sha256": hashlib.sha256(data).hexdigest()}
            lines.append({**line, "kind": kind} if kind else line)
            for ending in ("quick", "looks") if kind else ():
                (self.cities / f"{city}.{ending}").write_bytes(f"{ending} of {city}".encode())
        (self.cities / "catalogue.json").write_text(publish.format_city_catalogue(lines))
        lands = []
        for land in ("plains", "rockies"):
            data = f"sheets of {land}".encode()
            (self.sheets / f"{land}.sheets").write_bytes(data)
            lands.append({"land": land, "bytes": len(data), "sha256": hashlib.sha256(data).hexdigest()})
        (self.sheets / "catalogue.json").write_text(publish.format_sheet_catalogue(lands))
        # What lies on the host: name and bytes.
        self.host = {}
        self.silent = False
        self.breaks = None
        self.puts = []
        for name, stand_in in (("r2_put", self.r2_put), ("remote_exists", self.remote_exists), ("remote_text", self.remote_text)):
            patch = mock.patch.object(publish, name, stand_in)
            patch.start()
            self.addCleanup(patch.stop)
        for module, name in ((publish.subprocess, "run"), (publish.urllib.request, "urlopen")):
            patch = mock.patch.object(module, name, side_effect=AssertionError("nothing outside is asked"))
            patch.start()
            self.addCleanup(patch.stop)

    def r2_put(self, bucket, key, file, content_type, cache_control, dry_run):
        if dry_run:
            return f"would put {key}"
        if key == self.breaks:
            raise RuntimeError("the upload broke off")
        self.puts.append(key)
        self.host[key] = Path(file).read_bytes()
        return key

    def remote_exists(self, origin, key, size):
        if self.silent:
            raise publish.Silent(f"{key}: timed out")
        return len(self.host.get(key, b"")) == size

    def remote_text(self, origin, key):
        return self.host[key].decode() if key in self.host else None

    def publish(self, *words):
        out = io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(out):
            code = publish.main(list(words), self.cities, self.sheets)
        return code, out.getvalue()

    def state(self):
        return {str(f.relative_to(self.root)): f.read_bytes() for f in self.root.rglob("*") if f.is_file()}

    def refused(self, why, *words):
        before, host = self.state(), dict(self.host)
        self.puts.clear()
        code, said = self.publish(*words)
        self.assertEqual(1, code, said)
        self.assertIn(why, said)
        self.assertEqual((before, host, []), (self.state(), self.host, self.puts), "nothing is written, here or there")
        return said

    def named(self):
        """Every address that the host's overview tells."""
        manifest = json.loads(self.host["manifest.json"])
        urls = [v for one in manifest["cities"] + manifest["sheets"] for k, v in one.items() if k.lower().endswith("url")]
        return {url.removeprefix(publish.DEFAULT_ORIGIN + "/") for url in urls}

    def test_everything_goes_up_before_the_lists_that_name_it(self):
        code, said = self.publish()
        self.assertEqual(0, code, said)
        self.assertEqual(["cities/catalogue.json", "sheets/catalogue.json", "manifest.json"], self.puts[-3:])
        self.assertEqual(7 + 2 + 3, len(self.puts))
        self.assertLessEqual(self.named(), self.host.keys())
        self.puts.clear()
        self.assertEqual(0, self.publish()[0])
        self.assertEqual(3, len(self.puts), "what is there is not sent again")

    def test_a_city_alone_goes_up_only_if_the_host_has_all_the_others(self):
        said = self.refused("Nothing was uploaded", "--city", "aaa")
        self.assertIn("cities/bbb.1.", said)
        command = said.strip().splitlines()[-1].strip()
        self.assertEqual("scripts/places/publish --city aaa --city bbb --city river --region plains --region rockies", command)
        code, said = self.publish(*shlex.split(command)[1:])
        self.assertEqual(0, code, said)
        self.assertLessEqual(self.named(), self.host.keys())
        # Now the others are there, and what is new of one city goes up alone.
        (self.cities / "aaa.quick").write_bytes(b"another quick of aaa")
        self.puts.clear()
        code, said = self.publish("--city", "aaa")
        self.assertEqual(0, code, said)
        self.assertEqual([".quick", "s/catalogue.json", "manifest.json"], [self.puts[0][-6:], self.puts[1][-16:], self.puts[2]])
        # One that has only half arrived is not there.
        key = next(k for k in self.host if k.startswith("cities/bbb") and k.endswith(".looks"))
        self.host[key] = self.host[key][:-1]
        self.assertIn(f"  - {key}\n", self.refused("--city aaa --city bbb", "--city", "aaa"))

    def test_a_region_alone_too(self):
        self.publish()
        self.host = {k: v for k, v in self.host.items() if not k.startswith("sheets/plains")}
        self.refused("scripts/places/publish --region rockies --region plains", "--region", "rockies")
        self.refused("scripts/places/publish --city aaa --region plains", "--city", "aaa")

    def test_a_host_that_does_not_answer_is_not_taken_for_one_that_has_it(self):
        self.publish()
        self.silent = True
        self.refused("timed out", "--city", "aaa")
        code, said = self.publish()
        self.assertEqual(0, code, said)
        self.assertIn("did not answer", said)

    def test_no_list_goes_up_after_a_file_that_did_not(self):
        self.breaks = publish.hosted_sheet_key(publish.build_sheet_entries(self.sheets)[0][0])
        with self.assertRaises(RuntimeError):
            self.publish()
        self.assertFalse([k for k in self.puts if k.endswith(".json")])

    def test_a_checkout_that_is_behind_takes_no_city_back(self):
        self.publish()
        cities = publish.load_city_catalogue(self.cities)["cities"]
        cities[0]["version"] = 3
        self.host["cities/catalogue.json"] = publish.format_city_catalogue(cities).encode()
        for words in ((), ("--city", "aaa"), ("--city", "bbb"), ("--region", "plains")):
            self.assertIn("aaa 3 (here 1)", self.refused("newer packs than this repository", *words))
        cities.append({**cities[0], "city": "ccc"})
        cities[0]["version"] = 1
        self.host["cities/catalogue.json"] = publish.format_city_catalogue(cities).encode()
        self.assertEqual(0, self.publish()[0], "a city that was taken out here goes")
        self.assertEqual({"aaa", "bbb", "river"}, {c["city"] for c in json.loads(self.host["cities/catalogue.json"])["cities"]})

    def test_unknown_names_stop(self):
        self.publish()
        self.assertIn("aaa, bbb, river", self.refused("There is no city typo", "--city", "aaa", "--city", "typo"))
        self.assertIn("plains, rockies", self.refused("There is no region typo", "--region", "typo"))
        self.refused("There is no region aaa", "--region", "aaa")

    def test_a_city_of_the_kit_needs_what_makes_it_quick(self):
        for ending in ("quick", "looks"):
            file = self.cities / f"bbb.{ending}"
            held = file.read_bytes()
            file.unlink()
            self.refused(f"bbb.{ending} is missing")
            file.write_bytes(held)
        (self.cities / "bbb.looks").unlink()
        code, said = self.publish("--skip-companions")
        self.assertEqual(0, code, said)
        self.assertFalse([k for k in self.host if k.endswith((".quick", ".looks"))])

    def test_a_dry_run_writes_nothing_at_all(self):
        new = self.root / "faraway.sheets"
        new.write_bytes(b"sheets of faraway")
        before = self.state()
        with mock.patch.object(publish.tempfile, "TemporaryDirectory", side_effect=AssertionError("not even for a moment")):
            code, said = self.publish("--dry-run", "--add-region", str(new), "--bounds", "62", "-26", "68", "-12", "--city", "aaa", "--city", "bbb", "--city", "river", "--region", "plains", "--region", "rockies", "--deploy")
        self.assertEqual(0, code, said)
        self.assertIn("would put sheets/faraway.", said)
        self.assertIn("PUT r2://wx-places/sheets/catalogue.json", said)
        self.assertEqual((before, {}, []), (self.state(), self.host, self.puts))
        self.assertIn(f"--add-region {new} --bounds 62 -26 68 -12 --city aaa", self.refused("Nothing was uploaded", "--dry-run", "--add-region", str(new), "--bounds", "62", "-26", "68", "-12"))
        # Whoever runs the printed line gets the very box that he typed.
        self.assertIn("--bounds 62.123456 -122.41942 68 -12 ", self.refused("Nothing was uploaded", "--dry-run", "--add-region", str(new), "--bounds", "62.123456", "-122.41942", "68", "-12"))

    def test_a_new_region_is_uploaded_whatever_else_is_named(self):
        self.publish()
        new = self.root / "faraway.sheets"
        new.write_bytes(b"sheets of faraway")
        code, said = self.publish("--add-region", str(new), "--region", "plains")
        self.assertEqual(0, code, said)
        self.assertEqual(b"sheets of faraway", (self.sheets / "faraway.sheets").read_bytes())
        self.assertTrue(any(k.startswith("sheets/faraway.") for k in self.named() & self.host.keys()))

    def test_a_region_has_limits_and_a_box_only_if_the_app_does_not_know_it(self):
        self.assertEqual({"plains", "rockies", "maine", "southwest", "south", "florida", "marsh", "lakes", "appalachia", "northwest", "california"}, publish.known_lands() & {
            "plains", "rockies", "maine", "southwest", "south", "florida", "marsh", "lakes", "appalachia", "northwest", "california"})
        new = self.root / "plains.sheets"
        new.write_bytes(b"x")
        self.refused("SettingChoice.kt says", "--add-region", str(new), "--bounds", "37", "-97", "46", "-80")
        new = self.root / "faraway.sheets"
        new.write_bytes(bytes(publish.LAND_LIMIT + 1))
        self.refused(f"over the limit of {publish.LAND_LIMIT:,}", "--add-region", str(new))
        new.write_bytes(bytes(publish.LAND_LIMIT))
        with mock.patch.object(publish, "LANDS_LIMIT", publish.LAND_LIMIT + 1):
            self.refused("all regions together", "--add-region", str(new))

    def test_a_list_that_the_first_apps_refuse_is_told(self):
        self.assertNotIn("Note:", self.publish()[1])
        with mock.patch.object(publish, "FIRST_APPS_LIMIT", 5):
            self.assertIn("Note: this list of regions", self.publish("--region", "plains")[1])
            self.assertNotIn("Note:", self.publish("--city", "aaa")[1])

    def test_looking_at_the_host_only_reads(self):
        said = self.refused("cities/catalogue.json is not on the host", "--verify")
        self.assertIn("not published yet", said)
        self.publish()
        self.puts.clear()
        code, said = self.publish("--verify")
        self.assertEqual((0, []), (code, self.puts), said)
        self.assertIn("9 files and three lists", said)
        # A file that the host's list names is gone; and here a region is newer than there.
        key = next(k for k in self.host if k.endswith(".looks"))
        gone = self.host.pop(key)
        self.refused(f"{key} is missing or of another size: the host's own list names it", "--verify")
        self.host[key] = gone
        new = self.root / "plains.sheets"
        new.write_bytes(b"new sheets of plains")
        with contextlib.redirect_stdout(io.StringIO()):
            publish.register_region(new, None, self.sheets)
        said = self.refused("sheets/catalogue.json on the host has another plains than the repository", "--verify")
        self.assertIn("not published yet", said)
        self.silent = True
        self.refused("nothing can be said", "--verify")
        self.silent = False
        self.host["cities/catalogue.json"] = b"<html>"
        self.refused("is no list", "--verify")
        for other in (["--city", "aaa"], ["--deploy"], ["--dry-run"]):
            with self.assertRaises(SystemExit), contextlib.redirect_stderr(io.StringIO()):
                publish.main(["--verify", *other], self.cities, self.sheets)


class PublishDressesTest(PublishRunTest):
    """The same small repository, and everything that held for it, when two of its places wear something on a day."""

    def setUp(self):
        super().setUp()
        self.dresses = self.root / "dresses"
        self.dresses.mkdir()
        self.serial = 0
        self.wear({"aaa-halloween": "city", "plains-fourth": "land"})

    def wear(self, names, serial=None):
        """Another list, and so a higher number, as scripts/places/add and remove write it."""
        self.serial = serial or self.serial + 1
        packs = {c["city"]: c["sha256"] for c in publish.load_city_catalogue(self.cities)["cities"]} | {s["land"]: s["sha256"] for s in publish.load_sheet_catalogue(self.sheets)["sheets"]}
        lines = []
        for name, kind in names.items():
            place, day = name.split("-")
            data = f"{name} over {packs[place]}".encode()
            (self.dresses / f"{name}.dress").write_bytes(data)
            lines.append({"place": place, "kind": kind, "day": day, "on": [{"on": "10-31"}], "over": packs[place], "bytes": len(data), "sha256": hashlib.sha256(data).hexdigest(), "version": 1})
        (self.dresses / "dresses.json").write_text(publish.dress_list(lines, self.serial))

    def worn(self):
        """What the host's list of dresses names."""
        return {publish.hosted_dress_key(d) for d in json.loads(self.host["dresses/dresses.json"])["dresses"]}

    # Those of the class above that count files or change a region, told anew for a repository with dresses.

    def test_everything_goes_up_before_the_lists_that_name_it(self):
        code, said = self.publish()
        self.assertEqual(0, code, said)
        self.assertEqual(["cities/catalogue.json", "sheets/catalogue.json", "dresses/dresses.json", "manifest.json"], self.puts[-4:])
        self.assertEqual(7 + 2 + 2 + 4, len(self.puts))
        self.assertEqual(2, len(self.worn() & self.host.keys()))
        self.assertEqual(self.worn(), {d["url"].removeprefix(publish.DEFAULT_ORIGIN + "/") for d in json.loads(self.host["manifest.json"])["dresses"]})
        self.puts.clear()
        self.assertEqual(0, self.publish()[0])
        self.assertEqual(4, len(self.puts), "what is there is not sent again")

    def test_a_city_alone_goes_up_only_if_the_host_has_all_the_others(self):
        said = self.refused("Nothing was uploaded", "--city", "aaa")
        command = said.strip().splitlines()[-1].strip()
        self.assertEqual("scripts/places/publish --city aaa --city bbb --city river --region plains --region rockies --dress plains-fourth", command)
        code, said = self.publish(*shlex.split(command)[1:])
        self.assertEqual(0, code, said)
        self.assertLessEqual(self.named() | self.worn(), self.host.keys())

    def test_a_region_alone_too(self):
        self.publish()
        self.host = {k: v for k, v in self.host.items() if not k.startswith(("sheets/plains", "dresses/plains"))}
        self.refused("scripts/places/publish --region rockies --region plains --dress plains-fourth", "--region", "rockies")

    def test_looking_at_the_host_only_reads(self):
        self.assertIn("dresses/dresses.json is not on the host", self.refused("cities/catalogue.json is not on the host", "--verify"))
        self.publish()
        self.puts.clear()
        code, said = self.publish("--verify")
        self.assertEqual((0, []), (code, self.puts), said)
        self.assertIn("11 files and four lists", said)
        self.wear({"aaa-halloween": "city", "aaa-newyear": "city"})
        said = self.refused("dresses/dresses.json on the host does not name aaa-newyear", "--verify")
        self.assertIn("dresses/dresses.json on the host names plains-fourth, which is not in the repository", said)

    def test_a_dress_alone(self):
        self.publish()
        self.wear({"aaa-halloween": "city", "aaa-newyear": "city", "plains-fourth": "land"})
        self.puts.clear()
        code, said = self.publish("--dress", "aaa-newyear")
        self.assertEqual(0, code, said)
        self.assertEqual(["dresses/aaa-newyear.1.", "dresses/dresses.json", "manifest.json"], [self.puts[0][:22], *self.puts[1:]])
        self.refused("There is no dress aaa-easter", "--dress", "aaa-easter")

    def test_a_place_takes_its_dresses_with_it(self):
        self.publish()
        self.wear({"aaa-halloween": "city", "aaa-newyear": "city", "plains-fourth": "land"})
        self.puts.clear()
        self.assertEqual(0, self.publish("--city", "aaa")[0])
        self.assertTrue(any(k.startswith("dresses/aaa-newyear") for k in self.puts))
        self.puts.clear()
        self.assertEqual(0, self.publish("--city", "bbb")[0])
        self.assertEqual(["cities/catalogue.json", "manifest.json"], self.puts, "it wears nothing")

    def test_a_dress_over_another_pack_is_not_published(self):
        data = b"another pack of aaa"
        (self.cities / "aaa.pack").write_bytes(data)
        cities = publish.load_city_catalogue(self.cities)["cities"]
        cities[0].update(version=2, bytes=len(data), sha256=hashlib.sha256(data).hexdigest())
        (self.cities / "catalogue.json").write_text(publish.format_city_catalogue(cities))
        self.refused("aaa-halloween.dress is cut for another pack of aaa")
        new = self.root / "plains.sheets"
        new.write_bytes(b"new sheets of plains")
        self.wear({"plains-fourth": "land"})
        self.refused("plains-fourth.dress is cut for another pack of plains", "--add-region", str(new))

    def test_the_last_dress_is_taken_off_by_an_empty_list(self):
        self.publish()
        self.wear({})
        self.assertEqual(0, self.publish()[0])
        self.assertEqual({"format": 1, "serial": 2, "dresses": []}, json.loads(self.host["dresses/dresses.json"]))

    def test_a_dress_that_is_taken_out_goes_with_whatever_is_published_next(self):
        self.publish()
        self.wear({"plains-fourth": "land"})
        self.puts.clear()
        self.assertEqual(0, self.publish("--city", "aaa")[0], "its place has none left that could be named")
        self.assertIn("dresses/dresses.json", self.puts)
        self.assertEqual(1, len(self.worn()))

    def test_after_a_broken_upload_no_dress_is_told_without_its_pack(self):
        """The host would name a dress for a pack that no phone has heard of, and the place would wear nothing at all."""
        self.publish()
        data = b"a new pack of aaa"
        (self.cities / "aaa.pack").write_bytes(data)
        cities = publish.load_city_catalogue(self.cities)["cities"]
        cities[0].update(version=2, bytes=len(data), sha256=hashlib.sha256(data).hexdigest())
        (self.cities / "catalogue.json").write_text(publish.format_city_catalogue(cities))
        self.wear({"aaa-halloween": "city", "plains-fourth": "land"})
        self.breaks = next(publish.hosted_dress_key(d) for d in json.loads((self.dresses / "dresses.json").read_text())["dresses"] if d["place"] == "aaa")
        before = self.host["cities/catalogue.json"]
        with self.assertRaises(RuntimeError):
            self.publish("--city", "aaa")
        self.assertEqual(before, self.host["cities/catalogue.json"])
        self.breaks = None
        self.puts.clear()
        code, said = self.publish("--dress", "aaa-halloween", "--dry-run")
        self.assertEqual((0, []), (code, self.puts), said)
        self.assertIn("PUT r2://wx-places/cities/catalogue.json", said)
        code, said = self.publish("--dress", "aaa-halloween")
        self.assertEqual(0, code, said)
        self.assertIn("cities/catalogue.json goes up too", said)
        self.assertNotIn("sheets/catalogue.json", said)
        self.assertEqual(["cities/catalogue.json", "dresses/dresses.json", "manifest.json"], self.puts[1:])
        self.assertEqual(0, self.publish("--verify")[0])

    def test_a_host_without_a_list_of_dresses_is_behind(self):
        for there in (None, b'{"format": 1, "dresses": []}', b"<html>"):
            with self.subTest(there=there):
                self.publish()
                self.host.pop("dresses/dresses.json")
                self.host |= {"dresses/dresses.json": there} if there else {}
                self.puts.clear()
                code, said = self.publish("--city", "bbb")
                self.assertEqual(0, code, said)
                self.assertEqual(["cities/catalogue.json", "dresses/dresses.json", "manifest.json"], self.puts)
                self.assertIn("dresses/dresses.json goes up too", said)

    def test_a_run_without_companions_does_not_take_them_from_the_cities_that_it_was_not_asked_for(self):
        self.publish()
        self.puts.clear()
        self.assertEqual(0, self.publish("--region", "plains", "--skip-companions")[0])
        self.assertEqual(["sheets/catalogue.json", "dresses/dresses.json", "manifest.json"], self.puts)

    def test_a_list_that_phones_would_not_believe_is_not_published(self):
        self.publish()
        self.wear({"aaa-halloween": "city"}, serial=1)
        said = self.refused("has the number 1 too, and names others", "--dress", "aaa-halloween")
        self.assertIn('Write 2 behind "serial"', said)
        self.wear({"aaa-halloween": "city"}, serial=5)
        self.assertEqual(0, self.publish()[0])
        self.wear({"aaa-halloween": "city", "plains-fourth": "land"}, serial=4)
        self.refused("this repository is behind")
        self.wear({"aaa-halloween": "city"}, serial=6)
        self.refused("has the number 5, that of the repository 6", "--verify")

    def test_the_names_are_those_that_the_app_and_the_host_know(self):
        key = publish.hosted_dress_key({"place": "new-york", "day": "halloween", "version": 3, "sha256": "0123456789ab" + "0" * 52})
        self.assertEqual("dresses/new-york-halloween.3.0123456789ab.dress", key)
        pattern = (ROOT / "places-host/src/index.ts").read_text().split("const DRESS_RE = /", 1)[1].split("/;", 1)[0].replace("\\/", "/")
        self.assertRegex("/" + key, pattern)
        self.assertNotRegex("/dresses/new-york.3.0123456789ab.dress".replace("new-york", "ny"), pattern)
        self.assertIn('"https://packs.disinfo.zone/dresses"', (ROOT / "app/src/main/java/zone/disinfo/wx/dress/Dresses.kt").read_text())


class HostAnswersTest(unittest.TestCase):
    """What an answer of the host means; the network is replaced."""

    def test_404_is_a_no_and_anything_else_is_no_answer(self):
        def says(error):
            return mock.patch.object(publish.urllib.request, "urlopen", side_effect=error)

        def code(number):
            return publish.urllib.error.HTTPError("https://packs.test/a", number, "no", {}, None)

        with says(code(404)):
            self.assertFalse(publish.remote_exists("https://packs.test", "a", 1))
            self.assertIsNone(publish.remote_text("https://packs.test", "a"))
        for failing in (code(403), code(500), TimeoutError("slow")):
            with self.subTest(failing=failing), says(failing):
                with self.assertRaises(publish.Silent):
                    publish.remote_exists("https://packs.test", "a", 1)
                with self.assertRaises(publish.Stop):
                    publish.remote_text("https://packs.test", "a")


if __name__ == "__main__":
    unittest.main()
