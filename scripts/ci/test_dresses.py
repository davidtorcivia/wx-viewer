import contextlib
import hashlib
import io
import json
import struct
import sys
import tempfile
import unittest
from pathlib import Path

HERE = Path(__file__).resolve()
sys.path.insert(0, str(HERE.parents[1] / "places"))
import places  # noqa: E402

ROOT = HERE.parents[2]
HALLOWEEN = [{"on": "10-31"}]


class DressesTest(unittest.TestCase):
    """A small app with the real lists of packs and no dress yet. In the place of its tests stands one that says what it is told to say."""

    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)
        self.app = places.App(self.folder / "app")
        real = places.App()
        for ours, theirs in ((self.app.catalogue, real.catalogue), (self.app.lands, real.lands), (self.app.golden, real.golden)):
            ours.parent.mkdir(parents=True, exist_ok=True)
            ours.write_text(theirs.read_text())
        self.app.licences.parent.mkdir(parents=True)
        self.app.licences.write_text("- drawing: ours\n")
        self.app.dresses.mkdir()
        self.app.write_worn({})
        self.before = self.state()
        self.heads = {}

    def state(self):
        return {str(f.relative_to(self.app.root)): f.read_bytes() for f in self.app.root.rglob("*") if f.is_file() and "build" not in f.parts}

    def dress(self, place="ny", day="halloween", land=False, size=1000, called=None, filling=b"d", **head):
        """A file with a head as the app's own reader would tell it; what is behind the head nobody here looks at."""
        base = (self.app.regions() if land else self.app.cities()).get(place, {"sha256": "0" * 64})
        head = {"kind": "dress", "day": day, "on": HALLOWEEN, "version": 1, "over": {"id": place, "version": 1, "sha256": base["sha256"]}, **head}
        text = json.dumps(head).encode()
        file = self.folder / (called or f"{place}-{day}.dress")
        data = (b"WXSHEETS" + struct.pack("<II", 2, len(text)) + text if land else b"\x89CTY" + text).ljust(size, filling)
        file.write_bytes(data)
        self.heads[file.name] = {"head": {k: v for k, v in head.items() if v is not None}}
        return file

    def add(self, *files, tests=0, more=()):
        self.asked = []

        def test(root, names, log, flags, **_):
            self.asked.append((names, self.state()))
            log.write_text("DressCatalogueTest > one FAILED\n    because\n")
            return tests

        out = io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(out):
            code = places.add([*map(str, files), *more], self.app, test=test, heads=lambda app, files, log, flags: {f.name: self.heads.get(f.name, {"wrong": "no head"}) for f in files})
        return code, out.getvalue()

    def refused(self, why, *files, **kinds):
        before = self.state()
        code, said = self.add(*files, **kinds)
        self.assertEqual(1, code, said)
        self.assertIn(why, said)
        self.assertEqual(before, self.state(), "the app stays as it was")

    def remove(self, name):
        out = io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(out):
            return places.remove([name], self.app), out.getvalue()

    def test_dresses_come_in_together_and_go_out_without_a_trace(self):
        city, land = self.dress(), self.dress("rockies", "christmas", land=True, on=[{"on": "12-24"}, {"on": "12-25"}])
        code, said = self.add(city, land)
        self.assertEqual(0, code, said)
        self.assertEqual({"place": "ny", "kind": "city", "day": "halloween", "on": HALLOWEEN, "over": self.app.cities()["ny"]["sha256"],
                          "bytes": 1000, "sha256": hashlib.sha256(city.read_bytes()).hexdigest(), "version": 1}, self.app.worn()["ny-halloween"])
        self.assertEqual("land", self.app.worn()["rockies-christmas"]["kind"])
        self.assertEqual(land.read_bytes(), (self.app.dresses / "rockies-christmas.dress").read_bytes())
        self.assertEqual(1, len(self.asked), "however many there are, the tests run once")
        self.assertIn("app/src/main/assets/dresses/ny-halloween.dress", self.asked[0][1], "and see them in their place")
        self.assertEqual(0, self.remove("ny-halloween")[0])
        self.assertEqual(0, self.remove("rockies-christmas.dress")[0])
        self.assertEqual(self.before, self.state())
        self.assertEqual(1, self.remove("ny-halloween")[0])

    def test_looking_puts_nothing_in_and_neither_does_a_test_that_fails(self):
        code, said = self.add(self.dress(), more=["--check"])
        self.assertEqual((0, self.before), (code, self.state()), said)
        self.assertEqual(1, len(self.asked))
        self.refused("fail with them, so they were taken out again", self.dress(), tests=1)
        self.refused("because", self.dress(), tests=1)

    def test_a_dress_lies_over_the_pack_that_the_app_has(self):
        sha = "1" * 64
        self.refused("it is cut for another pack of ny", self.dress(over={"id": "ny", "version": 1, "sha256": sha}))
        self.refused('the app has no city "paris"', self.dress("paris"))
        self.refused('the app has no region "ny"', self.dress(land=True))
        self.refused("it is no dress", self.dress(kind="kit"))
        self.refused("it is no dress", self.dress(over=None))
        self.refused("it is no dress", self.dress(day="new-year"))
        self.refused("must be called ny-halloween.dress", self.dress(called="ny-ghosts.dress"))
        self.heads.clear()
        self.refused("the app cannot read its head: no head", self.folder / "ny-ghosts.dress")

    def test_its_head_says_when_it_is_worn(self):
        self.refused("does not say on which days it is worn", self.dress(on=None))
        self.refused("is no day", self.dress(on=[{"on": "31-10"}]))

    def test_one_bad_dress_keeps_the_others_out(self):
        self.refused("sf-fourth.dress: ", self.dress(), self.dress("sf", "fourth", on=[{"on": "7-4"}]))

    def test_weights(self):
        self.refused("over the limit of 60,000 for one over a city", self.dress(size=60_001))
        self.refused("over the limit of 120,000 for one over a region", self.dress("plains", "fourth", land=True, size=120_001))
        code, said = self.add(self.dress(size=60_000), self.dress("plains", "fourth", land=True, size=120_000))
        self.assertEqual(0, code, said)
        self.app.write_worn({**self.app.worn(), "ny-rest": {**self.app.worn()["ny-halloween"], "day": "rest", "bytes": places.DRESSES_LIMIT - 180_000}})
        self.refused("all dresses together would be 16,001,000 bytes", self.dress("sf"))

    def test_another_file_of_a_day_is_counted_up(self):
        self.add(self.dress())
        self.assertEqual(0, self.add(self.dress())[0])
        self.assertEqual(1, self.app.worn()["ny-halloween"]["version"], "it is the same")
        self.assertEqual(0, self.add(self.dress(filling=b"e"))[0])
        self.assertEqual(2, self.app.worn()["ny-halloween"]["version"])
        self.assertEqual(0, self.add(self.dress(filling=b"f", version=7))[0])
        self.assertEqual(7, self.app.worn()["ny-halloween"]["version"])

    def test_a_foreign_licence_must_be_readable_in_the_app(self):
        self.refused('"- bats: CC BY 4.0"', self.dress(licence=[{"what": "bats", "licence": "CC BY 4.0"}]))
        self.assertEqual(0, self.add(self.dress(licence=[{"what": "drawing", "licence": "ours"}]))[0])

    def test_only_dresses_go_in_together(self):
        pack = self.folder / "phl.pack"
        pack.write_bytes(b"x")
        self.refused("by themselves, without phl.pack", self.dress(), pack)
        self.refused("One city or region at a time", pack, self.dress())
        self.refused("The same dress twice", self.dress(), self.dress())
        self.refused("There is no file", self.dress(), self.folder / "ny-none.dress")
        self.refused("no circle", self.dress(), more=["--km", "9"])

    def test_a_city_that_goes_takes_its_dresses_with_it(self):
        self.add(self.dress(), self.dress("ny", "newyear"), self.dress("sf"))
        code, said = self.remove("ny")
        self.assertEqual(0, code, said)
        self.assertIn("ny-halloween, ny-newyear", said)
        self.assertEqual(["sf-halloween"], list(self.app.worn()))
        self.assertEqual({"dresses.json", "sf-halloween.dress"}, {f.name for f in self.app.dresses.iterdir()})

    def test_whoever_changes_a_pack_hears_which_dresses_no_longer_fit(self):
        self.add(self.dress("plains", "fourth", land=True), self.dress("rockies", "fourth", land=True))
        region = self.folder / "plains.sheets"
        region.write_bytes(b"another")
        code, said = self.add(region)
        self.assertEqual(0, code, said)
        self.assertIn("plains-fourth", said)
        self.assertNotIn("rockies-fourth", said)

    def test_the_tool_and_the_app_read_the_same_rules(self):
        rules = json.loads((HERE.parent / "fixtures/dress-days.json").read_text())
        self.assertGreater(min(map(len, rules.values())), 5)
        for one in rules["good"]:
            self.assertIsNone(places.wrong_rules(one), one)
        for one in rules["bad"]:
            self.assertIsNotNone(places.wrong_rules(one), one)

    def test_the_limits_are_one_everywhere(self):
        gate = (HERE.parent / "check-app-size.py").read_text()
        self.assertIn(f"\nDRESS_LIMIT = {places.DRESS_LIMITS['land']:_}\n", gate)
        self.assertIn(f"\nDRESSES_LIMIT = {places.DRESSES_LIMIT:_}\n", gate)
        test = (ROOT / "app/src/test/java/zone/disinfo/wx/dress/DressCatalogueTest.kt").read_text()
        self.assertIn(f"if (e.over.kind == DressKind.City) {places.DRESS_LIMITS['city']:_} else {places.DRESS_LIMITS['land']:_})", test)
        self.assertIn(f"<= {places.DRESSES_LIMIT:_})", test)

    def test_what_lies_in_the_app_is_what_its_list_names(self):
        """Also without Gradle: a pack that is changed and leaves its dresses behind is found here."""
        app = places.App()
        worn = app.worn()
        self.assertEqual(app.days.read_text(), places.dress_list(worn.values()))
        self.assertEqual({f"{name}.dress" for name in worn} | {"dresses.json"}, {f.name for f in app.dresses.iterdir()})
        packs = {"city": app.cities(), "land": app.regions()}
        for name, d in worn.items():
            data = (app.dresses / f"{name}.dress").read_bytes()
            self.assertEqual((d["bytes"], d["sha256"]), (len(data), hashlib.sha256(data).hexdigest()), name)
            self.assertLessEqual(len(data), places.DRESS_LIMITS[d["kind"]], name)
            self.assertEqual(packs[d["kind"]][d["place"]]["sha256"], d["over"], f"{name} lies over another pack than the app has")
            self.assertIsNone(places.wrong_rules(d["on"]), name)
        self.assertLessEqual(sum(d["bytes"] for d in worn.values()), places.DRESSES_LIMIT)

    def test_only_an_app_with_all_places_built_in_carries_the_files(self):
        gradle = (ROOT / "app/build.gradle.kts").read_text()
        left_out = gradle.split("if (!bundlePlaces) {", 1)[1].split("}", 1)[0]
        self.assertIn(":!*.dress", left_out)
        self.assertNotIn("json", left_out, "the list itself always comes along")
        self.assertIn('"dress")', gradle.split("noCompress += ", 1)[1].split("\n", 1)[0])


if __name__ == "__main__":
    unittest.main()
