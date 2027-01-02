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
OWN = {"christmaseve": [{"on": "12-24"}], "christmas": [{"on": "12-25"}], "newyear": [{"on": "12-31"}, {"on": "01-01", "to": 3}], "fourth": [{"on": "07-04"}]}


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
        """A file with a head, worn on a day of its own, as the app's own reader would tell it; what is behind the head nobody here looks at."""
        base = (self.app.regions() if land else self.app.cities()).get(place, {"sha256": "0" * 64})
        head = {"kind": "dress", "day": day, "on": OWN.get(day, HALLOWEEN), "version": 1, "over": {"id": place, "version": 1, "sha256": base["sha256"]}, **head}
        text = json.dumps(head).encode()
        file = self.folder / (called or f"{place}-{day}.dress")
        data = (b"WXSHEETS" + struct.pack("<II", 2, len(text)) + text if land else b"\x89CTY" + text).ljust(size, filling)
        file.write_bytes(data)
        self.heads[file.name] = {"head": {k: v for k, v in head.items() if v is not None}}
        return file

    def add(self, *files, tests=0, more=()):
        self.opened = []

        def test(root, names, log, flags, **_):
            log.write_text("")
            return tests

        def heads(app, files, log, flags):
            self.opened.append([f.name for f in files])
            return {f.name: self.heads.get(f.name, {"wrong": "no head"}) for f in files}

        out = io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(out):
            code = places.add([*map(str, files), *more], self.app, test=test, heads=heads)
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
        self.assertEqual([["ny-halloween.dress", "rockies-christmas.dress"]], self.opened, "however many there are, the app is asked once")
        self.assertEqual(0, self.remove("ny-halloween")[0])
        self.assertEqual(0, self.remove("rockies-christmas.dress")[0])
        self.assertEqual({}, self.app.worn())
        self.assertEqual(4, self.app.worn_serial(), "but phones must hear that they are gone: the list has gone up with each of the three changes")
        days = str(self.app.days.relative_to(self.app.root))
        self.assertEqual({k: v for k, v in self.before.items() if k != days}, {k: v for k, v in self.state().items() if k != days})
        self.assertEqual(1, self.remove("ny-halloween")[0])

    def test_looking_puts_nothing_in_and_neither_does_what_the_app_refuses(self):
        code, said = self.add(self.dress(), more=["--check"])
        self.assertEqual((0, self.before), (code, self.state()), said)
        self.assertEqual(1, len(self.opened))
        good, bad = self.dress("sf"), self.dress()
        self.heads[bad.name]["wrong"] = "Damaged: a part is no picture"
        self.refused("ny-halloween.dress: the app opens it and refuses it: Damaged: a part is no picture", good, bad)

    def test_what_breaks_while_they_are_put_in_leaves_nothing(self):
        real = self.app.write_worn

        def breaks(dresses):
            real(dresses)
            raise OSError("no room")

        self.app.write_worn = breaks
        with self.assertRaises(OSError):
            self.add(self.dress())
        self.assertEqual(self.before, self.state())

    def test_the_list_goes_up_only_when_it_changes(self):
        self.assertEqual(1, self.app.worn_serial())
        self.add(self.dress())
        self.assertEqual(2, self.app.worn_serial())
        self.add(self.dress())
        self.assertEqual(2, self.app.worn_serial(), "the same again is no other list")
        self.add(self.dress(filling=b"e"), self.dress("sf"))
        self.assertEqual(3, self.app.worn_serial())
        self.remove("ny")
        self.assertEqual(4, self.app.worn_serial(), "a city that goes takes a dress out of it")
        self.assertEqual(0, self.remove("door")[0])
        self.assertEqual(4, self.app.worn_serial(), "and one without a dress does not")

    def test_after_a_new_pack_its_dresses_come_in_any_order(self):
        self.assertEqual(0, self.add(self.dress(), self.dress(day="christmas"), self.dress(day="newyear"), self.dress("sf"))[0])
        cities = self.app.cities()
        cities["ny"]["sha256"] = "a" * 64
        self.app.write(cities)
        # Of the three only the last in the list is there anew, and it has the day that an old one had.
        code, said = self.add(self.dress(day="newyear", on=[{"on": "12-25"}]))
        self.assertEqual(0, code, said)
        self.assertEqual("a" * 64, self.app.worn()["ny-newyear"]["over"])
        left = said.split("still cut for an older pack", 1)[1]
        self.assertIn("ny-halloween", left)
        self.assertIn("ny-christmas", left)
        self.assertNotIn("sf-halloween", left)
        self.assertNotIn("ny-newyear", left.split("\n\n")[0])
        code, said = self.add(self.dress())
        self.assertEqual(0, code, said)
        self.assertEqual(0, self.remove("ny-christmas")[0])
        code, said = self.add(self.dress("sf", "fourth"))
        self.assertNotIn("still cut for an older pack", said)

    def test_a_dress_lies_over_the_pack_that_the_app_has(self):
        sha = "1" * 64
        self.refused("it is cut for another pack of ny", self.dress(over={"id": "ny", "version": 1, "sha256": sha}))
        self.refused('the app has no city "paris"', self.dress("paris"))
        self.refused('the app has no region "ny"', self.dress(land=True))
        self.refused("it is no dress", self.dress(kind="kit"))
        self.refused("it is no dress", self.dress(over=None))
        self.refused("it is no dress", self.dress(day="new-year"))
        file = self.dress()
        self.heads.clear()
        self.refused("the app cannot read its head: no head", file)

    def test_the_pack_and_the_head_say_whose_it_is_not_the_name_of_the_file(self):
        boston = self.app.cities()["door"]["sha256"]
        files = [self.dress("door", "fourth", called="boston-fourth.dress"), self.dress("boston", "halloween", over={"id": "boston", "sha256": boston}), self.dress("door", "christmas")]
        code, said = self.add(*files)
        self.assertEqual(0, code, said)
        self.assertEqual({"door-fourth", "door-halloween", "door-christmas"}, set(self.app.worn()))
        self.assertEqual(files[1].read_bytes(), (self.app.dresses / "door-halloween.dress").read_bytes())
        self.refused("door-fourth is there twice", files[0], self.dress("door", "fourth"))
        elsewhere = self.folder / "elsewhere"
        elsewhere.mkdir()
        (elsewhere / files[0].name).write_bytes(b"x")
        self.refused("Two files of one name", files[0], elsewhere / files[0].name)

    def test_a_feast_may_have_a_file_for_each_evening(self):
        files = [self.dress(day=f"hanukkah{n}", on=[{"dates": [f"2027-12-{11 + n}"], "from": 16}]) for n in range(1, 9)]
        code, said = self.add(*files, *(self.dress(day=d) for d in ("christmaseve", "christmas", "newyear", "halloween", "fourth")))
        self.assertEqual(0, code, said)
        self.assertEqual(13, len(self.app.worn()))

    def test_two_of_one_place_are_never_worn_at_the_same_hour(self):
        def pair(first, second):
            return self.dress(day="first", on=first), self.dress(day="second", on=second)

        christmas, candles = self.dress(day="christmas", on=[{"on": "12-24"}, {"on": "12-25"}]), self.dress(day="hanukkah2", on=[{"dates": ["2027-12-25", "2028-12-13"], "from": 16}])
        self.refused("ny-christmas and ny-hanukkah2 would both be worn on 2027-12-25, from 16:00 on", christmas, candles)
        # One of the two may be in the app already.
        self.assertEqual(0, self.add(christmas)[0])
        self.refused("would both be worn on 2027-12-25", candles)
        # The same day somewhere else is no matter, nor is a newer file for the day that is there.
        self.assertEqual(0, self.add(self.dress("sf", "hanukkah2", on=[{"on": "12-25"}]), self.dress(day="christmas", on=[{"on": "12-24"}, {"on": "12-25"}], filling=b"e"))[0])
        # Past midnight, also over New Year and into the first hour of the first year.
        self.refused("worn on 2028-01-01, from 00:00 on", *pair([{"on": "12-31", "from": 18, "to": 3}], [{"dates": ["2028-01-01"]}]))
        self.refused("worn on 2027-01-01, from 00:00 on", *pair([{"on": "12-31", "from": 18, "to": 3}], [{"on": "01-01"}]))
        self.refused("worn on 2027-07-05, from 01:30 on", *pair([{"on": "07-04", "from": 20, "to": 2}], [{"on": "07-05", "from": 1.5, "to": 9}]))
        # Rules that meet only in some year: Easter is on 21 April in 2030, Thanksgiving on 22 November in 2029 and 2035.
        self.refused("worn on 2030-04-21, from 00:00 on", *pair([{"easter": 0}], [{"on": "04-21"}]))
        self.refused("worn on 2035-11-22", *pair([{"nth": [11, 4, 4]}], [{"dates": ["2035-11-22"], "from": 10}]))

    def test_two_that_only_touch_are_both_worn(self):
        code, said = self.add(
            self.dress(day="eve", on=[{"on": "12-24", "from": 16}]), self.dress(day="day", on=[{"on": "12-25", "to": 12}]), self.dress(day="evening", on=[{"on": "12-25", "from": 12}]),
            self.dress(day="night", on=[{"on": "07-04", "from": 20, "to": 2}]), self.dress(day="morning", on=[{"on": "07-05", "from": 2}]), self.dress(day="may", on=[{"nth": [5, 1, -1]}]), self.dress(day="june", on=[{"on": "06-01"}]))
        self.assertEqual(0, code, said)
        # What lies outside these years nobody asks.
        self.assertEqual(0, self.add(self.dress(day="later", on=[{"dates": ["2037-12-25", "2026-12-25"]}]))[0])

    def test_a_day_is_named_by_one_rule_everywhere(self):
        """The list, the files over cities and lands (DressHead.kt), and this tool."""
        kotlin = ROOT / "app/src/main/java/zone/disinfo/wx"
        self.assertIn('val DAY = Regex("[a-z0-9]{1,24}")', (kotlin / "dress/DressHead.kt").read_text())
        self.assertIn('re.fullmatch("[a-z0-9]{1,24}", day)', Path(places.__file__).read_text())
        for reader in ("dress/DressCatalogue.kt", "city/press/CityDress.kt", "sheet/press/SheetReader.kt"):
            self.assertIn("DressHead.DAY", (kotlin / reader).read_text(), reader)

    def test_tool_and_app_reckon_the_same_years(self):
        test = (ROOT / "app/src/test/java/zone/disinfo/wx/dress/DressCatalogueTest.kt").read_text()
        self.assertIn(f"LocalDate.of({places.DRESS_YEARS[0]}, 1, 1)", test)
        self.assertIn(f"LocalDate.of({places.DRESS_YEARS[-1] + 1}, 1, 1)", test)
        for year, day in ((2027, "03-28"), (2030, "04-21"), (2035, "03-25"), (2038, "04-25")):
            self.assertEqual(day, f"{places.easter(year):%m-%d}")

    def beside(self, *lines):
        (self.folder / "dresses.json").write_text(json.dumps({"format": 1, "dresses": lines}))

    def test_the_days_may_stand_in_the_list_of_the_library(self):
        file = self.dress("plains", "fourth", land=True, on=None)
        sha256, rule = hashlib.sha256(file.read_bytes()).hexdigest(), [{"on": "07-04"}]
        self.refused("nobody says on which days", file)
        self.beside({"place": "plains", "day": "fourth", "on": rule, "sha256": "0" * 64})
        self.refused("nobody says on which days", file)
        self.beside({"place": "rockies", "day": "fourth", "on": HALLOWEEN, "sha256": "1" * 64}, {"place": "plains", "day": "fourth", "on": rule, "sha256": sha256})
        self.assertEqual(0, self.add(file)[0])
        self.assertEqual(rule, self.app.worn()["plains-fourth"]["on"])
        self.beside({"on": [{"on": "4 July"}], "sha256": sha256})
        self.refused("is no day", file)
        both = self.dress("plains", "fourth", land=True, on=rule)
        self.beside({"on": HALLOWEEN, "sha256": hashlib.sha256(both.read_bytes()).hexdigest()})
        self.refused("tell other days", both)
        (self.folder / "dresses.json").write_text("[]")
        self.refused("is no list of dresses", both)

    def test_its_head_says_when_it_is_worn(self):
        self.refused("nobody says on which days it is worn", self.dress(on=None))
        self.refused("is no day", self.dress(on=[{"on": "31-10"}]))

    def test_one_bad_dress_keeps_the_others_out(self):
        self.refused("sf-fourth.dress: ", self.dress(), self.dress("sf", "fourth", on=[{"on": "7-4"}]))

    def test_weights(self):
        self.refused("over the limit of 100,000 for one over a city", self.dress(size=100_001))
        self.refused("over the limit of 120,000 for one over a region", self.dress("plains", "fourth", land=True, size=120_001))
        code, said = self.add(self.dress(size=100_000), self.dress("plains", "fourth", land=True, size=120_000))
        self.assertEqual(0, code, said)
        self.app.write_worn({**self.app.worn(), "ny-rest": {**self.app.worn()["ny-halloween"], "day": "rest", "on": [{"on": "06-01"}], "bytes": places.DRESSES_LIMIT - 220_000}})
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

    def test_the_line_that_the_kit_writes_into_every_dress_is_there_to_read(self):
        own = {"what": "drawing and numbers of this dress", "licence": "made for this app, all rights with its owner"}
        self.assertEqual([], places.unlicensed({"licences": [own]}, places.App().licences.read_text()))

    def test_only_dresses_go_in_together(self):
        pack = self.folder / "phl.pack"
        pack.write_bytes(b"x")
        self.refused("by themselves, without phl.pack", self.dress(), pack)
        self.refused("One city or region at a time", pack, self.dress())
        self.refused("Two files of one name", self.dress(), self.dress())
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
        self.assertEqual(app.days.read_text(), places.dress_list(worn.values(), app.worn_serial()))
        self.assertEqual({f"{name}.dress" for name in worn} | {"dresses.json"}, {f.name for f in app.dresses.iterdir()})
        packs = {"city": app.cities(), "land": app.regions()}
        for name, d in worn.items():
            data = (app.dresses / f"{name}.dress").read_bytes()
            self.assertEqual((d["bytes"], d["sha256"]), (len(data), hashlib.sha256(data).hexdigest()), name)
            self.assertLessEqual(len(data), places.DRESS_LIMITS[d["kind"]], name)
            self.assertEqual(packs[d["kind"]][d["place"]]["sha256"], d["over"], f"{name} lies over another pack than the app has")
            self.assertIsNone(places.wrong_rules(d["on"]), name)
        self.assertLessEqual(sum(d["bytes"] for d in worn.values()), places.DRESSES_LIMIT)
        self.assertEqual([], places.both_worn(worn.values()), "two dresses of one place at the same hour")

    def test_only_an_app_with_all_places_built_in_carries_the_files(self):
        gradle = (ROOT / "app/build.gradle.kts").read_text()
        left_out = gradle.split("if (!bundlePlaces) {", 1)[1].split("}", 1)[0]
        self.assertIn(":!*.dress", left_out)
        self.assertNotIn("json", left_out, "the list itself always comes along")
        self.assertIn('"dress")', gradle.split("noCompress += ", 1)[1].split("\n", 1)[0])


if __name__ == "__main__":
    unittest.main()
