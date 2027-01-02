import contextlib
import hashlib
import io
import json
import sys
import tempfile
import unittest
from pathlib import Path

HERE = Path(__file__).resolve()
sys.path.insert(0, str(HERE.parents[1] / "places"))
import places  # noqa: E402

SOUND = {"city": "open", "name": "Open Sea", "kind": "kit", "version": 3, "engine": 2, "format": 1,
         "licences": [{"what": "drawing", "licence": "ours"}], "wrong": [], "missing": []}
# Out at sea, where no city will ever lie: a real place would one day be in the app.
OPEN_SEA = ["--lat", "39.9", "--lon", "-72.5", "--km", "40"]


class PlacesTest(unittest.TestCase):
    """A small app with the real catalogue, and in the place of its press one that says what it is told to say."""

    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.app = places.App(Path(folder.name) / "app")
        real = places.App()
        for ours, theirs in ((self.app.catalogue, real.catalogue), (self.app.lands, real.lands), (self.app.days, real.days), (self.app.golden, real.golden), (self.app.licences, real.licences)):
            ours.parent.mkdir(parents=True, exist_ok=True)
            ours.write_text(theirs.read_text())
        self.app.licences.write_text("- drawing: ours\n")
        for city in self.app.cities():
            (self.app.assets / f"{city}.pack").write_bytes(city.encode())
        self.pack = Path(folder.name) / "open.pack"
        self.pack.write_bytes(b"a pack")
        self.before = self.state()

    def state(self):
        return {str(f.relative_to(self.app.root)): f.read_bytes() for f in self.app.root.rglob("*") if f.is_file() and "build" not in f.parts}

    def add(self, *more, said=SOUND, tests=0, values=("open numbers 1", "open looks 2"), circle=OPEN_SEA):
        self.asked = []

        def test(*_, **__):
            self.asked.append(self.state())
            return tests

        def pictures(app, kit, city, log):
            (app.assets / f"{city}.looks").write_bytes(b"first pictures of " + (app.assets / f"{city}.pack").read_bytes())

        def pretend(app, *_):
            log = app.root / "app/build/outputs/places/open/log.txt"
            log.parent.mkdir(parents=True, exist_ok=True)
            log.write_text("CitiesTest > one FAILED\n    because\n")
            return json.loads(json.dumps(said))

        out = io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(out):
            code = places.add([str(self.pack), *circle, *more], self.app, pretend, lambda *_: list(values), test, pictures)
        return code, out.getvalue()

    def remove(self, city):
        out = io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(out):
            return places.remove([city], self.app), out.getvalue()

    def refused(self, why, *more, **kinds):
        code, said = self.add(*more, **kinds)
        self.assertEqual(1, code, said)
        self.assertIn(why, said)
        self.assertEqual(self.before, self.state(), "the app stays as it was")

    def test_a_sound_city_comes_in_whole_and_goes_out_without_a_trace(self):
        code, said = self.add()
        self.assertEqual(0, code, said)
        line = self.app.cities()["open"]
        self.assertEqual({"city": "open", "name": "Open Sea", "kind": "kit", "version": 3, "engine": 2, "format": 1, "bytes": 6,
                          "sha256": hashlib.sha256(b"a pack").hexdigest(), "lat": 39.9, "lon": -72.5, "km": 40.0}, line)
        self.assertEqual(b"a pack", (self.app.assets / "open.pack").read_bytes())
        self.assertEqual(b"first pictures of a pack", (self.app.assets / "open.looks").read_bytes())
        self.assertEqual(["atl", "augusta", "chicago", "dallas", "dc", "denver", "detroit", "door", "houston", "la", "miami", "minneapolis", "nola", "ny", "open", "philly", "phoenix", "river", "sandiego", "seattle", "sf"], list(self.app.cities()))
        self.assertIn("open numbers 1\nopen looks 2\nphilly ", self.app.golden.read_text())
        self.assertIn("app/src/main/assets/cities/open.pack", self.asked[0], "the tests run with the city in its place")
        self.assertEqual(2, len(self.asked), "it is laid open before the tests go through the cities")
        self.assertEqual(0, self.remove("open")[0])
        self.assertEqual(self.before, self.state())

    def test_looking_puts_nothing_in(self):
        code, said = self.add("--check")
        self.assertEqual(0, code, said)
        self.assertEqual((self.before, []), (self.state(), self.asked))
        code, said = self.add("--check", circle=[])
        self.assertEqual(0, code, said)
        self.assertIn("nobody has said which place it is for", said)

    def test_what_the_app_says_is_told_and_keeps_the_city_out(self):
        self.refused("city.strokes is for a later press", said={**SOUND, "wrong": ["the numbers: the app refuses it. Newer: city.strokes is for a later press"]})
        self.refused("damaged first lines", said={"wrong": ["the file: the app refuses it. Head: damaged first lines"], "missing": []})

    def test_what_is_only_missing_is_told_and_does_not_stop(self):
        code, said = self.add(said={**SOUND, "missing": ["a land for the strip of hours"]})
        self.assertEqual(0, code)
        self.assertIn("a land for the strip of hours", said)

    def test_a_city_needs_a_circle_that_is_its_own(self):
        self.refused("nobody has said which place it is for", circle=[])
        self.refused("all three", circle=["--lat", "39.95"])
        self.refused("no such circle", circle=["--lat", "139.95", "--lon", "0", "--km", "40"])
        self.refused("no such circle", circle=["--lat", "39.95", "--lon", "0", "--km", "0"])
        self.refused("New York lies in the same place", circle=["--lat", "40.713", "--lon", "-74.006", "--km", "9"])
        code, said = self.add("--km", "100")
        self.assertEqual(0, code)
        self.assertIn("meets that of New York, 1", said)

    def test_sizes_names_and_versions(self):
        self.pack.write_bytes(bytes(1_000_001))
        self.refused("over the limit of 1,000,000 for a city")
        self.pack.write_bytes(b"a pack")
        cities = self.app.cities()
        # New York so heavy that all of them are just within the limit, and the new one of six bytes goes over it.
        cities["ny"]["bytes"] += places.ALL_LIMIT - sum(c["bytes"] for c in cities.values())
        self.app.write(cities)
        self.before = self.state()
        self.refused(f"over the limit of {places.ALL_LIMIT:,}")
        self.app.write({**cities, "ny": {**cities["ny"], "bytes": 5}})
        self.before = self.state()
        self.refused("belongs to New York", said={**SOUND, "city": "ny"})
        now = cities["ny"]["version"]
        self.refused(f"needs a higher version than {now}", said={**SOUND, "city": "ny", "name": "New York", "version": now}, circle=[])

    def test_another_pack_of_a_city_keeps_its_circle_and_brings_its_kind(self):
        code, said = self.add(said={**SOUND, "city": "la", "name": "Los Angeles", "version": 35}, circle=[], values=["la numbers 1"])
        self.assertEqual(0, code, said)
        la = self.app.cities()["la"]
        self.assertEqual(("kit", 35, 34.052, -118.244, 80), tuple(la[k] for k in ("kind", "version", "lat", "lon", "km")))
        self.assertEqual(["la numbers 1"], [line for line in self.app.golden.read_text().splitlines() if line.startswith("la ")])

    def test_a_foreign_licence_must_be_readable_in_the_app(self):
        self.refused('lacks this line: "- outlines: ODbL 1.0"', said={**SOUND, "licences": [{"what": "outlines", "licence": "ODbL 1.0"}]})

    def test_a_test_that_fails_takes_the_city_out_again(self):
        self.refused("CitiesTest > one FAILED\n    because", tests=1)
        self.assertEqual(1, len(self.asked))

    def test_the_river_and_cities_that_are_not_there_cannot_be_taken_out(self):
        self.assertEqual(1, self.remove("river")[0])
        code, said = self.remove("open")
        self.assertEqual(1, code)
        self.assertIn("There are: " + ", ".join(sorted(self.app.cities())) + "\n", said + "\n")
        self.assertEqual(self.before, self.state())

    def test_whoever_takes_a_city_out_hears_what_still_speaks_of_it(self):
        text = self.app.root / "docs/scene-packs.md"
        text.parent.mkdir()
        text.write_text("New York is one of them")
        self.assertIn("docs/scene-packs.md", self.remove("ny")[1])

    def test_a_region_comes_in_whole_or_not_at_all(self):
        self.pack = self.pack.with_name("plains.sheets")
        self.pack.write_bytes(b"x")
        cities = self.app.catalogue.read_bytes()
        self.refused("A region has no circle")
        self.refused("The tests that go through the regions fail with it", circle=(), tests=1)
        self.assertEqual(b"x", self.asked[0]["app/src/main/assets/sheets/plains.sheets"], "the tests see it in its place")
        code, said = self.add("--check", circle=())
        self.assertEqual((0, self.before), (code, self.state()), said)
        code, said = self.add(circle=())
        self.assertEqual(0, code, said)
        line = self.app.regions()["plains"]
        self.assertEqual((1, "2d711642b726b04401627ca9fbac32f5c8530fb1903cc4db02258717921a4881"), (line["bytes"], line["sha256"]))
        self.assertEqual(cities, self.app.catalogue.read_bytes(), "it is no city")
        self.assertEqual(b"x", (self.app.sheets / "plains.sheets").read_bytes())

    def test_a_region_has_limits_and_a_name(self):
        self.pack = self.pack.with_name("Plains 2.sheets")
        self.pack.write_bytes(b"x")
        self.refused("no name for a region", circle=())
        self.pack = self.pack.with_name("plains.sheets")
        self.pack.write_bytes(bytes(4_000_001))
        self.refused("over the limit of 4,000,000", circle=())
        self.pack.write_bytes(bytes(3_900_000))
        # The South so heavy that all others with the new plains are one byte too much.
        rest = sum(c["bytes"] for land, c in self.app.regions().items() if land not in ("plains", "south"))
        self.app.write_regions({**self.app.regions(), "south": {"land": "south", "bytes": places.LANDS_LIMIT - rest - 3_900_000 + 1, "sha256": "0" * 64}})
        self.before = self.state()
        self.refused(f"over the limit of {places.LANDS_LIMIT:,}", circle=())

    def test_a_newer_region_keeps_its_version_and_its_bounds(self):
        lands = self.app.regions()
        lands["plains"].update(version=3, bounds=[37.0, -97.3, 46.1, -80.5])
        lands["rockies"]["bounds"] = [1.0, 2.0, 3.0, 4.0]
        self.app.write_regions(lands)
        self.assertEqual(lands, self.app.regions())
        self.pack = self.pack.with_name("plains.sheets")
        self.pack.write_bytes(b"x")
        code, said = self.add(circle=())
        self.assertEqual(0, code, said)
        now = self.app.regions()
        self.assertEqual((1, 3, [37.0, -97.3, 46.1, -80.5]), tuple(now["plains"][k] for k in ("bytes", "version", "bounds")))
        self.assertEqual(lands["rockies"], now["rockies"])

    def test_what_is_written_of_the_regions_is_what_lies_there(self):
        real = places.App()
        self.app.write_regions(real.regions())
        self.assertEqual(real.lands.read_text(), self.app.lands.read_text())

    def test_the_limits_are_those_of_the_size_gate(self):
        gate = (HERE.parent / "check-app-size.py").read_text()
        self.assertIn(f"\nCITY_LIMIT = {places.CITY_LIMIT:_}\n", gate)
        self.assertIn(f"\nCITIES_LIMIT = {places.ALL_LIMIT:_} ", gate)
        self.assertIn(f"\nSETTING_LIMIT = {places.LAND_LIMIT:_}\n", gate)
        self.assertIn(f"\nSETTINGS_LIMIT = {places.LANDS_LIMIT:_}\n", gate)
        app = HERE.parents[2] / "app/src"
        lands = (app / "main/java/zone/disinfo/wx/sheet/SheetCatalogue.kt").read_text()
        self.assertIn(f" MOST = {places.LAND_LIMIT:_}\n", lands)
        self.assertIn(f" MOST_OF_ALL = {places.LANDS_LIMIT:_}\n", lands)
        cities = (app / "test/java/zone/disinfo/wx/city/CitiesTest.kt").read_text()
        self.assertIn(f"b.size <= {places.CITY_LIMIT:_})", cities)
        self.assertIn(f"sumOf {{ it.bytes }} <= {places.ALL_LIMIT:_})", cities)

    def test_what_is_written_is_what_lies_there(self):
        app = places.App()
        text = app.catalogue.read_text()
        self.app.write(app.cities())
        self.assertEqual(text, self.app.catalogue.read_text())
        self.assertEqual(sorted(app.cities()), sorted({line.split(" ")[0] for line in app.golden.read_text().splitlines()}))

    def test_on_a_host_every_pack_has_its_number_in_its_name(self):
        out = self.app.root.parent / "host"
        with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
            self.assertEqual(1, places.host([str(out)], self.app), "the packs of this small app are not those of its catalogue")
            out = out.with_name("real")
            self.assertEqual(0, places.host([str(out)]))
            self.assertEqual(1, places.host([str(out)]), "not empty")
        names = {f"{c['city']}.{c['version']}.{c['sha256'][:12]}.pack" for c in places.App().cities().values()}
        self.assertEqual(names | {"catalogue.json"}, {f.name for f in out.iterdir()})


if __name__ == "__main__":
    unittest.main()
